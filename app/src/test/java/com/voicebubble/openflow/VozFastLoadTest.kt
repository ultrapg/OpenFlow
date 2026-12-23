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
import com.voicebubble.openflow.core.speech.OnDeviceAotCompiler
import com.voicebubble.openflow.core.speech.VozLiteRtDecoderUtils
import com.voicebubble.openflow.settings.DesertAntModel
import com.voicebubble.openflow.settings.DesertAntModelStorage
import com.voicebubble.openflow.settings.ModelDownloadManager
import com.voicebubble.openflow.settings.ModelSettings
import com.voicebubble.openflow.settings.SttEngine
import com.voicebubble.openflow.settings.VozVariant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class VozFastLoadTest {

    private val sha256Regex = Regex("^[0-9a-f]{64}$")

    @Test
    fun `Voz INT8, Voz FP16 LiteRT, and Ear 0_2_1 artifact catalogs match verified byte sizes and checksums`() {
        val int8Artifacts = ModelDownloadManager.artifactsForVoz(VozVariant.ANT_INT8)
        assertEquals(4, int8Artifacts.size)
        assertEquals(398_441_126L, ModelDownloadManager.vozTotalBytes(VozVariant.ANT_INT8))
        assertEquals(398_441_126L, VozVariant.ANT_INT8.expectedBytes)
        assertEquals(380, VozVariant.ANT_INT8.sizeMb)
        assertEquals("v0.7.0", VozVariant.ANT_INT8.revision)
        assertTrue(int8Artifacts.any { it.relativePath == "ant/encoder.antk" && it.sizeBytes == 387_874_848L })
        int8Artifacts.forEach { assertTrue("Invalid SHA-256 for ${it.relativePath}", sha256Regex.matches(it.sha256)) }

        val fp16Artifacts = ModelDownloadManager.artifactsForVoz(VozVariant.LITERT_FP16)
        assertEquals(6, fp16Artifacts.size)
        assertEquals(1_244_258_225L, ModelDownloadManager.vozTotalBytes(VozVariant.LITERT_FP16))
        assertEquals(1_244_258_225L, VozVariant.LITERT_FP16.expectedBytes)
        assertEquals(1187, VozVariant.LITERT_FP16.sizeMb)
        assertEquals("v0.4.0", VozVariant.LITERT_FP16.revision)
        assertTrue(fp16Artifacts.any { it.relativePath == "encoder.tflite" && it.sizeBytes == 1_207_525_456L })
        fp16Artifacts.forEach { assertTrue("Invalid SHA-256 for ${it.relativePath}", sha256Regex.matches(it.sha256)) }

        val (earRev, earArtifacts) = ModelDownloadManager.MODEL_SPECS.getValue(DesertAntModel.EAR)
        assertEquals("v0.2.1", earRev)
        assertEquals(4, earArtifacts.size)
        assertEquals(14_058_288L, earArtifacts.sumOf { it.sizeBytes })
        assertEquals(14_058_288L, DesertAntModel.EAR.expectedBytes)
        assertEquals(13, DesertAntModel.EAR.sizeMb)
        assertTrue(earArtifacts.any { it.relativePath == "ant/ear.antk" && it.sizeBytes == 13_991_264L })
        earArtifacts.forEach { assertTrue("Invalid SHA-256 for ${it.relativePath}", sha256Regex.matches(it.sha256)) }

        assertEquals(VozVariant.ANT_INT8, DesertAntModel.VOZ.let { VozVariant.fromId(null) })
        assertEquals(VozVariant.ANT_INT8, VozVariant.fromId("unknown_variant"))
        assertEquals(VozVariant.LITERT_FP16, VozVariant.fromId("litert_fp16"))
    }

    @Test
    fun `ModelSettings disk footprints and deletion guards reflect selected VozVariant`() {
        val int8 = ModelSettings(earEnabled = true, punctEnabled = false, vozVariant = VozVariant.ANT_INT8)
        assertEquals(393, int8.estimatedSttEngineSizeMb(SttEngine.VOZ_EAR))
        assertEquals(393, int8.activeDiskFootprintMb)
        assertFalse(int8.canDeleteVozVariant(VozVariant.ANT_INT8))
        assertTrue(int8.canDeleteVozVariant(VozVariant.LITERT_FP16))

        val fp16 = ModelSettings(earEnabled = true, punctEnabled = false, vozVariant = VozVariant.LITERT_FP16)
        assertEquals(1200, fp16.estimatedSttEngineSizeMb(SttEngine.VOZ_EAR))
        assertEquals(1200, fp16.activeDiskFootprintMb)
        assertTrue(fp16.canDeleteVozVariant(VozVariant.ANT_INT8))
        assertFalse(fp16.canDeleteVozVariant(VozVariant.LITERT_FP16))

        val remote = fp16.copy(remoteVozEnabled = true, remoteVozBaseUrl = "https://api.example.com/v1")
        assertTrue(remote.canDeleteVozVariant(VozVariant.LITERT_FP16))
        assertTrue(remote.canDeleteVozVariant(VozVariant.ANT_INT8))
    }

    @Test
    fun `OnDeviceAotCompiler preserves Voz FP16 AoT target and inspects LITERT_CPU_CACHE`() {
        assertTrue("stt_voz_litert_fp16" in OnDeviceAotCompiler.SUPPORTED_AOT_TARGET_KEYS)
        assertFalse(VozVariant.ANT_INT8.supportsAot)
        assertTrue(VozVariant.LITERT_FP16.supportsAot)

        val tempRoot = Files.createTempDirectory("voz_aot_cpu_cache_test").toFile()
        try {
            val vozAotDir = File(tempRoot, "stt_voz_litert_fp16").apply { mkdirs() }
            val cpuCacheDir = File(vozAotDir, OnDeviceAotCompiler.LITERT_CPU_SUBDIR).apply { mkdirs() }
            File(cpuCacheDir, "voz_litert_f16_xnn.cache").writeBytes(ByteArray(128))
            val srcFp = "encoder.tflite:1207525456:1700000000000"
            val buildFp = "samsung/test/16/BP2A"
            OnDeviceAotCompiler.writeCompiledMetadata(
                compiledDir = vozAotDir,
                status = AotCompileState.COMPILED.name,
                artifactKind = AotArtifactKind.LITERT_CPU_CACHE,
                sourceFingerprint = srcFp,
                buildFingerprint = buildFp,
                backendLabel = "CPU XNNPACK Cache (4 threads)",
                compileDurationMs = 950L
            )

            OnDeviceAotCompiler.purgeUnsupportedLegacyCachesInDir(tempRoot)
            assertTrue(vozAotDir.isDirectory)

            val info = OnDeviceAotCompiler.inspectCompiledDirectory(
                compiledDir = vozAotDir,
                expectedSourceFingerprint = srcFp,
                buildFingerprint = buildFp
            )
            assertEquals(AotCompileState.COMPILED, info.state)
            assertEquals(AotArtifactKind.LITERT_CPU_CACHE, info.artifactKind)
            assertEquals(128L, info.cacheBytes)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `VozLiteRtDecoderUtils packs audio rows, builds masks, decodes fp16 embeddings, and merges windows`() {
        val samples = FloatArray(500) { (it + 1).toFloat() }
        val audioRows = FloatArray(VozLiteRtDecoderUtils.HOP_LENGTH * VozLiteRtDecoderUtils.N_ROWS)
        VozLiteRtDecoderUtils.packAudioRows(samples, offset = 0, validSamples = samples.size, outAudioRows = audioRows)
        // col 0 covers [-256..-97] -> all zeros
        assertEquals(0f, audioRows[0 * VozLiteRtDecoderUtils.N_ROWS + 0], 0f)
        // col 1 covers [-96..63] -> channel 96 maps to sample 0 (value 1.0f)
        assertEquals(0f, audioRows[95 * VozLiteRtDecoderUtils.N_ROWS + 1], 0f)
        assertEquals(1f, audioRows[96 * VozLiteRtDecoderUtils.N_ROWS + 1], 0f)
        // col 2 covers [64..223] -> channel 0 maps to sample 64 (value 65.0f)
        assertEquals(65f, audioRows[0 * VozLiteRtDecoderUtils.N_ROWS + 2], 0f)

        assertEquals(2, VozLiteRtDecoderUtils.computeValidMelFrames(0))
        assertEquals(11, VozLiteRtDecoderUtils.computeValidMelFrames(1600))
        assertEquals(1500, VozLiteRtDecoderUtils.computeValidMelFrames(240_000))
        assertEquals(1, VozLiteRtDecoderUtils.computeValidEncFrames(1))
        assertEquals(2, VozLiteRtDecoderUtils.computeValidEncFrames(9))
        assertEquals(188, VozLiteRtDecoderUtils.computeValidEncFrames(1500))

        val melMask = FloatArray(VozLiteRtDecoderUtils.VALID_FRAMES)
        VozLiteRtDecoderUtils.buildMelMask(10, melMask)
        assertEquals(1f, melMask[9], 0f)
        assertEquals(0f, melMask[10], 0f)

        val keyBias = FloatArray(VozLiteRtDecoderUtils.ENC_FRAMES)
        val padMask = FloatArray(VozLiteRtDecoderUtils.ENC_FRAMES)
        VozLiteRtDecoderUtils.buildEncoderMasks(5, keyBias, padMask)
        assertEquals(0f, keyBias[4], 0f)
        assertEquals(1f, padMask[4], 0f)
        assertEquals(-10_000f, keyBias[5], 0f)
        assertEquals(0f, padMask[5], 0f)

        // IEEE-754 binary16 checks
        assertEquals(0.0f, VozLiteRtDecoderUtils.fp16ToFloat(0x0000), 0f)
        assertEquals(-0.0f, VozLiteRtDecoderUtils.fp16ToFloat(0x8000), 0f)
        assertEquals(1.0f, VozLiteRtDecoderUtils.fp16ToFloat(0x3C00), 0f)
        assertEquals(-2.5f, VozLiteRtDecoderUtils.fp16ToFloat(0xC100), 0f)
        assertEquals(65504.0f, VozLiteRtDecoderUtils.fp16ToFloat(0x7BFF), 0f)
        // Smallest positive subnormal 2^-24
        assertEquals(5.9604645e-8f, VozLiteRtDecoderUtils.fp16ToFloat(0x0001), 1e-12f)

        // Embedding row decode
        val embBytes = ByteArray((VozLiteRtDecoderUtils.BLANK_IDX + 1) * VozLiteRtDecoderUtils.PRED_HIDDEN * 2)
        val rowOffset = 3 * VozLiteRtDecoderUtils.PRED_HIDDEN * 2
        embBytes[rowOffset] = 0x00
        embBytes[rowOffset + 1] = 0x3C // 1.0f
        embBytes[rowOffset + 2] = 0x00
        embBytes[rowOffset + 3] = 0xC1.toByte() // -2.5f
        val outEmbed = FloatArray(VozLiteRtDecoderUtils.PRED_HIDDEN)
        VozLiteRtDecoderUtils.decodeEmbeddingRow(embBytes, tokenId = 3, outEmbed = outEmbed)
        assertEquals(1.0f, outEmbed[0], 0f)
        assertEquals(-2.5f, outEmbed[1], 0f)

        // Vocab array parser
        val vocab = VozLiteRtDecoderUtils.parseVocabJsonArray("""["<unk>","▁hello","▁world"]""")
        assertEquals(listOf("<unk>", "▁hello", "▁world"), vocab)

        // Multi-window overlap midpoint merge (stride=168, overlap=20 -> seam at global frame 178)
        val merged = VozLiteRtDecoderUtils.mergeWindowTokenFrames(
            windows = listOf(
                listOf(10 to 50, 11 to 170, 12 to 177, 13 to 178),
                listOf(12 to 9, 13 to 10, 14 to 25) // global: 177, 178, 193
            )
        )
        assertEquals(listOf(10 to 50, 11 to 170, 12 to 177, 13 to 178, 14 to 193), merged)
    }

    @Test
    fun `DesertAntModelStorage keeps Voz v0_7_0 and v0_4_0 isolated and removes obsolete Ear v0_2_0`() {
        val tempRoot = Files.createTempDirectory("voz_ear_migration_test").toFile()
        try {
            val earRoot = File(tempRoot, "ear")
            val oldEar = File(earRoot, "v0.2.0").apply { mkdirs() }
            File(oldEar, "ear.tflite").writeBytes(ByteArray(16))
            val newEar = File(earRoot, "v0.2.1").apply { mkdirs() }
            File(newEar, "ant/ear.antk").apply { parentFile?.mkdirs(); writeBytes(ByteArray(16)) }

            val removed = DesertAntModelStorage.cleanupLegacyEarV020InDir(earRoot)
            assertEquals(1, removed)
            assertFalse(oldEar.exists())
            assertTrue(File(newEar, "ant/ear.antk").isFile)

            // Write exact stub check via small custom artifact list matching nested path behavior
            val nestedStub = listOf(
                com.voicebubble.openflow.settings.ModelFileArtifact("ant/encoder.antk", 4L, "0".repeat(64)),
                com.voicebubble.openflow.settings.ModelFileArtifact("meta.json", 2L, "0".repeat(64))
            )
            val stubDir = File(tempRoot, "voz_stub/v0.7.0")
            File(stubDir, "ant/encoder.antk").apply { parentFile?.mkdirs(); writeBytes(ByteArray(4)) }
            File(stubDir, "meta.json").writeBytes(ByteArray(2))
            assertTrue(DesertAntModelStorage.isModelDirectoryComplete(stubDir, nestedStub))
            File(stubDir, "ant/encoder.antk.part").writeBytes(ByteArray(1))
            assertFalse(DesertAntModelStorage.isModelDirectoryComplete(stubDir, nestedStub))
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
