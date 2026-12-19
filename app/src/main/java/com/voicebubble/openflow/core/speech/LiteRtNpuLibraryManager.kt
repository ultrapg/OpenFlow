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

package com.voicebubble.openflow.core.speech

import android.content.Context
import android.system.Os
import com.voicebubble.openflow.core.debug.DebugLogManager
import java.io.File

internal data class VendorDispatchSpec(
    val vendorName: String,
    val dispatchLibName: String,
    val compilerPluginLibName: String
)

/**
 * Isolates each SoC vendor's LiteRT NPU dispatch/compiler plugin libraries into a dedicated directory
 * and stages the bundled QAIRT 2.53.0 Hexagon runtime for Qualcomm devices.
 *
 * LiteRT scans `DispatchLibraryDir` and loads the first `libLiteRtDispatch_*.so` it finds
 * alphabetically (`GoogleTensor` before `MediaTek`/`Qualcomm`). Staging only the active vendor's
 * library prevents Qualcomm and MediaTek NPUs from loading the wrong dispatch library.
 */
object LiteRtNpuLibraryManager {

    private const val TAG = "LiteRtNpuLibraryManager"
    const val QAIRT_VERSION = "2.53"
    const val QAIRT_ASSET_DIR = "qnnlibs_litert"
    const val QAIRT_PREPARE_ASSET_DIR = "qnnlibs_prepare"
    const val QAIRT_PREPARE_LIB_NAME = "libQnnHtpPrepare.so"
    private const val QAIRT_STORE_DIR_NAME = "litert_npu_qnn_253"
    private const val QAIRT_PREPARE_STORE_DIR_NAME = "litert_npu_qnn_253_prepare"

    private val ENN_SYSTEM_RUNTIME_PATHS = listOf(
        "/vendor/lib64/libenn_public_api_cpp.so",
        "/odm/lib64/libenn_public_api_cpp.so",
        "/system/vendor/lib64/libenn_public_api_cpp.so",
        "/system/lib64/libenn_public_api_cpp.so"
    )

    private val stagingLock = Any()

    internal fun vendorSpecFor(vendor: NpuVendor): VendorDispatchSpec? = when (vendor) {
        NpuVendor.QUALCOMM_HEXAGON -> VendorDispatchSpec(
            vendorName = "Qualcomm",
            dispatchLibName = "libLiteRtDispatch_Qualcomm.so",
            compilerPluginLibName = "libLiteRtCompilerPlugin_Qualcomm.so"
        )
        NpuVendor.MEDIATEK_NEUROPILOT -> VendorDispatchSpec(
            vendorName = "MediaTek",
            dispatchLibName = "libLiteRtDispatch_MediaTek.so",
            compilerPluginLibName = "libLiteRtCompilerPlugin_MediaTek.so"
        )
        NpuVendor.GOOGLE_TENSOR -> VendorDispatchSpec(
            vendorName = "GoogleTensor",
            dispatchLibName = "libLiteRtDispatch_GoogleTensor.so",
            compilerPluginLibName = "libLiteRtCompilerPlugin_google_tensor.so"
        )
        NpuVendor.SAMSUNG_EXYNOS -> VendorDispatchSpec(
            vendorName = "Samsung",
            dispatchLibName = "libLiteRtDispatch_Samsung.so",
            compilerPluginLibName = "libLiteRtCompilerPlugin_Samsung.so"
        )
        else -> null
    }

    fun hasSamsungEnnSystemRuntime(): Boolean {
        return ENN_SYSTEM_RUNTIME_PATHS.any { File(it).exists() }
    }

    fun hasOnDeviceCompilerPlugin(context: Context, vendor: NpuVendor): Boolean {
        val spec = vendorSpecFor(vendor) ?: return false
        val appContext = context.applicationContext
        val nativeLibDir = appContext.applicationInfo?.nativeLibraryDir
            ?.takeIf { it.isNotBlank() }
            ?.let { File(it) }
            ?: return false
        if (!File(nativeLibDir, spec.dispatchLibName).isFile ||
            !File(nativeLibDir, spec.compilerPluginLibName).isFile
        ) {
            return false
        }
        return when (vendor) {
            NpuVendor.QUALCOMM_HEXAGON -> {
                val stagedPrepare = File(
                    File(appContext.noBackupFilesDir, QAIRT_PREPARE_STORE_DIR_NAME),
                    QAIRT_PREPARE_LIB_NAME
                ).isFile
                val assetPrepare = runCatching {
                    appContext.assets.list(QAIRT_PREPARE_ASSET_DIR)?.contains(QAIRT_PREPARE_LIB_NAME) == true
                }.getOrDefault(false)
                stagedPrepare || assetPrepare
            }
            NpuVendor.SAMSUNG_EXYNOS -> {
                hasSamsungEnnSystemRuntime() &&
                    File(nativeLibDir, "libgraph_wrapper.so").isFile &&
                    File(nativeLibDir, "libgraphgen_api.so").isFile
            }
            else -> true
        }
    }

    /**
     * Copies [spec]'s dispatch library (and optionally compiler plugin) from [nativeLibDir] into
     * [targetDir] and purges any conflicting vendor dispatch/plugin binaries from [targetDir].
     */
    internal fun stageIsolatedVendorLibraries(
        nativeLibDir: File,
        targetDir: File,
        spec: VendorDispatchSpec,
        includeCompilerPlugin: Boolean
    ): Boolean {
        if (!targetDir.exists()) {
            targetDir.mkdirs()
        }
        val expectedFiles = if (includeCompilerPlugin) {
            listOf(spec.dispatchLibName, spec.compilerPluginLibName)
        } else {
            listOf(spec.dispatchLibName)
        }

        // Remove any stale or conflicting vendor dispatch/compiler plugin libs so LiteRT always
        // discovers only the active device vendor.
        targetDir.listFiles()?.forEach { entry ->
            if (!entry.isFile) return@forEach
            val name = entry.name
            val isConflictingDispatch = name.startsWith("libLiteRtDispatch_") && name != spec.dispatchLibName
            val isUnwantedPlugin = name.startsWith("libLiteRtCompilerPlugin_") &&
                (!includeCompilerPlugin || name != spec.compilerPluginLibName)
            if (isConflictingDispatch || isUnwantedPlugin) {
                runCatching { entry.delete() }
            }
        }

        for (fileName in expectedFiles) {
            val source = File(nativeLibDir, fileName)
            if (!source.isFile) continue
            val dest = File(targetDir, fileName)
            if (!dest.isFile || dest.length() != source.length() || dest.lastModified() < source.lastModified()) {
                source.copyTo(dest, overwrite = true)
            }
            dest.setReadable(true, false)
            dest.setExecutable(true, false)
        }

        return File(targetDir, spec.dispatchLibName).isFile
    }

    /**
     * Extracts QAIRT 2.53.0 shared libraries from APK `assets/qnnlibs_litert` into
     * `noBackupFilesDir/litert_npu_qnn_253` on first use. Returns `null` if unavailable.
     */
    fun stageQairtRuntime(context: Context): File? {
        val appContext = context.applicationContext
        synchronized(stagingLock) {
            listOf(
                "litert_npu_qnn_250",
                "litert_npu_qnn_250_jit",
                "litert_npu_qnn_252",
                "litert_npu_qnn_252_jit",
                "litert_npu_qnn_252_prepare"
            ).forEach { legacy ->
                runCatching { File(appContext.noBackupFilesDir, legacy).deleteRecursively() }
            }
            val names = runCatching { appContext.assets.list(QAIRT_ASSET_DIR) }
                .getOrNull()
                ?.filter { it.endsWith(".so") }
                .orEmpty()
            if (names.isEmpty()) {
                return null
            }
            val storeDir = File(appContext.noBackupFilesDir, QAIRT_STORE_DIR_NAME).apply { mkdirs() }
            for (name in names) {
                val target = File(storeDir, name)
                if (target.isFile && target.length() > 0L) {
                    target.setReadable(true, false)
                    target.setExecutable(true, false)
                    continue
                }
                val tmp = File(storeDir, "$name.tmp")
                appContext.assets.open("$QAIRT_ASSET_DIR/$name").use { input ->
                    tmp.outputStream().use { output ->
                        input.copyTo(output, bufferSize = 64 * 1024)
                    }
                }
                if (target.exists()) target.delete()
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
                target.setReadable(true, false)
                target.setExecutable(true, false)
            }
            return storeDir
        }
    }

    /**
     * Extracts `libQnnHtpPrepare.so` on demand from APK `assets/qnnlibs_prepare/` into
     * `noBackupFilesDir/litert_npu_qnn_253_prepare/libQnnHtpPrepare.so` for on-device AoT compilation.
     */
    fun stageQairtPrepareLibrary(context: Context): File? {
        val appContext = context.applicationContext
        synchronized(stagingLock) {
            val prepareAssets = runCatching { appContext.assets.list(QAIRT_PREPARE_ASSET_DIR) }
                .getOrNull()
                .orEmpty()
            if (QAIRT_PREPARE_LIB_NAME !in prepareAssets) {
                return null
            }
            val storeDir = File(appContext.noBackupFilesDir, QAIRT_PREPARE_STORE_DIR_NAME).apply { mkdirs() }
            val target = File(storeDir, QAIRT_PREPARE_LIB_NAME)
            if (target.isFile && target.length() > 0L) {
                target.setReadable(true, false)
                target.setExecutable(true, false)
                return target
            }
            val tmp = File(storeDir, "$QAIRT_PREPARE_LIB_NAME.tmp")
            return try {
                appContext.assets.open("$QAIRT_PREPARE_ASSET_DIR/$QAIRT_PREPARE_LIB_NAME").use { input ->
                    tmp.outputStream().use { output ->
                        input.copyTo(output, bufferSize = 64 * 1024)
                    }
                }
                if (target.exists()) target.delete()
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
                target.setReadable(true, false)
                target.setExecutable(true, false)
                target
            } catch (t: Throwable) {
                runCatching { tmp.delete() }
                DebugLogManager.logWarn(TAG, "Failed to extract $QAIRT_PREPARE_LIB_NAME: ${t.message}")
                null
            }
        }
    }

    /**
     * Resolves an isolated `DispatchLibraryDir` (and optional `CompilerPluginLibraryDir`) for
     * [vendor], containing only [vendor]'s dispatch library plus staged QAIRT libs on Qualcomm.
     */
    fun resolveNpuDispatchDir(
        context: Context,
        vendor: NpuVendor,
        includeCompilerPlugin: Boolean = false,
        includePrepareLib: Boolean = false
    ): File? {
        val spec = vendorSpecFor(vendor) ?: return null
        val appContext = context.applicationContext
        val nativeLibPath = appContext.applicationInfo?.nativeLibraryDir?.takeIf { it.isNotBlank() }
            ?: return null
        val nativeLibDir = File(nativeLibPath)

        return synchronized(stagingLock) {
            try {
                if (vendor == NpuVendor.QUALCOMM_HEXAGON) {
                    val storeDir = stageQairtRuntime(appContext)
                    val needsPrepareDir = includeCompilerPlugin || includePrepareLib
                    val dirName = if (needsPrepareDir) {
                        "${QAIRT_STORE_DIR_NAME}_jit"
                    } else {
                        QAIRT_STORE_DIR_NAME
                    }
                    val targetDir = File(appContext.noBackupFilesDir, dirName).apply { mkdirs() }
                    if (storeDir != null && targetDir != storeDir) {
                        linkQairtStoreIntoDir(storeDir, targetDir)
                    } else if (storeDir == null) {
                        DebugLogManager.logWarn(
                            TAG,
                            "QAIRT $QAIRT_VERSION libraries missing from assets/$QAIRT_ASSET_DIR; Qualcomm NPU may fail"
                        )
                    }
                    if (includePrepareLib) {
                        val prepareFile = stageQairtPrepareLibrary(appContext)
                        if (prepareFile != null && prepareFile.isFile) {
                            linkFileIntoDir(prepareFile, targetDir)
                        }
                    }
                    val ready = stageIsolatedVendorLibraries(
                        nativeLibDir = nativeLibDir,
                        targetDir = targetDir,
                        spec = spec,
                        includeCompilerPlugin = includeCompilerPlugin
                    )
                    if (ready) targetDir else null
                } else {
                    val subDir = if (includeCompilerPlugin) {
                        "litert_npu_jit/${spec.vendorName}"
                    } else {
                        "litert_npu/${spec.vendorName}"
                    }
                    val targetDir = File(appContext.noBackupFilesDir, subDir).apply { mkdirs() }
                    val ready = stageIsolatedVendorLibraries(
                        nativeLibDir = nativeLibDir,
                        targetDir = targetDir,
                        spec = spec,
                        includeCompilerPlugin = includeCompilerPlugin
                    )
                    if (ready) targetDir else null
                }
            } catch (t: Throwable) {
                DebugLogManager.logWarn(
                    TAG,
                    "Failed to prepare isolated ${spec.vendorName} LiteRT NPU dir: ${t.message}"
                )
                null
            }
        }
    }

    private fun linkFileIntoDir(stored: File, targetDir: File) {
        val link = File(targetDir, stored.name)
        val alreadyValid = runCatching {
            link.exists() && link.canonicalPath == stored.canonicalPath
        }.getOrDefault(false)
        if (alreadyValid) return
        runCatching { link.delete() }
        val linked = runCatching {
            Os.symlink(stored.absolutePath, link.absolutePath)
            true
        }.getOrDefault(false)
        if (!linked) {
            stored.copyTo(link, overwrite = true)
            link.setReadable(true, false)
            link.setExecutable(true, false)
        }
    }

    private fun linkQairtStoreIntoDir(storeDir: File, targetDir: File) {
        val storeFiles = storeDir.listFiles()?.filter { it.isFile && it.name.startsWith("libQnn") }.orEmpty()
        for (stored in storeFiles) {
            linkFileIntoDir(stored, targetDir)
        }
    }
}
