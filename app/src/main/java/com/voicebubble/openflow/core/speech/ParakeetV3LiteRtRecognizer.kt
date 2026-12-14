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
import com.voicebubble.openflow.settings.ExynosAotSoc
import com.voicebubble.openflow.settings.HardwareAccelerator
import com.voicebubble.openflow.settings.ParakeetV3AotSoc
import com.voicebubble.openflow.settings.ParakeetV3Variant
import java.io.File
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * LiteRT backend for `litert-community/parakeet-tdt-0.6b-v3` (`nvidia/parakeet-tdt-0.6b-v3`, CC-BY-4.0):
 * - Runs AOT NPU binaries on Qualcomm Snapdragon Hexagon HTP, MediaTek Dimensity NeuroPilot, and
 *   Google Tensor TPU, or portable INT8 on JIT NPU / GPU OpenCL / XNNPACK ARM64 CPU.
 * - Exposes `encode`, stateless 4-token `decode`, and stateful single-token `decode_1` signatures
 *   over 5-second sliding windows with 2-second overlap and seam merging for arbitrary-length audio.
 */
class ParakeetV3LiteRtRecognizer(
    context: Context,
    modelDir: File,
    private val variant: ParakeetV3Variant,
    aotSoc: ParakeetV3AotSoc?,
    accelerator: HardwareAccelerator,
    lowMemoryPressure: Boolean
) : AutoCloseable {

    companion object {
        private const val TAG = "ParakeetV3LiteRt"
        private const val PORTABLE_I8_FILE = "parakeet_tdt_0.6b_v3_5s_i8_stateful.tflite"
        private const val TOKENIZER_FILE = "tokenizer.json"

        private const val SIG_ENCODE = "encode"
        private const val SIG_DECODE = "decode"
        private const val SIG_DECODE_1 = "decode_1"

        private const val BLANK_ID = ParakeetUltraDecoderUtils.BLANK_ID // 8192
        private const val NUM_DURATIONS = ParakeetUltraDecoderUtils.NUM_DURATIONS // 5
        private const val ENCODER_DIM = 1_024
        private const val WINDOW_SAMPLES_5S = 5 * AudioMelFrontend.SAMPLE_RATE // 80,000
        private const val OVERLAP_SAMPLES_2S = 2 * AudioMelFrontend.SAMPLE_RATE // 32,000
        private const val STRIDE_SAMPLES_3S = WINDOW_SAMPLES_5S - OVERLAP_SAMPLES_2S // 48,000
        private const val MIN_WINDOW_SAMPLES = 320
        private const val MAX_SYMBOLS_PER_STEP = 10

        private fun normalizeOverlapToken(raw: String): String {
            return raw.lowercase(Locale.ROOT).trim { !it.isLetterOrDigit() }
        }

        /**
         * Merges consecutive 5s sliding-window transcripts with 2s overlap by finding the longest
         * normalized suffix-prefix word overlap at each seam.
         */
        internal fun mergeOverlappingTranscripts(segments: List<String>): String {
            val nonEmpty = segments.map { it.trim() }.filter { it.isNotEmpty() }
            if (nonEmpty.isEmpty()) return ""
            if (nonEmpty.size == 1) return nonEmpty[0]

            val mergedWords = nonEmpty[0].split(Regex("\\s+")).toMutableList()
            for (sIdx in 1 until nonEmpty.size) {
                val nextWords = nonEmpty[sIdx].split(Regex("\\s+")).filter { it.isNotEmpty() }
                if (nextWords.isEmpty()) continue
                val maxK = minOf(12, mergedWords.size, nextWords.size)
                var bestOverlap = 0
                for (k in maxK downTo 1) {
                    var allMatch = true
                    for (offset in 0 until k) {
                        val a = mergedWords[mergedWords.size - k + offset]
                        val b = nextWords[offset]
                        if (k == 1) {
                            val na = normalizeOverlapToken(a)
                            val nb = normalizeOverlapToken(b)
                            if (na.isEmpty() || na != nb || na.length < 3) {
                                allMatch = false
                                break
                            }
                        } else {
                            val na = normalizeOverlapToken(a)
                            val nb = normalizeOverlapToken(b)
                            if (na.isEmpty() || na != nb) {
                                allMatch = false
                                break
                            }
                        }
                    }
                    if (allMatch) {
                        bestOverlap = k
                        break
                    }
                }
                for (j in bestOverlap until nextWords.size) {
                    mergedWords.add(nextWords[j])
                }
            }
            return mergedWords.joinToString(" ").trim()
        }
    }

    private val appContext = context.applicationContext

    @Volatile
    private var workerThread: Thread? = null
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "parakeet-v3-litert").apply {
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
    private val vocabulary: List<String>

    private val encIn: List<TensorBuffer>
    private val encOut: List<TensorBuffer>
    private val decIn: List<TensorBuffer>
    private val decOut: List<TensorBuffer>
    private val dec1In: List<TensorBuffer>?
    private val dec1Out: List<TensorBuffer>?

    private val expectedMelFloats: Int
    private val expectedMelFrames: Int
    private val melChannelsLast: Boolean
    private val encInElementType: TensorType.ElementType

    private val maxTimeIndex: Int
    private val numOfTokenIds: Int
    private val numOfLogitsPerToken: Int
    private val numOfStates: Int
    private val decTokenElementType: TensorType.ElementType
    private val dec1TokenElementType: TensorType.ElementType?

    private val statesBuffers: List<List<TensorBuffer>>
    private val zeroStates: FloatArray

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
        val dec1In: List<TensorBuffer>?,
        val dec1Out: List<TensorBuffer>?,
        val expectedMelFloats: Int,
        val expectedMelFrames: Int,
        val melChannelsLast: Boolean,
        val encInElementType: TensorType.ElementType,
        val maxTimeIndex: Int,
        val numOfTokenIds: Int,
        val numOfLogitsPerToken: Int,
        val numOfStates: Int,
        val decTokenElementType: TensorType.ElementType,
        val dec1TokenElementType: TensorType.ElementType?
    )

    init {
        val startMs = SystemClock.elapsedRealtime()
        val tokenizerFile = File(modelDir, TOKENIZER_FILE)
        require(tokenizerFile.isFile) {
            "Missing Parakeet V3 tokenizer file: ${tokenizerFile.absolutePath}"
        }
        vocabulary = ParakeetUltraDecoderUtils.parseTokenizerJson(tokenizerFile.readText())
        require(vocabulary.size >= BLANK_ID) {
            "Invalid Parakeet V3 tokenizer (${vocabulary.size} entries)"
        }

        val profile = NpuHardwareManager.detectHardwareProfile()
        val cpuThreads = if (lowMemoryPressure) {
            profile.recommendedCpuThreads.coerceAtMost(3)
        } else {
            profile.recommendedCpuThreads
        }
        val xnnCacheDir = File(appContext.cacheDir, "litert_npu_cache/parakeet_v3_xnn").apply { mkdirs() }
        val gpuCacheDir = File(appContext.cacheDir, "litert_npu_cache/parakeet_v3_gpu").apply { mkdirs() }

        val bundle = try {
            runOnLiteRtThread {
                val rollback = ArrayList<AutoCloseable>(8)
                try {
                    val (model, backendDesc) = loadCompiledModel(
                        modelDir = modelDir,
                        variant = variant,
                        aotSoc = aotSoc,
                        accelerator = accelerator,
                        lowMemoryPressure = lowMemoryPressure,
                        cpuThreads = cpuThreads,
                        profile = profile,
                        xnnCacheDir = xnnCacheDir,
                        gpuCacheDir = gpuCacheDir
                    )
                    rollback.add(model)

                    val eIn = model.createInputBuffers(SIG_ENCODE)
                    eIn.forEach { rollback.add(it) }
                    val eOut = model.createOutputBuffers(SIG_ENCODE)
                    eOut.forEach { rollback.add(it) }

                    val encInType = model.getInputTensorType("args_0", SIG_ENCODE)
                    val dims = encInType.layout?.dimensions ?: emptyList()
                    val expFloats = dims.fold(1, Int::times).coerceAtLeast(AudioMelFrontend.NEMO_MEL_BINS)
                    val chLast = dims.lastOrNull() == AudioMelFrontend.NEMO_MEL_BINS
                    val expFrames = (expFloats / AudioMelFrontend.NEMO_MEL_BINS).coerceAtLeast(1)

                    val dIn = model.createInputBuffers(SIG_DECODE)
                    dIn.forEach { rollback.add(it) }
                    val dOut = model.createOutputBuffers(SIG_DECODE)
                    dOut.forEach { rollback.add(it) }

                    val maxT = (model.getInputTensorType("args_0", SIG_DECODE).layout?.dimensions?.fold(1, Int::times)
                        ?: (ENCODER_DIM * 63)) / ENCODER_DIM
                    val nTokIds = (model.getInputTensorType("args_1", SIG_DECODE).layout?.dimensions?.fold(1, Int::times) ?: 4)
                        .coerceAtLeast(1)
                    val outLogitsTotal = model.getOutputTensorType("output_0", SIG_DECODE).layout?.dimensions?.fold(1, Int::times)
                        ?: (maxT * nTokIds * ParakeetUltraDecoderUtils.TOTAL_JOINT_LOGITS)
                    val logitsPerTok = (outLogitsTotal / nTokIds / maxT.coerceAtLeast(1))
                        .coerceAtLeast(BLANK_ID + NUM_DURATIONS)
                    val nStates = model.getInputTensorType("args_2", SIG_DECODE).layout?.dimensions?.fold(1, Int::times)
                        ?: (2 * 640)
                    val dTokType = model.getInputTensorType("args_1", SIG_DECODE).elementType

                    val d1In = runCatching { model.createInputBuffers(SIG_DECODE_1) }.getOrNull()
                    d1In?.forEach { rollback.add(it) }
                    val d1Out = if (d1In != null) runCatching { model.createOutputBuffers(SIG_DECODE_1) }.getOrNull() else null
                    d1Out?.forEach { rollback.add(it) }
                    val d1TokType = if (d1In != null && d1Out != null) {
                        runCatching { model.getInputTensorType("args_1", SIG_DECODE_1).elementType }.getOrNull()
                    } else {
                        null
                    }

                    InitBundle(
                        compiledModel = model,
                        activeBackendSummary = backendDesc,
                        encIn = eIn,
                        encOut = eOut,
                        decIn = dIn,
                        decOut = dOut,
                        dec1In = if (d1Out != null) d1In else null,
                        dec1Out = d1Out,
                        expectedMelFloats = expFloats,
                        expectedMelFrames = expFrames,
                        melChannelsLast = chLast,
                        encInElementType = encInType.elementType,
                        maxTimeIndex = maxT.coerceAtLeast(1),
                        numOfTokenIds = nTokIds,
                        numOfLogitsPerToken = logitsPerTok,
                        numOfStates = nStates.coerceAtLeast(1),
                        decTokenElementType = dTokType,
                        dec1TokenElementType = d1TokType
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
        dec1In = bundle.dec1In
        dec1Out = bundle.dec1Out
        expectedMelFloats = bundle.expectedMelFloats
        expectedMelFrames = bundle.expectedMelFrames
        melChannelsLast = bundle.melChannelsLast
        encInElementType = bundle.encInElementType
        maxTimeIndex = bundle.maxTimeIndex
        numOfTokenIds = bundle.numOfTokenIds
        numOfLogitsPerToken = bundle.numOfLogitsPerToken
        numOfStates = bundle.numOfStates
        decTokenElementType = bundle.decTokenElementType
        dec1TokenElementType = bundle.dec1TokenElementType
        statesBuffers = listOf(listOf(decIn[2], decIn[3]), listOf(decOut[1], decOut[2]))
        zeroStates = FloatArray(numOfStates)

        val elapsed = SystemClock.elapsedRealtime() - startMs
        DebugLogManager.logInfo(
            TAG,
            "Loaded Parakeet V3 LiteRT (${variant.id}, $activeBackendSummary) in ${elapsed}ms"
        )
    }

    private fun loadCompiledModel(
        modelDir: File,
        variant: ParakeetV3Variant,
        aotSoc: ParakeetV3AotSoc?,
        accelerator: HardwareAccelerator,
        lowMemoryPressure: Boolean,
        cpuThreads: Int,
        profile: NpuHardwareProfile,
        xnnCacheDir: File,
        gpuCacheDir: File
    ): Pair<CompiledModel, String> {
        val aotFile = aotSoc?.fileName?.let { File(modelDir, it) }?.takeIf { it.isFile }
        val exynosSoc = ExynosAotSoc.detectCurrentDevice()
        val exynosAotFile = exynosSoc?.parakeetV3CandidateFileNames
            ?.map { File(modelDir, it) }
            ?.firstOrNull { it.isFile }
        val portableFile = File(modelDir, PORTABLE_I8_FILE)

        fun createCpuModel(modelFile: File, cacheTag: String): CompiledModel {
            val cacheFile = File(xnnCacheDir, "$cacheTag.cache")
            val opts = CompiledModel.Options(Accelerator.CPU).apply {
                cpuOptions = CompiledModel.CpuOptions(
                    numThreads = cpuThreads,
                    xnnPackFlags = null,
                    xnnPackWeightCachePath = cacheFile.absolutePath
                )
            }
            return try {
                CompiledModel.create(modelFile.absolutePath, opts)
            } catch (t: Throwable) {
                runCatching { cacheFile.delete() }
                CompiledModel.create(
                    modelFile.absolutePath,
                    CompiledModel.Options(Accelerator.CPU).apply {
                        cpuOptions = CompiledModel.CpuOptions(numThreads = cpuThreads, xnnPackFlags = null)
                    }
                )
            }
        }

        if (variant == ParakeetV3Variant.LITERT_NPU && exynosAotFile != null && exynosSoc != null && aotFile == null) {
            try {
                val env = NpuHardwareManager.createLiteRtNpuEnvironment(appContext, isAotBinary = true, profile = profile)
                    ?: throw IllegalStateException("Exynos AI LiteCore ENN dispatch unavailable")
                npuEnvironment = env
                val opts = CompiledModel.Options(setOf(Accelerator.NPU, Accelerator.CPU))
                val model = CompiledModel.create(exynosAotFile.absolutePath, opts, env)
                return model to "NPU AOT (${exynosSoc.chipDisplayName} · Exynos LiteCore)"
            } catch (t: Throwable) {
                runCatching { npuEnvironment?.close() }
                npuEnvironment = null
                if (!portableFile.isFile) throw t
            }
        }

        if (variant == ParakeetV3Variant.LITERT_NPU && aotFile != null) {
            val env = NpuHardwareManager.createLiteRtNpuEnvironment(appContext, isAotBinary = true, profile = profile)
                ?: throw IllegalStateException("NPU dispatch runtime unavailable for ${aotSoc?.chipDisplayName ?: "SoC"}")
            npuEnvironment = env
            val opts = CompiledModel.Options(setOf(Accelerator.NPU, Accelerator.CPU)).apply {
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
            return try {
                val model = CompiledModel.create(aotFile.absolutePath, opts, env)
                model to "NPU AOT (${aotSoc?.chipDisplayName})"
            } catch (t: Throwable) {
                runCatching { npuEnvironment?.close() }
                npuEnvironment = null
                if (portableFile.isFile) {
                    createCpuModel(portableFile, "pv3_i8") to "CPU INT8 ($cpuThreads threads XNNPACK)"
                } else {
                    throw t
                }
            }
        }

        require(portableFile.isFile) { "Missing ${portableFile.name} in ${modelDir.absolutePath}" }

        val aotTarget = AotCompileTarget.SttLiteRt(
            targetKey = "stt_parakeet_v3_${variant.id}",
            displayName = "Parakeet V3 (${variant.shortLabel})",
            sourceFile = portableFile,
            precompiledSocLabel = null,
            cacheKeyPrefix = "parakeet_v3_i8",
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
                    val opts = CompiledModel.Options(setOf(Accelerator.NPU, Accelerator.CPU)).apply {
                        if (profile.vendor == NpuVendor.QUALCOMM_HEXAGON) {
                            qualcommOptions = CompiledModel.QualcommOptions(
                                htpPerformanceMode = CompiledModel.QualcommOptions.HtpPerformanceMode.HIGH_PERFORMANCE
                            )
                        }
                    }
                    val model = CompiledModel.create(portableFile.absolutePath, opts, env)
                    return model to "NPU AoT (${profile.npuArchitecture})"
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Parakeet V3 cached NPU AoT load failed (${t.message})")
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
                        modelCacheKey = "${aotTarget.cacheKeyPrefix}_gpu_aot",
                        serializeProgramCache = true
                    )
                }
                val model = CompiledModel.create(portableFile.absolutePath, gpuOpts)
                return model to "GPU OpenCL AoT"
            } catch (t: Throwable) {
                Log.w(TAG, "Parakeet V3 cached GPU AoT load failed (${t.message})")
            }
        }
        if (cachedAot?.first == AotArtifactKind.LITERT_XNNPACK_CACHE) {
            val cacheFile = File(cachedAot.second, "${aotTarget.cacheKeyPrefix}_xnn.cache")
            if (cacheFile.isFile) {
                try {
                    val opts = CompiledModel.Options(Accelerator.CPU).apply {
                        cpuOptions = CompiledModel.CpuOptions(
                            numThreads = cpuThreads,
                            xnnPackFlags = null,
                            xnnPackWeightCachePath = cacheFile.absolutePath
                        )
                    }
                    val model = CompiledModel.create(portableFile.absolutePath, opts)
                    return model to "CPU XNNPACK AoT ($cpuThreads threads)"
                } catch (t: Throwable) {
                    Log.w(TAG, "Parakeet V3 cached XNNPACK AoT load failed (${t.message})")
                }
            }
        }

        if (accelerator == HardwareAccelerator.NPU) {
            try {
                val env = NpuHardwareManager.createLiteRtNpuEnvironment(appContext, isAotBinary = false, profile = profile)
                if (env != null) {
                    npuEnvironment = env
                    val opts = CompiledModel.Options(setOf(Accelerator.NPU, Accelerator.CPU)).apply {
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
                    val model = CompiledModel.create(portableFile.absolutePath, opts, env)
                    return model to "NPU (${profile.npuArchitecture})"
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Parakeet V3 JIT NPU fallback (${t.message})")
                runCatching { npuEnvironment?.close() }
                npuEnvironment = null
            }
        }

        if (accelerator == HardwareAccelerator.GPU) {
            try {
                val gpuOpts = CompiledModel.Options(setOf(Accelerator.GPU, Accelerator.CPU)).apply {
                    gpuOptions = CompiledModel.GpuOptions(
                        precision = CompiledModel.GpuOptions.Precision.FP32,
                        constantTensorSharing = true,
                        serializationDir = gpuCacheDir.absolutePath,
                        modelCacheKey = "parakeet_v3_i8_gpu",
                        serializeProgramCache = true
                    )
                }
                val model = CompiledModel.create(portableFile.absolutePath, gpuOpts)
                return model to "GPU OpenCL + CPU"
            } catch (t: Throwable) {
                Log.w(TAG, "Parakeet V3 GPU fallback to CPU (${t.message})")
            }
        }

        val cpuModel = createCpuModel(portableFile, "pv3_i8")
        return cpuModel to "CPU INT8 ($cpuThreads threads XNNPACK)"
    }

    private fun writeTokenIds(buf: TensorBuffer, type: TensorType.ElementType?, ids: IntArray) {
        when (type) {
            TensorType.ElementType.INT64 -> buf.writeLong(LongArray(ids.size) { ids[it].toLong() })
            else -> buf.writeInt(ids)
        }
    }

    @Synchronized
    fun transcribe(samples: FloatArray, customVocabulary: List<String> = emptyList()): Transcription {
        check(!closed) { "ParakeetV3LiteRtRecognizer has been closed" }
        val durationSec = samples.size.toDouble() / AudioMelFrontend.SAMPLE_RATE.toDouble()
        if (samples.size < MIN_WINDOW_SAMPLES) {
            return Transcription(text = "", words = emptyList(), duration = durationSec)
        }

        // Quick RMS/peak silence guard
        var maxAbs = 0f
        for (i in samples.indices step 4) {
            val a = abs(samples[i])
            if (a > maxAbs) maxAbs = a
        }
        if (maxAbs < 0.002f) {
            return Transcription(text = "", words = emptyList(), duration = durationSec)
        }

        val segmentTexts = ArrayList<String>(4)
        runOnLiteRtThread {
            check(!closed) { "ParakeetV3LiteRtRecognizer has been closed" }
            if (samples.size <= WINDOW_SAMPLES_5S) {
                val t = transcribeWindow(samples, customVocabulary)
                if (t.isNotBlank()) segmentTexts.add(t)
            } else {
                var start = 0
                while (start < samples.size) {
                    val remaining = samples.size - start
                    if (remaining < MIN_WINDOW_SAMPLES) break
                    val len = min(WINDOW_SAMPLES_5S, remaining)
                    val slice = samples.copyOfRange(start, start + len)
                    val t = transcribeWindow(slice, customVocabulary)
                    if (t.isNotBlank()) segmentTexts.add(t)
                    if (start + len >= samples.size) break
                    start += STRIDE_SAMPLES_3S
                }
            }
        }

        val mergedText = mergeOverlappingTranscripts(segmentTexts)
        if (mergedText.isEmpty()) {
            return Transcription(text = "", words = emptyList(), duration = durationSec)
        }
        val rawWords = mergedText.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val wordDur = (durationSec / rawWords.size.coerceAtLeast(1)).coerceAtLeast(0.05)
        val timedWords = rawWords.mapIndexed { idx, w ->
            val st = (idx * wordDur).coerceAtMost(durationSec)
            val en = ((idx + 1) * wordDur).coerceAtLeast(st + 0.04).coerceAtMost(max(durationSec, st + 0.04))
            Word(w, st, en)
        }
        return Transcription(text = mergedText, words = timedWords, duration = durationSec)
    }

    private fun transcribeWindow(windowSamples: FloatArray, customVocabulary: List<String>): String {
        val (melFeatures, validFrames) = AudioMelFrontend.computeNemoLogMel(
            samples = windowSamples,
            targetFrames = expectedMelFrames,
            channelsLast = melChannelsLast
        )
        val encInputFloats = if (melFeatures.size == expectedMelFloats) {
            melFeatures
        } else {
            melFeatures.copyOf(expectedMelFloats)
        }
        when (encInElementType) {
            TensorType.ElementType.FLOAT -> encIn[0].writeFloat(encInputFloats)
            TensorType.ElementType.INT -> encIn[0].writeInt(IntArray(encInputFloats.size) { encInputFloats[it].toInt() })
            TensorType.ElementType.INT64 -> encIn[0].writeLong(LongArray(encInputFloats.size) { encInputFloats[it].toLong() })
            TensorType.ElementType.INT8 -> encIn[0].writeInt8(ByteArray(encInputFloats.size) { encInputFloats[it].toInt().toByte() })
            TensorType.ElementType.INT16 -> encIn[0].writeInt16(
                ShortArray(encInputFloats.size) {
                    encInputFloats[it].toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                }
            )
            TensorType.ElementType.BOOLEAN -> encIn[0].writeBoolean(BooleanArray(encInputFloats.size) { encInputFloats[it] > 0.5f })
        }
        compiledModel.run(encIn, encOut, SIG_ENCODE)

        var stateIdx = 0
        statesBuffers[stateIdx].forEach { it.writeFloat(zeroStates) }

        var inferenceSig = SIG_DECODE
        var numInferenceTokenIds = numOfTokenIds
        var tokenIdsBuffer = decIn[1]
        var tokenElementType: TensorType.ElementType? = decTokenElementType
        var inferenceTokenIds = IntArray(numOfTokenIds).apply { this[0] = BLANK_ID }
        var logitsBuffer = decOut[0]

        val hasDecode1 = dec1In != null && dec1Out != null
        val vocabLimit = (numOfLogitsPerToken - NUM_DURATIONS).coerceAtLeast(1)
        val effectiveMaxTime = if (windowSamples.size >= WINDOW_SAMPLES_5S - 1_600) {
            maxTimeIndex
        } else {
            min(maxTimeIndex, ((validFrames + 7) / 8 + 3).coerceAtLeast(2))
        }

        val emittedTokens = ArrayList<Pair<Int, Int>>(32)
        var tokenIndex = 0
        var timeIndex = 0
        var sameFrameEmissions = 0
        var guardIterations = 0
        val maxGuardIterations = effectiveMaxTime * (MAX_SYMBOLS_PER_STEP + 2)

        while (timeIndex < effectiveMaxTime && guardIterations < maxGuardIterations) {
            guardIterations++
            writeTokenIds(tokenIdsBuffer, tokenElementType, inferenceTokenIds)

            val runIn = ArrayList<TensorBuffer>(encOut.size + 3).apply {
                addAll(encOut)
                add(tokenIdsBuffer)
                addAll(statesBuffers[stateIdx])
            }
            val runOut = ArrayList<TensorBuffer>(3).apply {
                add(logitsBuffer)
                addAll(statesBuffers[1 - stateIdx])
            }
            compiledModel.run(runIn, runOut, inferenceSig)

            val logits = logitsBuffer.readFloat()
            val frameBase = timeIndex * numInferenceTokenIds * numOfLogitsPerToken
            val tokStart = frameBase + tokenIndex * numOfLogitsPerToken
            if (tokStart + numOfLogitsPerToken > logits.size) break

            val tokenId = ParakeetUltraDecoderUtils.argmaxRange(logits, tokStart, vocabLimit)
            val duration = ParakeetUltraDecoderUtils.argmaxRange(logits, tokStart + vocabLimit, NUM_DURATIONS)

            if (tokenId != BLANK_ID) {
                emittedTokens.add(tokenId to timeIndex)
                if (numInferenceTokenIds > 1) {
                    tokenIndex++
                    if (tokenIndex >= numInferenceTokenIds) {
                        if (hasDecode1) {
                            inferenceSig = SIG_DECODE_1
                            numInferenceTokenIds = 1
                            tokenIdsBuffer = dec1In!![1]
                            tokenElementType = dec1TokenElementType
                            inferenceTokenIds = IntArray(1)
                            logitsBuffer = dec1Out!![0]
                            tokenIndex = 0
                        } else {
                            break
                        }
                    }
                }
                inferenceTokenIds[tokenIndex] = tokenId
                if (numInferenceTokenIds == 1) {
                    // Swap LSTM states ONLY on non-blank emissions
                    stateIdx = 1 - stateIdx
                }
            }

            if (duration == 0 && tokenId == BLANK_ID) {
                timeIndex++
                sameFrameEmissions = 0
            } else if (duration == 0 && tokenId != BLANK_ID) {
                sameFrameEmissions++
                if (sameFrameEmissions >= MAX_SYMBOLS_PER_STEP) {
                    timeIndex++
                    sameFrameEmissions = 0
                }
            } else {
                timeIndex += duration
                sameFrameEmissions = 0
            }
        }

        val timed = ParakeetUltraDecoderUtils.buildTimedTranscription(
            tokenFrames = emittedTokens,
            vocabulary = vocabulary,
            sampleCount = windowSamples.size
        )
        return if (customVocabulary.isNotEmpty()) {
            timed.text // Custom vocabulary post-normalization runs in SmartPipeline
        } else {
            timed.text
        }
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
                dec1In?.forEach { runCatching { it.close() } }
                dec1Out?.forEach { runCatching { it.close() } }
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
