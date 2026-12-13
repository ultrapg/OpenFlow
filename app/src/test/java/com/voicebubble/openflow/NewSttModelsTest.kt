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

import com.voicebubble.openflow.core.speech.AudioMelFrontend
import com.voicebubble.openflow.core.speech.WhisperTokenizer
import com.voicebubble.openflow.settings.DesertAntModel
import com.voicebubble.openflow.settings.FluidSpeechMode
import com.voicebubble.openflow.settings.FluidSpeechProVariant
import com.voicebubble.openflow.settings.ModelDownloadManager
import com.voicebubble.openflow.settings.ModelSettings
import com.voicebubble.openflow.settings.ParakeetV3AotSoc
import com.voicebubble.openflow.settings.ParakeetV3Variant
import com.voicebubble.openflow.settings.SttEngine
import com.voicebubble.openflow.settings.SttEngineCategory
import com.voicebubble.openflow.settings.WHISPER_SUPPORTED_LANGUAGES
import com.voicebubble.openflow.settings.WhisperModelFamily
import com.voicebubble.openflow.settings.WhisperRuntime
import com.voicebubble.openflow.settings.WhisperVariant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class NewSttModelsTest {

    private val sha256Regex = Regex("^[0-9a-f]{64}$")

    @Test
    fun `SttEngine catalog exposes all 11 engines grouped cleanly with exclusive switching`() {
        assertEquals(11, SttEngine.entries.size)
        assertEquals(
            listOf(SttEngine.VOZ_EAR, SttEngine.PARAKEET_V3, SttEngine.FLUID_SPEECH_PRO),
            SttEngine.entries.filter { it.category == SttEngineCategory.RECOMMENDED }
        )
        assertEquals(
            listOf(
                SttEngine.WHISPER_LARGE_V3_TURBO,
                SttEngine.WHISPER_LARGE_V3,
                SttEngine.WHISPER_MEDIUM,
                SttEngine.WHISPER_SMALL
            ),
            SttEngine.entries.filter { it.category == SttEngineCategory.WHISPER }
        )
        assertEquals(
            listOf(
                SttEngine.PARAKEET_ULTRA,
                SttEngine.PARAKEET_REDUX,
                SttEngine.COHERE_TRANSCRIBE_2_NANO,
                SttEngine.NEMOTRON_3_5_LIVE
            ),
            SttEngine.entries.filter { it.category == SttEngineCategory.OTHER }
        )

        val base = ModelSettings()
        for (engine in SttEngine.entries) {
            assertEquals(engine, SttEngine.fromId(engine.id))
            val switched = base.withSttEngine(engine)
            assertEquals(engine, switched.activeSttEngine)
            val enabledStt = switched.enabledModels().filter { !it.isPunctuationModel && !it.isLlmModel }
            if (engine == SttEngine.VOZ_EAR) {
                assertEquals(listOf(DesertAntModel.VOZ, DesertAntModel.EAR), enabledStt)
            } else {
                assertEquals(listOf(engine.desertAntModel), enabledStt)
            }
        }
    }

    @Test
    fun `Parakeet V3 covers 21 AOT SoCs and all quantization variants have valid artifacts`() {
        assertEquals(21, ParakeetV3AotSoc.entries.size)
        for (soc in ParakeetV3AotSoc.entries) {
            assertTrue("Invalid size for ${soc.socTag}", soc.modelSizeBytes > 0L)
            assertTrue("Invalid SHA-256 for ${soc.socTag}", sha256Regex.matches(soc.modelSha256))
            assertTrue(soc.fileName.endsWith(".tflite"))
        }

        val npuArtifacts = ModelDownloadManager.artifactsForParakeetV3(
            ParakeetV3Variant.LITERT_NPU,
            aotSoc = ParakeetV3AotSoc.QUALCOMM_SM8550
        )
        assertEquals(2, npuArtifacts.size)
        assertEquals(ParakeetV3AotSoc.QUALCOMM_SM8550.fileName, npuArtifacts[0].relativePath)

        for (variant in ParakeetV3Variant.entries) {
            val artifacts = ModelDownloadManager.artifactsForParakeetV3(variant, aotSoc = null)
            assertTrue(artifacts.isNotEmpty())
            for (artifact in artifacts) {
                assertTrue(artifact.sizeBytes > 0L)
                assertTrue("Invalid SHA-256 on ${artifact.relativePath}", sha256Regex.matches(artifact.sha256))
            }
        }
    }

    @Test
    fun `Fluid Speech Pro supports INT8, FP32, Clean and Verbatim modes with valid SHA-256 hashes`() {
        assertEquals(listOf(FluidSpeechMode.CLEAN, FluidSpeechMode.VERBATIM), FluidSpeechMode.entries)
        assertEquals(listOf(FluidSpeechProVariant.ONNX_INT8, FluidSpeechProVariant.ONNX_FP32), FluidSpeechProVariant.entries)

        for (variant in FluidSpeechProVariant.entries) {
            val artifacts = ModelDownloadManager.artifactsForFluidSpeechPro(variant)
            assertTrue(artifacts.isNotEmpty())
            for (artifact in artifacts) {
                assertTrue("Expected positive bytes for ${artifact.relativePath}", artifact.sizeBytes > 0L)
                assertTrue("Invalid SHA-256 for ${artifact.relativePath}", sha256Regex.matches(artifact.sha256))
            }
        }
    }

    @Test
    fun `Whisper catalog exposes 99 languages, 4 families, and valid variant artifacts`() {
        assertEquals(99, WHISPER_SUPPORTED_LANGUAGES.size)
        assertEquals(4, WhisperModelFamily.entries.size)
        assertEquals(
            listOf(WhisperVariant.ONNX_Q4F16, WhisperVariant.ONNX_INT8, WhisperVariant.ONNX_FP16),
            WhisperModelFamily.SMALL.supportedVariants()
        )

        for (family in listOf(WhisperModelFamily.MEDIUM, WhisperModelFamily.LARGE_V3, WhisperModelFamily.LARGE_V3_TURBO)) {
            assertEquals(WhisperVariant.entries.toList(), family.supportedVariants())
        }

        for (family in WhisperModelFamily.entries) {
            for (variant in family.supportedVariants()) {
                val artifacts = ModelDownloadManager.artifactsForWhisper(family, variant)
                assertTrue("Expected artifacts for $family / $variant", artifacts.isNotEmpty())
                for (artifact in artifacts) {
                    assertTrue("Invalid bytes on ${artifact.relativePath}", artifact.sizeBytes > 0L)
                    assertTrue("Invalid SHA-256 on ${artifact.relativePath}", sha256Regex.matches(artifact.sha256))
                }
                if (variant.runtime == WhisperRuntime.LITERT) {
                    assertTrue(artifacts.any { it.relativePath.endsWith(".tflite") })
                } else {
                    assertTrue(artifacts.any { it.relativePath.endsWith(".onnx") })
                }
            }
        }
    }

    @Test
    fun `AudioMelFrontend produces finite log-mel features for Whisper and NeMo frontends`() {
        val samples = FloatArray(16_000) { idx ->
            (0.25 * sin(2.0 * PI * 440.0 * idx / AudioMelFrontend.SAMPLE_RATE)).toFloat()
        }

        val whisper80 = AudioMelFrontend.computeWhisperLogMel(samples, melBins = 80)
        assertEquals(80 * AudioMelFrontend.WHISPER_N_FRAMES, whisper80.size)
        assertTrue(whisper80.all { it.isFinite() })

        val whisper128 = AudioMelFrontend.computeWhisperLogMel(samples, melBins = 128)
        assertEquals(128 * AudioMelFrontend.WHISPER_N_FRAMES, whisper128.size)
        assertTrue(whisper128.all { it.isFinite() })

        val (nemoMel, validFrames) = AudioMelFrontend.computeNemoLogMel(samples, targetFrames = 500)
        assertEquals(AudioMelFrontend.NEMO_MEL_BINS * 500, nemoMel.size)
        assertTrue(validFrames in 1..500)
        assertTrue(nemoMel.all { it.isFinite() })
    }

    @Test
    fun `WhisperTokenizer decodes byte-level BPE pieces and strips special tokens`() {
        val syntheticJson = """
            {
              "model": {
                "vocab": {
                  "Hello": 0,
                  "Ġworld": 1,
                  "!": 2
                }
              },
              "added_tokens": [
                {"id": 50257, "content": "<|endoftext|>"},
                {"id": 50258, "content": "<|startoftranscript|>"},
                {"id": 50259, "content": "<|en|>"},
                {"id": 50360, "content": "<|transcribe|>"},
                {"id": 50364, "content": "<|notimestamps|>"}
              ]
            }
        """.trimIndent()

        val tokenizer = WhisperTokenizer.fromJson(syntheticJson, WhisperModelFamily.LARGE_V3_TURBO)
        assertEquals(50_257, tokenizer.eotId)
        assertEquals(50_258, tokenizer.sotId)
        assertEquals(50_360, tokenizer.transcribeId)
        assertEquals(50_364, tokenizer.noTimestampsId)
        assertNotNull(tokenizer.languageTokenId("en"))
        assertEquals(50_259, tokenizer.languageTokenId("en"))

        val decoded = tokenizer.decode(listOf(50_258, 50_259, 0, 1, 2, 50_257))
        assertEquals("Hello world!", decoded)
    }
}
