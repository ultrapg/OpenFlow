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
import com.voicebubble.openflow.core.speech.NpuCompileState
import com.voicebubble.openflow.core.speech.NpuHardwareProfile
import com.voicebubble.openflow.core.speech.NpuVendor
import com.voicebubble.openflow.core.speech.OnDeviceNpuCompiler
import com.voicebubble.openflow.core.speech.OpenFlowLlamaJni
import com.voicebubble.openflow.settings.HardwareAccelerator
import com.voicebubble.openflow.settings.LlmModelChoice
import com.voicebubble.openflow.settings.ModelSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class HexagonAndNpuCompilerTest {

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
    fun `GemmaTextProcessor allows NPU for S1-mini when experimental compiler or compiled cache is active`() {
        val s1 = LlmModelChoice.S1_MINI
        assertFalse(
            GemmaTextProcessor.shouldAllowNpuBackend(
                llmChoice = s1,
                accelerator = HardwareAccelerator.NPU,
                hasHardwareNpu = true,
                hasCustomNpuModelFile = false,
                experimentalOnDeviceNpuCompiler = false,
                hasCompiledNpuCache = false
            )
        )
        assertTrue(
            GemmaTextProcessor.shouldAllowNpuBackend(
                llmChoice = s1,
                accelerator = HardwareAccelerator.NPU,
                hasHardwareNpu = true,
                hasCustomNpuModelFile = false,
                experimentalOnDeviceNpuCompiler = true,
                hasCompiledNpuCache = false
            )
        )
        assertTrue(
            GemmaTextProcessor.shouldAllowNpuBackend(
                llmChoice = s1,
                accelerator = HardwareAccelerator.AUTO,
                hasHardwareNpu = true,
                hasCustomNpuModelFile = false,
                experimentalOnDeviceNpuCompiler = false,
                hasCompiledNpuCache = true
            )
        )
        assertFalse(
            GemmaTextProcessor.shouldAllowNpuBackend(
                llmChoice = s1,
                accelerator = HardwareAccelerator.GPU,
                hasHardwareNpu = true,
                hasCustomNpuModelFile = false,
                experimentalOnDeviceNpuCompiler = true,
                hasCompiledNpuCache = true
            )
        )
    }

    @Test
    fun `OnDeviceNpuCompiler tracks fresh compiled cache, stale metadata, and crash sentinel recovery`() {
        val root = createTempDirectory("npu_compiler_test").toFile()
        try {
            val compiledDir = File(root, "s1_mini").apply { mkdirs() }
            assertEquals(
                NpuCompileState.NOT_COMPILED,
                OnDeviceNpuCompiler.inspectCompiledDirectory(
                    compiledDir = compiledDir,
                    modelFileSize = 10_000L,
                    buildFingerprint = "fp_v1"
                ).state
            )

            // Write compiled binary + matching metadata
            val compiledBlob = File(compiledDir, "compiled_program.bin").apply {
                writeBytes(ByteArray(2048) { 0x5A })
            }
            OnDeviceNpuCompiler.writeCompiledMetadata(
                compiledDir = compiledDir,
                status = NpuCompileState.COMPILED.name,
                modelFileSize = 10_000L,
                buildFingerprint = "fp_v1",
                backendLabel = "Qualcomm Hexagon NPU (LiteRT NPU)",
                compileDurationMs = 14_250L,
                errorMessage = null
            )
            val freshInfo = OnDeviceNpuCompiler.inspectCompiledDirectory(
                compiledDir = compiledDir,
                modelFileSize = 10_000L,
                buildFingerprint = "fp_v1"
            )
            assertEquals(NpuCompileState.COMPILED, freshInfo.state)
            assertEquals(2048L, freshInfo.cacheBytes)
            assertEquals("Qualcomm Hexagon NPU (LiteRT NPU)", freshInfo.backendLabel)
            assertEquals(14_250L, freshInfo.compileDurationMs)

            // OS update / changed model size marks cache STALE
            val staleInfo = OnDeviceNpuCompiler.inspectCompiledDirectory(
                compiledDir = compiledDir,
                modelFileSize = 10_000L,
                buildFingerprint = "fp_v2"
            )
            assertEquals(NpuCompileState.STALE, staleInfo.state)
            assertEquals(
                NpuCompileState.STALE,
                OnDeviceNpuCompiler.inspectCompiledDirectory(
                    compiledDir = compiledDir,
                    modelFileSize = 20_000L,
                    buildFingerprint = "fp_v1"
                ).state
            )

            // Leftover lock sentinel indicates prior native crash -> purges binary & reports FAILED
            File(compiledDir, OnDeviceNpuCompiler.LOCK_FILE).writeText("123456")
            val crashInfo = OnDeviceNpuCompiler.inspectCompiledDirectory(
                compiledDir = compiledDir,
                modelFileSize = 10_000L,
                buildFingerprint = "fp_v1"
            )
            assertEquals(NpuCompileState.FAILED, crashInfo.state)
            assertFalse("Leftover crash should purge partial compiled binary", compiledBlob.exists())
            assertEquals(0L, crashInfo.cacheBytes)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `ModelSettings defaults and OpenFlowLlamaJni JSON parsing work cleanly`() {
        val defaults = ModelSettings()
        assertFalse(defaults.experimentalOnDeviceNpuCompilerEnabled)
        assertEquals("experimental_on_device_npu_compiler", ModelSettings.KEY_EXPERIMENTAL_ON_DEVICE_NPU_COMPILER)
        assertTrue(LlmModelChoice.CLEANUP_1.supportsNpuBackend)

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
