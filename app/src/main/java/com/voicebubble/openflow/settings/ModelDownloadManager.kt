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

package com.voicebubble.openflow.settings

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import com.voicebubble.openflow.MainActivity
import com.voicebubble.openflow.R
import com.voicebubble.openflow.core.speech.SmartPipeline
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipInputStream
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class ModelFileArtifact(
    val relativePath: String,
    val sizeBytes: Long,
    val sha256: String,
    val downloadUrl: String? = null
)

enum class ModelQueueStatus {
    QUEUED,
    DOWNLOADING,
    VERIFYING,
    DONE,
    PAUSED,
    ERROR
}

data class DownloadSessionState(
    val isRunning: Boolean = false,
    val isPaused: Boolean = false,
    val isCompleted: Boolean = false,
    val activeModel: DesertAntModel? = null,
    val currentFileName: String = "",
    val currentModelIndex: Int = 0,
    val totalModelsInQueue: Int = 0,
    val modelDownloadedBytes: Long = 0L,
    val modelTotalBytes: Long = 0L,
    val overallDownloadedBytes: Long = 0L,
    val overallTotalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long? = null,
    val statusNote: String? = null,
    val errorMessage: String? = null,
    val modelStatuses: Map<DesertAntModel, ModelQueueStatus> = emptyMap(),
    val pendingAutoEnableModels: Set<DesertAntModel> = emptySet(),
    val activeVozVariant: VozVariant? = null,
    val pendingVozVariant: VozVariant? = null,
    val activeNemotronChunkSize: NemotronChunkSize? = null,
    val pendingNemotronChunkSize: NemotronChunkSize? = null,
    val activeParakeetVariant: ParakeetUltraVariant? = null,
    val pendingParakeetVariant: ParakeetUltraVariant? = null,
    val activeCohereVariant: CohereTranscribeVariant? = null,
    val pendingCohereVariant: CohereTranscribeVariant? = null,
    val activeParakeetV3Variant: ParakeetV3Variant? = null,
    val pendingParakeetV3Variant: ParakeetV3Variant? = null,
    val activeFluidSpeechVariant: FluidSpeechProVariant? = null,
    val pendingFluidSpeechVariant: FluidSpeechProVariant? = null,
    val activeWhisperVariants: Map<WhisperModelFamily, WhisperVariant> = emptyMap(),
    val pendingWhisperVariants: Map<WhisperModelFamily, WhisperVariant> = emptyMap()
) {
    val modelProgress: Float
        get() = if (modelTotalBytes > 0L) {
            (modelDownloadedBytes.toDouble() / modelTotalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
        } else {
            0f
        }

    val overallProgress: Float
        get() = if (overallTotalBytes > 0L) {
            (overallDownloadedBytes.toDouble() / overallTotalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
        } else {
            0f
        }

    val formattedSpeed: String
        get() = formatSpeed(speedBytesPerSec)

    val formattedEta: String
        get() = formatEta(etaSeconds)

    val formattedModelBytes: String
        get() = "${formatBytesMb(modelDownloadedBytes)} / ${formatBytesMb(modelTotalBytes)}"

    val formattedOverallBytes: String
        get() = "${formatBytesMb(overallDownloadedBytes)} / ${formatBytesMb(overallTotalBytes)}"

    companion object {
        fun formatBytesMb(bytes: Long): String {
            val mb = bytes.toDouble() / (1024.0 * 1024.0)
            return if (mb >= 100.0) {
                String.format(Locale.US, "%.0f MB", mb)
            } else {
                String.format(Locale.US, "%.1f MB", mb)
            }
        }

        fun formatSpeed(bytesPerSec: Long): String {
            if (bytesPerSec <= 0L) return "Connecting..."
            val kb = bytesPerSec.toDouble() / 1024.0
            return if (kb >= 1024.0) {
                String.format(Locale.US, "%.2f MB/s", kb / 1024.0)
            } else {
                String.format(Locale.US, "%.0f KB/s", kb)
            }
        }

        fun formatEta(seconds: Long?): String {
            if (seconds == null || seconds < 0L) return "Calculating time left..."
            if (seconds == 0L) return "Almost done..."
            val hours = seconds / 3600L
            val mins = (seconds % 3600L) / 60L
            val secs = seconds % 60L
            return when {
                hours > 0L -> String.format(Locale.US, "~%dh %02dm left", hours, mins)
                mins > 0L -> String.format(Locale.US, "~%dm %02ds left", mins, secs)
                else -> String.format(Locale.US, "~%ds left", secs)
            }
        }
    }
}

/**
 * Process-wide manager for resumable, slow-network-resilient background model downloads.
 *
 * Features:
 * - HTTP Range (`Range: bytes=<offset>-`) support for seamless resume across pauses, network drops,
 *   and app restarts.
 * - Automatic exponential backoff retry (up to 15 attempts per stall) with generous socket timeouts
 *   (45s connect, 90s read) for slow or unstable connections.
 * - Real-time moving-average download speed (`MB/s` or `KB/s`) and ETA calculation.
 * - Foreground service (`ModelDownloadService`) with partial WakeLock so downloads continue in the
 *   background when the user switches apps or locks the screen.
 */
object ModelDownloadManager {
    private const val TAG = "ModelDownloadManager"
    private const val MAX_STALL_RETRIES = 15
    private const val MAX_INTEGRITY_RETRIES = 3
    private const val CONNECT_TIMEOUT_MS = 45_000
    private const val READ_TIMEOUT_MS = 90_000

    private val NEMOTRON_DECODER_ARTIFACT = ModelFileArtifact(
        relativePath = "decoder.int8.onnx",
        sizeBytes = 14_978_075L,
        sha256 = "19f9c98fc6d0a2c33a65a43b36fdb2e914c26c0aa9764be3aebc502a1e982fb0",
        downloadUrl = "https://huggingface.co/csukuangfj2/sherpa-onnx-nemotron-3.5-asr-streaming-0.6b-560ms-int8-2026-06-11/resolve/main/decoder.int8.onnx"
    )
    private val NEMOTRON_JOINER_ARTIFACT = ModelFileArtifact(
        relativePath = "joiner.int8.onnx",
        sizeBytes = 9_504_438L,
        sha256 = "4101c7c679a0bc30483794b27a059e34e79232aa2068d78d51231a22c8b0d7ce",
        downloadUrl = "https://huggingface.co/csukuangfj2/sherpa-onnx-nemotron-3.5-asr-streaming-0.6b-560ms-int8-2026-06-11/resolve/main/joiner.int8.onnx"
    )
    private val NEMOTRON_TOKENS_ARTIFACT = ModelFileArtifact(
        relativePath = "tokens.txt",
        sizeBytes = 131_440L,
        sha256 = "729cc103155bafa785f9cd45746cd41cabe97eab7182fc04d594129587958f8a",
        downloadUrl = "https://huggingface.co/csukuangfj2/sherpa-onnx-nemotron-3.5-asr-streaming-0.6b-560ms-int8-2026-06-11/resolve/main/tokens.txt"
    )

    fun artifactsForNemotron(chunkSize: NemotronChunkSize): List<ModelFileArtifact> {
        val encoderArtifact = ModelFileArtifact(
            relativePath = chunkSize.encoderFileName,
            sizeBytes = chunkSize.encoderSizeBytes,
            sha256 = chunkSize.encoderSha256,
            downloadUrl = chunkSize.encoderDownloadUrl
        )
        return listOf(
            encoderArtifact,
            NEMOTRON_DECODER_ARTIFACT,
            NEMOTRON_JOINER_ARTIFACT,
            NEMOTRON_TOKENS_ARTIFACT
        )
    }

    fun nemotronTotalBytes(chunkSize: NemotronChunkSize): Long {
        return artifactsForNemotron(chunkSize).sumOf { it.sizeBytes }
    }

    private val PARAKEET_LITERT_MEL_30S = ModelFileArtifact(
        relativePath = "parakeet_ultra_mel_30s.tflite",
        sizeBytes = 2_896_076L,
        sha256 = "7deaca292363096375bcf1a64904dd1891ca9409ddba2e067a88e121803f10cc",
        downloadUrl = "https://huggingface.co/litert-community/parakeet-ultra/resolve/main/parakeet_ultra_mel_30s.tflite"
    )
    private val PARAKEET_LITERT_DECODER_I8 = ModelFileArtifact(
        relativePath = "parakeet_ultra_decoder_i8.tflite",
        sizeBytes = 17_866_768L,
        sha256 = "0b54e2c39831519f81b3cc323c443fcd88f358d61f7c7285005f85371c18d1a0",
        downloadUrl = "https://huggingface.co/litert-community/parakeet-ultra/resolve/main/parakeet_ultra_decoder_i8.tflite"
    )
    private val PARAKEET_LITERT_TOKENIZER = ModelFileArtifact(
        relativePath = "tokenizer.json",
        sizeBytes = 1_159_960L,
        sha256 = "bd321b096832a3f270bd3b2a88823957920f1a5c5ada71114a26ea729d0cbe91",
        downloadUrl = "https://huggingface.co/litert-community/parakeet-ultra/resolve/main/tokenizer.json"
    )
    private val PARAKEET_LITERT_ENCODER_F16 = ModelFileArtifact(
        relativePath = "parakeet_ultra_encoder_30s_f16.tflite",
        sizeBytes = 1_243_832_704L,
        sha256 = "3e7b695c6f8232268add4e2479b1d81382787bb213a8249e2586f8c2b6b87b19",
        downloadUrl = "https://huggingface.co/litert-community/parakeet-ultra/resolve/main/parakeet_ultra_encoder_30s_f16.tflite"
    )
    private val PARAKEET_LITERT_ENCODER_I8 = ModelFileArtifact(
        relativePath = "parakeet_ultra_encoder_30s_i8.tflite",
        sizeBytes = 665_458_528L,
        sha256 = "706675fdf2a128c62072f2db02bb70dec5c4ca1c48298e808f0b58fff2a2e5cd",
        downloadUrl = "https://huggingface.co/litert-community/parakeet-ultra/resolve/main/parakeet_ultra_encoder_30s_i8.tflite"
    )

    private val PARAKEET_ONNX_PREPROCESSOR = ModelFileArtifact(
        relativePath = "nemo128-f32.onnx",
        sizeBytes = 137_716L,
        sha256 = "06ebdcef559adcd18d34aa379820cc1bd6f35a226020e201f15a878e1623880b",
        downloadUrl = "https://huggingface.co/sandovs/parakeet-tdt-0.6b-v3-ultra-onnx-q4/resolve/main/U-q4/nemo128-f32.onnx"
    )
    private val PARAKEET_ONNX_VOCAB = ModelFileArtifact(
        relativePath = "vocab.txt",
        sizeBytes = 93_939L,
        sha256 = "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d",
        downloadUrl = "https://huggingface.co/Masterx/parakeet-tdt-0.6b-ultra-onnx/resolve/main/vocab.txt"
    )
    private val PARAKEET_ONNX_SHARED_DECODER_I8 = ModelFileArtifact(
        relativePath = "onnx_decoder_int8.onnx",
        sizeBytes = 18_203_490L,
        sha256 = "667ffde2242a560923cba6bc7f69ef03d736f8a36ca9588f2e6f9fa818cf2fc1",
        downloadUrl = "https://huggingface.co/Olicorne/parakeet-tdt-0.6b-v3-ultra-onnx/resolve/main/int8/decoder_joint-model.int8.onnx"
    )
    private val PARAKEET_ONNX_W4A8_ENCODER = ModelFileArtifact(
        relativePath = "onnx_w4a8_encoder.onnx",
        sizeBytes = 383_355_483L,
        sha256 = "500fe613585f866a9c96bfcea11219d3694eaf1f619e99e92ade788005fb8f35",
        downloadUrl = "https://huggingface.co/Olicorne/parakeet-tdt-0.6b-v3-ultra-onnx/resolve/main/w4a8/encoder-model.w4a8.onnx"
    )
    private val PARAKEET_ONNX_INT8_ENCODER = ModelFileArtifact(
        relativePath = "onnx_int8_encoder.onnx",
        sizeBytes = 652_183_214L,
        sha256 = "46e78f85f1ae43b43bd359889c966da5c7ca401df60a42eeffc2e7699b357ba6",
        downloadUrl = "https://huggingface.co/Masterx/parakeet-tdt-0.6b-ultra-onnx/resolve/main/encoder-model.int8.onnx"
    )
    private val PARAKEET_ONNX_Q4F16_ENCODER = ModelFileArtifact(
        relativePath = "onnx_q4f16_encoder.onnx",
        sizeBytes = 625_935_790L,
        sha256 = "7e53c1b7babcac3bd52fbc305447ca7516892bac5ce6fbc2e538c7f83b6f5467",
        downloadUrl = "https://huggingface.co/sandovs/parakeet-tdt-0.6b-v3-ultra-onnx-q4/resolve/main/U-q4f16/encoder-model.fp16.onnx"
    )
    private val PARAKEET_ONNX_Q4F16_DECODER = ModelFileArtifact(
        relativePath = "onnx_q4f16_decoder.onnx",
        sizeBytes = 49_400_246L,
        sha256 = "14881c5fbc216e12563716932d1b2b6f4bb6db1c5303a94a6007907c6ad34f74",
        downloadUrl = "https://huggingface.co/sandovs/parakeet-tdt-0.6b-v3-ultra-onnx-q4/resolve/main/U-q4f16/decoder_joint-model.fp16.onnx"
    )
    private val PARAKEET_ONNX_FP16_ENCODER = ModelFileArtifact(
        relativePath = "onnx_fp16_encoder.onnx",
        sizeBytes = 1_239_245_869L,
        sha256 = "f1da16b46daeb9b5430e2fb5743efb42f49998d2e45cfd48fcf4f2965e45dd4d",
        downloadUrl = "https://huggingface.co/Masterx/parakeet-tdt-0.6b-ultra-onnx/resolve/main/encoder-model.fp16.onnx"
    )
    private val PARAKEET_ONNX_FP16_DECODER = ModelFileArtifact(
        relativePath = "onnx_fp16_decoder.onnx",
        sizeBytes = 36_268_312L,
        sha256 = "e2d0d174a2ca425aaf3a4161bd43c9487e4060e74c88dac2771913238876111d",
        downloadUrl = "https://huggingface.co/Masterx/parakeet-tdt-0.6b-ultra-onnx/resolve/main/decoder_joint-model.fp16.onnx"
    )
    private val PARAKEET_ONNX_FP32_ENCODER_GRAPH = ModelFileArtifact(
        relativePath = "encoder-model.onnx",
        sizeBytes = 41_770_866L,
        sha256 = "98a74b21b4cc0017c1e7030319a4a96f4a9506e50f0708f3a516d02a77c96bb1",
        downloadUrl = "https://huggingface.co/Masterx/parakeet-tdt-0.6b-ultra-onnx/resolve/main/encoder-model.onnx"
    )
    private val PARAKEET_ONNX_FP32_ENCODER_DATA = ModelFileArtifact(
        relativePath = "encoder-model.onnx.data",
        sizeBytes = 2_435_420_160L,
        sha256 = "1209bc92c87a2f596767ae080aec04702d94a2a41eaba4cee5a89f69a9c22c12",
        downloadUrl = "https://huggingface.co/Masterx/parakeet-tdt-0.6b-ultra-onnx/resolve/main/encoder-model.onnx.data"
    )
    private val PARAKEET_ONNX_FP32_DECODER = ModelFileArtifact(
        relativePath = "decoder_joint-model.onnx",
        sizeBytes = 72_520_893L,
        sha256 = "87cdaae0a1102f6be1cb2bb45d6a7d4d914b23b764d5fba704a82960f988f958",
        downloadUrl = "https://huggingface.co/Masterx/parakeet-tdt-0.6b-ultra-onnx/resolve/main/decoder_joint-model.onnx"
    )

    fun artifactsForParakeetUltra(
        variant: ParakeetUltraVariant,
        aotSoc: ParakeetUltraAotSoc? = ParakeetUltraAotSoc.detectCurrentDevice()
    ): List<ModelFileArtifact> {
        return when (variant) {
            ParakeetUltraVariant.LITERT_NPU -> {
                val encoder = if (aotSoc != null) {
                    ModelFileArtifact(
                        relativePath = aotSoc.encoderFileName,
                        sizeBytes = aotSoc.encoderSizeBytes,
                        sha256 = aotSoc.encoderSha256,
                        downloadUrl = aotSoc.encoderDownloadUrl
                    )
                } else {
                    PARAKEET_LITERT_ENCODER_F16
                }
                listOf(
                    encoder,
                    PARAKEET_LITERT_MEL_30S,
                    PARAKEET_LITERT_DECODER_I8,
                    PARAKEET_LITERT_TOKENIZER
                )
            }
            ParakeetUltraVariant.LITERT_FP16 -> listOf(
                PARAKEET_LITERT_ENCODER_F16,
                PARAKEET_LITERT_MEL_30S,
                PARAKEET_LITERT_DECODER_I8,
                PARAKEET_LITERT_TOKENIZER
            )
            ParakeetUltraVariant.LITERT_INT8 -> listOf(
                PARAKEET_LITERT_ENCODER_I8,
                PARAKEET_LITERT_MEL_30S,
                PARAKEET_LITERT_DECODER_I8,
                PARAKEET_LITERT_TOKENIZER
            )
            ParakeetUltraVariant.ONNX_W4A8 -> listOf(
                PARAKEET_ONNX_W4A8_ENCODER,
                PARAKEET_ONNX_SHARED_DECODER_I8,
                PARAKEET_ONNX_PREPROCESSOR,
                PARAKEET_ONNX_VOCAB
            )
            ParakeetUltraVariant.ONNX_INT8 -> listOf(
                PARAKEET_ONNX_INT8_ENCODER,
                PARAKEET_ONNX_SHARED_DECODER_I8,
                PARAKEET_ONNX_PREPROCESSOR,
                PARAKEET_ONNX_VOCAB
            )
            ParakeetUltraVariant.ONNX_Q4F16 -> listOf(
                PARAKEET_ONNX_Q4F16_ENCODER,
                PARAKEET_ONNX_Q4F16_DECODER,
                PARAKEET_ONNX_PREPROCESSOR,
                PARAKEET_ONNX_VOCAB
            )
            ParakeetUltraVariant.ONNX_FP16 -> listOf(
                PARAKEET_ONNX_FP16_ENCODER,
                PARAKEET_ONNX_FP16_DECODER,
                PARAKEET_ONNX_PREPROCESSOR,
                PARAKEET_ONNX_VOCAB
            )
            ParakeetUltraVariant.ONNX_FP32 -> listOf(
                PARAKEET_ONNX_FP32_ENCODER_GRAPH,
                PARAKEET_ONNX_FP32_ENCODER_DATA,
                PARAKEET_ONNX_FP32_DECODER,
                PARAKEET_ONNX_PREPROCESSOR,
                PARAKEET_ONNX_VOCAB
            )
        }
    }

    fun parakeetUltraTotalBytes(
        variant: ParakeetUltraVariant,
        aotSoc: ParakeetUltraAotSoc? = ParakeetUltraAotSoc.detectCurrentDevice()
    ): Long {
        return artifactsForParakeetUltra(variant, aotSoc).sumOf { it.sizeBytes }
    }

    private val COHERE_TOKENIZER_ARTIFACT = ModelFileArtifact(
        relativePath = "tokenizer.json",
        sizeBytes = 1_816_684L,
        sha256 = "e1d0e811976d86979b8d4320d26b52c626b45588b1d9bb39846613bdb054fee5",
        downloadUrl = "https://huggingface.co/Masterx/cohere-transcribe-2.0-nano-ONNX/resolve/631c0c4e359270fa367d66941638e028265efdc4/tokenizer.json"
    )
    private val COHERE_INT8_ENCODER_GRAPH = ModelFileArtifact(
        relativePath = "encoder_model_int8.onnx",
        sizeBytes = 1_653_432L,
        sha256 = "b9759b08bc4b4a1d330802d99f7447ba1d993cefa83fbbfc3d901f53c789b965",
        downloadUrl = "https://huggingface.co/Masterx/cohere-transcribe-2.0-nano-ONNX/resolve/631c0c4e359270fa367d66941638e028265efdc4/onnx/encoder_model_int8.onnx"
    )
    private val COHERE_INT8_ENCODER_DATA = ModelFileArtifact(
        relativePath = "encoder_model_int8.onnx_data",
        sizeBytes = 496_539_648L,
        sha256 = "058aae3ee693e8ad2bcf0bd30bc1cb2310c47517ca9377229ce1675641b3657f",
        downloadUrl = "https://huggingface.co/Masterx/cohere-transcribe-2.0-nano-ONNX/resolve/631c0c4e359270fa367d66941638e028265efdc4/onnx/encoder_model_int8.onnx_data"
    )
    private val COHERE_INT8_DECODER_GRAPH = ModelFileArtifact(
        relativePath = "decoder_model_merged_int8.onnx",
        sizeBytes = 564_381L,
        sha256 = "82203c04bc1327ca01727366b31bf9ce1c1db339039382538de178009950d42a",
        downloadUrl = "https://huggingface.co/Masterx/cohere-transcribe-2.0-nano-ONNX/resolve/631c0c4e359270fa367d66941638e028265efdc4/onnx/decoder_model_merged_int8.onnx"
    )
    private val COHERE_INT8_DECODER_DATA = ModelFileArtifact(
        relativePath = "decoder_model_merged_int8.onnx_data",
        sizeBytes = 142_659_584L,
        sha256 = "55036fc206fad17e8b4b9f40072d384c148610f4b4e80a40bc3ebaeb9add1b2e",
        downloadUrl = "https://huggingface.co/Masterx/cohere-transcribe-2.0-nano-ONNX/resolve/631c0c4e359270fa367d66941638e028265efdc4/onnx/decoder_model_merged_int8.onnx_data"
    )
    private val COHERE_W4A8_ENCODER_GRAPH = ModelFileArtifact(
        relativePath = "encoder/model.onnx",
        sizeBytes = 525_638L,
        sha256 = "843be8dcae072d316b6f6bbe3fe2f11ecf5c61db4d467d23479d3a155478d364",
        downloadUrl = "https://huggingface.co/melser/cohere-transcribe-2.0-nano-onnx/resolve/8b08c53298bcb9277bd25bdc16f86126a27a9449/encoder/model.onnx"
    )
    private val COHERE_W4A8_ENCODER_DATA = ModelFileArtifact(
        relativePath = "encoder/model.onnx.data",
        sizeBytes = 369_399_808L,
        sha256 = "8447360f0ff3d0996b83f4864ff0e4a01649c5e06225a7fa4a8b222d72f22870",
        downloadUrl = "https://huggingface.co/melser/cohere-transcribe-2.0-nano-onnx/resolve/8b08c53298bcb9277bd25bdc16f86126a27a9449/encoder/model.onnx.data"
    )
    private val COHERE_W4A8_CACHE_GRAPH = ModelFileArtifact(
        relativePath = "cache_init/model.onnx",
        sizeBytes = 13_286L,
        sha256 = "32736cb129c7929aa5b2e37ae864981eff86832c7e66c1f39ed1c873d48e0f15",
        downloadUrl = "https://huggingface.co/melser/cohere-transcribe-2.0-nano-onnx/resolve/8b08c53298bcb9277bd25bdc16f86126a27a9449/cache_init/model.onnx"
    )
    private val COHERE_W4A8_CACHE_DATA = ModelFileArtifact(
        relativePath = "cache_init/model.onnx.data",
        sizeBytes = 5_734_400L,
        sha256 = "d9b3bc0ec71c2166733d0c6bf0bd11cdbf305ea2d50c0f1c997e2ae6b8d1a438",
        downloadUrl = "https://huggingface.co/melser/cohere-transcribe-2.0-nano-onnx/resolve/8b08c53298bcb9277bd25bdc16f86126a27a9449/cache_init/model.onnx.data"
    )
    private val COHERE_W4A8_DECODER_GRAPH = ModelFileArtifact(
        relativePath = "decoder/model.onnx",
        sizeBytes = 81_613L,
        sha256 = "217598cecc5bd27cfea934d73c6985d8e603d95500629db2e4116bbcd30f8ca4",
        downloadUrl = "https://huggingface.co/melser/cohere-transcribe-2.0-nano-onnx/resolve/8b08c53298bcb9277bd25bdc16f86126a27a9449/decoder/model.onnx"
    )
    private val COHERE_W4A8_DECODER_DATA = ModelFileArtifact(
        relativePath = "decoder/model.onnx.data",
        sizeBytes = 103_862_272L,
        sha256 = "d920308c540eda9bbd5b704ceb0abfc4bc89c8621c86903418baf24c3a786369",
        downloadUrl = "https://huggingface.co/melser/cohere-transcribe-2.0-nano-onnx/resolve/8b08c53298bcb9277bd25bdc16f86126a27a9449/decoder/model.onnx.data"
    )
    private val COHERE_W4A8_FRONTEND = ModelFileArtifact(
        relativePath = "frontend.f32",
        sizeBytes = 133_184L,
        sha256 = "9146ac7cbdcc9daa9d28e4ef7ee9959b44a6990a30e8af2698ead4ab49176f9f",
        downloadUrl = "https://huggingface.co/melser/cohere-transcribe-2.0-nano-onnx/resolve/8b08c53298bcb9277bd25bdc16f86126a27a9449/frontend.f32"
    )
    private val COHERE_FP16_ENCODER_GRAPH = ModelFileArtifact(
        relativePath = "encoder_model_fp16.onnx",
        sizeBytes = 959_736L,
        sha256 = "b2ea3019521d6f700d7ef1365d6962e097a1ae84bd0d6a77a1847efd63167168",
        downloadUrl = "https://huggingface.co/Masterx/cohere-transcribe-2.0-nano-ONNX/resolve/631c0c4e359270fa367d66941638e028265efdc4/onnx/encoder_model_fp16.onnx"
    )
    private val COHERE_FP16_ENCODER_DATA = ModelFileArtifact(
        relativePath = "encoder_model_fp16.onnx_data",
        sizeBytes = 733_889_024L,
        sha256 = "86f4cf1b42cc3f48e15e2222b2970386d4e6a4709f890c75843196951add1d65",
        downloadUrl = "https://huggingface.co/Masterx/cohere-transcribe-2.0-nano-ONNX/resolve/631c0c4e359270fa367d66941638e028265efdc4/onnx/encoder_model_fp16.onnx_data"
    )
    private val COHERE_FP16_DECODER_GRAPH = ModelFileArtifact(
        relativePath = "decoder_model_merged_fp16.onnx",
        sizeBytes = 564_381L,
        sha256 = "b47d5bc68890f237609849a7b6d78c1bbd304bab5d4941b4f012a8aaed7a0505",
        downloadUrl = "https://huggingface.co/Masterx/cohere-transcribe-2.0-nano-ONNX/resolve/631c0c4e359270fa367d66941638e028265efdc4/onnx/decoder_model_merged_fp16.onnx"
    )
    private val COHERE_FP16_DECODER_DATA = ModelFileArtifact(
        relativePath = "decoder_model_merged_fp16.onnx_data",
        sizeBytes = 142_659_584L,
        sha256 = "55036fc206fad17e8b4b9f40072d384c148610f4b4e80a40bc3ebaeb9add1b2e",
        downloadUrl = "https://huggingface.co/Masterx/cohere-transcribe-2.0-nano-ONNX/resolve/631c0c4e359270fa367d66941638e028265efdc4/onnx/decoder_model_merged_fp16.onnx_data"
    )

    fun artifactsForCohereTranscribe(variant: CohereTranscribeVariant): List<ModelFileArtifact> {
        return when (variant) {
            CohereTranscribeVariant.ONNX_INT8 -> listOf(
                COHERE_INT8_ENCODER_GRAPH,
                COHERE_INT8_ENCODER_DATA,
                COHERE_INT8_DECODER_GRAPH,
                COHERE_INT8_DECODER_DATA,
                COHERE_TOKENIZER_ARTIFACT
            )
            CohereTranscribeVariant.ONNX_W4A8 -> listOf(
                COHERE_W4A8_ENCODER_GRAPH,
                COHERE_W4A8_ENCODER_DATA,
                COHERE_W4A8_CACHE_GRAPH,
                COHERE_W4A8_CACHE_DATA,
                COHERE_W4A8_DECODER_GRAPH,
                COHERE_W4A8_DECODER_DATA,
                COHERE_W4A8_FRONTEND,
                COHERE_TOKENIZER_ARTIFACT
            )
            CohereTranscribeVariant.ONNX_FP16 -> listOf(
                COHERE_FP16_ENCODER_GRAPH,
                COHERE_FP16_ENCODER_DATA,
                COHERE_FP16_DECODER_GRAPH,
                COHERE_FP16_DECODER_DATA,
                COHERE_TOKENIZER_ARTIFACT
            )
        }
    }

    fun cohereTranscribeTotalBytes(variant: CohereTranscribeVariant): Long {
        return artifactsForCohereTranscribe(variant).sumOf { it.sizeBytes }
    }

    private val PARAKEET_REDUX_ARTIFACTS: List<ModelFileArtifact> = listOf(
        ModelFileArtifact(
            relativePath = "nemo128.onnx",
            sizeBytes = 139_764L,
            sha256 = "a9fde1486ebfcc08f328d75ad4610c67835fea58c73ba57e3209a6f6cf019e9f",
            downloadUrl = "https://huggingface.co/Olicorne/parakeet-tdt-0.6b-v3-redux-onnx/resolve/main/nemo128.onnx"
        ),
        ModelFileArtifact(
            relativePath = "encoder-model.w2a8.onnx",
            sizeBytes = 189_893_007L,
            sha256 = "7cf42a2785f1d009bdff79d2e9f57165a372923bbfd46c3d65bbd0e332225353",
            downloadUrl = "https://huggingface.co/Olicorne/parakeet-tdt-0.6b-v3-redux-onnx/resolve/main/w2a8/encoder-model.w2a8.onnx"
        ),
        ModelFileArtifact(
            relativePath = "decoder_joint-model.int8.onnx",
            sizeBytes = 18_203_490L,
            sha256 = "c729ceaebd43ef6581890079505d04ab5b40c0b7a87ca1f78ad6054c1eae3144",
            downloadUrl = "https://huggingface.co/Olicorne/parakeet-tdt-0.6b-v3-redux-onnx/resolve/main/int8/decoder_joint-model.int8.onnx"
        ),
        ModelFileArtifact(
            relativePath = "vocab.txt",
            sizeBytes = 93_939L,
            sha256 = "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d",
            downloadUrl = "https://huggingface.co/Olicorne/parakeet-tdt-0.6b-v3-redux-onnx/resolve/main/vocab.txt"
        )
    )

    private val CLEANUP_TAGGER_V3_1_ZIP_ARTIFACT = ModelFileArtifact(
        relativePath = "HexCleanupTagger-3-onnx.zip",
        sizeBytes = 26_975_342L,
        sha256 = "e8e468e3e36b45a0c62f6aab136a49ecb0de451e43690f02bffe5303140c42ce",
        downloadUrl = "https://github.com/anomalyco/hex/releases/download/model-cleanup-tagger-3/HexCleanupTagger-3-onnx.zip"
    )

    val CLEANUP_TAGGER_V3_1_EXTRACTED_ARTIFACTS: List<ModelFileArtifact> = listOf(
        ModelFileArtifact(
            relativePath = "cleanup_tagger_v3.int8.onnx",
            sizeBytes = 32_565_924L,
            sha256 = "432c7dcecd4e28af0f6a54af746636ba760f087ccdd08b239cd8485c68e927b7"
        ),
        ModelFileArtifact(
            relativePath = "tokenizer.json",
            sizeBytes = 3_584_171L,
            sha256 = "688b8465db1b50e35d32988347ece2923244b57f4f00db0dffde1b51940ffcbe"
        ),
        ModelFileArtifact(
            relativePath = "runtime.json",
            sizeBytes = 57_391L,
            sha256 = "257880bae3920c19d96a77b5e81ed3024762b5f26c0d88775b7bc529e80b4d3c"
        )
    )

    private val PARAKEET_V3_TOKENIZER = ModelFileArtifact(
        relativePath = "tokenizer.json",
        sizeBytes = 1_159_960L,
        sha256 = "bd321b096832a3f270bd3b2a88823957920f1a5c5ada71114a26ea729d0cbe91",
        downloadUrl = "https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3/resolve/main/tokenizer.json"
    )

    private val PARAKEET_V3_LITERT_INT8 = ModelFileArtifact(
        relativePath = "parakeet_tdt_0.6b_v3_5s_i8_stateful.tflite",
        sizeBytes = 614_261_072L,
        sha256 = "334745b8bc7fd372b1c213516f0b6338bb827b1a2abb3e77ad35fe6fea5cd16b",
        downloadUrl = "https://huggingface.co/litert-community/parakeet-tdt-0.6b-v3/resolve/main/parakeet_tdt_0.6b_v3_5s_i8_stateful.tflite"
    )

    private val SHARED_NEMO128_ONNX = ModelFileArtifact(
        relativePath = "nemo128.onnx",
        sizeBytes = 138_778L,
        sha256 = "52a876971ab68a567d3654ae5790234601146ca2808381204e00fdc5b99a3c07",
        downloadUrl = "https://huggingface.co/istupakov/parakeet-tdt-0.6b-v3-onnx/resolve/2b137ccbd5ba5421c1e1391a227af0ab94a9beb5/nemo128.onnx"
    )

    private const val CANARY_1B_V2_ONNX_COMMIT = "dde2d9c2f15edb274b8751790c1437e361594838"

    private val CANARY_1B_V2_ARTIFACTS: List<ModelFileArtifact> = listOf(
        SHARED_NEMO128_ONNX,
        ModelFileArtifact(
            relativePath = "encoder-model.int8.onnx",
            sizeBytes = 859_612_949L,
            sha256 = "4d3fe1b34237036de8d59f22376a2f769b17db968eb5852b189987fe9e02f436",
            downloadUrl = "https://huggingface.co/istupakov/canary-1b-v2-onnx/resolve/$CANARY_1B_V2_ONNX_COMMIT/encoder-model.int8.onnx"
        ),
        ModelFileArtifact(
            relativePath = "decoder-model.int8.onnx",
            sizeBytes = 190_306_760L,
            sha256 = "feb2cf414fd7f791cc54d5921adea8121aa1cf07f1114de604b0ce186891d427",
            downloadUrl = "https://huggingface.co/istupakov/canary-1b-v2-onnx/resolve/$CANARY_1B_V2_ONNX_COMMIT/decoder-model.int8.onnx"
        ),
        ModelFileArtifact(
            relativePath = "vocab.txt",
            sizeBytes = 208_022L,
            sha256 = "2c9efe6104fd29522ea27ce0e3aef5d37c690af4e5a4232e643e23ca403ffea3",
            downloadUrl = "https://huggingface.co/istupakov/canary-1b-v2-onnx/resolve/$CANARY_1B_V2_ONNX_COMMIT/vocab.txt"
        )
    )

    private val PARAKEET_V3_ONNX_ARTIFACTS: List<ModelFileArtifact> = listOf(
        SHARED_NEMO128_ONNX,
        ModelFileArtifact(
            relativePath = "encoder-model.int8.onnx",
            sizeBytes = 636_386_400L,
            sha256 = "e8d4ad9e39f32d3fa75d7b688bd125fb9e4e471f84ef633254d8407982c80642",
            downloadUrl = "https://huggingface.co/istupakov/parakeet-tdt-0.6b-v3-onnx/resolve/2b137ccbd5ba5421c1e1391a227af0ab94a9beb5/encoder-model.int8.onnx"
        ),
        ModelFileArtifact(
            relativePath = "decoder_joint-model.int8.onnx",
            sizeBytes = 23_543_873L,
            sha256 = "d72f8bc415771d70a03ce0bc5cb4d585ea1affb38d6c8177b44552915e5863b6",
            downloadUrl = "https://huggingface.co/istupakov/parakeet-tdt-0.6b-v3-onnx/resolve/2b137ccbd5ba5421c1e1391a227af0ab94a9beb5/decoder_joint-model.int8.onnx"
        ),
        ModelFileArtifact(
            relativePath = "vocab.txt",
            sizeBytes = 93_939L,
            sha256 = "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d",
            downloadUrl = "https://huggingface.co/istupakov/parakeet-tdt-0.6b-v3-onnx/resolve/2b137ccbd5ba5421c1e1391a227af0ab94a9beb5/vocab.txt"
        )
    )

    fun artifactsForParakeetV3(
        variant: ParakeetV3Variant,
        aotSoc: ParakeetV3AotSoc? = ParakeetV3AotSoc.detectCurrentDevice()
    ): List<ModelFileArtifact> {
        return when (variant) {
            ParakeetV3Variant.LITERT_NPU -> {
                val modelArtifact = if (aotSoc != null) {
                    ModelFileArtifact(
                        relativePath = aotSoc.fileName,
                        sizeBytes = aotSoc.modelSizeBytes,
                        sha256 = aotSoc.modelSha256,
                        downloadUrl = aotSoc.downloadUrl
                    )
                } else {
                    PARAKEET_V3_LITERT_INT8
                }
                listOf(modelArtifact, PARAKEET_V3_TOKENIZER)
            }
            ParakeetV3Variant.LITERT_INT8 -> listOf(PARAKEET_V3_LITERT_INT8, PARAKEET_V3_TOKENIZER)
            ParakeetV3Variant.ONNX_INT8 -> PARAKEET_V3_ONNX_ARTIFACTS
        }
    }

    private val FLUID_VOCAB = ModelFileArtifact(
        relativePath = "vocab.txt",
        sizeBytes = 93_939L,
        sha256 = "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d",
        downloadUrl = "https://huggingface.co/FluidVoice-Labs/fluid-speech-pro-onnx/resolve/fa588e9f87f1b9ad0ca2e2d8f7eaf84dc3803581/vocab.txt"
    )

    private val FLUID_INT8_ARTIFACTS: List<ModelFileArtifact> = listOf(
        SHARED_NEMO128_ONNX,
        FLUID_VOCAB,
        ModelFileArtifact(
            relativePath = "encoder-model.int8.onnx",
            sizeBytes = 955_592L,
            sha256 = "07ad77459bd3bb165c2c53e978ed1dfd64c6e129b18af2ec5ee38343be1d4451",
            downloadUrl = "https://huggingface.co/FluidVoice-Labs/fluid-speech-pro-onnx/resolve/fa588e9f87f1b9ad0ca2e2d8f7eaf84dc3803581/encoder-model.int8.onnx"
        ),
        ModelFileArtifact(
            relativePath = "encoder-model.int8.onnx.data",
            sizeBytes = 745_971_712L,
            sha256 = "d2f8bfbb1fa399f207cde85aa3fabee0d67f6730cb31cbf31832c10de69f9c3c",
            downloadUrl = "https://huggingface.co/FluidVoice-Labs/fluid-speech-pro-onnx/resolve/fa588e9f87f1b9ad0ca2e2d8f7eaf84dc3803581/encoder-model.int8.onnx.data"
        ),
        ModelFileArtifact(
            relativePath = "encoder-model.clean.int8.onnx",
            sizeBytes = 1_293_960L,
            sha256 = "cc9ffaba4d01f3ba4ca276aa7d8b38719266522b426ee093d7f60513823f5b2b",
            downloadUrl = "https://huggingface.co/FluidVoice-Labs/fluid-speech-pro-onnx/resolve/fa588e9f87f1b9ad0ca2e2d8f7eaf84dc3803581/encoder-model.clean.int8.onnx"
        ),
        ModelFileArtifact(
            relativePath = "decoder_joint-model.int8.onnx",
            sizeBytes = 8_586L,
            sha256 = "59e3ff4b22b6629bc5a23e627daff7697ec232d2d4e6de50597c907f4038bd29",
            downloadUrl = "https://huggingface.co/FluidVoice-Labs/fluid-speech-pro-onnx/resolve/fa588e9f87f1b9ad0ca2e2d8f7eaf84dc3803581/decoder_joint-model.int8.onnx"
        ),
        ModelFileArtifact(
            relativePath = "decoder_joint-model.int8.onnx.data",
            sizeBytes = 53_817_344L,
            sha256 = "3c7a1e90be06acc16d858b989700cdb51f761c6129a45b0bdc0378f2b40a28a4",
            downloadUrl = "https://huggingface.co/FluidVoice-Labs/fluid-speech-pro-onnx/resolve/fa588e9f87f1b9ad0ca2e2d8f7eaf84dc3803581/decoder_joint-model.int8.onnx.data"
        ),
        ModelFileArtifact(
            relativePath = "decoder_joint-model.clean.int8.onnx",
            sizeBytes = 8_586L,
            sha256 = "b0e94868ec55c978595cab75cf3be01833bed153ab4cb9dadecbdfd1625a2a3a",
            downloadUrl = "https://huggingface.co/FluidVoice-Labs/fluid-speech-pro-onnx/resolve/fa588e9f87f1b9ad0ca2e2d8f7eaf84dc3803581/decoder_joint-model.clean.int8.onnx"
        )
    )

    private val FLUID_FP32_ARTIFACTS: List<ModelFileArtifact> = listOf(
        SHARED_NEMO128_ONNX,
        FLUID_VOCAB,
        ModelFileArtifact(
            relativePath = "encoder-model.onnx",
            sizeBytes = 895_723L,
            sha256 = "60631ef8cb1df07efe6e1998b56ac0fb2fda870585fefcf4948ace6bbf361b89",
            downloadUrl = "https://huggingface.co/FluidVoice-Labs/fluid-speech-pro-onnx/resolve/fa588e9f87f1b9ad0ca2e2d8f7eaf84dc3803581/encoder-model.onnx"
        ),
        ModelFileArtifact(
            relativePath = "encoder-model.onnx.data",
            sizeBytes = 2_594_971_648L,
            sha256 = "c350bf36065c3b076429d1dd458c86952d5aed49d8cfba6da803944bc60cf58e",
            downloadUrl = "https://huggingface.co/FluidVoice-Labs/fluid-speech-pro-onnx/resolve/fa588e9f87f1b9ad0ca2e2d8f7eaf84dc3803581/encoder-model.onnx.data"
        ),
        ModelFileArtifact(
            relativePath = "encoder-model.clean.onnx",
            sizeBytes = 1_107_603L,
            sha256 = "7821d37e0c350727cad28dd76ae37de7366560ed443ec5cea4414a3665350e80",
            downloadUrl = "https://huggingface.co/FluidVoice-Labs/fluid-speech-pro-onnx/resolve/fa588e9f87f1b9ad0ca2e2d8f7eaf84dc3803581/encoder-model.clean.onnx"
        ),
        ModelFileArtifact(
            relativePath = "decoder_joint-model.onnx",
            sizeBytes = 7_806L,
            sha256 = "8ff04dafa841e65a1ba96fc8e34e782afb5ee317ac5152c9ea4105abae2c0061",
            downloadUrl = "https://huggingface.co/FluidVoice-Labs/fluid-speech-pro-onnx/resolve/fa588e9f87f1b9ad0ca2e2d8f7eaf84dc3803581/decoder_joint-model.onnx"
        ),
        ModelFileArtifact(
            relativePath = "decoder_joint-model.onnx.data",
            sizeBytes = 72_548_352L,
            sha256 = "2e264a39591e1e60ac493bc060659567ebe487f9f24b5fa1955edf86836f41fd",
            downloadUrl = "https://huggingface.co/FluidVoice-Labs/fluid-speech-pro-onnx/resolve/fa588e9f87f1b9ad0ca2e2d8f7eaf84dc3803581/decoder_joint-model.onnx.data"
        ),
        ModelFileArtifact(
            relativePath = "decoder_joint-model.clean.onnx",
            sizeBytes = 7_806L,
            sha256 = "0ab3ab3047259cb3f65546a86896710e89b57fc48d47715e2834be1b18b8ff64",
            downloadUrl = "https://huggingface.co/FluidVoice-Labs/fluid-speech-pro-onnx/resolve/fa588e9f87f1b9ad0ca2e2d8f7eaf84dc3803581/decoder_joint-model.clean.onnx"
        )
    )

    fun artifactsForFluidSpeechPro(variant: FluidSpeechProVariant): List<ModelFileArtifact> {
        return when (variant) {
            FluidSpeechProVariant.ONNX_INT8 -> FLUID_INT8_ARTIFACTS
            FluidSpeechProVariant.ONNX_FP32 -> FLUID_FP32_ARTIFACTS
        }
    }

    private val WHISPER_TOKENIZERS: Map<WhisperModelFamily, ModelFileArtifact> = mapOf(
        WhisperModelFamily.LARGE_V3_TURBO to ModelFileArtifact(
            relativePath = "tokenizer.json",
            sizeBytes = 2_480_645L,
            sha256 = "b3c8202bbf06d8ee4232c5984baa563784ac4737e2e7fdc42fa180200d3cfcdb",
            downloadUrl = "https://huggingface.co/onnx-community/whisper-large-v3-turbo-ONNX/resolve/main/tokenizer.json"
        ),
        WhisperModelFamily.LARGE_V3 to ModelFileArtifact(
            relativePath = "tokenizer.json",
            sizeBytes = 3_930_645L,
            sha256 = "5c1bf30c9e716e1477bedef846b01be0013daecb89e9e3ef7ab89b23c178df1b",
            downloadUrl = "https://huggingface.co/onnx-community/whisper-large-v3-ONNX/resolve/main/tokenizer.json"
        ),
        WhisperModelFamily.MEDIUM to ModelFileArtifact(
            relativePath = "tokenizer.json",
            sizeBytes = 3_930_494L,
            sha256 = "7b469ff15eb7816315aa45eec391f5943d639b9d73d110f5c003df5192fd54e3",
            downloadUrl = "https://huggingface.co/onnx-community/whisper-medium-ONNX/resolve/main/tokenizer.json"
        ),
        WhisperModelFamily.SMALL to ModelFileArtifact(
            relativePath = "tokenizer.json",
            sizeBytes = 2_480_494L,
            sha256 = "413ea533dd3beecd21c9e25a4fcbe0027c8393bf53c182fd6bc52628de1b9300",
            downloadUrl = "https://huggingface.co/onnx-community/whisper-small-ONNX/resolve/main/tokenizer.json"
        )
    )

    fun artifactsForWhisper(family: WhisperModelFamily, variant: WhisperVariant): List<ModelFileArtifact> {
        val effectiveVariant = if (!family.supportsLiteRt && variant.runtime == WhisperRuntime.LITERT) {
            WhisperVariant.ONNX_Q4
        } else {
            variant
        }
        val tokenizer = WHISPER_TOKENIZERS.getValue(family)
        val onnxBase = "https://huggingface.co/${family.onnxRepo}/resolve/main/onnx"
        return when (family) {
            WhisperModelFamily.LARGE_V3_TURBO -> when (effectiveVariant) {
                WhisperVariant.ONNX_Q4 -> listOf(
                    ModelFileArtifact("encoder_model_q4.onnx", 424_942_775L, "526ca3b88d7b1ebc4c8c70e144b7d5df7b7b62353ebead85f00da5cd73937de4", "$onnxBase/encoder_model_q4.onnx"),
                    ModelFileArtifact("decoder_model_merged_q4.onnx", 334_063_130L, "645d955b22096be52559d85beadaaf44f52abb6265715ea500c68e074ee8fed1", "$onnxBase/decoder_model_merged_q4.onnx"),
                    tokenizer
                )
                WhisperVariant.ONNX_INT8 -> listOf(
                    ModelFileArtifact("encoder_model_int8.onnx", 644_822_094L, "e44c0d5cfcc6ad283011602a738fa28dfa1ad7f7540c9503205479072a9cc1ef", "$onnxBase/encoder_model_int8.onnx"),
                    ModelFileArtifact("decoder_model_merged_int8.onnx", 438_133_085L, "fc6cd2499a13239dc650d0e633e6f49f775c254614a1ddaaec551581493445a5", "$onnxBase/decoder_model_merged_int8.onnx"),
                    tokenizer
                )
                WhisperVariant.LITERT_I4 -> listOf(
                    ModelFileArtifact("whisper_large_v3_turbo_30s_i4.tflite", 755_273_648L, "da3c91fcd149174cbb5abd3a5583ea95982c5e401c2d68cabac89117f5ce1a4c", "https://huggingface.co/${family.liteRtRepo}/resolve/main/whisper_large_v3_turbo_30s_i4.tflite"),
                    tokenizer
                )
                WhisperVariant.LITERT_I8 -> listOf(
                    ModelFileArtifact("whisper_large_v3_turbo_30s_i8.tflite", 1_088_340_944L, "c40690d926fe9841ef6e0296eb0c4168c2910171c1d67b4bcf00a4b7cd7989ca", "https://huggingface.co/${family.liteRtRepo}/resolve/main/whisper_large_v3_turbo_30s_i8.tflite"),
                    tokenizer
                )
            }
            WhisperModelFamily.LARGE_V3 -> when (effectiveVariant) {
                WhisperVariant.ONNX_Q4 -> listOf(
                    ModelFileArtifact("encoder_model_q4.onnx", 424_915_933L, "0042c87ca689b2503689d2ec2d6c0a0d9bb8ead5cbe5180ff70fbbf0b21f4902", "$onnxBase/encoder_model_q4.onnx"),
                    ModelFileArtifact("decoder_model_merged_q4.onnx", 797_258_751L, "d02d5453f8dd09f7c5d34cb0c7432131c4e151f4797387282a59ad82db388655", "$onnxBase/decoder_model_merged_q4.onnx"),
                    tokenizer
                )
                WhisperVariant.ONNX_INT8 -> listOf(
                    ModelFileArtifact("encoder_model_int8.onnx", 644_795_252L, "541dac929a5fdb737be947a61557e7c4bfd7ee3802e6fa9fb533f3480e98dd1b", "$onnxBase/encoder_model_int8.onnx"),
                    ModelFileArtifact("decoder_model_merged_int8.onnx", 1_177_130_831L, "f0d0fd460448a18ef7835d2ba53fe40aeca244d18715e46fae68f149fb22e2d6", "$onnxBase/decoder_model_merged_int8.onnx"),
                    tokenizer
                )
                WhisperVariant.LITERT_I4 -> listOf(
                    ModelFileArtifact("whisper_large_v3_30s_i4.tflite", 1_148_131_280L, "313a25d22488bb153fe42a1d340b1135b38da25ad256475a3b137585eaa31ae4", "https://huggingface.co/${family.liteRtRepo}/resolve/main/whisper_large_v3_30s_i4.tflite"),
                    tokenizer
                )
                WhisperVariant.LITERT_I8 -> listOf(
                    ModelFileArtifact("whisper_large_v3_30s_i8.tflite", 1_631_684_712L, "3cb4a309b84c0599f541106e971c8e4db942bb383c19ffcb0eeafcec28058a30", "https://huggingface.co/${family.liteRtRepo}/resolve/main/whisper_large_v3_30s_i8.tflite"),
                    tokenizer
                )
            }
            WhisperModelFamily.MEDIUM -> when (effectiveVariant) {
                WhisperVariant.ONNX_Q4 -> listOf(
                    ModelFileArtifact("encoder_model_q4.onnx", 209_954_580L, "9ffbab80aa76f3b1a209c6d9490d4a2f8b1e80bca3d6db02cfa3dc8f946806cc", "$onnxBase/encoder_model_q4.onnx"),
                    ModelFileArtifact("decoder_model_merged_q4.onnx", 469_353_892L, "ddd9200a8e1045a8432467e685632075fda1fca9cede9014e9556169b615bde5", "$onnxBase/decoder_model_merged_q4.onnx"),
                    tokenizer
                )
                WhisperVariant.ONNX_INT8 -> listOf(
                    ModelFileArtifact("encoder_model_int8.onnx", 313_154_498L, "0c10bca0566878dabe121ba7e4ea7a6dad4b839867d2c980aceb2ec1835ed7ee", "$onnxBase/encoder_model_int8.onnx"),
                    ModelFileArtifact("decoder_model_merged_int8.onnx", 672_556_229L, "a524f9f1759143e1a8ec3ca3559594ced7282e2061e23ef2fd602bf1813bbde1", "$onnxBase/decoder_model_merged_int8.onnx"),
                    tokenizer
                )
                WhisperVariant.LITERT_I4 -> listOf(
                    ModelFileArtifact("whisper_medium_30s_i4.tflite", 664_348_672L, "4d5a521109aa64383bcb99d1f1951316bce024a916f89683c95579db4f5ffa63", "https://huggingface.co/${family.liteRtRepo}/resolve/main/whisper_medium_30s_i4.tflite"),
                    tokenizer
                )
                WhisperVariant.LITERT_I8 -> listOf(
                    ModelFileArtifact("whisper_medium_30s_i8.tflite", 831_634_296L, "c8354d510405478d8fa5831c0850b3731c3bb88acb608e5b43e4d9fcb32c412a", "https://huggingface.co/${family.liteRtRepo}/resolve/main/whisper_medium_30s_i8.tflite"),
                    tokenizer
                )
            }
            WhisperModelFamily.SMALL -> when (effectiveVariant) {
                WhisperVariant.ONNX_Q4 -> listOf(
                    ModelFileArtifact("encoder_model_q4.onnx", 66_125_142L, "6a1f1c05358018557abdcf84556c5321e14b980541bfe7f3f24a420f73f18ae8", "$onnxBase/encoder_model_q4.onnx"),
                    ModelFileArtifact("decoder_model_merged_q4.onnx", 233_041_628L, "6dfb99cfcace60cdfbe0dd280ca703682d5f2d0aca107cf95ba8e9212cd044f4", "$onnxBase/decoder_model_merged_q4.onnx"),
                    tokenizer
                )
                WhisperVariant.ONNX_INT8 -> listOf(
                    ModelFileArtifact("encoder_model_int8.onnx", 92_179_049L, "2519c5c8d1e69b0087f8f90a0b9c42909d89548213f7d75e2ba4e51d60d617e1", "$onnxBase/encoder_model_int8.onnx"),
                    ModelFileArtifact("decoder_model_merged_int8.onnx", 314_546_026L, "d75e87e17355660d90ca32984900f205590558a82ff488338a1d11126bbb9fd9", "$onnxBase/decoder_model_merged_int8.onnx"),
                    tokenizer
                )
                WhisperVariant.LITERT_I4, WhisperVariant.LITERT_I8 -> error("Unreachable after effectiveVariant clamp")
            }
        }
    }

    val GEMMA_4_E2B_STANDARD_ARTIFACT = ModelFileArtifact(
        relativePath = "gemma-4-E2B-it.litertlm",
        sizeBytes = 2_588_147_712L,
        sha256 = "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c",
        downloadUrl = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/2d74ac41a33d7da82f39f7d5720a04c68514a103/gemma-4-E2B-it.litertlm"
    )

    private val VOZ_INT8_ARTIFACTS: List<ModelFileArtifact> = listOf(
        ModelFileArtifact(
            relativePath = "ant/encoder.antk",
            sizeBytes = 387_874_848L,
            sha256 = "7def8b0981dbbfa4ba1c6390d014184f4de27c03a4c0b722920fd0539c8be58f"
        ),
        ModelFileArtifact(
            relativePath = "embedding.f16",
            sizeBytes = 10_487_040L,
            sha256 = "07163e5f6f8a68f9ffeed7a8ff770c68098c2db216232321912188bd614b9a72"
        ),
        ModelFileArtifact(
            relativePath = "vocab.json",
            sizeBytes = 78_654L,
            sha256 = "3eb2f73e8853dce5156c2ed97c0b1bb84eb4ebd201eb1761d15977fc1ea31490"
        ),
        ModelFileArtifact(
            relativePath = "meta.json",
            sizeBytes = 584L,
            sha256 = "2b5fa951d70cbbab49fccf31836521be8305d0d9557b9bedf45cc8dcdc61b53b"
        )
    )

    private val VOZ_LITERT_FP16_ARTIFACTS: List<ModelFileArtifact> = listOf(
        ModelFileArtifact(
            relativePath = "encoder.tflite",
            sizeBytes = 1_207_525_456L,
            sha256 = "1152abb5fce2cf50b57b1cd80a1bf70320c32b20656f835bfe08c7faa5c3f885"
        ),
        ModelFileArtifact(
            relativePath = "mel.tflite",
            sizeBytes = 1_663_424L,
            sha256 = "505d80fc1be255c115c715a6cffdb55e51ff22465bca820e5feb59f0cccabe09"
        ),
        ModelFileArtifact(
            relativePath = "decoder.tflite",
            sizeBytes = 24_503_072L,
            sha256 = "429ff2b574455733b388f1667d05d6764ac6086417b94d4cc24edabd25d52591"
        ),
        ModelFileArtifact(
            relativePath = "meta.litert.json",
            sizeBytes = 579L,
            sha256 = "a8ad38f4144d12445dce0e32a723859816596c1c667906c062df97c94a81e741"
        ),
        ModelFileArtifact(
            relativePath = "vocab.json",
            sizeBytes = 78_654L,
            sha256 = "3eb2f73e8853dce5156c2ed97c0b1bb84eb4ebd201eb1761d15977fc1ea31490"
        ),
        ModelFileArtifact(
            relativePath = "embedding.f16",
            sizeBytes = 10_487_040L,
            sha256 = "07163e5f6f8a68f9ffeed7a8ff770c68098c2db216232321912188bd614b9a72"
        )
    )

    fun artifactsForVoz(variant: VozVariant): List<ModelFileArtifact> = when (variant) {
        VozVariant.ANT_INT8 -> VOZ_INT8_ARTIFACTS
        VozVariant.LITERT_FP16 -> VOZ_LITERT_FP16_ARTIFACTS
    }

    fun vozTotalBytes(variant: VozVariant): Long =
        artifactsForVoz(variant).sumOf { it.sizeBytes }

    val MODEL_SPECS: Map<DesertAntModel, Pair<String, List<ModelFileArtifact>>> = mapOf(
        DesertAntModel.EAR to (
            "v0.2.1" to listOf(
                ModelFileArtifact(
                    relativePath = "ant/ear.antk",
                    sizeBytes = 13_991_264L,
                    sha256 = "ae8bf7fd096c98735ab168a3a2b33ae434ba14a28da1a263f95b24e5b0786454"
                ),
                ModelFileArtifact(
                    relativePath = "languages.json",
                    sizeBytes = 628L,
                    sha256 = "0a08f30dec26ad25730a1fa9375a5d693f5a159032d0cd7818007b7dbc3eae18"
                ),
                ModelFileArtifact(
                    relativePath = "ear_meta.json",
                    sizeBytes = 2_068L,
                    sha256 = "765ce37471abf2e2d4654f2230b917e5628ccbedc3fbdefc8a77fd108cdba82e"
                ),
                ModelFileArtifact(
                    relativePath = "mel_filters.f32",
                    sizeBytes = 64_328L,
                    sha256 = "a3099fcba1a7f30f229b230011146ea0140db8de4f467b44aaa5de70bcc0f325"
                )
            )
            ),
        DesertAntModel.VOZ to (
            "v0.7.0" to VOZ_INT8_ARTIFACTS
            ),
        DesertAntModel.PUNCT to (
            "v1.0.0" to listOf(
                ModelFileArtifact(
                    relativePath = "model_int8.onnx",
                    sizeBytes = 278_658_098L,
                    sha256 = "c73af2ff16e71cd198db85043eb687575bcefe6ee8281cb0db6b0969c6a258ec",
                    downloadUrl = "https://huggingface.co/onnx-community/punctuate-all-ONNX/resolve/main/onnx/model_int8.onnx"
                ),
                ModelFileArtifact(
                    relativePath = "tokenizer.json",
                    sizeBytes = 17_082_832L,
                    sha256 = "8373f9cd3d27591e1924426bcc1c8799bc5a9affc4fc857982c5d66668dd1f41",
                    downloadUrl = "https://huggingface.co/onnx-community/punctuate-all-ONNX/resolve/main/tokenizer.json"
                )
            )
            ),
        DesertAntModel.MINILM_V2 to (
            "v1.0.0" to listOf(
                ModelFileArtifact(
                    relativePath = "model_quantized.onnx",
                    sizeBytes = 34_371_782L,
                    sha256 = "2ffa7fec179a528d319d9a08a4d60df13e68f13cea9e794dd6ef208b5fa00f6b",
                    downloadUrl = "https://huggingface.co/ldenoue/punctuator-multilingual-minilm-v2/resolve/970138a82387e72360e9e3591cd5237a9f47ec5c/onnx/model_quantized.onnx"
                ),
                ModelFileArtifact(
                    relativePath = "tokenizer.json",
                    sizeBytes = 2_392_856L,
                    sha256 = "df45d9da01151c111d5ccdc39ac4ae51899197879f295db0bd521136af468ca5",
                    downloadUrl = "https://huggingface.co/ldenoue/punctuator-multilingual-minilm-v2/resolve/970138a82387e72360e9e3591cd5237a9f47ec5c/onnx/tokenizer.json"
                )
            )
            ),
        DesertAntModel.S1_MINI to (
            "v1.0.0" to listOf(
                ModelFileArtifact(
                    relativePath = "s1-mini-q8_0.gguf",
                    sizeBytes = 804_754_240L,
                    sha256 = "19ddecf5dd46cb37ea13ce78d013c197b39c0bc69b880ea0b3f7c16528ddb52e",
                    downloadUrl = "https://huggingface.co/mradermacher/s1-mini-GGUF/resolve/f46488282bc2417789271ea5dab6b85c423f9439/s1-mini.Q8_0.gguf"
                )
            )
            ),
        DesertAntModel.CLEANUP_1 to (
            "v1.0.0" to listOf(
                ModelFileArtifact(
                    relativePath = "cleanup-1-q8_0.gguf",
                    sizeBytes = 639_442_784L,
                    sha256 = "66509e0fe1578d2ac4b0773c79a6c83e8d6f218618dfe11e4532beacd999b6e8",
                    downloadUrl = "https://huggingface.co/spokenly/cleanup-1-gguf/resolve/79936c95e5c0ea9162ae7a435e64cb3127020e36/cleanup-1-q8_0.gguf"
                )
            )
            ),
        DesertAntModel.GEMMA_4_E2B to (
            "v1.0.0" to listOf(GEMMA_4_E2B_STANDARD_ARTIFACT)
            ),
        DesertAntModel.NEMOTRON_3_5_INT8 to (
            "v1.0.0" to artifactsForNemotron(NemotronChunkSize.MS_560)
            ),
        DesertAntModel.PARAKEET_ULTRA to (
            "v1.0.0" to artifactsForParakeetUltra(ParakeetUltraVariant.LITERT_FP16, aotSoc = null)
            ),
        DesertAntModel.COHERE_TRANSCRIBE_2_NANO to (
            "v1.0.0" to artifactsForCohereTranscribe(CohereTranscribeVariant.ONNX_INT8)
            ),
        DesertAntModel.PARAKEET_REDUX to (
            "v1.0.0" to PARAKEET_REDUX_ARTIFACTS
            ),
        DesertAntModel.CLEANUP_TAGGER_V3_1 to (
            "v1.0.0" to listOf(CLEANUP_TAGGER_V3_1_ZIP_ARTIFACT)
            ),
        DesertAntModel.PARAKEET_V3 to (
            "v1.0.0" to artifactsForParakeetV3(ParakeetV3Variant.LITERT_INT8, aotSoc = null)
            ),
        DesertAntModel.FLUID_SPEECH_PRO to (
            "v1.0.0" to artifactsForFluidSpeechPro(FluidSpeechProVariant.ONNX_INT8)
            ),
        DesertAntModel.WHISPER_LARGE_V3_TURBO to (
            "v1.0.0" to artifactsForWhisper(WhisperModelFamily.LARGE_V3_TURBO, WhisperVariant.ONNX_Q4)
            ),
        DesertAntModel.WHISPER_LARGE_V3 to (
            "v1.0.0" to artifactsForWhisper(WhisperModelFamily.LARGE_V3, WhisperVariant.ONNX_Q4)
            ),
        DesertAntModel.WHISPER_MEDIUM to (
            "v1.0.0" to artifactsForWhisper(WhisperModelFamily.MEDIUM, WhisperVariant.ONNX_Q4)
            ),
        DesertAntModel.WHISPER_SMALL to (
            "v1.0.0" to artifactsForWhisper(WhisperModelFamily.SMALL, WhisperVariant.ONNX_Q4)
            ),
        DesertAntModel.CANARY_1B_V2 to (
            "v1.0.0" to CANARY_1B_V2_ARTIFACTS
            )
    )

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var activeJob: Job? = null
    private var lastLaunchedJob: Job? = null

    private val _sessionState = MutableStateFlow(DownloadSessionState())
    val sessionState: StateFlow<DownloadSessionState> = _sessionState.asStateFlow()

    fun modelTotalBytes(model: DesertAntModel): Long {
        return MODEL_SPECS[model]?.second?.sumOf { it.sizeBytes } ?: model.expectedBytes
    }

    fun modelTotalBytes(context: Context, model: DesertAntModel): Long {
        return resolveArtifacts(context, model)?.second?.sumOf { it.sizeBytes } ?: model.expectedBytes
    }

    private fun resolveArtifacts(
        context: Context,
        model: DesertAntModel,
        vozVariantOverride: VozVariant? = null,
        nemotronChunkOverride: NemotronChunkSize? = null,
        parakeetVariantOverride: ParakeetUltraVariant? = null,
        cohereVariantOverride: CohereTranscribeVariant? = null,
        parakeetV3VariantOverride: ParakeetV3Variant? = null,
        fluidSpeechVariantOverride: FluidSpeechProVariant? = null,
        whisperVariantOverride: WhisperVariant? = null
    ): Pair<String, List<ModelFileArtifact>>? {
        if (model == DesertAntModel.VOZ) {
            val variant = vozVariantOverride
                ?: synchronized(queueLock) { targetVozVariant }
                ?: ModelSettings.load(context).vozVariant
            return variant.revision to artifactsForVoz(variant)
        }
        if (model == DesertAntModel.NEMOTRON_3_5_INT8) {
            val chunkSize = nemotronChunkOverride
                ?: synchronized(queueLock) { targetNemotronChunkSize }
                ?: ModelSettings.load(context).nemotronChunkSize
            return DesertAntModelStorage.modelRevision(model) to artifactsForNemotron(chunkSize)
        }
        if (model == DesertAntModel.PARAKEET_ULTRA) {
            val variant = parakeetVariantOverride
                ?: synchronized(queueLock) { targetParakeetVariant }
                ?: ModelSettings.load(context).parakeetUltraVariant
            return DesertAntModelStorage.modelRevision(model) to artifactsForParakeetUltra(variant)
        }
        if (model == DesertAntModel.COHERE_TRANSCRIBE_2_NANO) {
            val variant = cohereVariantOverride
                ?: synchronized(queueLock) { targetCohereVariant }
                ?: ModelSettings.load(context).cohereTranscribeVariant
            return DesertAntModelStorage.modelRevision(model) to artifactsForCohereTranscribe(variant)
        }
        if (model == DesertAntModel.PARAKEET_V3) {
            val variant = parakeetV3VariantOverride
                ?: synchronized(queueLock) { targetParakeetV3Variant }
                ?: ModelSettings.load(context).parakeetV3Variant
            return DesertAntModelStorage.modelRevision(model) to artifactsForParakeetV3(variant)
        }
        if (model == DesertAntModel.FLUID_SPEECH_PRO) {
            val variant = fluidSpeechVariantOverride
                ?: synchronized(queueLock) { targetFluidSpeechVariant }
                ?: ModelSettings.load(context).fluidSpeechProVariant
            return DesertAntModelStorage.modelRevision(model) to artifactsForFluidSpeechPro(variant)
        }
        WhisperModelFamily.fromDesertAntModel(model)?.let { family ->
            val variant = whisperVariantOverride
                ?: synchronized(queueLock) { targetWhisperVariants[family] }
                ?: ModelSettings.load(context).activeWhisperVariant(family)
            return DesertAntModelStorage.modelRevision(model) to artifactsForWhisper(family, variant)
        }
        return MODEL_SPECS[model]
    }

    private fun isModelVerifiedForQueue(context: Context, model: DesertAntModel): Boolean {
        return when (model) {
            DesertAntModel.VOZ -> {
                val variant = synchronized(queueLock) { targetVozVariant }
                    ?: ModelSettings.load(context).vozVariant
                DesertAntModelStorage.isVozVariantVerified(context, variant)
            }
            DesertAntModel.NEMOTRON_3_5_INT8 -> {
                val chunkSize = synchronized(queueLock) { targetNemotronChunkSize }
                    ?: ModelSettings.load(context).nemotronChunkSize
                DesertAntModelStorage.isNemotronChunkVerified(context, chunkSize)
            }
            DesertAntModel.PARAKEET_ULTRA -> {
                val variant = synchronized(queueLock) { targetParakeetVariant }
                    ?: ModelSettings.load(context).parakeetUltraVariant
                DesertAntModelStorage.isParakeetVariantVerified(context, variant)
            }
            DesertAntModel.COHERE_TRANSCRIBE_2_NANO -> {
                val variant = synchronized(queueLock) { targetCohereVariant }
                    ?: ModelSettings.load(context).cohereTranscribeVariant
                DesertAntModelStorage.isCohereVariantVerified(context, variant)
            }
            DesertAntModel.PARAKEET_V3 -> {
                val variant = synchronized(queueLock) { targetParakeetV3Variant }
                    ?: ModelSettings.load(context).parakeetV3Variant
                DesertAntModelStorage.isParakeetV3VariantVerified(context, variant)
            }
            DesertAntModel.FLUID_SPEECH_PRO -> {
                val variant = synchronized(queueLock) { targetFluidSpeechVariant }
                    ?: ModelSettings.load(context).fluidSpeechProVariant
                DesertAntModelStorage.isFluidSpeechProVariantVerified(context, variant)
            }
            else -> {
                val family = WhisperModelFamily.fromDesertAntModel(model)
                if (family != null) {
                    val variant = synchronized(queueLock) { targetWhisperVariants[family] }
                        ?: ModelSettings.load(context).activeWhisperVariant(family)
                    DesertAntModelStorage.isWhisperVariantVerified(context, family, variant)
                } else {
                    DesertAntModelStorage.isModelVerified(context, model)
                }
            }
        }
    }

    private fun isModelDownloadedForQueue(context: Context, model: DesertAntModel): Boolean {
        return when (model) {
            DesertAntModel.VOZ -> {
                val variant = synchronized(queueLock) { targetVozVariant }
                    ?: ModelSettings.load(context).vozVariant
                DesertAntModelStorage.isVozVariantDownloaded(context, variant)
            }
            DesertAntModel.NEMOTRON_3_5_INT8 -> {
                val chunkSize = synchronized(queueLock) { targetNemotronChunkSize }
                    ?: ModelSettings.load(context).nemotronChunkSize
                DesertAntModelStorage.isNemotronChunkDownloaded(context, chunkSize)
            }
            DesertAntModel.PARAKEET_ULTRA -> {
                val variant = synchronized(queueLock) { targetParakeetVariant }
                    ?: ModelSettings.load(context).parakeetUltraVariant
                DesertAntModelStorage.isParakeetVariantDownloaded(context, variant)
            }
            DesertAntModel.COHERE_TRANSCRIBE_2_NANO -> {
                val variant = synchronized(queueLock) { targetCohereVariant }
                    ?: ModelSettings.load(context).cohereTranscribeVariant
                DesertAntModelStorage.isCohereVariantDownloaded(context, variant)
            }
            DesertAntModel.PARAKEET_V3 -> {
                val variant = synchronized(queueLock) { targetParakeetV3Variant }
                    ?: ModelSettings.load(context).parakeetV3Variant
                DesertAntModelStorage.isParakeetV3VariantDownloaded(context, variant)
            }
            DesertAntModel.FLUID_SPEECH_PRO -> {
                val variant = synchronized(queueLock) { targetFluidSpeechVariant }
                    ?: ModelSettings.load(context).fluidSpeechProVariant
                DesertAntModelStorage.isFluidSpeechProVariantDownloaded(context, variant)
            }
            else -> {
                val family = WhisperModelFamily.fromDesertAntModel(model)
                if (family != null) {
                    val variant = synchronized(queueLock) { targetWhisperVariants[family] }
                        ?: ModelSettings.load(context).activeWhisperVariant(family)
                    DesertAntModelStorage.isWhisperVariantDownloaded(context, family, variant)
                } else {
                    DesertAntModelStorage.isModelDownloaded(context, model)
                }
            }
        }
    }

    /**
     * Returns how many bytes of [model] are already present on disk (including partial `.part` files),
     * enabling instant UI display of resumable progress.
     */
    fun getCachedOrPartialBytes(context: Context, model: DesertAntModel): Long {
        if (model == DesertAntModel.CLEANUP_TAGGER_V3_1 &&
            DesertAntModelStorage.isModelDownloaded(context, DesertAntModel.CLEANUP_TAGGER_V3_1)
        ) {
            return CLEANUP_TAGGER_V3_1_ZIP_ARTIFACT.sizeBytes
        }
        val (revision, artifacts) = resolveArtifacts(context, model) ?: return 0L
        val modelDir = File(DesertAntModelStorage.modelCacheRoot(context, model), revision)
        if (!modelDir.exists()) return 0L
        var sum = 0L
        for (artifact in artifacts) {
            val finalFile = File(modelDir, artifact.relativePath)
            val partFile = File(modelDir, "${artifact.relativePath}.part")
            sum += when {
                finalFile.exists() && finalFile.length() == artifact.sizeBytes -> artifact.sizeBytes
                partFile.exists() -> min(partFile.length(), artifact.sizeBytes)
                else -> 0L
            }
        }
        return sum
    }

    private val queueLock = Any()
    private val activeQueue = mutableListOf<DesertAntModel>()
    private val queueStatuses = mutableMapOf<DesertAntModel, ModelQueueStatus>()
    private val pendingAutoEnable = mutableSetOf<DesertAntModel>()
    private val completionCallbacks = mutableListOf<() -> Unit>()
    private var targetVozVariant: VozVariant? = null
    private var targetNemotronChunkSize: NemotronChunkSize? = null
    private var targetParakeetVariant: ParakeetUltraVariant? = null
    private var targetCohereVariant: CohereTranscribeVariant? = null
    private var targetParakeetV3Variant: ParakeetV3Variant? = null
    private var targetFluidSpeechVariant: FluidSpeechProVariant? = null
    private val targetWhisperVariants = mutableMapOf<WhisperModelFamily, WhisperVariant>()

    /**
     * Cancels a pending auto-enable request for [model] if the user turns the toggle back off
     * before its download finishes.
     */
    fun cancelAutoEnable(model: DesertAntModel) {
        val snapshotPending = synchronized(queueLock) {
            pendingAutoEnable.remove(model)
            when (model) {
                DesertAntModel.VOZ -> targetVozVariant = null
                DesertAntModel.NEMOTRON_3_5_INT8 -> targetNemotronChunkSize = null
                DesertAntModel.PARAKEET_ULTRA -> targetParakeetVariant = null
                DesertAntModel.COHERE_TRANSCRIBE_2_NANO -> targetCohereVariant = null
                DesertAntModel.PARAKEET_V3 -> targetParakeetV3Variant = null
                DesertAntModel.FLUID_SPEECH_PRO -> targetFluidSpeechVariant = null
                else -> WhisperModelFamily.fromDesertAntModel(model)?.let { targetWhisperVariants.remove(it) }
            }
            pendingAutoEnable.toSet()
        }
        val whisperFamily = WhisperModelFamily.fromDesertAntModel(model)
        updateState {
            copy(
                pendingAutoEnableModels = snapshotPending,
                pendingVozVariant = if (model == DesertAntModel.VOZ) null else pendingVozVariant,
                pendingNemotronChunkSize = if (model == DesertAntModel.NEMOTRON_3_5_INT8) null else pendingNemotronChunkSize,
                pendingParakeetVariant = if (model == DesertAntModel.PARAKEET_ULTRA) null else pendingParakeetVariant,
                pendingCohereVariant = if (model == DesertAntModel.COHERE_TRANSCRIBE_2_NANO) null else pendingCohereVariant,
                pendingParakeetV3Variant = if (model == DesertAntModel.PARAKEET_V3) null else pendingParakeetV3Variant,
                pendingFluidSpeechVariant = if (model == DesertAntModel.FLUID_SPEECH_PRO) null else pendingFluidSpeechVariant,
                pendingWhisperVariants = if (whisperFamily != null) pendingWhisperVariants - whisperFamily else pendingWhisperVariants
            )
        }
    }

    /**
     * Cancels all pending STT engine auto-enable entries (or all except [keepModel]) when switching engines.
     */
    fun cancelAllSttAutoEnables(keepModel: DesertAntModel? = null) {
        val sttModels = SttEngine.entries.mapNotNull { it.desertAntModel }.toSet()
        val snapshotPending = synchronized(queueLock) {
            pendingAutoEnable.removeAll { it in sttModels && it != keepModel }
            if (keepModel != DesertAntModel.VOZ) targetVozVariant = null
            if (keepModel != DesertAntModel.NEMOTRON_3_5_INT8) targetNemotronChunkSize = null
            if (keepModel != DesertAntModel.PARAKEET_ULTRA) targetParakeetVariant = null
            if (keepModel != DesertAntModel.COHERE_TRANSCRIBE_2_NANO) targetCohereVariant = null
            if (keepModel != DesertAntModel.PARAKEET_V3) targetParakeetV3Variant = null
            if (keepModel != DesertAntModel.FLUID_SPEECH_PRO) targetFluidSpeechVariant = null
            val keepFamily = keepModel?.let { WhisperModelFamily.fromDesertAntModel(it) }
            targetWhisperVariants.keys.removeAll { it != keepFamily }
            pendingAutoEnable.toSet()
        }
        val keepFamily = keepModel?.let { WhisperModelFamily.fromDesertAntModel(it) }
        updateState {
            copy(
                pendingAutoEnableModels = snapshotPending,
                pendingVozVariant = if (keepModel == DesertAntModel.VOZ) pendingVozVariant else null,
                pendingNemotronChunkSize = if (keepModel == DesertAntModel.NEMOTRON_3_5_INT8) pendingNemotronChunkSize else null,
                pendingParakeetVariant = if (keepModel == DesertAntModel.PARAKEET_ULTRA) pendingParakeetVariant else null,
                pendingCohereVariant = if (keepModel == DesertAntModel.COHERE_TRANSCRIBE_2_NANO) pendingCohereVariant else null,
                pendingParakeetV3Variant = if (keepModel == DesertAntModel.PARAKEET_V3) pendingParakeetV3Variant else null,
                pendingFluidSpeechVariant = if (keepModel == DesertAntModel.FLUID_SPEECH_PRO) pendingFluidSpeechVariant else null,
                pendingWhisperVariants = if (keepFamily != null) pendingWhisperVariants.filterKeys { it == keepFamily } else emptyMap()
            )
        }
    }

    /**
     * Cancels all pending LLM auto-enable entries (or all except [keepModel]) so at most one LLM
     * can ever auto-enable when downloads complete.
     */
    fun cancelAllLlmAutoEnables(keepModel: DesertAntModel? = null) {
        val snapshotPending = synchronized(queueLock) {
            pendingAutoEnable.removeAll { it.isLlmModel && it != keepModel }
            pendingAutoEnable.toSet()
        }
        updateState {
            copy(
                pendingAutoEnableModels = snapshotPending
            )
        }
    }

    /**
     * Cancels all pending punctuation model auto-enable entries (or all except [keepModel]) so at
     * most one punctuation model (`Punct` or `MiniLM V2`) auto-enables when downloads complete.
     */
    fun cancelAllPunctAutoEnables(keepModel: DesertAntModel? = null) {
        val snapshotPending = synchronized(queueLock) {
            pendingAutoEnable.removeAll { it.isPunctuationModel && it != keepModel }
            pendingAutoEnable.toSet()
        }
        updateState {
            copy(pendingAutoEnableModels = snapshotPending)
        }
    }

    private fun autoEnableModelIfRequested(context: Context, model: DesertAntModel) {
        val vozVariant = if (model == DesertAntModel.VOZ) {
            synchronized(queueLock) { targetVozVariant }
        } else {
            null
        }
        val (shouldEnable, nemotronChunk, parakeetVariant) = synchronized(queueLock) {
            val enable = pendingAutoEnable.remove(model)
            val chunk = if (model == DesertAntModel.NEMOTRON_3_5_INT8) targetNemotronChunkSize else null
            val variant = if (model == DesertAntModel.PARAKEET_ULTRA) targetParakeetVariant else null
            Triple(enable, chunk, variant)
        }
        val cohereVariant = if (model == DesertAntModel.COHERE_TRANSCRIBE_2_NANO) {
            synchronized(queueLock) { targetCohereVariant }
        } else {
            null
        }
        val parakeetV3Variant = if (model == DesertAntModel.PARAKEET_V3) {
            synchronized(queueLock) { targetParakeetV3Variant }
        } else {
            null
        }
        val fluidVariant = if (model == DesertAntModel.FLUID_SPEECH_PRO) {
            synchronized(queueLock) { targetFluidSpeechVariant }
        } else {
            null
        }
        val whisperFamily = WhisperModelFamily.fromDesertAntModel(model)
        val whisperVariant = if (whisperFamily != null) {
            synchronized(queueLock) { targetWhisperVariants[whisperFamily] }
        } else {
            null
        }
        if (shouldEnable && isModelDownloadedForQueue(context, model)) {
            val current = ModelSettings.load(context)
            val updated = when {
                model == DesertAntModel.VOZ && vozVariant != null ->
                    current.copy(vozVariant = vozVariant)
                model == DesertAntModel.EAR ->
                    when (current.activeSttEngine) {
                        SttEngine.CANARY_1B_V2 -> current.copy(canaryAutoLanguage = true)
                        SttEngine.STT_API -> current.copy(sttApiUseLocalEar = true)
                        else -> current.copy(earEnabled = true)
                    }
                model.isPunctuationModel -> {
                    val punctChoice = PunctuationModelChoice.fromDesertAntModel(model) ?: current.selectedPunctModel
                    current.copy(punctEnabled = true, selectedPunctModel = punctChoice)
                }
                model == DesertAntModel.NEMOTRON_3_5_INT8 -> current
                    .withSttEngine(SttEngine.NEMOTRON_3_5_LIVE)
                    .copy(nemotronChunkSize = nemotronChunk ?: current.nemotronChunkSize)
                model == DesertAntModel.PARAKEET_ULTRA -> current
                    .withSttEngine(SttEngine.PARAKEET_ULTRA)
                    .copy(parakeetUltraVariant = parakeetVariant ?: current.parakeetUltraVariant)
                model == DesertAntModel.COHERE_TRANSCRIBE_2_NANO -> current
                    .withSttEngine(SttEngine.COHERE_TRANSCRIBE_2_NANO)
                    .copy(cohereTranscribeVariant = cohereVariant ?: current.cohereTranscribeVariant)
                model == DesertAntModel.PARAKEET_REDUX -> current
                    .withSttEngine(SttEngine.PARAKEET_REDUX)
                model == DesertAntModel.CANARY_1B_V2 -> current
                    .withSttEngine(SttEngine.CANARY_1B_V2)
                model == DesertAntModel.PARAKEET_V3 -> current
                    .withSttEngine(SttEngine.PARAKEET_V3)
                    .copy(parakeetV3Variant = parakeetV3Variant ?: current.parakeetV3Variant)
                model == DesertAntModel.FLUID_SPEECH_PRO -> current
                    .withSttEngine(SttEngine.FLUID_SPEECH_PRO)
                    .copy(fluidSpeechProVariant = fluidVariant ?: current.fluidSpeechProVariant)
                whisperFamily != null -> {
                    val sttEngine = SttEngine.entries.first { it.desertAntModel == model }
                    val withEngine = current.withSttEngine(sttEngine)
                    if (whisperVariant != null) {
                        withEngine.withWhisperVariant(whisperFamily, whisperVariant)
                    } else {
                        withEngine
                    }
                }
                model.isLlmModel -> {
                    val llmChoice = LlmModelChoice.fromDesertAntModel(model) ?: current.selectedLlmModel
                    val nextDisableThinking = if (llmChoice != current.selectedLlmModel) {
                        llmChoice.defaultDisableThinking
                    } else {
                        current.gemmaDisableThinking
                    }
                    current.copy(
                        gemmaEnabled = true,
                        llmProvider = LlmProviderMode.LOCAL,
                        selectedLlmModel = llmChoice,
                        gemmaDisableThinking = nextDisableThinking
                    )
                }
                else -> current
            }
            if (updated != current) {
                ModelSettings.save(context, updated)
            }
        }
        val (remainingPending, remainingNemotronChunk, remainingParakeetVariant) = synchronized(queueLock) {
            when (model) {
                DesertAntModel.VOZ -> targetVozVariant = null
                DesertAntModel.NEMOTRON_3_5_INT8 -> targetNemotronChunkSize = null
                DesertAntModel.PARAKEET_ULTRA -> targetParakeetVariant = null
                DesertAntModel.COHERE_TRANSCRIBE_2_NANO -> targetCohereVariant = null
                DesertAntModel.PARAKEET_V3 -> targetParakeetV3Variant = null
                DesertAntModel.FLUID_SPEECH_PRO -> targetFluidSpeechVariant = null
                else -> whisperFamily?.let { targetWhisperVariants.remove(it) }
            }
            Triple(
                pendingAutoEnable.toSet(),
                if (DesertAntModel.NEMOTRON_3_5_INT8 in pendingAutoEnable) targetNemotronChunkSize else null,
                if (DesertAntModel.PARAKEET_ULTRA in pendingAutoEnable) targetParakeetVariant else null
            )
        }
        val remainingVozVariant = synchronized(queueLock) {
            if (DesertAntModel.VOZ in pendingAutoEnable) targetVozVariant else null
        }
        val remainingCohereVariant = synchronized(queueLock) {
            if (DesertAntModel.COHERE_TRANSCRIBE_2_NANO in pendingAutoEnable) targetCohereVariant else null
        }
        val remainingParakeetV3Variant = synchronized(queueLock) {
            if (DesertAntModel.PARAKEET_V3 in pendingAutoEnable) targetParakeetV3Variant else null
        }
        val remainingFluidVariant = synchronized(queueLock) {
            if (DesertAntModel.FLUID_SPEECH_PRO in pendingAutoEnable) targetFluidSpeechVariant else null
        }
        val remainingWhisperVariants = synchronized(queueLock) {
            targetWhisperVariants.filterKeys { it.desertAntModel in pendingAutoEnable }
        }
        updateState {
            copy(
                pendingAutoEnableModels = remainingPending,
                pendingVozVariant = remainingVozVariant,
                pendingNemotronChunkSize = remainingNemotronChunk,
                pendingParakeetVariant = remainingParakeetVariant,
                pendingCohereVariant = remainingCohereVariant,
                pendingParakeetV3Variant = remainingParakeetV3Variant,
                pendingFluidSpeechVariant = remainingFluidVariant,
                pendingWhisperVariants = remainingWhisperVariants
            )
        }
    }

    /**
     * Starts or resumes downloading a specific [variant] of Voz (`ANT_INT8` or `LITERT_FP16`).
     */
    @Synchronized
    fun startVozVariantQueue(
        context: Context,
        variant: VozVariant,
        extraModels: List<DesertAntModel> = emptyList(),
        autoEnableOnComplete: Boolean = false,
        onAllCompleted: (() -> Unit)? = null
    ) {
        val previousVariant = synchronized(queueLock) { targetVozVariant }
        val isSwitchingActiveVariant = (_sessionState.value.isRunning || _sessionState.value.isPaused) &&
            _sessionState.value.activeModel == DesertAntModel.VOZ &&
            previousVariant != null &&
            previousVariant != variant
        var jobToCancel: Job? = null
        if (isSwitchingActiveVariant) {
            jobToCancel = activeJob
            activeJob = null
        }
        synchronized(queueLock) {
            targetVozVariant = variant
        }
        startQueueInternal(
            context = context,
            models = (listOf(DesertAntModel.VOZ) + extraModels).distinct(),
            autoEnableOnComplete = autoEnableOnComplete,
            onAllCompleted = onAllCompleted,
            replacedJob = jobToCancel,
            forcedVozVariant = variant
        )
    }

    /**
     * Starts or resumes downloading a specific [chunkSize] of Nemotron 3.5 (`encoder` swapped per chunk
     * size while skipping already-verified shared `decoder`, `joiner`, and `tokens.txt` files).
     */
    @Synchronized
    fun startNemotronChunkQueue(
        context: Context,
        chunkSize: NemotronChunkSize,
        autoEnableOnComplete: Boolean = true,
        onAllCompleted: (() -> Unit)? = null
    ) {
        val previousChunk = synchronized(queueLock) { targetNemotronChunkSize }
        val isSwitchingActiveChunk = (_sessionState.value.isRunning || _sessionState.value.isPaused) &&
            _sessionState.value.activeModel == DesertAntModel.NEMOTRON_3_5_INT8 &&
            previousChunk != null &&
            previousChunk != chunkSize
        var jobToCancel: Job? = null
        if (isSwitchingActiveChunk) {
            jobToCancel = activeJob
            activeJob = null
        }
        synchronized(queueLock) {
            targetNemotronChunkSize = chunkSize
        }
        startQueueInternal(
            context = context,
            models = listOf(DesertAntModel.NEMOTRON_3_5_INT8),
            autoEnableOnComplete = autoEnableOnComplete,
            onAllCompleted = onAllCompleted,
            replacedJob = jobToCancel,
            forcedNemotronChunk = chunkSize
        )
    }

    /**
     * Starts or resumes downloading a specific [variant] of Parakeet Ultra (`LiteRT` or `ONNX`),
     * skipping already-verified shared files cleanly.
     */
    @Synchronized
    fun startParakeetUltraVariantQueue(
        context: Context,
        variant: ParakeetUltraVariant,
        autoEnableOnComplete: Boolean = true,
        onAllCompleted: (() -> Unit)? = null
    ) {
        val previousVariant = synchronized(queueLock) { targetParakeetVariant }
        val isSwitchingActiveVariant = (_sessionState.value.isRunning || _sessionState.value.isPaused) &&
            _sessionState.value.activeModel == DesertAntModel.PARAKEET_ULTRA &&
            previousVariant != null &&
            previousVariant != variant
        var jobToCancel: Job? = null
        if (isSwitchingActiveVariant) {
            jobToCancel = activeJob
            activeJob = null
        }
        synchronized(queueLock) {
            targetParakeetVariant = variant
        }
        startQueueInternal(
            context = context,
            models = listOf(DesertAntModel.PARAKEET_ULTRA),
            autoEnableOnComplete = autoEnableOnComplete,
            onAllCompleted = onAllCompleted,
            replacedJob = jobToCancel,
            forcedParakeetVariant = variant
        )
    }

    /**
     * Starts or resumes downloading a specific ONNX quantization [variant] of Cohere Transcribe 2 Nano,
     * skipping already-verified files cleanly.
     */
    @Synchronized
    fun startCohereTranscribeVariantQueue(
        context: Context,
        variant: CohereTranscribeVariant,
        autoEnableOnComplete: Boolean = true,
        onAllCompleted: (() -> Unit)? = null
    ) {
        val previousVariant = synchronized(queueLock) { targetCohereVariant }
        val isSwitchingActiveVariant = (_sessionState.value.isRunning || _sessionState.value.isPaused) &&
            _sessionState.value.activeModel == DesertAntModel.COHERE_TRANSCRIBE_2_NANO &&
            previousVariant != null &&
            previousVariant != variant
        var jobToCancel: Job? = null
        if (isSwitchingActiveVariant) {
            jobToCancel = activeJob
            activeJob = null
        }
        synchronized(queueLock) {
            targetCohereVariant = variant
        }
        startQueueInternal(
            context = context,
            models = listOf(DesertAntModel.COHERE_TRANSCRIBE_2_NANO),
            autoEnableOnComplete = autoEnableOnComplete,
            onAllCompleted = onAllCompleted,
            replacedJob = jobToCancel,
            forcedCohereVariant = variant
        )
    }

    /**
     * Starts or resumes downloading a specific [variant] of Parakeet V3 (`LiteRT NPU/INT8` or `ONNX INT8`).
     */
    @Synchronized
    fun startParakeetV3VariantQueue(
        context: Context,
        variant: ParakeetV3Variant,
        autoEnableOnComplete: Boolean = true,
        onAllCompleted: (() -> Unit)? = null
    ) {
        val previousVariant = synchronized(queueLock) { targetParakeetV3Variant }
        val isSwitchingActiveVariant = (_sessionState.value.isRunning || _sessionState.value.isPaused) &&
            _sessionState.value.activeModel == DesertAntModel.PARAKEET_V3 &&
            previousVariant != null &&
            previousVariant != variant
        var jobToCancel: Job? = null
        if (isSwitchingActiveVariant) {
            jobToCancel = activeJob
            activeJob = null
        }
        synchronized(queueLock) {
            targetParakeetV3Variant = variant
        }
        startQueueInternal(
            context = context,
            models = listOf(DesertAntModel.PARAKEET_V3),
            autoEnableOnComplete = autoEnableOnComplete,
            onAllCompleted = onAllCompleted,
            replacedJob = jobToCancel,
            forcedParakeetV3Variant = variant
        )
    }

    /**
     * Starts or resumes downloading a specific ONNX quantization [variant] of Fluid Speech Pro.
     */
    @Synchronized
    fun startFluidSpeechProVariantQueue(
        context: Context,
        variant: FluidSpeechProVariant,
        autoEnableOnComplete: Boolean = true,
        onAllCompleted: (() -> Unit)? = null
    ) {
        val previousVariant = synchronized(queueLock) { targetFluidSpeechVariant }
        val isSwitchingActiveVariant = (_sessionState.value.isRunning || _sessionState.value.isPaused) &&
            _sessionState.value.activeModel == DesertAntModel.FLUID_SPEECH_PRO &&
            previousVariant != null &&
            previousVariant != variant
        var jobToCancel: Job? = null
        if (isSwitchingActiveVariant) {
            jobToCancel = activeJob
            activeJob = null
        }
        synchronized(queueLock) {
            targetFluidSpeechVariant = variant
        }
        startQueueInternal(
            context = context,
            models = listOf(DesertAntModel.FLUID_SPEECH_PRO),
            autoEnableOnComplete = autoEnableOnComplete,
            onAllCompleted = onAllCompleted,
            replacedJob = jobToCancel,
            forcedFluidSpeechVariant = variant
        )
    }

    /**
     * Starts or resumes downloading a specific [variant] of a Whisper [family].
     */
    @Synchronized
    fun startWhisperVariantQueue(
        context: Context,
        family: WhisperModelFamily,
        variant: WhisperVariant,
        autoEnableOnComplete: Boolean = true,
        onAllCompleted: (() -> Unit)? = null
    ) {
        val previousVariant = synchronized(queueLock) { targetWhisperVariants[family] }
        val isSwitchingActiveVariant = (_sessionState.value.isRunning || _sessionState.value.isPaused) &&
            _sessionState.value.activeModel == family.desertAntModel &&
            previousVariant != null &&
            previousVariant != variant
        var jobToCancel: Job? = null
        if (isSwitchingActiveVariant) {
            jobToCancel = activeJob
            activeJob = null
        }
        synchronized(queueLock) {
            targetWhisperVariants[family] = variant
        }
        startQueueInternal(
            context = context,
            models = listOf(family.desertAntModel),
            autoEnableOnComplete = autoEnableOnComplete,
            onAllCompleted = onAllCompleted,
            replacedJob = jobToCancel,
            forcedWhisperFamily = family,
            forcedWhisperVariant = variant
        )
    }

    /**
     * Starts or resumes a background download queue for [models].
     * If a download queue is already running, any newly requested models and completion callbacks
     * are appended to the live queue without dropping existing callbacks or auto-enable states.
     */
    @Synchronized
    fun startQueue(
        context: Context,
        models: List<DesertAntModel>,
        autoEnableOnComplete: Boolean = false,
        onAllCompleted: (() -> Unit)? = null
    ) {
        startQueueInternal(
            context = context,
            models = models,
            autoEnableOnComplete = autoEnableOnComplete,
            onAllCompleted = onAllCompleted,
            replacedJob = null
        )
    }

    @Synchronized
    private fun startQueueInternal(
        context: Context,
        models: List<DesertAntModel>,
        autoEnableOnComplete: Boolean,
        onAllCompleted: (() -> Unit)?,
        replacedJob: Job?,
        forcedVozVariant: VozVariant? = null,
        forcedNemotronChunk: NemotronChunkSize? = null,
        forcedParakeetVariant: ParakeetUltraVariant? = null,
        forcedCohereVariant: CohereTranscribeVariant? = null,
        forcedParakeetV3Variant: ParakeetV3Variant? = null,
        forcedFluidSpeechVariant: FluidSpeechProVariant? = null,
        forcedWhisperFamily: WhisperModelFamily? = null,
        forcedWhisperVariant: WhisperVariant? = null
    ) {
        val appContext = context.applicationContext
        val requested = models.distinct()
        if (requested.isEmpty()) return

        synchronized(queueLock) {
            val loadedSettings by lazy(LazyThreadSafetyMode.NONE) { ModelSettings.load(appContext) }
            if (forcedVozVariant != null) {
                targetVozVariant = forcedVozVariant
            } else if (DesertAntModel.VOZ in requested && targetVozVariant == null) {
                targetVozVariant = loadedSettings.vozVariant
            }
            if (forcedNemotronChunk != null) {
                targetNemotronChunkSize = forcedNemotronChunk
            } else if (DesertAntModel.NEMOTRON_3_5_INT8 in requested && targetNemotronChunkSize == null) {
                targetNemotronChunkSize = loadedSettings.nemotronChunkSize
            }
            if (forcedParakeetVariant != null) {
                targetParakeetVariant = forcedParakeetVariant
            } else if (DesertAntModel.PARAKEET_ULTRA in requested && targetParakeetVariant == null) {
                targetParakeetVariant = loadedSettings.parakeetUltraVariant
            }
            if (forcedCohereVariant != null) {
                targetCohereVariant = forcedCohereVariant
            } else if (DesertAntModel.COHERE_TRANSCRIBE_2_NANO in requested && targetCohereVariant == null) {
                targetCohereVariant = loadedSettings.cohereTranscribeVariant
            }
            if (forcedParakeetV3Variant != null) {
                targetParakeetV3Variant = forcedParakeetV3Variant
            } else if (DesertAntModel.PARAKEET_V3 in requested && targetParakeetV3Variant == null) {
                targetParakeetV3Variant = loadedSettings.parakeetV3Variant
            }
            if (forcedFluidSpeechVariant != null) {
                targetFluidSpeechVariant = forcedFluidSpeechVariant
            } else if (DesertAntModel.FLUID_SPEECH_PRO in requested && targetFluidSpeechVariant == null) {
                targetFluidSpeechVariant = loadedSettings.fluidSpeechProVariant
            }
            if (forcedWhisperFamily != null && forcedWhisperVariant != null) {
                targetWhisperVariants[forcedWhisperFamily] = forcedWhisperVariant
            } else {
                for (m in requested) {
                    val wf = WhisperModelFamily.fromDesertAntModel(m)
                    if (wf != null && wf !in targetWhisperVariants) {
                        targetWhisperVariants[wf] = loadedSettings.activeWhisperVariant(wf)
                    }
                }
            }
            if (autoEnableOnComplete) {
                for (m in requested) {
                    if (m != DesertAntModel.VOZ) {
                        if (m.isLlmModel) {
                            pendingAutoEnable.removeAll { it.isLlmModel && it != m }
                        }
                        pendingAutoEnable.add(m)
                    }
                }
            }
            if (onAllCompleted != null) {
                completionCallbacks.add(onAllCompleted)
            }

            if (replacedJob == null && _sessionState.value.isRunning && activeJob?.isActive == true) {
                for (m in requested) {
                    if (m !in activeQueue) {
                        activeQueue.add(m)
                        queueStatuses[m] = if (isModelVerifiedForQueue(appContext, m)) {
                            ModelQueueStatus.DONE
                        } else {
                            ModelQueueStatus.QUEUED
                        }
                    }
                }
                val snapshotQueue = activeQueue.toList()
                val snapshotStatuses = queueStatuses.toMap()
                val snapshotPending = pendingAutoEnable.toSet()
                val newTotalBytes = snapshotQueue.sumOf { modelTotalBytes(appContext, it) }.coerceAtLeast(1L)
                val newDoneBytes = computeQueueDownloadedBytes(appContext, snapshotQueue)
                val activeVozSnap = targetVozVariant
                val activeChunkSnap = targetNemotronChunkSize
                val activeParakeetSnap = targetParakeetVariant
                val activeCohereSnap = targetCohereVariant
                val activeParakeetV3Snap = targetParakeetV3Variant
                val activeFluidSnap = targetFluidSpeechVariant
                val activeWhisperSnap = targetWhisperVariants.toMap()
                updateState {
                    copy(
                        totalModelsInQueue = snapshotQueue.size,
                        overallDownloadedBytes = newDoneBytes,
                        overallTotalBytes = newTotalBytes,
                        modelStatuses = snapshotStatuses,
                        pendingAutoEnableModels = snapshotPending,
                        activeVozVariant = if (DesertAntModel.VOZ in snapshotQueue) activeVozSnap else activeVozVariant,
                        pendingVozVariant = if (DesertAntModel.VOZ in snapshotPending) activeVozSnap else pendingVozVariant,
                        activeNemotronChunkSize = if (DesertAntModel.NEMOTRON_3_5_INT8 in snapshotQueue) activeChunkSnap else activeNemotronChunkSize,
                        pendingNemotronChunkSize = if (DesertAntModel.NEMOTRON_3_5_INT8 in snapshotPending) activeChunkSnap else pendingNemotronChunkSize,
                        activeParakeetVariant = if (DesertAntModel.PARAKEET_ULTRA in snapshotQueue) activeParakeetSnap else activeParakeetVariant,
                        pendingParakeetVariant = if (DesertAntModel.PARAKEET_ULTRA in snapshotPending) activeParakeetSnap else pendingParakeetVariant,
                        activeCohereVariant = if (DesertAntModel.COHERE_TRANSCRIBE_2_NANO in snapshotQueue) activeCohereSnap else activeCohereVariant,
                        pendingCohereVariant = if (DesertAntModel.COHERE_TRANSCRIBE_2_NANO in snapshotPending) activeCohereSnap else pendingCohereVariant,
                        activeParakeetV3Variant = if (DesertAntModel.PARAKEET_V3 in snapshotQueue) activeParakeetV3Snap else activeParakeetV3Variant,
                        pendingParakeetV3Variant = if (DesertAntModel.PARAKEET_V3 in snapshotPending) activeParakeetV3Snap else pendingParakeetV3Variant,
                        activeFluidSpeechVariant = if (DesertAntModel.FLUID_SPEECH_PRO in snapshotQueue) activeFluidSnap else activeFluidSpeechVariant,
                        pendingFluidSpeechVariant = if (DesertAntModel.FLUID_SPEECH_PRO in snapshotPending) activeFluidSnap else pendingFluidSpeechVariant,
                        activeWhisperVariants = activeWhisperSnap.filterKeys { it.desertAntModel in snapshotQueue },
                        pendingWhisperVariants = activeWhisperSnap.filterKeys { it.desertAntModel in snapshotPending }
                    )
                }
                return
            }

            activeQueue.clear()
            activeQueue.addAll(requested)
        }

        val (initialQueueSnapshot, initialPendingSnapshot, activeChunkSnapshot, activeParakeetSnapshot) = synchronized(queueLock) {
            InitialQueueSnapshot(
                queue = activeQueue.toList(),
                pending = pendingAutoEnable.toSet(),
                nemotronChunk = targetNemotronChunkSize,
                parakeetVariant = targetParakeetVariant
            )
        }
        val activeVozSnapshot = synchronized(queueLock) { targetVozVariant }
        val activeCohereSnapshot = synchronized(queueLock) { targetCohereVariant }
        val activeParakeetV3Snapshot = synchronized(queueLock) { targetParakeetV3Variant }
        val activeFluidSnapshot = synchronized(queueLock) { targetFluidSpeechVariant }
        val activeWhisperSnapshot = synchronized(queueLock) { targetWhisperVariants.toMap() }
        val initialStatusesSnapshot = synchronized(queueLock) {
            queueStatuses.clear()
            initialQueueSnapshot.forEach { model ->
                queueStatuses[model] = if (isModelVerifiedForQueue(appContext, model)) {
                    ModelQueueStatus.DONE
                } else {
                    ModelQueueStatus.QUEUED
                }
            }
            queueStatuses.toMap()
        }

        val totalBytesAll = initialQueueSnapshot.sumOf { modelTotalBytes(appContext, it) }.coerceAtLeast(1L)
        val initialDoneBytes = initialQueueSnapshot.sumOf { getCachedOrPartialBytes(appContext, it) }

        _sessionState.value = DownloadSessionState(
            isRunning = true,
            isPaused = false,
            isCompleted = false,
            activeModel = initialQueueSnapshot.firstOrNull { initialStatusesSnapshot[it] != ModelQueueStatus.DONE },
            currentModelIndex = 1,
            totalModelsInQueue = initialQueueSnapshot.size,
            overallDownloadedBytes = initialDoneBytes,
            overallTotalBytes = totalBytesAll,
            modelStatuses = initialStatusesSnapshot,
            pendingAutoEnableModels = initialPendingSnapshot,
            activeVozVariant = activeVozSnapshot.takeIf { DesertAntModel.VOZ in initialQueueSnapshot },
            pendingVozVariant = activeVozSnapshot.takeIf { DesertAntModel.VOZ in initialPendingSnapshot },
            activeNemotronChunkSize = activeChunkSnapshot.takeIf { DesertAntModel.NEMOTRON_3_5_INT8 in initialQueueSnapshot },
            pendingNemotronChunkSize = activeChunkSnapshot.takeIf { DesertAntModel.NEMOTRON_3_5_INT8 in initialPendingSnapshot },
            activeParakeetVariant = activeParakeetSnapshot.takeIf { DesertAntModel.PARAKEET_ULTRA in initialQueueSnapshot },
            pendingParakeetVariant = activeParakeetSnapshot.takeIf { DesertAntModel.PARAKEET_ULTRA in initialPendingSnapshot },
            activeCohereVariant = activeCohereSnapshot.takeIf { DesertAntModel.COHERE_TRANSCRIBE_2_NANO in initialQueueSnapshot },
            pendingCohereVariant = activeCohereSnapshot.takeIf { DesertAntModel.COHERE_TRANSCRIBE_2_NANO in initialPendingSnapshot },
            activeParakeetV3Variant = activeParakeetV3Snapshot.takeIf { DesertAntModel.PARAKEET_V3 in initialQueueSnapshot },
            pendingParakeetV3Variant = activeParakeetV3Snapshot.takeIf { DesertAntModel.PARAKEET_V3 in initialPendingSnapshot },
            activeFluidSpeechVariant = activeFluidSnapshot.takeIf { DesertAntModel.FLUID_SPEECH_PRO in initialQueueSnapshot },
            pendingFluidSpeechVariant = activeFluidSnapshot.takeIf { DesertAntModel.FLUID_SPEECH_PRO in initialPendingSnapshot },
            activeWhisperVariants = activeWhisperSnapshot.filterKeys { it.desertAntModel in initialQueueSnapshot },
            pendingWhisperVariants = activeWhisperSnapshot.filterKeys { it.desertAntModel in initialPendingSnapshot }
        )

        ModelDownloadService.start(appContext)

        val priorJob = replacedJob ?: activeJob ?: lastLaunchedJob
        val launched = scope.launch {
            val myJob = coroutineContext[Job]
            if (priorJob != null && priorJob !== myJob) {
                runCatching { priorJob.cancelAndJoin() }
            }
            val speedTracker = RollingSpeedTracker()
            try {
                val processedModels = mutableSetOf<DesertAntModel>()
                while (true) {
                    ensureActive()
                    val currentQueue = synchronized(queueLock) { activeQueue.toList() }
                    val model = currentQueue.firstOrNull { it !in processedModels } ?: break
                    val modelDisplayIndex = (currentQueue.indexOf(model) + 1).coerceAtLeast(1)
                    val mTotal = modelTotalBytes(appContext, model)

                    if (isModelVerifiedForQueue(appContext, model)) {
                        val statusSnap = synchronized(queueLock) {
                            queueStatuses[model] = ModelQueueStatus.DONE
                            queueStatuses.toMap()
                        }
                        autoEnableModelIfRequested(appContext, model)
                        processedModels.add(model)
                        updateState {
                            copy(
                                activeModel = model,
                                currentModelIndex = modelDisplayIndex,
                                totalModelsInQueue = currentQueue.size,
                                modelDownloadedBytes = mTotal,
                                modelTotalBytes = mTotal,
                                overallDownloadedBytes = computeQueueDownloadedBytes(appContext, currentQueue),
                                overallTotalBytes = currentQueue.sumOf { modelTotalBytes(appContext, it) }.coerceAtLeast(1L),
                                modelStatuses = statusSnap
                            )
                        }
                        continue
                    }

                    val downloadingSnap = synchronized(queueLock) {
                        queueStatuses[model] = ModelQueueStatus.DOWNLOADING
                        queueStatuses.toMap()
                    }
                    updateState {
                        copy(
                            activeModel = model,
                            currentModelIndex = modelDisplayIndex,
                            totalModelsInQueue = currentQueue.size,
                            modelDownloadedBytes = getCachedOrPartialBytes(appContext, model),
                            modelTotalBytes = mTotal,
                            overallDownloadedBytes = computeQueueDownloadedBytes(appContext, currentQueue),
                            overallTotalBytes = currentQueue.sumOf { modelTotalBytes(appContext, it) }.coerceAtLeast(1L),
                            statusNote = null,
                            errorMessage = null,
                            modelStatuses = downloadingSnap
                        )
                    }

                    downloadSingleModelResumable(
                        context = appContext,
                        model = model,
                        modelIndex = modelDisplayIndex,
                        speedTracker = speedTracker
                    )

                    autoEnableModelIfRequested(appContext, model)
                    processedModels.add(model)
                    val (updatedQueue, doneSnap) = synchronized(queueLock) {
                        queueStatuses[model] = ModelQueueStatus.DONE
                        activeQueue.toList() to queueStatuses.toMap()
                    }
                    updateState {
                        copy(
                            totalModelsInQueue = updatedQueue.size,
                            modelDownloadedBytes = mTotal,
                            modelTotalBytes = mTotal,
                            overallDownloadedBytes = computeQueueDownloadedBytes(appContext, updatedQueue),
                            overallTotalBytes = updatedQueue.sumOf { modelTotalBytes(appContext, it) }.coerceAtLeast(1L),
                            statusNote = null,
                            modelStatuses = doneSnap
                        )
                    }
                }

                // All models in queue downloaded & verified!
                val latestSettings = ModelSettings.load(appContext)
                ModelSettings.setOnboardingCompleted(appContext, true)
                SmartPipeline.getInstance(appContext).reloadSettings(latestSettings)

                val isOwner = synchronized(this@ModelDownloadManager) { activeJob === myJob }
                if (!isOwner) return@launch

                val (completedStatuses, remainingPending) = synchronized(queueLock) {
                    targetVozVariant = null
                    targetNemotronChunkSize = null
                    targetParakeetVariant = null
                    targetCohereVariant = null
                    targetParakeetV3Variant = null
                    targetFluidSpeechVariant = null
                    targetWhisperVariants.clear()
                    queueStatuses.toMap() to pendingAutoEnable.toSet()
                }
                updateState {
                    copy(
                        isRunning = false,
                        isPaused = false,
                        isCompleted = true,
                        speedBytesPerSec = 0L,
                        etaSeconds = 0L,
                        statusNote = "All selected models downloaded, verified, and loaded.",
                        errorMessage = null,
                        modelStatuses = completedStatuses,
                        pendingAutoEnableModels = remainingPending,
                        activeVozVariant = null,
                        pendingVozVariant = null,
                        activeNemotronChunkSize = null,
                        pendingNemotronChunkSize = null,
                        activeParakeetVariant = null,
                        pendingParakeetVariant = null,
                        activeCohereVariant = null,
                        pendingCohereVariant = null,
                        activeParakeetV3Variant = null,
                        pendingParakeetV3Variant = null,
                        activeFluidSpeechVariant = null,
                        pendingFluidSpeechVariant = null,
                        activeWhisperVariants = emptyMap(),
                        pendingWhisperVariants = emptyMap()
                    )
                }
                val callbacksToRun = synchronized(queueLock) {
                    val copy = completionCallbacks.toList()
                    completionCallbacks.clear()
                    copy
                }
                withContext(Dispatchers.Main) {
                    callbacksToRun.forEach { callback ->
                        try {
                            callback.invoke()
                        } catch (_: Throwable) {
                        }
                    }
                }
            } catch (ce: CancellationException) {
                val isOwnerOrIdle = synchronized(this@ModelDownloadManager) {
                    activeJob === myJob || activeJob == null
                }
                if (!isOwnerOrIdle) {
                    // Replaced by another queue/variant job; the newer job owns sessionState.
                    throw ce
                }
                val cancelledForDeletion = cancellingForDeletionModel
                cancellingForDeletionModel = null
                if (cancelledForDeletion != null) {
                    val cleanedStatuses = synchronized(queueLock) {
                        queueStatuses.remove(cancelledForDeletion)
                        queueStatuses.toMap()
                    }
                    updateState {
                        copy(
                            isRunning = false,
                            isPaused = false,
                            activeModel = null,
                            speedBytesPerSec = 0L,
                            etaSeconds = null,
                            statusNote = null,
                            errorMessage = null,
                            modelStatuses = cleanedStatuses,
                            activeVozVariant = null,
                            pendingVozVariant = null,
                            activeNemotronChunkSize = null,
                            pendingNemotronChunkSize = null,
                            activeParakeetVariant = null,
                            pendingParakeetVariant = null,
                            activeCohereVariant = null,
                            pendingCohereVariant = null,
                            activeParakeetV3Variant = null,
                            pendingParakeetV3Variant = null,
                            activeFluidSpeechVariant = null,
                            pendingFluidSpeechVariant = null,
                            activeWhisperVariants = emptyMap(),
                            pendingWhisperVariants = emptyMap()
                        )
                    }
                } else {
                    val pausedStatuses = synchronized(queueLock) {
                        queueStatuses.replaceAll { _, st ->
                            if (st == ModelQueueStatus.DOWNLOADING || st == ModelQueueStatus.VERIFYING) {
                                ModelQueueStatus.PAUSED
                            } else {
                                st
                            }
                        }
                        queueStatuses.toMap()
                    }
                    updateState {
                        copy(
                            isRunning = false,
                            isPaused = true,
                            speedBytesPerSec = 0L,
                            etaSeconds = null,
                            statusNote = "Download paused — progress saved on disk. Tap Resume anytime.",
                            modelStatuses = pausedStatuses
                        )
                    }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Model download failed: ${t.message}", t)
                val isOwner = synchronized(this@ModelDownloadManager) { activeJob === myJob }
                if (!isOwner) return@launch
                val active = _sessionState.value.activeModel
                val errorStatuses = synchronized(queueLock) {
                    if (active != null) {
                        queueStatuses[active] = ModelQueueStatus.ERROR
                    }
                    queueStatuses.toMap()
                }
                val message = if (t is FatalHttpException) {
                    "Download failed (${t.message}). Please try again later or pick a different variant."
                } else {
                    "Connection interrupted (${t.message ?: "Network error"}). Progress is saved — tap Resume to continue from ${DownloadSessionState.formatBytesMb(_sessionState.value.overallDownloadedBytes)}."
                }
                updateState {
                    copy(
                        isRunning = false,
                        isPaused = false,
                        speedBytesPerSec = 0L,
                        etaSeconds = null,
                        statusNote = null,
                        errorMessage = message,
                        modelStatuses = errorStatuses
                    )
                }
            } finally {
                val shouldStopService = synchronized(this@ModelDownloadManager) {
                    if (activeJob === myJob) {
                        activeJob = null
                        true
                    } else {
                        activeJob == null
                    }
                }
                if (shouldStopService) {
                    ModelDownloadService.stop(appContext)
                }
            }
        }
        activeJob = launched
        lastLaunchedJob = launched
    }

    @Synchronized
    fun pauseDownloads() {
        activeJob?.cancel()
        activeJob = null
    }

    @Volatile
    private var cancellingForDeletionModel: DesertAntModel? = null

    /**
     * Cancels any active, paused, or queued download for [model] and returns its active job
     * (if running) so callers can await clean termination before deleting files on disk.
     */
    @Synchronized
    fun cancelModelDownload(model: DesertAntModel): Job? {
        val isActiveModel = _sessionState.value.activeModel == model
        val whisperFamily = WhisperModelFamily.fromDesertAntModel(model)
        val updatedQueue = synchronized(queueLock) {
            pendingAutoEnable.remove(model)
            activeQueue.remove(model)
            queueStatuses.remove(model)
            when (model) {
                DesertAntModel.VOZ -> targetVozVariant = null
                DesertAntModel.NEMOTRON_3_5_INT8 -> targetNemotronChunkSize = null
                DesertAntModel.PARAKEET_ULTRA -> targetParakeetVariant = null
                DesertAntModel.COHERE_TRANSCRIBE_2_NANO -> targetCohereVariant = null
                DesertAntModel.PARAKEET_V3 -> targetParakeetV3Variant = null
                DesertAntModel.FLUID_SPEECH_PRO -> targetFluidSpeechVariant = null
                else -> whisperFamily?.let { targetWhisperVariants.remove(it) }
            }
            Triple(pendingAutoEnable.toSet(), activeQueue.size, queueStatuses.toMap())
        }
        val cancelledJob = if (isActiveModel) {
            cancellingForDeletionModel = model
            activeJob?.also {
                it.cancel()
                activeJob = null
            }
        } else {
            null
        }
        updateState {
            copy(
                isRunning = if (isActiveModel) false else isRunning,
                isPaused = if (isActiveModel) false else isPaused,
                activeModel = if (isActiveModel) null else activeModel,
                totalModelsInQueue = updatedQueue.second,
                pendingAutoEnableModels = updatedQueue.first,
                activeVozVariant = if (model == DesertAntModel.VOZ) null else activeVozVariant,
                pendingVozVariant = if (model == DesertAntModel.VOZ) null else pendingVozVariant,
                activeNemotronChunkSize = if (model == DesertAntModel.NEMOTRON_3_5_INT8) null else activeNemotronChunkSize,
                pendingNemotronChunkSize = if (model == DesertAntModel.NEMOTRON_3_5_INT8) null else pendingNemotronChunkSize,
                activeParakeetVariant = if (model == DesertAntModel.PARAKEET_ULTRA) null else activeParakeetVariant,
                pendingParakeetVariant = if (model == DesertAntModel.PARAKEET_ULTRA) null else pendingParakeetVariant,
                activeCohereVariant = if (model == DesertAntModel.COHERE_TRANSCRIBE_2_NANO) null else activeCohereVariant,
                pendingCohereVariant = if (model == DesertAntModel.COHERE_TRANSCRIBE_2_NANO) null else pendingCohereVariant,
                activeParakeetV3Variant = if (model == DesertAntModel.PARAKEET_V3) null else activeParakeetV3Variant,
                pendingParakeetV3Variant = if (model == DesertAntModel.PARAKEET_V3) null else pendingParakeetV3Variant,
                activeFluidSpeechVariant = if (model == DesertAntModel.FLUID_SPEECH_PRO) null else activeFluidSpeechVariant,
                pendingFluidSpeechVariant = if (model == DesertAntModel.FLUID_SPEECH_PRO) null else pendingFluidSpeechVariant,
                activeWhisperVariants = if (whisperFamily != null) activeWhisperVariants - whisperFamily else activeWhisperVariants,
                pendingWhisperVariants = if (whisperFamily != null) pendingWhisperVariants - whisperFamily else pendingWhisperVariants,
                modelStatuses = updatedQueue.third
            )
        }
        return cancelledJob
    }

    suspend fun cancelModelDownloadAndWait(model: DesertAntModel) {
        val job = cancelModelDownload(model)
        job?.join()
    }

    /**
     * Direct single-model download helper used when `DesertAntModelStorage.downloadModel` is called.
     */
    suspend fun downloadSingleModelDirect(
        context: Context,
        model: DesertAntModel,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        val (revision, artifacts) = resolveArtifacts(context, model)
            ?: throw IOException("Missing catalog specification for ${model.id}")
        val targetDir = File(DesertAntModelStorage.modelCacheRoot(context, model), revision)
        if (!targetDir.exists() && !targetDir.mkdirs() && !targetDir.exists()) {
            throw IOException("Cannot create model cache directory: ${targetDir.absolutePath}")
        }
        if (model == DesertAntModel.CLEANUP_TAGGER_V3_1 &&
            DesertAntModelStorage.areAllArtifactsVerified(targetDir, CLEANUP_TAGGER_V3_1_EXTRACTED_ARTIFACTS)
        ) {
            onProgress(1.0f)
            return@withContext
        }
        val mTotalBytes = artifacts.sumOf { it.sizeBytes }.coerceAtLeast(1L)
        var completedArtifactBytes = 0L

        for (artifact in artifacts) {
            coroutineContext.ensureActive()
            val finalFile = File(targetDir, artifact.relativePath)
            val partFile = File(targetDir, "${artifact.relativePath}.part")
            finalFile.parentFile?.mkdirs()
            partFile.parentFile?.mkdirs()

            if (finalFile.exists() && finalFile.length() == artifact.sizeBytes) {
                if (DesertAntModelStorage.isArtifactAlreadyVerified(targetDir, artifact) ||
                    verifySha256Incremental(finalFile, artifact.sha256)
                ) {
                    if (partFile.exists()) {
                        runCatching {
                            partFile.setWritable(true)
                            partFile.delete()
                        }
                    }
                    DesertAntModelStorage.markArtifactVerified(targetDir, artifact)
                    completedArtifactBytes += artifact.sizeBytes
                    onProgress((completedArtifactBytes.toFloat() / mTotalBytes.toFloat()).coerceIn(0f, 0.99f))
                    continue
                } else {
                    finalFile.delete()
                }
            }

            val urlStr = artifact.downloadUrl
                ?: "https://huggingface.co/desert-ant-labs/${model.id}/resolve/$revision/${artifact.relativePath}"
            val completedBeforeFile = completedArtifactBytes
            downloadFileWithAutoResume(
                urlStr = urlStr,
                partFile = partFile,
                expectedSize = artifact.sizeBytes,
                expectedSha256 = artifact.sha256,
                onProgress = { fileBytes, _ ->
                    val nowBytes = completedBeforeFile + fileBytes
                    onProgress((nowBytes.toFloat() / mTotalBytes.toFloat()).coerceIn(0.01f, 0.99f))
                },
                onChunkReceived = {}
            )

            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                runCatching {
                    partFile.setWritable(true)
                    partFile.delete()
                }
                if (partFile.exists()) {
                    throw IOException("Failed to clean up temporary download file: ${partFile.name}")
                }
            }
            DesertAntModelStorage.markArtifactVerified(targetDir, artifact)
            completedArtifactBytes += artifact.sizeBytes
        }

        if (model == DesertAntModel.CLEANUP_TAGGER_V3_1) {
            extractCleanupTaggerZip(
                zipFile = File(targetDir, CLEANUP_TAGGER_V3_1_ZIP_ARTIFACT.relativePath),
                targetDir = targetDir
            )
        } else {
            DesertAntModelStorage.writeModelManifestAndStamp(targetDir, artifacts)
        }
        onProgress(1.0f)
    }

    private suspend fun downloadSingleModelResumable(
        context: Context,
        model: DesertAntModel,
        modelIndex: Int,
        speedTracker: RollingSpeedTracker
    ) {
        val (revision, artifacts) = resolveArtifacts(context, model)
            ?: throw IOException("Missing catalog specification for ${model.id}")
        val targetDir = File(DesertAntModelStorage.modelCacheRoot(context, model), revision)
        if (!targetDir.exists() && !targetDir.mkdirs() && !targetDir.exists()) {
            throw IOException("Cannot create model cache directory: ${targetDir.absolutePath}")
        }
        if (model == DesertAntModel.CLEANUP_TAGGER_V3_1 &&
            DesertAntModelStorage.areAllArtifactsVerified(targetDir, CLEANUP_TAGGER_V3_1_EXTRACTED_ARTIFACTS)
        ) {
            return
        }
        if (WhisperModelFamily.fromDesertAntModel(model) != null) {
            for (legacyName in LEGACY_WHISPER_FP16_FILES) {
                runCatching { File(targetDir, legacyName).delete() }
                runCatching { File(targetDir, "$legacyName.part").delete() }
            }
        }

        val mTotalBytes = artifacts.sumOf { it.sizeBytes }
        var completedBytesInModel = 0L

        for (artifact in artifacts) {
            coroutineContext.ensureActive()
            val finalFile = File(targetDir, artifact.relativePath)
            val partFile = File(targetDir, "${artifact.relativePath}.part")
            finalFile.parentFile?.mkdirs()
            partFile.parentFile?.mkdirs()

            // Fast path: if finalFile already exists with matching size and verified stamp, skip in 0ms
            if (finalFile.exists() && finalFile.length() == artifact.sizeBytes) {
                if (DesertAntModelStorage.isArtifactAlreadyVerified(targetDir, artifact)) {
                    if (partFile.exists()) {
                        runCatching {
                            partFile.setWritable(true)
                            partFile.delete()
                        }
                    }
                    completedBytesInModel += artifact.sizeBytes
                    continue
                }
                val isValid = verifySha256Incremental(
                    file = finalFile,
                    expectedHex = artifact.sha256,
                    onVerifyProgress = { pct ->
                        updateState {
                            copy(
                                activeModel = model,
                                currentFileName = artifact.relativePath,
                                statusNote = "Verifying cached ${artifact.relativePath} ($pct%)..."
                            )
                        }
                    }
                )
                if (isValid) {
                    if (partFile.exists()) {
                        runCatching {
                            partFile.setWritable(true)
                            partFile.delete()
                        }
                    }
                    DesertAntModelStorage.markArtifactVerified(targetDir, artifact)
                    completedBytesInModel += artifact.sizeBytes
                    continue
                }
                finalFile.delete()
            }

            val urlStr = artifact.downloadUrl
                ?: "https://huggingface.co/desert-ant-labs/${model.id}/resolve/$revision/${artifact.relativePath}"
            val completedBeforeThisFile = completedBytesInModel

            var lastQueueSize = -1
            var cachedQueueCount = 1
            var cachedOtherModelsBytes = 0L
            var cachedOverallTotal = mTotalBytes.coerceAtLeast(1L)

            // Streams file AND verifies SHA-256 on-the-fly in memory (0ms post-download delay)
            downloadFileWithAutoResume(
                urlStr = urlStr,
                partFile = partFile,
                expectedSize = artifact.sizeBytes,
                expectedSha256 = artifact.sha256,
                onProgress = { fileCurrentBytes, statusHint ->
                    val currentQueueCount = synchronized(queueLock) { activeQueue.size }
                    if (currentQueueCount != lastQueueSize) {
                        val snap = synchronized(queueLock) { activeQueue.toList() }
                        lastQueueSize = snap.size
                        cachedQueueCount = snap.size.coerceAtLeast(1)
                        cachedOtherModelsBytes = snap
                            .filter { it != model }
                            .sumOf { getCachedOrPartialBytes(context, it) }
                        cachedOverallTotal = snap.sumOf { modelTotalBytes(context, it) }.coerceAtLeast(1L)
                    }
                    val modelNow = (completedBeforeThisFile + fileCurrentBytes).coerceAtMost(mTotalBytes)
                    val overallNow = (cachedOtherModelsBytes + modelNow).coerceAtMost(cachedOverallTotal)
                    val speed = speedTracker.currentSpeedBytesPerSec()
                    val remainingBytes = max(0L, cachedOverallTotal - overallNow)
                    val eta = if (speed > 0L) remainingBytes / speed else null

                    updateState {
                        copy(
                            activeModel = model,
                            currentFileName = artifact.relativePath,
                            currentModelIndex = modelIndex,
                            totalModelsInQueue = cachedQueueCount,
                            modelDownloadedBytes = modelNow,
                            modelTotalBytes = mTotalBytes,
                            overallDownloadedBytes = overallNow,
                            overallTotalBytes = cachedOverallTotal,
                            speedBytesPerSec = speed,
                            etaSeconds = eta,
                            statusNote = statusHint
                        )
                    }
                },
                onChunkReceived = { chunkBytes ->
                    speedTracker.recordBytes(chunkBytes)
                }
            )

            // Atomic rename of verified .part file -> finalFile
            if (finalFile.exists()) {
                finalFile.delete()
            }
            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                runCatching {
                    partFile.setWritable(true)
                    partFile.delete()
                }
                if (partFile.exists()) {
                    throw IOException("Failed to clean up temporary download file: ${partFile.name}")
                }
            }
            DesertAntModelStorage.markArtifactVerified(targetDir, artifact)
            completedBytesInModel += artifact.sizeBytes
            synchronized(queueLock) {
                queueStatuses[model] = ModelQueueStatus.DOWNLOADING
            }
        }

        if (model == DesertAntModel.CLEANUP_TAGGER_V3_1) {
            updateState {
                copy(
                    activeModel = model,
                    currentFileName = "cleanup_tagger_v3.int8.onnx",
                    statusNote = "Unpacking CleanupTagger V3.1..."
                )
            }
            extractCleanupTaggerZip(
                zipFile = File(targetDir, CLEANUP_TAGGER_V3_1_ZIP_ARTIFACT.relativePath),
                targetDir = targetDir
            )
        } else {
            // Write DAL1 manifest and .openflow_verified stamp
            DesertAntModelStorage.writeModelManifestAndStamp(targetDir, artifacts)
        }

        if (!isModelDownloadedForQueue(context, model)) {
            throw IOException("Post-download verification failed for ${model.displayName}")
        }
    }

    /**
     * Extracts Anomaly's `HexCleanupTagger-3-onnx.zip` archive into [targetDir] using strict
     * zip-slip validation, atomic `.tmp` writes, per-file size & SHA-256 verification, and cleanup
     * of the temporary archive.
     */
    private suspend fun extractCleanupTaggerZip(zipFile: File, targetDir: File) = withContext(Dispatchers.IO) {
        if (!zipFile.isFile) {
            throw IOException("Missing CleanupTagger zip archive at ${zipFile.absolutePath}")
        }
        val expectedByName = CLEANUP_TAGGER_V3_1_EXTRACTED_ARTIFACTS.associateBy { it.relativePath }
        val tmpFiles = mutableMapOf<String, File>()
        val extractedNames = mutableSetOf<String>()
        val targetCanonical = targetDir.canonicalPath

        try {
            ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zis ->
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    coroutineContext.ensureActive()
                    val entry = zis.nextEntry ?: break
                    val rawName = entry.name.replace('\\', '/')
                    if (entry.isDirectory || rawName.isBlank()) {
                        zis.closeEntry()
                        continue
                    }
                    if (rawName.startsWith("/") || rawName.contains("..")) {
                        throw IOException("Rejected unsafe zip entry path: $rawName")
                    }
                    val strippedName = rawName.removePrefix("cleanup-v3/").trimStart('/')
                    if (strippedName in expectedByName) {
                        val outTmp = File(targetDir, "$strippedName.tmp")
                        if (outTmp.parentFile != null && !outTmp.canonicalPath.startsWith(targetCanonical + File.separator)) {
                            throw IOException("Zip entry escapes target directory: $rawName")
                        }
                        FileOutputStream(outTmp).use { fos ->
                            while (true) {
                                coroutineContext.ensureActive()
                                val n = zis.read(buffer)
                                if (n == -1) break
                                fos.write(buffer, 0, n)
                            }
                        }
                        tmpFiles[strippedName] = outTmp
                        extractedNames.add(strippedName)
                    }
                    zis.closeEntry()
                }
            }

            if (extractedNames != expectedByName.keys) {
                val missing = expectedByName.keys - extractedNames
                throw IOException("CleanupTagger zip missing required files: $missing")
            }

            for ((name, artifact) in expectedByName) {
                val tmp = tmpFiles.getValue(name)
                if (tmp.length() != artifact.sizeBytes || !verifySha256Incremental(tmp, artifact.sha256)) {
                    throw IOException("Extracted CleanupTagger artifact failed integrity check: $name")
                }
            }

            for ((name, artifact) in expectedByName) {
                val tmp = tmpFiles.getValue(name)
                val finalFile = File(targetDir, artifact.relativePath)
                if (finalFile.exists()) finalFile.delete()
                if (!tmp.renameTo(finalFile)) {
                    tmp.copyTo(finalFile, overwrite = true)
                    tmp.delete()
                }
            }

            DesertAntModelStorage.writeModelManifestAndStamp(targetDir, CLEANUP_TAGGER_V3_1_EXTRACTED_ARTIFACTS)
            runCatching { zipFile.delete() }
            runCatching { File(targetDir, "${zipFile.name}.part").delete() }
        } catch (t: Throwable) {
            tmpFiles.values.forEach { runCatching { it.delete() } }
            throw t
        }
    }

    private class IntegrityMismatchException(message: String) : IOException(message)

    private class FatalHttpException(val code: Int, message: String) : IOException(message)

    private val FATAL_HTTP_STATUS_CODES = setOf(400, 401, 403, 404, 410)

    private val LEGACY_WHISPER_FP16_FILES = listOf(
        "encoder_model_q4f16.onnx",
        "decoder_model_merged_q4f16.onnx",
        "encoder_model_fp16.onnx",
        "decoder_model_merged_fp16.onnx"
    )

    private val REDIRECT_STATUS_CODES = setOf(
        HttpURLConnection.HTTP_MOVED_PERM, // 301
        HttpURLConnection.HTTP_MOVED_TEMP, // 302
        HttpURLConnection.HTTP_SEE_OTHER,  // 303
        307,                               // Temporary Redirect (Hugging Face non-LFS /resolve/)
        308                                // Permanent Redirect
    )

    /**
     * Opens an HTTP GET connection to [urlStr], explicitly following 301/302/303/307/308 redirects
     * (Android's built-in `HttpURLConnection` does not follow 307/308), while preserving `Range`
     * and `Accept-Encoding: identity` headers across hops.
     */
    internal fun openConnectionFollowingRedirects(
        urlStr: String,
        resumeOffset: Long,
        connectTimeoutMs: Int = CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = READ_TIMEOUT_MS,
        maxRedirects: Int = 10
    ): HttpURLConnection {
        var currentUrl = URL(urlStr)
        repeat(maxRedirects) {
            val conn = (currentUrl.openConnection() as HttpURLConnection).apply {
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                instanceFollowRedirects = false
                requestMethod = "GET"
                setRequestProperty("Accept-Encoding", "identity")
                setRequestProperty("Connection", "keep-alive")
                if (resumeOffset > 0L) {
                    setRequestProperty("Range", "bytes=$resumeOffset-")
                }
            }
            val code = conn.responseCode
            if (code in REDIRECT_STATUS_CODES) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IOException("HTTP $code redirect missing Location header for $currentUrl")
                }
                currentUrl = URL(currentUrl, location)
            } else {
                return conn
            }
        }
        throw IOException("Too many HTTP redirects (>$maxRedirects) for $urlStr")
    }

    /**
     * Downloads [urlStr] to [partFile] with HTTP Range resume and computes SHA-256 incrementally
     * on the fly as bytes arrive over the network, eliminating any post-download hashing pause.
     */
    private suspend fun downloadFileWithAutoResume(
        urlStr: String,
        partFile: File,
        expectedSize: Long,
        expectedSha256: String,
        onProgress: (Long, String?) -> Unit,
        onChunkReceived: (Int) -> Unit
    ) = withContext(Dispatchers.IO) {
        var stallAttempt = 0
        var integrityAttempt = 0
        var rangeResetAttempt = 0
        var lastEmitMs = 0L
        val digest = MessageDigest.getInstance("SHA-256")
        var hashedOffset = 0L

        while (true) {
            coroutineContext.ensureActive()
            val existingBytes = if (partFile.exists()) partFile.length() else 0L
            if (existingBytes > expectedSize) {
                partFile.delete()
                digest.reset()
                hashedOffset = 0L
            }

            val resumeOffset = if (partFile.exists()) partFile.length() else 0L

            // If resuming from a .part file saved on disk that hasn't been fed into `digest` yet,
            // catch `digest` up to `resumeOffset` with live percentage progress & cancellation support.
            if (resumeOffset < hashedOffset) {
                digest.reset()
                hashedOffset = 0L
            }
            if (resumeOffset > hashedOffset) {
                hashedOffset = catchUpDigestToOffset(
                    file = partFile,
                    digest = digest,
                    fromOffset = hashedOffset,
                    toOffset = resumeOffset,
                    onVerifyProgress = { pct ->
                        onProgress(resumeOffset, "Verifying saved progress ($pct%)...")
                    }
                )
            }

            if (resumeOffset == expectedSize && expectedSize > 0L) {
                val actualHex = digest.digest().joinToString("") { "%02x".format(it) }
                if (actualHex.equals(expectedSha256, ignoreCase = true)) {
                    onProgress(expectedSize, null)
                    return@withContext
                } else {
                    integrityAttempt++
                    partFile.delete()
                    digest.reset()
                    hashedOffset = 0L
                    if (integrityAttempt > MAX_INTEGRITY_RETRIES) {
                        throw IntegrityMismatchException("SHA-256 integrity mismatch for ${partFile.name}")
                    }
                    Log.w(
                        TAG,
                        "Existing .part file failed SHA-256 check (attempt $integrityAttempt/$MAX_INTEGRITY_RETRIES); restarting download of ${partFile.name}"
                    )
                    continue
                }
            }

            val connRef = AtomicReference<HttpURLConnection?>(null)
            val cancelHandle = coroutineContext[Job]?.invokeOnCompletion {
                connRef.getAndSet(null)?.let { c ->
                    Thread { runCatching { c.disconnect() } }.start()
                }
            }
            var bytesReadThisConnection = 0L

            try {
                if (resumeOffset > 0L && stallAttempt == 0) {
                    onProgress(
                        resumeOffset,
                        "Resuming from ${DownloadSessionState.formatBytesMb(resumeOffset)}..."
                    )
                }

                val connection = openConnectionFollowingRedirects(
                    urlStr = urlStr,
                    resumeOffset = resumeOffset
                )
                connRef.set(connection)

                val responseCode = connection.responseCode
                if (responseCode == 416) {
                    partFile.delete()
                    digest.reset()
                    hashedOffset = 0L
                    rangeResetAttempt++
                    if (resumeOffset == 0L || rangeResetAttempt > 1) {
                        throw FatalHttpException(416, "HTTP 416 Range Not Satisfiable for ${partFile.name}")
                    }
                    Log.w(TAG, "HTTP 416 for ${partFile.name} at offset $resumeOffset; resetting .part and retrying from 0")
                    continue
                }
                if (responseCode in FATAL_HTTP_STATUS_CODES) {
                    throw FatalHttpException(responseCode, "HTTP $responseCode from server")
                }
                val isPartial = responseCode == HttpURLConnection.HTTP_PARTIAL
                val isOk = responseCode == HttpURLConnection.HTTP_OK

                if (!isPartial && !isOk) {
                    throw IOException("HTTP $responseCode from server")
                }
                if (isPartial && resumeOffset > 0L) {
                    val contentRange = connection.getHeaderField("Content-Range")?.trim()
                    if (contentRange == null || !contentRange.startsWith("bytes $resumeOffset-")) {
                        partFile.delete()
                        digest.reset()
                        hashedOffset = 0L
                        throw IOException("Unexpected Content-Range header '$contentRange' for offset $resumeOffset")
                    }
                }

                val startOffset = if (isPartial) resumeOffset else 0L
                RandomAccessFile(partFile, "rw").use { raf ->
                    if (!isPartial && resumeOffset > 0L) {
                        raf.setLength(0L)
                        digest.reset()
                        hashedOffset = 0L
                    }
                    raf.seek(startOffset)

                    connection.inputStream.use { input ->
                        // 128 KB streaming buffer for high throughput and instant L1-cached SHA-256 updates
                        val buffer = ByteArray(128 * 1024)
                        var currentSize = startOffset

                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            raf.write(buffer, 0, read)
                            if (hashedOffset == currentSize) {
                                digest.update(buffer, 0, read)
                                hashedOffset += read
                            }
                            currentSize += read
                            bytesReadThisConnection += read
                            onChunkReceived(read)

                            // Reset stall counter whenever at least 64 KB of forward progress was made
                            if (bytesReadThisConnection >= 64 * 1024L) {
                                stallAttempt = 0
                            }

                            val now = SystemClock.elapsedRealtime()
                            if (now - lastEmitMs >= 120L || currentSize >= expectedSize) {
                                lastEmitMs = now
                                onProgress(currentSize, null)
                            }
                        }
                    }
                }

                val finalLength = partFile.length()
                if (finalLength == expectedSize) {
                    if (hashedOffset < finalLength) {
                        hashedOffset = catchUpDigestToOffset(
                            file = partFile,
                            digest = digest,
                            fromOffset = hashedOffset,
                            toOffset = finalLength,
                            onVerifyProgress = { pct ->
                                onProgress(finalLength, "Finalizing SHA-256 check ($pct%)...")
                            }
                        )
                    }
                    val actualHex = digest.digest().joinToString("") { "%02x".format(it) }
                    if (!actualHex.equals(expectedSha256, ignoreCase = true)) {
                        integrityAttempt++
                        partFile.delete()
                        digest.reset()
                        hashedOffset = 0L
                        if (integrityAttempt > MAX_INTEGRITY_RETRIES) {
                            throw IntegrityMismatchException("SHA-256 integrity mismatch for ${partFile.name}")
                        }
                        throw IOException("SHA-256 integrity mismatch for ${partFile.name} (retry $integrityAttempt/$MAX_INTEGRITY_RETRIES)")
                    }
                    onProgress(finalLength, null)
                    return@withContext
                } else {
                    throw IOException("Incomplete stream ($finalLength / $expectedSize bytes)")
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ie: IntegrityMismatchException) {
                throw ie
            } catch (fe: FatalHttpException) {
                throw fe
            } catch (e: Exception) {
                coroutineContext.ensureActive()
                stallAttempt++
                if (stallAttempt > MAX_STALL_RETRIES) {
                    throw e
                }
                val backoffMs = min(15_000L, 1_500L * stallAttempt)
                val currentSaved = if (partFile.exists()) partFile.length() else 0L
                Log.w(
                    TAG,
                    "Slow/interrupted connection on $urlStr (saved=$currentSaved bytes, retry $stallAttempt/$MAX_STALL_RETRIES in ${backoffMs}ms): ${e.message}"
                )
                onProgress(
                    currentSaved,
                    "Slow connection — auto-resuming from ${DownloadSessionState.formatBytesMb(currentSaved)} (retry $stallAttempt/$MAX_STALL_RETRIES)..."
                )
                delay(backoffMs)
            } finally {
                cancelHandle?.dispose()
                connRef.getAndSet(null)?.disconnect()
            }
        }
    }

    private suspend fun catchUpDigestToOffset(
        file: File,
        digest: MessageDigest,
        fromOffset: Long,
        toOffset: Long,
        onVerifyProgress: ((Int) -> Unit)? = null
    ): Long = withContext(Dispatchers.IO) {
        if (toOffset <= fromOffset || !file.exists()) return@withContext fromOffset
        val totalToHash = (toOffset - fromOffset).coerceAtLeast(1L)
        var current = fromOffset
        var lastEmitMs = 0L
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(fromOffset)
            val buf = ByteArray(256 * 1024)
            while (current < toOffset) {
                coroutineContext.ensureActive()
                val toRead = min(buf.size.toLong(), toOffset - current).toInt()
                val r = raf.read(buf, 0, toRead)
                if (r <= 0) break
                digest.update(buf, 0, r)
                current += r
                val now = System.nanoTime() / 1_000_000L
                if (onVerifyProgress != null && (now - lastEmitMs >= 150L || current >= toOffset)) {
                    lastEmitMs = now
                    val pct = (((current - fromOffset) * 100L) / totalToHash).toInt().coerceIn(0, 100)
                    onVerifyProgress(pct)
                }
            }
        }
        current
    }

    /**
     * Cancellable, progress-reporting SHA-256 verifier using a 256 KB buffer.
     */
    suspend fun verifySha256Incremental(
        file: File,
        expectedHex: String,
        onVerifyProgress: ((Int) -> Unit)? = null
    ): Boolean = withContext(Dispatchers.IO) {
        if (!file.exists() || !file.isFile) return@withContext false
        val totalLen = file.length()
        if (totalLen <= 0L) return@withContext false
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            catchUpDigestToOffset(
                file = file,
                digest = digest,
                fromOffset = 0L,
                toOffset = totalLen,
                onVerifyProgress = onVerifyProgress
            )
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            actual.equals(expectedHex, ignoreCase = true)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            false
        }
    }

    private fun computeQueueDownloadedBytes(context: Context, queue: List<DesertAntModel>): Long {
        return queue.sumOf { getCachedOrPartialBytes(context, it) }
    }

    private data class InitialQueueSnapshot(
        val queue: List<DesertAntModel>,
        val pending: Set<DesertAntModel>,
        val nemotronChunk: NemotronChunkSize?,
        val parakeetVariant: ParakeetUltraVariant?
    )

    private inline fun updateState(transform: DownloadSessionState.() -> DownloadSessionState) {
        _sessionState.value = _sessionState.value.transform()
    }

    /**
     * Sliding 4-second window speed tracker for smooth speed & ETA calculation on slow or bursty links.
     */
    private class RollingSpeedTracker {
        private val samples = ArrayDeque<Pair<Long, Long>>() // (timestampMs, cumulativeBytes)
        private var totalBytesRecorded = 0L

        @Synchronized
        fun recordBytes(count: Int) {
            val now = SystemClock.elapsedRealtime()
            totalBytesRecorded += count
            samples.addLast(now to totalBytesRecorded)
            pruneOld(now)
        }

        @Synchronized
        fun currentSpeedBytesPerSec(): Long {
            val now = SystemClock.elapsedRealtime()
            pruneOld(now)
            if (samples.size < 2) return 0L
            val oldest = samples.first()
            val newest = samples.last()
            val dtMs = newest.first - oldest.first
            val dBytes = newest.second - oldest.second
            if (dtMs <= 100L || dBytes <= 0L) return 0L
            return (dBytes * 1000L) / dtMs
        }

        private fun pruneOld(nowMs: Long) {
            while (samples.size > 2 && nowMs - samples.first().first > 4_000L) {
                samples.removeFirst()
            }
        }
    }
}

/**
 * Foreground service that keeps model downloads running when the user switches apps or locks the screen,
 * displaying real-time progress, speed, and ETA in a system notification.
 */
class ModelDownloadService : Service() {

    companion object {
        private const val CHANNEL_ID = "openflow_model_download_channel"
        private const val NOTIFICATION_ID = 1002

        fun start(context: Context) {
            val appContext = context.applicationContext
            val intent = Intent(appContext, ModelDownloadService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    appContext.startForegroundService(intent)
                } else {
                    appContext.startService(intent)
                }
            } catch (_: Exception) {
            }
        }

        fun stop(context: Context) {
            val appContext = context.applicationContext
            try {
                appContext.stopService(Intent(appContext, ModelDownloadService::class.java))
            } catch (_: Exception) {
            }
        }
    }

    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastNotifyElapsedMs: Long = 0L
    private var lastNotifiedModel: DesertAntModel? = null
    private var lastNotifiedNote: String? = null
    private var lastNotifiedRunning: Boolean? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        acquireWakeLock()
        startForegroundCompat(buildNotification(ModelDownloadManager.sessionState.value))

        serviceScope.launch {
            ModelDownloadManager.sessionState.collect { state ->
                if (!state.isRunning) {
                    lastNotifiedRunning = false
                    stopSelf()
                } else {
                    val now = SystemClock.elapsedRealtime()
                    val importantChange = state.activeModel != lastNotifiedModel ||
                        state.statusNote != lastNotifiedNote ||
                        state.isRunning != lastNotifiedRunning
                    if (importantChange || now - lastNotifyElapsedMs >= 500L) {
                        lastNotifyElapsedMs = now
                        lastNotifiedModel = state.activeModel
                        lastNotifiedNote = state.statusNote
                        lastNotifiedRunning = state.isRunning
                        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                        nm.notify(NOTIFICATION_ID, buildNotification(state))
                    }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundCompat(buildNotification(ModelDownloadManager.sessionState.value))
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        ModelDownloadManager.pauseDownloads()
        stopSelf(startId)
        super.onTimeout(startId, fgsType)
    }

    override fun onDestroy() {
        releaseWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startForegroundCompat(notification: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (_: Exception) {
        }
    }

    private fun buildNotification(state: DownloadSessionState): Notification {
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val percent = (state.overallProgress * 100f).roundToInt()
        val modelName = state.activeModel?.shortLabel ?: "Models"
        val title = "Downloading $modelName ($percent%) — ${state.formattedOverallBytes}"
        val subtitle = state.statusNote ?: "${state.formattedSpeed} • ${state.formattedEta}"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setProgress(1000, (state.overallProgress * 1000f).roundToInt().coerceIn(0, 1000), false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pendingIntent)
            .build()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Speech Model Downloads",
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun acquireWakeLock() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "OpenFlow::ModelDownloadWakeLock"
            ).apply {
                setReferenceCounted(false)
                acquire(2 * 60 * 60 * 1000L) // Max 2 hours safety cap for very slow connections
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.let {
                if (it.isHeld) it.release()
            }
            wakeLock = null
        } catch (_: Exception) {
        }
    }
}
