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

import com.voicebubble.openflow.core.speech.CohereTranscribeFeatureExtractor
import com.voicebubble.openflow.core.speech.CohereTranscribeRecognizer
import com.voicebubble.openflow.core.speech.CohereTranscribeTokenizer
import com.voicebubble.openflow.settings.COHERE_SUPPORTED_LANGUAGES
import com.voicebubble.openflow.settings.CohereTranscribeVariant
import com.voicebubble.openflow.settings.CohereTranscriptMode
import com.voicebubble.openflow.settings.DesertAntModel
import com.voicebubble.openflow.settings.DesertAntModelStorage
import com.voicebubble.openflow.settings.ModelDownloadManager
import com.voicebubble.openflow.settings.ModelSettings
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.sin

class CohereTranscribeTest {

    @Test
    fun `catalog metadata, pinned SHA-256 hashes, and byte totals match verified Hugging Face artifacts`() {
        val model = DesertAntModel.COHERE_TRANSCRIBE_2_NANO
        assertEquals("cohere_transcribe_2_nano", model.id)
        assertEquals("Transcribe 2 Nano", model.shortLabel)
        assertEquals("Cohere Transcribe 2 Nano", model.displayName)
        assertEquals(643_233_729L, model.expectedBytes)

        assertEquals(
            643_233_729L,
            ModelDownloadManager.cohereTranscribeTotalBytes(CohereTranscribeVariant.ONNX_INT8)
        )
        assertEquals(
            481_566_885L,
            ModelDownloadManager.cohereTranscribeTotalBytes(CohereTranscribeVariant.ONNX_W4A8)
        )
        assertEquals(
            879_889_409L,
            ModelDownloadManager.cohereTranscribeTotalBytes(CohereTranscribeVariant.ONNX_FP16)
        )
        assertEquals(
            model.expectedBytes,
            ModelDownloadManager.modelTotalBytes(model)
        )

        for (variant in CohereTranscribeVariant.entries) {
            val artifacts = ModelDownloadManager.artifactsForCohereTranscribe(variant)
            assertTrue("Expected artifacts for $variant", artifacts.isNotEmpty())
            assertTrue(
                "Expected tokenizer.json in $variant artifacts",
                artifacts.any { it.relativePath == "tokenizer.json" }
            )
            for (artifact in artifacts) {
                assertTrue("Invalid size for ${artifact.relativePath}", artifact.sizeBytes > 0L)
                assertEquals(
                    "Invalid SHA-256 hex length for ${artifact.relativePath}",
                    64,
                    artifact.sha256.length
                )
                assertFalse(
                    "Cohere URL must be pinned to a commit hash: ${artifact.downloadUrl}",
                    artifact.downloadUrl.isNullOrBlank() || artifact.downloadUrl!!.contains("/resolve/main/")
                )
            }
        }
    }

    @Test
    fun `Cohere settings enums, 14 languages, mutual exclusivity, and storage rules work cleanly`() {
        assertEquals(CohereTranscribeVariant.ONNX_INT8, CohereTranscribeVariant.fromId("onnx_int8"))
        assertEquals(CohereTranscribeVariant.ONNX_W4A8, CohereTranscribeVariant.fromId("ONNX_W4A8"))
        assertEquals(CohereTranscribeVariant.ONNX_FP16, CohereTranscribeVariant.fromId("onnx_fp16"))
        assertEquals(CohereTranscribeVariant.ONNX_INT8, CohereTranscribeVariant.fromId("unknown"))

        // Fixed 30s NPU chunking and mel zero-padding
        val longAudio = FloatArray(1_100_000) { idx ->
            (0.1 * sin(2.0 * PI * 440.0 * idx / CohereTranscribeFeatureExtractor.SAMPLE_RATE)).toFloat()
        }
        val npuChunks = CohereTranscribeFeatureExtractor.splitLongAudio(
            longAudio,
            CohereTranscribeFeatureExtractor.FIXED_NPU_MAX_CLIP_SAMPLES
        )
        assertTrue(npuChunks.size >= 3)
        for (chunk in npuChunks) {
            assertTrue(
                "Chunk exceeded FIXED_NPU_MAX_CLIP_SAMPLES: ${chunk.size}",
                chunk.size <= CohereTranscribeFeatureExtractor.FIXED_NPU_MAX_CLIP_SAMPLES
            )
        }
        val shortMel = CohereTranscribeFeatureExtractor.extract(FloatArray(16_000) { 0.05f })
        assertTrue(shortMel.totalFrames < CohereTranscribeFeatureExtractor.FIXED_NPU_ENCODER_FRAMES)
        val padded = CohereTranscribeFeatureExtractor.padMelToFixedFrames(
            shortMel,
            CohereTranscribeFeatureExtractor.FIXED_NPU_ENCODER_FRAMES
        )
        assertEquals(
            CohereTranscribeFeatureExtractor.FIXED_NPU_ENCODER_FRAMES * CohereTranscribeFeatureExtractor.NUM_MEL_BINS,
            padded.size
        )
        for (i in shortMel.features.indices) {
            assertEquals(shortMel.features[i], padded[i], 0.0f)
        }
        for (i in shortMel.features.size until padded.size) {
            assertEquals(0.0f, padded[i], 0.0f)
        }

        assertEquals(CohereTranscriptMode.CLEAN, CohereTranscriptMode.fromId("clean"))
        assertEquals(CohereTranscriptMode.VERBATIM, CohereTranscriptMode.fromId("verbatim"))
        assertEquals(CohereTranscriptMode.VERBATIM, CohereTranscriptMode.fromId(null))
        assertEquals(CohereTranscriptMode.VERBATIM, CohereTranscriptMode.fromId("unknown"))
        assertEquals(CohereTranscriptMode.VERBATIM, CohereTranscriptMode.entries.first())
        assertEquals("Clean", CohereTranscriptMode.CLEAN.shortLabel)
        assertEquals("Polished", CohereTranscriptMode.CLEAN.summary)
        assertEquals("<|clean|>", CohereTranscriptMode.CLEAN.controlToken)
        assertEquals("Verbatim", CohereTranscriptMode.VERBATIM.shortLabel)
        assertEquals("Exact words", CohereTranscriptMode.VERBATIM.summary)
        assertEquals("<|verbatim|>", CohereTranscriptMode.VERBATIM.controlToken)

        assertEquals(14, COHERE_SUPPORTED_LANGUAGES.size)
        assertEquals(14, ModelSettings.COHERE_SUPPORTED_LANGUAGES.size)
        assertTrue(
            listOf("en", "de", "es", "fr", "it", "pt", "nl", "pl", "el", "ar", "zh", "ja", "ko", "vi")
                .all { it in COHERE_SUPPORTED_LANGUAGES }
        )

        val cohereActive = ModelSettings(
            cohereTranscribeModeEnabled = true,
            cohereTranscribeVariant = CohereTranscribeVariant.ONNX_W4A8,
            punctEnabled = true,
            earEnabled = true
        )
        assertFalse(cohereActive.isPunctEffectivelyActive)
        assertFalse(cohereActive.isModelEnabled(DesertAntModel.VOZ))
        assertFalse(cohereActive.isModelEnabled(DesertAntModel.EAR))
        assertFalse(cohereActive.isModelEnabled(DesertAntModel.PUNCT))
        assertTrue(cohereActive.isModelEnabled(DesertAntModel.COHERE_TRANSCRIBE_2_NANO))
        assertTrue(cohereActive.canDeleteModel(DesertAntModel.VOZ))
        assertTrue(cohereActive.canDeleteModel(DesertAntModel.PUNCT))
        assertFalse(cohereActive.canDeleteCohereVariant(CohereTranscribeVariant.ONNX_W4A8))
        assertTrue(cohereActive.canDeleteCohereVariant(CohereTranscribeVariant.ONNX_INT8))
        assertTrue(cohereActive.canDeleteCohereVariant(CohereTranscribeVariant.ONNX_FP16))
        assertEquals(listOf(DesertAntModel.COHERE_TRANSCRIBE_2_NANO), cohereActive.enabledModels())

        val defaults = ModelSettings()
        assertFalse(defaults.cohereTranscribeModeEnabled)
        assertEquals(CohereTranscriptMode.VERBATIM, defaults.cohereTranscriptMode)
        assertFalse(defaults.isModelEnabled(DesertAntModel.COHERE_TRANSCRIBE_2_NANO))
        assertTrue(defaults.canDeleteModel(DesertAntModel.COHERE_TRANSCRIBE_2_NANO))
        assertTrue(defaults.canDeleteCohereVariant(CohereTranscribeVariant.ONNX_INT8))
    }

    @Test
    fun `CohereTranscribeFeatureExtractor window, Slaney mel bank, framing, and audio splitting are valid`() {
        val win = CohereTranscribeFeatureExtractor.nonPeriodicHannWindow
        assertEquals(400, win.size)
        assertEquals(0.0f, win[0], 1e-6f)
        assertEquals(0.0f, win[399], 1e-6f)
        assertTrue(win[200] > 0.99f)

        val melBank = CohereTranscribeFeatureExtractor.defaultMelMatrix
        assertEquals(128 * 257, melBank.size)
        assertTrue(melBank.all { it >= 0.0f && it.isFinite() })

        // 0.5 seconds (8000 samples) at 16 kHz -> validFrames = 50, totalFrames = 51
        val pcm = FloatArray(8_000) { i ->
            (0.1 * sin(2.0 * PI * 440.0 * i / 16_000.0)).toFloat()
        }
        val mel = CohereTranscribeFeatureExtractor.extract(pcm)
        assertEquals(50, mel.validFrames)
        assertEquals(51, mel.totalFrames)
        assertEquals(51 * 128, mel.features.size)
        assertEquals(51, mel.attentionMask.size)
        assertTrue(mel.attentionMask.take(50).all { it })
        assertFalse(mel.attentionMask[50])
        assertTrue(mel.features.all { it.isFinite() })

        // Trailing padded frame (index 50) must be strictly zeroed
        for (m in 0 until 128) {
            assertEquals(0.0f, mel.features[50 * 128 + m], 0.0f)
        }

        // Long audio split at > 35s
        assertEquals(0, CohereTranscribeFeatureExtractor.splitLongAudio(FloatArray(0)).size)
        val shortChunks = CohereTranscribeFeatureExtractor.splitLongAudio(pcm)
        assertEquals(1, shortChunks.size)
        assertEquals(8_000, shortChunks[0].size)

        val longAudio = FloatArray(CohereTranscribeFeatureExtractor.MAX_CLIP_SAMPLES + 40_000) { idx ->
            if (idx in (CohereTranscribeFeatureExtractor.MAX_CLIP_SAMPLES - 24_000) until (CohereTranscribeFeatureExtractor.MAX_CLIP_SAMPLES - 16_000)) {
                0f
            } else {
                0.2f * sin(idx * 0.05).toFloat()
            }
        }
        val split = CohereTranscribeFeatureExtractor.splitLongAudio(longAudio)
        assertTrue(split.size >= 2)
        assertEquals(longAudio.size, split.sumOf { it.size })
    }

    @Test
    fun `CohereTranscribeTokenizer parses JSON, builds Clean or Verbatim prompts, and decodes UTF-8 byte fallback`() {
        val sampleJson = """
            {
              "added_tokens": [
                {"id": 0, "content": "<unk>", "special": true},
                {"id": 2, "content": "<pad>", "special": true},
                {"id": 3, "content": "<|endoftext|>", "special": true},
                {"id": 4, "content": "<|startoftranscript|>", "special": true},
                {"id": 5, "content": "<|pnc|>", "special": true},
                {"id": 7, "content": "<|startofcontext|>", "special": true},
                {"id": 21, "content": "<|unklang|>", "special": true},
                {"id": 62, "content": "<|en|>", "special": true},
                {"id": 76, "content": "<|de|>", "special": true},
                {"id": 98, "content": "<|ja|>", "special": true},
                {"id": 221, "content": "<|verbatim|>", "special": true},
                {"id": 222, "content": "<|clean|>", "special": true}
              ],
              "model": {
                "vocab": {
                  "<unk>": 0,
                  "<pad>": 2,
                  "<|endoftext|>": 3,
                  "<|startoftranscript|>": 4,
                  "<|pnc|>": 5,
                  "<|startofcontext|>": 7,
                  "<|unklang|>": 21,
                  "<|en|>": 62,
                  "<|de|>": 76,
                  "<|ja|>": 98,
                  "<|verbatim|>": 221,
                  "<|clean|>": 222,
                  "▁": 13764,
                  "▁Hello": 300,
                  ",": 301,
                  "▁world": 302,
                  "!": 303,
                  "<0xE2>": 400,
                  "<0x82>": 401,
                  "<0xAC>": 402
                }
              }
            }
        """.trimIndent()

        val tokenizer = CohereTranscribeTokenizer.fromJsonText(sampleJson)
        assertEquals(3, tokenizer.eosTokenId)

        assertArrayEquals(
            longArrayOf(13764L, 7L, 4L, 5L, 222L, 21L),
            tokenizer.buildPromptIds(languageCode = null, mode = CohereTranscriptMode.CLEAN)
        )
        assertArrayEquals(
            longArrayOf(13764L, 7L, 4L, 5L, 221L, 62L),
            tokenizer.buildPromptIds(languageCode = "en", mode = CohereTranscriptMode.VERBATIM)
        )
        assertArrayEquals(
            longArrayOf(13764L, 7L, 4L, 5L, 222L, 76L),
            tokenizer.buildPromptIds(languageCode = "de", mode = CohereTranscriptMode.CLEAN)
        )
        assertArrayEquals(
            longArrayOf(13764L, 7L, 4L, 5L, 222L, 98L),
            tokenizer.buildPromptIds(languageCode = "ja", mode = CohereTranscriptMode.CLEAN)
        )

        // SentencePiece decode strips special tokens & joins multi-byte UTF-8 (<0xE2><0x82><0xAC> = €)
        val decoded = tokenizer.decode(listOf(4, 222, 62, 300, 301, 302, 303, 13764, 400, 401, 402, 3))
        assertEquals("Hello, world! €", decoded)
    }

    @Test
    fun `CohereTranscribeRecognizer repetition loop guard and proportional word timestamps work`() {
        assertFalse(CohereTranscribeRecognizer.hasRepetitionLoop(listOf(10, 11, 12, 13)))
        assertTrue(CohereTranscribeRecognizer.hasRepetitionLoop(List(18) { 99 }))
        val repeatingTrigram = MutableList(8 * 3) { idx -> 100 + (idx % 3) }
        assertTrue(CohereTranscribeRecognizer.hasRepetitionLoop(repeatingTrigram))

        val emptyTx = CohereTranscribeRecognizer.buildProportionalWordTimestamps("   ", 16_000)
        assertEquals("", emptyTx.text)
        assertTrue(emptyTx.words.isEmpty())

        val tx = CohereTranscribeRecognizer.buildProportionalWordTimestamps("Hello OpenFlow world.", 32_000)
        assertEquals("Hello OpenFlow world.", tx.text)
        assertEquals(2.0, tx.duration, 1e-6)
        assertEquals(3, tx.words.size)
        assertEquals("Hello", tx.words[0].text)
        assertEquals("OpenFlow", tx.words[1].text)
        assertEquals("world.", tx.words[2].text)
        assertTrue(tx.words[0].end <= tx.words[1].start + 1e-9)
        assertTrue(tx.words[1].end <= tx.words[2].start + 1e-9)
    }

    @Test
    fun `per-variant Cohere disk calculation and isolated deletion preserve remaining cached variant and clean nested W4A8 dirs`() {
        val tempRoot = Files.createTempDirectory("openflow_cohere_storage_test").toFile()
        try {
            val modelRoot = File(tempRoot, "desert-ant-models/cohere_transcribe_2_nano")
            val revDir = File(modelRoot, "v1.0.0").apply { mkdirs() }

            // Shared tokenizer.json
            File(revDir, "tokenizer.json").writeBytes(ByteArray(256))

            // Populate INT8 files
            File(revDir, "encoder_model_int8.onnx").writeBytes(ByteArray(100))
            File(revDir, "encoder_model_int8.onnx_data").writeBytes(ByteArray(200))
            File(revDir, "decoder_model_merged_int8.onnx").writeBytes(ByteArray(50))
            File(revDir, "decoder_model_merged_int8.onnx_data").writeBytes(ByteArray(150))

            // Populate W4A8 nested files + frontend.f32
            File(revDir, "frontend.f32").writeBytes(ByteArray(64))
            File(revDir, "encoder/model.onnx").apply { parentFile?.mkdirs(); writeBytes(ByteArray(40)) }
            File(revDir, "encoder/model.onnx.data").writeBytes(ByteArray(300))
            File(revDir, "cache_init/model.onnx").apply { parentFile?.mkdirs(); writeBytes(ByteArray(20)) }
            File(revDir, "cache_init/model.onnx.data").writeBytes(ByteArray(80))
            File(revDir, "decoder/model.onnx").apply { parentFile?.mkdirs(); writeBytes(ByteArray(30)) }
            File(revDir, "decoder/model.onnx.data").writeBytes(ByteArray(120))

            assertEquals(256L, DesertAntModelStorage.cohereSharedCoreBytesInDir(revDir))
            assertEquals(500L, DesertAntModelStorage.cohereVariantDiskBytesInDir(revDir, CohereTranscribeVariant.ONNX_INT8))
            assertEquals(654L, DesertAntModelStorage.cohereVariantDiskBytesInDir(revDir, CohereTranscribeVariant.ONNX_W4A8))
            assertEquals(0L, DesertAntModelStorage.cohereVariantDiskBytesInDir(revDir, CohereTranscribeVariant.ONNX_FP16))
            assertEquals(
                setOf(CohereTranscribeVariant.ONNX_INT8, CohereTranscribeVariant.ONNX_W4A8),
                DesertAntModelStorage.cachedOrPartialCohereVariantsInDir(revDir)
            )

            // Deleting W4A8 removes W4A8 nested files & subdirs while preserving INT8 & shared tokenizer.json
            val freedW4A8 = DesertAntModelStorage.deleteCohereVariantInDir(
                modelRootDir = modelRoot,
                revisionDir = revDir,
                variant = CohereTranscribeVariant.ONNX_W4A8
            )
            assertEquals(654L, freedW4A8)
            assertFalse(File(revDir, "frontend.f32").exists())
            assertFalse(File(revDir, "encoder").exists())
            assertFalse(File(revDir, "cache_init").exists())
            assertFalse(File(revDir, "decoder").exists())
            assertTrue(File(revDir, "tokenizer.json").exists())
            assertTrue(File(revDir, "encoder_model_int8.onnx").exists())
            assertEquals(
                setOf(CohereTranscribeVariant.ONNX_INT8),
                DesertAntModelStorage.cachedOrPartialCohereVariantsInDir(revDir)
            )

            // Deleting the final remaining variant (INT8) wipes the whole modelRoot cleanly
            val freedInt8 = DesertAntModelStorage.deleteCohereVariantInDir(
                modelRootDir = modelRoot,
                revisionDir = revDir,
                variant = CohereTranscribeVariant.ONNX_INT8
            )
            assertEquals(256L + 500L, freedInt8)
            assertFalse(modelRoot.exists())
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
