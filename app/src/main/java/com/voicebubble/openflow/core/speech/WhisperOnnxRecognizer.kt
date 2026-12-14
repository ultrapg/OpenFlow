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
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.os.SystemClock
import android.util.Log
import com.voicebubble.openflow.core.debug.DebugLogManager
import com.voicebubble.openflow.settings.HardwareAccelerator
import com.voicebubble.openflow.settings.WhisperModelFamily
import com.voicebubble.openflow.settings.WhisperVariant
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Unified ONNX Runtime inference engine for `onnx-community/whisper-{large-v3-turbo,large-v3,medium,small}-ONNX`
 * across `Q4` (`MatMulNBits<float>`) and `INT8` (`DynamicQuantizeLinear`) quantizations with:
 * - Multi-thread XNNPACK ARM64 SIMD + CPU execution (numerical exactness on dynamic-shape ops)
 * - KV-cached `decoder_model_merged` generation (both self-attention and cached cross-attention KV reuse)
 * - Automatic 99-language detection + `<|nospeech|>` gating at step 0, or explicit ISO language pinning
 * - 30s chunking, `suppress_tokens`/`begin_suppress_tokens`, and n-gram repetition-loop suppression
 */
class WhisperOnnxRecognizer(
    modelDir: File,
    private val family: WhisperModelFamily,
    private val variant: WhisperVariant,
    accelerator: HardwareAccelerator,
    lowMemoryPressure: Boolean
) : AutoCloseable {

    companion object {
        private const val TAG = "WhisperOnnxRecognizer"
        private const val CHUNK_SAMPLES_30S = AudioMelFrontend.WHISPER_CHUNK_SAMPLES // 480,000
        private const val MIN_AUDIO_SAMPLES = 320
        private const val SILENT_PEAK_THRESHOLD = 0.002f
        private const val MAX_DECODE_TOKENS = 224

        internal fun chunkPeakAbs(samples: FloatArray): Float {
            var maxAbs = 0f
            for (i in samples.indices step 4) {
                val a = abs(samples[i])
                if (a > maxAbs) maxAbs = a
            }
            return maxAbs
        }

        internal fun hasRepetitionLoop(tokens: List<Int>): Boolean {
            val n = tokens.size
            if (n < 12) return false
            // Detect 3-gram or 4-gram repeating >= 4 times at tail
            for (ngram in 3..5) {
                if (n < ngram * 4) continue
                var repeated = true
                for (rep in 1 until 4) {
                    val baseA = n - ngram
                    val baseB = n - ngram * (rep + 1)
                    for (k in 0 until ngram) {
                        if (tokens[baseA + k] != tokens[baseB + k]) {
                            repeated = false
                            break
                        }
                    }
                    if (!repeated) break
                }
                if (repeated) return true
            }
            // Detect single-token stutter >= 8 times
            val last = tokens[n - 1]
            var tailCount = 0
            for (i in n - 1 downTo max(0, n - 8)) {
                if (tokens[i] == last) tailCount++ else break
            }
            return tailCount >= 8
        }
    }

    private val ortEnv: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val encManaged: NpuHardwareManager.ManagedOnnxSession
    private val decManaged: NpuHardwareManager.ManagedOnnxSession
    private val encSession: OrtSession get() = encManaged.session
    private val decSession: OrtSession get() = decManaged.session
    private val tokenizer: WhisperTokenizer

    private val encInputName: String
    private val encOutputName: String
    private val decIdsName: String
    private val decEncHiddenName: String
    private val hasUseCacheBranch: Boolean
    private val useCacheRank0: Boolean
    private val pastNames: List<String>

    @Volatile
    private var closed = false

    val activeBackendSummary: String

    init {
        val startMs = SystemClock.elapsedRealtime()
        val suffix = when (variant) {
            WhisperVariant.ONNX_Q4 -> "q4"
            WhisperVariant.ONNX_INT8 -> "int8"
            WhisperVariant.LITERT_I4, WhisperVariant.LITERT_I8 -> "q4"
        }
        val encFile = File(modelDir, "encoder_model_$suffix.onnx")
        val decFile = File(modelDir, "decoder_model_merged_$suffix.onnx")
        val tokFile = File(modelDir, "tokenizer.json")
        require(encFile.isFile && decFile.isFile && tokFile.isFile) {
            "Missing ${family.title} ($suffix) ONNX files in ${modelDir.absolutePath}"
        }

        tokenizer = WhisperTokenizer.fromFile(tokFile, family)

        // Q4 MatMulNBits and INT8 DynamicQuantizeLinear execute fastest and with exact FP32
        // numerics on XNNPACK ARM64 SIMD + CPU without NNAPI FP16 breakage.
        encManaged = NpuHardwareManager.createAcceleratedOnnxSession(
            env = ortEnv,
            modelPath = encFile.absolutePath,
            requested = accelerator,
            lowMemoryPressure = lowMemoryPressure,
            allowNnapi = false,
            disablePrepacking = lowMemoryPressure
        )

        decManaged = try {
            NpuHardwareManager.createAcceleratedOnnxSession(
                env = ortEnv,
                modelPath = decFile.absolutePath,
                requested = accelerator,
                lowMemoryPressure = lowMemoryPressure,
                allowNnapi = false,
                disablePrepacking = lowMemoryPressure
            )
        } catch (t: Throwable) {
            encManaged.close()
            throw t
        }

        encInputName = encSession.inputNames.firstOrNull { it.contains("feature") } ?: encSession.inputNames.first()
        encOutputName = encSession.outputNames.firstOrNull { it.contains("hidden") } ?: encSession.outputNames.first()

        val decInputs = decSession.inputNames
        decIdsName = decInputs.firstOrNull { it.contains("input_ids") } ?: "input_ids"
        decEncHiddenName = decInputs.firstOrNull { it.contains("encoder_hidden") } ?: "encoder_hidden_states"
        hasUseCacheBranch = decInputs.contains("use_cache_branch")
        useCacheRank0 = if (hasUseCacheBranch) {
            val shapeLen = (decSession.inputInfo["use_cache_branch"]?.info as? TensorInfo)?.shape?.size ?: 1
            shapeLen == 0
        } else {
            false
        }
        pastNames = decInputs.filter { it.startsWith("past_key_values.") }.sorted()

        activeBackendSummary = "${encManaged.providerSummary.substringBefore(" -> ")} Enc / ${decManaged.providerSummary.substringBefore(" -> ")} Dec"
        val elapsed = SystemClock.elapsedRealtime() - startMs
        DebugLogManager.logInfo(
            TAG,
            "Loaded ${family.title} (${variant.shortLabel}) in ${elapsed}ms • $activeBackendSummary",
            includeMemory = true
        )
    }

    private fun createUseCacheTensor(value: Boolean): OnnxTensor {
        if (!useCacheRank0) {
            return OnnxTensor.createTensor(ortEnv, booleanArrayOf(value))
        }
        val buf = ByteBuffer.allocateDirect(1).order(ByteOrder.nativeOrder())
        buf.put(if (value) 1.toByte() else 0.toByte())
        buf.rewind()
        return OnnxTensor.createTensor(ortEnv, buf, longArrayOf(), OnnxJavaType.BOOL)
    }

    @Synchronized
    fun transcribe(
        samples: FloatArray,
        autoLanguage: Boolean,
        preferredLanguage: String
    ): ai.desertant.voz.Transcription {
        check(!closed) { "WhisperOnnxRecognizer has been closed" }
        val durationSec = samples.size.toDouble() / AudioMelFrontend.SAMPLE_RATE.toDouble()
        if (samples.size < MIN_AUDIO_SAMPLES) {
            return ai.desertant.voz.Transcription(text = "", words = emptyList(), duration = durationSec)
        }

        val chunkTexts = ArrayList<String>(4)
        var offset = 0
        while (offset < samples.size) {
            val remaining = samples.size - offset
            if (remaining < MIN_AUDIO_SAMPLES) break
            val chunkLen = min(CHUNK_SAMPLES_30S, remaining)
            val chunk = samples.copyOfRange(offset, offset + chunkLen)
            val peakAbs = chunkPeakAbs(chunk)
            if (peakAbs >= SILENT_PEAK_THRESHOLD) {
                val text = transcribeSingle30sChunk(
                    samples = chunk,
                    peakAbs = peakAbs,
                    autoLanguage = autoLanguage,
                    preferredLanguage = preferredLanguage
                )
                if (text.isNotBlank()) chunkTexts.add(text)
            }
            offset += chunkLen
        }

        val joined = chunkTexts.joinToString(" ").trim()
        if (joined.isEmpty()) {
            return ai.desertant.voz.Transcription(text = "", words = emptyList(), duration = durationSec)
        }
        val words = joined.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val wordDur = (durationSec / words.size.coerceAtLeast(1)).coerceAtLeast(0.05)
        val timedWords = words.mapIndexed { idx, w ->
            val st = (idx * wordDur).coerceAtMost(durationSec)
            val en = ((idx + 1) * wordDur).coerceAtLeast(st + 0.04).coerceAtMost(max(durationSec, st + 0.04))
            ai.desertant.voz.Word(w, st, en)
        }
        return ai.desertant.voz.Transcription(text = joined, words = timedWords, duration = durationSec)
    }

    private fun transcribeSingle30sChunk(
        samples: FloatArray,
        peakAbs: Float,
        autoLanguage: Boolean,
        preferredLanguage: String
    ): String {
        val mel = AudioMelFrontend.computeWhisperLogMel(samples, family.melBins)
        val featTensor = OnnxTensor.createTensor(
            ortEnv,
            FloatBuffer.wrap(mel),
            longArrayOf(1L, family.melBins.toLong(), AudioMelFrontend.WHISPER_N_FRAMES.toLong())
        )
        var encResult: OrtSession.Result? = null
        var firstPassResult: OrtSession.Result? = null
        var activeDecResult: OrtSession.Result? = null
        val emptyPastTensors = ArrayList<OnnxTensor>(pastNames.size)

        try {
            encResult = encSession.run(mapOf(encInputName to featTensor))
            val encHidden = (encResult[encOutputName].orElse(null) as? OnnxTensor)
                ?: throw IllegalStateException("Missing encoder output tensor '$encOutputName'")

            val initialPast = HashMap<String, OnnxTensor>(pastNames.size)
            for (pName in pastNames) {
                val tInfo = decSession.inputInfo[pName]?.info as? TensorInfo
                val heads = tInfo?.shape?.getOrNull(1)?.takeIf { it > 0L } ?: family.decoderHeads.toLong()
                val headDim = tInfo?.shape?.getOrNull(3)?.takeIf { it > 0L } ?: (family.dModel / family.decoderHeads).toLong()
                val empty = OnnxTensor.createTensor(
                    ortEnv,
                    FloatBuffer.allocate(0),
                    longArrayOf(1L, heads, 0L, headDim)
                )
                emptyPastTensors.add(empty)
                initialPast[pName] = empty
            }

            // Determine language token ID (auto-detect at step 0 using [sot] or explicit preference)
            val (resolvedLangId, noSpeechProb) = if (autoLanguage) {
                detectLanguageAndNoSpeechProb(encHidden, initialPast)
            } else {
                (tokenizer.languageTokenId(preferredLanguage) ?: tokenizer.languageTokenId("en") ?: 50_259) to 0f
            }
            if (noSpeechProb >= 0.85f && peakAbs < 0.02f) {
                return ""
            }

            val promptIds = longArrayOf(
                tokenizer.sotId.toLong(),
                resolvedLangId.toLong(),
                tokenizer.transcribeId.toLong(),
                tokenizer.noTimestampsId.toLong()
            )

            // Prompt pass with use_cache_branch = false -> produces encoder & decoder KV caches
            val promptIdsTensor = OnnxTensor.createTensor(
                ortEnv,
                LongBuffer.wrap(promptIds),
                longArrayOf(1L, promptIds.size.toLong())
            )
            val falseBranchTensor = if (hasUseCacheBranch) createUseCacheTensor(false) else null
            val trueBranchTensor = if (hasUseCacheBranch) createUseCacheTensor(true) else null

            try {
                val promptFeed = HashMap<String, OnnxTensor>(3 + pastNames.size)
                promptFeed[decIdsName] = promptIdsTensor
                promptFeed[decEncHiddenName] = encHidden
                if (falseBranchTensor != null) promptFeed["use_cache_branch"] = falseBranchTensor
                promptFeed.putAll(initialPast)
                firstPassResult = decSession.run(promptFeed)
            } finally {
                promptIdsTensor.close()
                falseBranchTensor?.close()
            }

            val generated = ArrayList<Int>(64)
            var nextToken = pickNextValidToken(
                logitsTensor = firstPassResult["logits"].orElse(null) as? OnnxTensor
                    ?: throw IllegalStateException("Missing logits from Whisper prompt pass"),
                isFirstToken = true,
                suppressEotOnFirstToken = peakAbs >= 0.008f && noSpeechProb < 0.70f
            )
            if (nextToken == tokenizer.eotId) {
                trueBranchTensor?.close()
                return ""
            }
            generated.add(nextToken)

            // Retain encoder cross-attention KV tensors from firstPassResult across all decode steps
            val encoderPresentMap = HashMap<String, OnnxTensor>(family.decoderLayers * 2)
            for (entry in firstPassResult) {
                if (entry.key.startsWith("present.") && entry.key.contains(".encoder.")) {
                    val t = entry.value as? OnnxTensor ?: continue
                    encoderPresentMap[entry.key.replaceFirst("present.", "past_key_values.")] = t
                }
            }

            try {
                for (step in 1 until MAX_DECODE_TOKENS) {
                    val decIdTensor = OnnxTensor.createTensor(
                        ortEnv,
                        LongBuffer.wrap(longArrayOf(nextToken.toLong())),
                        longArrayOf(1L, 1L)
                    )
                    val feed = HashMap<String, OnnxTensor>(3 + pastNames.size)
                    feed[decIdsName] = decIdTensor
                    feed[decEncHiddenName] = encHidden
                    if (trueBranchTensor != null) feed["use_cache_branch"] = trueBranchTensor

                    val sourceResult = activeDecResult ?: firstPassResult
                    for (entry in sourceResult) {
                        if (entry.key.startsWith("present.") && entry.key.contains(".decoder.")) {
                            val t = entry.value as? OnnxTensor ?: continue
                            feed[entry.key.replaceFirst("present.", "past_key_values.")] = t
                        }
                    }
                    // Provide encoder cross-attention KV (prefer cached firstPassResult to avoid empty aliases)
                    for ((k, v) in encoderPresentMap) {
                        feed[k] = v
                    }

                    val nextRes: OrtSession.Result
                    try {
                        nextRes = decSession.run(feed)
                    } finally {
                        decIdTensor.close()
                    }

                    activeDecResult?.close()
                    activeDecResult = nextRes

                    val logitsTensor = nextRes["logits"].orElse(null) as? OnnxTensor
                        ?: throw IllegalStateException("Missing logits from Whisper decoder step $step")
                    nextToken = pickNextValidToken(
                        logitsTensor = logitsTensor,
                        isFirstToken = false,
                        suppressEotOnFirstToken = false
                    )
                    if (nextToken == tokenizer.eotId) break
                    generated.add(nextToken)
                    if (hasRepetitionLoop(generated)) break
                }
            } finally {
                trueBranchTensor?.close()
            }

            return tokenizer.decode(generated)
        } finally {
            runCatching { activeDecResult?.close() }
            runCatching { firstPassResult?.close() }
            for (t in emptyPastTensors) runCatching { t.close() }
            runCatching { encResult?.close() }
            runCatching { featTensor.close() }
        }
    }

    private fun detectLanguageAndNoSpeechProb(
        encHidden: OnnxTensor,
        initialPast: Map<String, OnnxTensor>
    ): Pair<Int, Float> {
        val sotTensor = OnnxTensor.createTensor(
            ortEnv,
            LongBuffer.wrap(longArrayOf(tokenizer.sotId.toLong())),
            longArrayOf(1L, 1L)
        )
        val falseBranch = if (hasUseCacheBranch) createUseCacheTensor(false) else null
        var res: OrtSession.Result? = null
        try {
            val feed = HashMap<String, OnnxTensor>(3 + initialPast.size)
            feed[decIdsName] = sotTensor
            feed[decEncHiddenName] = encHidden
            if (falseBranch != null) feed["use_cache_branch"] = falseBranch
            feed.putAll(initialPast)
            res = decSession.run(feed)
            val logitsTensor = res["logits"].orElse(null) as? OnnxTensor
                ?: return (tokenizer.languageTokenId("en") ?: 50_259) to 0f
            val lastRow = extractLastPositionLogits(logitsTensor)
            val noSpeechProb = tokenizer.computeNoSpeechProbability(lastRow, rowOffset = 0, rowLen = lastRow.size)
            var bestLangId = tokenizer.languageTokenId("en") ?: 50_259
            var bestLogit = Float.NEGATIVE_INFINITY
            for (langId in tokenizer.tokenIdToLanguage.keys) {
                if (langId in lastRow.indices) {
                    val v = lastRow[langId]
                    if (v.isFinite() && v > bestLogit) {
                        bestLogit = v
                        bestLangId = langId
                    }
                }
            }
            return bestLangId to noSpeechProb
        } finally {
            runCatching { res?.close() }
            runCatching { sotTensor.close() }
            runCatching { falseBranch?.close() }
        }
    }

    private fun extractLastPositionLogits(logitsTensor: OnnxTensor): FloatArray {
        val shape = logitsTensor.info.shape
        val seqLen = shape.getOrNull(1)?.toInt()?.coerceAtLeast(1) ?: 1
        val vocabSize = shape.last().toInt()
        val fb = logitsTensor.floatBuffer
        val lastOffset = (seqLen - 1) * vocabSize
        fb.position(lastOffset)
        val slice = FloatArray(vocabSize)
        fb.get(slice, 0, vocabSize)
        return slice
    }

    private fun pickNextValidToken(
        logitsTensor: OnnxTensor,
        isFirstToken: Boolean,
        suppressEotOnFirstToken: Boolean
    ): Int {
        val row = extractLastPositionLogits(logitsTensor)
        return tokenizer.pickNextToken(
            logits = row,
            rowOffset = 0,
            rowLen = row.size,
            isFirstToken = isFirstToken,
            suppressEotOnFirstToken = suppressEotOnFirstToken
        )
    }

    override fun close() {
        if (closed) return
        closed = true
        encManaged.close()
        decManaged.close()
        Log.d(TAG, "Closed ${family.title} (${variant.shortLabel}) ONNX recognizer")
    }
}
