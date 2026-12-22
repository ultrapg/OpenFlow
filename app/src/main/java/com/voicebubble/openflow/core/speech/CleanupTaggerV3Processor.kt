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

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.TensorInfo
import android.os.SystemClock
import android.util.Log
import com.voicebubble.openflow.core.debug.DebugLogManager
import com.voicebubble.openflow.settings.CleanupTaggerStyle
import com.voicebubble.openflow.settings.HardwareAccelerator
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.IntBuffer
import java.nio.LongBuffer
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max

data class CleanupTaggerResult(
    val cleanedText: String,
    val elapsedMs: Long,
    val backendSummary: String,
    val windowCount: Int
)

/**
 * Pure-Kotlin ONNX Runtime implementation of **CleanupTagger V3.1 by Anomaly** (`anomalyco/hex`, MIT):
 * - Non-generative Ettin-32M encoder sequence tagger (zero hallucination risk)
 * - Schema v3 pipeline: lossless atomization, byte-level BPE with NFC normalization, constrained
 *   15-state action CRF + posterior-gated 11-state BIO ITN CRF, bilinear punctuation-pair readout
 *   (64+64+3 = 131 features), safety vetoes with `ProtectedTerms`, and deterministic ITN for
 *   numbers, currencies, clock times, units, emails, URLs, and code identifiers.
 */
class CleanupTaggerV3Processor(
    modelDir: File,
    accelerator: HardwareAccelerator = HardwareAccelerator.AUTO,
    lowMemoryPressure: Boolean = false
) : AutoCloseable {

    companion object {
        private const val TAG = "CleanupTaggerV3"
        const val MODEL_FILE_NAME = "cleanup_tagger_v3.int8.onnx"
        const val TOKENIZER_FILE_NAME = "tokenizer.json"
        const val RUNTIME_FILE_NAME = "runtime.json"

        private const val MAX_WINDOW_TOKENS = 256
        private const val WINDOW_ATOM_OVERLAP = 16
        private const val NUM_ACTIONS = 15
        private const val NUM_PUNCTS = 9
        private const val NUM_CASES = 4
        private const val NUM_SPANS = 11
        private const val PROJ_DIM = 64
        private const val PAIR_FEATURES = 131
        private const val NEG_INF = Double.NEGATIVE_INFINITY

        internal enum class ActionKind {
            KEEP,
            DELETE_FILLER,
            DELETE_OPENER,
            DELETE_RESTART,
            DELETE_CORRECTION;

            val isDelete: Boolean get() = this != KEEP
        }

        internal enum class ItnKind {
            NUMBER,
            EMAIL,
            URL,
            CODE,
            UNIT
        }

        internal data class Atom(
            val core: String,
            val trailingSep: String
        )

        internal data class AtomizedText(
            val leading: String,
            val items: List<Atom>
        ) {
            fun modelWords(): List<String> = items.map { it.core + it.trailingSep.trimEnd() }
        }

        internal fun isCjk(ch: Char): Boolean {
            val code = ch.code
            return code in 0x3400..0x4DBF ||
                code in 0x4E00..0x9FFF ||
                code in 0xF900..0xFAFF ||
                code in 0x3000..0x303F ||
                code in 0xFF01..0xFF60 ||
                code in 0xFFE0..0xFFEE
        }

        internal fun atomize(text: String): AtomizedText {
            var first = 0
            while (first < text.length && text[first].isWhitespace()) {
                first++
            }
            val leading = text.substring(0, first)
            val items = ArrayList<Atom>()
            var pos = first
            while (pos < text.length) {
                val start = pos
                var end = pos
                while (end < text.length && !text[end].isWhitespace()) {
                    end++
                }
                val token = text.substring(pos, end)
                val opaque = token.contains("://") || token.contains('@') || token.startsWith("--")
                if (opaque) {
                    pos = end
                } else {
                    val ch = text[pos]
                    pos++
                    if (!isCjk(ch)) {
                        while (pos < end) {
                            val c = text[pos]
                            if (isCjk(c) || c == '\u2014' || c == '\u2013' || text.startsWith("--", pos)) {
                                break
                            }
                            pos++
                        }
                    }
                }
                val coreEnd = pos
                while (pos < text.length) {
                    val c = text[pos]
                    if (c.isWhitespace() || c == '\u2014' || c == '\u2013') {
                        pos++
                    } else if (pos == coreEnd && text.startsWith("--", pos)) {
                        pos += 2
                    } else {
                        break
                    }
                }
                items.add(
                    Atom(
                        core = text.substring(start, coreEnd),
                        trailingSep = text.substring(coreEnd, pos)
                    )
                )
            }
            return AtomizedText(leading, items)
        }

        internal class CrfWeights(
            val n: Int,
            val start: DoubleArray,
            val end: DoubleArray,
            val trans: Array<DoubleArray>
        ) {
            fun viterbi(emissions: Array<FloatArray>): IntArray {
                val tLen = emissions.size
                if (tLen == 0) return IntArray(0)
                var prev = DoubleArray(n) { j -> start[j] + emissions[0][j].toDouble() }
                val back = Array(tLen) { IntArray(n) }
                for (t in 1 until tLen) {
                    val next = DoubleArray(n)
                    val row = emissions[t]
                    for (j in 0 until n) {
                        var bestFrom = 0
                        var bestScore = NEG_INF
                        for (i in 0 until n) {
                            val cand = prev[i] + trans[i][j]
                            if (cand > bestScore || (bestScore == NEG_INF && i == 0)) {
                                bestScore = cand
                                bestFrom = i
                            }
                        }
                        back[t][j] = bestFrom
                        next[j] = bestScore + row[j].toDouble()
                    }
                    prev = next
                }
                val path = IntArray(tLen)
                var bestLast = 0
                var bestEndScore = NEG_INF
                for (i in 0 until n) {
                    val cand = prev[i] + end[i]
                    if (cand > bestEndScore || (bestEndScore == NEG_INF && i == 0)) {
                        bestEndScore = cand
                        bestLast = i
                    }
                }
                path[tLen - 1] = bestLast
                for (t in tLen - 1 downTo 1) {
                    path[t - 1] = back[t][path[t]]
                }
                return path
            }

            private fun forwardStep(row: FloatArray, prev: DoubleArray, deletedOnly: Boolean): DoubleArray {
                return DoubleArray(n) { j ->
                    if (deletedOnly && j == 0) {
                        NEG_INF
                    } else {
                        var acc = NEG_INF
                        for (i in 0 until n) {
                            acc = logSumExp2(acc, prev[i] + trans[i][j])
                        }
                        if (acc == NEG_INF) NEG_INF else row[j].toDouble() + acc
                    }
                }
            }

            private fun posteriors(emissions: Array<FloatArray>): Triple<Array<DoubleArray>, Array<DoubleArray>, Double>? {
                val len = emissions.size
                if (len == 0) return null
                val alpha = Array(len) { DoubleArray(n) { NEG_INF } }
                for (j in 0 until n) {
                    alpha[0][j] = start[j] + emissions[0][j].toDouble()
                }
                for (t in 1 until len) {
                    alpha[t] = forwardStep(emissions[t], alpha[t - 1], deletedOnly = false)
                }
                val beta = Array(len) { DoubleArray(n) { NEG_INF } }
                System.arraycopy(end, 0, beta[len - 1], 0, n)
                for (t in len - 2 downTo 0) {
                    val row = DoubleArray(n)
                    val nextRow = emissions[t + 1]
                    for (i in 0 until n) {
                        var acc = NEG_INF
                        for (j in 0 until n) {
                            acc = logSumExp2(acc, trans[i][j] + nextRow[j].toDouble() + beta[t + 1][j])
                        }
                        row[i] = acc
                    }
                    beta[t] = row
                }
                var z = NEG_INF
                for (i in 0 until n) {
                    z = logSumExp2(z, alpha[len - 1][i] + end[i])
                }
                return if (z.isFinite()) Triple(alpha, beta, z) else null
            }

            fun gatedBio(emissions: Array<FloatArray>, floor: Double): IntArray {
                val path = viterbi(emissions)
                if (path.isEmpty()) return path
                val (alpha, beta, z) = posteriors(emissions) ?: return IntArray(path.size)
                val len = path.size
                var a = 0
                while (a < len) {
                    if (path[a] % 2 == 0) {
                        path[a] = 0
                        a++
                        continue
                    }
                    val inside = path[a] + 1
                    var b = a + 1
                    var internal = 0.0
                    while (b < len && path[b] == inside) {
                        internal += trans[path[b - 1]][inside] + emissions[b][inside].toDouble()
                        b++
                    }
                    val mass = alpha[a][path[a]] + internal + beta[b - 1][path[b - 1]]
                    if (exp(mass - z) < floor) {
                        for (k in a until b) path[k] = 0
                    }
                    a = b
                }
                return path
            }

            fun gated(emissions: Array<FloatArray>, floor: Double): IntArray {
                val path = viterbi(emissions)
                if (path.isEmpty() || floor <= 0.0) return path
                val (alpha, beta, z) = posteriors(emissions) ?: return IntArray(path.size)
                val len = path.size
                var a = 0
                while (a < len) {
                    if (path[a] == 0) {
                        a++
                        continue
                    }
                    var b = a + 1
                    while (b < len && path[b] != 0) b++
                    var restricted = alpha[a].copyOf()
                    restricted[0] = NEG_INF
                    for (t in a + 1 until b) {
                        restricted = forwardStep(emissions[t], restricted, deletedOnly = true)
                    }
                    var mass = NEG_INF
                    for (j in 1 until n) {
                        mass = logSumExp2(mass, restricted[j] + beta[b - 1][j])
                    }
                    if (exp(mass - z) < floor) {
                        for (k in a until b) path[k] = 0
                    }
                    a = b
                }
                return path
            }

            companion object {
                fun zeros(n: Int): CrfWeights = CrfWeights(
                    n = n,
                    start = DoubleArray(n),
                    end = DoubleArray(n),
                    trans = Array(n) { DoubleArray(n) }
                )

                private fun logSumExp2(a: Double, b: Double): Double {
                    return when {
                        a == NEG_INF -> b
                        b == NEG_INF -> a
                        else -> max(a, b) + kotlin.math.ln(1.0 + exp(-abs(a - b)))
                    }
                }
            }
        }

        private fun actionBegins(j: Int): Boolean =
            j == 0 || j == 1 || j == 3 || j == 4 || j == 7 || j == 8 || j == 11

        internal fun actionAllowed(i: Int, j: Int): Boolean = when (i) {
            4, 5 -> j == 5 || j == 6
            8, 9 -> j == 9 || j == 10
            11, 12 -> j == 12 || j == 13
            1, 2 -> j == 2 || actionBegins(j)
            13, 14 -> j == 14 || actionBegins(j)
            else -> actionBegins(j)
        }

        internal fun buildActionCrf(raw: CrfWeights, keepBias: Double): CrfWeights {
            val start = DoubleArray(NUM_ACTIONS) { j ->
                if (actionBegins(j)) raw.start[j] - if (j != 0) keepBias else 0.0 else NEG_INF
            }
            val end = DoubleArray(NUM_ACTIONS) { j ->
                if (j == 4 || j == 5 || j == 8 || j == 9 || j == 11 || j == 12) NEG_INF else raw.end[j]
            }
            val trans = Array(NUM_ACTIONS) { i ->
                DoubleArray(NUM_ACTIONS) { j ->
                    if (actionAllowed(i, j)) {
                        raw.trans[i][j] - if (i == 0 && j != 0) keepBias else 0.0
                    } else {
                        NEG_INF
                    }
                }
            }
            return CrfWeights(NUM_ACTIONS, start, end, trans)
        }

        internal fun buildSpanCrf(): CrfWeights {
            val crf = CrfWeights.zeros(NUM_SPANS)
            for (j in 2 until NUM_SPANS step 2) {
                crf.start[j] = NEG_INF
                for (i in 0 until NUM_SPANS) {
                    if (i != j && i != j - 1) {
                        crf.trans[i][j] = NEG_INF
                    }
                }
            }
            return crf
        }

        internal data class DecodeConfig(
            val keepBias: Double = 0.22,
            val minSpanProb: Double = 0.66,
            val minPunctEditProb: Double = 0.55,
            val minNonseamPunctEditProb: Double = 0.85,
            val minCaseEditProb: Double = 0.60,
            val deleteOpeners: Boolean = false,
            val useItn: Boolean = true
        )

        internal class PairReadout(
            val weight: Array<FloatArray>, // [9][131]
            val bias: FloatArray // [9]
        ) {
            companion object {
                fun zeros(): PairReadout = PairReadout(
                    weight = Array(NUM_PUNCTS) { FloatArray(PAIR_FEATURES) },
                    bias = FloatArray(NUM_PUNCTS)
                )
            }
        }

        internal class RuntimeConfig(
            val maxSeqLen: Int,
            val crfWeights: CrfWeights,
            val pairReadout: PairReadout,
            val defaultDecode: DecodeConfig,
            val decodeByAsr: Map<String, DecodeConfig>,
            val asrPrefixes: Map<String, String>,
            val stylePrefixes: Map<String, String>
        ) {
            companion object {
                fun parse(jsonText: String): RuntimeConfig {
                    val root = JSONObject(jsonText)
                    val maxSeqLen = root.optInt("max_seq_len", 512).coerceAtLeast(64)

                    val crfObj = root.getJSONObject("action_crf")
                    val startArr = crfObj.getJSONArray("start")
                    val endArr = crfObj.getJSONArray("end")
                    val transArr = crfObj.getJSONArray("trans")
                    val start = DoubleArray(NUM_ACTIONS) { startArr.getDouble(it) }
                    val end = DoubleArray(NUM_ACTIONS) { endArr.getDouble(it) }
                    val trans = Array(NUM_ACTIONS) { i ->
                        val row = transArr.getJSONArray(i)
                        DoubleArray(NUM_ACTIONS) { j -> row.getDouble(j) }
                    }
                    val crfWeights = CrfWeights(NUM_ACTIONS, start, end, trans)

                    val pairObj = root.getJSONObject("punct_pair")
                    val weightArr = pairObj.getJSONArray("weight")
                    val biasArr = pairObj.getJSONArray("bias")
                    val weight = Array(NUM_PUNCTS) { r ->
                        val row = weightArr.getJSONArray(r)
                        FloatArray(PAIR_FEATURES) { c -> row.getDouble(c).toFloat() }
                    }
                    val bias = FloatArray(NUM_PUNCTS) { r -> biasArr.getDouble(r).toFloat() }
                    val pairReadout = PairReadout(weight, bias)

                    fun parseDecode(obj: JSONObject?): DecodeConfig {
                        if (obj == null) return DecodeConfig()
                        return DecodeConfig(
                            keepBias = obj.optDouble("keep_bias", 0.22),
                            minSpanProb = obj.optDouble("min_span_prob", 0.66),
                            minPunctEditProb = obj.optDouble("min_punct_edit_prob", 0.55),
                            minNonseamPunctEditProb = obj.optDouble("min_nonseam_punct_edit_prob", 0.85),
                            minCaseEditProb = obj.optDouble("min_case_edit_prob", 0.60),
                            deleteOpeners = obj.optBoolean("delete_openers", false),
                            useItn = obj.optBoolean("use_itn", true)
                        )
                    }

                    val defaultDecode = parseDecode(root.optJSONObject("decode"))
                    val byAsr = HashMap<String, DecodeConfig>()
                    root.optJSONObject("decode_by_asr")?.let { byAsrObj ->
                        val keys = byAsrObj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            byAsr[k] = parseDecode(byAsrObj.optJSONObject(k))
                        }
                    }

                    val asrPrefixes = HashMap<String, String>()
                    val stylePrefixes = HashMap<String, String>()
                    root.optJSONObject("prefixes")?.let { prefixesObj ->
                        prefixesObj.optJSONObject("asr")?.let { asrObj ->
                            val ks = asrObj.keys()
                            while (ks.hasNext()) {
                                val k = ks.next()
                                asrPrefixes[k] = asrObj.getString(k)
                            }
                        }
                        prefixesObj.optJSONObject("style")?.let { styleObj ->
                            val ks = styleObj.keys()
                            while (ks.hasNext()) {
                                val k = ks.next()
                                stylePrefixes[k] = styleObj.getString(k)
                            }
                        }
                    }

                    return RuntimeConfig(
                        maxSeqLen = maxSeqLen,
                        crfWeights = crfWeights,
                        pairReadout = pairReadout,
                        defaultDecode = defaultDecode,
                        decodeByAsr = byAsr,
                        asrPrefixes = asrPrefixes,
                        stylePrefixes = stylePrefixes
                    )
                }
            }
        }

        // --- Byte-level BPE Tokenizer ---

        internal data class BpeWindow(
            val wordStart: Int,
            val wordEnd: Int,
            val inputIds: IntArray,
            val firstSubtokenIdx: IntArray
        )

        internal class BpeTokenizer(
            private val merges: Map<Long, Pair<Int, Int>>,
            private val byteTokenIds: IntArray,
            private val addedTokens: List<Pair<String, Int>>,
            val clsId: Int,
            val sepId: Int
        ) {
            private val piecesRegex = Regex(
                "'s|'t|'re|'ve|'m|'ll|'d| ?\\p{L}+| ?\\p{N}+| ?[^\\s\\p{L}\\p{N}]+|\\s+"
            )

            fun encodeWord(rawWord: String): IntArray {
                val nfc = Normalizer.normalize(rawWord, Normalizer.Form.NFC)
                val out = ArrayList<Int>(8)
                var pos = 0
                while (pos < nfc.length) {
                    var bestAt = Int.MAX_VALUE
                    var bestContent = ""
                    var bestId = -1
                    for ((content, id) in addedTokens) {
                        val found = nfc.indexOf(content, pos)
                        if (found >= 0) {
                            if (found < bestAt || (found == bestAt && content.length > bestContent.length)) {
                                bestAt = found
                                bestContent = content
                                bestId = id
                            }
                        }
                    }
                    if (bestId < 0) {
                        encodeTextSlice(nfc.substring(pos), out)
                        break
                    }
                    if (bestAt > pos) {
                        encodeTextSlice(nfc.substring(pos, bestAt), out)
                    }
                    out.add(bestId)
                    pos = bestAt + bestContent.length
                }
                return out.toIntArray()
            }

            private fun encodeTextSlice(slice: String, out: MutableList<Int>) {
                for (m in piecesRegex.findAll(slice)) {
                    encodePiece(m.value, out)
                }
            }

            private fun encodePiece(piece: String, out: MutableList<Int>) {
                val utf8 = piece.toByteArray(Charsets.UTF_8)
                val symbols = ArrayList<Int>(utf8.size)
                for (b in utf8) {
                    val tid = byteTokenIds[b.toInt() and 0xFF]
                    if (tid >= 0) symbols.add(tid)
                }
                while (symbols.size >= 2) {
                    var bestRank = Int.MAX_VALUE
                    var bestPos = -1
                    var bestMerged = -1
                    for (i in 0 until symbols.size - 1) {
                        val key = (symbols[i].toLong() shl 32) or (symbols[i + 1].toLong() and 0xFFFFFFFFL)
                        val entry = merges[key] ?: continue
                        val (rank, merged) = entry
                        if (rank < bestRank) {
                            bestRank = rank
                            bestPos = i
                            bestMerged = merged
                        }
                    }
                    if (bestPos < 0) break
                    symbols[bestPos] = bestMerged
                    symbols.removeAt(bestPos + 1)
                }
                out.addAll(symbols)
            }

            fun overlappingWindows(
                words: List<String>,
                maxTokens: Int,
                prefixIds: IntArray,
                overlap: Int
            ): List<BpeWindow> {
                if (words.isEmpty()) return emptyList()
                val room = (maxTokens - 2 - prefixIds.size).coerceAtLeast(1)
                val encoded = words.map { w ->
                    val ids = encodeWord(w)
                    if (ids.size > room) ids.copyOfRange(0, room) else ids
                }
                val windows = ArrayList<BpeWindow>()
                var start = 0
                while (start < words.size) {
                    val ids = ArrayList<Int>(maxTokens)
                    ids.add(clsId)
                    for (p in prefixIds) ids.add(p)
                    val firstList = ArrayList<Int>(room)
                    var end = start
                    var used = 0
                    while (end < words.size && used + encoded[end].size <= room) {
                        firstList.add(ids.size)
                        for (tid in encoded[end]) ids.add(tid)
                        used += encoded[end].size
                        end++
                    }
                    if (end == start) {
                        // Safety guard if an atom produced > room subtokens (trimmed above, so won't happen).
                        firstList.add(ids.size)
                        for (tid in encoded[end].take(room)) ids.add(tid)
                        end++
                    }
                    ids.add(sepId)
                    windows.add(
                        BpeWindow(
                            wordStart = start,
                            wordEnd = end,
                            inputIds = ids.toIntArray(),
                            firstSubtokenIdx = firstList.toIntArray()
                        )
                    )
                    if (end >= words.size) break
                    val span = (end - start).coerceAtLeast(1)
                    val effectiveOverlap = overlap.coerceAtMost((span - 1).coerceAtLeast(0))
                    start = (end - effectiveOverlap).coerceAtLeast(start + 1)
                }
                return windows
            }

            fun specialIdOrNull(token: String): Int? =
                addedTokens.firstOrNull { it.first == token }?.second

            companion object {
                fun gpt2ByteChars(): CharArray {
                    val chars = CharArray(256)
                    var next = 256
                    for (b in 0..255) {
                        val printable = (b in 0x21..0x7E) || (b in 0xA1..0xAC) || (b in 0xAE..0xFF)
                        chars[b] = if (printable) {
                            b.toChar()
                        } else {
                            (next++).toChar()
                        }
                    }
                    return chars
                }

                fun fromJson(jsonText: String): BpeTokenizer {
                    val root = JSONObject(jsonText)
                    val modelObj = root.getJSONObject("model")
                    val vocabObj = modelObj.getJSONObject("vocab")
                    val vocab = HashMap<String, Int>(vocabObj.length() * 2)
                    val keys = vocabObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        vocab[k] = vocabObj.getInt(k)
                    }

                    val byteChars = gpt2ByteChars()
                    val byteTokenIds = IntArray(256) { b ->
                        vocab[byteChars[b].toString()] ?: -1
                    }

                    val mergesArr = modelObj.getJSONArray("merges")
                    val merges = HashMap<Long, Pair<Int, Int>>(mergesArr.length() * 2)
                    for (rank in 0 until mergesArr.length()) {
                        val item = mergesArr.get(rank)
                        val left: String
                        val right: String
                        when (item) {
                            is JSONArray -> {
                                if (item.length() < 2) continue
                                left = item.getString(0)
                                right = item.getString(1)
                            }
                            is String -> {
                                val spaceIdx = item.indexOf(' ')
                                if (spaceIdx <= 0 || spaceIdx >= item.lastIndex) continue
                                left = item.substring(0, spaceIdx)
                                right = item.substring(spaceIdx + 1)
                            }
                            else -> continue
                        }
                        val lId = vocab[left] ?: continue
                        val rId = vocab[right] ?: continue
                        val mId = vocab[left + right] ?: continue
                        val key = (lId.toLong() shl 32) or (rId.toLong() and 0xFFFFFFFFL)
                        merges.putIfAbsent(key, rank to mId)
                    }

                    val addedList = ArrayList<Pair<String, Int>>()
                    var clsId: Int? = vocab["[CLS]"]
                    var sepId: Int? = vocab["[SEP]"]
                    root.optJSONArray("added_tokens")?.let { arr ->
                        for (i in 0 until arr.length()) {
                            val obj = arr.getJSONObject(i)
                            val content = obj.getString("content")
                            val id = obj.getInt("id")
                            if (content == "[CLS]") clsId = id
                            if (content == "[SEP]") sepId = id
                            if (content.trim().isNotEmpty()) {
                                addedList.add(content to id)
                            }
                        }
                    }
                    // Also allow prefix tokens stored directly in vocab if not in added_tokens
                    for (specialName in listOf("<asr:qwen3>", "<asr:parakeet>", "<asr:apple>", "<style:prose>", "<style:casual>")) {
                        if (addedList.none { it.first == specialName }) {
                            vocab[specialName]?.let { addedList.add(specialName to it) }
                        }
                    }
                    addedList.sortByDescending { it.first.length }

                    return BpeTokenizer(
                        merges = merges,
                        byteTokenIds = byteTokenIds,
                        addedTokens = addedList,
                        clsId = clsId ?: throw IllegalArgumentException("Tokenizer missing [CLS]"),
                        sepId = sepId ?: throw IllegalArgumentException("Tokenizer missing [SEP]")
                    )
                }
            }
        }

        // --- ProtectedTerms & Safety Vetoes ---

        internal class ProtectedTerms private constructor(
            private val terms: Set<String>
        ) {
            fun contains(word: String): Boolean = bare(word) in terms

            companion object {
                val EMPTY = ProtectedTerms(emptySet())

                fun create(rawTerms: Collection<String>): ProtectedTerms {
                    if (rawTerms.isEmpty()) return EMPTY
                    val set = HashSet<String>(rawTerms.size * 2)
                    for (term in rawTerms) {
                        for (part in term.trim().split(Regex("\\s+"))) {
                            val b = bare(part)
                            if (b.codePointCount(0, b.length) >= 2) {
                                set.add(b)
                            }
                        }
                    }
                    return ProtectedTerms(set)
                }

                private fun isWordChar(ch: Char): Boolean =
                    ch.isLetterOrDigit() || ch == '_'

                fun bare(word: String): String {
                    val lowered = Normalizer.normalize(word.lowercase(Locale.ROOT), Normalizer.Form.NFC)
                    var start = 0
                    while (start < lowered.length) {
                        val c = lowered[start]
                        if (isWordChar(c) || c == '$' || c == '#') break
                        start++
                    }
                    var end = lowered.length
                    while (end > start) {
                        val c = lowered[end - 1]
                        if (isWordChar(c) || c == '%') break
                        end--
                    }
                    return lowered.substring(start, end)
                }
            }
        }

        internal fun itnNorm(token: String): String {
            return token
                .trim('"', '\'', '(', ')', '[', ']', '{', '}', '\u201c', '\u201d', '\u2018', '\u2019', '`')
                .trimEnd(',', '.', '?', '!', ';', ':')
                .lowercase(Locale.ROOT)
        }

        internal fun surfaceLocked(word: String): Boolean {
            if (word.any { isCjk(it) }) return true
            if (word.any { it in "\u3002\u3001\uff0c\uff01\uff1f\uff1a\uff1b" }) return true
            if (word.any { it in "@/\\_`-" } || word.startsWith("--")) return true
            val hasDigit = word.any { it.isDigit() }
            if (hasDigit && itnNorm(word).any { it !in '0'..'9' }) return true
            for (i in 0 until word.length - 1) {
                if (word[i].isLowerCase() && word[i + 1].isUpperCase()) return true
            }
            if (word.contains('.')) {
                val alphaParts = word.split('.').count { part -> part.any { it.isLetterOrDigit() } }
                if (alphaParts > 1) return true
            }
            return false
        }

        internal fun caseLocked(word: String): Boolean =
            surfaceLocked(word) || word.any { it.isDigit() }

        private fun isVocalBackchannel(bare: String): Boolean =
            bare == "uh-huh" || bare == "mm-hmm" || bare == "mm-hm" || bare == "uh-uh"

        private fun isNegation(bare: String): Boolean =
            bare in NEGATION_WORDS || bare.endsWith("n't")

        private fun isProtectedWord(word: String, terms: ProtectedTerms): Boolean {
            val bare = itnNorm(word).replace('\u2019', '\'')
            if (isVocalBackchannel(bare)) return terms.contains(word)
            return terms.contains(word) ||
                caseLocked(word) ||
                word.any { isCjk(it) } ||
                word.contains('-') ||
                isNegation(bare)
        }

        private fun endsTerminal(word: String): Boolean {
            val trimmed = word.trimEnd('"', '\'', '\u201d', '\u2019', ')', ']', '}', '\u00bb')
            return trimmed.isNotEmpty() && trimmed.last() in charArrayOf('.', '?', '!', '\u3002', '\uff1f', '\uff01')
        }

        private fun startsUppercaseLetter(word: String): Boolean {
            val trimmed = word.trimStart('"', '\'', '(', '[', '{', '\u201c', '\u2018', '\u00ab')
            return trimmed.firstOrNull()?.isUpperCase() == true
        }

        private fun isQuotative(words: List<String>, i: Int): Boolean {
            if (i <= 0 || i + 1 >= words.size || itnNorm(words[i]) != "like") return false
            val left = itnNorm(words[i - 1]).replace('\u2019', '\'')
            val rightRaw = words[i + 1]
            val right = itnNorm(rightRaw).replace('\u2019', '\'')
            if (left !in QUOTATIVE_LEFT) return false
            val rightFirst = rightRaw.firstOrNull()
            return (rightFirst != null && rightFirst in charArrayOf('"', '\u201c', '\u2018')) || right in QUOTATIVE_RIGHT
        }

        private fun isSubordinateIMean(words: List<String>, actions: Array<ActionKind>, i: Int): Boolean {
            if (i <= 0 || i + 1 >= words.size) return false
            if (actions[i] != ActionKind.DELETE_FILLER || actions[i + 1] != ActionKind.DELETE_FILLER) return false
            if (itnNorm(words[i]) != "i" || itnNorm(words[i + 1]) != "mean") return false
            if (words[i - 1].lastOrNull()?.isLetterOrDigit() != true) return false
            return itnNorm(words[i - 1]) in SUBORDINATORS_FOR_I_MEAN
        }

        private fun isGrammaticalVerbLike(words: List<String>, i: Int): Boolean {
            if (i <= 0 || i + 1 >= words.size || itnNorm(words[i]) != "like") return false
            val prevRaw = words[i - 1]
            val prevLast = prevRaw.lastOrNull() ?: return false
            if (!prevLast.isLetterOrDigit() && prevLast != '\'' && prevLast != '\u2019') return false
            val left = itnNorm(prevRaw).replace('\u2019', '\'')
            val right = itnNorm(words[i + 1]).replace('\u2019', '\'')
            val isGerund = right.length >= 5 && right.endsWith("ing") &&
                right !in setOf("anything", "everything", "nothing", "something")
            val isDefiniteObjOrGerund = isGerund || right in DEFINITE_OBJ_RIGHT
            val isAnyNpOrGerund = isDefiniteObjOrGerund || right == "a" || right == "an"
            val prev2 = if (i >= 2) {
                val p2 = words[i - 2]
                val last = p2.lastOrNull()
                if (last != null && (last.isLetterOrDigit() || last == '\'' || last == '\u2019')) {
                    itnNorm(p2).replace('\u2019', '\'')
                } else null
            } else null

            return when (left) {
                "don't", "doesn't", "didn't" -> isAnyNpOrGerund
                "do", "does", "did" -> isDefiniteObjOrGerund &&
                    prev2 != null &&
                    prev2 !in AUX_BLOCK_BEFORE_DO_LIKE
                "actually", "really" -> isAnyNpOrGerund &&
                    prev2 != null &&
                    prev2 in setOf("i", "you", "we", "they", "who")
                else -> false
            }
        }

        private fun isIdiomaticLaLa(words: List<String>, i: Int): Boolean {
            if (itnNorm(words[i]) != "la") return false
            return (i + 1 < words.size && itnNorm(words[i + 1]) == "la") ||
                (i > 0 && itnNorm(words[i - 1]) == "la")
        }

        private fun isClauseBoundaryRepeat(words: List<String>, start: Int, end: Int): Boolean {
            if (end - start != 1 || start == 0 || end + 1 >= words.size) return false
            val word = words[start]
            if (!word.endsWith(',')) return false
            val bare = itnNorm(word)
            if (bare !in setOf("it", "that", "this") || itnNorm(words[end]) != bare) return false
            val prevRaw = words[start - 1]
            if (prevRaw.lastOrNull()?.isLetterOrDigit() != true) return false
            val prev = itnNorm(prevRaw)
            if (prev in CLAUSE_REPEAT_BLOCKED_PREV) return false
            if (start == 1 && prev in CLAUSE_REPEAT_PREP_PREV) return false
            val next2 = itnNorm(words[end + 1]).replace('\u2019', '\'')
            return next2 !in CLAUSE_REPEAT_BLOCKED_NEXT2
        }

        private fun isClauseFinalActually(
            words: List<String>,
            actions: Array<ActionKind>,
            start: Int,
            end: Int
        ): Boolean {
            if (end - start < 2) return false
            val hasCorr = (start until end).any { actions[it] == ActionKind.DELETE_CORRECTION }
            if (!hasCorr || itnNorm(words[end - 1]) != "actually") return false
            if (end == words.size || endsTerminal(words[end - 1])) return true
            val stem = words[end - 1].trimEnd('"', '\'', '\u201d', '\u2019', ')', ']', '}')
            return stem.endsWith(';') || stem.endsWith(':')
        }

        private fun pairedReplacementAllows(
            words: List<String>,
            start: Int,
            end: Int,
            i: Int,
            terms: ProtectedTerms
        ): Boolean {
            if (end >= words.size) return false
            val word = words[i]
            val bare = itnNorm(word).replace('\u2019', '\'')
            val right = words[end]
            val rightBare = itnNorm(right).replace('\u2019', '\'')
            if (isNegation(bare)) {
                val cueNo = bare == "no" &&
                    rightBare !in setOf("what", "why", "how", "where", "who", "when") &&
                    (start until end).any { j ->
                        itnNorm(words[j]) in setOf("wait", "sorry", "mean", "meant", "instead", "rather")
                    }
                if (!cueNo && !isNegation(rightBare)) return false
            }
            if (word.any { it.isDigit() } && !right.any { it.isDigit() } && formatNumber(listOf(right)) == null) {
                return false
            }
            if (word.any { isCjk(it) } && !right.any { isCjk(it) }) {
                return false
            }
            if ((surfaceLocked(word) || word.contains('-')) &&
                !surfaceLocked(right) &&
                !right.contains('-') &&
                !(startsUppercaseLetter(word) && startsUppercaseLetter(right))
            ) {
                return false
            }
            if (terms.contains(word) &&
                !terms.contains(right) &&
                !surfaceLocked(right) &&
                !(startsUppercaseLetter(word) && startsUppercaseLetter(right))
            ) {
                return false
            }
            return true
        }

        private fun repeatedMask(
            words: List<String>,
            actions: Array<ActionKind>,
            start: Int,
            end: Int
        ): BooleanArray {
            val len = end - start
            val validTail = BooleanArray(len + 1)
            val stepEnd = arrayOfNulls<Pair<Int, Boolean>>(len)
            validTail[len] = true
            for (off in len - 1 downTo 0) {
                val idx = start + off
                if (actions[idx] == ActionKind.DELETE_FILLER && validTail[off + 1]) {
                    validTail[off] = true
                    stepEnd[off] = (off + 1) to false
                    continue
                }
                for (nextOff in len downTo off + 1) {
                    if (!validTail[nextOff]) continue
                    val n = nextOff - off
                    if (end + n <= words.size &&
                        (end until end + n).all { !actions[it].isDelete } &&
                        (0 until n).all { k ->
                            val a = itnNorm(words[idx + k])
                            val b = itnNorm(words[end + k])
                            a.isNotEmpty() && a == b
                        } &&
                        !(n == 1 && itnNorm(words[idx]) in setOf("no", "not", "never"))
                    ) {
                        validTail[off] = true
                        stepEnd[off] = nextOff to true
                        break
                    }
                }
            }
            val mask = BooleanArray(len)
            val firstStart = (0 until len).firstOrNull { validTail[it] }
            if (firstStart != null) {
                var cur: Int = firstStart
                while (cur < len) {
                    val step = stepEnd[cur] ?: break
                    if (step.second) {
                        for (k in cur until step.first) mask[k] = true
                    }
                    cur = step.first
                }
            }
            return mask
        }

        internal fun enforceSafetyVetoes(
            words: List<String>,
            actions: Array<ActionKind>,
            paired: BooleanArray,
            terms: ProtectedTerms
        ): Int {
            var restored = 0
            var start = 0
            while (start < actions.size) {
                if (!actions[start].isDelete) {
                    start++
                    continue
                }
                var end = start + 1
                if (actions[start] == ActionKind.DELETE_FILLER || actions[start] == ActionKind.DELETE_OPENER) {
                    val kind = actions[start]
                    while (end < actions.size && actions[end] == kind) end++
                } else {
                    while (end < actions.size && actions[end].isDelete) end++
                }

                val prevKept = (start - 1 downTo 0).firstOrNull { !actions[it].isDelete }
                val termIdx = if (prevKept != null && !endsTerminal(words[prevKept])) {
                    (start until end).firstOrNull { endsTerminal(words[it]) }
                } else null

                if (termIdx != null && !(start..termIdx).all { actions[it] == ActionKind.DELETE_FILLER }) {
                    val n = termIdx + 1 - start
                    val exactRepeat = end + n <= words.size &&
                        (end until end + n).all { !actions[it].isDelete } &&
                        (0 until n).all { k ->
                            val a = itnNorm(words[start + k])
                            val b = itnNorm(words[end + k])
                            a.isNotEmpty() && a == b
                        } &&
                        !(n == 1 && (itnNorm(words[start]) in setOf("no", "not", "never") || !endsTerminal(words[end])))
                    if (!exactRepeat) {
                        for (k in start..termIdx) actions[k] = ActionKind.KEEP
                        restored += n
                        start = termIdx + 1
                        continue
                    }
                }

                val len = end - start
                val spanPaired = start == 0 || !paired[start - 1] || actions[start - 1].isDelete
                val repeated = repeatedMask(words, actions, start, end)
                val veto = isClauseFinalActually(words, actions, start, end) ||
                    isClauseBoundaryRepeat(words, start, end) ||
                    (start until end).any { i ->
                        ((isQuotative(words, i) || isGrammaticalVerbLike(words, i)) && actions[i].isDelete) ||
                            isIdiomaticLaLa(words, i) ||
                            (!repeated[i - start] &&
                                isProtectedWord(words[i], terms) &&
                                !(spanPaired && paired[i] && pairedReplacementAllows(words, start, end, i, terms)))
                    }
                if (veto) {
                    for (k in start until end) actions[k] = ActionKind.KEEP
                    restored += len
                } else {
                    for (i in start until end) {
                        if (isSubordinateIMean(words, actions, i)) {
                            actions[i] = ActionKind.KEEP
                            actions[i + 1] = ActionKind.KEEP
                            restored += 2
                        }
                    }
                }
                start = end
            }
            if (actions.all { it.isDelete }) {
                restored += actions.size
                actions.fill(ActionKind.KEEP)
            }
            return restored
        }

        // --- Deterministic Inverse Text Normalization (Numbers, Clock Times, Units, Emails, URLs, Code) ---

        private val INTEGER_REGEX = Regex("^(?:\\d{1,3}(?:,\\d{3})+|\\d+)$")
        private val DIGITS_REGEX = Regex("^\\d+$")
        private val DIGIT_REGEX = Regex("^\\d$")
        private val DECIMAL_REGEX = Regex("^(?:\\d{1,3}(?:,\\d{3})+|\\d+)\\.\\d+$")
        private val WRITTEN_REGEX = Regex("^(?:[\$\u20ac\u00a3]?\\d[\\d,]*(?:\\.\\d+)?(?:%|k|st|nd|rd|th)?|\\d{1,2}:\\d{2}(?:am|pm)?)$")
        private val HOST_TLD_REGEX = Regex("[a-z0-9]\\.([a-z]{2,})$")
        private val CODE_MARK_REGEX = Regex("[_/\\-.:@#=~+]")
        private val IDENTIFIER_REGEX = Regex("^[a-z][a-z0-9]*$")
        private val LEAD_WRAP_REGEX = Regex("^[(\\[{\"\u201c\u2018\u2014\u2013]+")
        private val TRAIL_WRAP_REGEX = Regex("[,.?!:;)}\\]\u201d\u2019]+$")
        private val CLOCK_DOT_REGEX = Regex("(?i)^([(\"'\\[]*)(\\d{1,2})\\.([0-5]\\d)(am|pm)?([,.?!;:)\"'\\]]*)$")

        private enum class NumLast { ONE, TEEN, TEN, HUNDRED, SCALE, NUM }

        private data class ParsedNum(val whole: Long?, val written: String)

        private fun groupThousands(value: Long): String {
            val digits = value.toString()
            if (digits.length <= 3) return digits
            val sb = StringBuilder(digits.length + digits.length / 3)
            for (i in digits.indices) {
                if (i > 0 && (digits.length - i) % 3 == 0) sb.append(',')
                sb.append(digits[i])
            }
            return sb.toString()
        }

        private fun isDigitString(words: List<String>): Boolean =
            words.size >= 2 && words.all { w ->
                val v = ONES_MAP[w]
                (v != null && v < 10L) || DIGIT_REGEX.matches(w)
            }

        private fun formatDigitString(words: List<String>): String = buildString {
            for (w in words) {
                val v = ONES_MAP[w]
                if (v != null && v < 10L) append(v) else append(w)
            }
        }

        private fun parseIntWords(words: List<String>): Long? {
            if (words.isEmpty()) return null
            if (words.size == 1 && INTEGER_REGEX.matches(words[0])) {
                return words[0].replace(",", "").toLongOrNull()
            }
            if (isDigitString(words)) return null
            var total = 0L
            var current = 0L
            var last: NumLast? = null
            var any = false
            for (w in words) {
                if (w == "and") {
                    if (!any || (last != NumLast.HUNDRED && last != NumLast.SCALE)) return null
                    continue
                }
                if (DIGITS_REGEX.matches(w)) {
                    if (last != null) return null
                    current = w.toLongOrNull() ?: return null
                    last = NumLast.NUM
                } else {
                    val oneVal = ONES_MAP[w]
                    if (oneVal != null) {
                        if (w == "oh" || last == NumLast.ONE || last == NumLast.TEEN || last == NumLast.NUM) return null
                        if (last == NumLast.TEN && oneVal >= 10L) return null
                        current += oneVal
                        last = if (oneVal >= 10L) NumLast.TEEN else NumLast.ONE
                    } else {
                        val tenVal = TENS_MAP[w]
                        if (tenVal != null) {
                            if (last == NumLast.ONE || last == NumLast.TEEN || last == NumLast.TEN || last == NumLast.NUM) return null
                            current += tenVal
                            last = NumLast.TEN
                        } else if (w == "hundred") {
                            if (last == NumLast.HUNDRED) return null
                            current = when {
                                current == 0L -> 100L
                                current < 100L -> current * 100L
                                else -> return null
                            }
                            last = NumLast.HUNDRED
                        } else {
                            val scale = SCALES_MAP[w] ?: return null
                            if (last == NumLast.SCALE) return null
                            val factor = max(current, 1L)
                            if (factor > Long.MAX_VALUE / scale) return null
                            total += factor * scale
                            current = 0L
                            last = NumLast.SCALE
                        }
                    }
                }
                any = true
            }
            return if (any) total + current else null
        }

        private fun parseNumberValue(words: List<String>): ParsedNum? {
            if (words.isEmpty()) return null
            if (words.size == 1 && DECIMAL_REGEX.matches(words[0])) {
                return ParsedNum(whole = null, written = words[0].replace(",", ""))
            }
            val pointIdx = words.indexOf("point")
            if (pointIdx >= 0) {
                val left = words.subList(0, pointIdx)
                val right = words.subList(pointIdx + 1, words.size)
                if (right.isEmpty()) return null
                val leftNum = if (left.isEmpty()) 0L else (parseIntWords(left) ?: return null)
                val frac = StringBuilder()
                for (w in right) {
                    val d = ONES_MAP[w]?.takeIf { it < 10L }
                    if (d != null) {
                        frac.append(d)
                    } else if (DIGITS_REGEX.matches(w)) {
                        frac.append(w)
                    } else {
                        return null
                    }
                }
                return ParsedNum(whole = null, written = "$leftNum.$frac")
            }
            val whole = parseIntWords(words) ?: return null
            return ParsedNum(whole = whole, written = whole.toString())
        }

        private fun isTimeLead(prev: String): Boolean {
            if (prev.isEmpty() || endsTerminal(prev)) return false
            val stem = prev.trimEnd('"', '\'', '(', ')', '[', ']', '}', '\u201d', '\u2019')
            if (stem.endsWith(',') || stem.endsWith(';') || stem.endsWith(':')) return false
            return itnNorm(prev) in TIME_LEADS
        }

        private fun isTimeFollower(next: String): Boolean {
            val w = itnNorm(next)
            return w in MERIDIEMS || w in setOf("o'clock", "hours", "local", "utc", "gmt", "est", "pst", "cet")
        }

        private fun formatSpokenTime(words: List<String>, timeLead: Boolean, timeFollower: Boolean): String? {
            if (words.size < 2) return null
            val core = words.toMutableList()
            var ampm = ""
            val last = core.lastOrNull()
            if (last in setOf("am", "pm", "a.m", "p.m")) {
                ampm = core.removeAt(core.lastIndex).replace(".", "")
            } else if (core.size >= 3) {
                val a = core[core.size - 2]
                val b = core[core.size - 1]
                if ((a == "a" || a == "p") && b == "m") {
                    ampm = a + b
                    core.removeAt(core.lastIndex)
                    core.removeAt(core.lastIndex)
                }
            }
            if (core.isEmpty()) return null
            val clockAnchor = core.last() in setOf("hours", "local", "utc", "gmt", "est", "pst", "cet")
            if (clockAnchor) core.removeAt(core.lastIndex)

            fun withMeridiem(t: String): String = if (ampm.isEmpty()) t else "$t $ampm"
            fun hour12(w: String): Long? = parseIntWords(listOf(w))?.takeIf { it in 1L..12L }

            if (core.size == 2 && core[1] == "o'clock") {
                return hour12(core[0])?.let { hh -> withMeridiem("$hh:00") }
            }
            if (ampm.isNotEmpty() && core.size == 1) {
                return hour12(core[0])?.let { hh -> "$hh $ampm" }
            }
            if (core.size >= 2) {
                val explicitAnchor = ampm.isNotEmpty() || clockAnchor || timeFollower
                if (!explicitAnchor && !timeLead) return null
                val split = if (core.size >= 3 && core[0] == "twenty" && core[1] in setOf("one", "two", "three")) 2 else 1
                val hh = if (ampm.isEmpty()) {
                    parseIntWords(core.subList(0, split))?.takeIf { it <= 23L } ?: return null
                } else {
                    hour12(core[0]) ?: return null
                }
                if (!explicitAnchor && (hh == 19L || hh == 20L)) return null
                val rest = core.subList(split, core.size)
                if (rest.size == 2 && rest[0] == "oh") {
                    if (ampm.isEmpty()) return null
                    val mm = parseIntWords(rest.subList(1, 2))?.takeIf { it in 1L..9L } ?: return null
                    return "$hh:${mm.toString().padStart(2, '0')} $ampm"
                }
                val explicitMins = rest.size == 1 && rest[0].length == 2 && DIGITS_REGEX.matches(rest[0])
                val mm = parseIntWords(rest)?.takeIf { it <= 59L && (explicitMins || it >= 10L) } ?: return null
                return withMeridiem("$hh:${mm.toString().padStart(2, '0')}")
            }
            return null
        }

        internal fun formatNumber(
            tokens: List<String>,
            prev: String? = null,
            next: String? = null
        ): String? {
            val norms = tokens.map { itnNorm(it) }.filter { it.isNotEmpty() }
            val count = norms.size
            if (count == 0) return null
            if (next != null && itnNorm(next) in setOf("hundred", "thousand", "million", "billion", "trillion")) {
                return null
            }
            if (count == 1 && WRITTEN_REGEX.matches(norms[0])) {
                return tokens[0]
            }
            // "forty two dollars and fifty cents" -> "$42.50"
            if (count >= 4 && (norms[count - 1] == "cent" || norms[count - 1] == "cents")) {
                val at = norms.indexOfFirst { CURRENCY_MAP.containsKey(it) }
                if (at > 0) {
                    val sym = CURRENCY_MAP[norms[at]].orEmpty()
                    var centsSlice = norms.subList(at + 1, count - 1)
                    if (centsSlice.firstOrNull() == "and") {
                        centsSlice = centsSlice.subList(1, centsSlice.size)
                    }
                    val whole = parseIntWords(norms.subList(0, at))
                    val cents = parseIntWords(centsSlice)
                    if (whole != null && cents != null && cents < 100L) {
                        val wholeStr = if (whole >= 1000L) groupThousands(whole) else whole.toString()
                        return "$sym$wholeStr.${cents.toString().padStart(2, '0')}"
                    }
                }
            }
            if (count >= 2) {
                val curSym = CURRENCY_MAP[norms[count - 1]]
                if (curSym != null) {
                    val parsed = parseNumberValue(norms.subList(0, count - 1))
                    if (parsed != null) {
                        return when {
                            parsed.whole != null && parsed.whole >= 1000L -> "$curSym${groupThousands(parsed.whole)}"
                            else -> "$curSym${parsed.written}"
                        }
                    }
                }
                if (norms[count - 1] == "percent" || norms[count - 1] == "percentage") {
                    val parsed = parseNumberValue(norms.subList(0, count - 1))
                    if (parsed != null) return "${parsed.written}%"
                }
            }
            val leadFlag = prev != null && isTimeLead(prev)
            val followFlag = next != null && isTimeFollower(next)
            formatSpokenTime(norms, leadFlag, followFlag)?.let { return it }

            ORDINALS_MAP[norms[count - 1]]?.let { (ordVal, suffix) ->
                if (count == 1) {
                    if ((next != null && itnNorm(next) in setOf("one", "ones")) ||
                        (norms[0] == "second" && prev != null &&
                            itnNorm(prev) in setOf("a", "another", "each", "every", "one", "per", "split"))
                    ) {
                        return null
                    }
                    return "$ordVal$suffix"
                }
                val prefix = parseIntWords(norms.subList(0, count - 1)) ?: return null
                return "${prefix + ordVal}$suffix"
            }

            if (count >= 2 && (norms[count - 1] == "k" || norms[count - 1] == "grand")) {
                parseIntWords(norms.subList(0, count - 1))?.let { return "${it}k" }
            }
            if (isDigitString(norms)) {
                return formatDigitString(norms)
            }
            if (count >= 3 && norms[count - 2] == "oh") {
                val last = norms[count - 1]
                val digit = ONES_MAP[last]?.takeIf { it < 10L }
                    ?: if (DIGIT_REGEX.matches(last)) last.toLongOrNull() else null
                val prefix = parseIntWords(norms.subList(0, count - 2))
                if (prefix != null && digit != null && prefix in 10L..99L) {
                    return "${prefix}0$digit"
                }
            }
            return parseNumberValue(norms)?.written
        }

        internal fun formatUnit(tokens: List<String>): String? {
            val norms = tokens.map { itnNorm(it) }.filter { it.isNotEmpty() }
            val count = norms.size
            if (count < 2) return null
            if (count >= 3 &&
                (norms[count - 2] == "degree" || norms[count - 2] == "degrees") &&
                (norms[count - 1] == "fahrenheit" || norms[count - 1] == "celsius")
            ) {
                val parsed = parseNumberValue(norms.subList(0, count - 2)) ?: return null
                val scale = if (norms[count - 1] == "fahrenheit") "\u00b0F" else "\u00b0C"
                return "${parsed.written} $scale"
            }
            val writtenUnit = UNITS_MAP[norms[count - 1]] ?: return null
            val parsed = parseNumberValue(norms.subList(0, count - 1)) ?: return null
            if (norms[count - 1] in setOf("second", "minute", "hour", "milligram") &&
                parsed.whole != null && parsed.whole != 1L
            ) {
                return null
            }
            return "${parsed.written} $writtenUnit"
        }

        private fun symbolJoin(norms: List<String>): String {
            val sb = StringBuilder()
            var i = 0
            while (i < norms.size) {
                val w = norms[i]
                val next = norms.getOrNull(i + 1)
                if (w == "forward" && next == "slash") {
                    sb.append('/')
                    i += 2
                    continue
                }
                if (w == "colon" && next == "colon") {
                    sb.append("::")
                    i += 2
                    continue
                }
                sb.append(SYMBOLS_MAP[w] ?: w)
                i++
            }
            return sb.toString()
        }

        internal fun formatEmail(tokens: List<String>): String? {
            val norms = tokens.map { itnNorm(it) }.filter { it.isNotEmpty() }
            if (norms.isEmpty()) return null
            val at = norms.indexOf("at")
            if (at < 0 && !norms.joinToString("").contains('@')) return null
            if (at >= 0) {
                val local = norms.subList(0, at)
                if (local.isEmpty()) return null
                for (i in 0 until local.size - 1) {
                    if (SYMBOLS_MAP[local[i]] == null && SYMBOLS_MAP[local[i + 1]] == null) {
                        return null
                    }
                }
            }
            val joined = symbolJoin(norms)
            if (joined.count { it == '@' } != 1) return null
            val parts = joined.split('@')
            if (parts.size != 2 || parts[0].isEmpty() || !parts[1].contains('.')) return null
            val tld = parts[1].substringAfterLast('.')
            if (tld.length < 2 || !tld.all { it.isLetter() }) return null
            return joined
        }

        internal fun formatUrl(tokens: List<String>): String? {
            val norms = tokens.map { itnNorm(it) }.filter { it.isNotEmpty() }
            if (norms.isEmpty()) return null
            val joined = symbolJoin(norms)
            val scheme = joined.startsWith("http://") || joined.startsWith("https://") || joined.startsWith("www.")
            val host = joined.substringBefore('/')
            val tldMatch = HOST_TLD_REGEX.find(host)
            val bare = tldMatch != null &&
                tldMatch.groupValues[1] in WEB_TLDS &&
                (joined.contains('/') || norms.contains("dot"))
            return if (scheme || bare) joined else null
        }

        private fun codeSymbol(w: String): String? = when (w) {
            "dot" -> "."
            "slash" -> "/"
            "backslash" -> "\\"
            "colon" -> ":"
            "dash", "hyphen", "minus" -> "-"
            "underscore" -> "_"
            "plus" -> "+"
            "hash" -> "#"
            "equals" -> "="
            "ampersand" -> "&"
            "tilde" -> "~"
            else -> null
        }

        private sealed class CodePiece {
            data class Word(val text: String) : CodePiece()
            data class Sym(val text: String) : CodePiece()
        }

        private fun parseCodePieces(norms: List<String>): List<CodePiece> {
            val hasSlash = norms.contains("slash")
            val pieces = ArrayList<CodePiece>(norms.size)
            var i = 0
            while (i < norms.size) {
                val w = norms[i]
                val next = norms.getOrNull(i + 1)
                if (w == "forward" && next == "slash") {
                    pieces.add(CodePiece.Sym("/"))
                    i += 2
                    continue
                }
                if (w == "colon" && next == "colon") {
                    pieces.add(CodePiece.Sym("::"))
                    i += 2
                    continue
                }
                if (i == 0 && w == "at" && hasSlash) {
                    pieces.add(CodePiece.Sym("@"))
                    i++
                    continue
                }
                val sym = codeSymbol(w)
                pieces.add(if (sym != null) CodePiece.Sym(sym) else CodePiece.Word(w))
                i++
            }
            return pieces
        }

        private fun symbolCode(norms: List<String>): String? {
            val pieces = parseCodePieces(norms)
            val symCount = pieces.count { it is CodePiece.Sym }
            if (symCount == 0 || pieces.size < 2) return null
            for (i in 0 until pieces.size - 1) {
                val a = pieces[i]
                val b = pieces[i + 1]
                if (a is CodePiece.Word && b is CodePiece.Word) {
                    val spelled = a.text.length == 1 &&
                        (b.text.length == 1 || b.text.all { it in '0'..'9' })
                    if (!spelled) return null
                }
            }
            for (i in 0 until pieces.size - 1) {
                val a = pieces[i]
                val b = pieces[i + 1]
                if (a is CodePiece.Sym && a.text == "." && b is CodePiece.Word && b.text in DOT_PROSE_NOUNS) {
                    return null
                }
            }
            val embeddedCode = pieces.any { it is CodePiece.Word && CODE_MARK_REGEX.containsMatchIn(it.text) }
            if (!embeddedCode && pieces.size >= 2) {
                val p0 = pieces[0]
                val p1 = pieces[1]
                if (p0 is CodePiece.Sym && p0.text == "." && p1 is CodePiece.Word && p1.text.length > 1 && p1.text !in LEADING_DOT_ALLOWLIST) {
                    return null
                }
            }
            if (symCount == 1 && !embeddedCode) {
                if (pieces.last() is CodePiece.Sym) return null
                if (pieces.size == 2 && pieces[0] is CodePiece.Sym && pieces[1] is CodePiece.Word) {
                    val r = (pieces[1] as CodePiece.Word).text
                    if (r in SYMBOL_META_NOUNS) return null
                }
                if (pieces.size == 3 && pieces[0] is CodePiece.Word && pieces[1] is CodePiece.Sym && pieces[2] is CodePiece.Word) {
                    val left = (pieces[0] as CodePiece.Word).text
                    val sym = (pieces[1] as CodePiece.Sym).text
                    val right = (pieces[2] as CodePiece.Word).text
                    if (sym != "_" && sym != "::") {
                        if (right in SYMBOL_META_NOUNS) return null
                        if (sym == "/" && left in SLASH_PROSE_MODIFIERS) return null
                        if (sym == "." && left in setOf("a", "an", "the", "these", "those")) return null
                    }
                }
            }
            val joined = buildString {
                for (p in pieces) {
                    when (p) {
                        is CodePiece.Word -> append(p.text)
                        is CodePiece.Sym -> append(p.text)
                    }
                }
            }
            return if (CODE_MARK_REGEX.containsMatchIn(joined)) joined else null
        }

        private fun trimmedCore(raw: String): String = raw
            .trim('"', '\'', '(', ')', '[', ']', '{', '}', '\u201c', '\u201d', '\u2018', '\u2019', '`')
            .trimEnd(',', '.', '?', '!', ';', ':')

        private fun hasInternalUpper(raw: String): Boolean {
            val core = trimmedCore(raw)
            for (i in 0 until core.length - 1) {
                if (core[i].isLowerCase() && core[i + 1].isUpperCase()) return true
            }
            return false
        }

        private fun hasCasingStyleTail(words: List<Pair<String, String>>): Boolean {
            for (i in 0 until words.size - 1) {
                if (words[i + 1].second == "case" &&
                    words[i].second in setOf("camel", "snake", "kebab", "pascal", "title", "upper", "lower")
                ) {
                    return true
                }
            }
            return false
        }

        private fun lowerCamel(words: List<Pair<String, String>>): String {
            val sb = StringBuilder()
            words.forEachIndexed { idx, (raw, lower) ->
                if (hasInternalUpper(raw)) {
                    val core = trimmedCore(raw)
                    if (core.isNotEmpty()) {
                        val first = core[0]
                        sb.append(if (idx == 0) first.lowercaseChar() else first.uppercaseChar())
                        sb.append(core.substring(1))
                        return@forEachIndexed
                    }
                }
                if (idx == 0) {
                    sb.append(lower)
                } else if (lower.isNotEmpty()) {
                    sb.append(lower[0].uppercaseChar()).append(lower.substring(1))
                }
            }
            return sb.toString()
        }

        internal fun formatCode(tokens: List<String>): String? {
            val pairs = tokens.mapNotNull { t ->
                val n = itnNorm(t)
                if (n.isNotEmpty()) t to n else null
            }
            if (pairs.isEmpty()) return null
            val norms = pairs.map { it.second }
            symbolCode(norms)?.let { return it }
            if (parseCodePieces(norms).any { it is CodePiece.Sym }) return null

            val explicit: List<Pair<String, String>>? = when {
                pairs.size >= 2 && pairs[0].second == "camel" && pairs[1].second == "case" ->
                    pairs.subList(2, pairs.size)
                pairs.size >= 3 && pairs[0].second == "lower" && pairs[1].second == "camel" && pairs[2].second == "case" ->
                    pairs.subList(3, pairs.size)
                pairs[0].second == "camelcase" ->
                    pairs.subList(1, pairs.size)
                else -> null
            }
            if (explicit != null) {
                if (explicit.size in 2..6 &&
                    explicit.all { IDENTIFIER_REGEX.matches(it.second) } &&
                    !hasCasingStyleTail(explicit) &&
                    explicit[0].second !in EXPLICIT_CAMEL_HEAD_BLOCKLIST
                ) {
                    return lowerCamel(explicit)
                }
                return null
            }

            // Unprefixed camelCase identifier
            if (pairs.size !in 2..6 ||
                !pairs.all { IDENTIFIER_REGEX.matches(it.second) } ||
                hasCasingStyleTail(pairs) ||
                pairs.any { it.second in PROSE_CAMEL_BLOCKLIST }
            ) {
                return null
            }
            for (i in 1 until pairs.size) {
                if ((0 until i).any { pairs[it].second == pairs[i].second }) return null
            }
            if (pairs.any { hasInternalUpper(it.first) }) return lowerCamel(pairs)
            val head = pairs[0].second
            val tail = pairs.subList(1, pairs.size)
            val isKnownStem = when (head) {
                "use" -> tail.any { it.second in REACT_HOOK_STEMS } ||
                    (pairs.size >= 3 && ((tail[0].second == "layout" && tail[1].second == "effect") ||
                        ((tail[0].second == "local" || tail[0].second == "session") && tail[1].second == "storage")))
                "get", "set" -> if (pairs.size == 2) {
                    tail[0].second in setOf("attribute", "immediate", "interval", "item", "property", "state", "timeout")
                } else {
                    pairs.size >= 4 && pairs.subList(2, pairs.size - 1).any { it.second == "by" }
                }
                "find", "fetch", "load", "select", "query", "delete", "remove", "lookup", "filter", "sort", "group" ->
                    pairs.size >= 4 && pairs.subList(2, pairs.size - 1).any { it.second == "by" }
                "on", "handle" -> when (pairs.size) {
                    2 -> tail[0].second in EVENT_HANDLER_SINGLE
                    3 -> tail[0].second in setOf("key", "mouse", "pointer", "touch") &&
                        tail[1].second in setOf("down", "enter", "leave", "move", "press", "up")
                    else -> false
                }
                else -> false
            }
            return if (isKnownStem) lowerCamel(pairs) else null
        }

        internal fun formatItnWithContext(
            kind: ItnKind,
            tokens: List<String>,
            prev: String?,
            next: String?
        ): String? {
            if (tokens.isEmpty()) return null
            val cores = tokens.toMutableList()
            val first = cores[0]
            var lead = ""
            val leadMatch = LEAD_WRAP_REGEX.find(first)
            if (leadMatch != null && leadMatch.range.first == 0 && leadMatch.value.length < first.length) {
                lead = leadMatch.value
                cores[0] = first.substring(lead.length)
            }
            val lastIdx = cores.lastIndex
            val last = cores[lastIdx]
            var trail = ""
            val trailMatch = TRAIL_WRAP_REGEX.find(last)
            if (trailMatch != null && trailMatch.value.length < last.length) {
                trail = trailMatch.value
                cores[lastIdx] = last.substring(0, trailMatch.range.first)
            }
            val prevInClause = prev?.takeUnless { p ->
                val lastCh = p.trimEnd('"', '\'', '\u201d', '\u2019', ')', ']', '}').lastOrNull()
                lastCh != null && lastCh in charArrayOf(',', '.', '?', '!', ';', ':')
            }
            val nextInClause = if (trail.none { it in ",.?!;:" }) next else null
            val formatted = when (kind) {
                ItnKind.NUMBER -> formatNumber(cores, prevInClause, nextInClause)
                ItnKind.UNIT -> formatUnit(cores)
                ItnKind.EMAIL -> formatEmail(cores)
                ItnKind.URL -> formatUrl(cores)
                ItnKind.CODE -> formatCode(cores)
            } ?: return null
            return "$lead$formatted$trail"
        }

        internal fun formatClockText(text: String): String {
            val rawTokens = ArrayList<String>()
            val tokenStarts = ArrayList<Int>()
            var pos = 0
            while (pos < text.length) {
                while (pos < text.length && text[pos].isWhitespace()) pos++
                if (pos >= text.length) break
                val start = pos
                while (pos < text.length && !text[pos].isWhitespace()) pos++
                tokenStarts.add(start)
                rawTokens.add(text.substring(start, pos))
            }
            if (rawTokens.isEmpty()) return text

            val outWords = rawTokens.toMutableList()
            // Single-token dotted or military clocks
            for (at in rawTokens.indices) {
                var lead = if (at > 0) rawTokens[at - 1] else ""
                var beforeLead = if (at > 1) rawTokens[at - 2] else ""
                if (lead.isNotEmpty() && endsTerminal(lead)) {
                    lead = ""
                    beforeLead = ""
                }
                val next = rawTokens.getOrNull(at + 1).orEmpty()
                val following = rawTokens.getOrNull(at + 2).orEmpty()

                val anchored = clockTimeAnchor(next, following)
                val ctxOk = clockTimeContext(beforeLead, lead, next, following)
                val mil = if (ctxOk) militaryClock(rawTokens[at], anchored) else null
                val rewritten = mil ?: dottedClock(beforeLead, lead, rawTokens[at], next)
                if (rewritten != null) {
                    outWords[at] = rewritten
                }
            }

            // Split range clocks: "from 18 to 20, 30" -> "from 18:00 to 20:30"
            var i = 0
            while (i + 3 < rawTokens.size) {
                val h1 = rawTokens[i].toIntOrNull()
                val h2 = rawTokens[i + 2].removeSuffix(",").takeIf { rawTokens[i + 2].endsWith(",") }?.toIntOrNull()
                val minute = rawTokens[i + 3].trimEnd(',', '.', '?', '!', ';', ':')
                val mm = minute.toIntOrNull()
                val lead = if (i > 0) rawTokens[i - 1] else ""
                val before = if (i > 1) rawTokens[i - 2] else ""
                val next = rawTokens.getOrNull(i + 4).orEmpty()
                val following = rawTokens.getOrNull(i + 5).orEmpty()
                if (rawTokens[i + 1] in setOf("to", "until", "through") &&
                    rawTokens[i].all { it in '0'..'9' } &&
                    h1 != null && h1 <= 23 &&
                    h2 != null && h2 <= 23 &&
                    minute.length == 2 && minute.all { it in '0'..'9' } &&
                    mm != null && mm <= 55 && mm % 5 == 0 &&
                    !endsTerminal(lead) &&
                    clockTimeContext(before, lead, next, following)
                ) {
                    outWords[i] = "${rawTokens[i]}:00"
                    outWords[i + 2] = "${rawTokens[i + 2].removeSuffix(",")}:$minute${rawTokens[i + 3].substring(minute.length)}"
                    outWords[i + 3] = ""
                    i += 4
                    continue
                }
                i++
            }

            val sb = StringBuilder(text.length)
            var end = 0
            for (idx in rawTokens.indices) {
                val start = tokenStarts[idx]
                if (outWords[idx].isNotEmpty()) {
                    sb.append(text, end, start)
                    sb.append(outWords[idx])
                }
                end = start + rawTokens[idx].length
            }
            sb.append(text, end, text.length)
            return sb.toString()
        }

        private fun isClockAmount(word: String): Boolean {
            val w = itnNorm(word)
            return UNITS_MAP.containsKey(w) || CURRENCY_MAP.containsKey(w) || w in CLOCK_AMOUNT_FOLLOWERS
        }

        private fun clockTimeAnchor(next: String, following: String): Boolean {
            val n = itnNorm(next)
            return n in setOf("hours", "local", "utc", "gmt", "est", "pst", "cet") ||
                (n in setOf("your", "my", "our") && itnNorm(following) == "time")
        }

        private fun clockTimeContext(before: String, lead: String, next: String, following: String): Boolean {
            val l = itnNorm(lead)
            return l !in CLOCK_NON_TIME_LEADS &&
                itnNorm(before) !in CLOCK_NON_TIME_LEADS &&
                itnNorm(before) !in CLOCK_AMOUNT_LEADS &&
                !isClockAmount(next) &&
                (l in TIME_LEADS || clockTimeAnchor(next, following))
        }

        private fun militaryClock(word: String, anchored: Boolean): String? {
            val core = word.trimEnd(',', '.', '?', '!', ';', ':')
            if (core.length != 4 || !core.all { it in '0'..'9' }) return null
            val hh = core.substring(0, 2).toIntOrNull() ?: return null
            val mm = core.substring(2, 4).toIntOrNull() ?: return null
            return if (hh <= 23 && mm <= 59 && (anchored || (hh != 19 && hh != 20))) {
                "${core.substring(0, 2)}:${core.substring(2, 4)}${word.substring(core.length)}"
            } else null
        }

        private fun dottedClock(beforeLead: String, lead: String, word: String, next: String): String? {
            val m = CLOCK_DOT_REGEX.matchEntire(word) ?: return null
            val hour = m.groupValues[2].toIntOrNull() ?: return null
            if (hour !in 1..23) return null
            val minute = m.groupValues[3]
            val meridiem = m.groupValues[4]
            val trail = m.groupValues[5]
            val follows = if (trail.isEmpty()) itnNorm(next) else ""
            if (UNITS_MAP.containsKey(follows) || CURRENCY_MAP.containsKey(follows) || follows in CLOCK_AMOUNT_FOLLOWERS) {
                return null
            }
            val timed = meridiem.isNotEmpty() || follows in MERIDIEMS || follows == "o'clock"
            if (!timed && (itnNorm(lead) !in TIME_LEADS || itnNorm(beforeLead) in CLOCK_AMOUNT_LEADS)) {
                return null
            }
            return "${m.groupValues[1]}${m.groupValues[2]}:$minute$meridiem$trail"
        }

        // --- Rendering ---

        internal class AtomPrediction(
            val action: FloatArray,
            val leftProj: FloatArray,
            val rightProj: FloatArray,
            val caseLogits: FloatArray,
            val span: FloatArray
        )

        private fun winner(logits: FloatArray, floor: Double): Int {
            var peak = Float.NEGATIVE_INFINITY
            var best = 0
            for (i in logits.indices) {
                val v = logits[i]
                if (v > peak) {
                    peak = v
                    best = i
                }
            }
            var total = 0.0
            for (v in logits) {
                total += exp((v - peak).toDouble())
            }
            return if (total > 0.0 && (1.0 / total) >= floor) best else 0
        }

        private fun applyCasing(raw: String, edit: Int): String {
            if (raw.isEmpty()) return ""
            return when (edit) {
                1 -> raw[0].uppercase() + raw.substring(1)
                2 -> raw[0].lowercase() + raw.substring(1)
                3 -> raw.uppercase(Locale.ROOT)
                else -> raw
            }
        }

        private fun applyPunctuation(
            core: String,
            sep: String,
            edit: Int,
            nextCore: String?
        ): Pair<String, String> {
            if (edit == 0 || (nextCore == null && (edit == 7 || edit == 8))) {
                return core to sep
            }
            val trimmedWrap = core.trimEnd('"', '\'', '\u201d', '\u2019', ')', ']', '}')
            val end = trimmedWrap.length
            val bare = core.substring(0, end).trimEnd(',', '.', '?', '!', ';', ':', '\u2014', '\u2013')
            val mark = when (edit) {
                2 -> ","
                3 -> "."
                4 -> "?"
                5 -> "!"
                6 -> ":"
                else -> ""
            }
            val outCore = "$bare$mark${core.substring(end)}"
            val cleanedSep = buildString {
                for (c in sep) {
                    if (c != '\u2014' && c != '\u2013' && c != '-') append(c)
                }
            }
            val outSep = when (edit) {
                7 -> "\n"
                8 -> "\n- "
                else -> {
                    val needsSpace = cleanedSep.isEmpty() &&
                        sep.isNotEmpty() &&
                        nextCore != null &&
                        nextCore.firstOrNull()?.let { !isCjk(it) } == true &&
                        bare.lastOrNull()?.let { !isCjk(it) } == true
                    if (needsSpace) "$cleanedSep " else cleanedSep
                }
            }
            return outCore to outSep
        }

        private fun preservesLowercaseSentenceStart(core: String, nextCore: String?): Boolean {
            if (core.isEmpty()) return false
            if (core in LOWERCASE_BRAND_IDENTIFIERS) return true
            val first = core[0]
            if (first.isLowerCase() && core.drop(1).any { it.isUpperCase() }) return true
            if (nextCore != null && core == "iOS") return true
            return false
        }

        private fun isDanglingNonseamTerminal(
            leftRaw: String,
            atSentenceStart: Boolean,
            rightRaw: String,
            clauseHasWh: Boolean
        ): Boolean {
            val left = itnNorm(leftRaw)
            if (left == "the" || left == "an" || leftRaw == "a" || (atSentenceStart && leftRaw == "A")) {
                return true
            }
            if (clauseHasWh) return false
            if (left !in PREPOSITIONS) return false
            val right = itnNorm(rightRaw).replace('\u2019', '\'')
            return right in AUXILIARIES
        }

        internal fun renderV3(
            atoms: AtomizedText,
            logits: List<AtomPrediction>,
            actions: Array<ActionKind>,
            spans: IntArray,
            pairReadout: PairReadout,
            decode: DecodeConfig,
            asrPunctuated: Boolean
        ): String {
            val kept = ArrayList<Int>(actions.size)
            for (i in actions.indices) {
                if (!actions[i].isDelete) kept.add(i)
            }
            val out = StringBuilder(atoms.leading)
            var prevEndedSentence = true
            var prevEndedProseSentence = true
            var clauseHasWh = false
            var prevSurvivorEnd: Int? = null
            var m = 0
            while (m < kept.size) {
                val start = kept[m]
                var i = start
                var core = atoms.items[i].core
                var consumed = 1
                if (decode.useItn && spans[i] % 2 == 1) {
                    var end = i + 1
                    while (end < actions.size && spans[end] == spans[i] + 1) end++
                    val kind = when ((spans[i] - 1) / 2) {
                        0 -> ItnKind.NUMBER
                        1 -> ItnKind.EMAIL
                        2 -> ItnKind.URL
                        3 -> ItnKind.CODE
                        else -> ItnKind.UNIT
                    }
                    val wordsSlice = atoms.items.subList(i, end).map { it.core }
                    val prevWord = prevSurvivorEnd?.let { atoms.items[it].core }
                    val nextAfter = kept.getOrNull(m + (end - i))?.let { atoms.items[it].core }
                    val allKept = (i until end).all { !actions[it].isDelete }
                    val formatted = if (allKept) {
                        formatItnWithContext(kind, wordsSlice, prevWord, nextAfter)
                    } else null
                    if (formatted != null) {
                        core = formatted
                        consumed = end - i
                        i = end - 1
                    }
                }

                for (k in start..i) {
                    if (itnNorm(atoms.items[k].core) in WH_WORDS) {
                        clauseHasWh = true
                    }
                }
                val atom = atoms.items[i]
                val next = kept.getOrNull(m + consumed)
                val nextCore = next?.let { atoms.items[it].core }
                val right = next ?: actions.size
                val seam = right > i + 1

                val features = FloatArray(PAIR_FEATURES)
                System.arraycopy(logits[i].leftProj, 0, features, 0, PROJ_DIM)
                if (next != null) {
                    System.arraycopy(logits[next].rightProj, 0, features, PROJ_DIM, PROJ_DIM)
                }
                features[128] = if (seam) 1f else 0f
                features[129] = if (atom.core.endsWith(',') ||
                    atom.trailingSep.contains('\u2014') ||
                    atom.trailingSep.contains('\u2013') ||
                    atom.trailingSep.contains("--")
                ) 1f else 0f
                features[130] = if ((i + 1 until right).any { idx ->
                        val c = atoms.items[idx].core.trimEnd('"', '\'', '\u201d', '\u2019', ')', ']', '}')
                        c.endsWith('.') || c.endsWith('?') || c.endsWith('!')
                    }
                ) 1f else 0f

                val scores = FloatArray(NUM_PUNCTS) { c ->
                    var s = pairReadout.bias[c]
                    val wRow = pairReadout.weight[c]
                    for (fIdx in 0 until PAIR_FEATURES) {
                        s += wRow[fIdx] * features[fIdx]
                    }
                    s
                }

                val rawLast = atom.core.trimEnd('"', '\'', '\u201d', '\u2019', ')', ']', '}').lastOrNull()
                val rawPunct = (rawLast != null && rawLast in charArrayOf(',', '.', '?', '!', ';', ':')) ||
                    atom.trailingSep.contains('\u2014') ||
                    atom.trailingSep.contains('\u2013') ||
                    atom.trailingSep.contains("--")

                for (edit in 1 until NUM_PUNCTS) {
                    val allowed = if (asrPunctuated) {
                        (seam || rawPunct) && edit in 1..4
                    } else {
                        seam || (!rawPunct && edit in 2..4)
                    }
                    if (!allowed || (next == null && (edit == 7 || edit == 8))) {
                        scores[edit] = Float.NEGATIVE_INFINITY
                    }
                }

                val punctLocked = surfaceLocked(core) || (start..i).any { surfaceLocked(atoms.items[it].core) }
                var punct = if (punctLocked) {
                    0
                } else {
                    winner(
                        scores,
                        if (asrPunctuated && !seam) decode.minNonseamPunctEditProb else decode.minPunctEditProb
                    )
                }
                if (!seam && !rawPunct && (punct == 3 || punct == 4) &&
                    nextCore != null &&
                    isDanglingNonseamTerminal(atom.core, prevEndedSentence, nextCore, clauseHasWh)
                ) {
                    punct = 0
                }

                val cLocked = caseLocked(core) || (start..i).any { caseLocked(atoms.items[it].core) }
                val caseEdit = if (cLocked) {
                    0
                } else {
                    var edit = winner(logits[start].caseLogits, decode.minCaseEditProb)
                    val preservesLower = preservesLowercaseSentenceStart(core, nextCore)
                    if ((!prevEndedSentence || preservesLower) && edit == 1) {
                        edit = 0
                    }
                    val deletedFrom = prevSurvivorEnd?.plus(1) ?: 0
                    if (prevEndedProseSentence &&
                        deletedFrom < start &&
                        edit != 3 &&
                        !preservesLower &&
                        (deletedFrom until start).any { startsUppercaseLetter(atoms.items[it].core) }
                    ) {
                        edit = 1
                    }
                    edit
                }

                val casedCore = applyCasing(core, caseEdit)
                val trailing = if (next == null && seam) {
                    atoms.items.last().trailingSep
                } else {
                    atom.trailingSep
                }
                val (finalCore, finalSep) = applyPunctuation(casedCore, trailing, punct, nextCore)
                val endedNewline = finalSep.contains('\n')
                val stem = finalCore.trimEnd('"', '\'', '\u201d', '\u2019', ')', ']', '}', '\u00bb')
                val stemLast = stem.lastOrNull()
                prevEndedProseSentence = endedNewline ||
                    (stemLast != null && stemLast in charArrayOf('.', '?', '!', '\u3002', '\uff1f', '\uff01'))
                prevEndedSentence = prevEndedProseSentence ||
                    (stemLast != null && stemLast in charArrayOf(':', '\uff1a'))
                if (prevEndedSentence) clauseHasWh = false
                prevSurvivorEnd = i
                out.append(finalCore)
                out.append(finalSep)
                m += consumed
            }
            val rendered = out.toString()
            return if (decode.useItn) formatClockText(rendered) else rendered
        }

        private val ONES_MAP = mapOf(
            "zero" to 0L, "oh" to 0L, "one" to 1L, "two" to 2L, "three" to 3L,
            "four" to 4L, "five" to 5L, "six" to 6L, "seven" to 7L, "eight" to 8L,
            "nine" to 9L, "ten" to 10L, "eleven" to 11L, "twelve" to 12L, "thirteen" to 13L,
            "fourteen" to 14L, "fifteen" to 15L, "sixteen" to 16L, "seventeen" to 17L,
            "eighteen" to 18L, "nineteen" to 19L
        )
        private val TENS_MAP = mapOf(
            "twenty" to 20L, "thirty" to 30L, "forty" to 40L, "fifty" to 50L,
            "sixty" to 60L, "seventy" to 70L, "eighty" to 80L, "ninety" to 90L
        )
        private val SCALES_MAP = mapOf(
            "thousand" to 1_000L, "million" to 1_000_000L, "billion" to 1_000_000_000L
        )
        private val ORDINALS_MAP = mapOf(
            "first" to (1L to "st"), "second" to (2L to "nd"), "third" to (3L to "rd"),
            "fourth" to (4L to "th"), "fifth" to (5L to "th"), "sixth" to (6L to "th"),
            "seventh" to (7L to "th"), "eighth" to (8L to "th"), "ninth" to (9L to "th"),
            "tenth" to (10L to "th"), "eleventh" to (11L to "th"), "twelfth" to (12L to "th"),
            "thirteenth" to (13L to "th"), "fourteenth" to (14L to "th"), "fifteenth" to (15L to "th"),
            "sixteenth" to (16L to "th"), "seventeenth" to (17L to "th"), "eighteenth" to (18L to "th"),
            "nineteenth" to (19L to "th"), "twentieth" to (20L to "th"), "thirtieth" to (30L to "th"),
            "fortieth" to (40L to "th"), "fiftieth" to (50L to "th"), "sixtieth" to (60L to "th"),
            "seventieth" to (70L to "th"), "eightieth" to (80L to "th"), "ninetieth" to (90L to "th")
        )
        private val CURRENCY_MAP = mapOf(
            "dollar" to "$", "dollars" to "$", "buck" to "$", "bucks" to "$",
            "euro" to "\u20ac", "euros" to "\u20ac", "pound" to "\u00a3", "pounds" to "\u00a3"
        )
        private val UNITS_MAP = mapOf(
            "millisecond" to "millisecond", "milliseconds" to "milliseconds", "ms" to "ms",
            "second" to "second", "seconds" to "seconds", "sec" to "s", "secs" to "s",
            "minute" to "minute", "minutes" to "minutes", "min" to "min", "mins" to "min",
            "hour" to "hour", "hours" to "hours", "hr" to "hr", "hrs" to "hrs",
            "kilogram" to "kg", "kilograms" to "kg", "kilo" to "kg", "kilos" to "kg",
            "gram" to "g", "grams" to "g", "milligram" to "milligram", "milligrams" to "milligrams",
            "pound" to "lb", "pounds" to "lb", "ounce" to "oz", "ounces" to "oz",
            "kilometer" to "km", "kilometers" to "km", "kilometre" to "km", "kilometres" to "km",
            "meter" to "m", "meters" to "m", "metre" to "m", "metres" to "m",
            "centimeter" to "cm", "centimeters" to "cm", "millimeter" to "mm", "millimeters" to "mm",
            "mile" to "mi", "miles" to "mi", "foot" to "ft", "feet" to "ft", "inch" to "in", "inches" to "in",
            "byte" to "B", "bytes" to "B", "kilobyte" to "KB", "kilobytes" to "KB",
            "megabyte" to "MB", "megabytes" to "MB", "meg" to "MB", "megs" to "MB",
            "gigabyte" to "GB", "gigabytes" to "GB", "gig" to "GB", "gigs" to "GB",
            "terabyte" to "TB", "terabytes" to "TB",
            "hertz" to "Hz", "kilohertz" to "kHz", "megahertz" to "MHz", "gigahertz" to "GHz",
            "watt" to "W", "watts" to "W", "kilowatt" to "kW", "kilowatts" to "kW",
            "volt" to "V", "volts" to "V", "amp" to "A", "amps" to "A",
            "pixel" to "px", "pixels" to "px", "mph" to "mph"
        )
        private val SYMBOLS_MAP = mapOf(
            "at" to "@", "dot" to ".", "period" to ".", "point" to ".", "slash" to "/",
            "backslash" to "\\", "colon" to ":", "dash" to "-", "hyphen" to "-", "minus" to "-",
            "underscore" to "_", "plus" to "+", "hash" to "#", "pound" to "#",
            "question" to "?", "equals" to "=", "ampersand" to "&", "tilde" to "~"
        )
        private val WEB_TLDS = setOf(
            "com", "org", "net", "io", "dev", "ai", "co", "app", "edu", "gov",
            "ly", "gg", "xyz", "me", "uk", "ca", "de", "fr", "jp", "sh", "so", "to"
        )
        private val NEGATION_WORDS = setOf(
            "no", "not", "never", "none", "nothing", "nobody", "cannot", "neither", "nor", "without"
        )
        private val TIME_LEADS = setOf(
            "at", "by", "around", "until", "till", "til", "before", "after", "from", "between"
        )
        private val MERIDIEMS = setOf("am", "pm", "a.m", "p.m", "a.m.", "p.m.")
        private val CLOCK_AMOUNT_LEADS = setOf(
            "priced", "trading", "trades", "traded", "valued", "sold", "selling", "costs", "cost",
            "rated", "capped", "pegged", "peaked", "pinned", "locked", "measured", "clocked",
            "benchmarked", "stayed"
        )
        private val CLOCK_AMOUNT_FOLLOWERS = setOf(
            "percent", "percentage", "per", "times", "x", "a", "an", "each", "apiece",
            "points", "point", "gb", "mb", "kb", "tb", "ms", "ns", "us", "ghz", "mhz", "khz",
            "hz", "fps", "db", "px", "rem", "em", "people", "words", "lines", "items", "requests",
            "records", "users", "files", "rows", "columns", "ports", "years", "dollars"
        )
        private val CLOCK_NON_TIME_LEADS = setOf("in", "since", "year", "port", "rfc", "iso", "over", "under")
        private val QUOTATIVE_LEFT = setOf(
            "am", "is", "are", "was", "were", "be", "been", "i'm", "he's", "she's", "it's",
            "we're", "they're", "you're", "say", "says", "said", "go", "goes", "went"
        )
        private val QUOTATIVE_RIGHT = setOf(
            "i", "we", "you", "he", "she", "they", "it", "let's", "wait", "stop",
            "hey", "wow", "oh", "what", "why", "how"
        )
        private val SUBORDINATORS_FOR_I_MEAN = setOf("when", "whenever", "what", "whatever", "if")
        private val DEFINITE_OBJ_RIGHT = setOf(
            "the", "this", "that", "these", "those", "it", "them", "him", "her", "us",
            "me", "you", "my", "our", "your", "his", "its", "their"
        )
        private val AUX_BLOCK_BEFORE_DO_LIKE = setOf(
            "to", "let's", "lets", "can", "could", "will", "would", "shall", "should", "may", "might", "must"
        )
        private val CLAUSE_REPEAT_BLOCKED_PREV = setOf(
            "and", "but", "or", "nor", "so", "yet", "if", "when", "whenever", "while", "because",
            "since", "although", "though", "unless", "until", "whereas", "whether", "where",
            "i", "you", "he", "she", "we", "they", "who", "the", "a", "an", "am", "is", "are",
            "was", "were"
        )
        private val CLAUSE_REPEAT_PREP_PREV = setOf("at", "by", "for", "from", "in", "of", "on", "to", "with")
        private val CLAUSE_REPEAT_BLOCKED_NEXT2 = setOf(
            "i", "you", "he", "she", "we", "they", "the", "a", "an", "my", "our", "your", "his", "her", "their"
        )
        private val LOWERCASE_BRAND_IDENTIFIERS = setOf(
            "iPhone", "iPad", "iPod", "iMac", "iOS", "macOS", "watchOS", "tvOS", "visionOS",
            "eBay", "eSIM", "cURL", "useState", "useEffect"
        )
        private val WH_WORDS = setOf("what", "which", "who", "whom", "where", "whatever", "whichever")
        private val PREPOSITIONS = setOf(
            "about", "against", "among", "at", "between", "by", "despite", "during", "for", "from",
            "in", "into", "of", "on", "onto", "through", "to", "toward", "towards", "under",
            "upon", "via", "with", "within", "without"
        )
        private val AUXILIARIES = setOf(
            "am", "is", "are", "was", "were", "be", "isn't", "aren't", "wasn't", "weren't",
            "do", "does", "did", "don't", "doesn't", "didn't", "have", "has", "had",
            "haven't", "hasn't", "hadn't", "can", "can't", "cannot", "could", "couldn't",
            "should", "shouldn't", "would", "wouldn't", "will", "won't", "shall", "may", "might", "must"
        )
        private val SYMBOL_META_NOUNS = setOf(
            "badge", "badges", "button", "buttons", "char", "character", "characters", "chars",
            "command", "commands", "delimiter", "delimiters", "glyph", "glyphs", "icon", "icons",
            "key", "keys", "literal", "literals", "mark", "marks", "menu", "menus", "operator",
            "operators", "pill", "pills", "prefix", "prefixes", "prompt", "prompts", "separator",
            "separators", "shortcut", "shortcuts", "sign", "signs", "stroke", "strokes", "suffix",
            "suffixes", "symbol", "symbols", "syntax", "token", "tokens"
        )
        private val SLASH_PROSE_MODIFIERS = setOf(
            "a", "an", "bare", "broken", "double", "duplicate", "extra", "leading", "literal",
            "missing", "my", "our", "random", "single", "stray", "that", "the", "these", "this",
            "those", "trailing", "unexpected", "weird", "your"
        )
        private val PROSE_CAMEL_BLOCKLIST = setOf(
            "a", "already", "also", "although", "am", "an", "and", "are", "at", "be", "because", "been",
            "being", "but", "can", "could", "did", "do", "does", "even", "had", "have", "he", "her", "him",
            "his", "how", "i", "its", "just", "may", "me", "might", "must", "my", "no", "nor", "not",
            "only", "or", "our", "really", "shall", "she", "should", "so", "still", "that", "the", "their",
            "them", "these", "they", "this", "those", "though", "unless", "until", "us", "very", "was",
            "we", "were", "what", "when", "where", "whether", "which", "while", "who", "whom", "whose",
            "why", "will", "would", "yet", "you", "your"
        )
        private val EXPLICIT_CAMEL_HEAD_BLOCKLIST = setOf(
            "a", "an", "and", "are", "because", "but", "could", "for", "if", "in", "of", "or", "should",
            "that", "the", "this", "versus", "vs", "was", "were", "when", "where", "which", "while",
            "will", "with", "without", "would"
        )
        private val DOT_PROSE_NOUNS = setOf(
            "matrices", "matrix", "notation", "notations", "pitch", "plot", "plots", "product", "products"
        )
        private val LEADING_DOT_ALLOWLIST = setOf(
            "bashrc", "cargo", "clangd", "config", "cpp", "css", "csv", "dockerignore", "editorconfig",
            "env", "eslintrc", "gguf", "git", "gitattributes", "github", "gitignore", "gitmodules",
            "go", "gz", "hpp", "htaccess", "html", "ini", "java", "js", "json", "jsx", "kt", "local",
            "lock", "log", "lua", "mailmap", "md", "mjs", "mp3", "mp4", "nix", "npmrc", "nvmrc", "onnx",
            "pdf", "php", "png", "prettierrc", "py", "rb", "rs", "rustfmt", "scss", "sh", "sql", "ssh",
            "svg", "swift", "tar", "toml", "ts", "tsx", "txt", "vimrc", "wasm", "wav", "webp", "xml",
            "yaml", "yml", "zig", "zip", "zshrc"
        )
        private val REACT_HOOK_STEMS = setOf(
            "atom", "auth", "callback", "context", "debug", "deferred", "dispatch", "effect", "field",
            "focus", "form", "history", "hover", "id", "imperative", "knobs", "locale", "location",
            "memo", "motion", "mutation", "navigate", "optimistic", "params", "portal", "query",
            "reducer", "ref", "route", "router", "selector", "signal", "spring", "state", "store",
            "theme", "transition"
        )
        private val EVENT_HANDLER_SINGLE = setOf(
            "blur", "change", "click", "close", "focus", "input", "keydown", "keypress",
            "keyup", "mousedown", "mousemove", "mouseup", "press", "submit"
        )
    }

    private val ortEnv: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val runtimeConfig: RuntimeConfig
    private val tokenizer: BpeTokenizer
    private val managedSession: NpuHardwareManager.ManagedOnnxSession
    private val inputIdsIsInt32: Boolean
    private val hasAttentionMask: Boolean
    private val maskIsInt32: Boolean
    val activeBackendSummary: String

    init {
        val startMs = SystemClock.elapsedRealtime()
        val modelFile = File(modelDir, MODEL_FILE_NAME)
        val tokFile = File(modelDir, TOKENIZER_FILE_NAME)
        val runtimeFile = File(modelDir, RUNTIME_FILE_NAME)
        require(modelFile.isFile && tokFile.isFile && runtimeFile.isFile) {
            "Missing CleanupTagger V3.1 files in ${modelDir.absolutePath}"
        }

        runtimeConfig = RuntimeConfig.parse(runtimeFile.readText())
        tokenizer = BpeTokenizer.fromJson(tokFile.readText())

        managedSession = NpuHardwareManager.createAcceleratedOnnxSession(
            env = ortEnv,
            modelPath = modelFile.absolutePath,
            requested = accelerator,
            lowMemoryPressure = lowMemoryPressure,
            intraThreadsOverride = if (lowMemoryPressure) 2 else 4,
            allowNnapi = NpuHardwareManager.shouldAttemptOnnxNnapi(accelerator, hasDynamicShapes = true),
            allowNnapiFp16 = false,
            disablePrepacking = lowMemoryPressure
        )

        val inInfo = managedSession.session.inputInfo
        val idsType = (inInfo["input_ids"]?.info as? TensorInfo)?.type
        inputIdsIsInt32 = idsType == OnnxJavaType.INT32
        hasAttentionMask = inInfo.containsKey("attention_mask")
        maskIsInt32 = (inInfo["attention_mask"]?.info as? TensorInfo)?.type == OnnxJavaType.INT32
        activeBackendSummary = managedSession.providerSummary

        val elapsed = SystemClock.elapsedRealtime() - startMs
        DebugLogManager.logInfo(
            TAG,
            "Loaded CleanupTagger V3.1 in ${elapsed}ms • backend=$activeBackendSummary",
            includeMemory = true
        )
    }

    fun clean(
        rawText: String,
        style: CleanupTaggerStyle = CleanupTaggerStyle.PROSE,
        asrSource: String = "parakeet",
        customVocabulary: List<String> = emptyList()
    ): CleanupTaggerResult {
        val startMs = SystemClock.elapsedRealtime()
        if (rawText.isBlank()) {
            return CleanupTaggerResult(
                cleanedText = rawText,
                elapsedMs = 0L,
                backendSummary = activeBackendSummary,
                windowCount = 0
            )
        }

        val atoms = atomize(rawText)
        if (atoms.items.isEmpty()) {
            return CleanupTaggerResult(rawText, 0L, activeBackendSummary, 0)
        }

        val asrKey = when {
            asrSource.equals("parakeet", ignoreCase = true) -> "parakeet"
            asrSource.equals("apple", ignoreCase = true) -> "apple"
            else -> "qwen3"
        }
        val asrPunctuated = asrKey == "qwen3" || asrKey == "apple"
        val styleKey = if (style == CleanupTaggerStyle.CASUAL) "casual" else "prose"

        val prefixIds = ArrayList<Int>(2)
        val asrTok = runtimeConfig.asrPrefixes[asrKey] ?: "<asr:$asrKey>"
        tokenizer.specialIdOrNull(asrTok)?.let { prefixIds.add(it) }
        val styleTok = runtimeConfig.stylePrefixes[styleKey] ?: style.prefixToken
        tokenizer.specialIdOrNull(styleTok)?.let { prefixIds.add(it) }

        val maxTokens = runtimeConfig.maxSeqLen.coerceAtMost(MAX_WINDOW_TOKENS)
        val words = atoms.modelWords()
        val windows = tokenizer.overlappingWindows(
            words = words,
            maxTokens = maxTokens,
            prefixIds = prefixIds.toIntArray(),
            overlap = WINDOW_ATOM_OVERLAP
        )
        if (windows.isEmpty()) {
            return CleanupTaggerResult(rawText, 0L, activeBackendSummary, 0)
        }

        // Accumulate per-atom logits, selecting for each overlapping atom the window whose center
        // is closest to it so boundary context stays strong across split windows.
        val nAtoms = atoms.items.size
        val bestAtomDist = IntArray(nAtoms) { Int.MAX_VALUE }
        val globalPreds = arrayOfNulls<AtomPrediction>(nAtoms)

        for (win in windows) {
            val winPreds = runWindow(win)
            val center = (win.wordStart + win.wordEnd) / 2
            for (localIdx in win.wordStart until win.wordEnd) {
                val dist = abs(localIdx - center)
                if (dist < bestAtomDist[localIdx]) {
                    bestAtomDist[localIdx] = dist
                    globalPreds[localIdx] = winPreds[localIdx - win.wordStart]
                }
            }
        }

        val resolvedPreds = List(nAtoms) { idx ->
            globalPreds[idx] ?: AtomPrediction(
                action = FloatArray(NUM_ACTIONS),
                leftProj = FloatArray(PROJ_DIM),
                rightProj = FloatArray(PROJ_DIM),
                caseLogits = FloatArray(NUM_CASES),
                span = FloatArray(NUM_SPANS)
            )
        }

        val decodeCfg = runtimeConfig.decodeByAsr[asrKey] ?: runtimeConfig.defaultDecode
        val actionCrf = buildActionCrf(runtimeConfig.crfWeights, decodeCfg.keepBias)
        val actionEmissions = Array(nAtoms) { resolvedPreds[it].action }
        val actionPath = actionCrf.viterbi(actionEmissions)

        val paired = BooleanArray(nAtoms) { idx ->
            val st = actionPath[idx]
            st == 11 || st == 12 || st == 13 || st == 14
        }

        val actions = Array(nAtoms) { idx ->
            when (actionPath[idx]) {
                0 -> ActionKind.KEEP
                1, 2 -> if (decodeCfg.deleteOpeners) ActionKind.DELETE_OPENER else ActionKind.KEEP
                3, 4, 5, 6 -> ActionKind.DELETE_FILLER
                7, 8, 9, 10 -> ActionKind.DELETE_RESTART
                11, 12, 13, 14 -> ActionKind.DELETE_CORRECTION
                else -> ActionKind.KEEP
            }
        }

        val atomRawStrings = atoms.items.map { it.core }
        val protectedTerms = ProtectedTerms.create(customVocabulary)
        enforceSafetyVetoes(
            words = atomRawStrings,
            actions = actions,
            paired = paired,
            terms = protectedTerms
        )

        val spanCrf = buildSpanCrf()
        val spanEmissions = Array(nAtoms) { resolvedPreds[it].span }
        val spanPath = spanCrf.gatedBio(spanEmissions, decodeCfg.minSpanProb)

        val rendered = renderV3(
            atoms = atoms,
            logits = resolvedPreds,
            actions = actions,
            spans = spanPath,
            pairReadout = runtimeConfig.pairReadout,
            decode = decodeCfg,
            asrPunctuated = asrPunctuated
        )

        val elapsed = SystemClock.elapsedRealtime() - startMs
        return CleanupTaggerResult(
            cleanedText = rendered,
            elapsedMs = elapsed,
            backendSummary = activeBackendSummary,
            windowCount = windows.size
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun runWindow(win: BpeWindow): List<AtomPrediction> {
        val seqLen = win.inputIds.size
        val shape = longArrayOf(1L, seqLen.toLong())
        var idsTensor: OnnxTensor? = null
        var maskTensor: OnnxTensor? = null
        var result: ai.onnxruntime.OrtSession.Result? = null
        try {
            idsTensor = if (inputIdsIsInt32) {
                OnnxTensor.createTensor(ortEnv, IntBuffer.wrap(win.inputIds), shape)
            } else {
                OnnxTensor.createTensor(ortEnv, LongBuffer.wrap(LongArray(seqLen) { win.inputIds[it].toLong() }), shape)
            }
            val inputs = HashMap<String, OnnxTensor>(2)
            inputs["input_ids"] = idsTensor
            if (hasAttentionMask) {
                maskTensor = if (maskIsInt32) {
                    OnnxTensor.createTensor(ortEnv, IntBuffer.wrap(IntArray(seqLen) { 1 }), shape)
                } else {
                    OnnxTensor.createTensor(ortEnv, LongBuffer.wrap(LongArray(seqLen) { 1L }), shape)
                }
                inputs["attention_mask"] = maskTensor
            }

            result = managedSession.session.run(inputs)

            fun readHead(name: String, width: Int): Array<FloatArray> {
                val tensor = result.get(name).orElse(null) as? OnnxTensor
                val value = tensor?.value
                return when (value) {
                    is Array<*> -> {
                        val batch0 = value[0] as Array<FloatArray>
                        batch0
                    }
                    else -> {
                        val fb = tensor?.floatBuffer
                        if (fb != null) {
                            val flat = FloatArray(seqLen * width)
                            fb.get(flat)
                            Array(seqLen) { t ->
                                FloatArray(width) { w -> flat[t * width + w] }
                            }
                        } else {
                            Array(seqLen) { FloatArray(width) }
                        }
                    }
                }
            }

            val actionAll = readHead("action_logits", NUM_ACTIONS)
            val leftAll = readHead("left_punct_proj", PROJ_DIM)
            val rightAll = readHead("right_punct_proj", PROJ_DIM)
            val caseAll = readHead("case_logits", NUM_CASES)
            val spanAll = readHead("span_logits", NUM_SPANS)

            return win.firstSubtokenIdx.map { pos ->
                val p = pos.coerceIn(0, seqLen - 1)
                AtomPrediction(
                    action = actionAll[p],
                    leftProj = leftAll[p],
                    rightProj = rightAll[p],
                    caseLogits = caseAll[p],
                    span = spanAll[p]
                )
            }
        } finally {
            runCatching { result?.close() }
            runCatching { idsTensor?.close() }
            runCatching { maskTensor?.close() }
        }
    }

    override fun close() {
        managedSession.close()
        Log.d(TAG, "CleanupTagger V3.1 session closed")
    }
}
