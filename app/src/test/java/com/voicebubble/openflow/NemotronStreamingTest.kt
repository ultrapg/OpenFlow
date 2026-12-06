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
import com.voicebubble.openflow.settings.NemotronChunkSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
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
    fun `NemotronChunkSize catalog variants share decoder joiner tokens and scale tail flush window`() {
        assertEquals(5, NemotronChunkSize.entries.size)
        assertEquals(NemotronChunkSize.MS_560, NemotronChunkSize.fromId("unknown"))
        assertEquals(NemotronChunkSize.MS_80, NemotronChunkSize.fromId("80ms"))
        assertEquals(NemotronChunkSize.MS_160, NemotronChunkSize.fromId("160ms"))
        assertEquals(NemotronChunkSize.MS_320, NemotronChunkSize.fromId("320ms"))
        assertEquals(NemotronChunkSize.MS_560, NemotronChunkSize.fromId("560ms"))
        assertEquals(NemotronChunkSize.MS_1120, NemotronChunkSize.fromId("1120ms"))

        // 560ms preserves legacy `encoder.int8.onnx` filename so existing caches need zero re-download
        assertEquals("encoder.int8.onnx", NemotronChunkSize.MS_560.encoderFileName)
        assertEquals("encoder_80ms.int8.onnx", NemotronChunkSize.MS_80.encoderFileName)
        assertEquals("encoder_160ms.int8.onnx", NemotronChunkSize.MS_160.encoderFileName)
        assertEquals("encoder_320ms.int8.onnx", NemotronChunkSize.MS_320.encoderFileName)
        assertEquals("encoder_1120ms.int8.onnx", NemotronChunkSize.MS_1120.encoderFileName)

        val sharedNames = listOf("decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt")
        val baselineArtifacts = ModelDownloadManager.artifactsForNemotron(NemotronChunkSize.MS_560)
        assertEquals(682_215_356L, ModelDownloadManager.nemotronTotalBytes(NemotronChunkSize.MS_560))

        for (chunk in NemotronChunkSize.entries) {
            assertEquals(64, chunk.encoderSha256.length)
            assertTrue(chunk.encoderSizeBytes > 600_000_000L)
            assertTrue(chunk.encoderDownloadUrl.startsWith("https://huggingface.co/csukuangfj2/"))
            assertTrue(chunk.encoderDownloadUrl.contains("${chunk.ms}ms"))

            val artifacts = ModelDownloadManager.artifactsForNemotron(chunk)
            assertEquals(4, artifacts.size)
            assertEquals(chunk.encoderFileName, artifacts[0].relativePath)
            assertEquals(chunk.encoderSizeBytes, artifacts[0].sizeBytes)
            assertEquals(chunk.encoderSha256, artifacts[0].sha256)
            assertEquals(sharedNames, artifacts.drop(1).map { it.relativePath })
            assertEquals(baselineArtifacts.drop(1), artifacts.drop(1))
        }

        // Dynamic tail flush guarantees even 1120ms (windowSize=121) has enough lookahead frames
        assertTrue(NemotronStreamingRecognizer.defaultTailSilenceSamples(65) >= 11_200)
        assertTrue(NemotronStreamingRecognizer.defaultTailSilenceSamples(121) >= (121 + 10) * 160)
    }

    @Test
    fun `DesertAntModelStorage isModelDirectoryComplete distinguishes Nemotron chunk encoders in shared directory`() {
        val tempRoot = Files.createTempDirectory("nemotron_chunk_dir_test").toFile()
        try {
            val artifacts560 = ModelDownloadManager.artifactsForNemotron(NemotronChunkSize.MS_560)
            val artifacts160 = ModelDownloadManager.artifactsForNemotron(NemotronChunkSize.MS_160)

            // Create sparse files with exact expected byte lengths for 560ms only
            for (artifact in artifacts560) {
                java.io.RandomAccessFile(File(tempRoot, artifact.relativePath), "rw").use { raf ->
                    raf.setLength(artifact.sizeBytes)
                }
            }
            DesertAntModelStorage.writeModelManifest(tempRoot, artifacts560)

            assertTrue(DesertAntModelStorage.isModelDirectoryComplete(tempRoot, artifacts560))
            assertFalse(DesertAntModelStorage.isModelDirectoryComplete(tempRoot, artifacts160))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `ModelSettings and ModelDownloadManager support configurable Nemotron chunks and AI formatting for both engines`() {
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

        // Disabled by default (including live transcript preview in bubble; chunk defaults to 560ms)
        val defaults = ModelSettings()
        assertFalse(defaults.nemotronLiveModeEnabled)
        assertEquals(NemotronChunkSize.MS_560, defaults.nemotronChunkSize)
        assertTrue(defaults.nemotronAutoLanguage)
        assertFalse(defaults.nemotronLivePreviewInBubble)
        assertFalse(defaults.isModelEnabled(model))
        assertTrue(defaults.canDeleteModel(model))

        // Nemotron with default Local AI (S1-mini) enables both Nemotron and S1-mini while keeping Voz/Ear/Punct disabled
        val nemotronWithDefaultLlm = defaults.copy(
            nemotronLiveModeEnabled = true,
            nemotronChunkSize = NemotronChunkSize.MS_160,
            earEnabled = true,
            punctEnabled = true,
            gemmaEnabled = true,
            formattingEngineEnabled = true,
            llmProvider = LlmProviderMode.LOCAL
        )
        val s1Mini = DesertAntModel.S1_MINI
        assertFalse(nemotronWithDefaultLlm.nemotronLivePreviewInBubble)
        assertEquals(listOf(model, s1Mini), nemotronWithDefaultLlm.enabledModels())
        assertEquals(listOf(model, s1Mini), nemotronWithDefaultLlm.plannedLocalModels())
        assertEquals(
            850 + defaults.selectedLlmModel.estimatedIncrementalRamMb,
            nemotronWithDefaultLlm.estimatedPeakRamMb
        )
        assertEquals(
            850 + defaults.selectedLlmModel.estimatedIncrementalRamMb,
            nemotronWithDefaultLlm.plannedPeakRamMb()
        )
        assertEquals(model.sizeMb + s1Mini.sizeMb, nemotronWithDefaultLlm.activeDiskFootprintMb)
        assertFalse(nemotronWithDefaultLlm.isPunctEffectivelyActive)
        assertEquals("Local · S1-mini", nemotronWithDefaultLlm.aiSectionSummaryLabel)

        assertTrue(nemotronWithDefaultLlm.isModelEnabled(model))
        assertTrue(nemotronWithDefaultLlm.isModelEnabled(s1Mini))
        assertFalse(nemotronWithDefaultLlm.canDeleteModel(model))
        assertFalse(nemotronWithDefaultLlm.canDeleteModel(s1Mini))
        assertTrue(nemotronWithDefaultLlm.canDeleteModel(DesertAntModel.GEMMA_4_E2B))
        assertFalse(nemotronWithDefaultLlm.isModelEnabled(DesertAntModel.VOZ))
        assertFalse(nemotronWithDefaultLlm.isModelLocallyRequired(DesertAntModel.VOZ))

        // Explicit Gemma 4 E2B under Nemotron
        val gemma = DesertAntModel.GEMMA_4_E2B
        val nemotronWithGemma = nemotronWithDefaultLlm.copy(
            selectedLlmModel = com.voicebubble.openflow.settings.LlmModelChoice.GEMMA_4_E2B
        )
        assertEquals(listOf(model, gemma), nemotronWithGemma.enabledModels())
        assertEquals("Local · Gemma 4 E2B", nemotronWithGemma.aiSectionSummaryLabel)
        assertTrue(nemotronWithGemma.canDeleteModel(s1Mini))
        assertTrue(nemotronWithDefaultLlm.canDeleteModel(DesertAntModel.VOZ))
        assertTrue(nemotronWithDefaultLlm.canDeleteModel(DesertAntModel.EAR))
        assertTrue(nemotronWithDefaultLlm.canDeleteModel(DesertAntModel.PUNCT))

        // Nemotron with Cloud OpenAI API uses only Nemotron locally and shows API summary
        val nemotronWithApi = nemotronWithDefaultLlm.copy(llmProvider = LlmProviderMode.OPENAI_API)
        assertEquals(listOf(model), nemotronWithApi.enabledModels())
        assertEquals(850, nemotronWithApi.estimatedPeakRamMb)
        assertEquals(model.sizeMb, nemotronWithApi.activeDiskFootprintMb)
        assertEquals("API · gpt-4o-mini", nemotronWithApi.aiSectionSummaryLabel)
        assertTrue(nemotronWithApi.canDeleteModel(s1Mini))
        assertTrue(nemotronWithApi.canDeleteModel(gemma))

        // Nemotron with Instant Formatting Engine only or all formatting off
        val nemotronInstantOnly = defaults.copy(
            nemotronLiveModeEnabled = true,
            formattingEngineEnabled = true,
            gemmaEnabled = false
        )
        assertEquals("Instant Engine", nemotronInstantOnly.aiSectionSummaryLabel)
        assertEquals(listOf(model), nemotronInstantOnly.enabledModels())

        val nemotronPlain = defaults.copy(
            nemotronLiveModeEnabled = true,
            formattingEngineEnabled = false,
            gemmaEnabled = false
        )
        assertEquals("Off", nemotronPlain.aiSectionSummaryLabel)
        assertEquals(listOf(model), nemotronPlain.enabledModels())
        assertTrue(nemotronPlain.canDeleteModel(s1Mini))
        assertTrue(nemotronPlain.canDeleteModel(gemma))
    }

    @Test
    fun `Nemotron individual chunk windows are independently deletable and clean up shared core when last window is removed`() {
        val model = DesertAntModel.NEMOTRON_3_5_INT8
        val settingsActive560 = ModelSettings(
            nemotronLiveModeEnabled = true,
            nemotronChunkSize = NemotronChunkSize.MS_560
        )
        assertFalse(settingsActive560.canDeleteNemotronChunk(NemotronChunkSize.MS_560))
        assertTrue(settingsActive560.canDeleteNemotronChunk(NemotronChunkSize.MS_80))
        assertTrue(settingsActive560.canDeleteNemotronChunk(NemotronChunkSize.MS_160))
        assertTrue(settingsActive560.canDeleteNemotronChunk(NemotronChunkSize.MS_320))
        assertTrue(settingsActive560.canDeleteNemotronChunk(NemotronChunkSize.MS_1120))

        val settingsInactive = settingsActive560.copy(nemotronLiveModeEnabled = false)
        for (chunk in NemotronChunkSize.entries) {
            assertTrue(settingsInactive.canDeleteNemotronChunk(chunk))
        }

        val tempRoot = Files.createTempDirectory("openflow_nemotron_chunk_delete_test").toFile()
        try {
            val modelRoot = File(tempRoot, model.id)
            val revisionDir = File(modelRoot, "v1.0.0")
            revisionDir.mkdirs()

            val decoderFile = File(revisionDir, "decoder.int8.onnx").apply { writeBytes(ByteArray(1_000)) }
            val joinerFile = File(revisionDir, "joiner.int8.onnx").apply { writeBytes(ByteArray(500)) }
            val tokensFile = File(revisionDir, "tokens.txt").apply { writeBytes(ByteArray(200)) }
            val enc560 = File(revisionDir, NemotronChunkSize.MS_560.encoderFileName).apply { writeBytes(ByteArray(4_000)) }
            val enc160 = File(revisionDir, NemotronChunkSize.MS_160.encoderFileName).apply {
                writeBytes(ByteArray(3_000))
                setReadOnly()
            }
            val enc80Part = File(revisionDir, "${NemotronChunkSize.MS_80.encoderFileName}.part").apply {
                writeBytes(ByteArray(750))
            }
            val verifiedFile = File(revisionDir, ".openflow_verified").apply {
                writeText(
                    buildString {
                        appendLine("${NemotronChunkSize.MS_560.encoderFileName}\t4000\t100\taaa")
                        appendLine("${NemotronChunkSize.MS_160.encoderFileName}\t3000\t100\tbbb")
                        appendLine("decoder.int8.onnx\t1000\t100\tccc")
                    }
                )
            }

            assertEquals(1_700L, DesertAntModelStorage.nemotronSharedCoreBytesInDir(revisionDir))
            assertEquals(4_000L, DesertAntModelStorage.nemotronChunkDiskBytesInDir(revisionDir, NemotronChunkSize.MS_560))
            assertEquals(3_000L, DesertAntModelStorage.nemotronChunkDiskBytesInDir(revisionDir, NemotronChunkSize.MS_160))
            assertEquals(750L, DesertAntModelStorage.nemotronChunkDiskBytesInDir(revisionDir, NemotronChunkSize.MS_80))
            assertEquals(
                setOf(NemotronChunkSize.MS_80, NemotronChunkSize.MS_160, NemotronChunkSize.MS_560),
                DesertAntModelStorage.cachedOrPartialNemotronChunksInDir(revisionDir)
            )

            // Deleting partial 80ms leaves 160ms, 560ms, and shared core untouched
            val v0 = DesertAntModelStorage.storageVersion.value
            val freedPartial = DesertAntModelStorage.deleteNemotronChunkInDir(
                modelRoot,
                revisionDir,
                NemotronChunkSize.MS_80
            )
            assertEquals(750L, freedPartial)
            assertTrue(DesertAntModelStorage.storageVersion.value > v0)
            assertFalse(enc80Part.exists())
            assertTrue(enc160.exists())
            assertTrue(enc560.exists())
            assertTrue(decoderFile.exists() && joinerFile.exists() && tokensFile.exists())

            // Deleting read-only 160ms deletes its encoder and strips only its stamp while keeping 560ms + core
            val v1 = DesertAntModelStorage.storageVersion.value
            val freed160 = DesertAntModelStorage.deleteNemotronChunkInDir(
                modelRoot,
                revisionDir,
                NemotronChunkSize.MS_160
            )
            assertEquals(3_000L, freed160)
            assertTrue(DesertAntModelStorage.storageVersion.value > v1)
            assertFalse(enc160.exists())
            assertTrue(enc560.exists())
            assertTrue(decoderFile.exists())
            val remainingStamps = verifiedFile.readLines()
            assertFalse(remainingStamps.any { it.startsWith("${NemotronChunkSize.MS_160.encoderFileName}\t") })
            assertTrue(remainingStamps.any { it.startsWith("${NemotronChunkSize.MS_560.encoderFileName}\t") })

            // Deleting the last remaining chunk window (560ms) cleans up the entire Nemotron root including shared core
            val stampSizeBeforeLastDelete = verifiedFile.length()
            assertTrue(stampSizeBeforeLastDelete > 0L)
            val v2 = DesertAntModelStorage.storageVersion.value
            val freedLast = DesertAntModelStorage.deleteNemotronChunkInDir(
                modelRoot,
                revisionDir,
                NemotronChunkSize.MS_560
            )
            assertEquals(4_000L + 1_700L + stampSizeBeforeLastDelete, freedLast)
            assertTrue(DesertAntModelStorage.storageVersion.value > v2)
            assertFalse("Entire model root must be deleted once last chunk window is removed", modelRoot.exists())
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
