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

import com.voicebubble.openflow.core.accessibility.TextInjectionAccessibilityService
import com.voicebubble.openflow.core.speech.AotArtifactKind
import com.voicebubble.openflow.core.speech.AotCompileState
import com.voicebubble.openflow.core.speech.GemmaTextProcessor
import com.voicebubble.openflow.core.speech.LiteRtNpuLibraryManager
import com.voicebubble.openflow.core.speech.NpuHardwareManager
import com.voicebubble.openflow.core.speech.NpuVendor
import com.voicebubble.openflow.core.speech.OnDeviceAotCompiler
import com.voicebubble.openflow.core.speech.SmartPipeline
import com.voicebubble.openflow.settings.DesertAntModel
import com.voicebubble.openflow.settings.DesertAntModelStorage
import com.voicebubble.openflow.settings.ExynosAotSoc
import com.voicebubble.openflow.settings.FluidSpeechProVariant
import com.voicebubble.openflow.settings.HardwareAccelerator
import com.voicebubble.openflow.settings.LlmModelChoice
import com.voicebubble.openflow.settings.ModelDownloadManager
import com.voicebubble.openflow.settings.ModelSettings
import com.voicebubble.openflow.settings.ParakeetUltraAotSoc
import com.voicebubble.openflow.settings.ParakeetUltraVariant
import com.voicebubble.openflow.settings.ParakeetV3Variant
import com.voicebubble.openflow.settings.SttEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ExynosAndAotCompilerTest {

    @Test
    fun `NpuHardwareManager classifies Exynos 2400 2500 2600 and ENN libs as SAMSUNG_EXYNOS`() {
        val (e2600Vendor, e2600Arch) = NpuHardwareManager.classifySocAndVendor(socSignature = "samsung s5e9965")
        assertEquals(NpuVendor.SAMSUNG_EXYNOS, e2600Vendor)
        assertEquals("Exynos AI LiteCore / ENN", e2600Vendor.runtimeName)
        assertTrue(e2600Arch.contains("2600"))

        val (e2500Vendor, e2500Arch) = NpuHardwareManager.classifySocAndVendor(socSignature = "Samsung E9955 Exynos")
        assertEquals(NpuVendor.SAMSUNG_EXYNOS, e2500Vendor)
        assertTrue(e2500Arch.contains("2500"))

        val (e2400Vendor, e2400Arch) = NpuHardwareManager.classifySocAndVendor(socSignature = "s5e9945")
        assertEquals(NpuVendor.SAMSUNG_EXYNOS, e2400Vendor)
        assertTrue(e2400Arch.contains("2400"))

        val (ennLibVendor, ennLibArch) = NpuHardwareManager.classifySocAndVendor(
            socSignature = "generic-unknown-soc",
            hasExynosLibs = true,
            hasNnapi = false
        )
        assertEquals(NpuVendor.SAMSUNG_EXYNOS, ennLibVendor)
        assertEquals("Exynos AI LiteCore ENN NPU", ennLibArch)

        for ((sig, expected) in listOf(
            "samsung s5e8855" to "Exynos 1580 NPU",
            "samsung s5e8845" to "Exynos 1480 NPU",
            "samsung s5e8835" to "Exynos 1380 NPU",
            "samsung s5e8825" to "Exynos 1280 NPU",
            "samsung s5e8535" to "Exynos 1330 NPU"
        )) {
            val (v, arch) = NpuHardwareManager.classifySocAndVendor(socSignature = sig)
            assertEquals(NpuVendor.SAMSUNG_EXYNOS, v)
            assertEquals(expected, arch)
        }
    }

    @Test
    fun `LiteRtNpuLibraryManager validates JIT directory readiness for Qualcomm and Samsung`() {
        val tempRoot = Files.createTempDirectory("jit_readiness_test").toFile()
        try {
            val qcomDir = File(tempRoot, "qualcomm_jit").apply { mkdirs() }
            val qcomSpec = LiteRtNpuLibraryManager.vendorSpecFor(NpuVendor.QUALCOMM_HEXAGON)!!
            File(qcomDir, qcomSpec.dispatchLibName).writeBytes(ByteArray(16))
            File(qcomDir, qcomSpec.compilerPluginLibName).writeBytes(ByteArray(16))
            assertFalse(LiteRtNpuLibraryManager.isJitDirectoryReady(qcomDir, NpuVendor.QUALCOMM_HEXAGON, qcomSpec))
            File(qcomDir, LiteRtNpuLibraryManager.QAIRT_PREPARE_LIB_NAME).writeBytes(ByteArray(16))
            assertTrue(LiteRtNpuLibraryManager.isJitDirectoryReady(qcomDir, NpuVendor.QUALCOMM_HEXAGON, qcomSpec))

            val samsungDir = File(tempRoot, "samsung_jit").apply { mkdirs() }
            val samsungSpec = LiteRtNpuLibraryManager.vendorSpecFor(NpuVendor.SAMSUNG_EXYNOS)!!
            File(samsungDir, samsungSpec.dispatchLibName).writeBytes(ByteArray(16))
            assertFalse(LiteRtNpuLibraryManager.isJitDirectoryReady(samsungDir, NpuVendor.SAMSUNG_EXYNOS, samsungSpec))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `NpuHardwareManager detects Exynos SoC tags and Qualcomm V85 Hexagon arch`() {
        assertEquals("E9965", NpuHardwareManager.detectExynosSocTag("Samsung S5E9965"))
        assertEquals("E9965", NpuHardwareManager.detectExynosSocTag("Exynos 2600"))
        assertEquals("E9955", NpuHardwareManager.detectExynosSocTag("e9955"))
        assertEquals("E9945", NpuHardwareManager.detectExynosSocTag("s5e9945"))
        assertNull(NpuHardwareManager.detectExynosSocTag("qcom sm8750 sun"))

        assertEquals("Hexagon V85 HTP", NpuHardwareManager.resolveQualcommHexagonArch("qualcomm sm8950"))
        assertEquals("Hexagon V85 HTP", NpuHardwareManager.resolveQualcommHexagonArch("qualcomm sm8975"))
    }

    @Test
    fun `ExynosAotSoc and ParakeetUltraAotSoc detect flagship SoCs and valid metadata`() {
        assertEquals(ExynosAotSoc.SAMSUNG_E9965, ExynosAotSoc.detect("Samsung S5E9965"))
        assertEquals(ExynosAotSoc.SAMSUNG_E9965, ExynosAotSoc.detect("Galaxy Exynos 2600"))
        assertEquals(ExynosAotSoc.SAMSUNG_E9955, ExynosAotSoc.detect("Samsung s5e9955"))
        assertEquals(ExynosAotSoc.SAMSUNG_E9955, ExynosAotSoc.detect("Exynos 2500"))
        assertEquals(ExynosAotSoc.SAMSUNG_E9945, ExynosAotSoc.detect("Samsung s5e9945"))
        assertEquals(ExynosAotSoc.SAMSUNG_E9945, ExynosAotSoc.detect("Exynos 2400"))
        assertNull(ExynosAotSoc.detect("Qualcomm SM8750 Snapdragon 8 Elite"))

        assertEquals(
            "parakeet_ultra_encoder_30s_f16_Samsung_E9965.tflite",
            ExynosAotSoc.SAMSUNG_E9965.parakeetUltraEncoderFileName
        )
        assertEquals(
            listOf(
                "parakeet_tdt_0.6b_v3_5s_f32_stateful_Samsung_E9945.tflite",
                "parakeet_tdt_0.6b_v3_5s_i8_stateful_Samsung_E9945.tflite"
            ),
            ExynosAotSoc.SAMSUNG_E9945.parakeetV3CandidateFileNames
        )

        val sha256Regex = Regex("^[0-9a-f]{64}$")
        for (soc in listOf(
            ParakeetUltraAotSoc.QUALCOMM_SM8750 to "Snapdragon 8 Elite sm8750",
            ParakeetUltraAotSoc.QUALCOMM_SM8950 to "Qualcomm SM8950",
            ParakeetUltraAotSoc.QUALCOMM_SM8975 to "Qualcomm SM8975"
        )) {
            val (expectedSoc, signature) = soc
            val detected = ParakeetUltraAotSoc.detect(signature, sdkInt = 36)
            assertEquals(expectedSoc, detected)
            assertTrue(sha256Regex.matches(expectedSoc.encoderSha256))
            assertTrue(expectedSoc.encoderSizeBytes > 1_000_000_000L)
        }
    }

    @Test
    fun `LiteRtNpuLibraryManager isolates libLiteRtDispatch_Samsung and removes conflicting vendors`() {
        val samsungSpec = LiteRtNpuLibraryManager.vendorSpecFor(NpuVendor.SAMSUNG_EXYNOS)
        assertNotNull(samsungSpec)
        assertEquals("libLiteRtDispatch_Samsung.so", samsungSpec!!.dispatchLibName)
        assertEquals("libLiteRtCompilerPlugin_Samsung.so", samsungSpec.compilerPluginLibName)

        val tempRoot = Files.createTempDirectory("exynos_dispatch_isolation_test").toFile()
        try {
            val nativeDir = File(tempRoot, "jniLibs").apply { mkdirs() }
            val targetDir = File(tempRoot, "isolated_samsung").apply { mkdirs() }

            listOf(
                "libLiteRtDispatch_Samsung.so",
                "libLiteRtDispatch_Qualcomm.so",
                "libLiteRtDispatch_MediaTek.so",
                "libLiteRtDispatch_GoogleTensor.so",
                "libLiteRtCompilerPlugin_Qualcomm.so",
                "libLiteRtCompilerPlugin_Samsung.so"
            ).forEach { File(nativeDir, it).writeBytes(ByteArray(32)) }

            File(targetDir, "libLiteRtDispatch_Qualcomm.so").writeBytes(ByteArray(16))
            File(targetDir, "libLiteRtCompilerPlugin_Qualcomm.so").writeBytes(ByteArray(16))

            val stagedDispatchOnly = LiteRtNpuLibraryManager.stageIsolatedVendorLibraries(
                nativeLibDir = nativeDir,
                targetDir = targetDir,
                spec = samsungSpec,
                includeCompilerPlugin = false
            )
            assertTrue(stagedDispatchOnly)
            assertTrue(File(targetDir, "libLiteRtDispatch_Samsung.so").isFile)
            assertFalse(File(targetDir, "libLiteRtCompilerPlugin_Samsung.so").exists())
            assertFalse(File(targetDir, "libLiteRtDispatch_Qualcomm.so").exists())
            assertFalse(File(targetDir, "libLiteRtDispatch_MediaTek.so").exists())
            assertFalse(File(targetDir, "libLiteRtDispatch_GoogleTensor.so").exists())
            assertFalse(File(targetDir, "libLiteRtCompilerPlugin_Qualcomm.so").exists())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `OnDeviceAotCompiler tracks NOT_COMPILED, COMPILED, STALE, and crash-lock FAILED states`() {
        val tempRoot = Files.createTempDirectory("aot_compiler_state_test").toFile()
        try {
            val compiledDir = File(tempRoot, "target_model")
            val sourceFp = "model.tflite:4096:1700000000000"
            val buildFp = "google/husky/15/AP4A"

            // Non-existent dir -> NOT_COMPILED
            val emptyInfo = OnDeviceAotCompiler.inspectCompiledDirectory(
                compiledDir = compiledDir,
                expectedSourceFingerprint = sourceFp,
                buildFingerprint = buildFp
            )
            assertEquals(AotCompileState.NOT_COMPILED, emptyInfo.state)
            assertEquals(0L, emptyInfo.cacheBytes)

            // Valid artifact + matching metadata -> COMPILED
            val cacheSubdir = File(compiledDir, OnDeviceAotCompiler.LITERT_NPU_SUBDIR).apply { mkdirs() }
            val artifactFile = File(cacheSubdir, "model_cache.bin").apply { writeBytes(ByteArray(256)) }
            assertTrue(artifactFile.isFile)
            OnDeviceAotCompiler.writeCompiledMetadata(
                compiledDir = compiledDir,
                status = AotCompileState.COMPILED.name,
                artifactKind = AotArtifactKind.LITERT_NPU_AOT,
                sourceFingerprint = sourceFp,
                buildFingerprint = buildFp,
                backendLabel = "LiteRT NPU AoT",
                compileDurationMs = 1234L
            )

            val freshInfo = OnDeviceAotCompiler.inspectCompiledDirectory(
                compiledDir = compiledDir,
                expectedSourceFingerprint = sourceFp,
                buildFingerprint = buildFp
            )
            assertEquals(AotCompileState.COMPILED, freshInfo.state)
            assertEquals(AotArtifactKind.LITERT_NPU_AOT, freshInfo.artifactKind)
            assertEquals(256L, freshInfo.cacheBytes)
            assertEquals("LiteRT NPU AoT", freshInfo.backendLabel)
            assertEquals(1234L, freshInfo.compileDurationMs)

            // Changed source fingerprint -> STALE
            val staleSourceInfo = OnDeviceAotCompiler.inspectCompiledDirectory(
                compiledDir = compiledDir,
                expectedSourceFingerprint = "model.tflite:8192:1700000005000",
                buildFingerprint = buildFp
            )
            assertEquals(AotCompileState.STALE, staleSourceInfo.state)

            // Changed build fingerprint -> STALE
            val staleBuildInfo = OnDeviceAotCompiler.inspectCompiledDirectory(
                compiledDir = compiledDir,
                expectedSourceFingerprint = sourceFp,
                buildFingerprint = "google/husky/16/BP2A"
            )
            assertEquals(AotCompileState.STALE, staleBuildInfo.state)

            // Changed runtime stamp -> STALE
            val staleRuntimeInfo = OnDeviceAotCompiler.inspectCompiledDirectory(
                compiledDir = compiledDir,
                expectedSourceFingerprint = sourceFp,
                buildFingerprint = buildFp,
                runtimeVersion = "older_runtime_stamp"
            )
            assertEquals(AotCompileState.STALE, staleRuntimeInfo.state)

            // Crash lockfile recovery -> FAILED and clears partial cache + lockfile
            File(compiledDir, OnDeviceAotCompiler.LOCK_FILE).writeText("compiling")
            val failedInfo = OnDeviceAotCompiler.inspectCompiledDirectory(
                compiledDir = compiledDir,
                expectedSourceFingerprint = sourceFp,
                buildFingerprint = buildFp
            )
            assertEquals(AotCompileState.FAILED, failedInfo.state)
            assertEquals(0L, failedInfo.cacheBytes)
            assertFalse(File(compiledDir, OnDeviceAotCompiler.LOCK_FILE).exists())
            assertFalse(artifactFile.exists())
            assertNotNull(failedInfo.errorMessage)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `OnDeviceAotCompiler purges legacy unsupported caches and resets stale UNSUPPORTED or FAILED state`() {
        val tempRoot = Files.createTempDirectory("aot_legacy_purge_test").toFile()
        try {
            val legacyDirs = listOf(
                "llm_cleanup_tagger_v3_1",
                "llm_cleanup_1",
                "llm_s1_mini",
                "llm_gemma4_e2b",
                "stt_fluid_speech_pro_int8_clean",
                "stt_whisper_small_onnx_int8",
                "stt_parakeet_ultra_onnx_int8"
            )
            val keptDirs = listOf(
                "stt_voz_litert_fp16",
                "stt_parakeet_ultra_litert_fp16",
                "stt_parakeet_v3_litert_int8"
            )
            legacyDirs.forEach { name ->
                File(tempRoot, name).apply { mkdirs() }.let { dir ->
                    File(dir, "_openflow_aot_meta.json").writeText("{\"status\":\"FAILED\"}")
                }
            }
            keptDirs.forEach { name ->
                File(tempRoot, name).apply { mkdirs() }.let { dir ->
                    File(dir, "_openflow_aot_meta.json").writeText("{\"status\":\"COMPILED\"}")
                }
            }
            val legacyIndex = File(tempRoot, "onnx_ctx_map.json").apply { writeText("{}") }

            OnDeviceAotCompiler.purgeUnsupportedLegacyCachesInDir(tempRoot)

            assertFalse(legacyIndex.exists())
            legacyDirs.forEach { name ->
                assertFalse("Legacy cache $name should have been purged", File(tempRoot, name).exists())
            }
            keptDirs.forEach { name ->
                assertTrue("Supported cache $name should remain", File(tempRoot, name).isDirectory)
            }

            // Fresh UNSUPPORTED persists UNSUPPORTED; mismatched stamp/build/source resets to NOT_COMPILED
            val targetDir = File(tempRoot, "stt_parakeet_ultra_litert_fp16")
            val sourceFp = "parakeet_ultra_encoder_30s_f16.tflite:1243832704:1700000000000"
            val buildFp = "samsung/e3qxxx/15/AP3A"
            OnDeviceAotCompiler.writeCompiledMetadata(
                compiledDir = targetDir,
                status = AotCompileState.UNSUPPORTED.name,
                artifactKind = null,
                sourceFingerprint = sourceFp,
                buildFingerprint = buildFp,
                backendLabel = null,
                compileDurationMs = 0L,
                errorMessage = "Model does not support NPU AoT."
            )

            assertEquals(
                AotCompileState.UNSUPPORTED,
                OnDeviceAotCompiler.inspectCompiledDirectory(
                    compiledDir = targetDir,
                    expectedSourceFingerprint = sourceFp,
                    buildFingerprint = buildFp
                ).state
            )
            assertEquals(
                AotCompileState.NOT_COMPILED,
                OnDeviceAotCompiler.inspectCompiledDirectory(
                    compiledDir = targetDir,
                    expectedSourceFingerprint = sourceFp,
                    buildFingerprint = buildFp,
                    runtimeVersion = "older_runtime_stamp"
                ).state
            )

            OnDeviceAotCompiler.writeCompiledMetadata(
                compiledDir = targetDir,
                status = AotCompileState.FAILED.name,
                artifactKind = null,
                sourceFingerprint = sourceFp,
                buildFingerprint = buildFp,
                backendLabel = null,
                compileDurationMs = 0L,
                errorMessage = "Transient error"
            )
            assertEquals(
                AotCompileState.NOT_COMPILED,
                OnDeviceAotCompiler.inspectCompiledDirectory(
                    compiledDir = targetDir,
                    expectedSourceFingerprint = sourceFp,
                    buildFingerprint = "samsung/e3qxxx/16/BP2A"
                ).state
            )
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `OnDeviceAotCompiler classifies unsupported AoT error messages separately from transient failures`() {
        assertTrue(
            OnDeviceAotCompiler.isUnsupportedAotThrowable(
                "Error code - ORT_INVALID_ARGUMENT - message: QNN execution provider is not supported in this build."
            )
        )
        assertTrue(
            OnDeviceAotCompiler.isUnsupportedAotThrowable(
                "Gemma 4 E2B is not NPU-partitionable on this SoC (will use GPU/CPU)."
            )
        )
        assertTrue(OnDeviceAotCompiler.isUnsupportedAotThrowable("Unsupported backend: NPU"))
        assertFalse(OnDeviceAotCompiler.isUnsupportedAotThrowable("No space left on device"))
        assertFalse(OnDeviceAotCompiler.isUnsupportedAotThrowable(null))
    }

    @Test
    fun `OnDeviceAotCompiler restricts STT Compile AoT to LiteRT Parakeet Ultra and Parakeet V3 variants`() {
        val base = ModelSettings()

        // Parakeet Ultra: ONLY LITERT_NPU and LITERT_FP16 support AoT
        for (variant in ParakeetUltraVariant.entries) {
            val expected = variant == ParakeetUltraVariant.LITERT_NPU ||
                variant == ParakeetUltraVariant.LITERT_FP16
            assertEquals(
                "Unexpected STT AoT support for Parakeet Ultra ${variant.id}",
                expected,
                OnDeviceAotCompiler.supportsSttAotCompilation(
                    SttEngine.PARAKEET_ULTRA,
                    base.withSttEngine(SttEngine.PARAKEET_ULTRA).copy(parakeetUltraVariant = variant)
                )
            )
        }

        // Parakeet V3: ONLY LITERT_NPU and LITERT_INT8 support AoT
        for (variant in ParakeetV3Variant.entries) {
            val expected = variant == ParakeetV3Variant.LITERT_NPU ||
                variant == ParakeetV3Variant.LITERT_INT8
            assertEquals(
                "Unexpected STT AoT support for Parakeet V3 ${variant.id}",
                expected,
                OnDeviceAotCompiler.supportsSttAotCompilation(
                    SttEngine.PARAKEET_V3,
                    base.withSttEngine(SttEngine.PARAKEET_V3).copy(parakeetV3Variant = variant)
                )
            )
        }

        // Fluid Speech Pro (all ONNX) -> false
        for (variant in FluidSpeechProVariant.entries) {
            assertFalse(
                OnDeviceAotCompiler.supportsSttAotCompilation(
                    SttEngine.FLUID_SPEECH_PRO,
                    base.withSttEngine(SttEngine.FLUID_SPEECH_PRO).copy(fluidSpeechProVariant = variant)
                )
            )
        }

        // All Whisper families & variants (ONNX & dynamic-range LiteRT) -> false
        for (engine in listOf(
            SttEngine.WHISPER_LARGE_V3_TURBO,
            SttEngine.WHISPER_LARGE_V3,
            SttEngine.WHISPER_MEDIUM,
            SttEngine.WHISPER_SMALL
        )) {
            val wf = engine.whisperFamily!!
            for (variant in wf.supportedVariants()) {
                assertFalse(
                    "Whisper ${wf.id} (${variant.id}) must not expose Compile AoT",
                    OnDeviceAotCompiler.supportsSttAotCompilation(
                        engine,
                        base.withSttEngine(engine).withWhisperVariant(wf, variant)
                    )
                )
            }
        }

        // Voz + Ear: ONLY local FP16 LiteRT supports Compile AoT; INT8 Ant Kernels and Remote API do not
        assertFalse(
            "Voz ANT_INT8 must not expose Compile AoT",
            OnDeviceAotCompiler.supportsSttAotCompilation(
                SttEngine.VOZ_EAR,
                base.withSttEngine(SttEngine.VOZ_EAR).copy(vozVariant = com.voicebubble.openflow.settings.VozVariant.ANT_INT8)
            )
        )
        assertTrue(
            "Voz LITERT_FP16 local must expose Compile AoT",
            OnDeviceAotCompiler.supportsSttAotCompilation(
                SttEngine.VOZ_EAR,
                base.withSttEngine(SttEngine.VOZ_EAR).copy(
                    vozVariant = com.voicebubble.openflow.settings.VozVariant.LITERT_FP16,
                    remoteVozEnabled = false
                )
            )
        )
        assertFalse(
            "Voz remote API must not expose Compile AoT",
            OnDeviceAotCompiler.supportsSttAotCompilation(
                SttEngine.VOZ_EAR,
                base.withSttEngine(SttEngine.VOZ_EAR).copy(
                    vozVariant = com.voicebubble.openflow.settings.VozVariant.LITERT_FP16,
                    remoteVozEnabled = true
                )
            )
        )

        // Cohere Transcribe 2 Nano, Canary 1B v2, Parakeet Redux, Nemotron 3.5 Live -> false
        for (engine in listOf(
            SttEngine.COHERE_TRANSCRIBE_2_NANO,
            SttEngine.CANARY_1B_V2,
            SttEngine.PARAKEET_REDUX,
            SttEngine.NEMOTRON_3_5_LIVE
        )) {
            assertFalse(
                "${engine.id} must not expose Compile AoT",
                OnDeviceAotCompiler.supportsSttAotCompilation(engine, base.withSttEngine(engine))
            )
        }
    }

    @Test
    fun `OnDeviceAotCompiler excludes Gemma 4 E2B from AoT targets unless custom npu bundle is present`() {
        assertFalse("llm_gemma4_e2b" in OnDeviceAotCompiler.SUPPORTED_AOT_TARGET_KEYS)
        assertFalse(
            OnDeviceAotCompiler.supportsLocalAiAotCompilation(
                llmChoice = LlmModelChoice.GEMMA_4_E2B,
                hasCustomNpuModelFile = false,
                hasOnDeviceNpuCompilerPlugin = true
            )
        )
        assertFalse(
            OnDeviceAotCompiler.supportsLocalAiAotCompilation(
                llmChoice = LlmModelChoice.GEMMA_4_E2B,
                hasCustomNpuModelFile = false,
                hasOnDeviceNpuCompilerPlugin = false
            )
        )
        assertTrue(
            OnDeviceAotCompiler.supportsLocalAiAotCompilation(
                llmChoice = LlmModelChoice.GEMMA_4_E2B,
                hasCustomNpuModelFile = true,
                hasOnDeviceNpuCompilerPlugin = true
            )
        )

        // CleanupTagger V3.1 (ONNX), S1-mini (llama.cpp GGUF), and Cleanup 1 (llama.cpp GGUF) -> always false
        for (choice in listOf(LlmModelChoice.CLEANUP_TAGGER_V3_1, LlmModelChoice.S1_MINI, LlmModelChoice.CLEANUP_1)) {
            assertFalse(
                OnDeviceAotCompiler.supportsLocalAiAotCompilation(
                    llmChoice = choice,
                    hasCustomNpuModelFile = false,
                    hasOnDeviceNpuCompilerPlugin = true
                )
            )
            assertFalse(
                OnDeviceAotCompiler.supportsLocalAiAotCompilation(
                    llmChoice = choice,
                    hasCustomNpuModelFile = true,
                    hasOnDeviceNpuCompilerPlugin = true
                )
            )
        }
    }

    @Test
    fun `GEMMA_4_E2B_STANDARD_ARTIFACT stays pinned to verified universal HuggingFace commit`() {
        val std = ModelDownloadManager.GEMMA_4_E2B_STANDARD_ARTIFACT
        assertEquals(2_588_147_712L, std.sizeBytes)
        assertEquals(
            "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c",
            std.sha256
        )
        val stdUrl = std.downloadUrl
        assertNotNull(stdUrl)
        assertTrue(stdUrl!!.contains("/resolve/2d74ac41a33d7da82f39f7d5720a04c68514a103/"))
        assertTrue(stdUrl.endsWith("/gemma-4-E2B-it.litertlm"))
    }

    @Test
    fun `cleanupOrphanedGemma4AotFilesInDir deletes all 9 removed AoT bundles and preserves universal model`() {
        val tempRoot = Files.createTempDirectory("gemma4_orphan_cleanup_test").toFile()
        try {
            val revisionDir = File(tempRoot, DesertAntModelStorage.modelRevision(DesertAntModel.GEMMA_4_E2B)).apply {
                mkdirs()
            }
            val universalFile = File(revisionDir, LlmModelChoice.GEMMA_4_E2B.modelFileName).apply {
                writeBytes(ByteArray(32))
            }
            assertEquals(9, DesertAntModelStorage.REMOVED_GEMMA4_AOT_FILE_NAMES.size)
            assertTrue("gemma4-e2b-qat_sm8450.litertlm" in DesertAntModelStorage.REMOVED_GEMMA4_AOT_FILE_NAMES)
            DesertAntModelStorage.REMOVED_GEMMA4_AOT_FILE_NAMES.forEach { fileName ->
                File(revisionDir, fileName).writeBytes(ByteArray(16))
            }
            val removed = DesertAntModelStorage.cleanupOrphanedGemma4AotFilesInDir(tempRoot)
            assertEquals(9, removed)
            assertTrue("Universal Gemma 4 model must be preserved", universalFile.isFile)
            DesertAntModelStorage.REMOVED_GEMMA4_AOT_FILE_NAMES.forEach { fileName ->
                assertFalse("Orphaned AoT file $fileName must be removed", File(revisionDir, fileName).exists())
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `NpuHardwareManager mergeDspLibraryPath prepends without clobbering existing paths`() {
        assertEquals(
            "/app/dsp;/vendor/dsp;/system/lib/rfsa;/fallback/dsp",
            NpuHardwareManager.mergeDspLibraryPath(
                prependDir = "/app/dsp",
                existingEnv = "/vendor/dsp;/system/lib/rfsa",
                fallbackBase = "/fallback/dsp"
            )
        )
        assertEquals(
            "/app/dsp;/fallback/dsp",
            NpuHardwareManager.mergeDspLibraryPath(
                prependDir = "/app/dsp",
                existingEnv = null,
                fallbackBase = "/fallback/dsp"
            )
        )
        assertEquals(
            "/app/dsp;/vendor/dsp;/fallback/dsp",
            NpuHardwareManager.mergeDspLibraryPath(
                prependDir = "/app/dsp",
                existingEnv = "/app/dsp;/vendor/dsp",
                fallbackBase = "/fallback/dsp"
            )
        )
    }

    @Test
    fun `unusedParakeetVariantFilesDiskBytesInDir deduplicates shared fallback file when aotSoc is null`() {
        val tempRoot = Files.createTempDirectory("parakeet_dedup_test").toFile()
        try {
            File(tempRoot, "parakeet_ultra_encoder_30s_f16.tflite").writeBytes(ByteArray(1000))
            File(tempRoot, "parakeet_ultra_encoder_30s_i8.tflite").writeBytes(ByteArray(400))
            assertEquals(
                0L,
                DesertAntModelStorage.unusedParakeetVariantFilesDiskBytesInDir(
                    revisionDir = tempRoot,
                    unusedVariants = listOf(ParakeetUltraVariant.LITERT_NPU),
                    keptVariants = listOf(ParakeetUltraVariant.LITERT_FP16),
                    aotSoc = null
                )
            )
            assertEquals(
                1000L,
                DesertAntModelStorage.unusedParakeetVariantFilesDiskBytesInDir(
                    revisionDir = tempRoot,
                    unusedVariants = listOf(ParakeetUltraVariant.LITERT_NPU, ParakeetUltraVariant.LITERT_FP16),
                    keptVariants = listOf(ParakeetUltraVariant.LITERT_INT8),
                    aotSoc = null
                )
            )

            File(tempRoot, "parakeet_tdt_0.6b_v3_5s_i8_stateful.tflite").writeBytes(ByteArray(700))
            assertEquals(
                0L,
                DesertAntModelStorage.unusedParakeetV3VariantFilesDiskBytesInDir(
                    revisionDir = tempRoot,
                    unusedVariants = listOf(ParakeetV3Variant.LITERT_NPU),
                    keptVariants = listOf(ParakeetV3Variant.LITERT_INT8),
                    aotSoc = null
                )
            )
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `migrateModelsDirectory atomically renames legacy cache dir preserving mtime and verification stamps`() {
        val tempRoot = Files.createTempDirectory("model_migrate_rename_test").toFile()
        try {
            val legacyBase = File(tempRoot, "cache/desert-ant-models")
            val persistentBase = File(tempRoot, "no_backup/desert-ant-models")
            val legacyRevDir = File(legacyBase, "ear/v0.2.0").apply { mkdirs() }
            val testArtifacts = listOf(
                com.voicebubble.openflow.settings.ModelFileArtifact("ear.tflite", 128L, "a".repeat(64))
            )
            val modelFile = File(legacyRevDir, "ear.tflite").apply {
                writeBytes(ByteArray(128))
                setLastModified(1_700_000_123_000L)
            }
            val origMtime = modelFile.lastModified()
            DesertAntModelStorage.writeModelManifestAndStamp(legacyRevDir, testArtifacts)
            File(legacyBase, "qwen3_0_6b").apply { mkdirs() }.let {
                File(it, "old.bin").writeBytes(ByteArray(8))
            }

            val moved = DesertAntModelStorage.migrateModelsDirectory(legacyBase, persistentBase)
            assertEquals(1, moved)
            assertFalse("Legacy removed model must be deleted", File(persistentBase, "qwen3_0_6b").exists())
            assertFalse("Legacy base dir should be removed once empty", legacyBase.exists())

            val migratedRevDir = File(persistentBase, "ear/v0.2.0")
            val migratedFile = File(migratedRevDir, "ear.tflite")
            assertTrue(migratedFile.isFile)
            assertEquals(origMtime, migratedFile.lastModified())
            assertTrue(DesertAntModelStorage.areAllArtifactsVerified(migratedRevDir, testArtifacts))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `migrateModelsDirectory merges overlapping trees, preserves dst files, merges stamps, and drops stale parts`() {
        val tempRoot = Files.createTempDirectory("model_migrate_merge_test").toFile()
        try {
            val legacyBase = File(tempRoot, "cache/desert-ant-models")
            val persistentBase = File(tempRoot, "no_backup/desert-ant-models")
            val legacyRev = File(legacyBase, "parakeet_ultra/v1.0.0").apply { mkdirs() }
            val dstRev = File(persistentBase, "parakeet_ultra/v1.0.0").apply { mkdirs() }

            val artA = com.voicebubble.openflow.settings.ModelFileArtifact("a.tflite", 64L, "a".repeat(64))
            val artB = com.voicebubble.openflow.settings.ModelFileArtifact("b.tflite", 32L, "b".repeat(64))

            File(legacyRev, "a.tflite").writeBytes(ByteArray(64))
            File(legacyRev, "a.tflite.part").writeBytes(ByteArray(12)) // stale; dst already has complete a.tflite
            File(legacyRev, "b.tflite").writeBytes(ByteArray(32))
            DesertAntModelStorage.writeModelManifestAndStamp(legacyRev, listOf(artA, artB))

            val dstA = File(dstRev, "a.tflite").apply { writeBytes(ByteArray(64)) }
            val dstAMtime = dstA.lastModified()
            DesertAntModelStorage.writeModelManifestAndStamp(dstRev, listOf(artA))

            val moved = DesertAntModelStorage.migrateModelsDirectory(legacyBase, persistentBase)
            assertTrue(moved >= 2)
            assertEquals(dstAMtime, dstA.lastModified())
            assertTrue(File(dstRev, "b.tflite").isFile)
            assertFalse("Stale .part must not overwrite complete dst file", File(dstRev, "a.tflite.part").exists())
            assertTrue(DesertAntModelStorage.areAllArtifactsVerified(dstRev, listOf(artA, artB)))
            assertFalse(legacyBase.exists())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `cleanupOrphanedVerifiedPartFilesInDir deletes stale part only when final file is verified`() {
        val tempRoot = Files.createTempDirectory("orphan_part_heal_test").toFile()
        try {
            val verifiedArt = com.voicebubble.openflow.settings.ModelFileArtifact("ok.tflite", 64L, "c".repeat(64))
            val unverifiedArt = com.voicebubble.openflow.settings.ModelFileArtifact("wip.tflite", 64L, "d".repeat(64))

            File(tempRoot, "ok.tflite").writeBytes(ByteArray(64))
            DesertAntModelStorage.writeModelManifestAndStamp(tempRoot, listOf(verifiedArt))
            val okPart = File(tempRoot, "ok.tflite.part").apply { writeBytes(ByteArray(10)) }

            // Unverified file with same size + .part must NOT have its .part deleted
            File(tempRoot, "wip.tflite").writeBytes(ByteArray(64))
            val wipPart = File(tempRoot, "wip.tflite.part").apply { writeBytes(ByteArray(10)) }

            assertFalse(DesertAntModelStorage.isModelDirectoryComplete(tempRoot, listOf(verifiedArt)))
            val removed = DesertAntModelStorage.cleanupOrphanedVerifiedPartFilesInDir(
                tempRoot,
                listOf(verifiedArt, unverifiedArt)
            )
            assertEquals(1, removed)
            assertFalse(okPart.exists())
            assertTrue(wipPart.exists())
            assertTrue(DesertAntModelStorage.isModelDirectoryComplete(tempRoot, listOf(verifiedArt)))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `selectFallbackVariant keeps current when downloaded and falls back to first downloaded variant otherwise`() {
        assertEquals(
            ParakeetUltraVariant.LITERT_FP16,
            DesertAntModelStorage.selectFallbackVariant(
                current = ParakeetUltraVariant.LITERT_FP16,
                downloaded = listOf(ParakeetUltraVariant.LITERT_NPU, ParakeetUltraVariant.LITERT_FP16)
            )
        )
        assertEquals(
            ParakeetUltraVariant.ONNX_INT8,
            DesertAntModelStorage.selectFallbackVariant(
                current = ParakeetUltraVariant.LITERT_NPU,
                downloaded = listOf(ParakeetUltraVariant.ONNX_INT8, ParakeetUltraVariant.ONNX_FP16)
            )
        )
        assertEquals(
            ParakeetUltraVariant.LITERT_NPU,
            DesertAntModelStorage.selectFallbackVariant(
                current = ParakeetUltraVariant.LITERT_NPU,
                downloaded = emptyList()
            )
        )
    }

    @Test
    fun `loadingLabelForSttEngine never reports Loading Voz for non-Voz engines`() {
        val base = ModelSettings()
        for (engine in SttEngine.entries) {
            val label = SmartPipeline.loadingLabelForSttEngine(base.withSttEngine(engine))
            if (engine == SttEngine.VOZ_EAR) {
                assertEquals("Loading Voz", label)
            } else {
                assertFalse(
                    "Engine $engine must not display Loading Voz (got '$label')",
                    label.contains("Voz", ignoreCase = true)
                )
                assertTrue("Expected Loading prefix for $engine, got '$label'", label.startsWith("Loading "))
            }
        }
    }

    @Test
    fun `computeStorageBreakdown uses real disk bytes and clamps multi-variant totals`() {
        val activeGemmaBytes = 2_150_000_000L
        val unusedWhisperQ4Bytes = 520_000_000L // smaller than Whisper Large V3 expectedBytes
        val parakeetTotalBytes = 1_100_000_000L
        val parakeetUnusedVariantBytes = 1_500_000_000L // intentionally > model total to test clamp

        val breakdown = DesertAntModelStorage.computeStorageBreakdown(
            diskBytesByModel = mapOf(
                DesertAntModel.GEMMA_4_E2B to activeGemmaBytes,
                DesertAntModel.WHISPER_LARGE_V3 to unusedWhisperQ4Bytes,
                DesertAntModel.PARAKEET_ULTRA to parakeetTotalBytes
            ),
            unusedModels = listOf(DesertAntModel.WHISPER_LARGE_V3),
            unusedVariantBytesByModel = mapOf(
                DesertAntModel.WHISPER_LARGE_V3 to 999_000_000L, // ignored because whole model is unused
                DesertAntModel.PARAKEET_ULTRA to parakeetUnusedVariantBytes
            )
        )

        val expectedTotal = activeGemmaBytes + unusedWhisperQ4Bytes + parakeetTotalBytes
        val expectedReclaimable = unusedWhisperQ4Bytes + parakeetTotalBytes
        assertEquals(expectedTotal, breakdown.totalUsedBytes)
        assertEquals(expectedReclaimable, breakdown.reclaimableBytes)
        assertEquals(activeGemmaBytes, breakdown.activeBytes)
        assertEquals(breakdown.totalUsedBytes, breakdown.activeBytes + breakdown.reclaimableBytes)
    }

    @Test
    fun `runtime stamps align on LiteRT 2_4_2, LiteRT-LM 0_19_1, and QAIRT 2_52`() {
        assertEquals("2.52", LiteRtNpuLibraryManager.QAIRT_VERSION)
        assertTrue(OnDeviceAotCompiler.RUNTIME_VERSION_STAMP.contains("litert_2.4.2"))
        assertTrue(OnDeviceAotCompiler.RUNTIME_VERSION_STAMP.contains("lm_0.19.1"))
        assertTrue(OnDeviceAotCompiler.RUNTIME_VERSION_STAMP.contains("qnn_2.52"))
    }

    @Test
    fun `shouldAttemptOnnxNnapi enables NNAPI for AUTO and NPU only`() {
        assertTrue(NpuHardwareManager.shouldAttemptOnnxNnapi(HardwareAccelerator.AUTO))
        assertTrue(NpuHardwareManager.shouldAttemptOnnxNnapi(HardwareAccelerator.NPU))
        assertFalse(NpuHardwareManager.shouldAttemptOnnxNnapi(HardwareAccelerator.GPU))
        assertFalse(NpuHardwareManager.shouldAttemptOnnxNnapi(HardwareAccelerator.CPU))
        for (accel in HardwareAccelerator.entries) {
            assertFalse(
                "Dynamic-shape ONNX must bypass NNAPI for $accel",
                NpuHardwareManager.shouldAttemptOnnxNnapi(accel, hasDynamicShapes = true)
            )
        }
    }

    @Test
    fun `shouldAttemptOnnxQnn gates QNN HTP to static Qualcomm AUTO or NPU only`() {
        assertTrue(NpuHardwareManager.shouldAttemptOnnxQnn(HardwareAccelerator.AUTO, NpuVendor.QUALCOMM_HEXAGON))
        assertTrue(NpuHardwareManager.shouldAttemptOnnxQnn(HardwareAccelerator.NPU, NpuVendor.QUALCOMM_HEXAGON))
        assertFalse(NpuHardwareManager.shouldAttemptOnnxQnn(HardwareAccelerator.GPU, NpuVendor.QUALCOMM_HEXAGON))
        assertFalse(NpuHardwareManager.shouldAttemptOnnxQnn(HardwareAccelerator.CPU, NpuVendor.QUALCOMM_HEXAGON))
        assertFalse(
            NpuHardwareManager.shouldAttemptOnnxQnn(
                HardwareAccelerator.AUTO,
                NpuVendor.QUALCOMM_HEXAGON,
                hasDynamicShapes = true
            )
        )
        for (vendor in listOf(NpuVendor.SAMSUNG_EXYNOS, NpuVendor.MEDIATEK_NEUROPILOT, NpuVendor.GOOGLE_TENSOR, NpuVendor.NONE)) {
            assertFalse(NpuHardwareManager.shouldAttemptOnnxQnn(HardwareAccelerator.AUTO, vendor))
        }
    }

    @Test
    fun `inspectQnnContextCacheDir manages cached, stale, crash-lock blocked, and unblocked states`() {
        val tempRoot = Files.createTempDirectory("ort_qnn_cache_test").toFile()
        try {
            val cacheDir = File(tempRoot, "cohere_onnx_fp16_enc_3001")
            val srcFp = "encoder_model_fp16.onnx:959736:1700000000:733889024:qnn_2.52:frames=3001"
            val buildFp = "nothing/pong/15/AP3A"

            assertEquals(
                NpuHardwareManager.QnnCacheInspectState.NEEDS_COMPILE,
                NpuHardwareManager.inspectQnnContextCacheDir(cacheDir, srcFp, buildFp)
            )

            cacheDir.mkdirs()
            File(cacheDir, NpuHardwareManager.ORT_QNN_CTX_MODEL_FILE).writeBytes(ByteArray(128))
            File(cacheDir, NpuHardwareManager.ORT_QNN_META_FILE).writeText(
                """{"sourceFp":"$srcFp","buildFp":"$buildFp"}"""
            )
            assertEquals(
                NpuHardwareManager.QnnCacheInspectState.READY_CACHED,
                NpuHardwareManager.inspectQnnContextCacheDir(cacheDir, srcFp, buildFp)
            )
            assertEquals(
                NpuHardwareManager.QnnCacheInspectState.NEEDS_COMPILE,
                NpuHardwareManager.inspectQnnContextCacheDir(cacheDir, srcFp, "nothing/pong/16/BP2A")
            )

            // Lingering compile lockfile simulates a native crash -> clears cache and marks BLOCKED
            File(cacheDir, NpuHardwareManager.ORT_QNN_LOCK_FILE).writeText("1")
            assertEquals(
                NpuHardwareManager.QnnCacheInspectState.BLOCKED,
                NpuHardwareManager.inspectQnnContextCacheDir(cacheDir, srcFp, buildFp)
            )
            assertFalse(File(cacheDir, NpuHardwareManager.ORT_QNN_LOCK_FILE).exists())
            assertFalse(File(cacheDir, NpuHardwareManager.ORT_QNN_CTX_MODEL_FILE).exists())
            assertTrue(File(cacheDir, NpuHardwareManager.ORT_QNN_BLOCKED_FILE).isFile)

            // Same build stays BLOCKED; newer build fingerprint unblocks
            assertEquals(
                NpuHardwareManager.QnnCacheInspectState.BLOCKED,
                NpuHardwareManager.inspectQnnContextCacheDir(cacheDir, srcFp, buildFp)
            )
            assertEquals(
                NpuHardwareManager.QnnCacheInspectState.NEEDS_COMPILE,
                NpuHardwareManager.inspectQnnContextCacheDir(cacheDir, srcFp, "nothing/pong/16/BP2A")
            )
            assertFalse(File(cacheDir, NpuHardwareManager.ORT_QNN_BLOCKED_FILE).exists())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `isServiceListedInEnabledSetting matches full short and multi-service entries only`() {
        val pkg = "com.voicebubble.openflow"
        val cls = "com.voicebubble.openflow.core.accessibility.TextInjectionAccessibilityService"
        val shortCls = ".core.accessibility.TextInjectionAccessibilityService"

        assertTrue(TextInjectionAccessibilityService.isServiceListedInEnabledSetting("$pkg/$cls", pkg, cls))
        assertTrue(TextInjectionAccessibilityService.isServiceListedInEnabledSetting("$pkg/$shortCls", pkg, cls))
        assertTrue(
            TextInjectionAccessibilityService.isServiceListedInEnabledSetting(
                "com.other.app/.SomeService:$pkg/$shortCls:com.third/.Svc",
                pkg,
                cls
            )
        )
        assertFalse(TextInjectionAccessibilityService.isServiceListedInEnabledSetting(null, pkg, cls))
        assertFalse(TextInjectionAccessibilityService.isServiceListedInEnabledSetting("", pkg, cls))
        assertFalse(TextInjectionAccessibilityService.isServiceListedInEnabledSetting("com.other.app/$cls", pkg, cls))
        assertFalse(TextInjectionAccessibilityService.isServiceListedInEnabledSetting("$pkg/.OtherService", pkg, cls))
    }
}
