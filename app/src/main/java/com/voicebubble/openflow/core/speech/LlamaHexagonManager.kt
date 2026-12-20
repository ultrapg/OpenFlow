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
import com.voicebubble.openflow.settings.HardwareAccelerator
import java.io.File

/**
 * Manages staging Qualcomm Hexagon HTP DSP skeletons (`libggml-htp-v*.so` from APK assets) and
 * initializing `llama.cpp` backends for `Spokenly Cleanup 1`.
 */
object LlamaHexagonManager {

    private const val TAG = "LlamaHexagonManager"
    const val HEXAGON_ASSET_DIR = "llama_hexagon"
    const val HEXAGON_STORE_DIR_NAME = "llama_hexagon_htp_v111"

    private val STANDARD_ADSP_DIRS = listOf(
        "/vendor/lib/rfsa/adsp",
        "/vendor/dsp/cdsp",
        "/system/lib/rfsa/adsp",
        "/system/vendor/lib/rfsa/adsp",
        "/dsp"
    )

    private val stagingLock = Any()

    /**
     * Extracts `assets/llama_hexagon/libggml-htp-v*.so` into [Context.getNoBackupFilesDir] so
     * FastRPC can open the Hexagon CDSP skeleton libraries via `ADSP_LIBRARY_PATH`.
     */
    fun stageHexagonDspRuntime(context: Context): File? {
        val appContext = context.applicationContext
        synchronized(stagingLock) {
            return try {
                val names = appContext.assets.list(HEXAGON_ASSET_DIR)
                    ?.filter { it.endsWith(".so") }
                    .orEmpty()
                if (names.isEmpty()) {
                    DebugLogManager.logWarn(
                        TAG,
                        "No Hexagon DSP skeletons found under assets/$HEXAGON_ASSET_DIR"
                    )
                    return null
                }
                val storeDir = File(appContext.noBackupFilesDir, HEXAGON_STORE_DIR_NAME).apply {
                    mkdirs()
                }
                for (name in names) {
                    val target = File(storeDir, name)
                    if (target.isFile && target.length() > 0L) {
                        target.setReadable(true, false)
                        target.setExecutable(true, false)
                        continue
                    }
                    val tmp = File(storeDir, "$name.tmp")
                    appContext.assets.open("$HEXAGON_ASSET_DIR/$name").use { input ->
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
                storeDir
            } catch (t: Throwable) {
                DebugLogManager.logWarn(TAG, "Failed staging Hexagon DSP skeletons: ${t.message}")
                null
            }
        }
    }

    /**
     * Builds a semicolon-separated `ADSP_LIBRARY_PATH` prepending [dspDirPath] before [existingEnv]
     * and Qualcomm's standard on-device RFSA/CDSP library locations without duplicates.
     */
    internal fun buildAdspLibraryPath(dspDirPath: String, existingEnv: String?): String {
        val entries = LinkedHashSet<String>()
        if (dspDirPath.isNotBlank()) {
            entries.add(dspDirPath.trim())
        }
        if (!existingEnv.isNullOrBlank()) {
            existingEnv.split(';').forEach { part ->
                val trimmed = part.trim()
                if (trimmed.isNotEmpty()) entries.add(trimmed)
            }
        }
        entries.addAll(STANDARD_ADSP_DIRS)
        return entries.joinToString(";")
    }

    /**
     * Returns `true` when [profile] is a Qualcomm Hexagon SoC and [accelerator] permits NPU use.
     */
    internal fun shouldAttemptHexagonNpu(
        accelerator: HardwareAccelerator,
        profile: NpuHardwareProfile
    ): Boolean {
        if (profile.vendor != NpuVendor.QUALCOMM_HEXAGON) return false
        return accelerator == HardwareAccelerator.NPU || accelerator == HardwareAccelerator.AUTO
    }

    /**
     * Stages Hexagon DSP skeletons when [allowHexagon] is true, sets `ADSP_LIBRARY_PATH`, and
     * initializes `llama.cpp` native backends. Returns comma-separated registered GGML devices.
     */
    fun prepareAndInitBackends(
        context: Context,
        @Suppress("UNUSED_PARAMETER") accelerator: HardwareAccelerator,
        lowMemory: Boolean,
        allowHexagon: Boolean
    ): String {
        val appContext = context.applicationContext
        val nativeLibDir = appContext.applicationInfo?.nativeLibraryDir.orEmpty()
        var adspPath = ""
        if (allowHexagon) {
            val dspDir = stageHexagonDspRuntime(appContext)
            if (dspDir != null) {
                val existingAdsp = runCatching { Os.getenv("ADSP_LIBRARY_PATH") }.getOrNull()
                val existingCdsp = runCatching { Os.getenv("CDSP_LIBRARY_PATH") }.getOrNull()
                adspPath = NpuHardwareManager.mergeDspLibraryPath(
                    prependDir = dspDir.absolutePath,
                    existingEnv = listOfNotNull(existingAdsp, existingCdsp).joinToString(";"),
                    fallbackBase = STANDARD_ADSP_DIRS.joinToString(";")
                )
                runCatching {
                    Os.setenv("ADSP_LIBRARY_PATH", adspPath, true)
                    Os.setenv("CDSP_LIBRARY_PATH", adspPath, true)
                }
            }
        }
        val devices = OpenFlowLlamaJni.initBackends(
            nativeLibDir = nativeLibDir,
            adspLibraryPath = adspPath,
            enableHexagon = allowHexagon && adspPath.isNotBlank(),
            lowMemory = lowMemory
        )
        DebugLogManager.logInfo(
            TAG,
            "Initialized llama.cpp backends (allowHexagon=$allowHexagon, devices=$devices)"
        )
        return devices
    }
}
