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
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.os.SystemClock
import com.voicebubble.openflow.core.debug.DebugLogManager
import com.voicebubble.openflow.settings.CANARY_SUPPORTED_LANGUAGES
import com.voicebubble.openflow.settings.HardwareAccelerator
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * SentencePiece vocabulary & multitask prompt builder for `nvidia/canary-1b-v2`
 * (`istupakov/canary-1b-v2-onnx`).
 */
class Canary1bV2Tokenizer(
    private val piecesById: List<String>,
    private val idByPiece: Map<String, Int>,
    private val spacePrefixCount: Int
) {
    companion object {
        const val UNK_ID = 0
        const val PAD_ID = 2
        const val EOS_ID = 3
        const val BOS_ID = 4
        const val PNC_ID = 5
        const val NOPNC_ID = 6
        const val START_OF_CONTEXT_ID = 7
        const val ITN_ID = 8
        const val NOITN_ID = 9
        const val TIMESTAMP_ID = 10
        const val NOTIMESTAMP_ID = 11
        const val NODIARIZE_ID = 13
        const val EMO_UNDEFINED_ID = 16
        const val SPACE_PREFIX_ID = 16_053

        private val DEFAULT_LANGUAGE_TOKEN_IDS = mapOf(
            "bg" to 46,
            "hr" to 58,
            "cs" to 59,
            "da" to 60,
            "nl" to 62,
            "en" to 64,
            "et" to 66,
            "fi" to 70,
            "fr" to 71,
            "de" to 78,
            "el" to 79,
            "hu" to 89,
            "it" to 99,
            "lv" to 117,
            "lt" to 120,
            "mt" to 127,
            "pl" to 150,
            "pt" to 151,
            "ro" to 154,
            "ru" to 157,
            "sk" to 167,
            "sl" to 168,
            "es" to 171,
            "sv" to 175,
            "uk" to 192
        )

        private val SUPPORTED_SET = CANARY_SUPPORTED_LANGUAGES.toSet()
        private val SPACE_BEFORE_PUNCT_REGEX = Regex("\\s+([.,!?;:])")
        private val MULTI_SPACE_REGEX = Regex(" {2,}")

        fun fromFile(vocabFile: File): Canary1bV2Tokenizer {
            return vocabFile.bufferedReader(Charsets.UTF_8).useLines { lines ->
                fromVocabLines(lines)
            }
        }

        fun fromVocabLines(lines: Sequence<String>): Canary1bV2Tokenizer {
            val entries = ArrayList<Pair<Int, String>>(16_384)
            val reverse = HashMap<String, Int>(32_768)
            var maxId = -1
            var spaceCount = 0

            for (rawLine in lines) {
                val line = rawLine.trimEnd('\r', '\n')
                if (line.isEmpty()) continue
                val sepIdx = line.lastIndexOf(' ')
                if (sepIdx <= 0 || sepIdx >= line.lastIndex) continue
                val id = line.substring(sepIdx + 1).trim().toIntOrNull() ?: continue
                if (id < 0) continue
                val token = line.substring(0, sepIdx)
                if (token == "\u2581") {
                    spaceCount++
                }
                entries.add(id to token)
                if (token !in reverse) {
                    reverse[token] = id
                }
                if (id > maxId) maxId = id
            }

            val table = if (maxId >= 0) MutableList(maxId + 1) { "" } else mutableListOf()
            for ((id, piece) in entries) {
                table[id] = piece
            }
            return Canary1bV2Tokenizer(table, reverse, spaceCount)
        }
    }

    val eosTokenId: Int
        get() = idByPiece["<|endoftext|>"] ?: EOS_ID

    private fun resolveLanguageCode(raw: String?): String {
        val norm = raw?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return "en"
        val base = norm.substringBefore('-').substringBefore('_')
        return if (base in SUPPORTED_SET) base else "en"
    }

    private fun languageTokenId(code: String): Int {
        return idByPiece["<|$code|>"]
            ?: DEFAULT_LANGUAGE_TOKEN_IDS[code]
            ?: idByPiece["<|en|>"]
            ?: DEFAULT_LANGUAGE_TOKEN_IDS.getValue("en")
    }

    fun buildPromptIds(
        sourceLanguage: String,
        targetLanguage: String? = null,
        pnc: Boolean = true,
        itn: Boolean = false
    ): LongArray {
        val src = resolveLanguageCode(sourceLanguage)
        val rawTgt = targetLanguage?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
        val tgt = if (rawTgt != null) resolveLanguageCode(rawTgt) else src

        val includeSpacePrefix = spacePrefixCount == 1
        val spaceId = idByPiece["\u2581"] ?: SPACE_PREFIX_ID
        val socId = idByPiece["<|startofcontext|>"] ?: START_OF_CONTEXT_ID
        val bosId = idByPiece["<|startoftranscript|>"] ?: BOS_ID
        val emoId = idByPiece["<|emo:undefined|>"] ?: EMO_UNDEFINED_ID
        val srcId = languageTokenId(src)
        val tgtId = languageTokenId(tgt)
        val pncId = if (pnc) (idByPiece["<|pnc|>"] ?: PNC_ID) else (idByPiece["<|nopnc|>"] ?: NOPNC_ID)
        val itnId = if (itn) (idByPiece["<|itn|>"] ?: ITN_ID) else (idByPiece["<|noitn|>"] ?: NOITN_ID)
        val tsId = idByPiece["<|notimestamp|>"] ?: NOTIMESTAMP_ID
        val diarId = idByPiece["<|nodiarize|>"] ?: NODIARIZE_ID

        return if (includeSpacePrefix) {
            longArrayOf(
                spaceId.toLong(),
                socId.toLong(),
                bosId.toLong(),
                emoId.toLong(),
                srcId.toLong(),
                tgtId.toLong(),
                pncId.toLong(),
                itnId.toLong(),
                tsId.toLong(),
                diarId.toLong()
            )
        } else {
            longArrayOf(
                socId.toLong(),
                bosId.toLong(),
                emoId.toLong(),
                srcId.toLong(),
                tgtId.toLong(),
                pncId.toLong(),
                itnId.toLong(),
                tsId.toLong(),
                diarId.toLong()
            )
        }
    }

    fun decode(tokenIds: List<Int>): String {
        if (tokenIds.isEmpty()) return ""
        val sb = StringBuilder(tokenIds.size * 4)
        for (id in tokenIds) {
            if (id !in piecesById.indices) continue
            val piece = piecesById[id]
            if (piece.isEmpty() || piece.startsWith("<|") || piece == "<unk>" || piece == "<pad>") continue
            sb.append(piece.replace('\u2581', ' '))
        }
        return sb.toString()
            .replace(SPACE_BEFORE_PUNCT_REGEX, "$1")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
    }
}

/**
 * On-device ONNX Runtime inference engine for `nvidia/canary-1b-v2`
 * (`istupakov/canary-1b-v2-onnx` INT8 export: 32-layer FastConformer encoder + 8-layer Transformer
 * decoder across 25 European languages with speech-to-text transcription and translation).
 */
class Canary1bV2Recognizer(
    modelDir: File,
    lowMemoryPressure: Boolean,
    accelerator: HardwareAccelerator = HardwareAccelerator.AUTO
) : AutoCloseable {

    companion object {
        private const val TAG = "Canary1bV2"
        const val PREPROCESSOR_FILE = "nemo128.onnx"
        const val ENCODER_FILE = "encoder-model.int8.onnx"
        const val DECODER_FILE = "decoder-model.int8.onnx"
        const val VOCAB_FILE = "vocab.txt"
        private const val MAX_GENERATION_TOKENS = 512
        private const val DEFAULT_CACHE_SLOTS = 16L
        private const val DEFAULT_KV_SIZE = 1_024L
    }

    private val ortEnv: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val prepManaged: NpuHardwareManager.ManagedOnnxSession
    private val encManaged: NpuHardwareManager.ManagedOnnxSession
    private val decManaged: NpuHardwareManager.ManagedOnnxSession
    private val tokenizer: Canary1bV2Tokenizer
    private val cacheSlots: Long
    private val kvSize: Long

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
            "Missing Canary 1B v2 ONNX files in ${modelDir.absolutePath}"
        }
        tokenizer = Canary1bV2Tokenizer.fromFile(vocabFile)

        var pManaged: NpuHardwareManager.ManagedOnnxSession? = null
        var eManaged: NpuHardwareManager.ManagedOnnxSession? = null
        var dManaged: NpuHardwareManager.ManagedOnnxSession? = null
        try {
            // Dynamic-shape INT8 FastConformer AED graphs run fastest and most reliably on XNNPACK ARM64 SIMD
            pManaged = NpuHardwareManager.createAcceleratedOnnxSession(
                env = ortEnv,
                modelPath = prepFile.absolutePath,
                requested = HardwareAccelerator.CPU,
                lowMemoryPressure = lowMemoryPressure,
                intraThreadsOverride = 1,
                allowNnapi = false,
                allowQnn = false
            )
            eManaged = NpuHardwareManager.createAcceleratedOnnxSession(
                env = ortEnv,
                modelPath = encFile.absolutePath,
                requested = accelerator,
                lowMemoryPressure = lowMemoryPressure,
                intraThreadsOverride = if (lowMemoryPressure) 2 else null,
                allowNnapi = false,
                allowQnn = false,
                disablePrepacking = lowMemoryPressure
            )
            dManaged = NpuHardwareManager.createAcceleratedOnnxSession(
                env = ortEnv,
                modelPath = decFile.absolutePath,
                requested = HardwareAccelerator.CPU,
                lowMemoryPressure = lowMemoryPressure,
                intraThreadsOverride = 2,
                allowNnapi = false,
                allowQnn = false,
                disablePrepacking = lowMemoryPressure
            )
            prepManaged = pManaged
            encManaged = eManaged
            decManaged = dManaged
        } catch (t: Throwable) {
            runCatching { dManaged?.close() }
            runCatching { eManaged?.close() }
            runCatching { pManaged?.close() }
            throw t
        }

        val memsInfo = decManaged.session.inputInfo["decoder_mems"]?.info as? TensorInfo
        cacheSlots = memsInfo?.shape?.getOrNull(0)?.takeIf { it > 0L } ?: DEFAULT_CACHE_SLOTS
        kvSize = memsInfo?.shape?.getOrNull(3)?.takeIf { it > 0L } ?: DEFAULT_KV_SIZE

        val elapsedMs = SystemClock.elapsedRealtime() - startedMs
        activeBackendSummary = "INT8 · ${encManaged.providerSummary}"
        DebugLogManager.logInfo(
            TAG,
            "Initialized Canary 1B v2 ($activeBackendSummary, slots=$cacheSlots, kv=$kvSize) in ${elapsedMs}ms"
        )
    }

    fun transcribe(
        samples: FloatArray,
        sourceLanguage: String = "en",
        targetLanguage: String? = null
    ): Transcription {
        if (closed) {
            throw IllegalStateException("Canary1bV2Recognizer is closed.")
        }
        val chunks = CohereTranscribeFeatureExtractor.splitLongAudio(
            samples = samples,
            maxClipSamples = CohereTranscribeFeatureExtractor.MAX_CLIP_SAMPLES
        )
        if (chunks.isEmpty()) {
            return Transcription(text = "", words = emptyList(), duration = 0.0)
        }
        val promptIds = tokenizer.buildPromptIds(
            sourceLanguage = sourceLanguage,
            targetLanguage = targetLanguage,
            pnc = true,
            itn = false
        )
        DebugLogManager.logInfo(
            TAG,
            "Canary 1B v2 decode (src=$sourceLanguage, tgt=${targetLanguage ?: sourceLanguage}, chunks=${chunks.size})"
        )
        val eosId = tokenizer.eosTokenId
        val chunkTexts = ArrayList<String>(chunks.size)
        for (chunk in chunks) {
            val generated = decodeChunk(chunk, promptIds, eosId)
            val text = tokenizer.decode(generated)
            if (text.isNotEmpty()) {
                chunkTexts.add(text)
            }
        }
        val joined = chunkTexts.joinToString(" ").trim()
        return CohereTranscribeRecognizer.buildProportionalWordTimestamps(joined, samples.size)
    }

    private fun decodeChunk(
        samples: FloatArray,
        promptIds: LongArray,
        eosId: Int
    ): List<Int> {
        val waveTensor = OnnxTensor.createTensor(
            ortEnv,
            FloatBuffer.wrap(samples),
            longArrayOf(1L, samples.size.toLong())
        )
        val waveLenTensor = OnnxTensor.createTensor(
            ortEnv,
            LongBuffer.wrap(longArrayOf(samples.size.toLong())),
            longArrayOf(1L)
        )
        var prepResult: OrtSession.Result? = null
        var encResult: OrtSession.Result? = null
        var emptyMemsTensor: OnnxTensor? = null
        var activeStepResult: OrtSession.Result? = null

        try {
            prepResult = prepManaged.session.run(
                mapOf(
                    "waveforms" to waveTensor,
                    "waveforms_lens" to waveLenTensor
                )
            )
            val featuresTensor = prepResult["features"].orElse(null) as? OnnxTensor
                ?: throw IllegalStateException("Missing features output from nemo128.onnx")
            val featuresLenTensor = prepResult["features_lens"].orElse(null) as? OnnxTensor
                ?: throw IllegalStateException("Missing features_lens output from nemo128.onnx")

            encResult = encManaged.session.run(
                mapOf(
                    "audio_signal" to featuresTensor,
                    "length" to featuresLenTensor
                )
            )
            prepResult.close()
            prepResult = null

            val encEmbTensor = encResult["encoder_embeddings"].orElse(null) as? OnnxTensor
                ?: throw IllegalStateException("Missing encoder_embeddings from Canary 1B v2 encoder")
            val encMaskTensor = encResult["encoder_mask"].orElse(null) as? OnnxTensor
                ?: throw IllegalStateException("Missing encoder_mask from Canary 1B v2 encoder")

            emptyMemsTensor = OnnxTensor.createTensor(
                ortEnv,
                FloatBuffer.allocate(0),
                longArrayOf(cacheSlots, 1L, 0L, kvSize)
            )

            val generated = ArrayList<Int>(64)
            var feedIds = promptIds

            for (step in 0 until MAX_GENERATION_TOKENS) {
                val inputIdsTensor = OnnxTensor.createTensor(
                    ortEnv,
                    LongBuffer.wrap(feedIds),
                    longArrayOf(1L, feedIds.size.toLong())
                )
                val memsTensor: OnnxTensor = if (activeStepResult == null) {
                    emptyMemsTensor
                } else {
                    activeStepResult["decoder_hidden_states"].orElse(null) as? OnnxTensor
                        ?: throw IllegalStateException("Missing decoder_hidden_states from Canary 1B v2 decoder")
                }

                val nextResult: OrtSession.Result
                try {
                    nextResult = decManaged.session.run(
                        mapOf(
                            "input_ids" to inputIdsTensor,
                            "encoder_embeddings" to encEmbTensor,
                            "encoder_mask" to encMaskTensor,
                            "decoder_mems" to memsTensor
                        )
                    )
                } finally {
                    inputIdsTensor.close()
                }

                activeStepResult?.close()
                activeStepResult = nextResult

                val logitsTensor = nextResult["logits"].orElse(null) as? OnnxTensor
                    ?: throw IllegalStateException("Missing logits from Canary 1B v2 decoder")
                val nextToken = argmaxLastPositionLogits(logitsTensor)

                if (nextToken == eosId) break
                generated.add(nextToken)
                if (CohereTranscribeRecognizer.hasRepetitionLoop(generated)) break
                feedIds = longArrayOf(nextToken.toLong())
            }
            return generated
        } finally {
            runCatching { activeStepResult?.close() }
            runCatching { emptyMemsTensor?.close() }
            runCatching { encResult?.close() }
            runCatching { prepResult?.close() }
            runCatching { waveTensor.close() }
            runCatching { waveLenTensor.close() }
        }
    }

    private fun argmaxLastPositionLogits(logitsTensor: OnnxTensor): Int {
        val shape = logitsTensor.info.shape
        val vocabSize = shape.last().toInt()
        val seqLen = if (shape.size >= 3) shape[1].toInt() else 1
        val offset = max(0, seqLen - 1) * vocabSize
        val fb = logitsTensor.floatBuffer
        val total = fb.remaining()
        val readCount = min(vocabSize, max(0, total - offset))
        val raw = FloatArray(readCount)
        if (offset > 0) {
            fb.position(fb.position() + offset)
        }
        fb.get(raw)
        var bestIdx = 0
        var bestVal = Float.NEGATIVE_INFINITY
        for (i in raw.indices) {
            val v = raw[i]
            if (v > bestVal) {
                bestVal = v
                bestIdx = i
            }
        }
        return bestIdx
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { decManaged.close() }
        runCatching { encManaged.close() }
        runCatching { prepManaged.close() }
    }
}
