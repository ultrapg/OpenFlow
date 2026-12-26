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

import com.google.ai.edge.litert.TensorType
import com.voicebubble.openflow.core.speech.AudioMelFrontend
import com.voicebubble.openflow.core.speech.WhisperLiteRtRecognizer
import com.voicebubble.openflow.core.speech.WhisperTokenizer
import com.voicebubble.openflow.settings.DesertAntModel
import com.voicebubble.openflow.settings.DesertAntModelStorage
import com.voicebubble.openflow.settings.FluidSpeechMode
import com.voicebubble.openflow.settings.FluidSpeechProVariant
import com.voicebubble.openflow.settings.LlmModelChoice
import com.voicebubble.openflow.settings.ModelDownloadManager
import com.voicebubble.openflow.settings.ModelFileArtifact
import com.voicebubble.openflow.settings.ModelSettings
import com.voicebubble.openflow.settings.ParakeetV3AotSoc
import com.voicebubble.openflow.settings.ParakeetV3Variant
import com.voicebubble.openflow.settings.SttEngine
import com.voicebubble.openflow.settings.SttEngineCategory
import com.voicebubble.openflow.settings.WHISPER_SUPPORTED_LANGUAGES
import com.voicebubble.openflow.settings.WhisperModelFamily
import com.voicebubble.openflow.settings.WhisperRuntime
import com.voicebubble.openflow.settings.WhisperVariant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.sin

class NewSttModelsTest {

    private val sha256Regex = Regex("^[0-9a-f]{64}$")

    @Test
    fun `SttEngine catalog exposes all 13 engines grouped cleanly with exclusive switching`() {
        assertEquals(13, SttEngine.entries.size)
        assertEquals(
            listOf(SttEngine.VOZ_EAR, SttEngine.PARAKEET_ULTRA, SttEngine.FLUID_SPEECH_PRO),
            SttEngine.entries.filter { it.category == SttEngineCategory.RECOMMENDED }
        )
        assertEquals(
            listOf(SttEngine.STT_API),
            SttEngine.entries.filter { it.category == SttEngineCategory.API }
        )
        assertNull(SttEngine.STT_API.desertAntModel)
        assertTrue(SttEngine.STT_API.hasNativePunctuation)
        assertEquals(
            listOf(
                SttEngine.WHISPER_LARGE_V3_TURBO,
                SttEngine.WHISPER_LARGE_V3,
                SttEngine.WHISPER_MEDIUM,
                SttEngine.WHISPER_SMALL
            ),
            SttEngine.entries.filter { it.category == SttEngineCategory.WHISPER }
        )
        assertEquals(
            listOf(
                SttEngine.PARAKEET_V3,
                SttEngine.PARAKEET_REDUX,
                SttEngine.COHERE_TRANSCRIBE_2_NANO,
                SttEngine.CANARY_1B_V2,
                SttEngine.NEMOTRON_3_5_LIVE
            ),
            SttEngine.entries.filter { it.category == SttEngineCategory.OTHER }
        )

        val base = ModelSettings()
        for (engine in SttEngine.entries) {
            assertEquals(engine, SttEngine.fromId(engine.id))
            val switched = base.withSttEngine(engine)
            assertEquals(engine, switched.activeSttEngine)
            val enabledStt = switched.enabledModels().filter { !it.isPunctuationModel && !it.isLlmModel }
            when (engine) {
                SttEngine.STT_API -> {
                    assertTrue(enabledStt.isEmpty())
                    val withEar = switched.copy(sttApiUseLocalEar = true)
                    assertEquals(listOf(DesertAntModel.EAR), withEar.enabledModels())
                }
                SttEngine.VOZ_EAR ->
                    assertEquals(listOf(DesertAntModel.VOZ, DesertAntModel.EAR), enabledStt)
                SttEngine.CANARY_1B_V2 ->
                    assertEquals(listOf(DesertAntModel.CANARY_1B_V2, DesertAntModel.EAR), enabledStt)
                else ->
                    assertEquals(listOf(engine.desertAntModel), enabledStt)
            }
        }
    }

    @Test
    fun `Parakeet V3 covers 25 AOT SoCs including Exynos 2500 and 2600 and all variants have valid artifacts`() {
        assertEquals(25, ParakeetV3AotSoc.entries.size)
        for (soc in ParakeetV3AotSoc.entries) {
            assertTrue("Invalid size for ${soc.socTag}", soc.modelSizeBytes > 0L)
            assertTrue("Invalid SHA-256 for ${soc.socTag}", sha256Regex.matches(soc.modelSha256))
            assertTrue(soc.fileName.endsWith(".tflite"))
        }
        assertEquals(ParakeetV3AotSoc.QUALCOMM_SM8950, ParakeetV3AotSoc.detect("Qualcomm SM8950", 37))
        assertEquals(ParakeetV3AotSoc.QUALCOMM_SM8975, ParakeetV3AotSoc.detect("Qualcomm SM8975", 37))
        assertEquals(ParakeetV3AotSoc.SAMSUNG_E9955, ParakeetV3AotSoc.detect("Samsung s5e9955", 36))
        assertEquals(ParakeetV3AotSoc.SAMSUNG_E9955, ParakeetV3AotSoc.detect("Exynos 2500", 36))
        assertEquals(ParakeetV3AotSoc.SAMSUNG_E9965, ParakeetV3AotSoc.detect("Samsung s5e9965", 36))
        assertEquals(ParakeetV3AotSoc.SAMSUNG_E9965, ParakeetV3AotSoc.detect("Exynos 2600", 36))
        assertEquals(
            "https://huggingface.co/timmyboy26/parakeet-tdt-0.6b-v3-LiteRT-NPU/resolve/main/${ParakeetV3AotSoc.QUALCOMM_SM8950.fileName}",
            ParakeetV3AotSoc.QUALCOMM_SM8950.downloadUrl
        )
        assertEquals(
            "https://huggingface.co/timmyboy26/parakeet-tdt-0.6b-v3-LiteRT-NPU/resolve/main/${ParakeetV3AotSoc.QUALCOMM_SM8975.fileName}",
            ParakeetV3AotSoc.QUALCOMM_SM8975.downloadUrl
        )
        assertEquals(
            "https://huggingface.co/redenbacher/parakeet-tdt-0.6b-v3-litert-exynos2500/resolve/87d37130eb028c888c32db0be8a957afce3e96a5/${ParakeetV3AotSoc.SAMSUNG_E9955.fileName}",
            ParakeetV3AotSoc.SAMSUNG_E9955.downloadUrl
        )
        assertEquals(
            "https://huggingface.co/redenbacher/parakeet-tdt-0.6b-v3-litert-exynos2600/resolve/b66c9bf33c8de591d8cb84665c21c41aa5ba7665/${ParakeetV3AotSoc.SAMSUNG_E9965.fileName}",
            ParakeetV3AotSoc.SAMSUNG_E9965.downloadUrl
        )
        val exynosArtifacts = ModelDownloadManager.artifactsForParakeetV3(
            ParakeetV3Variant.LITERT_NPU,
            aotSoc = ParakeetV3AotSoc.SAMSUNG_E9955
        )
        assertEquals(2, exynosArtifacts.size)
        assertEquals(ParakeetV3AotSoc.SAMSUNG_E9955.fileName, exynosArtifacts[0].relativePath)

        val onnxArtifacts = ModelDownloadManager.artifactsForParakeetV3(ParakeetV3Variant.ONNX_INT8, aotSoc = null)
        assertEquals(138_778L, onnxArtifacts.first { it.relativePath == "nemo128.onnx" }.sizeBytes)
        for (artifact in onnxArtifacts) {
            val url = requireNotNull(artifact.downloadUrl) { "Missing URL on ${artifact.relativePath}" }
            assertTrue(
                "Parakeet V3 ONNX URL must be pinned: $url",
                !url.contains("/resolve/main/")
            )
        }

        val npuArtifacts = ModelDownloadManager.artifactsForParakeetV3(
            ParakeetV3Variant.LITERT_NPU,
            aotSoc = ParakeetV3AotSoc.QUALCOMM_SM8550
        )
        assertEquals(2, npuArtifacts.size)
        assertEquals(ParakeetV3AotSoc.QUALCOMM_SM8550.fileName, npuArtifacts[0].relativePath)
        assertEquals(
            "bd321b096832a3f270bd3b2a88823957920f1a5c5ada71114a26ea729d0cbe91",
            npuArtifacts[1].sha256
        )

        for (variant in ParakeetV3Variant.entries) {
            val artifacts = ModelDownloadManager.artifactsForParakeetV3(variant, aotSoc = null)
            assertTrue(artifacts.isNotEmpty())
            for (artifact in artifacts) {
                assertTrue(artifact.sizeBytes > 0L)
                assertTrue("Invalid SHA-256 on ${artifact.relativePath}", sha256Regex.matches(artifact.sha256))
            }
        }
    }

    @Test
    fun `Fluid Speech Pro supports INT8, FP32, Clean and Verbatim modes with valid SHA-256 hashes`() {
        assertEquals(listOf(FluidSpeechMode.CLEAN, FluidSpeechMode.VERBATIM), FluidSpeechMode.entries)
        assertEquals(listOf(FluidSpeechProVariant.ONNX_INT8, FluidSpeechProVariant.ONNX_FP32), FluidSpeechProVariant.entries)
        assertEquals(802_288_497L, DesertAntModel.FLUID_SPEECH_PRO.expectedBytes)

        for (variant in FluidSpeechProVariant.entries) {
            val artifacts = ModelDownloadManager.artifactsForFluidSpeechPro(variant)
            assertTrue(artifacts.isNotEmpty())
            assertEquals(138_778L, artifacts.first { it.relativePath == "nemo128.onnx" }.sizeBytes)
            for (artifact in artifacts) {
                assertTrue("Expected positive bytes for ${artifact.relativePath}", artifact.sizeBytes > 0L)
                assertTrue("Invalid SHA-256 for ${artifact.relativePath}", sha256Regex.matches(artifact.sha256))
                val url = requireNotNull(artifact.downloadUrl) { "Missing URL on ${artifact.relativePath}" }
                assertTrue(
                    "Fluid Speech Pro URL must be pinned: $url",
                    !url.contains("/resolve/main/")
                )
            }
        }
    }

    @Test
    fun `Whisper catalog exposes 99 languages, 4 families, legacy migration, and valid variant artifacts`() {
        assertEquals(99, WHISPER_SUPPORTED_LANGUAGES.size)
        assertEquals(4, WhisperModelFamily.entries.size)
        assertEquals(
            listOf(WhisperVariant.ONNX_Q4, WhisperVariant.ONNX_INT8),
            WhisperModelFamily.SMALL.supportedVariants()
        )
        assertEquals(WhisperVariant.ONNX_Q4, WhisperVariant.fromId("onnx_q4f16"))
        assertEquals(WhisperVariant.ONNX_INT8, WhisperVariant.fromId("onnx_fp16"))

        for (family in listOf(WhisperModelFamily.MEDIUM, WhisperModelFamily.LARGE_V3, WhisperModelFamily.LARGE_V3_TURBO)) {
            assertEquals(WhisperVariant.entries.toList(), family.supportedVariants())
        }

        for (family in WhisperModelFamily.entries) {
            for (variant in family.supportedVariants()) {
                val artifacts = ModelDownloadManager.artifactsForWhisper(family, variant)
                assertTrue("Expected artifacts for $family / $variant", artifacts.isNotEmpty())
                for (artifact in artifacts) {
                    assertTrue("Invalid bytes on ${artifact.relativePath}", artifact.sizeBytes > 0L)
                    assertTrue("Invalid SHA-256 on ${artifact.relativePath}", sha256Regex.matches(artifact.sha256))
                }
                if (variant.runtime == WhisperRuntime.LITERT) {
                    assertTrue(artifacts.any { it.relativePath.endsWith(".tflite") })
                } else {
                    assertTrue(artifacts.any { it.relativePath.endsWith(".onnx") })
                }
            }
        }
    }

    @Test
    fun `AudioMelFrontend produces finite log-mel features for Whisper and NeMo frontends`() {
        val samples = FloatArray(16_000) { idx ->
            (0.25 * sin(2.0 * PI * 440.0 * idx / AudioMelFrontend.SAMPLE_RATE)).toFloat()
        }

        val whisper80 = AudioMelFrontend.computeWhisperLogMel(samples, melBins = 80)
        assertEquals(80 * AudioMelFrontend.WHISPER_N_FRAMES, whisper80.size)
        assertTrue(whisper80.all { it.isFinite() })

        val whisper128 = AudioMelFrontend.computeWhisperLogMel(samples, melBins = 128)
        assertEquals(128 * AudioMelFrontend.WHISPER_N_FRAMES, whisper128.size)
        assertTrue(whisper128.all { it.isFinite() })

        val (nemoMel, validFrames) = AudioMelFrontend.computeNemoLogMel(samples, targetFrames = 500)
        assertEquals(AudioMelFrontend.NEMO_MEL_BINS * 500, nemoMel.size)
        assertTrue(validFrames in 1..500)
        assertTrue(nemoMel.all { it.isFinite() })
    }

    @Test
    fun `WhisperTokenizer decodes byte-level BPE pieces and strips special tokens`() {
        val syntheticJson = """
            {
              "model": {
                "vocab": {
                  "Hello": 0,
                  "Ġworld": 1,
                  "!": 2
                }
              },
              "added_tokens": [
                {"id": 50257, "content": "<|endoftext|>"},
                {"id": 50258, "content": "<|startoftranscript|>"},
                {"id": 50259, "content": "<|en|>"},
                {"id": 50360, "content": "<|transcribe|>"},
                {"id": 50364, "content": "<|notimestamps|>"}
              ]
            }
        """.trimIndent()

        val tokenizer = WhisperTokenizer.fromJson(syntheticJson, WhisperModelFamily.LARGE_V3_TURBO)
        assertEquals(50_257, tokenizer.eotId)
        assertEquals(50_258, tokenizer.sotId)
        assertEquals(50_360, tokenizer.transcribeId)
        assertEquals(50_364, tokenizer.noTimestampsId)
        assertNotNull(tokenizer.languageTokenId("en"))
        assertEquals(50_259, tokenizer.languageTokenId("en"))

        val decoded = tokenizer.decode(listOf(50_258, 50_259, 0, 1, 2, 50_257))
        assertEquals("Hello world!", decoded)
    }

    @Test
    fun `openConnectionFollowingRedirects follows relative HTTP 307 and 308 redirects while preserving Range`() {
        val fullPayload = "0123456789ABCDEF"
        val serverSocket = ServerSocket(0, 16, InetAddress.getLoopbackAddress())
        var observedAcceptEncoding: String? = null
        var observedRange: String? = null

        val serverThread = Thread {
            while (!serverSocket.isClosed) {
                val client = try {
                    serverSocket.accept()
                } catch (_: Throwable) {
                    break
                }
                client.use { socket ->
                    val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.US_ASCII))
                    val requestLine = reader.readLine() ?: return@use
                    val path = requestLine.split(' ').getOrNull(1) ?: "/"
                    val headers = HashMap<String, String>()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        val colon = line.indexOf(':')
                        if (colon > 0) {
                            headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
                        }
                    }

                    val responseText = when (path) {
                        "/start" -> "HTTP/1.1 307 Temporary Redirect\r\nLocation: /hop2\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                        "/hop2" -> "HTTP/1.1 308 Permanent Redirect\r\nLocation: /payload\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                        "/payload" -> {
                            observedAcceptEncoding = headers["accept-encoding"]
                            observedRange = headers["range"]
                            if (observedRange == "bytes=4-") {
                                val slice = fullPayload.substring(4)
                                "HTTP/1.1 206 Partial Content\r\n" +
                                    "Content-Range: bytes 4-${fullPayload.length - 1}/${fullPayload.length}\r\n" +
                                    "Content-Length: ${slice.length}\r\n" +
                                    "Connection: close\r\n\r\n$slice"
                            } else {
                                "HTTP/1.1 200 OK\r\n" +
                                    "Content-Length: ${fullPayload.length}\r\n" +
                                    "Connection: close\r\n\r\n$fullPayload"
                            }
                        }
                        else -> "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                    }
                    socket.getOutputStream().apply {
                        write(responseText.toByteArray(Charsets.US_ASCII))
                        flush()
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        try {
            val url = "http://127.0.0.1:${serverSocket.localPort}/start"
            val conn = ModelDownloadManager.openConnectionFollowingRedirects(urlStr = url, resumeOffset = 4L)
            try {
                assertEquals(HttpURLConnection.HTTP_PARTIAL, conn.responseCode)
                val body = conn.inputStream.use { it.readBytes() }
                assertEquals("456789ABCDEF", String(body, Charsets.US_ASCII))
                assertEquals("identity", observedAcceptEncoding)
                assertEquals("bytes=4-", observedRange)
            } finally {
                conn.disconnect()
            }
        } finally {
            runCatching { serverSocket.close() }
            runCatching { serverThread.join(1000) }
        }
    }

    @Test
    fun `writeModelManifestAndStamp preserves verified stamps from other cached variants`() {
        val tempDir = Files.createTempDirectory("openflow_stamp_test").toFile()
        try {
            val fileA = File(tempDir, "variantA.onnx").apply { writeBytes(ByteArray(16) { 1 }) }
            val fileB = File(tempDir, "variantB.onnx").apply { writeBytes(ByteArray(24) { 2 }) }
            val shared = File(tempDir, "vocab.txt").apply { writeBytes(ByteArray(8) { 3 }) }

            val artA = ModelFileArtifact(fileA.name, fileA.length(), "a".repeat(64))
            val artB = ModelFileArtifact(fileB.name, fileB.length(), "b".repeat(64))
            val artShared = ModelFileArtifact(shared.name, shared.length(), "c".repeat(64))

            DesertAntModelStorage.writeModelManifestAndStamp(tempDir, listOf(artA, artShared))
            DesertAntModelStorage.writeModelManifestAndStamp(tempDir, listOf(artB, artShared))

            assertTrue(DesertAntModelStorage.isArtifactAlreadyVerified(tempDir, artA))
            assertTrue(DesertAntModelStorage.isArtifactAlreadyVerified(tempDir, artB))
            assertTrue(DesertAntModelStorage.isArtifactAlreadyVerified(tempDir, artShared))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `WhisperLiteRtRecognizer resolveDecodeInputRoles binds both canonical and swapped argument orders`() {
        val canonical = listOf(
            WhisperLiteRtRecognizer.Companion.DecodeInputSpec("args_0", TensorType.ElementType.FLOAT, listOf(1, 1500, 1280)),
            WhisperLiteRtRecognizer.Companion.DecodeInputSpec("args_1", TensorType.ElementType.INT, listOf(1, 128)),
            WhisperLiteRtRecognizer.Companion.DecodeInputSpec("args_2", TensorType.ElementType.FLOAT, listOf(1, 1, 128, 128))
        )
        val rCanonical = WhisperLiteRtRecognizer.resolveDecodeInputRoles(canonical)
        assertEquals("args_0", rCanonical.encoderKey)
        assertEquals("args_1", rCanonical.tokensKey)
        assertEquals("args_2", rCanonical.maskKey)

        val swapped = listOf(
            WhisperLiteRtRecognizer.Companion.DecodeInputSpec("args_0", TensorType.ElementType.FLOAT, listOf(1, 1, 128, 128)),
            WhisperLiteRtRecognizer.Companion.DecodeInputSpec("args_1", TensorType.ElementType.FLOAT, listOf(1, 1500, 1280)),
            WhisperLiteRtRecognizer.Companion.DecodeInputSpec("args_2", TensorType.ElementType.INT64, listOf(1, 128))
        )
        val rSwapped = WhisperLiteRtRecognizer.resolveDecodeInputRoles(swapped)
        assertEquals("args_1", rSwapped.encoderKey)
        assertEquals("args_2", rSwapped.tokensKey)
        assertEquals("args_0", rSwapped.maskKey)
    }

    @Test
    fun `WhisperTokenizer pickNextToken suppresses invalid tokens, handles begin_suppress_tokens, and ignores NaN`() {
        val syntheticJson = """
            {
              "model": {
                "vocab": {
                  "Hello": 0,
                  "!": 1,
                  "\"": 2,
                  "world": 3
                }
              },
              "added_tokens": [
                {"id": 50257, "content": "<|endoftext|>"},
                {"id": 50258, "content": "<|startoftranscript|>"},
                {"id": 50259, "content": "<|en|>"},
                {"id": 50360, "content": "<|transcribe|>"},
                {"id": 50363, "content": "<|nospeech|>"},
                {"id": 50364, "content": "<|notimestamps|>"}
              ]
            }
        """.trimIndent()
        val tokenizer = WhisperTokenizer.fromJson(syntheticJson, WhisperModelFamily.LARGE_V3_TURBO)
        assertEquals(50_363, tokenizer.noSpeechId)

        val logits = FloatArray(50_365) { -50f }
        logits[1] = 100f // suppressed
        logits[2] = 99f  // suppressed
        logits[50_254] = 98f // suppressed
        logits[3] = Float.NaN // NaN must be ignored
        logits[WhisperTokenizer.SPACE_TOKEN_ID] = 20f
        logits[tokenizer.eotId] = 25f
        logits[0] = 5f

        // Step 0 voiced: both SPACE_TOKEN_ID (220) and eotId are suppressed; suppressed IDs & NaN skipped -> picks 0 ("Hello")
        assertEquals(
            0,
            tokenizer.pickNextToken(
                logits = logits,
                rowOffset = 0,
                rowLen = logits.size,
                isFirstToken = true,
                suppressEotOnFirstToken = true
            )
        )

        // Step > 0: eotId not suppressed and beats SPACE_TOKEN_ID (25 > 20)
        assertEquals(
            tokenizer.eotId,
            tokenizer.pickNextToken(
                logits = logits,
                rowOffset = 0,
                rowLen = logits.size,
                isFirstToken = false,
                suppressEotOnFirstToken = false
            )
        )

        // Step > 0 with lower EOT allows SPACE_TOKEN_ID
        logits[tokenizer.eotId] = 1f
        assertEquals(
            WhisperTokenizer.SPACE_TOKEN_ID,
            tokenizer.pickNextToken(
                logits = logits,
                rowOffset = 0,
                rowLen = logits.size,
                isFirstToken = false,
                suppressEotOnFirstToken = false
            )
        )

        // High <|nospeech|> probability calculation
        val noSpeechLogits = FloatArray(50_365) { -30f }
        noSpeechLogits[tokenizer.noSpeechId] = 10f
        assertTrue(tokenizer.computeNoSpeechProbability(noSpeechLogits, 0, noSpeechLogits.size) > 0.99f)
    }

    @Test
    fun `Model picker size labels format megabytes accurately across all STT and Local AI models`() {
        assertEquals("0 MB", ModelSettings.formatModelSizeMb(-5))
        assertEquals("0 MB", ModelSettings.formatModelSizeMb(0))
        assertEquals("26 MB", ModelSettings.formatModelSizeMb(26))
        assertEquals("765 MB", ModelSettings.formatModelSizeMb(765))
        assertEquals("1,197 MB", ModelSettings.formatModelSizeMb(1197))
        assertEquals("2,546 MB", ModelSettings.formatModelSizeMb(2546))

        val defaultSettings = ModelSettings()
        assertEquals(
            DesertAntModel.VOZ.sizeMb + DesertAntModel.EAR.sizeMb,
            defaultSettings.copy(earEnabled = true).estimatedSttEngineSizeMb(SttEngine.VOZ_EAR)
        )
        assertEquals(
            DesertAntModel.VOZ.sizeMb,
            defaultSettings.copy(earEnabled = false).estimatedSttEngineSizeMb(SttEngine.VOZ_EAR)
        )
        assertEquals(
            FluidSpeechProVariant.ONNX_INT8.estimatedSizeMb,
            defaultSettings.copy(fluidSpeechProVariant = FluidSpeechProVariant.ONNX_INT8)
                .estimatedSttEngineSizeMb(SttEngine.FLUID_SPEECH_PRO)
        )
        assertEquals(
            FluidSpeechProVariant.ONNX_FP32.estimatedSizeMb,
            defaultSettings.copy(fluidSpeechProVariant = FluidSpeechProVariant.ONNX_FP32)
                .estimatedSttEngineSizeMb(SttEngine.FLUID_SPEECH_PRO)
        )
        assertEquals(
            defaultSettings.parakeetUltraVariant.estimatedSizeMb,
            defaultSettings.estimatedSttEngineSizeMb(SttEngine.PARAKEET_ULTRA)
        )
        assertEquals(
            defaultSettings.parakeetV3Variant.estimatedSizeMb,
            defaultSettings.estimatedSttEngineSizeMb(SttEngine.PARAKEET_V3)
        )
        assertEquals(
            defaultSettings.cohereTranscribeVariant.estimatedSizeMb,
            defaultSettings.estimatedSttEngineSizeMb(SttEngine.COHERE_TRANSCRIBE_2_NANO)
        )
        assertEquals(
            DesertAntModel.NEMOTRON_3_5_INT8.sizeMb,
            defaultSettings.estimatedSttEngineSizeMb(SttEngine.NEMOTRON_3_5_LIVE)
        )
        assertEquals(
            DesertAntModel.PARAKEET_REDUX.sizeMb,
            defaultSettings.estimatedSttEngineSizeMb(SttEngine.PARAKEET_REDUX)
        )
        assertEquals(
            DesertAntModel.CANARY_1B_V2.sizeMb,
            defaultSettings.estimatedSttEngineSizeMb(SttEngine.CANARY_1B_V2)
        )
        for (engine in listOf(
            SttEngine.WHISPER_LARGE_V3_TURBO,
            SttEngine.WHISPER_LARGE_V3,
            SttEngine.WHISPER_MEDIUM,
            SttEngine.WHISPER_SMALL
        )) {
            val wf = engine.whisperFamily!!
            assertEquals(
                wf.estimatedSizeMb(defaultSettings.activeWhisperVariant(wf)),
                defaultSettings.estimatedSttEngineSizeMb(engine)
            )
        }
        for (engine in SttEngine.entries) {
            if (engine == SttEngine.STT_API) {
                assertEquals(0, defaultSettings.estimatedSttEngineSizeMb(engine))
                assertEquals(
                    DesertAntModel.EAR.sizeMb,
                    defaultSettings.copy(sttApiUseLocalEar = true).estimatedSttEngineSizeMb(engine)
                )
            } else {
                assertTrue(
                    "${engine.name} estimated size must be positive",
                    defaultSettings.estimatedSttEngineSizeMb(engine) > 0
                )
            }
        }
        assertTrue(LlmModelChoice.entries.isNotEmpty())
        for (choice in LlmModelChoice.entries) {
            assertTrue(
                "${choice.name} MB size must be positive",
                choice.desertAntModel.sizeMb > 0
            )
        }
    }
}
