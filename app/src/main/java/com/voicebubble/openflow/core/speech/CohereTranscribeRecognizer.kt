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
import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.os.SystemClock
import com.voicebubble.openflow.core.debug.DebugLogManager
import com.voicebubble.openflow.settings.CohereTranscribeVariant
import com.voicebubble.openflow.settings.CohereTranscriptMode
import com.voicebubble.openflow.settings.HardwareAccelerator
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.nio.LongBuffer
import java.util.Locale
import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

internal data class CohereMelFeatures(
    val features: FloatArray,
    val totalFrames: Int,
    val validFrames: Int,
    val attentionMask: BooleanArray
)

/**
 * Pure Kotlin log-Mel feature extractor matching `CohereAsrFeatureExtractor` and `frontend.f32`:
 * - Mono 16 kHz PCM
 * - Deterministic length-seeded dither (`1e-5`) and pre-emphasis (`0.97`)
 * - 400-sample non-periodic Hann window (`0.5 - 0.5*cos(2*pi*k/399)`), hop `160`, center zero-pad FFT `512` (`257` bins)
 * - 128 Slaney area-normalized Mel filters `[0, 8000] Hz` + `ln(power + 2^-24)`
 * - Valid-frame (`floor(N / 160)`) per-bin mean/std normalization + one trailing zeroed frame
 */
object CohereTranscribeFeatureExtractor {
    const val SAMPLE_RATE = 16_000
    const val FFT_SIZE = 512
    const val NUM_FFT_BINS = FFT_SIZE / 2 + 1 // 257
    const val WIN_LENGTH = 400
    const val HOP_LENGTH = 160
    const val NUM_MEL_BINS = 128
    const val PREEMPHASIS = 0.97f
    const val DITHER = 1e-5f
    const val NORM_EPS = 1e-5
    const val MAX_CLIP_SAMPLES = 560_000 // 35s * 16_000 Hz
    const val FIXED_NPU_MAX_CLIP_SAMPLES = 480_000 // 30s * 16_000 Hz
    const val FIXED_NPU_ENCODER_FRAMES = 3_001 // validFrames=3000 + 1 trailing zero frame
    const val BOUNDARY_SEARCH_SAMPLES = 80_000 // 5s
    const val ENERGY_WINDOW_SAMPLES = 1_600 // 100ms
    private const val CENTER_OFFSET = FFT_SIZE / 2 // 256
    private const val WIN_OFFSET_IN_FFT = (FFT_SIZE - WIN_LENGTH) / 2 // 56

    val LOG_ZERO_GUARD: Float = Math.ulp(1.0f) * 0.5f

    private const val F_SP = 200.0 / 3.0
    private const val MIN_LOG_HZ = 1_000.0
    private const val MIN_LOG_MEL = MIN_LOG_HZ / F_SP
    private val LOGSTEP = ln(6.4) / 27.0

    internal fun hzToMel(hz: Double): Double =
        if (hz >= MIN_LOG_HZ) MIN_LOG_MEL + ln(hz / MIN_LOG_HZ) / LOGSTEP else hz / F_SP

    internal fun melToHz(mel: Double): Double =
        if (mel >= MIN_LOG_MEL) MIN_LOG_HZ * exp(LOGSTEP * (mel - MIN_LOG_MEL)) else F_SP * mel

    internal val nonPeriodicHannWindow: FloatArray = FloatArray(WIN_LENGTH) { k ->
        (0.5 - 0.5 * cos(2.0 * PI * k.toDouble() / (WIN_LENGTH - 1).toDouble())).toFloat()
    }

    internal val defaultMelMatrix: FloatArray = buildSlaneyMelMatrix()

    private val fftBitRev: IntArray = IntArray(FFT_SIZE).apply {
        val bits = Integer.numberOfTrailingZeros(FFT_SIZE)
        for (i in 0 until FFT_SIZE) {
            var rev = 0
            var x = i
            for (b in 0 until bits) {
                rev = (rev shl 1) or (x and 1)
                x = x shr 1
            }
            this[i] = rev
        }
    }

    private val fftCosTable: FloatArray = FloatArray(FFT_SIZE / 2) { k ->
        cos(-2.0 * PI * k.toDouble() / FFT_SIZE.toDouble()).toFloat()
    }

    private val fftSinTable: FloatArray = FloatArray(FFT_SIZE / 2) { k ->
        sin(-2.0 * PI * k.toDouble() / FFT_SIZE.toDouble()).toFloat()
    }

    private fun buildSlaneyMelMatrix(): FloatArray {
        val lowMel = hzToMel(0.0)
        val highMel = hzToMel(SAMPLE_RATE / 2.0)
        val melPoints = DoubleArray(NUM_MEL_BINS + 2) { i ->
            lowMel + (highMel - lowMel) * (i.toDouble() / (NUM_MEL_BINS + 1).toDouble())
        }
        val hzPoints = DoubleArray(NUM_MEL_BINS + 2) { i -> melToHz(melPoints[i]) }
        val freqStep = SAMPLE_RATE.toDouble() / FFT_SIZE.toDouble()
        val matrix = FloatArray(NUM_MEL_BINS * NUM_FFT_BINS)
        for (m in 0 until NUM_MEL_BINS) {
            val left = hzPoints[m]
            val center = hzPoints[m + 1]
            val right = hzPoints[m + 2]
            val enorm = 2.0 / max(1e-12, right - left)
            val invLeft = 1.0 / max(1e-12, center - left)
            val invRight = 1.0 / max(1e-12, right - center)
            val rowOff = m * NUM_FFT_BINS
            for (bin in 0 until NUM_FFT_BINS) {
                val f = bin * freqStep
                val w = min((f - left) * invLeft, (right - f) * invRight)
                if (w > 0.0) {
                    matrix[rowOff + bin] = (w * enorm).toFloat()
                }
            }
        }
        return matrix
    }

    internal data class FrontendTables(
        val hannWindow: FloatArray,
        val melMatrix: FloatArray
    )

    internal fun loadFrontendTables(file: File): FrontendTables {
        val expectedFloats = WIN_LENGTH + NUM_MEL_BINS * NUM_FFT_BINS
        if (!file.isFile || file.length() != expectedFloats.toLong() * 4L) {
            return FrontendTables(nonPeriodicHannWindow, defaultMelMatrix)
        }
        return runCatching {
            val bytes = file.readBytes()
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            val win = FloatArray(WIN_LENGTH)
            buf.get(win)
            val mel = FloatArray(NUM_MEL_BINS * NUM_FFT_BINS)
            buf.get(mel)
            FrontendTables(win, mel)
        }.getOrElse {
            FrontendTables(nonPeriodicHannWindow, defaultMelMatrix)
        }
    }

    internal fun splitLongAudio(
        samples: FloatArray,
        maxClipSamples: Int = MAX_CLIP_SAMPLES
    ): List<FloatArray> {
        if (samples.size <= maxClipSamples) {
            return if (samples.isEmpty()) emptyList() else listOf(samples)
        }
        val chunks = ArrayList<FloatArray>((samples.size + maxClipSamples - 1) / maxClipSamples)
        var start = 0
        while (start < samples.size) {
            var end = min(start + maxClipSamples, samples.size)
            if (end < samples.size) {
                val searchStart = max(start, end - BOUNDARY_SEARCH_SAMPLES)
                var bestOffset = (searchStart + end) / 2
                var bestEnergy = Double.POSITIVE_INFINITY
                var candidate = searchStart
                while (candidate < end - ENERGY_WINDOW_SAMPLES) {
                    var sumSq = 0.0
                    for (i in candidate until (candidate + ENERGY_WINDOW_SAMPLES)) {
                        val s = samples[i].toDouble()
                        sumSq += s * s
                    }
                    if (sumSq < bestEnergy) {
                        bestEnergy = sumSq
                        bestOffset = candidate
                    }
                    candidate += ENERGY_WINDOW_SAMPLES
                }
                if (bestOffset > start + HOP_LENGTH * 2) {
                    end = bestOffset
                }
            }
            chunks.add(samples.copyOfRange(start, end))
            start = end
        }
        return chunks
    }

    internal fun padMelToFixedFrames(mel: CohereMelFeatures, targetFrames: Int): FloatArray {
        val targetSize = targetFrames * NUM_MEL_BINS
        if (mel.totalFrames == targetFrames && mel.features.size == targetSize) {
            return mel.features
        }
        val out = FloatArray(targetSize)
        val copyLen = min(mel.features.size, targetSize)
        System.arraycopy(mel.features, 0, out, 0, copyLen)
        return out
    }

    internal fun extract(
        rawSamples: FloatArray,
        hannWindow: FloatArray = nonPeriodicHannWindow,
        melMatrix: FloatArray = defaultMelMatrix
    ): CohereMelFeatures {
        val count = max(rawSamples.size, HOP_LENGTH * 2) // ensure validFrames >= 2
        val validFrames = count / HOP_LENGTH
        val totalFrames = validFrames + 1

        // Deterministic length-seeded dither + 0.97 pre-emphasis matching CohereAsrFeatureExtractor
        val rng = Random(count.toLong())
        val preemph = FloatArray(count)
        var prevDithered = 0f
        for (i in 0 until count) {
            val base = if (i < rawSamples.size) rawSamples[i] else 0f
            val dithered = base + DITHER * rng.nextGaussian().toFloat()
            preemph[i] = if (i == 0) dithered else dithered - PREEMPHASIS * prevDithered
            prevDithered = dithered
        }

        val features = FloatArray(totalFrames * NUM_MEL_BINS)
        val fftRe = FloatArray(FFT_SIZE)
        val fftIm = FloatArray(FFT_SIZE)
        val power = FloatArray(NUM_FFT_BINS)

        for (t in 0 until totalFrames) {
            fftRe.fill(0f)
            fftIm.fill(0f)
            val centerSample = t * HOP_LENGTH
            val winStartSample = centerSample - CENTER_OFFSET + WIN_OFFSET_IN_FFT
            for (k in 0 until WIN_LENGTH) {
                val sampleIdx = winStartSample + k
                val sampleVal = if (sampleIdx in 0 until count) preemph[sampleIdx] else 0f
                fftRe[WIN_OFFSET_IN_FFT + k] = sampleVal * hannWindow[k]
            }

            computeRealPowerSpectrum512(fftRe, fftIm, power)

            val frameOff = t * NUM_MEL_BINS
            for (m in 0 until NUM_MEL_BINS) {
                val melOff = m * NUM_FFT_BINS
                var energy = 0.0
                for (b in 0 until NUM_FFT_BINS) {
                    energy += melMatrix[melOff + b].toDouble() * power[b].toDouble()
                }
                features[frameOff + m] = ln(energy + LOG_ZERO_GUARD.toDouble()).toFloat()
            }
        }

        // Normalize per mel bin over validFrames only (Bessel sample std + 1e-5) and zero trailing frame
        val invN = 1.0 / validFrames.toDouble()
        val invNm1 = 1.0 / (validFrames - 1).toDouble()
        for (m in 0 until NUM_MEL_BINS) {
            var sum = 0.0
            for (t in 0 until validFrames) {
                sum += features[t * NUM_MEL_BINS + m].toDouble()
            }
            val mean = sum * invN
            var varSum = 0.0
            for (t in 0 until validFrames) {
                val diff = features[t * NUM_MEL_BINS + m].toDouble() - mean
                varSum += diff * diff
            }
            val denom = sqrt(varSum * invNm1) + NORM_EPS
            for (t in 0 until validFrames) {
                val idx = t * NUM_MEL_BINS + m
                features[idx] = ((features[idx].toDouble() - mean) / denom).toFloat()
            }
            // Zero padded trailing frame
            features[validFrames * NUM_MEL_BINS + m] = 0f
        }

        val attentionMask = BooleanArray(totalFrames) { it < validFrames }
        return CohereMelFeatures(
            features = features,
            totalFrames = totalFrames,
            validFrames = validFrames,
            attentionMask = attentionMask
        )
    }

    private fun computeRealPowerSpectrum512(
        re: FloatArray,
        im: FloatArray,
        outPower: FloatArray
    ) {
        for (i in 0 until FFT_SIZE) {
            val j = fftBitRev[i]
            if (j > i) {
                val tmp = re[i]
                re[i] = re[j]
                re[j] = tmp
            }
        }
        var halfSize = 1
        var step = FFT_SIZE / 2
        while (halfSize < FFT_SIZE) {
            val size = halfSize shl 1
            var group = 0
            while (group < FFT_SIZE) {
                var twIdx = 0
                for (k in 0 until halfSize) {
                    val evenIdx = group + k
                    val oddIdx = evenIdx + halfSize
                    val c = fftCosTable[twIdx]
                    val s = fftSinTable[twIdx]
                    val oddRe = re[oddIdx]
                    val oddIm = im[oddIdx]
                    val tRe = oddRe * c - oddIm * s
                    val tIm = oddRe * s + oddIm * c
                    re[oddIdx] = re[evenIdx] - tRe
                    im[oddIdx] = im[evenIdx] - tIm
                    re[evenIdx] += tRe
                    im[evenIdx] += tIm
                    twIdx += step
                }
                group += size
            }
            halfSize = size
            step = step shr 1
        }
        for (b in 0 until NUM_FFT_BINS) {
            val r = re[b]
            val imVal = im[b]
            outPower[b] = r * r + imVal * imVal
        }
    }
}

/**
 * SentencePiece-style BPE tokenizer & UTF-8 byte-fallback decoder for `CohereLabs/cohere-transcribe-2.0-nano`.
 */
class CohereTranscribeTokenizer(
    private val piecesById: List<String>,
    private val idByPiece: Map<String, Int>,
    private val specialIds: Set<Int>
) {
    companion object {
        const val UNK_ID = 0
        const val PAD_ID = 2
        const val EOS_ID = 3
        const val BOS_ID = 4
        const val PNC_ID = 5
        const val START_OF_CONTEXT_ID = 7
        const val UNKLANG_ID = 21
        const val VERBATIM_ID = 221
        const val CLEAN_ID = 222
        const val SPACE_PREFIX_ID = 13_764 // "▁"

        private val DEFAULT_LANGUAGE_TOKEN_IDS = mapOf(
            "ar" to 28,
            "de" to 76,
            "el" to 77,
            "en" to 62,
            "es" to 169,
            "fr" to 69,
            "it" to 97,
            "ja" to 98,
            "ko" to 110,
            "nl" to 60,
            "pl" to 148,
            "pt" to 149,
            "vi" to 194,
            "zh" to 50
        )

        private val BYTE_FALLBACK_REGEX = Regex("^<0x([0-9A-Fa-f]{2})>$")
        private val MULTI_SPACE_REGEX = Regex(" {2,}")

        fun fromFile(tokenizerFile: File): CohereTranscribeTokenizer {
            return fromJsonText(tokenizerFile.readText())
        }

        fun fromJsonText(jsonText: String): CohereTranscribeTokenizer {
            val root = JSONObject(jsonText)
            val modelObj = root.getJSONObject("model")
            val vocabObj = modelObj.getJSONObject("vocab")
            val entries = ArrayList<Pair<Int, String>>(vocabObj.length())
            val reverse = HashMap<String, Int>(vocabObj.length() * 2)
            var maxId = -1
            val keys = vocabObj.keys()
            while (keys.hasNext()) {
                val piece = keys.next()
                val id = vocabObj.optInt(piece, -1)
                if (id >= 0) {
                    entries.add(id to piece)
                    reverse[piece] = id
                    if (id > maxId) maxId = id
                }
            }

            val specialSet = HashSet<Int>(300)
            val addedArray = root.optJSONArray("added_tokens")
            if (addedArray != null) {
                for (i in 0 until addedArray.length()) {
                    val item = addedArray.optJSONObject(i) ?: continue
                    val id = item.optInt("id", -1)
                    val content = item.optString("content", "")
                    if (id >= 0) {
                        if (content !in reverse) {
                            reverse[content] = id
                            entries.add(id to content)
                            if (id > maxId) maxId = id
                        }
                        if (item.optBoolean("special", false)) {
                            specialSet.add(id)
                        }
                    }
                }
            }
            if (specialSet.isEmpty()) {
                for (id in 0..254) {
                    specialSet.add(id)
                }
            }
            specialSet.add(UNK_ID)
            specialSet.add(PAD_ID)
            specialSet.add(EOS_ID)
            specialSet.add(BOS_ID)

            val table = MutableList(maxId + 1) { "" }
            for ((id, piece) in entries) {
                table[id] = piece
            }
            return CohereTranscribeTokenizer(table, reverse, specialSet)
        }

        fun defaultMinimal(): CohereTranscribeTokenizer {
            val reverse = HashMap<String, Int>().apply {
                put("▁", SPACE_PREFIX_ID)
                put("<|startofcontext|>", START_OF_CONTEXT_ID)
                put("<|startoftranscript|>", BOS_ID)
                put("<|pnc|>", PNC_ID)
                put("<|endoftext|>", EOS_ID)
                put("<|verbatim|>", VERBATIM_ID)
                put("<|clean|>", CLEAN_ID)
                put("<|unklang|>", UNKLANG_ID)
                DEFAULT_LANGUAGE_TOKEN_IDS.forEach { (lang, id) -> put("<|$lang|>", id) }
            }
            val specials = (0..254).toSet()
            return CohereTranscribeTokenizer(emptyList(), reverse, specials)
        }
    }

    val eosTokenId: Int
        get() = idByPiece["<|endoftext|>"] ?: EOS_ID

    fun buildPromptIds(
        languageCode: String?,
        mode: CohereTranscriptMode
    ): LongArray {
        val spaceId = idByPiece["▁"] ?: SPACE_PREFIX_ID
        val socId = idByPiece["<|startofcontext|>"] ?: START_OF_CONTEXT_ID
        val sotId = idByPiece["<|startoftranscript|>"] ?: BOS_ID
        val pncId = idByPiece["<|pnc|>"] ?: PNC_ID
        val modeId = idByPiece[mode.controlToken] ?: when (mode) {
            CohereTranscriptMode.VERBATIM -> VERBATIM_ID
            CohereTranscriptMode.CLEAN -> CLEAN_ID
        }
        val normLang = languageCode?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
        val langId = if (normLang == null) {
            idByPiece["<|unklang|>"] ?: UNKLANG_ID
        } else {
            idByPiece["<|$normLang|>"]
                ?: DEFAULT_LANGUAGE_TOKEN_IDS[normLang]
                ?: idByPiece["<|unklang|>"]
                ?: UNKLANG_ID
        }
        return longArrayOf(
            spaceId.toLong(),
            socId.toLong(),
            sotId.toLong(),
            pncId.toLong(),
            modeId.toLong(),
            langId.toLong()
        )
    }

    fun decode(tokenIds: List<Int>): String {
        if (tokenIds.isEmpty()) return ""
        val sb = StringBuilder(tokenIds.size * 4)
        val byteAcc = ByteArrayOutputStream(8)

        fun flushBytes() {
            if (byteAcc.size() > 0) {
                sb.append(byteAcc.toByteArray().toString(Charsets.UTF_8))
                byteAcc.reset()
            }
        }

        for (id in tokenIds) {
            if (id in specialIds || id !in piecesById.indices) continue
            val piece = piecesById[id]
            if (piece.isEmpty()) continue
            val byteMatch = BYTE_FALLBACK_REGEX.matchEntire(piece)
            if (byteMatch != null) {
                val b = byteMatch.groupValues[1].toIntOrNull(16)
                if (b != null) {
                    byteAcc.write(b)
                }
            } else {
                flushBytes()
                sb.append(piece.replace('\u2581', ' '))
            }
        }
        flushBytes()

        var out = sb.toString()
        if (out.startsWith(' ')) {
            out = out.substring(1)
        }
        return out.replace(MULTI_SPACE_REGEX, " ").trim()
    }
}

/**
 * On-device ONNX Runtime inference engine for `CohereLabs/cohere-transcribe-2.0-nano` supporting:
 * - `ONNX_INT8`: `Masterx` dynamic INT8 merged encoder + decoder (`~613 MB`)
 * - `ONNX_FP16`: `Masterx` FP16 encoder + FP32 merged decoder (`~1.03 GB`)
 * - `ONNX_W4A8`: `melser` 4-bit `MatMulNBits` 3-stage (`encoder` -> `cache_init` -> `decoder`, `~459 MB`)
 */
class CohereTranscribeRecognizer(
    modelDir: File,
    private val variant: CohereTranscribeVariant,
    lowMemoryPressure: Boolean,
    accelerator: HardwareAccelerator = HardwareAccelerator.AUTO
) : AutoCloseable {

    companion object {
        private const val TAG = "CohereTranscribe"
        private const val TOKENIZER_FILE = "tokenizer.json"
        private const val FRONTEND_FILE = "frontend.f32"
        private const val MAX_GENERATION_TOKENS = 448
        private const val REPEAT_SINGLE_TOKEN_LIMIT = 18
        private const val REPEAT_TRIGRAM_LIMIT = 8

        internal fun hasRepetitionLoop(generated: List<Int>): Boolean {
            val n = generated.size
            if (n >= REPEAT_SINGLE_TOKEN_LIMIT) {
                val last = generated[n - 1]
                var allSame = true
                for (i in (n - REPEAT_SINGLE_TOKEN_LIMIT) until n) {
                    if (generated[i] != last) {
                        allSame = false
                        break
                    }
                }
                if (allSame) return true
            }
            val trigramSpan = REPEAT_TRIGRAM_LIMIT * 3
            if (n >= trigramSpan) {
                val start = n - trigramSpan
                val a = generated[start]
                val b = generated[start + 1]
                val c = generated[start + 2]
                var match = true
                var idx = start + 3
                while (idx + 2 < n) {
                    if (generated[idx] != a || generated[idx + 1] != b || generated[idx + 2] != c) {
                        match = false
                        break
                    }
                    idx += 3
                }
                if (match) return true
            }
            return false
        }

        internal fun buildProportionalWordTimestamps(
            text: String,
            sampleCount: Int
        ): Transcription {
            val clean = text.trim()
            val durationSec = (sampleCount.toDouble() / CohereTranscribeFeatureExtractor.SAMPLE_RATE.toDouble())
                .coerceAtLeast(0.0)
            if (clean.isEmpty()) {
                return Transcription(text = "", words = emptyList(), duration = durationSec)
            }
            val rawTokens = clean.split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (rawTokens.isEmpty()) {
                return Transcription(text = clean, words = emptyList(), duration = durationSec)
            }
            val effectiveDur = durationSec.coerceAtLeast(0.16)
            val totalWeight = rawTokens.sumOf { max(it.length, 2) }.toDouble().coerceAtLeast(1.0)
            var cursorSec = 0.0
            val words = ArrayList<Word>(rawTokens.size)
            for (tok in rawTokens) {
                val weight = max(tok.length, 2).toDouble() / totalWeight
                val segDur = (effectiveDur * weight).coerceAtLeast(0.04)
                val endSec = min(effectiveDur, cursorSec + segDur).coerceAtLeast(cursorSec + 0.04)
                words.add(Word(tok, cursorSec, endSec))
                cursorSec = endSec
            }
            return Transcription(text = clean, words = words, duration = durationSec)
        }

        private fun canonicalCacheName(name: String): String {
            return name.removePrefix("input.").removePrefix("output.")
        }
    }

    private val ortEnv: OrtEnvironment = OrtEnvironment.getEnvironment()
    @Volatile
    private var encOptions: OrtSession.SessionOptions
    private val auxOptions: OrtSession.SessionOptions?
    private val decOptions: OrtSession.SessionOptions

    @Volatile
    private var encSession: OrtSession
    private val cacheInitSession: OrtSession?
    private val decSession: OrtSession
    private val tokenizer: CohereTranscribeTokenizer
    private val hannWindow: FloatArray
    private val melMatrix: FloatArray

    private val isThreeStage: Boolean = (variant == CohereTranscribeVariant.ONNX_W4A8)
    private val encModelFile: File
    private val encQnnCacheDir: File?
    private val lowMemory: Boolean = lowMemoryPressure

    @Volatile
    private var fixedEncoderFrames: Int? = null
    @Volatile
    private var encoderBackend: NpuHardwareManager.OnnxAcceleratorBackend =
        NpuHardwareManager.OnnxAcceleratorBackend.CPU

    @Volatile
    private var closed = false

    @Volatile
    var activeBackendSummary: String

    init {
        val startedMs = SystemClock.elapsedRealtime()
        val tokFile = File(modelDir, TOKENIZER_FILE)
        require(tokFile.isFile) { "Missing Cohere Transcribe 2 Nano tokenizer in ${modelDir.absolutePath}" }
        tokenizer = CohereTranscribeTokenizer.fromFile(tokFile)

        val tables = CohereTranscribeFeatureExtractor.loadFrontendTables(File(modelDir, FRONTEND_FILE))
        hannWindow = tables.hannWindow
        melMatrix = tables.melMatrix

        val encFile: File
        val cacheFile: File?
        val decFile: File
        when (variant) {
            CohereTranscribeVariant.ONNX_INT8 -> {
                encFile = File(modelDir, "encoder_model_int8.onnx")
                cacheFile = null
                decFile = File(modelDir, "decoder_model_merged_int8.onnx")
            }
            CohereTranscribeVariant.ONNX_W4A8 -> {
                encFile = File(modelDir, "encoder/model.onnx")
                cacheFile = File(modelDir, "cache_init/model.onnx")
                decFile = File(modelDir, "decoder/model.onnx")
            }
            CohereTranscribeVariant.ONNX_FP16 -> {
                encFile = File(modelDir, "encoder_model_fp16.onnx")
                cacheFile = null
                decFile = File(modelDir, "decoder_model_merged_fp16.onnx")
            }
        }
        require(encFile.isFile && decFile.isFile && (cacheFile == null || cacheFile.isFile)) {
            "Missing Cohere Transcribe 2 Nano ONNX files in ${modelDir.absolutePath} for ${variant.shortLabel}"
        }
        encModelFile = encFile

        val profile = NpuHardwareManager.detectHardwareProfile()
        val encSymbolicDims: Map<String, Long>
        val allowEncoderQnn: Boolean
        val allowEncoderNnapi: Boolean
        when (variant) {
            CohereTranscribeVariant.ONNX_FP16 -> {
                allowEncoderQnn = NpuHardwareManager.shouldAttemptOnnxQnn(
                    requested = accelerator,
                    vendor = profile.vendor,
                    hasDynamicShapes = false
                )
                allowEncoderNnapi = profile.vendor != NpuVendor.QUALCOMM_HEXAGON &&
                    NpuHardwareManager.shouldAttemptOnnxNnapi(accelerator, hasDynamicShapes = false)
                encSymbolicDims = mapOf(
                    "frames" to CohereTranscribeFeatureExtractor.FIXED_NPU_ENCODER_FRAMES.toLong()
                )
                encQnnCacheDir = NpuHardwareManager.resolveQnnContextCacheDir(
                    "cohere_${variant.id}_enc_${CohereTranscribeFeatureExtractor.FIXED_NPU_ENCODER_FRAMES}"
                )
            }
            CohereTranscribeVariant.ONNX_INT8 -> {
                allowEncoderQnn = NpuHardwareManager.shouldAttemptOnnxQnn(
                    requested = accelerator,
                    vendor = profile.vendor,
                    hasDynamicShapes = false
                )
                allowEncoderNnapi = false
                encSymbolicDims = mapOf(
                    "frames" to CohereTranscribeFeatureExtractor.FIXED_NPU_ENCODER_FRAMES.toLong()
                )
                encQnnCacheDir = NpuHardwareManager.resolveQnnContextCacheDir(
                    "cohere_${variant.id}_enc_${CohereTranscribeFeatureExtractor.FIXED_NPU_ENCODER_FRAMES}"
                )
            }
            CohereTranscribeVariant.ONNX_W4A8 -> {
                allowEncoderQnn = false
                allowEncoderNnapi = false
                encSymbolicDims = emptyMap()
                encQnnCacheDir = null
            }
        }

        var encManaged: NpuHardwareManager.ManagedOnnxSession? = null
        var cacheManaged: NpuHardwareManager.ManagedOnnxSession? = null
        var decManaged: NpuHardwareManager.ManagedOnnxSession? = null
        try {
            encManaged = NpuHardwareManager.createAcceleratedOnnxSession(
                env = ortEnv,
                modelPath = encFile.absolutePath,
                requested = accelerator,
                lowMemoryPressure = lowMemoryPressure,
                intraThreadsOverride = if (lowMemoryPressure) 2 else null,
                allowNnapi = allowEncoderNnapi,
                allowQnn = allowEncoderQnn,
                allowQnnFp16 = true,
                symbolicDimOverrides = encSymbolicDims,
                qnnContextCacheDir = encQnnCacheDir
            )
            if (cacheFile != null) {
                cacheManaged = NpuHardwareManager.createAcceleratedOnnxSession(
                    env = ortEnv,
                    modelPath = cacheFile.absolutePath,
                    requested = accelerator,
                    lowMemoryPressure = lowMemoryPressure,
                    intraThreadsOverride = 2,
                    allowNnapi = false,
                    allowQnn = false
                )
            }
            decManaged = NpuHardwareManager.createAcceleratedOnnxSession(
                env = ortEnv,
                modelPath = decFile.absolutePath,
                requested = accelerator,
                lowMemoryPressure = lowMemoryPressure,
                intraThreadsOverride = 2,
                allowNnapi = false,
                allowQnn = false
            )
            encSession = encManaged.session
            encOptions = encManaged.options
            encoderBackend = encManaged.backend
            fixedEncoderFrames = if (encManaged.usesHardwareNpu) {
                CohereTranscribeFeatureExtractor.FIXED_NPU_ENCODER_FRAMES
            } else {
                null
            }
            cacheInitSession = cacheManaged?.session
            auxOptions = cacheManaged?.options
            decSession = decManaged.session
            decOptions = decManaged.options
        } catch (t: Throwable) {
            runCatching { decManaged?.close() }
            runCatching { cacheManaged?.close() }
            runCatching { encManaged?.close() }
            throw t
        }

        val elapsedMs = SystemClock.elapsedRealtime() - startedMs
        activeBackendSummary = "${variant.shortLabel} · ${encManaged.providerSummary}"
        DebugLogManager.logInfo(
            TAG,
            "Initialized Cohere Transcribe 2 Nano ($activeBackendSummary) in ${elapsedMs}ms"
        )
    }

    fun transcribe(
        samples: FloatArray,
        languageCode: String? = null,
        mode: CohereTranscriptMode = CohereTranscriptMode.VERBATIM
    ): Transcription {
        if (closed) {
            throw IllegalStateException("CohereTranscribeRecognizer is closed.")
        }
        val maxSamples = if (fixedEncoderFrames != null) {
            CohereTranscribeFeatureExtractor.FIXED_NPU_MAX_CLIP_SAMPLES
        } else {
            CohereTranscribeFeatureExtractor.MAX_CLIP_SAMPLES
        }
        val audioChunks = CohereTranscribeFeatureExtractor.splitLongAudio(samples, maxSamples)
        if (audioChunks.isEmpty()) {
            return Transcription(text = "", words = emptyList(), duration = 0.0)
        }
        val promptIds = tokenizer.buildPromptIds(languageCode = languageCode, mode = mode)
        val eosId = tokenizer.eosTokenId

        val chunkTexts = ArrayList<String>(audioChunks.size)
        for (chunk in audioChunks) {
            val mel = CohereTranscribeFeatureExtractor.extract(chunk, hannWindow, melMatrix)
            val generatedIds = if (isThreeStage) {
                decodeThreeStageChunk(mel, promptIds, eosId)
            } else {
                decodeMergedChunk(mel, promptIds, eosId)
            }
            val text = tokenizer.decode(generatedIds)
            if (text.isNotEmpty()) {
                chunkTexts.add(text)
            }
        }
        val joined = chunkTexts.joinToString(" ").trim()
        return buildProportionalWordTimestamps(joined, samples.size)
    }

    private fun fallbackEncoderToCpuLocked(reason: String, failedFixedFrames: Int?) {
        if (encoderBackend == NpuHardwareManager.OnnxAcceleratorBackend.QNN_HTP && failedFixedFrames != null) {
            NpuHardwareManager.markQnnContextBlocked(
                cacheDir = encQnnCacheDir,
                modelPath = encModelFile.absolutePath,
                symbolicDims = mapOf("frames" to failedFixedFrames.toLong())
            )
        }
        DebugLogManager.logWarn(
            TAG,
            "Cohere encoder runtime failure on $encoderBackend ($reason); falling back to XNNPACK/CPU"
        )
        runCatching { encSession.close() }
        runCatching { encOptions.close() }
        val cpuManaged = NpuHardwareManager.createAcceleratedOnnxSession(
            env = ortEnv,
            modelPath = encModelFile.absolutePath,
            requested = HardwareAccelerator.CPU,
            lowMemoryPressure = lowMemory,
            intraThreadsOverride = if (lowMemory) 2 else null,
            allowNnapi = false,
            allowQnn = false
        )
        encSession = cpuManaged.session
        encOptions = cpuManaged.options
        encoderBackend = cpuManaged.backend
        fixedEncoderFrames = null
        activeBackendSummary = "${variant.shortLabel} · ${cpuManaged.providerSummary}"
    }

    private fun decodeMergedChunk(
        mel: CohereMelFeatures,
        promptIds: LongArray,
        eosId: Int,
        allowRuntimeFallback: Boolean = true
    ): List<Int> {
        val activeFixedFrames = fixedEncoderFrames
        val effectiveFrames = activeFixedFrames ?: mel.totalFrames
        val effectiveFeatures = if (activeFixedFrames != null) {
            CohereTranscribeFeatureExtractor.padMelToFixedFrames(mel, activeFixedFrames)
        } else {
            mel.features
        }
        val effectiveValidFrames = if (activeFixedFrames != null) {
            mel.validFrames.coerceAtMost(activeFixedFrames)
        } else {
            mel.validFrames
        }
        val featTensor = OnnxTensor.createTensor(
            ortEnv,
            FloatBuffer.wrap(effectiveFeatures),
            longArrayOf(1L, effectiveFrames.toLong(), CohereTranscribeFeatureExtractor.NUM_MEL_BINS.toLong())
        )
        val lenTensor = OnnxTensor.createTensor(
            ortEnv,
            LongBuffer.wrap(longArrayOf(effectiveValidFrames.toLong())),
            longArrayOf(1L)
        )
        var encResult: OrtSession.Result? = null
        var crossBiasTensor: OnnxTensor? = null
        var activeStepResult: OrtSession.Result? = null
        val emptyPastTensors = ArrayList<OnnxTensor>()

        try {
            encResult = try {
                encSession.run(
                    mapOf(
                        "input_features" to featTensor,
                        "input_lengths" to lenTensor
                    )
                )
            } catch (t: Throwable) {
                if (allowRuntimeFallback && activeFixedFrames != null) {
                    runCatching { featTensor.close() }
                    runCatching { lenTensor.close() }
                    fallbackEncoderToCpuLocked(t.message ?: t.javaClass.simpleName, activeFixedFrames)
                    return decodeMergedChunk(mel, promptIds, eosId, allowRuntimeFallback = false)
                }
                throw t
            }
            val hiddenTensor = encResult["last_hidden_state"].orElse(null) as? OnnxTensor
                ?: throw IllegalStateException("Missing last_hidden_state from Cohere encoder")
            val sEnc = hiddenTensor.info.shape[1]

            // Close last_hidden_state? encResult owns cross_attn.* tensors as well, so extract cross_attn map
            val crossMap = HashMap<String, OnnxTensor>(8)
            for (entry in encResult) {
                if (entry.key.startsWith("cross_attn.")) {
                    val t = entry.value as? OnnxTensor ?: continue
                    crossMap[entry.key] = t
                }
            }

            // Compute valid encoder frame count: (v - 1) / 2 + 1 applied 3 times (subsampling factor 8)
            var validEnc = effectiveValidFrames.toLong()
            repeat(3) {
                if (validEnc > 0L) validEnc = (validEnc - 1L) / 2L + 1L
            }
            val sEncInt = sEnc.toInt()
            val biasFloats = FloatArray(sEncInt) { idx ->
                if (idx.toLong() < validEnc) 0f else -1.0e4f
            }
            crossBiasTensor = OnnxTensor.createTensor(
                ortEnv,
                FloatBuffer.wrap(biasFloats),
                longArrayOf(1L, 1L, 1L, sEnc)
            )

            val pastNames = decSession.inputNames.filter { it.startsWith("past_key_values.") }.sorted()
            val initialPast = HashMap<String, OnnxTensor>(pastNames.size)
            for (pName in pastNames) {
                val tInfo = decSession.inputInfo[pName]?.info as? TensorInfo
                    ?: throw IllegalStateException("Missing TensorInfo for $pName")
                val heads = tInfo.shape[1].coerceAtLeast(1L)
                val headDim = tInfo.shape[3].coerceAtLeast(1L)
                val emptyTensor = OnnxTensor.createTensor(
                    ortEnv,
                    FloatBuffer.allocate(0),
                    longArrayOf(1L, heads, 0L, headDim)
                )
                emptyPastTensors.add(emptyTensor)
                initialPast[pName] = emptyTensor
            }

            val generated = ArrayList<Int>(64)
            var feedIds = promptIds
            var position = 0L

            for (step in 0 until MAX_GENERATION_TOKENS) {
                val stepLen = feedIds.size
                val posIds = LongArray(stepLen) { idx -> position + idx.toLong() }
                val inputIdsTensor = OnnxTensor.createTensor(
                    ortEnv,
                    LongBuffer.wrap(feedIds),
                    longArrayOf(1L, stepLen.toLong())
                )
                val posIdsTensor = OnnxTensor.createTensor(
                    ortEnv,
                    LongBuffer.wrap(posIds),
                    longArrayOf(1L, stepLen.toLong())
                )

                val feed = HashMap<String, OnnxTensor>(3 + crossMap.size + pastNames.size)
                feed["input_ids"] = inputIdsTensor
                feed["position_ids"] = posIdsTensor
                feed["cross_bias"] = crossBiasTensor
                feed.putAll(crossMap)
                if (activeStepResult == null) {
                    feed.putAll(initialPast)
                } else {
                    for (entry in activeStepResult) {
                        if (entry.key.startsWith("present.")) {
                            val t = entry.value as? OnnxTensor ?: continue
                            feed[entry.key.replaceFirst("present.", "past_key_values.")] = t
                        }
                    }
                }

                val nextResult: OrtSession.Result
                try {
                    nextResult = decSession.run(feed)
                } finally {
                    inputIdsTensor.close()
                    posIdsTensor.close()
                }

                // Close previous step result immediately now that nextResult holds present.* caches
                activeStepResult?.close()
                activeStepResult = nextResult

                val logitsTensor = nextResult["logits"].orElse(null) as? OnnxTensor
                    ?: throw IllegalStateException("Missing logits from Cohere decoder")
                val nextToken = argmaxLastPositionLogits(logitsTensor)
                position += stepLen.toLong()

                if (nextToken == eosId) break
                generated.add(nextToken)
                if (hasRepetitionLoop(generated)) break
                feedIds = longArrayOf(nextToken.toLong())
            }
            return generated
        } finally {
            runCatching { activeStepResult?.close() }
            for (t in emptyPastTensors) runCatching { t.close() }
            runCatching { crossBiasTensor?.close() }
            runCatching { encResult?.close() }
            runCatching { featTensor.close() }
            runCatching { lenTensor.close() }
        }
    }

    private fun decodeThreeStageChunk(
        mel: CohereMelFeatures,
        promptIds: LongArray,
        eosId: Int
    ): List<Int> {
        val ciSession = cacheInitSession
            ?: throw IllegalStateException("cacheInitSession is required for 3-stage Cohere decoding.")
        val featTensor = OnnxTensor.createTensor(
            ortEnv,
            FloatBuffer.wrap(mel.features),
            longArrayOf(1L, mel.totalFrames.toLong(), CohereTranscribeFeatureExtractor.NUM_MEL_BINS.toLong())
        )
        val maskBuf = ByteBuffer.allocateDirect(mel.totalFrames).order(ByteOrder.nativeOrder())
        for (b in mel.attentionMask) {
            maskBuf.put(if (b) 1.toByte() else 0.toByte())
        }
        maskBuf.rewind()
        val encMaskTensor = OnnxTensor.createTensor(
            ortEnv,
            maskBuf,
            longArrayOf(1L, mel.totalFrames.toLong()),
            OnnxJavaType.BOOL
        )

        var encResult: OrtSession.Result? = null
        var ciResult: OrtSession.Result? = null
        var outMaskTensor: OnnxTensor? = null
        var activeStepResult: OrtSession.Result? = null
        val emptySelfCaches = ArrayList<OnnxTensor>()

        try {
            encResult = encSession.run(
                mapOf(
                    "input_features" to featTensor,
                    "input.attention_mask" to encMaskTensor
                )
            )
            val encHidden = encResult["last_hidden_state"].orElse(null) as? OnnxTensor
                ?: throw IllegalStateException("Missing last_hidden_state from Cohere encoder")
            val rawOutMask = encResult["output.attention_mask"].orElse(null) as? OnnxTensor
                ?: throw IllegalStateException("Missing output.attention_mask from Cohere encoder")

            // Copy INT32 output.attention_mask so we can release encResult (and large encoder hidden state)
            // immediately after cache_init finishes.
            val maskShape = rawOutMask.info.shape
            val maskCount = maskShape.fold(1L) { a, b -> a * b }.toInt()
            val maskInts = IntArray(maskCount)
            rawOutMask.intBuffer.get(maskInts)
            outMaskTensor = OnnxTensor.createTensor(ortEnv, IntBuffer.wrap(maskInts), maskShape)

            ciResult = ciSession.run(
                mapOf(
                    "encoder_outputs.last_hidden_state" to encHidden,
                    "encoder_outputs.attention_mask" to outMaskTensor
                )
            )
            encResult.close()
            encResult = null

            val crossByCanonical = HashMap<String, OnnxTensor>(8)
            for (entry in ciResult) {
                val t = entry.value as? OnnxTensor ?: continue
                crossByCanonical[canonicalCacheName(entry.key)] = t
            }

            val decCrossInputs = ArrayList<Pair<String, OnnxTensor>>(8)
            val decSelfInputs = ArrayList<Pair<String, String>>(8)
            val initialSelf = HashMap<String, OnnxTensor>(8)

            for (name in decSession.inputNames) {
                when {
                    name.startsWith("input.cache.cross_attention_cache.") -> {
                        val t = crossByCanonical[canonicalCacheName(name)]
                            ?: throw IllegalStateException("Missing cross cache for $name")
                        decCrossInputs.add(name to t)
                    }
                    name.startsWith("input.cache.self_attention_cache.") -> {
                        val canon = canonicalCacheName(name)
                        decSelfInputs.add(name to canon)
                        val tInfo = decSession.inputInfo[name]?.info as? TensorInfo
                            ?: throw IllegalStateException("Missing TensorInfo for $name")
                        val heads = tInfo.shape[1].coerceAtLeast(1L)
                        val headDim = tInfo.shape[3].coerceAtLeast(1L)
                        val emptyTensor = OnnxTensor.createTensor(
                            ortEnv,
                            FloatBuffer.allocate(0),
                            longArrayOf(1L, heads, 0L, headDim)
                        )
                        emptySelfCaches.add(emptyTensor)
                        initialSelf[canon] = emptyTensor
                    }
                }
            }

            val generated = ArrayList<Int>(64)
            var nextToken = -1
            val totalLimit = promptIds.size + MAX_GENERATION_TOKENS

            for (step in 0 until totalLimit) {
                val tok = if (step < promptIds.size) promptIds[step] else nextToken.toLong()
                val decIdTensor = OnnxTensor.createTensor(
                    ortEnv,
                    LongBuffer.wrap(longArrayOf(tok)),
                    longArrayOf(1L, 1L)
                )

                val feed = HashMap<String, OnnxTensor>(2 + decCrossInputs.size + decSelfInputs.size)
                feed["decoder_input_ids"] = decIdTensor
                feed["encoder_outputs.attention_mask"] = outMaskTensor
                for ((name, t) in decCrossInputs) {
                    feed[name] = t
                }
                if (activeStepResult == null) {
                    for ((inputName, canon) in decSelfInputs) {
                        feed[inputName] = initialSelf.getValue(canon)
                    }
                } else {
                    val outMap = HashMap<String, OnnxTensor>(8)
                    for (entry in activeStepResult) {
                        if (entry.key.startsWith("output.cache.self_attention_cache.")) {
                            val t = entry.value as? OnnxTensor ?: continue
                            outMap[canonicalCacheName(entry.key)] = t
                        }
                    }
                    for ((inputName, canon) in decSelfInputs) {
                        feed[inputName] = outMap.getValue(canon)
                    }
                }

                val nextResult: OrtSession.Result
                try {
                    nextResult = decSession.run(feed)
                } finally {
                    decIdTensor.close()
                }

                activeStepResult?.close()
                activeStepResult = nextResult

                val logitsTensor = nextResult["logits"].orElse(null) as? OnnxTensor
                    ?: throw IllegalStateException("Missing logits from 3-stage Cohere decoder")
                nextToken = argmaxLastPositionLogits(logitsTensor)

                if (step >= promptIds.size - 1) {
                    if (nextToken == eosId) break
                    generated.add(nextToken)
                    if (hasRepetitionLoop(generated)) break
                }
            }
            return generated
        } finally {
            runCatching { activeStepResult?.close() }
            for (t in emptySelfCaches) runCatching { t.close() }
            runCatching { ciResult?.close() }
            runCatching { outMaskTensor?.close() }
            runCatching { encResult?.close() }
            runCatching { featTensor.close() }
            runCatching { encMaskTensor.close() }
        }
    }

    private fun argmaxLastPositionLogits(logitsTensor: OnnxTensor): Int {
        val shape = logitsTensor.info.shape
        val vocabSize = shape.last().toInt()
        val seqLen = if (shape.size >= 3) shape[1].toInt() else 1
        val offset = max(0, seqLen - 1) * vocabSize
        val fb = logitsTensor.floatBuffer
        val totalFloats = fb.remaining()
        val raw = FloatArray(min(vocabSize, max(0, totalFloats - offset)))
        if (offset > 0) {
            val skip = FloatArray(offset)
            fb.get(skip)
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
        runCatching { encSession.close() }
        runCatching { cacheInitSession?.close() }
        runCatching { decSession.close() }
        runCatching { encOptions.close() }
        runCatching { auxOptions?.close() }
        runCatching { decOptions.close() }
    }
}
