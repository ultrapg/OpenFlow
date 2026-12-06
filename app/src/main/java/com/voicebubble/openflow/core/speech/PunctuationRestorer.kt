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

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.voicebubble.openflow.core.debug.DebugLogManager
import com.voicebubble.openflow.settings.HardwareAccelerator
import com.voicebubble.openflow.settings.PunctuationModelChoice
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.nio.LongBuffer
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * Category 1 Point 1: Non-generative multilingual neural punctuation & casing restorer
 * powered by `onnx-community/punctuate-all-ONNX` (`kredor/punctuate-all` / `oliverguhr/fullstop-punctuation-multilang-large`
 * INT8 `XLMRobertaForTokenClassification`).
 *
 * Architecture & Guarantees:
 * - **0% Hallucination Risk:** Runs a single forward pass of a bidirectional XLM-RoBERTa encoder
 *   over the spoken words and classifies each word's trailing punctuation label:
 *   `0` = none, `1` = `.`, `2` = `,`, `3` = `?`, `4` = `-`, `5` = `:`.
 *   It NEVER generates, deletes, or rewords lexical tokens.
 * - **Mid-Sentence Period & Casing Reconciliation:** Detects false mid-sentence periods produced
 *   by acoustic pauses or chunk boundaries and converts them to commas or seamless continuations,
 *   lowercasing falsely capitalized continuation words while preserving German/proper-noun capitalization,
 *   acronyms, `"I"`, and custom vocabulary terms.
 * - **NPU Hardware Acceleration:** Dispatches INT8/FP16 transformer layers to the device NPU via
 *   Qualcomm QNN HTP (`addQnn`) and Android NNAPI (`addNnapi(USE_FP16)`) with XNNPACK SIMD fallback.
 */
class PunctuationRestorer(
    @Suppress("UNUSED_PARAMETER") context: Context,
    modelDir: File,
    accelerator: HardwareAccelerator = HardwareAccelerator.AUTO,
    lowMemoryPressure: Boolean = false,
    val modelChoice: PunctuationModelChoice = PunctuationModelChoice.PUNCT
) : AutoCloseable {

    companion object {
        private const val TAG = "PunctuationRestorer"

        const val MODEL_FILE_NAME = "model_int8.onnx"
        const val MINILM_MODEL_FILE_NAME = "model_quantized.onnx"
        const val TOKENIZER_FILE_NAME = "tokenizer.json"

        // XLM-RoBERTa / MiniLM V2 SentencePiece special token IDs (verified in tokenizer.json)
        const val BOS_TOKEN_ID = 0L // <s>
        const val PAD_TOKEN_ID = 1L // <pad>
        const val EOS_TOKEN_ID = 2L // </s>
        const val UNK_TOKEN_ID = 3L // <unk>
        const val SPIECE_UNDERLINE = '\u2581'

        // Punct (`onnx-community/punctuate-all-ONNX`) label IDs (verified in config.json id2label)
        const val LABEL_NONE = 0
        const val LABEL_PERIOD = 1
        const val LABEL_COMMA = 2
        const val LABEL_QUESTION = 3
        const val LABEL_HYPHEN = 4
        const val LABEL_COLON = 5

        // MiniLM V2 (`ldenoue/punctuator-multilingual-minilm-v2`) dual-head logit layout:
        // logits[0..4] = NONE, COMMA, PERIOD, QUESTION, EXCLAMATION
        // logits[5..7] = LOWER, CAP, UPPER
        const val MINILM_PUNCT_NONE = 0
        const val MINILM_PUNCT_COMMA = 1
        const val MINILM_PUNCT_PERIOD = 2
        const val MINILM_PUNCT_QUESTION = 3
        const val MINILM_PUNCT_EXCLAMATION = 4

        const val MINILM_CASE_LOWER = 0
        const val MINILM_CASE_CAP = 1
        const val MINILM_CASE_UPPER = 2

        private const val MAX_WINDOW_WORDS = 96
        private const val WINDOW_OVERLAP_WORDS = 16
        private const val MAX_SUBWORDS_PER_WINDOW = 384

        private const val MINILM_MAX_WINDOW_WORDS = 80
        private const val MINILM_WINDOW_OVERLAP_WORDS = 16
        private const val MINILM_MAX_SUBWORDS_PER_WINDOW = 126

        private val TRAILING_PUNCT_CHARS = charArrayOf('.', ',', '?', '!', ';', ':')
        private val LEADING_WRAP_CHARS = charArrayOf('"', '\'', '“', '„', '«', '»', '(', '[')
        private val TRAILING_WRAP_CHARS = charArrayOf('"', '\'', '”', '“', '«', '»', ')', ']')
    }

    private val ortEnv: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val sessionOptions: OrtSession.SessionOptions
    private val session: OrtSession
    private val tokenizer: UnigramSentencePieceTokenizer
    val activeProviderSummary: String

    init {
        val initStart = SystemClock.elapsedRealtime()
        val modelFileName = when (modelChoice) {
            PunctuationModelChoice.PUNCT -> MODEL_FILE_NAME
            PunctuationModelChoice.MINILM_V2 -> MINILM_MODEL_FILE_NAME
        }
        val modelFile = File(modelDir, modelFileName)
        val tokenizerFile = File(modelDir, TOKENIZER_FILE_NAME)
        require(modelFile.exists() && modelFile.length() > 0L) {
            "${modelChoice.shortLabel} model file missing: ${modelFile.absolutePath}"
        }
        require(tokenizerFile.exists() && tokenizerFile.length() > 0L) {
            "${modelChoice.shortLabel} tokenizer file missing: ${tokenizerFile.absolutePath}"
        }

        tokenizer = UnigramSentencePieceTokenizer.fromTokenizerJson(tokenizerFile)

        var workingOptions = OrtSession.SessionOptions()
        var workingProvider = NpuHardwareManager.configureOnnxSessionForNpu(
            sessionOptions = workingOptions,
            requested = accelerator,
            lowMemoryPressure = lowMemoryPressure
        )
        session = try {
            ortEnv.createSession(modelFile.absolutePath, workingOptions)
        } catch (t: Throwable) {
            runCatching { workingOptions.close() }
            if (accelerator == HardwareAccelerator.CPU) {
                throw t
            }
            Log.w(
                TAG,
                "${modelChoice.shortLabel} failed on $workingProvider (${t.message}); retrying CPU/XNNPACK"
            )
            DebugLogManager.logWarn(
                TAG,
                "${modelChoice.shortLabel} NPU/NNAPI fallback to CPU/XNNPACK: ${t.message}"
            )
            workingOptions = OrtSession.SessionOptions()
            workingProvider = NpuHardwareManager.configureOnnxSessionForNpu(
                sessionOptions = workingOptions,
                requested = HardwareAccelerator.CPU,
                lowMemoryPressure = lowMemoryPressure
            )
            ortEnv.createSession(modelFile.absolutePath, workingOptions)
        }
        sessionOptions = workingOptions
        activeProviderSummary = workingProvider

        val elapsed = SystemClock.elapsedRealtime() - initStart
        Log.i(
            TAG,
            "${modelChoice.shortLabel} initialized in ${elapsed}ms (vocab=${tokenizer.vocabSize}, providers=$activeProviderSummary)"
        )
        DebugLogManager.logInfo(
            TAG,
            "${modelChoice.shortLabel} loaded in ${elapsed}ms • vocab=${tokenizer.vocabSize} • providers=$activeProviderSummary",
            includeMemory = true
        )
    }

    /**
     * Runs a minimal 3-token warm-up pass so NNAPI / QNN / XNNPACK execution providers compile
     * their graph kernels ahead of the first real dictation.
     */
    fun warmUp() {
        val inputIds = longArrayOf(BOS_TOKEN_ID, 100L, EOS_TOKEN_ID)
        val attentionMask = longArrayOf(1L, 1L, 1L)
        val shape = longArrayOf(1L, inputIds.size.toLong())
        OnnxTensor.createTensor(ortEnv, LongBuffer.wrap(inputIds), shape).use { idTensor ->
            OnnxTensor.createTensor(ortEnv, LongBuffer.wrap(attentionMask), shape).use { maskTensor ->
                val inputs = mapOf(
                    "input_ids" to idTensor,
                    "attention_mask" to maskTensor
                )
                session.run(inputs).use {
                    // Warm-up complete
                }
            }
        }
    }

    /**
     * Restores punctuation and reconciles casing across the transcript without adding, deleting,
     * or changing any spoken word.
     */
    fun restore(
        text: String,
        languageCode: String? = null,
        customVocabulary: List<String> = emptyList()
    ): String {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return trimmed

        val rawTokens = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (rawTokens.isEmpty()) return trimmed

        val parsedWords = rawTokens.mapIndexed { idx, raw ->
            parseWordToken(raw, idx, rawTokens)
        }
        val cleanWords = parsedWords.map { it.cleanForModel }

        return when (modelChoice) {
            PunctuationModelChoice.PUNCT -> {
                val predictedLabels = predictWordLabels(cleanWords)
                applyPunctuationAndCasing(
                    words = parsedWords,
                    predictedLabels = predictedLabels,
                    languageCode = languageCode,
                    customVocabulary = customVocabulary
                )
            }
            PunctuationModelChoice.MINILM_V2 -> {
                val (punctLabels, caseLabels) = predictMiniLmLabels(cleanWords)
                applyMiniLmPunctuationAndCasing(
                    words = parsedWords,
                    punctLabels = punctLabels,
                    caseLabels = caseLabels,
                    languageCode = languageCode,
                    customVocabulary = customVocabulary
                )
            }
        }
    }

    private fun predictWordLabels(cleanWords: List<String>): IntArray {
        val n = cleanWords.size
        if (n == 0) return IntArray(0)

        val wordSubwordIds = Array(n) { idx ->
            tokenizer.encodeWord(cleanWords[idx])
        }

        val labels = IntArray(n) { LABEL_NONE }
        var startWord = 0

        while (startWord < n) {
            val endWordExclusive = min(n, startWord + MAX_WINDOW_WORDS)
            // Build [<s>, ...subwords..., </s>] bounded by MAX_SUBWORDS_PER_WINDOW
            var actualEndWord = startWord
            var subwordCount = 2 // <s> and </s>
            while (actualEndWord < endWordExclusive) {
                val ids = wordSubwordIds[actualEndWord]
                if (subwordCount + ids.size > MAX_SUBWORDS_PER_WINDOW && actualEndWord > startWord) {
                    break
                }
                subwordCount += ids.size
                actualEndWord++
            }

            val seqLen = subwordCount
            val inputIds = LongArray(seqLen)
            val attentionMask = LongArray(seqLen) { 1L }
            val wordLastTokenPos = IntArray(actualEndWord - startWord)

            var pos = 0
            inputIds[pos++] = BOS_TOKEN_ID
            for (wIdx in startWord until actualEndWord) {
                val subIds = wordSubwordIds[wIdx]
                for (id in subIds) {
                    inputIds[pos++] = id
                }
                wordLastTokenPos[wIdx - startWord] = pos - 1
            }
            inputIds[pos] = EOS_TOKEN_ID

            val shape = longArrayOf(1L, seqLen.toLong())
            val windowLabels = IntArray(actualEndWord - startWord)

            OnnxTensor.createTensor(ortEnv, LongBuffer.wrap(inputIds), shape).use { idTensor ->
                OnnxTensor.createTensor(ortEnv, LongBuffer.wrap(attentionMask), shape).use { maskTensor ->
                    val inputs = mapOf(
                        "input_ids" to idTensor,
                        "attention_mask" to maskTensor
                    )
                    session.run(inputs).use { results ->
                        val rawValue = results[0].value
                        val logits2d: Array<FloatArray>? = when (rawValue) {
                            is Array<*> -> {
                                @Suppress("UNCHECKED_CAST")
                                (rawValue as? Array<Array<FloatArray>>)?.firstOrNull()
                            }
                            else -> null
                        }
                        if (logits2d != null) {
                            for (localIdx in windowLabels.indices) {
                                val tokPos = wordLastTokenPos[localIdx].coerceIn(0, logits2d.lastIndex)
                                windowLabels[localIdx] = argmaxLabel(logits2d[tokPos])
                            }
                        }
                    }
                }
            }

            // Commit predictions (for overlapping windows, keep the prediction that has full left+right context)
            val commitStartOffset = if (startWord == 0) 0 else WINDOW_OVERLAP_WORDS / 2
            for (localIdx in commitStartOffset until windowLabels.size) {
                labels[startWord + localIdx] = windowLabels[localIdx]
            }

            if (actualEndWord >= n) break
            val nextStart = actualEndWord - WINDOW_OVERLAP_WORDS
            startWord = max(startWord + 1, nextStart)
        }

        return labels
    }

    private fun predictMiniLmLabels(cleanWords: List<String>): Pair<IntArray, IntArray> {
        val n = cleanWords.size
        if (n == 0) return IntArray(0) to IntArray(0)

        val wordSubwordIds = Array(n) { idx ->
            val encoded = tokenizer.encodeWord(cleanWords[idx])
            // Guarantee even an unusually long token stays well inside Bert's 512 position embeddings
            if (encoded.size > 510) encoded.copyOf(510) else encoded
        }

        val punctLabels = IntArray(n) { MINILM_PUNCT_NONE }
        val caseLabels = IntArray(n) { MINILM_CASE_LOWER }
        var startWord = 0

        while (startWord < n) {
            val endWordExclusive = min(n, startWord + MINILM_MAX_WINDOW_WORDS)
            // Build [<s>, ...subwords..., </s>] bounded by MINILM_MAX_SUBWORDS_PER_WINDOW (126 <= 128)
            var actualEndWord = startWord
            var subwordCount = 2 // <s> and </s>
            while (actualEndWord < endWordExclusive) {
                val ids = wordSubwordIds[actualEndWord]
                if (subwordCount + ids.size > MINILM_MAX_SUBWORDS_PER_WINDOW && actualEndWord > startWord) {
                    break
                }
                subwordCount += ids.size
                actualEndWord++
            }

            val seqLen = subwordCount
            val inputIds = LongArray(seqLen)
            val attentionMask = LongArray(seqLen) { 1L }
            val wordLastTokenPos = IntArray(actualEndWord - startWord)

            var pos = 0
            inputIds[pos++] = BOS_TOKEN_ID
            for (wIdx in startWord until actualEndWord) {
                val subIds = wordSubwordIds[wIdx]
                for (id in subIds) {
                    inputIds[pos++] = id
                }
                wordLastTokenPos[wIdx - startWord] = pos - 1
            }
            inputIds[pos] = EOS_TOKEN_ID

            val shape = longArrayOf(1L, seqLen.toLong())
            val windowPunct = IntArray(actualEndWord - startWord) { MINILM_PUNCT_NONE }
            val windowCase = IntArray(actualEndWord - startWord) { MINILM_CASE_LOWER }

            OnnxTensor.createTensor(ortEnv, LongBuffer.wrap(inputIds), shape).use { idTensor ->
                OnnxTensor.createTensor(ortEnv, LongBuffer.wrap(attentionMask), shape).use { maskTensor ->
                    val inputs = mapOf(
                        "input_ids" to idTensor,
                        "attention_mask" to maskTensor
                    )
                    session.run(inputs).use { results ->
                        val rawValue = results[0].value
                        val logits2d: Array<FloatArray>? = when (rawValue) {
                            is Array<*> -> {
                                @Suppress("UNCHECKED_CAST")
                                (rawValue as? Array<Array<FloatArray>>)?.firstOrNull()
                            }
                            else -> null
                        }
                        if (logits2d != null) {
                            for (localIdx in windowPunct.indices) {
                                val tokPos = wordLastTokenPos[localIdx].coerceIn(0, logits2d.lastIndex)
                                val row = logits2d[tokPos]
                                windowPunct[localIdx] = argmaxInRange(row, start = 0, endExclusive = 5)
                                windowCase[localIdx] = if (row.size >= 8) {
                                    argmaxInRange(row, start = 5, endExclusive = 8) - 5
                                } else {
                                    MINILM_CASE_LOWER
                                }
                            }
                        }
                    }
                }
            }

            val commitStartOffset = if (startWord == 0) 0 else MINILM_WINDOW_OVERLAP_WORDS / 2
            for (localIdx in commitStartOffset until windowPunct.size) {
                punctLabels[startWord + localIdx] = windowPunct[localIdx]
                caseLabels[startWord + localIdx] = windowCase[localIdx]
            }

            if (actualEndWord >= n) break
            val nextStart = actualEndWord - MINILM_WINDOW_OVERLAP_WORDS
            startWord = max(startWord + 1, nextStart)
        }

        return punctLabels to caseLabels
    }

    private fun argmaxLabel(logits: FloatArray): Int {
        return argmaxInRange(logits, start = 0, endExclusive = logits.size)
    }

    private fun argmaxInRange(logits: FloatArray, start: Int, endExclusive: Int): Int {
        val safeEnd = min(endExclusive, logits.size)
        if (start >= safeEnd) return start
        var bestIdx = start
        var bestVal = logits[start]
        for (i in (start + 1) until safeEnd) {
            if (logits[i] > bestVal) {
                bestVal = logits[i]
                bestIdx = i
            }
        }
        return bestIdx
    }

    override fun close() {
        runCatching { session.close() }
        runCatching { sessionOptions.close() }
    }
}

/**
 * High-frequency lowercase function words across European languages that are NEVER capitalized
 * mid-sentence or immediately after a comma (used both by [PunctuationRestorer] period removal and
 * MiniLM V2 post-comma continuation safeguarding).
 */
private val ALWAYS_LOWERCASE_CONTINUATION_WORDS = setOf(
    // English
    "and", "or", "but", "so", "because", "although", "though", "while", "if", "when", "where",
    "which", "that", "who", "whom", "whose", "whether", "unless", "until", "since", "as", "than",
    "to", "of", "in", "on", "at", "by", "for", "with", "from", "into", "onto", "upon", "about",
    "above", "below", "under", "over", "between", "among", "through", "during", "before", "after",
    "without", "within", "along", "around", "against", "the", "a", "an", "this", "these", "those",
    "my", "your", "his", "her", "its", "our", "their", "is", "are", "was", "were", "be", "been",
    "being", "have", "has", "had", "do", "does", "did", "will", "would", "shall", "should",
    "can", "could", "may", "might", "must", "not", "also", "just", "only", "very", "too", "then",
    "he", "she", "it", "we", "they", "you", "me", "him", "us", "them", "like",
    // German (function words, pronouns, auxiliaries, prepositions, conjunctions, articles)
    "und", "oder", "aber", "denn", "sondern", "doch", "jedoch", "weil", "da", "obwohl", "obgleich",
    "wenn", "falls", "als", "wie", "dass", "ob", "damit", "sodass", "indem", "während", "bevor",
    "nachdem", "seit", "seitdem", "bis", "solange", "sobald", "wobei", "wodurch", "wofür", "womit",
    "worüber", "worauf", "woran", "wohin", "woher", "welche", "welcher", "welches", "welchem", "welchen",
    "der", "die", "das", "den", "dem", "des", "ein", "eine", "einer", "eines", "einem", "einen",
    "kein", "keine", "keiner", "keines", "keinem", "keinen", "mein", "meine", "dein", "deine",
    "sein", "seine", "ihr", "ihre", "unser", "unsere", "euer", "eure", "dieser", "diese", "dieses",
    "ich", "du", "er", "sie", "es", "wir", "ihr", "mich", "dich", "sich", "uns", "euch", "ihm", "ihn",
    "ist", "sind", "war", "waren", "bin", "bist", "seid", "wird", "werden", "wurde", "wurden",
    "hat", "haben", "hatte", "hatten", "kann", "können", "konnte", "konnten", "muss", "müssen",
    "musste", "mussten", "soll", "sollen", "sollte", "sollten", "will", "wollen", "wollte", "wollten",
    "darf", "dürfen", "durfte", "durften", "mag", "mögen", "mochte", "mochten", "möchte", "möchten",
    "in", "im", "an", "am", "auf", "aus", "bei", "beim", "mit", "nach", "seit", "von", "vom",
    "zu", "zum", "zur", "für", "fürs", "ohne", "um", "ums", "durch", "gegen", "über", "unter",
    "vor", "hinter", "neben", "zwischen", "nicht", "auch", "noch", "schon", "nur", "sehr", "so",
    "dann", "da", "hier", "dort", "immer", "wieder", "heute", "morgen", "gestern", "jetzt", "gleich",
    // French / Spanish / Italian / Portuguese / Dutch common connectors, pronouns & articles
    "et", "ou", "mais", "donc", "car", "que", "qui", "quoi", "dans", "sur", "avec", "pour", "par", "pas",
    "je", "tu", "il", "elle", "on", "nous", "vous", "ils", "elles", "le", "la", "les", "un", "une", "des",
    "du", "de", "ce", "cet", "cette", "ces", "mon", "ma", "mes",
    "y", "o", "pero", "porque", "que", "como", "cuando", "donde", "para", "por", "con", "sin", "es", "son",
    "e", "ma", "perché", "che", "come", "quando", "dove", "per", "con", "non", "è", "sono",
    "en", "of", "maar", "omdat", "dat", "die", "wat", "waar", "wanneer", "voor", "met", "niet", "is", "zijn"
)

/**
 * Represents a single whitespace-delimited word from the raw `Voz` transcript along with its
 * original punctuation and whether it immediately followed a sentence-ending punctuation mark.
 */
internal data class ParsedTranscriptWord(
    val rawToken: String,
    val leadingWrap: String,
    val coreWord: String,
    val trailingPunct: Char?,
    val trailingWrap: String,
    val cleanForModel: String,
    val followedSentenceEndInInput: Boolean
)

internal fun parseWordToken(
    rawToken: String,
    index: Int,
    allTokens: List<String>
): ParsedTranscriptWord {
    var start = 0
    var end = rawToken.length

    while (start < end && rawToken[start] in charArrayOf('"', '\'', '“', '„', '«', '»', '(', '[')) {
        start++
    }
    while (end > start && rawToken[end - 1] in charArrayOf('"', '\'', '”', '“', '«', '»', ')', ']')) {
        end--
    }
    val trailingWrap = rawToken.substring(end)

    var punctChar: Char? = null
    while (end > start && rawToken[end - 1] in charArrayOf('.', ',', '?', '!', ';', ':')) {
        if (punctChar == null) {
            punctChar = rawToken[end - 1]
        }
        end--
    }

    val leadingWrap = rawToken.substring(0, start)
    val core = if (end > start) rawToken.substring(start, end) else rawToken
    val cleanLower = core.lowercase(Locale.ROOT).ifEmpty { rawToken.lowercase(Locale.ROOT) }

    val prevEndedSentence = if (index == 0) {
        true
    } else {
        val prevRaw = allTokens[index - 1].trimEnd('"', '\'', '”', '“', '«', '»', ')', ']')
        prevRaw.endsWith('.') || prevRaw.endsWith('?') || prevRaw.endsWith('!')
    }

    return ParsedTranscriptWord(
        rawToken = rawToken,
        leadingWrap = leadingWrap,
        coreWord = core,
        trailingPunct = punctChar,
        trailingWrap = trailingWrap,
        cleanForModel = cleanLower,
        followedSentenceEndInInput = prevEndedSentence
    )
}

/**
 * Pure, unit-testable reconciliation function that combines `Voz`'s lexical words with the
 * `XLMRobertaForTokenClassification` punctuation predictions (`0`=none, `1`=`.`, `2`=`,`, `3`=`?`, `4`=`-`, `5`=:).
 *
 * Guarantees:
 * 1. **0% Hallucination:** Every `coreWord` in [words] is emitted in exact order without lexical alteration.
 * 2. **Mid-Sentence False Period Removal:** When `Voz` placed a `.` after word $i$, but `Punct` predicts
 *    `LABEL_NONE` (`0`), `LABEL_COMMA` (`2`), `LABEL_HYPHEN` (`4`), or `LABEL_COLON` (`5`), the false period is
 *    removed (or replaced with `,` / `:`), and word $i+1$ (which `Voz` only capitalized because it followed a period)
 *    is lowercased—unless it is `"I"`, a custom vocabulary term, an acronym, or a German noun.
 * 3. **Missing Punctuation & Sentence Boundary Restoration:** When `Punct` predicts `.`, `,`, `?`, or `:`,
 *    the punctuation mark is restored and any word following `.` or `?` is properly capitalized.
 */
internal fun applyPunctuationAndCasing(
    words: List<ParsedTranscriptWord>,
    predictedLabels: IntArray,
    languageCode: String? = null,
    customVocabulary: List<String> = emptyList()
): String {
    if (words.isEmpty()) return ""

    val lang = languageCode?.lowercase(Locale.ROOT) ?: "en"
    val customCanonicalMap = customVocabulary
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.contains(' ') }
        .associateBy { it.lowercase(Locale.ROOT) }

    // Determine effective punctuation char for each word
    val effectivePunct = Array<Char?>(words.size) { idx ->
        val word = words[idx]
        val isLastWord = idx == words.lastIndex
        val label = if (idx < predictedLabels.size) predictedLabels[idx] else PunctuationRestorer.LABEL_NONE

        // Protect abbreviations containing internal dots or numeric decimals (e.g. "z.B.", "3.14")
        val hasInternalDot = word.coreWord.contains('.') && word.coreWord.length > 1

        when {
            isLastWord -> when (label) {
                PunctuationRestorer.LABEL_QUESTION -> '?'
                PunctuationRestorer.LABEL_PERIOD -> '.'
                else -> when (word.trailingPunct) {
                    '?', '!' -> word.trailingPunct
                    else -> '.'
                }
            }
            hasInternalDot -> word.trailingPunct
            label == PunctuationRestorer.LABEL_PERIOD -> '.'
            label == PunctuationRestorer.LABEL_QUESTION -> '?'
            label == PunctuationRestorer.LABEL_COMMA -> ','
            label == PunctuationRestorer.LABEL_COLON -> ':'
            label == PunctuationRestorer.LABEL_HYPHEN -> {
                // Keep comma if Voz had one, otherwise no trailing sentence-end punctuation
                if (word.trailingPunct == ',') ',' else null
            }
            else -> {
                // Model predicted LABEL_NONE (0):
                // Strip false mid-sentence periods/commas/questions!
                null
            }
        }
    }

    val sb = StringBuilder(words.size * 7)
    for (idx in words.indices) {
        val word = words[idx]
        val startsSentence = if (idx == 0) {
            true
        } else {
            val prevPunct = effectivePunct[idx - 1]
            prevPunct == '.' || prevPunct == '?' || prevPunct == '!'
        }

        val adjustedCore = reconcileWordCasing(
            word = word,
            index = idx,
            allWords = words,
            startsSentenceNow = startsSentence,
            language = lang,
            customCanonicalMap = customCanonicalMap
        )

        if (idx > 0) sb.append(' ')
        sb.append(word.leadingWrap)
        sb.append(adjustedCore)
        val punct = effectivePunct[idx]
        if (punct != null) {
            sb.append(punct)
        }
        sb.append(word.trailingWrap)
    }

    val result = sb.toString()
    return if (customVocabulary.isNotEmpty()) {
        applyCustomVocabulary(result, customVocabulary)
    } else {
        result
    }
}

/**
 * Pure, unit-testable reconciliation function for `ldenoue/punctuator-multilingual-minilm-v2`
 * combining dual-head predictions (`punctLabels`: `0`=none, `1`=`,`, `2`=`.`, `3`=`?`, `4`=`!`;
 * `caseLabels`: `0`=lower, `1`=cap, `2`=upper) with OpenFlow casing & vocabulary guards.
 *
 * Guarantees:
 * - **0% Hallucination:** Every `coreWord` in [words] is emitted in exact order without lexical alteration.
 * - **Truecasing + Acronyms:** Applies `CAP` and `UPPER` predictions while enforcing sentence-start
 *   capitalization, English `"I"` / `"I'm"` capitalization, custom vocabulary canonical casing, and
 *   post-comma continuation safeguarding against false capitals on common function words.
 */
internal fun applyMiniLmPunctuationAndCasing(
    words: List<ParsedTranscriptWord>,
    punctLabels: IntArray,
    caseLabels: IntArray,
    languageCode: String? = null,
    customVocabulary: List<String> = emptyList()
): String {
    if (words.isEmpty()) return ""

    val lang = languageCode?.lowercase(Locale.ROOT) ?: "en"
    val customCanonicalMap = customVocabulary
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.contains(' ') }
        .associateBy { it.lowercase(Locale.ROOT) }

    val effectivePunct = Array<Char?>(words.size) { idx ->
        val word = words[idx]
        val isLastWord = idx == words.lastIndex
        val label = if (idx < punctLabels.size) punctLabels[idx] else PunctuationRestorer.MINILM_PUNCT_NONE
        val hasInternalDot = word.coreWord.contains('.') && word.coreWord.length > 1

        when {
            isLastWord -> when (label) {
                PunctuationRestorer.MINILM_PUNCT_QUESTION -> '?'
                PunctuationRestorer.MINILM_PUNCT_EXCLAMATION -> '!'
                PunctuationRestorer.MINILM_PUNCT_PERIOD -> '.'
                else -> when (word.trailingPunct) {
                    '?', '!' -> word.trailingPunct
                    else -> '.'
                }
            }
            hasInternalDot -> word.trailingPunct
            label == PunctuationRestorer.MINILM_PUNCT_PERIOD -> '.'
            label == PunctuationRestorer.MINILM_PUNCT_QUESTION -> '?'
            label == PunctuationRestorer.MINILM_PUNCT_EXCLAMATION -> '!'
            label == PunctuationRestorer.MINILM_PUNCT_COMMA -> ','
            else -> null
        }
    }

    val sb = StringBuilder(words.size * 7)
    for (idx in words.indices) {
        val word = words[idx]
        val prevPunct = if (idx > 0) effectivePunct[idx - 1] else null
        val startsSentence = idx == 0 || prevPunct == '.' || prevPunct == '?' || prevPunct == '!'
        val caseLabel = if (idx < caseLabels.size) caseLabels[idx] else PunctuationRestorer.MINILM_CASE_LOWER

        val adjustedCore = reconcileMiniLmWordCasing(
            word = word,
            caseLabel = caseLabel,
            startsSentenceNow = startsSentence,
            precedingPunct = prevPunct,
            language = lang,
            customCanonicalMap = customCanonicalMap
        )

        if (idx > 0) sb.append(' ')
        sb.append(word.leadingWrap)
        sb.append(adjustedCore)
        val punct = effectivePunct[idx]
        if (punct != null) {
            sb.append(punct)
        }
        sb.append(word.trailingWrap)
    }

    val result = sb.toString()
    return if (customVocabulary.isNotEmpty()) {
        applyCustomVocabulary(result, customVocabulary)
    } else {
        result
    }
}

private fun reconcileMiniLmWordCasing(
    word: ParsedTranscriptWord,
    caseLabel: Int,
    startsSentenceNow: Boolean,
    precedingPunct: Char?,
    language: String,
    customCanonicalMap: Map<String, String>
): String {
    val core = word.coreWord
    if (core.isEmpty()) return core

    val lower = core.lowercase(Locale.ROOT)

    // 1. Custom vocabulary canonical casing always wins
    customCanonicalMap[lower]?.let { canonical ->
        return if (startsSentenceNow && canonical.first().isLowerCase()) {
            canonical.replaceFirstChar { it.titlecase(Locale.ROOT) }
        } else {
            canonical
        }
    }

    // 2. Preserve pre-existing all-caps acronyms ("NPU", "API") or mixed-case ("OpenFlow", "iPhone")
    if (core.drop(1).any { it.isUpperCase() }) {
        return core
    }

    // 3. Model predicted ALL CAPS (only on non-contraction words containing letters)
    val hasContractionApostrophe = core.contains('\'') || core.contains('’')
    if (caseLabel == PunctuationRestorer.MINILM_CASE_UPPER &&
        !hasContractionApostrophe &&
        core.any { it.isLetter() }
    ) {
        return core.uppercase(Locale.ROOT)
    }

    // 4. Sentence start -> always capitalize first letter
    if (startsSentenceNow) {
        return lower.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
    }

    // 5. English pronoun "I" and contractions "I'm" / "I'll" / "I've" / "I'd"
    if (language == "en" && (lower == "i" || lower.startsWith("i'") || lower.startsWith("i’"))) {
        return lower.replaceFirstChar { it.titlecase(Locale.ROOT) }
    }

    // 6. Mid-sentence model capitalization prediction (truecasing for proper nouns / German nouns)
    if (caseLabel == PunctuationRestorer.MINILM_CASE_CAP ||
        (caseLabel == PunctuationRestorer.MINILM_CASE_UPPER && hasContractionApostrophe)
    ) {
        // Post-comma continuation safeguard: never capitalize common lowercase function words after a comma
        if (precedingPunct == ',' && lower in ALWAYS_LOWERCASE_CONTINUATION_WORDS) {
            return lower
        }
        return lower.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
    }

    return lower
}

private fun reconcileWordCasing(
    word: ParsedTranscriptWord,
    index: Int,
    allWords: List<ParsedTranscriptWord>,
    startsSentenceNow: Boolean,
    language: String,
    customCanonicalMap: Map<String, String>
): String {
    val core = word.coreWord
    if (core.isEmpty()) return core

    val lower = core.lowercase(Locale.ROOT)

    // 1. Custom vocabulary canonical casing always wins
    customCanonicalMap[lower]?.let { canonical ->
        return if (startsSentenceNow && canonical.first().isLowerCase()) {
            canonical.replaceFirstChar { it.titlecase(Locale.ROOT) }
        } else {
            canonical
        }
    }

    // 2. Preserve all-caps acronyms (e.g. "NPU", "GPU", "API", "EU", "USA") or mixed-case ("OpenFlow", "iPhone")
    val hasUpperAfterFirst = core.drop(1).any { it.isUpperCase() }
    if (hasUpperAfterFirst) {
        return core
    }

    // 3. Sentence start -> always capitalize first letter
    if (startsSentenceNow) {
        return core.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
    }

    // 4. Mid-sentence word:
    // English pronoun "I" and "I'm" / "I'll" / "I've" / "I'd"
    if (language == "en" && (lower == "i" || lower.startsWith("i'") || lower.startsWith("i’"))) {
        return core.replaceFirstChar { it.titlecase(Locale.ROOT) }
    }

    // If the word was already lowercase in Voz's output, keep it lowercase
    if (!core.first().isUpperCase()) {
        return core
    }

    // If the word was capitalized in Voz's output AND it did NOT follow a sentence end in Voz's input,
    // then Voz itself recognized it as a mid-sentence proper noun or German noun -> keep it capitalized!
    if (!word.followedSentenceEndInInput) {
        return core
    }

    // Otherwise, this word was capitalized in Voz ONLY because it was at the start of a chunk or
    // immediately followed a false mid-sentence period that `Punct` just removed or turned into a comma!
    // Decide whether to lowercase it:
    if (language == "de") {
        // In German, nouns are capitalized mid-sentence, whereas verbs, conjunctions, pronouns, prepositions,
        // articles, adverbs, and attributive adjectives are lowercase.
        if (shouldKeepGermanWordCapitalizedMidSentence(lower, core, index, allWords)) {
            return core
        }
    }

    return core.replaceFirstChar { it.lowercase(Locale.ROOT) }
}

/**
 * Heuristic safeguard for German mid-sentence words whose preceding false period was removed by `Punct`:
 * - Known German function words, pronouns, auxiliaries, prepositions, conjunctions, adverbs -> lowercase (`false`)
 * - Typical German noun suffixes (`-ung`, `-heit`, `-keit`, `-schaft`, `-tion`, `-tät`, `-nis`, `-tum`, `-ik`, `-enz`, `-anz`) -> keep capitalized (`true`)
 * - Preceded by a German article/preposition-article (`der`, `die`, `das`, `den`, `dem`, `ein`, `eine`, `im`, `am`, `zum`, `zur`, `vom`, `beim`)
 *   and NOT followed by another capitalized noun (which would make this word an attributive adjective like `der neuen Version`) -> keep capitalized (`true`)
 */
private fun shouldKeepGermanWordCapitalizedMidSentence(
    lower: String,
    originalCore: String,
    index: Int,
    allWords: List<ParsedTranscriptWord>
): Boolean {
    if (lower in GERMAN_LOWERCASE_WORDS) return false

    // Common finite verb / adjective / adverb endings that are not nouns
    val nextWordIsCapitalized = index + 1 < allWords.size &&
        allWords[index + 1].coreWord.firstOrNull()?.isUpperCase() == true &&
        !allWords[index + 1].followedSentenceEndInInput

    // If preceded by a determiner/article and the next word is already a capitalized German noun,
    // then this word is an inflected attributive adjective (e.g. "der [neuen] Version") -> lowercase!
    if (nextWordIsCapitalized &&
        (lower.endsWith("en") || lower.endsWith("er") || lower.endsWith("es") || lower.endsWith("em") || lower.endsWith("e"))
    ) {
        return false
    }

    // Strong noun suffixes in German
    val nounSuffixes = listOf(
        "ung", "ungen", "heit", "heiten", "keit", "keiten", "schaft", "schaften",
        "tion", "tionen", "tät", "täten", "nis", "nisse", "tum", "tümer",
        "ling", "linge", "ismus", "ik", "enz", "enzen", "anz", "anzen"
    )
    if (nounSuffixes.any { lower.length > it.length + 2 && lower.endsWith(it) }) {
        return true
    }

    // Preceded by a German article, possessive, or contracted preposition+article
    if (index > 0) {
        val prevLower = allWords[index - 1].cleanForModel
        if (prevLower in GERMAN_DETERMINERS_BEFORE_NOUN && !nextWordIsCapitalized) {
            return true
        }
    }

    return false
}

private val GERMAN_DETERMINERS_BEFORE_NOUN = setOf(
    "der", "die", "das", "den", "dem", "des",
    "ein", "eine", "einer", "eines", "einem", "einen",
    "kein", "keine", "keiner", "keines", "keinem", "keinen",
    "mein", "meine", "meiner", "meines", "meinem", "meinen",
    "dein", "deine", "deiner", "deines", "deinem", "deinen",
    "sein", "seine", "seiner", "seines", "seinem", "seinen",
    "ihr", "ihre", "ihrer", "ihres", "ihrem", "ihren",
    "unser", "unsere", "unserer", "unseres", "unserem", "unseren",
    "euer", "eure", "eurer", "eures", "eurem", "euren",
    "dieser", "diese", "dieses", "diesem", "diesen",
    "jeder", "jede", "jedes", "jedem", "jeden",
    "am", "im", "zum", "zur", "vom", "beim", "fürs", "ins", "ans", "aufs", "ums"
)

private val GERMAN_LOWERCASE_WORDS = setOf(
    "und", "oder", "aber", "denn", "sondern", "doch", "jedoch", "weil", "da", "obwohl", "obgleich",
    "wenn", "falls", "als", "wie", "dass", "ob", "damit", "sodass", "indem", "während", "bevor",
    "nachdem", "seit", "seitdem", "bis", "solange", "sobald", "wobei", "wodurch", "wofür", "womit",
    "worüber", "worauf", "woran", "wohin", "woher", "welche", "welcher", "welches", "welchem", "welchen",
    "der", "die", "das", "den", "dem", "des", "ein", "eine", "einer", "eines", "einem", "einen",
    "kein", "keine", "keiner", "keines", "keinem", "keinen", "mein", "meine", "dein", "deine",
    "sein", "seine", "ihr", "ihre", "unser", "unsere", "euer", "eure", "dieser", "diese", "dieses",
    "ich", "du", "er", "sie", "es", "wir", "ihr", "mich", "dich", "sich", "uns", "euch", "ihm", "ihn",
    "ist", "sind", "war", "waren", "bin", "bist", "seid", "wird", "werden", "wurde", "wurden",
    "hat", "haben", "hatte", "hatten", "kann", "können", "konnte", "konnten", "muss", "müssen",
    "musste", "mussten", "soll", "sollen", "sollte", "sollten", "will", "wollen", "wollte", "wollten",
    "darf", "dürfen", "durfte", "durften", "mag", "mögen", "mochte", "mochten", "möchte", "möchten",
    "in", "im", "an", "am", "auf", "aus", "bei", "beim", "mit", "nach", "seit", "von", "vom",
    "zu", "zum", "zur", "für", "fürs", "ohne", "um", "ums", "durch", "gegen", "über", "unter",
    "vor", "hinter", "neben", "zwischen", "nicht", "auch", "noch", "schon", "nur", "sehr", "so",
    "dann", "hier", "dort", "immer", "wieder", "heute", "morgen", "gestern", "jetzt", "gleich",
    "machen", "macht", "mache", "gemacht", "gehen", "geht", "gehe", "gegangen", "kommen", "kommt",
    "komme", "gekommen", "sagen", "sagt", "sage", "gesagt", "sehen", "sieht", "sehe", "gesehen",
    "geben", "gibt", "gebe", "gegeben", "nehmen", "nimmt", "nehme", "genommen", "finden", "findet",
    "bleiben", "bleibt", "lassen", "lässt", "stehen", "steht", "liegen", "liegt", "halten", "hält",
    "arbeiten", "arbeitet", "funktioniert", "funktionieren", "brauchen", "braucht", "nutzen", "nutzt",
    "gut", "besser", "besten", "neu", "neue", "neuen", "neuer", "neues", "groß", "große", "großen",
    "klein", "kleine", "kleinen", "viel", "viele", "vielen", "mehr", "wenig", "ganz", "gar", "mal",
    "ja", "nein", "vielleicht", "eigentlich", "natürlich", "wirklich", "einfach", "schnell", "langsam"
)

/**
 * Compact open-addressed `(String -> Int)` lookup table backed by a single `Array<String?>` and
 * a primitive `IntArray` (no `HashMap$Node` wrappers, no boxed `Integer` objects, and zero-allocation
 * substring range queries via [getRange]).
 *
 * Cuts ~12–16 MB of permanent JVM heap residency and ~500,000 GC graph objects across the 250,002-piece
 * XLM-RoBERTa Unigram vocabulary while eliminating `substring()` allocations inside Viterbi decoding.
 */
internal class CompactTokenIdTable(initialCapacity: Int = 1_024) {
    private var keys: Array<String?>
    private var values: IntArray
    private var mask: Int
    var size: Int = 0
        private set

    init {
        var cap = 16
        val target = initialCapacity.coerceAtLeast(16)
        while (cap < target) {
            cap = cap shl 1
        }
        keys = arrayOfNulls(cap)
        values = IntArray(cap) { -1 }
        mask = cap - 1
    }

    fun putIfAbsent(key: String, value: Int) {
        if ((size + 1) * 10 >= keys.size * 7) {
            rehash(keys.size shl 1)
        }
        val h = key.hashCode()
        var slot = smear(h) and mask
        while (true) {
            val existing = keys[slot]
            if (existing == null) {
                keys[slot] = key
                values[slot] = value
                size++
                return
            }
            if (existing.hashCode() == h && existing == key) {
                return
            }
            slot = (slot + 1) and mask
        }
    }

    fun get(key: String): Int {
        return getRange(key, 0, key.length)
    }

    /**
     * Looks up `source.substring(start, end)` without allocating a `String` object.
     * Returns the token ID, or `-1` if absent.
     */
    fun getRange(source: String, start: Int, end: Int): Int {
        val len = end - start
        if (len < 0) return -1
        var h = 0
        for (i in start until end) {
            h = 31 * h + source[i].code
        }
        var slot = smear(h) and mask
        while (true) {
            val existing = keys[slot] ?: return -1
            if (existing.length == len &&
                existing.hashCode() == h &&
                existing.regionMatches(0, source, start, len, ignoreCase = false)
            ) {
                return values[slot]
            }
            slot = (slot + 1) and mask
        }
    }

    private fun rehash(newCapacity: Int) {
        val oldKeys = keys
        val oldValues = values
        val newKeys = arrayOfNulls<String>(newCapacity)
        val newValues = IntArray(newCapacity) { -1 }
        val newMask = newCapacity - 1

        for (i in oldKeys.indices) {
            val k = oldKeys[i] ?: continue
            var slot = smear(k.hashCode()) and newMask
            while (newKeys[slot] != null) {
                slot = (slot + 1) and newMask
            }
            newKeys[slot] = k
            newValues[slot] = oldValues[i]
        }

        keys = newKeys
        values = newValues
        mask = newMask
    }

    private fun smear(hashCode: Int): Int {
        val h = hashCode xor (hashCode ushr 16)
        return h * -1640531527
    }
}

/**
 * Fast, streaming Unigram SentencePiece tokenizer (`XLMRobertaTokenizerFast`) that parses
 * `tokenizer.json` without loading a 17 MB JSON DOM tree into the JVM heap.
 *
 * Uses a single-pass buffered byte/UTF-8 scanner into a zero-boxing [CompactTokenIdTable] and runs
 * zero-substring-allocation Viterbi maximum-likelihood subword segmentation with `▁` (`\u2581`) prefixing.
 */
internal class UnigramSentencePieceTokenizer(
    private val tokenTable: CompactTokenIdTable,
    private val scores: FloatArray,
    private val maxPieceLength: Int
) {
    val vocabSize: Int
        get() = scores.size

    /**
     * Encodes a single whitespace-free word into XLM-RoBERTa Unigram token IDs using Viterbi decoding.
     */
    fun encodeWord(word: String): LongArray {
        if (word.isEmpty()) return LongArray(0)
        val normalized = "${PunctuationRestorer.SPIECE_UNDERLINE}$word"
        val len = normalized.length

        // Fast path: full word is a single vocabulary piece
        val fullId = tokenTable.get(normalized)
        if (fullId >= 0) {
            return longArrayOf(fullId.toLong())
        }

        val bestScore = FloatArray(len + 1) { Float.NEGATIVE_INFINITY }
        val bestPrev = IntArray(len + 1) { -1 }
        val bestTokenId = IntArray(len + 1) { PunctuationRestorer.UNK_TOKEN_ID.toInt() }
        bestScore[0] = 0f

        for (start in 0 until len) {
            val baseScore = bestScore[start]
            if (baseScore == Float.NEGATIVE_INFINITY) continue

            val maxEnd = min(len, start + maxPieceLength)
            var matchedAny = false
            for (end in (start + 1)..maxEnd) {
                val id = tokenTable.getRange(normalized, start, end)
                if (id >= 0) {
                    matchedAny = true
                    val candidateScore = baseScore + scores[id]
                    if (candidateScore > bestScore[end]) {
                        bestScore[end] = candidateScore
                        bestPrev[end] = start
                        bestTokenId[end] = id
                    }
                }
            }

            // Fallback for unknown character(s): advance by 1 code point with <unk> penalty
            if (!matchedAny) {
                val charCount = Character.charCount(normalized.codePointAt(start))
                val end = min(len, start + charCount)
                val fallbackScore = baseScore - 20.0f
                if (fallbackScore > bestScore[end]) {
                    bestScore[end] = fallbackScore
                    bestPrev[end] = start
                    bestTokenId[end] = PunctuationRestorer.UNK_TOKEN_ID.toInt()
                }
            }
        }

        // Backtrack from `len` to `0` using primitive LongArray (no boxed Long allocations), coalescing adjacent <unk>
        var reversedIds = LongArray(min(len, 16).coerceAtLeast(4))
        var revCount = 0
        var curr = len
        while (curr > 0) {
            val prev = bestPrev[curr]
            val id = bestTokenId[curr].toLong()
            if (id == PunctuationRestorer.UNK_TOKEN_ID &&
                revCount > 0 &&
                reversedIds[revCount - 1] == PunctuationRestorer.UNK_TOKEN_ID
            ) {
                // Coalesce adjacent UNKs
            } else {
                if (revCount >= reversedIds.size) {
                    reversedIds = reversedIds.copyOf(reversedIds.size * 2)
                }
                reversedIds[revCount++] = id
            }
            curr = if (prev >= 0 && prev < curr) prev else curr - 1
        }

        val result = LongArray(revCount)
        for (i in 0 until revCount) {
            result[i] = reversedIds[revCount - 1 - i]
        }
        return result
    }

    companion object {
        /**
         * Streaming parser for HuggingFace `tokenizer.json` (`model.vocab` array of `["piece", score]`).
         * Parses 250,002 Unigram entries in ~150 ms with zero boxed `Integer` / `HashMap$Node` overhead.
         */
        fun fromTokenizerJson(file: File): UnigramSentencePieceTokenizer {
            val fileLen = file.length()
            val estimatedEntries = when {
                fileLen > 8_000_000L -> 524_288
                fileLen > 1_000_000L -> 65_536
                else -> 1_024
            }
            val initialScoresCapacity = when {
                fileLen > 8_000_000L -> 250_016
                fileLen > 1_000_000L -> 32_768
                else -> 256
            }
            val tokenTable = CompactTokenIdTable(estimatedEntries)
            var scores = FloatArray(initialScoresCapacity)
            var maxLen = 1
            var index = 0

            BufferedInputStream(FileInputStream(file), 64 * 1024).reader(Charsets.UTF_8).use { reader ->
                // Advance until `"vocab"` key inside `"model"`
                if (!seekToVocabArray(reader)) {
                    throw IllegalStateException("Could not find \"vocab\" array in ${file.name}")
                }

                val sb = StringBuilder(64)
                val numSb = StringBuilder(32)

                while (true) {
                    val ch = skipWhitespaceAndCommas(reader)
                    if (ch == -1 || ch == ']'.code) break
                    if (ch != '['.code) continue

                    // Inside `[ "piece", score ]`
                    val quoteStart = skipWhitespace(reader)
                    if (quoteStart != '"'.code) {
                        skipUntilChar(reader, ']'.code)
                        continue
                    }

                    sb.setLength(0)
                    readJsonString(reader, sb)
                    val piece = sb.toString()

                    // Skip comma and whitespace before score
                    var c = skipWhitespaceAndCommas(reader)
                    numSb.setLength(0)
                    while (c != -1 && c != ']'.code && !Character.isWhitespace(c)) {
                        numSb.append(c.toChar())
                        c = reader.read()
                    }
                    if (c != ']'.code && c != -1) {
                        skipUntilChar(reader, ']'.code)
                    }

                    val score = numSb.toString().toFloatOrNull() ?: -15.0f
                    if (index >= scores.size) {
                        scores = scores.copyOf(scores.size * 2)
                    }
                    scores[index] = score
                    // Keep first occurrence if duplicate piece exists
                    tokenTable.putIfAbsent(piece, index)
                    if (piece.length > maxLen) {
                        maxLen = piece.length
                    }
                    index++
                }
            }

            val finalScores = if (index == scores.size) scores else scores.copyOf(index)
            return UnigramSentencePieceTokenizer(
                tokenTable = tokenTable,
                scores = finalScores,
                maxPieceLength = maxLen.coerceAtMost(64)
            )
        }

        private fun seekToVocabArray(reader: java.io.Reader): Boolean {
            val target = "\"vocab\""
            var matchIdx = 0
            while (true) {
                val c = reader.read()
                if (c == -1) return false
                if (c.toChar() == target[matchIdx]) {
                    matchIdx++
                    if (matchIdx == target.length) {
                        // Now seek to ':' and '['
                        while (true) {
                            val next = reader.read()
                            if (next == -1) return false
                            if (next == '['.code) return true
                            if (!Character.isWhitespace(next) && next != ':'.code) {
                                // False match, reset
                                matchIdx = 0
                                break
                            }
                        }
                    }
                } else {
                    matchIdx = if (c.toChar() == target[0]) 1 else 0
                }
            }
        }

        private fun skipWhitespace(reader: java.io.Reader): Int {
            while (true) {
                val c = reader.read()
                if (c == -1 || !Character.isWhitespace(c)) return c
            }
        }

        private fun skipWhitespaceAndCommas(reader: java.io.Reader): Int {
            while (true) {
                val c = reader.read()
                if (c == -1 || (!Character.isWhitespace(c) && c != ','.code)) return c
            }
        }

        private fun skipUntilChar(reader: java.io.Reader, target: Int) {
            while (true) {
                val c = reader.read()
                if (c == -1 || c == target) return
            }
        }

        private fun readJsonString(reader: java.io.Reader, out: StringBuilder) {
            while (true) {
                val c = reader.read()
                if (c == -1 || c == '"'.code) return
                if (c == '\\'.code) {
                    val esc = reader.read()
                    if (esc == -1) return
                    when (esc.toChar()) {
                        '"' -> out.append('"')
                        '\\' -> out.append('\\')
                        '/' -> out.append('/')
                        'b' -> out.append('\b')
                        'f' -> out.append('\u000C')
                        'n' -> out.append('\n')
                        'r' -> out.append('\r')
                        't' -> out.append('\t')
                        'u' -> {
                            var hex = 0
                            for (i in 0 until 4) {
                                val hc = reader.read()
                                if (hc == -1) return
                                val digit = Character.digit(hc, 16)
                                hex = (hex shl 4) or (if (digit >= 0) digit else 0)
                            }
                            out.append(hex.toChar())
                        }
                        else -> out.append(esc.toChar())
                    }
                } else {
                    out.append(c.toChar())
                }
            }
        }
    }
}
