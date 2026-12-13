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

import com.voicebubble.openflow.core.speech.CleanupTaggerV3Processor
import com.voicebubble.openflow.core.speech.CleanupTaggerV3Processor.Companion.ActionKind
import com.voicebubble.openflow.core.speech.CleanupTaggerV3Processor.Companion.CrfWeights
import com.voicebubble.openflow.core.speech.CleanupTaggerV3Processor.Companion.ProtectedTerms
import com.voicebubble.openflow.settings.CleanupTaggerStyle
import com.voicebubble.openflow.settings.DesertAntModel
import com.voicebubble.openflow.settings.LlmModelChoice
import com.voicebubble.openflow.settings.LlmPromptTier
import com.voicebubble.openflow.settings.LlmProviderMode
import com.voicebubble.openflow.settings.LlmRuntimeBackend
import com.voicebubble.openflow.settings.ModelDownloadManager
import com.voicebubble.openflow.settings.ModelSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanupTaggerV3Test {

    @Test
    fun `CleanupTagger V3_1 is the default Local AI model while AI Formatting remains OFF by default`() {
        val defaults = ModelSettings()
        assertFalse("AI post-processing must remain OFF on fresh installs", defaults.gemmaEnabled)
        assertEquals(LlmProviderMode.LOCAL, defaults.llmProvider)
        assertEquals(LlmModelChoice.CLEANUP_TAGGER_V3_1, defaults.selectedLlmModel)
        assertEquals(CleanupTaggerStyle.PROSE, defaults.cleanupTaggerStyle)
        assertTrue(defaults.gemmaDisableThinking)

        val enabled = defaults.copy(gemmaEnabled = true)
        assertTrue(enabled.isModelEnabled(DesertAntModel.CLEANUP_TAGGER_V3_1))
        assertFalse(enabled.isModelEnabled(DesertAntModel.S1_MINI))
        assertFalse(enabled.isModelEnabled(DesertAntModel.CLEANUP_1))
        assertFalse(enabled.isModelEnabled(DesertAntModel.GEMMA_4_E2B))
    }

    @Test
    fun `CleanupTagger V3_1 catalog metadata and download artifacts match verified Anomaly release`() {
        val model = DesertAntModel.CLEANUP_TAGGER_V3_1
        val choice = LlmModelChoice.CLEANUP_TAGGER_V3_1

        assertTrue(model.isLlmModel)
        assertFalse(model.isExperimental)
        assertEquals("cleanup_tagger_v3_1", model.id)
        assertEquals(26, model.sizeMb)
        assertEquals(26_975_342L, model.expectedBytes)

        assertEquals(model, choice.desertAntModel)
        assertEquals("DEFAULT", choice.badgeLabel)
        assertEquals("26 MB", choice.displaySizeLabel)
        assertEquals("26 MB", choice.speedAndRamSummary)
        assertTrue(choice.supportsNpuBackend)
        assertFalse(choice.supportsThinking)
        assertEquals(LlmRuntimeBackend.ONNX_TAGGER, choice.runtimeBackend)
        assertEquals(LlmPromptTier.ANOMALY_CLEANUP_TAGGER_V3, choice.promptTier)

        val spec = ModelDownloadManager.MODEL_SPECS[model]
        assertNotNull(spec)
        assertEquals("v1.0.0", spec!!.first)
        val zipArtifact = spec.second.single()
        assertEquals("HexCleanupTagger-3-onnx.zip", zipArtifact.relativePath)
        assertEquals(26_975_342L, zipArtifact.sizeBytes)
        assertEquals(
            "e8e468e3e36b45a0c62f6aab136a49ecb0de451e43690f02bffe5303140c42ce",
            zipArtifact.sha256
        )

        val extracted = ModelDownloadManager.CLEANUP_TAGGER_V3_1_EXTRACTED_ARTIFACTS
        assertEquals(3, extracted.size)
        assertEquals(
            listOf("cleanup_tagger_v3.int8.onnx", "tokenizer.json", "runtime.json"),
            extracted.map { it.relativePath }
        )
        val shaRegex = Regex("^[0-9a-f]{64}$")
        for (artifact in extracted) {
            assertTrue("Expected positive byte size for ${artifact.relativePath}", artifact.sizeBytes > 0L)
            assertTrue("Expected 64-char hex sha256 for ${artifact.relativePath}", shaRegex.matches(artifact.sha256))
        }
    }

    @Test
    fun `CleanupTaggerStyle parses ids cleanly and falls back to PROSE`() {
        assertEquals(CleanupTaggerStyle.PROSE, CleanupTaggerStyle.fromId("prose"))
        assertEquals(CleanupTaggerStyle.CASUAL, CleanupTaggerStyle.fromId("CASUAL"))
        assertEquals(CleanupTaggerStyle.PROSE, CleanupTaggerStyle.fromId("unknown"))
        assertEquals(CleanupTaggerStyle.PROSE, CleanupTaggerStyle.fromId(null))
        assertEquals("<style:prose>", CleanupTaggerStyle.PROSE.prefixToken)
        assertEquals("<style:casual>", CleanupTaggerStyle.CASUAL.prefixToken)
    }

    @Test
    fun `atomize preserves whitespace and keeps opaque URLs and emails intact`() {
        val sample = "  hello world  "
        val atomized = CleanupTaggerV3Processor.atomize(sample)
        assertEquals("  ", atomized.leading)
        assertEquals(2, atomized.items.size)
        assertEquals("hello", atomized.items[0].core)
        assertEquals(" ", atomized.items[0].trailingSep)
        assertEquals("world", atomized.items[1].core)
        assertEquals("  ", atomized.items[1].trailingSep)
        val rebuilt = atomized.leading + atomized.items.joinToString("") { it.core + it.trailingSep }
        assertEquals(sample, rebuilt)

        val opaque = CleanupTaggerV3Processor.atomize("visit https://example.com/a-b or bob@example.com")
        assertEquals(listOf("visit", "https://example.com/a-b", "or", "bob@example.com"), opaque.modelWords())
    }

    @Test
    fun `CRF Viterbi and transition constraints select valid optimal label sequences`() {
        val crf = CrfWeights.zeros(3)
        val emissions = arrayOf(
            floatArrayOf(0.1f, 2.5f, 0.2f),
            floatArrayOf(0.3f, 0.4f, 3.0f),
            floatArrayOf(2.0f, 0.1f, 0.5f)
        )
        assertEquals(listOf(1, 2, 0), crf.viterbi(emissions).toList())

        val spanCrf = CleanupTaggerV3Processor.buildSpanCrf()
        assertTrue(spanCrf.start[2].isInfinite() && spanCrf.start[2] < 0.0)
        assertEquals(0.0, spanCrf.start[1], 0.0)

        val actionCrf = CleanupTaggerV3Processor.buildActionCrf(CrfWeights.zeros(15), keepBias = 1.0)
        assertTrue(actionCrf.start[0] > actionCrf.start[1])
        assertTrue(CleanupTaggerV3Processor.actionAllowed(4, 5))
        assertFalse(CleanupTaggerV3Processor.actionAllowed(4, 0))
    }

    @Test
    fun `ProtectedTerms and enforceSafetyVetoes block unsafe deletions of negations and locked terms`() {
        val terms = ProtectedTerms.create(listOf("OpenFlow", "Kotlin"))
        assertTrue(terms.contains("OpenFlow!"))
        assertTrue(terms.contains("kotlin"))
        assertFalse(terms.contains("dictation"))

        val words = listOf("do", "not", "delete", "OpenFlow")
        val actions = arrayOf(
            ActionKind.KEEP,
            ActionKind.DELETE_FILLER,
            ActionKind.KEEP,
            ActionKind.DELETE_RESTART
        )
        val restored = CleanupTaggerV3Processor.enforceSafetyVetoes(
            words = words,
            actions = actions,
            paired = BooleanArray(words.size),
            terms = terms
        )
        assertEquals(2, restored)
        assertEquals(ActionKind.KEEP, actions[1])
        assertEquals(ActionKind.KEEP, actions[3])
    }

    @Test
    fun `deterministic ITN formats numbers currencies percentages and URLs cleanly`() {
        assertEquals(
            "\$42.50",
            CleanupTaggerV3Processor.formatNumber(listOf("forty", "two", "dollars", "and", "fifty", "cents"))
        )
        assertEquals(
            "25%",
            CleanupTaggerV3Processor.formatNumber(listOf("twenty", "five", "percent"))
        )
        assertNull(
            CleanupTaggerV3Processor.formatNumber(listOf("five"), next = "hundred")
        )
        assertEquals(
            "example.com",
            CleanupTaggerV3Processor.formatUrl(listOf("example", "dot", "com"))
        )
    }
}
