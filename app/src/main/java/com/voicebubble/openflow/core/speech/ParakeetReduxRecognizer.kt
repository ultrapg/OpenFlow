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
import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.os.SystemClock
import com.voicebubble.openflow.core.debug.DebugLogManager
import java.io.File
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.nio.LongBuffer
import kotlin.math.min

/**
 * Ultra-low-RAM ONNX Runtime CPU engine for `moondream/parakeet-redux` (CC-BY-4.0),
 * backed by `Olicorne/parakeet-tdt-0.6b-v3-redux-onnx`:
 * - `nemo128.onnx` (128-band log-mel preprocessor)
 * - `encoder-model.w2a8.onnx` (2-bit `MatMulNBits` ternary Conformer encoder, 190 MB)
 * - `decoder_joint-model.int8.onnx` (INT8 TDT prediction + joint network, 18 MB)
 * - `vocab.txt` (8,193-token SentencePiece vocabulary, 25 European languages)
 *
 * Explicitly disables the ORT CPU arena allocator and memory pattern optimization to prevent
 * holding idle activation slabs on 2–4 GB RAM devices, disables intra-op spinning for battery/thermal
 * efficiency, optionally disables weight prepacking (`ComputeBUnpacked`) under memory pressure,
 * and caps internal window length (`12s` on low memory / `18s` normal) to keep peak attention
 * buffers tiny.
 */
class ParakeetReduxRecognizer(
    modelDir: File,
    lowMemoryPressure: Boolean
) : AutoCloseable {

    companion object {
        private const val TAG = "ParakeetRedux"
        private const val PREPROCESSOR_FILE = "nemo128.onnx"
        private const val ENCODER_FILE = "encoder-model.w2a8.onnx"
        private const val DECODER_FILE = "decoder_joint-model.int8.onnx"
        private const val VOCAB_FILE = "vocab.txt"
        private const val ENCODER_DIM_1024 = 1024
        private const val PRED_LAYERS = 2
        private const val PRED_HIDDEN = 640

        const val WINDOW_SAMPLES_LOW_RAM: Int = 12 * 16_000 // 12s @ 16 kHz (~6.25x less quadratic attention RAM vs 30s)
        const val WINDOW_SAMPLES_NORMAL: Int = 18 * 16_000 // 18s @ 16 kHz

        internal fun resolveMaxWindowSamples(lowMemoryPressure: Boolean): Int {
            return if (lowMemoryPressure) WINDOW_SAMPLES_LOW_RAM else WINDOW_SAMPLES_NORMAL
        }

        internal fun resolveEncoderThreads(availableCores: Int, lowMemoryPressure: Boolean): Int {
            val cores = availableCores.coerceAtLeast(1)
            return if (lowMemoryPressure) minOf(2, cores) else minOf(4, cores)
        }
    }

    private val ortEnv: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val prepOptions: OrtSession.SessionOptions
    private val encOptions: OrtSession.SessionOptions
    private val decOptions: OrtSession.SessionOptions

    private val prepSession: OrtSession
    private val encSession: OrtSession
    private val decSession: OrtSession
    private val vocabulary: List<String>

    private val prepWaveInputName: String
    private val prepLenInputName: String
    private val prepLenType: OnnxJavaType
    private val prepFeatOutName: String
    private val prepLenOutName: String

    private val encSignalInputName: String
    private val encLenInputName: String
    private val encLenType: OnnxJavaType
    private val encOutName: String
    private val encLenOutName: String

    private val decEncOutInputName: String
    private val decTargetsInputName: String
    private val decTargetLenInputName: String
    private val decState1InputName: String
    private val decState2InputName: String
    private val decTargetsType: OnnxJavaType
    private val decTargetLenType: OnnxJavaType
    private val decState1Shape: LongArray
    private val decState2Shape: LongArray

    private val decLogitsOutName: String
    private val decState1OutName: String
    private val decState2OutName: String
    private val requestedDecOutputs: Set<String>

    private val maxWindowSamples: Int = resolveMaxWindowSamples(lowMemoryPressure)

    @Volatile
    private var closed = false

    val activeBackendSummary: String

    init {
        val startedMs = SystemClock.elapsedRealtime()
        val prepFile = File(modelDir, PREPROCESSOR_FILE)
        val encFile = File(modelDir, ENCODER_FILE)
        val decFile = File(modelDir, DECODER_FILE)
        val vocabFile = File(modelDir, VOCAB_FILE)
        require(prepFile.isFile && encFile.isFile && decFile.isFile && vocabFile.isFile) {
            "Missing Parakeet Redux ONNX files in ${modelDir.absolutePath}"
        }

        vocabulary = vocabFile.bufferedReader().useLines { lines ->
            ParakeetUltraDecoderUtils.parseVocabTxt(lines)
        }
        require(vocabulary.size >= ParakeetUltraDecoderUtils.BLANK_ID) {
            "Invalid Parakeet Redux vocab.txt table (${vocabulary.size} entries)"
        }

        val encThreads = resolveEncoderThreads(
            availableCores = Runtime.getRuntime().availableProcessors(),
            lowMemoryPressure = lowMemoryPressure
        )
        activeBackendSummary = buildString {
            append("W2A8 Low-RAM · ONNX CPU (${encThreads}t")
            if (lowMemoryPressure) {
                append(", unpacked")
            }
            append(')')
        }

        prepOptions = createLowRamCpuSessionOptions(intraThreads = 1, disablePrepacking = lowMemoryPressure)
        encOptions = createLowRamCpuSessionOptions(intraThreads = encThreads, disablePrepacking = lowMemoryPressure)
        decOptions = createLowRamCpuSessionOptions(intraThreads = 1, disablePrepacking = lowMemoryPressure)

        var tmpPrep: OrtSession? = null
        var tmpEnc: OrtSession? = null
        var tmpDec: OrtSession? = null
        try {
            tmpPrep = ortEnv.createSession(prepFile.absolutePath, prepOptions)
            tmpEnc = ortEnv.createSession(encFile.absolutePath, encOptions)
            tmpDec = ortEnv.createSession(decFile.absolutePath, decOptions)

            prepSession = tmpPrep
            encSession = tmpEnc
            decSession = tmpDec

            val prepInNames = prepSession.inputNames.toList()
            prepWaveInputName = prepInNames.firstOrNull { it.contains("wave", ignoreCase = true) } ?: prepInNames[0]
            prepLenInputName = prepInNames.firstOrNull { it.contains("len", ignoreCase = true) } ?: prepInNames[1]
            prepLenType = resolveInputJavaType(prepSession, prepLenInputName, OnnxJavaType.INT64)
            val prepOutNames = prepSession.outputNames.toList()
            prepFeatOutName = prepOutNames.firstOrNull { it.contains("feat", ignoreCase = true) } ?: prepOutNames[0]
            prepLenOutName = prepOutNames.firstOrNull { it.contains("len", ignoreCase = true) } ?: prepOutNames[1]

            val encInNames = encSession.inputNames.toList()
            encSignalInputName = encInNames.firstOrNull { it.contains("audio", ignoreCase = true) } ?: encInNames[0]
            encLenInputName = encInNames.firstOrNull { it.contains("len", ignoreCase = true) } ?: encInNames[1]
            encLenType = resolveInputJavaType(encSession, encLenInputName, OnnxJavaType.INT64)
            val encOutNames = encSession.outputNames.toList()
            encOutName = encOutNames.firstOrNull { it == "outputs" } ?: encOutNames[0]
            encLenOutName = encOutNames.firstOrNull { it.contains("len", ignoreCase = true) } ?: encOutNames[1]

            val decInNames = decSession.inputNames.toList()
            decEncOutInputName = decInNames.firstOrNull { it.contains("encoder", ignoreCase = true) } ?: decInNames[0]
            decTargetsInputName = decInNames.firstOrNull { it == "targets" } ?: decInNames[1]
            decTargetLenInputName = decInNames.firstOrNull { it.contains("target_length", ignoreCase = true) } ?: decInNames[2]
            decState1InputName = decInNames.firstOrNull { it.contains("states_1", ignoreCase = true) } ?: decInNames[3]
            decState2InputName = decInNames.firstOrNull { it.contains("states_2", ignoreCase = true) } ?: decInNames[4]

            decTargetsType = resolveInputJavaType(decSession, decTargetsInputName, OnnxJavaType.INT32)
            decTargetLenType = resolveInputJavaType(decSession, decTargetLenInputName, OnnxJavaType.INT32)
            decState1Shape = resolveStateShape(decSession, decState1InputName)
            decState2Shape = resolveStateShape(decSession, decState2InputName)

            val decOutNames = decSession.outputNames.toList()
            decLogitsOutName = decOutNames.firstOrNull { it == "outputs" } ?: decOutNames[0]
            decState1OutName = decOutNames.firstOrNull { it.contains("states_1", ignoreCase = true) } ?: decOutNames.last { it.contains("1") }
            decState2OutName = decOutNames.firstOrNull { it.contains("states_2", ignoreCase = true) } ?: decOutNames.last { it.contains("2") }
            requestedDecOutputs = linkedSetOf(decLogitsOutName, decState1OutName, decState2OutName)

            val loadMs = SystemClock.elapsedRealtime() - startedMs
            DebugLogManager.logInfo(
                TAG,
                "Loaded Parakeet Redux ($activeBackendSummary, maxWindow=${maxWindowSamples / ParakeetUltraDecoderUtils.SAMPLE_RATE}s) in ${loadMs}ms"
            )
        } catch (t: Throwable) {
            runCatching { tmpDec?.close() }
            runCatching { tmpEnc?.close() }
            runCatching { tmpPrep?.close() }
            runCatching { decOptions.close() }
            runCatching { encOptions.close() }
            runCatching { prepOptions.close() }
            throw t
        }
    }

    private fun createLowRamCpuSessionOptions(
        intraThreads: Int,
        disablePrepacking: Boolean
    ): OrtSession.SessionOptions {
        return OrtSession.SessionOptions().apply {
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            setIntraOpNumThreads(intraThreads)
            setInterOpNumThreads(1)
            setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
            // Keep peak & resting RAM low by not holding large CPU arena / memory pattern slabs
            setCPUArenaAllocator(false)
            setMemoryPatternOptimization(false)
            addCPU(true)
            addConfigEntry("session.intra_op.allow_spinning", "0")
            addConfigEntry("session.set_denormal_as_zero", "1")
            if (disablePrepacking) {
                addConfigEntry("session.disable_prepacking", "1")
            }
        }
    }

    private fun resolveInputJavaType(
        session: OrtSession,
        inputName: String,
        fallback: OnnxJavaType
    ): OnnxJavaType {
        val info = (session.inputInfo[inputName]?.info as? TensorInfo) ?: return fallback
        return info.type ?: fallback
    }

    private fun resolveStateShape(session: OrtSession, inputName: String): LongArray {
        val fallback = longArrayOf(PRED_LAYERS.toLong(), 1L, PRED_HIDDEN.toLong())
        val info = (session.inputInfo[inputName]?.info as? TensorInfo) ?: return fallback
        val shape = info.shape ?: return fallback
        if (shape.size != 3) return fallback
        return LongArray(3) { idx ->
            when {
                shape[idx] > 0L -> shape[idx]
                idx == 1 -> 1L
                else -> fallback[idx]
            }
        }
    }

    @Suppress("UNUSED_PARAMETER")
    @Synchronized
    fun transcribe(samples: FloatArray, customVocabulary: List<String> = emptyList()): Transcription {
        check(!closed) { "ParakeetReduxRecognizer has been closed" }
        if (samples.size < ParakeetUltraDecoderUtils.MIN_WINDOW_SAMPLES) {
            return Transcription(
                text = "",
                words = emptyList(),
                duration = samples.size.toDouble() / ParakeetUltraDecoderUtils.SAMPLE_RATE
            )
        }

        val allTokens = ArrayList<Pair<Int, Int>>(64)
        var start = 0
        var frameOffset = 0
        while (start < samples.size) {
            val valid = min(maxWindowSamples, samples.size - start)
            if (valid >= ParakeetUltraDecoderUtils.MIN_WINDOW_SAMPLES) {
                val windowSlice = if (start == 0 && valid == samples.size) {
                    samples
                } else {
                    samples.copyOfRange(start, start + valid)
                }
                frameOffset += transcribeWindow(
                    windowSamples = windowSlice,
                    globalFrameOffset = frameOffset,
                    outTokenFrames = allTokens
                )
            }
            start += maxWindowSamples
        }

        return ParakeetUltraDecoderUtils.buildTimedTranscription(
            tokenFrames = allTokens,
            vocabulary = vocabulary,
            sampleCount = samples.size
        )
    }

    private fun transcribeWindow(
        windowSamples: FloatArray,
        globalFrameOffset: Int,
        outTokenFrames: MutableList<Pair<Int, Int>>
    ): Int {
        // Stage 1: NeMo 128-bin log-mel preprocessing (`nemo128.onnx`)
        val waveShape = longArrayOf(1L, windowSamples.size.toLong())
        val waveLenShape = longArrayOf(1L)
        val (melData, melShape, melValidFrames) = OnnxTensor.createTensor(
            ortEnv,
            FloatBuffer.wrap(windowSamples),
            waveShape
        ).use { waveTensor ->
            createIntegerTensor(windowSamples.size, waveLenShape, prepLenType).use { lenTensor ->
                val inputs = mapOf(prepWaveInputName to waveTensor, prepLenInputName to lenTensor)
                prepSession.run(inputs, setOf(prepFeatOutName, prepLenOutName)).use { results ->
                    val featVal = results[prepFeatOutName].get() as OnnxTensor
                    val featInfo = featVal.info
                    val flat = flattenToFloatArray(featVal)
                    val lenVal = results[prepLenOutName].get() as OnnxTensor
                    val validMelLen = readFirstLongScalar(lenVal)
                    Triple(flat, featInfo.shape, validMelLen)
                }
            }
        }

        if (melShape.size != 3 || melValidFrames <= 0L) {
            DebugLogManager.logWarn(
                TAG,
                "Parakeet Redux preprocessor returned invalid mel output: shape=${melShape.contentToString()}, validFrames=$melValidFrames"
            )
            return 0
        }

        // Stage 2: 2-bit ternary FastConformer encoder (`encoder-model.w2a8.onnx`)
        val (encData, encShape, validEncFrames) = OnnxTensor.createTensor(
            ortEnv,
            FloatBuffer.wrap(melData),
            melShape
        ).use { featTensor ->
            createIntegerTensor(melValidFrames.toInt(), waveLenShape, encLenType).use { melLenTensor ->
                val inputs = mapOf(encSignalInputName to featTensor, encLenInputName to melLenTensor)
                encSession.run(inputs, setOf(encOutName, encLenOutName)).use { results ->
                    val outVal = results[encOutName].get() as OnnxTensor
                    val outShape = outVal.info.shape
                    val flat = flattenToFloatArray(outVal)
                    val lenVal = results[encLenOutName].get() as OnnxTensor
                    val encValidLen = readFirstLongScalar(lenVal).toInt()
                    Triple(flat, outShape, encValidLen)
                }
            }
        }

        if (encShape.size != 3 || validEncFrames <= 0) {
            DebugLogManager.logWarn(
                TAG,
                "Parakeet Redux encoder returned invalid output: shape=${encShape.contentToString()}, validFrames=$validEncFrames"
            )
            return 0
        }

        val encIsChannelsFirst = encShape[1] == ENCODER_DIM_1024.toLong() || encShape[2] != ENCODER_DIM_1024.toLong()
        val encDim = if (encIsChannelsFirst) encShape[1].toInt() else encShape[2].toInt()
        val encTotalT = if (encIsChannelsFirst) encShape[2].toInt() else encShape[1].toInt()
        val effectiveFrames = validEncFrames.coerceIn(0, encTotalT)
        if (effectiveFrames <= 0 || encDim <= 0) return 0

        // Stage 3: Greedy TDT decoding loop (`decoder_joint-model.int8.onnx`)
        val frameInputShape = longArrayOf(1L, encDim.toLong(), 1L)
        val targetsShape = longArrayOf(1L, 1L)
        val targetLenShape = longArrayOf(1L)

        val frameSlice = FloatArray(encDim)
        val state1ElemCount = (decState1Shape[0] * decState1Shape[1] * decState1Shape[2]).toInt()
        val state2ElemCount = (decState2Shape[0] * decState2Shape[1] * decState2Shape[2]).toInt()
        var state1 = FloatArray(state1ElemCount)
        var state2 = FloatArray(state2ElemCount)

        var lastToken = ParakeetUltraDecoderUtils.BLANK_ID
        var t = 0
        var steps = 0
        var onFrameCount = 0
        val maxSteps = ParakeetUltraDecoderUtils.MAX_SYMBOLS_PER_STEP * effectiveFrames

        while (t < effectiveFrames && steps < maxSteps) {
            steps++
            if (encIsChannelsFirst) {
                for (d in 0 until encDim) {
                    frameSlice[d] = encData[d * encTotalT + t]
                }
            } else {
                System.arraycopy(encData, t * encDim, frameSlice, 0, encDim)
            }

            val (logits, candState1, candState2) = OnnxTensor.createTensor(
                ortEnv,
                FloatBuffer.wrap(frameSlice),
                frameInputShape
            ).use { encFrameTensor ->
                createIntegerTensor(lastToken, targetsShape, decTargetsType).use { targetsTensor ->
                    createIntegerTensor(1, targetLenShape, decTargetLenType).use { targetLenTensor ->
                        OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(state1), decState1Shape).use { s1Tensor ->
                            OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(state2), decState2Shape).use { s2Tensor ->
                                val inputs = mapOf(
                                    decEncOutInputName to encFrameTensor,
                                    decTargetsInputName to targetsTensor,
                                    decTargetLenInputName to targetLenTensor,
                                    decState1InputName to s1Tensor,
                                    decState2InputName to s2Tensor
                                )
                                decSession.run(inputs, requestedDecOutputs).use { res ->
                                    val logitsTensor = res[decLogitsOutName].get() as OnnxTensor
                                    val outS1Tensor = res[decState1OutName].get() as OnnxTensor
                                    val outS2Tensor = res[decState2OutName].get() as OnnxTensor
                                    Triple(
                                        flattenToFloatArray(logitsTensor),
                                        flattenToFloatArray(outS1Tensor),
                                        flattenToFloatArray(outS2Tensor)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (logits.size < ParakeetUltraDecoderUtils.TOTAL_JOINT_LOGITS) break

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
                outTokenFrames.add(tok to (globalFrameOffset + t))
                lastToken = tok
                state1 = candState1
                state2 = candState2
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
        return effectiveFrames
    }

    private fun createIntegerTensor(value: Int, shape: LongArray, type: OnnxJavaType): OnnxTensor {
        return when (type) {
            OnnxJavaType.INT32 -> OnnxTensor.createTensor(ortEnv, IntBuffer.wrap(intArrayOf(value)), shape)
            else -> OnnxTensor.createTensor(ortEnv, LongBuffer.wrap(longArrayOf(value.toLong())), shape)
        }
    }

    private fun flattenToFloatArray(tensor: OnnxTensor): FloatArray {
        val fb = tensor.floatBuffer
        fb.rewind()
        val arr = FloatArray(fb.remaining())
        fb.get(arr)
        return arr
    }

    private fun readFirstLongScalar(tensor: OnnxTensor): Long {
        return when (tensor.info.type) {
            OnnxJavaType.INT32 -> {
                val ib = tensor.intBuffer
                ib.rewind()
                if (ib.hasRemaining()) ib.get().toLong() else 0L
            }
            else -> {
                val lb = tensor.longBuffer
                lb.rewind()
                if (lb.hasRemaining()) lb.get() else 0L
            }
        }
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        runCatching { decSession.close() }
        runCatching { encSession.close() }
        runCatching { prepSession.close() }
        runCatching { decOptions.close() }
        runCatching { encOptions.close() }
        runCatching { prepOptions.close() }
    }
}
