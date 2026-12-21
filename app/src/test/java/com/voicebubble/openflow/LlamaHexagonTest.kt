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

import com.voicebubble.openflow.core.speech.GemmaTextProcessor
import com.voicebubble.openflow.core.speech.LlamaHexagonManager
import com.voicebubble.openflow.core.speech.NpuHardwareProfile
import com.voicebubble.openflow.core.speech.NpuVendor
import com.voicebubble.openflow.core.speech.OpenFlowLlamaJni
import com.voicebubble.openflow.settings.HardwareAccelerator
import com.voicebubble.openflow.settings.LlmModelChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LlamaHexagonTest {

    private fun fakeProfile(vendor: NpuVendor): NpuHardwareProfile = NpuHardwareProfile(
        vendor = vendor,
        socModel = "SM8750",
        npuArchitecture = "Hexagon V79",
        hasHardwareNpu = vendor != NpuVendor.NONE,
        hasFastRpcSupport = vendor == NpuVendor.QUALCOMM_HEXAGON,
        hasNnapiSupport = true,
        dispatchLibraryDir = null,
        dspLibraryPath = null,
        discoveredLibraries = emptyList(),
        recommendedCpuThreads = 4
    )

    @Test
    fun `LlamaHexagonManager builds deduplicated ADSP_LIBRARY_PATH and gates Hexagon by SoC and accelerator`() {
        val path = LlamaHexagonManager.buildAdspLibraryPath(
            dspDirPath = "/data/user/0/pkg/no_backup/llama_hexagon_htp_v111",
            existingEnv = "/vendor/dsp/cdsp;/vendor/lib/rfsa/adsp;/custom/dsp"
        )
        val parts = path.split(';')
        assertEquals("/data/user/0/pkg/no_backup/llama_hexagon_htp_v111", parts.first())
        assertEquals(parts.distinct(), parts)
        assertTrue(parts.contains("/custom/dsp"))
        assertTrue(parts.contains("/vendor/dsp/cdsp"))
        assertTrue(parts.contains("/vendor/lib/rfsa/adsp"))

        val qcomProfile = fakeProfile(NpuVendor.QUALCOMM_HEXAGON)
        val mtkProfile = fakeProfile(NpuVendor.MEDIATEK_NEUROPILOT)
        assertTrue(LlamaHexagonManager.shouldAttemptHexagonNpu(HardwareAccelerator.AUTO, qcomProfile))
        assertTrue(LlamaHexagonManager.shouldAttemptHexagonNpu(HardwareAccelerator.NPU, qcomProfile))
        assertFalse(LlamaHexagonManager.shouldAttemptHexagonNpu(HardwareAccelerator.GPU, qcomProfile))
        assertFalse(LlamaHexagonManager.shouldAttemptHexagonNpu(HardwareAccelerator.CPU, qcomProfile))
        assertFalse(LlamaHexagonManager.shouldAttemptHexagonNpu(HardwareAccelerator.NPU, mtkProfile))
        assertFalse(LlamaHexagonManager.shouldAttemptHexagonNpu(HardwareAccelerator.AUTO, mtkProfile))
    }

    @Test
    fun `Cleanup 1 and S1-mini support Hexagon NPU while Gemma 4 E2B stays GPU and CPU unless NPU bundle present`() {
        assertTrue(LlmModelChoice.CLEANUP_1.supportsNpuBackend)
        assertTrue(LlmModelChoice.S1_MINI.supportsNpuBackend)
        assertTrue(
            GemmaTextProcessor.shouldAllowNpuBackend(
                llmChoice = LlmModelChoice.S1_MINI,
                accelerator = HardwareAccelerator.NPU,
                hasHardwareNpu = true,
                hasCustomNpuModelFile = false
            )
        )
        assertTrue(
            GemmaTextProcessor.shouldAllowNpuBackend(
                llmChoice = LlmModelChoice.CLEANUP_1,
                accelerator = HardwareAccelerator.NPU,
                hasHardwareNpu = true,
                hasCustomNpuModelFile = false
            )
        )
        assertFalse(
            GemmaTextProcessor.shouldAllowNpuBackend(
                llmChoice = LlmModelChoice.GEMMA_4_E2B,
                accelerator = HardwareAccelerator.NPU,
                hasHardwareNpu = true,
                hasCustomNpuModelFile = false
            )
        )
    }

    @Test
    fun `OpenFlowLlamaJni JSON parsing extracts text and throughput metrics`() {
        val parsed = OpenFlowLlamaJni.parseResultJson(
            """{"text":"Hello, world.","tokensGenerated":4,"tokensPerSecond":42.5,"promptEvalTimeMs":18,"generateTimeMs":94}"""
        )
        assertEquals("Hello, world.", parsed.text)
        assertEquals(4, parsed.tokensGenerated)
        assertEquals(42.5f, parsed.tokensPerSecond, 0.01f)
        assertEquals(18L, parsed.promptEvalTimeMs)
        assertEquals(94L, parsed.generateTimeMs)
    }
}
