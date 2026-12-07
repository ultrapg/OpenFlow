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

import com.voicebubble.openflow.core.speech.FlowFieldContext
import com.voicebubble.openflow.core.speech.GemmaTextProcessor
import com.voicebubble.openflow.core.speech.MemoryPressureReport
import com.voicebubble.openflow.settings.Cleanup1Tone
import com.voicebubble.openflow.settings.DesertAntModel
import com.voicebubble.openflow.settings.DesertAntModelStorage
import com.voicebubble.openflow.settings.GemmaPromptPreset
import com.voicebubble.openflow.settings.LlmModelChoice
import com.voicebubble.openflow.settings.LlmPromptTier
import com.voicebubble.openflow.settings.LlmProviderMode
import com.voicebubble.openflow.settings.LlmRuntimeBackend
import com.voicebubble.openflow.settings.ModelDownloadManager
import com.voicebubble.openflow.settings.ModelSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale

class Cleanup1LlmTest {

    @Test
    fun `Cleanup 1 model catalog, download spec, and naming notice align`() {
        val model = DesertAntModel.CLEANUP_1
        val choice = LlmModelChoice.CLEANUP_1

        assertTrue(model.isLlmModel)
        assertEquals("cleanup_1", model.id)
        assertEquals(610, model.sizeMb)
        assertEquals(639_442_784L, model.expectedBytes)
        assertEquals("0.60 GB", model.sizeGbLabel)
        assertEquals("Spokenly Cleanup 1 by Spokenly", model.displayName)
        assertTrue(model.roleSummary.contains("Spokenly"))

        assertEquals(LlmRuntimeBackend.LLAMA_CPP, choice.runtimeBackend)
        assertEquals(LlmPromptTier.SPOKENLY_CLEANUP_1, choice.promptTier)
        assertEquals("cleanup-1-q8_0.gguf", choice.modelFileName)
        assertEquals("7 LANGS", choice.badgeLabel)
        assertFalse(choice.supportsThinking)
        assertTrue(choice.defaultDisableThinking)
        assertFalse(choice.supportsPrefaceKvPrefill)
        assertFalse(choice.supportsNpuBackend)
        assertFalse(choice.hasDynamicKvCache)
        assertTrue(LlmModelChoice.isSupportedId("cleanup_1"))
        assertEquals(LlmModelChoice.CLEANUP_1, LlmModelChoice.fromId("cleanup_1"))
        assertEquals(LlmModelChoice.CLEANUP_1, LlmModelChoice.fromId("CLEANUP_1"))

        val spec = ModelDownloadManager.MODEL_SPECS[model]
            ?: error("Missing MODEL_SPECS entry for CLEANUP_1")
        val artifact = spec.second.single()
        assertEquals("v1.0.0", spec.first)
        assertEquals(
            "https://huggingface.co/spokenly/cleanup-1-gguf/resolve/79936c95e5c0ea9162ae7a435e64cb3127020e36/cleanup-1-q8_0.gguf",
            artifact.downloadUrl
        )
        assertEquals("cleanup-1-q8_0.gguf", artifact.relativePath)
        assertEquals(639_442_784L, artifact.sizeBytes)
        assertEquals(
            "66509e0fe1578d2ac4b0773c79a6c83e8d6f218618dfe11e4532beacd999b6e8",
            artifact.sha256
        )

        // Default LLM remains S1-mini and Local AI stays disabled until explicitly opted in
        val defaults = ModelSettings()
        assertFalse(defaults.gemmaEnabled)
        assertEquals(LlmModelChoice.S1_MINI, defaults.selectedLlmModel)
        assertEquals(Cleanup1Tone.AUTO, defaults.cleanup1Tone)

        val enabledCleanup1 = ModelSettings(
            gemmaEnabled = true,
            llmProvider = LlmProviderMode.LOCAL,
            selectedLlmModel = LlmModelChoice.CLEANUP_1,
            cleanup1Tone = Cleanup1Tone.CASUAL
        )
        assertTrue(enabledCleanup1.isModelEnabled(DesertAntModel.CLEANUP_1))
        assertFalse(enabledCleanup1.isModelEnabled(DesertAntModel.S1_MINI))
        assertFalse(enabledCleanup1.isModelEnabled(DesertAntModel.GEMMA_4_E2B))
    }

    @Test
    fun `Cleanup1Tone resolves ids cleanly and maps prompt tone values`() {
        assertEquals(Cleanup1Tone.AUTO, Cleanup1Tone.fromId(null))
        assertEquals(Cleanup1Tone.AUTO, Cleanup1Tone.fromId("unknown"))
        assertNull(Cleanup1Tone.AUTO.controlValue)
        assertEquals("formal", Cleanup1Tone.FORMAL.controlValue)
        assertEquals("casual", Cleanup1Tone.CASUAL.controlValue)
        assertEquals("very casual", Cleanup1Tone.VERY_CASUAL.controlValue)
        assertEquals(Cleanup1Tone.VERY_CASUAL, Cleanup1Tone.fromId("very_casual"))
        assertEquals(Cleanup1Tone.VERY_CASUAL, Cleanup1Tone.fromId("very casual"))
    }

    @Test
    fun `buildCleanup1Prompt formats exact key order, app mapping, tone, and cursor context`() {
        assertEquals("Slack", GemmaTextProcessor.resolveCleanup1AppName("com.slack"))
        assertEquals("Gmail", GemmaTextProcessor.resolveCleanup1AppName("com.google.android.gm"))
        assertEquals("Obsidian", GemmaTextProcessor.resolveCleanup1AppName("md.obsidian"))
        assertNull(GemmaTextProcessor.resolveCleanup1AppName("com.unknown.app"))

        val autoPrompt = GemmaTextProcessor.buildCleanup1Prompt(
            transcript = "um let us\n  meet tomorrow",
            tone = Cleanup1Tone.AUTO,
            fieldContext = FlowFieldContext(
                packageName = "com.slack",
                textBeforeCursor = "Hey  team,\n",
                textAfterCursor = "Talk   soon."
            )
        )
        assertEquals(
            listOf(
                "app: Slack",
                "before: Hey team,",
                "after: Talk soon.",
                "text: um let us meet tomorrow",
                "out:"
            ).joinToString("\n"),
            autoPrompt
        )

        val veryCasualPrompt = GemmaTextProcessor.buildCleanup1Prompt(
            transcript = "wait no send it at three",
            tone = Cleanup1Tone.VERY_CASUAL,
            fieldContext = FlowFieldContext(
                packageName = "com.unknown.app",
                textBeforeCursor = "Ignored when chunked"
            ),
            includeCursorContext = false
        )
        assertEquals(
            listOf(
                "tone: very casual",
                "text: wait no send it at three",
                "out:"
            ).joinToString("\n"),
            veryCasualPrompt
        )
    }

    @Test
    fun `sanitizeCleanup1Output strips leading space, EOS tokens, and protects against hallucinations`() {
        assertEquals(
            "Let's meet tomorrow at 3 PM.",
            GemmaTextProcessor.sanitizeCleanup1Output(
                rawOutput = " Let's meet tomorrow at 3 PM.<|endoftext|>",
                fallbackInput = "let us meet tomorrow at three pm"
            )
        )
        assertEquals(
            "Hola, nos vemos mañana.",
            GemmaTextProcessor.sanitizeCleanup1Output(
                rawOutput = "out: Hola, nos vemos mañana.<|im_end|>",
                fallbackInput = "hola nos vemos mañana"
            )
        )
        assertEquals(
            "short dictation",
            GemmaTextProcessor.sanitizeCleanup1Output(
                rawOutput = "   <|endoftext|>  ",
                fallbackInput = "short dictation"
            )
        )
        val longGarbage = "word ".repeat(150)
        assertEquals(
            "hello world",
            GemmaTextProcessor.sanitizeCleanup1Output(
                rawOutput = longGarbage,
                fallbackInput = "hello world"
            )
        )
    }

    @Test
    fun `Cleanup 1 fast-path and llama_cpp runtime guards behave deterministically`() {
        val cleanText = "We shipped the new release this afternoon."
        assertFalse(
            "CASUAL tone must route through Cleanup 1 instead of fast-path bypass",
            GemmaTextProcessor.canBypassCleanup1FastPath(
                trimmedInput = cleanText,
                tone = Cleanup1Tone.CASUAL,
                fieldContext = FlowFieldContext.NONE,
                engineResolved = false
            )
        )
        assertFalse(
            "VERY_CASUAL tone must route through Cleanup 1 instead of fast-path bypass",
            GemmaTextProcessor.canBypassCleanup1FastPath(
                trimmedInput = cleanText,
                tone = Cleanup1Tone.VERY_CASUAL,
                fieldContext = FlowFieldContext.NONE,
                engineResolved = false
            )
        )
        assertTrue(
            "AUTO tone cleanly allows zero-LLM fast-path on short clean input",
            GemmaTextProcessor.canBypassCleanup1FastPath(
                trimmedInput = cleanText,
                tone = Cleanup1Tone.AUTO,
                fieldContext = FlowFieldContext.NONE,
                engineResolved = false
            )
        )

        val abundantMem = MemoryPressureReport(
            systemAvailMb = 6_000L,
            systemTotalMb = 12_000L,
            systemLowMemoryFlag = false,
            jvmUsedMb = 64L,
            jvmMaxMb = 512L,
            jvmFreeHeadroomMb = 400L,
            nativeAllocatedMb = 400L
        )
        assertFalse(abundantMem.canPrewarmLlmPromptCache(LlmModelChoice.CLEANUP_1))
        assertEquals(750L, GemmaTextProcessor.minCpuFallbackAvailRamMb(LlmModelChoice.CLEANUP_1))
        assertFalse(
            GemmaTextProcessor.shouldUseSpanPatchMode(
                segment = "Sentence one. ".repeat(30),
                preset = GemmaPromptPreset.CLEAN_AND_POLISH,
                llmChoice = LlmModelChoice.CLEANUP_1
            )
        )

        val tempRoot = kotlin.io.path.createTempDirectory("cleanup1_storage_test").toFile()
        try {
            val cleanupDir = File(tempRoot, "cleanup_1/v1.0.0").apply { mkdirs() }
            val s1Dir = File(tempRoot, "s1_mini/v1.0.0").apply { mkdirs() }
            val gguf = File(cleanupDir, "cleanup-1-q8_0.gguf").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
            val litert = File(s1Dir, "S1-mini_int8.litertlm").apply { writeBytes(byteArrayOf(5, 6, 7, 8)) }

            assertEquals(
                gguf,
                GemmaTextProcessor.resolveBestModelFile(
                    modelDir = cleanupDir,
                    llmChoice = LlmModelChoice.CLEANUP_1,
                    wantNpu = true
                )
            )
            assertTrue(DesertAntModelStorage.deleteModelDirectoryTree(File(tempRoot, "cleanup_1")))
            assertFalse(cleanupDir.exists())
            assertTrue("Deleting Cleanup 1 must preserve S1-mini", litert.exists())
            assertEquals("en", Locale.US.language)
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
