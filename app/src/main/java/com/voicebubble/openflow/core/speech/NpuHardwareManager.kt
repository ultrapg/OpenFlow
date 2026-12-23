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

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.providers.NNAPIFlags
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.system.Os
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.Environment
import com.voicebubble.openflow.core.debug.DebugLogManager
import com.voicebubble.openflow.settings.HardwareAccelerator
import java.io.File
import java.io.FileOutputStream
import java.util.EnumSet
import java.util.Locale
import org.json.JSONObject

enum class NpuVendor(val displayName: String, val runtimeName: String) {
    QUALCOMM_HEXAGON("Qualcomm Hexagon NPU", "QNN HTP / FastRPC CDSP"),
    MEDIATEK_NEUROPILOT("MediaTek NeuroPilot APU", "Neuron / APU MDLA"),
    GOOGLE_TENSOR("Google Tensor TPU", "EdgeTPU / DarwiNN"),
    SAMSUNG_EXYNOS("Samsung Exynos NPU", "Exynos AI LiteCore / ENN"),
    HISILICON_KIRIN("HiSilicon Kirin NPU", "HiAI DaVinci"),
    ROCKCHIP_RKNN("Rockchip NPU", "RKNN Runtime"),
    GENERIC_NNAPI("Android NNAPI Accelerator", "NNAPI Hardware HAL"),
    NONE("No Dedicated NPU", "CPU / GPU Fallback")
}

data class NpuHardwareProfile(
    val vendor: NpuVendor,
    val socModel: String,
    val npuArchitecture: String,
    val hasHardwareNpu: Boolean,
    val hasFastRpcSupport: Boolean,
    val hasNnapiSupport: Boolean,
    val dispatchLibraryDir: String?,
    val dspLibraryPath: String?,
    val discoveredLibraries: List<String>,
    val recommendedCpuThreads: Int
) {
    val summaryLabel: String
        get() = when (vendor) {
            NpuVendor.QUALCOMM_HEXAGON -> "Qualcomm Hexagon ($npuArchitecture • ${vendor.runtimeName})"
            NpuVendor.MEDIATEK_NEUROPILOT -> "MediaTek NeuroPilot ($npuArchitecture)"
            NpuVendor.GOOGLE_TENSOR -> "Google Tensor TPU ($npuArchitecture)"
            NpuVendor.SAMSUNG_EXYNOS -> "Samsung Exynos NPU ($npuArchitecture)"
            NpuVendor.HISILICON_KIRIN -> "HiSilicon Kirin NPU ($npuArchitecture)"
            NpuVendor.ROCKCHIP_RKNN -> "Rockchip NPU ($npuArchitecture)"
            NpuVendor.GENERIC_NNAPI -> "NNAPI NPU ($npuArchitecture)"
            NpuVendor.NONE -> "Multi-Core CPU / OpenCL GPU"
        }
}

/**
 * Hardware NPU & Accelerator Discovery and Native Runtime Configurator.
 *
 * Provides first-class support for:
 * - Qualcomm Hexagon NPUs (QNN HTP / Hexagon DSP V66..V79, FastRPC `libcdsprpc.so`, ADSP/CDSP skel paths)
 * - MediaTek NeuroPilot APUs (Dimensity / Helio `libneuron_adapter.so`, `libapusys.so`)
 * - Google Tensor TPUs (G1..G4 `libedgetpu_client.so`, `libdarwinn.so`)
 * - Samsung Exynos NPUs (Exynos `libenn_user.so`, `libeden_rt.so`)
 * - HiSilicon Kirin NPUs (`libhiai.so`, `libai_client.so`)
 * - Rockchip RKNN & Android NNAPI (`libneuralnetworks.so`)
 */
object NpuHardwareManager {

    private const val TAG = "NpuHardwareManager"
    const val ORT_QNN_CTX_CACHE_DIR_NAME = "ort_qnn_ctx_cache"
    internal const val ORT_QNN_LOCK_FILE = "_qnn_compile.lock"
    internal const val ORT_QNN_BLOCKED_FILE = "_qnn_blocked.stamp"
    internal const val ORT_QNN_META_FILE = "_qnn_ctx_meta.json"
    internal const val ORT_QNN_CTX_MODEL_FILE = "model_ctx.onnx"

    private val VENDOR_LIB_DIRS = listOf(
        "/vendor/lib64",
        "/system/vendor/lib64",
        "/odm/lib64",
        "/vendor/lib64/egl",
        "/system/lib64"
    )

    private val HEXAGON_DSP_DIRS = listOf(
        "/vendor/lib/rfsa/adsp",
        "/system/vendor/lib/rfsa/adsp",
        "/vendor/dsp/cdsp",
        "/vendor/dsp/adsp",
        "/odm/lib/rfsa/adsp",
        "/vendor/lib64",
        "/system/vendor/lib64"
    )

    private val QUALCOMM_NPU_LIBS = listOf(
        "libQnnHtp.so",
        "libQnnSystem.so",
        "libQnnHtpPrepare.so",
        "libQnnDsp.so",
        "libLiteRtDispatch_Qualcomm.so",
        "libLiteRtQualcommAccelerator.so",
        "libQnnHtpV85Stub.so",
        "libQnnHtpV81Stub.so",
        "libQnnHtpV79Stub.so",
        "libQnnHtpV75Stub.so",
        "libQnnHtpV73Stub.so",
        "libQnnHtpV69Stub.so",
        "libQnnHtpV68Stub.so",
        "libSNPE.so",
        "libhta.so",
        "libhexagon_nn_skel.so",
        "libcdsprpc.so",
        "libadsprpc.so"
    )

    private val MEDIATEK_NPU_LIBS = listOf(
        "libneuron_adapter.so",
        "libneuronusdk_adapter.mtk.so",
        "libneuron_runtime.so",
        "libapusys.so",
        "libnir_neon_driver_ndk.mtk.so",
        "libLiteRtNeuroPilotAccelerator.so"
    )

    private val GOOGLE_TENSOR_LIBS = listOf(
        "libedgetpu_client.so",
        "libedgetpu_util.so",
        "libdarwinn.so",
        "libLiteRtGoogleTensorAccelerator.so"
    )

    private val SAMSUNG_EXYNOS_LIBS = listOf(
        "libenn_public_api_cpp.so",
        "libenn_public_api_ndk.so",
        "libenn_user.samsung_slsi.so",
        "libLiteRtDispatch_Samsung.so",
        "libenn_user.so",
        "libenn_Wrapper.so",
        "libeden_rt.so",
        "libnpu.so"
    )

    private val HISILICON_KIRIN_LIBS = listOf(
        "libhiai.so",
        "libhiai_ir.so",
        "libai_client.so",
        "libnpu_drv.so"
    )

    private val ROCKCHIP_NPU_LIBS = listOf(
        "librknnrt.so",
        "librknn_api.so"
    )

    private val QUALCOMM_SOC_REGEX = Regex(
        "\\b(sm[4678]\\d{3}|sdm\\d{3}|qcs\\d{3,4}|sa\\d{4}|lahaina|taro|waipio|cape|kalama|pineapple|sun|pakala|crow|cliff|canoe|volcano|milos|tuna|parrot|diwali|garnet|ukee)\\b"
    )

    @Volatile
    private var cachedProfile: NpuHardwareProfile? = null

    @Volatile
    private var cachedAppContext: Context? = null

    fun initAppContext(context: Context) {
        cachedAppContext = context.applicationContext
    }

    /**
     * Zero-I/O hardware summary suitable for immediate UI/Main-thread initialization while
     * [detectHardwareProfile] completes the vendor shared-library scan on `Dispatchers.IO`.
     */
    fun cachedHardwareSummaryOrQuick(): String {
        cachedProfile?.let { return it.summaryLabel }
        val soc = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                listOfNotNull(
                    Build.SOC_MODEL?.takeIf { it.isNotBlank() && it != Build.UNKNOWN },
                    Build.HARDWARE?.takeIf { it.isNotBlank() && it != Build.UNKNOWN }
                ).distinct().joinToString(" ")
            } else {
                Build.HARDWARE ?: ""
            }
        }.getOrDefault("")
        val (vendor, arch) = classifySocAndVendor(socSignature = soc)
        return "$arch (${vendor.displayName})"
    }

    fun detectHardwareProfile(): NpuHardwareProfile {
        cachedProfile?.let { return it }

        val socRaw = buildSocSignature()
        val discoveredLibs = mutableListOf<String>()
        var dispatchDir: String? = null

        fun scanLibs(candidates: List<String>): List<String> {
            val found = mutableListOf<String>()
            for (dir in VENDOR_LIB_DIRS) {
                for (lib in candidates) {
                    val file = File(dir, lib)
                    if (file.exists()) {
                        found.add(file.absolutePath)
                        if (dispatchDir == null && dir != "/system/lib64") {
                            dispatchDir = dir
                        }
                    }
                }
            }
            return found
        }

        val qcomFound = scanLibs(QUALCOMM_NPU_LIBS)
        val mtkFound = scanLibs(MEDIATEK_NPU_LIBS)
        val tensorFound = scanLibs(GOOGLE_TENSOR_LIBS)
        val exynosFound = scanLibs(SAMSUNG_EXYNOS_LIBS)
        val kirinFound = scanLibs(HISILICON_KIRIN_LIBS)
        val rockchipFound = scanLibs(ROCKCHIP_NPU_LIBS)

        discoveredLibs.addAll(qcomFound)
        discoveredLibs.addAll(mtkFound)
        discoveredLibs.addAll(tensorFound)
        discoveredLibs.addAll(exynosFound)
        discoveredLibs.addAll(kirinFound)
        discoveredLibs.addAll(rockchipFound)

        val hasNnapi = File("/system/lib64/libneuralnetworks.so").exists() ||
            File("/apex/com.android.neuralnetworks/lib64/libneuralnetworks.so").exists() ||
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

        val hasFastRpc = qcomFound.any { it.endsWith("libcdsprpc.so") || it.endsWith("libadsprpc.so") } ||
            File("/dev/adsprpc-smd").exists() ||
            File("/dev/cdsprpc-smd").exists()

        val existingDspDirs = HEXAGON_DSP_DIRS.filter { File(it).isDirectory }
        val dspPath = if (existingDspDirs.isNotEmpty()) {
            existingDspDirs.joinToString(";")
        } else {
            "/vendor/lib/rfsa/adsp;/system/vendor/lib/rfsa/adsp;/vendor/dsp/cdsp;/vendor/lib64"
        }

        val classified = classifySocAndVendor(
            socSignature = socRaw,
            hasQualcommLibs = qcomFound.isNotEmpty() || hasFastRpc,
            hasMediaTekLibs = mtkFound.isNotEmpty(),
            hasTensorLibs = tensorFound.isNotEmpty(),
            hasExynosLibs = exynosFound.isNotEmpty(),
            hasKirinLibs = kirinFound.isNotEmpty(),
            hasRockchipLibs = rockchipFound.isNotEmpty(),
            hasNnapi = hasNnapi
        )

        val totalCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(2)
        val recommendedThreads = computeOptimalCpuThreads(totalCores, classified.first)

        val profile = NpuHardwareProfile(
            vendor = classified.first,
            socModel = socRaw.ifBlank { Build.HARDWARE ?: "Unknown SoC" },
            npuArchitecture = classified.second,
            hasHardwareNpu = classified.first != NpuVendor.NONE,
            hasFastRpcSupport = hasFastRpc || classified.first == NpuVendor.QUALCOMM_HEXAGON,
            hasNnapiSupport = hasNnapi,
            dispatchLibraryDir = dispatchDir ?: existingDspDirs.firstOrNull() ?: "/vendor/lib64",
            dspLibraryPath = dspPath,
            discoveredLibraries = discoveredLibs.distinct(),
            recommendedCpuThreads = recommendedThreads
        )
        cachedProfile = profile
        return profile
    }

    /**
     * Pure classification function (also unit-testable without device filesystem).
     */
    internal fun classifySocAndVendor(
        socSignature: String,
        hasQualcommLibs: Boolean = false,
        hasMediaTekLibs: Boolean = false,
        hasTensorLibs: Boolean = false,
        hasExynosLibs: Boolean = false,
        hasKirinLibs: Boolean = false,
        hasRockchipLibs: Boolean = false,
        hasNnapi: Boolean = true
    ): Pair<NpuVendor, String> {
        val norm = socSignature.lowercase(Locale.ROOT)

        // 1. Qualcomm Snapdragon / Hexagon NPU (HTP / CDSP / QNN)
        val isQualcommSoc = norm.contains("qcom") ||
            norm.contains("qualcomm") ||
            norm.contains("snapdragon") ||
            Regex("\\bqti\\b").containsMatchIn(norm) ||
            QUALCOMM_SOC_REGEX.containsMatchIn(norm)

        if (isQualcommSoc || hasQualcommLibs) {
            val arch = resolveQualcommHexagonArch(norm)
            return NpuVendor.QUALCOMM_HEXAGON to arch
        }

        // 2. MediaTek Dimensity / Helio NeuroPilot APU
        val isMediaTekSoc = norm.contains("mt68") ||
            norm.contains("mt69") ||
            norm.contains("mt67") ||
            norm.contains("mt81") ||
            norm.contains("dimensity") ||
            norm.contains("mediatek") ||
            norm.contains("helio") ||
            norm.contains("kompanio")

        if (isMediaTekSoc || hasMediaTekLibs) {
            val arch = when {
                norm.contains("mt6993") || norm.contains("9500") -> "APU 990 (Gen 9)"
                norm.contains("mt6991") || norm.contains("9400") -> "APU 890 (Gen 8)"
                norm.contains("mt6989") || norm.contains("9300") -> "APU 790 (Gen 7)"
                norm.contains("mt6985") || norm.contains("9200") -> "APU 690 (Gen 6)"
                norm.contains("mt6983") || norm.contains("9000") -> "APU 590 (Gen 5)"
                norm.contains("mt6897") || norm.contains("8300") -> "APU 780"
                norm.contains("mt6895") || norm.contains("8200") || norm.contains("8100") -> "APU 580"
                norm.contains("mt68") -> "Dimensity APU MDLA"
                else -> "NeuroPilot APU"
            }
            return NpuVendor.MEDIATEK_NEUROPILOT to arch
        }

        // 3. Google Tensor TPU (EdgeTPU / DarwiNN)
        val isGoogleTensor = norm.contains("tensor") ||
            norm.contains("gs101") ||
            norm.contains("gs201") ||
            norm.contains("zuma") ||
            norm.contains("laguna") ||
            norm.contains("malibu")

        if (isGoogleTensor || hasTensorLibs) {
            val arch = when {
                norm.contains("malibu") || norm.contains("g6") -> "Tensor G6 TPU"
                norm.contains("laguna") || norm.contains("g5") -> "Tensor G5 TPU"
                norm.contains("zumapro") || norm.contains("g4") -> "Tensor G4 Rio TPU"
                norm.contains("zuma") || norm.contains("g3") -> "Tensor G3 Rio TPU"
                norm.contains("gs201") || norm.contains("g2") -> "Tensor G2 Janeiro TPU"
                norm.contains("gs101") || norm.contains("g1") -> "Tensor G1 Whitechapel TPU"
                else -> "EdgeTPU / DarwiNN"
            }
            return NpuVendor.GOOGLE_TENSOR to arch
        }

        // 4. Samsung Exynos NPU (Exynos AI LiteCore / ENN)
        val isExynos = norm.contains("exynos") ||
            norm.contains("s5e99") ||
            norm.contains("s5e88") ||
            norm.contains("s5e85") ||
            norm.contains("s5e98") ||
            norm.contains("e9965") ||
            norm.contains("e9955") ||
            norm.contains("e9945") ||
            norm.contains("erd")

        if (isExynos || hasExynosLibs) {
            val arch = when {
                norm.contains("9965") || norm.contains("2600") -> "Exynos 2600 NPU"
                norm.contains("9955") || norm.contains("2500") -> "Exynos 2500 NPU"
                norm.contains("9945") || norm.contains("2400") -> "Exynos 2400 Dual-NPU"
                norm.contains("9925") || norm.contains("2200") -> "Exynos 2200 Dual-NPU"
                norm.contains("9840") || norm.contains("2100") -> "Exynos 2100 Triple-NPU"
                norm.contains("8855") || norm.contains("1580") -> "Exynos 1580 NPU"
                norm.contains("8845") || norm.contains("1480") -> "Exynos 1480 NPU"
                norm.contains("8835") || norm.contains("1380") -> "Exynos 1380 NPU"
                norm.contains("8825") || norm.contains("1280") -> "Exynos 1280 NPU"
                norm.contains("8535") || norm.contains("1330") -> "Exynos 1330 NPU"
                else -> "Exynos AI LiteCore ENN NPU"
            }
            return NpuVendor.SAMSUNG_EXYNOS to arch
        }

        // 5. HiSilicon Kirin NPU
        val isKirin = norm.contains("kirin") ||
            norm.contains("hi36") ||
            norm.contains("hi62") ||
            norm.contains("hisilicon")

        if (isKirin || hasKirinLibs) {
            return NpuVendor.HISILICON_KIRIN to "DaVinci NPU"
        }

        // 6. Rockchip RKNN NPU
        val isRockchip = norm.contains("rk3588") || norm.contains("rk356") || norm.contains("rockchip")
        if (isRockchip || hasRockchipLibs) {
            return NpuVendor.ROCKCHIP_RKNN to "RKNN NPU"
        }

        // 7. Generic NNAPI on modern arm64 devices
        val isArm64 = Build.SUPPORTED_ABIS?.any { it.contains("arm64") } == true
        if (hasNnapi && isArm64) {
            return NpuVendor.GENERIC_NNAPI to "ARM64 NNAPI HAL"
        }

        return NpuVendor.NONE to "CPU XNNPACK"
    }

    internal fun resolveQualcommHexagonArch(normSoc: String): String {
        return when {
            normSoc.contains("sm8975") || normSoc.contains("sm8950") || normSoc.contains("8 elite gen 6") ->
                "Hexagon V85 HTP"
            normSoc.contains("sm8850") || normSoc.contains("sm8845") || normSoc.contains("canoe") ||
                normSoc.contains("8 elite gen 5") || normSoc.contains("8s gen 5") ->
                "Hexagon V81 HTP"
            normSoc.contains("sm8750") || normSoc.contains("sun") || normSoc.contains("pakala") ||
                normSoc.contains("8 elite") ->
                "Hexagon V79 HTP"
            normSoc.contains("sm8650") || normSoc.contains("pineapple") || normSoc.contains("8 gen 3") ->
                "Hexagon V75 HTP"
            normSoc.contains("sm8735") || normSoc.contains("tuna") || normSoc.contains("8s gen 4") ||
                normSoc.contains("sm8635") || normSoc.contains("cliff") || normSoc.contains("8s gen 3") ||
                normSoc.contains("sm8550") || normSoc.contains("kalama") || normSoc.contains("8 gen 2") ||
                normSoc.contains("sm7750") || normSoc.contains("7 gen 4") ||
                normSoc.contains("sm7675") || normSoc.contains("7+ gen 3") ||
                normSoc.contains("sm7635") || normSoc.contains("volcano") || normSoc.contains("milos") ||
                normSoc.contains("7s gen 3") ||
                normSoc.contains("sm7550") || normSoc.contains("crow") || normSoc.contains("7 gen 3") ||
                normSoc.contains("sm7435") || normSoc.contains("garnet") || normSoc.contains("7s gen 2") ||
                normSoc.contains("sm6650") || normSoc.contains("sm6475") || normSoc.contains("sm6450") ||
                normSoc.contains("parrot") || normSoc.contains("6 gen 4") || normSoc.contains("6 gen 3") ||
                normSoc.contains("6 gen 1") ->
                "Hexagon V73 HTP"
            normSoc.contains("sm8475") || normSoc.contains("cape") ||
                normSoc.contains("sm8450") || normSoc.contains("taro") || normSoc.contains("waipio") ||
                normSoc.contains("8 gen 1") || normSoc.contains("8+ gen 1") ||
                normSoc.contains("sm7475") || normSoc.contains("ukee") || normSoc.contains("7+ gen 2") ||
                normSoc.contains("sm7450") || normSoc.contains("sm7425") || normSoc.contains("diwali") ||
                normSoc.contains("7 gen 1") || normSoc.contains("sa8255") ->
                "Hexagon V69 HTP"
            normSoc.contains("sm8350") || normSoc.contains("lahaina") || normSoc.contains("888") ||
                normSoc.contains("sm7325") || normSoc.contains("sm7350") || normSoc.contains("sm7315") ||
                normSoc.contains("778g") || normSoc.contains("780g") || normSoc.contains("782g") ||
                normSoc.contains("sa8295") ->
                "Hexagon V68 HTP"
            normSoc.contains("sm8250") || normSoc.contains("865") || normSoc.contains("870") ->
                "Hexagon V66 HTP"
            normSoc.contains("sm7") || normSoc.contains("sm6") ->
                "Hexagon CDSP HTP"
            else -> "Hexagon HTP / QNN"
        }
    }

    internal fun detectExynosSocTag(socSignature: String): String? {
        val norm = socSignature.lowercase(Locale.ROOT)
        return when {
            norm.contains("9965") || norm.contains("e9965") || norm.contains("exynos 2600") -> "E9965"
            norm.contains("9955") || norm.contains("e9955") || norm.contains("exynos 2500") -> "E9955"
            norm.contains("9945") || norm.contains("e9945") || norm.contains("exynos 2400") -> "E9945"
            else -> null
        }
    }

    internal fun computeOptimalCpuThreads(totalCores: Int, vendor: NpuVendor): Int {
        // On heterogeneous big.LITTLE / Prime+Perf+Efficiency mobile SoCs (e.g. 8-core Snapdragon / Dimensity),
        // scheduling more threads than performance cores causes little-core straggler stalls in XNNPACK.
        return when {
            totalCores >= 8 -> 4
            totalCores >= 6 -> 4
            totalCores >= 4 -> 3
            else -> 2
        }
    }

    /**
     * Persistent LiteRT compilation cache directory stored in `noBackupFilesDir` so Android
     * never evicts pre-compiled NPU/GPU/XNNPACK caches across restarts or low-storage sweeps.
     */
    fun persistentLiteRtCacheDir(context: Context, subdir: String = ""): File {
        val base = File(context.applicationContext.noBackupFilesDir, "litert_persistent_cache")
        return if (subdir.isBlank()) base.apply { mkdirs() } else File(base, subdir).apply { mkdirs() }
    }

    /**
     * Persistent Desert Ant 7.1.0 kernel/device selection and GPU cache directory in `noBackupFilesDir`.
     */
    fun persistentDesertAntCacheDir(context: Context, subdir: String = ""): File {
        val base = File(context.applicationContext.noBackupFilesDir, "desertant_cache")
        return if (subdir.isBlank()) base.apply { mkdirs() } else File(base, subdir).apply { mkdirs() }
    }

    /**
     * Applies native environment variables consumed by `libLiteRt.so`, `libDesertAnt.so`,
     * Qualcomm QNN/FastRPC (`libcdsprpc.so`), MediaTek Neuron, and Google Tensor runtimes.
     *
     * Returns a user-facing description of the active hardware delegate.
     */
    fun configureNativeRuntime(
        context: Context,
        requested: HardwareAccelerator,
        lowMemoryPressure: Boolean
    ): String {
        cachedAppContext = context.applicationContext
        val profile = detectHardwareProfile()
        val npuCacheDir = persistentLiteRtCacheDir(context)
        val dalSelectionDir = persistentDesertAntCacheDir(context, "selection")
        val vozGpuCacheDir = persistentDesertAntCacheDir(context, "voz_gpu")
        val threads = if (lowMemoryPressure) {
            profile.recommendedCpuThreads.coerceAtMost(3)
        } else {
            profile.recommendedCpuThreads
        }

        val effectiveMode = when {
            lowMemoryPressure && requested == HardwareAccelerator.AUTO && !profile.hasHardwareNpu ->
                HardwareAccelerator.CPU
            requested == HardwareAccelerator.AUTO -> when {
                profile.hasHardwareNpu -> HardwareAccelerator.NPU
                else -> HardwareAccelerator.GPU
            }
            requested == HardwareAccelerator.NPU && !profile.hasHardwareNpu && !profile.hasNnapiSupport ->
                HardwareAccelerator.GPU
            else -> requested
        }

        try {
            // Native DAL LiteRT thread count (verified in dal_lrt_model_create -> getenv("DAL_LITERT_THREADS"))
            // and DAL_RUN_DEPTH=1 (verified in ParallelRuns.depth -> getenv("DAL_RUN_DEPTH")).
            // Cache dirs ensure compiled NPU/QNN/OpenCL/XNNPACK graphs are persisted across sessions and
            // FastRPC / DSP restarts instead of recompiling on the fly.
            Os.setenv("DAL_LITERT_THREADS", threads.toString(), true)
            Os.setenv("DAL_RUN_DEPTH", "1", true)
            Os.setenv("LITERT_NUM_THREADS", threads.toString(), true)
            Os.setenv("LITERT_NPU_CACHE_DIR", npuCacheDir.absolutePath, true)
            Os.setenv("LITERT_CACHE_DIR", npuCacheDir.absolutePath, true)
            Os.setenv("TFLITE_CACHE_DIR", npuCacheDir.absolutePath, true)
            Os.setenv("OPENCL_CACHE_DIR", npuCacheDir.absolutePath, true)
            Os.setenv("DAL_SELECTION_DIR", dalSelectionDir.absolutePath, true)
            Os.setenv("VOZ_GPU_CACHE_DIR", vozGpuCacheDir.absolutePath, true)

            when (effectiveMode) {
                HardwareAccelerator.NPU -> {
                    Os.setenv("LITERT_USE_NPU", "1", true)
                    Os.setenv("LITERT_USE_NNAPI", "1", true)
                    Os.setenv("LITERT_USE_GPU", "1", true)
                    Os.setenv("DAL_ACCELERATOR", "npu", true)
                    Os.setenv("DAL_DEVICE_ID", "npu", true)
                    Os.setenv("NNAPI_ALLOW_FP16", "1", true)
                    Os.setenv("ORT_NNAPI_ENABLE_FP16", "1", true)

                    val isolatedDir = runCatching {
                        LiteRtNpuLibraryManager.resolveNpuDispatchDir(
                            context = context,
                            vendor = profile.vendor,
                            includeCompilerPlugin = false
                        )
                    }.getOrNull()
                    val isolatedJitDir = if (isolatedDir != null &&
                        LiteRtNpuLibraryManager.hasOnDeviceCompilerPlugin(context, profile.vendor)
                    ) {
                        runCatching {
                            LiteRtNpuLibraryManager.resolveNpuDispatchDir(
                                context = context,
                                vendor = profile.vendor,
                                includeCompilerPlugin = true,
                                includePrepareLib = profile.vendor == NpuVendor.QUALCOMM_HEXAGON
                            )
                        }.getOrNull()
                    } else {
                        null
                    }
                    val dispatchLibDir = isolatedDir?.absolutePath ?: profile.dispatchLibraryDir
                    dispatchLibDir?.let { dir ->
                        Os.setenv("LITERT_DISPATCH_LIBRARY_DIR", dir, true)
                        Os.setenv("LITERT_DISPATCH_LIB_PATH", dir, true)
                    }
                    isolatedJitDir?.absolutePath?.let { jitDir ->
                        Os.setenv("LITERT_COMPILER_PLUGIN_LIBRARY_DIR", jitDir, true)
                        Os.setenv("LITERT_COMPILER_PLUGIN_PATH", jitDir, true)
                    }
                    val qnnSearchPath = listOfNotNull(
                        isolatedDir?.absolutePath,
                        profile.dispatchLibraryDir
                    )
                        .distinct()
                        .joinToString(":")
                        .takeIf { it.isNotBlank() }
                    if (qnnSearchPath != null) {
                        Os.setenv("QNN_LIBRARY_PATH", qnnSearchPath, true)
                    }

                    // Qualcomm Hexagon HTP / CDSP FastRPC library paths & PDR (Process Domain Restart) recovery
                    if (profile.vendor == NpuVendor.QUALCOMM_HEXAGON || profile.hasFastRpcSupport) {
                        val baseDspPath = profile.dspLibraryPath
                            ?: "/vendor/lib/rfsa/adsp;/system/vendor/lib/rfsa/adsp;/vendor/dsp/cdsp"
                        val existingAdsp = runCatching { Os.getenv("ADSP_LIBRARY_PATH") }.getOrNull()
                        val existingCdsp = runCatching { Os.getenv("CDSP_LIBRARY_PATH") }.getOrNull()
                        val dspPath = mergeDspLibraryPath(
                            prependDir = isolatedDir?.absolutePath.orEmpty(),
                            existingEnv = listOfNotNull(existingAdsp, existingCdsp).joinToString(";"),
                            fallbackBase = baseDspPath
                        )
                        Os.setenv("ADSP_LIBRARY_PATH", dspPath, true)
                        Os.setenv("CDSP_LIBRARY_PATH", dspPath, true)
                        // Use "sustained_high_performance" rather than "burst" when not in low-memory mode so
                        // back-to-back live chunks do not trigger Hexagon HTP thermal/voltage throttling or
                        // FastRPC CDSP watchdog timeouts on long dictations.
                        Os.setenv(
                            "QNN_HTP_PERF_MODE",
                            if (lowMemoryPressure) "balanced" else "sustained_high_performance",
                            true
                        )
                        Os.setenv("QNN_HTP_ENABLE_PDR", "1", true)
                        Os.setenv("FASTRPC_PERF_KERNEL", "1", true)
                        Os.setenv("HEXAGON_NPU_ENABLE", "1", true)
                    }

                    // MediaTek NeuroPilot APU hints
                    if (profile.vendor == NpuVendor.MEDIATEK_NEUROPILOT) {
                        Os.setenv("NEURON_RT_PERFORMANCE_MODE", if (lowMemoryPressure) "0" else "1", true)
                        Os.setenv("NEURON_RT_ALLOW_FP16", "1", true)
                        Os.setenv("MTK_NEUROPILOT_ENABLE", "1", true)
                    }

                    // Google Tensor EdgeTPU / DarwiNN hints
                    if (profile.vendor == NpuVendor.GOOGLE_TENSOR) {
                        Os.setenv("LITERT_GOOGLE_TENSOR_ENABLE", "1", true)
                    }

                    // Samsung Exynos ENN / EDEN NPU hints
                    if (profile.vendor == NpuVendor.SAMSUNG_EXYNOS) {
                        Os.setenv("ENN_PREFER_FP16", "1", true)
                    }
                }

                HardwareAccelerator.GPU -> {
                    Os.setenv("LITERT_USE_NPU", "0", true)
                    Os.setenv("LITERT_USE_NNAPI", "0", true)
                    Os.setenv("LITERT_USE_GPU", "1", true)
                    Os.setenv("DAL_ACCELERATOR", "gpu", true)
                    Os.setenv("DAL_DEVICE_ID", "gpu", true)
                }

                HardwareAccelerator.CPU -> {
                    Os.setenv("LITERT_USE_NPU", "0", true)
                    Os.setenv("LITERT_USE_NNAPI", "0", true)
                    Os.setenv("LITERT_USE_GPU", "0", true)
                    Os.setenv("DAL_ACCELERATOR", "cpu", true)
                    Os.setenv("DAL_DEVICE_ID", "cpu", true)
                }

                HardwareAccelerator.AUTO -> Unit
            }
        } catch (t: Throwable) {
            DebugLogManager.logWarning(
                "NpuHardwareManager",
                "Failed to apply native env vars: ${t.message}"
            )
        }

        val activeLabel = when (effectiveMode) {
            HardwareAccelerator.NPU -> {
                val prefix = if (requested == HardwareAccelerator.AUTO) "Auto -> " else ""
                "$prefix${profile.summaryLabel} ($threads CPU fallback threads)"
            }
            HardwareAccelerator.GPU -> {
                val prefix = if (requested == HardwareAccelerator.AUTO) "Auto -> " else ""
                "${prefix}GPU OpenCL/GLES + $threads-thread XNNPACK"
            }
            HardwareAccelerator.CPU -> {
                val suffix = if (lowMemoryPressure && requested != HardwareAccelerator.CPU) " • Low-RAM Safe" else ""
                "CPU ($threads-thread XNNPACK$suffix)"
            }
            HardwareAccelerator.AUTO -> "Auto (${profile.summaryLabel})"
        }

        DebugLogManager.logInfo(
            "NpuHardwareManager",
            "Configured accelerator: requested=${requested.id}, effective=${effectiveMode.id}, " +
                "vendor=${profile.vendor.name}, arch=${profile.npuArchitecture}, soc='${profile.socModel}', " +
                "threads=$threads, libs=${profile.discoveredLibraries.size}"
        )

        return activeLabel
    }

    /**
     * Resolves the `deviceId` string passed to native `LoadedModel(context, deviceId)`
     * based on the user's selected hardware accelerator and detected NPU vendor.
     */
    fun resolveNativeDeviceId(
        requested: HardwareAccelerator,
        lowMemoryPressure: Boolean
    ): String? {
        if (lowMemoryPressure) {
            return "cpu"
        }
        return when (requested) {
            HardwareAccelerator.CPU -> "cpu"
            HardwareAccelerator.GPU -> null // default native computeUnits (.cpuAndGPU / .all)
            HardwareAccelerator.NPU, HardwareAccelerator.AUTO -> null
        }
    }

    enum class OnnxAcceleratorBackend {
        QNN_HTP,
        NNAPI,
        XNNPACK,
        CPU
    }

    /**
     * Owns an initialized [OrtSession] together with its [OrtSession.SessionOptions] and a
     * concise human-readable summary of the active ONNX Runtime execution provider cascade.
     */
    data class ManagedOnnxSession(
        val session: OrtSession,
        val options: OrtSession.SessionOptions,
        val providerSummary: String,
        val backend: OnnxAcceleratorBackend = OnnxAcceleratorBackend.CPU
    ) : AutoCloseable {
        val usesHardwareNpu: Boolean
            get() = backend == OnnxAcceleratorBackend.QNN_HTP || backend == OnnxAcceleratorBackend.NNAPI

        override fun close() {
            runCatching { session.close() }
            runCatching { options.close() }
        }
    }

    internal enum class QnnCacheInspectState {
        BLOCKED,
        READY_CACHED,
        NEEDS_COMPILE
    }

    internal fun shouldAttemptOnnxQnn(
        requested: HardwareAccelerator,
        vendor: NpuVendor,
        hasDynamicShapes: Boolean = false
    ): Boolean =
        !hasDynamicShapes &&
            vendor == NpuVendor.QUALCOMM_HEXAGON &&
            requested != HardwareAccelerator.CPU &&
            requested != HardwareAccelerator.GPU

    internal fun shouldAttemptOnnxNnapi(
        requested: HardwareAccelerator,
        hasDynamicShapes: Boolean = false
    ): Boolean =
        !hasDynamicShapes &&
            requested != HardwareAccelerator.CPU &&
            requested != HardwareAccelerator.GPU

    fun resolveQnnContextCacheDir(cacheKey: String): File? {
        val appCtx = cachedAppContext ?: return null
        return File(File(appCtx.noBackupFilesDir, ORT_QNN_CTX_CACHE_DIR_NAME), cacheKey)
    }

    internal fun computeOnnxModelFingerprint(
        modelFile: File,
        symbolicDims: Map<String, Long>
    ): String {
        val sidecarBytes = listOf(
            File(modelFile.parentFile, "${modelFile.name}_data"),
            File(modelFile.parentFile, "${modelFile.name}.data")
        ).firstOrNull { it.isFile }?.length() ?: 0L
        val dimsPart = symbolicDims.entries
            .sortedBy { it.key }
            .joinToString(",") { "${it.key}=${it.value}" }
        return "${modelFile.name}:${modelFile.length()}:${modelFile.lastModified()}:$sidecarBytes:qnn_${LiteRtNpuLibraryManager.QAIRT_VERSION}:$dimsPart"
    }

    private fun clearQnnCacheArtifacts(cacheDir: File, keepBlockedStamp: Boolean = false) {
        if (!cacheDir.exists()) return
        cacheDir.listFiles()?.forEach { child ->
            if (keepBlockedStamp && child.name == ORT_QNN_BLOCKED_FILE) return@forEach
            runCatching {
                if (child.isDirectory) child.deleteRecursively() else child.delete()
            }
        }
    }

    private fun syncWriteQnnText(target: File, content: String) {
        target.parentFile?.mkdirs()
        FileOutputStream(target, false).use { out ->
            out.write(content.toByteArray(Charsets.UTF_8))
            out.flush()
            runCatching { out.fd.sync() }
        }
    }

    internal fun markQnnContextCacheBlocked(
        cacheDir: File,
        expectedSourceFp: String,
        buildFingerprint: String
    ) {
        cacheDir.mkdirs()
        clearQnnCacheArtifacts(cacheDir, keepBlockedStamp = false)
        runCatching {
            syncWriteQnnText(File(cacheDir, ORT_QNN_BLOCKED_FILE), "$expectedSourceFp|$buildFingerprint")
        }
    }

    fun markQnnContextBlocked(
        cacheDir: File?,
        modelPath: String,
        symbolicDims: Map<String, Long>
    ) {
        val dir = cacheDir ?: return
        val buildFp = runCatching { Build.FINGERPRINT?.takeIf { it.isNotBlank() } }.getOrNull() ?: "unknown"
        val sourceFp = computeOnnxModelFingerprint(File(modelPath), symbolicDims)
        markQnnContextCacheBlocked(dir, sourceFp, buildFp)
    }

    internal fun inspectQnnContextCacheDir(
        cacheDir: File,
        expectedSourceFp: String,
        buildFingerprint: String
    ): QnnCacheInspectState {
        if (!cacheDir.exists()) return QnnCacheInspectState.NEEDS_COMPILE
        val stampValue = "$expectedSourceFp|$buildFingerprint"
        val lockFile = File(cacheDir, ORT_QNN_LOCK_FILE)
        val blockedFile = File(cacheDir, ORT_QNN_BLOCKED_FILE)
        if (lockFile.exists()) {
            runCatching { lockFile.delete() }
            markQnnContextCacheBlocked(cacheDir, expectedSourceFp, buildFingerprint)
            return QnnCacheInspectState.BLOCKED
        }
        if (blockedFile.isFile) {
            val saved = runCatching { blockedFile.readText(Charsets.UTF_8).trim() }.getOrNull()
            if (saved == stampValue) {
                return QnnCacheInspectState.BLOCKED
            }
            runCatching { blockedFile.delete() }
        }
        val ctxModel = File(cacheDir, ORT_QNN_CTX_MODEL_FILE)
        val metaFile = File(cacheDir, ORT_QNN_META_FILE)
        if (ctxModel.isFile && ctxModel.length() > 0L && metaFile.isFile) {
            val matched = runCatching {
                val obj = JSONObject(metaFile.readText(Charsets.UTF_8))
                obj.optString("sourceFp") == expectedSourceFp &&
                    obj.optString("buildFp") == buildFingerprint
            }.getOrDefault(false)
            if (matched) return QnnCacheInspectState.READY_CACHED
        }
        return QnnCacheInspectState.NEEDS_COMPILE
    }

    /**
     * Configures an ONNX Runtime [OrtSession.SessionOptions] instance to maximize NPU/GPU/SIMD
     * execution (Android NNAPI with FP16 relaxation, XNNPACK, and multi-core CPU threads).
     */
    fun configureOnnxSessionForNpu(
        sessionOptions: OrtSession.SessionOptions,
        requested: HardwareAccelerator,
        lowMemoryPressure: Boolean,
        intraThreadsOverride: Int? = null,
        allowNnapi: Boolean = true,
        allowNnapiFp16: Boolean = true,
        allowXnnpack: Boolean = true,
        disablePrepacking: Boolean = false
    ): String {
        val profile = detectHardwareProfile()
        val threads = (intraThreadsOverride ?: profile.recommendedCpuThreads).let { base ->
            if (lowMemoryPressure) base.coerceAtMost(3) else base
        }.coerceAtLeast(1)

        val useNnapi = allowNnapi &&
            !lowMemoryPressure &&
            requested != HardwareAccelerator.CPU &&
            (profile.hasHardwareNpu || profile.hasNnapiSupport || requested == HardwareAccelerator.NPU || requested == HardwareAccelerator.GPU)

        runCatching {
            sessionOptions.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            sessionOptions.setIntraOpNumThreads(threads)
            sessionOptions.setInterOpNumThreads(1)
            sessionOptions.setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
            if (lowMemoryPressure || disablePrepacking) {
                sessionOptions.setMemoryPatternOptimization(false)
                sessionOptions.setCPUArenaAllocator(false)
                sessionOptions.addConfigEntry("session.intra_op.allow_spinning", "0")
            } else {
                sessionOptions.setMemoryPatternOptimization(true)
                sessionOptions.setCPUArenaAllocator(true)
            }
            if (disablePrepacking) {
                sessionOptions.addConfigEntry("session.disable_prepacking", "1")
            }
        }

        val activeProviders = mutableListOf<String>()

        if (useNnapi && profile.hasNnapiSupport) {
            runCatching {
                if (allowNnapiFp16) {
                    sessionOptions.addNnapi(EnumSet.of(NNAPIFlags.USE_FP16))
                } else {
                    sessionOptions.addNnapi()
                }
                val label = when {
                    requested == HardwareAccelerator.GPU -> "NNAPI GPU/NPU"
                    profile.vendor != NpuVendor.NONE -> "NNAPI (${profile.vendor.displayName})"
                    else -> "NNAPI"
                }
                activeProviders.add(label)
            }
        }

        if (allowXnnpack) {
            runCatching {
                sessionOptions.addXnnpack(mapOf("intra_op_num_threads" to threads.toString()))
                activeProviders.add("XNNPACK (${threads}t)")
            }
        }

        runCatching {
            sessionOptions.addCPU(true)
        }
        if (activeProviders.isEmpty()) {
            activeProviders.add("CPU (${threads}t)")
        }

        val summary = activeProviders.joinToString(" -> ")
        DebugLogManager.logInfo(
            "NpuHardwareManager",
            "Configured ONNX Runtime session providers: $summary (requested=${requested.id}, vendor=${profile.vendor.name}, nnapi=$useNnapi)"
        )
        return summary
    }

    /**
     * Creates an [OrtSession] using [requested] hardware acceleration with an automatic safe cascade:
     * 1. Opt-in Qualcomm QNN HTP NPU (with crash-safe context caching when [qnnContextCacheDir] is provided)
     * 2. Android NNAPI NPU/GPU + XNNPACK + CPU (when [allowNnapi] is true and [requested] permits NPU/GPU)
     * 3. XNNPACK SIMD + CPU fallback
     * 4. Pure ONNX Runtime CPU fallback
     */
    fun createAcceleratedOnnxSession(
        env: OrtEnvironment,
        modelPath: String,
        requested: HardwareAccelerator,
        lowMemoryPressure: Boolean,
        intraThreadsOverride: Int? = null,
        allowNnapi: Boolean = true,
        allowNnapiFp16: Boolean = true,
        disablePrepacking: Boolean = false,
        allowQnn: Boolean = false,
        allowQnnFp16: Boolean = true,
        symbolicDimOverrides: Map<String, Long> = emptyMap(),
        qnnContextCacheDir: File? = null,
        minContextCacheFreeBytes: Long = 2_000_000_000L
    ): ManagedOnnxSession {
        val profile = detectHardwareProfile()
        val threads = (intraThreadsOverride ?: profile.recommendedCpuThreads).let { base ->
            if (lowMemoryPressure) base.coerceAtMost(3) else base
        }.coerceAtLeast(1)

        // Stage 1: Opt-in Qualcomm QNN HTP EP (static symbolic dims + crash-safe EPContext caching)
        if (allowQnn &&
            !lowMemoryPressure &&
            shouldAttemptOnnxQnn(requested, profile.vendor, hasDynamicShapes = false)
        ) {
            val appCtx = cachedAppContext
            val nativeLibDir = appCtx?.applicationInfo?.nativeLibraryDir
                ?.takeIf { it.isNotBlank() }
                ?.let { File(it) }
            val qnnHtpLib = nativeLibDir?.let { File(it, "libQnnHtp.so") }?.takeIf { it.isFile }
            val qnnPrepareLib = nativeLibDir?.let { File(it, LiteRtNpuLibraryManager.QAIRT_PREPARE_LIB_NAME) }
                ?.takeIf { it.isFile }

            if (appCtx != null && qnnHtpLib != null && qnnPrepareLib != null) {
                val skelDir = runCatching { LiteRtNpuLibraryManager.stageQairtRuntime(appCtx) }.getOrNull()
                if (skelDir != null) {
                    val baseDspPath = profile.dspLibraryPath
                        ?: "/vendor/lib/rfsa/adsp;/system/vendor/lib/rfsa/adsp;/vendor/dsp/cdsp"
                    val existingAdsp = runCatching { Os.getenv("ADSP_LIBRARY_PATH") }.getOrNull()
                    val existingCdsp = runCatching { Os.getenv("CDSP_LIBRARY_PATH") }.getOrNull()
                    val dspPath = mergeDspLibraryPath(
                        prependDir = skelDir.absolutePath,
                        existingEnv = listOfNotNull(existingAdsp, existingCdsp).joinToString(";"),
                        fallbackBase = baseDspPath
                    )
                    runCatching {
                        Os.setenv("ADSP_LIBRARY_PATH", dspPath, true)
                        Os.setenv("CDSP_LIBRARY_PATH", dspPath, true)
                        Os.setenv("QNN_LIBRARY_PATH", nativeLibDir.absolutePath, true)
                    }
                }

                val buildFp = runCatching { Build.FINGERPRINT?.takeIf { it.isNotBlank() } }.getOrNull() ?: "unknown"
                val sourceFp = computeOnnxModelFingerprint(File(modelPath), symbolicDimOverrides)
                val cacheState = if (qnnContextCacheDir != null) {
                    inspectQnnContextCacheDir(qnnContextCacheDir, sourceFp, buildFp)
                } else {
                    QnnCacheInspectState.NEEDS_COMPILE
                }
                val qnnOptionsMap = linkedMapOf(
                    "backend_path" to qnnHtpLib.absolutePath,
                    "htp_performance_mode" to if (lowMemoryPressure) "balanced" else "sustained_high_performance",
                    "enable_htp_fp16_precision" to if (allowQnnFp16) "1" else "0",
                    "htp_graph_finalization_optimization_mode" to "2"
                )
                val summary = "QNN HTP (${profile.npuArchitecture}) -> XNNPACK"

                if (cacheState == QnnCacheInspectState.BLOCKED) {
                    DebugLogManager.logInfo(
                        TAG,
                        "Skipping QNN HTP for ${File(modelPath).name} (blocked after prior crash/failure on this build)"
                    )
                } else {
                    if (cacheState == QnnCacheInspectState.READY_CACHED && qnnContextCacheDir != null) {
                        val ctxFile = File(qnnContextCacheDir, ORT_QNN_CTX_MODEL_FILE)
                        val cachedOpts = OrtSession.SessionOptions()
                        try {
                            cachedOpts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                            cachedOpts.setIntraOpNumThreads(threads)
                            cachedOpts.setInterOpNumThreads(1)
                            cachedOpts.setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
                            cachedOpts.addQnn(qnnOptionsMap)
                            runCatching { cachedOpts.addXnnpack(mapOf("intra_op_num_threads" to threads.toString())) }
                            runCatching { cachedOpts.addCPU(true) }
                            val session = env.createSession(ctxFile.absolutePath, cachedOpts)
                            DebugLogManager.logInfo(TAG, "Loaded cached QNN HTP context for ${File(modelPath).name}")
                            return ManagedOnnxSession(session, cachedOpts, "$summary (cached)", OnnxAcceleratorBackend.QNN_HTP)
                        } catch (t: Throwable) {
                            runCatching { cachedOpts.close() }
                            clearQnnCacheArtifacts(qnnContextCacheDir, keepBlockedStamp = false)
                            DebugLogManager.logWarn(
                                TAG,
                                "Cached QNN HTP context load failed for ${File(modelPath).name} (${t.message}); recompiling"
                            )
                        }
                    }

                    val compileOpts = OrtSession.SessionOptions()
                    val lockFile = qnnContextCacheDir?.let { File(it, ORT_QNN_LOCK_FILE) }
                    val ctxFile = qnnContextCacheDir?.let { File(it, ORT_QNN_CTX_MODEL_FILE) }
                    val dumpContext = qnnContextCacheDir != null && run {
                        qnnContextCacheDir.mkdirs()
                        clearQnnCacheArtifacts(qnnContextCacheDir, keepBlockedStamp = false)
                        qnnContextCacheDir.usableSpace >= minContextCacheFreeBytes
                    }
                    try {
                        compileOpts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                        compileOpts.setIntraOpNumThreads(threads)
                        compileOpts.setInterOpNumThreads(1)
                        compileOpts.setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
                        for ((dimName, dimVal) in symbolicDimOverrides) {
                            compileOpts.setSymbolicDimensionValue(dimName, dimVal)
                        }
                        if (dumpContext && lockFile != null && ctxFile != null) {
                            syncWriteQnnText(lockFile, System.currentTimeMillis().toString())
                            compileOpts.addConfigEntry("ep.context_enable", "1")
                            compileOpts.addConfigEntry("ep.context_embed_mode", "0")
                            compileOpts.addConfigEntry("ep.context_file_path", ctxFile.absolutePath)
                            compileOpts.addConfigEntry(
                                "ep.context_model_external_initializers_file_name",
                                "${ctxFile.name}.data"
                            )
                        }
                        compileOpts.addQnn(qnnOptionsMap)
                        runCatching { compileOpts.addXnnpack(mapOf("intra_op_num_threads" to threads.toString())) }
                        runCatching { compileOpts.addCPU(true) }
                        val session = env.createSession(modelPath, compileOpts)
                        if (dumpContext && qnnContextCacheDir != null && ctxFile != null &&
                            ctxFile.isFile && ctxFile.length() > 0L
                        ) {
                            val meta = JSONObject()
                                .put("sourceFp", sourceFp)
                                .put("buildFp", buildFp)
                                .put("qairtVersion", LiteRtNpuLibraryManager.QAIRT_VERSION)
                            runCatching {
                                syncWriteQnnText(File(qnnContextCacheDir, ORT_QNN_META_FILE), meta.toString())
                            }
                        }
                        DebugLogManager.logInfo(
                            TAG,
                            "Created QNN HTP session for ${File(modelPath).name} (contextCached=$dumpContext, dims=$symbolicDimOverrides)"
                        )
                        return ManagedOnnxSession(session, compileOpts, summary, OnnxAcceleratorBackend.QNN_HTP)
                    } catch (t: Throwable) {
                        runCatching { compileOpts.close() }
                        if (qnnContextCacheDir != null) {
                            clearQnnCacheArtifacts(qnnContextCacheDir, keepBlockedStamp = false)
                        }
                        DebugLogManager.logWarn(
                            TAG,
                            "ONNX QNN HTP session creation failed for ${File(modelPath).name} (${t.message}); falling back"
                        )
                    } finally {
                        if (lockFile != null) {
                            runCatching { lockFile.delete() }
                        }
                    }
                }
            }
        }

        // Stage 2: Android NNAPI NPU/GPU + XNNPACK + CPU
        val attemptNnapi = allowNnapi && !lowMemoryPressure && requested != HardwareAccelerator.CPU
        if (attemptNnapi) {
            val nnapiOptions = OrtSession.SessionOptions()
            for ((dimName, dimVal) in symbolicDimOverrides) {
                runCatching { nnapiOptions.setSymbolicDimensionValue(dimName, dimVal) }
            }
            val nnapiSummary = configureOnnxSessionForNpu(
                sessionOptions = nnapiOptions,
                requested = requested,
                lowMemoryPressure = lowMemoryPressure,
                intraThreadsOverride = intraThreadsOverride,
                allowNnapi = true,
                allowNnapiFp16 = allowNnapiFp16,
                allowXnnpack = true,
                disablePrepacking = disablePrepacking
            )
            try {
                val session = env.createSession(modelPath, nnapiOptions)
                return ManagedOnnxSession(session, nnapiOptions, nnapiSummary, OnnxAcceleratorBackend.NNAPI)
            } catch (t: Throwable) {
                runCatching { nnapiOptions.close() }
                DebugLogManager.logWarn(
                    "NpuHardwareManager",
                    "ONNX NPU/NNAPI session creation failed for ${File(modelPath).name} (${t.message}); falling back to XNNPACK/CPU"
                )
            }
        }

        // Stage 3: XNNPACK SIMD + CPU (keep dynamic shapes unpadded for fast variable-length CPU runs)
        val xnnOptions = OrtSession.SessionOptions()
        val xnnSummary = configureOnnxSessionForNpu(
            sessionOptions = xnnOptions,
            requested = HardwareAccelerator.CPU,
            lowMemoryPressure = lowMemoryPressure,
            intraThreadsOverride = intraThreadsOverride,
            allowNnapi = false,
            allowXnnpack = true,
            disablePrepacking = disablePrepacking
        )
        try {
            val session = env.createSession(modelPath, xnnOptions)
            return ManagedOnnxSession(session, xnnOptions, xnnSummary, OnnxAcceleratorBackend.XNNPACK)
        } catch (t: Throwable) {
            runCatching { xnnOptions.close() }
            DebugLogManager.logWarn(
                "NpuHardwareManager",
                "ONNX XNNPACK session creation failed for ${File(modelPath).name} (${t.message}); falling back to pure CPU"
            )
        }

        // Stage 4: Pure CPU
        val cpuOptions = OrtSession.SessionOptions()
        val cpuSummary = configureOnnxSessionForNpu(
            sessionOptions = cpuOptions,
            requested = HardwareAccelerator.CPU,
            lowMemoryPressure = lowMemoryPressure,
            intraThreadsOverride = intraThreadsOverride,
            allowNnapi = false,
            allowXnnpack = false,
            disablePrepacking = disablePrepacking
        )
        return try {
            val session = env.createSession(modelPath, cpuOptions)
            ManagedOnnxSession(session, cpuOptions, cpuSummary, OnnxAcceleratorBackend.CPU)
        } catch (t: Throwable) {
            runCatching { cpuOptions.close() }
            throw t
        }
    }

    /**
     * Creates a LiteRT NPU [Environment] backed by the bundled/vendor-isolated QAIRT/Neuron/EdgeTPU/Samsung
     * dispatch and compiler plugin libraries, returning `null` if NPU dispatch is unavailable.
     */
    fun createLiteRtNpuEnvironment(
        context: Context,
        isAotBinary: Boolean,
        profile: NpuHardwareProfile,
        compilerCacheDir: File? = null,
        includePrepareLib: Boolean = !isAotBinary
    ): Environment? {
        val appContext = context.applicationContext
        cachedAppContext = appContext
        val vendorDir = LiteRtNpuLibraryManager.resolveNpuDispatchDir(
            context = appContext,
            vendor = profile.vendor,
            includeCompilerPlugin = !isAotBinary,
            includePrepareLib = includePrepareLib
        ) ?: return null

        if (profile.vendor == NpuVendor.SAMSUNG_EXYNOS) {
            runCatching { Os.setenv("ENN_PREFER_FP16", "1", true) }
        } else if (profile.vendor == NpuVendor.QUALCOMM_HEXAGON || profile.hasFastRpcSupport) {
            val baseDspPath = profile.dspLibraryPath
                ?: "/vendor/lib/rfsa/adsp;/system/vendor/lib/rfsa/adsp;/vendor/dsp/cdsp"
            val existingAdsp = runCatching { Os.getenv("ADSP_LIBRARY_PATH") }.getOrNull()
            val existingCdsp = runCatching { Os.getenv("CDSP_LIBRARY_PATH") }.getOrNull()
            val dspPath = mergeDspLibraryPath(
                prependDir = vendorDir.absolutePath,
                existingEnv = listOfNotNull(existingAdsp, existingCdsp).joinToString(";"),
                fallbackBase = baseDspPath
            )
            runCatching {
                Os.setenv("ADSP_LIBRARY_PATH", dspPath, true)
                Os.setenv("CDSP_LIBRARY_PATH", dspPath, true)
                Os.setenv("QNN_LIBRARY_PATH", vendorDir.absolutePath, true)
            }
        }

        val envOptions = buildMap {
            put(Environment.Option.DispatchLibraryDir, vendorDir.absolutePath)
            if (!isAotBinary) {
                put(Environment.Option.CompilerPluginLibraryDir, vendorDir.absolutePath)
            }
        }
        val cacheWrappedContext: Context? = if (compilerCacheDir != null) {
            compilerCacheDir.mkdirs()
            object : ContextWrapper(appContext) {
                override fun getCacheDir(): File = compilerCacheDir
            }
        } else if (!isAotBinary) {
            val persistentJitCache = File(appContext.noBackupFilesDir, "litert_npu_jit_cache").apply { mkdirs() }
            object : ContextWrapper(appContext) {
                override fun getCacheDir(): File = persistentJitCache
            }
        } else {
            null
        }
        val env = runCatching {
            if (cacheWrappedContext == null) {
                Environment.create(envOptions)
            } else {
                Environment.create(cacheWrappedContext, envOptions, true)
            }
        }.getOrElse { err ->
            DebugLogManager.logWarn(
                "NpuHardwareManager",
                "Failed to create LiteRT NPU Environment (${vendorDir.name}): ${err.message}"
            )
            return null
        }

        val available = runCatching { env.getAvailableAccelerators() }.getOrElse { emptySet() }
        DebugLogManager.logInfo(
            "NpuHardwareManager",
            "LiteRT NPU Environment (${vendorDir.absolutePath}, aot=$isAotBinary) accelerators=$available"
        )
        if (Accelerator.NPU !in available) {
            DebugLogManager.logWarn(
                "NpuHardwareManager",
                "Accelerator.NPU unavailable in LiteRT Environment ($available) for ${profile.vendor.name}"
            )
            runCatching { env.close() }
            return null
        }
        return env
    }

    private fun buildSocSignature(): String {
        val parts = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                val soc = Build.SOC_MODEL
                if (!soc.isNullOrBlank() && soc != Build.UNKNOWN) parts.add(soc)
                val mf = Build.SOC_MANUFACTURER
                if (!mf.isNullOrBlank() && mf != Build.UNKNOWN) parts.add(mf)
            }
        }
        runCatching {
            val hw = Build.HARDWARE
            if (!hw.isNullOrBlank() && hw != Build.UNKNOWN) parts.add(hw)
            val board = Build.BOARD
            if (!board.isNullOrBlank() && board != Build.UNKNOWN) parts.add(board)
        }
        for (prop in listOf("ro.soc.model", "ro.board.platform", "ro.hardware.chipname", "ro.ChipName")) {
            val value = readSystemProperty(prop)
            if (!value.isNullOrBlank()) {
                parts.add(value)
            }
        }
        return parts.distinct().joinToString(" ")
    }

    /**
     * Merges [prependDir], all existing semicolon-separated entries from [existingEnv], and
     * [fallbackBase] in order without duplicates so LiteRT NPU and llama.cpp Hexagon HTP never
     * overwrite each other's `ADSP_LIBRARY_PATH` / `CDSP_LIBRARY_PATH`.
     */
    internal fun mergeDspLibraryPath(
        prependDir: String,
        existingEnv: String?,
        fallbackBase: String
    ): String {
        val entries = LinkedHashSet<String>()
        if (prependDir.isNotBlank()) {
            prependDir.split(';').forEach { part ->
                val trimmed = part.trim()
                if (trimmed.isNotEmpty()) entries.add(trimmed)
            }
        }
        if (!existingEnv.isNullOrBlank()) {
            existingEnv.split(';').forEach { part ->
                val trimmed = part.trim()
                if (trimmed.isNotEmpty()) entries.add(trimmed)
            }
        }
        if (fallbackBase.isNotBlank()) {
            fallbackBase.split(';').forEach { part ->
                val trimmed = part.trim()
                if (trimmed.isNotEmpty()) entries.add(trimmed)
            }
        }
        return entries.joinToString(";")
    }

    private fun readSystemProperty(key: String): String? {
        return try {
            val clazz = Class.forName("android.os.SystemProperties")
            val getMethod = clazz.getMethod("get", String::class.java, String::class.java)
            val v = getMethod.invoke(null, key, "") as? String
            v?.takeIf { it.isNotBlank() }
        } catch (_: Throwable) {
            null
        }
    }
}
