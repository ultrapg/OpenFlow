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

import com.voicebubble.openflow.core.speech.LiteRtNpuLibraryManager
import com.voicebubble.openflow.core.speech.NpuHardwareManager
import com.voicebubble.openflow.core.speech.NpuVendor
import com.voicebubble.openflow.core.speech.ParakeetUltraDecoderUtils
import com.voicebubble.openflow.settings.DesertAntModel
import com.voicebubble.openflow.settings.DesertAntModelStorage
import com.voicebubble.openflow.settings.LlmModelChoice
import com.voicebubble.openflow.settings.LlmProviderMode
import com.voicebubble.openflow.settings.ModelDownloadManager
import com.voicebubble.openflow.settings.ModelSettings
import com.voicebubble.openflow.settings.ParakeetUltraAotSoc
import com.voicebubble.openflow.settings.ParakeetUltraVariant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ParakeetUltraTest {

    private val sha256Regex = Regex("^[0-9a-f]{64}$")

    @Test
    fun `all Parakeet Ultra variants and SoC AOT specs have valid artifacts and exact byte totals`() {
        val modelSpec = ModelDownloadManager.MODEL_SPECS[DesertAntModel.PARAKEET_ULTRA]
        assertNotNull(modelSpec)
        val (revision, defaultArtifacts) = modelSpec!!
        assertEquals("v1.0.0", revision)
        assertEquals(
            DesertAntModel.PARAKEET_ULTRA.expectedBytes,
            defaultArtifacts.sumOf { it.sizeBytes }
        )

        for (variant in ParakeetUltraVariant.entries) {
            val artifacts = ModelDownloadManager.artifactsForParakeetUltra(variant, aotSoc = null)
            assertTrue("Expected non-empty artifacts for $variant", artifacts.isNotEmpty())
            assertEquals(
                "Duplicate paths in $variant",
                artifacts.size,
                artifacts.map { it.relativePath }.distinct().size
            )
            artifacts.forEach { artifact ->
                assertTrue("Positive size required for ${artifact.relativePath}", artifact.sizeBytes > 0L)
                assertTrue(
                    "Invalid SHA-256 for ${artifact.relativePath}: ${artifact.sha256}",
                    sha256Regex.matches(artifact.sha256)
                )
                assertTrue(
                    "Expected HuggingFace URL for ${artifact.relativePath}",
                    artifact.downloadUrl.orEmpty().startsWith("https://huggingface.co/")
                )
            }
        }

        for (soc in ParakeetUltraAotSoc.entries) {
            val aotArtifacts = ModelDownloadManager.artifactsForParakeetUltra(
                variant = ParakeetUltraVariant.LITERT_NPU,
                aotSoc = soc
            )
            assertTrue(
                "Expected AOT encoder ${soc.encoderFileName} in artifacts",
                aotArtifacts.any { it.relativePath == soc.encoderFileName }
            )
            assertTrue(sha256Regex.matches(soc.encoderSha256))
            assertTrue(soc.encoderSizeBytes > 1_000_000_000L)
        }
    }

    @Test
    fun `ParakeetUltraAotSoc detects all 10 flagship SoCs and enforces Android 17 Tensor G5 guard`() {
        assertEquals(ParakeetUltraAotSoc.QUALCOMM_SM8550, ParakeetUltraAotSoc.detect("qcom kalama sm8550", 35))
        assertEquals(ParakeetUltraAotSoc.QUALCOMM_SM8650, ParakeetUltraAotSoc.detect("Qualcomm SM8650 Pineapple", 35))
        assertEquals(ParakeetUltraAotSoc.QUALCOMM_SM8750, ParakeetUltraAotSoc.detect("Snapdragon 8 Elite (sun)", 36))
        assertEquals(ParakeetUltraAotSoc.QUALCOMM_SM8850, ParakeetUltraAotSoc.detect("Qualcomm sm8850 canoe", 36))
        assertEquals(ParakeetUltraAotSoc.QUALCOMM_SM8950, ParakeetUltraAotSoc.detect("Qualcomm SM8950", 37))
        assertEquals(ParakeetUltraAotSoc.QUALCOMM_SM8975, ParakeetUltraAotSoc.detect("Qualcomm SM8975", 37))
        assertEquals(ParakeetUltraAotSoc.MEDIATEK_MT6991, ParakeetUltraAotSoc.detect("MediaTek Dimensity 9400 mt6991", 35))
        assertEquals(ParakeetUltraAotSoc.MEDIATEK_MT6993, ParakeetUltraAotSoc.detect("MediaTek MT6993 (9500)", 36))
        assertEquals(ParakeetUltraAotSoc.GOOGLE_TENSOR_G6, ParakeetUltraAotSoc.detect("Google Tensor G6 Malibu", 37))

        // Tensor G5 AOT binary fails on Android 16 (API 36) and is gated to Android 17+ (API 37+)
        assertNull(ParakeetUltraAotSoc.detect("Google Tensor G5 Laguna", sdkInt = 36))
        assertEquals(
            ParakeetUltraAotSoc.GOOGLE_TENSOR_G5,
            ParakeetUltraAotSoc.detect("Google Tensor G5 Laguna", sdkInt = 37)
        )

        assertNull(ParakeetUltraAotSoc.detect("Samsung Exynos 2400", sdkInt = 35))
    }

    @Test
    fun `ParakeetUltraDecoderUtils parses vocab and decodes timed SentencePiece transcriptions`() {
        val vocabFromTxt = ParakeetUltraDecoderUtils.parseVocabTxt(
            sequenceOf(
                "<unk> 0",
                "\u2581Hello 1",
                "\u2581world 2",
                "<0x21> 3",
                "<|en|> 4",
                "<blk> 8192"
            )
        )
        assertEquals("<unk>", vocabFromTxt[0])
        assertEquals("\u2581Hello", vocabFromTxt[1])
        assertEquals("!", vocabFromTxt[3])

        val vocabFromObjJson = ParakeetUltraDecoderUtils.parseTokenizerJson(
            """{"model":{"vocab":{"<unk>":0,"\u2581Hi":1,"<0x3F>":2}}}"""
        )
        assertEquals(listOf("<unk>", "\u2581Hi", "?"), vocabFromObjJson)

        val vocabFromArrayJson = ParakeetUltraDecoderUtils.parseTokenizerJson(
            """{"model":{"vocab":[["<unk>",0.0],["\u2581Test",-1.2]]}}"""
        )
        assertEquals(listOf("<unk>", "\u2581Test"), vocabFromArrayJson)

        assertTrue(ParakeetUltraDecoderUtils.isSpecialToken(""))
        assertTrue(ParakeetUltraDecoderUtils.isSpecialToken("<unk>"))
        assertTrue(ParakeetUltraDecoderUtils.isSpecialToken("<pad>"))
        assertTrue(ParakeetUltraDecoderUtils.isSpecialToken("<blk>"))
        assertTrue(ParakeetUltraDecoderUtils.isSpecialToken("<|en|>"))
        assertFalse(ParakeetUltraDecoderUtils.isSpecialToken("\u2581Hello"))

        // argmaxRange: ties resolve to earliest index; NaN takes precedence cleanly
        assertEquals(1, ParakeetUltraDecoderUtils.argmaxRange(floatArrayOf(0f, -2f, -1f, -1f, 9f), start = 1, count = 3))
        assertEquals(2, ParakeetUltraDecoderUtils.argmaxRange(floatArrayOf(-5f, 3f, Float.NaN, 9f), start = 0, count = 4))

        val tx = ParakeetUltraDecoderUtils.buildTimedTranscription(
            tokenFrames = listOf(
                4 to 0,    // <|en|> ignored
                1 to 2,    // ▁Hello at frame 2 (0.16s)
                8192 to 3, // blank ignored
                2 to 5,    // ▁world at frame 5 (0.40s)
                3 to 6     // ! merges into current word
            ),
            vocabulary = vocabFromTxt,
            sampleCount = 32_000,
            windowOffsetSec = 1.0
        )
        assertEquals("Hello world!", tx.text)
        assertEquals(2, tx.words.size)
        assertEquals("Hello", tx.words[0].text)
        assertEquals(1.16, tx.words[0].start, 1e-4)
        assertEquals("world!", tx.words[1].text)
        assertEquals(1.40, tx.words[1].start, 1e-4)
        assertEquals(2.0, tx.duration, 1e-4)
    }

    @Test
    fun `ModelSettings Parakeet Ultra engine flags and deletion guards enforce consistency`() {
        val defaults = ModelSettings()
        assertFalse(defaults.parakeetUltraModeEnabled)
        assertEquals(ParakeetUltraVariant.LITERT_NPU, defaults.parakeetUltraVariant)

        val parakeetNoAi = ModelSettings(
            parakeetUltraModeEnabled = true,
            parakeetUltraVariant = ParakeetUltraVariant.LITERT_NPU,
            punctEnabled = true
        )
        assertTrue(parakeetNoAi.isModelEnabled(DesertAntModel.PARAKEET_ULTRA))
        assertTrue(parakeetNoAi.isModelEnabled(DesertAntModel.PUNCT))
        assertFalse(parakeetNoAi.isModelEnabled(DesertAntModel.VOZ))
        assertFalse(parakeetNoAi.isModelEnabled(DesertAntModel.EAR))
        assertFalse(parakeetNoAi.isModelEnabled(DesertAntModel.NEMOTRON_3_5_INT8))
        assertFalse(parakeetNoAi.isModelLocallyRequired(DesertAntModel.VOZ))
        assertTrue(parakeetNoAi.canDeleteModel(DesertAntModel.VOZ))
        assertTrue(parakeetNoAi.canDeleteModel(DesertAntModel.EAR))
        assertFalse(parakeetNoAi.canDeleteModel(DesertAntModel.PUNCT))

        val parakeetWithAi = parakeetNoAi.copy(
            gemmaEnabled = true,
            llmProvider = LlmProviderMode.LOCAL,
            selectedLlmModel = LlmModelChoice.GEMMA_4_E2B
        )
        assertTrue(parakeetWithAi.canDeleteModel(DesertAntModel.PUNCT))

        // Generic FP16 must be protected when LITERT_NPU runs on fallback (aotSoc == null)
        assertFalse(parakeetNoAi.canDeleteParakeetVariant(ParakeetUltraVariant.LITERT_NPU, aotSoc = null))
        assertFalse(parakeetNoAi.canDeleteParakeetVariant(ParakeetUltraVariant.LITERT_FP16, aotSoc = null))
        assertTrue(
            parakeetNoAi.canDeleteParakeetVariant(
                ParakeetUltraVariant.LITERT_FP16,
                aotSoc = ParakeetUltraAotSoc.QUALCOMM_SM8750
            )
        )
        assertTrue(parakeetNoAi.canDeleteParakeetVariant(ParakeetUltraVariant.ONNX_W4A8, aotSoc = null))

        // Inactive engine allows deleting all variants
        assertTrue(defaults.canDeleteParakeetVariant(ParakeetUltraVariant.LITERT_NPU, aotSoc = null))
        assertTrue(defaults.canDeleteParakeetVariant(ParakeetUltraVariant.LITERT_FP16, aotSoc = null))
    }

    @Test
    fun `DesertAntModelStorage manages per-variant bytes, shared cores, and storageVersion on delete`() {
        val tempRoot = Files.createTempDirectory("parakeet_ultra_storage_test").toFile()
        try {
            val revisionDir = File(tempRoot, "v1.0.0").apply { mkdirs() }
            // LiteRT shared + FP16 encoder
            File(revisionDir, "parakeet_ultra_mel_30s.tflite").writeBytes(ByteArray(1_000))
            File(revisionDir, "parakeet_ultra_decoder_i8.tflite").writeBytes(ByteArray(2_000))
            File(revisionDir, "tokenizer.json").writeBytes(ByteArray(300))
            File(revisionDir, "parakeet_ultra_encoder_30s_f16.tflite").writeBytes(ByteArray(4_000))
            // ONNX shared + shared INT8 decoder + W4A8 & INT8 encoders
            File(revisionDir, "nemo128-f32.onnx").writeBytes(ByteArray(500))
            File(revisionDir, "vocab.txt").writeBytes(ByteArray(200))
            File(revisionDir, "onnx_decoder_int8.onnx").writeBytes(ByteArray(1_500))
            File(revisionDir, "onnx_w4a8_encoder.onnx").writeBytes(ByteArray(3_000))
            File(revisionDir, "onnx_int8_encoder.onnx").writeBytes(ByteArray(6_000))

            assertEquals(4_000L, DesertAntModelStorage.parakeetVariantDiskBytesInDir(revisionDir, ParakeetUltraVariant.LITERT_FP16))
            assertEquals(3_000L, DesertAntModelStorage.parakeetVariantDiskBytesInDir(revisionDir, ParakeetUltraVariant.ONNX_W4A8))
            assertEquals(6_000L, DesertAntModelStorage.parakeetVariantDiskBytesInDir(revisionDir, ParakeetUltraVariant.ONNX_INT8))
            assertEquals(5_500L, DesertAntModelStorage.parakeetSharedCoreBytesInDir(revisionDir))

            val initialCached = DesertAntModelStorage.cachedOrPartialParakeetVariantsInDir(revisionDir)
            assertTrue(ParakeetUltraVariant.LITERT_FP16 in initialCached)
            assertTrue(ParakeetUltraVariant.ONNX_W4A8 in initialCached)
            assertTrue(ParakeetUltraVariant.ONNX_INT8 in initialCached)

            // Deleting W4A8 must preserve shared INT8 decoder and ONNX shared files for ONNX_INT8
            val v0 = DesertAntModelStorage.storageVersion.value
            val freedW4a8 = DesertAntModelStorage.deleteParakeetVariantInDir(
                modelRootDir = tempRoot,
                revisionDir = revisionDir,
                variant = ParakeetUltraVariant.ONNX_W4A8,
                aotSoc = null
            )
            assertEquals(3_000L, freedW4a8)
            assertTrue(DesertAntModelStorage.storageVersion.value > v0)
            assertFalse(File(revisionDir, "onnx_w4a8_encoder.onnx").exists())
            assertTrue(File(revisionDir, "onnx_decoder_int8.onnx").exists())
            assertTrue(File(revisionDir, "nemo128-f32.onnx").exists())

            // Deleting ONNX_INT8 removes the last consumer of onnx_decoder_int8.onnx & ONNX shared files
            val v1 = DesertAntModelStorage.storageVersion.value
            val freedInt8 = DesertAntModelStorage.deleteParakeetVariantInDir(
                modelRootDir = tempRoot,
                revisionDir = revisionDir,
                variant = ParakeetUltraVariant.ONNX_INT8,
                aotSoc = null
            )
            assertEquals(6_000L + 1_500L + 500L + 200L, freedInt8)
            assertTrue(DesertAntModelStorage.storageVersion.value > v1)
            assertFalse(File(revisionDir, "onnx_decoder_int8.onnx").exists())
            assertFalse(File(revisionDir, "nemo128-f32.onnx").exists())
            assertTrue(File(revisionDir, "parakeet_ultra_encoder_30s_f16.tflite").exists())

            // Deleting the final LiteRT variant deletes the whole root directory cleanly
            val freedFinal = DesertAntModelStorage.deleteParakeetVariantInDir(
                modelRootDir = tempRoot,
                revisionDir = revisionDir,
                variant = ParakeetUltraVariant.LITERT_FP16,
                aotSoc = null
            )
            assertTrue(freedFinal >= 7_300L)
            assertFalse(tempRoot.exists())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `LiteRtNpuLibraryManager isolates single vendor dispatch lib and excludes conflicting vendors`() {
        assertEquals(
            "libLiteRtDispatch_Qualcomm.so",
            LiteRtNpuLibraryManager.vendorSpecFor(NpuVendor.QUALCOMM_HEXAGON)?.dispatchLibName
        )
        assertEquals(
            "libLiteRtDispatch_MediaTek.so",
            LiteRtNpuLibraryManager.vendorSpecFor(NpuVendor.MEDIATEK_NEUROPILOT)?.dispatchLibName
        )
        assertEquals(
            "libLiteRtDispatch_GoogleTensor.so",
            LiteRtNpuLibraryManager.vendorSpecFor(NpuVendor.GOOGLE_TENSOR)?.dispatchLibName
        )
        assertEquals(
            "libLiteRtDispatch_Samsung.so",
            LiteRtNpuLibraryManager.vendorSpecFor(NpuVendor.SAMSUNG_EXYNOS)?.dispatchLibName
        )
        assertNull(LiteRtNpuLibraryManager.vendorSpecFor(NpuVendor.HISILICON_KIRIN))
        assertNull(LiteRtNpuLibraryManager.vendorSpecFor(NpuVendor.GENERIC_NNAPI))
        assertNull(LiteRtNpuLibraryManager.vendorSpecFor(NpuVendor.NONE))

        val tempRoot = Files.createTempDirectory("litert_npu_isolation_test").toFile()
        try {
            val nativeDir = File(tempRoot, "jniLibs").apply { mkdirs() }
            val targetDir = File(tempRoot, "isolated_qualcomm").apply { mkdirs() }

            // Simulate all 4 vendor dispatch + compiler plugin libs and ARM64 QNN libs in nativeLibraryDir
            listOf(
                "libLiteRtDispatch_GoogleTensor.so",
                "libLiteRtDispatch_MediaTek.so",
                "libLiteRtDispatch_Qualcomm.so",
                "libLiteRtDispatch_Samsung.so",
                "libLiteRtCompilerPlugin_google_tensor.so",
                "libLiteRtCompilerPlugin_MediaTek.so",
                "libLiteRtCompilerPlugin_Qualcomm.so",
                "libLiteRtCompilerPlugin_Samsung.so",
                "libQnnHtp.so",
                "libQnnSystem.so",
                "libQnnHtpV79Stub.so"
            ).forEach { File(nativeDir, it).writeBytes(ByteArray(32)) }

            // Pre-populate stale conflicting vendor dispatch & compiler plugin entries (including a dangling symlink)
            File(targetDir, "libLiteRtDispatch_GoogleTensor.so").writeBytes(ByteArray(16))
            File(targetDir, "libLiteRtDispatch_Samsung.so").writeBytes(ByteArray(16))
            File(targetDir, "libLiteRtCompilerPlugin_Qualcomm.so").writeBytes(ByteArray(16))
            java.nio.file.Files.createSymbolicLink(
                File(targetDir, "libLiteRtDispatch_MediaTek.so").toPath(),
                File(tempRoot, "missing_mediatek.so").toPath()
            )
            // Linked Hexagon DSP Skel in targetDir must remain untouched
            File(targetDir, "libQnnHtpV79Skel.so").writeBytes(ByteArray(64))

            val qualcommSpec = LiteRtNpuLibraryManager.vendorSpecFor(NpuVendor.QUALCOMM_HEXAGON)!!
            val okAot = LiteRtNpuLibraryManager.stageIsolatedVendorLibraries(
                nativeLibDir = nativeDir,
                targetDir = targetDir,
                spec = qualcommSpec,
                includeCompilerPlugin = false
            )
            assertTrue(okAot)
            listOf(
                "libLiteRtDispatch_Qualcomm.so",
                "libQnnHtp.so",
                "libQnnSystem.so",
                "libQnnHtpV79Stub.so"
            ).forEach { libName ->
                val link = File(targetDir, libName)
                assertTrue("$libName must be a symbolic link", java.nio.file.Files.isSymbolicLink(link.toPath()))
                assertEquals(
                    File(nativeDir, libName).absolutePath,
                    java.nio.file.Files.readSymbolicLink(link.toPath()).toString()
                )
            }
            assertTrue(File(targetDir, "libQnnHtpV79Skel.so").isFile)
            assertFalse(File(targetDir, "libLiteRtDispatch_GoogleTensor.so").exists())
            assertFalse(java.nio.file.Files.isSymbolicLink(File(targetDir, "libLiteRtDispatch_MediaTek.so").toPath()))
            assertFalse(File(targetDir, "libLiteRtDispatch_Samsung.so").exists())
            assertFalse(File(targetDir, "libLiteRtCompilerPlugin_Qualcomm.so").exists())
            assertFalse(File(targetDir, "libLiteRtCompilerPlugin_google_tensor.so").exists())
            assertFalse(File(targetDir, "libLiteRtCompilerPlugin_Samsung.so").exists())

            val okJit = LiteRtNpuLibraryManager.stageIsolatedVendorLibraries(
                nativeLibDir = nativeDir,
                targetDir = targetDir,
                spec = qualcommSpec,
                includeCompilerPlugin = true
            )
            assertTrue(okJit)
            listOf(
                "libLiteRtDispatch_Qualcomm.so",
                "libLiteRtCompilerPlugin_Qualcomm.so",
                "libQnnHtp.so",
                "libQnnSystem.so",
                "libQnnHtpV79Stub.so"
            ).forEach { libName ->
                val link = File(targetDir, libName)
                assertTrue("$libName must be a symbolic link", java.nio.file.Files.isSymbolicLink(link.toPath()))
                assertEquals(
                    File(nativeDir, libName).absolutePath,
                    java.nio.file.Files.readSymbolicLink(link.toPath()).toString()
                )
            }
            assertFalse(File(targetDir, "libLiteRtDispatch_GoogleTensor.so").exists())
            assertFalse(File(targetDir, "libLiteRtDispatch_Samsung.so").exists())
            assertFalse(File(targetDir, "libLiteRtCompilerPlugin_MediaTek.so").exists())
            assertFalse(File(targetDir, "libLiteRtCompilerPlugin_Samsung.so").exists())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `LiteRtNpuLibraryManager gates libQnnHtpPrepare symlink via includePrepareLib`() {
        val tempRoot = Files.createTempDirectory("qnn_prepare_gate_test").toFile()
        try {
            val nativeDir = File(tempRoot, "jniLibs").apply { mkdirs() }
            val targetDir = File(tempRoot, "isolated_qualcomm").apply { mkdirs() }
            listOf(
                "libLiteRtDispatch_Qualcomm.so",
                "libLiteRtCompilerPlugin_Qualcomm.so",
                "libQnnHtp.so",
                "libQnnSystem.so",
                "libQnnHtpV79Stub.so",
                "libQnnHtpPrepare.so"
            ).forEach { File(nativeDir, it).writeBytes(ByteArray(32)) }

            val qualcommSpec = LiteRtNpuLibraryManager.vendorSpecFor(NpuVendor.QUALCOMM_HEXAGON)!!

            // includePrepareLib = true symlinks libQnnHtpPrepare.so from nativeLibDir
            assertTrue(
                LiteRtNpuLibraryManager.stageIsolatedVendorLibraries(
                    nativeLibDir = nativeDir,
                    targetDir = targetDir,
                    spec = qualcommSpec,
                    includeCompilerPlugin = true,
                    includePrepareLib = true
                )
            )
            val prepareLink = File(targetDir, "libQnnHtpPrepare.so")
            assertTrue(java.nio.file.Files.isSymbolicLink(prepareLink.toPath()))
            assertEquals(
                File(nativeDir, "libQnnHtpPrepare.so").absolutePath,
                java.nio.file.Files.readSymbolicLink(prepareLink.toPath()).toString()
            )

            // includePrepareLib = false purges libQnnHtpPrepare.so
            assertTrue(
                LiteRtNpuLibraryManager.stageIsolatedVendorLibraries(
                    nativeLibDir = nativeDir,
                    targetDir = targetDir,
                    spec = qualcommSpec,
                    includeCompilerPlugin = false,
                    includePrepareLib = false
                )
            )
            assertFalse(prepareLink.exists())
            assertFalse(java.nio.file.Files.isSymbolicLink(prepareLink.toPath()))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `NpuHardwareManager classifies QTI Snapdragon and Malibu Tensor G6 variants`() {
        val (qtiVendor, _) = NpuHardwareManager.classifySocAndVendor(socSignature = "SM8750-AC QTI")
        assertEquals(NpuVendor.QUALCOMM_HEXAGON, qtiVendor)

        val (malibuVendor, malibuArch) = NpuHardwareManager.classifySocAndVendor(socSignature = "malibu")
        assertEquals(NpuVendor.GOOGLE_TENSOR, malibuVendor)
        assertTrue(malibuArch.contains("G6"))

        for ((sig, expectedArch) in listOf(
            "Nothing Phone 3a Pro SM7635" to "Hexagon V73 HTP",
            "volcano" to "Hexagon V73 HTP",
            "milos" to "Hexagon V73 HTP",
            "SM8735 tuna" to "Hexagon V73 HTP",
            "SM7750" to "Hexagon V73 HTP",
            "SM7435 garnet" to "Hexagon V73 HTP",
            "SM6450 parrot" to "Hexagon V73 HTP",
            "SM7450 diwali" to "Hexagon V69 HTP",
            "SM7325" to "Hexagon V68 HTP",
            "SA8295" to "Hexagon V68 HTP",
            "SM8845" to "Hexagon V81 HTP"
        )) {
            val (vendor, arch) = NpuHardwareManager.classifySocAndVendor(socSignature = sig)
            assertEquals("Expected Qualcomm for '$sig'", NpuVendor.QUALCOMM_HEXAGON, vendor)
            assertEquals("Unexpected arch for '$sig'", expectedArch, arch)
        }
    }
}
