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

import com.voicebubble.openflow.core.speech.AotArtifactKind
import com.voicebubble.openflow.core.speech.AotCompileState
import com.voicebubble.openflow.core.speech.GemmaTextProcessor
import com.voicebubble.openflow.core.speech.LiteRtNpuLibraryManager
import com.voicebubble.openflow.core.speech.NpuHardwareManager
import com.voicebubble.openflow.core.speech.NpuVendor
import com.voicebubble.openflow.core.speech.OnDeviceAotCompiler
import com.voicebubble.openflow.core.speech.SmartPipeline
import com.voicebubble.openflow.settings.ExynosAotSoc
import com.voicebubble.openflow.settings.FluidSpeechProVariant
import com.voicebubble.openflow.settings.Gemma4E2bAotSoc
import com.voicebubble.openflow.settings.Gemma4E2bVariant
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
                "stt_fluid_speech_pro_int8_clean",
                "stt_whisper_small_onnx_int8",
                "stt_parakeet_ultra_onnx_int8"
            )
            val keptDirs = listOf(
                "stt_parakeet_ultra_litert_fp16",
                "stt_parakeet_v3_litert_int8",
                "llm_gemma4_e2b"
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
            val gemmaDir = File(tempRoot, "llm_gemma4_e2b")
            val sourceFp = "gemma-4-E2B-it.litertlm:2588147712:1700000000000"
            val buildFp = "samsung/e3qxxx/15/AP3A"
            OnDeviceAotCompiler.writeCompiledMetadata(
                compiledDir = gemmaDir,
                status = AotCompileState.UNSUPPORTED.name,
                artifactKind = null,
                sourceFingerprint = sourceFp,
                buildFingerprint = buildFp,
                backendLabel = null,
                compileDurationMs = 0L,
                errorMessage = "Gemma 4 E2B does not support NPU AoT."
            )

            assertEquals(
                AotCompileState.UNSUPPORTED,
                OnDeviceAotCompiler.inspectCompiledDirectory(
                    compiledDir = gemmaDir,
                    expectedSourceFingerprint = sourceFp,
                    buildFingerprint = buildFp
                ).state
            )
            assertEquals(
                AotCompileState.NOT_COMPILED,
                OnDeviceAotCompiler.inspectCompiledDirectory(
                    compiledDir = gemmaDir,
                    expectedSourceFingerprint = sourceFp,
                    buildFingerprint = buildFp,
                    runtimeVersion = "older_runtime_stamp"
                ).state
            )

            OnDeviceAotCompiler.writeCompiledMetadata(
                compiledDir = gemmaDir,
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
                    compiledDir = gemmaDir,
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

        // Voz + Ear, Cohere Transcribe 2 Nano, Parakeet Redux, Nemotron 3.5 Live -> false
        for (engine in listOf(
            SttEngine.VOZ_EAR,
            SttEngine.COHERE_TRANSCRIBE_2_NANO,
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
    fun `OnDeviceAotCompiler restricts Local AI Compile AoT to NPU-partitionable LiteRT-LM models on plugin-capable hardware`() {
        // Gemma 4 E2B: NPU-partitionable -> requires on-device NPU compiler plugin
        assertTrue(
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

        // S1-mini: standard CPU/GPU export does NOT support NPU AoT unless custom *_npu.litertlm exists
        assertFalse(
            OnDeviceAotCompiler.supportsLocalAiAotCompilation(
                llmChoice = LlmModelChoice.S1_MINI,
                hasCustomNpuModelFile = false,
                hasOnDeviceNpuCompilerPlugin = true
            )
        )
        assertTrue(
            OnDeviceAotCompiler.supportsLocalAiAotCompilation(
                llmChoice = LlmModelChoice.S1_MINI,
                hasCustomNpuModelFile = true,
                hasOnDeviceNpuCompilerPlugin = true
            )
        )
        assertFalse(
            OnDeviceAotCompiler.supportsLocalAiAotCompilation(
                llmChoice = LlmModelChoice.S1_MINI,
                hasCustomNpuModelFile = true,
                hasOnDeviceNpuCompilerPlugin = false
            )
        )

        // CleanupTagger V3.1 (dynamic-shape ONNX) and Cleanup 1 (llama.cpp GGUF) -> always false
        for (choice in listOf(LlmModelChoice.CLEANUP_TAGGER_V3_1, LlmModelChoice.CLEANUP_1)) {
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
    fun `Gemma4E2bAotSoc detects all 9 supported SoCs and excludes incompatible chips`() {
        val positiveCases = listOf(
            "Qualcomm SM8850 Snapdragon 8 Elite Gen 5" to 36 to Gemma4E2bAotSoc.QUALCOMM_SM8850,
            "Qualcomm SM8750 sun 8 Elite" to 35 to Gemma4E2bAotSoc.QUALCOMM_SM8750,
            "Qualcomm SM8650 pineapple 8 Gen 3" to 35 to Gemma4E2bAotSoc.QUALCOMM_SM8650,
            "Qualcomm SM8550 kalama 8 Gen 2" to 34 to Gemma4E2bAotSoc.QUALCOMM_SM8550,
            "Qualcomm SM8450 taro 8 Gen 1" to 34 to Gemma4E2bAotSoc.QUALCOMM_SM8450,
            "Qualcomm QCS8275" to 34 to Gemma4E2bAotSoc.QUALCOMM_QCS8275,
            "MediaTek MT6989 Dimensity 9300" to 34 to Gemma4E2bAotSoc.MEDIATEK_MT6989,
            "Google Tensor G5 laguna" to 37 to Gemma4E2bAotSoc.GOOGLE_TENSOR_G5,
            "Google Tensor G6 malibu" to 36 to Gemma4E2bAotSoc.GOOGLE_TENSOR_G6
        )
        for ((sigAndSdk, expected) in positiveCases) {
            val (sig, sdk) = sigAndSdk
            assertEquals("Expected $expected for '$sig' (sdk=$sdk)", expected, Gemma4E2bAotSoc.detect(sig, sdk))
        }

        // Negative guards: Tensor G5 < SDK 37, Gen 6 Snapdragon, SM8475 (8+ Gen 1), Exynos
        assertNull(Gemma4E2bAotSoc.detect("Google Tensor G5 laguna", 36))
        assertNull(Gemma4E2bAotSoc.detect("Qualcomm SM8950 Snapdragon 8 Elite Gen 6", 37))
        assertNull(Gemma4E2bAotSoc.detect("Qualcomm SM8975 Snapdragon 8 Elite Extreme Gen 6", 37))
        assertNull(Gemma4E2bAotSoc.detect("Qualcomm SM8475 Snapdragon 8+ Gen 1", 34))
        assertNull(Gemma4E2bAotSoc.detect("Samsung S5E9965 Exynos 2600", 36))
    }

    @Test
    fun `Gemma4E2bAotSoc and standard artifact use valid SHA-256 sizes and pinned HuggingFace commits`() {
        val sha256Regex = Regex("^[0-9a-f]{64}$")
        val pinnedUrlRegex = Regex("^https://huggingface\\.co/.+/resolve/[0-9a-f]{40}/.+\\.litertlm$")

        for (soc in Gemma4E2bAotSoc.entries) {
            assertTrue("Bad size for ${soc.name}", soc.modelSizeBytes > 2_000_000_000L)
            assertTrue("Bad SHA-256 for ${soc.name}", sha256Regex.matches(soc.modelSha256))
            assertTrue("Unpinned URL for ${soc.name}: ${soc.downloadUrl}", pinnedUrlRegex.matches(soc.downloadUrl))
            assertTrue("Missing fileName match for ${soc.name}", soc.downloadUrl.endsWith("/${soc.fileName}"))
            assertTrue(Gemma4E2bAotSoc.isPrecompiledAotFileName(soc.fileName))
        }
        assertFalse(Gemma4E2bAotSoc.isPrecompiledAotFileName(LlmModelChoice.GEMMA_4_E2B.modelFileName))

        val std = ModelDownloadManager.GEMMA_4_E2B_STANDARD_ARTIFACT
        assertTrue(std.sizeBytes > 2_000_000_000L)
        assertTrue(sha256Regex.matches(std.sha256))
        val stdUrl = std.downloadUrl
        assertNotNull(stdUrl)
        assertTrue(pinnedUrlRegex.matches(stdUrl!!))
        assertTrue(stdUrl.endsWith("/gemma-4-E2B-it.litertlm"))
    }

    @Test
    fun `Gemma4E2bVariant defaults, artifacts, and delete guards behave accurately`() {
        assertEquals(Gemma4E2bVariant.NPU_AOT, Gemma4E2bVariant.defaultForDevice(Gemma4E2bAotSoc.QUALCOMM_SM8750))
        assertEquals(Gemma4E2bVariant.STANDARD, Gemma4E2bVariant.defaultForDevice(null))
        assertEquals(Gemma4E2bVariant.STANDARD, Gemma4E2bVariant.effectiveVariant(Gemma4E2bVariant.NPU_AOT, null))
        assertEquals(Gemma4E2bVariant.NPU_AOT, Gemma4E2bVariant.effectiveVariant(Gemma4E2bVariant.NPU_AOT, Gemma4E2bAotSoc.QUALCOMM_SM8650))

        val aotArtifacts = ModelDownloadManager.artifactsForGemma4E2b(Gemma4E2bVariant.NPU_AOT, Gemma4E2bAotSoc.QUALCOMM_SM8750)
        assertEquals(listOf(Gemma4E2bAotSoc.QUALCOMM_SM8750.fileName), aotArtifacts.map { it.relativePath })

        val stdArtifacts = ModelDownloadManager.artifactsForGemma4E2b(Gemma4E2bVariant.NPU_AOT, null)
        assertEquals(listOf("gemma-4-E2B-it.litertlm"), stdArtifacts.map { it.relativePath })

        val activeGemmaAot = ModelSettings(
            gemmaEnabled = true,
            selectedLlmModel = LlmModelChoice.GEMMA_4_E2B,
            gemma4E2bVariant = Gemma4E2bVariant.NPU_AOT
        )
        assertFalse(activeGemmaAot.canDeleteGemma4Variant(Gemma4E2bVariant.NPU_AOT, Gemma4E2bAotSoc.QUALCOMM_SM8750))
        assertTrue(activeGemmaAot.canDeleteGemma4Variant(Gemma4E2bVariant.STANDARD, Gemma4E2bAotSoc.QUALCOMM_SM8750))
        assertFalse(activeGemmaAot.canDeleteGemma4Variant(Gemma4E2bVariant.STANDARD, null))

        val disabledGemma = activeGemmaAot.copy(gemmaEnabled = false)
        assertTrue(disabledGemma.canDeleteGemma4Variant(Gemma4E2bVariant.NPU_AOT, Gemma4E2bAotSoc.QUALCOMM_SM8750))
    }

    @Test
    fun `GemmaTextProcessor resolves pre-compiled AOT bundle and forces NPU without FP16 activation override`() {
        val tempDir = Files.createTempDirectory("gemma4_aot_resolve_test").toFile()
        try {
            val soc = Gemma4E2bAotSoc.QUALCOMM_SM8750
            val stdFile = File(tempDir, "gemma-4-E2B-it.litertlm").apply { writeBytes(ByteArray(16)) }
            val aotFile = File(tempDir, soc.fileName).apply { writeBytes(ByteArray(16)) }

            assertEquals(
                aotFile.absolutePath,
                GemmaTextProcessor.resolveBestModelFile(
                    modelDir = tempDir,
                    llmChoice = LlmModelChoice.GEMMA_4_E2B,
                    wantNpu = true,
                    gemma4Variant = Gemma4E2bVariant.NPU_AOT,
                    gemma4AotSoc = soc
                ).absolutePath
            )
            assertEquals(
                stdFile.absolutePath,
                GemmaTextProcessor.resolveBestModelFile(
                    modelDir = tempDir,
                    llmChoice = LlmModelChoice.GEMMA_4_E2B,
                    wantNpu = true,
                    gemma4Variant = Gemma4E2bVariant.STANDARD,
                    gemma4AotSoc = soc
                ).absolutePath
            )

            assertNull(
                GemmaTextProcessor.preferredActivationDataType(
                    llmChoice = LlmModelChoice.GEMMA_4_E2B,
                    isCpuBackend = false,
                    isNpuBackend = true
                )
            )
            assertTrue(
                GemmaTextProcessor.shouldAllowNpuBackend(
                    llmChoice = LlmModelChoice.GEMMA_4_E2B,
                    accelerator = HardwareAccelerator.CPU,
                    hasHardwareNpu = false,
                    hasCustomNpuModelFile = false,
                    isPrecompiledAotModelFile = true
                )
            )
        } finally {
            tempDir.deleteRecursively()
        }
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
    fun `requiresExclusiveNpuStaging isolates Gemma 4 E2B NPU AoT from LiteRT NPU STT only`() {
        // Exclusive staging required for Gemma 4 E2B NPU AoT + LiteRT STT engines
        assertTrue(
            SmartPipeline.requiresExclusiveNpuStaging(
                sttEngine = SttEngine.PARAKEET_ULTRA,
                isRemoteVozActive = false,
                parakeetUltraVariant = ParakeetUltraVariant.LITERT_NPU,
                parakeetV3Variant = ParakeetV3Variant.ONNX_INT8,
                llmChoice = LlmModelChoice.GEMMA_4_E2B,
                gemma4Variant = Gemma4E2bVariant.NPU_AOT
            )
        )
        assertTrue(
            SmartPipeline.requiresExclusiveNpuStaging(
                sttEngine = SttEngine.PARAKEET_ULTRA,
                isRemoteVozActive = false,
                parakeetUltraVariant = ParakeetUltraVariant.LITERT_FP16,
                parakeetV3Variant = ParakeetV3Variant.ONNX_INT8,
                llmChoice = LlmModelChoice.GEMMA_4_E2B,
                gemma4Variant = Gemma4E2bVariant.NPU_AOT
            )
        )
        assertTrue(
            SmartPipeline.requiresExclusiveNpuStaging(
                sttEngine = SttEngine.PARAKEET_V3,
                isRemoteVozActive = false,
                parakeetUltraVariant = ParakeetUltraVariant.ONNX_INT8,
                parakeetV3Variant = ParakeetV3Variant.LITERT_NPU,
                llmChoice = LlmModelChoice.GEMMA_4_E2B,
                gemma4Variant = Gemma4E2bVariant.NPU_AOT
            )
        )
        assertTrue(
            SmartPipeline.requiresExclusiveNpuStaging(
                sttEngine = SttEngine.PARAKEET_V3,
                isRemoteVozActive = false,
                parakeetUltraVariant = ParakeetUltraVariant.ONNX_INT8,
                parakeetV3Variant = ParakeetV3Variant.LITERT_INT8,
                llmChoice = LlmModelChoice.GEMMA_4_E2B,
                gemma4Variant = Gemma4E2bVariant.NPU_AOT
            )
        )
        assertTrue(
            SmartPipeline.requiresExclusiveNpuStaging(
                sttEngine = SttEngine.VOZ_EAR,
                isRemoteVozActive = false,
                parakeetUltraVariant = ParakeetUltraVariant.ONNX_INT8,
                parakeetV3Variant = ParakeetV3Variant.ONNX_INT8,
                llmChoice = LlmModelChoice.GEMMA_4_E2B,
                gemma4Variant = Gemma4E2bVariant.NPU_AOT
            )
        )

        // Co-residency allowed for ONNX STT, remote Voz, standard Gemma 4 E2B, or other LLMs
        assertFalse(
            SmartPipeline.requiresExclusiveNpuStaging(
                sttEngine = SttEngine.PARAKEET_ULTRA,
                isRemoteVozActive = false,
                parakeetUltraVariant = ParakeetUltraVariant.ONNX_INT8,
                parakeetV3Variant = ParakeetV3Variant.ONNX_INT8,
                llmChoice = LlmModelChoice.GEMMA_4_E2B,
                gemma4Variant = Gemma4E2bVariant.NPU_AOT
            )
        )
        assertFalse(
            SmartPipeline.requiresExclusiveNpuStaging(
                sttEngine = SttEngine.PARAKEET_V3,
                isRemoteVozActive = false,
                parakeetUltraVariant = ParakeetUltraVariant.ONNX_INT8,
                parakeetV3Variant = ParakeetV3Variant.ONNX_INT8,
                llmChoice = LlmModelChoice.GEMMA_4_E2B,
                gemma4Variant = Gemma4E2bVariant.NPU_AOT
            )
        )
        for (onnxEngine in listOf(
            SttEngine.FLUID_SPEECH_PRO,
            SttEngine.COHERE_TRANSCRIBE_2_NANO,
            SttEngine.PARAKEET_REDUX,
            SttEngine.NEMOTRON_3_5_LIVE
        )) {
            assertFalse(
                SmartPipeline.requiresExclusiveNpuStaging(
                    sttEngine = onnxEngine,
                    isRemoteVozActive = false,
                    parakeetUltraVariant = ParakeetUltraVariant.ONNX_INT8,
                    parakeetV3Variant = ParakeetV3Variant.ONNX_INT8,
                    llmChoice = LlmModelChoice.GEMMA_4_E2B,
                    gemma4Variant = Gemma4E2bVariant.NPU_AOT
                )
            )
        }
        assertFalse(
            SmartPipeline.requiresExclusiveNpuStaging(
                sttEngine = SttEngine.VOZ_EAR,
                isRemoteVozActive = true,
                parakeetUltraVariant = ParakeetUltraVariant.LITERT_NPU,
                parakeetV3Variant = ParakeetV3Variant.LITERT_NPU,
                llmChoice = LlmModelChoice.GEMMA_4_E2B,
                gemma4Variant = Gemma4E2bVariant.NPU_AOT
            )
        )
        assertFalse(
            SmartPipeline.requiresExclusiveNpuStaging(
                sttEngine = SttEngine.PARAKEET_ULTRA,
                isRemoteVozActive = false,
                parakeetUltraVariant = ParakeetUltraVariant.LITERT_NPU,
                parakeetV3Variant = ParakeetV3Variant.LITERT_NPU,
                llmChoice = LlmModelChoice.GEMMA_4_E2B,
                gemma4Variant = Gemma4E2bVariant.STANDARD
            )
        )
        assertFalse(
            SmartPipeline.requiresExclusiveNpuStaging(
                sttEngine = SttEngine.PARAKEET_ULTRA,
                isRemoteVozActive = false,
                parakeetUltraVariant = ParakeetUltraVariant.LITERT_NPU,
                parakeetV3Variant = ParakeetV3Variant.LITERT_NPU,
                llmChoice = LlmModelChoice.S1_MINI,
                gemma4Variant = Gemma4E2bVariant.NPU_AOT
            )
        )
    }

    @Test
    fun `precompiled Gemma 4 NPU AoT disables GPU and CPU fallback candidates`() {
        assertFalse(GemmaTextProcessor.shouldAppendNonNpuFallbacks(isPrecompiledAotModelFile = true))
        assertTrue(GemmaTextProcessor.shouldAppendNonNpuFallbacks(isPrecompiledAotModelFile = false))
    }

    @Test
    fun `runtime stamps align on LiteRT 2_5_0, LiteRT-LM 0_19_1, and QAIRT 2_53`() {
        assertEquals("2.53", LiteRtNpuLibraryManager.QAIRT_VERSION)
        assertTrue(OnDeviceAotCompiler.RUNTIME_VERSION_STAMP.contains("litert_2.5.0"))
        assertTrue(OnDeviceAotCompiler.RUNTIME_VERSION_STAMP.contains("lm_0.19.1"))
        assertTrue(OnDeviceAotCompiler.RUNTIME_VERSION_STAMP.contains("qnn_2.53"))
    }
}
