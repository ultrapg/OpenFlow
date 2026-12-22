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
import java.nio.file.Files

internal data class VendorDispatchSpec(
    val vendorName: String,
    val dispatchLibName: String,
    val compilerPluginLibName: String
)

/**
 * Isolates each SoC vendor's LiteRT NPU dispatch/compiler plugin libraries into a dedicated directory
 * of symlinks to `nativeLibraryDir`, and stages compressed Hexagon DSP Skel libraries from APK assets
 * for Qualcomm devices.
 *
 * LiteRT scans `DispatchLibraryDir` and loads the first `libLiteRtDispatch_*.so` it finds
 * alphabetically (`GoogleTensor` before `MediaTek`/`Qualcomm`). Symlinking only the active vendor's
 * dispatch library (plus all shared/QNN ARM64 libraries in `nativeLibraryDir`) keeps libraries
 * executable under Android 15 SELinux W^X restrictions where `dlopen()` refuses copies from app storage.
 */
object LiteRtNpuLibraryManager {

    private const val TAG = "LiteRtNpuLibraryManager"
    const val QAIRT_VERSION = "2.52"
    const val QAIRT_ASSET_DIR = "qnnlibs_litert"
    const val QAIRT_PREPARE_ASSET_DIR = "qnnlibs_prepare"
    const val QAIRT_PREPARE_LIB_NAME = "libQnnHtpPrepare.so"
    private const val QAIRT_STORE_DIR_NAME = "litert_npu_qnn_252_skels"
    private const val QAIRT_PREPARE_STORE_DIR_NAME = "litert_npu_qnn_252_prepare"

    private val ENN_SYSTEM_RUNTIME_PATHS = listOf(
        "/vendor/lib64/libenn_public_api_cpp.so",
        "/odm/lib64/libenn_public_api_cpp.so",
        "/system/vendor/lib64/libenn_public_api_cpp.so",
        "/system/lib64/libenn_public_api_cpp.so",
        "/vendor/lib64/libenn_public_api_ndk.so",
        "/odm/lib64/libenn_public_api_ndk.so",
        "/system/vendor/lib64/libenn_public_api_ndk.so",
        "/system/lib64/libenn_public_api_ndk.so"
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
            NpuVendor.QUALCOMM_HEXAGON ->
                File(nativeLibDir, QAIRT_PREPARE_LIB_NAME).isFile
            NpuVendor.SAMSUNG_EXYNOS -> {
                hasSamsungEnnSystemRuntime() &&
                    File(nativeLibDir, "libgraph_wrapper.so").isFile &&
                    File(nativeLibDir, "libgraphgen_api.so").isFile
            }
            else -> true
        }
    }

    /**
     * Creates or refreshes a symbolic link at [link] pointing to [target] without copying bytes.
     * Falls back to `java.nio.file.Files.createSymbolicLink` so host JVM unit tests work alongside Android.
     */
    internal fun ensureSymlink(target: File, link: File): Boolean {
        val desiredPath = target.absolutePath
        val linkPath = link.toPath()
        val currentTarget = runCatching { Os.readlink(link.absolutePath) }.getOrNull()
            ?: runCatching {
                if (Files.isSymbolicLink(linkPath)) Files.readSymbolicLink(linkPath).toString() else null
            }.getOrNull()
        if (currentTarget == desiredPath) {
            return true
        }
        if (Files.isSymbolicLink(linkPath) || link.exists()) {
            runCatching { link.delete() }
        }
        val osLinked = runCatching {
            Os.symlink(desiredPath, link.absolutePath)
            true
        }.getOrDefault(false)
        if (osLinked) return true
        return runCatching {
            Files.createSymbolicLink(linkPath, target.toPath())
            true
        }.getOrDefault(false)
    }

    /**
     * Builds an isolated per-vendor dispatch directory of symlinks to [nativeLibDir] containing
     * only [spec]'s dispatch library (and optionally its compiler plugin) plus every other ARM64
     * `.so` in [nativeLibDir] (including QAIRT `libQnnHtp.so`, `libQnnSystem.so`, and
     * `libQnnHtpV*Stub.so`). NEVER copies ARM64 `.so` binaries into app storage so Android 15
     * SELinux keeps them executable via `dlopen()`.
     */
    internal fun stageIsolatedVendorLibraries(
        nativeLibDir: File,
        targetDir: File,
        spec: VendorDispatchSpec,
        includeCompilerPlugin: Boolean,
        includePrepareLib: Boolean = false
    ): Boolean {
        if (!targetDir.exists()) {
            targetDir.mkdirs()
        }

        // Remove any stale or conflicting vendor dispatch/compiler plugin entries (including broken
        // symlinks, where File.isFile returns false) so LiteRT always discovers only this vendor.
        targetDir.listFiles()?.forEach { entry ->
            val isLink = Files.isSymbolicLink(entry.toPath())
            if (!entry.isFile && !isLink) return@forEach
            val name = entry.name
            val isConflictingDispatch = name.startsWith("libLiteRtDispatch_") && name != spec.dispatchLibName
            val isUnwantedPlugin = name.startsWith("libLiteRtCompilerPlugin_") &&
                (!includeCompilerPlugin || name != spec.compilerPluginLibName)
            val isUnwantedPrepare = !includePrepareLib && name == QAIRT_PREPARE_LIB_NAME
            if (isConflictingDispatch || isUnwantedPlugin || isUnwantedPrepare) {
                runCatching { entry.delete() }
            }
        }

        val nativeLibs = nativeLibDir.listFiles { file ->
            file.isFile && file.name.endsWith(".so")
        }.orEmpty()

        for (source in nativeLibs) {
            val name = source.name
            val isConflictingDispatch = name.startsWith("libLiteRtDispatch_") && name != spec.dispatchLibName
            val isUnwantedPlugin = name.startsWith("libLiteRtCompilerPlugin_") &&
                (!includeCompilerPlugin || name != spec.compilerPluginLibName)
            val isUnwantedPrepare = !includePrepareLib && name == QAIRT_PREPARE_LIB_NAME
            if (isConflictingDispatch || isUnwantedPlugin || isUnwantedPrepare) continue

            val link = File(targetDir, name)
            if (!ensureSymlink(source, link)) {
                DebugLogManager.logWarn(
                    TAG,
                    "Failed to symlink ${source.name} from ${nativeLibDir.absolutePath} into ${targetDir.absolutePath}"
                )
            }
        }

        return File(targetDir, spec.dispatchLibName).isFile
    }

    /**
     * Extracts QAIRT 2.52.0 Hexagon DSP Skel libraries (`libQnnHtpV*Skel.so`) from APK
     * `assets/qnnlibs_litert` into `noBackupFilesDir/litert_npu_qnn_252_skels` on first use.
     * ARM64 QNN libraries are packaged in `jniLibs/arm64-v8a/` and symlinked from `nativeLibraryDir`.
     */
    fun stageQairtRuntime(context: Context): File? {
        val appContext = context.applicationContext
        synchronized(stagingLock) {
            listOf(
                "litert_npu_qnn_250",
                "litert_npu_qnn_250_jit",
                "litert_npu_qnn_252",
                "litert_npu_qnn_252_jit",
                "litert_npu_qnn_252_prepare",
                "litert_npu_qnn_253",
                "litert_npu_qnn_253_jit",
                "litert_npu_qnn_253_prepare"
            ).forEach { legacy ->
                runCatching { File(appContext.noBackupFilesDir, legacy).deleteRecursively() }
            }
            val names = runCatching { appContext.assets.list(QAIRT_ASSET_DIR) }
                .getOrNull()
                ?.filter { it.endsWith("Skel.so") }
                .orEmpty()
            if (names.isEmpty()) {
                return null
            }
            val storeDir = File(appContext.noBackupFilesDir, QAIRT_STORE_DIR_NAME).apply { mkdirs() }
            // Remove any stray non-Skel ARM64 libraries left over from older versions
            storeDir.listFiles()?.forEach { entry ->
                if (entry.isFile && !entry.name.endsWith("Skel.so")) {
                    runCatching { entry.delete() }
                }
            }
            for (name in names) {
                val target = File(storeDir, name)
                if (target.isFile && target.length() > 0L) {
                    target.setReadable(true, false)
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
            }
            return storeDir
        }
    }

    /**
     * Extracts `libQnnHtpPrepare.so` on demand from APK `assets/qnnlibs_prepare/` into
     * `noBackupFilesDir/litert_npu_qnn_252_prepare/libQnnHtpPrepare.so` for on-device AoT compilation.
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

    internal fun isJitDirectoryReady(
        targetDir: File,
        vendor: NpuVendor,
        spec: VendorDispatchSpec
    ): Boolean {
        if (!File(targetDir, spec.dispatchLibName).isFile) return false
        if (!File(targetDir, spec.compilerPluginLibName).isFile) return false
        if (vendor == NpuVendor.QUALCOMM_HEXAGON) {
            return File(targetDir, QAIRT_PREPARE_LIB_NAME).isFile
        }
        return true
    }

    /**
     * Resolves an isolated `DispatchLibraryDir` (and optional `CompilerPluginLibraryDir`) for
     * [vendor], containing symlinks to `nativeLibraryDir` (only [vendor]'s dispatch library plus
     * shared/QNN ARM64 libraries) and, on Qualcomm, symlinks to staged Hexagon DSP Skels.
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
                val effectiveIncludePrepare = includePrepareLib ||
                    (vendor == NpuVendor.QUALCOMM_HEXAGON && includeCompilerPlugin)
                val needsPrepareDir = includeCompilerPlugin || effectiveIncludePrepare
                val vendorDirName = spec.vendorName.lowercase() + if (needsPrepareDir) "_jit" else ""
                val targetDir = File(appContext.noBackupFilesDir, "litert_npu_dispatch/$vendorDirName").apply {
                    mkdirs()
                }
                val ready = stageIsolatedVendorLibraries(
                    nativeLibDir = nativeLibDir,
                    targetDir = targetDir,
                    spec = spec,
                    includeCompilerPlugin = includeCompilerPlugin,
                    includePrepareLib = effectiveIncludePrepare
                )
                if (vendor == NpuVendor.QUALCOMM_HEXAGON) {
                    val skelDir = stageQairtRuntime(appContext)
                    if (skelDir != null) {
                        linkQairtSkelsIntoDir(skelDir, targetDir)
                    } else {
                        DebugLogManager.logWarn(
                            TAG,
                            "QAIRT $QAIRT_VERSION Hexagon Skels missing from assets/$QAIRT_ASSET_DIR; Qualcomm NPU may fail"
                        )
                    }
                    if (!effectiveIncludePrepare) {
                        runCatching { File(targetDir, QAIRT_PREPARE_LIB_NAME).delete() }
                    }
                }
                val fullyReady = if (includeCompilerPlugin) {
                    ready && isJitDirectoryReady(targetDir, vendor, spec)
                } else {
                    ready
                }
                if (fullyReady) targetDir else null
            } catch (t: Throwable) {
                DebugLogManager.logWarn(
                    TAG,
                    "Failed to prepare isolated ${spec.vendorName} LiteRT NPU dir: ${t.message}"
                )
                null
            }
        }
    }

    private fun linkQairtSkelsIntoDir(skelDir: File, targetDir: File) {
        val skelFiles = skelDir.listFiles()?.filter {
            it.isFile && it.name.startsWith("libQnnHtp") && it.name.endsWith("Skel.so")
        }.orEmpty()
        for (skel in skelFiles) {
            ensureSymlink(skel, File(targetDir, skel.name))
        }
    }
}
