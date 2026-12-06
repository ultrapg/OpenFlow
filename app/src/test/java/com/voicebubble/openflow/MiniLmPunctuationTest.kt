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

import com.voicebubble.openflow.core.speech.PunctuationRestorer
import com.voicebubble.openflow.core.speech.UnigramSentencePieceTokenizer
import com.voicebubble.openflow.core.speech.applyMiniLmPunctuationAndCasing
import com.voicebubble.openflow.core.speech.parseWordToken
import com.voicebubble.openflow.settings.DesertAntModel
import com.voicebubble.openflow.settings.DesertAntModelStorage
import com.voicebubble.openflow.settings.LlmModelChoice
import com.voicebubble.openflow.settings.LlmProviderMode
import com.voicebubble.openflow.settings.ModelDownloadManager
import com.voicebubble.openflow.settings.ModelSettings
import com.voicebubble.openflow.settings.NemotronChunkSize
import com.voicebubble.openflow.settings.ParakeetUltraVariant
import com.voicebubble.openflow.settings.PunctuationModelChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MiniLmPunctuationTest {

    private val sha256Regex = Regex("^[0-9a-f]{64}$")

    @Test
    fun `DesertAntModel MINILM_V2 specs and pinned HF artifacts are valid`() {
        val model = DesertAntModel.MINILM_V2
        assertEquals(35, model.sizeMb)
        assertEquals(36_764_638L, model.expectedBytes)
        assertTrue(model.isPunctuationModel)
        assertTrue(DesertAntModel.PUNCT.isPunctuationModel)
        assertFalse(DesertAntModel.VOZ.isPunctuationModel)
        assertEquals("v1.0.0", DesertAntModelStorage.modelRevision(model))
        assertEquals(36_764_638L, ModelDownloadManager.modelTotalBytes(model))

        val (rev, artifacts) = ModelDownloadManager.MODEL_SPECS[model]!!
        assertEquals("v1.0.0", rev)
        assertEquals(2, artifacts.size)

        val onnx = artifacts[0]
        assertEquals("model_quantized.onnx", onnx.relativePath)
        assertEquals(34_371_782L, onnx.sizeBytes)
        assertEquals("2ffa7fec179a528d319d9a08a4d60df13e68f13cea9e794dd6ef208b5fa00f6b", onnx.sha256)
        assertTrue(sha256Regex.matches(onnx.sha256))
        assertTrue(
            onnx.downloadUrl!!.contains("ldenoue/punctuator-multilingual-minilm-v2/resolve/970138a82387e72360e9e3591cd5237a9f47ec5c/onnx/model_quantized.onnx")
        )

        val tok = artifacts[1]
        assertEquals("tokenizer.json", tok.relativePath)
        assertEquals(2_392_856L, tok.sizeBytes)
        assertEquals("df45d9da01151c111d5ccdc39ac4ae51899197879f295db0bd521136af468ca5", tok.sha256)
        assertTrue(sha256Regex.matches(tok.sha256))
        assertTrue(
            tok.downloadUrl!!.contains("ldenoue/punctuator-multilingual-minilm-v2/resolve/970138a82387e72360e9e3591cd5237a9f47ec5c/onnx/tokenizer.json")
        )
    }

    @Test
    fun `PunctuationModelChoice resolves IDs and DesertAntModel mappings cleanly`() {
        assertEquals(PunctuationModelChoice.PUNCT, PunctuationModelChoice.fromId("punct"))
        assertEquals(PunctuationModelChoice.MINILM_V2, PunctuationModelChoice.fromId("minilm_v2"))
        assertEquals(PunctuationModelChoice.MINILM_V2, PunctuationModelChoice.fromId("MINILM_V2"))
        assertEquals(PunctuationModelChoice.PUNCT, PunctuationModelChoice.fromId("unknown"))
        assertEquals(PunctuationModelChoice.PUNCT, PunctuationModelChoice.fromId(null))

        assertEquals(PunctuationModelChoice.PUNCT, PunctuationModelChoice.fromDesertAntModel(DesertAntModel.PUNCT))
        assertEquals(PunctuationModelChoice.MINILM_V2, PunctuationModelChoice.fromDesertAntModel(DesertAntModel.MINILM_V2))
        assertNull(PunctuationModelChoice.fromDesertAntModel(DesertAntModel.VOZ))
    }

    @Test
    fun `ModelSettings matrix accounts for MiniLM V2 across Voz Parakeet Nemotron and AI modes`() {
        val defaults = ModelSettings()
        assertEquals(PunctuationModelChoice.PUNCT, defaults.selectedPunctModel)
        assertFalse(defaults.isPunctEffectivelyActive)

        // 1. Voz + Ear + MiniLM V2 (35 MB disk, +45 MB incremental RAM)
        val vozMiniLm = ModelSettings(
            earEnabled = true,
            punctEnabled = true,
            selectedPunctModel = PunctuationModelChoice.MINILM_V2
        )
        assertTrue(vozMiniLm.isPunctEffectivelyActive)
        assertEquals(1232, vozMiniLm.activeDiskFootprintMb) // 1187 + 10 + 35
        assertEquals(1495, vozMiniLm.estimatedPeakRamMb) // 1400 + 50 + 45
        assertEquals(1495, vozMiniLm.plannedPeakRamMb())
        assertEquals(
            listOf(DesertAntModel.VOZ, DesertAntModel.EAR, DesertAntModel.MINILM_V2),
            vozMiniLm.enabledModels()
        )
        assertEquals(
            listOf(DesertAntModel.VOZ, DesertAntModel.EAR, DesertAntModel.MINILM_V2),
            vozMiniLm.plannedLocalModels()
        )
        assertTrue(vozMiniLm.isModelEnabled(DesertAntModel.MINILM_V2))
        assertFalse(vozMiniLm.isModelEnabled(DesertAntModel.PUNCT))
        assertFalse(vozMiniLm.canDeleteModel(DesertAntModel.MINILM_V2))
        assertTrue(vozMiniLm.canDeleteModel(DesertAntModel.PUNCT))

        // 2. Parakeet Ultra + MiniLM V2
        val parakeetMiniLm = ModelSettings(
            parakeetUltraModeEnabled = true,
            parakeetUltraVariant = ParakeetUltraVariant.LITERT_NPU,
            punctEnabled = true,
            selectedPunctModel = PunctuationModelChoice.MINILM_V2
        )
        assertTrue(parakeetMiniLm.isPunctEffectivelyActive)
        assertEquals(1207 + 35, parakeetMiniLm.activeDiskFootprintMb)
        assertEquals(1207 + 200 + 45, parakeetMiniLm.estimatedPeakRamMb)
        assertEquals(
            listOf(DesertAntModel.PARAKEET_ULTRA, DesertAntModel.MINILM_V2),
            parakeetMiniLm.enabledModels()
        )
        assertTrue(parakeetMiniLm.isModelEnabled(DesertAntModel.MINILM_V2))
        assertFalse(parakeetMiniLm.isModelEnabled(DesertAntModel.PUNCT))
        assertFalse(parakeetMiniLm.canDeleteModel(DesertAntModel.MINILM_V2))
        assertTrue(parakeetMiniLm.canDeleteModel(DesertAntModel.PUNCT))

        // 3. Parakeet Ultra + MiniLM V2 + Local Gemma 4 E2B (MiniLM V2 is bypassed in RAM and deletable)
        val parakeetMiniLmWithLlm = parakeetMiniLm.copy(
            gemmaEnabled = true,
            llmProvider = LlmProviderMode.LOCAL,
            selectedLlmModel = LlmModelChoice.GEMMA_4_E2B
        )
        assertFalse(parakeetMiniLmWithLlm.isPunctEffectivelyActive)
        assertEquals(
            1207 + 200 + LlmModelChoice.GEMMA_4_E2B.estimatedIncrementalRamMb,
            parakeetMiniLmWithLlm.estimatedPeakRamMb
        )
        assertTrue(parakeetMiniLmWithLlm.canDeleteModel(DesertAntModel.MINILM_V2))

        // 4. Parakeet Ultra + MiniLM V2 + Cloud OpenAI API (MiniLM V2 is bypassed in RAM and deletable)
        val parakeetMiniLmWithCloud = parakeetMiniLm.copy(
            gemmaEnabled = true,
            llmProvider = LlmProviderMode.OPENAI_API,
            openAiBaseUrl = "https://api.openai.com/v1",
            openAiModel = "gpt-4o-mini"
        )
        assertFalse(parakeetMiniLmWithCloud.isPunctEffectivelyActive)
        assertEquals(1207 + 200, parakeetMiniLmWithCloud.estimatedPeakRamMb)
        assertTrue(parakeetMiniLmWithCloud.canDeleteModel(DesertAntModel.MINILM_V2))

        // 5. Nemotron 3.5 Live disables both PUNCT and MINILM_V2
        val nemotronMiniLm = ModelSettings(
            nemotronLiveModeEnabled = true,
            nemotronChunkSize = NemotronChunkSize.MS_560,
            punctEnabled = true,
            selectedPunctModel = PunctuationModelChoice.MINILM_V2
        )
        assertFalse(nemotronMiniLm.isPunctEffectivelyActive)
        assertFalse(nemotronMiniLm.isModelEnabled(DesertAntModel.MINILM_V2))
        assertFalse(nemotronMiniLm.isModelEnabled(DesertAntModel.PUNCT))
        assertTrue(nemotronMiniLm.canDeleteModel(DesertAntModel.MINILM_V2))
        assertTrue(nemotronMiniLm.canDeleteModel(DesertAntModel.PUNCT))
    }

    @Test
    fun `applyMiniLmPunctuationAndCasing handles punctuation truecasing acronyms and post-comma guards`() {
        // Test 1: English punctuation (COMMA, PERIOD, QUESTION, EXCLAMATION), UPPER acronyms, "I", contraction guard
        val rawEn = "hello my name is john and nasa built an api wow i'm excited are you"
        val wordsEn = rawEn.split(" ").let { toks -> toks.mapIndexed { i, t -> parseWordToken(t, i, toks) } }
        val punctEn = intArrayOf(
            PunctuationRestorer.MINILM_PUNCT_COMMA,       // hello,
            PunctuationRestorer.MINILM_PUNCT_NONE,        // my (lowercase after comma despite CAP logit!)
            PunctuationRestorer.MINILM_PUNCT_NONE,        // name
            PunctuationRestorer.MINILM_PUNCT_NONE,        // is
            PunctuationRestorer.MINILM_PUNCT_NONE,        // john
            PunctuationRestorer.MINILM_PUNCT_NONE,        // and
            PunctuationRestorer.MINILM_PUNCT_NONE,        // nasa -> UPPER
            PunctuationRestorer.MINILM_PUNCT_NONE,        // built
            PunctuationRestorer.MINILM_PUNCT_NONE,        // an
            PunctuationRestorer.MINILM_PUNCT_PERIOD,      // api. -> UPPER + period
            PunctuationRestorer.MINILM_PUNCT_EXCLAMATION, // wow!
            PunctuationRestorer.MINILM_PUNCT_NONE,        // i'm -> even if UPPER predicted, becomes I'm (not I'M!)
            PunctuationRestorer.MINILM_PUNCT_PERIOD,      // excited.
            PunctuationRestorer.MINILM_PUNCT_NONE,        // are -> forced sentence-start even if LOWER predicted
            PunctuationRestorer.MINILM_PUNCT_QUESTION     // you?
        )
        val caseEn = intArrayOf(
            PunctuationRestorer.MINILM_CASE_CAP,   // hello -> Hello
            PunctuationRestorer.MINILM_CASE_CAP,   // my -> false CAP after comma -> my
            PunctuationRestorer.MINILM_CASE_LOWER, // name
            PunctuationRestorer.MINILM_CASE_LOWER, // is
            PunctuationRestorer.MINILM_CASE_CAP,   // john -> John (proper noun)
            PunctuationRestorer.MINILM_CASE_LOWER, // and
            PunctuationRestorer.MINILM_CASE_UPPER, // nasa -> NASA
            PunctuationRestorer.MINILM_CASE_LOWER, // built
            PunctuationRestorer.MINILM_CASE_LOWER, // an
            PunctuationRestorer.MINILM_CASE_UPPER, // api -> API
            PunctuationRestorer.MINILM_CASE_CAP,   // wow -> Wow
            PunctuationRestorer.MINILM_CASE_UPPER, // i'm -> contraction guard -> I'm
            PunctuationRestorer.MINILM_CASE_LOWER, // excited
            PunctuationRestorer.MINILM_CASE_LOWER, // are -> forced sentence start -> Are
            PunctuationRestorer.MINILM_CASE_LOWER  // you
        )
        val outEn = applyMiniLmPunctuationAndCasing(
            words = wordsEn,
            punctLabels = punctEn,
            caseLabels = caseEn,
            languageCode = "en"
        )
        assertEquals(
            "Hello, my name is John and NASA built an API. Wow! I'm excited. Are you?",
            outEn
        )

        // Test 2: Custom vocab canonical casing, pre-existing mixed case, German nouns, French post-comma guard, internal dot
        val rawMixed = "bonjour je vois iphone 3.14 mit thomas auf openflow."
        val wordsMixed = rawMixed.split(" ").let { toks -> toks.mapIndexed { i, t -> parseWordToken(t, i, toks) } }
        val punctMixed = intArrayOf(
            PunctuationRestorer.MINILM_PUNCT_COMMA,  // bonjour,
            PunctuationRestorer.MINILM_PUNCT_NONE,   // je
            PunctuationRestorer.MINILM_PUNCT_NONE,   // vois
            PunctuationRestorer.MINILM_PUNCT_NONE,   // iphone -> openflow vocab + mixed-case guard if original had it
            PunctuationRestorer.MINILM_PUNCT_NONE,   // 3.14 (internal dot preserved)
            PunctuationRestorer.MINILM_PUNCT_NONE,   // mit
            PunctuationRestorer.MINILM_PUNCT_NONE,   // thomas
            PunctuationRestorer.MINILM_PUNCT_NONE,   // auf
            PunctuationRestorer.MINILM_PUNCT_PERIOD  // openflow.
        )
        val caseMixed = intArrayOf(
            PunctuationRestorer.MINILM_CASE_CAP,   // Bonjour
            PunctuationRestorer.MINILM_CASE_CAP,   // je -> false CAP after comma -> je
            PunctuationRestorer.MINILM_CASE_LOWER, // vois
            PunctuationRestorer.MINILM_CASE_LOWER, // iphone -> custom vocab iPhone
            PunctuationRestorer.MINILM_CASE_LOWER, // 3.14
            PunctuationRestorer.MINILM_CASE_LOWER, // mit
            PunctuationRestorer.MINILM_CASE_CAP,   // Thomas
            PunctuationRestorer.MINILM_CASE_LOWER, // auf
            PunctuationRestorer.MINILM_CASE_LOWER  // OpenFlow
        )
        val outMixed = applyMiniLmPunctuationAndCasing(
            words = wordsMixed,
            punctLabels = punctMixed,
            caseLabels = caseMixed,
            languageCode = "de",
            customVocabulary = listOf("iPhone", "OpenFlow")
        )
        assertEquals("Bonjour, je vois iPhone 3.14 mit Thomas auf OpenFlow.", outMixed)

        // 0% hallucination invariant: same word count & exact lowercased tokens (modulo punctuation)
        val outCleanWords = outMixed.split(" ").map { it.trimEnd('.', ',', '?', '!').lowercase() }
        val inCleanWords = rawMixed.split(" ").map { it.trimEnd('.').lowercase() }
        assertEquals(inCleanWords, outCleanWords)
    }

    @Test
    fun `UnigramSentencePieceTokenizer parses MiniLM V2 pruned 32k style tokenizer json`() {
        val tempFile = File.createTempFile("minilm_tokenizer", ".json")
        try {
            tempFile.writeText(
                """
                {
                  "version": "1.0",
                  "model": {
                    "type": "Unigram",
                    "unk_id": 3,
                    "vocab": [
                      ["<s>", 0.0],
                      ["<pad>", 0.0],
                      ["</s>", 0.0],
                      ["<unk>", 0.0],
                      ["▁hello", -4.1],
                      ["▁", -3.9],
                      ["hello", -5.2],
                      ["▁mini", -5.5],
                      ["lm", -6.0]
                    ]
                  }
                }
                """.trimIndent()
            )
            val tokenizer = UnigramSentencePieceTokenizer.fromTokenizerJson(tempFile)
            assertEquals(9, tokenizer.vocabSize)
            assertEquals(listOf(4L), tokenizer.encodeWord("hello").toList())
            assertEquals(listOf(7L, 8L), tokenizer.encodeWord("minilm").toList())
        } finally {
            tempFile.delete()
        }
    }
}
