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
import com.voicebubble.openflow.settings.HardwareAccelerator
import com.voicebubble.openflow.settings.ParakeetUltraAotSoc
import com.voicebubble.openflow.settings.ParakeetUltraRuntime
import com.voicebubble.openflow.settings.ParakeetUltraVariant
import org.json.JSONObject
import java.io.File
import kotlin.math.max

/**
 * Common interface implemented by LiteRT (`NPU` / `GPU` / `CPU`) and ONNX (`W4A8` / `INT8` /
 * `Q4F16` / `FP16` / `FP32`) Parakeet Ultra 0.6B inference backends.
 */
interface ParakeetUltraBackend : AutoCloseable {
    val activeBackendSummary: String
    fun transcribe(samples: FloatArray, customVocabulary: List<String> = emptyList()): Transcription
}

/**
 * Shared greedy TDT constants, tokenizer parsers, and 80 ms timestamp builder for
 * `moondream/parakeet-ultra` (NVIDIA Parakeet TDT 0.6B v3 architecture).
 */
object ParakeetUltraDecoderUtils {
    const val SAMPLE_RATE = 16_000
    const val BLANK_ID = 8192
    const val EOS_ID = 3
    const val VOCAB_SIZE_WITH_BLANK = 8193
    const val NUM_DURATIONS = 5
    const val TOTAL_JOINT_LOGITS = VOCAB_SIZE_WITH_BLANK + NUM_DURATIONS // 8198
    const val MAX_SYMBOLS_PER_STEP = 10
    const val FRAME_DURATION_SEC = 0.08
    const val WINDOW_SAMPLES_30S = 479_840
    const val MIN_WINDOW_SAMPLES = 320
    const val ENCODER_STEP_FRAMES_30S = 375
    const val PRED_HIDDEN_SIZE = 640
    const val PRED_LAYERS = 2

    private val BYTE_FALLBACK_REGEX = Regex("^<0x([0-9A-Fa-f]{2})>$")
    private val SPECIAL_PIPE_REGEX = Regex("^<\\|.*\\|>$")
    private val HORIZONTAL_SPACE_RUN_REGEX = Regex(" {2,}")

    /**
     * Parses NeMo / onnx-asr `vocab.txt` (`<piece> <id>` per line) into an id-indexed table.
     */
    fun parseVocabTxt(lines: Sequence<String>): List<String> {
        val entries = ArrayList<Pair<Int, String>>(VOCAB_SIZE_WITH_BLANK)
        var maxId = -1
        for (rawLine in lines) {
            val line = rawLine.trimEnd('\r', '\n')
            if (line.isBlank()) continue
            val sepIdx = line.lastIndexOf(' ')
            if (sepIdx <= 0 || sepIdx >= line.lastIndex) continue
            val id = line.substring(sepIdx + 1).trim().toIntOrNull() ?: continue
            if (id < 0) continue
            val rawPiece = line.substring(0, sepIdx)
            entries.add(id to decodeByteTokenIfNeeded(rawPiece))
            if (id > maxId) maxId = id
        }
        if (maxId < 0) return emptyList()
        val table = MutableList(maxId + 1) { "" }
        for ((id, piece) in entries) {
            table[id] = piece
        }
        return table
    }

    /**
     * Parses `litert-community/parakeet-ultra/tokenizer.json` (`model.vocab` object/array)
     * into an id-indexed token table.
     */
    fun parseTokenizerJson(jsonText: String): List<String> {
        if (jsonText.isBlank()) return emptyList()
        return try {
            val root = JSONObject(jsonText)
            val modelObj = root.getJSONObject("model")
            val rawVocab = modelObj.get("vocab")
            when (rawVocab) {
                is JSONObject -> {
                    val entries = ArrayList<Pair<Int, String>>(rawVocab.length())
                    var maxId = -1
                    val keys = rawVocab.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val id = rawVocab.optInt(key, -1)
                        if (id >= 0) {
                            entries.add(id to decodeByteTokenIfNeeded(key))
                            if (id > maxId) maxId = id
                        }
                    }
                    if (maxId < 0) return emptyList()
                    val table = MutableList(maxId + 1) { "" }
                    for ((id, piece) in entries) {
                        table[id] = piece
                    }
                    table
                }
                is org.json.JSONArray -> {
                    List(rawVocab.length()) { idx ->
                        val pair = rawVocab.optJSONArray(idx)
                        val piece = pair?.optString(0, "") ?: rawVocab.optString(idx, "")
                        decodeByteTokenIfNeeded(piece)
                    }
                }
                else -> emptyList()
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun decodeByteTokenIfNeeded(piece: String): String {
        val m = BYTE_FALLBACK_REGEX.matchEntire(piece) ?: return piece
        val byteVal = m.groupValues[1].toIntOrNull(16) ?: return ""
        return if (byteVal in 0x20..0x7E) byteVal.toChar().toString() else ""
    }

    fun isSpecialToken(piece: String): Boolean {
        if (piece.isEmpty() || piece == "<unk>" || piece == "<pad>" || piece == "<blk>") return true
        return SPECIAL_PIPE_REGEX.matches(piece)
    }

    /**
     * Matches PyTorch / NumPy argmax semantics cleanly (NaN wins if present, earliest tie wins).
     */
    fun argmaxRange(values: FloatArray, start: Int, count: Int): Int {
        if (count <= 0 || start < 0 || start >= values.size) return 0
        val limit = minOf(values.size - start, count)
        var bestIdx = 0
        for (i in 1 until limit) {
            val bestVal = values[start + bestIdx]
            val candidate = values[start + i]
            if (bestVal.isNaN()) break
            if (candidate.isNaN() || candidate > bestVal) {
                bestIdx = i
            }
        }
        return bestIdx
    }

    /**
     * Converts emitted `(tokenId, globalFrame)` pairs and the total [sampleCount] into a
     * formatted transcript and aligned 80 ms word timestamps compatible with [SmartPipeline].
     */
    fun buildTimedTranscription(
        tokenFrames: List<Pair<Int, Int>>,
        vocabulary: List<String>,
        sampleCount: Int,
        windowOffsetSec: Double = 0.0
    ): Transcription {
        val totalDurationSec = (sampleCount.toDouble() / SAMPLE_RATE.toDouble()).coerceAtLeast(0.0)
        if (tokenFrames.isEmpty() || vocabulary.isEmpty()) {
            return Transcription(text = "", words = emptyList(), duration = totalDurationSec)
        }

        val textBuilder = StringBuilder(tokenFrames.size * 5)
        val words = ArrayList<Word>(tokenFrames.size / 2 + 1)
        val currentWord = StringBuilder()
        var currentStartFrame = -1
        var currentEndFrame = -1

        fun flushWord() {
            val w = currentWord.toString().trim()
            if (w.isNotEmpty() && currentStartFrame >= 0) {
                val startSec = (windowOffsetSec + currentStartFrame * FRAME_DURATION_SEC)
                    .coerceIn(0.0, totalDurationSec.coerceAtLeast(FRAME_DURATION_SEC))
                val endSec = (windowOffsetSec + (currentEndFrame + 1) * FRAME_DURATION_SEC)
                    .coerceAtLeast(startSec + FRAME_DURATION_SEC)
                    .coerceAtMost(max(totalDurationSec, startSec + FRAME_DURATION_SEC))
                words.add(Word(w, startSec, endSec))
            }
            currentWord.setLength(0)
            currentStartFrame = -1
            currentEndFrame = -1
        }

        for ((tokenId, frame) in tokenFrames) {
            if (tokenId == BLANK_ID || tokenId !in vocabulary.indices) continue
            val rawPiece = vocabulary[tokenId]
            if (isSpecialToken(rawPiece)) continue
            val decoded = rawPiece.replace('\u2581', ' ')
            if (decoded.isEmpty()) continue

            textBuilder.append(decoded)

            val parts = decoded.split(' ')
            if (parts.size == 1) {
                if (currentStartFrame < 0) currentStartFrame = frame
                currentEndFrame = frame
                currentWord.append(parts[0])
            } else {
                parts.forEachIndexed { idx, part ->
                    if (idx > 0) {
                        flushWord()
                    }
                    if (part.isNotEmpty()) {
                        if (currentStartFrame < 0) currentStartFrame = frame
                        currentEndFrame = frame
                        currentWord.append(part)
                    }
                }
            }
        }
        flushWord()

        val cleanedText = textBuilder.toString()
            .replace(HORIZONTAL_SPACE_RUN_REGEX, " ")
            .trim()
        return Transcription(
            text = cleanedText,
            words = words,
            duration = totalDurationSec
        )
    }
}

object ParakeetUltraRecognizerFactory {
    fun create(
        context: Context,
        modelDir: File,
        variant: ParakeetUltraVariant,
        accelerator: HardwareAccelerator,
        lowMemoryPressure: Boolean
    ): ParakeetUltraBackend {
        val aotSoc = if (variant == ParakeetUltraVariant.LITERT_NPU) {
            ParakeetUltraAotSoc.detectCurrentDevice()
        } else {
            null
        }
        return when (variant.runtime) {
            ParakeetUltraRuntime.LITERT -> ParakeetUltraLiteRtRecognizer(
                context = context,
                modelDir = modelDir,
                variant = variant,
                aotSoc = aotSoc,
                accelerator = accelerator,
                lowMemoryPressure = lowMemoryPressure
            )
            ParakeetUltraRuntime.ONNX -> ParakeetUltraOnnxRecognizer(
                modelDir = modelDir,
                variant = variant,
                lowMemoryPressure = lowMemoryPressure,
                accelerator = accelerator
            )
        }
    }
}
