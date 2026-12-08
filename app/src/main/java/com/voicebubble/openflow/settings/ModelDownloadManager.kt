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
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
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
    val activeNemotronChunkSize: NemotronChunkSize? = null,
    val pendingNemotronChunkSize: NemotronChunkSize? = null,
    val activeParakeetVariant: ParakeetUltraVariant? = null,
    val pendingParakeetVariant: ParakeetUltraVariant? = null,
    val activeCohereVariant: CohereTranscribeVariant? = null,
    val pendingCohereVariant: CohereTranscribeVariant? = null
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
        downloadUrl = "https://huggingface.co/Masterx/cohere-transcribe-2.0-nano-ONNX/resolve/main/tokenizer.json"
    )
    private val COHERE_INT8_ENCODER_GRAPH = ModelFileArtifact(
        relativePath = "encoder_model_int8.onnx",
        sizeBytes = 1_653_432L,
        sha256 = "b9759b08bc4b4a1d330802d99f7447ba1d993cefa83fbbfc3d901f53c789b965",
        downloadUrl = "https://huggingface.co/Masterx/cohere-transcribe-2.0-nano-ONNX/resolve/main/onnx/encoder_model_int8.onnx"
    )
    private val COHERE_INT8_ENCODER_DATA = ModelFileArtifact(
        relativePath = "encoder_model_int8.onnx_data",
        sizeBytes = 496_539_648L,
        sha256 = "058aae3ee693e8ad2bcf0bd30bc1cb2310c47517ca9377229ce1675641b3657f",
        downloadUrl = "https://huggingface.co/Masterx/cohere-transcribe-2.0-nano-ONNX/resolve/main/onnx/encoder_model_int8.onnx_data"
    )
    private val COHERE_INT8_DECODER_GRAPH = ModelFileArtifact(
        relativePath = "decoder_model_merged_int8.onnx",
        sizeBytes = 236_510L,
        sha256 = "a21fae3aa729aa88b70c08ff5542fdd88a033f7f88f78b1ccfd6646b959a49e7",
        downloadUrl = "https://huggingface.co/Masterx/cohere-transcribe-2.0-nano-ONNX/resolve/main/onnx/decoder_model_merged_int8.onnx"
    )
    private val COHERE_INT8_DECODER_DATA = ModelFileArtifact(
        relativePath = "decoder_model_merged_int8.onnx_data",
        sizeBytes = 142_659_584L,
        sha256 = "71b41f9a8fc277cb8a7b84960341ade869e37b64f9707d37a914aab3163d3ae6",
        downloadUrl = "https://huggingface.co/Masterx/cohere-transcribe-2.0-nano-ONNX/resolve/main/onnx/decoder_model_merged_int8.onnx_data"
    )
    private val COHERE_W4A8_ENCODER_GRAPH = ModelFileArtifact(
        relativePath = "encoder/model.onnx",
        sizeBytes = 525_638L,
        sha256 = "843be8dcae072d316b6f6bbe3fe2f11ecf5c61db4d467d23479d3a155478d364",
        downloadUrl = "https://huggingface.co/melser/cohere-transcribe-2.0-nano-onnx/resolve/main/encoder/model.onnx"
    )
    private val COHERE_W4A8_ENCODER_DATA = ModelFileArtifact(
        relativePath = "encoder/model.onnx.data",
        sizeBytes = 369_399_808L,
        sha256 = "8447360f0ff3d0996b83f4864ff0e4a01649c5e06225a7fa4a8b222d72f22870",
        downloadUrl = "https://huggingface.co/melser/cohere-transcribe-2.0-nano-onnx/resolve/main/encoder/model.onnx.data"
    )
    private val COHERE_W4A8_CACHE_GRAPH = ModelFileArtifact(
        relativePath = "cache_init/model.onnx",
        sizeBytes = 13_286L,
        sha256 = "32736cb129c7929aa5b2e37ae864981eff86832c7e66c1f39ed1c873d48e0f15",
        downloadUrl = "https://huggingface.co/melser/cohere-transcribe-2.0-nano-onnx/resolve/main/cache_init/model.onnx"
    )
    private val COHERE_W4A8_CACHE_DATA = ModelFileArtifact(
        relativePath = "cache_init/model.onnx.data",
        sizeBytes = 5_734_400L,
        sha256 = "d9b3bc0ec71c2166733d0c6bf0bd11cdbf305ea2d50c0f1c997e2ae6b8d1a438",
        downloadUrl = "https://huggingface.co/melser/cohere-transcribe-2.0-nano-onnx/resolve/main/cache_init/model.onnx.data"
    )
    private val COHERE_W4A8_DECODER_GRAPH = ModelFileArtifact(
        relativePath = "decoder/model.onnx",
        sizeBytes = 81_613L,
        sha256 = "217598cecc5bd27cfea934d73c6985d8e603d95500629db2e4116bbcd30f8ca4",
        downloadUrl = "https://huggingface.co/melser/cohere-transcribe-2.0-nano-onnx/resolve/main/decoder/model.onnx"
    )
    private val COHERE_W4A8_DECODER_DATA = ModelFileArtifact(
        relativePath = "decoder/model.onnx.data",
        sizeBytes = 103_862_272L,
        sha256 = "d920308c540eda9bbd5b704ceb0abfc4bc89c8621c86903418baf24c3a786369",
        downloadUrl = "https://huggingface.co/melser/cohere-transcribe-2.0-nano-onnx/resolve/main/decoder/model.onnx.data"
    )
    private val COHERE_W4A8_FRONTEND = ModelFileArtifact(
        relativePath = "frontend.f32",
        sizeBytes = 133_184L,
        sha256 = "9146ac7cbdcc9daa9d28e4ef7ee9959b44a6990a30e8af2698ead4ab49176f9f",
        downloadUrl = "https://huggingface.co/melser/cohere-transcribe-2.0-nano-onnx/resolve/main/frontend.f32"
    )
    private val COHERE_FP16_ENCODER_GRAPH = ModelFileArtifact(
        relativePath = "encoder_model_fp16.onnx",
        sizeBytes = 959_736L,
        sha256 = "b2ea3019521d6f700d7ef1365d6962e097a1ae84bd0d6a77a1847efd63167168",
        downloadUrl = "https://huggingface.co/Masterx/cohere-transcribe-2.0-nano-ONNX/resolve/main/onnx/encoder_model_fp16.onnx"
    )
    private val COHERE_FP16_ENCODER_DATA = ModelFileArtifact(
        relativePath = "encoder_model_fp16.onnx_data",
        sizeBytes = 733_889_024L,
        sha256 = "86f4cf1b42cc3f48e15e2222b2970386d4e6a4709f890c75843196951add1d65",
        downloadUrl = "https://huggingface.co/Masterx/cohere-transcribe-2.0-nano-ONNX/resolve/main/onnx/encoder_model_fp16.onnx_data"
    )
    private val COHERE_FP16_DECODER_GRAPH = ModelFileArtifact(
        relativePath = "decoder_model_merged_fp16.onnx",
        sizeBytes = 139_239L,
        sha256 = "98c1abff815b8a6084a89d6d5101e496f3df136dc3403b6e2935aa6be72b4822",
        downloadUrl = "https://huggingface.co/Masterx/cohere-transcribe-2.0-nano-ONNX/resolve/main/onnx/decoder_model_merged_fp16.onnx"
    )
    private val COHERE_FP16_DECODER_DATA = ModelFileArtifact(
        relativePath = "decoder_model_merged_fp16.onnx_data",
        sizeBytes = 369_152_000L,
        sha256 = "20f1f5dbfc215309aa828423591c9ee5c25bde79bcc75982d65c581af9b4de35",
        downloadUrl = "https://huggingface.co/Masterx/cohere-transcribe-2.0-nano-ONNX/resolve/main/onnx/decoder_model_merged_fp16.onnx_data"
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

    val MODEL_SPECS: Map<DesertAntModel, Pair<String, List<ModelFileArtifact>>> = mapOf(
        DesertAntModel.EAR to (
            "v0.2.0" to listOf(
                ModelFileArtifact(
                    relativePath = "ear.tflite",
                    sizeBytes = 10_671_552L,
                    sha256 = "a19b43892abe53afba50122a861b10fd76f312a5027a5c659b0738081135feeb"
                ),
                ModelFileArtifact(
                    relativePath = "languages.json",
                    sizeBytes = 628L,
                    sha256 = "0a08f30dec26ad25730a1fa9375a5d693f5a159032d0cd7818007b7dbc3eae18"
                ),
                ModelFileArtifact(
                    relativePath = "ear_meta.json",
                    sizeBytes = 2_190L,
                    sha256 = "538d66c747024d4ef2ae33aef273817c7baea21171430fef0c2713a66bb6af18"
                ),
                ModelFileArtifact(
                    relativePath = "mel_filters.f32",
                    sizeBytes = 64_328L,
                    sha256 = "a3099fcba1a7f30f229b230011146ea0140db8de4f467b44aaa5de70bcc0f325"
                )
            )
            ),
        DesertAntModel.VOZ to (
            "v0.4.0" to listOf(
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
                    relativePath = "S1-mini_int8.litertlm",
                    sizeBytes = 688_157_792L,
                    sha256 = "94828f0da7774e36acaedf36bfbc54ec9d81a3076ea10ed3c5e45f4ccbdb94e5",
                    downloadUrl = "https://huggingface.co/mlboydaisuke/S1-mini-LiteRT/resolve/07df10676268ec741cae4b7164d49ecb73bf9556/S1-mini_int8.litertlm"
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
            "v1.0.0" to listOf(
                ModelFileArtifact(
                    relativePath = "gemma-4-E2B-it.litertlm",
                    sizeBytes = 2_588_147_712L,
                    sha256 = "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c",
                    downloadUrl = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm"
                )
            )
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
            )
    )

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var activeJob: Job? = null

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
        nemotronChunkOverride: NemotronChunkSize? = null,
        parakeetVariantOverride: ParakeetUltraVariant? = null,
        cohereVariantOverride: CohereTranscribeVariant? = null
    ): Pair<String, List<ModelFileArtifact>>? {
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
        return MODEL_SPECS[model]
    }

    private fun isModelVerifiedForQueue(context: Context, model: DesertAntModel): Boolean {
        return when (model) {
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
            else -> DesertAntModelStorage.isModelVerified(context, model)
        }
    }

    private fun isModelDownloadedForQueue(context: Context, model: DesertAntModel): Boolean {
        return when (model) {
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
            else -> DesertAntModelStorage.isModelDownloaded(context, model)
        }
    }

    /**
     * Returns how many bytes of [model] are already present on disk (including partial `.part` files),
     * enabling instant UI display of resumable progress.
     */
    fun getCachedOrPartialBytes(context: Context, model: DesertAntModel): Long {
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
    private val pendingAutoEnable = mutableSetOf<DesertAntModel>()
    private val completionCallbacks = mutableListOf<() -> Unit>()
    private var targetNemotronChunkSize: NemotronChunkSize? = null
    private var targetParakeetVariant: ParakeetUltraVariant? = null
    private var targetCohereVariant: CohereTranscribeVariant? = null
    @Volatile
    private var replacingSubvariantJob: Boolean = false

    /**
     * Cancels a pending auto-enable request for [model] if the user turns the toggle back off
     * before its download finishes.
     */
    fun cancelAutoEnable(model: DesertAntModel) {
        val snapshotPending = synchronized(queueLock) {
            pendingAutoEnable.remove(model)
            if (model == DesertAntModel.NEMOTRON_3_5_INT8) {
                targetNemotronChunkSize = null
            } else if (model == DesertAntModel.PARAKEET_ULTRA) {
                targetParakeetVariant = null
            } else if (model == DesertAntModel.COHERE_TRANSCRIBE_2_NANO) {
                targetCohereVariant = null
            }
            pendingAutoEnable.toSet()
        }
        updateState {
            copy(
                pendingAutoEnableModels = snapshotPending,
                pendingNemotronChunkSize = if (model == DesertAntModel.NEMOTRON_3_5_INT8) null else pendingNemotronChunkSize,
                pendingParakeetVariant = if (model == DesertAntModel.PARAKEET_ULTRA) null else pendingParakeetVariant,
                pendingCohereVariant = if (model == DesertAntModel.COHERE_TRANSCRIBE_2_NANO) null else pendingCohereVariant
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
            copy(pendingAutoEnableModels = snapshotPending)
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
        if (shouldEnable && isModelDownloadedForQueue(context, model)) {
            val current = ModelSettings.load(context)
            val updated = when {
                model == DesertAntModel.EAR -> current.copy(earEnabled = true)
                model.isPunctuationModel -> {
                    val punctChoice = PunctuationModelChoice.fromDesertAntModel(model) ?: current.selectedPunctModel
                    current.copy(punctEnabled = true, selectedPunctModel = punctChoice)
                }
                model == DesertAntModel.NEMOTRON_3_5_INT8 -> current.copy(
                    nemotronLiveModeEnabled = true,
                    parakeetUltraModeEnabled = false,
                    cohereTranscribeModeEnabled = false,
                    parakeetReduxModeEnabled = false,
                    nemotronChunkSize = nemotronChunk ?: current.nemotronChunkSize
                )
                model == DesertAntModel.PARAKEET_ULTRA -> current.copy(
                    parakeetUltraModeEnabled = true,
                    nemotronLiveModeEnabled = false,
                    cohereTranscribeModeEnabled = false,
                    parakeetReduxModeEnabled = false,
                    parakeetUltraVariant = parakeetVariant ?: current.parakeetUltraVariant
                )
                model == DesertAntModel.COHERE_TRANSCRIBE_2_NANO -> current.copy(
                    cohereTranscribeModeEnabled = true,
                    nemotronLiveModeEnabled = false,
                    parakeetUltraModeEnabled = false,
                    parakeetReduxModeEnabled = false,
                    cohereTranscribeVariant = cohereVariant ?: current.cohereTranscribeVariant
                )
                model == DesertAntModel.PARAKEET_REDUX -> current.copy(
                    parakeetReduxModeEnabled = true,
                    nemotronLiveModeEnabled = false,
                    parakeetUltraModeEnabled = false,
                    cohereTranscribeModeEnabled = false
                )
                model.isLlmModel -> {
                    val llmChoice = LlmModelChoice.fromDesertAntModel(model) ?: current.selectedLlmModel
                    val nextDisableThinking = if (llmChoice != current.selectedLlmModel) {
                        llmChoice.defaultDisableThinking
                    } else {
                        current.gemmaDisableThinking
                    }
                    current.copy(
                        gemmaEnabled = true,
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
            if (model == DesertAntModel.NEMOTRON_3_5_INT8) {
                targetNemotronChunkSize = null
            } else if (model == DesertAntModel.PARAKEET_ULTRA) {
                targetParakeetVariant = null
            } else if (model == DesertAntModel.COHERE_TRANSCRIBE_2_NANO) {
                targetCohereVariant = null
            }
            Triple(
                pendingAutoEnable.toSet(),
                if (DesertAntModel.NEMOTRON_3_5_INT8 in pendingAutoEnable) targetNemotronChunkSize else null,
                if (DesertAntModel.PARAKEET_ULTRA in pendingAutoEnable) targetParakeetVariant else null
            )
        }
        val remainingCohereVariant = synchronized(queueLock) {
            if (DesertAntModel.COHERE_TRANSCRIBE_2_NANO in pendingAutoEnable) targetCohereVariant else null
        }
        updateState {
            copy(
                pendingAutoEnableModels = remainingPending,
                pendingNemotronChunkSize = remainingNemotronChunk,
                pendingParakeetVariant = remainingParakeetVariant,
                pendingCohereVariant = remainingCohereVariant
            )
        }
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
            replacingSubvariantJob = true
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
            replacingSubvariantJob = true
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
            replacingSubvariantJob = true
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
            replacedJob = null,
            forcedNemotronChunk = null,
            forcedParakeetVariant = null,
            forcedCohereVariant = null
        )
    }

    @Synchronized
    private fun startQueueInternal(
        context: Context,
        models: List<DesertAntModel>,
        autoEnableOnComplete: Boolean,
        onAllCompleted: (() -> Unit)?,
        replacedJob: Job?,
        forcedNemotronChunk: NemotronChunkSize? = null,
        forcedParakeetVariant: ParakeetUltraVariant? = null,
        forcedCohereVariant: CohereTranscribeVariant? = null
    ) {
        val appContext = context.applicationContext
        val requested = models.distinct()
        if (requested.isEmpty()) return

        synchronized(queueLock) {
            if (forcedNemotronChunk != null) {
                targetNemotronChunkSize = forcedNemotronChunk
            } else if (DesertAntModel.NEMOTRON_3_5_INT8 in requested && targetNemotronChunkSize == null) {
                targetNemotronChunkSize = ModelSettings.load(appContext).nemotronChunkSize
            }
            if (forcedParakeetVariant != null) {
                targetParakeetVariant = forcedParakeetVariant
            } else if (DesertAntModel.PARAKEET_ULTRA in requested && targetParakeetVariant == null) {
                targetParakeetVariant = ModelSettings.load(appContext).parakeetUltraVariant
            }
            if (forcedCohereVariant != null) {
                targetCohereVariant = forcedCohereVariant
            } else if (DesertAntModel.COHERE_TRANSCRIBE_2_NANO in requested && targetCohereVariant == null) {
                targetCohereVariant = ModelSettings.load(appContext).cohereTranscribeVariant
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
                val currentStatuses = _sessionState.value.modelStatuses.toMutableMap()
                for (m in requested) {
                    if (m !in activeQueue) {
                        activeQueue.add(m)
                        currentStatuses[m] = if (isModelVerifiedForQueue(appContext, m)) {
                            ModelQueueStatus.DONE
                        } else {
                            ModelQueueStatus.QUEUED
                        }
                    }
                }
                val snapshotQueue = activeQueue.toList()
                val snapshotPending = pendingAutoEnable.toSet()
                val newTotalBytes = snapshotQueue.sumOf { modelTotalBytes(appContext, it) }.coerceAtLeast(1L)
                val newDoneBytes = computeQueueDownloadedBytes(appContext, snapshotQueue)
                val activeChunkSnap = targetNemotronChunkSize
                val activeParakeetSnap = targetParakeetVariant
                val activeCohereSnap = targetCohereVariant
                updateState {
                    copy(
                        totalModelsInQueue = snapshotQueue.size,
                        overallDownloadedBytes = newDoneBytes,
                        overallTotalBytes = newTotalBytes,
                        modelStatuses = currentStatuses.toMap(),
                        pendingAutoEnableModels = snapshotPending,
                        activeNemotronChunkSize = if (DesertAntModel.NEMOTRON_3_5_INT8 in snapshotQueue) activeChunkSnap else activeNemotronChunkSize,
                        pendingNemotronChunkSize = if (DesertAntModel.NEMOTRON_3_5_INT8 in snapshotPending) activeChunkSnap else pendingNemotronChunkSize,
                        activeParakeetVariant = if (DesertAntModel.PARAKEET_ULTRA in snapshotQueue) activeParakeetSnap else activeParakeetVariant,
                        pendingParakeetVariant = if (DesertAntModel.PARAKEET_ULTRA in snapshotPending) activeParakeetSnap else pendingParakeetVariant,
                        activeCohereVariant = if (DesertAntModel.COHERE_TRANSCRIBE_2_NANO in snapshotQueue) activeCohereSnap else activeCohereVariant,
                        pendingCohereVariant = if (DesertAntModel.COHERE_TRANSCRIBE_2_NANO in snapshotPending) activeCohereSnap else pendingCohereVariant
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
        val activeCohereSnapshot = synchronized(queueLock) { targetCohereVariant }
        val initialStatuses = initialQueueSnapshot.associateWith { model ->
            if (isModelVerifiedForQueue(appContext, model)) {
                ModelQueueStatus.DONE
            } else {
                ModelQueueStatus.QUEUED
            }
        }.toMutableMap()

        val totalBytesAll = initialQueueSnapshot.sumOf { modelTotalBytes(appContext, it) }.coerceAtLeast(1L)
        val initialDoneBytes = initialQueueSnapshot.sumOf { getCachedOrPartialBytes(appContext, it) }

        _sessionState.value = DownloadSessionState(
            isRunning = true,
            isPaused = false,
            isCompleted = false,
            activeModel = initialQueueSnapshot.firstOrNull { initialStatuses[it] != ModelQueueStatus.DONE },
            currentModelIndex = 1,
            totalModelsInQueue = initialQueueSnapshot.size,
            overallDownloadedBytes = initialDoneBytes,
            overallTotalBytes = totalBytesAll,
            modelStatuses = initialStatuses.toMap(),
            pendingAutoEnableModels = initialPendingSnapshot,
            activeNemotronChunkSize = activeChunkSnapshot.takeIf { DesertAntModel.NEMOTRON_3_5_INT8 in initialQueueSnapshot },
            pendingNemotronChunkSize = activeChunkSnapshot.takeIf { DesertAntModel.NEMOTRON_3_5_INT8 in initialPendingSnapshot },
            activeParakeetVariant = activeParakeetSnapshot.takeIf { DesertAntModel.PARAKEET_ULTRA in initialQueueSnapshot },
            pendingParakeetVariant = activeParakeetSnapshot.takeIf { DesertAntModel.PARAKEET_ULTRA in initialPendingSnapshot },
            activeCohereVariant = activeCohereSnapshot.takeIf { DesertAntModel.COHERE_TRANSCRIBE_2_NANO in initialQueueSnapshot },
            pendingCohereVariant = activeCohereSnapshot.takeIf { DesertAntModel.COHERE_TRANSCRIBE_2_NANO in initialPendingSnapshot }
        )

        ModelDownloadService.start(appContext)

        activeJob = scope.launch {
            if (replacedJob != null) {
                runCatching { replacedJob.cancelAndJoin() }
                replacingSubvariantJob = false
            }
            val speedTracker = RollingSpeedTracker()
            try {
                var idx = 0
                while (true) {
                    ensureActive()
                    val currentQueue = synchronized(queueLock) { activeQueue.toList() }
                    if (idx >= currentQueue.size) break
                    val model = currentQueue[idx]
                    val mTotal = modelTotalBytes(appContext, model)

                    if (isModelVerifiedForQueue(appContext, model)) {
                        initialStatuses[model] = ModelQueueStatus.DONE
                        autoEnableModelIfRequested(appContext, model)
                        updateState {
                            copy(
                                activeModel = model,
                                currentModelIndex = idx + 1,
                                totalModelsInQueue = currentQueue.size,
                                modelDownloadedBytes = mTotal,
                                modelTotalBytes = mTotal,
                                overallDownloadedBytes = computeQueueDownloadedBytes(appContext, currentQueue),
                                overallTotalBytes = currentQueue.sumOf { modelTotalBytes(appContext, it) }.coerceAtLeast(1L),
                                modelStatuses = initialStatuses.toMap()
                            )
                        }
                        idx++
                        continue
                    }

                    initialStatuses[model] = ModelQueueStatus.DOWNLOADING
                    updateState {
                        copy(
                            activeModel = model,
                            currentModelIndex = idx + 1,
                            totalModelsInQueue = currentQueue.size,
                            modelDownloadedBytes = getCachedOrPartialBytes(appContext, model),
                            modelTotalBytes = mTotal,
                            overallDownloadedBytes = computeQueueDownloadedBytes(appContext, currentQueue),
                            overallTotalBytes = currentQueue.sumOf { modelTotalBytes(appContext, it) }.coerceAtLeast(1L),
                            statusNote = null,
                            errorMessage = null,
                            modelStatuses = initialStatuses.toMap()
                        )
                    }

                    downloadSingleModelResumable(
                        context = appContext,
                        model = model,
                        modelIndex = idx + 1,
                        statuses = initialStatuses,
                        speedTracker = speedTracker
                    )

                    autoEnableModelIfRequested(appContext, model)
                    val updatedQueue = synchronized(queueLock) { activeQueue.toList() }
                    initialStatuses[model] = ModelQueueStatus.DONE
                    updateState {
                        copy(
                            totalModelsInQueue = updatedQueue.size,
                            modelDownloadedBytes = mTotal,
                            modelTotalBytes = mTotal,
                            overallDownloadedBytes = computeQueueDownloadedBytes(appContext, updatedQueue),
                            overallTotalBytes = updatedQueue.sumOf { modelTotalBytes(appContext, it) }.coerceAtLeast(1L),
                            statusNote = null,
                            modelStatuses = initialStatuses.toMap()
                        )
                    }
                    idx++
                }

                // All models in queue downloaded & verified!
                val latestSettings = ModelSettings.load(appContext)
                ModelSettings.setOnboardingCompleted(appContext, true)
                SmartPipeline.getInstance(appContext).reloadSettings(latestSettings)

                synchronized(queueLock) {
                    targetNemotronChunkSize = null
                    targetParakeetVariant = null
                    targetCohereVariant = null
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
                        modelStatuses = initialStatuses.toMap(),
                        pendingAutoEnableModels = synchronized(queueLock) { pendingAutoEnable.toSet() },
                        activeNemotronChunkSize = null,
                        pendingNemotronChunkSize = null,
                        activeParakeetVariant = null,
                        pendingParakeetVariant = null,
                        activeCohereVariant = null,
                        pendingCohereVariant = null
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
                val cancelledForDeletion = cancellingForDeletionModel
                cancellingForDeletionModel = null
                if (replacingSubvariantJob) {
                    // Replaced by another subvariant/chunk selection; the new job owns sessionState.
                    throw ce
                }
                if (cancelledForDeletion != null) {
                    val cleanedStatuses = initialStatuses.toMutableMap().apply { remove(cancelledForDeletion) }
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
                            activeNemotronChunkSize = null,
                            pendingNemotronChunkSize = null,
                            activeParakeetVariant = null,
                            pendingParakeetVariant = null,
                            activeCohereVariant = null,
                            pendingCohereVariant = null
                        )
                    }
                } else {
                    val pausedStatuses = initialStatuses.mapValues { (_, st) ->
                        if (st == ModelQueueStatus.DOWNLOADING || st == ModelQueueStatus.VERIFYING) {
                            ModelQueueStatus.PAUSED
                        } else {
                            st
                        }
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
                val active = _sessionState.value.activeModel
                if (active != null) {
                    initialStatuses[active] = ModelQueueStatus.ERROR
                }
                updateState {
                    copy(
                        isRunning = false,
                        isPaused = false,
                        speedBytesPerSec = 0L,
                        etaSeconds = null,
                        statusNote = null,
                        errorMessage = "Connection interrupted (${t.message ?: "Network error"}). Progress is saved — tap Resume to continue from ${DownloadSessionState.formatBytesMb(overallDownloadedBytes)}.",
                        modelStatuses = initialStatuses.toMap()
                    )
                }
            } finally {
                if (!replacingSubvariantJob) {
                    ModelDownloadService.stop(appContext)
                }
            }
        }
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
        val updatedQueue = synchronized(queueLock) {
            pendingAutoEnable.remove(model)
            activeQueue.remove(model)
            if (model == DesertAntModel.NEMOTRON_3_5_INT8) {
                targetNemotronChunkSize = null
            } else if (model == DesertAntModel.PARAKEET_ULTRA) {
                targetParakeetVariant = null
            } else if (model == DesertAntModel.COHERE_TRANSCRIBE_2_NANO) {
                targetCohereVariant = null
            }
            pendingAutoEnable.toSet() to activeQueue.size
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
            val cleanedStatuses = modelStatuses.toMutableMap().apply { remove(model) }
            copy(
                isRunning = if (isActiveModel) false else isRunning,
                isPaused = if (isActiveModel) false else isPaused,
                activeModel = if (isActiveModel) null else activeModel,
                totalModelsInQueue = updatedQueue.second,
                pendingAutoEnableModels = updatedQueue.first,
                activeNemotronChunkSize = if (model == DesertAntModel.NEMOTRON_3_5_INT8) null else activeNemotronChunkSize,
                pendingNemotronChunkSize = if (model == DesertAntModel.NEMOTRON_3_5_INT8) null else pendingNemotronChunkSize,
                activeParakeetVariant = if (model == DesertAntModel.PARAKEET_ULTRA) null else activeParakeetVariant,
                pendingParakeetVariant = if (model == DesertAntModel.PARAKEET_ULTRA) null else pendingParakeetVariant,
                activeCohereVariant = if (model == DesertAntModel.COHERE_TRANSCRIBE_2_NANO) null else activeCohereVariant,
                pendingCohereVariant = if (model == DesertAntModel.COHERE_TRANSCRIBE_2_NANO) null else pendingCohereVariant,
                modelStatuses = cleanedStatuses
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
        val mTotalBytes = artifacts.sumOf { it.sizeBytes }.coerceAtLeast(1L)
        var completedArtifactBytes = 0L

        for (artifact in artifacts) {
            coroutineContext.ensureActive()
            val finalFile = File(targetDir, artifact.relativePath)
            val partFile = File(targetDir, "${artifact.relativePath}.part")
            finalFile.parentFile?.mkdirs()
            partFile.parentFile?.mkdirs()
            finalFile.parentFile?.mkdirs()
            partFile.parentFile?.mkdirs()

            if (finalFile.exists() && finalFile.length() == artifact.sizeBytes) {
                if (DesertAntModelStorage.isArtifactAlreadyVerified(targetDir, artifact) ||
                    verifySha256Incremental(finalFile, artifact.sha256)
                ) {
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
                partFile.delete()
            }
            DesertAntModelStorage.markArtifactVerified(targetDir, artifact)
            completedArtifactBytes += artifact.sizeBytes
        }

        DesertAntModelStorage.writeModelManifestAndStamp(targetDir, artifacts)
        onProgress(1.0f)
    }

    private suspend fun downloadSingleModelResumable(
        context: Context,
        model: DesertAntModel,
        modelIndex: Int,
        statuses: MutableMap<DesertAntModel, ModelQueueStatus>,
        speedTracker: RollingSpeedTracker
    ) {
        val (revision, artifacts) = resolveArtifacts(context, model)
            ?: throw IOException("Missing catalog specification for ${model.id}")
        val targetDir = File(DesertAntModelStorage.modelCacheRoot(context, model), revision)
        if (!targetDir.exists() && !targetDir.mkdirs() && !targetDir.exists()) {
            throw IOException("Cannot create model cache directory: ${targetDir.absolutePath}")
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
                    DesertAntModelStorage.markArtifactVerified(targetDir, artifact)
                    completedBytesInModel += artifact.sizeBytes
                    continue
                }
                finalFile.delete()
            }

            val urlStr = artifact.downloadUrl
                ?: "https://huggingface.co/desert-ant-labs/${model.id}/resolve/$revision/${artifact.relativePath}"
            val completedBeforeThisFile = completedBytesInModel

            val currentQueueSnapshot = synchronized(queueLock) { activeQueue.toList() }
            val otherModelsCachedBytes = currentQueueSnapshot
                .filter { it != model }
                .sumOf { getCachedOrPartialBytes(context, it) }
            val overallTotalSnapshot = currentQueueSnapshot.sumOf { modelTotalBytes(context, it) }.coerceAtLeast(1L)

            // Streams file AND verifies SHA-256 on-the-fly in memory (0ms post-download delay)
            downloadFileWithAutoResume(
                urlStr = urlStr,
                partFile = partFile,
                expectedSize = artifact.sizeBytes,
                expectedSha256 = artifact.sha256,
                onProgress = { fileCurrentBytes, statusHint ->
                    val modelNow = (completedBeforeThisFile + fileCurrentBytes).coerceAtMost(mTotalBytes)
                    val overallNow = (otherModelsCachedBytes + modelNow).coerceAtMost(overallTotalSnapshot)
                    val speed = speedTracker.currentSpeedBytesPerSec()
                    val remainingBytes = max(0L, overallTotalSnapshot - overallNow)
                    val eta = if (speed > 0L) remainingBytes / speed else null

                    updateState {
                        copy(
                            activeModel = model,
                            currentFileName = artifact.relativePath,
                            currentModelIndex = modelIndex,
                            totalModelsInQueue = currentQueueSnapshot.size,
                            modelDownloadedBytes = modelNow,
                            modelTotalBytes = mTotalBytes,
                            overallDownloadedBytes = overallNow,
                            overallTotalBytes = overallTotalSnapshot,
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
                partFile.delete()
            }
            DesertAntModelStorage.markArtifactVerified(targetDir, artifact)
            completedBytesInModel += artifact.sizeBytes
            statuses[model] = ModelQueueStatus.DOWNLOADING
        }

        // Write DAL1 manifest and .openflow_verified stamp
        DesertAntModelStorage.writeModelManifestAndStamp(targetDir, artifacts)

        if (!isModelDownloadedForQueue(context, model)) {
            throw IOException("Post-download verification failed for ${model.displayName}")
        }
    }

    private class IntegrityMismatchException(message: String) : IOException(message)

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

            var connection: HttpURLConnection? = null
            var bytesReadThisConnection = 0L

            try {
                if (resumeOffset > 0L && stallAttempt == 0) {
                    onProgress(
                        resumeOffset,
                        "Resuming from ${DownloadSessionState.formatBytesMb(resumeOffset)}..."
                    )
                }

                connection = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    instanceFollowRedirects = true
                    requestMethod = "GET"
                    setRequestProperty("Accept-Encoding", "identity")
                    setRequestProperty("Connection", "keep-alive")
                    if (resumeOffset > 0L) {
                        setRequestProperty("Range", "bytes=$resumeOffset-")
                    }
                }

                val responseCode = connection.responseCode
                val isPartial = responseCode == HttpURLConnection.HTTP_PARTIAL
                val isOk = responseCode == HttpURLConnection.HTTP_OK

                if (!isPartial && !isOk) {
                    throw IOException("HTTP $responseCode from server")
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
            } catch (e: Exception) {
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
                connection?.disconnect()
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

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        acquireWakeLock()
        startForegroundCompat(buildNotification(ModelDownloadManager.sessionState.value))

        serviceScope.launch {
            ModelDownloadManager.sessionState.collect { state ->
                if (!state.isRunning) {
                    stopSelf()
                } else {
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.notify(NOTIFICATION_ID, buildNotification(state))
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundCompat(buildNotification(ModelDownloadManager.sessionState.value))
        return START_STICKY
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
