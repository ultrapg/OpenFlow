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
import com.google.ai.edge.litertlm.ActivationDataType
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.ExperimentalFlags
import com.google.ai.edge.litertlm.LogSeverity
import com.voicebubble.openflow.core.debug.DebugLogManager
import com.voicebubble.openflow.settings.DesertAntModelStorage
import com.voicebubble.openflow.settings.LlmModelChoice
import com.voicebubble.openflow.settings.LlmRuntimeBackend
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

enum class NpuCompileState {
    NOT_COMPILED,
    COMPILING,
    COMPILED,
    STALE,
    FAILED
}

data class CompiledNpuModelInfo(
    val state: NpuCompileState,
    val cacheBytes: Long,
    val backendLabel: String?,
    val compileDurationMs: Long,
    val errorMessage: String?
)

data class NpuCompileSessionState(
    val isCompiling: Boolean = false,
    val activeModel: LlmModelChoice? = null,
    val statusMessage: String = "",
    val lastResultMessage: String? = null,
    val lastError: String? = null
)

/**
 * Experimental one-time on-device NPU compiler for `LITERT_LM` cleanup models (`S1-mini` and
 * `Gemma 4 E2B`).
 *
 * Runs LiteRT-LM's on-device NPU JIT/AOT compiler plugin once after model download (or on manual
 * user trigger) into `noBackupFilesDir/openflow_npu_compiled/<modelId>` and closes the engine so
 * future dictation loads reuse the precompiled binary immediately without repeating compilation.
 */
object OnDeviceNpuCompiler {

    private const val TAG = "OnDeviceNpuCompiler"
    const val RUNTIME_VERSION_STAMP = "litert_2.3.2_lm_0.19.0"
    private const val COMPILED_ROOT_DIR = "openflow_npu_compiled"
    internal const val META_FILE = "_openflow_compiled_meta.json"
    internal const val LOCK_FILE = "_openflow_npu_compile.lock"

    private val compileScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val compileMutex = Mutex()

    private val _compileState = MutableStateFlow(NpuCompileSessionState())
    val compileState: StateFlow<NpuCompileSessionState> = _compileState.asStateFlow()

    fun compiledRootDir(context: Context): File =
        File(context.applicationContext.noBackupFilesDir, COMPILED_ROOT_DIR)

    fun compiledCacheDir(context: Context, llmChoice: LlmModelChoice): File =
        File(compiledRootDir(context), llmChoice.id)

    private fun currentBuildFingerprint(): String =
        runCatching { Build.FINGERPRINT }.getOrDefault("unknown").ifBlank { "unknown" }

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

    internal fun inspectCompiledDirectory(
        compiledDir: File,
        modelFileSize: Long,
        buildFingerprint: String = currentBuildFingerprint()
    ): CompiledNpuModelInfo {
        if (!compiledDir.exists()) {
            return CompiledNpuModelInfo(
                state = NpuCompileState.NOT_COMPILED,
                cacheBytes = 0L,
                backendLabel = null,
                compileDurationMs = 0L,
                errorMessage = null
            )
        }

        val lockFile = File(compiledDir, LOCK_FILE)
        val metaFile = File(compiledDir, META_FILE)
        if (lockFile.exists()) {
            runCatching { lockFile.delete() }
            purgeNonOpenFlowFiles(compiledDir)
            val crashMsg = "Previous on-device NPU compile crashed natively; using GPU/CPU"
            writeCompiledMetadata(
                compiledDir = compiledDir,
                status = NpuCompileState.FAILED.name,
                modelFileSize = modelFileSize,
                buildFingerprint = buildFingerprint,
                backendLabel = null,
                compileDurationMs = 0L,
                errorMessage = crashMsg
            )
            return CompiledNpuModelInfo(
                state = NpuCompileState.FAILED,
                cacheBytes = 0L,
                backendLabel = null,
                compileDurationMs = 0L,
                errorMessage = crashMsg
            )
        }

        val cacheBytes = computeCompiledCacheBytes(compiledDir)
        if (!metaFile.isFile) {
            return CompiledNpuModelInfo(
                state = NpuCompileState.NOT_COMPILED,
                cacheBytes = cacheBytes,
                backendLabel = null,
                compileDurationMs = 0L,
                errorMessage = null
            )
        }

        return try {
            val obj = JSONObject(metaFile.readText(Charsets.UTF_8))
            val status = obj.optString("status", NpuCompileState.NOT_COMPILED.name)
            val metaSize = obj.optLong("modelFileSize", -1L)
            val metaFp = obj.optString("buildFingerprint", "")
            val metaRuntime = obj.optString("runtimeVersion", "")
            val backendLabel = obj.optString("backendLabel", "").takeIf { it.isNotBlank() }
            val durationMs = obj.optLong("compileDurationMs", 0L).coerceAtLeast(0L)
            val errMsg = obj.optString("errorMessage", "").takeIf { it.isNotBlank() }

            when {
                status == NpuCompileState.FAILED.name -> CompiledNpuModelInfo(
                    state = NpuCompileState.FAILED,
                    cacheBytes = cacheBytes,
                    backendLabel = backendLabel,
                    compileDurationMs = durationMs,
                    errorMessage = errMsg ?: "On-device NPU compilation failed"
                )
                status == NpuCompileState.COMPILED.name && cacheBytes > 0L -> {
                    val isFresh = metaSize == modelFileSize &&
                        metaFp == buildFingerprint &&
                        metaRuntime == RUNTIME_VERSION_STAMP
                    CompiledNpuModelInfo(
                        state = if (isFresh) NpuCompileState.COMPILED else NpuCompileState.STALE,
                        cacheBytes = cacheBytes,
                        backendLabel = backendLabel,
                        compileDurationMs = durationMs,
                        errorMessage = null
                    )
                }
                else -> CompiledNpuModelInfo(
                    state = NpuCompileState.NOT_COMPILED,
                    cacheBytes = cacheBytes,
                    backendLabel = backendLabel,
                    compileDurationMs = durationMs,
                    errorMessage = errMsg
                )
            }
        } catch (_: Throwable) {
            CompiledNpuModelInfo(
                state = NpuCompileState.NOT_COMPILED,
                cacheBytes = cacheBytes,
                backendLabel = null,
                compileDurationMs = 0L,
                errorMessage = null
            )
        }
    }

    internal fun writeCompiledMetadata(
        compiledDir: File,
        status: String,
        modelFileSize: Long,
        buildFingerprint: String = currentBuildFingerprint(),
        backendLabel: String?,
        compileDurationMs: Long,
        errorMessage: String?
    ) {
        compiledDir.mkdirs()
        val obj = JSONObject().apply {
            put("status", status)
            put("modelFileSize", modelFileSize)
            put("buildFingerprint", buildFingerprint)
            put("runtimeVersion", RUNTIME_VERSION_STAMP)
            put("backendLabel", backendLabel ?: "")
            put("compileDurationMs", compileDurationMs)
            put("errorMessage", errorMessage ?: "")
            put("updatedAtMs", System.currentTimeMillis())
        }
        syncWriteText(File(compiledDir, META_FILE), obj.toString())
    }

    fun inspectStatus(context: Context, llmChoice: LlmModelChoice): CompiledNpuModelInfo {
        if (llmChoice.runtimeBackend != LlmRuntimeBackend.LITERT_LM) {
            return CompiledNpuModelInfo(
                state = NpuCompileState.NOT_COMPILED,
                cacheBytes = 0L,
                backendLabel = null,
                compileDurationMs = 0L,
                errorMessage = null
            )
        }
        val appContext = context.applicationContext
        val currentState = _compileState.value
        val compiledDir = compiledCacheDir(appContext, llmChoice)
        if (currentState.isCompiling && currentState.activeModel == llmChoice) {
            return CompiledNpuModelInfo(
                state = NpuCompileState.COMPILING,
                cacheBytes = computeCompiledCacheBytes(compiledDir),
                backendLabel = null,
                compileDurationMs = 0L,
                errorMessage = null
            )
        }
        val modelDir = DesertAntModelStorage.modelRevisionDir(appContext, llmChoice.desertAntModel)
        val modelFile = resolveCompileTargetFile(modelDir, llmChoice)
        val modelSize = if (modelFile.isFile) modelFile.length() else -1L
        return inspectCompiledDirectory(
            compiledDir = compiledDir,
            modelFileSize = modelSize
        )
    }

    fun hasValidCompiledCache(
        context: Context,
        llmChoice: LlmModelChoice,
        modelFile: File? = null
    ): Boolean {
        if (llmChoice.runtimeBackend != LlmRuntimeBackend.LITERT_LM) return false
        val appContext = context.applicationContext
        val resolvedFile = modelFile ?: resolveCompileTargetFile(
            DesertAntModelStorage.modelRevisionDir(appContext, llmChoice.desertAntModel),
            llmChoice
        )
        if (!resolvedFile.isFile) return false
        val info = inspectCompiledDirectory(
            compiledDir = compiledCacheDir(appContext, llmChoice),
            modelFileSize = resolvedFile.length()
        )
        return info.state == NpuCompileState.COMPILED
    }

    fun clearCompiledCache(context: Context, llmChoice: LlmModelChoice) {
        val appContext = context.applicationContext
        val compiledDir = compiledCacheDir(appContext, llmChoice)
        if (compiledDir.exists()) {
            DesertAntModelStorage.deleteModelDirectoryTree(compiledDir)
        }
        val runtimeCacheDir = File(appContext.cacheDir, "litert_llm_cache/${llmChoice.id}")
        if (runtimeCacheDir.exists()) {
            listOf("npu", "google_tensor").forEach { backendKey ->
                runCatching { File(runtimeCacheDir, "_openflow_crash_count_$backendKey.txt").delete() }
                runCatching { File(runtimeCacheDir, "_openflow_init_inflight_$backendKey.lock").delete() }
            }
        }
        val current = _compileState.value
        if (!current.isCompiling && current.activeModel == llmChoice) {
            _compileState.value = NpuCompileSessionState()
        }
    }

    fun compileModelOnceAsync(
        context: Context,
        llmChoice: LlmModelChoice,
        smartPipeline: SmartPipeline? = null,
        onFinished: ((CompiledNpuModelInfo) -> Unit)? = null
    ) {
        val appContext = context.applicationContext
        compileScope.launch {
            val result = compileModelOnce(
                context = appContext,
                llmChoice = llmChoice,
                smartPipeline = smartPipeline
            )
            onFinished?.invoke(result)
        }
    }

    suspend fun compileModelOnce(
        context: Context,
        llmChoice: LlmModelChoice,
        smartPipeline: SmartPipeline? = null
    ): CompiledNpuModelInfo = withContext(Dispatchers.IO) {
        if (llmChoice.runtimeBackend != LlmRuntimeBackend.LITERT_LM) {
            return@withContext CompiledNpuModelInfo(
                state = NpuCompileState.FAILED,
                cacheBytes = 0L,
                backendLabel = null,
                compileDurationMs = 0L,
                errorMessage = "${llmChoice.title} does not use LiteRT-LM on-device compilation."
            )
        }

        val appContext = context.applicationContext
        compileMutex.withLock {
            val compiledDir = compiledCacheDir(appContext, llmChoice)
            _compileState.value = NpuCompileSessionState(
                isCompiling = true,
                activeModel = llmChoice,
                statusMessage = "Preparing ${llmChoice.title} for one-time NPU compile..."
            )
            try {
                smartPipeline?.evictAllModels("on-device NPU compilation")
                System.gc()

                val modelDir = DesertAntModelStorage.modelRevisionDir(appContext, llmChoice.desertAntModel)
                val modelFile = resolveCompileTargetFile(modelDir, llmChoice)
                if (!modelFile.isFile || modelFile.length() <= 0L) {
                    val msg = "Download ${llmChoice.title} first before compiling for NPU."
                    _compileState.value = NpuCompileSessionState(
                        isCompiling = false,
                        activeModel = llmChoice,
                        lastError = msg
                    )
                    return@withLock CompiledNpuModelInfo(
                        state = NpuCompileState.FAILED,
                        cacheBytes = 0L,
                        backendLabel = null,
                        compileDurationMs = 0L,
                        errorMessage = msg
                    )
                }

                val profile = NpuHardwareManager.detectHardwareProfile()
                if (!profile.hasHardwareNpu) {
                    val msg = "No supported NPU detected on this device."
                    writeCompiledMetadata(
                        compiledDir = compiledDir,
                        status = NpuCompileState.FAILED.name,
                        modelFileSize = modelFile.length(),
                        backendLabel = null,
                        compileDurationMs = 0L,
                        errorMessage = msg
                    )
                    _compileState.value = NpuCompileSessionState(
                        isCompiling = false,
                        activeModel = llmChoice,
                        lastError = msg
                    )
                    return@withLock CompiledNpuModelInfo(
                        state = NpuCompileState.FAILED,
                        cacheBytes = 0L,
                        backendLabel = null,
                        compileDurationMs = 0L,
                        errorMessage = msg
                    )
                }

                val jitDir = LiteRtNpuLibraryManager.resolveNpuDispatchDir(
                    context = appContext,
                    vendor = profile.vendor,
                    includeCompilerPlugin = true
                ) ?: appContext.applicationInfo?.nativeLibraryDir?.let { File(it) }

                if (jitDir == null || !jitDir.isDirectory) {
                    val msg = "Vendor LiteRT NPU runtime libraries unavailable on this device."
                    writeCompiledMetadata(
                        compiledDir = compiledDir,
                        status = NpuCompileState.FAILED.name,
                        modelFileSize = modelFile.length(),
                        backendLabel = null,
                        compileDurationMs = 0L,
                        errorMessage = msg
                    )
                    _compileState.value = NpuCompileSessionState(
                        isCompiling = false,
                        activeModel = llmChoice,
                        lastError = msg
                    )
                    return@withLock CompiledNpuModelInfo(
                        state = NpuCompileState.FAILED,
                        cacheBytes = 0L,
                        backendLabel = null,
                        compileDurationMs = 0L,
                        errorMessage = msg
                    )
                }

                // Clear prior crash sentinels & stale files before compilation
                clearCompiledCache(appContext, llmChoice)
                compiledDir.mkdirs()

                val lockFile = File(compiledDir, LOCK_FILE)
                syncWriteText(lockFile, System.currentTimeMillis().toString())

                _compileState.value = NpuCompileSessionState(
                    isCompiling = true,
                    activeModel = llmChoice,
                    statusMessage = "Compiling ${llmChoice.title} on ${profile.vendor.displayName}..."
                )
                DebugLogManager.logInfo(
                    TAG,
                    "Starting one-time on-device NPU compile for ${llmChoice.title} (${modelFile.name}) using ${jitDir.absolutePath}",
                    includeMemory = true
                )

                val candidates = buildList {
                    if (profile.vendor == NpuVendor.GOOGLE_TENSOR) {
                        add(Backend.GOOGLE_TENSOR() to "Google Tensor TPU")
                    }
                    add(
                        Backend.NPU(nativeLibraryDir = jitDir.absolutePath) to
                            "${profile.vendor.displayName} (LiteRT NPU)"
                    )
                }

                var compiledLabel: String? = null
                var compiledDurationMs = 0L
                var lastErr: Throwable? = null
                val startMs = SystemClock.elapsedRealtime()
                val filterKv = GemmaTextProcessor.shouldFilterChannelContentFromKvCache(llmChoice)

                runCatching { Engine.setNativeMinLogSeverity(LogSeverity.ERROR) }

                for ((backend, label) in candidates) {
                    var engine: Engine? = null
                    try {
                        val cfgFp16 = EngineConfig(
                            modelPath = modelFile.absolutePath,
                            backend = backend,
                            visionBackend = null,
                            audioBackend = null,
                            maxNumTokens = llmChoice.preferredMaxContextTokens.coerceAtMost(2_048),
                            cacheDir = compiledDir.absolutePath,
                            activationDataType = ActivationDataType.FLOAT16
                        )
                        ExperimentalFlags.enableBenchmark = false
                        ExperimentalFlags.enableSpeculativeDecoding = false
                        ExperimentalFlags.filterChannelContentFromKvCache = filterKv
                        try {
                            engine = Engine(cfgFp16)
                            engine.initialize()
                        } catch (_: Throwable) {
                            engine?.let { runCatching { it.close() } }
                            engine = null
                            val cfgDefault = EngineConfig(
                                modelPath = modelFile.absolutePath,
                                backend = backend,
                                visionBackend = null,
                                audioBackend = null,
                                maxNumTokens = llmChoice.preferredMaxContextTokens.coerceAtMost(2_048),
                                cacheDir = compiledDir.absolutePath,
                                activationDataType = null
                            )
                            ExperimentalFlags.enableBenchmark = false
                            ExperimentalFlags.enableSpeculativeDecoding = false
                            ExperimentalFlags.filterChannelContentFromKvCache = filterKv
                            engine = Engine(cfgDefault)
                            engine.initialize()
                        } finally {
                            ExperimentalFlags.enableSpeculativeDecoding = false
                            ExperimentalFlags.enableBenchmark = false
                        }

                        runCatching { engine?.close() }
                        engine = null
                        compiledLabel = label
                        compiledDurationMs = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L)
                        break
                    } catch (t: Throwable) {
                        if (t is CancellationException) {
                            engine?.let { runCatching { it.close() } }
                            throw t
                        }
                        engine?.let { runCatching { it.close() } }
                        lastErr = t
                        DebugLogManager.logWarn(
                            TAG,
                            "On-device NPU compile attempt failed on $label: ${t.message}"
                        )
                    }
                }

                runCatching { lockFile.delete() }
                System.gc()

                val cachedBytes = computeCompiledCacheBytes(compiledDir)
                if (compiledLabel != null && cachedBytes > 0L) {
                    writeCompiledMetadata(
                        compiledDir = compiledDir,
                        status = NpuCompileState.COMPILED.name,
                        modelFileSize = modelFile.length(),
                        backendLabel = compiledLabel,
                        compileDurationMs = compiledDurationMs,
                        errorMessage = null
                    )
                    val mb = cachedBytes / (1024.0 * 1024.0)
                    val successMsg = String.format(
                        java.util.Locale.US,
                        "Compiled for %s (%.1f MB in %.1fs)",
                        compiledLabel,
                        mb,
                        compiledDurationMs / 1000.0
                    )
                    DebugLogManager.logInfo(TAG, "${llmChoice.title}: $successMsg", includeMemory = true)
                    _compileState.value = NpuCompileSessionState(
                        isCompiling = false,
                        activeModel = llmChoice,
                        lastResultMessage = successMsg
                    )
                    CompiledNpuModelInfo(
                        state = NpuCompileState.COMPILED,
                        cacheBytes = cachedBytes,
                        backendLabel = compiledLabel,
                        compileDurationMs = compiledDurationMs,
                        errorMessage = null
                    )
                } else {
                    purgeNonOpenFlowFiles(compiledDir)
                    val errDetail = when {
                        compiledLabel != null && cachedBytes <= 0L ->
                            "${profile.vendor.displayName} initialized without writing compiled NPU binaries (not NPU-partitionable on this device; will use GPU/CPU)."
                        else ->
                            lastErr?.message?.takeIf { it.isNotBlank() }
                                ?: "NPU compilation failed on this device; using GPU/CPU."
                    }
                    writeCompiledMetadata(
                        compiledDir = compiledDir,
                        status = NpuCompileState.FAILED.name,
                        modelFileSize = modelFile.length(),
                        backendLabel = compiledLabel,
                        compileDurationMs = compiledDurationMs,
                        errorMessage = errDetail
                    )
                    DebugLogManager.logWarn(TAG, "${llmChoice.title} NPU compile failed: $errDetail")
                    _compileState.value = NpuCompileSessionState(
                        isCompiling = false,
                        activeModel = llmChoice,
                        lastError = errDetail
                    )
                    CompiledNpuModelInfo(
                        state = NpuCompileState.FAILED,
                        cacheBytes = 0L,
                        backendLabel = compiledLabel,
                        compileDurationMs = compiledDurationMs,
                        errorMessage = errDetail
                    )
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                runCatching { File(compiledDir, LOCK_FILE).delete() }
                val errMsg = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
                _compileState.value = NpuCompileSessionState(
                    isCompiling = false,
                    activeModel = llmChoice,
                    lastError = errMsg
                )
                CompiledNpuModelInfo(
                    state = NpuCompileState.FAILED,
                    cacheBytes = 0L,
                    backendLabel = null,
                    compileDurationMs = 0L,
                    errorMessage = errMsg
                )
            }
        }
    }

    private fun resolveCompileTargetFile(modelDir: File, llmChoice: LlmModelChoice): File {
        return GemmaTextProcessor.resolveBestModelFile(
            modelDir = modelDir,
            llmChoice = llmChoice,
            wantNpu = true
        )
    }

    private fun purgeNonOpenFlowFiles(dir: File) {
        dir.listFiles()?.forEach { child ->
            if (!child.name.startsWith("_openflow_")) {
                runCatching { child.deleteRecursively() }
            }
        }
    }

    private fun syncWriteText(file: File, text: String) {
        runCatching {
            file.parentFile?.mkdirs()
            FileOutputStream(file, false).use { fos ->
                fos.write(text.toByteArray(Charsets.UTF_8))
                fos.flush()
                runCatching { fos.fd.sync() }
            }
        }
    }
}
