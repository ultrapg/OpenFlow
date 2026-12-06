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
import com.google.ai.edge.litert.BuiltinNpuAcceleratorProvider
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.Environment
import com.google.ai.edge.litert.TensorBuffer
import com.google.ai.edge.litert.TensorType
import com.voicebubble.openflow.core.debug.DebugLogManager
import com.voicebubble.openflow.settings.HardwareAccelerator
import com.voicebubble.openflow.settings.ParakeetUltraAotSoc
import com.voicebubble.openflow.settings.ParakeetUltraVariant
import java.io.File
import java.util.Locale
import kotlin.math.min

/**
 * LiteRT backend for `moondream/parakeet-ultra` (`litert-community/parakeet-ultra` &
 * `timmyboy26/parakeet-ultra-LiteRT-NPU`):
 * - `parakeet_ultra_mel_30s.tflite` runs log-mel feature extraction on CPU
 * - `parakeet_ultra_encoder_30s_<f16|i8|f16_<SoC>>.tflite` runs the 0.6B FastConformer on NPU, GPU, or CPU
 * - `parakeet_ultra_decoder_i8.tflite` runs the TDT prediction & joint loop (`predict`, `joint`) on CPU
 */
class ParakeetUltraLiteRtRecognizer(
    context: Context,
    modelDir: File,
    private val variant: ParakeetUltraVariant,
    aotSoc: ParakeetUltraAotSoc?,
    accelerator: HardwareAccelerator,
    lowMemoryPressure: Boolean
) : ParakeetUltraBackend {

    companion object {
        private const val TAG = "ParakeetUltraLiteRt"
        private const val MEL_30S_FILE = "parakeet_ultra_mel_30s.tflite"
        private const val DECODER_I8_FILE = "parakeet_ultra_decoder_i8.tflite"
        private const val TOKENIZER_FILE = "tokenizer.json"
        private const val ENCODER_F16_FILE = "parakeet_ultra_encoder_30s_f16.tflite"
        private const val ENCODER_I8_FILE = "parakeet_ultra_encoder_30s_i8.tflite"
        private const val MEL_BINS = 128
        private const val MEL_FRAMES_30S = 3000
        private const val MEL_AUDIO_SAMPLES_30S = 480_000
        private const val ENCODER_OUT_DIM = 640

        private const val SIG_PREDICT = "predict"
        private const val SIG_JOINT = "joint"
    }

    private class ManagedBufferMap(
        val buffers: Map<String, TensorBuffer>,
        private val elementTypes: Map<String, TensorType.ElementType>
    ) {
        fun writeFloat(key: String, data: FloatArray) {
            val buf = buffers.getValue(key)
            when (elementTypes.getValue(key)) {
                TensorType.ElementType.FLOAT -> buf.writeFloat(data)
                TensorType.ElementType.INT -> buf.writeInt(IntArray(data.size) { data[it].toInt() })
                TensorType.ElementType.INT64 -> buf.writeLong(LongArray(data.size) { data[it].toLong() })
                TensorType.ElementType.BOOLEAN -> buf.writeBoolean(BooleanArray(data.size) { data[it] > 0.5f })
                TensorType.ElementType.INT8 -> buf.writeInt8(ByteArray(data.size) { data[it].toInt().toByte() })
            }
        }

        fun writeInt(key: String, data: IntArray) {
            val buf = buffers.getValue(key)
            when (elementTypes.getValue(key)) {
                TensorType.ElementType.INT -> buf.writeInt(data)
                TensorType.ElementType.INT64 -> buf.writeLong(LongArray(data.size) { data[it].toLong() })
                TensorType.ElementType.FLOAT -> buf.writeFloat(FloatArray(data.size) { data[it].toFloat() })
                TensorType.ElementType.BOOLEAN -> buf.writeBoolean(BooleanArray(data.size) { data[it] != 0 })
                TensorType.ElementType.INT8 -> buf.writeInt8(ByteArray(data.size) { data[it].toByte() })
            }
        }

        fun readFloat(key: String): FloatArray {
            val buf = buffers.getValue(key)
            return when (elementTypes.getValue(key)) {
                TensorType.ElementType.FLOAT -> buf.readFloat()
                TensorType.ElementType.INT -> buf.readInt().let { arr -> FloatArray(arr.size) { arr[it].toFloat() } }
                TensorType.ElementType.INT64 -> buf.readLong().let { arr -> FloatArray(arr.size) { arr[it].toFloat() } }
                TensorType.ElementType.BOOLEAN -> buf.readBoolean().let { arr -> FloatArray(arr.size) { if (arr[it]) 1f else 0f } }
                TensorType.ElementType.INT8 -> buf.readInt8().let { arr -> FloatArray(arr.size) { arr[it].toFloat() } }
            }
        }

        fun close() {
            buffers.values.forEach { runCatching { it.close() } }
        }
    }

    private val appContext = context.applicationContext
    private var npuEnvironment: Environment? = null
    private val melModel: CompiledModel
    private val encoderModel: CompiledModel
    private val decoderModel: CompiledModel
    private val vocabulary: List<String>

    private val melIn: ManagedBufferMap
    private val melOut: ManagedBufferMap
    private val encIn: ManagedBufferMap
    private val encOut: ManagedBufferMap
    private val predIn: ManagedBufferMap
    private val predOut: ManagedBufferMap
    private val jointIn: ManagedBufferMap
    private val jointOut: ManagedBufferMap

    private val melAudioKey: String
    private val melValidKey: String
    private val melFeatKey: String
    private val melMaskKey: String
    private val melFrameMaskKey: String

    private val encFeatKey: String
    private val encMaskKey: String
    private val encOutputKey: String

    private val predTokKey: String
    private val predHKey: String
    private val predCKey: String
    private val predDecOutKey: String
    private val predHOutKey: String
    private val predCOutKey: String

    private val jointEncKey: String
    private val jointDecKey: String
    private val jointLogitsKey: String

    private val paddedAudio = FloatArray(MEL_AUDIO_SAMPLES_30S)
    private val zeroStateH = FloatArray(ParakeetUltraDecoderUtils.PRED_LAYERS * ParakeetUltraDecoderUtils.PRED_HIDDEN_SIZE)
    private val zeroStateC = FloatArray(ParakeetUltraDecoderUtils.PRED_LAYERS * ParakeetUltraDecoderUtils.PRED_HIDDEN_SIZE)
    private val tokenArg = IntArray(1)
    private val validSamplesArg = IntArray(1)
    private val encFrameSlice = FloatArray(ENCODER_OUT_DIM)

    @Volatile
    private var closed = false

    override val activeBackendSummary: String

    init {
        val startMs = SystemClock.elapsedRealtime()
        val tokenizerFile = File(modelDir, TOKENIZER_FILE)
        val melFile = File(modelDir, MEL_30S_FILE)
        val decoderFile = File(modelDir, DECODER_I8_FILE)
        require(tokenizerFile.isFile && melFile.isFile && decoderFile.isFile) {
            "Missing Parakeet Ultra LiteRT core files in ${modelDir.absolutePath}"
        }

        vocabulary = ParakeetUltraDecoderUtils.parseTokenizerJson(tokenizerFile.readText())
        require(vocabulary.size >= ParakeetUltraDecoderUtils.BLANK_ID) {
            "Invalid Parakeet Ultra tokenizer table (${vocabulary.size} entries)"
        }

        val profile = NpuHardwareManager.detectHardwareProfile()
        val cpuThreads = if (lowMemoryPressure) {
            profile.recommendedCpuThreads.coerceAtMost(3)
        } else {
            profile.recommendedCpuThreads
        }
        val xnnCacheDir = File(appContext.cacheDir, "litert_npu_cache/parakeet_xnn_${variant.id}").apply { mkdirs() }
        val gpuCacheDir = File(appContext.cacheDir, "litert_npu_cache/parakeet_gpu").apply { mkdirs() }

        fun cpuOptions(threads: Int, cacheName: String): CompiledModel.Options {
            return CompiledModel.Options(Accelerator.CPU).apply {
                cpuOptions = CompiledModel.CpuOptions(
                    numThreads = threads,
                    xnnPackWeightCachePath = File(xnnCacheDir, cacheName).absolutePath
                )
            }
        }

        val openedToRollback = ArrayList<AutoCloseable>(8)
        try {
            melModel = CompiledModel.create(melFile.absolutePath, cpuOptions(2, "mel30.cache"))
            openedToRollback.add(melModel)

            decoderModel = CompiledModel.create(decoderFile.absolutePath, cpuOptions(1, "dec_i8.cache"))
            openedToRollback.add(decoderModel)

            val (loadedEncoder, backendDesc) = loadEncoder(
                modelDir = modelDir,
                variant = variant,
                aotSoc = aotSoc,
                accelerator = accelerator,
                lowMemoryPressure = lowMemoryPressure,
                cpuThreads = cpuThreads,
                profile = profile,
                gpuCacheDir = gpuCacheDir,
                cpuOptionsFactory = { threads, cacheName -> cpuOptions(threads, cacheName) }
            )
            encoderModel = loadedEncoder
            openedToRollback.add(encoderModel)
            activeBackendSummary = backendDesc

            // Resolve Mel buffers
            val melInPair = bindBuffers(
                model = melModel,
                signature = "",
                isInput = true,
                slotCandidates = listOf(
                    listOf("audio", "args_0"),
                    listOf("n_valid", "valid", "num_samples", "args_1")
                )
            )
            melAudioKey = melInPair.first[0]
            melValidKey = melInPair.first[1]
            melIn = melInPair.second

            val melOutPair = bindBuffers(
                model = melModel,
                signature = "",
                isInput = false,
                slotCandidates = listOf(
                    listOf("features", "output_0"),
                    listOf("mel_mask", "output_1"),
                    listOf("frame_mask", "output_2")
                )
            )
            melFeatKey = melOutPair.first[0]
            melMaskKey = melOutPair.first[1]
            melFrameMaskKey = melOutPair.first[2]
            melOut = melOutPair.second

            // Resolve Encoder buffers
            val encInPair = bindBuffers(
                model = encoderModel,
                signature = "",
                isInput = true,
                slotCandidates = listOf(
                    listOf("features", "args_0"),
                    listOf("mel_mask", "args_1")
                )
            )
            encFeatKey = encInPair.first[0]
            encMaskKey = encInPair.first[1]
            encIn = encInPair.second

            val encOutPair = bindBuffers(
                model = encoderModel,
                signature = "",
                isInput = false,
                slotCandidates = listOf(
                    listOf("enc", "output_0")
                )
            )
            encOutputKey = encOutPair.first[0]
            encOut = encOutPair.second

            // Resolve Decoder `predict` buffers
            val predInPair = bindBuffers(
                model = decoderModel,
                signature = SIG_PREDICT,
                isInput = true,
                slotCandidates = listOf(
                    listOf("token", "args_0"),
                    listOf("h", "args_1"),
                    listOf("c", "args_2")
                )
            )
            predTokKey = predInPair.first[0]
            predHKey = predInPair.first[1]
            predCKey = predInPair.first[2]
            predIn = predInPair.second

            val predOutPair = bindBuffers(
                model = decoderModel,
                signature = SIG_PREDICT,
                isInput = false,
                slotCandidates = listOf(
                    listOf("dec_out", "output_0"),
                    listOf("h_out", "h1", "new_h", "output_1"),
                    listOf("c_out", "c1", "new_c", "output_2")
                )
            )
            predDecOutKey = predOutPair.first[0]
            predHOutKey = predOutPair.first[1]
            predCOutKey = predOutPair.first[2]
            predOut = predOutPair.second

            // Resolve Decoder `joint` buffers
            val jointInPair = bindBuffers(
                model = decoderModel,
                signature = SIG_JOINT,
                isInput = true,
                slotCandidates = listOf(
                    listOf("enc_frame", "args_0"),
                    listOf("dec_out", "args_1")
                )
            )
            jointEncKey = jointInPair.first[0]
            jointDecKey = jointInPair.first[1]
            jointIn = jointInPair.second

            val jointOutPair = bindBuffers(
                model = decoderModel,
                signature = SIG_JOINT,
                isInput = false,
                slotCandidates = listOf(
                    listOf("logits", "output_0")
                )
            )
            jointLogitsKey = jointOutPair.first[0]
            jointOut = jointOutPair.second

            val loadMs = SystemClock.elapsedRealtime() - startMs
            DebugLogManager.logInfo(
                TAG,
                "Loaded Parakeet Ultra LiteRT (${variant.id}, $activeBackendSummary) in ${loadMs}ms"
            )
        } catch (t: Throwable) {
            openedToRollback.asReversed().forEach { runCatching { it.close() } }
            runCatching { npuEnvironment?.close() }
            npuEnvironment = null
            throw t
        }
    }

    private fun loadEncoder(
        modelDir: File,
        variant: ParakeetUltraVariant,
        aotSoc: ParakeetUltraAotSoc?,
        accelerator: HardwareAccelerator,
        lowMemoryPressure: Boolean,
        cpuThreads: Int,
        profile: NpuHardwareProfile,
        gpuCacheDir: File,
        cpuOptionsFactory: (Int, String) -> CompiledModel.Options
    ): Pair<CompiledModel, String> {
        val aotFile = aotSoc?.encoderFileName?.let { File(modelDir, it) }?.takeIf { it.isFile }
        val genericF16File = File(modelDir, ENCODER_F16_FILE)
        val genericI8File = File(modelDir, ENCODER_I8_FILE)

        if (variant == ParakeetUltraVariant.LITERT_INT8) {
            require(genericI8File.isFile) { "Missing ${genericI8File.name} in ${modelDir.absolutePath}" }
            val m = CompiledModel.create(genericI8File.absolutePath, cpuOptionsFactory(cpuThreads, "enc_i8.cache"))
            return m to "CPU INT8 ($cpuThreads threads XNNPACK)"
        }

        if (variant == ParakeetUltraVariant.LITERT_NPU && accelerator != HardwareAccelerator.CPU) {
            val npuCandidateFile = aotFile ?: genericF16File
            if (npuCandidateFile.isFile && accelerator != HardwareAccelerator.GPU) {
                try {
                    val env = createNpuEnvironment()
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
                    val model = CompiledModel.create(npuCandidateFile.absolutePath, npuOptions, env)
                    val label = if (aotFile != null && aotSoc != null) {
                        "NPU AOT (${aotSoc.chipDisplayName})"
                    } else {
                        "NPU (${profile.npuArchitecture})"
                    }
                    return model to label
                } catch (t: Throwable) {
                    Log.w(TAG, "LiteRT NPU encoder load failed (${t.message}); cascading to GPU/CPU")
                    DebugLogManager.logWarn(TAG, "Parakeet Ultra NPU load fallback: ${t.message}")
                    runCatching { npuEnvironment?.close() }
                    npuEnvironment = null
                    // If AOT binary failed on NPU, do NOT feed an SoC-compiled NPU binary to GPU/CPU unless generic f16 is also present.
                    if (!genericF16File.isFile) {
                        // AOT binary may include NPU+CPU custom ops that run via CPU/Environment if NPU unavailable; try CPU before failing
                        throw t
                    }
                }
            }
        }

        // Portable FP16 encoder -> GPU OpenCL (when permitted) -> CPU fallback
        val fallbackFile = (if (genericF16File.isFile) genericF16File else aotFile)
            ?: throw IllegalStateException("Missing Parakeet Ultra LiteRT encoder file in ${modelDir.absolutePath}")

        if (fallbackFile == genericF16File &&
            accelerator != HardwareAccelerator.CPU &&
            !lowMemoryPressure
        ) {
            try {
                val gpuOptions = CompiledModel.Options(Accelerator.GPU).apply {
                    gpuOptions = CompiledModel.GpuOptions(
                        precision = CompiledModel.GpuOptions.Precision.FP16,
                        serializationDir = gpuCacheDir.absolutePath,
                        modelCacheKey = "parakeet_ultra_f16",
                        serializeProgramCache = true
                    )
                }
                val model = CompiledModel.create(fallbackFile.absolutePath, gpuOptions)
                return model to "GPU OpenCL FP16"
            } catch (t: Throwable) {
                Log.w(TAG, "LiteRT GPU FP16 encoder failed (${t.message}); falling back to CPU")
            }
        }

        val cpuModel = CompiledModel.create(fallbackFile.absolutePath, cpuOptionsFactory(cpuThreads, "enc_f16.cache"))
        return cpuModel to "CPU FP16 ($cpuThreads threads XNNPACK)"
    }

    private fun createNpuEnvironment(): Environment {
        val nativeDir = appContext.applicationInfo?.nativeLibraryDir
        if (!nativeDir.isNullOrBlank()) {
            val envFromNativeDir = runCatching {
                Environment.create(
                    mapOf(
                        Environment.Option.DispatchLibraryDir to nativeDir,
                        Environment.Option.CompilerPluginLibraryDir to nativeDir
                    )
                )
            }.getOrNull()
            if (envFromNativeDir != null) return envFromNativeDir
        }
        return runCatching {
            Environment.create(appContext, BuiltinNpuAcceleratorProvider(appContext))
        }.getOrElse {
            Environment.create(appContext)
        }
    }

    private fun bindBuffers(
        model: CompiledModel,
        signature: String,
        isInput: Boolean,
        slotCandidates: List<List<String>>
    ): Pair<List<String>, ManagedBufferMap> {
        val resolvedKeys = ArrayList<String>(slotCandidates.size)
        val buffers = LinkedHashMap<String, TensorBuffer>(slotCandidates.size)
        val types = LinkedHashMap<String, TensorType.ElementType>(slotCandidates.size)
        try {
            for (candidates in slotCandidates) {
                var matchedKey: String? = null
                var matchedBuffer: TensorBuffer? = null
                var lastErr: Throwable? = null
                for (candidate in candidates) {
                    try {
                        val buf = if (isInput) {
                            model.createInputBuffer(candidate, signature)
                        } else {
                            model.createOutputBuffer(candidate, signature)
                        }
                        val tensorType = if (isInput) {
                            model.getInputTensorType(candidate, signature)
                        } else {
                            model.getOutputTensorType(candidate, signature)
                        }
                        matchedKey = candidate
                        matchedBuffer = buf
                        types[candidate] = tensorType.elementType
                        break
                    } catch (t: Throwable) {
                        lastErr = t
                    }
                }
                if (matchedKey == null || matchedBuffer == null) {
                    throw IllegalStateException(
                        "Failed to bind ${if (isInput) "input" else "output"} tensor (${candidates.joinToString()})",
                        lastErr
                    )
                }
                resolvedKeys.add(matchedKey)
                buffers[matchedKey] = matchedBuffer
            }
            return resolvedKeys to ManagedBufferMap(buffers, types)
        } catch (t: Throwable) {
            buffers.values.forEach { runCatching { it.close() } }
            throw t
        }
    }

    @Synchronized
    override fun transcribe(samples: FloatArray, customVocabulary: List<String>): Transcription {
        check(!closed) { "ParakeetUltraLiteRtRecognizer has been closed" }
        if (samples.size < ParakeetUltraDecoderUtils.MIN_WINDOW_SAMPLES) {
            return Transcription(text = "", words = emptyList(), duration = samples.size.toDouble() / ParakeetUltraDecoderUtils.SAMPLE_RATE)
        }

        val allTokens = ArrayList<Pair<Int, Int>>(64)
        var start = 0
        var windowIdx = 0
        while (start < samples.size) {
            val valid = min(ParakeetUltraDecoderUtils.WINDOW_SAMPLES_30S, samples.size - start)
            if (valid >= ParakeetUltraDecoderUtils.MIN_WINDOW_SAMPLES) {
                transcribeWindowInto(
                    samples = samples,
                    offset = start,
                    validSamples = valid,
                    globalFrameOffset = windowIdx * ParakeetUltraDecoderUtils.ENCODER_STEP_FRAMES_30S,
                    outTokenFrames = allTokens
                )
            }
            start += ParakeetUltraDecoderUtils.WINDOW_SAMPLES_30S
            windowIdx++
        }

        return ParakeetUltraDecoderUtils.buildTimedTranscription(
            tokenFrames = allTokens,
            vocabulary = vocabulary,
            sampleCount = samples.size
        )
    }

    private fun transcribeWindowInto(
        samples: FloatArray,
        offset: Int,
        validSamples: Int,
        globalFrameOffset: Int,
        outTokenFrames: MutableList<Pair<Int, Int>>
    ) {
        paddedAudio.fill(0f)
        System.arraycopy(samples, offset, paddedAudio, 0, validSamples)
        validSamplesArg[0] = validSamples

        melIn.writeFloat(melAudioKey, paddedAudio)
        melIn.writeInt(melValidKey, validSamplesArg)
        melModel.run(melIn.buffers, melOut.buffers, "")

        val features = melOut.readFloat(melFeatKey)
        val melMask = melOut.readFloat(melMaskKey)
        val frameMask = melOut.readFloat(melFrameMaskKey)

        var validFrames = 0
        for (v in frameMask) {
            if (v > 0.5f) validFrames++
        }
        if (validFrames <= 0) return

        encIn.writeFloat(encFeatKey, features)
        encIn.writeFloat(encMaskKey, melMask)
        encoderModel.run(encIn.buffers, encOut.buffers, "")
        val encoded = encOut.readFloat(encOutputKey)
        val maxFrames = (encoded.size / ENCODER_OUT_DIM).coerceAtLeast(1)
        val effectiveValidFrames = validFrames.coerceAtMost(maxFrames)

        val initPred = runPredict(ParakeetUltraDecoderUtils.BLANK_ID, zeroStateH, zeroStateC)
        var decOut = initPred.first
        var stateH = initPred.second
        var stateC = initPred.third

        var t = 0
        var steps = 0
        var onFrameCount = 0
        val maxSteps = ParakeetUltraDecoderUtils.MAX_SYMBOLS_PER_STEP * ParakeetUltraDecoderUtils.ENCODER_STEP_FRAMES_30S

        while (t < effectiveValidFrames && steps < maxSteps) {
            steps++
            val frameIdx = min(t, maxFrames - 1)
            System.arraycopy(encoded, frameIdx * ENCODER_OUT_DIM, encFrameSlice, 0, ENCODER_OUT_DIM)

            jointIn.writeFloat(jointEncKey, encFrameSlice)
            jointIn.writeFloat(jointDecKey, decOut)
            decoderModel.run(jointIn.buffers, jointOut.buffers, SIG_JOINT)
            val logits = jointOut.readFloat(jointLogitsKey)

            val tok = ParakeetUltraDecoderUtils.argmaxRange(logits, 0, ParakeetUltraDecoderUtils.VOCAB_SIZE_WITH_BLANK)
            var dur = ParakeetUltraDecoderUtils.argmaxRange(
                logits,
                ParakeetUltraDecoderUtils.VOCAB_SIZE_WITH_BLANK,
                ParakeetUltraDecoderUtils.NUM_DURATIONS
            )

            if (tok == ParakeetUltraDecoderUtils.BLANK_ID && dur == 0) {
                dur = 1
            }
            if (tok != ParakeetUltraDecoderUtils.BLANK_ID) {
                if (tok == ParakeetUltraDecoderUtils.EOS_ID) {
                    break
                }
                outTokenFrames.add(tok to (globalFrameOffset + frameIdx))
                val predResult = runPredict(tok, stateH, stateC)
                decOut = predResult.first
                stateH = predResult.second
                stateC = predResult.third
            }
            if (dur == 0) {
                if (tok != ParakeetUltraDecoderUtils.BLANK_ID) {
                    onFrameCount++
                }
                if (onFrameCount >= ParakeetUltraDecoderUtils.MAX_SYMBOLS_PER_STEP) {
                    dur = 1
                }
            }
            if (dur > 0) {
                onFrameCount = 0
            }
            t += dur
        }
    }

    private fun runPredict(
        token: Int,
        stateH: FloatArray,
        stateC: FloatArray
    ): Triple<FloatArray, FloatArray, FloatArray> {
        tokenArg[0] = token
        predIn.writeInt(predTokKey, tokenArg)
        predIn.writeFloat(predHKey, stateH)
        predIn.writeFloat(predCKey, stateC)
        decoderModel.run(predIn.buffers, predOut.buffers, SIG_PREDICT)
        return Triple(
            predOut.readFloat(predDecOutKey),
            predOut.readFloat(predHOutKey),
            predOut.readFloat(predCOutKey)
        )
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        runCatching { melIn.close() }
        runCatching { melOut.close() }
        runCatching { encIn.close() }
        runCatching { encOut.close() }
        runCatching { predIn.close() }
        runCatching { predOut.close() }
        runCatching { jointIn.close() }
        runCatching { jointOut.close() }
        runCatching { decoderModel.close() }
        runCatching { encoderModel.close() }
        runCatching { melModel.close() }
        runCatching { npuEnvironment?.close() }
        npuEnvironment = null
    }
}
