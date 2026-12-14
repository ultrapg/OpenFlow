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
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * LiteRT backend for `litert-community/whisper-{large-v3-turbo,large-v3,medium}` (`i4` & `i8`):
 * - Uses named `encode` / `decode` `TensorBuffer` maps with dynamic shape/dtype role binding so
 *   swapped SignatureDef vs SubGraph argument orders across models never bind into the wrong tensor
 * - Runs validated CPU XNNPACK ARM64 SIMD by default (and GPU OpenCL FP32 when explicitly selected)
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
        private const val SILENT_PEAK_THRESHOLD = 0.002f
        private const val MASKED_IN = 0.0f
        private const val MASKED_OUT = -1e9f

        internal data class DecodeInputSpec(
            val name: String,
            val elementType: TensorType.ElementType,
            val dimensions: List<Int>
        )

        internal data class DecodeInputRoles(
            val encoderKey: String,
            val tokensKey: String,
            val maskKey: String
        )

        /**
         * Resolves semantic decode signature input names by element type and tensor rank/shape so
         * swapped signature input ordering across LiteRT Whisper exports always binds cleanly.
         */
        internal fun resolveDecodeInputRoles(specs: List<DecodeInputSpec>): DecodeInputRoles {
            require(specs.size == 3) {
                "Expected 3 Whisper decode inputs, got ${specs.size}: ${specs.map { it.name }}"
            }
            val remaining = specs.toMutableList()

            val tokensSpec = remaining.firstOrNull {
                it.elementType == TensorType.ElementType.INT || it.elementType == TensorType.ElementType.INT64
            } ?: remaining.firstOrNull { it.dimensions.size == 2 }
                ?: throw IllegalStateException("Could not resolve Whisper decode tokenIds input from $specs")
            remaining.remove(tokensSpec)

            val maskSpec = remaining.firstOrNull { it.dimensions.size == 4 }
                ?: remaining.firstOrNull { spec ->
                    val d = spec.dimensions
                    d.size >= 2 && d[d.size - 1] == d[d.size - 2] && d.last() <= 512
                }
                ?: throw IllegalStateException("Could not resolve Whisper decode causal mask input from $specs")
            remaining.remove(maskSpec)

            val encoderSpec = remaining.firstOrNull { it.dimensions.size == 3 } ?: remaining.single()
            require(
                encoderSpec.name.isNotBlank() &&
                    tokensSpec.name.isNotBlank() &&
                    maskSpec.name.isNotBlank() &&
                    setOf(encoderSpec.name, tokensSpec.name, maskSpec.name).size == 3
            ) {
                "Invalid duplicate or blank Whisper decode input roles in $specs"
            }

            return DecodeInputRoles(
                encoderKey = encoderSpec.name,
                tokensKey = tokensSpec.name,
                maskKey = maskSpec.name
            )
        }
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

    private val encInBuf: TensorBuffer
    private val encOutBuf: TensorBuffer
    private val decEncBuf: TensorBuffer
    private val tokenIdsBuffer: TensorBuffer
    private val maskBuffer: TensorBuffer
    private val decOutBuf: TensorBuffer

    private val encInputMap: Map<String, TensorBuffer>
    private val encOutputMap: Map<String, TensorBuffer>
    private val decInputMap: Map<String, TensorBuffer>
    private val decOutputMap: Map<String, TensorBuffer>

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
        val encInBuf: TensorBuffer,
        val encOutBuf: TensorBuffer,
        val decEncBuf: TensorBuffer,
        val tokenIdsBuffer: TensorBuffer,
        val maskBuffer: TensorBuffer,
        val decOutBuf: TensorBuffer,
        val encInputMap: Map<String, TensorBuffer>,
        val encOutputMap: Map<String, TensorBuffer>,
        val decInputMap: Map<String, TensorBuffer>,
        val decOutputMap: Map<String, TensorBuffer>,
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
                        cpuThreads = cpuThreads,
                        xnnCacheDir = xnnCacheDir,
                        gpuCacheDir = gpuCacheDir,
                        cacheTag = "${family.id}_$qTag"
                    )
                    rollback.add(model)

                    val encInType = model.getInputTensorType("args_0", SIG_ENCODE)
                    val encDims = encInType.layout?.dimensions ?: emptyList()
                    val expFloats = encDims.fold(1, Int::times)
                        .coerceAtLeast(family.melBins * AudioMelFrontend.WHISPER_N_FRAMES)
                    val chLast = encDims.lastOrNull() == family.melBins

                    val eInBuf = model.createInputBuffer("args_0", SIG_ENCODE).also { rollback.add(it) }
                    val eOutBuf = model.createOutputBuffer("output_0", SIG_ENCODE).also { rollback.add(it) }

                    val decodeSpecs = listOf("args_0", "args_1", "args_2").map { name ->
                        val t = model.getInputTensorType(name, SIG_DECODE)
                        DecodeInputSpec(
                            name = name,
                            elementType = t.elementType,
                            dimensions = t.layout?.dimensions ?: emptyList()
                        )
                    }
                    val roles = resolveDecodeInputRoles(decodeSpecs)

                    val dEncBuf = model.createInputBuffer(roles.encoderKey, SIG_DECODE).also { rollback.add(it) }
                    val idsBuf = model.createInputBuffer(roles.tokensKey, SIG_DECODE).also { rollback.add(it) }
                    val mBuf = model.createInputBuffer(roles.maskKey, SIG_DECODE).also { rollback.add(it) }
                    val dOutBuf = model.createOutputBuffer("output_0", SIG_DECODE).also { rollback.add(it) }

                    val idsSpec = decodeSpecs.first { it.name == roles.tokensKey }
                    val maskSpec = decodeSpecs.first { it.name == roles.maskKey }
                    val nTokens = (idsSpec.dimensions.fold(1, Int::times)).coerceAtLeast(8)
                    val outLogitsTotal = model.getOutputTensorType("output_0", SIG_DECODE).layout?.dimensions?.fold(1, Int::times)
                        ?: (nTokens * family.vocabSize)
                    val logitsPerTok = (outLogitsTotal / nTokens).coerceAtLeast(family.vocabSize)

                    val maskElems = (maskSpec.dimensions.fold(1, Int::times)).coerceAtLeast(nTokens * nTokens)
                    val side = sqrt(maskElems.toDouble()).toInt().coerceAtLeast(1)
                    val mask = FloatArray(maskElems) { MASKED_OUT }
                    for (r in 0 until side) {
                        for (c in 0..r) {
                            val idx = r * side + c
                            if (idx < mask.size) mask[idx] = MASKED_IN
                        }
                    }
                    mBuf.writeFloat(mask)

                    InitBundle(
                        compiledModel = model,
                        activeBackendSummary = backendDesc,
                        encInBuf = eInBuf,
                        encOutBuf = eOutBuf,
                        decEncBuf = dEncBuf,
                        tokenIdsBuffer = idsBuf,
                        maskBuffer = mBuf,
                        decOutBuf = dOutBuf,
                        encInputMap = mapOf("args_0" to eInBuf),
                        encOutputMap = mapOf("output_0" to eOutBuf),
                        decInputMap = mapOf(
                            roles.encoderKey to dEncBuf,
                            roles.tokensKey to idsBuf,
                            roles.maskKey to mBuf
                        ),
                        decOutputMap = mapOf("output_0" to dOutBuf),
                        expectedMelFloats = expFloats,
                        melChannelsLast = chLast,
                        tokenElementType = idsSpec.elementType,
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
        encInBuf = bundle.encInBuf
        encOutBuf = bundle.encOutBuf
        decEncBuf = bundle.decEncBuf
        tokenIdsBuffer = bundle.tokenIdsBuffer
        maskBuffer = bundle.maskBuffer
        decOutBuf = bundle.decOutBuf
        encInputMap = bundle.encInputMap
        encOutputMap = bundle.encOutputMap
        decInputMap = bundle.decInputMap
        decOutputMap = bundle.decOutputMap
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
        cpuThreads: Int,
        xnnCacheDir: File,
        gpuCacheDir: File,
        cacheTag: String
    ): Pair<CompiledModel, String> {
        val profile = NpuHardwareManager.detectHardwareProfile()
        val aotTarget = AotCompileTarget.SttLiteRt(
            targetKey = "stt_${family.id}_${variant.id}",
            displayName = "${family.title} (${variant.shortLabel})",
            sourceFile = modelFile,
            precompiledSocLabel = null,
            cacheKeyPrefix = cacheTag,
            preferredGpuPrecision = CompiledModel.GpuOptions.Precision.FP32
        )
        val cachedAot = OnDeviceAotCompiler.resolveLiteRtAotCache(appContext, aotTarget)
        if (cachedAot?.first == AotArtifactKind.LITERT_NPU_AOT &&
            accelerator != HardwareAccelerator.CPU &&
            accelerator != HardwareAccelerator.GPU
        ) {
            try {
                val env = NpuHardwareManager.createLiteRtNpuEnvironment(
                    context = appContext,
                    isAotBinary = false,
                    profile = profile,
                    compilerCacheDir = cachedAot.second,
                    includePrepareLib = false
                )
                if (env != null) {
                    npuEnvironment = env
                    val npuOpts = CompiledModel.Options(setOf(Accelerator.NPU, Accelerator.CPU)).apply {
                        if (profile.vendor == NpuVendor.QUALCOMM_HEXAGON) {
                            qualcommOptions = CompiledModel.QualcommOptions(
                                htpPerformanceMode = CompiledModel.QualcommOptions.HtpPerformanceMode.HIGH_PERFORMANCE
                            )
                        }
                    }
                    val m = CompiledModel.create(modelFile.absolutePath, npuOpts, env)
                    return m to "NPU AoT (${profile.npuArchitecture})"
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Whisper cached NPU AoT load failed (${t.message}); cascading")
                runCatching { npuEnvironment?.close() }
                npuEnvironment = null
            }
        }
        if (cachedAot?.first == AotArtifactKind.LITERT_GPU_CACHE && accelerator != HardwareAccelerator.CPU) {
            try {
                val gpuOpts = CompiledModel.Options(Accelerator.GPU).apply {
                    gpuOptions = CompiledModel.GpuOptions(
                        precision = CompiledModel.GpuOptions.Precision.FP32,
                        serializationDir = cachedAot.second.absolutePath,
                        modelCacheKey = "${cacheTag}_gpu_aot",
                        serializeProgramCache = true
                    )
                }
                val m = CompiledModel.create(modelFile.absolutePath, gpuOpts)
                return m to "GPU OpenCL AoT"
            } catch (t: Throwable) {
                Log.w(TAG, "Whisper cached GPU AoT load failed (${t.message}); cascading")
            }
        }
        if (cachedAot?.first == AotArtifactKind.LITERT_XNNPACK_CACHE) {
            val cacheFile = File(cachedAot.second, "${cacheTag}_xnn.cache")
            if (cacheFile.isFile) {
                try {
                    val cpuOpts = CompiledModel.Options(Accelerator.CPU).apply {
                        cpuOptions = CompiledModel.CpuOptions(
                            numThreads = cpuThreads,
                            xnnPackFlags = null,
                            xnnPackWeightCachePath = cacheFile.absolutePath
                        )
                    }
                    val m = CompiledModel.create(modelFile.absolutePath, cpuOpts)
                    return m to "CPU XNNPACK AoT ($cpuThreads threads)"
                } catch (t: Throwable) {
                    Log.w(TAG, "Whisper cached XNNPACK AoT load failed (${t.message}); cascading")
                }
            }
        }

        // Dynamic-range int4/int8 Whisper LiteRT graphs have no NPU AOT binaries and fail/stall under JIT NPU.
        // CPU XNNPACK is validated and fast; GPU OpenCL FP32 is attempted only when GPU is explicitly selected.
        if (accelerator == HardwareAccelerator.GPU) {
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

        val xnnCache = File(xnnCacheDir, "$cacheTag.cache")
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
                val peakAbs = WhisperOnnxRecognizer.chunkPeakAbs(chunk)
                if (peakAbs >= SILENT_PEAK_THRESHOLD) {
                    val t = transcribeSingle30sChunk(chunk, peakAbs, autoLanguage, preferredLanguage)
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

    private fun transcribeSingle30sChunk(
        samples: FloatArray,
        peakAbs: Float,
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
        encInBuf.writeFloat(melForEncoder)
        compiledModel.run(encInputMap, encOutputMap, SIG_ENCODE)
        decEncBuf.writeFloat(encOutBuf.readFloat())
        maskBuffer.writeFloat(causalMask)

        val tokenIds = IntArray(numOfTokenIds) { tokenizer.eotId }
        tokenIds[0] = tokenizer.sotId

        var noSpeechProb = 0f
        val resolvedLangId: Int = if (autoLanguage) {
            writeTokens(tokenIds)
            compiledModel.run(decInputMap, decOutputMap, SIG_DECODE)
            val logits0 = decOutBuf.readFloat()
            noSpeechProb = tokenizer.computeNoSpeechProbability(logits0, 0, numOfLogitsPerToken)
            if (noSpeechProb >= 0.85f && peakAbs < 0.02f) {
                return ""
            }
            var bestId = tokenizer.languageTokenId("en") ?: 50_259
            var bestVal = Float.NEGATIVE_INFINITY
            for (langId in tokenizer.tokenIdToLanguage.keys) {
                if (langId < numOfLogitsPerToken && langId in logits0.indices) {
                    val v = logits0[langId]
                    if (v.isFinite() && v > bestVal) {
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
            compiledModel.run(decInputMap, decOutputMap, SIG_DECODE)
            val logits = decOutBuf.readFloat()
            val rowStart = pos * numOfLogitsPerToken
            if (rowStart >= logits.size) break

            val isFirstToken = (pos == 3)
            val bestToken = tokenizer.pickNextToken(
                logits = logits,
                rowOffset = rowStart,
                rowLen = numOfLogitsPerToken,
                isFirstToken = isFirstToken,
                suppressEotOnFirstToken = isFirstToken && peakAbs >= 0.008f && noSpeechProb < 0.70f
            )
            if (bestToken == tokenizer.eotId) break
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
                runCatching { encInBuf.close() }
                runCatching { encOutBuf.close() }
                runCatching { decEncBuf.close() }
                runCatching { tokenIdsBuffer.close() }
                runCatching { maskBuffer.close() }
                runCatching { decOutBuf.close() }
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
