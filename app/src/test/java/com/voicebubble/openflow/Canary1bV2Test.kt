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

import ai.desertant.voz.Voz
import com.voicebubble.openflow.core.speech.Canary1bV2Tokenizer
import com.voicebubble.openflow.core.speech.EarCandidateScore
import com.voicebubble.openflow.core.speech.EarLanguageSelector
import com.voicebubble.openflow.settings.CANARY_SUPPORTED_LANGUAGES
import com.voicebubble.openflow.settings.DesertAntModel
import com.voicebubble.openflow.settings.ModelDownloadManager
import com.voicebubble.openflow.settings.ModelSettings
import com.voicebubble.openflow.settings.SttEngine
import com.voicebubble.openflow.settings.supportedLanguages
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Canary1bV2Test {

    private val sha256Regex = Regex("^[0-9a-f]{64}$")
    private val pinnedCommitUrlRegex = Regex("https://huggingface\\.co/[^/]+/[^/]+/resolve/[0-9a-f]{40}/.+")

    @Test
    fun `Canary 1B v2 metadata and pinned ONNX artifacts match exact totals and checksums`() {
        val model = DesertAntModel.CANARY_1B_V2
        assertEquals("canary_1b_v2", model.id)
        assertEquals(1002, model.sizeMb)
        assertEquals(1_050_266_509L, model.expectedBytes)
        assertFalse(model.isRequired)
        assertFalse(model.isLlmModel)
        assertFalse(model.isPunctuationModel)

        val spec = ModelDownloadManager.MODEL_SPECS[model]
        requireNotNull(spec) { "Expected MODEL_SPECS entry for CANARY_1B_V2" }
        val (revision, artifacts) = spec
        assertEquals("v1.0.0", revision)
        assertEquals(4, artifacts.size)
        assertEquals(1_050_266_509L, artifacts.sumOf { it.sizeBytes })

        val expectedPaths = setOf(
            "nemo128.onnx",
            "encoder-model.int8.onnx",
            "decoder-model.int8.onnx",
            "vocab.txt"
        )
        assertEquals(expectedPaths, artifacts.map { it.relativePath }.toSet())

        for (artifact in artifacts) {
            assertTrue("Invalid SHA-256 for ${artifact.relativePath}", sha256Regex.matches(artifact.sha256))
            val url = requireNotNull(artifact.downloadUrl) { "Missing downloadUrl for ${artifact.relativePath}" }
            assertTrue("Download URL must be pinned to a 40-char commit hash: $url", pinnedCommitUrlRegex.matches(url))
        }
    }

    @Test
    fun `Canary 1B v2 supports all 25 European languages matching Voz`() {
        assertEquals(25, CANARY_SUPPORTED_LANGUAGES.size)
        assertEquals(Voz.supportedLanguages, CANARY_SUPPORTED_LANGUAGES.toSet())
        assertEquals(CANARY_SUPPORTED_LANGUAGES, ModelSettings.CANARY_SUPPORTED_LANGUAGES)
    }

    @Test
    fun `switching to Canary 1B v2 is exclusive, bypasses Punct, and uses Ear when auto language is enabled`() {
        val autoSettings = ModelSettings(punctEnabled = true).withSttEngine(SttEngine.CANARY_1B_V2)

        assertEquals(SttEngine.CANARY_1B_V2, autoSettings.activeSttEngine)
        assertTrue(autoSettings.activeSttEngine.hasNativePunctuation)
        assertFalse(autoSettings.isPunctEffectivelyActive)
        assertFalse(autoSettings.nemotronLiveModeEnabled)
        assertFalse(autoSettings.parakeetUltraModeEnabled)
        assertFalse(autoSettings.cohereTranscribeModeEnabled)
        assertFalse(autoSettings.parakeetReduxModeEnabled)

        // Default: Auto language ON -> uses Ear (13 MB) for 25-language detection
        assertTrue(autoSettings.canaryAutoLanguage)
        assertTrue(autoSettings.usesEarLanguageId)
        assertTrue(autoSettings.isModelEnabled(DesertAntModel.CANARY_1B_V2))
        assertTrue(autoSettings.isModelEnabled(DesertAntModel.EAR))
        assertFalse(autoSettings.isModelEnabled(DesertAntModel.VOZ))
        assertFalse(autoSettings.canDeleteModel(DesertAntModel.CANARY_1B_V2))
        assertFalse(autoSettings.canDeleteModel(DesertAntModel.EAR))
        assertTrue(autoSettings.canDeleteModel(DesertAntModel.VOZ))
        assertEquals(listOf(DesertAntModel.CANARY_1B_V2, DesertAntModel.EAR), autoSettings.enabledModels())
        assertEquals(listOf(DesertAntModel.CANARY_1B_V2, DesertAntModel.EAR), autoSettings.plannedLocalModels())
        assertEquals(1002 + 250 + 50, autoSettings.estimatedPeakRamMb)
        assertEquals(1002 + 250 + 50, autoSettings.plannedPeakRamMb())
        assertEquals(1002 + 13, autoSettings.activeDiskFootprintMb)

        // Manual language mode: Auto language OFF -> Ear disabled
        val manualSettings = autoSettings.copy(canaryAutoLanguage = false)
        assertFalse(manualSettings.usesEarLanguageId)
        assertTrue(manualSettings.isModelEnabled(DesertAntModel.CANARY_1B_V2))
        assertFalse(manualSettings.isModelEnabled(DesertAntModel.EAR))
        assertTrue(manualSettings.canDeleteModel(DesertAntModel.EAR))
        assertEquals(listOf(DesertAntModel.CANARY_1B_V2), manualSettings.enabledModels())
        assertEquals(listOf(DesertAntModel.CANARY_1B_V2), manualSettings.plannedLocalModels())
        assertEquals(1002 + 250, manualSettings.estimatedPeakRamMb)
        assertEquals(1002 + 250, manualSettings.plannedPeakRamMb())
        assertEquals(1002, manualSettings.activeDiskFootprintMb)
    }

    @Test
    fun `Canary1bV2Tokenizer builds 10-token multitask prompts and decodes cleanly`() {
        val vocabLines = sequenceOf(
            "<unk> 0",
            "<pad> 2",
            "<|endoftext|> 3",
            "<|startoftranscript|> 4",
            "<|pnc|> 5",
            "<|nopnc|> 6",
            "<|startofcontext|> 7",
            "<|itn|> 8",
            "<|noitn|> 9",
            "<|timestamp|> 10",
            "<|notimestamp|> 11",
            "<|nodiarize|> 13",
            "<|emo:undefined|> 16",
            "<|en|> 64",
            "<|de|> 78",
            "\u2581 16053",
            "\u2581Hello 16054",
            "\u2581world 16055",
            "! 16056",
            ", 16057",
            "\u2581friend 16058"
        )
        val tokenizer = Canary1bV2Tokenizer.fromVocabLines(vocabLines)

        assertEquals(3, tokenizer.eosTokenId)

        // Same-language transcription prompt (en -> en)
        assertArrayEquals(
            longArrayOf(16053, 7, 4, 16, 64, 64, 5, 9, 11, 13),
            tokenizer.buildPromptIds(sourceLanguage = "en", targetLanguage = null, pnc = true, itn = false)
        )

        // Speech-to-text translation prompt (de -> en)
        assertArrayEquals(
            longArrayOf(16053, 7, 4, 16, 78, 64, 5, 9, 11, 13),
            tokenizer.buildPromptIds(sourceLanguage = "de", targetLanguage = "en", pnc = true, itn = false)
        )

        // Unknown source/target languages fall back cleanly to English (64)
        assertArrayEquals(
            longArrayOf(16053, 7, 4, 16, 64, 64, 5, 9, 11, 13),
            tokenizer.buildPromptIds(sourceLanguage = "xx", targetLanguage = "zz", pnc = true, itn = false)
        )

        // Strips special tokens, restores spaces from U+2581, and cleans space before punctuation
        val decoded = tokenizer.decode(listOf(4, 16, 0, 2, 16054, 16057, 16055, 16053, 16058, 16056, 3))
        assertEquals("Hello, world friend!", decoded)
    }

    @Test
    fun `EarLanguageSelector accepts reliable supported detection`() {
        val result = EarLanguageSelector.select(
            candidates = listOf(
                EarCandidateScore("fr", 0.91),
                EarCandidateScore("en", 0.04)
            ),
            isReliable = true,
            allowedLanguages = CANARY_SUPPORTED_LANGUAGES.toSet(),
            fallbackLanguage = "en"
        )
        assertEquals("fr", result.language)
        assertTrue(result.detectedByEar)
        assertEquals("ear_reliable", result.reason)
    }

    @Test
    fun `EarLanguageSelector recovers short-clip non-reliable supported winner`() {
        val result = EarLanguageSelector.select(
            candidates = listOf(
                EarCandidateScore("en", 0.45),
                EarCandidateScore("nl", 0.24),
                EarCandidateScore("de", 0.05)
            ),
            isReliable = false,
            allowedLanguages = CANARY_SUPPORTED_LANGUAGES.toSet(),
            fallbackLanguage = "de"
        )
        assertEquals("en", result.language)
        assertTrue(result.detectedByEar)
        assertEquals("ear_supported_leader", result.reason)
    }

    @Test
    fun `EarLanguageSelector recovers supported language when top1 is unsupported`() {
        val result = EarLanguageSelector.select(
            candidates = listOf(
                EarCandidateScore("lb", 0.50),
                EarCandidateScore("de", 0.38),
                EarCandidateScore("nl", 0.05),
                EarCandidateScore("en", 0.02)
            ),
            isReliable = false,
            allowedLanguages = CANARY_SUPPORTED_LANGUAGES.toSet(),
            fallbackLanguage = "en"
        )
        assertEquals("de", result.language)
        assertTrue(result.detectedByEar)
        assertEquals("ear_supported_leader", result.reason)
    }

    @Test
    fun `EarLanguageSelector recovers Nordic languages where Ear hard-codes isReliable false`() {
        val clearSwedish = EarLanguageSelector.select(
            candidates = listOf(
                EarCandidateScore("sv", 0.86),
                EarCandidateScore("no", 0.06),
                EarCandidateScore("da", 0.05),
                EarCandidateScore("en", 0.01)
            ),
            isReliable = false,
            allowedLanguages = CANARY_SUPPORTED_LANGUAGES.toSet(),
            fallbackLanguage = "en"
        )
        assertEquals("sv", clearSwedish.language)
        assertTrue(clearSwedish.detectedByEar)
        assertEquals("ear_supported_leader", clearSwedish.reason)

        val closeNordic = EarLanguageSelector.select(
            candidates = listOf(
                EarCandidateScore("da", 0.44),
                EarCandidateScore("sv", 0.42),
                EarCandidateScore("no", 0.10),
                EarCandidateScore("en", 0.01)
            ),
            isReliable = false,
            allowedLanguages = CANARY_SUPPORTED_LANGUAGES.toSet(),
            fallbackLanguage = "en"
        )
        assertEquals("da", closeNordic.language)
        assertTrue(closeNordic.detectedByEar)
        assertEquals("ear_beats_fallback", closeNordic.reason)
    }

    @Test
    fun `EarLanguageSelector recovers Croatian behind Serbian and Bosnian`() {
        val result = EarLanguageSelector.select(
            candidates = listOf(
                EarCandidateScore("sr", 0.55),
                EarCandidateScore("bs", 0.25),
                EarCandidateScore("hr", 0.15),
                EarCandidateScore("en", 0.01)
            ),
            isReliable = false,
            allowedLanguages = CANARY_SUPPORTED_LANGUAGES.toSet(),
            fallbackLanguage = "en"
        )
        assertEquals("hr", result.language)
        assertTrue(result.detectedByEar)
    }

    @Test
    fun `EarLanguageSelector falls back safely on genuine ambiguity, flat noise, and empty candidates`() {
        val ambiguous = EarLanguageSelector.select(
            candidates = listOf(
                EarCandidateScore("en", 0.35),
                EarCandidateScore("de", 0.31),
                EarCandidateScore("nl", 0.12)
            ),
            isReliable = false,
            allowedLanguages = CANARY_SUPPORTED_LANGUAGES.toSet(),
            fallbackLanguage = "de"
        )
        assertEquals("de", ambiguous.language)
        assertFalse(ambiguous.detectedByEar)
        assertEquals("ear_ambiguous_fallback", ambiguous.reason)

        val flatNoise = EarLanguageSelector.select(
            candidates = listOf(
                EarCandidateScore("mt", 0.04),
                EarCandidateScore("en", 0.03),
                EarCandidateScore("de", 0.028)
            ),
            isReliable = false,
            allowedLanguages = CANARY_SUPPORTED_LANGUAGES.toSet(),
            fallbackLanguage = "de"
        )
        assertEquals("de", flatNoise.language)
        assertFalse(flatNoise.detectedByEar)
        assertEquals("ear_ambiguous_fallback", flatNoise.reason)

        val empty = EarLanguageSelector.select(
            candidates = emptyList(),
            isReliable = false,
            allowedLanguages = CANARY_SUPPORTED_LANGUAGES.toSet(),
            fallbackLanguage = "de"
        )
        assertEquals("de", empty.language)
        assertFalse(empty.detectedByEar)
        assertEquals("no_supported_candidate", empty.reason)
    }

    @Test
    fun `EarLanguageSelector normalizes regional codes`() {
        val result = EarLanguageSelector.select(
            candidates = listOf(
                EarCandidateScore("de-DE", 0.72),
                EarCandidateScore("EN_US", 0.12)
            ),
            isReliable = false,
            allowedLanguages = CANARY_SUPPORTED_LANGUAGES.toSet(),
            fallbackLanguage = "en_US"
        )
        assertEquals("de", result.language)
        assertTrue(result.detectedByEar)
    }

    @Test
    fun `EarLanguageSelector memory gating preserves Ear when loaded or JVM heap has headroom`() {
        assertFalse(
            EarLanguageSelector.shouldSkipEarForMemory(
                systemLowMemoryFlag = false,
                jvmFreeHeadroomMb = 40L,
                earAlreadyLoaded = false
            )
        )
        assertFalse(
            EarLanguageSelector.shouldSkipEarForMemory(
                systemLowMemoryFlag = true,
                jvmFreeHeadroomMb = 8L,
                earAlreadyLoaded = true
            )
        )
        assertTrue(
            EarLanguageSelector.shouldSkipEarForMemory(
                systemLowMemoryFlag = true,
                jvmFreeHeadroomMb = 64L,
                earAlreadyLoaded = false
            )
        )
        assertTrue(
            EarLanguageSelector.shouldSkipEarForMemory(
                systemLowMemoryFlag = false,
                jvmFreeHeadroomMb = 12L,
                earAlreadyLoaded = false
            )
        )
    }
}
