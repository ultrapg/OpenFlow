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

@file:OptIn(ExperimentalApi::class)

package com.voicebubble.openflow.core.speech

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.system.Os
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.ExperimentalFlags
import com.voicebubble.openflow.core.debug.DebugLogManager
import com.voicebubble.openflow.settings.DesertAntModel
import com.voicebubble.openflow.settings.DesertAntModelStorage
import com.voicebubble.openflow.settings.ExynosAotSoc
import com.voicebubble.openflow.settings.FluidSpeechMode
import com.voicebubble.openflow.settings.FluidSpeechProVariant
import com.voicebubble.openflow.settings.LlmModelChoice
import com.voicebubble.openflow.settings.LlmRuntimeBackend
import com.voicebubble.openflow.settings.ModelSettings
import com.voicebubble.openflow.settings.ParakeetUltraAotSoc
import com.voicebubble.openflow.settings.ParakeetUltraRuntime
import com.voicebubble.openflow.settings.ParakeetUltraVariant
import com.voicebubble.openflow.settings.ParakeetV3AotSoc
import com.voicebubble.openflow.settings.ParakeetV3Variant
import com.voicebubble.openflow.settings.SttEngine
import com.voicebubble.openflow.settings.WhisperModelFamily
import com.voicebubble.openflow.settings.WhisperRuntime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream

enum class AotCompileState {
    NOT_COMPILED,
    PRECOMPILED_AOT,
    COMPILING,
    COMPILED,
    STALE,
    FAILED,
    UNSUPPORTED
}

enum class AotArtifactKind(val label: String) {
    PRECOMPILED_NPU_AOT("Pre-compiled NPU AoT"),
    LITERT_NPU_AOT("LiteRT NPU AoT"),
    ONNX_QNN_AOT("Qualcomm QNN HTP AoT"),
    LITERT_LM_NPU_AOT("LiteRT-LM NPU AoT"),
    LITERT_GPU_CACHE("GPU OpenCL AoT Cache"),
    LITERT_XNNPACK_CACHE("CPU XNNPACK Cache");

    companion object {
        fun fromName(name: String?): AotArtifactKind? {
            if (name.isNullOrBlank()) return null
            return entries.firstOrNull { it.name == name }
        }
    }
}

data class AotCompiledInfo(
    val state: AotCompileState,
    val artifactKind: AotArtifactKind?,
    val cacheBytes: Long,
    val backendLabel: String?,
    val compileDurationMs: Long,
    val compiledSubgraphs: Int = 0,
    val totalSubgraphs: Int = 0,
    val errorMessage: String? = null
)

data class AotCompileSessionState(
    val isCompiling: Boolean = false,
    val activeTargetKey: String? = null,
    val activeTitle: String = "",
    val statusMessage: String = "",
    val lastResultMessage: String? = null,
    val lastError: String? = null
)

sealed class AotCompileTarget(
    val targetKey: String,
    val displayName: String
) {
    class SttLiteRt(
        targetKey: String,
        displayName: String,
        val sourceFile: File,
        val precompiledSocLabel: String?,
        val cacheKeyPrefix: String,
        val preferredGpuPrecision: CompiledModel.GpuOptions.Precision
    ) : AotCompileTarget(targetKey, displayName)

    class OnnxModelSet(
        targetKey: String,
        displayName: String,
        val onnxFiles: List<File>
    ) : AotCompileTarget(targetKey, displayName)

    class LocalLlmLiteRtLm(
        val llmChoice: LlmModelChoice,
        val modelFile: File
    ) : AotCompileTarget(
        targetKey = "llm_${llmChoice.id}",
        displayName = llmChoice.title
    )
}

/**
 * Universal on-device AoT compiler across OpenFlow's LiteRT, ONNX Runtime QNN HTP,
 * and LiteRT-LM model runtimes, with GPU OpenCL / XNNPACK cache fallback and crash recovery.
 */
object OnDeviceAotCompiler {

    private const val TAG = "OnDeviceAotCompiler"
    const val RUNTIME_VERSION_STAMP = "litert_2.4.2_lm_0.19.1_qnn_2.52_ort_1.27"
    private const val COMPILED_ROOT_DIR = "openflow_aot_compiled"
    internal const val META_FILE = "_openflow_aot_meta.json"
    internal const val LOCK_FILE = "_openflow_aot_compile.lock"
    internal const val ONNX_INDEX_FILE = "onnx_ctx_map.json"
    internal const val LITERT_NPU_SUBDIR = "litert_npu"
    internal const val LITERT_GPU_SUBDIR = "litert_gpu"
    internal const val LITERT_XNN_SUBDIR = "litert_xnn"
    internal const val LITERT_LM_NPU_SUBDIR = "litertlm_npu"
    private const val QNN_CONTEXT_MARKER = "EPContext"

    private val compileScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val compileMutex = Mutex()
    private val indexLock = Any()

    private val _compileState = MutableStateFlow(AotCompileSessionState())
    val compileState: StateFlow<AotCompileSessionState> = _compileState.asStateFlow()

    fun compiledRootDir(context: Context): File =
        File(context.applicationContext.noBackupFilesDir, COMPILED_ROOT_DIR)

    fun compiledTargetDir(context: Context, targetKey: String): File =
        File(compiledRootDir(context), targetKey)

    private fun onnxIndexFile(context: Context): File =
        File(compiledRootDir(context), ONNX_INDEX_FILE)

    private fun currentBuildFingerprint(): String =
        runCatching { Build.FINGERPRINT?.takeIf { it.isNotBlank() } }.getOrNull() ?: "unknown"

    internal fun computeCompiledCacheBytes(compiledDir: File): Long {
        if (!compiledDir.exists()) return 0L
        return try {
            compiledDir.walkTopDown()
                .filter { it.isFile && !it.name.startsWith("_openflow_") }
                .sumOf { it.length() }
        } catch (_: Throwable) {
            0L
        }
    }

    internal fun sourceFingerprintForFile(file: File): String {
        return if (file.isFile) {
            "${file.name}:${file.length()}:${file.lastModified()}"
        } else {
            "missing:${file.name}"
        }
    }

    internal fun sourceFingerprintForFiles(files: List<File>): String {
        return files.joinToString("|") { sourceFingerprintForFile(it) }
    }

    internal fun containsAsciiMarker(file: File, marker: String = QNN_CONTEXT_MARKER): Boolean {
        if (!file.isFile || file.length() <= 0L || marker.isEmpty()) return false
        val needle = marker.toByteArray(Charsets.US_ASCII)
        val buf = ByteArray(64 * 1024 + needle.size)
        return try {
            BufferedInputStream(file.inputStream(), 64 * 1024).use { input ->
                var carry = 0
                while (true) {
                    val read = input.read(buf, carry, 64 * 1024)
                    if (read <= 0) break
                    val total = carry + read
                    val limit = total - needle.size
                    for (i in 0..limit) {
                        var match = true
                        for (j in needle.indices) {
                            if (buf[i + j] != needle[j]) {
                                match = false
                                break
                            }
                        }
                        if (match) return true
                    }
                    val keep = minOf(needle.size - 1, total)
                    if (keep > 0) {
                        System.arraycopy(buf, total - keep, buf, 0, keep)
                    }
                    carry = keep
                }
            }
            false
        } catch (_: Throwable) {
            false
        }
    }

    private fun purgeNonOpenFlowFiles(dir: File) {
        if (!dir.exists()) return
        dir.listFiles()?.forEach { child ->
            if (!child.name.startsWith("_openflow_")) {
                runCatching {
                    if (child.isDirectory) {
                        DesertAntModelStorage.deleteModelDirectoryTree(child)
                    } else {
                        child.delete()
                    }
                }
            }
        }
    }

    private fun syncWriteText(target: File, content: String) {
        target.parentFile?.mkdirs()
        FileOutputStream(target, false).use { out ->
            out.write(content.toByteArray(Charsets.UTF_8))
            out.flush()
            runCatching { out.fd.sync() }
        }
    }

    internal fun inspectCompiledDirectory(
        compiledDir: File,
        expectedSourceFingerprint: String,
        buildFingerprint: String = currentBuildFingerprint(),
        runtimeVersion: String = RUNTIME_VERSION_STAMP
    ): AotCompiledInfo {
        if (!compiledDir.exists()) {
            return AotCompiledInfo(
                state = AotCompileState.NOT_COMPILED,
                artifactKind = null,
                cacheBytes = 0L,
                backendLabel = null,
                compileDurationMs = 0L
            )
        }

        val lockFile = File(compiledDir, LOCK_FILE)
        val metaFile = File(compiledDir, META_FILE)
        if (lockFile.exists()) {
            runCatching { lockFile.delete() }
            purgeNonOpenFlowFiles(compiledDir)
            val crashMsg = "Previous on-device AoT compile terminated natively; cleared partial cache."
            writeCompiledMetadata(
                compiledDir = compiledDir,
                status = AotCompileState.FAILED.name,
                artifactKind = null,
                sourceFingerprint = expectedSourceFingerprint,
                buildFingerprint = buildFingerprint,
                backendLabel = null,
                compileDurationMs = 0L,
                errorMessage = crashMsg,
                runtimeVersion = runtimeVersion
            )
            return AotCompiledInfo(
                state = AotCompileState.FAILED,
                artifactKind = null,
                cacheBytes = 0L,
                backendLabel = null,
                compileDurationMs = 0L,
                errorMessage = crashMsg
            )
        }

        val cacheBytes = computeCompiledCacheBytes(compiledDir)
        if (!metaFile.isFile) {
            return AotCompiledInfo(
                state = AotCompileState.NOT_COMPILED,
                artifactKind = null,
                cacheBytes = cacheBytes,
                backendLabel = null,
                compileDurationMs = 0L
            )
        }

        return try {
            val obj = JSONObject(metaFile.readText(Charsets.UTF_8))
            val status = obj.optString("status", AotCompileState.NOT_COMPILED.name)
            val artifactKind = AotArtifactKind.fromName(obj.optString("artifactKind", ""))
            val metaSrcFp = obj.optString("sourceFingerprint", "")
            val metaFp = obj.optString("buildFingerprint", "")
            val metaRuntime = obj.optString("runtimeVersion", "")
            val backendLabel = obj.optString("backendLabel", "").takeIf { it.isNotBlank() }
            val durationMs = obj.optLong("compileDurationMs", 0L).coerceAtLeast(0L)
            val compiledSubgraphs = obj.optInt("compiledSubgraphs", 0)
            val totalSubgraphs = obj.optInt("totalSubgraphs", 0)
            val errMsg = obj.optString("errorMessage", "").takeIf { it.isNotBlank() }

            when {
                status == AotCompileState.FAILED.name -> AotCompiledInfo(
                    state = AotCompileState.FAILED,
                    artifactKind = artifactKind,
                    cacheBytes = cacheBytes,
                    backendLabel = backendLabel,
                    compileDurationMs = durationMs,
                    compiledSubgraphs = compiledSubgraphs,
                    totalSubgraphs = totalSubgraphs,
                    errorMessage = errMsg ?: "On-device AoT compilation failed"
                )
                status == AotCompileState.UNSUPPORTED.name -> AotCompiledInfo(
                    state = AotCompileState.UNSUPPORTED,
                    artifactKind = artifactKind,
                    cacheBytes = cacheBytes,
                    backendLabel = backendLabel,
                    compileDurationMs = durationMs,
                    errorMessage = errMsg
                )
                status == AotCompileState.COMPILED.name && cacheBytes > 0L -> {
                    val isFresh = metaSrcFp == expectedSourceFingerprint &&
                        metaFp == buildFingerprint &&
                        metaRuntime == runtimeVersion
                    AotCompiledInfo(
                        state = if (isFresh) AotCompileState.COMPILED else AotCompileState.STALE,
                        artifactKind = artifactKind,
                        cacheBytes = cacheBytes,
                        backendLabel = backendLabel,
                        compileDurationMs = durationMs,
                        compiledSubgraphs = compiledSubgraphs,
                        totalSubgraphs = totalSubgraphs,
                        errorMessage = errMsg
                    )
                }
                else -> AotCompiledInfo(
                    state = AotCompileState.NOT_COMPILED,
                    artifactKind = artifactKind,
                    cacheBytes = cacheBytes,
                    backendLabel = backendLabel,
                    compileDurationMs = durationMs,
                    errorMessage = errMsg
                )
            }
        } catch (_: Throwable) {
            AotCompiledInfo(
                state = AotCompileState.NOT_COMPILED,
                artifactKind = null,
                cacheBytes = cacheBytes,
                backendLabel = null,
                compileDurationMs = 0L
            )
        }
    }

    internal fun writeCompiledMetadata(
        compiledDir: File,
        status: String,
        artifactKind: AotArtifactKind?,
        sourceFingerprint: String,
        buildFingerprint: String = currentBuildFingerprint(),
        backendLabel: String?,
        compileDurationMs: Long,
        compiledSubgraphs: Int = 0,
        totalSubgraphs: Int = 0,
        errorMessage: String? = null,
        runtimeVersion: String = RUNTIME_VERSION_STAMP
    ) {
        compiledDir.mkdirs()
        val obj = JSONObject().apply {
            put("status", status)
            put("artifactKind", artifactKind?.name ?: "")
            put("sourceFingerprint", sourceFingerprint)
            put("buildFingerprint", buildFingerprint)
            put("runtimeVersion", runtimeVersion)
            put("backendLabel", backendLabel ?: "")
            put("compileDurationMs", compileDurationMs)
            put("compiledSubgraphs", compiledSubgraphs)
            put("totalSubgraphs", totalSubgraphs)
            put("errorMessage", errorMessage ?: "")
            put("updatedAtMs", System.currentTimeMillis())
        }
        syncWriteText(File(compiledDir, META_FILE), obj.toString())
    }

    fun resolveSttTarget(context: Context, settings: ModelSettings): AotCompileTarget? {
        val appContext = context.applicationContext
        return when (val engine = settings.activeSttEngine) {
            SttEngine.VOZ_EAR -> null
            SttEngine.PARAKEET_ULTRA -> {
                val modelDir = DesertAntModelStorage.modelRevisionDir(appContext, DesertAntModel.PARAKEET_ULTRA)
                when (val variant = settings.parakeetUltraVariant) {
                    ParakeetUltraVariant.LITERT_NPU -> {
                        val aotSoc = ParakeetUltraAotSoc.detectCurrentDevice()
                        val aotFile = aotSoc?.encoderFileName?.let { File(modelDir, it) }?.takeIf { it.isFile }
                        val exynosSoc = ExynosAotSoc.detectCurrentDevice()
                        val exynosFile = exynosSoc?.parakeetUltraEncoderFileName?.let { File(modelDir, it) }?.takeIf { it.isFile }
                        val portableFile = File(modelDir, "parakeet_ultra_encoder_30s_f16.tflite")
                        when {
                            aotFile != null && aotSoc != null -> AotCompileTarget.SttLiteRt(
                                targetKey = "stt_parakeet_ultra_${variant.id}",
                                displayName = "Parakeet Ultra (${variant.shortLabel})",
                                sourceFile = aotFile,
                                precompiledSocLabel = aotSoc.chipDisplayName,
                                cacheKeyPrefix = "parakeet_ultra_npu",
                                preferredGpuPrecision = CompiledModel.GpuOptions.Precision.FP16
                            )
                            exynosFile != null && exynosSoc != null -> AotCompileTarget.SttLiteRt(
                                targetKey = "stt_parakeet_ultra_${variant.id}",
                                displayName = "Parakeet Ultra (${variant.shortLabel})",
                                sourceFile = exynosFile,
                                precompiledSocLabel = "${exynosSoc.chipDisplayName} (Exynos LiteCore)",
                                cacheKeyPrefix = "parakeet_ultra_npu",
                                preferredGpuPrecision = CompiledModel.GpuOptions.Precision.FP16
                            )
                            portableFile.isFile -> AotCompileTarget.SttLiteRt(
                                targetKey = "stt_parakeet_ultra_${variant.id}",
                                displayName = "Parakeet Ultra (${variant.shortLabel})",
                                sourceFile = portableFile,
                                precompiledSocLabel = null,
                                cacheKeyPrefix = "parakeet_ultra_f16",
                                preferredGpuPrecision = CompiledModel.GpuOptions.Precision.FP16
                            )
                            else -> AotCompileTarget.SttLiteRt(
                                targetKey = "stt_parakeet_ultra_${variant.id}",
                                displayName = "Parakeet Ultra (${variant.shortLabel})",
                                sourceFile = aotSoc?.encoderFileName?.let { File(modelDir, it) } ?: portableFile,
                                precompiledSocLabel = aotSoc?.chipDisplayName,
                                cacheKeyPrefix = "parakeet_ultra_npu",
                                preferredGpuPrecision = CompiledModel.GpuOptions.Precision.FP16
                            )
                        }
                    }
                    ParakeetUltraVariant.LITERT_FP16 -> AotCompileTarget.SttLiteRt(
                        targetKey = "stt_parakeet_ultra_${variant.id}",
                        displayName = "Parakeet Ultra (${variant.shortLabel})",
                        sourceFile = File(modelDir, "parakeet_ultra_encoder_30s_f16.tflite"),
                        precompiledSocLabel = null,
                        cacheKeyPrefix = "parakeet_ultra_f16",
                        preferredGpuPrecision = CompiledModel.GpuOptions.Precision.FP16
                    )
                    ParakeetUltraVariant.LITERT_INT8 -> AotCompileTarget.SttLiteRt(
                        targetKey = "stt_parakeet_ultra_${variant.id}",
                        displayName = "Parakeet Ultra (${variant.shortLabel})",
                        sourceFile = File(modelDir, "parakeet_ultra_encoder_30s_i8.tflite"),
                        precompiledSocLabel = null,
                        cacheKeyPrefix = "parakeet_ultra_i8",
                        preferredGpuPrecision = CompiledModel.GpuOptions.Precision.FP32
                    )
                    else -> {
                        val ownOnnx = DesertAntModelStorage.parakeetVariantOwnFiles(variant, null)
                            .filter { it.endsWith(".onnx") }
                            .map { File(modelDir, it) }
                        val extraOnnx = listOf("onnx_decoder_int8.onnx", "nemo128-f32.onnx")
                            .map { File(modelDir, it) }
                            .filter { it.isFile }
                        AotCompileTarget.OnnxModelSet(
                            targetKey = "stt_parakeet_ultra_${variant.id}",
                            displayName = "Parakeet Ultra (${variant.shortLabel})",
                            onnxFiles = (ownOnnx + extraOnnx).distinct()
                        )
                    }
                }
            }
            SttEngine.PARAKEET_V3 -> {
                val modelDir = DesertAntModelStorage.modelRevisionDir(appContext, DesertAntModel.PARAKEET_V3)
                when (val variant = settings.parakeetV3Variant) {
                    ParakeetV3Variant.LITERT_NPU -> {
                        val aotSoc = ParakeetV3AotSoc.detectCurrentDevice()
                        val aotFile = aotSoc?.fileName?.let { File(modelDir, it) }?.takeIf { it.isFile }
                        val exynosSoc = ExynosAotSoc.detectCurrentDevice()
                        val exynosFile = exynosSoc?.parakeetV3CandidateFileNames
                            ?.map { File(modelDir, it) }
                            ?.firstOrNull { it.isFile }
                        val portableFile = File(modelDir, "parakeet_tdt_0.6b_v3_5s_i8_stateful.tflite")
                        when {
                            aotFile != null && aotSoc != null -> AotCompileTarget.SttLiteRt(
                                targetKey = "stt_parakeet_v3_${variant.id}",
                                displayName = "Parakeet V3 (${variant.shortLabel})",
                                sourceFile = aotFile,
                                precompiledSocLabel = aotSoc.chipDisplayName,
                                cacheKeyPrefix = "parakeet_v3_npu",
                                preferredGpuPrecision = CompiledModel.GpuOptions.Precision.FP32
                            )
                            exynosFile != null && exynosSoc != null -> AotCompileTarget.SttLiteRt(
                                targetKey = "stt_parakeet_v3_${variant.id}",
                                displayName = "Parakeet V3 (${variant.shortLabel})",
                                sourceFile = exynosFile,
                                precompiledSocLabel = "${exynosSoc.chipDisplayName} (Exynos LiteCore)",
                                cacheKeyPrefix = "parakeet_v3_npu",
                                preferredGpuPrecision = CompiledModel.GpuOptions.Precision.FP32
                            )
                            else -> AotCompileTarget.SttLiteRt(
                                targetKey = "stt_parakeet_v3_${variant.id}",
                                displayName = "Parakeet V3 (${variant.shortLabel})",
                                sourceFile = portableFile,
                                precompiledSocLabel = null,
                                cacheKeyPrefix = "parakeet_v3_i8",
                                preferredGpuPrecision = CompiledModel.GpuOptions.Precision.FP32
                            )
                        }
                    }
                    ParakeetV3Variant.LITERT_INT8 -> AotCompileTarget.SttLiteRt(
                        targetKey = "stt_parakeet_v3_${variant.id}",
                        displayName = "Parakeet V3 (${variant.shortLabel})",
                        sourceFile = File(modelDir, "parakeet_tdt_0.6b_v3_5s_i8_stateful.tflite"),
                        precompiledSocLabel = null,
                        cacheKeyPrefix = "parakeet_v3_i8",
                        preferredGpuPrecision = CompiledModel.GpuOptions.Precision.FP32
                    )
                    ParakeetV3Variant.ONNX_INT8 -> AotCompileTarget.OnnxModelSet(
                        targetKey = "stt_parakeet_v3_${variant.id}",
                        displayName = "Parakeet V3 (${variant.shortLabel})",
                        onnxFiles = DesertAntModelStorage.parakeetV3VariantOwnFiles(variant, null)
                            .filter { it.endsWith(".onnx") }
                            .map { File(modelDir, it) }
                    )
                }
            }
            SttEngine.FLUID_SPEECH_PRO -> {
                val modelDir = DesertAntModelStorage.modelRevisionDir(appContext, DesertAntModel.FLUID_SPEECH_PRO)
                val variant = settings.fluidSpeechProVariant
                val mode = settings.fluidSpeechProMode
                val pair = when (variant) {
                    FluidSpeechProVariant.ONNX_INT8 -> when (mode) {
                        FluidSpeechMode.CLEAN -> listOf("encoder-model.clean.int8.onnx", "decoder_joint-model.clean.int8.onnx")
                        FluidSpeechMode.VERBATIM -> listOf("encoder-model.int8.onnx", "decoder_joint-model.int8.onnx")
                    }
                    FluidSpeechProVariant.ONNX_FP32 -> when (mode) {
                        FluidSpeechMode.CLEAN -> listOf("encoder-model.clean.onnx", "decoder_joint-model.clean.onnx")
                        FluidSpeechMode.VERBATIM -> listOf("encoder-model.onnx", "decoder_joint-model.onnx")
                    }
                }
                AotCompileTarget.OnnxModelSet(
                    targetKey = "stt_fluid_speech_pro_${variant.id}_${mode.id}",
                    displayName = "Fluid Speech Pro (${variant.shortLabel})",
                    onnxFiles = pair.map { File(modelDir, it) }
                )
            }
            SttEngine.WHISPER_LARGE_V3_TURBO,
            SttEngine.WHISPER_LARGE_V3,
            SttEngine.WHISPER_MEDIUM,
            SttEngine.WHISPER_SMALL -> {
                val wf = engine.whisperFamily ?: return null
                val variant = settings.activeWhisperVariant(wf)
                val modelDir = DesertAntModelStorage.modelRevisionDir(appContext, wf.desertAntModel)
                if (variant.runtime == WhisperRuntime.LITERT) {
                    val file = File(modelDir, DesertAntModelStorage.whisperVariantOwnFiles(wf, variant).first())
                    val qTag = if (variant.id.endsWith("i8")) "i8" else "i4"
                    AotCompileTarget.SttLiteRt(
                        targetKey = "stt_${wf.id}_${variant.id}",
                        displayName = "${wf.shortLabel} (${variant.shortLabel})",
                        sourceFile = file,
                        precompiledSocLabel = null,
                        cacheKeyPrefix = "${wf.id}_$qTag",
                        preferredGpuPrecision = CompiledModel.GpuOptions.Precision.FP32
                    )
                } else {
                    AotCompileTarget.OnnxModelSet(
                        targetKey = "stt_${wf.id}_${variant.id}",
                        displayName = "${wf.shortLabel} (${variant.shortLabel})",
                        onnxFiles = DesertAntModelStorage.whisperVariantOwnFiles(wf, variant)
                            .filter { it.endsWith(".onnx") }
                            .map { File(modelDir, it) }
                    )
                }
            }
            SttEngine.COHERE_TRANSCRIBE_2_NANO -> {
                val variant = settings.cohereTranscribeVariant
                val modelDir = DesertAntModelStorage.modelRevisionDir(appContext, DesertAntModel.COHERE_TRANSCRIBE_2_NANO)
                val files = DesertAntModelStorage.cohereVariantOwnFiles(variant)
                    .filter { it.endsWith(".onnx") }
                    .map { File(modelDir, it) }
                AotCompileTarget.OnnxModelSet(
                    targetKey = "stt_cohere_${variant.id}",
                    displayName = "Cohere (${variant.shortLabel})",
                    onnxFiles = files
                )
            }
            SttEngine.PARAKEET_REDUX -> {
                val modelDir = DesertAntModelStorage.modelRevisionDir(appContext, DesertAntModel.PARAKEET_REDUX)
                AotCompileTarget.OnnxModelSet(
                    targetKey = "stt_parakeet_redux",
                    displayName = "Parakeet Redux",
                    onnxFiles = listOf(
                        File(modelDir, "encoder-model.w2a8.onnx"),
                        File(modelDir, "decoder_joint-model.int8.onnx")
                    )
                )
            }
            SttEngine.NEMOTRON_3_5_LIVE -> {
                val chunk = settings.nemotronChunkSize
                val modelDir = DesertAntModelStorage.modelRevisionDir(appContext, DesertAntModel.NEMOTRON_3_5_INT8)
                AotCompileTarget.OnnxModelSet(
                    targetKey = "stt_nemotron_${chunk.id}",
                    displayName = "Nemotron (${chunk.shortLabel})",
                    onnxFiles = listOf(
                        File(modelDir, chunk.encoderFileName),
                        File(modelDir, "decoder.int8.onnx"),
                        File(modelDir, "joiner.int8.onnx")
                    )
                )
            }
        }
    }

    fun resolveLocalAiTarget(context: Context, llmChoice: LlmModelChoice): AotCompileTarget? {
        val appContext = context.applicationContext
        val modelDir = DesertAntModelStorage.modelRevisionDir(appContext, llmChoice.desertAntModel)
        return when (llmChoice.runtimeBackend) {
            LlmRuntimeBackend.ONNX_TAGGER -> AotCompileTarget.OnnxModelSet(
                targetKey = "llm_${llmChoice.id}",
                displayName = llmChoice.title,
                onnxFiles = listOf(File(modelDir, llmChoice.modelFileName))
            )
            LlmRuntimeBackend.LITERT_LM -> {
                val npuVariant = File(modelDir, llmChoice.modelFileName.replace(".litertlm", "_npu.litertlm"))
                val targetFile = if (npuVariant.isFile) npuVariant else File(modelDir, llmChoice.modelFileName)
                AotCompileTarget.LocalLlmLiteRtLm(llmChoice, targetFile)
            }
            LlmRuntimeBackend.LLAMA_CPP -> null
        }
    }

    fun hardwareAoTCapabilitySummary(context: Context): String {
        val appContext = context.applicationContext
        val profile = NpuHardwareManager.detectHardwareProfile()
        return when (profile.vendor) {
            NpuVendor.QUALCOMM_HEXAGON -> {
                val hasPlugin = LiteRtNpuLibraryManager.hasOnDeviceCompilerPlugin(appContext, profile.vendor)
                if (hasPlugin) {
                    "${profile.npuArchitecture} · LiteRT & QNN AoT Ready"
                } else {
                    "${profile.npuArchitecture} · QNN AoT"
                }
            }
            NpuVendor.SAMSUNG_EXYNOS -> {
                val hasEnn = LiteRtNpuLibraryManager.hasSamsungEnnSystemRuntime()
                val hasPlugin = LiteRtNpuLibraryManager.hasOnDeviceCompilerPlugin(appContext, profile.vendor)
                when {
                    hasPlugin -> "${profile.npuArchitecture} · Exynos AI LiteCore NPU AoT Ready"
                    hasEnn -> "${profile.npuArchitecture} · Exynos AI LiteCore ENN Dispatch + GPU/CPU Cache"
                    else -> "${profile.npuArchitecture} · Exynos GPU/CPU Cache"
                }
            }
            NpuVendor.MEDIATEK_NEUROPILOT -> "${profile.npuArchitecture} · LiteRT NPU AoT Ready"
            NpuVendor.GOOGLE_TENSOR -> "${profile.npuArchitecture} · LiteRT NPU AoT Ready"
            else -> "GPU OpenCL & CPU XNNPACK Cache"
        }
    }

    fun inspectStatus(context: Context, target: AotCompileTarget): AotCompiledInfo {
        val appContext = context.applicationContext
        val current = _compileState.value
        val compiledDir = compiledTargetDir(appContext, target.targetKey)
        if (current.isCompiling && current.activeTargetKey == target.targetKey) {
            return AotCompiledInfo(
                state = AotCompileState.COMPILING,
                artifactKind = null,
                cacheBytes = computeCompiledCacheBytes(compiledDir),
                backendLabel = null,
                compileDurationMs = 0L
            )
        }

        if (target is AotCompileTarget.SttLiteRt &&
            target.precompiledSocLabel != null &&
            target.sourceFile.isFile
        ) {
            return AotCompiledInfo(
                state = AotCompileState.PRECOMPILED_AOT,
                artifactKind = AotArtifactKind.PRECOMPILED_NPU_AOT,
                cacheBytes = target.sourceFile.length(),
                backendLabel = target.precompiledSocLabel,
                compileDurationMs = 0L
            )
        }

        val srcFp = when (target) {
            is AotCompileTarget.SttLiteRt -> sourceFingerprintForFile(target.sourceFile)
            is AotCompileTarget.OnnxModelSet -> sourceFingerprintForFiles(target.onnxFiles)
            is AotCompileTarget.LocalLlmLiteRtLm -> sourceFingerprintForFile(target.modelFile)
        }
        return inspectCompiledDirectory(compiledDir, expectedSourceFingerprint = srcFp)
    }

    fun resolveLiteRtAotCache(
        context: Context,
        target: AotCompileTarget.SttLiteRt
    ): Pair<AotArtifactKind, File>? {
        val appContext = context.applicationContext
        if (!target.sourceFile.isFile || target.precompiledSocLabel != null) return null
        val compiledDir = compiledTargetDir(appContext, target.targetKey)
        val info = inspectCompiledDirectory(compiledDir, sourceFingerprintForFile(target.sourceFile))
        if (info.state != AotCompileState.COMPILED) return null
        val subDir = when (info.artifactKind) {
            AotArtifactKind.LITERT_NPU_AOT -> File(compiledDir, LITERT_NPU_SUBDIR)
            AotArtifactKind.LITERT_GPU_CACHE -> File(compiledDir, LITERT_GPU_SUBDIR)
            AotArtifactKind.LITERT_XNNPACK_CACHE -> File(compiledDir, LITERT_XNN_SUBDIR)
            else -> null
        } ?: return null
        return if (subDir.isDirectory && computeCompiledCacheBytes(subDir) > 0L) {
            info.artifactKind!! to subDir
        } else {
            null
        }
    }

    fun resolveLlmAotCacheDir(
        context: Context,
        llmChoice: LlmModelChoice,
        modelFile: File
    ): File? {
        if (llmChoice.runtimeBackend != LlmRuntimeBackend.LITERT_LM || !modelFile.isFile) return null
        val appContext = context.applicationContext
        val compiledDir = compiledTargetDir(appContext, "llm_${llmChoice.id}")
        val info = inspectCompiledDirectory(compiledDir, sourceFingerprintForFile(modelFile))
        if (info.state != AotCompileState.COMPILED || info.artifactKind != AotArtifactKind.LITERT_LM_NPU_AOT) {
            return null
        }
        val npuDir = File(compiledDir, LITERT_LM_NPU_SUBDIR)
        return if (npuDir.isDirectory && computeCompiledCacheBytes(npuDir) > 0L) npuDir else null
    }

    fun resolveCompiledOnnxContextFile(
        context: Context?,
        sourceModelPath: String
    ): File? {
        if (context == null || sourceModelPath.isBlank()) return null
        val appContext = context.applicationContext
        val idxFile = onnxIndexFile(appContext)
        if (!idxFile.isFile) return null

        val sourceFile = File(sourceModelPath)
        val canonicalSource = runCatching { sourceFile.canonicalPath }.getOrDefault(sourceFile.absolutePath)
        return synchronized(indexLock) {
            try {
                val rootObj = JSONObject(idxFile.readText(Charsets.UTF_8))
                val entry = rootObj.optJSONObject(canonicalSource) ?: return@synchronized null
                val targetKey = entry.optString("targetKey", "").takeIf { it.isNotBlank() }
                    ?: return@synchronized null
                val ctxPath = entry.optString("ctxPath", "").takeIf { it.isNotBlank() }
                    ?: return@synchronized null
                val expectedSrcLen = entry.optLong("sourceSize", -1L)
                val expectedSrcMtime = entry.optLong("sourceMtime", -1L)
                val runtimeStamp = entry.optString("runtimeVersion", "")
                val buildFp = entry.optString("buildFingerprint", "")

                if (!sourceFile.isFile ||
                    sourceFile.length() != expectedSrcLen ||
                    sourceFile.lastModified() != expectedSrcMtime ||
                    runtimeStamp != RUNTIME_VERSION_STAMP ||
                    buildFp != currentBuildFingerprint()
                ) {
                    return@synchronized null
                }
                val compiledDir = compiledTargetDir(appContext, targetKey)
                val metaInfo = inspectCompiledDirectory(
                    compiledDir = compiledDir,
                    expectedSourceFingerprint = sourceFingerprintForFile(sourceFile).let {
                        val obj = runCatching {
                            JSONObject(File(compiledDir, META_FILE).readText(Charsets.UTF_8))
                        }.getOrNull()
                        obj?.optString("sourceFingerprint", "") ?: ""
                    }
                )
                if (metaInfo.state == AotCompileState.FAILED || File(compiledDir, LOCK_FILE).exists()) {
                    return@synchronized null
                }
                val ctxFile = File(ctxPath)
                if (ctxFile.isFile && ctxFile.length() > 0L) ctxFile else null
            } catch (_: Throwable) {
                null
            }
        }
    }

    private fun registerOnnxContextMappings(
        context: Context,
        targetKey: String,
        mappings: List<Pair<File, File>>
    ) {
        if (mappings.isEmpty()) return
        val idxFile = onnxIndexFile(context)
        val buildFp = currentBuildFingerprint()
        synchronized(indexLock) {
            val rootObj = if (idxFile.isFile) {
                runCatching { JSONObject(idxFile.readText(Charsets.UTF_8)) }.getOrElse { JSONObject() }
            } else {
                JSONObject()
            }
            for ((src, ctx) in mappings) {
                val key = runCatching { src.canonicalPath }.getOrDefault(src.absolutePath)
                rootObj.put(
                    key,
                    JSONObject().apply {
                        put("targetKey", targetKey)
                        put("ctxPath", ctx.absolutePath)
                        put("sourceSize", src.length())
                        put("sourceMtime", src.lastModified())
                        put("runtimeVersion", RUNTIME_VERSION_STAMP)
                        put("buildFingerprint", buildFp)
                    }
                )
            }
            syncWriteText(idxFile, rootObj.toString())
        }
    }

    private fun removeOnnxContextMappingsForTarget(context: Context, targetKey: String) {
        val idxFile = onnxIndexFile(context)
        if (!idxFile.isFile) return
        synchronized(indexLock) {
            try {
                val rootObj = JSONObject(idxFile.readText(Charsets.UTF_8))
                val keysToRemove = mutableListOf<String>()
                val it = rootObj.keys()
                while (it.hasNext()) {
                    val key = it.next()
                    val obj = rootObj.optJSONObject(key)
                    if (obj?.optString("targetKey") == targetKey) {
                        keysToRemove.add(key)
                    }
                }
                for (k in keysToRemove) {
                    rootObj.remove(k)
                }
                syncWriteText(idxFile, rootObj.toString())
            } catch (_: Throwable) {
            }
        }
    }

    fun clearCompiledCache(context: Context, targetKey: String) {
        val appContext = context.applicationContext
        val compiledDir = compiledTargetDir(appContext, targetKey)
        if (compiledDir.exists()) {
            DesertAntModelStorage.deleteModelDirectoryTree(compiledDir)
        }
        removeOnnxContextMappingsForTarget(appContext, targetKey)
        val current = _compileState.value
        if (!current.isCompiling && current.activeTargetKey == targetKey) {
            _compileState.value = AotCompileSessionState()
        }
    }

    fun clearCachesForModelPrefix(context: Context, prefix: String) {
        val appContext = context.applicationContext
        val root = compiledRootDir(appContext)
        if (!root.isDirectory) return
        root.listFiles()?.forEach { child ->
            if (child.isDirectory && child.name.startsWith(prefix)) {
                clearCompiledCache(appContext, child.name)
            }
        }
    }

    fun clearAllCompiledCaches(context: Context) {
        val appContext = context.applicationContext
        val root = compiledRootDir(appContext)
        if (root.exists()) {
            DesertAntModelStorage.deleteModelDirectoryTree(root)
        }
        if (!_compileState.value.isCompiling) {
            _compileState.value = AotCompileSessionState()
        }
    }

    fun compileTargetAsync(
        context: Context,
        target: AotCompileTarget,
        smartPipeline: SmartPipeline? = null,
        onFinished: ((AotCompiledInfo) -> Unit)? = null
    ) {
        val appContext = context.applicationContext
        compileScope.launch {
            val result = compileTarget(appContext, target, smartPipeline)
            onFinished?.invoke(result)
        }
    }

    suspend fun compileTarget(
        context: Context,
        target: AotCompileTarget,
        smartPipeline: SmartPipeline? = null
    ): AotCompiledInfo = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        NpuHardwareManager.initAppContext(appContext)

        compileMutex.withLock {
            val compiledDir = compiledTargetDir(appContext, target.targetKey)
            _compileState.value = AotCompileSessionState(
                isCompiling = true,
                activeTargetKey = target.targetKey,
                activeTitle = target.displayName,
                statusMessage = "Freeing model memory before AoT compile..."
            )

            try {
                smartPipeline?.evictAllModels("on-device AoT compilation")
                System.gc()

                val result = when (target) {
                    is AotCompileTarget.SttLiteRt ->
                        compileSttLiteRt(appContext, target, compiledDir)
                    is AotCompileTarget.OnnxModelSet ->
                        compileOnnxModelSet(appContext, target, compiledDir)
                    is AotCompileTarget.LocalLlmLiteRtLm ->
                        compileLocalLlmLiteRtLm(appContext, target, compiledDir)
                }

                _compileState.value = AotCompileSessionState(
                    isCompiling = false,
                    activeTargetKey = target.targetKey,
                    activeTitle = target.displayName,
                    lastResultMessage = if (result.state == AotCompileState.COMPILED || result.state == AotCompileState.PRECOMPILED_AOT) {
                        result.backendLabel ?: result.artifactKind?.label
                    } else null,
                    lastError = if (result.state == AotCompileState.FAILED || result.state == AotCompileState.UNSUPPORTED) {
                        result.errorMessage
                    } else null
                )
                result
            } catch (c: CancellationException) {
                runCatching { File(compiledDir, LOCK_FILE).delete() }
                _compileState.value = AotCompileSessionState()
                throw c
            } catch (t: Throwable) {
                runCatching { File(compiledDir, LOCK_FILE).delete() }
                val msg = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
                val errInfo = AotCompiledInfo(
                    state = AotCompileState.FAILED,
                    artifactKind = null,
                    cacheBytes = computeCompiledCacheBytes(compiledDir),
                    backendLabel = null,
                    compileDurationMs = 0L,
                    errorMessage = msg
                )
                _compileState.value = AotCompileSessionState(
                    isCompiling = false,
                    activeTargetKey = target.targetKey,
                    activeTitle = target.displayName,
                    lastError = msg
                )
                errInfo
            }
        }
    }

    private fun compileSttLiteRt(
        appContext: Context,
        target: AotCompileTarget.SttLiteRt,
        compiledDir: File
    ): AotCompiledInfo {
        if (!target.sourceFile.isFile || target.sourceFile.length() <= 0L) {
            val msg = "Download ${target.displayName} first before compiling."
            return AotCompiledInfo(AotCompileState.FAILED, null, 0L, null, 0L, errorMessage = msg)
        }
        if (target.precompiledSocLabel != null) {
            return AotCompiledInfo(
                state = AotCompileState.PRECOMPILED_AOT,
                artifactKind = AotArtifactKind.PRECOMPILED_NPU_AOT,
                cacheBytes = target.sourceFile.length(),
                backendLabel = target.precompiledSocLabel,
                compileDurationMs = 0L
            )
        }

        val srcFp = sourceFingerprintForFile(target.sourceFile)
        val profile = NpuHardwareManager.detectHardwareProfile()
        clearCompiledCache(appContext, target.targetKey)
        compiledDir.mkdirs()

        val lockFile = File(compiledDir, LOCK_FILE)
        syncWriteText(lockFile, System.currentTimeMillis().toString())
        val startMs = SystemClock.elapsedRealtime()
        var npuFailureNote: String? = null

        try {
            // Path A: True LiteRT NPU AoT compiler plugin -> persistent CompilationCache
            if (profile.hasHardwareNpu &&
                LiteRtNpuLibraryManager.hasOnDeviceCompilerPlugin(appContext, profile.vendor)
            ) {
                _compileState.value = _compileState.value.copy(
                    statusMessage = "Compiling ${target.displayName} on ${profile.vendor.displayName}..."
                )
                val npuCacheDir = File(compiledDir, LITERT_NPU_SUBDIR).apply { mkdirs() }
                var env = NpuHardwareManager.createLiteRtNpuEnvironment(
                    context = appContext,
                    isAotBinary = false,
                    profile = profile,
                    compilerCacheDir = npuCacheDir,
                    includePrepareLib = true
                )
                if (env != null) {
                    try {
                        val npuOpts = CompiledModel.Options(setOf(Accelerator.NPU, Accelerator.CPU)).apply {
                            if (profile.vendor == NpuVendor.QUALCOMM_HEXAGON) {
                                qualcommOptions = CompiledModel.QualcommOptions(
                                    htpPerformanceMode = CompiledModel.QualcommOptions.HtpPerformanceMode.HIGH_PERFORMANCE
                                )
                            }
                        }
                        CompiledModel.create(target.sourceFile.absolutePath, npuOpts, env).close()
                        val cacheBytes = computeCompiledCacheBytes(npuCacheDir)
                        if (cacheBytes > 0L) {
                            val elapsed = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L)
                            val label = "${profile.npuArchitecture} (LiteRT NPU AoT)"
                            writeCompiledMetadata(
                                compiledDir = compiledDir,
                                status = AotCompileState.COMPILED.name,
                                artifactKind = AotArtifactKind.LITERT_NPU_AOT,
                                sourceFingerprint = srcFp,
                                backendLabel = label,
                                compileDurationMs = elapsed,
                                compiledSubgraphs = 1,
                                totalSubgraphs = 1
                            )
                            return AotCompiledInfo(
                                state = AotCompileState.COMPILED,
                                artifactKind = AotArtifactKind.LITERT_NPU_AOT,
                                cacheBytes = cacheBytes,
                                backendLabel = label,
                                compileDurationMs = elapsed,
                                compiledSubgraphs = 1,
                                totalSubgraphs = 1
                            )
                        } else {
                            npuFailureNote = "NPU compiler delegated 0 ops; using GPU/CPU cache."
                        }
                    } catch (t: Throwable) {
                        npuFailureNote = "NPU AoT unsupported (${t.message?.take(90)}); built GPU/CPU cache."
                        DebugLogManager.logWarn(TAG, "LiteRT NPU AoT fell back to GPU/CPU for ${target.displayName}: ${t.message}")
                    } finally {
                        runCatching { env.close() }
                        if (computeCompiledCacheBytes(npuCacheDir) == 0L || npuFailureNote != null) {
                            runCatching { DesertAntModelStorage.deleteModelDirectoryTree(npuCacheDir) }
                        }
                    }
                }
            } else if (profile.vendor == NpuVendor.SAMSUNG_EXYNOS) {
                npuFailureNote =
                    "Exynos AI LiteCore ENN executes pre-compiled SoC models; built GPU/CPU cache for portable graphs."
            }

            // Path B1: GPU OpenCL serialized program cache (works on Exynos Xclipse, Adreno, Mali)
            _compileState.value = _compileState.value.copy(
                statusMessage = "Pre-compiling ${target.displayName} GPU OpenCL cache..."
            )
            val gpuCacheDir = File(compiledDir, LITERT_GPU_SUBDIR).apply { mkdirs() }
            try {
                val gpuOpts = CompiledModel.Options(Accelerator.GPU).apply {
                    gpuOptions = CompiledModel.GpuOptions(
                        precision = target.preferredGpuPrecision,
                        serializationDir = gpuCacheDir.absolutePath,
                        modelCacheKey = "${target.cacheKeyPrefix}_gpu_aot",
                        serializeProgramCache = true
                    )
                }
                CompiledModel.create(target.sourceFile.absolutePath, gpuOpts).close()
                val gpuBytes = computeCompiledCacheBytes(gpuCacheDir)
                if (gpuBytes > 0L) {
                    val elapsed = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L)
                    val label = "GPU OpenCL AoT Cache (${profile.npuArchitecture})"
                    writeCompiledMetadata(
                        compiledDir = compiledDir,
                        status = AotCompileState.COMPILED.name,
                        artifactKind = AotArtifactKind.LITERT_GPU_CACHE,
                        sourceFingerprint = srcFp,
                        backendLabel = label,
                        compileDurationMs = elapsed,
                        compiledSubgraphs = 1,
                        totalSubgraphs = 1,
                        errorMessage = npuFailureNote
                    )
                    return AotCompiledInfo(
                        state = AotCompileState.COMPILED,
                        artifactKind = AotArtifactKind.LITERT_GPU_CACHE,
                        cacheBytes = gpuBytes,
                        backendLabel = label,
                        compileDurationMs = elapsed,
                        compiledSubgraphs = 1,
                        totalSubgraphs = 1,
                        errorMessage = npuFailureNote
                    )
                }
            } catch (t: Throwable) {
                DebugLogManager.logWarn(TAG, "GPU OpenCL AoT cache failed for ${target.displayName}: ${t.message}")
            }
            runCatching { DesertAntModelStorage.deleteModelDirectoryTree(gpuCacheDir) }

            // Path B2: CPU XNNPACK weight cache
            _compileState.value = _compileState.value.copy(
                statusMessage = "Building ${target.displayName} XNNPACK CPU weight cache..."
            )
            val xnnCacheDir = File(compiledDir, LITERT_XNN_SUBDIR).apply { mkdirs() }
            val xnnCacheFile = File(xnnCacheDir, "${target.cacheKeyPrefix}_xnn.cache")
            val cpuOpts = CompiledModel.Options(Accelerator.CPU).apply {
                cpuOptions = CompiledModel.CpuOptions(
                    numThreads = profile.recommendedCpuThreads,
                    xnnPackFlags = null,
                    xnnPackWeightCachePath = xnnCacheFile.absolutePath
                )
            }
            CompiledModel.create(target.sourceFile.absolutePath, cpuOpts).close()
            val xnnBytes = computeCompiledCacheBytes(xnnCacheDir)
            if (xnnBytes > 0L) {
                val elapsed = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L)
                val label = "CPU XNNPACK Cache (${profile.recommendedCpuThreads}t)"
                writeCompiledMetadata(
                    compiledDir = compiledDir,
                    status = AotCompileState.COMPILED.name,
                    artifactKind = AotArtifactKind.LITERT_XNNPACK_CACHE,
                    sourceFingerprint = srcFp,
                    backendLabel = label,
                    compileDurationMs = elapsed,
                    compiledSubgraphs = 1,
                    totalSubgraphs = 1,
                    errorMessage = npuFailureNote
                )
                return AotCompiledInfo(
                    state = AotCompileState.COMPILED,
                    artifactKind = AotArtifactKind.LITERT_XNNPACK_CACHE,
                    cacheBytes = xnnBytes,
                    backendLabel = label,
                    compileDurationMs = elapsed,
                    compiledSubgraphs = 1,
                    totalSubgraphs = 1,
                    errorMessage = npuFailureNote
                )
            }

            val err = "No persistent AoT or weight cache generated for ${target.displayName}."
            writeCompiledMetadata(
                compiledDir = compiledDir,
                status = AotCompileState.FAILED.name,
                artifactKind = null,
                sourceFingerprint = srcFp,
                backendLabel = null,
                compileDurationMs = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L),
                errorMessage = err
            )
            return AotCompiledInfo(AotCompileState.FAILED, null, 0L, null, 0L, errorMessage = err)
        } finally {
            runCatching { lockFile.delete() }
        }
    }

    private fun compileOnnxModelSet(
        appContext: Context,
        target: AotCompileTarget.OnnxModelSet,
        compiledDir: File
    ): AotCompiledInfo {
        val existingFiles = target.onnxFiles.filter { it.isFile && it.length() > 0L }
        if (existingFiles.isEmpty()) {
            val msg = "Download ${target.displayName} first before compiling."
            return AotCompiledInfo(AotCompileState.FAILED, null, 0L, null, 0L, errorMessage = msg)
        }

        val srcFp = sourceFingerprintForFiles(existingFiles)
        val profile = NpuHardwareManager.detectHardwareProfile()
        if (profile.vendor != NpuVendor.QUALCOMM_HEXAGON && !profile.hasFastRpcSupport) {
            val msg = if (profile.vendor == NpuVendor.SAMSUNG_EXYNOS) {
                "ONNX QNN AoT targets Snapdragon Hexagon HTP; Exynos uses NNAPI/XNNPACK for ONNX and Exynos AI LiteCore ENN for LiteRT models."
            } else {
                "ONNX NPU AoT (QNN EPContext) requires Qualcomm Hexagon HTP; ${profile.npuArchitecture} runs ONNX via NNAPI/XNNPACK."
            }
            writeCompiledMetadata(
                compiledDir = compiledDir,
                status = AotCompileState.UNSUPPORTED.name,
                artifactKind = null,
                sourceFingerprint = srcFp,
                backendLabel = null,
                compileDurationMs = 0L,
                errorMessage = msg
            )
            return AotCompiledInfo(AotCompileState.UNSUPPORTED, null, 0L, null, 0L, errorMessage = msg)
        }

        val jitDir = LiteRtNpuLibraryManager.resolveNpuDispatchDir(
            context = appContext,
            vendor = NpuVendor.QUALCOMM_HEXAGON,
            includeCompilerPlugin = false,
            includePrepareLib = true
        )
        val htpLib = jitDir?.let { File(it, "libQnnHtp.so") }?.takeIf { it.isFile }
        val prepareLib = jitDir?.let { File(it, LiteRtNpuLibraryManager.QAIRT_PREPARE_LIB_NAME) }?.takeIf { it.isFile }
        if (jitDir == null || htpLib == null || prepareLib == null) {
            val msg = "Qualcomm QAIRT HTP prepare libraries missing; cannot compile ONNX QNN AoT."
            return AotCompiledInfo(AotCompileState.FAILED, null, 0L, null, 0L, errorMessage = msg)
        }

        val baseDsp = profile.dspLibraryPath
            ?: "/vendor/lib/rfsa/adsp;/system/vendor/lib/rfsa/adsp;/vendor/dsp/cdsp"
        val dspPath = "${jitDir.absolutePath};$baseDsp"
        runCatching {
            Os.setenv("ADSP_LIBRARY_PATH", dspPath, true)
            Os.setenv("CDSP_LIBRARY_PATH", dspPath, true)
            Os.setenv("QNN_LIBRARY_PATH", jitDir.absolutePath, true)
        }

        clearCompiledCache(appContext, target.targetKey)
        compiledDir.mkdirs()
        val lockFile = File(compiledDir, LOCK_FILE)
        syncWriteText(lockFile, System.currentTimeMillis().toString())

        val startMs = SystemClock.elapsedRealtime()
        val compiledPairs = mutableListOf<Pair<File, File>>()
        var lastErr: String? = null
        val ortEnv = OrtEnvironment.getEnvironment()

        try {
            for ((idx, srcFile) in existingFiles.withIndex()) {
                _compileState.value = _compileState.value.copy(
                    statusMessage = "QNN AoT compiling ${srcFile.name} (${idx + 1}/${existingFiles.size})..."
                )
                val outFile = File(compiledDir, "${srcFile.nameWithoutExtension}_qnn_ctx.onnx")
                runCatching { outFile.delete() }
                val opts = OrtSession.SessionOptions()
                try {
                    opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                    opts.setIntraOpNumThreads(profile.recommendedCpuThreads.coerceAtLeast(1))
                    opts.setInterOpNumThreads(1)
                    opts.addQnn(
                        mapOf(
                            "backend_path" to htpLib.absolutePath,
                            "htp_performance_mode" to "sustained_high_performance",
                            "enable_htp_fp16_precision" to "1",
                            "htp_graph_finalization_optimization_mode" to "3"
                        )
                    )
                    opts.addConfigEntry("ep.context_enable", "1")
                    opts.addConfigEntry("ep.context_embed_mode", "1")
                    opts.addConfigEntry("ep.context_file_path", outFile.absolutePath)
                    ortEnv.createSession(srcFile.absolutePath, opts).use { }

                    if (outFile.isFile && outFile.length() > 0L && containsAsciiMarker(outFile, QNN_CONTEXT_MARKER)) {
                        compiledPairs.add(srcFile to outFile)
                    } else {
                        runCatching { outFile.delete() }
                        lastErr = "QNN HTP could not partition static EPContext ops in ${srcFile.name}."
                    }
                } catch (t: Throwable) {
                    runCatching { outFile.delete() }
                    lastErr = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
                    DebugLogManager.logWarn(TAG, "ONNX QNN AoT skipped ${srcFile.name}: $lastErr")
                } finally {
                    runCatching { opts.close() }
                }
            }

            val elapsed = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L)
            return if (compiledPairs.isNotEmpty()) {
                registerOnnxContextMappings(appContext, target.targetKey, compiledPairs)
                val bytes = computeCompiledCacheBytes(compiledDir)
                val label = "Qualcomm QNN HTP AoT (${compiledPairs.size}/${existingFiles.size} graphs)"
                writeCompiledMetadata(
                    compiledDir = compiledDir,
                    status = AotCompileState.COMPILED.name,
                    artifactKind = AotArtifactKind.ONNX_QNN_AOT,
                    sourceFingerprint = srcFp,
                    backendLabel = label,
                    compileDurationMs = elapsed,
                    compiledSubgraphs = compiledPairs.size,
                    totalSubgraphs = existingFiles.size,
                    errorMessage = lastErr
                )
                AotCompiledInfo(
                    state = AotCompileState.COMPILED,
                    artifactKind = AotArtifactKind.ONNX_QNN_AOT,
                    cacheBytes = bytes,
                    backendLabel = label,
                    compileDurationMs = elapsed,
                    compiledSubgraphs = compiledPairs.size,
                    totalSubgraphs = existingFiles.size,
                    errorMessage = lastErr
                )
            } else {
                purgeNonOpenFlowFiles(compiledDir)
                val msg = lastErr ?: "Graph uses dynamic shapes or ops not supported for offline QNN HTP EPContext."
                writeCompiledMetadata(
                    compiledDir = compiledDir,
                    status = AotCompileState.FAILED.name,
                    artifactKind = null,
                    sourceFingerprint = srcFp,
                    backendLabel = null,
                    compileDurationMs = elapsed,
                    compiledSubgraphs = 0,
                    totalSubgraphs = existingFiles.size,
                    errorMessage = msg
                )
                AotCompiledInfo(
                    state = AotCompileState.FAILED,
                    artifactKind = null,
                    cacheBytes = 0L,
                    backendLabel = null,
                    compileDurationMs = elapsed,
                    compiledSubgraphs = 0,
                    totalSubgraphs = existingFiles.size,
                    errorMessage = msg
                )
            }
        } finally {
            runCatching { lockFile.delete() }
        }
    }

    private fun compileLocalLlmLiteRtLm(
        appContext: Context,
        target: AotCompileTarget.LocalLlmLiteRtLm,
        compiledDir: File
    ): AotCompiledInfo {
        if (!target.modelFile.isFile || target.modelFile.length() <= 0L) {
            val msg = "Download ${target.llmChoice.title} first before compiling."
            return AotCompiledInfo(AotCompileState.FAILED, null, 0L, null, 0L, errorMessage = msg)
        }
        val srcFp = sourceFingerprintForFile(target.modelFile)
        val profile = NpuHardwareManager.detectHardwareProfile()
        if (!profile.hasHardwareNpu ||
            !LiteRtNpuLibraryManager.hasOnDeviceCompilerPlugin(appContext, profile.vendor)
        ) {
            val msg = if (profile.vendor == NpuVendor.SAMSUNG_EXYNOS) {
                "Exynos AI LiteCore compiler plugin is host-only; ${target.llmChoice.title} runs best via GPU OpenCL or CPU XNNPACK."
            } else {
                "No on-device LiteRT NPU compiler plugin available for ${profile.npuArchitecture}."
            }
            writeCompiledMetadata(
                compiledDir = compiledDir,
                status = AotCompileState.UNSUPPORTED.name,
                artifactKind = null,
                sourceFingerprint = srcFp,
                backendLabel = null,
                compileDurationMs = 0L,
                errorMessage = msg
            )
            return AotCompiledInfo(AotCompileState.UNSUPPORTED, null, 0L, null, 0L, errorMessage = msg)
        }

        val jitDir = LiteRtNpuLibraryManager.resolveNpuDispatchDir(
            context = appContext,
            vendor = profile.vendor,
            includeCompilerPlugin = true,
            includePrepareLib = true
        )
        if (jitDir == null || !jitDir.isDirectory) {
            val msg = "Vendor NPU runtime libraries unavailable on this device."
            return AotCompiledInfo(AotCompileState.FAILED, null, 0L, null, 0L, errorMessage = msg)
        }

        clearCompiledCache(appContext, target.targetKey)
        compiledDir.mkdirs()
        val npuDir = File(compiledDir, LITERT_LM_NPU_SUBDIR).apply { mkdirs() }
        val lockFile = File(compiledDir, LOCK_FILE)
        syncWriteText(lockFile, System.currentTimeMillis().toString())
        val startMs = SystemClock.elapsedRealtime()
        var engine: Engine? = null

        try {
            _compileState.value = _compileState.value.copy(
                statusMessage = "Compiling ${target.llmChoice.title} on ${profile.npuArchitecture}..."
            )
            if (profile.vendor == NpuVendor.QUALCOMM_HEXAGON || profile.hasFastRpcSupport) {
                val baseDsp = profile.dspLibraryPath
                    ?: "/vendor/lib/rfsa/adsp;/system/vendor/lib/rfsa/adsp;/vendor/dsp/cdsp"
                val dspPath = "${jitDir.absolutePath};$baseDsp"
                runCatching {
                    Os.setenv("ADSP_LIBRARY_PATH", dspPath, true)
                    Os.setenv("CDSP_LIBRARY_PATH", dspPath, true)
                    Os.setenv("QNN_LIBRARY_PATH", jitDir.absolutePath, true)
                }
            }

            val config = EngineConfig(
                modelPath = target.modelFile.absolutePath,
                backend = Backend.NPU(nativeLibraryDir = jitDir.absolutePath),
                visionBackend = null,
                audioBackend = null,
                maxNumTokens = target.llmChoice.preferredMaxContextTokens.coerceAtMost(2_048),
                cacheDir = npuDir.absolutePath,
                activationDataType = GemmaTextProcessor.preferredActivationDataType(
                    llmChoice = target.llmChoice,
                    isCpuBackend = false
                )
            )
            ExperimentalFlags.enableBenchmark = false
            ExperimentalFlags.enableSpeculativeDecoding = false
            ExperimentalFlags.filterChannelContentFromKvCache = target.llmChoice.supportsThinking
            engine = Engine(config)
            engine.initialize()
            runCatching { engine.close() }
            engine = null

            val elapsed = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L)
            val cacheBytes = computeCompiledCacheBytes(npuDir)
            return if (cacheBytes > 0L) {
                val label = "${profile.npuArchitecture} (LiteRT-LM NPU AoT)"
                writeCompiledMetadata(
                    compiledDir = compiledDir,
                    status = AotCompileState.COMPILED.name,
                    artifactKind = AotArtifactKind.LITERT_LM_NPU_AOT,
                    sourceFingerprint = srcFp,
                    backendLabel = label,
                    compileDurationMs = elapsed,
                    compiledSubgraphs = 1,
                    totalSubgraphs = 1
                )
                AotCompiledInfo(
                    state = AotCompileState.COMPILED,
                    artifactKind = AotArtifactKind.LITERT_LM_NPU_AOT,
                    cacheBytes = cacheBytes,
                    backendLabel = label,
                    compileDurationMs = elapsed,
                    compiledSubgraphs = 1,
                    totalSubgraphs = 1
                )
            } else {
                purgeNonOpenFlowFiles(compiledDir)
                val msg = "${target.llmChoice.title} is not NPU-partitionable on this SoC (will use GPU/CPU)."
                writeCompiledMetadata(
                    compiledDir = compiledDir,
                    status = AotCompileState.FAILED.name,
                    artifactKind = null,
                    sourceFingerprint = srcFp,
                    backendLabel = null,
                    compileDurationMs = elapsed,
                    errorMessage = msg
                )
                AotCompiledInfo(AotCompileState.FAILED, null, 0L, null, elapsed, errorMessage = msg)
            }
        } catch (t: Throwable) {
            runCatching { engine?.close() }
            purgeNonOpenFlowFiles(compiledDir)
            val elapsed = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L)
            val msg = t.message?.takeIf { it.isNotBlank() }
                ?: "${target.llmChoice.title} NPU AoT compile failed (will use GPU/CPU)."
            writeCompiledMetadata(
                compiledDir = compiledDir,
                status = AotCompileState.FAILED.name,
                artifactKind = null,
                sourceFingerprint = srcFp,
                backendLabel = null,
                compileDurationMs = elapsed,
                errorMessage = msg
            )
            return AotCompiledInfo(AotCompileState.FAILED, null, 0L, null, elapsed, errorMessage = msg)
        } finally {
            runCatching { lockFile.delete() }
        }
    }
}
