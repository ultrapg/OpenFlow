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
 * and stages the bundled QAIRT 2.50.0 Hexagon runtime for Qualcomm devices.
 *
 * LiteRT scans `DispatchLibraryDir` and loads the first `libLiteRtDispatch_*.so` it finds
 * alphabetically (`GoogleTensor` before `MediaTek`/`Qualcomm`). Staging only the active vendor's
 * library prevents Qualcomm and MediaTek NPUs from loading the wrong dispatch library.
 */
object LiteRtNpuLibraryManager {

    private const val TAG = "LiteRtNpuLibraryManager"
    const val QAIRT_VERSION = "2.50"
    const val QAIRT_ASSET_DIR = "qnnlibs_litert"
    private const val QAIRT_STORE_DIR_NAME = "litert_npu_qnn_250"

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
        else -> null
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
     * Extracts QAIRT 2.50.0 shared libraries from APK `assets/qnnlibs_litert` into
     * `noBackupFilesDir/litert_npu_qnn_250` on first use. Returns `null` if unavailable.
     */
    fun stageQairtRuntime(context: Context): File? {
        val appContext = context.applicationContext
        synchronized(stagingLock) {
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
     * Resolves an isolated `DispatchLibraryDir` (and optional `CompilerPluginLibraryDir`) for
     * [vendor], containing only [vendor]'s dispatch library plus staged QAIRT libs on Qualcomm.
     */
    fun resolveNpuDispatchDir(
        context: Context,
        vendor: NpuVendor,
        includeCompilerPlugin: Boolean = false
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
                    val dirName = if (includeCompilerPlugin) {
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

    private fun linkQairtStoreIntoDir(storeDir: File, targetDir: File) {
        val storeFiles = storeDir.listFiles()?.filter { it.isFile && it.name.startsWith("libQnn") }.orEmpty()
        for (stored in storeFiles) {
            val link = File(targetDir, stored.name)
            val alreadyValid = runCatching {
                link.exists() && link.canonicalPath == stored.canonicalPath
            }.getOrDefault(false)
            if (alreadyValid) continue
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
    }
}
