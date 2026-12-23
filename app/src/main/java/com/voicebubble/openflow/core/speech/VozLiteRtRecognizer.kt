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
import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.Environment
import com.google.ai.edge.litert.TensorBuffer
import com.voicebubble.openflow.core.debug.DebugLogManager
import com.voicebubble.openflow.settings.HardwareAccelerator
import org.json.JSONArray
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min

/**
 * Pure, JVM-testable tensor packing, mask construction, IEEE-754 binary16 embedding lookup,
 * and multi-window overlap merging helpers for `desert-ant-labs/voz@v0.4.0` LiteRT graphs.
 */
object VozLiteRtDecoderUtils {
    const val SAMPLE_RATE = 16_000
    const val WINDOW_SAMPLES = 240_000
    const val LEFT_PAD_SAMPLES = 256
    const val HOP_LENGTH = 160
    const val N_ROWS = 1_503
    const val VALID_FRAMES = 1_500
    const val N_MELS = 128
    const val ENC_FRAMES = 188
    const val PRED_HIDDEN = 640
    const val PRED_STATE_SIZE = 1_280 // 2 LSTM layers * 640 hidden
    const val VOCAB_SIZE = 8_192
    const val BLANK_IDX = 8_192
    const val TOTAL_LOGITS = 8_198 // 8192 vocab + 1 blank + 5 durations
    const val NUM_DURATIONS = 5
    const val MAX_SYMBOLS_PER_STEP = 10
    const val STRIDE_ENC_FRAMES = 168
    const val OVERLAP_ENC_FRAMES = ENC_FRAMES - STRIDE_ENC_FRAMES // 20 frames (1.60 s)
    const val STRIDE_SAMPLES = STRIDE_ENC_FRAMES * 1_280 // 215,040 samples (exact 80ms grid)
    const val MIN_WINDOW_SAMPLES = 320
    const val KEY_BIAS_MASKED_VALUE = -10_000.0f
    const val MIN_EMBEDDING_BYTES = (BLANK_IDX + 1) * PRED_HIDDEN * 2 // 10,487,040 B

    /**
     * Packs `[offset, offset + validSamples)` mono 16 kHz PCM into `[1, 160, 1, 1503]` row-major
     * NCHW order with `LEFT_PAD_SAMPLES` (256) leading zeros to match `mel.tflite`'s Conv2d STFT.
     */
    fun packAudioRows(
        samples: FloatArray,
        offset: Int,
        validSamples: Int,
        outAudioRows: FloatArray
    ) {
        require(outAudioRows.size >= HOP_LENGTH * N_ROWS) {
            "outAudioRows must hold at least ${HOP_LENGTH * N_ROWS} floats"
        }
        val clampedValid = validSamples.coerceIn(0, (samples.size - offset).coerceAtLeast(0))
        for (col in 0 until N_ROWS) {
            val baseSrc = col * HOP_LENGTH - LEFT_PAD_SAMPLES
            for (c in 0 until HOP_LENGTH) {
                val srcIdx = baseSrc + c
                outAudioRows[c * N_ROWS + col] = if (srcIdx in 0 until clampedValid) {
                    samples[offset + srcIdx]
                } else {
                    0f
                }
            }
        }
    }

    /**
     * Computes valid mel frames clamped to `[2, VALID_FRAMES]` so Bessel variance (`n - 1`) in
     * `mel.tflite` never divides by zero.
     */
    fun computeValidMelFrames(validSamples: Int): Int {
        if (validSamples <= 0) return 2
        return ((validSamples / HOP_LENGTH) + 1).coerceIn(2, VALID_FRAMES)
    }

    fun computeValidEncFrames(validMelFrames: Int): Int {
        if (validMelFrames <= 0) return 1
        return ((validMelFrames + 7) / 8).coerceIn(1, ENC_FRAMES)
    }

    fun buildMelMask(validMelFrames: Int, outMelMask: FloatArray) {
        require(outMelMask.size >= VALID_FRAMES) { "outMelMask must hold at least $VALID_FRAMES floats" }
        val limit = validMelFrames.coerceIn(0, VALID_FRAMES)
        for (i in 0 until limit) outMelMask[i] = 1.0f
        for (i in limit until VALID_FRAMES) outMelMask[i] = 0.0f
    }

    fun buildEncoderMasks(
        validEncFrames: Int,
        outKeyBias: FloatArray,
        outPadMask: FloatArray
    ) {
        require(outKeyBias.size >= ENC_FRAMES) { "outKeyBias must hold at least $ENC_FRAMES floats" }
        require(outPadMask.size >= ENC_FRAMES) { "outPadMask must hold at least $ENC_FRAMES floats" }
        val limit = validEncFrames.coerceIn(0, ENC_FRAMES)
        for (i in 0 until limit) {
            outKeyBias[i] = 0.0f
            outPadMask[i] = 1.0f
        }
        for (i in limit until ENC_FRAMES) {
            outKeyBias[i] = KEY_BIAS_MASKED_VALUE
            outPadMask[i] = 0.0f
        }
    }

    /**
     * Exact IEEE-754 binary16 (uint16 bit pattern) to binary32 [Float] conversion.
     */
    fun fp16ToFloat(bits: Int): Float {
        val h = bits and 0xFFFF
        val sign = (h and 0x8000) shl 16
        val exp = (h ushr 10) and 0x1F
        val mant = h and 0x03FF
        return when {
            exp == 0 -> {
                if (mant == 0) {
                    Float.fromBits(sign)
                } else {
                    var e = -14
                    var m = mant
                    while ((m and 0x0400) == 0) {
                        m = m shl 1
                        e--
                    }
                    m = m and 0x03FF
                    Float.fromBits(sign or ((e + 127) shl 23) or (m shl 13))
                }
            }
            exp == 31 -> Float.fromBits(sign or 0x7F800000 or (mant shl 13))
            else -> Float.fromBits(sign or ((exp - 15 + 127) shl 23) or (mant shl 13))
        }
    }

    fun decodeEmbeddingRow(
        embeddingBytes: ByteArray,
        tokenId: Int,
        outEmbed: FloatArray
    ) {
        require(outEmbed.size >= PRED_HIDDEN) { "outEmbed must hold at least $PRED_HIDDEN floats" }
        val safeRow = tokenId.coerceIn(0, BLANK_IDX)
        val rowByteOffset = safeRow * PRED_HIDDEN * 2
        require(rowByteOffset + PRED_HIDDEN * 2 <= embeddingBytes.size) {
            "embedding.f16 truncated for tokenId=$safeRow"
        }
        for (i in 0 until PRED_HIDDEN) {
            val byteIdx = rowByteOffset + i * 2
            val lo = embeddingBytes[byteIdx].toInt() and 0xFF
            val hi = embeddingBytes[byteIdx + 1].toInt() and 0xFF
            outEmbed[i] = fp16ToFloat(lo or (hi shl 8))
        }
    }

    fun parseVocabJsonArray(jsonText: String): List<String> {
        if (jsonText.isBlank()) return emptyList()
        return try {
            val array = JSONArray(jsonText)
            List(array.length()) { idx -> array.optString(idx, "") }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    /**
     * Merges token `(tokenId, localFrame)` lists from overlapping 15 s windows by cutting each seam
     * at its exact overlap midpoint (`windowIndex * strideFrames + overlapFrames / 2`).
     */
    fun mergeWindowTokenFrames(
        windows: List<List<Pair<Int, Int>>>,
        strideFrames: Int = STRIDE_ENC_FRAMES,
        overlapFrames: Int = OVERLAP_ENC_FRAMES
    ): List<Pair<Int, Int>> {
        if (windows.isEmpty()) return emptyList()
        if (windows.size == 1) return windows[0]
        val halfOverlap = overlapFrames / 2
        val merged = ArrayList<Pair<Int, Int>>(windows.sumOf { it.size })
        for (wIdx in windows.indices) {
            val baseFrame = wIdx * strideFrames
            val minGlobalFrame = if (wIdx == 0) Int.MIN_VALUE else baseFrame + halfOverlap
            val maxGlobalFrameExclusive = if (wIdx == windows.lastIndex) {
                Int.MAX_VALUE
            } else {
                (wIdx + 1) * strideFrames + halfOverlap
            }
            for ((tokenId, localFrame) in windows[wIdx]) {
                val globalFrame = baseFrame + localFrame
                if (globalFrame in minGlobalFrame until maxGlobalFrameExclusive) {
                    merged.add(tokenId to globalFrame)
                }
            }
        }
        return merged
    }
}

/**
 * LiteRT 2.4.2 backend for `desert-ant-labs/voz@v0.4.0` (`mel.tflite`, `encoder.tflite`,
 * `decoder.tflite`, `embedding.f16`, `vocab.json`).
 *
 * Supports true on-device AoT compilation via [OnDeviceAotCompiler] (`stt_voz_litert_fp16`) and
 * persistent compilation caches stored under `noBackupFilesDir`:
 * - LiteRT NPU AoT (`litert_npu/`)
 * - GPU OpenCL serialized program cache (`litert_gpu/` / `litert_persistent_cache/voz_litert_fp16/gpu/`)
 * - XNNPACK packed weight caches (`mel_xnn.cache`, `enc_f16_xnn.cache`, `dec_xnn.cache`)
 */
class VozLiteRtRecognizer(
    context: Context,
    modelDir: File,
    accelerator: HardwareAccelerator,
    lowMemoryPressure: Boolean
) : AutoCloseable {

    companion object {
        private const val TAG = "VozLiteRtRecognizer"
        private const val SIG_DEFAULT = "serving_default"
        private const val MEL_FILE = "mel.tflite"
        private const val ENCODER_FILE = "encoder.tflite"
        private const val DECODER_FILE = "decoder.tflite"
        private const val EMBEDDING_FILE = "embedding.f16"
        private const val VOCAB_FILE = "vocab.json"
        private const val AOT_TARGET_KEY = "stt_voz_litert_fp16"
        private const val CACHE_KEY_PREFIX = "voz_litert_f16"
    }

    private val appContext = context.applicationContext

    @Volatile
    private var workerThread: Thread? = null
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "voz-litert").apply {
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
    private val melModel: CompiledModel
    private val encoderModel: CompiledModel
    private val decoderModel: CompiledModel
    private val vocabulary: List<String>
    private val embeddingBytes: ByteArray

    private val melIn: List<TensorBuffer>
    private val melOut: List<TensorBuffer>
    private val encIn: List<TensorBuffer>
    private val encOut: List<TensorBuffer>
    private val decIn: List<TensorBuffer>
    private val decOut: List<TensorBuffer>
    private val activeSignatureMel: String
    private val activeSignatureEnc: String
    private val activeSignatureDec: String

    // Reusable scratch buffers to eliminate per-window GC pressure
    private val audioRowsBuf = FloatArray(VozLiteRtDecoderUtils.HOP_LENGTH * VozLiteRtDecoderUtils.N_ROWS)
    private val melMaskBuf = FloatArray(VozLiteRtDecoderUtils.VALID_FRAMES)
    private val keyBiasBuf = FloatArray(VozLiteRtDecoderUtils.ENC_FRAMES)
    private val padMaskBuf = FloatArray(VozLiteRtDecoderUtils.ENC_FRAMES)
    private val encStepBuf = FloatArray(VozLiteRtDecoderUtils.PRED_HIDDEN)
    private val embedBuf = FloatArray(VozLiteRtDecoderUtils.PRED_HIDDEN)
    private val hBuf = FloatArray(VozLiteRtDecoderUtils.PRED_STATE_SIZE)
    private val cBuf = FloatArray(VozLiteRtDecoderUtils.PRED_STATE_SIZE)

    @Volatile
    private var closed = false

    val activeBackendSummary: String

    private class InitBundle(
        val melModel: CompiledModel,
        val encoderModel: CompiledModel,
        val decoderModel: CompiledModel,
        val activeBackendSummary: String,
        val melIn: List<TensorBuffer>,
        val melOut: List<TensorBuffer>,
        val encIn: List<TensorBuffer>,
        val encOut: List<TensorBuffer>,
        val decIn: List<TensorBuffer>,
        val decOut: List<TensorBuffer>,
        val sigMel: String,
        val sigEnc: String,
        val sigDec: String
    )

    init {
        val startMs = SystemClock.elapsedRealtime()
        val melFile = File(modelDir, MEL_FILE)
        val encFile = File(modelDir, ENCODER_FILE)
        val decFile = File(modelDir, DECODER_FILE)
        val embFile = File(modelDir, EMBEDDING_FILE)
        val vocabFile = File(modelDir, VOCAB_FILE)
        require(melFile.isFile && encFile.isFile && decFile.isFile && embFile.isFile && vocabFile.isFile) {
            "Missing Voz FP16 LiteRT files in ${modelDir.absolutePath}"
        }

        vocabulary = VozLiteRtDecoderUtils.parseVocabJsonArray(vocabFile.readText())
        require(vocabulary.size >= VozLiteRtDecoderUtils.VOCAB_SIZE) {
            "Invalid Voz vocab.json (${vocabulary.size} entries)"
        }
        embeddingBytes = embFile.readBytes()
        require(embeddingBytes.size >= VozLiteRtDecoderUtils.MIN_EMBEDDING_BYTES) {
            "Invalid Voz embedding.f16 (${embeddingBytes.size} B)"
        }

        val profile = NpuHardwareManager.detectHardwareProfile()
        val cpuThreads = if (lowMemoryPressure) {
            profile.recommendedCpuThreads.coerceAtMost(3)
        } else {
            profile.recommendedCpuThreads
        }

        val persistentBase = NpuHardwareManager.persistentLiteRtCacheDir(appContext, "voz_litert_fp16")
        val xnnCacheDir = File(persistentBase, "xnn").apply { mkdirs() }
        val gpuCacheDir = File(persistentBase, "gpu").apply { mkdirs() }

        fun cpuOptions(threads: Int, weightCacheFile: File?): CompiledModel.Options {
            return CompiledModel.Options(Accelerator.CPU).apply {
                cpuOptions = CompiledModel.CpuOptions(
                    numThreads = threads,
                    xnnPackFlags = null,
                    xnnPackWeightCachePath = weightCacheFile?.absolutePath
                )
            }
        }

        fun createCpuWithSafeCache(file: File, threads: Int, cacheFile: File): CompiledModel {
            return try {
                CompiledModel.create(file.absolutePath, cpuOptions(threads, cacheFile))
            } catch (t: Throwable) {
                Log.w(TAG, "XNNPACK weight cache failed for ${file.name} (${t.message}); retrying without cache")
                runCatching { cacheFile.delete() }
                CompiledModel.create(file.absolutePath, cpuOptions(threads, weightCacheFile = null))
            }
        }

        val bundle = try {
            runOnLiteRtThread {
                val rollback = ArrayList<AutoCloseable>(16)
                try {
                    val mModel = createCpuWithSafeCache(
                        melFile,
                        threads = 2,
                        cacheFile = File(xnnCacheDir, "mel_xnn.cache")
                    ).also { rollback.add(it) }

                    val dModel = createCpuWithSafeCache(
                        decFile,
                        threads = 1,
                        cacheFile = File(xnnCacheDir, "dec_xnn.cache")
                    ).also { rollback.add(it) }

                    val (eModel, backendDesc) = loadEncoder(
                        encFile = encFile,
                        accelerator = accelerator,
                        lowMemoryPressure = lowMemoryPressure,
                        cpuThreads = cpuThreads,
                        profile = profile,
                        xnnCacheDir = xnnCacheDir,
                        gpuCacheDir = gpuCacheDir,
                        cpuFactory = { file, threads, cacheFile ->
                            createCpuWithSafeCache(file, threads, cacheFile)
                        }
                    )
                    rollback.add(eModel)

                    val (sigMel, mIn, mOut) = bindOrderedBuffers(
                        model = mModel,
                        inNames = listOf("args_0", "args_1"),
                        outNames = listOf("output_0"),
                        rollback = rollback
                    )
                    val (sigEnc, eIn, eOut) = bindOrderedBuffers(
                        model = eModel,
                        inNames = listOf("args_0", "args_1", "args_2"),
                        outNames = listOf("output_0"),
                        rollback = rollback
                    )
                    val (sigDec, dIn, dOut) = bindOrderedBuffers(
                        model = dModel,
                        inNames = listOf("args_0", "args_1", "args_2", "args_3"),
                        outNames = listOf("output_0", "output_1", "output_2"),
                        rollback = rollback
                    )

                    InitBundle(
                        melModel = mModel,
                        encoderModel = eModel,
                        decoderModel = dModel,
                        activeBackendSummary = backendDesc,
                        melIn = mIn,
                        melOut = mOut,
                        encIn = eIn,
                        encOut = eOut,
                        decIn = dIn,
                        decOut = dOut,
                        sigMel = sigMel,
                        sigEnc = sigEnc,
                        sigDec = sigDec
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

        melModel = bundle.melModel
        encoderModel = bundle.encoderModel
        decoderModel = bundle.decoderModel
        activeBackendSummary = bundle.activeBackendSummary
        melIn = bundle.melIn
        melOut = bundle.melOut
        encIn = bundle.encIn
        encOut = bundle.encOut
        decIn = bundle.decIn
        decOut = bundle.decOut
        activeSignatureMel = bundle.sigMel
        activeSignatureEnc = bundle.sigEnc
        activeSignatureDec = bundle.sigDec

        val loadMs = SystemClock.elapsedRealtime() - startMs
        DebugLogManager.logInfo(TAG, "Loaded Voz FP16 LiteRT ($activeBackendSummary) in ${loadMs}ms")
    }

    private fun bindOrderedBuffers(
        model: CompiledModel,
        inNames: List<String>,
        outNames: List<String>,
        rollback: MutableList<AutoCloseable>
    ): Triple<String, List<TensorBuffer>, List<TensorBuffer>> {
        val signatures = listOf(SIG_DEFAULT, "")
        var lastError: Throwable? = null
        for (sig in signatures) {
            val ins = ArrayList<TensorBuffer>(inNames.size)
            val outs = ArrayList<TensorBuffer>(outNames.size)
            try {
                for (name in inNames) {
                    ins.add(model.createInputBuffer(name, sig))
                }
                for (name in outNames) {
                    outs.add(model.createOutputBuffer(name, sig))
                }
                ins.forEach { rollback.add(it) }
                outs.forEach { rollback.add(it) }
                return Triple(sig, ins, outs)
            } catch (t: Throwable) {
                ins.forEach { runCatching { it.close() } }
                outs.forEach { runCatching { it.close() } }
                lastError = t
            }
        }
        // Final positional fallback
        val posIns = model.createInputBuffers(SIG_DEFAULT).also { list -> list.forEach { rollback.add(it) } }
        val posOuts = model.createOutputBuffers(SIG_DEFAULT).also { list -> list.forEach { rollback.add(it) } }
        if (posIns.size == inNames.size && posOuts.size == outNames.size) {
            return Triple(SIG_DEFAULT, posIns, posOuts)
        }
        throw IllegalStateException("Failed to bind Voz LiteRT buffers for ${inNames.joinToString()}", lastError)
    }

    private fun loadEncoder(
        encFile: File,
        accelerator: HardwareAccelerator,
        lowMemoryPressure: Boolean,
        cpuThreads: Int,
        profile: NpuHardwareProfile,
        xnnCacheDir: File,
        gpuCacheDir: File,
        cpuFactory: (File, Int, File) -> CompiledModel
    ): Pair<CompiledModel, String> {
        val aotTarget = AotCompileTarget.SttLiteRt(
            targetKey = AOT_TARGET_KEY,
            displayName = "Voz (FP16 LiteRT)",
            sourceFile = encFile,
            precompiledSocLabel = null,
            cacheKeyPrefix = CACHE_KEY_PREFIX,
            preferredGpuPrecision = CompiledModel.GpuOptions.Precision.FP16
        )
        val cachedAot = OnDeviceAotCompiler.resolveLiteRtAotCache(appContext, aotTarget)

        // 1. User-compiled AoT cache (NPU AoT, GPU OpenCL AoT, or CPU XNNPACK AoT)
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
                    includePrepareLib = true
                )
                if (env != null) {
                    npuEnvironment = env
                    val npuOptions = CompiledModel.Options(setOf(Accelerator.NPU, Accelerator.CPU)).apply {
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
                    val model = CompiledModel.create(encFile.absolutePath, npuOptions, env)
                    return model to "NPU AoT (${profile.npuArchitecture})"
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Cached Voz NPU AoT load failed (${t.message}); cascading")
                runCatching { npuEnvironment?.close() }
                npuEnvironment = null
            }
        }

        if (cachedAot?.first == AotArtifactKind.LITERT_GPU_CACHE &&
            accelerator != HardwareAccelerator.CPU
        ) {
            try {
                val gpuOpts = CompiledModel.Options(Accelerator.GPU).apply {
                    gpuOptions = CompiledModel.GpuOptions(
                        precision = CompiledModel.GpuOptions.Precision.FP16,
                        serializationDir = cachedAot.second.absolutePath,
                        modelCacheKey = "${CACHE_KEY_PREFIX}_gpu_aot",
                        serializeProgramCache = true
                    )
                }
                val model = CompiledModel.create(encFile.absolutePath, gpuOpts)
                return model to "GPU OpenCL AoT (FP16)"
            } catch (t: Throwable) {
                Log.w(TAG, "Cached Voz GPU AoT load failed (${t.message}); cascading")
            }
        }

        if (cachedAot?.first == AotArtifactKind.LITERT_CPU_CACHE) {
            val cacheFile = File(cachedAot.second, "${CACHE_KEY_PREFIX}_xnn.cache")
            val model = cpuFactory(encFile, cpuThreads, cacheFile)
            return model to "CPU XNNPACK AoT ($cpuThreads threads)"
        }

        // 2. Auto GPU OpenCL with persistent serialized program cache
        if (accelerator != HardwareAccelerator.CPU) {
            try {
                val gpuCachedOpts = CompiledModel.Options(Accelerator.GPU).apply {
                    gpuOptions = CompiledModel.GpuOptions(
                        precision = CompiledModel.GpuOptions.Precision.FP16,
                        serializationDir = gpuCacheDir.absolutePath,
                        modelCacheKey = "${CACHE_KEY_PREFIX}_gpu_auto",
                        serializeProgramCache = true
                    )
                }
                val model = CompiledModel.create(encFile.absolutePath, gpuCachedOpts)
                return model to "GPU OpenCL FP16 (Cached)"
            } catch (cachedErr: Throwable) {
                Log.w(TAG, "Voz GPU cached load failed (${cachedErr.message}); retrying without cache")
                try {
                    val gpuPlainOpts = CompiledModel.Options(Accelerator.GPU).apply {
                        gpuOptions = CompiledModel.GpuOptions(
                            precision = CompiledModel.GpuOptions.Precision.FP16
                        )
                    }
                    val model = CompiledModel.create(encFile.absolutePath, gpuPlainOpts)
                    return model to "GPU OpenCL FP16"
                } catch (plainErr: Throwable) {
                    Log.w(TAG, "Voz GPU OpenCL failed (${plainErr.message}); falling back to CPU XNNPACK")
                }
            }
        }

        // 3. Persistent CPU XNNPACK weight cache
        val cpuCacheFile = File(xnnCacheDir, "enc_f16_xnn.cache")
        val cpuModel = cpuFactory(encFile, cpuThreads, cpuCacheFile)
        return cpuModel to "CPU FP16 ($cpuThreads threads XNNPACK Cached)"
    }

    @Synchronized
    fun transcribe(samples: FloatArray, customVocabulary: List<String> = emptyList()): Transcription {
        check(!closed) { "VozLiteRtRecognizer has been closed" }
        val durationSec = samples.size.toDouble() / VozLiteRtDecoderUtils.SAMPLE_RATE.toDouble()
        if (samples.size < VozLiteRtDecoderUtils.MIN_WINDOW_SAMPLES) {
            return Transcription(text = "", words = emptyList(), duration = durationSec)
        }

        val windowTokens = runOnLiteRtThread {
            check(!closed) { "VozLiteRtRecognizer has been closed" }
            val perWindow = ArrayList<List<Pair<Int, Int>>>(1 + samples.size / VozLiteRtDecoderUtils.STRIDE_SAMPLES)
            var start = 0
            while (start < samples.size) {
                val valid = min(VozLiteRtDecoderUtils.WINDOW_SAMPLES, samples.size - start)
                if (valid >= VozLiteRtDecoderUtils.MIN_WINDOW_SAMPLES) {
                    perWindow.add(transcribeWindow(samples, start, valid))
                }
                if (start + VozLiteRtDecoderUtils.WINDOW_SAMPLES >= samples.size) break
                start += VozLiteRtDecoderUtils.STRIDE_SAMPLES
            }
            perWindow
        }

        val merged = VozLiteRtDecoderUtils.mergeWindowTokenFrames(windowTokens)
        val raw = ParakeetUltraDecoderUtils.buildTimedTranscription(
            tokenFrames = merged,
            vocabulary = vocabulary,
            sampleCount = samples.size
        )
        if (customVocabulary.isEmpty() || raw.words.isEmpty()) return raw
        return raw.copy(
            text = applyCustomVocabulary(raw.text, customVocabulary),
            words = raw.words.map { word ->
                word.copy(text = biasWordWithCustomVocabulary(word.text, customVocabulary))
            }
        )
    }

    private fun transcribeWindow(
        samples: FloatArray,
        offset: Int,
        validSamples: Int
    ): List<Pair<Int, Int>> {
        val validMelFrames = VozLiteRtDecoderUtils.computeValidMelFrames(validSamples)
        val validEncFrames = VozLiteRtDecoderUtils.computeValidEncFrames(validMelFrames)

        VozLiteRtDecoderUtils.packAudioRows(samples, offset, validSamples, audioRowsBuf)
        VozLiteRtDecoderUtils.buildMelMask(validMelFrames, melMaskBuf)
        VozLiteRtDecoderUtils.buildEncoderMasks(validEncFrames, keyBiasBuf, padMaskBuf)

        melIn[0].writeFloat(audioRowsBuf)
        melIn[1].writeFloat(melMaskBuf)
        if (activeSignatureMel.isNotEmpty()) {
            melModel.run(melIn, melOut, activeSignatureMel)
        } else {
            melModel.run(melIn, melOut)
        }
        val melFeatures = melOut[0].readFloat()

        encIn[0].writeFloat(melFeatures)
        encIn[1].writeFloat(keyBiasBuf)
        encIn[2].writeFloat(padMaskBuf)
        if (activeSignatureEnc.isNotEmpty()) {
            encoderModel.run(encIn, encOut, activeSignatureEnc)
        } else {
            encoderModel.run(encIn, encOut)
        }
        val encFeatures = encOut[0].readFloat() // [1, 640, 1, 188] channel-first

        hBuf.fill(0f)
        cBuf.fill(0f)
        var lastToken = VozLiteRtDecoderUtils.BLANK_IDX
        var t = 0
        var symbolsOnStep = 0
        val emitted = ArrayList<Pair<Int, Int>>(32)

        while (t < validEncFrames) {
            VozLiteRtDecoderUtils.decodeEmbeddingRow(embeddingBytes, lastToken, embedBuf)
            for (d in 0 until VozLiteRtDecoderUtils.PRED_HIDDEN) {
                encStepBuf[d] = encFeatures[d * VozLiteRtDecoderUtils.ENC_FRAMES + t]
            }

            decIn[0].writeFloat(embedBuf)
            decIn[1].writeFloat(hBuf)
            decIn[2].writeFloat(cBuf)
            decIn[3].writeFloat(encStepBuf)
            if (activeSignatureDec.isNotEmpty()) {
                decoderModel.run(decIn, decOut, activeSignatureDec)
            } else {
                decoderModel.run(decIn, decOut)
            }
            val logits = decOut[0].readFloat()
            val tokenId = ParakeetUltraDecoderUtils.argmaxRange(
                logits,
                0,
                VozLiteRtDecoderUtils.VOCAB_SIZE + 1
            )
            val durIdx = ParakeetUltraDecoderUtils.argmaxRange(
                logits,
                VozLiteRtDecoderUtils.VOCAB_SIZE + 1,
                VozLiteRtDecoderUtils.NUM_DURATIONS
            )

            if (tokenId != VozLiteRtDecoderUtils.BLANK_IDX) {
                emitted.add(tokenId to t)
                val hOut = decOut[1].readFloat()
                val cOut = decOut[2].readFloat()
                System.arraycopy(hOut, 0, hBuf, 0, min(hOut.size, hBuf.size))
                System.arraycopy(cOut, 0, cBuf, 0, min(cOut.size, cBuf.size))
                lastToken = tokenId
                if (durIdx > 0) {
                    t += durIdx
                    symbolsOnStep = 0
                } else {
                    symbolsOnStep++
                    if (symbolsOnStep >= VozLiteRtDecoderUtils.MAX_SYMBOLS_PER_STEP) {
                        t += 1
                        symbolsOnStep = 0
                    }
                }
            } else {
                t += max(1, durIdx)
                symbolsOnStep = 0
            }
        }
        return emitted
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        runCatching {
            runOnLiteRtThread {
                melIn.forEach { runCatching { it.close() } }
                melOut.forEach { runCatching { it.close() } }
                encIn.forEach { runCatching { it.close() } }
                encOut.forEach { runCatching { it.close() } }
                decIn.forEach { runCatching { it.close() } }
                decOut.forEach { runCatching { it.close() } }
                runCatching { melModel.close() }
                runCatching { encoderModel.close() }
                runCatching { decoderModel.close() }
                runCatching { npuEnvironment?.close() }
                npuEnvironment = null
            }
        }
        executor.shutdown()
        runCatching { executor.awaitTermination(2, TimeUnit.SECONDS) }
    }
}
