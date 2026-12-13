/*
 * Copyright 2026 OpenFlow Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.voicebubble.openflow.core.speech

import ai.desertant.voz.Transcription
import ai.desertant.voz.Word
import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.Environment
import com.google.ai.edge.litert.TensorBuffer
import com.google.ai.edge.litert.TensorType
import com.voicebubble.openflow.core.debug.DebugLogManager
import com.voicebubble.openflow.settings.HardwareAccelerator
import com.voicebubble.openflow.settings.WhisperModelFamily
import com.voicebubble.openflow.settings.WhisperVariant
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * LiteRT backend for `litert-community/whisper-{large-v3-turbo,large-v3,medium}` (`i4` & `i8`):
 * - Uses two-signature `encode` / `decode` graphs matching `LiteRtRunner.DefaultDecoder`
 * - Supports NPU / GPU OpenCL FP32 / XNNPACK ARM64 CPU cascades honoring [HardwareAccelerator]
 * - Supports automatic 99-language detection at step 0 (`[sot]`) or explicit language pinning
 */
class WhisperLiteRtRecognizer(
    context: Context,
    modelDir: File,
    private val family: WhisperModelFamily,
    private val variant: WhisperVariant,
    accelerator: HardwareAccelerator,
    lowMemoryPressure: Boolean
) : AutoCloseable {

    companion object {
        private const val TAG = "WhisperLiteRtRecognizer"
        private const val SIG_ENCODE = "encode"
        private const val SIG_DECODE = "decode"
        private const val CHUNK_SAMPLES_30S = AudioMelFrontend.WHISPER_CHUNK_SAMPLES
        private const val MIN_AUDIO_SAMPLES = 320
        private const val MASKED_IN = 0.0f
        private const val MASKED_OUT = -0.7f * Float.MAX_VALUE
    }

    private val appContext = context.applicationContext

    @Volatile
    private var workerThread: Thread? = null
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "whisper-litert").apply {
            isDaemon = true
            workerThread = this
        }
    }

    private fun <T> runOnLiteRtThread(block: () -> T): T {
        if (Thread.currentThread() === workerThread) {
            return block()
        }
        return try {
            executor.submit(Callable { block() }).get()
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }
    }

    private var npuEnvironment: Environment? = null
    private val compiledModel: CompiledModel
    private val tokenizer: WhisperTokenizer

    private val encIn: List<TensorBuffer>
    private val encOut: List<TensorBuffer>
    private val decIn: List<TensorBuffer>
    private val decOut: List<TensorBuffer>
    private val tokenIdsBuffer: TensorBuffer
    private val maskBuffer: TensorBuffer

    private val expectedMelFloats: Int
    private val melChannelsLast: Boolean
    private val tokenElementType: TensorType.ElementType
    private val numOfTokenIds: Int
    private val numOfLogitsPerToken: Int
    private val causalMask: FloatArray

    @Volatile
    private var closed = false

    val activeBackendSummary: String

    private class InitBundle(
        val compiledModel: CompiledModel,
        val activeBackendSummary: String,
        val encIn: List<TensorBuffer>,
        val encOut: List<TensorBuffer>,
        val decIn: List<TensorBuffer>,
        val decOut: List<TensorBuffer>,
        val tokenIdsBuffer: TensorBuffer,
        val maskBuffer: TensorBuffer,
        val expectedMelFloats: Int,
        val melChannelsLast: Boolean,
        val tokenElementType: TensorType.ElementType,
        val numOfTokenIds: Int,
        val numOfLogitsPerToken: Int,
        val causalMask: FloatArray
    )

    init {
        val startMs = SystemClock.elapsedRealtime()
        val prefix = requireNotNull(family.liteRtPrefix) {
            "${family.title} does not support LiteRT"
        }
        val qTag = if (variant == WhisperVariant.LITERT_I8) "i8" else "i4"
        val modelFile = File(modelDir, "${prefix}_$qTag.tflite")
        val tokFile = File(modelDir, "tokenizer.json")
        require(modelFile.isFile && tokFile.isFile) {
            "Missing ${family.title} LiteRT ($qTag) files in ${modelDir.absolutePath}"
        }
        tokenizer = WhisperTokenizer.fromFile(tokFile, family)

        val profile = NpuHardwareManager.detectHardwareProfile()
        val cpuThreads = if (lowMemoryPressure) {
            profile.recommendedCpuThreads.coerceAtMost(3)
        } else {
            profile.recommendedCpuThreads
        }
        val xnnCacheDir = File(appContext.cacheDir, "litert_npu_cache/${family.id}_xnn_$qTag").apply { mkdirs() }
        val gpuCacheDir = File(appContext.cacheDir, "litert_npu_cache/${family.id}_gpu").apply { mkdirs() }

        val bundle = try {
            runOnLiteRtThread {
                val rollback = ArrayList<AutoCloseable>(8)
                try {
                    val (model, backendDesc) = loadCompiledModel(
                        modelFile = modelFile,
                        accelerator = accelerator,
                        lowMemoryPressure = lowMemoryPressure,
                        cpuThreads = cpuThreads,
                        profile = profile,
                        xnnCacheDir = xnnCacheDir,
                        gpuCacheDir = gpuCacheDir,
                        cacheTag = "${family.id}_$qTag"
                    )
                    rollback.add(model)

                    val eIn = model.createInputBuffers(SIG_ENCODE)
                    eIn.forEach { rollback.add(it) }
                    val eOut = model.createOutputBuffers(SIG_ENCODE)
                    eOut.forEach { rollback.add(it) }

                    val encType = model.getInputTensorType("args_0", SIG_ENCODE)
                    val encDims = encType.layout?.dimensions ?: emptyList()
                    val expFloats = encDims.fold(1, Int::times)
                        .coerceAtLeast(family.melBins * AudioMelFrontend.WHISPER_N_FRAMES)
                    val chLast = encDims.lastOrNull() == family.melBins

                    val dIn = model.createInputBuffers(SIG_DECODE)
                    dIn.forEach { rollback.add(it) }
                    val dOut = model.createOutputBuffers(SIG_DECODE)
                    dOut.forEach { rollback.add(it) }

                    val idsIdx = dIn.size - 2
                    val maskIdx = dIn.size - 1
                    val idsBuf = dIn[idsIdx]
                    val mBuf = dIn[maskIdx]

                    val idsType = model.getInputTensorType("args_$idsIdx", SIG_DECODE)
                    val nTokens = (idsType.layout?.dimensions?.fold(1, Int::times) ?: 128).coerceAtLeast(8)
                    val outLogitsTotal = model.getOutputTensorType("output_0", SIG_DECODE).layout?.dimensions?.fold(1, Int::times)
                        ?: (nTokens * family.vocabSize)
                    val logitsPerTok = (outLogitsTotal / nTokens).coerceAtLeast(family.vocabSize)

                    val maskElems = model.getInputTensorType("args_$maskIdx", SIG_DECODE).layout?.dimensions?.fold(1, Int::times)
                        ?: (nTokens * nTokens)
                    val side = sqrt(maskElems.toDouble()).toInt().coerceAtLeast(1)
                    val mask = FloatArray(maskElems) { MASKED_OUT }
                    for (r in 0 until side) {
                        for (c in 0..r) {
                            val idx = r * side + c
                            if (idx < mask.size) mask[idx] = MASKED_IN
                        }
                    }

                    InitBundle(
                        compiledModel = model,
                        activeBackendSummary = backendDesc,
                        encIn = eIn,
                        encOut = eOut,
                        decIn = dIn,
                        decOut = dOut,
                        tokenIdsBuffer = idsBuf,
                        maskBuffer = mBuf,
                        expectedMelFloats = expFloats,
                        melChannelsLast = chLast,
                        tokenElementType = idsType.elementType,
                        numOfTokenIds = nTokens,
                        numOfLogitsPerToken = logitsPerTok,
                        causalMask = mask
                    )
                } catch (t: Throwable) {
                    rollback.asReversed().forEach { runCatching { it.close() } }
                    runCatching { npuEnvironment?.close() }
                    npuEnvironment = null
                    throw t
                }
            }
        } catch (t: Throwable) {
            runCatching { executor.shutdown() }
            throw t
        }

        compiledModel = bundle.compiledModel
        activeBackendSummary = bundle.activeBackendSummary
        encIn = bundle.encIn
        encOut = bundle.encOut
        decIn = bundle.decIn
        decOut = bundle.decOut
        tokenIdsBuffer = bundle.tokenIdsBuffer
        maskBuffer = bundle.maskBuffer
        expectedMelFloats = bundle.expectedMelFloats
        melChannelsLast = bundle.melChannelsLast
        tokenElementType = bundle.tokenElementType
        numOfTokenIds = bundle.numOfTokenIds
        numOfLogitsPerToken = bundle.numOfLogitsPerToken
        causalMask = bundle.causalMask

        val elapsed = SystemClock.elapsedRealtime() - startMs
        DebugLogManager.logInfo(
            TAG,
            "Loaded ${family.title} LiteRT ($qTag, $activeBackendSummary) in ${elapsed}ms",
            includeMemory = true
        )
    }

    private fun loadCompiledModel(
        modelFile: File,
        accelerator: HardwareAccelerator,
        lowMemoryPressure: Boolean,
        cpuThreads: Int,
        profile: NpuHardwareProfile,
        xnnCacheDir: File,
        gpuCacheDir: File,
        cacheTag: String
    ): Pair<CompiledModel, String> {
        // NOTE: Dynamic-range int4/int8 quantized Whisper LiteRT graphs require FP32 on GPU OpenCL
        // when running on GPU (`CompiledModel.GpuOptions.Precision.FP32`, matching Google samples).
        if (accelerator != HardwareAccelerator.CPU && accelerator != HardwareAccelerator.GPU) {
            try {
                val env = NpuHardwareManager.createLiteRtNpuEnvironment(appContext, isAotBinary = false, profile = profile)
                if (env != null) {
                    npuEnvironment = env
                    val npuOpts = CompiledModel.Options(setOf(Accelerator.NPU, Accelerator.CPU)).apply {
                        if (profile.vendor == NpuVendor.QUALCOMM_HEXAGON) {
                            qualcommOptions = CompiledModel.QualcommOptions(
                                htpPerformanceMode = if (lowMemoryPressure) {
                                    CompiledModel.QualcommOptions.HtpPerformanceMode.BALANCED
                                } else {
                                    CompiledModel.QualcommOptions.HtpPerformanceMode.HIGH_PERFORMANCE
                                }
                            )
                        }
                    }
                    val m = CompiledModel.create(modelFile.absolutePath, npuOpts, env)
                    return m to "NPU + CPU (${profile.npuArchitecture})"
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Whisper JIT NPU fallback (${t.message})")
                runCatching { npuEnvironment?.close() }
                npuEnvironment = null
            }
        }

        if (accelerator != HardwareAccelerator.CPU) {
            try {
                val gpuOpts = CompiledModel.Options(setOf(Accelerator.GPU, Accelerator.CPU)).apply {
                    gpuOptions = CompiledModel.GpuOptions(
                        precision = CompiledModel.GpuOptions.Precision.FP32,
                        constantTensorSharing = true,
                        serializationDir = gpuCacheDir.absolutePath,
                        modelCacheKey = "${cacheTag}_gpu_fp32",
                        serializeProgramCache = true
                    )
                }
                val m = CompiledModel.create(modelFile.absolutePath, gpuOpts)
                return m to "GPU OpenCL + CPU"
            } catch (t: Throwable) {
                Log.w(TAG, "Whisper GPU fallback to CPU (${t.message})")
            }
        }

        val xnnCache = File(xnnCacheDir, "${cacheTag}.cache")
        return try {
            val cpuOpts = CompiledModel.Options(Accelerator.CPU).apply {
                cpuOptions = CompiledModel.CpuOptions(
                    numThreads = cpuThreads,
                    xnnPackFlags = null,
                    xnnPackWeightCachePath = xnnCache.absolutePath
                )
            }
            CompiledModel.create(modelFile.absolutePath, cpuOpts) to "CPU ($cpuThreads threads XNNPACK)"
        } catch (_: Throwable) {
            runCatching { xnnCache.delete() }
            CompiledModel.create(
                modelFile.absolutePath,
                CompiledModel.Options(Accelerator.CPU).apply {
                    cpuOptions = CompiledModel.CpuOptions(numThreads = cpuThreads, xnnPackFlags = null)
                }
            ) to "CPU ($cpuThreads threads XNNPACK)"
        }
    }

    private fun writeTokens(ids: IntArray) {
        when (tokenElementType) {
            TensorType.ElementType.INT64 -> tokenIdsBuffer.writeLong(LongArray(ids.size) { ids[it].toLong() })
            else -> tokenIdsBuffer.writeInt(ids)
        }
    }

    @Synchronized
    fun transcribe(
        samples: FloatArray,
        autoLanguage: Boolean,
        preferredLanguage: String
    ): Transcription {
        check(!closed) { "WhisperLiteRtRecognizer has been closed" }
        val durationSec = samples.size.toDouble() / AudioMelFrontend.SAMPLE_RATE.toDouble()
        if (samples.size < MIN_AUDIO_SAMPLES) {
            return Transcription(text = "", words = emptyList(), duration = durationSec)
        }

        val chunkTexts = ArrayList<String>(4)
        runOnLiteRtThread {
            check(!closed) { "WhisperLiteRtRecognizer has been closed" }
            var offset = 0
            while (offset < samples.size) {
                val remaining = samples.size - offset
                if (remaining < MIN_AUDIO_SAMPLES) break
                val chunkLen = min(CHUNK_SAMPLES_30S, remaining)
                val chunk = samples.copyOfRange(offset, offset + chunkLen)
                if (!isSilentChunk(chunk)) {
                    val t = transcribeSingle30sChunk(chunk, autoLanguage, preferredLanguage)
                    if (t.isNotBlank()) chunkTexts.add(t)
                }
                offset += chunkLen
            }
        }

        val joined = chunkTexts.joinToString(" ").trim()
        if (joined.isEmpty()) {
            return Transcription(text = "", words = emptyList(), duration = durationSec)
        }
        val words = joined.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val wordDur = (durationSec / words.size.coerceAtLeast(1)).coerceAtLeast(0.05)
        val timedWords = words.mapIndexed { idx, w ->
            val st = (idx * wordDur).coerceAtMost(durationSec)
            val en = ((idx + 1) * wordDur).coerceAtLeast(st + 0.04).coerceAtMost(max(durationSec, st + 0.04))
            Word(w, st, en)
        }
        return Transcription(text = joined, words = timedWords, duration = durationSec)
    }

    private fun isSilentChunk(samples: FloatArray): Boolean {
        var maxAbs = 0f
        for (i in samples.indices step 8) {
            val a = abs(samples[i])
            if (a > maxAbs) maxAbs = a
        }
        return maxAbs < 0.002f
    }

    private fun transcribeSingle30sChunk(
        samples: FloatArray,
        autoLanguage: Boolean,
        preferredLanguage: String
    ): String {
        val rawMel = AudioMelFrontend.computeWhisperLogMel(samples, family.melBins)
        val melForEncoder = if (!melChannelsLast) {
            if (rawMel.size == expectedMelFloats) rawMel else rawMel.copyOf(expectedMelFloats)
        } else {
            // Transpose [melBins, 3000] -> [3000, melBins]
            val out = FloatArray(expectedMelFloats)
            val bins = family.melBins
            val frames = AudioMelFrontend.WHISPER_N_FRAMES
            for (f in 0 until frames) {
                for (m in 0 until bins) {
                    val dst = f * bins + m
                    if (dst < out.size) out[dst] = rawMel[m * frames + f]
                }
            }
            out
        }
        encIn[0].writeFloat(melForEncoder)
        compiledModel.run(encIn, encOut, SIG_ENCODE)

        maskBuffer.writeFloat(causalMask)
        val decodeInputs = ArrayList<TensorBuffer>(encOut.size + 2).apply {
            addAll(encOut)
            add(tokenIdsBuffer)
            add(maskBuffer)
        }

        val tokenIds = IntArray(numOfTokenIds)
        tokenIds[0] = tokenizer.sotId

        val resolvedLangId: Int = if (autoLanguage) {
            writeTokens(tokenIds)
            compiledModel.run(decodeInputs, decOut, SIG_DECODE)
            val logits0 = decOut[0].readFloat()
            var bestId = tokenizer.languageTokenId("en") ?: 50_259
            var bestVal = Float.NEGATIVE_INFINITY
            for (langId in tokenizer.tokenIdToLanguage.keys) {
                if (langId < numOfLogitsPerToken && langId in logits0.indices) {
                    val v = logits0[langId]
                    if (v > bestVal) {
                        bestVal = v
                        bestId = langId
                    }
                }
            }
            bestId
        } else {
            tokenizer.languageTokenId(preferredLanguage) ?: tokenizer.languageTokenId("en") ?: 50_259
        }

        tokenIds[1] = resolvedLangId
        tokenIds[2] = tokenizer.transcribeId
        tokenIds[3] = tokenizer.noTimestampsId

        val generated = ArrayList<Int>(64)
        for (pos in 3 until numOfTokenIds - 1) {
            writeTokens(tokenIds)
            compiledModel.run(decodeInputs, decOut, SIG_DECODE)
            val logits = decOut[0].readFloat()
            val rowStart = pos * numOfLogitsPerToken
            if (rowStart + numOfLogitsPerToken > logits.size) break

            val eot = tokenizer.eotId
            var bestToken = eot
            var bestVal = if (eot < numOfLogitsPerToken) logits[rowStart + eot] else Float.NEGATIVE_INFINITY
            val upper = min(eot, numOfLogitsPerToken)
            for (tid in 0 until upper) {
                val v = logits[rowStart + tid]
                if (v > bestVal) {
                    bestVal = v
                    bestToken = tid
                }
            }
            if (bestToken == eot) break
            generated.add(bestToken)
            if (WhisperOnnxRecognizer.hasRepetitionLoop(generated)) break
            tokenIds[pos + 1] = bestToken
        }

        return tokenizer.decode(generated)
    }

    override fun close() {
        if (closed) return
        closed = true
        try {
            runOnLiteRtThread {
                encIn.forEach { runCatching { it.close() } }
                encOut.forEach { runCatching { it.close() } }
                decIn.forEach { runCatching { it.close() } }
                decOut.forEach { runCatching { it.close() } }
                runCatching { compiledModel.close() }
                runCatching { npuEnvironment?.close() }
                npuEnvironment = null
            }
        } catch (_: Throwable) {
        } finally {
            runCatching {
                executor.shutdown()
                executor.awaitTermination(1500, TimeUnit.MILLISECONDS)
            }
        }
    }
}
