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

import com.voicebubble.openflow.core.speech.AppContextCategory
import com.voicebubble.openflow.core.speech.FlowFieldContext
import com.voicebubble.openflow.core.speech.GemmaMemoryMode
import com.voicebubble.openflow.core.speech.GemmaTextProcessor
import com.voicebubble.openflow.core.speech.MemoryPressureReport
import com.voicebubble.openflow.settings.DesertAntModel
import com.voicebubble.openflow.settings.DesertAntModelStorage
import com.voicebubble.openflow.settings.GemmaPromptPreset
import com.voicebubble.openflow.settings.HardwareAccelerator
import com.voicebubble.openflow.settings.LlmModelChoice
import com.voicebubble.openflow.settings.LlmPromptTier
import com.voicebubble.openflow.settings.LlmProviderMode
import com.voicebubble.openflow.settings.LlmRuntimeBackend
import com.voicebubble.openflow.settings.ModelDownloadManager
import com.voicebubble.openflow.settings.ModelSettings
import com.voicebubble.openflow.settings.NemotronChunkSize
import com.voicebubble.openflow.settings.ParakeetUltraVariant
import com.voicebubble.openflow.settings.PunctuationModelChoice
import com.voicebubble.openflow.settings.S1MiniContextMode
import com.voicebubble.openflow.settings.S1MiniStructure
import com.voicebubble.openflow.settings.S1MiniStyling
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class S1MiniLlmTest {

    @Test
    fun `S1-mini catalog spec SHA-256 size and Superwhisper naming contract match verified artifact`() {
        val model = DesertAntModel.S1_MINI
        val choice = LlmModelChoice.S1_MINI

        assertTrue(model.isLlmModel)
        assertFalse(model.isExperimental)
        assertEquals("s1_mini", model.id)
        assertEquals("S1-mini", model.shortLabel)
        assertTrue(model.displayName.contains("S1-mini"))
        assertTrue(model.displayName.contains("Superwhisper"))
        assertEquals(767, model.sizeMb)
        assertEquals(804_754_240L, model.expectedBytes)
        assertEquals("0.75 GB", model.sizeGbLabel)

        assertEquals(model, choice.desertAntModel)
        assertEquals("s1-mini-q8_0.gguf", choice.modelFileName)
        assertEquals("ENGLISH", choice.badgeLabel)
        assertEquals("0.75 GB", choice.speedAndRamSummary)
        assertTrue(choice.description.contains("Superwhisper"))
        assertFalse(choice.supportsThinking)
        assertTrue(choice.supportsNpuBackend)
        assertTrue(choice.defaultDisableThinking)
        assertFalse(choice.supportsPrefaceKvPrefill)
        assertFalse(choice.hasDynamicKvCache)
        assertEquals(LlmRuntimeBackend.LLAMA_CPP, choice.runtimeBackend)
        assertEquals(LlmPromptTier.SUPERWHISPER_S1_MINI, choice.promptTier)
        assertEquals(4_096, choice.preferredMaxContextTokens)
        assertEquals(1, choice.samplerTopK)
        assertEquals(1.0, choice.samplerTopP, 0.0)
        assertEquals(0.0, choice.samplerTemperature, 0.0)

        assertEquals("v1.0.0", DesertAntModelStorage.modelRevision(model))

        val spec = ModelDownloadManager.MODEL_SPECS[model]
        assertNotNull(spec)
        assertEquals("v1.0.0", spec!!.first)
        val artifact = spec.second.single()
        assertEquals("s1-mini-q8_0.gguf", artifact.relativePath)
        assertEquals(804_754_240L, artifact.sizeBytes)
        assertEquals(
            "19ddecf5dd46cb37ea13ce78d013c197b39c0bc69b880ea0b3f7c16528ddb52e",
            artifact.sha256
        )
        assertEquals(
            "https://huggingface.co/mradermacher/s1-mini-GGUF/resolve/f46488282bc2417789271ea5dab6b85c423f9439/s1-mini.Q8_0.gguf",
            artifact.downloadUrl
        )
    }

    @Test
    fun `ModelSettings defaults and upgrade migration favor S1-mini without overriding active Gemma installs`() {
        val defaults = ModelSettings()
        assertFalse("AI post-processing remains OFF on fresh install", defaults.gemmaEnabled)
        assertEquals(LlmModelChoice.CLEANUP_TAGGER_V3_1, defaults.selectedLlmModel)
        assertEquals(S1MiniStyling.SEMI_FORMAL, defaults.s1MiniStyling)
        assertEquals(S1MiniStructure.PROSE, defaults.s1MiniStructure)
        assertEquals(S1MiniContextMode.AUTO, defaults.s1MiniContextMode)
        assertTrue(defaults.gemmaDisableThinking)

        // Upgrade migration decision table
        assertTrue(
            ModelSettings.shouldMigrateDefaultLlmToS1Mini(
                alreadyMigrated = false,
                rawSelectedId = null,
                gemmaEnabled = false,
                gemmaDownloaded = false
            )
        )
        assertTrue(
            ModelSettings.shouldMigrateDefaultLlmToS1Mini(
                alreadyMigrated = false,
                rawSelectedId = "gemma4_e2b",
                gemmaEnabled = false,
                gemmaDownloaded = false
            )
        )
        assertFalse(
            ModelSettings.shouldMigrateDefaultLlmToS1Mini(
                alreadyMigrated = false,
                rawSelectedId = "gemma4_e2b",
                gemmaEnabled = true,
                gemmaDownloaded = false
            )
        )
        assertFalse(
            ModelSettings.shouldMigrateDefaultLlmToS1Mini(
                alreadyMigrated = false,
                rawSelectedId = "gemma4_e2b",
                gemmaEnabled = false,
                gemmaDownloaded = true
            )
        )
        assertFalse(
            ModelSettings.shouldMigrateDefaultLlmToS1Mini(
                alreadyMigrated = true,
                rawSelectedId = "gemma4_e2b",
                gemmaEnabled = false,
                gemmaDownloaded = false
            )
        )
    }

    @Test
    fun `S1-mini enforces single-LLM exclusivity RAM accounting and Model Storage deletion rules`() {
        val vozWithS1 = ModelSettings(
            earEnabled = true,
            punctEnabled = true,
            selectedPunctModel = PunctuationModelChoice.MINILM_V2,
            gemmaEnabled = true,
            llmProvider = LlmProviderMode.LOCAL,
            selectedLlmModel = LlmModelChoice.S1_MINI
        )
        assertTrue(vozWithS1.isModelEnabled(DesertAntModel.S1_MINI))
        assertFalse(vozWithS1.isModelEnabled(DesertAntModel.GEMMA_4_E2B))
        assertFalse(vozWithS1.canDeleteModel(DesertAntModel.S1_MINI))
        assertTrue(vozWithS1.canDeleteModel(DesertAntModel.GEMMA_4_E2B))
        assertTrue("Active S1-mini bypasses punctuation restorer", vozWithS1.canDeleteModel(DesertAntModel.MINILM_V2))
        assertEquals(1450 + 450, vozWithS1.estimatedPeakRamMb)
        assertEquals(1187 + 10 + 35 + 767, vozWithS1.activeDiskFootprintMb)

        val parakeetWithS1 = ModelSettings(
            parakeetUltraModeEnabled = true,
            parakeetUltraVariant = ParakeetUltraVariant.LITERT_NPU,
            gemmaEnabled = true,
            llmProvider = LlmProviderMode.LOCAL,
            selectedLlmModel = LlmModelChoice.S1_MINI
        )
        assertEquals(listOf(DesertAntModel.PARAKEET_ULTRA, DesertAntModel.S1_MINI), parakeetWithS1.enabledModels())
        assertEquals(1207 + 200 + 450, parakeetWithS1.estimatedPeakRamMb)
        assertEquals("Local · S1-mini", parakeetWithS1.aiSectionSummaryLabel)

        val nemotronWithS1 = ModelSettings(
            nemotronLiveModeEnabled = true,
            nemotronChunkSize = NemotronChunkSize.MS_560,
            gemmaEnabled = true,
            llmProvider = LlmProviderMode.LOCAL,
            selectedLlmModel = LlmModelChoice.S1_MINI
        )
        assertEquals(listOf(DesertAntModel.NEMOTRON_3_5_INT8, DesertAntModel.S1_MINI), nemotronWithS1.enabledModels())
        assertEquals(850 + 450, nemotronWithS1.estimatedPeakRamMb)
    }

    @Test
    fun `S1-mini builds exact Superwhisper control-line user prompts and invariant KV-cache keys`() {
        val rawSpeech = "um hey sarah let's send the report at two thirty pm"
        val emailPrompt = GemmaTextProcessor.buildS1MiniUserPrompt(
            transcript = rawSpeech,
            styling = S1MiniStyling.FORMAL,
            structure = S1MiniStructure.LISTS,
            contextMode = S1MiniContextMode.AUTO,
            fieldContext = FlowFieldContext(appCategory = AppContextCategory.EMAIL)
        )
        assertEquals(
            "[Styling: formal] [Structure: lists] [Context: email]\num hey sarah let's send the report at two thirty pm",
            emailPrompt
        )
        assertFalse(emailPrompt.contains("<transcript>"))

        val chatPrompt = GemmaTextProcessor.buildS1MiniUserPrompt(
            transcript = rawSpeech,
            styling = S1MiniStyling.CASUAL,
            structure = S1MiniStructure.PROSE,
            contextMode = S1MiniContextMode.AUTO,
            fieldContext = FlowFieldContext(appCategory = AppContextCategory.PERSONAL_MESSAGING)
        )
        assertTrue(chatPrompt.startsWith("[Styling: casual] [Structure: prose] [Context: general]\n"))

        val explicitEmailInChat = GemmaTextProcessor.buildS1MiniUserPrompt(
            transcript = rawSpeech,
            styling = S1MiniStyling.SEMI_CASUAL,
            structure = S1MiniStructure.PROSE,
            contextMode = S1MiniContextMode.EMAIL,
            fieldContext = FlowFieldContext(appCategory = AppContextCategory.PERSONAL_MESSAGING)
        )
        assertTrue(explicitEmailInChat.startsWith("[Styling: semi-casual] [Structure: prose] [Context: email]\n"))

        // System instruction in local mode is always the exact baked-in S1-mini normalizer instruction
        assertEquals(
            GemmaTextProcessor.S1_MINI_SYSTEM_PROMPT,
            GemmaTextProcessor.buildSystemInstruction(
                preset = GemmaPromptPreset.CUSTOM,
                customPrompt = "Translate to French",
                llmChoice = LlmModelChoice.S1_MINI,
                llmProvider = LlmProviderMode.LOCAL
            )
        )

        // KV cache key stays invariant across app categories so S1-mini never invalidates pre-prefilled KV state
        val keyEmail = GemmaTextProcessor.buildSystemPromptCacheKey(
            preset = GemmaPromptPreset.CUSTOM,
            customPrompt = "ignored",
            customVocabulary = listOf("OpenFlow"),
            fieldContext = FlowFieldContext(appCategory = AppContextCategory.EMAIL),
            disableThinking = false,
            llmChoice = LlmModelChoice.S1_MINI
        )
        val keyGeneral = GemmaTextProcessor.buildSystemPromptCacheKey(
            preset = GemmaPromptPreset.CLEAN_AND_POLISH,
            customPrompt = "",
            customVocabulary = emptyList(),
            fieldContext = FlowFieldContext(appCategory = AppContextCategory.GENERAL),
            disableThinking = true,
            llmChoice = LlmModelChoice.S1_MINI
        )
        assertEquals(keyEmail, keyGeneral)
    }

    @Test
    fun `S1-mini backend guards disable thinking NPU span-patch and scale co-residency cleanly`() {
        val s1 = LlmModelChoice.S1_MINI

        // Even if .litertlm metadata reports thinking.declared=true, S1-mini enforces non-thinking
        assertFalse(GemmaTextProcessor.resolveEffectiveSupportsThinking(s1, metadataSupportsThinking = true))
        assertFalse(GemmaTextProcessor.shouldEnableThinkingForSegment("one, wait no two", GemmaPromptPreset.CUSTOM, s1))

        // S1-mini runs on llama.cpp + Qualcomm Hexagon HTP NPU
        assertTrue(
            GemmaTextProcessor.shouldAllowNpuBackend(
                llmChoice = s1,
                accelerator = HardwareAccelerator.AUTO,
                hasHardwareNpu = true,
                hasCustomNpuModelFile = false
            )
        )
        assertTrue(
            GemmaTextProcessor.shouldAllowNpuBackend(
                llmChoice = s1,
                accelerator = HardwareAccelerator.NPU,
                hasHardwareNpu = true,
                hasCustomNpuModelFile = false
            )
        )
        assertEquals(900L, GemmaTextProcessor.minCpuFallbackAvailRamMb(s1))
        assertEquals(
            listOf(4_096),
            GemmaTextProcessor.selectTokenWindowCandidates(
                memoryMode = GemmaMemoryMode.LOW_MEMORY,
                llmChoice = s1
            )
        )

        // Span-patch diff-editor prompts must never be used with S1-mini
        val longProse = "We reviewed the deployment plan this morning and everything looks ready for release across all devices without any blocking regressions."
        assertFalse(
            GemmaTextProcessor.shouldUseSpanPatchMode(
                segment = "$longProse $longProse",
                preset = GemmaPromptPreset.CLEAN_AND_POLISH,
                fieldContext = FlowFieldContext.NONE,
                llmChoice = s1
            )
        )

        // Fast-path only bypasses when S1-mini is in neutral Semi-Formal + Prose + General mode
        val cleanText = "Testing one two."
        assertFalse(
            GemmaTextProcessor.canBypassS1MiniFastPath(
                trimmedInput = cleanText,
                styling = S1MiniStyling.CASUAL,
                structure = S1MiniStructure.PROSE,
                contextMode = S1MiniContextMode.GENERAL,
                fieldContext = FlowFieldContext.NONE
            )
        )
        assertFalse(
            GemmaTextProcessor.canBypassS1MiniFastPath(
                trimmedInput = cleanText,
                styling = S1MiniStyling.SEMI_FORMAL,
                structure = S1MiniStructure.LISTS,
                contextMode = S1MiniContextMode.GENERAL,
                fieldContext = FlowFieldContext.NONE
            )
        )

        // 6 GB phone with 1,800 MB free keeps S1-mini co-resident where Gemma 4 E2B must stage sequentially
        val sixGbReport = MemoryPressureReport(
            systemAvailMb = 1_800L,
            systemTotalMb = 5_800L,
            systemLowMemoryFlag = false,
            jvmUsedMb = 48L,
            jvmMaxMb = 256L,
            jvmFreeHeadroomMb = 180L,
            nativeAllocatedMb = 1_100L
        )
        assertFalse(sixGbReport.canPrewarmLlmPromptCache(s1))
        assertTrue(
            sixGbReport.canKeepVozAndLlmCoResident(
                llmChoice = s1,
                vozAlreadyLoaded = true,
                llmAlreadyLoaded = false
            )
        )
        assertFalse(
            sixGbReport.canKeepVozAndLlmCoResident(
                llmChoice = LlmModelChoice.GEMMA_4_E2B,
                vozAlreadyLoaded = true,
                llmAlreadyLoaded = false
            )
        )
    }

    @Test
    fun `S1-mini ChatML prompt disables thinking explicitly and obsolete LiteRT-LM cleanup preserves Q8_0 GGUF`() {
        val userPrompt = GemmaTextProcessor.buildS1MiniUserPrompt(
            transcript = "um hello there",
            styling = S1MiniStyling.SEMI_FORMAL,
            structure = S1MiniStructure.PROSE,
            contextMode = S1MiniContextMode.GENERAL,
            fieldContext = FlowFieldContext.NONE
        )
        val chatMl = GemmaTextProcessor.buildS1MiniChatMlPrompt(userPrompt)
        assertTrue(chatMl.startsWith("<|im_start|>system\n${GemmaTextProcessor.S1_MINI_SYSTEM_PROMPT}<|im_end|>\n"))
        assertTrue(chatMl.contains("<|im_start|>user\n$userPrompt<|im_end|>\n"))
        assertTrue(chatMl.endsWith("<|im_start|>assistant\n<think>\n\n</think>\n\n"))

        val root = Files.createTempDirectory("s1_mini_cleanup_test").toFile()
        try {
            val s1Root = File(root, "s1_mini")
            val revDir = File(s1Root, "v1.0.0").apply { mkdirs() }
            val obsolete = File(revDir, "S1-mini_int8.litertlm").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            val obsoletePart = File(revDir, "S1-mini_int8.litertlm.part").apply { writeBytes(byteArrayOf(4)) }
            val keepGguf = File(revDir, "s1-mini-q8_0.gguf").apply { writeBytes(byteArrayOf(5, 6, 7, 8)) }
            val extraCache = File(root, "litert_llm_cache/s1_mini").apply {
                mkdirs()
                File(this, "stale.bin").writeBytes(byteArrayOf(9))
            }
            val stamp = File(revDir, ".openflow_verified").apply {
                writeText("S1-mini_int8.litertlm\t3\t1\tabc\ns1-mini-q8_0.gguf\t4\t1\tdef\n")
            }

            val removed = DesertAntModelStorage.cleanupOrphanedS1MiniLiteRtFilesInDir(
                s1ModelRoot = s1Root,
                revision = "v1.0.0",
                extraCacheDirs = listOf(extraCache)
            )
            assertTrue(removed >= 3)
            assertFalse(obsolete.exists())
            assertFalse(obsoletePart.exists())
            assertFalse(extraCache.exists())
            assertTrue(keepGguf.exists())
            val remainingStamp = stamp.readText()
            assertFalse(remainingStamp.contains("S1-mini_int8.litertlm"))
            assertTrue(remainingStamp.contains("s1-mini-q8_0.gguf"))
        } finally {
            root.deleteRecursively()
        }
    }
}
