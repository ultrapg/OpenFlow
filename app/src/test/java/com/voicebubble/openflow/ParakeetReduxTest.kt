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

import com.voicebubble.openflow.core.speech.ParakeetReduxRecognizer
import com.voicebubble.openflow.settings.DesertAntModel
import com.voicebubble.openflow.settings.LlmModelChoice
import com.voicebubble.openflow.settings.LlmProviderMode
import com.voicebubble.openflow.settings.ModelDownloadManager
import com.voicebubble.openflow.settings.ModelSettings
import com.voicebubble.openflow.settings.PunctuationModelChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParakeetReduxTest {

    @Test
    fun `catalog metadata, artifact list, exact 208_330_200 byte sum, and SHA-256 hashes are valid`() {
        val model = DesertAntModel.PARAKEET_REDUX
        assertEquals("parakeet_redux", model.id)
        assertEquals("Parakeet Redux", model.shortLabel)
        assertEquals("Parakeet Redux 0.6B (Low RAM)", model.displayName)
        assertEquals(199, model.sizeMb)
        assertEquals(208_330_200L, model.expectedBytes)
        assertFalse(model.isRequired)
        assertFalse(model.isLlmModel)
        assertFalse(model.isPunctuationModel)

        val artifacts = ModelDownloadManager.MODEL_SPECS[model]?.second
        assertNotNull("Expected MODEL_SPECS entry for PARAKEET_REDUX", artifacts)
        artifacts!!
        assertEquals(4, artifacts.size)
        assertEquals(
            setOf(
                "nemo128.onnx",
                "encoder-model.w2a8.onnx",
                "decoder_joint-model.int8.onnx",
                "vocab.txt"
            ),
            artifacts.map { it.relativePath }.toSet()
        )

        val hexRegex = Regex("^[0-9a-f]{64}$")
        for (artifact in artifacts) {
            assertTrue("Positive size expected for ${artifact.relativePath}", artifact.sizeBytes > 0L)
            assertTrue(
                "Invalid SHA-256 hash for ${artifact.relativePath}",
                hexRegex.matches(artifact.sha256)
            )
            assertTrue(
                "Unexpected URL for ${artifact.relativePath}",
                artifact.downloadUrl?.startsWith(
                    "https://huggingface.co/Olicorne/parakeet-tdt-0.6b-v3-redux-onnx/resolve/main/"
                ) == true
            )
        }

        val totalBytes = artifacts.sumOf { it.sizeBytes }
        assertEquals(208_330_200L, totalBytes)
        assertEquals(model.expectedBytes, ModelDownloadManager.modelTotalBytes(model))
    }

    @Test
    fun `ModelSettings in Parakeet Redux mode computes ultra-low disk, RAM, mutual exclusivity, and Punct bypass`() {
        val standalone = ModelSettings(
            parakeetReduxModeEnabled = true,
            earEnabled = true,
            punctEnabled = false,
            gemmaEnabled = false
        )
        assertTrue(standalone.isModelEnabled(DesertAntModel.PARAKEET_REDUX))
        assertFalse(standalone.isModelEnabled(DesertAntModel.VOZ))
        assertFalse(standalone.isModelEnabled(DesertAntModel.EAR))
        assertFalse(standalone.isModelEnabled(DesertAntModel.PUNCT))
        assertFalse(standalone.isModelEnabled(DesertAntModel.MINILM_V2))
        assertFalse(standalone.isModelLocallyRequired(DesertAntModel.VOZ))
        assertTrue(standalone.canDeleteModel(DesertAntModel.VOZ))
        assertFalse(standalone.canDeleteModel(DesertAntModel.PARAKEET_REDUX))
        assertEquals(listOf(DesertAntModel.PARAKEET_REDUX), standalone.enabledModels())
        assertEquals(listOf(DesertAntModel.PARAKEET_REDUX), standalone.plannedLocalModels())
        assertEquals(199, standalone.activeDiskFootprintMb)
        assertEquals(290, standalone.estimatedPeakRamMb)
        assertEquals(290, standalone.plannedPeakRamMb())

        val withMiniLm = standalone.copy(
            punctEnabled = true,
            selectedPunctModel = PunctuationModelChoice.MINILM_V2
        )
        assertTrue(withMiniLm.isModelEnabled(DesertAntModel.MINILM_V2))
        assertFalse(withMiniLm.canDeleteModel(DesertAntModel.MINILM_V2))
        assertEquals(
            listOf(DesertAntModel.PARAKEET_REDUX, DesertAntModel.MINILM_V2),
            withMiniLm.enabledModels()
        )
        assertEquals(199 + DesertAntModel.MINILM_V2.sizeMb, withMiniLm.activeDiskFootprintMb)
        assertEquals(290 + PunctuationModelChoice.MINILM_V2.estimatedIncrementalRamMb, withMiniLm.estimatedPeakRamMb)
        assertEquals(335, withMiniLm.estimatedPeakRamMb)

        val withS1Mini = withMiniLm.copy(
            gemmaEnabled = true,
            llmProvider = LlmProviderMode.LOCAL,
            selectedLlmModel = LlmModelChoice.S1_MINI
        )
        assertTrue(withS1Mini.isModelEnabled(DesertAntModel.S1_MINI))
        assertTrue("AI post-processing should allow deleting bypassed MiniLM V2", withS1Mini.canDeleteModel(DesertAntModel.MINILM_V2))
        assertEquals(290 + LlmModelChoice.S1_MINI.estimatedIncrementalRamMb, withS1Mini.estimatedPeakRamMb)
        assertEquals(740, withS1Mini.estimatedPeakRamMb)
    }

    @Test
    fun `ParakeetReduxRecognizer adapts window length and encoder threads under low RAM pressure`() {
        assertEquals(12 * 16_000, ParakeetReduxRecognizer.resolveMaxWindowSamples(lowMemoryPressure = true))
        assertEquals(18 * 16_000, ParakeetReduxRecognizer.resolveMaxWindowSamples(lowMemoryPressure = false))

        assertEquals(2, ParakeetReduxRecognizer.resolveEncoderThreads(availableCores = 8, lowMemoryPressure = true))
        assertEquals(4, ParakeetReduxRecognizer.resolveEncoderThreads(availableCores = 8, lowMemoryPressure = false))
        assertEquals(1, ParakeetReduxRecognizer.resolveEncoderThreads(availableCores = 1, lowMemoryPressure = false))
        assertEquals(1, ParakeetReduxRecognizer.resolveEncoderThreads(availableCores = 0, lowMemoryPressure = true))
    }
}
