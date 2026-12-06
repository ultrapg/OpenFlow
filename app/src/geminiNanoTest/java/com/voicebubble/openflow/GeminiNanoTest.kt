package com.voicebubble.openflow

import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.ModelPreference
import com.google.mlkit.genai.prompt.ModelReleaseStage
import com.voicebubble.openflow.core.speech.GeminiNanoAvailability
import com.voicebubble.openflow.core.speech.GeminiNanoManager
import com.voicebubble.openflow.core.speech.GeminiNanoTextProcessor
import com.voicebubble.openflow.core.speech.GemmaTextProcessor
import com.voicebubble.openflow.settings.DesertAntModel
import com.voicebubble.openflow.settings.GeminiNanoVariant
import com.voicebubble.openflow.settings.GemmaPromptPreset
import com.voicebubble.openflow.settings.LlmModelChoice
import com.voicebubble.openflow.settings.LlmPromptTier
import com.voicebubble.openflow.settings.LocalLlmBackend
import com.voicebubble.openflow.settings.ModelSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for Android AICore Gemini Nano backend selection, Fast/Full variant mapping,
 * ultra-short system prompt tier, tight short-window token budgeting, and Nemotron compatibility.
 */
class GeminiNanoTest {

    @Test
    fun `Gemini Nano defaults and ultra-short prompt tier stay compact across all presets`() {
        val defaultSettings = ModelSettings()
        assertEquals(
            "Default local LLM backend must be LiteRT-LM",
            LocalLlmBackend.LITERT_LM,
            defaultSettings.localLlmBackend
        )
        assertEquals(
            "Default Gemini Nano variant must be FULL",
            GeminiNanoVariant.FULL,
            defaultSettings.geminiNanoVariant
        )
        assertTrue("Gemini Nano auto-fallback must be enabled by default", defaultSettings.geminiNanoAutoFallback)

        for (preset in GemmaPromptPreset.entries) {
            val nanoPrompt = GemmaTextProcessor.buildSystemInstruction(
                preset = preset,
                disableThinking = true,
                llmChoice = LlmModelChoice.GEMMA_4_E2B,
                promptTierOverride = LlmPromptTier.GEMINI_NANO
            )
            assertTrue(nanoPrompt.contains("<transcript>"))
            assertFalse(
                "Gemini Nano prompt must never receive internal reasoning hints (${preset.name})",
                nanoPrompt.contains("internal reasoning")
            )
            assertFalse(
                "Gemini Nano prompt must skip multi-line reference examples (${preset.name})",
                nanoPrompt.contains("REFERENCE EXAMPLE")
            )
            assertTrue(
                "Gemini Nano prompt must be ultra-short for ${preset.name}, got ${nanoPrompt.length} chars",
                nanoPrompt.length < 400
            )
        }
    }

    @Test
    fun `Gemini Nano backend exposes FULL and FAST variants, AICore status selection, token budgeting, and Nemotron compatibility`() {
        assertEquals(LocalLlmBackend.GEMINI_NANO, LocalLlmBackend.fromId("gemini_nano"))
        assertEquals(LocalLlmBackend.LITERT_LM, LocalLlmBackend.fromId("unknown_backend"))
        assertEquals(GeminiNanoVariant.FULL, GeminiNanoVariant.fromId("full"))
        assertEquals(GeminiNanoVariant.FAST, GeminiNanoVariant.fromId("fast"))
        assertEquals(GeminiNanoVariant.FULL, GeminiNanoVariant.fromId(null))

        assertEquals(ModelPreference.FULL, GeminiNanoManager.toModelPreference(GeminiNanoVariant.FULL))
        assertEquals(ModelPreference.FAST, GeminiNanoManager.toModelPreference(GeminiNanoVariant.FAST))

        assertEquals(
            ModelReleaseStage.STABLE to FeatureStatus.AVAILABLE,
            GeminiNanoManager.chooseBestStageStatus(
                stableStatus = FeatureStatus.AVAILABLE,
                previewStatus = FeatureStatus.AVAILABLE
            )
        )
        assertEquals(
            ModelReleaseStage.PREVIEW to FeatureStatus.AVAILABLE,
            GeminiNanoManager.chooseBestStageStatus(
                stableStatus = FeatureStatus.UNAVAILABLE,
                previewStatus = FeatureStatus.AVAILABLE
            )
        )
        assertEquals(
            ModelReleaseStage.STABLE to FeatureStatus.DOWNLOADABLE,
            GeminiNanoManager.chooseBestStageStatus(
                stableStatus = FeatureStatus.DOWNLOADABLE,
                previewStatus = FeatureStatus.UNAVAILABLE
            )
        )
        assertEquals(
            ModelReleaseStage.PREVIEW to FeatureStatus.DOWNLOADING,
            GeminiNanoManager.chooseBestStageStatus(
                stableStatus = FeatureStatus.UNAVAILABLE,
                previewStatus = FeatureStatus.DOWNLOADING
            )
        )
        assertEquals(
            ModelReleaseStage.STABLE to FeatureStatus.UNAVAILABLE,
            GeminiNanoManager.chooseBestStageStatus(
                stableStatus = FeatureStatus.UNAVAILABLE,
                previewStatus = FeatureStatus.UNAVAILABLE
            )
        )

        assertEquals(GeminiNanoAvailability.AVAILABLE, GeminiNanoManager.mapFeatureStatus(FeatureStatus.AVAILABLE))
        assertEquals(GeminiNanoAvailability.DOWNLOADABLE, GeminiNanoManager.mapFeatureStatus(FeatureStatus.DOWNLOADABLE))
        assertEquals(GeminiNanoAvailability.DOWNLOADING, GeminiNanoManager.mapFeatureStatus(FeatureStatus.DOWNLOADING))
        assertEquals(GeminiNanoAvailability.UNAVAILABLE, GeminiNanoManager.mapFeatureStatus(FeatureStatus.UNAVAILABLE))

        val defaultInputChars = GeminiNanoTextProcessor.computeMaxInputCharsPerPass(
            tokenLimit = null,
            preset = GemmaPromptPreset.CLEAN_AND_POLISH
        )
        val largeInputChars = GeminiNanoTextProcessor.computeMaxInputCharsPerPass(
            tokenLimit = 4_096,
            preset = GemmaPromptPreset.CLEAN_AND_POLISH
        )
        val longerSysPromptInputChars = GeminiNanoTextProcessor.computeMaxInputCharsPerPass(
            tokenLimit = 1_024,
            preset = GemmaPromptPreset.CLEAN_AND_POLISH,
            systemPromptChars = 600
        )
        assertTrue(defaultInputChars >= 320)
        assertTrue(largeInputChars > defaultInputChars)
        assertTrue(longerSysPromptInputChars <= defaultInputChars)

        val noThinkOut = GeminiNanoTextProcessor.computeMaxOutputTokensForPass(
            inputText = "um hey can we move the design review meeting to tomorrow morning",
            tokenLimit = 2_048,
            preset = GemmaPromptPreset.CLEAN_AND_POLISH,
            thinkingEnabled = false
        )
        val thinkOut = GeminiNanoTextProcessor.computeMaxOutputTokensForPass(
            inputText = "um hey can we move the design review meeting to tomorrow morning",
            tokenLimit = 2_048,
            preset = GemmaPromptPreset.CLEAN_AND_POLISH,
            thinkingEnabled = true
        )
        assertTrue(thinkOut > noThinkOut)
        assertTrue(thinkOut <= 1_280)

        val tightWindowOut = GeminiNanoTextProcessor.computeMaxOutputTokensForPass(
            inputText = List(80) { "word" }.joinToString(" "),
            tokenLimit = 1_024,
            preset = GemmaPromptPreset.CLEAN_AND_POLISH,
            thinkingEnabled = false,
            measuredPromptTokens = 880
        )
        assertTrue(
            "Output budget ($tightWindowOut) must stay strictly within remaining token window (<= 120)",
            tightWindowOut in 64..120
        )

        val defaultSettings = ModelSettings()
        val nanoActive = ModelSettings(
            earEnabled = true,
            punctEnabled = false,
            gemmaEnabled = true,
            localLlmBackend = LocalLlmBackend.GEMINI_NANO,
            geminiNanoVariant = GeminiNanoVariant.FAST
        )
        assertTrue(nanoActive.isGeminiNanoEnabled)
        assertFalse(nanoActive.isLocalLiteRtLlmEnabled)
        assertFalse(nanoActive.isModelLocallyRequired(DesertAntModel.GEMMA_4_E2B))
        assertTrue(nanoActive.canDeleteModel(DesertAntModel.GEMMA_4_E2B))
        assertEquals(defaultSettings.estimatedPeakRamMb, nanoActive.estimatedPeakRamMb)
        assertEquals(defaultSettings.activeDiskFootprintMb, nanoActive.activeDiskFootprintMb)

        val nemotronNano = ModelSettings(
            nemotronLiveModeEnabled = true,
            gemmaEnabled = true,
            llmProvider = com.voicebubble.openflow.settings.LlmProviderMode.LOCAL,
            localLlmBackend = LocalLlmBackend.GEMINI_NANO,
            geminiNanoVariant = GeminiNanoVariant.FAST
        )
        assertTrue(nemotronNano.isGeminiNanoEnabled)
        assertTrue(nemotronNano.isAiPostProcessingActive)
        assertEquals("Local · Nano Fast", nemotronNano.aiSectionSummaryLabel)
        assertEquals(DesertAntModel.NEMOTRON_3_5_INT8.sizeMb, nemotronNano.activeDiskFootprintMb)
        assertEquals(850, nemotronNano.estimatedPeakRamMb)
    }
}
