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

import com.voicebubble.openflow.settings.WHISPER_SUPPORTED_LANGUAGES
import com.voicebubble.openflow.settings.WhisperModelFamily
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.math.exp

/**
 * Decoder-only GPT-2 byte-level BPE tokenizer for OpenAI Whisper Hugging Face `tokenizer.json`
 * files (handles both the 51,865-token Small/Medium vocab and 51,866-token Large V3/Turbo vocab).
 */
class WhisperTokenizer private constructor(
    private val idToPiece: List<String>,
    private val specialIdsByContent: Map<String, Int>,
    val eotId: Int,
    val sotId: Int,
    val transcribeId: Int,
    val noTimestampsId: Int,
    val noSpeechId: Int,
    val languageTokenIds: Map<String, Int>,
    val tokenIdToLanguage: Map<Int, String>
) {

    private val unicodeToByte: Map<Char, Byte> = buildUnicodeToByteMap()

    fun languageTokenId(isoCode: String): Int? {
        val norm = isoCode.lowercase(Locale.ROOT)
        return languageTokenIds[norm] ?: languageTokenIds["en"]
    }

    /**
     * Picks the highest-scoring allowed Whisper token in `[rowOffset, rowOffset + rowLen)` while
     * suppressing punctuation/control noise from [SUPPRESS_TOKENS] and honoring Whisper's step-0
     * `begin_suppress_tokens` (`" "` = 220 and optionally `<|endoftext|>` on clearly voiced chunks).
     */
    fun pickNextToken(
        logits: FloatArray,
        rowOffset: Int,
        rowLen: Int,
        isFirstToken: Boolean,
        suppressEotOnFirstToken: Boolean
    ): Int {
        val avail = logits.size - rowOffset
        val effectiveLen = minOf(rowLen, avail)
        if (effectiveLen <= 0) return eotId

        var bestId = -1
        var bestVal = Float.NEGATIVE_INFINITY
        val upper = minOf(eotId, effectiveLen)
        for (id in 0 until upper) {
            if (id in SUPPRESS_TOKEN_MASK.indices && SUPPRESS_TOKEN_MASK[id]) continue
            if (isFirstToken && id == SPACE_TOKEN_ID) continue
            val v = logits[rowOffset + id]
            if (v.isFinite() && v > bestVal) {
                bestVal = v
                bestId = id
            }
        }

        if (!(isFirstToken && suppressEotOnFirstToken) && eotId in 0 until effectiveLen) {
            val eotVal = logits[rowOffset + eotId]
            if (eotVal.isFinite() && eotVal >= bestVal) {
                bestVal = eotVal
                bestId = eotId
            }
        }
        return if (bestId >= 0) bestId else eotId
    }

    /**
     * Computes numerically stable softmax probability for `<|nospeech|>` at `[rowOffset, rowOffset + rowLen)`.
     */
    fun computeNoSpeechProbability(logits: FloatArray, rowOffset: Int, rowLen: Int): Float {
        if (noSpeechId < 0 || noSpeechId >= rowLen) return 0f
        val avail = logits.size - rowOffset
        val limit = minOf(rowLen, avail)
        if (limit <= noSpeechId) return 0f

        var maxLogit = Float.NEGATIVE_INFINITY
        for (i in 0 until limit) {
            val v = logits[rowOffset + i]
            if (v.isFinite() && v > maxLogit) {
                maxLogit = v
            }
        }
        if (!maxLogit.isFinite()) return 0f

        val noSpeechLogit = logits[rowOffset + noSpeechId]
        if (!noSpeechLogit.isFinite()) return 0f

        var sumExp = 0.0
        for (i in 0 until limit) {
            val v = logits[rowOffset + i]
            if (v.isFinite()) {
                val diff = (v - maxLogit).toDouble()
                if (diff > -80.0) {
                    sumExp += exp(diff)
                }
            }
        }
        if (sumExp <= 0.0 || !sumExp.isFinite()) return 0f
        return (exp((noSpeechLogit - maxLogit).toDouble()) / sumExp).toFloat().coerceIn(0f, 1f)
    }

    /**
     * Decodes a sequence of Whisper token IDs using GPT-2 byte-to-unicode reversal into UTF-8 text,
     * omitting special control/timestamp tokens (`id >= eotId` or `<|...|>`).
     */
    fun decode(tokenIds: List<Int>): String {
        if (tokenIds.isEmpty()) return ""
        val bytes = ArrayList<Byte>(tokenIds.size * 4)
        for (id in tokenIds) {
            if (id < 0 || id >= eotId || id >= idToPiece.size) continue
            val piece = idToPiece[id]
            if (piece.isEmpty() || (piece.startsWith("<|") && piece.endsWith("|>"))) continue
            for (ch in piece) {
                val b = unicodeToByte[ch]
                if (b != null) {
                    bytes.add(b)
                } else {
                    for (utf8 in ch.toString().toByteArray(Charsets.UTF_8)) {
                        bytes.add(utf8)
                    }
                }
            }
        }
        if (bytes.isEmpty()) return ""
        return String(bytes.toByteArray(), Charsets.UTF_8)
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
    }

    companion object {
        private val MULTI_SPACE_REGEX = Regex(" {2,}")

        /** GPT-2 BPE `" "` leading-space token ID suppressed at step 0 (`begin_suppress_tokens`). */
        const val SPACE_TOKEN_ID = 220

        /** Standard 82 non-special suppressed token IDs from OpenAI Whisper / HF `generation_config.json`. */
        val SUPPRESS_TOKENS: IntArray = intArrayOf(
            1, 2, 7, 8, 9, 10, 14, 25, 26, 27, 28, 29, 31, 58, 59, 60, 61, 62, 63, 90, 91, 92, 93,
            359, 503, 522, 542, 873, 893, 902, 918, 922, 931, 1350, 1853, 1982, 2460, 2627, 3246,
            3253, 3268, 3536, 3846, 3961, 4183, 4667, 6585, 6647, 7273, 9061, 9383, 10428, 10929,
            11938, 12033, 12331, 12562, 13793, 14157, 14635, 15265, 15618, 16553, 16604, 18362,
            18956, 20075, 21675, 22520, 26130, 26161, 26435, 28279, 29464, 31650, 32302, 32470,
            36865, 42863, 47425, 49870, 50254
        )

        private val SUPPRESS_TOKEN_MASK: BooleanArray = BooleanArray(50_257).apply {
            for (id in SUPPRESS_TOKENS) {
                if (id in indices) {
                    this[id] = true
                }
            }
        }

        private fun buildUnicodeToByteMap(): Map<Char, Byte> {
            val map = HashMap<Char, Byte>(256)
            var next = 256
            for (b in 0..255) {
                val printable = (b in 0x21..0x7E) || (b in 0xA1..0xAC) || (b in 0xAE..0xFF)
                val ch = if (printable) b.toChar() else (next++).toChar()
                map[ch] = b.toByte()
            }
            return map
        }

        fun fromFile(tokenizerFile: File, family: WhisperModelFamily): WhisperTokenizer {
            require(tokenizerFile.isFile) {
                "Missing Whisper tokenizer.json at ${tokenizerFile.absolutePath}"
            }
            return fromJson(tokenizerFile.readText(), family)
        }

        fun fromJson(jsonText: String, family: WhisperModelFamily): WhisperTokenizer {
            val root = JSONObject(jsonText)
            val vocabObj = root.getJSONObject("model").getJSONObject("vocab")
            var maxId = vocabObj.length()
            val pairs = ArrayList<Pair<Int, String>>(vocabObj.length() + 1600)
            val keys = vocabObj.keys()
            while (keys.hasNext()) {
                val piece = keys.next()
                val id = vocabObj.getInt(piece)
                if (id >= 0) {
                    pairs.add(id to piece)
                    if (id > maxId) maxId = id
                }
            }

            val specials = HashMap<String, Int>()
            root.optJSONArray("added_tokens")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val content = obj.optString("content", "")
                    val id = obj.optInt("id", -1)
                    if (id >= 0 && content.isNotEmpty()) {
                        specials[content] = id
                        pairs.add(id to content)
                        if (id > maxId) maxId = id
                    }
                }
            }

            val table = MutableList(maxId + 1) { "" }
            for ((id, piece) in pairs) {
                if (id in table.indices) {
                    table[id] = piece
                }
            }

            val eotId = specials["<|endoftext|>"] ?: 50_257
            val sotId = specials["<|startoftranscript|>"] ?: 50_258
            val transcribeId = specials["<|transcribe|>"] ?: family.transcribeTokenId
            val noTimestampsId = specials["<|notimestamps|>"] ?: family.noTimestampsTokenId
            val noSpeechId = specials["<|nospeech|>"] ?: (noTimestampsId - 1)

            val langMap = LinkedHashMap<String, Int>(WHISPER_SUPPORTED_LANGUAGES.size + 4)
            val revLangMap = LinkedHashMap<Int, String>(WHISPER_SUPPORTED_LANGUAGES.size + 4)
            WHISPER_SUPPORTED_LANGUAGES.forEachIndexed { idx, code ->
                val resolvedId = specials["<|$code|>"] ?: (50_259 + idx)
                langMap[code] = resolvedId
                revLangMap[resolvedId] = code
            }
            specials["<|yue|>"]?.let { yueId ->
                langMap["yue"] = yueId
                revLangMap[yueId] = "yue"
            }

            return WhisperTokenizer(
                idToPiece = table,
                specialIdsByContent = specials,
                eotId = eotId,
                sotId = sotId,
                transcribeId = transcribeId,
                noTimestampsId = noTimestampsId,
                noSpeechId = noSpeechId,
                languageTokenIds = langMap,
                tokenIdToLanguage = revLangMap
            )
        }
    }
}
