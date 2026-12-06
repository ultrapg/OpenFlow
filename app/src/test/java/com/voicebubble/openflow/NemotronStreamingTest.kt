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

package com.voicebubble.openflow

import com.voicebubble.openflow.core.speech.NemotronFbankExtractor
import com.voicebubble.openflow.core.speech.NemotronStreamingRecognizer
import com.voicebubble.openflow.settings.DesertAntModel
import com.voicebubble.openflow.settings.DesertAntModelStorage
import com.voicebubble.openflow.settings.LlmProviderMode
import com.voicebubble.openflow.settings.ModelDownloadManager
import com.voicebubble.openflow.settings.ModelSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.ln
import kotlin.math.sin

class NemotronStreamingTest {

    @Test
    fun `NemotronFbankExtractor Slaney Mel conversion and LOG_ZERO_GUARD match NeMo spec`() {
        assertEquals(15.0, NemotronFbankExtractor.hzToMel(1_000.0), 1e-9)
        assertEquals(0.0, NemotronFbankExtractor.hzToMel(0.0), 1e-9)

        val testFreqs = doubleArrayOf(0.0, 125.0, 500.0, 999.0, 1_000.0, 2_500.0, 4_000.0, 8_000.0)
        for (hz in testFreqs) {
            val mel = NemotronFbankExtractor.hzToMel(hz)
            val roundTrip = NemotronFbankExtractor.melToHz(mel)
            assertEquals("Mel roundtrip failed at $hz Hz", hz, roundTrip, 1e-6)
        }

        // NeMo guard is FLT_EPSILON / 2 = 2^-24 (~5.96e-8), never Float.MIN_VALUE (1.4e-45)
        assertEquals(Math.ulp(1.0f) * 0.5f, NemotronFbankExtractor.LOG_ZERO_GUARD, 1e-12f)
        assertTrue(NemotronFbankExtractor.LOG_ZERO_GUARD > 5e-8f)
    }

    @Test
    fun `NemotronFbankExtractor frame counts and streaming vs batch extraction match identically`() {
        assertEquals(0L, NemotronFbankExtractor.numFrames(0L, flush = false))
        assertEquals(0L, NemotronFbankExtractor.numFrames(279L, flush = false))
        assertEquals(1L, NemotronFbankExtractor.numFrames(280L, flush = false))
        assertEquals(2L, NemotronFbankExtractor.numFrames(440L, flush = false))
        assertEquals(99L, NemotronFbankExtractor.numFrames(16_000L, flush = false))
        assertEquals(100L, NemotronFbankExtractor.numFrames(16_000L, flush = true))

        // Silence produces finite ln(LOG_ZERO_GUARD) log-mel bins with zero NaNs
        val silence = NemotronFbankExtractor()
        silence.acceptWaveform(FloatArray(16_000))
        silence.inputFinished()
        assertEquals(100, silence.numFramesReady)
        val silenceOut = FloatArray(128 * 65)
        silence.copyWindowTransposed(65, silenceOut)
        val expectedFloor = ln(NemotronFbankExtractor.LOG_ZERO_GUARD)
        for (v in silenceOut) {
            assertFalse(v.isNaN() || v.isInfinite())
            assertEquals(expectedFloor, v, 1e-5f)
        }

        // Multi-tone 2.0 s audio waveform: verify online 40 ms streaming + compaction == single-shot batch
        val nSamples = 32_000
        val waveform = FloatArray(nSamples) { idx ->
            val t = idx.toDouble() / 16_000.0
            (0.35 * sin(2.0 * PI * 440.0 * t) + 0.25 * sin(2.0 * PI * 1850.0 * t)).toFloat()
        }

        val batch = NemotronFbankExtractor()
        batch.acceptWaveform(waveform)
        batch.inputFinished()

        val streaming = NemotronFbankExtractor()
        var pos = 0
        while (pos < nSamples) {
            val step = minOf(640, nSamples - pos)
            streaming.acceptWaveform(waveform, pos, step)
            pos += step
        }
        streaming.inputFinished()

        assertEquals(batch.numFramesReady, streaming.numFramesReady)
        val batchWindow = FloatArray(128 * 65)
        val streamWindow = FloatArray(128 * 65)
        while (batch.numFramesReady >= 65) {
            batch.copyWindowTransposed(65, batchWindow)
            streaming.copyWindowTransposed(65, streamWindow)
            for (i in batchWindow.indices) {
                assertEquals("Mismatch at flat idx $i", batchWindow[i], streamWindow[i], 1e-4f)
            }
            batch.popFrames(56)
            streaming.popFrames(56)
        }
    }

    @Test
    fun `NemotronFbankExtractor window pop preserves 9-frame lookahead overlap`() {
        val waveform = FloatArray(20_800) { idx ->
            (0.4 * sin(2.0 * PI * (300.0 + idx * 0.02) * (idx / 16_000.0))).toFloat()
        }
        val full = NemotronFbankExtractor().apply {
            acceptWaveform(waveform)
            inputFinished()
        }
        val firstWindow = FloatArray(128 * 65)
        val secondWindow = FloatArray(128 * 65)
        full.copyWindowTransposed(65, firstWindow)
        full.popFrames(56)
        full.copyWindowTransposed(65, secondWindow)

        // Frames [56..64] of firstWindow must equal frames [0..8] of secondWindow across all 128 bins
        for (overlapT in 0 until 9) {
            for (mel in 0 until 128) {
                val expected = firstWindow[mel * 65 + (56 + overlapT)]
                val actual = secondWindow[mel * 65 + overlapT]
                assertEquals("Overlap mismatch mel=$mel t=$overlapT", expected, actual, 1e-6f)
            }
        }
    }

    @Test
    fun `NemotronStreamingRecognizer token parsing, language tag filtering, prompt resolution, and CJK spacing work`() {
        val rawLines = sequenceOf(
            "<unk> 0",
            "<en> 1",
            "<ja-JP> 2",
            "\u2581Hello 3",
            ", 4",
            "\u2581world 5",
            "! 6",
            "\u2581こん 7",
            "\u2581にち 8",
            "\u2581は 9",
            "<blk> 10"
        )
        val tokens = NemotronStreamingRecognizer.parseTokens(rawLines)
        assertEquals(11, tokens.size)
        assertEquals("<blk>", tokens[10])

        assertTrue(NemotronStreamingRecognizer.isLanguageTagToken("<unk>"))
        assertTrue(NemotronStreamingRecognizer.isLanguageTagToken("<en>"))
        assertTrue(NemotronStreamingRecognizer.isLanguageTagToken("<ja-JP>"))
        assertTrue(NemotronStreamingRecognizer.isLanguageTagToken("<blk>"))
        assertFalse(NemotronStreamingRecognizer.isLanguageTagToken("\u2581Hello"))
        assertFalse(NemotronStreamingRecognizer.isLanguageTagToken(","))

        // Preserves native punctuation & casing verbatim while stripping <blk>, <unk>, and language tags
        val latin = NemotronStreamingRecognizer.assembleTranscriptText(
            tokenIds = listOf(1, 0, 10, 3, 4, 10, 5, 6),
            tokens = tokens,
            blankId = 10
        )
        assertEquals("Hello, world!", latin)

        // Strips inter-character SentencePiece spaces between CJK tokens
        val japanese = NemotronStreamingRecognizer.assembleTranscriptText(
            tokenIds = listOf(2, 7, 10, 8, 9),
            tokens = tokens,
            blankId = 10
        )
        assertEquals("こんにちは", japanese)

        val promptDict = NemotronStreamingRecognizer.parsePromptDictionary(
            """{"en":0,"es":3,"fr":8,"de":9,"ja-JP":10,"zh-CN":11,"auto":101}"""
        )
        assertEquals(101, NemotronStreamingRecognizer.resolvePromptId("de", autoLanguage = true, promptDict, 101))
        assertEquals(9, NemotronStreamingRecognizer.resolvePromptId("de", autoLanguage = false, promptDict, 101))
        assertEquals(0, NemotronStreamingRecognizer.resolvePromptId("EN", autoLanguage = false, promptDict, 101))
        assertEquals(10, NemotronStreamingRecognizer.resolvePromptId("ja", autoLanguage = false, promptDict, 101))
        assertEquals(11, NemotronStreamingRecognizer.resolvePromptId("zh_CN", autoLanguage = false, promptDict, 101))
        assertEquals(101, NemotronStreamingRecognizer.resolvePromptId("xx", autoLanguage = false, promptDict, 101))
    }

    @Test
    fun `ModelSettings and ModelDownloadManager enforce CPU-only and text formatting off for Nemotron Live Mode`() {
        val model = DesertAntModel.NEMOTRON_3_5_INT8
        assertTrue(model.isExperimental)
        assertFalse(model.isLlmModel)
        assertEquals(682_215_356L, model.expectedBytes)
        assertEquals(model.expectedBytes, ModelDownloadManager.modelTotalBytes(model))
        assertEquals("v1.0.0", DesertAntModelStorage.modelRevision(model))

        val spec = ModelDownloadManager.MODEL_SPECS[model]!!
        assertEquals("v1.0.0", spec.first)
        assertEquals(4, spec.second.size)
        for (artifact in spec.second) {
            assertEquals(64, artifact.sha256.length)
            assertTrue(artifact.downloadUrl!!.startsWith("https://huggingface.co/"))
        }

        // Disabled by default (including live transcript preview in bubble)
        val defaults = ModelSettings()
        assertFalse(defaults.nemotronLiveModeEnabled)
        assertTrue(defaults.nemotronAutoLanguage)
        assertFalse(defaults.nemotronLivePreviewInBubble)
        assertFalse(defaults.isModelEnabled(model))
        assertTrue(defaults.canDeleteModel(model))

        // Enabled enforces formatting off, keeps bubble preview off by default, and replaces Voz/Ear/Punct/LLM
        val nemotronOn = defaults.copy(
            nemotronLiveModeEnabled = true,
            earEnabled = true,
            punctEnabled = true,
            gemmaEnabled = true,
            formattingEngineEnabled = true,
            llmProvider = LlmProviderMode.LOCAL
        )
        assertFalse(nemotronOn.nemotronLivePreviewInBubble)
        assertEquals(listOf(model), nemotronOn.enabledModels())
        assertEquals(listOf(model), nemotronOn.plannedLocalModels())
        assertEquals(850, nemotronOn.estimatedPeakRamMb)
        assertEquals(850, nemotronOn.plannedPeakRamMb())
        assertEquals(model.sizeMb, nemotronOn.activeDiskFootprintMb)
        assertFalse(nemotronOn.isPunctEffectivelyActive)
        assertEquals("Off (Nemotron Live)", nemotronOn.aiSectionSummaryLabel)

        val nemotronWithBubblePreview = nemotronOn.copy(nemotronLivePreviewInBubble = true)
        assertTrue(nemotronWithBubblePreview.nemotronLivePreviewInBubble)
        assertEquals("Off (Nemotron Live)", nemotronWithBubblePreview.aiSectionSummaryLabel)
        assertFalse(nemotronWithBubblePreview.isPunctEffectivelyActive)

        assertTrue(nemotronOn.isModelEnabled(model))
        assertFalse(nemotronOn.canDeleteModel(model))
        assertFalse(nemotronOn.isModelEnabled(DesertAntModel.VOZ))
        assertFalse(nemotronOn.isModelLocallyRequired(DesertAntModel.VOZ))
        assertTrue(nemotronOn.canDeleteModel(DesertAntModel.VOZ))
        assertTrue(nemotronOn.canDeleteModel(DesertAntModel.EAR))
        assertTrue(nemotronOn.canDeleteModel(DesertAntModel.PUNCT))
        assertTrue(nemotronOn.canDeleteModel(DesertAntModel.GEMMA_4_E2B))
    }
}
