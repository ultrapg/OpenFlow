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

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.system.Os
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.BackendType
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.ExperimentalFlags
import com.google.ai.edge.litertlm.Modality
import com.google.ai.edge.litertlm.ModelInfo
import com.google.ai.edge.litertlm.SpeculativeDecodingConfig
import com.google.ai.edge.litertlm.SpeculativeDecodingMode
import com.voicebubble.openflow.core.debug.DebugLogManager
import com.voicebubble.openflow.settings.DesertAntModel
import com.voicebubble.openflow.settings.DesertAntModelStorage
import com.voicebubble.openflow.settings.ExynosAotSoc
import com.voicebubble.openflow.settings.LlmModelChoice
import com.voicebubble.openflow.settings.LlmRuntimeBackend
import com.voicebubble.openflow.settings.ModelSettings
import com.voicebubble.openflow.settings.ParakeetUltraAotSoc
import com.voicebubble.openflow.settings.ParakeetUltraVariant
import com.voicebubble.openflow.settings.ParakeetV3AotSoc
import com.voicebubble.openflow.settings.ParakeetV3Variant
import com.voicebubble.openflow.settings.SttEngine
import com.voicebubble.openflow.settings.VozVariant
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
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean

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
    LITERT_LM_NPU_AOT("LiteRT-LM NPU AoT"),
    LITERT_GPU_CACHE("GPU OpenCL AoT Cache"),
    LITERT_CPU_CACHE("CPU XNNPACK Cache");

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

    class LocalLlmLiteRtLm(
        val llmChoice: LlmModelChoice,
        val modelFile: File,
        val precompiledSocLabel: String? = null
    ) : AotCompileTarget(
        targetKey = "llm_${llmChoice.id}",
        displayName = llmChoice.title
    )
}

/**
 * On-device AoT compiler for OpenFlow's LiteRT NPU, LiteRT-LM NPU, and GPU OpenCL AoT targets
 * with persistent crash recovery and automatic suppression when a model/device is unsupported.
 */
object OnDeviceAotCompiler {

    private const val TAG = "OnDeviceAotCompiler"
    const val RUNTIME_VERSION_STAMP = "litert_2.4.2_lm_0.19.1_qnn_2.52_exynos_v4_voz_aot"
    private const val COMPILED_ROOT_DIR = "openflow_aot_compiled"
    internal const val META_FILE = "_openflow_aot_meta.json"
    internal const val LOCK_FILE = "_openflow_aot_compile.lock"
    internal const val LITERT_NPU_SUBDIR = "litert_npu"
    internal const val LITERT_GPU_SUBDIR = "litert_gpu"
    internal const val LITERT_CPU_SUBDIR = "litert_cpu"
    internal const val LITERT_LM_NPU_SUBDIR = "litertlm_npu"

    internal val SUPPORTED_AOT_TARGET_KEYS: Set<String> = setOf(
        "stt_voz_litert_fp16",
        "stt_parakeet_ultra_litert_npu",
        "stt_parakeet_ultra_litert_fp16",
        "stt_parakeet_v3_litert_npu",
        "stt_parakeet_v3_litert_int8"
    )

    private val compileScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val compileMutex = Mutex()
    private val legacyCleanupDone = AtomicBoolean(false)

    private val _compileState = MutableStateFlow(AotCompileSessionState())
    val compileState: StateFlow<AotCompileSessionState> = _compileState.asStateFlow()

    fun compiledRootDir(context: Context): File =
        File(context.applicationContext.noBackupFilesDir, COMPILED_ROOT_DIR)

    fun compiledTargetDir(context: Context, targetKey: String): File =
        File(compiledRootDir(context), targetKey)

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

    internal fun purgeUnsupportedLegacyCachesInDir(root: File) {
        if (!root.isDirectory) return
        val legacyIndex = File(root, "onnx_ctx_map.json")
        if (legacyIndex.exists()) {
            runCatching { legacyIndex.delete() }
        }
        root.listFiles()?.forEach { child ->
            if (child.isDirectory && child.name !in SUPPORTED_AOT_TARGET_KEYS) {
                runCatching { DesertAntModelStorage.deleteModelDirectoryTree(child) }
            }
        }
    }

    fun purgeUnsupportedLegacyCaches(context: Context) {
        if (!legacyCleanupDone.compareAndSet(false, true)) return
        purgeUnsupportedLegacyCachesInDir(compiledRootDir(context.applicationContext))
    }

    internal fun inspectLiteRtLmNpuSupport(modelFile: File): Boolean? {
        if (!modelFile.isFile || modelFile.length() <= 0L) return null
        return try {
            ModelInfo.from(modelFile.absolutePath).use { info ->
                val backends = runCatching { info.supportedBackends(Modality.TEXT) }.getOrNull()
                if (backends.isNullOrEmpty()) null else BackendType.NPU in backends
            }
        } catch (_: Throwable) {
            null
        }
    }

    internal fun isUnsupportedAotThrowable(message: String?): Boolean {
        val lower = message?.lowercase() ?: return false
        return lower.contains("not supported") ||
            lower.contains("unsupported") ||
            lower.contains("ort_invalid_argument") ||
            lower.contains("not npu-partitionable") ||
            lower.contains("delegated 0") ||
            lower.contains("invalid backend") ||
            lower.contains("backend not found") ||
            lower.contains("no npu")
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

            val isFresh = metaSrcFp == expectedSourceFingerprint &&
                metaFp == buildFingerprint &&
                metaRuntime == runtimeVersion

            when {
                status == AotCompileState.FAILED.name -> if (isFresh) {
                    AotCompiledInfo(
                        state = AotCompileState.FAILED,
                        artifactKind = artifactKind,
                        cacheBytes = cacheBytes,
                        backendLabel = backendLabel,
                        compileDurationMs = durationMs,
                        compiledSubgraphs = compiledSubgraphs,
                        totalSubgraphs = totalSubgraphs,
                        errorMessage = errMsg ?: "On-device AoT compilation failed"
                    )
                } else {
                    AotCompiledInfo(
                        state = AotCompileState.NOT_COMPILED,
                        artifactKind = null,
                        cacheBytes = 0L,
                        backendLabel = null,
                        compileDurationMs = 0L
                    )
                }
                status == AotCompileState.UNSUPPORTED.name -> if (isFresh) {
                    AotCompiledInfo(
                        state = AotCompileState.UNSUPPORTED,
                        artifactKind = artifactKind,
                        cacheBytes = cacheBytes,
                        backendLabel = backendLabel,
                        compileDurationMs = durationMs,
                        errorMessage = errMsg
                    )
                } else {
                    AotCompiledInfo(
                        state = AotCompileState.NOT_COMPILED,
                        artifactKind = null,
                        cacheBytes = 0L,
                        backendLabel = null,
                        compileDurationMs = 0L
                    )
                }
                status == AotCompileState.COMPILED.name && cacheBytes > 0L -> {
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

    internal fun supportsSttAotCompilation(engine: SttEngine, settings: ModelSettings): Boolean = when (engine) {
        SttEngine.VOZ_EAR ->
            !settings.remoteVozEnabled && settings.vozVariant == VozVariant.LITERT_FP16
        SttEngine.PARAKEET_ULTRA ->
            settings.parakeetUltraVariant == ParakeetUltraVariant.LITERT_NPU ||
                settings.parakeetUltraVariant == ParakeetUltraVariant.LITERT_FP16
        SttEngine.PARAKEET_V3 ->
            settings.parakeetV3Variant == ParakeetV3Variant.LITERT_NPU ||
                settings.parakeetV3Variant == ParakeetV3Variant.LITERT_INT8
        else -> false
    }

    internal fun supportsLocalAiAotCompilation(
        llmChoice: LlmModelChoice,
        hasCustomNpuModelFile: Boolean,
        hasOnDeviceNpuCompilerPlugin: Boolean
    ): Boolean {
        if (llmChoice.runtimeBackend != LlmRuntimeBackend.LITERT_LM) return false
        if (!hasOnDeviceNpuCompilerPlugin) return false
        return llmChoice.supportsNpuBackend || hasCustomNpuModelFile
    }

    fun resolveSttTarget(context: Context, settings: ModelSettings): AotCompileTarget? {
        if (!supportsSttAotCompilation(settings.activeSttEngine, settings)) return null
        val appContext = context.applicationContext
        return when (settings.activeSttEngine) {
            SttEngine.VOZ_EAR -> {
                val modelDir = DesertAntModelStorage.vozRevisionDir(appContext, VozVariant.LITERT_FP16)
                AotCompileTarget.SttLiteRt(
                    targetKey = "stt_voz_litert_fp16",
                    displayName = "Voz (FP16 LiteRT)",
                    sourceFile = File(modelDir, "encoder.tflite"),
                    precompiledSocLabel = null,
                    cacheKeyPrefix = "voz_litert_f16",
                    preferredGpuPrecision = CompiledModel.GpuOptions.Precision.FP16
                )
            }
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
                            aotSoc != null && aotFile != null -> AotCompileTarget.SttLiteRt(
                                targetKey = "stt_parakeet_ultra_${variant.id}",
                                displayName = "Parakeet Ultra (${variant.shortLabel})",
                                sourceFile = aotFile,
                                precompiledSocLabel = aotSoc.chipDisplayName,
                                cacheKeyPrefix = "parakeet_ultra_npu",
                                preferredGpuPrecision = CompiledModel.GpuOptions.Precision.FP16
                            )
                            exynosSoc != null && exynosFile != null -> AotCompileTarget.SttLiteRt(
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
                    else -> null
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
                            aotSoc != null && aotFile != null -> AotCompileTarget.SttLiteRt(
                                targetKey = "stt_parakeet_v3_${variant.id}",
                                displayName = "Parakeet V3 (${variant.shortLabel})",
                                sourceFile = aotFile,
                                precompiledSocLabel = aotSoc.chipDisplayName,
                                cacheKeyPrefix = "parakeet_v3_npu",
                                preferredGpuPrecision = CompiledModel.GpuOptions.Precision.FP32
                            )
                            exynosSoc != null && exynosFile != null -> AotCompileTarget.SttLiteRt(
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
                    else -> null
                }
            }
            else -> null
        }
    }

    fun resolveLocalAiTarget(
        context: Context,
        llmChoice: LlmModelChoice,
        settings: ModelSettings = ModelSettings.load(context)
    ): AotCompileTarget? {
        if (llmChoice.runtimeBackend != LlmRuntimeBackend.LITERT_LM) return null
        val appContext = context.applicationContext
        val modelDir = DesertAntModelStorage.modelRevisionDir(appContext, llmChoice.desertAntModel)
        if (llmChoice == LlmModelChoice.GEMMA_4_E2B) {
            return null
        }
        val npuVariant = File(modelDir, llmChoice.modelFileName.replace(".litertlm", "_npu.litertlm"))
        val profile = NpuHardwareManager.detectHardwareProfile()
        val hasPlugin = profile.hasHardwareNpu &&
            LiteRtNpuLibraryManager.hasOnDeviceCompilerPlugin(appContext, profile.vendor)
        if (!supportsLocalAiAotCompilation(
                llmChoice = llmChoice,
                hasCustomNpuModelFile = npuVariant.isFile,
                hasOnDeviceNpuCompilerPlugin = hasPlugin
            )
        ) {
            return null
        }
        val targetFile = if (npuVariant.isFile) npuVariant else File(modelDir, llmChoice.modelFileName)
        return AotCompileTarget.LocalLlmLiteRtLm(llmChoice, targetFile)
    }

    fun hardwareAoTCapabilitySummary(context: Context): String {
        val appContext = context.applicationContext
        val profile = NpuHardwareManager.detectHardwareProfile()
        return when (profile.vendor) {
            NpuVendor.QUALCOMM_HEXAGON,
            NpuVendor.MEDIATEK_NEUROPILOT,
            NpuVendor.GOOGLE_TENSOR -> {
                val hasPlugin = LiteRtNpuLibraryManager.hasOnDeviceCompilerPlugin(appContext, profile.vendor)
                if (hasPlugin) {
                    "${profile.npuArchitecture} · LiteRT NPU AoT Ready"
                } else {
                    "${profile.npuArchitecture} · GPU OpenCL AoT"
                }
            }
            NpuVendor.SAMSUNG_EXYNOS -> {
                val hasEnn = LiteRtNpuLibraryManager.hasSamsungEnnSystemRuntime()
                val hasPlugin = LiteRtNpuLibraryManager.hasOnDeviceCompilerPlugin(appContext, profile.vendor)
                when {
                    hasPlugin -> "${profile.npuArchitecture} · Exynos AI LiteCore NPU AoT Ready"
                    hasEnn -> "${profile.npuArchitecture} · Exynos AI LiteCore ENN Dispatch + GPU OpenCL AoT"
                    else -> "${profile.npuArchitecture} · GPU OpenCL AoT"
                }
            }
            else -> "GPU OpenCL AoT"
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

        if (target is AotCompileTarget.LocalLlmLiteRtLm &&
            target.precompiledSocLabel != null &&
            target.modelFile.isFile
        ) {
            return AotCompiledInfo(
                state = AotCompileState.PRECOMPILED_AOT,
                artifactKind = AotArtifactKind.PRECOMPILED_NPU_AOT,
                cacheBytes = target.modelFile.length(),
                backendLabel = target.precompiledSocLabel,
                compileDurationMs = 0L
            )
        }

        if (target is AotCompileTarget.LocalLlmLiteRtLm &&
            target.modelFile.isFile &&
            inspectLiteRtLmNpuSupport(target.modelFile) == false
        ) {
            return AotCompiledInfo(
                state = AotCompileState.UNSUPPORTED,
                artifactKind = null,
                cacheBytes = 0L,
                backendLabel = null,
                compileDurationMs = 0L,
                errorMessage = "${target.llmChoice.title} does not support NPU AoT."
            )
        }

        val srcFp = when (target) {
            is AotCompileTarget.SttLiteRt -> sourceFingerprintForFile(target.sourceFile)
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
            AotArtifactKind.LITERT_CPU_CACHE -> File(compiledDir, LITERT_CPU_SUBDIR)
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

    fun clearCompiledCache(context: Context, targetKey: String) {
        val appContext = context.applicationContext
        val compiledDir = compiledTargetDir(appContext, targetKey)
        if (compiledDir.exists()) {
            DesertAntModelStorage.deleteModelDirectoryTree(compiledDir)
            DesertAntModelStorage.notifyStorageChanged()
        }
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
                    lastError = if (result.state == AotCompileState.FAILED) {
                        result.errorMessage
                    } else null
                )
                DesertAntModelStorage.notifyStorageChanged()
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
                            npuFailureNote = "NPU compiler delegated 0 ops; using GPU OpenCL cache."
                        }
                    } catch (t: Throwable) {
                        npuFailureNote = "NPU AoT unsupported (${t.message?.take(90)}); built GPU OpenCL cache."
                        DebugLogManager.logWarn(TAG, "LiteRT NPU AoT fell back to GPU OpenCL cache for ${target.displayName}: ${t.message}")
                    } finally {
                        runCatching { env.close() }
                        if (computeCompiledCacheBytes(npuCacheDir) == 0L || npuFailureNote != null) {
                            runCatching { DesertAntModelStorage.deleteModelDirectoryTree(npuCacheDir) }
                        }
                    }
                }
            } else if (profile.vendor == NpuVendor.SAMSUNG_EXYNOS) {
                npuFailureNote =
                    "Exynos AI LiteCore ENN executes pre-compiled SoC models; built GPU OpenCL cache for portable graphs."
            }

            // Path B: GPU OpenCL serialized program cache (works on Exynos Xclipse, Adreno, Mali)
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

            // Path C: Persistent CPU XNNPACK packed weight cache
            _compileState.value = _compileState.value.copy(
                statusMessage = "Building ${target.displayName} CPU XNNPACK cache..."
            )
            val cpuCacheDir = File(compiledDir, LITERT_CPU_SUBDIR).apply { mkdirs() }
            try {
                val xnnCacheFile = File(cpuCacheDir, "${target.cacheKeyPrefix}_xnn.cache")
                val cpuOpts = CompiledModel.Options(Accelerator.CPU).apply {
                    cpuOptions = CompiledModel.CpuOptions(
                        numThreads = profile.recommendedCpuThreads,
                        xnnPackFlags = null,
                        xnnPackWeightCachePath = xnnCacheFile.absolutePath
                    )
                }
                CompiledModel.create(target.sourceFile.absolutePath, cpuOpts).close()
                val cpuBytes = computeCompiledCacheBytes(cpuCacheDir)
                if (cpuBytes > 0L) {
                    val elapsed = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L)
                    val label = "CPU XNNPACK Cache (${profile.recommendedCpuThreads} threads)"
                    writeCompiledMetadata(
                        compiledDir = compiledDir,
                        status = AotCompileState.COMPILED.name,
                        artifactKind = AotArtifactKind.LITERT_CPU_CACHE,
                        sourceFingerprint = srcFp,
                        backendLabel = label,
                        compileDurationMs = elapsed,
                        compiledSubgraphs = 1,
                        totalSubgraphs = 1,
                        errorMessage = npuFailureNote
                    )
                    return AotCompiledInfo(
                        state = AotCompileState.COMPILED,
                        artifactKind = AotArtifactKind.LITERT_CPU_CACHE,
                        cacheBytes = cpuBytes,
                        backendLabel = label,
                        compileDurationMs = elapsed,
                        compiledSubgraphs = 1,
                        totalSubgraphs = 1,
                        errorMessage = npuFailureNote
                    )
                }
            } catch (t: Throwable) {
                DebugLogManager.logWarn(TAG, "CPU XNNPACK cache build failed for ${target.displayName}: ${t.message}")
            }
            purgeNonOpenFlowFiles(compiledDir)

            val elapsed = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L)
            val err = "On-device AoT is not supported for ${target.displayName} on this device."
            writeCompiledMetadata(
                compiledDir = compiledDir,
                status = AotCompileState.UNSUPPORTED.name,
                artifactKind = null,
                sourceFingerprint = srcFp,
                backendLabel = null,
                compileDurationMs = elapsed,
                errorMessage = err
            )
            return AotCompiledInfo(AotCompileState.UNSUPPORTED, null, 0L, null, elapsed, errorMessage = err)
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
        if (target.precompiledSocLabel != null) {
            return AotCompiledInfo(
                state = AotCompileState.PRECOMPILED_AOT,
                artifactKind = AotArtifactKind.PRECOMPILED_NPU_AOT,
                cacheBytes = target.modelFile.length(),
                backendLabel = target.precompiledSocLabel,
                compileDurationMs = 0L
            )
        }
        val srcFp = sourceFingerprintForFile(target.modelFile)
        if (inspectLiteRtLmNpuSupport(target.modelFile) == false) {
            clearCompiledCache(appContext, target.targetKey)
            val msg = "${target.llmChoice.title} does not support NPU AoT."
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
        val profile = NpuHardwareManager.detectHardwareProfile()
        if (!profile.hasHardwareNpu ||
            !LiteRtNpuLibraryManager.hasOnDeviceCompilerPlugin(appContext, profile.vendor)
        ) {
            clearCompiledCache(appContext, target.targetKey)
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
                val existingAdsp = runCatching { Os.getenv("ADSP_LIBRARY_PATH") }.getOrNull()
                val existingCdsp = runCatching { Os.getenv("CDSP_LIBRARY_PATH") }.getOrNull()
                val dspPath = NpuHardwareManager.mergeDspLibraryPath(
                    prependDir = jitDir.absolutePath,
                    existingEnv = listOfNotNull(existingAdsp, existingCdsp).joinToString(";"),
                    fallbackBase = baseDsp
                )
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
                    isCpuBackend = false,
                    isNpuBackend = true
                ),
                speculativeDecodingConfig = SpeculativeDecodingConfig(mode = SpeculativeDecodingMode.OFF)
            )
            ExperimentalFlags.enableBenchmark = false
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
                    status = AotCompileState.UNSUPPORTED.name,
                    artifactKind = null,
                    sourceFingerprint = srcFp,
                    backendLabel = null,
                    compileDurationMs = elapsed,
                    errorMessage = msg
                )
                AotCompiledInfo(AotCompileState.UNSUPPORTED, null, 0L, null, elapsed, errorMessage = msg)
            }
        } catch (t: Throwable) {
            runCatching { engine?.close() }
            purgeNonOpenFlowFiles(compiledDir)
            val elapsed = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L)
            val msg = t.message?.takeIf { it.isNotBlank() }
                ?: "${target.llmChoice.title} NPU AoT compile failed (will use GPU/CPU)."
            val isUnsupported = t is IllegalArgumentException ||
                t is UnsupportedOperationException ||
                isUnsupportedAotThrowable(t.message)
            val resultState = if (isUnsupported) AotCompileState.UNSUPPORTED else AotCompileState.FAILED
            writeCompiledMetadata(
                compiledDir = compiledDir,
                status = resultState.name,
                artifactKind = null,
                sourceFingerprint = srcFp,
                backendLabel = null,
                compileDurationMs = elapsed,
                errorMessage = msg
            )
            return AotCompiledInfo(resultState, null, 0L, null, elapsed, errorMessage = msg)
        } finally {
            runCatching { lockFile.delete() }
        }
    }
}
