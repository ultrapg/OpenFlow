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
    val languageTokenIds: Map<String, Int>,
    val tokenIdToLanguage: Map<Int, String>
) {

    private val unicodeToByte: Map<Char, Byte> = buildUnicodeToByteMap()

    fun languageTokenId(isoCode: String): Int? {
        val norm = isoCode.lowercase(Locale.ROOT)
        return languageTokenIds[norm] ?: languageTokenIds["en"]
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
                languageTokenIds = langMap,
                tokenIdToLanguage = revLangMap
            )
        }
    }
}
