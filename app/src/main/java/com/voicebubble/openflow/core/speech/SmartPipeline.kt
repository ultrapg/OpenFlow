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

import ai.desertant.ear.Ear
import ai.desertant.voz.Transcription
import ai.desertant.voz.Voz
import ai.desertant.voz.Word
import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.os.Debug
import android.os.SystemClock
import android.util.Log
import com.voicebubble.openflow.core.debug.DebugLogManager
import com.voicebubble.openflow.settings.CANARY_SUPPORTED_LANGUAGES
import com.voicebubble.openflow.settings.CohereTranscribeVariant
import com.voicebubble.openflow.settings.DesertAntModel
import com.voicebubble.openflow.settings.DesertAntModelStorage
import com.voicebubble.openflow.settings.DictationChunkSettings
import com.voicebubble.openflow.settings.GemmaPromptPreset
import com.voicebubble.openflow.settings.HardwareAccelerator
import com.voicebubble.openflow.settings.LlmModelChoice
import com.voicebubble.openflow.settings.LlmProviderMode
import com.voicebubble.openflow.settings.LlmRuntimeBackend
import com.voicebubble.openflow.settings.ModelDownloadManager
import com.voicebubble.openflow.settings.ModelQueueStatus
import com.voicebubble.openflow.settings.ModelSettings
import com.voicebubble.openflow.settings.NemotronChunkSize
import com.voicebubble.openflow.settings.CleanupTaggerStyle
import com.voicebubble.openflow.settings.FluidSpeechMode
import com.voicebubble.openflow.settings.FluidSpeechProVariant
import com.voicebubble.openflow.settings.ParakeetUltraAotSoc
import com.voicebubble.openflow.settings.ParakeetUltraRuntime
import com.voicebubble.openflow.settings.ParakeetUltraVariant
import com.voicebubble.openflow.settings.ParakeetV3AotSoc
import com.voicebubble.openflow.settings.ParakeetV3Variant
import com.voicebubble.openflow.settings.SttEngine
import com.voicebubble.openflow.settings.VozVariant
import com.voicebubble.openflow.settings.WHISPER_SUPPORTED_LANGUAGES
import com.voicebubble.openflow.settings.WhisperModelFamily
import com.voicebubble.openflow.settings.WhisperRuntime
import com.voicebubble.openflow.settings.WhisperVariant
import com.voicebubble.openflow.settings.PunctuationModelChoice
import com.voicebubble.openflow.settings.supportedLanguages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * Per-model runtime load status exposed to the UI.
 */
enum class ModelLoadState(val label: String) {
    DISABLED("Off"),
    BYPASSED("Bypassed"),
    NOT_DOWNLOADED("Not downloaded"),
    STANDBY("Standby"),
    REMOTE("Remote"),
    LOADING("Loading..."),
    LOADED("In RAM"),
    ACTIVE("Active"),
    ERROR("Error")
}

/**
 * High-level lifecycle phase of [SmartPipeline].
 */
enum class PipelinePhase(val label: String) {
    UNINITIALIZED("Standby"),
    LOADING("Loading..."),
    WARMING_UP("Warming up..."),
    READY("Ready"),
    TRANSCRIBING("Transcribing..."),
    STANDBY_EVICTED("Standby"),
    ERROR("Error")
}

/**
 * Snapshot of JVM Heap, Native Heap, and OS System RAM headroom.
 * Prevents OOM crashes that occur when JVM Dalvik/ART heap is nearly full even though the
 * device has many gigabytes of free physical system RAM.
 */
data class MemoryPressureReport(
    val systemAvailMb: Long,
    val systemTotalMb: Long,
    val systemLowMemoryFlag: Boolean,
    val jvmUsedMb: Long,
    val jvmMaxMb: Long,
    val jvmFreeHeadroomMb: Long,
    val nativeAllocatedMb: Long
) {
    val jvmUsedRatio: Double
        get() = if (jvmMaxMb > 0L) jvmUsedMb.toDouble() / jvmMaxMb.toDouble() else 0.0

    val isJvmHeapTight: Boolean
        get() = jvmFreeHeadroomMb < 64L || jvmUsedRatio >= 0.80

    val isJvmHeapCritical: Boolean
        get() = jvmFreeHeadroomMb < 36L || jvmUsedRatio >= 0.88

    val isSystemRamTight: Boolean
        get() = systemLowMemoryFlag || systemAvailMb < 750L

    val isSystemRamCritical: Boolean
        get() = systemLowMemoryFlag || systemAvailMb < 450L

    /**
     * Informational telemetry flag. Note: On 64-bit Qualcomm Snapdragon (Adreno OpenCL / QNN HTP),
     * `Debug.getNativeHeapAllocatedSize()` includes ~4.6 GB of virtual GPU/DSP address space mappings
     * even when actual RSS is ~1.8 GB and >2 GB of physical RAM is free, so this must not trigger
     * mid-pipeline native session teardowns.
     */
    val isNativeHeapHigh: Boolean
        get() = nativeAllocatedMb > 1_350L

    val isAnyMemoryTight: Boolean
        get() = isJvmHeapTight || isSystemRamTight

    val isCriticalPressure: Boolean
        get() = isJvmHeapCritical || isSystemRamCritical

    /**
     * Selects Gemma 4 E2B's KV-cache context window & speculative decoding tier from physical RAM headroom.
     */
    val gemmaMemoryMode: GemmaMemoryMode
        get() = when {
            isAnyMemoryTight || systemAvailMb < 1_200L -> GemmaMemoryMode.LOW_MEMORY
            systemAvailMb < 2_200L -> GemmaMemoryMode.MODERATE_HEADROOM
            else -> GemmaMemoryMode.HIGH_HEADROOM
        }

    /**
     * Whether enough free system & JVM RAM exists to hold a pre-prefilled standby system-prompt `Conversation`
     * in Gemma 4 E2B's KV cache (~150–250 MB) while idle or recording.
     */
    val canPrewarmGemmaPromptCache: Boolean
        get() = !isAnyMemoryTight && systemAvailMb >= 1_350L && jvmFreeHeadroomMb >= 96L

    /**
     * Scales system-prompt KV-cache pre-warming threshold to the active [llmChoice]'s KV footprint.
     */
    fun canPrewarmLlmPromptCache(llmChoice: LlmModelChoice): Boolean {
        if (!llmChoice.supportsPrefaceKvPrefill) return false
        return when (llmChoice) {
            LlmModelChoice.S1_MINI ->
                !isAnyMemoryTight && systemAvailMb >= 950L && jvmFreeHeadroomMb >= 64L
            LlmModelChoice.CLEANUP_1 -> false
            LlmModelChoice.CLEANUP_TAGGER_V3_1 -> false
            LlmModelChoice.GEMMA_4_E2B ->
                canPrewarmGemmaPromptCache
        }
    }

    /**
     * Determines whether `Voz` (~1.3 GB) and the selected [llmChoice] can safely stay co-resident in RAM
     * without risking an Android LMKD out-of-memory kill.
     *
     * Accounts for whether each model's memory is *already* reflected in [systemAvailMb] or still needs
     * to be allocated on top of current usage.
     */
    fun canKeepVozAndLlmCoResident(
        llmChoice: LlmModelChoice,
        vozAlreadyLoaded: Boolean,
        llmAlreadyLoaded: Boolean
    ): Boolean {
        if (llmChoice == LlmModelChoice.CLEANUP_TAGGER_V3_1) return !isCriticalPressure
        if (isAnyMemoryTight) return false
        if (llmChoice == LlmModelChoice.GEMMA_4_E2B) {
            return when {
                vozAlreadyLoaded && llmAlreadyLoaded ->
                    systemAvailMb >= 1_050L
                vozAlreadyLoaded && !llmAlreadyLoaded ->
                    systemTotalMb >= 7_200L && systemAvailMb >= 2_100L
                !vozAlreadyLoaded && llmAlreadyLoaded ->
                    systemTotalMb >= 7_200L && systemAvailMb >= 2_150L
                else ->
                    systemTotalMb >= 7_500L && systemAvailMb >= 2_500L
            }
        }
        val llmNeedMb = llmChoice.estimatedStandaloneRamMb.toLong()
        val minTotalRamMb = when {
            llmNeedMb <= 1_150L -> 5_200L
            llmNeedMb >= 1_600L -> 7_200L
            else -> 6_200L
        }
        return when {
            vozAlreadyLoaded && llmAlreadyLoaded ->
                systemAvailMb >= 850L
            vozAlreadyLoaded && !llmAlreadyLoaded ->
                systemTotalMb >= minTotalRamMb && systemAvailMb >= llmNeedMb + 500L
            !vozAlreadyLoaded && llmAlreadyLoaded ->
                systemTotalMb >= minTotalRamMb && systemAvailMb >= 1_900L
            else ->
                systemTotalMb >= minTotalRamMb && systemAvailMb >= llmNeedMb + 1_650L
        }
    }

    /**
     * Backwards-compatible helper for Gemma 4 E2B co-residency checks.
     */
    fun canKeepVozAndGemmaCoResident(
        vozAlreadyLoaded: Boolean,
        gemmaAlreadyLoaded: Boolean
    ): Boolean = canKeepVozAndLlmCoResident(
        llmChoice = LlmModelChoice.GEMMA_4_E2B,
        vozAlreadyLoaded = vozAlreadyLoaded,
        llmAlreadyLoaded = gemmaAlreadyLoaded
    )
}

/**
 * Observable snapshot of the speech pipeline's loaded models, active hardware accelerator,
 * detected NPU profile, and most recent inference performance.
 */
data class PipelineStatus(
    val phase: PipelinePhase = PipelinePhase.UNINITIALIZED,
    val configuredAccelerator: HardwareAccelerator = HardwareAccelerator.AUTO,
    val activeAcceleratorLabel: String = "Auto (NPU / GPU / CPU)",
    val activeGemmaBackendLabel: String? = null,
    val detectedNpuSummary: String = NpuHardwareManager.cachedHardwareSummaryOrQuick(),
    val dynamicLoadingMode: String = "Adaptive Stage Management",
    val modelStates: Map<DesertAntModel, ModelLoadState> = DesertAntModel.entries.associateWith { model ->
        when (model) {
            DesertAntModel.VOZ, DesertAntModel.EAR -> ModelLoadState.STANDBY
            else -> ModelLoadState.DISABLED
        }
    },
    val statusMessage: String = "0 MB in RAM · loads on tap",
    val lastInferenceMs: Long? = null,
    val lastAudioDurationMs: Long? = null,
    val lastWarmupMs: Long? = null,
    val loadedCount: Int = 0,
    val enabledCount: Int = 1
) {
    val isReady: Boolean
        get() = phase == PipelinePhase.READY ||
            phase == PipelinePhase.STANDBY_EVICTED ||
            modelStates[DesertAntModel.VOZ] == ModelLoadState.LOADED ||
            modelStates[DesertAntModel.VOZ] == ModelLoadState.REMOTE ||
            modelStates[DesertAntModel.VOZ] == ModelLoadState.ACTIVE ||
            modelStates[DesertAntModel.NEMOTRON_3_5_INT8] == ModelLoadState.LOADED ||
            modelStates[DesertAntModel.NEMOTRON_3_5_INT8] == ModelLoadState.ACTIVE ||
            modelStates[DesertAntModel.PARAKEET_ULTRA] == ModelLoadState.LOADED ||
            modelStates[DesertAntModel.PARAKEET_ULTRA] == ModelLoadState.ACTIVE ||
            modelStates[DesertAntModel.COHERE_TRANSCRIBE_2_NANO] == ModelLoadState.LOADED ||
            modelStates[DesertAntModel.COHERE_TRANSCRIBE_2_NANO] == ModelLoadState.ACTIVE ||
            modelStates[DesertAntModel.PARAKEET_REDUX] == ModelLoadState.LOADED ||
            modelStates[DesertAntModel.PARAKEET_REDUX] == ModelLoadState.ACTIVE ||
            modelStates[DesertAntModel.PARAKEET_V3] == ModelLoadState.LOADED ||
            modelStates[DesertAntModel.PARAKEET_V3] == ModelLoadState.ACTIVE ||
            modelStates[DesertAntModel.FLUID_SPEECH_PRO] == ModelLoadState.LOADED ||
            modelStates[DesertAntModel.FLUID_SPEECH_PRO] == ModelLoadState.ACTIVE ||
            modelStates[DesertAntModel.WHISPER_LARGE_V3_TURBO] == ModelLoadState.LOADED ||
            modelStates[DesertAntModel.WHISPER_LARGE_V3_TURBO] == ModelLoadState.ACTIVE ||
            modelStates[DesertAntModel.WHISPER_LARGE_V3] == ModelLoadState.LOADED ||
            modelStates[DesertAntModel.WHISPER_LARGE_V3] == ModelLoadState.ACTIVE ||
            modelStates[DesertAntModel.WHISPER_MEDIUM] == ModelLoadState.LOADED ||
            modelStates[DesertAntModel.WHISPER_MEDIUM] == ModelLoadState.ACTIVE ||
            modelStates[DesertAntModel.WHISPER_SMALL] == ModelLoadState.LOADED ||
            modelStates[DesertAntModel.WHISPER_SMALL] == ModelLoadState.ACTIVE ||
            modelStates[DesertAntModel.CANARY_1B_V2] == ModelLoadState.LOADED ||
            modelStates[DesertAntModel.CANARY_1B_V2] == ModelLoadState.ACTIVE
}

/**
 * Orchestrates the Desert Ant Labs on-device audio AI pipeline:
 * 1. `Ear` — Spoken language identification (optional)
 * 2. `Voz` — Multilingual speech-to-text across 25 European languages
 * 3. Cross-chunk stitching & custom vocabulary normalization
 * 4. Optional single-model AI post-processing (`Gemma 4 E2B` / `Qwen3 4B` / `Qwen3 4B Instruct 2507` / `Granite 4.1 3B` / `Granite 4.2 3B` via `LiteRT-LM`) or `Punct`
 */
class SmartPipeline(
    context: Context,
    initialSettings: ModelSettings = ModelSettings.load(context)
) {

    companion object {
        private const val TAG = "SmartPipeline"
        const val SAMPLE_RATE_HZ: Double = 16_000.0
        const val IDLE_TIMEOUT_MS: Long = 20 * 60_000L // 20 minutes warm retention for core audio
        const val LLM_IDLE_TIMEOUT_MS: Long = 5 * 60_000L // 5 minutes burst retention for on-demand LLM
        const val SCREEN_OFF_DEEP_SLEEP_UNLOAD_MS: Long = 45_000L // 45s fast unload when display is locked/off
        const val FAST_POST_PROC_OVERLAP_MS: Long = 1_200L // Overlap light LLM / Punct init at 1.2s during recording
        const val DEFERRED_POST_PROC_OVERLAP_MS: Long = 2_000L // Overlap heavy LLM init at 2.0s during recording
        private const val SILENCE_THRESHOLD: Float = 0.0035f
        private const val SILENCE_PAD_SAMPLES: Int = 2_560 // 160 ms @ 16 kHz

        // Chunking bounds to guarantee bounded Conformer memory on arbitrarily long dictations
        const val DEFAULT_MAX_CHUNK_SAMPLES: Int = 18 * 16_000 // 18.0s @ 16 kHz
        const val DEFAULT_MIN_CHUNK_SAMPLES: Int = 10 * 16_000 // 10.0s @ 16 kHz
        const val LOW_MEM_MAX_CHUNK_SAMPLES: Int = 12 * 16_000 // 12.0s @ 16 kHz
        const val LOW_MEM_MIN_CHUNK_SAMPLES: Int = 7 * 16_000  // 7.0s @ 16 kHz
        private const val MAX_EAR_WINDOW_SAMPLES: Int = 88_000 // 5.5s @ 16 kHz
        private const val MAX_EAR_WINDOW_SAMPLES_CANARY: Int = 480_000 // 30.0s @ 16 kHz (1 full Ear window)
        private const val TIGHT_HEAP_EAR_WINDOW_SAMPLES: Int = 160_000 // 10.0s @ 16 kHz

        private data class ResolvedLanguageOutcome(
            val language: String,
            val confidentDetection: Boolean
        )

        enum class TrimMemoryAction {
            /** Drop only cached LLM prompt KV state; keep loaded weights warm (e.g. UI_HIDDEN when switching to chat app). */
            DROP_KV_CACHE_ONLY,
            /** Unload optional auxiliary models (`Ear`, `Punct`, `LiteRT-LM`) while keeping `Voz` ready. */
            EVICT_OPTIONAL_MODELS,
            /** Severe memory pressure: unload optional models, plus unload `Voz` if physical RAM is critical or LRU is COMPLETE. */
            SEVERE_EVICT
        }

        /**
         * Correctly separates Android's two distinct `ComponentCallbacks2.TRIM_MEMORY_*` integer bands:
         * - Running band (`5` = MODERATE, `10` = LOW, `15` = CRITICAL)
         * - UI / LRU background band (`20` = UI_HIDDEN, `40` = BACKGROUND, `60` = MODERATE, `80` = COMPLETE)
         */
        @Suppress("DEPRECATION")
        fun classifyTrimMemoryAction(level: Int): TrimMemoryAction {
            return when {
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
                    level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE -> TrimMemoryAction.SEVERE_EVICT
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
                    level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> TrimMemoryAction.EVICT_OPTIONAL_MODELS
                else -> TrimMemoryAction.DROP_KV_CACHE_ONLY
            }
        }

        /**
         * Computes the effective idle auto-unload delay in milliseconds (`null` = never auto-unload, `0L` = immediate).
         * When the screen is OFF, caps retention at [SCREEN_OFF_DEEP_SLEEP_UNLOAD_MS] (`45s`) so native NPU/GPU/CPU
         * sessions release quickly for deep sleep once the phone is locked, while surviving brief lock/unlock taps.
         */
        fun computeEffectiveIdleTimeoutMs(unloadMinutes: Int, isScreenInteractive: Boolean): Long? {
            return when {
                unloadMinutes == ModelSettings.AUTO_UNLOAD_NEVER -> null
                unloadMinutes == ModelSettings.AUTO_UNLOAD_IMMEDIATELY -> 0L
                else -> {
                    val configuredMs = unloadMinutes.coerceAtLeast(1).toLong() * 60_000L
                    if (isScreenInteractive) configuredMs else min(configuredMs, SCREEN_OFF_DEEP_SLEEP_UNLOAD_MS)
                }
            }
        }

        internal fun shouldUseLiveStreamingLlmOverlap(settings: ModelSettings): Boolean =
            !(settings.isLocalLlmEnabled && settings.selectedLlmModel == LlmModelChoice.CLEANUP_TAGGER_V3_1)

        fun loadingLabelForSttEngine(activeSnap: ModelSettings): String {
            return when (val engine = activeSnap.activeSttEngine) {
                SttEngine.NEMOTRON_3_5_LIVE -> "Loading Nemotron"
                SttEngine.PARAKEET_ULTRA -> "Loading Parakeet"
                SttEngine.COHERE_TRANSCRIBE_2_NANO -> "Loading Transcribe 2"
                SttEngine.PARAKEET_REDUX -> "Loading Redux"
                SttEngine.PARAKEET_V3 -> "Loading Parakeet V3"
                SttEngine.FLUID_SPEECH_PRO -> "Loading Fluid Speech"
                SttEngine.CANARY_1B_V2 -> "Loading Canary 1B"
                SttEngine.WHISPER_LARGE_V3_TURBO,
                SttEngine.WHISPER_LARGE_V3,
                SttEngine.WHISPER_MEDIUM,
                SttEngine.WHISPER_SMALL -> "Loading ${engine.whisperFamily!!.shortLabel}"
                SttEngine.VOZ_EAR -> "Loading Voz"
            }
        }

        @Volatile
        private var sharedInstance: SmartPipeline? = null

        fun getInstance(context: Context): SmartPipeline {
            return sharedInstance ?: synchronized(this) {
                sharedInstance ?: SmartPipeline(context.applicationContext).also {
                    sharedInstance = it
                }
            }
        }
    }

    private val appContext: Context = context.applicationContext
    private val pipelineMutex = Mutex()
    private val idleScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private var idleEvictionJob: Job? = null
    private var llmIdleEvictionJob: Job? = null
    private var promptPrewarmJob: Job? = null
    private var recordingWarmupJob: Job? = null
    private var postProcOverlapJob: Job? = null

    @Volatile
    private var isRecordingActive: Boolean = false

    @Volatile
    private var recordingStartedAtMs: Long = 0L

    @Volatile
    private var isScreenInteractiveState: Boolean = true

    /**
     * Incremented *before* waiting on [pipelineMutex] in `transcribe()` and post-processing calls so
     * background recording-overlap loaders yield [pipelineMutex] in `0 ms` the moment real audio arrives.
     */
    private val pendingInferenceRequests = AtomicInteger(0)
    private val settingsReloadSeq = AtomicLong(0L)

    @Volatile
    var settings: ModelSettings = initialSettings
        private set

    private var appliedAccelerator: HardwareAccelerator? = null
    private var appliedLowMemoryMode: Boolean? = null
    private var appliedSettingsSnapshot: ModelSettings? = null
    private var lastForcedGcAtMs: Long = 0L
    @Volatile
    private var activeAcceleratorDescription: String = initialSettings.hardwareAccelerator.displayName

    @Volatile
    private var voz: Voz? = null
    @Volatile
    private var vozLiteRt: VozLiteRtRecognizer? = null
    @Volatile
    private var loadedVozVariant: VozVariant? = null
    @Volatile
    private var lastVozLoadError: String? = null
    @Volatile
    private var ear: Ear? = null
    @Volatile
    private var punctRestorer: PunctuationRestorer? = null
    @Volatile
    private var loadedPunctModel: PunctuationModelChoice? = null
    @Volatile
    private var gemmaProcessor: GemmaTextProcessor? = null
    @Volatile
    private var loadedLlmChoice: LlmModelChoice? = null
    @Volatile
    private var lastGemmaLoadError: String? = null
    @Volatile
    private var cleanupTaggerProcessor: CleanupTaggerV3Processor? = null
    @Volatile
    private var loadedCleanupTaggerAccelerator: HardwareAccelerator? = null
    @Volatile
    private var lastCleanupTaggerLoadError: String? = null
    @Volatile
    private var nemotronRecognizer: NemotronStreamingRecognizer? = null
    @Volatile
    private var loadedNemotronChunkSize: NemotronChunkSize? = null
    @Volatile
    private var loadedNemotronAccelerator: HardwareAccelerator? = null
    @Volatile
    private var isNemotronSessionActive: Boolean = false
    @Volatile
    private var parakeetUltraRecognizer: ParakeetUltraBackend? = null
    @Volatile
    private var loadedParakeetVariant: ParakeetUltraVariant? = null
    @Volatile
    private var loadedParakeetAccelerator: HardwareAccelerator? = null
    @Volatile
    private var lastParakeetLoadError: String? = null
    @Volatile
    private var cohereTranscribeRecognizer: CohereTranscribeRecognizer? = null
    @Volatile
    private var loadedCohereVariant: CohereTranscribeVariant? = null
    @Volatile
    private var loadedCohereAccelerator: HardwareAccelerator? = null
    @Volatile
    private var lastCohereLoadError: String? = null
    @Volatile
    private var parakeetReduxRecognizer: ParakeetReduxRecognizer? = null
    @Volatile
    private var loadedParakeetReduxAccelerator: HardwareAccelerator? = null
    @Volatile
    private var lastParakeetReduxLoadError: String? = null
    @Volatile
    private var parakeetV3LiteRtRecognizer: ParakeetV3LiteRtRecognizer? = null
    @Volatile
    private var parakeetV3OnnxRecognizer: ParakeetUltraOnnxRecognizer? = null
    @Volatile
    private var loadedParakeetV3Variant: ParakeetV3Variant? = null
    @Volatile
    private var loadedParakeetV3Accelerator: HardwareAccelerator? = null
    @Volatile
    private var lastParakeetV3LoadError: String? = null
    @Volatile
    private var fluidSpeechRecognizer: ParakeetUltraOnnxRecognizer? = null
    @Volatile
    private var loadedFluidSpeechVariant: FluidSpeechProVariant? = null
    @Volatile
    private var loadedFluidSpeechMode: FluidSpeechMode? = null
    @Volatile
    private var loadedFluidSpeechAccelerator: HardwareAccelerator? = null
    @Volatile
    private var lastFluidSpeechLoadError: String? = null
    @Volatile
    private var whisperOnnxRecognizer: WhisperOnnxRecognizer? = null
    @Volatile
    private var whisperLiteRtRecognizer: WhisperLiteRtRecognizer? = null
    @Volatile
    private var loadedWhisperFamily: WhisperModelFamily? = null
    @Volatile
    private var loadedWhisperVariant: WhisperVariant? = null
    @Volatile
    private var loadedWhisperAccelerator: HardwareAccelerator? = null
    @Volatile
    private var lastWhisperLoadError: String? = null
    @Volatile
    private var canary1bV2Recognizer: Canary1bV2Recognizer? = null
    @Volatile
    private var loadedCanaryAccelerator: HardwareAccelerator? = null
    @Volatile
    private var lastCanaryLoadError: String? = null

    private var vozWarmedUp: Boolean = false
    private var earWarmedUp: Boolean = false
    private var punctWarmedUp: Boolean = false
    private var gemmaWarmedUp: Boolean = false

    @Volatile
    private var isTranscribing: Boolean = false

    private fun isLocalVozLoadedLocked(): Boolean = voz != null || vozLiteRt != null

    /** `true` when `Voz` is ready via a configured remote endpoint or loaded natively in RAM (lock-free check). */
    val isVozReady: Boolean
        get() = settings.isRemoteVozActive || ((voz != null || vozLiteRt != null) && loadedVozVariant == settings.vozVariant)

    /** `true` when Nemotron 3.5 CPU streaming ONNX sessions are loaded in RAM for the active chunk size (lock-free check). */
    val isNemotronReady: Boolean
        get() = nemotronRecognizer != null && loadedNemotronChunkSize == settings.nemotronChunkSize

    /** `true` when Parakeet Ultra is loaded in RAM for the active runtime/quantization variant (lock-free check). */
    val isParakeetUltraReady: Boolean
        get() = parakeetUltraRecognizer != null && loadedParakeetVariant == settings.parakeetUltraVariant

    /** `true` when Cohere Transcribe 2 Nano is loaded in RAM for the active ONNX variant (lock-free check). */
    val isCohereTranscribeReady: Boolean
        get() = cohereTranscribeRecognizer != null && loadedCohereVariant == settings.cohereTranscribeVariant

    /** `true` when Parakeet Redux is loaded in RAM (lock-free check). */
    val isParakeetReduxReady: Boolean
        get() = parakeetReduxRecognizer != null

    /** `true` when Parakeet V3 is loaded in RAM for the active variant (lock-free check). */
    val isParakeetV3Ready: Boolean
        get() = (parakeetV3LiteRtRecognizer != null || parakeetV3OnnxRecognizer != null) &&
            loadedParakeetV3Variant == settings.parakeetV3Variant

    /** `true` when Fluid Speech Pro is loaded in RAM for the active variant and mode (lock-free check). */
    val isFluidSpeechReady: Boolean
        get() = fluidSpeechRecognizer != null &&
            loadedFluidSpeechVariant == settings.fluidSpeechProVariant &&
            loadedFluidSpeechMode == settings.fluidSpeechProMode

    /** `true` when the active Whisper family & variant are loaded in RAM (lock-free check). */
    val isWhisperReady: Boolean
        get() {
            val wf = settings.activeSttEngine.whisperFamily ?: return false
            return (whisperOnnxRecognizer != null || whisperLiteRtRecognizer != null) &&
                loadedWhisperFamily == wf &&
                loadedWhisperVariant == settings.activeWhisperVariant(wf)
        }

    /** `true` when Canary 1B v2 is loaded in RAM (lock-free check). */
    val isCanary1bV2Ready: Boolean
        get() = canary1bV2Recognizer != null

    /** `true` when the active batch STT engine is ready in RAM (lock-free check). */
    val isActiveBatchSttReady: Boolean
        get() {
            val snap = settings
            return when (snap.activeSttEngine) {
                SttEngine.NEMOTRON_3_5_LIVE -> false
                SttEngine.PARAKEET_ULTRA -> isParakeetUltraReady
                SttEngine.COHERE_TRANSCRIBE_2_NANO -> isCohereTranscribeReady
                SttEngine.PARAKEET_REDUX -> isParakeetReduxReady
                SttEngine.PARAKEET_V3 -> isParakeetV3Ready
                SttEngine.FLUID_SPEECH_PRO -> isFluidSpeechReady
                SttEngine.CANARY_1B_V2 -> isCanary1bV2Ready
                SttEngine.WHISPER_LARGE_V3_TURBO,
                SttEngine.WHISPER_LARGE_V3,
                SttEngine.WHISPER_MEDIUM,
                SttEngine.WHISPER_SMALL -> isWhisperReady
                SttEngine.VOZ_EAR -> snap.isRemoteVozActive || isVozReady
            }
        }

    /** User-facing loading label for whichever batch STT engine is currently selected. */
    fun activeBatchSttLoadingLabel(): String = loadingLabelForSttEngine(settings)

    /** `true` when whichever STT engine is active (batch or Nemotron Live) is ready in RAM. */
    val isActiveSttReady: Boolean
        get() = when (settings.activeSttEngine) {
            SttEngine.NEMOTRON_3_5_LIVE -> isNemotronReady
            else -> isActiveBatchSttReady
        }

    /** `true` if inference is running OR a real audio chunk / stop-tap is queued at [pipelineMutex]. */
    val hasPendingOrActiveInference: Boolean
        get() = isTranscribing || isNemotronSessionActive || pendingInferenceRequests.get() > 0

    /**
     * `true` whenever audio transcription (`Ear` / `Voz` / `Nemotron`) or post-processing (`Punct` / on-device LLM)
     * is actively executing or queued to execute immediately.
     */
    val isActivelyProcessing: Boolean
        get() = isTranscribing || isNemotronSessionActive || pendingInferenceRequests.get() > 0

    private val _pipelineStatus = MutableStateFlow(
        PipelineStatus(
            configuredAccelerator = initialSettings.hardwareAccelerator,
            activeAcceleratorLabel = activeAcceleratorDescription,
            detectedNpuSummary = NpuHardwareManager.cachedHardwareSummaryOrQuick(),
            enabledCount = initialSettings.enabledModels().size
        )
    )
    val pipelineStatus: StateFlow<PipelineStatus> = _pipelineStatus.asStateFlow()

    /**
     * Performs native runtime env configuration, NPU vendor library discovery, and legacy model cleanup
     * asynchronously off the Main thread so `SmartPipeline.getInstance()` returns in `<1 ms`.
     */
    private val startupPrepJob: Job = idleScope.launch(Dispatchers.IO) {
        try {
            val snap = settings
            val configuredLabel = NpuHardwareManager.configureNativeRuntime(
                context = appContext,
                requested = snap.hardwareAccelerator,
                lowMemoryPressure = false
            )
            val npuSummary = NpuHardwareManager.detectHardwareProfile().summaryLabel
            DesertAntModelStorage.ensureLegacyCacheModelsMigrated(appContext)
            DesertAntModelStorage.cleanupLegacyRemovedModels(appContext)
            activeAcceleratorDescription = configuredLabel
            _pipelineStatus.value = _pipelineStatus.value.copy(
                activeAcceleratorLabel = configuredLabel,
                detectedNpuSummary = npuSummary
            )
            refreshStatusSnapshot()
        } catch (_: Throwable) {
        }
    }

    /**
     * Refreshes on-disk vs loaded model states without blocking the caller's thread if desired.
     */
    fun refreshStatusSnapshot() {
        val snap = settings
        updateStatusSnapshot(
            activeSettings = snap,
            phaseOverride = null,
            messageOverride = null
        )
    }

    /**
     * Dispatches [refreshStatusSnapshot] onto `Dispatchers.IO` so Main-thread UI & service creation stay instant.
     */
    fun refreshStatusSnapshotAsync() {
        idleScope.launch(Dispatchers.IO) {
            refreshStatusSnapshot()
        }
    }

    /**
     * Initializes `Voz` and currently enabled auxiliary models inside [pipelineMutex].
     * Deduplicates redundant calls if all enabled models are already loaded and warmed up.
     */
    suspend fun initialize(warmUp: Boolean = true, forceReload: Boolean = false): Boolean = withContext(Dispatchers.Default) {
        pipelineMutex.withLock {
            val currentSettings = settings
            if (currentSettings.nemotronLiveModeEnabled) {
                val activeChunkSize = currentSettings.nemotronChunkSize
                val nemotronAlreadyReady = !forceReload &&
                    nemotronRecognizer != null &&
                    loadedNemotronChunkSize == activeChunkSize &&
                    ear == null &&
                    punctRestorer == null &&
                    !isLocalVozLoadedLocked() &&
                    parakeetUltraRecognizer == null &&
                    cohereTranscribeRecognizer == null &&
                    parakeetReduxRecognizer == null &&
                    !isParakeetV3LoadedLocked() &&
                    fluidSpeechRecognizer == null &&
                    !isWhisperLoadedLocked() &&
                    canary1bV2Recognizer == null &&
                    (loadedNemotronAccelerator == null || loadedNemotronAccelerator == currentSettings.hardwareAccelerator) &&
                    (!currentSettings.isLocalLlmEnabled || isActiveLlmLoadedLocked(currentSettings))
                if (nemotronAlreadyReady) {
                    val msg = readyStatusMessageLocked(currentSettings)
                    updateStatusSnapshot(
                        activeSettings = currentSettings,
                        phaseOverride = PipelinePhase.READY,
                        messageOverride = msg
                    )
                    resetIdleEvictionTimerLocked()
                    return@withLock true
                }

                val startMs = SystemClock.elapsedRealtime()
                if (startupPrepJob.isActive) {
                    startupPrepJob.join()
                }
                val memReport = evaluateMemoryPressure()
                applyHardwareAcceleratorSettingsLocked(currentSettings.hardwareAccelerator, memReport.isAnyMemoryTight)
                closeEarLocked()
                closePunctLocked()
                closeAllSttExceptLocked(SttEngine.NEMOTRON_3_5_LIVE)
                if (!currentSettings.isLocalLlmEnabled ||
                    !isActiveLlmLoadedLocked(currentSettings)
                ) {
                    closeAllLlmLocked()
                }
                if ((loadedNemotronChunkSize != null && loadedNemotronChunkSize != activeChunkSize) ||
                    (loadedNemotronAccelerator != null && loadedNemotronAccelerator != currentSettings.hardwareAccelerator)
                ) {
                    closeNemotronLocked()
                }

                updateStatusSnapshot(
                    activeSettings = currentSettings,
                    phaseOverride = PipelinePhase.LOADING,
                    messageOverride = "Loading Nemotron 3.5 (${activeChunkSize.shortLabel})..."
                )

                val nemotronDownloaded = DesertAntModelStorage.isNemotronChunkDownloaded(
                    appContext,
                    activeChunkSize
                )
                val ready = if (nemotronDownloaded) {
                    try {
                        if (forceReload && nemotronRecognizer != null) {
                            closeNemotronLocked()
                        }
                        if ((gemmaProcessor != null || cleanupTaggerProcessor != null) &&
                            (memReport.isAnyMemoryTight || memReport.systemAvailMb < 1_600L)
                        ) {
                            closeAllLlmLocked()
                            System.gc()
                        }
                        ensureNemotronLocked(currentSettings)
                        true
                    } catch (t: Throwable) {
                        DebugLogManager.logError(TAG, "Failed to load Nemotron 3.5 (${activeChunkSize.shortLabel})", t)
                        closeNemotronLocked()
                        false
                    }
                } else {
                    false
                }

                appliedSettingsSnapshot = currentSettings
                resetIdleEvictionTimerLocked()
                val elapsedMs = SystemClock.elapsedRealtime() - startMs
                val finalPhase = when {
                    ready -> PipelinePhase.READY
                    !nemotronDownloaded -> PipelinePhase.UNINITIALIZED
                    else -> PipelinePhase.ERROR
                }
                val finalMsg = when (finalPhase) {
                    PipelinePhase.READY -> readyStatusMessageLocked(currentSettings)
                    PipelinePhase.UNINITIALIZED -> "Nemotron 3.5 (${activeChunkSize.shortLabel}) not downloaded yet"
                    else -> "Failed to load Nemotron 3.5 speech model"
                }
                _pipelineStatus.value = _pipelineStatus.value.copy(
                    lastWarmupMs = if (ready) elapsedMs else _pipelineStatus.value.lastWarmupMs
                )
                updateStatusSnapshot(
                    activeSettings = currentSettings,
                    phaseOverride = finalPhase,
                    messageOverride = finalMsg
                )
                return@withLock ready
            }

            if (nemotronRecognizer != null) {
                closeNemotronLocked()
            }
            if (currentSettings.parakeetUltraModeEnabled) {
                val activeVariant = currentSettings.parakeetUltraVariant
                val accelChangedForParakeet = loadedParakeetAccelerator != null &&
                    loadedParakeetAccelerator != currentSettings.hardwareAccelerator
                val parakeetAlreadyReady = !forceReload &&
                    !accelChangedForParakeet &&
                    parakeetUltraRecognizer != null &&
                    loadedParakeetVariant == activeVariant &&
                    areEnabledModelsReadyOrStandbyLocked(currentSettings)
                if (parakeetAlreadyReady) {
                    val msg = readyStatusMessageLocked(currentSettings)
                    updateStatusSnapshot(
                        activeSettings = currentSettings,
                        phaseOverride = PipelinePhase.READY,
                        messageOverride = msg
                    )
                    resetIdleEvictionTimerLocked()
                    return@withLock true
                }

                val startMs = SystemClock.elapsedRealtime()
                if (startupPrepJob.isActive) {
                    startupPrepJob.join()
                }
                val memReport = evaluateMemoryPressure()
                applyHardwareAcceleratorSettingsLocked(currentSettings.hardwareAccelerator, memReport.isAnyMemoryTight)
                closeEarLocked()
                closeAllSttExceptLocked(SttEngine.PARAKEET_ULTRA)
                if (accelChangedForParakeet ||
                    (loadedParakeetVariant != null && loadedParakeetVariant != activeVariant)
                ) {
                    closeParakeetUltraLocked()
                }

                updateStatusSnapshot(
                    activeSettings = currentSettings,
                    phaseOverride = PipelinePhase.LOADING,
                    messageOverride = "Loading Parakeet Ultra (${activeVariant.shortLabel})..."
                )

                val parakeetDownloaded = DesertAntModelStorage.isParakeetVariantDownloaded(
                    appContext,
                    activeVariant
                )
                val ready = if (parakeetDownloaded) {
                    if (forceReload && parakeetUltraRecognizer != null) {
                        closeParakeetUltraLocked()
                    }
                    ensureParakeetUltraLocked(currentSettings)
                } else {
                    lastParakeetLoadError = null
                    false
                }
                ensureAuxiliaryModelsLocked(
                    activeSettings = currentSettings,
                    warmUp = warmUp && !memReport.isAnyMemoryTight,
                    preloadLlmIfCoResident = warmUp && !memReport.isAnyMemoryTight
                )
                appliedSettingsSnapshot = currentSettings
                resetIdleEvictionTimerLocked()
                val elapsedMs = SystemClock.elapsedRealtime() - startMs
                val finalPhase = when {
                    ready -> PipelinePhase.READY
                    !parakeetDownloaded -> PipelinePhase.UNINITIALIZED
                    else -> PipelinePhase.ERROR
                }
                val finalMsg = when (finalPhase) {
                    PipelinePhase.READY -> readyStatusMessageLocked(currentSettings)
                    PipelinePhase.UNINITIALIZED -> "Parakeet Ultra (${activeVariant.shortLabel}) not downloaded yet"
                    else -> "Parakeet Ultra (${activeVariant.shortLabel}) failed: ${lastParakeetLoadError ?: "Unable to initialize"}"
                }
                _pipelineStatus.value = _pipelineStatus.value.copy(
                    lastWarmupMs = if (ready) elapsedMs else _pipelineStatus.value.lastWarmupMs
                )
                updateStatusSnapshot(
                    activeSettings = currentSettings,
                    phaseOverride = finalPhase,
                    messageOverride = finalMsg
                )
                return@withLock ready
            }
            if (parakeetUltraRecognizer != null) {
                closeParakeetUltraLocked()
            }
            if (currentSettings.cohereTranscribeModeEnabled) {
                val activeVariant = currentSettings.cohereTranscribeVariant
                val accelChangedForCohere = loadedCohereAccelerator != null &&
                    loadedCohereAccelerator != currentSettings.hardwareAccelerator
                val cohereAlreadyReady = !forceReload &&
                    !accelChangedForCohere &&
                    cohereTranscribeRecognizer != null &&
                    loadedCohereVariant == activeVariant &&
                    areEnabledModelsReadyOrStandbyLocked(currentSettings)
                if (cohereAlreadyReady) {
                    val msg = readyStatusMessageLocked(currentSettings)
                    updateStatusSnapshot(
                        activeSettings = currentSettings,
                        phaseOverride = PipelinePhase.READY,
                        messageOverride = msg
                    )
                    resetIdleEvictionTimerLocked()
                    return@withLock true
                }

                val startMs = SystemClock.elapsedRealtime()
                if (startupPrepJob.isActive) {
                    startupPrepJob.join()
                }
                val memReport = evaluateMemoryPressure()
                applyHardwareAcceleratorSettingsLocked(currentSettings.hardwareAccelerator, memReport.isAnyMemoryTight)
                closeEarLocked()
                closePunctLocked()
                closeAllSttExceptLocked(SttEngine.COHERE_TRANSCRIBE_2_NANO)
                if (accelChangedForCohere ||
                    (loadedCohereVariant != null && loadedCohereVariant != activeVariant)
                ) {
                    closeCohereTranscribeLocked()
                }

                updateStatusSnapshot(
                    activeSettings = currentSettings,
                    phaseOverride = PipelinePhase.LOADING,
                    messageOverride = "Loading Cohere Transcribe 2 Nano (${activeVariant.shortLabel})..."
                )

                val cohereDownloaded = DesertAntModelStorage.isCohereVariantDownloaded(
                    appContext,
                    activeVariant
                )
                val ready = if (cohereDownloaded) {
                    if (forceReload && cohereTranscribeRecognizer != null) {
                        closeCohereTranscribeLocked()
                    }
                    ensureCohereTranscribeLocked(currentSettings)
                } else {
                    lastCohereLoadError = null
                    false
                }
                ensureAuxiliaryModelsLocked(
                    activeSettings = currentSettings,
                    warmUp = warmUp && !memReport.isAnyMemoryTight,
                    preloadLlmIfCoResident = warmUp && !memReport.isAnyMemoryTight
                )
                appliedSettingsSnapshot = currentSettings
                resetIdleEvictionTimerLocked()
                val elapsedMs = SystemClock.elapsedRealtime() - startMs
                val finalPhase = when {
                    ready -> PipelinePhase.READY
                    !cohereDownloaded -> PipelinePhase.UNINITIALIZED
                    else -> PipelinePhase.ERROR
                }
                val finalMsg = when (finalPhase) {
                    PipelinePhase.READY -> readyStatusMessageLocked(currentSettings)
                    PipelinePhase.UNINITIALIZED -> "Cohere Transcribe 2 Nano (${activeVariant.shortLabel}) not downloaded yet"
                    else -> "Cohere Transcribe 2 Nano (${activeVariant.shortLabel}) failed: ${lastCohereLoadError ?: "Unable to initialize"}"
                }
                _pipelineStatus.value = _pipelineStatus.value.copy(
                    lastWarmupMs = if (ready) elapsedMs else _pipelineStatus.value.lastWarmupMs
                )
                updateStatusSnapshot(
                    activeSettings = currentSettings,
                    phaseOverride = finalPhase,
                    messageOverride = finalMsg
                )
                return@withLock ready
            }
            if (cohereTranscribeRecognizer != null) {
                closeCohereTranscribeLocked()
            }
            if (currentSettings.parakeetReduxModeEnabled) {
                val accelChangedForRedux = loadedParakeetReduxAccelerator != null &&
                    loadedParakeetReduxAccelerator != currentSettings.hardwareAccelerator
                val reduxAlreadyReady = !forceReload &&
                    !accelChangedForRedux &&
                    parakeetReduxRecognizer != null &&
                    areEnabledModelsReadyOrStandbyLocked(currentSettings)
                if (reduxAlreadyReady) {
                    val msg = readyStatusMessageLocked(currentSettings)
                    updateStatusSnapshot(
                        activeSettings = currentSettings,
                        phaseOverride = PipelinePhase.READY,
                        messageOverride = msg
                    )
                    resetIdleEvictionTimerLocked()
                    return@withLock true
                }

                val startMs = SystemClock.elapsedRealtime()
                if (startupPrepJob.isActive) {
                    startupPrepJob.join()
                }
                val memReport = evaluateMemoryPressure()
                applyHardwareAcceleratorSettingsLocked(currentSettings.hardwareAccelerator, memReport.isAnyMemoryTight)
                closeEarLocked()
                closeAllSttExceptLocked(SttEngine.PARAKEET_REDUX)
                if (accelChangedForRedux && parakeetReduxRecognizer != null) {
                    closeParakeetReduxLocked()
                }

                updateStatusSnapshot(
                    activeSettings = currentSettings,
                    phaseOverride = PipelinePhase.LOADING,
                    messageOverride = "Loading Parakeet Redux (Low RAM)..."
                )

                val reduxDownloaded = DesertAntModelStorage.isModelDownloaded(
                    appContext,
                    DesertAntModel.PARAKEET_REDUX
                )
                val ready = if (reduxDownloaded) {
                    if (forceReload && parakeetReduxRecognizer != null) {
                        closeParakeetReduxLocked()
                    }
                    ensureParakeetReduxLocked(currentSettings)
                } else {
                    lastParakeetReduxLoadError = null
                    false
                }
                ensureAuxiliaryModelsLocked(
                    activeSettings = currentSettings,
                    warmUp = warmUp && !memReport.isAnyMemoryTight,
                    preloadLlmIfCoResident = warmUp && !memReport.isAnyMemoryTight
                )
                appliedSettingsSnapshot = currentSettings
                resetIdleEvictionTimerLocked()
                val elapsedMs = SystemClock.elapsedRealtime() - startMs
                val finalPhase = when {
                    ready -> PipelinePhase.READY
                    !reduxDownloaded -> PipelinePhase.UNINITIALIZED
                    else -> PipelinePhase.ERROR
                }
                val finalMsg = when (finalPhase) {
                    PipelinePhase.READY -> readyStatusMessageLocked(currentSettings)
                    PipelinePhase.UNINITIALIZED -> "Parakeet Redux not downloaded yet"
                    else -> "Parakeet Redux failed: ${lastParakeetReduxLoadError ?: "Unable to initialize"}"
                }
                _pipelineStatus.value = _pipelineStatus.value.copy(
                    lastWarmupMs = if (ready) elapsedMs else _pipelineStatus.value.lastWarmupMs
                )
                updateStatusSnapshot(
                    activeSettings = currentSettings,
                    phaseOverride = finalPhase,
                    messageOverride = finalMsg
                )
                return@withLock ready
            }
            if (parakeetReduxRecognizer != null) {
                closeParakeetReduxLocked()
            }
            val activeEngine = currentSettings.activeSttEngine
            if (activeEngine != SttEngine.VOZ_EAR) {
                closeAllSttExceptLocked(activeEngine)
                if (!currentSettings.usesEarLanguageId || currentSettings.isEffectiveRemoteEarActive) {
                    closeEarLocked()
                }
                closePunctLocked()
                val alreadyReady = !forceReload &&
                    appliedAccelerator == currentSettings.hardwareAccelerator &&
                    isSttReadyForEngineLocked(currentSettings) &&
                    areEnabledModelsReadyOrStandbyLocked(currentSettings)
                if (alreadyReady) {
                    val msg = readyStatusMessageLocked(currentSettings)
                    updateStatusSnapshot(
                        activeSettings = currentSettings,
                        phaseOverride = PipelinePhase.READY,
                        messageOverride = msg
                    )
                    resetIdleEvictionTimerLocked()
                    return@withLock true
                }
                val startMs = SystemClock.elapsedRealtime()
                if (startupPrepJob.isActive) {
                    startupPrepJob.join()
                }
                val memReport = evaluateMemoryPressure()
                applyHardwareAcceleratorSettingsLocked(currentSettings.hardwareAccelerator, memReport.isAnyMemoryTight)
                if (forceReload) {
                    closeAllSttExceptLocked(null)
                }
                val activeLabel = activeEngineDisplayLabel(currentSettings)
                updateStatusSnapshot(
                    activeSettings = currentSettings,
                    phaseOverride = PipelinePhase.LOADING,
                    messageOverride = "Loading $activeLabel..."
                )
                val downloaded = isActiveSttDownloadedLocked(currentSettings)
                val ready = if (downloaded) ensureActiveSttLocked(currentSettings, warmUp = warmUp) else false
                ensureAuxiliaryModelsLocked(
                    activeSettings = currentSettings,
                    warmUp = warmUp && !memReport.isAnyMemoryTight,
                    preloadLlmIfCoResident = warmUp && !memReport.isAnyMemoryTight
                )
                appliedSettingsSnapshot = currentSettings
                resetIdleEvictionTimerLocked()
                val elapsedMs = SystemClock.elapsedRealtime() - startMs
                val finalPhase = when {
                    ready -> PipelinePhase.READY
                    !downloaded -> PipelinePhase.UNINITIALIZED
                    else -> PipelinePhase.ERROR
                }
                val finalMsg = when (finalPhase) {
                    PipelinePhase.READY -> readyStatusMessageLocked(currentSettings)
                    PipelinePhase.UNINITIALIZED -> "$activeLabel not downloaded yet"
                    else -> "$activeLabel failed: ${activeSttLoadErrorLocked(currentSettings) ?: "Unable to initialize"}"
                }
                _pipelineStatus.value = _pipelineStatus.value.copy(
                    lastWarmupMs = if (ready) elapsedMs else _pipelineStatus.value.lastWarmupMs
                )
                updateStatusSnapshot(
                    activeSettings = currentSettings,
                    phaseOverride = finalPhase,
                    messageOverride = finalMsg
                )
                return@withLock ready
            }
            closeAllSttExceptLocked(SttEngine.VOZ_EAR)
            val accelUnchanged = appliedAccelerator == currentSettings.hardwareAccelerator
            val effectiveVozVariant = currentSettings.vozVariant
            val alreadyReady = !forceReload &&
                accelUnchanged &&
                (currentSettings.isRemoteVozActive || (isLocalVozLoadedLocked() && loadedVozVariant == effectiveVozVariant && (!warmUp || vozWarmedUp))) &&
                areEnabledModelsReadyOrStandbyLocked(currentSettings)

            if (alreadyReady) {
                val msg = readyStatusMessageLocked(currentSettings)
                updateStatusSnapshot(
                    activeSettings = currentSettings,
                    phaseOverride = PipelinePhase.READY,
                    messageOverride = msg
                )
                resetIdleEvictionTimerLocked()
                return@withLock true
            }

            val startMs = SystemClock.elapsedRealtime()
            if (startupPrepJob.isActive) {
                startupPrepJob.join()
            }
            val memReport = evaluateMemoryPressure()
            applyHardwareAcceleratorSettingsLocked(currentSettings.hardwareAccelerator, memReport.isAnyMemoryTight)

            DebugLogManager.logInfo(
                TAG,
                "initialize(warmUp=$warmUp) start • enabled=${currentSettings.enabledModels().map { it.id }} • " +
                    "remoteVoz=${currentSettings.isRemoteVozActive} • remoteEar=${currentSettings.isRemoteEarActive} • " +
                    "accel=$activeAcceleratorDescription • npu=${NpuHardwareManager.detectHardwareProfile().summaryLabel}",
                includeMemory = true
            )

            updateStatusSnapshot(
                activeSettings = currentSettings,
                phaseOverride = PipelinePhase.LOADING,
                messageOverride = "Preparing enabled models..."
            )

            val vozReady = if (currentSettings.isRemoteVozActive) {
                if (isLocalVozLoadedLocked()) closeVozLocked()
                true
            } else {
                ensureVozLocked(currentSettings, warmUp = warmUp)
            }
            ensureAuxiliaryModelsLocked(
                activeSettings = currentSettings,
                warmUp = warmUp && !memReport.isAnyMemoryTight,
                preloadLlmIfCoResident = forceReload
            )
            appliedSettingsSnapshot = currentSettings
            resetIdleEvictionTimerLocked()

            val elapsedMs = SystemClock.elapsedRealtime() - startMs
            val finalPhase = if (vozReady) {
                PipelinePhase.READY
            } else if (currentSettings.remoteVozEnabled ||
                !DesertAntModelStorage.isVozVariantDownloaded(appContext, currentSettings.vozVariant)
            ) {
                PipelinePhase.UNINITIALIZED
            } else {
                PipelinePhase.ERROR
            }
            val finalMsg = when {
                finalPhase == PipelinePhase.READY -> readyStatusMessageLocked(currentSettings)
                finalPhase == PipelinePhase.UNINITIALIZED && currentSettings.remoteVozEnabled && !currentSettings.isRemoteVozConfigured ->
                    "Remote Voz setup needed"
                finalPhase == PipelinePhase.UNINITIALIZED -> "Models not downloaded yet"
                else -> "Failed to load Voz speech model"
            }

            _pipelineStatus.value = _pipelineStatus.value.copy(
                lastWarmupMs = if (vozReady) elapsedMs else _pipelineStatus.value.lastWarmupMs
            )
            updateStatusSnapshot(
                activeSettings = currentSettings,
                phaseOverride = finalPhase,
                messageOverride = finalMsg
            )
            DebugLogManager.logInfo(
                TAG,
                "initialize(warmUp=$warmUp) finished in ${elapsedMs}ms • vozReady=$vozReady • status=$finalMsg",
                includeMemory = true
            )
            vozReady
        }
    }

    /**
     * Launches [initialize] on the singleton's background scope so model loading and LiteRT
     * warm-up complete even if the calling Activity or Composable leaves the screen.
     */
    fun initializeAsync(warmUp: Boolean = true, forceReload: Boolean = false) {
        idleScope.launch {
            initialize(warmUp = warmUp, forceReload = forceReload)
        }
    }

    /**
     * Returns the current [ModelSettings] snapshot without locking.
     */
    fun currentSettings(): ModelSettings = settings

    /**
     * Lightweight lock-free check used by live streaming chunkers to apply backpressure under memory distress.
     */
    fun isMemoryCriticallyTight(): Boolean = evaluateMemoryPressure().isCriticalPressure

    /**
     * Triggered asynchronously when the user taps the microphone bubble to start recording.
     *
     * Battery & RAM Saver Architecture:
     * - Idle RAM stays at `0 MB` when all models have been auto-unloaded.
     * - Tapping the bubble overlaps loading `Voz`, `Ear`/`Punct`, and (if co-resident RAM allows)
     *   the active `LiteRT-LM` model + system-prompt KV cache while the user speaks.
     * - If the user finishes a very short utterance while loading is still underway (`!isRecordingActive`),
     *   this job yields [pipelineMutex] immediately after `Voz` is loaded so transcription starts with zero
     *   synthetic warmup delay.
     */
    fun onRecordingStartedAsync() {
        val nowMs = SystemClock.elapsedRealtime()
        isRecordingActive = true
        recordingStartedAtMs = nowMs
        idleEvictionJob?.cancel()
        idleEvictionJob = null
        llmIdleEvictionJob?.cancel()
        llmIdleEvictionJob = null
        promptPrewarmJob?.cancel()
        promptPrewarmJob = null
        postProcOverlapJob?.cancel()
        postProcOverlapJob = null
        recordingWarmupJob?.cancel()
        recordingWarmupJob = idleScope.launch {
            var shouldPreparePostProcessor = false
            var targetPostProcOverlapMs = DEFERRED_POST_PROC_OVERLAP_MS
            if (startupPrepJob.isActive) {
                startupPrepJob.join()
            }
            // Phase 1: Load speech recognition models (`Ear` + `Voz`) immediately at t = 0 ms while the user speaks,
            // then release pipelineMutex right away so live streaming chunks or a quick Stop-tap never wait.
            pipelineMutex.withLock {
                if (!isRecordingActive || hasPendingOrActiveInference) return@withLock
                val activeSnap = settings
                if (activeSnap.nemotronLiveModeEnabled) {
                    val activeChunkSize = activeSnap.nemotronChunkSize
                    closeEarLocked()
                    closePunctLocked()
                    closeAllSttExceptLocked(SttEngine.NEMOTRON_3_5_LIVE)
                    if (!activeSnap.isLocalLlmEnabled ||
                        !isActiveLlmLoadedLocked(activeSnap)
                    ) {
                        closeAllLlmLocked()
                    }
                    if (!DesertAntModelStorage.isNemotronChunkDownloaded(appContext, activeChunkSize)) {
                        updateStatusSnapshot(
                            activeSettings = activeSnap,
                            phaseOverride = PipelinePhase.UNINITIALIZED,
                            messageOverride = "Nemotron 3.5 (${activeChunkSize.shortLabel}) not downloaded yet"
                        )
                        return@withLock
                    }
                    val mem = evaluateMemoryPressure()
                    applyHardwareAcceleratorSettingsLocked(activeSnap.hardwareAccelerator, mem.isAnyMemoryTight)
                    if ((loadedNemotronChunkSize != null && loadedNemotronChunkSize != activeChunkSize) ||
                        (loadedNemotronAccelerator != null && loadedNemotronAccelerator != activeSnap.hardwareAccelerator)
                    ) {
                        closeNemotronLocked()
                    }
                    if (nemotronRecognizer == null) {
                        if ((gemmaProcessor != null || cleanupTaggerProcessor != null) &&
                            (mem.isAnyMemoryTight || mem.systemAvailMb < 1_600L)
                        ) {
                            closeAllLlmLocked()
                            System.gc()
                        }
                        updateStatusSnapshot(
                            activeSettings = activeSnap,
                            phaseOverride = PipelinePhase.LOADING,
                            messageOverride = "Loading Nemotron 3.5 (${activeChunkSize.shortLabel}, CPU)..."
                        )
                        try {
                            ensureNemotronLocked(activeSnap)
                        } catch (t: Throwable) {
                            DebugLogManager.logError(TAG, "Failed to load Nemotron 3.5 on tap", t)
                            closeNemotronLocked()
                            updateStatusSnapshot(
                                activeSettings = activeSnap,
                                phaseOverride = PipelinePhase.ERROR,
                                messageOverride = "Failed to load Nemotron 3.5 speech model"
                            )
                            return@withLock
                        }
                    }
                    appliedSettingsSnapshot = activeSnap
                    updateStatusSnapshot(
                        activeSettings = activeSnap,
                        phaseOverride = PipelinePhase.READY,
                        messageOverride = readyStatusMessageLocked(activeSnap)
                    )
                    if (activeSnap.isLocalLlmEnabled && isActiveLlmReadyOnDisk(activeSnap)) {
                        val selectedLlm = activeSnap.selectedLlmModel
                        val postProcAlreadyLoaded = isActiveLlmLoadedLocked(activeSnap)
                        targetPostProcOverlapMs = when {
                            postProcAlreadyLoaded -> 0L
                            selectedLlm == LlmModelChoice.CLEANUP_TAGGER_V3_1 -> FAST_POST_PROC_OVERLAP_MS
                            else -> DEFERRED_POST_PROC_OVERLAP_MS
                        }
                        shouldPreparePostProcessor = isRecordingActive && !hasPendingOrActiveInference
                    }
                    return@withLock
                }

                if (nemotronRecognizer != null) {
                    closeNemotronLocked()
                }
                if (activeSnap.parakeetUltraModeEnabled) {
                    closeEarLocked()
                    closeAllSttExceptLocked(SttEngine.PARAKEET_ULTRA)
                    val activeVariant = activeSnap.parakeetUltraVariant
                    if (!DesertAntModelStorage.isParakeetVariantDownloaded(appContext, activeVariant)) {
                        updateStatusSnapshot(
                            activeSettings = activeSnap,
                            phaseOverride = PipelinePhase.UNINITIALIZED,
                            messageOverride = "Parakeet Ultra (${activeVariant.shortLabel}) not downloaded yet"
                        )
                        return@withLock
                    }
                    val mem = evaluateMemoryPressure()
                    applyHardwareAcceleratorSettingsLocked(activeSnap.hardwareAccelerator, mem.isAnyMemoryTight)
                    if ((loadedParakeetVariant != null && loadedParakeetVariant != activeVariant) ||
                        (loadedParakeetAccelerator != null && loadedParakeetAccelerator != activeSnap.hardwareAccelerator)
                    ) {
                        closeParakeetUltraLocked()
                    }
                    if (parakeetUltraRecognizer == null) {
                        updateStatusSnapshot(
                            activeSettings = activeSnap,
                            phaseOverride = PipelinePhase.LOADING,
                            messageOverride = "Loading Parakeet Ultra (${activeVariant.shortLabel})..."
                        )
                        val loaded = ensureParakeetUltraLocked(activeSnap)
                        if (!loaded) {
                            updateStatusSnapshot(
                                activeSettings = activeSnap,
                                phaseOverride = PipelinePhase.ERROR,
                                messageOverride = "Parakeet Ultra (${activeVariant.shortLabel}) failed: ${lastParakeetLoadError ?: "Unable to initialize"}"
                            )
                            return@withLock
                        }
                    }
                    if (!isRecordingActive || hasPendingOrActiveInference) {
                        updateStatusSnapshot(
                            activeSettings = activeSnap,
                            phaseOverride = PipelinePhase.READY,
                            messageOverride = readyStatusMessageLocked(activeSnap)
                        )
                        return@withLock
                    }
                    appliedSettingsSnapshot = activeSnap
                    updateStatusSnapshot(
                        activeSettings = activeSnap,
                        phaseOverride = PipelinePhase.READY,
                        messageOverride = readyStatusMessageLocked(activeSnap)
                    )
                    val needsLlm = activeSnap.isLocalLlmEnabled && isActiveLlmReadyOnDisk(activeSnap)
                    val needsPunct = !needsLlm &&
                        isActivePunctDownloaded(activeSnap)
                    val postProcAlreadyLoaded = (needsLlm && isActiveLlmLoadedLocked(activeSnap)) ||
                        (needsPunct && isActivePunctLoadedLocked(activeSnap))
                    targetPostProcOverlapMs = when {
                        postProcAlreadyLoaded -> 0L
                        needsPunct || (needsLlm && activeSnap.selectedLlmModel == LlmModelChoice.CLEANUP_TAGGER_V3_1) -> FAST_POST_PROC_OVERLAP_MS
                        else -> DEFERRED_POST_PROC_OVERLAP_MS
                    }
                    shouldPreparePostProcessor = isRecordingActive &&
                        !hasPendingOrActiveInference &&
                        (needsLlm || needsPunct)
                    return@withLock
                }
                if (parakeetUltraRecognizer != null) {
                    closeParakeetUltraLocked()
                }
                if (activeSnap.cohereTranscribeModeEnabled) {
                    closeEarLocked()
                    closePunctLocked()
                    closeAllSttExceptLocked(SttEngine.COHERE_TRANSCRIBE_2_NANO)
                    val activeVariant = activeSnap.cohereTranscribeVariant
                    if (!DesertAntModelStorage.isCohereVariantDownloaded(appContext, activeVariant)) {
                        updateStatusSnapshot(
                            activeSettings = activeSnap,
                            phaseOverride = PipelinePhase.UNINITIALIZED,
                            messageOverride = "Cohere Transcribe 2 Nano (${activeVariant.shortLabel}) not downloaded yet"
                        )
                        return@withLock
                    }
                    val mem = evaluateMemoryPressure()
                    applyHardwareAcceleratorSettingsLocked(activeSnap.hardwareAccelerator, mem.isAnyMemoryTight)
                    if ((loadedCohereVariant != null && loadedCohereVariant != activeVariant) ||
                        (loadedCohereAccelerator != null && loadedCohereAccelerator != activeSnap.hardwareAccelerator)
                    ) {
                        closeCohereTranscribeLocked()
                    }
                    if (cohereTranscribeRecognizer == null) {
                        updateStatusSnapshot(
                            activeSettings = activeSnap,
                            phaseOverride = PipelinePhase.LOADING,
                            messageOverride = "Loading Cohere Transcribe 2 Nano (${activeVariant.shortLabel})..."
                        )
                        val loaded = ensureCohereTranscribeLocked(activeSnap)
                        if (!loaded) {
                            updateStatusSnapshot(
                                activeSettings = activeSnap,
                                phaseOverride = PipelinePhase.ERROR,
                                messageOverride = "Cohere Transcribe 2 Nano (${activeVariant.shortLabel}) failed: ${lastCohereLoadError ?: "Unable to initialize"}"
                            )
                            return@withLock
                        }
                    }
                    if (!isRecordingActive || hasPendingOrActiveInference) {
                        updateStatusSnapshot(
                            activeSettings = activeSnap,
                            phaseOverride = PipelinePhase.READY,
                            messageOverride = readyStatusMessageLocked(activeSnap)
                        )
                        return@withLock
                    }
                    appliedSettingsSnapshot = activeSnap
                    updateStatusSnapshot(
                        activeSettings = activeSnap,
                        phaseOverride = PipelinePhase.READY,
                        messageOverride = readyStatusMessageLocked(activeSnap)
                    )
                    val needsLlm = activeSnap.isLocalLlmEnabled && isActiveLlmReadyOnDisk(activeSnap)
                    val postProcAlreadyLoaded = needsLlm && isActiveLlmLoadedLocked(activeSnap)
                    targetPostProcOverlapMs = when {
                        postProcAlreadyLoaded -> 0L
                        needsLlm && activeSnap.selectedLlmModel == LlmModelChoice.CLEANUP_TAGGER_V3_1 -> FAST_POST_PROC_OVERLAP_MS
                        else -> DEFERRED_POST_PROC_OVERLAP_MS
                    }
                    shouldPreparePostProcessor = isRecordingActive &&
                        !hasPendingOrActiveInference &&
                        needsLlm
                    return@withLock
                }
                if (cohereTranscribeRecognizer != null) {
                    closeCohereTranscribeLocked()
                }
                if (activeSnap.parakeetReduxModeEnabled) {
                    closeEarLocked()
                    closeAllSttExceptLocked(SttEngine.PARAKEET_REDUX)
                    if (!DesertAntModelStorage.isModelDownloaded(appContext, DesertAntModel.PARAKEET_REDUX)) {
                        updateStatusSnapshot(
                            activeSettings = activeSnap,
                            phaseOverride = PipelinePhase.UNINITIALIZED,
                            messageOverride = "Parakeet Redux not downloaded yet"
                        )
                        return@withLock
                    }
                    val mem = evaluateMemoryPressure()
                    applyHardwareAcceleratorSettingsLocked(activeSnap.hardwareAccelerator, mem.isAnyMemoryTight)
                    if (loadedParakeetReduxAccelerator != null && loadedParakeetReduxAccelerator != activeSnap.hardwareAccelerator) {
                        closeParakeetReduxLocked()
                    }
                    if (parakeetReduxRecognizer == null) {
                        updateStatusSnapshot(
                            activeSettings = activeSnap,
                            phaseOverride = PipelinePhase.LOADING,
                            messageOverride = "Loading Parakeet Redux (Low RAM)..."
                        )
                        val loaded = ensureParakeetReduxLocked(activeSnap)
                        if (!loaded) {
                            updateStatusSnapshot(
                                activeSettings = activeSnap,
                                phaseOverride = PipelinePhase.ERROR,
                                messageOverride = "Parakeet Redux failed: ${lastParakeetReduxLoadError ?: "Unable to initialize"}"
                            )
                            return@withLock
                        }
                    }
                    if (!isRecordingActive || hasPendingOrActiveInference) {
                        updateStatusSnapshot(
                            activeSettings = activeSnap,
                            phaseOverride = PipelinePhase.READY,
                            messageOverride = readyStatusMessageLocked(activeSnap)
                        )
                        return@withLock
                    }
                    appliedSettingsSnapshot = activeSnap
                    updateStatusSnapshot(
                        activeSettings = activeSnap,
                        phaseOverride = PipelinePhase.READY,
                        messageOverride = readyStatusMessageLocked(activeSnap)
                    )
                    val needsLlm = activeSnap.isLocalLlmEnabled && isActiveLlmReadyOnDisk(activeSnap)
                    val needsPunct = !needsLlm && isActivePunctDownloaded(activeSnap)
                    val postProcAlreadyLoaded = (needsLlm && isActiveLlmLoadedLocked(activeSnap)) ||
                        (needsPunct && isActivePunctLoadedLocked(activeSnap))
                    targetPostProcOverlapMs = when {
                        postProcAlreadyLoaded -> 0L
                        needsPunct || (needsLlm && activeSnap.selectedLlmModel == LlmModelChoice.CLEANUP_TAGGER_V3_1) -> FAST_POST_PROC_OVERLAP_MS
                        else -> DEFERRED_POST_PROC_OVERLAP_MS
                    }
                    shouldPreparePostProcessor = isRecordingActive &&
                        !hasPendingOrActiveInference &&
                        (needsLlm || needsPunct)
                    return@withLock
                }
                if (parakeetReduxRecognizer != null) {
                    closeParakeetReduxLocked()
                }
                val activeEngine = activeSnap.activeSttEngine
                if (activeEngine != SttEngine.VOZ_EAR) {
                    if (!activeSnap.usesEarLanguageId || activeSnap.isEffectiveRemoteEarActive) {
                        closeEarLocked()
                    }
                    closePunctLocked()
                    closeAllSttExceptLocked(activeEngine)
                    val effectiveSnap = if (!isActiveSttDownloadedRaw(activeSnap)) {
                        val recovered = recoverActiveSttVariantIfNeeded(activeSnap)
                        if (isActiveSttDownloadedRaw(recovered)) recovered else activeSnap
                    } else {
                        activeSnap
                    }
                    val activeLabel = activeEngineDisplayLabel(effectiveSnap)
                    if (!isActiveSttDownloadedRaw(effectiveSnap)) {
                        updateStatusSnapshot(
                            activeSettings = effectiveSnap,
                            phaseOverride = PipelinePhase.UNINITIALIZED,
                            messageOverride = "$activeLabel not downloaded yet"
                        )
                        return@withLock
                    }
                    val mem = evaluateMemoryPressure()
                    applyHardwareAcceleratorSettingsLocked(effectiveSnap.hardwareAccelerator, mem.isAnyMemoryTight)
                    if (effectiveSnap.usesEarLanguageId &&
                        !effectiveSnap.remoteEarEnabled &&
                        ear == null &&
                        !EarLanguageSelector.shouldSkipEarForMemory(
                            systemLowMemoryFlag = mem.systemLowMemoryFlag,
                            jvmFreeHeadroomMb = mem.jvmFreeHeadroomMb,
                            earAlreadyLoaded = false
                        ) &&
                        DesertAntModelStorage.isModelDownloaded(appContext, DesertAntModel.EAR)
                    ) {
                        try {
                            val earDir = DesertAntModelStorage.modelRevisionDir(appContext, DesertAntModel.EAR).absolutePath
                            ear = Ear(appContext, earDir)
                            earWarmedUp = false
                        } catch (t: Throwable) {
                            DebugLogManager.logWarn(TAG, "Deferred Ear overlap load: ${t.message}")
                            closeEarLocked()
                        }
                    }
                    if (!isSttReadyForEngineLocked(effectiveSnap)) {
                        updateStatusSnapshot(
                            activeSettings = effectiveSnap,
                            phaseOverride = PipelinePhase.LOADING,
                            messageOverride = "Loading $activeLabel..."
                        )
                        val loaded = ensureActiveSttLocked(effectiveSnap, warmUp = false)
                        if (!loaded) {
                            updateStatusSnapshot(
                                activeSettings = effectiveSnap,
                                phaseOverride = PipelinePhase.ERROR,
                                messageOverride = "$activeLabel failed: ${activeSttLoadErrorLocked(effectiveSnap) ?: "Unable to initialize"}"
                            )
                            return@withLock
                        }
                    }
                    if (!isRecordingActive || hasPendingOrActiveInference) {
                        updateStatusSnapshot(
                            activeSettings = effectiveSnap,
                            phaseOverride = PipelinePhase.READY,
                            messageOverride = readyStatusMessageLocked(effectiveSnap)
                        )
                        return@withLock
                    }
                    appliedSettingsSnapshot = effectiveSnap
                    updateStatusSnapshot(
                        activeSettings = effectiveSnap,
                        phaseOverride = PipelinePhase.READY,
                        messageOverride = readyStatusMessageLocked(effectiveSnap)
                    )
                    val needsLlm = effectiveSnap.isLocalLlmEnabled && isActiveLlmReadyOnDisk(effectiveSnap)
                    val postProcAlreadyLoaded = needsLlm && isActiveLlmLoadedLocked(effectiveSnap)
                    targetPostProcOverlapMs = if (postProcAlreadyLoaded) {
                        0L
                    } else if (effectiveSnap.selectedLlmModel == LlmModelChoice.CLEANUP_TAGGER_V3_1) {
                        FAST_POST_PROC_OVERLAP_MS
                    } else {
                        DEFERRED_POST_PROC_OVERLAP_MS
                    }
                    shouldPreparePostProcessor = isRecordingActive &&
                        !hasPendingOrActiveInference &&
                        needsLlm
                    return@withLock
                }
                closeAllSttExceptLocked(SttEngine.VOZ_EAR)
                if (activeSnap.remoteVozEnabled && !activeSnap.isRemoteVozConfigured) {
                    if (isLocalVozLoadedLocked()) closeVozLocked()
                    updateStatusSnapshot(
                        activeSettings = activeSnap,
                        phaseOverride = PipelinePhase.UNINITIALIZED,
                        messageOverride = "Remote Voz setup needed"
                    )
                    return@withLock
                }
                if (!activeSnap.isRemoteVozActive &&
                    !DesertAntModelStorage.isVozVariantDownloaded(appContext, activeSnap.vozVariant)
                ) {
                    updateStatusSnapshot(
                        activeSettings = activeSnap,
                        phaseOverride = PipelinePhase.UNINITIALIZED,
                        messageOverride = "Models not downloaded yet"
                    )
                    return@withLock
                }

                val mem = evaluateMemoryPressure()
                applyHardwareAcceleratorSettingsLocked(activeSnap.hardwareAccelerator, mem.isAnyMemoryTight)

                // 1a. Preload lightweight local Ear if enabled locally so early live language ID can run immediately
                if (activeSnap.earEnabled &&
                    !activeSnap.remoteEarEnabled &&
                    ear == null &&
                    !mem.isCriticalPressure &&
                    DesertAntModelStorage.isModelDownloaded(appContext, DesertAntModel.EAR)
                ) {
                    try {
                        val earDir = DesertAntModelStorage.modelRevisionDir(appContext, DesertAntModel.EAR).absolutePath
                        ear = Ear(appContext, earDir)
                        earWarmedUp = false
                    } catch (t: Throwable) {
                        DebugLogManager.logWarn(TAG, "Deferred Ear overlap load: ${t.message}")
                        closeEarLocked()
                    }
                }

                // 1b. Load local Voz while user speaks unless running on Remote Voz API
                if (!activeSnap.isRemoteVozActive && (!isLocalVozLoadedLocked() || loadedVozVariant != activeSnap.vozVariant)) {
                    updateStatusSnapshot(
                        activeSettings = activeSnap,
                        phaseOverride = PipelinePhase.LOADING,
                        messageOverride = "Loading Voz (${activeSnap.vozVariant.shortLabel})..."
                    )
                    val loaded = ensureVozLocked(activeSnap, warmUp = false)
                    if (!loaded) {
                        updateStatusSnapshot(
                            activeSettings = activeSnap,
                            phaseOverride = PipelinePhase.ERROR,
                            messageOverride = "Failed to load Voz speech model"
                        )
                        return@withLock
                    }
                }

                // Yield lock in 0 ms if user already tapped Stop or a live audio chunk is queued
                if (!isRecordingActive || hasPendingOrActiveInference) {
                    updateStatusSnapshot(
                        activeSettings = activeSnap,
                        phaseOverride = PipelinePhase.READY,
                        messageOverride = readyStatusMessageLocked(activeSnap)
                    )
                    return@withLock
                }

                // 2. Skip redundant 200ms dummy warmup (Ant Kernels 7.1.0 & VozLiteRtRecognizer are ready on load)
                if (!activeSnap.isRemoteVozActive && !vozWarmedUp && !mem.isAnyMemoryTight) {
                    ensureVozLocked(activeSnap, warmUp = false)
                }
                appliedSettingsSnapshot = activeSnap

                updateStatusSnapshot(
                    activeSettings = activeSnap,
                    phaseOverride = if (activeSnap.isRemoteVozActive || isLocalVozLoadedLocked()) PipelinePhase.READY else PipelinePhase.UNINITIALIZED,
                    messageOverride = readyStatusMessageLocked(activeSnap)
                )

                val needsLlm = activeSnap.isLocalLlmEnabled && isActiveLlmReadyOnDisk(activeSnap)
                val needsPunct = !needsLlm &&
                    isActivePunctDownloaded(activeSnap)
                val postProcAlreadyLoaded = (needsLlm && isActiveLlmLoadedLocked(activeSnap)) ||
                    (needsPunct && isActivePunctLoadedLocked(activeSnap))
                val isCompactPostProc = needsPunct ||
                    (needsLlm && activeSnap.selectedLlmModel == LlmModelChoice.CLEANUP_TAGGER_V3_1)
                targetPostProcOverlapMs = when {
                    postProcAlreadyLoaded -> 0L // Prewarm system-prompt KV cache immediately while user starts speaking!
                    isCompactPostProc -> FAST_POST_PROC_OVERLAP_MS
                    else -> DEFERRED_POST_PROC_OVERLAP_MS
                }
                shouldPreparePostProcessor = isRecordingActive &&
                    !hasPendingOrActiveInference &&
                    (needsLlm || needsPunct)
            }

            if (shouldPreparePostProcessor && isRecordingActive && !hasPendingOrActiveInference) {
                val elapsedRecordingMs = (SystemClock.elapsedRealtime() - recordingStartedAtMs).coerceAtLeast(0L)
                val remainingDeferMs = (targetPostProcOverlapMs - elapsedRecordingMs).coerceAtLeast(0L)
                preparePostProcessorWhileRecordingAsync(initialDelayMs = remainingDeferMs)
            }
        }
    }

    /**
     * Opportunistically loads the active post-processor (`LiteRT-LM` LLM + system-prompt KV cache, or `Punct`)
     * in decoupled non-blocking lock steps *while the user continues speaking* (either after [DEFERRED_POST_PROC_OVERLAP_MS]
     * so `< 2s` quick replies never load a multi-GB LLM unnecessarily, or in the idle gap right after a live chunk finishes).
     * Yields immediately whenever [hasPendingOrActiveInference] becomes `true`.
     */
    fun preparePostProcessorWhileRecordingAsync(initialDelayMs: Long = 0L) {
        if (!isRecordingActive || hasPendingOrActiveInference) return
        val quickSettings = settings
        val needsNativePostProc = quickSettings.isLocalLlmEnabled ||
            (!quickSettings.activeSttEngine.hasNativePunctuation && !quickSettings.isAiPostProcessingActive && quickSettings.punctEnabled)
        if (!needsNativePostProc) return
        if (postProcOverlapJob?.isActive == true) return
        postProcOverlapJob = idleScope.launch {
            if (initialDelayMs > 0L) {
                delay(initialDelayMs)
            }
            if (!isRecordingActive || hasPendingOrActiveInference) return@launch

            // Step A: Load co-resident LLM or Punct only if pipelineMutex is completely uncontended
            if (pipelineMutex.tryLock()) {
                try {
                    if (isRecordingActive && !hasPendingOrActiveInference) {
                        val activeSnap = settings
                        val activeLlmReady = activeSnap.isLocalLlmEnabled && isActiveLlmReadyOnDisk(activeSnap)
                        if (activeLlmReady) {
                            val selectedLlm = activeSnap.selectedLlmModel
                            if (punctRestorer != null) {
                                closePunctLocked()
                            }
                            if (selectedLlm == LlmModelChoice.CLEANUP_TAGGER_V3_1) {
                                closeGemmaLocked()
                                val memBeforeLlm = evaluateMemoryPressure()
                                if (!isActiveLlmLoadedLocked(activeSnap) && !memBeforeLlm.isCriticalPressure) {
                                    if (ensureCleanupTaggerLocked(activeSnap)) {
                                        updateStatusSnapshot(
                                            activeSettings = activeSnap,
                                            phaseOverride = PipelinePhase.READY,
                                            messageOverride = readyStatusMessageLocked(activeSnap)
                                        )
                                    }
                                }
                            } else {
                                closeCleanupTaggerLocked()
                                if (isGemmaSelectionMismatchLocked(activeSnap)) {
                                    closeGemmaLocked()
                                }
                                val memBeforeLlm = evaluateMemoryPressure()
                                val safeLiveOverlapHeadroom = when (selectedLlm) {
                                    LlmModelChoice.CLEANUP_TAGGER_V3_1 ->
                                        !memBeforeLlm.isCriticalPressure
                                    LlmModelChoice.S1_MINI ->
                                        memBeforeLlm.systemAvailMb >= 1_750L && memBeforeLlm.systemTotalMb >= 5_500L
                                    LlmModelChoice.CLEANUP_1 ->
                                        memBeforeLlm.systemAvailMb >= 1_550L && memBeforeLlm.systemTotalMb >= 5_000L
                                    LlmModelChoice.GEMMA_4_E2B ->
                                        memBeforeLlm.systemAvailMb >= 2_900L && memBeforeLlm.systemTotalMb >= 9_000L
                                }
                                if (gemmaProcessor == null &&
                                    safeLiveOverlapHeadroom &&
                                    memBeforeLlm.canKeepVozAndLlmCoResident(
                                        llmChoice = selectedLlm,
                                        vozAlreadyLoaded = isAnySttLoadedLocked(),
                                        llmAlreadyLoaded = false
                                    )
                                ) {
                                    val modelDir = DesertAntModelStorage.modelRevisionDir(appContext, selectedLlm.desertAntModel)
                                    gemmaProcessor = GemmaTextProcessor(
                                        context = appContext,
                                        modelDir = modelDir,
                                        accelerator = activeSnap.hardwareAccelerator,
                                        memoryMode = memBeforeLlm.gemmaMemoryMode,
                                        llmChoice = selectedLlm
                                    )
                                    loadedLlmChoice = selectedLlm
                                    lastGemmaLoadError = null
                                    gemmaWarmedUp = false
                                    DebugLogManager.logInfo(
                                        TAG,
                                        "Loaded ${selectedLlm.title} during recording overlap (${gemmaProcessor?.activeBackendSummary})",
                                        includeMemory = true
                                    )
                                    updateStatusSnapshot(
                                        activeSettings = activeSnap,
                                        phaseOverride = PipelinePhase.READY,
                                        messageOverride = readyStatusMessageLocked(activeSnap)
                                    )
                                }
                            }
                        } else if (isActivePunctDownloaded(activeSnap)) {
                            val punctChoice = activeSnap.selectedPunctModel
                            if (loadedPunctModel != null && loadedPunctModel != punctChoice) {
                                closePunctLocked()
                            }
                            val memNow = evaluateMemoryPressure()
                            if (punctRestorer == null && !memNow.isCriticalPressure) {
                                val punctDir = DesertAntModelStorage.modelRevisionDir(appContext, punctChoice.desertAntModel)
                                punctRestorer = PunctuationRestorer(
                                    context = appContext,
                                    modelDir = punctDir,
                                    accelerator = activeSnap.hardwareAccelerator,
                                    lowMemoryPressure = memNow.isAnyMemoryTight,
                                    modelChoice = punctChoice
                                )
                                loadedPunctModel = punctChoice
                                punctWarmedUp = false
                                updateStatusSnapshot(
                                    activeSettings = activeSnap,
                                    phaseOverride = PipelinePhase.READY,
                                    messageOverride = readyStatusMessageLocked(activeSnap)
                                )
                            }
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    DebugLogManager.logWarn(TAG, "Deferred post-processor overlap load during recording: ${t.message}")
                    if (settings.isLocalLlmEnabled) closeAllLlmLocked() else closePunctLocked()
                } finally {
                    pipelineMutex.unlock()
                }
            }

            if (!isRecordingActive || hasPendingOrActiveInference) return@launch

            // Step B: Pre-fill LLM system-prompt KV cache in a separate lock scope so any newly cut chunk preempts it
            if (pipelineMutex.tryLock()) {
                try {
                    if (isRecordingActive && !hasPendingOrActiveInference) {
                        val activeSnap = settings
                        val gemma = gemmaProcessor
                        if (activeSnap.isLocalLlmEnabled && gemma != null && loadedLlmChoice == activeSnap.selectedLlmModel) {
                            val memAfterLoad = evaluateMemoryPressure()
                            if (memAfterLoad.canPrewarmLlmPromptCache(activeSnap.selectedLlmModel)) {
                                gemma.prewarmSystemPrompt(
                                    preset = activeSnap.gemmaPromptPreset,
                                    customPrompt = activeSnap.gemmaCustomPrompt,
                                    customVocabulary = activeSnap.customVocabulary,
                                    disableThinking = activeSnap.gemmaDisableThinking,
                                    adaptiveThinking = activeSnap.gemmaAdaptiveThinking,
                                    thinkingEffort = activeSnap.localThinkingEffort
                                )
                            } else {
                                gemma.evictCachedSystemPrompt()
                            }
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    DebugLogManager.logWarn(TAG, "Deferred LLM prompt prewarm during recording: ${t.message}")
                } finally {
                    pipelineMutex.unlock()
                }
            }
        }
    }

    /**
     * Runs early, non-blocking spoken-language identification on a preview slice of the live microphone buffer
     * *while the user is still speaking their first sentence* (before Chunk #0 is even cut).
     * Returns a non-null language code only when `Ear` is disabled or produces a high-confidence detection,
     * allowing Chunk #0 to start `Voz` transcription in `0 ms` without waiting on `Ear`.
     */
    suspend fun tryPreDetectLanguageWhileRecording(previewSamples: FloatArray): String? = withContext(Dispatchers.Default) {
        if (!isRecordingActive || hasPendingOrActiveInference || previewSamples.isEmpty()) return@withContext null
        val activeSnap = settings
        val activeEngine = activeSnap.activeSttEngine
        if (activeEngine == SttEngine.COHERE_TRANSCRIBE_2_NANO) {
            return@withContext activeSnap.cohereLanguage
        }
        if (activeEngine.whisperFamily != null) {
            return@withContext activeSnap.whisperLanguage
        }
        if (activeEngine == SttEngine.CANARY_1B_V2) {
            return@withContext null
        }
        val fallbackLanguage = if (activeSnap.preferredLanguage in Voz.supportedLanguages) {
            activeSnap.preferredLanguage
        } else {
            ModelSettings.defaultPreferredLanguage()
        }
        if (!activeSnap.usesEarLanguageId) {
            return@withContext fallbackLanguage
        }
        val useRemoteEar = activeSnap.isEffectiveRemoteEarActive
        if (!useRemoteEar && !DesertAntModelStorage.isModelDownloaded(appContext, DesertAntModel.EAR)) {
            return@withContext null
        }
        val trimmed = trimLeadingAndTrailingSilence(previewSamples, threshold = 0.0020f, padSamples = 2_400)
        // Require >= 1.2s trimmed window and >= 500 ms sustained speech so opening breaths/noise
        // cannot lock an early wrong Ear language before the user finishes their opening phrase.
        if (trimmed.size < 19_200 || !hasUsableSpeech(previewSamples, minSpeechFrames = 25)) {
            return@withContext null
        }

        val slice = if (trimmed.size > MAX_EAR_WINDOW_SAMPLES) {
            trimmed.copyOfRange(0, MAX_EAR_WINDOW_SAMPLES)
        } else {
            trimmed
        }
        val conditioned = conditionAudioWhenClearDisabled(slice)

        if (useRemoteEar) {
            // Execute Remote Ear HTTP call lock-free so pipelineMutex never blocks Stop-tap or chunk transcription.
            val outcome = OpenAiCompatibleClient.identifyLanguageRemote(
                samples = conditioned,
                baseUrl = activeSnap.effectiveRemoteEarBaseUrl,
                apiKey = activeSnap.effectiveRemoteEarApiKey,
                model = activeSnap.remoteEarModel,
                timeoutSeconds = activeSnap.effectiveRemoteEarTimeoutSeconds
            )
            val detected = outcome.languageCode
            if (detected != null) {
                DebugLogManager.logInfo(TAG, "Early live Remote Ear pre-detected '$detected' in ${outcome.latencyMs}ms")
            }
            return@withContext detected
        }

        if (!pipelineMutex.tryLock()) return@withContext null
        try {
            if (!isRecordingActive || hasPendingOrActiveInference) return@withContext null
            val mem = evaluateMemoryPressure()
            if (EarLanguageSelector.shouldSkipEarForMemory(
                    systemLowMemoryFlag = mem.systemLowMemoryFlag,
                    jvmFreeHeadroomMb = mem.jvmFreeHeadroomMb,
                    earAlreadyLoaded = ear != null
                )
            ) {
                return@withContext null
            }
            val earInstance = ear ?: run {
                val earDir = DesertAntModelStorage.modelRevisionDir(appContext, DesertAntModel.EAR).absolutePath
                try {
                    Ear(appContext, earDir).also { ear = it }
                } catch (_: Throwable) {
                    return@withContext null
                }
            }
            val earWindows = if (conditioned.size <= MAX_EAR_WINDOW_SAMPLES_CANARY) 1 else 2
            val detection = earInstance.identify(
                samples = conditioned,
                sampleRate = SAMPLE_RATE_HZ,
                options = ai.desertant.ear.Options(windows = earWindows)
            )
            earWarmedUp = true
            val candidateScores = detection.candidates.map {
                EarCandidateScore(language = it.language, probability = it.probability)
            }.ifEmpty {
                val fallbackTop = detection.language
                if (fallbackTop != null) {
                    listOf(EarCandidateScore(language = fallbackTop, probability = detection.confidence))
                } else {
                    emptyList()
                }
            }
            val selection = EarLanguageSelector.select(
                candidates = candidateScores,
                isReliable = detection.isReliable,
                allowedLanguages = Voz.supportedLanguages,
                fallbackLanguage = fallbackLanguage
            )
            DebugLogManager.logInfo(
                TAG,
                "Ear pre-detect -> '${selection.language}' (reason=${selection.reason}, " +
                    "detected=${selection.detectedByEar}, conf=${String.format(Locale.US, "%.2f", selection.confidence)}, " +
                    "reliable=${detection.isReliable}, top=[${EarLanguageSelector.formatTopCandidatesForLog(candidateScores)}], " +
                    "engine=${activeEngine.id})"
            )
            if (selection.detectedByEar && selection.confidence >= 0.50) {
                DebugLogManager.logInfo(TAG, "Early live Ear pre-detected language '${selection.language}' while user was still speaking")
                selection.language
            } else {
                null
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        } finally {
            pipelineMutex.unlock()
        }
    }

    /**
     * Marks microphone capture as stopped so any in-progress [onRecordingStartedAsync] warmup yields
     * [pipelineMutex] immediately to final transcription, and idle auto-unload timers can arm.
     */
    fun onRecordingStopped(scheduleIdleEviction: Boolean = false) {
        isRecordingActive = false
        postProcOverlapJob?.cancel()
        postProcOverlapJob = null
        if (scheduleIdleEviction && !hasPendingOrActiveInference) {
            idleScope.launch {
                if (pipelineMutex.tryLock()) {
                    try {
                        if (!isRecordingActive && !isTranscribing && hasAnyLoadedModelLocked()) {
                            resetIdleEvictionTimerLocked()
                        }
                    } finally {
                        pipelineMutex.unlock()
                    }
                }
            }
        }
    }

    /**
     * Optimizes background RAM & battery efficiency when the device display turns OFF or ON:
     * - Screen OFF: immediately evicts standby LLM KV-cache memory and schedules a fast 45-second deep-sleep
     *   model unload (unless `modelAutoUnloadMinutes == Never`) so NPU/GPU/CPU drivers release cleanly.
     * - Screen ON: restores the user's configured idle auto-unload window if models are still warm in RAM.
     */
    fun onScreenInteractiveChanged(interactive: Boolean) {
        isScreenInteractiveState = interactive
        if (!interactive) {
            postProcOverlapJob?.cancel()
            postProcOverlapJob = null
            promptPrewarmJob?.cancel()
            promptPrewarmJob = null
            if (!hasPendingOrActiveInference) {
                idleScope.launch {
                    if (!hasPendingOrActiveInference && !isRecordingActive) {
                        gemmaProcessor?.evictCachedSystemPrompt()
                    }
                }
            }
        }
        if (!isRecordingActive && !hasPendingOrActiveInference) {
            idleScope.launch {
                if (pipelineMutex.tryLock()) {
                    try {
                        if (!isRecordingActive && !isTranscribing && hasAnyLoadedModelLocked()) {
                            resetIdleEvictionTimerLocked()
                        }
                    } finally {
                        pipelineMutex.unlock()
                    }
                }
            }
        }
    }

    /**
     * Loads the active `Nemotron 3.5 INT8` chunk variant strictly CPU-only (releasing `Voz`, `Ear`,
     * and `Punct`, plus `Gemma` if disabled or RAM is tight) and opens a stateful streaming session.
     */
    suspend fun acquireNemotronLiveSession(
        onStageProgress: ((String) -> Unit)? = null,
        onProgress: ((ProcessingProgress) -> Unit)? = null
    ): NemotronStreamingRecognizer.NemotronLiveSession = withContext(Dispatchers.Default) {
        pendingInferenceRequests.incrementAndGet()
        try {
            pipelineMutex.withLock {
                idleEvictionJob?.cancel()
                idleEvictionJob = null
                llmIdleEvictionJob?.cancel()
                llmIdleEvictionJob = null
                promptPrewarmJob?.cancel()
                promptPrewarmJob = null

                val snap = settings
                val activeChunkSize = snap.nemotronChunkSize
                closeEarLocked()
                closePunctLocked()
                closeAllSttExceptLocked(SttEngine.NEMOTRON_3_5_LIVE)
                if (!snap.isLocalLlmEnabled ||
                    (snap.selectedLlmModel == LlmModelChoice.CLEANUP_TAGGER_V3_1 && gemmaProcessor != null) ||
                    (snap.selectedLlmModel != LlmModelChoice.CLEANUP_TAGGER_V3_1 && cleanupTaggerProcessor != null) ||
                    (loadedLlmChoice != null && loadedLlmChoice != snap.selectedLlmModel)
                ) {
                    closeAllLlmLocked()
                }
                if (loadedNemotronChunkSize != null && loadedNemotronChunkSize != activeChunkSize) {
                    closeNemotronLocked()
                }

                val recognizer = nemotronRecognizer ?: run {
                    val mem = evaluateMemoryPressure()
                    if ((gemmaProcessor != null || cleanupTaggerProcessor != null) &&
                        (mem.isAnyMemoryTight || mem.systemAvailMb < 1_600L)
                    ) {
                        closeAllLlmLocked()
                        System.gc()
                    }
                    onStageProgress?.invoke("Loading Nemotron")
                    onProgress?.invoke(
                        ProcessingProgress(
                            label = "Loading Nemotron",
                            detail = activeChunkSize.shortLabel,
                            stage = ProcessingStageKind.LOADING_MODEL
                        )
                    )
                    updateSingleModelStateLocked(
                        activeSettings = snap,
                        model = DesertAntModel.NEMOTRON_3_5_INT8,
                        state = ModelLoadState.LOADING,
                        message = "Loading Nemotron 3.5 (${activeChunkSize.shortLabel}, CPU)..."
                    )
                    ensureNemotronLocked(snap)
                }

                val languageCode = if (snap.nemotronAutoLanguage) null else snap.preferredLanguage
                val session = recognizer.openSession(
                    languageCode = languageCode,
                    autoLanguage = snap.nemotronAutoLanguage
                )
                isNemotronSessionActive = true
                setModelActiveStatusLocked(
                    activeSettings = snap,
                    model = DesertAntModel.NEMOTRON_3_5_INT8,
                    message = "Streaming live with Nemotron 3.5 (${activeChunkSize.shortLabel} • CPU)..."
                )
                session
            }
        } finally {
            pendingInferenceRequests.decrementAndGet()
        }
    }

    /**
     * Closes an active Nemotron live streaming session, records latency telemetry, and applies
     * the configured idle auto-unload policy (unless deferred for immediate AI/formatting cleanup).
     */
    suspend fun releaseNemotronLiveSession(
        session: NemotronStreamingRecognizer.NemotronLiveSession?,
        audioDurationMs: Long,
        inferenceDurationMs: Long,
        deferImmediateUnload: Boolean = false
    ) = withContext(Dispatchers.Default) {
        runCatching { session?.close() }
        pipelineMutex.withLock {
            isNemotronSessionActive = false
            val snap = settings
            if (audioDurationMs > 0L) {
                _pipelineStatus.value = _pipelineStatus.value.copy(
                    lastAudioDurationMs = audioDurationMs,
                    lastInferenceMs = inferenceDurationMs.coerceAtLeast(1L)
                )
            }
            if (!deferImmediateUnload &&
                !isRecordingActive &&
                snap.modelAutoUnloadMinutes == ModelSettings.AUTO_UNLOAD_IMMEDIATELY
            ) {
                evictAllModelsLocked(snap, "immediate auto-unload after Nemotron live dictation")
            } else {
                val ready = isSttReadyForEngineLocked(snap)
                updateStatusSnapshot(
                    activeSettings = snap,
                    phaseOverride = if (ready) PipelinePhase.READY else PipelinePhase.UNINITIALIZED,
                    messageOverride = if (ready) readyStatusMessageLocked(snap) else standbyStatusMessageLocked(snap)
                )
                if (!deferImmediateUnload) {
                    resetIdleEvictionTimerLocked()
                }
            }
        }
    }

    /**
     * Batch-transcribes recorded 16 kHz mono audio using the selected Nemotron chunk encoder.
     * When [chunkConfig.chunkingEnabled] is enabled and the recording exceeds [DictationChunkSettings.maxChunkSamples],
     * audio is split at verified pauses / low-energy valleys before sequential CPU ONNX decoding.
     */
    suspend fun transcribeWithNemotronBatch(
        samples: FloatArray,
        chunkConfig: DictationChunkSettings,
        deferImmediateUnload: Boolean = false,
        onStageProgress: ((String) -> Unit)? = null,
        onProgress: ((ProcessingProgress) -> Unit)? = null
    ): String = withContext(Dispatchers.Default) {
        if (samples.isEmpty()) return@withContext ""
        pendingInferenceRequests.incrementAndGet()
        try {
            pipelineMutex.withLock {
                idleEvictionJob?.cancel()
                idleEvictionJob = null
                llmIdleEvictionJob?.cancel()
                llmIdleEvictionJob = null
                promptPrewarmJob?.cancel()
                promptPrewarmJob = null
                isTranscribing = true
                val startedAtMs = SystemClock.elapsedRealtime()
                try {
                    val snap = settings
                    val activeChunkSize = snap.nemotronChunkSize
                    closeEarLocked()
                    closePunctLocked()
                    closeAllSttExceptLocked(SttEngine.NEMOTRON_3_5_LIVE)
                    if (!snap.isLocalLlmEnabled ||
                        !isActiveLlmLoadedLocked(snap)
                    ) {
                        closeAllLlmLocked()
                    }
                    if ((loadedNemotronChunkSize != null && loadedNemotronChunkSize != activeChunkSize) ||
                        (loadedNemotronAccelerator != null && loadedNemotronAccelerator != snap.hardwareAccelerator)
                    ) {
                        closeNemotronLocked()
                    }

                    val recognizer = nemotronRecognizer ?: run {
                        val mem = evaluateMemoryPressure()
                        if ((gemmaProcessor != null || cleanupTaggerProcessor != null) &&
                            (mem.isAnyMemoryTight || mem.systemAvailMb < 1_600L)
                        ) {
                            closeAllLlmLocked()
                            System.gc()
                        }
                        onStageProgress?.invoke("Loading Nemotron")
                        onProgress?.invoke(
                            ProcessingProgress(
                                label = "Loading Nemotron",
                                detail = activeChunkSize.shortLabel,
                                stage = ProcessingStageKind.LOADING_MODEL
                            )
                        )
                        updateSingleModelStateLocked(
                            activeSettings = snap,
                            model = DesertAntModel.NEMOTRON_3_5_INT8,
                            state = ModelLoadState.LOADING,
                            message = "Loading Nemotron 3.5 (${activeChunkSize.shortLabel})..."
                        )
                        ensureNemotronLocked(snap)
                    }

                    val languageCode = if (snap.nemotronAutoLanguage) null else snap.preferredLanguage
                    val ranges = if (chunkConfig.chunkingEnabled && samples.size > chunkConfig.maxChunkSamples) {
                        computeSmartChunkRanges(
                            samples = samples,
                            maxChunkSamples = chunkConfig.maxChunkSamples,
                            minChunkSamples = chunkConfig.offlineMinChunkSamples,
                            pauseWindowSamples = max(1_280, chunkConfig.pauseSamples / 2),
                            silenceThreshold = chunkConfig.silenceThreshold,
                            overlapSamplesOnValleyCut = 0
                        )
                    } else {
                        listOf(ChunkSliceRange(0, samples.size))
                    }

                    val parts = ArrayList<String>(ranges.size)
                    ranges.forEachIndexed { idx, range ->
                        val segment = if (range.start == 0 && range.endExclusive == samples.size) {
                            samples
                        } else {
                            samples.copyOfRange(range.start, range.endExclusive)
                        }
                        val label = if (ranges.size > 1) {
                            "Chunk ${idx + 1}/${ranges.size}"
                        } else {
                            "Transcribing"
                        }
                        onStageProgress?.invoke(label)
                        onProgress?.invoke(
                            ProcessingProgress(
                                label = "Transcribing",
                                detail = "Nemotron ${activeChunkSize.shortLabel}",
                                chunkCurrent = if (ranges.size > 1) idx + 1 else null,
                                chunkTotal = if (ranges.size > 1) ranges.size else null,
                                stage = ProcessingStageKind.TRANSCRIBING
                            )
                        )
                        setModelActiveStatusLocked(
                            activeSettings = snap,
                            model = DesertAntModel.NEMOTRON_3_5_INT8,
                            message = if (ranges.size > 1) {
                                "Transcribing chunk ${idx + 1}/${ranges.size} with Nemotron 3.5 (${activeChunkSize.shortLabel})..."
                            } else {
                                "Transcribing with Nemotron 3.5 (${activeChunkSize.shortLabel})..."
                            }
                        )
                        val text = recognizer.transcribeSamples(
                            samples = segment,
                            languageCode = languageCode,
                            autoLanguage = snap.nemotronAutoLanguage
                        ).trim()
                        if (text.isNotEmpty()) {
                            parts.add(text)
                        }
                    }

                    val elapsedMs = (SystemClock.elapsedRealtime() - startedAtMs).coerceAtLeast(1L)
                    val audioDurationMs = samples.size.toLong() / 16L
                    _pipelineStatus.value = _pipelineStatus.value.copy(
                        lastAudioDurationMs = audioDurationMs,
                        lastInferenceMs = elapsedMs
                    )
                    parts.joinToString(" ").trim()
                } finally {
                    isTranscribing = false
                    val snap = settings
                    if (!deferImmediateUnload &&
                        !isRecordingActive &&
                        snap.modelAutoUnloadMinutes == ModelSettings.AUTO_UNLOAD_IMMEDIATELY
                    ) {
                        evictAllModelsLocked(snap, "immediate auto-unload after Nemotron batch transcription")
                    } else {
                        val ready = nemotronRecognizer != null
                        updateStatusSnapshot(
                            activeSettings = snap,
                            phaseOverride = if (ready) PipelinePhase.READY else PipelinePhase.UNINITIALIZED,
                            messageOverride = if (ready) readyStatusMessageLocked(snap) else standbyStatusMessageLocked(snap)
                        )
                        if (!deferImmediateUnload) {
                            resetIdleEvictionTimerLocked()
                        }
                    }
                }
            }
        } finally {
            pendingInferenceRequests.decrementAndGet()
        }
    }

    /**
     * Finalizes a live-streaming dictation session: clears [isRecordingActive] and either unloads
     * all models immediately (when `modelAutoUnloadMinutes == 0`) or starts the configured idle timer.
     */
    suspend fun completeStreamingSession() = withContext(Dispatchers.Default) {
        isRecordingActive = false
        pipelineMutex.withLock {
            if (!isTranscribing) {
                val snap = settings
                if (snap.modelAutoUnloadMinutes == ModelSettings.AUTO_UNLOAD_IMMEDIATELY) {
                    evictAllModelsLocked(snap, "immediate auto-unload after dictation")
                } else {
                    resetIdleEvictionTimerLocked()
                }
            }
        }
    }

    private fun schedulePostDictationPromptPrewarm() {
        val snap = settings
        if (!snap.isLocalLlmEnabled || snap.modelAutoUnloadMinutes == ModelSettings.AUTO_UNLOAD_IMMEDIATELY) return
        promptPrewarmJob?.cancel()
        promptPrewarmJob = idleScope.launch {
            delay(40L)
            if (isTranscribing || !pipelineMutex.tryLock()) return@launch
            try {
                if (isTranscribing) return@launch
                val activeSnap = settings
                if (activeSnap.modelAutoUnloadMinutes == ModelSettings.AUTO_UNLOAD_IMMEDIATELY) return@launch
                val gemma = gemmaProcessor ?: return@launch
                if (!activeSnap.isLocalLlmEnabled || loadedLlmChoice != activeSnap.selectedLlmModel) return@launch
                val selectedLlm = activeSnap.selectedLlmModel
                val mem = evaluateMemoryPressure()
                val minPostDictationAvailMb = when (selectedLlm) {
                    LlmModelChoice.CLEANUP_TAGGER_V3_1 -> 250L
                    LlmModelChoice.S1_MINI -> 950L
                    LlmModelChoice.CLEANUP_1 -> 850L
                    LlmModelChoice.GEMMA_4_E2B -> 1_350L
                }
                if (mem.canPrewarmLlmPromptCache(selectedLlm) && mem.systemAvailMb >= minPostDictationAvailMb) {
                    gemma.prewarmSystemPrompt(
                        preset = activeSnap.gemmaPromptPreset,
                        customPrompt = activeSnap.gemmaCustomPrompt,
                        customVocabulary = activeSnap.customVocabulary,
                        disableThinking = activeSnap.gemmaDisableThinking,
                        adaptiveThinking = activeSnap.gemmaAdaptiveThinking,
                        thinkingEffort = activeSnap.localThinkingEffort
                    )
                } else if (!mem.canPrewarmLlmPromptCache(selectedLlm)) {
                    gemma.evictCachedSystemPrompt()
                }
            } finally {
                pipelineMutex.unlock()
            }
        }
    }

    /**
     * Launches [reloadSettings] on the singleton's background scope.
     */
    fun reloadSettingsAsync(newSettings: ModelSettings) {
        val seq = settingsReloadSeq.incrementAndGet()
        settings = newSettings
        idleScope.launch {
            reloadSettingsInternal(newSettings, seq)
        }
    }

    /**
     * Updates [settings] immediately and synchronizes loaded models & hardware accelerator under [pipelineMutex].
     *
     * Lazy RAM Saver: If all models are currently unloaded (`!hasAnyLoadedModelLocked()`), changing settings
     * keeps RAM at `0 MB` until the floating bubble is tapped (or the user explicitly taps Load in Settings).
     */
    suspend fun reloadSettings(newSettings: ModelSettings) = withContext(Dispatchers.Default) {
        val seq = settingsReloadSeq.incrementAndGet()
        settings = newSettings
        reloadSettingsInternal(newSettings, seq)
    }

    private suspend fun reloadSettingsInternal(newSettings: ModelSettings, seq: Long) = withContext(Dispatchers.Default) {
        pipelineMutex.withLock {
            if (seq < settingsReloadSeq.get()) {
                return@withLock
            }
            settings = newSettings
            if (startupPrepJob.isActive) {
                startupPrepJob.join()
            }
            if (seq < settingsReloadSeq.get()) {
                return@withLock
            }
            val snapshot = settings
            val memReport = evaluateMemoryPressure()

            if (!snapshot.isLocalLlmEnabled ||
                appliedSettingsSnapshot?.selectedLlmModel != snapshot.selectedLlmModel ||
                appliedSettingsSnapshot?.llmProvider != snapshot.llmProvider
            ) {
                lastGemmaLoadError = null
                lastCleanupTaggerLoadError = null
            }

            if (!hasAnyLoadedModelLocked()) {
                if (!snapshot.parakeetUltraModeEnabled ||
                    appliedSettingsSnapshot?.parakeetUltraModeEnabled != snapshot.parakeetUltraModeEnabled ||
                    appliedSettingsSnapshot?.parakeetUltraVariant != snapshot.parakeetUltraVariant ||
                    appliedSettingsSnapshot?.hardwareAccelerator != snapshot.hardwareAccelerator
                ) {
                    lastParakeetLoadError = null
                }
                if (!snapshot.cohereTranscribeModeEnabled ||
                    appliedSettingsSnapshot?.cohereTranscribeModeEnabled != snapshot.cohereTranscribeModeEnabled ||
                    appliedSettingsSnapshot?.cohereTranscribeVariant != snapshot.cohereTranscribeVariant ||
                    appliedSettingsSnapshot?.hardwareAccelerator != snapshot.hardwareAccelerator
                ) {
                    lastCohereLoadError = null
                }
                if (!snapshot.parakeetReduxModeEnabled ||
                    appliedSettingsSnapshot?.parakeetReduxModeEnabled != snapshot.parakeetReduxModeEnabled ||
                    appliedSettingsSnapshot?.hardwareAccelerator != snapshot.hardwareAccelerator
                ) {
                    lastParakeetReduxLoadError = null
                }
                if (snapshot.activeSttEngine != SttEngine.PARAKEET_V3 ||
                    appliedSettingsSnapshot?.activeSttEngine != snapshot.activeSttEngine ||
                    appliedSettingsSnapshot?.parakeetV3Variant != snapshot.parakeetV3Variant ||
                    appliedSettingsSnapshot?.hardwareAccelerator != snapshot.hardwareAccelerator
                ) {
                    lastParakeetV3LoadError = null
                }
                if (snapshot.activeSttEngine != SttEngine.FLUID_SPEECH_PRO ||
                    appliedSettingsSnapshot?.activeSttEngine != snapshot.activeSttEngine ||
                    appliedSettingsSnapshot?.fluidSpeechProVariant != snapshot.fluidSpeechProVariant ||
                    appliedSettingsSnapshot?.fluidSpeechProMode != snapshot.fluidSpeechProMode ||
                    appliedSettingsSnapshot?.hardwareAccelerator != snapshot.hardwareAccelerator
                ) {
                    lastFluidSpeechLoadError = null
                }
                val activeWf = snapshot.activeSttEngine.whisperFamily
                if (activeWf == null ||
                    appliedSettingsSnapshot?.activeSttEngine != snapshot.activeSttEngine ||
                    appliedSettingsSnapshot?.activeWhisperVariant(activeWf) != snapshot.activeWhisperVariant(activeWf) ||
                    appliedSettingsSnapshot?.hardwareAccelerator != snapshot.hardwareAccelerator
                ) {
                    lastWhisperLoadError = null
                }
                if (snapshot.activeSttEngine != SttEngine.CANARY_1B_V2 ||
                    appliedSettingsSnapshot?.activeSttEngine != snapshot.activeSttEngine ||
                    appliedSettingsSnapshot?.hardwareAccelerator != snapshot.hardwareAccelerator
                ) {
                    lastCanaryLoadError = null
                }
                applyHardwareAcceleratorSettingsLocked(snapshot.hardwareAccelerator, memReport.isAnyMemoryTight)
                appliedSettingsSnapshot = snapshot
                idleEvictionJob?.cancel()
                idleEvictionJob = null
                llmIdleEvictionJob?.cancel()
                llmIdleEvictionJob = null
                updateStatusSnapshot(
                    activeSettings = snapshot,
                    phaseOverride = PipelinePhase.UNINITIALIZED,
                    messageOverride = standbyStatusMessageLocked(snapshot)
                )
                return@withLock
            }

            val busyWithDictation = isRecordingActive || hasPendingOrActiveInference
            if (!busyWithDictation &&
                snapshot.modelAutoUnloadMinutes == ModelSettings.AUTO_UNLOAD_IMMEDIATELY
            ) {
                applyHardwareAcceleratorSettingsLocked(snapshot.hardwareAccelerator, memReport.isAnyMemoryTight)
                appliedSettingsSnapshot = snapshot
                evictAllModelsLocked(snapshot, "auto-unload set to Immediately")
                return@withLock
            }

            val accelChanged = appliedAccelerator != null && appliedAccelerator != snapshot.hardwareAccelerator
            val modelSelectionUnchanged = appliedSettingsSnapshot != null &&
                appliedSettingsSnapshot?.nemotronLiveModeEnabled == snapshot.nemotronLiveModeEnabled &&
                appliedSettingsSnapshot?.nemotronChunkSize == snapshot.nemotronChunkSize &&
                appliedSettingsSnapshot?.nemotronAutoLanguage == snapshot.nemotronAutoLanguage &&
                appliedSettingsSnapshot?.earEnabled == snapshot.earEnabled &&
                appliedSettingsSnapshot?.punctEnabled == snapshot.punctEnabled &&
                appliedSettingsSnapshot?.selectedPunctModel == snapshot.selectedPunctModel &&
                appliedSettingsSnapshot?.gemmaEnabled == snapshot.gemmaEnabled &&
                appliedSettingsSnapshot?.llmProvider == snapshot.llmProvider &&
                appliedSettingsSnapshot?.selectedLlmModel == snapshot.selectedLlmModel &&
                appliedSettingsSnapshot?.remoteVozEnabled == snapshot.remoteVozEnabled &&
                appliedSettingsSnapshot?.remoteEarEnabled == snapshot.remoteEarEnabled &&
                appliedSettingsSnapshot?.remoteVozBaseUrl == snapshot.remoteVozBaseUrl &&
                appliedSettingsSnapshot?.remoteVozModel == snapshot.remoteVozModel &&
                appliedSettingsSnapshot?.remoteEarBaseUrl == snapshot.remoteEarBaseUrl &&
                appliedSettingsSnapshot?.remoteEarModel == snapshot.remoteEarModel &&
                appliedSettingsSnapshot?.remoteEarUseSameEndpoint == snapshot.remoteEarUseSameEndpoint &&
                appliedSettingsSnapshot?.isRemoteVozActive == snapshot.isRemoteVozActive &&
                appliedSettingsSnapshot?.isRemoteEarActive == snapshot.isRemoteEarActive &&
                appliedSettingsSnapshot?.isEffectiveRemoteEarActive == snapshot.isEffectiveRemoteEarActive &&
                appliedSettingsSnapshot?.hardwareAccelerator == snapshot.hardwareAccelerator &&
                appliedSettingsSnapshot?.nemotronLivePreviewInBubble == snapshot.nemotronLivePreviewInBubble
            val parakeetSelectionUnchanged = appliedSettingsSnapshot != null &&
                appliedSettingsSnapshot?.parakeetUltraModeEnabled == snapshot.parakeetUltraModeEnabled &&
                appliedSettingsSnapshot?.parakeetUltraVariant == snapshot.parakeetUltraVariant
            val cohereSelectionUnchanged = appliedSettingsSnapshot != null &&
                appliedSettingsSnapshot?.cohereTranscribeModeEnabled == snapshot.cohereTranscribeModeEnabled &&
                appliedSettingsSnapshot?.cohereTranscribeVariant == snapshot.cohereTranscribeVariant &&
                appliedSettingsSnapshot?.parakeetReduxModeEnabled == snapshot.parakeetReduxModeEnabled
            val extendedSelectionUnchanged = appliedSettingsSnapshot != null &&
                appliedSettingsSnapshot?.sttEngineOverride == snapshot.sttEngineOverride &&
                appliedSettingsSnapshot?.parakeetV3Variant == snapshot.parakeetV3Variant &&
                appliedSettingsSnapshot?.fluidSpeechProVariant == snapshot.fluidSpeechProVariant &&
                appliedSettingsSnapshot?.fluidSpeechProMode == snapshot.fluidSpeechProMode &&
                appliedSettingsSnapshot?.whisperLargeV3TurboVariant == snapshot.whisperLargeV3TurboVariant &&
                appliedSettingsSnapshot?.whisperLargeV3Variant == snapshot.whisperLargeV3Variant &&
                appliedSettingsSnapshot?.whisperMediumVariant == snapshot.whisperMediumVariant &&
                appliedSettingsSnapshot?.whisperSmallVariant == snapshot.whisperSmallVariant &&
                appliedSettingsSnapshot?.canaryAutoLanguage == snapshot.canaryAutoLanguage
            val selectionUnchanged = modelSelectionUnchanged && parakeetSelectionUnchanged && cohereSelectionUnchanged && extendedSelectionUnchanged
            if (busyWithDictation && !accelChanged && selectionUnchanged) {
                appliedSettingsSnapshot = snapshot
                return@withLock
            }
            if (snapshot.nemotronLiveModeEnabled) {
                val activeChunkSize = snapshot.nemotronChunkSize
                if (!accelChanged && selectionUnchanged && areEnabledModelsReadyOrStandbyLocked(snapshot)) {
                    appliedSettingsSnapshot = snapshot
                    val currentGemma = gemmaProcessor
                    if (snapshot.isLocalLlmEnabled && currentGemma != null && loadedLlmChoice == snapshot.selectedLlmModel) {
                        val mem = evaluateMemoryPressure()
                        if (mem.canPrewarmLlmPromptCache(snapshot.selectedLlmModel)) {
                            currentGemma.prewarmSystemPrompt(
                                preset = snapshot.gemmaPromptPreset,
                                customPrompt = snapshot.gemmaCustomPrompt,
                                customVocabulary = snapshot.customVocabulary,
                                disableThinking = snapshot.gemmaDisableThinking,
                                adaptiveThinking = snapshot.gemmaAdaptiveThinking,
                                thinkingEffort = snapshot.localThinkingEffort
                            )
                        } else {
                            currentGemma.evictCachedSystemPrompt()
                        }
                    }
                    val ready = nemotronRecognizer != null
                    updateStatusSnapshot(
                        activeSettings = snapshot,
                        phaseOverride = if (ready) PipelinePhase.READY else PipelinePhase.UNINITIALIZED,
                        messageOverride = if (ready) readyStatusMessageLocked(snapshot) else standbyStatusMessageLocked(snapshot)
                    )
                    resetIdleEvictionTimerLocked()
                    return@withLock
                }
                applyHardwareAcceleratorSettingsLocked(snapshot.hardwareAccelerator, memReport.isAnyMemoryTight)
                if (!snapshot.usesEarLanguageId || snapshot.isEffectiveRemoteEarActive) {
                    closeEarLocked()
                }
                closePunctLocked()
                closeAllSttExceptLocked(SttEngine.NEMOTRON_3_5_LIVE)
                val shouldCloseLocalGemma = !snapshot.isLocalLlmEnabled ||
                    !isActiveLlmLoadedLocked(snapshot) ||
                    accelChanged
                if (shouldCloseLocalGemma) {
                    closeAllLlmLocked()
                    System.gc()
                }
                if ((loadedNemotronChunkSize != null && loadedNemotronChunkSize != activeChunkSize) ||
                    (loadedNemotronAccelerator != null && loadedNemotronAccelerator != snapshot.hardwareAccelerator)
                ) {
                    closeNemotronLocked()
                }
                val nemotronDownloaded = DesertAntModelStorage.isNemotronChunkDownloaded(
                    appContext,
                    activeChunkSize
                )
                if (nemotronDownloaded && nemotronRecognizer == null) {
                    if ((gemmaProcessor != null || cleanupTaggerProcessor != null) &&
                        (memReport.isAnyMemoryTight || memReport.systemAvailMb < 1_600L)
                    ) {
                        closeAllLlmLocked()
                        System.gc()
                    }
                    updateStatusSnapshot(
                        activeSettings = snapshot,
                        phaseOverride = PipelinePhase.LOADING,
                        messageOverride = "Loading Nemotron 3.5 (${activeChunkSize.shortLabel})..."
                    )
                    try {
                        ensureNemotronLocked(snapshot)
                    } catch (t: Throwable) {
                        DebugLogManager.logError(TAG, "reloadSettings Nemotron load failed", t)
                        closeNemotronLocked()
                    }
                }
                appliedSettingsSnapshot = snapshot
                resetIdleEvictionTimerLocked()
                val ready = nemotronRecognizer != null
                updateStatusSnapshot(
                    activeSettings = snapshot,
                    phaseOverride = if (ready) PipelinePhase.READY else PipelinePhase.UNINITIALIZED,
                    messageOverride = if (ready) readyStatusMessageLocked(snapshot) else standbyStatusMessageLocked(snapshot)
                )
                return@withLock
            }

            if (nemotronRecognizer != null) {
                closeNemotronLocked()
            }
            if (snapshot.parakeetUltraModeEnabled) {
                val activeVariant = snapshot.parakeetUltraVariant
                val accelChangedForParakeet = accelChanged
                if (!accelChanged && selectionUnchanged && areEnabledModelsReadyOrStandbyLocked(snapshot)) {
                    appliedSettingsSnapshot = snapshot
                    val currentGemma = gemmaProcessor
                    if (snapshot.isLocalLlmEnabled && currentGemma != null && loadedLlmChoice == snapshot.selectedLlmModel) {
                        val mem = evaluateMemoryPressure()
                        if (mem.canPrewarmLlmPromptCache(snapshot.selectedLlmModel)) {
                            currentGemma.prewarmSystemPrompt(
                                preset = snapshot.gemmaPromptPreset,
                                customPrompt = snapshot.gemmaCustomPrompt,
                                customVocabulary = snapshot.customVocabulary,
                                disableThinking = snapshot.gemmaDisableThinking,
                                adaptiveThinking = snapshot.gemmaAdaptiveThinking,
                                thinkingEffort = snapshot.localThinkingEffort
                            )
                        } else {
                            currentGemma.evictCachedSystemPrompt()
                        }
                    }
                    val ready = parakeetUltraRecognizer != null
                    updateStatusSnapshot(
                        activeSettings = snapshot,
                        phaseOverride = if (ready) PipelinePhase.READY else PipelinePhase.UNINITIALIZED,
                        messageOverride = if (ready) readyStatusMessageLocked(snapshot) else standbyStatusMessageLocked(snapshot)
                    )
                    resetIdleEvictionTimerLocked()
                    return@withLock
                }
                applyHardwareAcceleratorSettingsLocked(snapshot.hardwareAccelerator, memReport.isAnyMemoryTight)
                closeEarLocked()
                closeAllSttExceptLocked(SttEngine.PARAKEET_ULTRA)
                if (accelChangedForParakeet ||
                    (loadedParakeetVariant != null && loadedParakeetVariant != activeVariant)
                ) {
                    closeParakeetUltraLocked()
                }
                val parakeetDownloaded = DesertAntModelStorage.isParakeetVariantDownloaded(
                    appContext,
                    activeVariant
                )
                if (parakeetDownloaded && parakeetUltraRecognizer == null) {
                    if ((gemmaProcessor != null || cleanupTaggerProcessor != null) &&
                        (memReport.isAnyMemoryTight || memReport.systemAvailMb < 1_600L)
                    ) {
                        closeAllLlmLocked()
                        System.gc()
                    }
                    updateStatusSnapshot(
                        activeSettings = snapshot,
                        phaseOverride = PipelinePhase.LOADING,
                        messageOverride = "Loading Parakeet Ultra (${activeVariant.shortLabel})..."
                    )
                    try {
                        ensureParakeetUltraLocked(snapshot)
                    } catch (t: Throwable) {
                        lastParakeetLoadError = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
                        DebugLogManager.logError(TAG, "reloadSettings Parakeet Ultra load failed", t)
                        closeParakeetUltraLocked(clearLastError = false)
                    }
                } else if (!parakeetDownloaded) {
                    lastParakeetLoadError = null
                }
                ensureAuxiliaryModelsLocked(
                    activeSettings = snapshot,
                    warmUp = !busyWithDictation && !memReport.isAnyMemoryTight,
                    preloadLlmIfCoResident = !busyWithDictation && !memReport.isAnyMemoryTight
                )
                appliedSettingsSnapshot = snapshot
                if (!busyWithDictation) {
                    resetIdleEvictionTimerLocked()
                }
                val ready = parakeetUltraRecognizer != null
                val loadFailed = parakeetDownloaded && !ready
                updateStatusSnapshot(
                    activeSettings = snapshot,
                    phaseOverride = when {
                        ready -> PipelinePhase.READY
                        loadFailed -> PipelinePhase.ERROR
                        else -> PipelinePhase.UNINITIALIZED
                    },
                    messageOverride = when {
                        ready -> readyStatusMessageLocked(snapshot)
                        loadFailed ->
                            "Parakeet Ultra (${activeVariant.shortLabel}) failed: ${lastParakeetLoadError ?: "Unable to initialize"}"
                        else -> standbyStatusMessageLocked(snapshot)
                    }
                )
                return@withLock
            }
            if (parakeetUltraRecognizer != null) {
                closeParakeetUltraLocked()
            }
            if (snapshot.cohereTranscribeModeEnabled) {
                val activeVariant = snapshot.cohereTranscribeVariant
                if (!accelChanged && selectionUnchanged && areEnabledModelsReadyOrStandbyLocked(snapshot)) {
                    appliedSettingsSnapshot = snapshot
                    val currentGemma = gemmaProcessor
                    if (snapshot.isLocalLlmEnabled && currentGemma != null && loadedLlmChoice == snapshot.selectedLlmModel) {
                        val mem = evaluateMemoryPressure()
                        if (mem.canPrewarmLlmPromptCache(snapshot.selectedLlmModel)) {
                            currentGemma.prewarmSystemPrompt(
                                preset = snapshot.gemmaPromptPreset,
                                customPrompt = snapshot.gemmaCustomPrompt,
                                customVocabulary = snapshot.customVocabulary,
                                disableThinking = snapshot.gemmaDisableThinking,
                                adaptiveThinking = snapshot.gemmaAdaptiveThinking,
                                thinkingEffort = snapshot.localThinkingEffort
                            )
                        } else {
                            currentGemma.evictCachedSystemPrompt()
                        }
                    }
                    val ready = cohereTranscribeRecognizer != null
                    updateStatusSnapshot(
                        activeSettings = snapshot,
                        phaseOverride = if (ready) PipelinePhase.READY else PipelinePhase.UNINITIALIZED,
                        messageOverride = if (ready) readyStatusMessageLocked(snapshot) else standbyStatusMessageLocked(snapshot)
                    )
                    resetIdleEvictionTimerLocked()
                    return@withLock
                }
                applyHardwareAcceleratorSettingsLocked(snapshot.hardwareAccelerator, memReport.isAnyMemoryTight)
                if (!snapshot.usesEarLanguageId || snapshot.isEffectiveRemoteEarActive) {
                    closeEarLocked()
                }
                closePunctLocked()
                closeAllSttExceptLocked(SttEngine.COHERE_TRANSCRIBE_2_NANO)
                if (accelChanged || (loadedCohereVariant != null && loadedCohereVariant != activeVariant)) {
                    closeCohereTranscribeLocked()
                }
                val cohereDownloaded = DesertAntModelStorage.isCohereVariantDownloaded(
                    appContext,
                    activeVariant
                )
                if (cohereDownloaded && cohereTranscribeRecognizer == null) {
                    if ((gemmaProcessor != null || cleanupTaggerProcessor != null) &&
                        (memReport.isAnyMemoryTight || memReport.systemAvailMb < 1_600L)
                    ) {
                        closeAllLlmLocked()
                        System.gc()
                    }
                    updateStatusSnapshot(
                        activeSettings = snapshot,
                        phaseOverride = PipelinePhase.LOADING,
                        messageOverride = "Loading Cohere Transcribe 2 Nano (${activeVariant.shortLabel})..."
                    )
                    try {
                        ensureCohereTranscribeLocked(snapshot)
                    } catch (t: Throwable) {
                        lastCohereLoadError = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
                        DebugLogManager.logError(TAG, "reloadSettings Cohere Transcribe 2 Nano load failed", t)
                        closeCohereTranscribeLocked(clearLastError = false)
                    }
                } else if (!cohereDownloaded) {
                    lastCohereLoadError = null
                }
                ensureAuxiliaryModelsLocked(
                    activeSettings = snapshot,
                    warmUp = !busyWithDictation && !memReport.isAnyMemoryTight,
                    preloadLlmIfCoResident = !busyWithDictation && !memReport.isAnyMemoryTight
                )
                appliedSettingsSnapshot = snapshot
                if (!busyWithDictation) {
                    resetIdleEvictionTimerLocked()
                }
                val ready = cohereTranscribeRecognizer != null
                val loadFailed = cohereDownloaded && !ready
                updateStatusSnapshot(
                    activeSettings = snapshot,
                    phaseOverride = when {
                        ready -> PipelinePhase.READY
                        loadFailed -> PipelinePhase.ERROR
                        else -> PipelinePhase.UNINITIALIZED
                    },
                    messageOverride = when {
                        ready -> readyStatusMessageLocked(snapshot)
                        loadFailed ->
                            "Cohere Transcribe 2 Nano (${activeVariant.shortLabel}) failed: ${lastCohereLoadError ?: "Unable to initialize"}"
                        else -> standbyStatusMessageLocked(snapshot)
                    }
                )
                return@withLock
            }
            if (cohereTranscribeRecognizer != null) {
                closeCohereTranscribeLocked()
            }
            if (snapshot.parakeetReduxModeEnabled) {
                if (!accelChanged && selectionUnchanged && areEnabledModelsReadyOrStandbyLocked(snapshot)) {
                    appliedSettingsSnapshot = snapshot
                    val currentGemma = gemmaProcessor
                    if (snapshot.isLocalLlmEnabled && currentGemma != null && loadedLlmChoice == snapshot.selectedLlmModel) {
                        val mem = evaluateMemoryPressure()
                        if (mem.canPrewarmLlmPromptCache(snapshot.selectedLlmModel)) {
                            currentGemma.prewarmSystemPrompt(
                                preset = snapshot.gemmaPromptPreset,
                                customPrompt = snapshot.gemmaCustomPrompt,
                                customVocabulary = snapshot.customVocabulary,
                                disableThinking = snapshot.gemmaDisableThinking,
                                adaptiveThinking = snapshot.gemmaAdaptiveThinking,
                                thinkingEffort = snapshot.localThinkingEffort
                            )
                        } else {
                            currentGemma.evictCachedSystemPrompt()
                        }
                    }
                    val ready = parakeetReduxRecognizer != null
                    updateStatusSnapshot(
                        activeSettings = snapshot,
                        phaseOverride = if (ready) PipelinePhase.READY else PipelinePhase.UNINITIALIZED,
                        messageOverride = if (ready) readyStatusMessageLocked(snapshot) else standbyStatusMessageLocked(snapshot)
                    )
                    resetIdleEvictionTimerLocked()
                    return@withLock
                }
                applyHardwareAcceleratorSettingsLocked(snapshot.hardwareAccelerator, memReport.isAnyMemoryTight)
                closeEarLocked()
                closeAllSttExceptLocked(SttEngine.PARAKEET_REDUX)
                if (accelChanged && parakeetReduxRecognizer != null) {
                    closeParakeetReduxLocked()
                }
                val reduxDownloaded = DesertAntModelStorage.isModelDownloaded(
                    appContext,
                    DesertAntModel.PARAKEET_REDUX
                )
                if (reduxDownloaded && parakeetReduxRecognizer == null) {
                    if ((gemmaProcessor != null || cleanupTaggerProcessor != null) &&
                        (memReport.isAnyMemoryTight || memReport.systemAvailMb < 1_600L)
                    ) {
                        closeAllLlmLocked()
                        System.gc()
                    }
                    updateStatusSnapshot(
                        activeSettings = snapshot,
                        phaseOverride = PipelinePhase.LOADING,
                        messageOverride = "Loading Parakeet Redux (Low RAM)..."
                    )
                    try {
                        ensureParakeetReduxLocked(snapshot)
                    } catch (t: Throwable) {
                        lastParakeetReduxLoadError = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
                        DebugLogManager.logError(TAG, "reloadSettings Parakeet Redux load failed", t)
                        closeParakeetReduxLocked(clearLastError = false)
                    }
                } else if (!reduxDownloaded) {
                    lastParakeetReduxLoadError = null
                }
                ensureAuxiliaryModelsLocked(
                    activeSettings = snapshot,
                    warmUp = !busyWithDictation && !memReport.isAnyMemoryTight,
                    preloadLlmIfCoResident = !busyWithDictation && !memReport.isAnyMemoryTight
                )
                appliedSettingsSnapshot = snapshot
                if (!busyWithDictation) {
                    resetIdleEvictionTimerLocked()
                }
                val ready = parakeetReduxRecognizer != null
                val loadFailed = reduxDownloaded && !ready
                updateStatusSnapshot(
                    activeSettings = snapshot,
                    phaseOverride = when {
                        ready -> PipelinePhase.READY
                        loadFailed -> PipelinePhase.ERROR
                        else -> PipelinePhase.UNINITIALIZED
                    },
                    messageOverride = when {
                        ready -> readyStatusMessageLocked(snapshot)
                        loadFailed ->
                            "Parakeet Redux failed: ${lastParakeetReduxLoadError ?: "Unable to initialize"}"
                        else -> standbyStatusMessageLocked(snapshot)
                    }
                )
                return@withLock
            }
            if (parakeetReduxRecognizer != null) {
                closeParakeetReduxLocked()
            }
            val reloadActiveEngine = snapshot.activeSttEngine
            if (reloadActiveEngine != SttEngine.VOZ_EAR) {
                if (!accelChanged && selectionUnchanged && areEnabledModelsReadyOrStandbyLocked(snapshot)) {
                    appliedSettingsSnapshot = snapshot
                    val currentGemma = gemmaProcessor
                    if (snapshot.isLocalLlmEnabled && currentGemma != null && loadedLlmChoice == snapshot.selectedLlmModel) {
                        val mem = evaluateMemoryPressure()
                        if (mem.canPrewarmLlmPromptCache(snapshot.selectedLlmModel)) {
                            currentGemma.prewarmSystemPrompt(
                                preset = snapshot.gemmaPromptPreset,
                                customPrompt = snapshot.gemmaCustomPrompt,
                                customVocabulary = snapshot.customVocabulary,
                                disableThinking = snapshot.gemmaDisableThinking,
                                adaptiveThinking = snapshot.gemmaAdaptiveThinking,
                                thinkingEffort = snapshot.localThinkingEffort
                            )
                        } else {
                            currentGemma.evictCachedSystemPrompt()
                        }
                    }
                    val ready = isSttReadyForEngineLocked(snapshot)
                    updateStatusSnapshot(
                        activeSettings = snapshot,
                        phaseOverride = if (ready) PipelinePhase.READY else PipelinePhase.UNINITIALIZED,
                        messageOverride = if (ready) readyStatusMessageLocked(snapshot) else standbyStatusMessageLocked(snapshot)
                    )
                    resetIdleEvictionTimerLocked()
                    return@withLock
                }
                applyHardwareAcceleratorSettingsLocked(snapshot.hardwareAccelerator, memReport.isAnyMemoryTight)
                if (!snapshot.usesEarLanguageId || snapshot.isEffectiveRemoteEarActive) {
                    closeEarLocked()
                }
                closePunctLocked()
                closeAllSttExceptLocked(reloadActiveEngine)
                if (accelChanged || !isSttReadyForEngineLocked(snapshot)) {
                    closeAllSttExceptLocked(null)
                }
                if (accelChanged || !snapshot.isLocalLlmEnabled) {
                    closeAllLlmLocked()
                }
                val activeLabel = activeEngineDisplayLabel(snapshot)
                val downloaded = isActiveSttDownloadedLocked(snapshot)
                if (downloaded && !isSttReadyForEngineLocked(snapshot)) {
                    if ((gemmaProcessor != null || cleanupTaggerProcessor != null) &&
                        (memReport.isAnyMemoryTight || memReport.systemAvailMb < 1_600L)
                    ) {
                        closeAllLlmLocked()
                        System.gc()
                    }
                    updateStatusSnapshot(
                        activeSettings = snapshot,
                        phaseOverride = PipelinePhase.LOADING,
                        messageOverride = "Loading $activeLabel..."
                    )
                    ensureActiveSttLocked(snapshot, warmUp = false)
                }
                ensureAuxiliaryModelsLocked(
                    activeSettings = snapshot,
                    warmUp = !busyWithDictation && !memReport.isAnyMemoryTight,
                    preloadLlmIfCoResident = !busyWithDictation && !memReport.isAnyMemoryTight
                )
                appliedSettingsSnapshot = snapshot
                if (!busyWithDictation) {
                    resetIdleEvictionTimerLocked()
                }
                val ready = isSttReadyForEngineLocked(snapshot)
                val loadFailed = downloaded && !ready
                updateStatusSnapshot(
                    activeSettings = snapshot,
                    phaseOverride = when {
                        ready -> PipelinePhase.READY
                        loadFailed -> PipelinePhase.ERROR
                        else -> PipelinePhase.UNINITIALIZED
                    },
                    messageOverride = when {
                        ready -> readyStatusMessageLocked(snapshot)
                        loadFailed -> "$activeLabel failed: ${activeSttLoadErrorLocked(snapshot) ?: "Unable to initialize"}"
                        else -> standbyStatusMessageLocked(snapshot)
                    }
                )
                return@withLock
            }
            closeAllSttExceptLocked(SttEngine.VOZ_EAR)

            if (!accelChanged &&
                selectionUnchanged &&
                (snapshot.isRemoteVozActive || (isLocalVozLoadedLocked() && loadedVozVariant == snapshot.vozVariant)) &&
                areEnabledModelsReadyOrStandbyLocked(snapshot)
            ) {
                appliedSettingsSnapshot = snapshot
                val currentGemma = gemmaProcessor
                if (snapshot.isLocalLlmEnabled && currentGemma != null && loadedLlmChoice == snapshot.selectedLlmModel) {
                    val mem = evaluateMemoryPressure()
                    if (mem.canPrewarmLlmPromptCache(snapshot.selectedLlmModel)) {
                        currentGemma.prewarmSystemPrompt(
                            preset = snapshot.gemmaPromptPreset,
                            customPrompt = snapshot.gemmaCustomPrompt,
                            customVocabulary = snapshot.customVocabulary,
                            disableThinking = snapshot.gemmaDisableThinking,
                            adaptiveThinking = snapshot.gemmaAdaptiveThinking,
                            thinkingEffort = snapshot.localThinkingEffort
                        )
                    } else {
                        currentGemma.evictCachedSystemPrompt()
                    }
                }
                val msg = readyStatusMessageLocked(snapshot)
                updateStatusSnapshot(
                    activeSettings = snapshot,
                    phaseOverride = PipelinePhase.READY,
                    messageOverride = msg
                )
                resetIdleEvictionTimerLocked()
                return@withLock
            }

            applyHardwareAcceleratorSettingsLocked(snapshot.hardwareAccelerator, memReport.isAnyMemoryTight)

            if (accelChanged) {
                Log.i(TAG, "Hardware accelerator changed to ${snapshot.hardwareAccelerator.displayName}; reloading sessions.")
                DebugLogManager.logInfo(
                    TAG,
                    "Hardware accelerator changed to ${snapshot.hardwareAccelerator.id}; closing active sessions",
                    includeMemory = true
                )
                closeEarLocked()
                closePunctLocked()
                closeAllLlmLocked()
                closeVozLocked()
                System.gc()
            } else {
                if (snapshot.remoteVozEnabled && isLocalVozLoadedLocked()) {
                    closeVozLocked()
                } else if (loadedVozVariant != null && loadedVozVariant != snapshot.vozVariant) {
                    closeVozLocked()
                }
                if (!snapshot.earEnabled || snapshot.remoteEarEnabled) closeEarLocked()
                if (!snapshot.punctEnabled ||
                    isActiveLlmReadyOnDisk(snapshot) ||
                    snapshot.isOpenAiApiEnabled ||
                    (loadedPunctModel != null && loadedPunctModel != snapshot.selectedPunctModel)
                ) {
                    closePunctLocked()
                }
                val shouldCloseLocalLlm = !snapshot.isLocalLlmEnabled ||
                    (snapshot.selectedLlmModel == LlmModelChoice.CLEANUP_TAGGER_V3_1 && gemmaProcessor != null) ||
                    (snapshot.selectedLlmModel != LlmModelChoice.CLEANUP_TAGGER_V3_1 && cleanupTaggerProcessor != null) ||
                    (loadedLlmChoice != null && loadedLlmChoice != snapshot.selectedLlmModel)
                if (shouldCloseLocalLlm && (gemmaProcessor != null || cleanupTaggerProcessor != null)) {
                    closeAllLlmLocked()
                    System.gc()
                }
            }

            updateStatusSnapshot(
                activeSettings = snapshot,
                phaseOverride = PipelinePhase.LOADING,
                messageOverride = "Updating model pipeline..."
            )

            val vozReady = if (snapshot.isRemoteVozActive) {
                true
            } else {
                ensureVozLocked(snapshot, warmUp = !busyWithDictation)
            }
            ensureAuxiliaryModelsLocked(
                activeSettings = snapshot,
                warmUp = !busyWithDictation && !memReport.isAnyMemoryTight,
                preloadLlmIfCoResident = false
            )
            appliedSettingsSnapshot = snapshot
            if (!busyWithDictation) {
                resetIdleEvictionTimerLocked()
            }

            val phase = if (vozReady) PipelinePhase.READY else PipelinePhase.UNINITIALIZED
            val msg = if (vozReady) {
                readyStatusMessageLocked(snapshot)
            } else {
                standbyStatusMessageLocked(snapshot)
            }
            updateStatusSnapshot(
                activeSettings = snapshot,
                phaseOverride = phase,
                messageOverride = msg
            )
            DebugLogManager.logInfo(TAG, "reloadSettings finished • $msg", includeMemory = true)
        }
    }

    /**
     * Executes the Desert Ant audio pipeline on 16 kHz mono PCM [samples] in-memory.
     *
     * Key Stability & Anti-OOM Mechanisms:
     * 1. Trims leading/trailing dead air before touching any native buffers.
     * 2. Runs `Ear` language identification once on a short `<= 5.5s` speech slice.
     * 3. Conditions PCM audio (DC offset removal + trailing-word prosodic leveling) with zero native RAM.
     * 4. Splits long recordings at natural silence valleys into bounded chunks (`<= 20s` normal,
     *    `<= 14s` low memory) so `Voz` never exceeds JVM or native RAM limits.
     */
    suspend fun transcribe(
        samples: FloatArray,
        onStageProgress: ((String) -> Unit)? = null,
        onProgress: ((ProcessingProgress) -> Unit)? = null,
        languageHint: String? = null,
        onLanguageResolved: ((String) -> Unit)? = null,
        applyPostProcessing: Boolean = true,
        keepModelsWarmForSession: Boolean = false
    ): String = transcribeDetailed(
        samples = samples,
        sessionStartSample = 0L,
        nominalCutSampleBefore = null,
        cutKindBefore = null,
        onStageProgress = onStageProgress,
        onProgress = onProgress,
        languageHint = languageHint,
        onLanguageResolved = onLanguageResolved,
        applyPostProcessing = applyPostProcessing,
        keepModelsWarmForSession = keepModelsWarmForSession
    ).normalizedText

    /**
     * Timestamp-preserving transcription entry point used by both single-call [transcribe] and
     * [StreamingDictationSession]. Projects every `Voz` word timestamp into 1-sample-exact global
     * session coordinates (`[sessionStartSample, sessionStartSample + samples.size)`) across silence
     * trimming, Conformer runway padding, and valley-overlap sub-chunks.
     */
    suspend fun transcribeDetailed(
        samples: FloatArray,
        sessionStartSample: Long = 0L,
        nominalCutSampleBefore: Long? = null,
        cutKindBefore: CutKind? = null,
        onStageProgress: ((String) -> Unit)? = null,
        onProgress: ((ProcessingProgress) -> Unit)? = null,
        languageHint: String? = null,
        onLanguageResolved: ((String) -> Unit)? = null,
        applyPostProcessing: Boolean = true,
        keepModelsWarmForSession: Boolean = false
    ): ChunkTranscriptionSegment = withContext(Dispatchers.Default) {
        val outerChunkStartSec = sessionStartSample.toDouble() / SAMPLE_RATE_HZ
        val outerChunkEndSec = (sessionStartSample + samples.size.toLong()).toDouble() / SAMPLE_RATE_HZ
        val outerNominalCutSec = nominalCutSampleBefore?.let { it.toDouble() / SAMPLE_RATE_HZ }

        if (samples.isEmpty()) {
            return@withContext ChunkTranscriptionSegment(
                normalizedText = "",
                words = emptyList(),
                chunkStartSec = outerChunkStartSec,
                chunkEndSec = outerChunkEndSec,
                nominalCutBeforeSec = outerNominalCutSec,
                cutKindBefore = cutKindBefore
            )
        }

        // Fast silence trim before acquiring native sessions (uses a whisper-sensitive 0.0018f floor and 500 ms
        // margin so soft trailing fricatives/plosives at the end of a dictation are never clipped).
        val trimResult = trimLeadingAndTrailingSilenceWithOffset(
            samples = samples,
            threshold = 0.0018f,
            padSamples = 8_000
        )
        var trimmedSamplesRef: FloatArray? = trimResult.samples
        val trimmedOriginSample = sessionStartSample + trimResult.leadingTrimmedSamples.toLong()
        val initialTrimmed = trimmedSamplesRef
        if (initialTrimmed == null || initialTrimmed.isEmpty()) {
            return@withContext ChunkTranscriptionSegment(
                normalizedText = "",
                words = emptyList(),
                chunkStartSec = outerChunkStartSec,
                chunkEndSec = outerChunkEndSec,
                nominalCutBeforeSec = outerNominalCutSec,
                cutKindBefore = cutKindBefore
            )
        }

        val audioDurationMs = ((initialTrimmed.size.toDouble() / SAMPLE_RATE_HZ) * 1000.0).roundToLong()

        pendingInferenceRequests.incrementAndGet()
        try {
            pipelineMutex.withLock {
                idleEvictionJob?.cancel()
                idleEvictionJob = null
                llmIdleEvictionJob?.cancel()
                llmIdleEvictionJob = null
                promptPrewarmJob?.cancel()
                promptPrewarmJob = null
                postProcOverlapJob?.cancel()
                postProcOverlapJob = null
                isTranscribing = true
                val inferenceStartMs = SystemClock.elapsedRealtime()
            try {
                if (startupPrepJob.isActive) {
                    startupPrepJob.join()
                }
                var activeSettings = settings
                val initialMem = evaluateMemoryPressure()
                applyHardwareAcceleratorSettingsLocked(
                    activeSettings.hardwareAccelerator,
                    initialMem.isAnyMemoryTight
                )

                val dynamicStageRelease = shouldStageAuxiliaryModelsDynamically(activeSettings, initialMem)
                // User-configurable chunk limit (default 18 s). With chunking switched off only the 60 s safety
                // ceiling applies; low-memory devices are always additionally capped to protect the native models.
                val chunkSettings = DictationChunkSettings.load(appContext)
                val maxChunkSamples = when {
                    initialMem.isAnyMemoryTight ||
                        (activeSettings.parakeetReduxModeEnabled && initialMem.systemTotalMb <= 4_500L) ->
                        min(chunkSettings.effectiveMaxChunkSamples, LOW_MEM_MAX_CHUNK_SAMPLES)
                    activeSettings.parakeetReduxModeEnabled ->
                        min(chunkSettings.effectiveMaxChunkSamples, DEFAULT_MAX_CHUNK_SAMPLES)
                    else ->
                        chunkSettings.effectiveMaxChunkSamples
                }
                val minChunkSamples = if (initialMem.isAnyMemoryTight) {
                    min(chunkSettings.effectiveOfflineMinChunkSamples, LOW_MEM_MIN_CHUNK_SAMPLES)
                } else {
                    chunkSettings.effectiveOfflineMinChunkSamples
                }

                val chunkRanges = computeSmartChunkRanges(
                    samples = initialTrimmed,
                    maxChunkSamples = maxChunkSamples,
                    minChunkSamples = minChunkSamples,
                    silenceThreshold = chunkSettings.silenceThreshold,
                    overlapSamplesOnValleyCut = FORCED_CUT_OVERLAP_SAMPLES
                )
                val totalChunks = chunkRanges.size

                DebugLogManager.logInfo(
                    TAG,
                    "transcribe() start • raw=${samples.size}, trimmed=${initialTrimmed.size} (${audioDurationMs}ms), " +
                        "chunks=$totalChunks, criticalStaging=$dynamicStageRelease, " +
                        "jvmFree=${initialMem.jvmFreeHeadroomMb}MB, sysAvail=${initialMem.systemAvailMb}MB",
                    includeMemory = true
                )

                val activeEngine = activeSettings.activeSttEngine
                if (!isActiveSttDownloadedRaw(activeSettings)) {
                    val recovered = recoverActiveSttVariantIfNeeded(activeSettings)
                    if (isActiveSttDownloadedRaw(recovered)) {
                        activeSettings = recovered
                    }
                }
                if (!isActiveSttDownloadedRaw(activeSettings)) {
                    if (activeEngine == SttEngine.VOZ_EAR && activeSettings.remoteVozEnabled) {
                        throw IllegalStateException("Remote Voz endpoint is not configured in Settings.")
                    } else {
                        throw IllegalStateException("${activeEngineDisplayLabel(activeSettings)} speech model is not downloaded.")
                    }
                }

                // =========================================================================
                // Stage 1: Spoken Language Identification (`Ear`)
                // =========================================================================
                val firstRange = chunkRanges.first()
                val firstChunkEnd = min(firstRange.endExclusive, firstRange.start + MAX_EAR_WINDOW_SAMPLES)
                val resolvedOutcome = when {
                    activeEngine == SttEngine.COHERE_TRANSCRIBE_2_NANO ->
                        ResolvedLanguageOutcome(activeSettings.cohereLanguage, confidentDetection = true)
                    activeEngine == SttEngine.CANARY_1B_V2 ->
                        if (activeSettings.canaryAutoLanguage) {
                            val validHint = languageHint?.takeIf { it in CANARY_SUPPORTED_LANGUAGES }
                            if (validHint != null) {
                                ResolvedLanguageOutcome(validHint, confidentDetection = true)
                            } else {
                                val canaryEarCap = if (initialMem.isJvmHeapTight) {
                                    TIGHT_HEAP_EAR_WINDOW_SAMPLES
                                } else {
                                    MAX_EAR_WINDOW_SAMPLES_CANARY
                                }
                                val earEnd = min(initialTrimmed.size, canaryEarCap)
                                val earSlice = if (earEnd == initialTrimmed.size) {
                                    initialTrimmed
                                } else {
                                    initialTrimmed.copyOfRange(0, earEnd)
                                }
                                resolveLanguageLocked(
                                    samples = earSlice,
                                    activeSettings = activeSettings,
                                    onStageProgress = onStageProgress,
                                    onProgress = onProgress
                                )
                            }
                        } else {
                            ResolvedLanguageOutcome(
                                activeSettings.preferredLanguage.takeIf { it in CANARY_SUPPORTED_LANGUAGES } ?: "en",
                                confidentDetection = true
                            )
                        }
                    activeEngine.whisperFamily != null ->
                        ResolvedLanguageOutcome(activeSettings.whisperLanguage, confidentDetection = true)
                    else -> {
                        val validHint = languageHint?.takeIf { it in Voz.supportedLanguages }
                        if (validHint != null) {
                            ResolvedLanguageOutcome(validHint, confidentDetection = true)
                        } else {
                            val earSlice = if (firstRange.start == 0 && firstChunkEnd == initialTrimmed.size) {
                                initialTrimmed
                            } else {
                                initialTrimmed.copyOfRange(firstRange.start, firstChunkEnd)
                            }
                            resolveLanguageLocked(
                                samples = earSlice,
                                activeSettings = activeSettings,
                                onStageProgress = onStageProgress,
                                onProgress = onProgress
                            )
                        }
                    }
                }
                val resolvedLanguage = resolvedOutcome.language
                if (activeEngine != SttEngine.CANARY_1B_V2 ||
                    !activeSettings.canaryAutoLanguage ||
                    resolvedOutcome.confidentDetection
                ) {
                    onLanguageResolved?.invoke(resolvedLanguage)
                }
                if (dynamicStageRelease && ear != null) {
                    DebugLogManager.logInfo(TAG, "Critical memory staging: releasing Ear session before heavy stages")
                    closeEarLocked()
                }

                // =========================================================================
                // Stage 2..3: Process each bounded audio chunk sequentially (lazy slicing)
                // =========================================================================
                val segmentResults = ArrayList<ChunkTranscriptionSegment>(totalChunks)

                for ((chunkIdx, range) in chunkRanges.withIndex()) {
                    val sourceSamples = trimmedSamplesRef ?: break
                    val rawChunk = if (range.start == 0 && range.endExclusive == sourceSamples.size) {
                        sourceSamples
                    } else {
                        sourceSamples.copyOfRange(range.start, range.endExclusive)
                    }
                    if (chunkIdx == totalChunks - 1) {
                        // Drop outer reference to the full trimmed audio buffer as soon as the final chunk is sliced
                        trimmedSamplesRef = null
                    }

                    val chunkNumber = chunkIdx + 1
                    val chunkSuffix = if (totalChunks > 1) " ($chunkNumber/$totalChunks)" else ""
                    val langDetail = when {
                        activeEngine == SttEngine.COHERE_TRANSCRIBE_2_NANO && activeSettings.cohereAutoLanguage -> "AUTO"
                        activeEngine == SttEngine.CANARY_1B_V2 &&
                            !activeSettings.canaryTargetLanguage.isNullOrBlank() &&
                            !activeSettings.canaryTargetLanguage.equals(resolvedLanguage, ignoreCase = true) ->
                            "${resolvedLanguage.uppercase(Locale.ROOT)}→${activeSettings.canaryTargetLanguage.uppercase(Locale.ROOT)}"
                        activeEngine.whisperFamily != null && activeSettings.whisperAutoLanguage -> "AUTO"
                        else -> resolvedLanguage.uppercase(Locale.ROOT)
                    }
                    // Full Parakeet TDT Conformer padding (320 ms lead + 640 ms tail + 1.60 s minimum) ensures
                    // 8 frames of TDT right-context lookahead and full 31-frame depthwise conv support so final
                    // words and short 1–2 word utterances are never withheld or truncated.
                    val preparedInfo = prepareChunkForInferenceWithOffset(
                        samples = rawChunk,
                        minLeadSilencePadSamples = 5_120,
                        minTailSilencePadSamples = 10_240,
                        minTotalSamples = 25_600,
                        edgeFadeSamples = 160,
                        silenceThreshold = 0.0018f
                    )
                    val preparedChunk = preparedInfo.samples
                    val conditionedChunk = conditionAudioWhenClearDisabled(
                        samples = preparedChunk,
                        inPlace = preparedChunk !== rawChunk && preparedChunk !== samples
                    )

                    // Stage 2: Multilingual Speech-to-Text
                    if (activeEngine == SttEngine.PARAKEET_ULTRA) {
                        val activeVariant = activeSettings.parakeetUltraVariant
                        ensureMemoryHeadroomForFfiLocked(conditionedChunk.size)
                        if (parakeetUltraRecognizer == null || loadedParakeetVariant != activeVariant) {
                            updateSingleModelStateLocked(
                                activeSettings = activeSettings,
                                model = DesertAntModel.PARAKEET_ULTRA,
                                state = ModelLoadState.LOADING,
                                message = "Loading Parakeet Ultra (${activeVariant.shortLabel})..."
                            )
                            onStageProgress?.invoke("Loading Parakeet Ultra...")
                            onProgress?.invoke(
                                ProcessingProgress(
                                    label = "Loading Parakeet",
                                    detail = activeVariant.shortLabel,
                                    stage = ProcessingStageKind.LOADING_MODEL,
                                    chunkCurrent = if (totalChunks > 1) chunkNumber else null,
                                    chunkTotal = if (totalChunks > 1) totalChunks else null
                                )
                            )
                            if (!ensureParakeetUltraLocked(activeSettings)) {
                                val errDetail = lastParakeetLoadError?.let { ": $it" } ?: "."
                                throw IllegalStateException(
                                    "Failed to load Parakeet Ultra (${activeVariant.shortLabel})$errDetail"
                                )
                            }
                        }
                        setModelActiveStatusLocked(
                            activeSettings,
                            DesertAntModel.PARAKEET_ULTRA,
                            "Transcribing with Parakeet Ultra (${activeVariant.shortLabel})$chunkSuffix..."
                        )
                        onStageProgress?.invoke("Parakeet Ultra ($langDetail)$chunkSuffix")
                        onProgress?.invoke(
                            ProcessingProgress(
                                label = "Transcribing",
                                detail = "${activeVariant.shortLabel} · $langDetail",
                                stage = ProcessingStageKind.TRANSCRIBING,
                                chunkCurrent = if (totalChunks > 1) chunkNumber else null,
                                chunkTotal = if (totalChunks > 1) totalChunks else null
                            )
                        )
                        DebugLogManager.logMemorySnapshot("Before ParakeetUltra.transcribe (${activeVariant.shortLabel})$chunkSuffix")
                    } else if (activeEngine == SttEngine.COHERE_TRANSCRIBE_2_NANO) {
                        val activeVariant = activeSettings.cohereTranscribeVariant
                        ensureMemoryHeadroomForFfiLocked(conditionedChunk.size)
                        if (cohereTranscribeRecognizer == null || loadedCohereVariant != activeVariant) {
                            updateSingleModelStateLocked(
                                activeSettings = activeSettings,
                                model = DesertAntModel.COHERE_TRANSCRIBE_2_NANO,
                                state = ModelLoadState.LOADING,
                                message = "Loading Cohere Transcribe 2 Nano (${activeVariant.shortLabel})..."
                            )
                            onStageProgress?.invoke("Loading Transcribe 2...")
                            onProgress?.invoke(
                                ProcessingProgress(
                                    label = "Loading Transcribe 2",
                                    detail = activeVariant.shortLabel,
                                    stage = ProcessingStageKind.LOADING_MODEL,
                                    chunkCurrent = if (totalChunks > 1) chunkNumber else null,
                                    chunkTotal = if (totalChunks > 1) totalChunks else null
                                )
                            )
                            if (!ensureCohereTranscribeLocked(activeSettings)) {
                                val errDetail = lastCohereLoadError?.let { ": $it" } ?: "."
                                throw IllegalStateException(
                                    "Failed to load Cohere Transcribe 2 Nano (${activeVariant.shortLabel})$errDetail"
                                )
                            }
                        }
                        setModelActiveStatusLocked(
                            activeSettings,
                            DesertAntModel.COHERE_TRANSCRIBE_2_NANO,
                            "Transcribing with Cohere Transcribe 2 Nano (${activeVariant.shortLabel})$chunkSuffix..."
                        )
                        onStageProgress?.invoke("Cohere Transcribe 2 ($langDetail)$chunkSuffix")
                        onProgress?.invoke(
                            ProcessingProgress(
                                label = "Transcribing",
                                detail = "${activeVariant.shortLabel} · $langDetail",
                                stage = ProcessingStageKind.TRANSCRIBING,
                                chunkCurrent = if (totalChunks > 1) chunkNumber else null,
                                chunkTotal = if (totalChunks > 1) totalChunks else null
                            )
                        )
                        DebugLogManager.logMemorySnapshot("Before CohereTranscribe.transcribe (${activeVariant.shortLabel})$chunkSuffix")
                    } else if (activeEngine == SttEngine.PARAKEET_REDUX) {
                        ensureMemoryHeadroomForFfiLocked(conditionedChunk.size)
                        if (parakeetReduxRecognizer == null) {
                            updateSingleModelStateLocked(
                                activeSettings = activeSettings,
                                model = DesertAntModel.PARAKEET_REDUX,
                                state = ModelLoadState.LOADING,
                                message = "Loading Parakeet Redux (Low RAM)..."
                            )
                            onStageProgress?.invoke("Loading Redux...")
                            onProgress?.invoke(
                                ProcessingProgress(
                                    label = "Loading Redux",
                                    detail = "W2A8",
                                    stage = ProcessingStageKind.LOADING_MODEL,
                                    chunkCurrent = if (totalChunks > 1) chunkNumber else null,
                                    chunkTotal = if (totalChunks > 1) totalChunks else null
                                )
                            )
                            if (!ensureParakeetReduxLocked(activeSettings)) {
                                val errDetail = lastParakeetReduxLoadError?.let { ": $it" } ?: "."
                                throw IllegalStateException("Failed to load Parakeet Redux$errDetail")
                            }
                        }
                        setModelActiveStatusLocked(
                            activeSettings,
                            DesertAntModel.PARAKEET_REDUX,
                            "Transcribing with Parakeet Redux$chunkSuffix..."
                        )
                        onStageProgress?.invoke("Parakeet Redux ($langDetail)$chunkSuffix")
                        onProgress?.invoke(
                            ProcessingProgress(
                                label = "Transcribing",
                                detail = "W2A8 · $langDetail",
                                stage = ProcessingStageKind.TRANSCRIBING,
                                chunkCurrent = if (totalChunks > 1) chunkNumber else null,
                                chunkTotal = if (totalChunks > 1) totalChunks else null
                            )
                        )
                        DebugLogManager.logMemorySnapshot("Before ParakeetRedux.transcribe$chunkSuffix")
                    } else if (activeEngine == SttEngine.PARAKEET_V3) {
                        val activeVariant = activeSettings.parakeetV3Variant
                        ensureMemoryHeadroomForFfiLocked(conditionedChunk.size)
                        if (!isParakeetV3LoadedLocked() || loadedParakeetV3Variant != activeVariant) {
                            updateSingleModelStateLocked(
                                activeSettings = activeSettings,
                                model = DesertAntModel.PARAKEET_V3,
                                state = ModelLoadState.LOADING,
                                message = "Loading Parakeet V3 (${activeVariant.shortLabel})..."
                            )
                            onStageProgress?.invoke("Loading Parakeet V3...")
                            onProgress?.invoke(
                                ProcessingProgress(
                                    label = "Loading Parakeet V3",
                                    detail = activeVariant.shortLabel,
                                    stage = ProcessingStageKind.LOADING_MODEL,
                                    chunkCurrent = if (totalChunks > 1) chunkNumber else null,
                                    chunkTotal = if (totalChunks > 1) totalChunks else null
                                )
                            )
                            if (!ensureParakeetV3Locked(activeSettings)) {
                                val errDetail = lastParakeetV3LoadError?.let { ": $it" } ?: "."
                                throw IllegalStateException(
                                    "Failed to load Parakeet V3 (${activeVariant.shortLabel})$errDetail"
                                )
                            }
                        }
                        setModelActiveStatusLocked(
                            activeSettings,
                            DesertAntModel.PARAKEET_V3,
                            "Transcribing with Parakeet V3 (${activeVariant.shortLabel})$chunkSuffix..."
                        )
                        onStageProgress?.invoke("Parakeet V3 ($langDetail)$chunkSuffix")
                        onProgress?.invoke(
                            ProcessingProgress(
                                label = "Transcribing",
                                detail = "${activeVariant.shortLabel} · $langDetail",
                                stage = ProcessingStageKind.TRANSCRIBING,
                                chunkCurrent = if (totalChunks > 1) chunkNumber else null,
                                chunkTotal = if (totalChunks > 1) totalChunks else null
                            )
                        )
                        DebugLogManager.logMemorySnapshot("Before ParakeetV3.transcribe (${activeVariant.shortLabel})$chunkSuffix")
                    } else if (activeEngine == SttEngine.FLUID_SPEECH_PRO) {
                        val activeVariant = activeSettings.fluidSpeechProVariant
                        val activeMode = activeSettings.fluidSpeechProMode
                        ensureMemoryHeadroomForFfiLocked(conditionedChunk.size)
                        if (fluidSpeechRecognizer == null ||
                            loadedFluidSpeechVariant != activeVariant ||
                            loadedFluidSpeechMode != activeMode
                        ) {
                            updateSingleModelStateLocked(
                                activeSettings = activeSettings,
                                model = DesertAntModel.FLUID_SPEECH_PRO,
                                state = ModelLoadState.LOADING,
                                message = "Loading Fluid Speech Pro (${activeVariant.shortLabel})..."
                            )
                            onStageProgress?.invoke("Loading Fluid Speech...")
                            onProgress?.invoke(
                                ProcessingProgress(
                                    label = "Loading Fluid Speech",
                                    detail = "${activeVariant.shortLabel} · ${activeMode.label}",
                                    stage = ProcessingStageKind.LOADING_MODEL,
                                    chunkCurrent = if (totalChunks > 1) chunkNumber else null,
                                    chunkTotal = if (totalChunks > 1) totalChunks else null
                                )
                            )
                            if (!ensureFluidSpeechLocked(activeSettings)) {
                                val errDetail = lastFluidSpeechLoadError?.let { ": $it" } ?: "."
                                throw IllegalStateException(
                                    "Failed to load Fluid Speech Pro (${activeVariant.shortLabel})$errDetail"
                                )
                            }
                        }
                        setModelActiveStatusLocked(
                            activeSettings,
                            DesertAntModel.FLUID_SPEECH_PRO,
                            "Transcribing with Fluid Speech Pro (${activeVariant.shortLabel} · ${activeMode.label})$chunkSuffix..."
                        )
                        onStageProgress?.invoke("Fluid Speech ($langDetail)$chunkSuffix")
                        onProgress?.invoke(
                            ProcessingProgress(
                                label = "Transcribing",
                                detail = "${activeVariant.shortLabel} · ${activeMode.label}",
                                stage = ProcessingStageKind.TRANSCRIBING,
                                chunkCurrent = if (totalChunks > 1) chunkNumber else null,
                                chunkTotal = if (totalChunks > 1) totalChunks else null
                            )
                        )
                        DebugLogManager.logMemorySnapshot("Before FluidSpeechPro.transcribe (${activeVariant.shortLabel})$chunkSuffix")
                    } else if (activeEngine == SttEngine.CANARY_1B_V2) {
                        ensureMemoryHeadroomForFfiLocked(conditionedChunk.size)
                        if (canary1bV2Recognizer == null) {
                            updateSingleModelStateLocked(
                                activeSettings = activeSettings,
                                model = DesertAntModel.CANARY_1B_V2,
                                state = ModelLoadState.LOADING,
                                message = "Loading Canary 1B v2..."
                            )
                            onStageProgress?.invoke("Loading Canary 1B...")
                            onProgress?.invoke(
                                ProcessingProgress(
                                    label = "Loading Canary 1B",
                                    detail = "INT8",
                                    stage = ProcessingStageKind.LOADING_MODEL,
                                    chunkCurrent = if (totalChunks > 1) chunkNumber else null,
                                    chunkTotal = if (totalChunks > 1) totalChunks else null
                                )
                            )
                            if (!ensureCanary1bV2Locked(activeSettings)) {
                                val errDetail = lastCanaryLoadError?.let { ": $it" } ?: "."
                                throw IllegalStateException("Failed to load Canary 1B v2$errDetail")
                            }
                        }
                        setModelActiveStatusLocked(
                            activeSettings,
                            DesertAntModel.CANARY_1B_V2,
                            "Transcribing with Canary 1B v2 ($langDetail)$chunkSuffix..."
                        )
                        onStageProgress?.invoke("Canary 1B v2 ($langDetail)$chunkSuffix")
                        onProgress?.invoke(
                            ProcessingProgress(
                                label = "Transcribing",
                                detail = "INT8 · $langDetail",
                                stage = ProcessingStageKind.TRANSCRIBING,
                                chunkCurrent = if (totalChunks > 1) chunkNumber else null,
                                chunkTotal = if (totalChunks > 1) totalChunks else null
                            )
                        )
                        DebugLogManager.logMemorySnapshot("Before Canary1bV2.transcribe ($langDetail)$chunkSuffix")
                    } else if (activeEngine.whisperFamily != null) {
                        val wf = activeEngine.whisperFamily!!
                        val activeVariant = activeSettings.activeWhisperVariant(wf)
                        ensureMemoryHeadroomForFfiLocked(conditionedChunk.size)
                        if (!isWhisperLoadedLocked() || loadedWhisperFamily != wf || loadedWhisperVariant != activeVariant) {
                            updateSingleModelStateLocked(
                                activeSettings = activeSettings,
                                model = wf.desertAntModel,
                                state = ModelLoadState.LOADING,
                                message = "Loading ${wf.title} (${activeVariant.shortLabel})..."
                            )
                            onStageProgress?.invoke("Loading ${wf.shortLabel}...")
                            onProgress?.invoke(
                                ProcessingProgress(
                                    label = "Loading ${wf.shortLabel}",
                                    detail = activeVariant.shortLabel,
                                    stage = ProcessingStageKind.LOADING_MODEL,
                                    chunkCurrent = if (totalChunks > 1) chunkNumber else null,
                                    chunkTotal = if (totalChunks > 1) totalChunks else null
                                )
                            )
                            if (!ensureWhisperLocked(activeSettings)) {
                                val errDetail = lastWhisperLoadError?.let { ": $it" } ?: "."
                                throw IllegalStateException(
                                    "Failed to load ${wf.title} (${activeVariant.shortLabel})$errDetail"
                                )
                            }
                        }
                        setModelActiveStatusLocked(
                            activeSettings,
                            wf.desertAntModel,
                            "Transcribing with ${wf.title} (${activeVariant.shortLabel})$chunkSuffix..."
                        )
                        onStageProgress?.invoke("${wf.shortLabel} ($langDetail)$chunkSuffix")
                        onProgress?.invoke(
                            ProcessingProgress(
                                label = "Transcribing",
                                detail = "${activeVariant.shortLabel} · $langDetail",
                                stage = ProcessingStageKind.TRANSCRIBING,
                                chunkCurrent = if (totalChunks > 1) chunkNumber else null,
                                chunkTotal = if (totalChunks > 1) totalChunks else null
                            )
                        )
                        DebugLogManager.logMemorySnapshot("Before ${wf.shortLabel}.transcribe (${activeVariant.shortLabel})$chunkSuffix")
                    } else if (activeSettings.isRemoteVozActive) {
                        setModelActiveStatusLocked(
                            activeSettings,
                            DesertAntModel.VOZ,
                            "Transcribing via Remote Voz ($resolvedLanguage)$chunkSuffix..."
                        )
                        onStageProgress?.invoke("Remote Voz ($resolvedLanguage)$chunkSuffix")
                        onProgress?.invoke(
                            ProcessingProgress(
                                label = "Transcribing",
                                detail = "API · $langDetail",
                                stage = ProcessingStageKind.TRANSCRIBING,
                                chunkCurrent = if (totalChunks > 1) chunkNumber else null,
                                chunkTotal = if (totalChunks > 1) totalChunks else null,
                                isRemoteAi = true
                            )
                        )
                    } else {
                        ensureMemoryHeadroomForFfiLocked(conditionedChunk.size)
                        if (!isLocalVozLoadedLocked() || loadedVozVariant != activeSettings.vozVariant) {
                            updateSingleModelStateLocked(
                                activeSettings = activeSettings,
                                model = DesertAntModel.VOZ,
                                state = ModelLoadState.LOADING,
                                message = "Loading Voz (${activeSettings.vozVariant.shortLabel})..."
                            )
                            onStageProgress?.invoke("Loading Voz...")
                            onProgress?.invoke(
                                ProcessingProgress(
                                    label = "Loading Voz",
                                    detail = langDetail,
                                    stage = ProcessingStageKind.LOADING_MODEL,
                                    chunkCurrent = if (totalChunks > 1) chunkNumber else null,
                                    chunkTotal = if (totalChunks > 1) totalChunks else null
                                )
                            )
                            ensureVozLocked(activeSettings, warmUp = false)
                        }
                        setModelActiveStatusLocked(
                            activeSettings,
                            DesertAntModel.VOZ,
                            "Transcribing with Voz ($resolvedLanguage)$chunkSuffix..."
                        )
                        onStageProgress?.invoke("Voz ($resolvedLanguage)$chunkSuffix")
                        onProgress?.invoke(
                            ProcessingProgress(
                                label = "Transcribing",
                                detail = langDetail,
                                stage = ProcessingStageKind.TRANSCRIBING,
                                chunkCurrent = if (totalChunks > 1) chunkNumber else null,
                                chunkTotal = if (totalChunks > 1) totalChunks else null
                            )
                        )
                        DebugLogManager.logMemorySnapshot("Before Voz.transcribe ($resolvedLanguage)$chunkSuffix")
                    }

                    val transcription = when (activeEngine) {
                        SttEngine.PARAKEET_ULTRA -> runParakeetWithRetryLocked(
                            samples = conditionedChunk,
                            customVocabulary = activeSettings.customVocabulary,
                            activeSettings = activeSettings
                        )
                        SttEngine.COHERE_TRANSCRIBE_2_NANO -> runCohereTranscribeWithRetryLocked(
                            samples = conditionedChunk,
                            activeSettings = activeSettings
                        )
                        SttEngine.PARAKEET_REDUX -> runParakeetReduxWithRetryLocked(
                            samples = conditionedChunk,
                            customVocabulary = activeSettings.customVocabulary,
                            activeSettings = activeSettings
                        )
                        SttEngine.PARAKEET_V3 -> runParakeetV3WithRetryLocked(
                            samples = conditionedChunk,
                            customVocabulary = activeSettings.customVocabulary,
                            activeSettings = activeSettings
                        )
                        SttEngine.FLUID_SPEECH_PRO -> runFluidSpeechWithRetryLocked(
                            samples = conditionedChunk,
                            customVocabulary = activeSettings.customVocabulary,
                            activeSettings = activeSettings
                        )
                        SttEngine.CANARY_1B_V2 -> runCanary1bV2WithRetryLocked(
                            samples = conditionedChunk,
                            sourceLanguage = resolvedLanguage,
                            targetLanguage = activeSettings.canaryTargetLanguage,
                            activeSettings = activeSettings
                        )
                        SttEngine.WHISPER_LARGE_V3_TURBO,
                        SttEngine.WHISPER_LARGE_V3,
                        SttEngine.WHISPER_MEDIUM,
                        SttEngine.WHISPER_SMALL -> runWhisperWithRetryLocked(
                            samples = conditionedChunk,
                            activeSettings = activeSettings
                        )
                        SttEngine.NEMOTRON_3_5_LIVE,
                        SttEngine.VOZ_EAR -> runVozWithRetryLocked(
                            samples = conditionedChunk,
                            language = resolvedLanguage,
                            customVocabulary = activeSettings.customVocabulary,
                            activeSettings = activeSettings
                        )
                    }

                    // Stage 3: Timestamp Projection, Text Normalization & Custom Vocabulary Biasing
                    val rangeStartGlobalSample = trimmedOriginSample + range.start.toLong()
                    val rangeNominalBefore = if (chunkIdx == 0) {
                        nominalCutSampleBefore
                    } else {
                        range.nominalSplitBeforeSample?.let { trimmedOriginSample + it.toLong() }
                    }
                    val rangeCutKindBefore = if (chunkIdx == 0) cutKindBefore else range.cutKindBefore
                    val engineEmitsPhysicalWordTimestamps = when (activeEngine) {
                        SttEngine.COHERE_TRANSCRIBE_2_NANO,
                        SttEngine.CANARY_1B_V2,
                        SttEngine.WHISPER_LARGE_V3_TURBO,
                        SttEngine.WHISPER_LARGE_V3,
                        SttEngine.WHISPER_MEDIUM,
                        SttEngine.WHISPER_SMALL -> false
                        SttEngine.PARAKEET_V3 -> parakeetV3OnnxRecognizer != null
                        SttEngine.VOZ_EAR,
                        SttEngine.PARAKEET_ULTRA,
                        SttEngine.PARAKEET_REDUX,
                        SttEngine.FLUID_SPEECH_PRO,
                        SttEngine.NEMOTRON_3_5_LIVE -> true
                    }
                    val chunkSeg = buildChunkTranscriptionSegment(
                        transcription = transcription,
                        chunkStartSample = rangeStartGlobalSample,
                        rawChunkSampleCount = rawChunk.size,
                        prependedLeadSamples = preparedInfo.prependedLeadSamples,
                        nominalCutSampleBefore = rangeNominalBefore,
                        cutKindBefore = rangeCutKindBefore,
                        customVocabulary = activeSettings.customVocabulary,
                        sampleRateHz = SAMPLE_RATE_HZ,
                        trustWordTimestamps = engineEmitsPhysicalWordTimestamps
                    )
                    if (chunkSeg.normalizedText.isNotBlank()) {
                        segmentResults.add(chunkSeg)
                    }
                }
                trimmedSamplesRef = null

                val mergedResult = mergeTimestampedChunkSegmentsWithTelemetry(
                    segments = segmentResults,
                    language = resolvedLanguage,
                    customVocabulary = activeSettings.customVocabulary
                )
                val stitchedTranscript = mergedResult.text
                if (totalChunks > 1) {
                    val tel = mergedResult.telemetry
                    DebugLogManager.logInfo(
                        TAG,
                        "Chunk timestamp merge • chunks=$totalChunks, nonBlank=${tel.totalSegments}, " +
                            "anchorJoins=${tel.anchorAlignedJoins}, timeJoins=${tel.timeAlignedJoins}, pauseJoins=${tel.pauseBoundaryJoins}"
                    )
                }

                // =========================================================================
                // Stage 4..5: Post-Processing (`Punct` & LLM/API) + Whole-Dictation Guard
                // =========================================================================
                val finalTranscript = if (applyPostProcessing && stitchedTranscript.isNotBlank()) {
                    val postProcLanguage = if (activeEngine == SttEngine.CANARY_1B_V2 &&
                        !activeSettings.canaryTargetLanguage.isNullOrBlank()
                    ) {
                        activeSettings.canaryTargetLanguage
                    } else {
                        resolvedLanguage
                    }
                    val postProcessed = runPostProcessingStagesLocked(
                        text = stitchedTranscript,
                        resolvedLanguage = postProcLanguage,
                        activeSettings = activeSettings,
                        dynamicStageRelease = dynamicStageRelease,
                        onStageProgress = onStageProgress,
                        onProgress = onProgress
                    )
                    val effectiveGuardPreset = if (activeSettings.isLocalLlmEnabled &&
                        (activeSettings.selectedLlmModel == LlmModelChoice.S1_MINI ||
                            activeSettings.selectedLlmModel == LlmModelChoice.CLEANUP_1 ||
                            activeSettings.selectedLlmModel == LlmModelChoice.CLEANUP_TAGGER_V3_1)
                    ) {
                        GemmaPromptPreset.CLEAN_AND_POLISH
                    } else {
                        activeSettings.gemmaPromptPreset
                    }
                    reconcileWholeDictationWithRawVoz(
                        rawMergedVoz = stitchedTranscript,
                        candidateOutput = postProcessed,
                        preset = effectiveGuardPreset
                    )
                } else {
                    stitchedTranscript
                }

                val immediateUnloadNow = !keepModelsWarmForSession &&
                    !isRecordingActive &&
                    activeSettings.modelAutoUnloadMinutes == ModelSettings.AUTO_UNLOAD_IMMEDIATELY

                if (!immediateUnloadNow) {
                    reloadSttAfterPostProcessingIfNeeded(activeSettings)
                    if (applyPostProcessing &&
                        activeSettings.isLocalLlmEnabled &&
                        activeSettings.selectedLlmModel != LlmModelChoice.CLEANUP_TAGGER_V3_1 &&
                        gemmaProcessor != null
                    ) {
                        schedulePostDictationPromptPrewarm()
                    }
                }

                val totalInferenceMs = (SystemClock.elapsedRealtime() - inferenceStartMs).coerceAtLeast(1L)
                _pipelineStatus.value = _pipelineStatus.value.copy(
                    lastInferenceMs = totalInferenceMs,
                    lastAudioDurationMs = audioDurationMs
                )
                DebugLogManager.logInfo(
                    TAG,
                    "transcribe() completed in ${totalInferenceMs}ms for ${audioDurationMs}ms audio " +
                        "(chunks=$totalChunks, chars=${finalTranscript.length}, lang=$resolvedLanguage, postProcess=$applyPostProcessing)",
                    includeMemory = true
                )
                ChunkTranscriptionSegment(
                    normalizedText = finalTranscript,
                    words = mergedResult.words,
                    chunkStartSec = outerChunkStartSec,
                    chunkEndSec = outerChunkEndSec,
                    nominalCutBeforeSec = outerNominalCutSec,
                    cutKindBefore = cutKindBefore,
                    hasReliableWordTimestamps = segmentResults.isNotEmpty() &&
                        segmentResults.all { it.hasReliableWordTimestamps }
                )
            } catch (t: Throwable) {
                DebugLogManager.logError(
                    TAG,
                    "transcribe() failed after ${SystemClock.elapsedRealtime() - inferenceStartMs}ms",
                    t
                )
                throw t
            } finally {
                isTranscribing = false
                val snap = settings
                if (!keepModelsWarmForSession &&
                    !isRecordingActive &&
                    snap.modelAutoUnloadMinutes == ModelSettings.AUTO_UNLOAD_IMMEDIATELY
                ) {
                    evictAllModelsLocked(snap, "immediate auto-unload after dictation")
                } else {
                    val isReadyNow = isSttReadyForEngineLocked(snap)
                    val activeLlmError = activeLlmLoadErrorLocked(snap)
                    updateStatusSnapshot(
                        activeSettings = snap,
                        phaseOverride = if (isReadyNow) PipelinePhase.READY else PipelinePhase.UNINITIALIZED,
                        messageOverride = when {
                            activeLlmError != null -> "${snap.selectedLlmModel.shortLabel} error: $activeLlmError"
                            snap.isRemoteVozActive || hasAnyLoadedModelLocked() -> readyStatusMessageLocked(snap)
                            else -> standbyStatusMessageLocked(snap)
                        }
                    )
                    resetIdleEvictionTimerLocked()
                }
            }
            }
        } finally {
            pendingInferenceRequests.decrementAndGet()
        }
    }

    /**
     * Pillar 3: Returns `true` when an on-device LLM (or `Punct` when no LLM is active) is enabled,
     * downloaded, and has sufficient free RAM to clean finalized prefixes alongside `Voz` during live streaming.
     */
    fun canOverlapStreamingLlmCleanup(): Boolean {
        val snap = settings
        if (!shouldUseLiveStreamingLlmOverlap(snap)) return false
        val mem = evaluateMemoryPressure()
        if (isActiveLlmReadyOnDisk(snap)) {
            return mem.canKeepVozAndLlmCoResident(
                llmChoice = snap.selectedLlmModel,
                vozAlreadyLoaded = isAnySttLoadedLocked(),
                llmAlreadyLoaded = isActiveLlmLoadedLocked(snap)
            )
        }
        if (isActivePunctDownloaded(snap)) {
            return !mem.isAnyMemoryTight
        }
        return false
    }

    /**
     * Pillar 3: Cleans a finalized streaming prefix while the user continues speaking the next chunk.
     * Returns `null` immediately (without unloading `Voz`) if co-residency RAM headroom is insufficient.
     */
    suspend fun postProcessStreamingSegment(
        text: String,
        languageHint: String?,
        precedingCleanedTail: String?,
        applyLeadingCursorContinuation: Boolean
    ): String? = withContext(Dispatchers.Default) {
        if (text.isBlank()) return@withContext text
        val snapSettings = settings
        if (!shouldUseLiveStreamingLlmOverlap(snapSettings)) return@withContext null
        val useLlm = isActiveLlmReadyOnDisk(snapSettings)
        val usePunct = !useLlm && isActivePunctDownloaded(snapSettings)
        if (!useLlm && !usePunct) return@withContext null

        pendingInferenceRequests.incrementAndGet()
        try {
            pipelineMutex.withLock {
                var activeSettings = settings
                if (!shouldUseLiveStreamingLlmOverlap(activeSettings)) return@withLock null
                val activeLlm = isActiveLlmReadyOnDisk(activeSettings)
                val activePunct = !activeLlm && isActivePunctDownloaded(activeSettings)
                if (!activeLlm && !activePunct) return@withLock null

                val mem = evaluateMemoryPressure()
                if (activeLlm) {
                    val selectedLlm = activeSettings.selectedLlmModel
                    val canOverlap = mem.canKeepVozAndLlmCoResident(
                        llmChoice = selectedLlm,
                        vozAlreadyLoaded = isAnySttLoadedLocked(),
                        llmAlreadyLoaded = isActiveLlmLoadedLocked(activeSettings)
                    )
                    if (!canOverlap) return@withLock null
                } else if (mem.isAnyMemoryTight) {
                    return@withLock null
                }

                idleEvictionJob?.cancel()
                idleEvictionJob = null
                llmIdleEvictionJob?.cancel()
                llmIdleEvictionJob = null
                promptPrewarmJob?.cancel()
                promptPrewarmJob = null
                isTranscribing = true
                try {
                    val resolvedLanguage = languageHint?.takeIf {
                        it in Voz.supportedLanguages ||
                            (activeSettings.cohereTranscribeModeEnabled && it in ModelSettings.COHERE_SUPPORTED_LANGUAGES) ||
                            (activeSettings.activeSttEngine.whisperFamily != null && it in WHISPER_SUPPORTED_LANGUAGES)
                    } ?: when {
                        activeSettings.cohereTranscribeModeEnabled -> activeSettings.cohereLanguage
                        activeSettings.activeSttEngine.whisperFamily != null -> activeSettings.whisperLanguage
                        else -> activeSettings.preferredLanguage
                    }
                    if (activeLlm) {
                        val (cleaned, succeeded) = runGemmaLocked(
                            text = text,
                            language = resolvedLanguage,
                            activeSettings = activeSettings,
                            dynamicStageRelease = false,
                            onStageProgress = null,
                            precedingCleanedTail = precedingCleanedTail,
                            applyLeadingCursorContinuation = applyLeadingCursorContinuation,
                            keepWarmForStreamingOverlap = true
                        )
                        if (succeeded) cleaned else null
                    } else {
                        runPunctLocked(
                            text = text,
                            language = resolvedLanguage,
                            activeSettings = activeSettings,
                            onStageProgress = null
                        )
                    }
                } finally {
                    isTranscribing = false
                    val snap = settings
                    val isReadyNow = isSttReadyForEngineLocked(snap)
                    updateStatusSnapshot(
                        activeSettings = snap,
                        phaseOverride = if (isReadyNow) PipelinePhase.READY else PipelinePhase.UNINITIALIZED,
                        messageOverride = readyStatusMessageLocked(snap)
                    )
                    resetIdleEvictionTimerLocked()
                }
            }
        } finally {
            pendingInferenceRequests.decrementAndGet()
        }
    }

    /**
     * Runs single-model AI post-processing (or `Punct` if no LLM is active) once over the
     * complete stitched transcript (or remaining uncleaned tail) at the end of a live-streaming dictation session.
     */
    suspend fun postProcessFinalTranscript(
        text: String,
        languageHint: String? = null,
        onStageProgress: ((String) -> Unit)? = null,
        onProgress: ((ProcessingProgress) -> Unit)? = null,
        precedingCleanedTail: String? = null,
        applyLeadingCursorContinuation: Boolean = true
    ): String = withContext(Dispatchers.Default) {
        if (text.isBlank()) return@withContext text
        val snapSettings = settings
        val needsPunct = isActivePunctDownloaded(snapSettings)
        val needsLocalLlm = isActiveLlmReadyOnDisk(snapSettings)
        val needsRemoteLlm = isActiveRemoteLlmConfigured(snapSettings)
        if (!needsPunct && !needsLocalLlm && !needsRemoteLlm) return@withContext text

        pendingInferenceRequests.incrementAndGet()
        try {
            pipelineMutex.withLock {
                idleEvictionJob?.cancel()
                idleEvictionJob = null
                llmIdleEvictionJob?.cancel()
                llmIdleEvictionJob = null
                promptPrewarmJob?.cancel()
                promptPrewarmJob = null
                isTranscribing = true
                try {
                    var activeSettings = settings
                    val resolvedLanguage = languageHint?.takeIf {
                        it in Voz.supportedLanguages ||
                            (activeSettings.cohereTranscribeModeEnabled && it in ModelSettings.COHERE_SUPPORTED_LANGUAGES) ||
                            (activeSettings.activeSttEngine.whisperFamily != null && it in WHISPER_SUPPORTED_LANGUAGES)
                    } ?: when {
                        activeSettings.cohereTranscribeModeEnabled -> activeSettings.cohereLanguage
                        activeSettings.activeSttEngine.whisperFamily != null -> activeSettings.whisperLanguage
                        else -> activeSettings.preferredLanguage
                    }
                    val mem = evaluateMemoryPressure()
                    val result = runPostProcessingStagesLocked(
                        text = text,
                        resolvedLanguage = resolvedLanguage,
                        activeSettings = activeSettings,
                        dynamicStageRelease = shouldStageAuxiliaryModelsDynamically(activeSettings, mem),
                        onStageProgress = onStageProgress,
                        onProgress = onProgress,
                        precedingCleanedTail = precedingCleanedTail,
                        applyLeadingCursorContinuation = applyLeadingCursorContinuation
                    )
                    val immediateUnloadNow = !isRecordingActive &&
                        activeSettings.modelAutoUnloadMinutes == ModelSettings.AUTO_UNLOAD_IMMEDIATELY
                    if (!immediateUnloadNow) {
                        reloadSttAfterPostProcessingIfNeeded(activeSettings)
                        if (activeSettings.isLocalLlmEnabled &&
                            activeSettings.selectedLlmModel != LlmModelChoice.CLEANUP_TAGGER_V3_1 &&
                            gemmaProcessor != null
                        ) {
                            schedulePostDictationPromptPrewarm()
                        }
                    }
                    result
                } finally {
                    isTranscribing = false
                    val snap = settings
                    if (!isRecordingActive &&
                        snap.modelAutoUnloadMinutes == ModelSettings.AUTO_UNLOAD_IMMEDIATELY
                    ) {
                        evictAllModelsLocked(snap, "immediate auto-unload after streaming session")
                    } else {
                        val isReadyNow = isSttReadyForEngineLocked(snap) ||
                            (snap.isLocalLlmEnabled && isActiveLlmLoadedLocked(snap))
                        updateStatusSnapshot(
                            activeSettings = snap,
                            phaseOverride = if (isReadyNow) PipelinePhase.READY else PipelinePhase.UNINITIALIZED,
                            messageOverride = if (isReadyNow || snap.isRemoteVozActive || hasAnyLoadedModelLocked()) {
                                readyStatusMessageLocked(snap)
                            } else {
                                standbyStatusMessageLocked(snap)
                            }
                        )
                        resetIdleEvictionTimerLocked()
                    }
                }
            }
        } finally {
            pendingInferenceRequests.decrementAndGet()
        }
    }

    /**
     * Runs an on-demand speed & quality benchmark on the currently selected [LlmModelChoice]
     * (comparing cold/uncached system prompt vs warm KV-cached system prompt in tokens/sec)
     * while enforcing strict single-LLM RAM bounds and keeping the screen awake.
     */
    suspend fun runLlmBenchmark(
        inputText: String,
        onProgress: ((String) -> Unit)? = null
    ): LlmBenchmarkResult = withContext(Dispatchers.Default) {
        pipelineMutex.withLock {
            val activeSettings = settings
            val selectedLlm = activeSettings.selectedLlmModel
            val isSelectedLlmDownloaded = DesertAntModelStorage.isModelDownloaded(
                appContext,
                selectedLlm.desertAntModel
            )
            if (!isSelectedLlmDownloaded) {
                throw IllegalStateException("${selectedLlm.title} is not downloaded yet.")
            }

            idleEvictionJob?.cancel()
            idleEvictionJob = null
            llmIdleEvictionJob?.cancel()
            llmIdleEvictionJob = null
            promptPrewarmJob?.cancel()
            promptPrewarmJob = null
            isTranscribing = true

            try {
                // Strictly 1 LLM loaded at a time
                if (selectedLlm == LlmModelChoice.CLEANUP_TAGGER_V3_1) {
                    closeGemmaLocked()
                    if (punctRestorer != null && (activeSettings.isLocalLlmEnabled || activeSettings.isOpenAiApiEnabled)) {
                        closePunctLocked()
                    }
                    onProgress?.invoke("Loading ${selectedLlm.title}...")
                    updateSingleModelStateLocked(
                        activeSettings = activeSettings,
                        model = selectedLlm.desertAntModel,
                        state = ModelLoadState.LOADING,
                        message = "Loading ${selectedLlm.title} for benchmark..."
                    )
                    if (!ensureCleanupTaggerLocked(activeSettings)) {
                        throw IllegalStateException(
                            "Could not initialize ${selectedLlm.title}: ${lastCleanupTaggerLoadError ?: "Unknown error"}"
                        )
                    }
                    val tagger = cleanupTaggerProcessor!!
                    setModelActiveStatusLocked(
                        activeSettings,
                        selectedLlm.desertAntModel,
                        "Benchmarking ${selectedLlm.title} (${tagger.activeBackendSummary})..."
                    )
                    val asrSource = if (activeSettings.activeSttEngine.hasNativePunctuation) "qwen3" else "parakeet"
                    val tokenApprox = inputText.trim().split(Regex("\\s+")).count { it.isNotEmpty() }.coerceAtLeast(1)
                    onProgress?.invoke("Running uncached pass...")
                    val pass1 = tagger.clean(inputText, activeSettings.cleanupTaggerStyle, asrSource, activeSettings.customVocabulary)
                    onProgress?.invoke("Running warm pass...")
                    val pass2 = tagger.clean(inputText, activeSettings.cleanupTaggerStyle, asrSource, activeSettings.customVocabulary)
                    val outToks = pass2.cleanedText.trim().split(Regex("\\s+")).count { it.isNotEmpty() }.coerceAtLeast(1)
                    fun toMetrics(elapsedMs: Long): LlmSinglePassMetrics {
                        val ms = elapsedMs.coerceAtLeast(1L)
                        val tps = outToks * 1000.0 / ms.toDouble()
                        return LlmSinglePassMetrics(
                            totalMs = ms,
                            ttftMs = ms,
                            prefillTokens = tokenApprox,
                            decodeTokens = outToks,
                            prefillTokensPerSec = tokenApprox * 1000.0 / ms.toDouble(),
                            decodeTokensPerSec = tps,
                            effectiveTokensPerSec = tps
                        )
                    }
                    return@withLock LlmBenchmarkResult(
                        modelTitle = selectedLlm.title,
                        backendSummary = tagger.activeBackendSummary,
                        promptPresetTitle = activeSettings.cleanupTaggerStyle.label,
                        thinkingModeSummary = "ONNX Tagger",
                        inputText = inputText,
                        cleanedOutput = pass2.cleanedText,
                        uncached = toMetrics(pass1.elapsedMs),
                        cached = toMetrics(pass2.elapsedMs),
                        cachePrewarmMs = 0L,
                        cachedSystemPromptTokens = 0
                    )
                }

                closeCleanupTaggerLocked()
                if (gemmaProcessor != null && isGemmaSelectionMismatchLocked(activeSettings)) {
                    closeGemmaLocked()
                    System.gc()
                }
                if (punctRestorer != null && (activeSettings.isLocalLlmEnabled || activeSettings.isOpenAiApiEnabled)) {
                    closePunctLocked()
                }

                if (gemmaProcessor == null) {
                    val preLoadMem = evaluateMemoryPressure()
                    val earReleaseThresholdMb = selectedLlm.estimatedStandaloneRamMb.toLong() + 650L
                    if (preLoadMem.isAnyMemoryTight || preLoadMem.systemAvailMb < earReleaseThresholdMb) {
                        closeEarLocked()
                    }
                    val memAfterAux = evaluateMemoryPressure()
                    val primarySttLoaded = isAnySttLoadedLocked()
                    if (primarySttLoaded &&
                        !memAfterAux.canKeepVozAndLlmCoResident(
                            llmChoice = selectedLlm,
                            vozAlreadyLoaded = true,
                            llmAlreadyLoaded = false
                        )
                    ) {
                        DebugLogManager.logInfo(
                            TAG,
                            "Temporarily staging STT session out of RAM to safely benchmark ${selectedLlm.title} (sysAvail=${memAfterAux.systemAvailMb}MB)",
                            includeMemory = true
                        )
                        closeAllSttExceptLocked(null)
                        System.gc()
                    }
                }

                val instance = gemmaProcessor ?: run {
                    val modelDir = DesertAntModelStorage.modelRevisionDir(appContext, selectedLlm.desertAntModel)
                    val memNow = evaluateMemoryPressure()
                    onProgress?.invoke("Loading ${selectedLlm.title} into RAM...")
                    updateSingleModelStateLocked(
                        activeSettings = activeSettings,
                        model = selectedLlm.desertAntModel,
                        state = ModelLoadState.LOADING,
                        message = "Loading ${selectedLlm.title} for benchmark..."
                    )
                    val created = GemmaTextProcessor(
                        context = appContext,
                        modelDir = modelDir,
                        accelerator = activeSettings.hardwareAccelerator,
                        memoryMode = memNow.gemmaMemoryMode,
                        llmChoice = selectedLlm
                    )
                    created.also {
                        gemmaProcessor = it
                        loadedLlmChoice = selectedLlm
                        lastGemmaLoadError = null
                    }
                }

                setModelActiveStatusLocked(
                    activeSettings,
                    selectedLlm.desertAntModel,
                    "Benchmarking ${selectedLlm.title} (${instance.activeBackendSummary})..."
                )

                val benchResult = instance.benchmarkPromptCaching(
                    rawInput = inputText,
                    languageCode = activeSettings.preferredLanguage,
                    preset = activeSettings.gemmaPromptPreset,
                    customPrompt = activeSettings.gemmaCustomPrompt,
                    customVocabulary = activeSettings.customVocabulary,
                    disableThinking = activeSettings.gemmaDisableThinking,
                    adaptiveThinking = activeSettings.gemmaAdaptiveThinking,
                    onProgress = onProgress,
                    s1MiniStyling = activeSettings.s1MiniStyling,
                    s1MiniStructure = activeSettings.s1MiniStructure,
                    s1MiniContextMode = activeSettings.s1MiniContextMode,
                    cleanup1Tone = activeSettings.cleanup1Tone
                )

                val immediateUnloadNow = !isRecordingActive &&
                    activeSettings.modelAutoUnloadMinutes == ModelSettings.AUTO_UNLOAD_IMMEDIATELY
                if (!immediateUnloadNow) {
                    val postMem = evaluateMemoryPressure()
                    val cannotKeepWithVoz = !postMem.canKeepVozAndLlmCoResident(
                        llmChoice = selectedLlm,
                        vozAlreadyLoaded = isAnySttLoadedLocked(),
                        llmAlreadyLoaded = true
                    )
                    val minPostPassAvailMb = when (selectedLlm) {
                        LlmModelChoice.CLEANUP_TAGGER_V3_1 -> 250L
                        LlmModelChoice.S1_MINI -> 650L
                        LlmModelChoice.CLEANUP_1 -> 600L
                        LlmModelChoice.GEMMA_4_E2B -> 950L
                    }
                    if (!activeSettings.isLocalLlmEnabled || postMem.systemAvailMb < minPostPassAvailMb || cannotKeepWithVoz) {
                        closeGemmaLocked()
                        System.gc()
                    }
                    if (activeSettings.isLocalLlmEnabled && gemmaProcessor != null) {
                        schedulePostDictationPromptPrewarm()
                    }
                }

                benchResult
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                closeAllLlmLocked()
                throw t
            } finally {
                isTranscribing = false
                val snap = settings
                if (!isRecordingActive &&
                    snap.modelAutoUnloadMinutes == ModelSettings.AUTO_UNLOAD_IMMEDIATELY
                ) {
                    evictAllModelsLocked(snap, "immediate auto-unload after benchmark")
                } else {
                    val isReadyNow = isSttReadyForEngineLocked(snap) ||
                        (snap.isLocalLlmEnabled && isActiveLlmLoadedLocked(snap))
                    val activeLlmError = activeLlmLoadErrorLocked(snap)
                    updateStatusSnapshot(
                        activeSettings = snap,
                        phaseOverride = if (isReadyNow) PipelinePhase.READY else PipelinePhase.UNINITIALIZED,
                        messageOverride = when {
                            activeLlmError != null -> "${snap.selectedLlmModel.shortLabel} error: $activeLlmError"
                            isReadyNow || snap.isRemoteVozActive || hasAnyLoadedModelLocked() -> readyStatusMessageLocked(snap)
                            else -> standbyStatusMessageLocked(snap)
                        }
                    )
                    resetIdleEvictionTimerLocked()
                }
            }
        }
    }

    /**
     * Unloads ALL models (`Voz`, `Ear`, `Punct`, and active `LiteRT-LM` LLM + KV cache) down to `0 MB`
     * in RAM when idle. Models stay unloaded until the floating bubble is tapped (or manually loaded).
     */
    suspend fun evictAllModels(reason: String = "idle timeout") = withContext(Dispatchers.Default) {
        pipelineMutex.withLock {
            if (!isTranscribing && !isRecordingActive && !isNemotronSessionActive && hasAnyLoadedModelLocked()) {
                evictAllModelsLocked(settings, reason)
            }
        }
    }

    /**
     * Releases any live native/LiteRT-LM handle for [model] before deleting its files on disk
     * so memory-mapped descriptors close cleanly first. Returns `false` if a dictation is in progress.
     */
    suspend fun unloadModelForDeletion(model: DesertAntModel): Boolean = withContext(Dispatchers.Default) {
        pipelineMutex.withLock {
            if (isTranscribing || isRecordingActive || isNemotronSessionActive) {
                return@withLock false
            }
            var closedAny = false
            when {
                model == DesertAntModel.VOZ && isLocalVozLoadedLocked() -> {
                    closeVozLocked()
                    closedAny = true
                }
                model == DesertAntModel.EAR && ear != null -> {
                    closeEarLocked()
                    closedAny = true
                }
                model.isPunctuationModel && punctRestorer != null && loadedPunctModel?.desertAntModel == model -> {
                    closePunctLocked()
                    closedAny = true
                }
                model == DesertAntModel.NEMOTRON_3_5_INT8 && nemotronRecognizer != null -> {
                    closeNemotronLocked()
                    closedAny = true
                }
                model == DesertAntModel.PARAKEET_ULTRA && parakeetUltraRecognizer != null -> {
                    closeParakeetUltraLocked()
                    closedAny = true
                }
                model == DesertAntModel.COHERE_TRANSCRIBE_2_NANO && cohereTranscribeRecognizer != null -> {
                    closeCohereTranscribeLocked()
                    closedAny = true
                }
                model == DesertAntModel.PARAKEET_REDUX && parakeetReduxRecognizer != null -> {
                    closeParakeetReduxLocked()
                    closedAny = true
                }
                model == DesertAntModel.PARAKEET_V3 && isParakeetV3LoadedLocked() -> {
                    closeParakeetV3Locked()
                    closedAny = true
                }
                model == DesertAntModel.FLUID_SPEECH_PRO && fluidSpeechRecognizer != null -> {
                    closeFluidSpeechLocked()
                    closedAny = true
                }
                model == DesertAntModel.CANARY_1B_V2 && canary1bV2Recognizer != null -> {
                    closeCanary1bV2Locked()
                    closedAny = true
                }
                WhisperModelFamily.fromDesertAntModel(model)?.let { wf ->
                    wf == loadedWhisperFamily && isWhisperLoadedLocked()
                } == true -> {
                    closeWhisperLocked()
                    closedAny = true
                }
                model == DesertAntModel.CLEANUP_TAGGER_V3_1 && cleanupTaggerProcessor != null -> {
                    closeCleanupTaggerLocked()
                    closedAny = true
                }
                model.isLlmModel && gemmaProcessor != null && loadedLlmChoice?.desertAntModel == model -> {
                    closeGemmaLocked()
                    closedAny = true
                }
            }
            if (closedAny) {
                System.gc()
                val snap = settings
                updateStatusSnapshot(
                    activeSettings = snap,
                    phaseOverride = if (hasAnyLoadedModelLocked()) null else PipelinePhase.UNINITIALIZED,
                    messageOverride = if (hasAnyLoadedModelLocked()) null else standbyStatusMessageLocked(snap)
                )
            }
            true
        }
    }

    /**
     * Unloads Nemotron from RAM only when the currently loaded window matches [chunkSize].
     * Returns `false` if an active dictation is currently using that chunk window.
     */
    suspend fun unloadNemotronChunkForDeletion(chunkSize: NemotronChunkSize): Boolean = withContext(Dispatchers.Default) {
        pipelineMutex.withLock {
            if ((isTranscribing || isRecordingActive || isNemotronSessionActive) &&
                loadedNemotronChunkSize == chunkSize
            ) {
                return@withLock false
            }
            if (nemotronRecognizer != null && loadedNemotronChunkSize == chunkSize) {
                closeNemotronLocked()
                System.gc()
                val snap = settings
                updateStatusSnapshot(
                    activeSettings = snap,
                    phaseOverride = if (hasAnyLoadedModelLocked()) null else PipelinePhase.UNINITIALIZED,
                    messageOverride = if (hasAnyLoadedModelLocked()) null else standbyStatusMessageLocked(snap)
                )
            }
            true
        }
    }

    /**
     * Unloads Parakeet Ultra from RAM when the currently loaded variant (or shared fallback encoder)
     * matches [variant]. Returns `false` if an active dictation is currently using that variant.
     */
    suspend fun unloadVozVariantForDeletion(variant: VozVariant): Boolean = withContext(Dispatchers.Default) {
        pipelineMutex.withLock {
            val matchesLoaded = loadedVozVariant == variant
            if ((isTranscribing || isRecordingActive || isNemotronSessionActive) && matchesLoaded) {
                return@withLock false
            }
            if (isLocalVozLoadedLocked() && matchesLoaded) {
                closeVozLocked()
                System.gc()
                val snap = settings
                updateStatusSnapshot(
                    activeSettings = snap,
                    phaseOverride = if (hasAnyLoadedModelLocked()) null else PipelinePhase.UNINITIALIZED,
                    messageOverride = if (hasAnyLoadedModelLocked()) null else standbyStatusMessageLocked(snap)
                )
            }
            true
        }
    }

    suspend fun unloadParakeetVariantForDeletion(variant: ParakeetUltraVariant): Boolean = withContext(Dispatchers.Default) {
        pipelineMutex.withLock {
            val sharesFallbackFp16 = variant == ParakeetUltraVariant.LITERT_FP16 &&
                loadedParakeetVariant == ParakeetUltraVariant.LITERT_NPU &&
                ParakeetUltraAotSoc.detectCurrentDevice() == null
            val matchesLoaded = loadedParakeetVariant == variant || sharesFallbackFp16
            if ((isTranscribing || isRecordingActive || isNemotronSessionActive) && matchesLoaded) {
                return@withLock false
            }
            if (parakeetUltraRecognizer != null && matchesLoaded) {
                closeParakeetUltraLocked()
                System.gc()
                val snap = settings
                updateStatusSnapshot(
                    activeSettings = snap,
                    phaseOverride = if (hasAnyLoadedModelLocked()) null else PipelinePhase.UNINITIALIZED,
                    messageOverride = if (hasAnyLoadedModelLocked()) null else standbyStatusMessageLocked(snap)
                )
            }
            true
        }
    }

    /**
     * Unloads Cohere Transcribe 2 Nano from RAM when the currently loaded variant
     * matches [variant]. Returns `false` if an active dictation is currently using that variant.
     */
    suspend fun unloadCohereVariantForDeletion(variant: CohereTranscribeVariant): Boolean = withContext(Dispatchers.Default) {
        pipelineMutex.withLock {
            val matchesLoaded = loadedCohereVariant == variant
            if ((isTranscribing || isRecordingActive || isNemotronSessionActive) && matchesLoaded) {
                return@withLock false
            }
            if (cohereTranscribeRecognizer != null && matchesLoaded) {
                closeCohereTranscribeLocked()
                System.gc()
                val snap = settings
                updateStatusSnapshot(
                    activeSettings = snap,
                    phaseOverride = if (hasAnyLoadedModelLocked()) null else PipelinePhase.UNINITIALIZED,
                    messageOverride = if (hasAnyLoadedModelLocked()) null else standbyStatusMessageLocked(snap)
                )
            }
            true
        }
    }

    suspend fun unloadParakeetV3VariantForDeletion(variant: ParakeetV3Variant): Boolean = withContext(Dispatchers.Default) {
        pipelineMutex.withLock {
            val sharesFallbackInt8 = variant == ParakeetV3Variant.LITERT_INT8 &&
                loadedParakeetV3Variant == ParakeetV3Variant.LITERT_NPU &&
                ParakeetV3AotSoc.detectCurrentDevice() == null
            val matchesLoaded = loadedParakeetV3Variant == variant || sharesFallbackInt8
            if ((isTranscribing || isRecordingActive || isNemotronSessionActive) && matchesLoaded) {
                return@withLock false
            }
            if (isParakeetV3LoadedLocked() && matchesLoaded) {
                closeParakeetV3Locked()
                System.gc()
                val snap = settings
                updateStatusSnapshot(
                    activeSettings = snap,
                    phaseOverride = if (hasAnyLoadedModelLocked()) null else PipelinePhase.UNINITIALIZED,
                    messageOverride = if (hasAnyLoadedModelLocked()) null else standbyStatusMessageLocked(snap)
                )
            }
            true
        }
    }

    suspend fun unloadFluidSpeechVariantForDeletion(variant: FluidSpeechProVariant): Boolean = withContext(Dispatchers.Default) {
        pipelineMutex.withLock {
            val matchesLoaded = loadedFluidSpeechVariant == variant
            if ((isTranscribing || isRecordingActive || isNemotronSessionActive) && matchesLoaded) {
                return@withLock false
            }
            if (fluidSpeechRecognizer != null && matchesLoaded) {
                closeFluidSpeechLocked()
                System.gc()
                val snap = settings
                updateStatusSnapshot(
                    activeSettings = snap,
                    phaseOverride = if (hasAnyLoadedModelLocked()) null else PipelinePhase.UNINITIALIZED,
                    messageOverride = if (hasAnyLoadedModelLocked()) null else standbyStatusMessageLocked(snap)
                )
            }
            true
        }
    }

    suspend fun unloadWhisperVariantForDeletion(
        family: WhisperModelFamily,
        variant: WhisperVariant
    ): Boolean = withContext(Dispatchers.Default) {
        pipelineMutex.withLock {
            val matchesLoaded = loadedWhisperFamily == family && loadedWhisperVariant == variant
            if ((isTranscribing || isRecordingActive || isNemotronSessionActive) && matchesLoaded) {
                return@withLock false
            }
            if (isWhisperLoadedLocked() && matchesLoaded) {
                closeWhisperLocked()
                System.gc()
                val snap = settings
                updateStatusSnapshot(
                    activeSettings = snap,
                    phaseOverride = if (hasAnyLoadedModelLocked()) null else PipelinePhase.UNINITIALIZED,
                    messageOverride = if (hasAnyLoadedModelLocked()) null else standbyStatusMessageLocked(snap)
                )
            }
            true
        }
    }

    /**
     * Asynchronous fire-and-forget wrapper around [evictAllModels] for UI actions.
     */
    fun evictAllModelsAsync(reason: String = "manual unload") {
        idleScope.launch {
            evictAllModels(reason)
        }
    }

    /**
     * Evicts an idle on-demand LLM after [LLM_IDLE_TIMEOUT_MS] so RAM returns to baseline between dictation bursts.
     */
    private suspend fun evictIdleLlm() = withContext(Dispatchers.Default) {
        pipelineMutex.withLock {
            if (!isTranscribing && !isRecordingActive && !isNemotronSessionActive &&
                (gemmaProcessor != null || cleanupTaggerProcessor != null)
            ) {
                val evictedName = if (cleanupTaggerProcessor != null) {
                    LlmModelChoice.CLEANUP_TAGGER_V3_1.title
                } else {
                    loadedLlmChoice?.title ?: "LLM"
                }
                Log.i(TAG, "Evicting idle $evictedName after 5m inactivity; keeping primary STT warm.")
                DebugLogManager.logInfo(TAG, "Evicting idle $evictedName from RAM (on-demand standby)", includeMemory = true)
                closeAllLlmLocked()
                System.gc()
                val snap = settings
                val isReadyNow = isSttReadyForEngineLocked(snap)
                updateStatusSnapshot(
                    activeSettings = snap,
                    phaseOverride = if (isReadyNow) PipelinePhase.READY else PipelinePhase.UNINITIALIZED,
                    messageOverride = readyStatusMessageLocked(snap)
                )
            }
        }
    }

    /**
     * Evicts optional models (`Ear`, `Punct`, active LLM) from native RAM while keeping primary STT resident.
     */
    suspend fun evictOptionalModels() = withContext(Dispatchers.Default) {
        pipelineMutex.withLock {
            if (!isTranscribing && !isRecordingActive && !isNemotronSessionActive) {
                llmIdleEvictionJob?.cancel()
                llmIdleEvictionJob = null
                Log.i(TAG, "Evicting optional models (Ear, Punct, LLM) to free native RAM; keeping primary STT resident.")
                DebugLogManager.logInfo(TAG, "Evicting optional models (Ear, Punct, LLM) from native RAM", includeMemory = true)
                closeEarLocked()
                closePunctLocked()
                closeAllLlmLocked()
                System.gc()
                val snap = settings
                val activeEngine = snap.activeSttEngine
                val nonVozReady = activeEngine != SttEngine.VOZ_EAR && isSttReadyForEngineLocked(snap)
                updateStatusSnapshot(
                    activeSettings = snap,
                    phaseOverride = when {
                        isLocalVozLoadedLocked() -> PipelinePhase.STANDBY_EVICTED
                        nonVozReady -> PipelinePhase.READY
                        else -> PipelinePhase.UNINITIALIZED
                    },
                    messageOverride = when {
                        nonVozReady -> readyStatusMessageLocked(snap)
                        isLocalVozLoadedLocked() -> "Voz loaded in RAM • Optional models on dynamic standby"
                        else -> standbyStatusMessageLocked(snap)
                    }
                )
            }
        }
    }

    /**
     * Multi-tier Android OS memory pressure handler:
     * - Moderate / UI-hidden pressure: immediately evicts the LLM's standby system-prompt KV cache
     *   without unloading model weights.
     * - Running-low / background pressure: evicts optional native models (`Ear`, `Punct`, active LLM).
     * - Critical pressure with critically low physical RAM: also unloads `Voz` when idle so LMKD never kills
     *   the foreground dictation service (`Voz` reloads transparently on the next tap).
     */
    fun onTrimMemory(level: Int) {
        DebugLogManager.logTrimMemory("SmartPipeline", level)
        if (!hasPendingOrActiveInference) {
            idleScope.launch {
                if (!hasPendingOrActiveInference && !isRecordingActive) {
                    gemmaProcessor?.evictCachedSystemPrompt()
                }
            }
        }
        val action = classifyTrimMemoryAction(level)
        if (action == TrimMemoryAction.DROP_KV_CACHE_ONLY || hasPendingOrActiveInference || isRecordingActive) {
            return
        }

        if (action == TrimMemoryAction.SEVERE_EVICT) {
            idleScope.launch {
                pipelineMutex.withLock {
                    if (!isTranscribing && !isRecordingActive && !isNemotronSessionActive) {
                        llmIdleEvictionJob?.cancel()
                        llmIdleEvictionJob = null
                        closeEarLocked()
                        closePunctLocked()
                        closeAllLlmLocked()
                        @Suppress("DEPRECATION")
                        val unloadVozToo = level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE ||
                            evaluateMemoryPressure().isSystemRamCritical
                        if (unloadVozToo) {
                            DebugLogManager.logWarn(
                                TAG,
                                "Severe OS memory trim ($level); unloading primary speech model to prevent LMKD kill"
                            )
                            closeAllSttExceptLocked(null)
                        }
                        System.gc()
                        val snap = settings
                        val activeEngine = snap.activeSttEngine
                        val nonVozReady = activeEngine != SttEngine.VOZ_EAR && isSttReadyForEngineLocked(snap)
                        updateStatusSnapshot(
                            activeSettings = snap,
                            phaseOverride = when {
                                isLocalVozLoadedLocked() -> PipelinePhase.STANDBY_EVICTED
                                nonVozReady -> PipelinePhase.READY
                                else -> PipelinePhase.UNINITIALIZED
                            },
                            messageOverride = when {
                                nonVozReady -> readyStatusMessageLocked(snap)
                                isLocalVozLoadedLocked() -> "Voz loaded in RAM • Optional models on dynamic standby"
                                else -> standbyStatusMessageLocked(snap)
                            }
                        )
                    }
                }
            }
        } else {
            idleScope.launch {
                evictOptionalModels()
            }
        }
    }

    /**
     * Releases all native LiteRT/ONNX/LiteRT-LM sessions (`Ear`, `Punct`, active LLM, and active STT).
     */
    suspend fun shutdown() = withContext(Dispatchers.Default) {
        pipelineMutex.withLock {
            idleEvictionJob?.cancel()
            idleEvictionJob = null
            llmIdleEvictionJob?.cancel()
            llmIdleEvictionJob = null
            promptPrewarmJob?.cancel()
            promptPrewarmJob = null
            closeEarLocked()
            closePunctLocked()
            closeAllLlmLocked()
            closeAllSttExceptLocked(null)
            System.gc()
            val snap = settings
            updateStatusSnapshot(
                activeSettings = snap,
                phaseOverride = PipelinePhase.UNINITIALIZED,
                messageOverride = "Models unloaded from RAM"
            )
        }
    }

    // =========================================================================
    // Internal Stage, Memory & Hardware Helpers (Called inside `pipelineMutex`)
    // =========================================================================

    private fun applyHardwareAcceleratorSettingsLocked(
        accelerator: HardwareAccelerator,
        lowMemoryPressure: Boolean
    ) {
        if (appliedAccelerator == accelerator &&
            appliedLowMemoryMode == lowMemoryPressure &&
            activeAcceleratorDescription.isNotEmpty()
        ) {
            return
        }
        activeAcceleratorDescription = NpuHardwareManager.configureNativeRuntime(
            context = appContext,
            requested = accelerator,
            lowMemoryPressure = lowMemoryPressure
        )
        appliedAccelerator = accelerator
        appliedLowMemoryMode = lowMemoryPressure
    }

    private fun evaluateMemoryPressure(): MemoryPressureReport {
        val rt = Runtime.getRuntime()
        val jvmUsedBytes = (rt.totalMemory() - rt.freeMemory()).coerceAtLeast(0L)
        val jvmMaxBytes = rt.maxMemory().coerceAtLeast(1L)
        val jvmFreeHeadroomBytes = (jvmMaxBytes - jvmUsedBytes).coerceAtLeast(0L)
        val nativeAllocatedBytes = runCatching { Debug.getNativeHeapAllocatedSize() }.getOrDefault(0L)

        var sysAvailMb = 2_048L
        var sysTotalMb = 4_096L
        var sysLowFlag = false
        try {
            val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            if (am != null) {
                val memInfo = ActivityManager.MemoryInfo()
                am.getMemoryInfo(memInfo)
                sysAvailMb = memInfo.availMem / (1024L * 1024L)
                sysTotalMb = memInfo.totalMem / (1024L * 1024L)
                sysLowFlag = memInfo.lowMemory
            }
        } catch (_: Throwable) {
        }

        return MemoryPressureReport(
            systemAvailMb = sysAvailMb,
            systemTotalMb = sysTotalMb,
            systemLowMemoryFlag = sysLowFlag,
            jvmUsedMb = jvmUsedBytes / (1024L * 1024L),
            jvmMaxMb = jvmMaxBytes / (1024L * 1024L),
            jvmFreeHeadroomMb = jvmFreeHeadroomBytes / (1024L * 1024L),
            nativeAllocatedMb = nativeAllocatedBytes / (1024L * 1024L)
        )
    }

    private fun shouldStageAuxiliaryModelsDynamically(
        @Suppress("UNUSED_PARAMETER") activeSettings: ModelSettings,
        mem: MemoryPressureReport
    ): Boolean {
        // Never destroy/recreate LiteRT/EGL environments mid-pipeline during normal operation;
        // only release auxiliary sessions mid-transcription if the OS or JVM heap is in critical distress.
        return mem.isCriticalPressure
    }

    /**
     * Proactively reclaims JVM heap garbage before `FfiWriter.floats()` allocates its
     * `ByteArrayOutputStream` + `toByteArray()` buffers (~8-12 bytes per audio sample).
     * Rate-limited so sequential live chunks do not trigger repeated stop-the-world GC pauses.
     */
    private fun ensureMemoryHeadroomForFfiLocked(sampleCount: Int) {
        val estimatedFfiMegabytes = ((sampleCount.toLong() * 12L) / (1024L * 1024L)).coerceAtLeast(4L)
        val report = evaluateMemoryPressure()
        if (report.isJvmHeapTight || report.jvmFreeHeadroomMb < estimatedFfiMegabytes * 3L) {
            val now = SystemClock.elapsedRealtime()
            if (report.isJvmHeapCritical || now - lastForcedGcAtMs >= 1_500L) {
                lastForcedGcAtMs = now
                System.gc()
                System.runFinalization()
            }
        }
    }

    private fun isActiveLlmReadyOnDisk(activeSettings: ModelSettings): Boolean {
        if (!activeSettings.isLocalLlmEnabled) return false
        return DesertAntModelStorage.isModelDownloaded(appContext, activeSettings.selectedLlmModel.desertAntModel)
    }

    private fun isActivePunctDownloaded(activeSettings: ModelSettings): Boolean {
        return activeSettings.isPunctEffectivelyActive &&
            DesertAntModelStorage.isModelDownloaded(appContext, activeSettings.selectedPunctModel.desertAntModel)
    }

    private fun isActivePunctLoadedLocked(activeSettings: ModelSettings): Boolean {
        return punctRestorer != null && loadedPunctModel == activeSettings.selectedPunctModel
    }

    private fun isActiveRemoteLlmConfigured(activeSettings: ModelSettings): Boolean {
        return activeSettings.isOpenAiApiEnabled &&
            OpenAiCompatibleClient.isValidHttpUrl(activeSettings.openAiBaseUrl)
    }

    private fun areEnabledModelsReadyOrStandbyLocked(activeSettings: ModelSettings): Boolean {
        val activeEngine = activeSettings.activeSttEngine
        // Ensure no other STT engine remains loaded in RAM
        when (activeEngine) {
            SttEngine.NEMOTRON_3_5_LIVE ->
                if (isLocalVozLoadedLocked() || parakeetUltraRecognizer != null || cohereTranscribeRecognizer != null || parakeetReduxRecognizer != null || isParakeetV3LoadedLocked() || fluidSpeechRecognizer != null || canary1bV2Recognizer != null || isWhisperLoadedLocked()) return false
            SttEngine.PARAKEET_ULTRA ->
                if (isLocalVozLoadedLocked() || nemotronRecognizer != null || cohereTranscribeRecognizer != null || parakeetReduxRecognizer != null || isParakeetV3LoadedLocked() || fluidSpeechRecognizer != null || canary1bV2Recognizer != null || isWhisperLoadedLocked()) return false
            SttEngine.COHERE_TRANSCRIBE_2_NANO ->
                if (isLocalVozLoadedLocked() || nemotronRecognizer != null || parakeetUltraRecognizer != null || parakeetReduxRecognizer != null || isParakeetV3LoadedLocked() || fluidSpeechRecognizer != null || canary1bV2Recognizer != null || isWhisperLoadedLocked()) return false
            SttEngine.PARAKEET_REDUX ->
                if (isLocalVozLoadedLocked() || nemotronRecognizer != null || parakeetUltraRecognizer != null || cohereTranscribeRecognizer != null || isParakeetV3LoadedLocked() || fluidSpeechRecognizer != null || canary1bV2Recognizer != null || isWhisperLoadedLocked()) return false
            SttEngine.PARAKEET_V3 ->
                if (isLocalVozLoadedLocked() || nemotronRecognizer != null || parakeetUltraRecognizer != null || cohereTranscribeRecognizer != null || parakeetReduxRecognizer != null || fluidSpeechRecognizer != null || canary1bV2Recognizer != null || isWhisperLoadedLocked()) return false
            SttEngine.FLUID_SPEECH_PRO ->
                if (isLocalVozLoadedLocked() || nemotronRecognizer != null || parakeetUltraRecognizer != null || cohereTranscribeRecognizer != null || parakeetReduxRecognizer != null || isParakeetV3LoadedLocked() || canary1bV2Recognizer != null || isWhisperLoadedLocked()) return false
            SttEngine.CANARY_1B_V2 ->
                if (isLocalVozLoadedLocked() || nemotronRecognizer != null || parakeetUltraRecognizer != null || cohereTranscribeRecognizer != null || parakeetReduxRecognizer != null || isParakeetV3LoadedLocked() || fluidSpeechRecognizer != null || isWhisperLoadedLocked()) return false
            SttEngine.WHISPER_LARGE_V3_TURBO,
            SttEngine.WHISPER_LARGE_V3,
            SttEngine.WHISPER_MEDIUM,
            SttEngine.WHISPER_SMALL ->
                if (isLocalVozLoadedLocked() || nemotronRecognizer != null || parakeetUltraRecognizer != null || cohereTranscribeRecognizer != null || parakeetReduxRecognizer != null || isParakeetV3LoadedLocked() || fluidSpeechRecognizer != null || canary1bV2Recognizer != null) return false
            SttEngine.VOZ_EAR ->
                if (nemotronRecognizer != null || parakeetUltraRecognizer != null || cohereTranscribeRecognizer != null || parakeetReduxRecognizer != null || isParakeetV3LoadedLocked() || fluidSpeechRecognizer != null || canary1bV2Recognizer != null || isWhisperLoadedLocked()) return false
        }

        // Engines that do not use Ear (or use Remote Ear) do not keep local Ear resident
        if ((!activeSettings.usesEarLanguageId || activeSettings.isEffectiveRemoteEarActive) && ear != null) return false

        // Local AI checks (either CleanupTagger V3.1 or GemmaTextProcessor)
        if (!activeSettings.isLocalLlmEnabled && (gemmaProcessor != null || cleanupTaggerProcessor != null)) {
            return false
        }
        if (activeSettings.isLocalLlmEnabled) {
            if (activeSettings.selectedLlmModel == LlmModelChoice.CLEANUP_TAGGER_V3_1) {
                if (gemmaProcessor != null) return false
                if (cleanupTaggerProcessor != null && loadedCleanupTaggerAccelerator != activeSettings.hardwareAccelerator) return false
            } else {
                if (cleanupTaggerProcessor != null) return false
                if (loadedLlmChoice != null && loadedLlmChoice != activeSettings.selectedLlmModel) return false
            }
        }

        // Punctuation Restorer rules (bypassed whenever native punctuation or AI post-processing handles it)
        val activeLlmBypass = isActiveLlmReadyOnDisk(activeSettings) || isActiveRemoteLlmConfigured(activeSettings)
        val punctBlocked = activeEngine.hasNativePunctuation || activeLlmBypass || !activeSettings.punctEnabled
        if (punctBlocked && punctRestorer != null) return false
        if (!punctBlocked && loadedPunctModel != null && loadedPunctModel != activeSettings.selectedPunctModel) return false

        // Active STT download / config / accelerator match check
        val accel = activeSettings.hardwareAccelerator
        when (activeEngine) {
            SttEngine.NEMOTRON_3_5_LIVE -> {
                if (loadedNemotronChunkSize != null && loadedNemotronChunkSize != activeSettings.nemotronChunkSize) return false
                if (loadedNemotronAccelerator != null && loadedNemotronAccelerator != accel) return false
                if (DesertAntModelStorage.isNemotronChunkDownloaded(appContext, activeSettings.nemotronChunkSize) && nemotronRecognizer == null) return false
            }
            SttEngine.PARAKEET_ULTRA -> {
                if (loadedParakeetVariant != null && loadedParakeetVariant != activeSettings.parakeetUltraVariant) return false
                if (loadedParakeetAccelerator != null && loadedParakeetAccelerator != accel) return false
                if (DesertAntModelStorage.isParakeetVariantDownloaded(appContext, activeSettings.parakeetUltraVariant) && parakeetUltraRecognizer == null) return false
            }
            SttEngine.COHERE_TRANSCRIBE_2_NANO -> {
                if (loadedCohereVariant != null && loadedCohereVariant != activeSettings.cohereTranscribeVariant) return false
                if (loadedCohereAccelerator != null && loadedCohereAccelerator != accel) return false
                if (DesertAntModelStorage.isCohereVariantDownloaded(appContext, activeSettings.cohereTranscribeVariant) && cohereTranscribeRecognizer == null) return false
            }
            SttEngine.PARAKEET_REDUX -> {
                if (loadedParakeetReduxAccelerator != null && loadedParakeetReduxAccelerator != accel) return false
                if (DesertAntModelStorage.isModelDownloaded(appContext, DesertAntModel.PARAKEET_REDUX) && parakeetReduxRecognizer == null) return false
            }
            SttEngine.PARAKEET_V3 -> {
                if (loadedParakeetV3Variant != null && loadedParakeetV3Variant != activeSettings.parakeetV3Variant) return false
                if (loadedParakeetV3Accelerator != null && loadedParakeetV3Accelerator != accel) return false
                if (DesertAntModelStorage.isParakeetV3VariantDownloaded(appContext, activeSettings.parakeetV3Variant) && !isParakeetV3LoadedLocked()) return false
            }
            SttEngine.FLUID_SPEECH_PRO -> {
                if (loadedFluidSpeechVariant != null && loadedFluidSpeechVariant != activeSettings.fluidSpeechProVariant) return false
                if (loadedFluidSpeechMode != null && loadedFluidSpeechMode != activeSettings.fluidSpeechProMode) return false
                if (loadedFluidSpeechAccelerator != null && loadedFluidSpeechAccelerator != accel) return false
                if (DesertAntModelStorage.isFluidSpeechProVariantDownloaded(appContext, activeSettings.fluidSpeechProVariant) && fluidSpeechRecognizer == null) return false
            }
            SttEngine.CANARY_1B_V2 -> {
                if (loadedCanaryAccelerator != null && loadedCanaryAccelerator != accel) return false
                if (DesertAntModelStorage.isModelDownloaded(appContext, DesertAntModel.CANARY_1B_V2) && canary1bV2Recognizer == null) return false
            }
            SttEngine.WHISPER_LARGE_V3_TURBO,
            SttEngine.WHISPER_LARGE_V3,
            SttEngine.WHISPER_MEDIUM,
            SttEngine.WHISPER_SMALL -> {
                val wf = activeEngine.whisperFamily!!
                val variant = activeSettings.activeWhisperVariant(wf)
                if (loadedWhisperFamily != null && (loadedWhisperFamily != wf || loadedWhisperVariant != variant)) return false
                if (loadedWhisperAccelerator != null && loadedWhisperAccelerator != accel) return false
                if (DesertAntModelStorage.isWhisperVariantDownloaded(appContext, wf, variant) && !isWhisperLoadedLocked()) return false
            }
            SttEngine.VOZ_EAR -> {
                if (!activeSettings.remoteVozEnabled && (!isLocalVozLoadedLocked() || loadedVozVariant != activeSettings.vozVariant)) return false
                if (activeSettings.remoteVozEnabled && (!activeSettings.isRemoteVozConfigured || isLocalVozLoadedLocked())) return false
            }
        }

        val mem = evaluateMemoryPressure()
        if (!mem.isCriticalPressure) {
            if (activeSettings.usesEarLanguageId) {
                if (!activeSettings.remoteEarEnabled &&
                    DesertAntModelStorage.isModelDownloaded(appContext, DesertAntModel.EAR) &&
                    ear == null
                ) {
                    return false
                }
                if (activeSettings.remoteEarEnabled && ear != null) return false
            }
            if (!punctBlocked &&
                DesertAntModelStorage.isModelDownloaded(appContext, activeSettings.selectedPunctModel.desertAntModel) &&
                !isActivePunctLoadedLocked(activeSettings)
            ) {
                return false
            }
        }
        return true
    }

    private suspend fun resolveLanguageLocked(
        samples: FloatArray,
        activeSettings: ModelSettings,
        onStageProgress: ((String) -> Unit)?,
        onProgress: ((ProcessingProgress) -> Unit)? = null
    ): ResolvedLanguageOutcome {
        val fallbackLanguage = if (activeSettings.preferredLanguage in Voz.supportedLanguages) {
            activeSettings.preferredLanguage
        } else {
            ModelSettings.defaultPreferredLanguage()
        }

        val activeEngine = activeSettings.activeSttEngine
        if (activeEngine == SttEngine.COHERE_TRANSCRIBE_2_NANO) {
            return ResolvedLanguageOutcome(activeSettings.cohereLanguage, confidentDetection = true)
        }
        if (activeEngine.whisperFamily != null) {
            return ResolvedLanguageOutcome(activeSettings.whisperLanguage, confidentDetection = true)
        }
        if (!activeSettings.usesEarLanguageId) {
            return ResolvedLanguageOutcome(fallbackLanguage, confidentDetection = true)
        }
        val allowedLanguages = if (activeEngine == SttEngine.CANARY_1B_V2) {
            CANARY_SUPPORTED_LANGUAGES.toSet()
        } else {
            Voz.supportedLanguages
        }
        // Very short utterances do not have enough acoustic context for reliable language ID
        val minEarSamples = if (activeEngine == SttEngine.CANARY_1B_V2) 4_800 else 14_400
        if (samples.size < minEarSamples) {
            return ResolvedLanguageOutcome(fallbackLanguage, confidentDetection = false)
        }
        if (activeSettings.isEffectiveRemoteEarActive) {
            return try {
                setModelActiveStatusLocked(activeSettings, DesertAntModel.EAR, "Detecting language via Remote Ear...")
                onProgress?.invoke(
                    ProcessingProgress(
                        label = "Detecting language",
                        detail = "API · Ear",
                        stage = ProcessingStageKind.DETECTING_LANGUAGE,
                        isRemoteAi = true
                    )
                )
                onStageProgress?.invoke("Remote Ear")
                val maxRemoteSamples = if (activeEngine == SttEngine.CANARY_1B_V2) {
                    MAX_EAR_WINDOW_SAMPLES_CANARY
                } else {
                    MAX_EAR_WINDOW_SAMPLES
                }
                val rawEarInput = if (samples.size > maxRemoteSamples) {
                    samples.copyOfRange(0, maxRemoteSamples)
                } else {
                    samples
                }
                val earInput = conditionAudioWhenClearDisabled(rawEarInput)
                val outcome = OpenAiCompatibleClient.identifyLanguageRemote(
                    samples = earInput,
                    baseUrl = activeSettings.effectiveRemoteEarBaseUrl,
                    apiKey = activeSettings.effectiveRemoteEarApiKey,
                    model = activeSettings.remoteEarModel,
                    timeoutSeconds = activeSettings.effectiveRemoteEarTimeoutSeconds
                )
                val detected = outcome.languageCode
                    ?.trim()
                    ?.lowercase(Locale.ROOT)
                    ?.substringBefore('-')
                    ?.substringBefore('_')
                    ?.takeIf { it in allowedLanguages }
                if (detected != null) {
                    DebugLogManager.logInfo(TAG, "Remote Ear detected '$detected' in ${outcome.latencyMs}ms")
                    ResolvedLanguageOutcome(detected, confidentDetection = true)
                } else {
                    if (outcome.errorSummary != null) {
                        DebugLogManager.logWarn(TAG, "Remote Ear failed (${outcome.errorSummary}); falling back to $fallbackLanguage")
                    }
                    ResolvedLanguageOutcome(fallbackLanguage, confidentDetection = false)
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                DebugLogManager.logWarn(TAG, "Remote Ear failed, falling back to $fallbackLanguage", t)
                ResolvedLanguageOutcome(fallbackLanguage, confidentDetection = false)
            }
        }
        if (activeEngine == SttEngine.CANARY_1B_V2 &&
            !DesertAntModelStorage.isModelDownloaded(appContext, DesertAntModel.EAR)
        ) {
            val dlNow = ModelDownloadManager.sessionState.value
            val earInActiveQueue = dlNow.isRunning && (
                dlNow.activeModel == DesertAntModel.EAR ||
                    dlNow.modelStatuses[DesertAntModel.EAR] in setOf(
                        ModelQueueStatus.QUEUED,
                        ModelQueueStatus.DOWNLOADING,
                        ModelQueueStatus.VERIFYING
                    )
                )
            if (earInActiveQueue) {
                onProgress?.invoke(
                    ProcessingProgress(
                        label = "Downloading Ear",
                        detail = "10 MB · Auto lang",
                        stage = ProcessingStageKind.LOADING_MODEL
                    )
                )
                onStageProgress?.invoke("Downloading Ear")
                val waitDeadlineMs = SystemClock.elapsedRealtime() + 8_000L
                while (SystemClock.elapsedRealtime() < waitDeadlineMs) {
                    if (DesertAntModelStorage.isModelDownloaded(appContext, DesertAntModel.EAR)) break
                    val dlState = ModelDownloadManager.sessionState.value
                    val stillDownloadingEar = dlState.isRunning && (
                        dlState.activeModel == DesertAntModel.EAR ||
                            dlState.modelStatuses[DesertAntModel.EAR] in setOf(
                                ModelQueueStatus.QUEUED,
                                ModelQueueStatus.DOWNLOADING,
                                ModelQueueStatus.VERIFYING
                            )
                        )
                    if (!stillDownloadingEar) break
                    delay(150L)
                }
            }
        }
        if (!DesertAntModelStorage.isModelDownloaded(appContext, DesertAntModel.EAR)) {
            DebugLogManager.logWarn(TAG, "Ear not downloaded for ${activeEngine.id}; falling back to $fallbackLanguage")
            return ResolvedLanguageOutcome(fallbackLanguage, confidentDetection = false)
        }

        var mem = evaluateMemoryPressure()
        if (ear == null && mem.jvmFreeHeadroomMb < 32L) {
            System.gc()
            mem = evaluateMemoryPressure()
        }
        if (EarLanguageSelector.shouldSkipEarForMemory(
                systemLowMemoryFlag = mem.systemLowMemoryFlag,
                jvmFreeHeadroomMb = mem.jvmFreeHeadroomMb,
                earAlreadyLoaded = ear != null
            )
        ) {
            DebugLogManager.logWarn(
                TAG,
                "Skipping Ear language ID due to severe memory pressure (lowMem=${mem.systemLowMemoryFlag}, jvmFree=${mem.jvmFreeHeadroomMb}MB); using $fallbackLanguage"
            )
            return ResolvedLanguageOutcome(fallbackLanguage, confidentDetection = false)
        }

        val earInstance = ear ?: run {
            val earDir = DesertAntModelStorage.modelRevisionDir(appContext, DesertAntModel.EAR).absolutePath
            try {
                Ear(appContext, earDir).also { ear = it }
            } catch (t: Throwable) {
                DebugLogManager.logWarn(TAG, "Failed to dynamically load Ear: ${t.message}")
                return ResolvedLanguageOutcome(fallbackLanguage, confidentDetection = false)
            }
        }

        return try {
            setModelActiveStatusLocked(activeSettings, DesertAntModel.EAR, "Detecting language with Ear...")
            onProgress?.invoke(
                ProcessingProgress(
                    label = "Detecting language",
                    detail = "Ear",
                    stage = ProcessingStageKind.DETECTING_LANGUAGE
                )
            )
            onStageProgress?.invoke("Ear")
            val maxSamples = when {
                mem.isJvmHeapTight -> TIGHT_HEAP_EAR_WINDOW_SAMPLES
                activeEngine == SttEngine.CANARY_1B_V2 -> MAX_EAR_WINDOW_SAMPLES_CANARY
                else -> MAX_EAR_WINDOW_SAMPLES
            }
            val rawEarInput = if (samples.size > maxSamples) {
                samples.copyOfRange(0, maxSamples)
            } else {
                samples
            }
            val earInput = conditionAudioWhenClearDisabled(rawEarInput)
            val earWindows = if (earInput.size <= MAX_EAR_WINDOW_SAMPLES_CANARY) 1 else 2
            val detection = earInstance.identify(
                samples = earInput,
                sampleRate = SAMPLE_RATE_HZ,
                options = ai.desertant.ear.Options(windows = earWindows)
            )
            earWarmedUp = true
            val candidateScores = detection.candidates.map {
                EarCandidateScore(language = it.language, probability = it.probability)
            }.ifEmpty {
                val fallbackTop = detection.language
                if (fallbackTop != null) {
                    listOf(EarCandidateScore(language = fallbackTop, probability = detection.confidence))
                } else {
                    emptyList()
                }
            }
            val selection = EarLanguageSelector.select(
                candidates = candidateScores,
                isReliable = detection.isReliable,
                allowedLanguages = allowedLanguages,
                fallbackLanguage = fallbackLanguage
            )
            DebugLogManager.logInfo(
                TAG,
                "Ear -> '${selection.language}' (reason=${selection.reason}, detected=${selection.detectedByEar}, " +
                    "reliable=${detection.isReliable}, samples=${earInput.size}, " +
                    "top=[${EarLanguageSelector.formatTopCandidatesForLog(candidateScores)}], engine=${activeEngine.id})"
            )
            ResolvedLanguageOutcome(selection.language, confidentDetection = selection.detectedByEar)
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            Log.w(TAG, "Ear language detection failed, falling back to $fallbackLanguage: ${t.message}")
            DebugLogManager.logWarn(TAG, "Ear language detection failed, falling back to $fallbackLanguage", t)
            closeEarLocked()
            System.gc()
            ResolvedLanguageOutcome(fallbackLanguage, confidentDetection = false)
        }
    }

    private suspend fun runVozWithRetryLocked(
        samples: FloatArray,
        language: String,
        customVocabulary: List<String>,
        activeSettings: ModelSettings
    ): Transcription {
        if (activeSettings.parakeetUltraModeEnabled) {
            return runParakeetWithRetryLocked(
                samples = samples,
                customVocabulary = customVocabulary,
                activeSettings = activeSettings
            )
        }
        if (activeSettings.cohereTranscribeModeEnabled) {
            return runCohereTranscribeWithRetryLocked(
                samples = samples,
                activeSettings = activeSettings
            )
        }
        if (activeSettings.parakeetReduxModeEnabled) {
            return runParakeetReduxWithRetryLocked(
                samples = samples,
                customVocabulary = customVocabulary,
                activeSettings = activeSettings
            )
        }
        if (activeSettings.isRemoteVozActive) {
            val outcome = OpenAiCompatibleClient.transcribeAudioRemote(
                samples = samples,
                baseUrl = activeSettings.remoteVozBaseUrl,
                apiKey = activeSettings.remoteVozApiKey,
                model = activeSettings.remoteVozModel,
                language = language,
                customVocabulary = customVocabulary,
                timeoutSeconds = activeSettings.remoteVozTimeoutSeconds
            )
            val tx = outcome.transcription
            if (tx != null) {
                if (tx.text.isBlank() && language.isNotBlank() && hasUsableSpeech(samples, minSpeechFrames = 8)) {
                    DebugLogManager.logWarn(
                        TAG,
                        "Remote Voz (${activeSettings.remoteVozModel}) returned blank text with language='$language' on voiced audio; retrying once with auto-detect"
                    )
                    val retryOutcome = OpenAiCompatibleClient.transcribeAudioRemote(
                        samples = samples,
                        baseUrl = activeSettings.remoteVozBaseUrl,
                        apiKey = activeSettings.remoteVozApiKey,
                        model = activeSettings.remoteVozModel,
                        language = null,
                        customVocabulary = customVocabulary,
                        timeoutSeconds = activeSettings.remoteVozTimeoutSeconds
                    )
                    val retryTx = retryOutcome.transcription
                    if (retryTx != null && retryTx.text.isNotBlank()) {
                        DebugLogManager.logInfo(
                            TAG,
                            "Remote Voz (${activeSettings.remoteVozModel}) auto-detect retry recovered ${retryTx.text.length} chars in ${retryOutcome.latencyMs}ms"
                        )
                        return retryTx
                    }
                }
                DebugLogManager.logInfo(
                    TAG,
                    "Remote Voz (${activeSettings.remoteVozModel}) transcribed ${tx.text.length} chars (${tx.words.size} timed words) in ${outcome.latencyMs}ms"
                )
                return tx
            }
            throw IllegalStateException("Remote Voz failed: ${outcome.errorSummary ?: "Empty response"}")
        }

        if (!isLocalVozLoadedLocked() || loadedVozVariant != activeSettings.vozVariant) {
            ensureVozLocked(activeSettings, warmUp = false)
        }
        val activeLiteRt = vozLiteRt
        val activeAntVoz = voz
        if (activeLiteRt == null && activeAntVoz == null) {
            throw IllegalStateException(
                "Voz speech engine could not be initialized" + (lastVozLoadError?.let { ": $it" } ?: ".")
            )
        }

        suspend fun runCurrentVoz(audio: FloatArray): Transcription {
            return if (activeLiteRt != null) {
                activeLiteRt.transcribe(audio, customVocabulary)
            } else {
                activeAntVoz!!.transcribeWithContext(
                    samples = audio,
                    sampleRate = SAMPLE_RATE_HZ,
                    language = language,
                    customVocabulary = customVocabulary
                )
            }
        }

        return try {
            runCurrentVoz(samples).also {
                vozWarmedUp = true
            }
        } catch (firstError: Throwable) {
            // A cancelled dictation must never trigger the expensive "shed all sessions + reload Voz" recovery path.
            if (firstError is CancellationException) throw firstError
            Log.w(TAG, "Voz inference failed on first attempt (${firstError.message}); freeing auxiliary RAM and retrying.")
            DebugLogManager.logWarn(
                TAG,
                "Voz inference failed on first attempt; shedding auxiliary sessions, switching to safe memory mode, and retrying",
                firstError
            )
            // Free all optional native sessions & compact JVM heap before retrying Voz
            closeEarLocked()
            closePunctLocked()
            closeAllLlmLocked()
            closeAllSttExceptLocked(null)
            System.gc()
            System.runFinalization()

            // Re-configure native runtime with conservative thread count / low-memory safe flags
            applyHardwareAcceleratorSettingsLocked(activeSettings.hardwareAccelerator, lowMemoryPressure = true)

            if (!ensureVozLocked(activeSettings, warmUp = false)) {
                throw IllegalStateException("Transcription failed after re-initialization: ${firstError.message}", firstError)
            }
            val retryLiteRt = vozLiteRt
            val retryAntVoz = voz
            if (retryLiteRt == null && retryAntVoz == null) {
                throw IllegalStateException("Voz unavailable on retry.", firstError)
            }
            suspend fun runRetryVoz(audio: FloatArray): Transcription {
                return if (retryLiteRt != null) {
                    retryLiteRt.transcribe(audio, customVocabulary)
                } else {
                    retryAntVoz!!.transcribeWithContext(audio, SAMPLE_RATE_HZ, language, customVocabulary)
                }
            }

            // If the chunk is > 10s, split it at the best silence valley on retry to halve peak native & FFI memory
            if (samples.size > 10 * 16_000) {
                val decision = findBestSplitDecision(
                    samples = samples,
                    rangeStart = samples.size / 3,
                    rangeEndExclusive = (samples.size * 2) / 3
                )
                val mid = decision.sampleIndex.coerceIn(samples.size / 3, (samples.size * 2) / 3)
                val halfOverlap = if (decision.cutKind == CutKind.VALLEY_OVERLAP) {
                    min(FORCED_CUT_OVERLAP_SAMPLES / 2, samples.size / 8)
                } else {
                    0
                }
                val leftEnd = min(samples.size, mid + halfOverlap)
                val rightStart = max(0, mid - halfOverlap)
                val leftRaw = samples.copyOfRange(0, leftEnd)
                val rightRaw = samples.copyOfRange(rightStart, samples.size)
                val leftPrep = prepareChunkForInferenceWithOffset(
                    samples = leftRaw,
                    minLeadSilencePadSamples = 5_120,
                    minTailSilencePadSamples = 10_240,
                    minTotalSamples = 25_600
                )
                val rightPrep = prepareChunkForInferenceWithOffset(
                    samples = rightRaw,
                    minLeadSilencePadSamples = 5_120,
                    minTailSilencePadSamples = 10_240,
                    minTotalSamples = 25_600
                )
                val t1 = runRetryVoz(leftPrep.samples)
                System.gc()
                val t2 = runRetryVoz(rightPrep.samples)
                val seg1 = buildChunkTranscriptionSegment(
                    transcription = t1,
                    chunkStartSample = 0L,
                    rawChunkSampleCount = leftRaw.size,
                    prependedLeadSamples = leftPrep.prependedLeadSamples,
                    customVocabulary = customVocabulary,
                    sampleRateHz = SAMPLE_RATE_HZ
                )
                val seg2 = buildChunkTranscriptionSegment(
                    transcription = t2,
                    chunkStartSample = rightStart.toLong(),
                    rawChunkSampleCount = rightRaw.size,
                    prependedLeadSamples = rightPrep.prependedLeadSamples,
                    nominalCutSampleBefore = mid.toLong(),
                    cutKindBefore = decision.cutKind,
                    customVocabulary = customVocabulary,
                    sampleRateHz = SAMPLE_RATE_HZ
                )
                val merged = mergeTimestampedChunkSegmentsWithTelemetry(
                    segments = listOf(seg1, seg2),
                    language = language,
                    customVocabulary = customVocabulary
                )
                val mergedVozWords = merged.words.map { w -> Word(w.text, w.startSec, w.endSec) }
                vozWarmedUp = true
                Transcription(
                    text = merged.text,
                    words = mergedVozWords,
                    duration = samples.size.toDouble() / SAMPLE_RATE_HZ
                )
            } else {
                runRetryVoz(samples).also {
                    vozWarmedUp = true
                }
            }
        }
    }

    private suspend fun runParakeetWithRetryLocked(
        samples: FloatArray,
        customVocabulary: List<String>,
        activeSettings: ModelSettings
    ): Transcription {
        val activeVariant = activeSettings.parakeetUltraVariant
        val firstRecognizer = if (parakeetUltraRecognizer != null && loadedParakeetVariant == activeVariant) {
            parakeetUltraRecognizer
        } else {
            ensureParakeetUltraLocked(activeSettings)
            parakeetUltraRecognizer
        } ?: throw IllegalStateException(
            "Parakeet Ultra (${activeVariant.shortLabel}) could not be initialized" +
                (lastParakeetLoadError?.let { ": $it" } ?: ".")
        )

        return try {
            firstRecognizer.transcribe(
                samples = samples,
                customVocabulary = customVocabulary
            )
        } catch (firstError: Throwable) {
            if (firstError is CancellationException) throw firstError
            Log.w(
                TAG,
                "Parakeet Ultra (${activeVariant.shortLabel}) inference failed (${firstError.message}); freeing auxiliary RAM and retrying."
            )
            DebugLogManager.logWarn(
                TAG,
                "Parakeet Ultra (${activeVariant.shortLabel}) inference failed on first attempt; shedding sessions and retrying in safe memory mode",
                firstError
            )
            closeEarLocked()
            closePunctLocked()
            closeAllLlmLocked()
            closeAllSttExceptLocked(null)
            System.gc()
            System.runFinalization()

            applyHardwareAcceleratorSettingsLocked(activeSettings.hardwareAccelerator, lowMemoryPressure = true)
            if (!ensureParakeetUltraLocked(activeSettings, forceLowMemory = true)) {
                val retryDetail = lastParakeetLoadError?.let { " ($it)" } ?: ""
                throw IllegalStateException(
                    "Parakeet Ultra transcription failed after re-initialization$retryDetail: ${firstError.message}",
                    firstError
                )
            }
            val retryRecognizer = parakeetUltraRecognizer
                ?: throw IllegalStateException("Parakeet Ultra unavailable on retry.", firstError)
            retryRecognizer.transcribe(
                samples = samples,
                customVocabulary = customVocabulary
            )
        }
    }

    private suspend fun runCohereTranscribeWithRetryLocked(
        samples: FloatArray,
        activeSettings: ModelSettings
    ): Transcription {
        val activeVariant = activeSettings.cohereTranscribeVariant
        val languageArg = if (activeSettings.cohereAutoLanguage) null else activeSettings.cohereLanguage
        val transcriptMode = activeSettings.cohereTranscriptMode
        val firstRecognizer = if (cohereTranscribeRecognizer != null && loadedCohereVariant == activeVariant) {
            cohereTranscribeRecognizer
        } else {
            ensureCohereTranscribeLocked(activeSettings)
            cohereTranscribeRecognizer
        } ?: throw IllegalStateException(
            "Cohere Transcribe 2 Nano (${activeVariant.shortLabel}) could not be initialized" +
                (lastCohereLoadError?.let { ": $it" } ?: ".")
        )

        return try {
            firstRecognizer.transcribe(
                samples = samples,
                languageCode = languageArg,
                mode = transcriptMode
            )
        } catch (firstError: Throwable) {
            if (firstError is CancellationException) throw firstError
            Log.w(
                TAG,
                "Cohere Transcribe 2 Nano (${activeVariant.shortLabel}) inference failed (${firstError.message}); freeing auxiliary RAM and retrying."
            )
            DebugLogManager.logWarn(
                TAG,
                "Cohere Transcribe 2 Nano (${activeVariant.shortLabel}) inference failed on first attempt; shedding sessions and retrying in safe memory mode",
                firstError
            )
            closeEarLocked()
            closePunctLocked()
            closeAllLlmLocked()
            closeAllSttExceptLocked(null)
            System.gc()
            System.runFinalization()

            if (!ensureCohereTranscribeLocked(activeSettings, forceLowMemory = true)) {
                val retryDetail = lastCohereLoadError?.let { " ($it)" } ?: ""
                throw IllegalStateException(
                    "Cohere Transcribe 2 Nano transcription failed after re-initialization$retryDetail: ${firstError.message}",
                    firstError
                )
            }
            val retryRecognizer = cohereTranscribeRecognizer
                ?: throw IllegalStateException("Cohere Transcribe 2 Nano unavailable on retry.", firstError)
            retryRecognizer.transcribe(
                samples = samples,
                languageCode = languageArg,
                mode = transcriptMode
            )
        }
    }

    private suspend fun runParakeetReduxWithRetryLocked(
        samples: FloatArray,
        customVocabulary: List<String>,
        activeSettings: ModelSettings
    ): Transcription {
        val firstRecognizer = parakeetReduxRecognizer ?: run {
            ensureParakeetReduxLocked(activeSettings)
            parakeetReduxRecognizer
        } ?: throw IllegalStateException(
            "Parakeet Redux could not be initialized" +
                (lastParakeetReduxLoadError?.let { ": $it" } ?: ".")
        )

        return try {
            firstRecognizer.transcribe(
                samples = samples,
                customVocabulary = customVocabulary
            )
        } catch (firstError: Throwable) {
            if (firstError is CancellationException) throw firstError
            Log.w(
                TAG,
                "Parakeet Redux inference failed (${firstError.message}); freeing auxiliary RAM and retrying."
            )
            DebugLogManager.logWarn(
                TAG,
                "Parakeet Redux inference failed on first attempt; shedding sessions and retrying in safe memory mode",
                firstError
            )
            closeEarLocked()
            closePunctLocked()
            closeAllLlmLocked()
            closeAllSttExceptLocked(null)
            System.gc()
            System.runFinalization()

            if (!ensureParakeetReduxLocked(activeSettings, forceLowMemory = true)) {
                val retryDetail = lastParakeetReduxLoadError?.let { " ($it)" } ?: ""
                throw IllegalStateException(
                    "Parakeet Redux transcription failed after re-initialization$retryDetail: ${firstError.message}",
                    firstError
                )
            }
            val retryRecognizer = parakeetReduxRecognizer
                ?: throw IllegalStateException("Parakeet Redux unavailable on retry.", firstError)
            retryRecognizer.transcribe(
                samples = samples,
                customVocabulary = customVocabulary
            )
        }
    }

    private suspend fun ensureVozLocked(activeSettings: ModelSettings, warmUp: Boolean): Boolean {
        if (activeSettings.isRemoteVozActive) {
            if (isLocalVozLoadedLocked()) closeVozLocked()
            return true
        }
        if (activeSettings.remoteVozEnabled) {
            if (isLocalVozLoadedLocked()) closeVozLocked()
            return false
        }
        val effectiveSettings = if (DesertAntModelStorage.isVozVariantDownloaded(appContext, activeSettings.vozVariant)) {
            activeSettings
        } else {
            recoverActiveSttVariantIfNeeded(activeSettings)
        }
        val targetVariant = effectiveSettings.vozVariant
        if (!DesertAntModelStorage.isVozVariantDownloaded(appContext, targetVariant)) {
            closeVozLocked()
            return false
        }
        if (loadedVozVariant != null && loadedVozVariant != targetVariant) {
            closeVozLocked()
        }

        if (!isLocalVozLoadedLocked()) {
            try {
                lastVozLoadError = null
                val mem = evaluateMemoryPressure()
                if (mem.isJvmHeapTight) {
                    System.gc()
                }
                updateSingleModelStateLocked(
                    activeSettings = activeSettings,
                    model = DesertAntModel.VOZ,
                    state = ModelLoadState.LOADING,
                    message = "Loading Voz (${targetVariant.shortLabel})..."
                )
                DebugLogManager.logInfo(
                    TAG,
                    "Loading Voz (${targetVariant.id}, ${targetVariant.revision}) into RAM...",
                    includeMemory = true
                )
                val vozDir = DesertAntModelStorage.vozRevisionDir(appContext, targetVariant)
                when (targetVariant) {
                    VozVariant.ANT_INT8 -> {
                        voz = Voz(appContext, vozDir.absolutePath)
                        loadedVozVariant = VozVariant.ANT_INT8
                    }
                    VozVariant.LITERT_FP16 -> {
                        vozLiteRt = VozLiteRtRecognizer(
                            context = appContext,
                            modelDir = vozDir,
                            accelerator = activeSettings.hardwareAccelerator,
                            lowMemoryPressure = mem.isAnyMemoryTight
                        )
                        loadedVozVariant = VozVariant.LITERT_FP16
                    }
                }
                // Both Ant Kernels 7.1.0 and VozLiteRtRecognizer (with persistent AoT/XNNPACK caches)
                // initialize directly — skip the redundant 200ms dummy silence transcription pass.
                vozWarmedUp = true
                DebugLogManager.logInfo(
                    TAG,
                    "Voz (${targetVariant.id}) loaded into RAM (${activeSttBackendSummaryLocked(effectiveSettings)})",
                    includeMemory = true
                )
            } catch (t: Throwable) {
                lastVozLoadError = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
                Log.e(TAG, "Failed to initialize Voz (${targetVariant.id}): ${t.message}", t)
                DebugLogManager.logError(TAG, "Failed to initialize Voz (${targetVariant.id})", t)
                closeVozLocked()
                return false
            }
        }
        return isLocalVozLoadedLocked()
    }

    private suspend fun ensureAuxiliaryModelsLocked(
        activeSettings: ModelSettings,
        warmUp: Boolean,
        preloadLlmIfCoResident: Boolean = false
    ) {
        val mem = evaluateMemoryPressure()
        val activeLlmOnDisk = isActiveLlmReadyOnDisk(activeSettings)
        val activeLlmBypass = activeLlmOnDisk ||
            isActiveRemoteLlmConfigured(activeSettings)

        if (mem.isCriticalPressure) {
            DebugLogManager.logInfo(
                TAG,
                "Critical memory pressure detected (jvmFree=${mem.jvmFreeHeadroomMb}MB, sysAvail=${mem.systemAvailMb}MB); auxiliary models will stage on-demand"
            )
        }

        // Ear (skip native load when Ear runs remotely via API or active engine does not use Ear)
        if (!activeSettings.usesEarLanguageId || activeSettings.remoteEarEnabled) {
            if (ear != null) closeEarLocked()
        } else if (activeSettings.usesEarLanguageId && DesertAntModelStorage.isModelDownloaded(appContext, DesertAntModel.EAR)) {
            if (ear == null && !EarLanguageSelector.shouldSkipEarForMemory(
                    systemLowMemoryFlag = mem.systemLowMemoryFlag,
                    jvmFreeHeadroomMb = mem.jvmFreeHeadroomMb,
                    earAlreadyLoaded = false
                )
            ) {
                try {
                    updateSingleModelStateLocked(
                        activeSettings = activeSettings,
                        model = DesertAntModel.EAR,
                        state = ModelLoadState.LOADING,
                        message = "Loading Ear language detector..."
                    )
                    val earDir = DesertAntModelStorage.modelRevisionDir(appContext, DesertAntModel.EAR).absolutePath
                    ear = Ear(appContext, earDir)
                    earWarmedUp = false
                    DebugLogManager.logInfo(TAG, "Ear model loaded into RAM", includeMemory = true)
                } catch (t: Throwable) {
                    Log.w(TAG, "Could not initialize Ear: ${t.message}")
                    DebugLogManager.logError(TAG, "Could not initialize Ear model", t)
                    closeEarLocked()
                }
            }
            val currentEar = ear
            if (warmUp && currentEar != null && !earWarmedUp && !mem.isCriticalPressure) {
                try {
                    updateSingleModelStateLocked(
                        activeSettings = activeSettings,
                        model = DesertAntModel.EAR,
                        state = ModelLoadState.LOADING,
                        message = "Warming up Ear language detector..."
                    )
                    val warmupSilence = FloatArray(3_200)
                    currentEar.identify(
                        samples = warmupSilence,
                        sampleRate = SAMPLE_RATE_HZ,
                        options = ai.desertant.ear.Options(windows = 1)
                    )
                    earWarmedUp = true
                } catch (t: Throwable) {
                    if (t is CancellationException) throw t
                    Log.w(TAG, "Ear warm-up deferred: ${t.message}")
                    DebugLogManager.logWarn(TAG, "Ear warm-up deferred", t)
                }
            }
        } else if (!activeSettings.usesEarLanguageId) {
            closeEarLocked()
        }

        // Punctuation Restorer (Punct XLM-R or MiniLM V2 on NPU/XNNPACK)
        // Never keep a punctuation restorer loaded in RAM when AI post-processing or native punctuation is active
        val selectedPunct = activeSettings.selectedPunctModel
        val selectedPunctModel = selectedPunct.desertAntModel
        if (activeLlmBypass || activeSettings.activeSttEngine.hasNativePunctuation) {
            if (punctRestorer != null) {
                DebugLogManager.logInfo(TAG, "Unloading ${loadedPunctModel?.shortLabel ?: "Punct"} because ${if (activeLlmBypass) "AI post-processing" else activeSettings.activeSttEngine.title} handles punctuation & formatting")
                closePunctLocked()
            }
        } else if (activeSettings.punctEnabled && DesertAntModelStorage.isModelDownloaded(appContext, selectedPunctModel)) {
            if (loadedPunctModel != null && loadedPunctModel != selectedPunct) {
                closePunctLocked()
            }
            if (punctRestorer == null && !mem.isCriticalPressure) {
                try {
                    updateSingleModelStateLocked(
                        activeSettings = activeSettings,
                        model = selectedPunctModel,
                        state = ModelLoadState.LOADING,
                        message = "Loading ${selectedPunct.shortLabel} text cleanup model..."
                    )
                    val punctDir = DesertAntModelStorage.modelRevisionDir(appContext, selectedPunctModel)
                    punctRestorer = PunctuationRestorer(
                        context = appContext,
                        modelDir = punctDir,
                        accelerator = activeSettings.hardwareAccelerator,
                        lowMemoryPressure = mem.isAnyMemoryTight,
                        modelChoice = selectedPunct
                    )
                    loadedPunctModel = selectedPunct
                    punctWarmedUp = false
                    DebugLogManager.logInfo(TAG, "${selectedPunct.shortLabel} model loaded into RAM", includeMemory = true)
                } catch (t: Throwable) {
                    Log.w(TAG, "Could not initialize ${selectedPunct.shortLabel}: ${t.message}")
                    DebugLogManager.logError(TAG, "Could not initialize ${selectedPunct.shortLabel} model", t)
                    closePunctLocked()
                }
            }
            val currentPunct = punctRestorer
            if (warmUp && currentPunct != null && !punctWarmedUp && !mem.isCriticalPressure) {
                try {
                    updateSingleModelStateLocked(
                        activeSettings = activeSettings,
                        model = selectedPunctModel,
                        state = ModelLoadState.LOADING,
                        message = "Warming up ${selectedPunct.shortLabel}..."
                    )
                    currentPunct.warmUp()
                    punctWarmedUp = true
                } catch (t: Throwable) {
                    if (t is CancellationException) throw t
                    Log.w(TAG, "${selectedPunct.shortLabel} warm-up deferred: ${t.message}")
                    DebugLogManager.logWarn(TAG, "${selectedPunct.shortLabel} warm-up deferred", t)
                }
            }
        } else if (!activeSettings.punctEnabled) {
            closePunctLocked()
        }

        // Single Selected On-Device Local AI Model (CleanupTagger V3.1 ONNX, llama.cpp GGUF, or LiteRT-LM)
        val selectedLlm = activeSettings.selectedLlmModel
        if (!activeSettings.isLocalLlmEnabled) {
            closeAllLlmLocked()
        } else if (selectedLlm == LlmModelChoice.CLEANUP_TAGGER_V3_1) {
            closeGemmaLocked()
            if (loadedCleanupTaggerAccelerator != null && loadedCleanupTaggerAccelerator != activeSettings.hardwareAccelerator) {
                closeCleanupTaggerLocked()
            }
        } else {
            closeCleanupTaggerLocked()
            if (isGemmaSelectionMismatchLocked(activeSettings)) {
                closeGemmaLocked()
            }
        }

        if (activeLlmOnDisk) {
            val llmMem = evaluateMemoryPressure()
            if (selectedLlm == LlmModelChoice.CLEANUP_TAGGER_V3_1) {
                if (preloadLlmIfCoResident && !isActiveLlmLoadedLocked(activeSettings) && !llmMem.isCriticalPressure) {
                    updateSingleModelStateLocked(
                        activeSettings = activeSettings,
                        model = selectedLlm.desertAntModel,
                        state = ModelLoadState.LOADING,
                        message = "Loading ${selectedLlm.title}..."
                    )
                    ensureCleanupTaggerLocked(activeSettings)
                }
            } else {
                val canKeepCoResident = llmMem.canKeepVozAndLlmCoResident(
                    llmChoice = selectedLlm,
                    vozAlreadyLoaded = isAnySttLoadedLocked(),
                    llmAlreadyLoaded = gemmaProcessor != null
                )
                if (gemmaProcessor == null && preloadLlmIfCoResident && canKeepCoResident) {
                    try {
                        val backendLoadHint = if (selectedLlm.runtimeBackend == LlmRuntimeBackend.LLAMA_CPP) {
                            "on llama.cpp"
                        } else {
                            "on LiteRT-LM"
                        }
                        updateSingleModelStateLocked(
                            activeSettings = activeSettings,
                            model = selectedLlm.desertAntModel,
                            state = ModelLoadState.LOADING,
                            message = "Loading ${selectedLlm.title} $backendLoadHint..."
                        )
                        val modelDir = DesertAntModelStorage.modelRevisionDir(appContext, selectedLlm.desertAntModel)
                        gemmaProcessor = GemmaTextProcessor(
                            context = appContext,
                            modelDir = modelDir,
                            accelerator = activeSettings.hardwareAccelerator,
                            memoryMode = llmMem.gemmaMemoryMode,
                            llmChoice = selectedLlm
                        )
                        loadedLlmChoice = selectedLlm
                        lastGemmaLoadError = null
                        gemmaWarmedUp = false
                        DebugLogManager.logInfo(
                            TAG,
                            "${selectedLlm.title} loaded into RAM (${gemmaProcessor?.activeBackendSummary}, memMode=${llmMem.gemmaMemoryMode})",
                            includeMemory = true
                        )
                    } catch (t: Throwable) {
                        Log.w(TAG, "Could not pre-load ${selectedLlm.title} (will retry dynamically): ${t.message}")
                        DebugLogManager.logError(TAG, "Could not pre-load ${selectedLlm.title}", t)
                        closeGemmaLocked()
                    }
                } else if (gemmaProcessor != null && !canKeepCoResident) {
                    DebugLogManager.logInfo(
                        TAG,
                        "Releasing co-resident ${selectedLlm.title} to preserve Voz RAM headroom (sysAvail=${llmMem.systemAvailMb}MB)"
                    )
                    closeGemmaLocked()
                } else if (gemmaProcessor == null) {
                    DebugLogManager.logInfo(
                        TAG,
                        "Keeping ${selectedLlm.title} on zero-RAM standby until recording starts (sysAvail=${llmMem.systemAvailMb}MB, total=${llmMem.systemTotalMb}MB)"
                    )
                }

                val currentGemma = gemmaProcessor
                if (warmUp && currentGemma != null && !gemmaWarmedUp && !llmMem.isCriticalPressure) {
                    try {
                        updateSingleModelStateLocked(
                            activeSettings = activeSettings,
                            model = selectedLlm.desertAntModel,
                            state = ModelLoadState.LOADING,
                            message = "Warming up ${selectedLlm.title} & caching system prompt (${currentGemma.activeBackendSummary})..."
                        )
                        currentGemma.warmUp(
                            preset = activeSettings.gemmaPromptPreset,
                            customPrompt = activeSettings.gemmaCustomPrompt,
                            customVocabulary = activeSettings.customVocabulary,
                            disableThinking = activeSettings.gemmaDisableThinking,
                            adaptiveThinking = activeSettings.gemmaAdaptiveThinking,
                            thinkingEffort = activeSettings.localThinkingEffort
                        )
                        gemmaWarmedUp = true
                    } catch (t: Throwable) {
                        if (t is CancellationException) throw t
                        Log.w(TAG, "${selectedLlm.title} warm-up deferred: ${t.message}")
                        DebugLogManager.logWarn(TAG, "${selectedLlm.title} warm-up deferred", t)
                    }
                }
            }
        }
    }

    private suspend fun runPostProcessingStagesLocked(
        text: String,
        resolvedLanguage: String,
        activeSettings: ModelSettings,
        dynamicStageRelease: Boolean,
        onStageProgress: ((String) -> Unit)?,
        onProgress: ((ProcessingProgress) -> Unit)? = null,
        precedingCleanedTail: String? = null,
        applyLeadingCursorContinuation: Boolean = true
    ): String {
        if (text.isBlank()) return text
        var current = text
        val activeLocalLlm = isActiveLlmReadyOnDisk(activeSettings)
        val activeRemoteLlm = !activeLocalLlm && isActiveRemoteLlmConfigured(activeSettings)

        // When AI post-processing (remote OpenAI-compatible API or Gemma 4 E2B) is active,
        // never load or run Punct alongside it (the LLM handles punctuation & formatting in one pass).
        if (activeRemoteLlm || activeLocalLlm) {
            if (punctRestorer != null) {
                closePunctLocked()
            }
            val (llmResult, llmSucceeded) = when {
                activeRemoteLlm -> runRemoteOpenAiLlmLocked(
                    text = current,
                    language = resolvedLanguage,
                    activeSettings = activeSettings,
                    onStageProgress = onStageProgress,
                    onProgress = onProgress,
                    precedingCleanedTail = precedingCleanedTail,
                    applyLeadingCursorContinuation = applyLeadingCursorContinuation
                )
                else -> runGemmaLocked(
                    text = current,
                    language = resolvedLanguage,
                    activeSettings = activeSettings,
                    dynamicStageRelease = dynamicStageRelease,
                    onStageProgress = onStageProgress,
                    onProgress = onProgress,
                    precedingCleanedTail = precedingCleanedTail,
                    applyLeadingCursorContinuation = applyLeadingCursorContinuation,
                    keepWarmForStreamingOverlap = false
                )
            }
            current = llmResult
            if (!activeSettings.activeSttEngine.hasNativePunctuation &&
                !llmSucceeded &&
                activeSettings.punctEnabled &&
                DesertAntModelStorage.isModelDownloaded(appContext, activeSettings.selectedPunctModel.desertAntModel)
            ) {
                current = runPunctLocked(
                    text = current,
                    language = resolvedLanguage,
                    activeSettings = activeSettings,
                    onStageProgress = onStageProgress,
                    onProgress = onProgress
                )
                if (dynamicStageRelease && punctRestorer != null) {
                    closePunctLocked()
                }
            }
            return current
        }

        // Stage 4: Neural Punctuation & Casing Restoration (`Punct` or `MiniLM V2` when no AI LLM is active)
        if (isActivePunctDownloaded(activeSettings)) {
            current = runPunctLocked(
                text = current,
                language = resolvedLanguage,
                activeSettings = activeSettings,
                onStageProgress = onStageProgress,
                onProgress = onProgress
            )
            if (dynamicStageRelease && punctRestorer != null) {
                closePunctLocked()
            }
        }

        return current
    }

    private suspend fun runRemoteOpenAiLlmLocked(
        text: String,
        language: String,
        activeSettings: ModelSettings,
        onStageProgress: ((String) -> Unit)?,
        onProgress: ((ProcessingProgress) -> Unit)?,
        precedingCleanedTail: String? = null,
        applyLeadingCursorContinuation: Boolean = true
    ): Pair<String, Boolean> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return text to true

        val rawFieldCtx = GemmaTextProcessor.inspectActiveFieldContextStatic(appContext)
        val rootFieldCtx = if (applyLeadingCursorContinuation) {
            rawFieldCtx
        } else {
            rawFieldCtx.copy(
                isMidSentenceContinuation = false,
                continuingNumberedListFrom = null,
                isContinuingBulletList = false
            )
        }
        val fastPathFieldCtx = if (precedingCleanedTail != null && rootFieldCtx.appCategory == AppContextCategory.EMAIL) {
            rootFieldCtx.copy(appCategory = AppContextCategory.GENERAL)
        } else {
            rootFieldCtx
        }
        if (GemmaTextProcessor.canBypassLlmFastPath(trimmed, activeSettings.gemmaPromptPreset, fastPathFieldCtx)) {
            val bypassed = GemmaTextProcessor.applyDeterministicFastPathCleanup(
                text = trimmed,
                preset = activeSettings.gemmaPromptPreset,
                languageCode = language,
                customVocabulary = activeSettings.customVocabulary,
                fieldContext = rootFieldCtx
            )
            DebugLogManager.logInfo(
                TAG,
                "Zero-LLM fast-path bypassed OpenAI API in <1ms (${trimmed.length} chars)"
            )
            return bypassed to true
        }

        val apiModel = activeSettings.openAiModel.trim()
        onProgress?.invoke(
            ProcessingProgress(
                label = "Formatting",
                detail = "API",
                stage = ProcessingStageKind.FORMATTING,
                isRemoteAi = true
            )
        )
        onStageProgress?.invoke("API · $apiModel")

        val outcome = OpenAiCompatibleClient.processTranscript(
            text = trimmed,
            baseUrl = activeSettings.openAiBaseUrl,
            apiKey = activeSettings.openAiApiKey,
            model = apiModel,
            preset = activeSettings.gemmaPromptPreset,
            customPrompt = activeSettings.gemmaCustomPrompt,
            languageCode = language,
            customVocabulary = activeSettings.customVocabulary,
            fieldContext = rootFieldCtx,
            timeoutSeconds = activeSettings.openAiTimeoutSeconds,
            thinkingEffort = activeSettings.openAiThinkingEffort,
            customReasoningEffort = activeSettings.openAiCustomReasoningEffort,
            chunkingEnabled = activeSettings.openAiChunkingEnabled
        )
        return if (outcome.succeeded) {
            DebugLogManager.logInfo(
                TAG,
                "OpenAI-compatible API ($apiModel) formatted ${trimmed.length} -> ${outcome.text.length} chars in ${outcome.latencyMs}ms"
            )
            outcome.text to true
        } else {
            DebugLogManager.logWarn(
                TAG,
                "OpenAI-compatible API ($apiModel) failed (${outcome.errorSummary}), keeping transcript"
            )
            text to false
        }
    }

    private suspend fun runPunctLocked(
        text: String,
        language: String,
        activeSettings: ModelSettings,
        onStageProgress: ((String) -> Unit)?,
        onProgress: ((ProcessingProgress) -> Unit)? = null
    ): String {
        val punctChoice = activeSettings.selectedPunctModel
        val punctModel = punctChoice.desertAntModel
        if (loadedPunctModel != null && loadedPunctModel != punctChoice) {
            closePunctLocked()
        }
        val mem = evaluateMemoryPressure()
        val instance = punctRestorer ?: run {
            val punctDir = DesertAntModelStorage.modelRevisionDir(appContext, punctModel)
            try {
                PunctuationRestorer(
                    context = appContext,
                    modelDir = punctDir,
                    accelerator = activeSettings.hardwareAccelerator,
                    lowMemoryPressure = mem.isAnyMemoryTight,
                    modelChoice = punctChoice
                ).also {
                    punctRestorer = it
                    loadedPunctModel = punctChoice
                }
            } catch (t: Throwable) {
                DebugLogManager.logWarn(TAG, "Failed to dynamically load ${punctChoice.shortLabel}: ${t.message}")
                return text
            }
        }

        return try {
            setModelActiveStatusLocked(
                activeSettings,
                punctModel,
                "Cleaning punctuation & casing with ${punctChoice.shortLabel}..."
            )
            onProgress?.invoke(
                ProcessingProgress(
                    label = "Formatting",
                    detail = punctChoice.shortLabel,
                    stage = ProcessingStageKind.FORMATTING
                )
            )
            onStageProgress?.invoke(punctChoice.shortLabel)
            val restored = instance.restore(
                text = text,
                languageCode = language,
                customVocabulary = activeSettings.customVocabulary
            )
            punctWarmedUp = true
            restored
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            Log.w(TAG, "${punctChoice.shortLabel} inference failed, keeping transcript: ${t.message}")
            DebugLogManager.logWarn(TAG, "${punctChoice.shortLabel} inference failed, keeping transcript", t)
            closePunctLocked()
            text
        }
    }

    private suspend fun runGemmaLocked(
        text: String,
        language: String,
        activeSettings: ModelSettings,
        dynamicStageRelease: Boolean,
        onStageProgress: ((String) -> Unit)?,
        onProgress: ((ProcessingProgress) -> Unit)? = null,
        precedingCleanedTail: String? = null,
        applyLeadingCursorContinuation: Boolean = true,
        keepWarmForStreamingOverlap: Boolean = false
    ): Pair<String, Boolean> {
        if (text.isBlank()) return text to true
        val selectedLlm = activeSettings.selectedLlmModel

        // Never keep Punct loaded alongside an active LLM
        if (punctRestorer != null) {
            closePunctLocked()
        }

        if (selectedLlm == LlmModelChoice.CLEANUP_TAGGER_V3_1) {
            if (gemmaProcessor != null) {
                closeGemmaLocked()
            }
            if (!DesertAntModelStorage.isModelDownloaded(appContext, DesertAntModel.CLEANUP_TAGGER_V3_1)) {
                return text to false
            }
            if (!isActiveLlmLoadedLocked(activeSettings)) {
                updateSingleModelStateLocked(
                    activeSettings = activeSettings,
                    model = DesertAntModel.CLEANUP_TAGGER_V3_1,
                    state = ModelLoadState.LOADING,
                    message = "Loading ${selectedLlm.title}..."
                )
                onProgress?.invoke(
                    ProcessingProgress(
                        label = "Loading ${selectedLlm.shortLabel}",
                        stage = ProcessingStageKind.LOADING_MODEL
                    )
                )
                onStageProgress?.invoke("Loading ${selectedLlm.shortLabel}")
                if (!ensureCleanupTaggerLocked(activeSettings)) {
                    return text to false
                }
            }
            val tagger = cleanupTaggerProcessor ?: return text to false
            return try {
                setModelActiveStatusLocked(
                    activeSettings,
                    DesertAntModel.CLEANUP_TAGGER_V3_1,
                    "Cleaning with ${selectedLlm.title} (${activeSettings.cleanupTaggerStyle.label} • ${tagger.activeBackendSummary})..."
                )
                onProgress?.invoke(
                    ProcessingProgress(
                        label = "Formatting",
                        detail = selectedLlm.shortLabel,
                        stage = ProcessingStageKind.FORMATTING
                    )
                )
                onStageProgress?.invoke(selectedLlm.shortLabel)
                val asrSource = if (activeSettings.activeSttEngine.hasNativePunctuation) "qwen3" else "parakeet"
                val result = tagger.clean(
                    rawText = text,
                    style = activeSettings.cleanupTaggerStyle,
                    asrSource = asrSource,
                    customVocabulary = activeSettings.customVocabulary
                )
                if (!keepWarmForStreamingOverlap &&
                    (dynamicStageRelease || evaluateMemoryPressure().isCriticalPressure)
                ) {
                    closeCleanupTaggerLocked()
                }
                result.cleanedText to true
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                Log.w(TAG, "${selectedLlm.title} inference failed (${t.message}); retrying once on XNNPACK/CPU safe mode")
                DebugLogManager.logWarn(TAG, "${selectedLlm.title} inference failed; retrying once in safe mode", t)
                closeCleanupTaggerLocked()
                if (ensureCleanupTaggerLocked(activeSettings, forceLowMemory = true)) {
                    val retryTagger = cleanupTaggerProcessor
                    if (retryTagger != null) {
                        try {
                            val asrSource = if (activeSettings.activeSttEngine.hasNativePunctuation) "qwen3" else "parakeet"
                            val retryResult = retryTagger.clean(
                                rawText = text,
                                style = activeSettings.cleanupTaggerStyle,
                                asrSource = asrSource,
                                customVocabulary = activeSettings.customVocabulary
                            )
                            if (!keepWarmForStreamingOverlap &&
                                (dynamicStageRelease || evaluateMemoryPressure().isCriticalPressure)
                            ) {
                                closeCleanupTaggerLocked()
                            }
                            return retryResult.cleanedText to true
                        } catch (retryErr: Throwable) {
                            if (retryErr is CancellationException) throw retryErr
                            Log.w(TAG, "${selectedLlm.title} retry failed, keeping transcript: ${retryErr.message}")
                            DebugLogManager.logWarn(TAG, "${selectedLlm.title} retry failed, keeping transcript", retryErr)
                            closeCleanupTaggerLocked()
                        }
                    }
                }
                text to false
            }
        }

        // Enforce strict single-LLM residency: close any different LLM immediately
        if (cleanupTaggerProcessor != null) {
            closeCleanupTaggerLocked()
        }
        if (isGemmaSelectionMismatchLocked(activeSettings)) {
            closeGemmaLocked()
            System.gc()
        }

        // Pillar 1: Evaluate Zero-LLM Fast-Path BEFORE unloading Voz or loading an unloaded LLM into RAM!
        val trimmed = text.trim()
        val rawFieldCtx = GemmaTextProcessor.inspectActiveFieldContextStatic(appContext)
        val rootFieldCtx = if (applyLeadingCursorContinuation) {
            rawFieldCtx
        } else {
            rawFieldCtx.copy(
                isMidSentenceContinuation = false,
                continuingNumberedListFrom = null,
                isContinuingBulletList = false
            )
        }
        val fastPathFieldCtx = if (precedingCleanedTail != null && rootFieldCtx.appCategory == AppContextCategory.EMAIL) {
            rootFieldCtx.copy(appCategory = AppContextCategory.GENERAL)
        } else {
            rootFieldCtx
        }
        val canFastBypass = when (selectedLlm) {
            LlmModelChoice.CLEANUP_TAGGER_V3_1 -> false
            LlmModelChoice.S1_MINI -> GemmaTextProcessor.canBypassS1MiniFastPath(
                trimmedInput = trimmed,
                styling = activeSettings.s1MiniStyling,
                structure = activeSettings.s1MiniStructure,
                contextMode = activeSettings.s1MiniContextMode,
                fieldContext = fastPathFieldCtx
            )
            LlmModelChoice.CLEANUP_1 -> GemmaTextProcessor.canBypassCleanup1FastPath(
                trimmedInput = trimmed,
                tone = activeSettings.cleanup1Tone,
                fieldContext = fastPathFieldCtx
            )
            LlmModelChoice.GEMMA_4_E2B -> GemmaTextProcessor.canBypassLlmFastPath(
                trimmed,
                activeSettings.gemmaPromptPreset,
                fastPathFieldCtx
            )
        }
        if (canFastBypass) {
            val fastPreset = if (selectedLlm == LlmModelChoice.S1_MINI || selectedLlm == LlmModelChoice.CLEANUP_1) {
                GemmaPromptPreset.CLEAN_AND_POLISH
            } else {
                activeSettings.gemmaPromptPreset
            }
            val bypassed = GemmaTextProcessor.applyDeterministicFastPathCleanup(
                text = trimmed,
                preset = fastPreset,
                languageCode = language,
                customVocabulary = activeSettings.customVocabulary,
                fieldContext = rootFieldCtx
            )
            DebugLogManager.logInfo(
                TAG,
                "Zero-LLM fast-path bypassed ${selectedLlm.title} in <1ms (${trimmed.length} chars; llmLoaded=${gemmaProcessor != null})"
            )
            return bypassed to true
        }

        if (gemmaProcessor == null) {
            val preLoadMem = evaluateMemoryPressure()
            val earReleaseThresholdMb = selectedLlm.estimatedStandaloneRamMb.toLong() + 650L
            if (preLoadMem.isAnyMemoryTight || preLoadMem.systemAvailMb < earReleaseThresholdMb) {
                closeEarLocked()
            }
            if (!unloadSttForLlmStagingLocked(selectedLlm, keepWarmForStreamingOverlap)) {
                return text to false
            }
        }

        val instance = gemmaProcessor ?: run {
            val modelDir = DesertAntModelStorage.modelRevisionDir(appContext, selectedLlm.desertAntModel)
            val memNow = evaluateMemoryPressure()
            try {
                val backendLoadHint = if (selectedLlm.runtimeBackend == LlmRuntimeBackend.LLAMA_CPP) {
                    "on llama.cpp"
                } else {
                    "on LiteRT-LM"
                }
                updateSingleModelStateLocked(
                    activeSettings = activeSettings,
                    model = selectedLlm.desertAntModel,
                    state = ModelLoadState.LOADING,
                    message = "Loading ${selectedLlm.title} $backendLoadHint..."
                )
                onProgress?.invoke(
                    ProcessingProgress(
                        label = "Loading ${selectedLlm.shortLabel}",
                        stage = ProcessingStageKind.LOADING_MODEL
                    )
                )
                onStageProgress?.invoke("Loading ${selectedLlm.shortLabel}")
                GemmaTextProcessor(
                    context = appContext,
                    modelDir = modelDir,
                    accelerator = activeSettings.hardwareAccelerator,
                    memoryMode = memNow.gemmaMemoryMode,
                    llmChoice = selectedLlm
                ).also {
                    gemmaProcessor = it
                    loadedLlmChoice = selectedLlm
                    lastGemmaLoadError = null
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                val errSummary = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
                lastGemmaLoadError = errSummary
                Log.w(TAG, "Failed to dynamically load ${selectedLlm.title}: $errSummary")
                DebugLogManager.logError(TAG, "Failed to dynamically load ${selectedLlm.title}", t)
                closeGemmaLocked(clearLastError = false)
                updateSingleModelStateLocked(
                    activeSettings = activeSettings,
                    model = selectedLlm.desertAntModel,
                    state = ModelLoadState.ERROR,
                    message = "${selectedLlm.title} failed: $errSummary"
                )
                return text to false
            }
        }

        return try {
            val presetLabel = when (selectedLlm) {
                LlmModelChoice.CLEANUP_TAGGER_V3_1 -> activeSettings.cleanupTaggerStyle.label
                LlmModelChoice.S1_MINI -> "${activeSettings.s1MiniStyling.label} · ${activeSettings.s1MiniStructure.label}"
                LlmModelChoice.CLEANUP_1 -> "Tone: ${activeSettings.cleanup1Tone.label}"
                LlmModelChoice.GEMMA_4_E2B -> activeSettings.gemmaPromptPreset.shortLabel
            }
            val thinkingLabel = when {
                !selectedLlm.supportsThinking -> "Direct"
                activeSettings.gemmaDisableThinking -> "No-Think"
                activeSettings.gemmaAdaptiveThinking -> "Auto-Think"
                else -> "Thinking"
            }
            setModelActiveStatusLocked(
                activeSettings,
                selectedLlm.desertAntModel,
                "Cleaning with ${selectedLlm.title} ($presetLabel • $thinkingLabel • ${instance.activeBackendSummary})..."
            )
            onProgress?.invoke(
                ProcessingProgress(
                    label = "Formatting",
                    detail = selectedLlm.shortLabel,
                    stage = ProcessingStageKind.FORMATTING
                )
            )
            onStageProgress?.invoke(selectedLlm.shortLabel)
            val processed = instance.process(
                text = text,
                preset = activeSettings.gemmaPromptPreset,
                customPrompt = activeSettings.gemmaCustomPrompt,
                languageCode = language,
                customVocabulary = activeSettings.customVocabulary,
                disableThinking = activeSettings.gemmaDisableThinking,
                adaptiveThinking = activeSettings.gemmaAdaptiveThinking,
                thinkingEffort = activeSettings.localThinkingEffort,
                enableTextChunking = activeSettings.localLlmChunkingEnabled,
                precedingSegmentTailOverride = precedingCleanedTail,
                applyLeadingCursorContinuation = applyLeadingCursorContinuation,
                s1MiniStyling = activeSettings.s1MiniStyling,
                s1MiniStructure = activeSettings.s1MiniStructure,
                s1MiniContextMode = activeSettings.s1MiniContextMode,
                cleanup1Tone = activeSettings.cleanup1Tone
            )
            gemmaWarmedUp = true
            val postGemmaMem = evaluateMemoryPressure()
            val cannotKeepAlongsideVoz = !postGemmaMem.canKeepVozAndLlmCoResident(
                llmChoice = selectedLlm,
                vozAlreadyLoaded = isAnySttLoadedLocked(),
                llmAlreadyLoaded = true
            )
            val minPostPassAvailMb = when (selectedLlm) {
                LlmModelChoice.CLEANUP_TAGGER_V3_1 -> 250L
                LlmModelChoice.S1_MINI -> 650L
                LlmModelChoice.CLEANUP_1 -> 600L
                LlmModelChoice.GEMMA_4_E2B -> 950L
            }
            if (!keepWarmForStreamingOverlap &&
                (dynamicStageRelease || postGemmaMem.systemAvailMb < minPostPassAvailMb || cannotKeepAlongsideVoz)
            ) {
                DebugLogManager.logInfo(
                    TAG,
                    "Releasing ${selectedLlm.title} session after pass so Voz & system RAM stay healthy (sysAvail=${postGemmaMem.systemAvailMb}MB)"
                )
                closeGemmaLocked()
                System.gc()
            } else if (keepWarmForStreamingOverlap && postGemmaMem.isCriticalPressure) {
                closeGemmaLocked()
            }
            processed to true
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            Log.w(TAG, "${selectedLlm.title} inference failed, keeping transcript: ${t.message}")
            DebugLogManager.logWarn(TAG, "${selectedLlm.title} inference failed, keeping transcript", t)
            closeGemmaLocked()
            text to false
        }
    }

    private fun countLoadedModelsLocked(activeSettings: ModelSettings): Int {
        var count = 0
        when (activeSettings.activeSttEngine) {
            SttEngine.VOZ_EAR -> {
                if (!activeSettings.isRemoteVozActive && isLocalVozLoadedLocked()) count++
                if (activeSettings.earEnabled && !activeSettings.isRemoteEarActive && ear != null) count++
            }
            SttEngine.CANARY_1B_V2 -> {
                if (isSttReadyForEngineLocked(activeSettings)) count++
                if (activeSettings.canaryAutoLanguage && !activeSettings.isEffectiveRemoteEarActive && ear != null) count++
            }
            else -> {
                if (isSttReadyForEngineLocked(activeSettings)) count++
            }
        }
        if (activeSettings.isPunctEffectivelyActive && isActivePunctLoadedLocked(activeSettings)) count++
        if (activeSettings.isLocalLlmEnabled && isActiveLlmLoadedLocked(activeSettings)) count++
        return count
    }

    private fun activeSttBackendSummaryLocked(activeSettings: ModelSettings): String? {
        return when (activeSettings.activeSttEngine) {
            SttEngine.NEMOTRON_3_5_LIVE -> nemotronRecognizer?.activeBackendSummary ?: activeSettings.hardwareAccelerator.displayName
            SttEngine.PARAKEET_ULTRA -> parakeetUltraRecognizer?.activeBackendSummary ?: activeSettings.parakeetUltraVariant.displayLabel
            SttEngine.COHERE_TRANSCRIBE_2_NANO -> cohereTranscribeRecognizer?.activeBackendSummary ?: activeSettings.hardwareAccelerator.displayName
            SttEngine.PARAKEET_REDUX -> parakeetReduxRecognizer?.activeBackendSummary ?: "W2A8"
            SttEngine.PARAKEET_V3 -> parakeetV3LiteRtRecognizer?.activeBackendSummary
                ?: parakeetV3OnnxRecognizer?.activeBackendSummary
                ?: activeSettings.parakeetV3Variant.displayLabel
            SttEngine.FLUID_SPEECH_PRO -> fluidSpeechRecognizer?.activeBackendSummary
                ?: "${activeSettings.fluidSpeechProVariant.shortLabel} · ${activeSettings.fluidSpeechProMode.label}"
            SttEngine.CANARY_1B_V2 -> canary1bV2Recognizer?.activeBackendSummary ?: "INT8"
            SttEngine.WHISPER_LARGE_V3_TURBO,
            SttEngine.WHISPER_LARGE_V3,
            SttEngine.WHISPER_MEDIUM,
            SttEngine.WHISPER_SMALL -> whisperOnnxRecognizer?.activeBackendSummary
                ?: whisperLiteRtRecognizer?.activeBackendSummary
                ?: activeSettings.activeWhisperVariant().displayLabel
            SttEngine.VOZ_EAR -> when {
                loadedVozVariant == VozVariant.LITERT_FP16 && vozLiteRt != null ->
                    vozLiteRt?.activeBackendSummary ?: "FP16 LiteRT"
                loadedVozVariant == VozVariant.ANT_INT8 && voz != null ->
                    "INT8 · Ant Kernels"
                else -> activeSettings.vozVariant.displayLabel
            }
        }
    }

    private fun readyStatusMessageLocked(activeSettings: ModelSettings): String {
        val activeEngine = activeSettings.activeSttEngine
        if (activeEngine != SttEngine.VOZ_EAR) {
            val engineLabel = activeEngineDisplayLabel(activeSettings)
            val backend = activeSttBackendSummaryLocked(activeSettings) ?: activeEngine.badgeText
            val enabledCount = activeSettings.enabledModels().size
            val loadedCount = countLoadedModelsLocked(activeSettings)
            return when {
                activeSettings.isOpenAiApiEnabled ->
                    "$engineLabel + API (${activeSettings.openAiModel.trim()}) ready"
                activeSettings.isLocalLlmEnabled ->
                    "$engineLabel + ${activeSettings.selectedLlmModel.title} ($loadedCount/$enabledCount ready)"
                activeSettings.isPunctEffectivelyActive ->
                    "$engineLabel + ${activeSettings.selectedPunctModel.shortLabel} ($loadedCount/$enabledCount ready)"
                else ->
                    "$engineLabel ($backend) ready"
            }
        }
        val enabledLocalCount = activeSettings.enabledModels().size
        return when {
            enabledLocalCount == 0 && activeSettings.isRemoteVozActive ->
                "Remote Voz ready (${activeSettings.remoteAudioSummaryLabel})"
            activeSettings.isRemoteVozActive ->
                "Remote Voz + ${countLoadedModelsLocked(activeSettings)}/$enabledLocalCount local ready"
            else -> {
                val vozBackend = activeSttBackendSummaryLocked(activeSettings) ?: activeSettings.vozVariant.displayLabel
                "${countLoadedModelsLocked(activeSettings)}/$enabledLocalCount models ready ($vozBackend)"
            }
        }
    }

    private fun computeModelStatesSnapshot(
        activeSettings: ModelSettings,
        activeStageModel: DesertAntModel? = null,
        loadingModel: DesertAntModel? = null
    ): Map<DesertAntModel, ModelLoadState> {
        val result = linkedMapOf<DesertAntModel, ModelLoadState>()
        val activeEngine = activeSettings.activeSttEngine
        val activeSttModel = activeEngine.desertAntModel
        for (model in DesertAntModel.entries) {
            if (activeEngine == SttEngine.VOZ_EAR && model == DesertAntModel.VOZ && activeSettings.isRemoteVozActive) {
                result[model] = if (activeStageModel == model) ModelLoadState.ACTIVE else ModelLoadState.REMOTE
                continue
            }
            if (model == DesertAntModel.EAR && activeSettings.isEffectiveRemoteEarActive) {
                result[model] = if (activeStageModel == model) ModelLoadState.ACTIVE else ModelLoadState.REMOTE
                continue
            }
            if (!activeSettings.isModelEnabled(model)) {
                result[model] = ModelLoadState.DISABLED
                continue
            }
            if (model.isPunctuationModel && (activeSettings.isAiPostProcessingActive || activeEngine.hasNativePunctuation)) {
                result[model] = ModelLoadState.BYPASSED
                continue
            }
            val downloaded = try {
                if (model == activeSttModel) {
                    isActiveSttDownloadedLocked(activeSettings)
                } else {
                    DesertAntModelStorage.isModelDownloaded(appContext, model)
                }
            } catch (_: Throwable) {
                false
            }
            val instanceLoaded = when {
                model == activeSttModel -> isSttReadyForEngineLocked(activeSettings)
                model == DesertAntModel.EAR -> activeSettings.usesEarLanguageId && ear != null
                model.isPunctuationModel -> punctRestorer != null && loadedPunctModel?.desertAntModel == model
                model.isLlmModel -> isActiveLlmLoadedLocked(activeSettings) && activeSettings.selectedLlmModel.desertAntModel == model
                else -> false
            }
            val modelError = when {
                model.isLlmModel && model == activeSettings.selectedLlmModel.desertAntModel ->
                    activeLlmLoadErrorLocked(activeSettings)
                else -> null
            }
            result[model] = when {
                !downloaded -> ModelLoadState.NOT_DOWNLOADED
                activeStageModel == model -> ModelLoadState.ACTIVE
                loadingModel == model -> ModelLoadState.LOADING
                instanceLoaded -> ModelLoadState.LOADED
                modelError != null -> ModelLoadState.ERROR
                else -> ModelLoadState.STANDBY
            }
        }
        return result
    }

    private fun updateSingleModelStateLocked(
        activeSettings: ModelSettings,
        model: DesertAntModel,
        state: ModelLoadState,
        message: String
    ) {
        val map = computeModelStatesSnapshot(
            activeSettings = activeSettings,
            activeStageModel = if (state == ModelLoadState.ACTIVE) model else null,
            loadingModel = if (state == ModelLoadState.LOADING) model else null
        )
        _pipelineStatus.value = _pipelineStatus.value.copy(
            phase = when {
                state == ModelLoadState.ERROR -> PipelinePhase.ERROR
                state == ModelLoadState.ACTIVE || isTranscribing -> PipelinePhase.TRANSCRIBING
                else -> PipelinePhase.LOADING
            },
            configuredAccelerator = activeSettings.hardwareAccelerator,
            activeAcceleratorLabel = activeAcceleratorDescription,
            activeGemmaBackendLabel = activeLlmBackendSummaryLocked(),
            detectedNpuSummary = NpuHardwareManager.cachedHardwareSummaryOrQuick(),
            modelStates = map,
            statusMessage = message,
            loadedCount = countLoadedModelsLocked(activeSettings),
            enabledCount = activeSettings.enabledModels().size
        )
    }

    private fun setModelActiveStatusLocked(
        activeSettings: ModelSettings,
        model: DesertAntModel,
        message: String
    ) {
        updateSingleModelStateLocked(
            activeSettings = activeSettings,
            model = model,
            state = ModelLoadState.ACTIVE,
            message = message
        )
    }

    private fun hasAnyLoadedModelLocked(): Boolean {
        return isAnySttLoadedLocked() ||
            ear != null ||
            punctRestorer != null ||
            gemmaProcessor != null ||
            cleanupTaggerProcessor != null
    }

    private fun standbyStatusMessageLocked(activeSettings: ModelSettings): String {
        val activeEngine = activeSettings.activeSttEngine
        if (activeEngine != SttEngine.VOZ_EAR) {
            val label = activeEngineDisplayLabel(activeSettings)
            val downloaded = try {
                isActiveSttDownloadedLocked(activeSettings)
            } catch (_: Throwable) {
                false
            }
            return if (!downloaded) {
                "$label not downloaded"
            } else {
                "0 MB in RAM · $label"
            }
        }
        if (activeSettings.isRemoteVozActive) {
            return "Remote · ${activeSettings.remoteAudioSummaryLabel}"
        }
        if (activeSettings.remoteVozEnabled && !activeSettings.isRemoteVozConfigured) {
            return "Remote Voz setup needed"
        }
        val vozDownloaded = try {
            DesertAntModelStorage.isModelDownloaded(appContext, DesertAntModel.VOZ)
        } catch (_: Throwable) {
            false
        }
        return if (!vozDownloaded) {
            "Not downloaded"
        } else {
            "0 MB in RAM · loads on tap"
        }
    }

    private fun evictAllModelsLocked(activeSettings: ModelSettings, reason: String) {
        idleEvictionJob?.cancel()
        idleEvictionJob = null
        llmIdleEvictionJob?.cancel()
        llmIdleEvictionJob = null
        promptPrewarmJob?.cancel()
        promptPrewarmJob = null
        Log.i(TAG, "Unloading all models from RAM ($reason) -> 0 MB Standby.")
        DebugLogManager.logInfo(TAG, "Unloading all models from RAM ($reason) -> 0 MB Standby", includeMemory = true)
        closeEarLocked()
        closePunctLocked()
        closeAllLlmLocked()
        closeAllSttExceptLocked(null)
        System.gc()
        updateStatusSnapshot(
            activeSettings = activeSettings,
            phaseOverride = PipelinePhase.UNINITIALIZED,
            messageOverride = standbyStatusMessageLocked(activeSettings)
        )
    }

    private fun updateStatusSnapshot(
        activeSettings: ModelSettings,
        phaseOverride: PipelinePhase?,
        messageOverride: String?
    ) {
        val states = computeModelStatesSnapshot(activeSettings)
        val loaded = countLoadedModelsLocked(activeSettings)
        val enabled = activeSettings.enabledModels().size
        val anyLoaded = hasAnyLoadedModelLocked()
        val sttError = if (!isSttReadyForEngineLocked(activeSettings)) activeSttLoadErrorLocked(activeSettings) else null
        val resolvedPhase = phaseOverride ?: when {
            isTranscribing || isNemotronSessionActive -> PipelinePhase.TRANSCRIBING
            anyLoaded -> PipelinePhase.READY
            !sttError.isNullOrBlank() -> PipelinePhase.ERROR
            else -> PipelinePhase.UNINITIALIZED
        }
        val resolvedMsg = messageOverride ?: when {
            !sttError.isNullOrBlank() ->
                "${activeEngineDisplayLabel(activeSettings)} failed: $sttError"
            !anyLoaded && !isTranscribing && !isNemotronSessionActive ->
                standbyStatusMessageLocked(activeSettings)
            else -> _pipelineStatus.value.statusMessage
        }
        _pipelineStatus.value = _pipelineStatus.value.copy(
            phase = resolvedPhase,
            configuredAccelerator = activeSettings.hardwareAccelerator,
            activeAcceleratorLabel = activeAcceleratorDescription,
            activeGemmaBackendLabel = activeLlmBackendSummaryLocked(),
            detectedNpuSummary = NpuHardwareManager.cachedHardwareSummaryOrQuick(),
            modelStates = states,
            statusMessage = resolvedMsg,
            loadedCount = loaded,
            enabledCount = enabled
        )
    }

    private fun resetIdleEvictionTimerLocked() {
        idleEvictionJob?.cancel()
        idleEvictionJob = null
        llmIdleEvictionJob?.cancel()
        llmIdleEvictionJob = null

        if (isTranscribing || isRecordingActive || isNemotronSessionActive || !hasAnyLoadedModelLocked()) {
            return
        }

        val activeSnap = settings
        val unloadMinutes = activeSnap.modelAutoUnloadMinutes
        val effectiveTimeoutMs = computeEffectiveIdleTimeoutMs(unloadMinutes, isScreenInteractiveState)
        when {
            effectiveTimeoutMs == null -> {
                // Keep loaded models warm in RAM indefinitely unless OS memory pressure occurs
            }
            effectiveTimeoutMs <= 0L -> {
                evictAllModelsLocked(activeSnap, "immediate auto-unload")
            }
            else -> {
                val reason = if (!isScreenInteractiveState && effectiveTimeoutMs <= SCREEN_OFF_DEEP_SLEEP_UNLOAD_MS) {
                    "screen-off deep-sleep battery saver"
                } else {
                    "auto-unload after ${unloadMinutes}m idle"
                }
                idleEvictionJob = idleScope.launch {
                    delay(effectiveTimeoutMs)
                    evictAllModels(reason)
                }
                if (gemmaProcessor != null && effectiveTimeoutMs > LLM_IDLE_TIMEOUT_MS ||
                    (cleanupTaggerProcessor != null && effectiveTimeoutMs > LLM_IDLE_TIMEOUT_MS)
                ) {
                    llmIdleEvictionJob = idleScope.launch {
                        delay(LLM_IDLE_TIMEOUT_MS)
                        evictIdleLlm()
                    }
                }
            }
        }
    }

    private fun closeVozLocked() {
        val antInstance = voz
        val liteRtInstance = vozLiteRt
        voz = null
        vozLiteRt = null
        loadedVozVariant = null
        vozWarmedUp = false
        if (antInstance != null) {
            try {
                antInstance.close()
            } catch (_: Throwable) {
            }
        }
        if (liteRtInstance != null) {
            try {
                liteRtInstance.close()
            } catch (_: Throwable) {
            }
        }
    }

    private fun closeEarLocked() {
        val instance = ear
        ear = null
        earWarmedUp = false
        if (instance != null) {
            try {
                instance.close()
            } catch (_: Throwable) {
            }
        }
    }

    private fun closePunctLocked() {
        val instance = punctRestorer
        punctRestorer = null
        loadedPunctModel = null
        punctWarmedUp = false
        if (instance != null) {
            try {
                instance.close()
            } catch (_: Throwable) {
            }
        }
    }

    private fun closeGemmaLocked(clearLastError: Boolean = true) {
        val instance = gemmaProcessor
        gemmaProcessor = null
        loadedLlmChoice = null
        gemmaWarmedUp = false
        if (clearLastError) {
            lastGemmaLoadError = null
        }
        if (instance != null) {
            try {
                instance.close()
            } catch (_: Throwable) {
            }
        }
    }

    private fun closeNemotronLocked() {
        val instance = nemotronRecognizer
        nemotronRecognizer = null
        loadedNemotronChunkSize = null
        loadedNemotronAccelerator = null
        if (instance != null) {
            try {
                instance.close()
            } catch (_: Throwable) {
            }
        }
    }

    private fun ensureNemotronLocked(activeSettings: ModelSettings): NemotronStreamingRecognizer {
        val targetChunk = activeSettings.nemotronChunkSize
        val targetAccel = activeSettings.hardwareAccelerator
        val current = nemotronRecognizer
        if (current != null && loadedNemotronChunkSize == targetChunk && loadedNemotronAccelerator == targetAccel) {
            return current
        }
        if (current != null) {
            closeNemotronLocked()
        }
        require(DesertAntModelStorage.isNemotronChunkDownloaded(appContext, targetChunk)) {
            "Nemotron 3.5 (${targetChunk.shortLabel}) model is not downloaded yet."
        }
        val mem = evaluateMemoryPressure()
        val modelDir = DesertAntModelStorage.modelRevisionDir(appContext, DesertAntModel.NEMOTRON_3_5_INT8)
        return NemotronStreamingRecognizer(
            modelDir = modelDir,
            encoderFileName = targetChunk.encoderFileName,
            accelerator = targetAccel,
            lowMemoryPressure = mem.isAnyMemoryTight
        ).also {
            nemotronRecognizer = it
            loadedNemotronChunkSize = targetChunk
            loadedNemotronAccelerator = targetAccel
        }
    }

    private fun ensureParakeetUltraLocked(
        activeSettings: ModelSettings,
        forceLowMemory: Boolean = false
    ): Boolean {
        val targetVariant = activeSettings.parakeetUltraVariant
        val current = parakeetUltraRecognizer
        val acceleratorMismatch = loadedParakeetAccelerator != null &&
            loadedParakeetAccelerator != activeSettings.hardwareAccelerator
        if (current != null && loadedParakeetVariant == targetVariant && !acceleratorMismatch && !forceLowMemory) {
            lastParakeetLoadError = null
            return true
        }
        if (current != null) {
            closeParakeetUltraLocked()
        }
        if (!DesertAntModelStorage.isParakeetVariantDownloaded(appContext, targetVariant)) {
            lastParakeetLoadError = null
            return false
        }
        return try {
            val mem = evaluateMemoryPressure()
            val modelDir = DesertAntModelStorage.modelRevisionDir(appContext, DesertAntModel.PARAKEET_ULTRA)
            val created = ParakeetUltraRecognizerFactory.create(
                context = appContext,
                modelDir = modelDir,
                variant = targetVariant,
                accelerator = activeSettings.hardwareAccelerator,
                lowMemoryPressure = forceLowMemory || mem.isAnyMemoryTight
            )
            parakeetUltraRecognizer = created
            loadedParakeetVariant = targetVariant
            loadedParakeetAccelerator = activeSettings.hardwareAccelerator
            lastParakeetLoadError = null
            DebugLogManager.logInfo(
                TAG,
                "Loaded Parakeet Ultra (${targetVariant.shortLabel}) [${created.activeBackendSummary}]",
                includeMemory = true
            )
            true
        } catch (t: Throwable) {
            val errSummary = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
            lastParakeetLoadError = errSummary
            Log.e(TAG, "Failed to load Parakeet Ultra (${targetVariant.shortLabel}): $errSummary", t)
            DebugLogManager.logError(TAG, "Failed to load Parakeet Ultra (${targetVariant.shortLabel})", t)
            closeParakeetUltraLocked(clearLastError = false)
            false
        }
    }

    private fun closeParakeetUltraLocked(clearLastError: Boolean = true) {
        val instance = parakeetUltraRecognizer
        parakeetUltraRecognizer = null
        loadedParakeetVariant = null
        loadedParakeetAccelerator = null
        if (clearLastError) {
            lastParakeetLoadError = null
        }
        if (instance != null) {
            try {
                instance.close()
            } catch (_: Throwable) {
            }
        }
    }

    private fun ensureCohereTranscribeLocked(
        activeSettings: ModelSettings,
        forceLowMemory: Boolean = false
    ): Boolean {
        val targetVariant = activeSettings.cohereTranscribeVariant
        val targetAccel = activeSettings.hardwareAccelerator
        val current = cohereTranscribeRecognizer
        if (current != null && loadedCohereVariant == targetVariant && loadedCohereAccelerator == targetAccel && !forceLowMemory) {
            lastCohereLoadError = null
            return true
        }
        if (current != null) {
            closeCohereTranscribeLocked()
        }
        if (!DesertAntModelStorage.isCohereVariantDownloaded(appContext, targetVariant)) {
            lastCohereLoadError = null
            return false
        }
        return try {
            val mem = evaluateMemoryPressure()
            val modelDir = DesertAntModelStorage.modelRevisionDir(appContext, DesertAntModel.COHERE_TRANSCRIBE_2_NANO)
            val created = CohereTranscribeRecognizer(
                modelDir = modelDir,
                variant = targetVariant,
                lowMemoryPressure = forceLowMemory || mem.isAnyMemoryTight,
                accelerator = targetAccel
            )
            cohereTranscribeRecognizer = created
            loadedCohereVariant = targetVariant
            loadedCohereAccelerator = targetAccel
            lastCohereLoadError = null
            DebugLogManager.logInfo(
                TAG,
                "Loaded Cohere Transcribe 2 Nano (${targetVariant.shortLabel}) [${created.activeBackendSummary}]",
                includeMemory = true
            )
            true
        } catch (t: Throwable) {
            val errSummary = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
            lastCohereLoadError = errSummary
            Log.e(TAG, "Failed to load Cohere Transcribe 2 Nano (${targetVariant.shortLabel}): $errSummary", t)
            DebugLogManager.logError(TAG, "Failed to load Cohere Transcribe 2 Nano (${targetVariant.shortLabel})", t)
            closeCohereTranscribeLocked(clearLastError = false)
            false
        }
    }

    private fun closeCohereTranscribeLocked(clearLastError: Boolean = true) {
        val instance = cohereTranscribeRecognizer
        cohereTranscribeRecognizer = null
        loadedCohereVariant = null
        loadedCohereAccelerator = null
        if (clearLastError) {
            lastCohereLoadError = null
        }
        if (instance != null) {
            try {
                instance.close()
            } catch (_: Throwable) {
            }
        }
    }

    private fun ensureParakeetReduxLocked(
        activeSettings: ModelSettings,
        forceLowMemory: Boolean = false
    ): Boolean {
        val targetAccel = activeSettings.hardwareAccelerator
        if (parakeetReduxRecognizer != null && loadedParakeetReduxAccelerator == targetAccel && !forceLowMemory) {
            lastParakeetReduxLoadError = null
            return true
        }
        if (parakeetReduxRecognizer != null) {
            closeParakeetReduxLocked()
        }
        if (!DesertAntModelStorage.isModelDownloaded(appContext, DesertAntModel.PARAKEET_REDUX)) {
            lastParakeetReduxLoadError = null
            return false
        }
        return try {
            val mem = evaluateMemoryPressure()
            val modelDir = DesertAntModelStorage.modelRevisionDir(appContext, DesertAntModel.PARAKEET_REDUX)
            val created = ParakeetReduxRecognizer(
                modelDir = modelDir,
                lowMemoryPressure = forceLowMemory || mem.isAnyMemoryTight || mem.systemTotalMb <= 4_500L,
                accelerator = targetAccel
            )
            parakeetReduxRecognizer = created
            loadedParakeetReduxAccelerator = targetAccel
            lastParakeetReduxLoadError = null
            DebugLogManager.logInfo(
                TAG,
                "Loaded Parakeet Redux [${created.activeBackendSummary}]",
                includeMemory = true
            )
            true
        } catch (t: Throwable) {
            val errSummary = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
            lastParakeetReduxLoadError = errSummary
            Log.e(TAG, "Failed to load Parakeet Redux: $errSummary", t)
            DebugLogManager.logError(TAG, "Failed to load Parakeet Redux", t)
            closeParakeetReduxLocked(clearLastError = false)
            false
        }
    }

    private fun closeParakeetReduxLocked(clearLastError: Boolean = true) {
        val instance = parakeetReduxRecognizer
        parakeetReduxRecognizer = null
        loadedParakeetReduxAccelerator = null
        if (clearLastError) {
            lastParakeetReduxLoadError = null
        }
        if (instance != null) {
            try {
                instance.close()
            } catch (_: Throwable) {
            }
        }
    }

    private fun ensureCanary1bV2Locked(
        activeSettings: ModelSettings,
        forceLowMemory: Boolean = false
    ): Boolean {
        val targetAccel = activeSettings.hardwareAccelerator
        if (canary1bV2Recognizer != null && loadedCanaryAccelerator == targetAccel && !forceLowMemory) {
            lastCanaryLoadError = null
            return true
        }
        if (canary1bV2Recognizer != null) {
            closeCanary1bV2Locked()
        }
        if (!DesertAntModelStorage.isModelDownloaded(appContext, DesertAntModel.CANARY_1B_V2)) {
            lastCanaryLoadError = null
            return false
        }
        return try {
            val mem = evaluateMemoryPressure()
            val modelDir = DesertAntModelStorage.modelRevisionDir(appContext, DesertAntModel.CANARY_1B_V2)
            val created = Canary1bV2Recognizer(
                modelDir = modelDir,
                lowMemoryPressure = forceLowMemory || mem.isAnyMemoryTight || mem.systemTotalMb <= 4_500L,
                accelerator = targetAccel
            )
            canary1bV2Recognizer = created
            loadedCanaryAccelerator = targetAccel
            lastCanaryLoadError = null
            DebugLogManager.logInfo(
                TAG,
                "Loaded Canary 1B v2 [${created.activeBackendSummary}]",
                includeMemory = true
            )
            true
        } catch (t: Throwable) {
            val errSummary = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
            lastCanaryLoadError = errSummary
            Log.e(TAG, "Failed to load Canary 1B v2: $errSummary", t)
            DebugLogManager.logError(TAG, "Failed to load Canary 1B v2", t)
            closeCanary1bV2Locked(clearLastError = false)
            false
        }
    }

    private fun closeCanary1bV2Locked(clearLastError: Boolean = true) {
        val instance = canary1bV2Recognizer
        canary1bV2Recognizer = null
        loadedCanaryAccelerator = null
        if (clearLastError) {
            lastCanaryLoadError = null
        }
        if (instance != null) {
            try {
                instance.close()
            } catch (_: Throwable) {
            }
        }
    }

    private suspend fun runCanary1bV2WithRetryLocked(
        samples: FloatArray,
        sourceLanguage: String,
        targetLanguage: String?,
        activeSettings: ModelSettings
    ): Transcription {
        val firstRecognizer = canary1bV2Recognizer ?: run {
            ensureCanary1bV2Locked(activeSettings)
            canary1bV2Recognizer
        } ?: throw IllegalStateException(
            "Canary 1B v2 could not be initialized" +
                (lastCanaryLoadError?.let { ": $it" } ?: ".")
        )

        return try {
            firstRecognizer.transcribe(
                samples = samples,
                sourceLanguage = sourceLanguage,
                targetLanguage = targetLanguage
            )
        } catch (firstError: Throwable) {
            if (firstError is CancellationException) throw firstError
            Log.w(
                TAG,
                "Canary 1B v2 inference failed (${firstError.message}); freeing auxiliary RAM and retrying."
            )
            DebugLogManager.logWarn(
                TAG,
                "Canary 1B v2 inference failed on first attempt; shedding sessions and retrying in safe memory mode",
                firstError
            )
            closeEarLocked()
            closePunctLocked()
            closeAllLlmLocked()
            closeAllSttExceptLocked(null)
            System.gc()
            System.runFinalization()

            if (!ensureCanary1bV2Locked(activeSettings, forceLowMemory = true)) {
                val retryDetail = lastCanaryLoadError?.let { " ($it)" } ?: ""
                throw IllegalStateException(
                    "Canary 1B v2 transcription failed after re-initialization$retryDetail: ${firstError.message}",
                    firstError
                )
            }
            val retryRecognizer = canary1bV2Recognizer
                ?: throw IllegalStateException("Canary 1B v2 unavailable on retry.", firstError)
            retryRecognizer.transcribe(
                samples = samples,
                sourceLanguage = sourceLanguage,
                targetLanguage = targetLanguage
            )
        }
    }

    private fun isParakeetV3LoadedLocked(): Boolean =
        parakeetV3LiteRtRecognizer != null || parakeetV3OnnxRecognizer != null

    private fun isWhisperLoadedLocked(): Boolean =
        whisperOnnxRecognizer != null || whisperLiteRtRecognizer != null

    private fun isAnySttLoadedLocked(): Boolean =
        isLocalVozLoadedLocked() ||
            nemotronRecognizer != null ||
            parakeetUltraRecognizer != null ||
            cohereTranscribeRecognizer != null ||
            parakeetReduxRecognizer != null ||
            isParakeetV3LoadedLocked() ||
            fluidSpeechRecognizer != null ||
            canary1bV2Recognizer != null ||
            isWhisperLoadedLocked()

    private fun activeLlmLoadErrorLocked(activeSettings: ModelSettings): String? {
        if (!activeSettings.isLocalLlmEnabled) return null
        return if (activeSettings.selectedLlmModel == LlmModelChoice.CLEANUP_TAGGER_V3_1) {
            lastCleanupTaggerLoadError
        } else {
            lastGemmaLoadError
        }
    }

    private fun isGemmaSelectionMismatchLocked(activeSettings: ModelSettings): Boolean {
        val selected = activeSettings.selectedLlmModel
        return loadedLlmChoice != null && loadedLlmChoice != selected
    }

    private fun isActiveLlmLoadedLocked(activeSettings: ModelSettings): Boolean {
        val selected = activeSettings.selectedLlmModel
        return if (selected == LlmModelChoice.CLEANUP_TAGGER_V3_1) {
            cleanupTaggerProcessor != null && loadedCleanupTaggerAccelerator == activeSettings.hardwareAccelerator
        } else {
            gemmaProcessor != null && loadedLlmChoice == selected
        }
    }

    private fun activeLlmBackendSummaryLocked(): String? =
        cleanupTaggerProcessor?.activeBackendSummary ?: gemmaProcessor?.activeBackendSummary

    private fun closeCleanupTaggerLocked(clearLastError: Boolean = true) {
        val instance = cleanupTaggerProcessor
        cleanupTaggerProcessor = null
        loadedCleanupTaggerAccelerator = null
        if (clearLastError) {
            lastCleanupTaggerLoadError = null
        }
        if (instance != null) {
            try {
                instance.close()
            } catch (_: Throwable) {
            }
        }
    }

    private fun closeAllLlmLocked() {
        closeGemmaLocked()
        closeCleanupTaggerLocked()
    }

    private fun closeAllSttExceptLocked(keepEngine: SttEngine? = null) {
        if (keepEngine != SttEngine.VOZ_EAR) closeVozLocked()
        if (keepEngine != SttEngine.NEMOTRON_3_5_LIVE) closeNemotronLocked()
        if (keepEngine != SttEngine.PARAKEET_ULTRA) closeParakeetUltraLocked()
        if (keepEngine != SttEngine.COHERE_TRANSCRIBE_2_NANO) closeCohereTranscribeLocked()
        if (keepEngine != SttEngine.PARAKEET_REDUX) closeParakeetReduxLocked()
        if (keepEngine != SttEngine.PARAKEET_V3) closeParakeetV3Locked()
        if (keepEngine != SttEngine.FLUID_SPEECH_PRO) closeFluidSpeechLocked()
        if (keepEngine != SttEngine.CANARY_1B_V2) closeCanary1bV2Locked()
        if (keepEngine?.whisperFamily == null) closeWhisperLocked()
    }

    private fun activeEngineDisplayLabel(snap: ModelSettings): String {
        return when (val engine = snap.activeSttEngine) {
            SttEngine.NEMOTRON_3_5_LIVE -> "Nemotron 3.5 (${snap.nemotronChunkSize.shortLabel})"
            SttEngine.PARAKEET_ULTRA -> "Parakeet Ultra (${snap.parakeetUltraVariant.shortLabel})"
            SttEngine.COHERE_TRANSCRIBE_2_NANO -> "Cohere Transcribe 2 Nano (${snap.cohereTranscribeVariant.shortLabel})"
            SttEngine.PARAKEET_REDUX -> "Parakeet Redux"
            SttEngine.PARAKEET_V3 -> "Parakeet V3 (${snap.parakeetV3Variant.shortLabel})"
            SttEngine.FLUID_SPEECH_PRO -> "Fluid Speech Pro (${snap.fluidSpeechProVariant.shortLabel})"
            SttEngine.CANARY_1B_V2 -> "Canary 1B v2"
            SttEngine.WHISPER_LARGE_V3_TURBO,
            SttEngine.WHISPER_LARGE_V3,
            SttEngine.WHISPER_MEDIUM,
            SttEngine.WHISPER_SMALL -> {
                val wf = engine.whisperFamily!!
                "${wf.title} (${snap.activeWhisperVariant(wf).shortLabel})"
            }
            SttEngine.VOZ_EAR -> "Voz"
        }
    }

    private fun activeSttLoadErrorLocked(snap: ModelSettings): String? {
        return when (snap.activeSttEngine) {
            SttEngine.PARAKEET_ULTRA -> lastParakeetLoadError
            SttEngine.COHERE_TRANSCRIBE_2_NANO -> lastCohereLoadError
            SttEngine.PARAKEET_REDUX -> lastParakeetReduxLoadError
            SttEngine.PARAKEET_V3 -> lastParakeetV3LoadError
            SttEngine.FLUID_SPEECH_PRO -> lastFluidSpeechLoadError
            SttEngine.CANARY_1B_V2 -> lastCanaryLoadError
            SttEngine.WHISPER_LARGE_V3_TURBO,
            SttEngine.WHISPER_LARGE_V3,
            SttEngine.WHISPER_MEDIUM,
            SttEngine.WHISPER_SMALL -> lastWhisperLoadError
            else -> null
        }
    }

    private fun isSttReadyForEngineLocked(snap: ModelSettings): Boolean {
        return when (val engine = snap.activeSttEngine) {
            SttEngine.NEMOTRON_3_5_LIVE ->
                nemotronRecognizer != null && loadedNemotronChunkSize == snap.nemotronChunkSize
            SttEngine.PARAKEET_ULTRA ->
                parakeetUltraRecognizer != null && loadedParakeetVariant == snap.parakeetUltraVariant
            SttEngine.COHERE_TRANSCRIBE_2_NANO ->
                cohereTranscribeRecognizer != null && loadedCohereVariant == snap.cohereTranscribeVariant
            SttEngine.PARAKEET_REDUX ->
                parakeetReduxRecognizer != null
            SttEngine.PARAKEET_V3 ->
                isParakeetV3LoadedLocked() && loadedParakeetV3Variant == snap.parakeetV3Variant
            SttEngine.FLUID_SPEECH_PRO ->
                fluidSpeechRecognizer != null &&
                    loadedFluidSpeechVariant == snap.fluidSpeechProVariant &&
                    loadedFluidSpeechMode == snap.fluidSpeechProMode
            SttEngine.CANARY_1B_V2 ->
                canary1bV2Recognizer != null
            SttEngine.WHISPER_LARGE_V3_TURBO,
            SttEngine.WHISPER_LARGE_V3,
            SttEngine.WHISPER_MEDIUM,
            SttEngine.WHISPER_SMALL -> {
                val wf = engine.whisperFamily!!
                isWhisperLoadedLocked() &&
                    loadedWhisperFamily == wf &&
                    loadedWhisperVariant == snap.activeWhisperVariant(wf)
            }
            SttEngine.VOZ_EAR ->
                snap.isRemoteVozActive || (isLocalVozLoadedLocked() && loadedVozVariant == snap.vozVariant)
        }
    }

    private fun recoverActiveSttVariantIfNeeded(snap: ModelSettings): ModelSettings {
        val engine = snap.activeSttEngine
        val dl = ModelDownloadManager.sessionState.value
        if ((dl.isRunning || dl.isPaused) && dl.activeModel == engine.desertAntModel) {
            return snap
        }
        val recovered = DesertAntModelStorage.resolveDownloadedVariantForEngine(appContext, snap, engine)
        if (recovered != snap) {
            settings = recovered
            ModelSettings.save(appContext, recovered)
            return recovered
        }
        return snap
    }

    private fun isActiveSttDownloadedRaw(snap: ModelSettings): Boolean {
        return when (val engine = snap.activeSttEngine) {
            SttEngine.NEMOTRON_3_5_LIVE ->
                DesertAntModelStorage.isNemotronChunkDownloaded(appContext, snap.nemotronChunkSize)
            SttEngine.PARAKEET_ULTRA ->
                DesertAntModelStorage.isParakeetVariantDownloaded(appContext, snap.parakeetUltraVariant)
            SttEngine.COHERE_TRANSCRIBE_2_NANO ->
                DesertAntModelStorage.isCohereVariantDownloaded(appContext, snap.cohereTranscribeVariant)
            SttEngine.PARAKEET_REDUX ->
                DesertAntModelStorage.isModelDownloaded(appContext, DesertAntModel.PARAKEET_REDUX)
            SttEngine.PARAKEET_V3 ->
                DesertAntModelStorage.isParakeetV3VariantDownloaded(appContext, snap.parakeetV3Variant)
            SttEngine.FLUID_SPEECH_PRO ->
                DesertAntModelStorage.isFluidSpeechProVariantDownloaded(appContext, snap.fluidSpeechProVariant)
            SttEngine.CANARY_1B_V2 ->
                DesertAntModelStorage.isModelDownloaded(appContext, DesertAntModel.CANARY_1B_V2)
            SttEngine.WHISPER_LARGE_V3_TURBO,
            SttEngine.WHISPER_LARGE_V3,
            SttEngine.WHISPER_MEDIUM,
            SttEngine.WHISPER_SMALL -> {
                val wf = engine.whisperFamily!!
                DesertAntModelStorage.isWhisperVariantDownloaded(appContext, wf, snap.activeWhisperVariant(wf))
            }
            SttEngine.VOZ_EAR ->
                if (snap.remoteVozEnabled) snap.isRemoteVozConfigured else DesertAntModelStorage.isVozVariantDownloaded(appContext, snap.vozVariant)
        }
    }

    private fun isActiveSttDownloadedLocked(snap: ModelSettings): Boolean =
        isActiveSttDownloadedRaw(snap)

    private suspend fun ensureActiveSttLocked(activeSettings: ModelSettings, warmUp: Boolean = false): Boolean {
        val effectiveSettings = if (!isActiveSttDownloadedRaw(activeSettings)) {
            recoverActiveSttVariantIfNeeded(activeSettings)
        } else {
            activeSettings
        }
        return when (effectiveSettings.activeSttEngine) {
            SttEngine.NEMOTRON_3_5_LIVE -> runCatching { ensureNemotronLocked(effectiveSettings); true }.getOrDefault(false)
            SttEngine.PARAKEET_ULTRA -> ensureParakeetUltraLocked(effectiveSettings)
            SttEngine.COHERE_TRANSCRIBE_2_NANO -> ensureCohereTranscribeLocked(effectiveSettings)
            SttEngine.PARAKEET_REDUX -> ensureParakeetReduxLocked(effectiveSettings)
            SttEngine.PARAKEET_V3 -> ensureParakeetV3Locked(effectiveSettings)
            SttEngine.FLUID_SPEECH_PRO -> ensureFluidSpeechLocked(effectiveSettings)
            SttEngine.CANARY_1B_V2 -> ensureCanary1bV2Locked(effectiveSettings)
            SttEngine.WHISPER_LARGE_V3_TURBO,
            SttEngine.WHISPER_LARGE_V3,
            SttEngine.WHISPER_MEDIUM,
            SttEngine.WHISPER_SMALL -> ensureWhisperLocked(effectiveSettings)
            SttEngine.VOZ_EAR -> ensureVozLocked(effectiveSettings, warmUp = warmUp)
        }
    }

    private suspend fun reloadSttAfterPostProcessingIfNeeded(activeSettings: ModelSettings) {
        val postMem = evaluateMemoryPressure()
        if (postMem.isCriticalPressure) return
        if (activeSettings.activeSttEngine == SttEngine.VOZ_EAR && activeSettings.isRemoteVozActive) return
        if (isSttReadyForEngineLocked(activeSettings)) return

        val activeLlm = if (cleanupTaggerProcessor != null) LlmModelChoice.CLEANUP_TAGGER_V3_1 else (loadedLlmChoice ?: activeSettings.selectedLlmModel)
        if ((gemmaProcessor != null || cleanupTaggerProcessor != null) &&
            !postMem.canKeepVozAndLlmCoResident(
                llmChoice = activeLlm,
                vozAlreadyLoaded = false,
                llmAlreadyLoaded = true
            )
        ) {
            DebugLogManager.logInfo(
                TAG,
                "Unloading ${activeLlm.title} before reloading ${activeSettings.activeSttEngine.title} (sysAvail=${postMem.systemAvailMb}MB)"
            )
            closeAllLlmLocked()
            System.gc()
        }
        ensureActiveSttLocked(activeSettings, warmUp = false)
    }

    private fun unloadSttForLlmStagingLocked(llmChoice: LlmModelChoice, keepWarmForStreamingOverlap: Boolean): Boolean {
        val memAfterAux = evaluateMemoryPressure()
        val primarySttLoaded = isAnySttLoadedLocked()
        if (primarySttLoaded &&
            !memAfterAux.canKeepVozAndLlmCoResident(
                llmChoice = llmChoice,
                vozAlreadyLoaded = true,
                llmAlreadyLoaded = false
            )
        ) {
            if (keepWarmForStreamingOverlap) {
                return false
            }
            DebugLogManager.logInfo(
                TAG,
                "Temporarily releasing primary STT session to guarantee OOM-safe RAM headroom for ${llmChoice.title} (sysAvail=${memAfterAux.systemAvailMb}MB, total=${memAfterAux.systemTotalMb}MB)",
                includeMemory = true
            )
            closeAllSttExceptLocked(null)
            System.gc()
        }
        return true
    }

    private fun ensureParakeetV3Locked(
        activeSettings: ModelSettings,
        forceLowMemory: Boolean = false
    ): Boolean {
        val targetVariant = activeSettings.parakeetV3Variant
        val targetAccel = activeSettings.hardwareAccelerator
        val aotSoc = ParakeetV3AotSoc.detectCurrentDevice()
        if (isParakeetV3LoadedLocked() &&
            loadedParakeetV3Variant == targetVariant &&
            loadedParakeetV3Accelerator == targetAccel &&
            !forceLowMemory
        ) {
            lastParakeetV3LoadError = null
            return true
        }
        if (isParakeetV3LoadedLocked()) {
            closeParakeetV3Locked()
        }
        if (!DesertAntModelStorage.isParakeetV3VariantDownloaded(appContext, targetVariant, aotSoc)) {
            lastParakeetV3LoadError = null
            return false
        }
        return try {
            val mem = evaluateMemoryPressure()
            val lowMem = forceLowMemory || mem.isAnyMemoryTight
            val modelDir = DesertAntModelStorage.modelRevisionDir(appContext, DesertAntModel.PARAKEET_V3)
            val backendDesc: String
            if (targetVariant == ParakeetV3Variant.ONNX_INT8) {
                val created = ParakeetUltraOnnxRecognizer(
                    modelDir = modelDir,
                    variant = ParakeetUltraVariant.ONNX_INT8,
                    lowMemoryPressure = lowMem,
                    accelerator = targetAccel,
                    modelLabel = "Parakeet V3",
                    preprocessorFileName = "nemo128.onnx",
                    vocabFileName = "vocab.txt",
                    encoderFileNameOverride = "encoder-model.int8.onnx",
                    decoderFileNameOverride = "decoder_joint-model.int8.onnx",
                    allowNnapiForEncoder = NpuHardwareManager.shouldAttemptOnnxNnapi(targetAccel, hasDynamicShapes = true),
                    backendLabelOverride = "ONNX INT8"
                )
                parakeetV3OnnxRecognizer = created
                backendDesc = created.activeBackendSummary
            } else {
                val created = ParakeetV3LiteRtRecognizer(
                    context = appContext,
                    modelDir = modelDir,
                    variant = targetVariant,
                    aotSoc = aotSoc,
                    accelerator = targetAccel,
                    lowMemoryPressure = lowMem
                )
                parakeetV3LiteRtRecognizer = created
                backendDesc = created.activeBackendSummary
            }
            loadedParakeetV3Variant = targetVariant
            loadedParakeetV3Accelerator = targetAccel
            lastParakeetV3LoadError = null
            DebugLogManager.logInfo(
                TAG,
                "Loaded Parakeet V3 (${targetVariant.shortLabel}) [$backendDesc]",
                includeMemory = true
            )
            true
        } catch (t: Throwable) {
            val errSummary = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
            lastParakeetV3LoadError = errSummary
            Log.e(TAG, "Failed to load Parakeet V3 (${targetVariant.shortLabel}): $errSummary", t)
            DebugLogManager.logError(TAG, "Failed to load Parakeet V3 (${targetVariant.shortLabel})", t)
            closeParakeetV3Locked(clearLastError = false)
            false
        }
    }

    private fun closeParakeetV3Locked(clearLastError: Boolean = true) {
        val liteRt = parakeetV3LiteRtRecognizer
        val onnx = parakeetV3OnnxRecognizer
        parakeetV3LiteRtRecognizer = null
        parakeetV3OnnxRecognizer = null
        loadedParakeetV3Variant = null
        loadedParakeetV3Accelerator = null
        if (clearLastError) {
            lastParakeetV3LoadError = null
        }
        if (liteRt != null) {
            try {
                liteRt.close()
            } catch (_: Throwable) {
            }
        }
        if (onnx != null) {
            try {
                onnx.close()
            } catch (_: Throwable) {
            }
        }
    }

    private suspend fun runParakeetV3WithRetryLocked(
        samples: FloatArray,
        customVocabulary: List<String>,
        activeSettings: ModelSettings
    ): Transcription {
        val activeVariant = activeSettings.parakeetV3Variant
        if (!isParakeetV3LoadedLocked() || loadedParakeetV3Variant != activeVariant) {
            if (!ensureParakeetV3Locked(activeSettings)) {
                throw IllegalStateException(
                    "Parakeet V3 (${activeVariant.shortLabel}) could not be initialized" +
                        (lastParakeetV3LoadError?.let { ": $it" } ?: ".")
                )
            }
        }
        fun invokeLoaded(): Transcription {
            val liteRt = parakeetV3LiteRtRecognizer
            val onnx = parakeetV3OnnxRecognizer
            return when {
                liteRt != null -> liteRt.transcribe(samples = samples, customVocabulary = customVocabulary)
                onnx != null -> onnx.transcribe(samples = samples, customVocabulary = customVocabulary)
                else -> throw IllegalStateException("Parakeet V3 not initialized.")
            }
        }
        return try {
            invokeLoaded()
        } catch (firstError: Throwable) {
            if (firstError is CancellationException) throw firstError
            Log.w(TAG, "Parakeet V3 (${activeVariant.shortLabel}) inference failed (${firstError.message}); freeing RAM and retrying.")
            DebugLogManager.logWarn(TAG, "Parakeet V3 (${activeVariant.shortLabel}) inference failed; shedding sessions and retrying", firstError)
            closeEarLocked()
            closePunctLocked()
            closeAllLlmLocked()
            closeAllSttExceptLocked(null)
            System.gc()
            System.runFinalization()
            applyHardwareAcceleratorSettingsLocked(activeSettings.hardwareAccelerator, lowMemoryPressure = true)
            if (!ensureParakeetV3Locked(activeSettings, forceLowMemory = true)) {
                val retryDetail = lastParakeetV3LoadError?.let { " ($it)" } ?: ""
                throw IllegalStateException(
                    "Parakeet V3 transcription failed after re-initialization$retryDetail: ${firstError.message}",
                    firstError
                )
            }
            invokeLoaded()
        }
    }

    private fun ensureFluidSpeechLocked(
        activeSettings: ModelSettings,
        forceLowMemory: Boolean = false
    ): Boolean {
        val targetVariant = activeSettings.fluidSpeechProVariant
        val targetMode = activeSettings.fluidSpeechProMode
        val targetAccel = activeSettings.hardwareAccelerator
        if (fluidSpeechRecognizer != null &&
            loadedFluidSpeechVariant == targetVariant &&
            loadedFluidSpeechMode == targetMode &&
            loadedFluidSpeechAccelerator == targetAccel &&
            !forceLowMemory
        ) {
            lastFluidSpeechLoadError = null
            return true
        }
        if (fluidSpeechRecognizer != null) {
            closeFluidSpeechLocked()
        }
        if (!DesertAntModelStorage.isFluidSpeechProVariantDownloaded(appContext, targetVariant)) {
            lastFluidSpeechLoadError = null
            return false
        }
        return try {
            val mem = evaluateMemoryPressure()
            val modelDir = DesertAntModelStorage.modelRevisionDir(appContext, DesertAntModel.FLUID_SPEECH_PRO)
            val (encFile, decFile, backingVariant) = when (targetVariant) {
                FluidSpeechProVariant.ONNX_INT8 -> when (targetMode) {
                    FluidSpeechMode.CLEAN -> Triple("encoder-model.clean.int8.onnx", "decoder_joint-model.clean.int8.onnx", ParakeetUltraVariant.ONNX_INT8)
                    FluidSpeechMode.VERBATIM -> Triple("encoder-model.int8.onnx", "decoder_joint-model.int8.onnx", ParakeetUltraVariant.ONNX_INT8)
                }
                FluidSpeechProVariant.ONNX_FP32 -> when (targetMode) {
                    FluidSpeechMode.CLEAN -> Triple("encoder-model.clean.onnx", "decoder_joint-model.clean.onnx", ParakeetUltraVariant.ONNX_FP32)
                    FluidSpeechMode.VERBATIM -> Triple("encoder-model.onnx", "decoder_joint-model.onnx", ParakeetUltraVariant.ONNX_FP32)
                }
            }
            val created = ParakeetUltraOnnxRecognizer(
                modelDir = modelDir,
                variant = backingVariant,
                lowMemoryPressure = forceLowMemory || mem.isAnyMemoryTight,
                accelerator = targetAccel,
                modelLabel = "Fluid Speech Pro",
                preprocessorFileName = "nemo128.onnx",
                vocabFileName = "vocab.txt",
                encoderFileNameOverride = encFile,
                decoderFileNameOverride = decFile,
                allowNnapiForEncoder = NpuHardwareManager.shouldAttemptOnnxNnapi(targetAccel, hasDynamicShapes = true),
                backendLabelOverride = "${targetVariant.shortLabel} · ${targetMode.label}"
            )
            fluidSpeechRecognizer = created
            loadedFluidSpeechVariant = targetVariant
            loadedFluidSpeechMode = targetMode
            loadedFluidSpeechAccelerator = targetAccel
            lastFluidSpeechLoadError = null
            DebugLogManager.logInfo(
                TAG,
                "Loaded Fluid Speech Pro (${targetVariant.shortLabel} · ${targetMode.label}) [${created.activeBackendSummary}]",
                includeMemory = true
            )
            true
        } catch (t: Throwable) {
            val errSummary = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
            lastFluidSpeechLoadError = errSummary
            Log.e(TAG, "Failed to load Fluid Speech Pro (${targetVariant.shortLabel}): $errSummary", t)
            DebugLogManager.logError(TAG, "Failed to load Fluid Speech Pro (${targetVariant.shortLabel})", t)
            closeFluidSpeechLocked(clearLastError = false)
            false
        }
    }

    private fun closeFluidSpeechLocked(clearLastError: Boolean = true) {
        val instance = fluidSpeechRecognizer
        fluidSpeechRecognizer = null
        loadedFluidSpeechVariant = null
        loadedFluidSpeechMode = null
        loadedFluidSpeechAccelerator = null
        if (clearLastError) {
            lastFluidSpeechLoadError = null
        }
        if (instance != null) {
            try {
                instance.close()
            } catch (_: Throwable) {
            }
        }
    }

    private suspend fun runFluidSpeechWithRetryLocked(
        samples: FloatArray,
        customVocabulary: List<String>,
        activeSettings: ModelSettings
    ): Transcription {
        val activeVariant = activeSettings.fluidSpeechProVariant
        val activeMode = activeSettings.fluidSpeechProMode
        val first = if (fluidSpeechRecognizer != null &&
            loadedFluidSpeechVariant == activeVariant &&
            loadedFluidSpeechMode == activeMode
        ) {
            fluidSpeechRecognizer
        } else {
            ensureFluidSpeechLocked(activeSettings)
            fluidSpeechRecognizer
        } ?: throw IllegalStateException(
            "Fluid Speech Pro (${activeVariant.shortLabel}) could not be initialized" +
                (lastFluidSpeechLoadError?.let { ": $it" } ?: ".")
        )
        return try {
            first.transcribe(samples = samples, customVocabulary = customVocabulary)
        } catch (firstError: Throwable) {
            if (firstError is CancellationException) throw firstError
            Log.w(TAG, "Fluid Speech Pro inference failed (${firstError.message}); freeing RAM and retrying.")
            DebugLogManager.logWarn(TAG, "Fluid Speech Pro inference failed; shedding sessions and retrying", firstError)
            closeEarLocked()
            closePunctLocked()
            closeAllLlmLocked()
            closeAllSttExceptLocked(null)
            System.gc()
            System.runFinalization()
            if (!ensureFluidSpeechLocked(activeSettings, forceLowMemory = true)) {
                val retryDetail = lastFluidSpeechLoadError?.let { " ($it)" } ?: ""
                throw IllegalStateException(
                    "Fluid Speech Pro failed after re-initialization$retryDetail: ${firstError.message}",
                    firstError
                )
            }
            val retry = fluidSpeechRecognizer ?: throw IllegalStateException("Fluid Speech Pro unavailable on retry.", firstError)
            retry.transcribe(samples = samples, customVocabulary = customVocabulary)
        }
    }

    private fun ensureWhisperLocked(
        activeSettings: ModelSettings,
        forceLowMemory: Boolean = false
    ): Boolean {
        val family = activeSettings.activeSttEngine.whisperFamily ?: return false
        val targetVariant = activeSettings.activeWhisperVariant(family)
        val targetAccel = activeSettings.hardwareAccelerator
        if (isWhisperLoadedLocked() &&
            loadedWhisperFamily == family &&
            loadedWhisperVariant == targetVariant &&
            loadedWhisperAccelerator == targetAccel &&
            !forceLowMemory
        ) {
            lastWhisperLoadError = null
            return true
        }
        if (isWhisperLoadedLocked()) {
            closeWhisperLocked()
        }
        if (!DesertAntModelStorage.isWhisperVariantDownloaded(appContext, family, targetVariant)) {
            lastWhisperLoadError = null
            return false
        }
        return try {
            val mem = evaluateMemoryPressure()
            val lowMem = forceLowMemory || mem.isAnyMemoryTight
            val modelDir = DesertAntModelStorage.modelRevisionDir(appContext, family.desertAntModel)
            val backendDesc: String
            if (targetVariant.runtime == WhisperRuntime.LITERT) {
                val created = WhisperLiteRtRecognizer(
                    context = appContext,
                    modelDir = modelDir,
                    family = family,
                    variant = targetVariant,
                    accelerator = targetAccel,
                    lowMemoryPressure = lowMem
                )
                whisperLiteRtRecognizer = created
                backendDesc = created.activeBackendSummary
            } else {
                val created = WhisperOnnxRecognizer(
                    modelDir = modelDir,
                    family = family,
                    variant = targetVariant,
                    accelerator = targetAccel,
                    lowMemoryPressure = lowMem
                )
                whisperOnnxRecognizer = created
                backendDesc = created.activeBackendSummary
            }
            loadedWhisperFamily = family
            loadedWhisperVariant = targetVariant
            loadedWhisperAccelerator = targetAccel
            lastWhisperLoadError = null
            DebugLogManager.logInfo(
                TAG,
                "Loaded ${family.title} (${targetVariant.shortLabel}) [$backendDesc]",
                includeMemory = true
            )
            true
        } catch (t: Throwable) {
            val errSummary = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
            lastWhisperLoadError = errSummary
            Log.e(TAG, "Failed to load ${family.title} (${targetVariant.shortLabel}): $errSummary", t)
            DebugLogManager.logError(TAG, "Failed to load ${family.title} (${targetVariant.shortLabel})", t)
            closeWhisperLocked(clearLastError = false)
            false
        }
    }

    private fun closeWhisperLocked(clearLastError: Boolean = true) {
        val onnx = whisperOnnxRecognizer
        val liteRt = whisperLiteRtRecognizer
        whisperOnnxRecognizer = null
        whisperLiteRtRecognizer = null
        loadedWhisperFamily = null
        loadedWhisperVariant = null
        loadedWhisperAccelerator = null
        if (clearLastError) {
            lastWhisperLoadError = null
        }
        if (onnx != null) {
            try {
                onnx.close()
            } catch (_: Throwable) {
            }
        }
        if (liteRt != null) {
            try {
                liteRt.close()
            } catch (_: Throwable) {
            }
        }
    }

    private suspend fun runWhisperWithRetryLocked(
        samples: FloatArray,
        activeSettings: ModelSettings
    ): Transcription {
        val family = activeSettings.activeSttEngine.whisperFamily
            ?: throw IllegalStateException("No Whisper model selected.")
        val activeVariant = activeSettings.activeWhisperVariant(family)
        if (!isWhisperLoadedLocked() || loadedWhisperFamily != family || loadedWhisperVariant != activeVariant) {
            if (!ensureWhisperLocked(activeSettings)) {
                throw IllegalStateException(
                    "${family.title} (${activeVariant.shortLabel}) could not be initialized" +
                        (lastWhisperLoadError?.let { ": $it" } ?: ".")
                )
            }
        }
        val autoLang = activeSettings.whisperAutoLanguage
        val prefLang = activeSettings.whisperLanguage
        fun invokeLoaded(): Transcription {
            val onnx = whisperOnnxRecognizer
            val liteRt = whisperLiteRtRecognizer
            return when {
                onnx != null -> onnx.transcribe(samples = samples, autoLanguage = autoLang, preferredLanguage = prefLang)
                liteRt != null -> liteRt.transcribe(samples = samples, autoLanguage = autoLang, preferredLanguage = prefLang)
                else -> throw IllegalStateException("${family.title} not initialized.")
            }
        }
        return try {
            invokeLoaded()
        } catch (firstError: Throwable) {
            if (firstError is CancellationException) throw firstError
            Log.w(TAG, "${family.title} (${activeVariant.shortLabel}) failed (${firstError.message}); freeing RAM and retrying.")
            DebugLogManager.logWarn(TAG, "${family.title} (${activeVariant.shortLabel}) failed; shedding sessions and retrying", firstError)
            closeEarLocked()
            closePunctLocked()
            closeAllLlmLocked()
            closeAllSttExceptLocked(null)
            System.gc()
            System.runFinalization()
            if (!ensureWhisperLocked(activeSettings, forceLowMemory = true)) {
                val retryDetail = lastWhisperLoadError?.let { " ($it)" } ?: ""
                throw IllegalStateException(
                    "${family.title} failed after re-initialization$retryDetail: ${firstError.message}",
                    firstError
                )
            }
            invokeLoaded()
        }
    }

    private fun ensureCleanupTaggerLocked(
        activeSettings: ModelSettings,
        forceLowMemory: Boolean = false
    ): Boolean {
        val targetAccel = activeSettings.hardwareAccelerator
        if (cleanupTaggerProcessor != null && loadedCleanupTaggerAccelerator == targetAccel && !forceLowMemory) {
            lastCleanupTaggerLoadError = null
            return true
        }
        if (cleanupTaggerProcessor != null) {
            closeCleanupTaggerLocked()
        }
        if (!DesertAntModelStorage.isModelDownloaded(appContext, DesertAntModel.CLEANUP_TAGGER_V3_1)) {
            lastCleanupTaggerLoadError = null
            return false
        }
        return try {
            val mem = evaluateMemoryPressure()
            val modelDir = DesertAntModelStorage.modelRevisionDir(appContext, DesertAntModel.CLEANUP_TAGGER_V3_1)
            val created = CleanupTaggerV3Processor(
                modelDir = modelDir,
                accelerator = targetAccel,
                lowMemoryPressure = forceLowMemory || mem.isAnyMemoryTight
            )
            cleanupTaggerProcessor = created
            loadedCleanupTaggerAccelerator = targetAccel
            lastCleanupTaggerLoadError = null
            true
        } catch (t: Throwable) {
            val errSummary = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
            lastCleanupTaggerLoadError = errSummary
            Log.e(TAG, "Failed to load CleanupTagger V3.1: $errSummary", t)
            DebugLogManager.logError(TAG, "Failed to load CleanupTagger V3.1", t)
            closeCleanupTaggerLocked(clearLastError = false)
            false
        }
    }
}

internal data class ChunkSliceRange(
    val start: Int,
    val endExclusive: Int,
    val nominalSplitBeforeSample: Int? = null,
    val cutKindBefore: CutKind? = null
)

internal fun computeSmartChunkRanges(
    samples: FloatArray,
    maxChunkSamples: Int = SmartPipeline.DEFAULT_MAX_CHUNK_SAMPLES,
    minChunkSamples: Int = SmartPipeline.DEFAULT_MIN_CHUNK_SAMPLES,
    pauseWindowSamples: Int = 1_280, // minimum pause length (80 ms @ 16 kHz)
    silenceThreshold: Float = DEFAULT_SILENCE_RMS,
    overlapSamplesOnValleyCut: Int = 0
): List<ChunkSliceRange> {
    if (samples.isEmpty()) return emptyList()
    val safeMax = max(3_200, maxChunkSamples)
    if (samples.size <= safeMax) return listOf(ChunkSliceRange(0, samples.size))

    val safeMin = minChunkSamples.coerceIn(1_600, (safeMax * 3) / 4)
    val minPauseFrames = max(2, pauseWindowSamples.coerceIn(320, 16_000) / CHUNK_FRAME_SAMPLES)
    // Never leave a sub-second orphan tail: a few hundred samples fed to Voz yields hallucinated or empty text.
    // Bounded by (safeMax - safeMin) so the split range below can never become empty.
    val minTailSamples = min(8_000, safeMax - safeMin)
    val maxHalfOverlap = max(0, min(overlapSamplesOnValleyCut / 2, (safeMin - 800).coerceAtLeast(0) / 2))
    val ranges = ArrayList<ChunkSliceRange>((samples.size / safeMin) + 2)

    var cursor = 0
    var pendingNominalSplit: Int? = null
    var pendingCutKind: CutKind? = null
    while (cursor < samples.size) {
        val remaining = samples.size - cursor
        if (remaining <= safeMax) {
            ranges.add(ChunkSliceRange(cursor, samples.size, pendingNominalSplit, pendingCutKind))
            break
        }

        val searchStart = cursor + safeMin
        val overlapAdjustedCap = if (maxHalfOverlap > 0 && cursor + safeMin < cursor + safeMax - maxHalfOverlap) {
            cursor + safeMax - maxHalfOverlap
        } else {
            cursor + safeMax
        }
        val latestSplit = min(overlapAdjustedCap, samples.size - minTailSamples)
        val decision = if (searchStart < latestSplit) {
            findBestSplitDecision(
                samples = samples,
                rangeStart = searchStart,
                rangeEndExclusive = latestSplit,
                silenceThreshold = silenceThreshold,
                minPauseFrames = minPauseFrames,
                preferTrailingValleySamples = if (maxHalfOverlap > 0) VALLEY_TRAILING_WINDOW_SAMPLES else 0
            )
        } else {
            SplitPointDecision(latestSplit, CutKind.VALLEY_OVERLAP)
        }

        val splitAt = decision.sampleIndex.coerceIn(cursor + safeMin, latestSplit)
        if (decision.cutKind == CutKind.VALLEY_OVERLAP && maxHalfOverlap > 0) {
            val endWithRightContext = min(samples.size, min(cursor + safeMax, splitAt + maxHalfOverlap))
            val nextStartWithLeftContext = max(cursor + max(800, safeMin / 2), splitAt - maxHalfOverlap)
            ranges.add(ChunkSliceRange(cursor, endWithRightContext, pendingNominalSplit, pendingCutKind))
            pendingNominalSplit = (nextStartWithLeftContext + endWithRightContext) / 2
            pendingCutKind = CutKind.VALLEY_OVERLAP
            cursor = nextStartWithLeftContext
        } else {
            ranges.add(ChunkSliceRange(cursor, splitAt, pendingNominalSplit, pendingCutKind))
            pendingNominalSplit = splitAt
            pendingCutKind = decision.cutKind
            cursor = splitAt
        }
    }

    return ranges
}

/**
 * Splits a long 16 kHz PCM [samples] buffer into natural speech segments of at most [maxChunkSamples].
 *
 * Each cut is placed by [findBestSplitPoint] inside `minChunkSamples..maxChunkSamples`: it prefers the
 * longest real pause (adaptive noise-floor threshold, cut at the centre of the pause, latest of the
 * comparably long pauses) and only falls back to the quietest 80 ms window if no pause exists. A minimum
 * 0.5 s tail is always preserved so no orphan chunk is produced.
 *
 * This prevents quadratic Conformer attention memory blowups and JNI/FFI array OOMs on long dictations
 * while ensuring splits never cut through the middle of a spoken syllable.
 */
fun splitAudioIntoSmartChunks(
    samples: FloatArray,
    maxChunkSamples: Int = SmartPipeline.DEFAULT_MAX_CHUNK_SAMPLES,
    minChunkSamples: Int = SmartPipeline.DEFAULT_MIN_CHUNK_SAMPLES,
    pauseWindowSamples: Int = 1_280, // minimum pause length (80 ms @ 16 kHz)
    silenceThreshold: Float = DEFAULT_SILENCE_RMS
): List<FloatArray> {
    if (samples.isEmpty()) return emptyList()
    val safeMax = max(3_200, maxChunkSamples)
    if (samples.size <= safeMax) return listOf(samples)

    val ranges = computeSmartChunkRanges(
        samples = samples,
        maxChunkSamples = maxChunkSamples,
        minChunkSamples = minChunkSamples,
        pauseWindowSamples = pauseWindowSamples,
        silenceThreshold = silenceThreshold
    )
    return ranges.map { range ->
        if (range.start == 0 && range.endExclusive == samples.size) {
            samples
        } else {
            samples.copyOfRange(range.start, range.endExclusive)
        }
    }
}

/**
 * Prepares an individual 16 kHz PCM chunk for native inference (`Clear`, `Uhm`, `Voz`):
 * 1. Applies a smooth [edgeFadeSamples] (10 ms = 160 samples) linear fade-in/fade-out at the array boundaries
 *    so slicing a buffer inside room noise or a vocal dip never creates a rectangular-window step click in
 *    the STFT mel-spectrogram.
 * 2. Guarantees at least [minSilencePadSamples] (200 ms = 3,200 samples) of quiet acoustic runway before the
 *    first voiced sample and after the last voiced sample so `Clear`'s 2.0s STFT window and `Voz`'s Conformer
 *    convolutional subsampling front-end never clip boundary phonemes.
 */
fun prepareChunkForInference(
    samples: FloatArray,
    minSilencePadSamples: Int = 3_200,
    edgeFadeSamples: Int = 160,
    silenceThreshold: Float = 0.004f
): FloatArray {
    return prepareChunkForInference(
        samples = samples,
        minLeadSilencePadSamples = minSilencePadSamples,
        minTailSilencePadSamples = minSilencePadSamples,
        minTotalSamples = 0,
        edgeFadeSamples = edgeFadeSamples,
        silenceThreshold = silenceThreshold
    )
}

/**
 * Full Conformer-Transducer chunk preparation with asymmetric leading/trailing silence runway and minimum
 * total length:
 * - [minLeadSilencePadSamples] (`5,120` = `320 ms` = 4 Conformer frames) ensures the first word onset is
 *   never clipped by convolutional subsampling.
 * - [minTailSilencePadSamples] (`10,240` = `640 ms` = 8 Conformer frames) gives `Voz`'s Token-and-Duration
 *   Transducer (TDT / RNN-T) full right-context lookahead after the final consonant so the last word of a
 *   chunk or dictation is never truncated before emission.
 * - [minTotalSamples] (`25,600` = `1.60 s` = 20 Conformer frames) pads short post-pause tail chunks with
 *   extra trailing silence so the Conformer depthwise convolution kernel (`31 * 80 ms`) never starves on
 *   short 1–2 word utterances.
 */
fun prepareChunkForInference(
    samples: FloatArray,
    minLeadSilencePadSamples: Int,
    minTailSilencePadSamples: Int,
    minTotalSamples: Int = 0,
    edgeFadeSamples: Int = 160,
    silenceThreshold: Float = 0.0020f
): FloatArray = prepareChunkForInferenceWithOffset(
    samples = samples,
    minLeadSilencePadSamples = minLeadSilencePadSamples,
    minTailSilencePadSamples = minTailSilencePadSamples,
    minTotalSamples = minTotalSamples,
    edgeFadeSamples = edgeFadeSamples,
    silenceThreshold = silenceThreshold
).samples

fun prepareChunkForInferenceWithOffset(
    samples: FloatArray,
    minLeadSilencePadSamples: Int,
    minTailSilencePadSamples: Int,
    minTotalSamples: Int = 0,
    edgeFadeSamples: Int = 160,
    silenceThreshold: Float = 0.0020f
): PreparedAudioChunk {
    if (samples.isEmpty()) return PreparedAudioChunk(samples, 0)
    val safeLeadPad = minLeadSilencePadSamples.coerceAtLeast(0)
    val safeTailPad = minTailSilencePadSamples.coerceAtLeast(0)
    val safeFade = min(edgeFadeSamples.coerceAtLeast(0), samples.size / 4)

    var firstVoice = -1
    for (i in samples.indices) {
        if (abs(samples[i]) >= silenceThreshold) {
            firstVoice = i
            break
        }
    }
    if (firstVoice == -1) return PreparedAudioChunk(samples, 0)

    var lastVoice = firstVoice
    for (i in samples.lastIndex downTo firstVoice) {
        if (abs(samples[i]) >= silenceThreshold) {
            lastVoice = i
            break
        }
    }

    val existingLeadSilence = firstVoice
    val existingTailSilence = (samples.size - 1 - lastVoice).coerceAtLeast(0)
    val extraLead = (safeLeadPad - existingLeadSilence).coerceAtLeast(0)
    val baseExtraTail = (safeTailPad - existingTailSilence).coerceAtLeast(0)
    val baseTotal = extraLead + samples.size + baseExtraTail
    val extraMinLenTail = (minTotalSamples - baseTotal).coerceAtLeast(0)
    val extraTail = baseExtraTail + extraMinLenTail

    if (extraLead == 0 && extraTail == 0 && safeFade == 0) {
        return PreparedAudioChunk(samples, 0)
    }

    val out = FloatArray(extraLead + samples.size + extraTail)
    System.arraycopy(samples, 0, out, extraLead, samples.size)

    if (safeFade > 0) {
        for (i in 0 until safeFade) {
            val scale = (i + 1).toFloat() / (safeFade + 1).toFloat()
            out[extraLead + i] *= scale
            out[extraLead + samples.size - 1 - i] *= scale
        }
    }

    return PreparedAudioChunk(out, extraLead)
}

/**
 * Fast (< 0.4 ms), zero-native-RAM speech conditioner used whenever the `Clear` neural enhancer is disabled
 * (the default configuration!).
 *
 * Solves the root cause of sentence-final and chunk-final word dropouts when `Clear` is off:
 * 1. **DC Offset Removal:** Centers raw microphone PCM around `0.0f` while preserving existing zero-padded
 *    silence runways.
 * 2. **Prosodic Declination & Trailing-Word Leveling:** Human speakers naturally drop 8–14 dB in volume on
 *    the last 1–3 words of a clause or dictation. Computes a smooth 400 ms windowed speech envelope over
 *    voiced frames (plus 100 ms trailing hangover so soft final consonants `/t/`, `/k/`, `/s/`, `/f/`, `/n/`
 *    receive the same boost as their vowel) and gently boosts quiet phrases up to `3.0x` toward a consistent
 *    target speech RMS (`0.14f`) while leaving background silence at unity gain (`1.0x`).
 * 3. **Soft-Knee Limiting:** Smoothly limits peaks above `0.85f` into `[0.85f, 0.96f]` so boosted speech
 *    never hard-clips.
 */
@JvmOverloads
fun conditionAudioWhenClearDisabled(samples: FloatArray, inPlace: Boolean = false): FloatArray {
    if (samples.isEmpty()) return samples
    val frameLen = CHUNK_FRAME_SAMPLES // 320 samples = 20 ms @ 16 kHz
    val numFrames = samples.size / frameLen
    if (numFrames < 3) return samples

    // 1. Estimate DC offset over non-zero active samples
    var dcSum = 0.0
    var dcCount = 0
    for (s in samples) {
        if (s.isFinite() && abs(s) > 1e-6f) {
            dcSum += s.toDouble()
            dcCount++
        }
    }
    val dcOffset = if (dcCount > 0) (dcSum / dcCount).toFloat().coerceIn(-0.05f, 0.05f) else 0f

    // 2. Compute per-frame RMS after DC removal
    val frameRms = FloatArray(numFrames)
    for (f in 0 until numFrames) {
        val base = f * frameLen
        var sumSq = 0.0
        for (i in 0 until frameLen) {
            val s = samples[base + i]
            val centered = if (s.isFinite() && abs(s) > 1e-6f) s - dcOffset else 0f
            sumSq += centered * centered
        }
        frameRms[f] = kotlin.math.sqrt(sumSq / frameLen).toFloat()
    }

    // 3. Identify voiced frames vs background noise floor (using primitive FloatArray copy + sort to avoid boxed List<Float> allocations)
    var nonZeroCount = 0
    for (r in frameRms) {
        if (r > 0.0005f) nonZeroCount++
    }
    if (nonZeroCount == 0) return samples
    val nonZeroRms = FloatArray(nonZeroCount)
    var nzIdx = 0
    for (r in frameRms) {
        if (r > 0.0005f) {
            nonZeroRms[nzIdx++] = r
        }
    }
    nonZeroRms.sort()
    val noiseFloor = nonZeroRms[(nonZeroCount * 0.08f).toInt().coerceIn(0, nonZeroCount - 1)]
    val voiceGate = max(noiseFloor * 2.2f, 0.0025f).coerceAtMost(0.018f)

    val voiced = BooleanArray(numFrames) { frameRms[it] >= voiceGate }
    // Extend voiced mask by 3 pre-onset frames (60 ms) and 5 hangover frames (100 ms) so soft initial and
    // trailing consonants (/t/, /k/, /s/, /f/, /n/, /m/) ride the exact same gain envelope as their word
    val baseVoiced = voiced.copyOf()
    for (f in 0 until numFrames) {
        if (baseVoiced[f]) {
            for (pre in 1..3) {
                if (f - pre >= 0 && frameRms[f - pre] >= 0.0012f) voiced[f - pre] = true
            }
            for (post in 1..5) {
                if (f + post < numFrames && frameRms[f + post] >= 0.0012f) voiced[f + post] = true
            }
        }
    }

    var voicedCount = 0
    for (f in 0 until numFrames) {
        if (voiced[f] && frameRms[f] >= voiceGate) voicedCount++
    }
    if (voicedCount == 0) return samples
    val voicedLevels = FloatArray(voicedCount)
    var vIdx = 0
    for (f in 0 until numFrames) {
        if (voiced[f] && frameRms[f] >= voiceGate) {
            voicedLevels[vIdx++] = frameRms[f]
        }
    }
    voicedLevels.sort()
    val p80Speech = voicedLevels[(voicedCount * 0.80f).toInt().coerceIn(0, voicedCount - 1)]
    val targetRms = p80Speech.coerceIn(0.13f, 0.17f)

    // 4. Compute local 400 ms (+/- 10 frame) voiced RMS envelope and per-frame target gain
    val desiredGain = FloatArray(numFrames) { 1.0f }
    val halfWin = 10
    for (f in 0 until numFrames) {
        if (!voiced[f]) {
            desiredGain[f] = 1.0f
            continue
        }
        var sumSq = 0.0
        var count = 0
        val wStart = max(0, f - halfWin)
        val wEnd = min(numFrames - 1, f + halfWin)
        for (k in wStart..wEnd) {
            if (voiced[k] && frameRms[k] >= voiceGate * 0.7f) {
                val r = frameRms[k].toDouble()
                sumSq += r * r
                count++
            }
        }
        val localRms = if (count > 0) {
            kotlin.math.sqrt(sumSq / count).toFloat()
        } else {
            max(frameRms[f], voiceGate)
        }
        if (localRms > 0.002f) {
            desiredGain[f] = (targetRms / localRms).coerceIn(1.0f, 3.0f)
        }
    }

    // 5. Bidirectional envelope smoothing so gain transitions across word boundaries are completely seamless
    val smoothedGain = desiredGain.copyOf()
    for (f in 1 until numFrames) {
        smoothedGain[f] = smoothedGain[f - 1] * 0.72f + smoothedGain[f] * 0.28f
    }
    for (f in (numFrames - 2) downTo 0) {
        smoothedGain[f] = max(smoothedGain[f], smoothedGain[f + 1] * 0.82f)
            .coerceIn(1.0f, 3.0f)
    }
    // Keep pure zero-padded runway frames at 1.0f
    for (f in 0 until numFrames) {
        if (frameRms[f] < 0.0005f) smoothedGain[f] = 1.0f
    }

    // 6. Apply linearly interpolated gain + soft-knee limiter above 0.85f
    // When `inPlace == true` (e.g. freshly allocated `preparedChunk`), mutate `samples` directly to avoid a duplicate MB-scale FloatArray!
    val out = if (inPlace) samples else FloatArray(samples.size)
    for (f in 0 until numFrames) {
        val g0 = smoothedGain[f]
        val g1 = if (f + 1 < numFrames) smoothedGain[f + 1] else g0
        val base = f * frameLen
        for (i in 0 until frameLen) {
            val idx = base + i
            val raw = samples[idx]
            if (!raw.isFinite() || abs(raw) <= 1e-6f) {
                out[idx] = 0f
                continue
            }
            val g = g0 + (g1 - g0) * (i.toFloat() / frameLen.toFloat())
            val y = (raw - dcOffset) * g
            out[idx] = softLimitSample(y)
        }
    }
    for (idx in (numFrames * frameLen) until samples.size) {
        val raw = samples[idx]
        if (!raw.isFinite() || abs(raw) <= 1e-6f) {
            out[idx] = 0f
        } else {
            val g = smoothedGain[numFrames - 1]
            out[idx] = softLimitSample((raw - dcOffset) * g)
        }
    }
    return out
}

private fun softLimitSample(x: Float): Float {
    val ax = abs(x)
    if (ax <= 0.85f) return x
    val excess = ax - 0.85f
    val compressed = 0.85f + 0.12f * (excess / (excess + 0.12f))
    return if (x >= 0f) compressed else -compressed
}

internal data class TrimmedSilenceBuffer(
    val samples: FloatArray,
    val leadingTrimmedSamples: Int
)

/**
 * Trims leading and trailing dead silence below [threshold] while preserving up to [padSamples]
 * of natural speech margin on both ends. Returns an empty array if the entire buffer is silence.
 */
fun trimLeadingAndTrailingSilence(
    samples: FloatArray,
    threshold: Float = 0.0035f,
    padSamples: Int = 2_560
): FloatArray = trimLeadingAndTrailingSilenceWithOffset(samples, threshold, padSamples).samples

internal fun trimLeadingAndTrailingSilenceWithOffset(
    samples: FloatArray,
    threshold: Float = 0.0035f,
    padSamples: Int = 2_560
): TrimmedSilenceBuffer {
    if (samples.isEmpty()) return TrimmedSilenceBuffer(samples, 0)
    var firstVoice = -1
    for (i in samples.indices) {
        if (abs(samples[i]) >= threshold) {
            firstVoice = i
            break
        }
    }
    if (firstVoice == -1) return TrimmedSilenceBuffer(FloatArray(0), 0)

    var lastVoice = firstVoice
    for (i in samples.lastIndex downTo firstVoice) {
        if (abs(samples[i]) >= threshold) {
            lastVoice = i
            break
        }
    }

    val start = max(0, firstVoice - padSamples)
    val endExclusive = min(samples.size, lastVoice + padSamples + 1)
    if (start == 0 && endExclusive == samples.size) {
        return TrimmedSilenceBuffer(samples, 0)
    }
    return TrimmedSilenceBuffer(samples.copyOfRange(start, endExclusive), start)
}

/**
 * Extension on [Voz] that passes [samples] and [sampleRate] to the native LiteRT transducer
 * and applies language-aware custom vocabulary biasing when [customVocabulary] is non-empty.
 */
suspend fun Voz.transcribeWithContext(
    samples: FloatArray,
    sampleRate: Double = ai.desertant.voz.SAMPLE_RATE,
    language: String,
    customVocabulary: List<String> = emptyList()
): Transcription {
    val rawTranscription = transcribe(samples = samples, sampleRate = sampleRate)
    if (customVocabulary.isEmpty() || rawTranscription.words.isEmpty()) {
        return rawTranscription
    }
    val biasedWords = rawTranscription.words.map { word ->
        word.copy(text = biasWordWithCustomVocabulary(word.text, customVocabulary))
    }
    val biasedText = applyCustomVocabulary(rawTranscription.text, customVocabulary)
    return rawTranscription.copy(
        text = biasedText,
        words = biasedWords
    )
}

/**
 * Unambiguous vocal hesitation tokens across English and German that are never valid lexical words.
 */
private val UNAMBIGUOUS_HESITATION_TOKENS = setOf(
    "uh", "uhh", "uhhh",
    "uhm", "uhmm",
    "umm", "ummm",
    "erm", "ermm",
    "äh", "ähh",
    "ähm", "ähmm",
    "öhm",
    "hm", "hmm", "hmmm",
    "mhm", "mmh", "mmhm",
    "uh-huh", "mm-hmm"
)

/**
 * Function words after which a comma is never grammatically valid unless `Voz` inserted a parenthetical
 * hesitation (`"so that, uh, the"` -> `"so that the"`).
 */
private val NO_COMMA_AFTER_WORDS = setOf(
    // English determiners, prepositions, conjunctions, pronouns, auxiliaries
    "the", "a", "an", "to", "of", "in", "on", "at", "for", "with", "from", "by", "into", "onto",
    "and", "or", "but", "so", "that", "which", "who", "whose", "because", "if", "when", "while",
    "as", "than", "like", "is", "are", "was", "were", "be", "been", "have", "has", "had",
    "do", "does", "did", "will", "would", "can", "could", "should", "must", "may", "might",
    "i", "you", "he", "she", "it", "we", "they", "my", "your", "his", "her", "its", "our", "their",
    "this", "these", "those", "very", "really", "quite", "too",
    // German articles, prepositions, conjunctions, pronouns, auxiliaries
    "der", "die", "das", "den", "dem", "des", "ein", "eine", "einen", "einem", "einer", "eines",
    "und", "oder", "aber", "denn", "sondern", "weil", "dass", "ob", "wenn", "als", "wie",
    "in", "im", "ins", "an", "am", "auf", "für", "mit", "von", "vom", "zu", "zum", "zur",
    "bei", "beim", "nach", "aus", "über", "unter", "vor", "durch", "gegen", "ohne", "um",
    "ich", "du", "er", "sie", "es", "wir", "ihr", "man", "mein", "meine", "dein", "deine",
    "sein", "seine", "unser", "unsere", "kein", "keine", "ist", "sind", "war", "waren",
    "wird", "werden", "hat", "haben", "kann", "können", "muss", "müssen", "soll", "sollen",
    "will", "wollen", "sehr", "ganz", "ziemlich"
)

internal fun extractWordCore(token: String): String {
    val start = token.indexOfFirst { it.isLetterOrDigit() }
    if (start < 0) return ""
    val end = token.indexOfLast { it.isLetterOrDigit() }
    return token.substring(start, end + 1)
}

internal fun isUnambiguousHesitationToken(token: String): Boolean {
    val core = extractWordCore(token).lowercase(Locale.ROOT)
    return core.isNotEmpty() && core in UNAMBIGUOUS_HESITATION_TOKENS
}

/**
 * Normalizes a `Voz` [Transcription], applying [customVocabulary] biasing and removing unambiguous
 * lexical hesitation noises (`"uh"`, `"uhm"`, `"äh"`, `"ähm"`, `"hm"`, `"hmm"`).
 */
fun reconcileTranscript(
    transcription: Transcription,
    customVocabulary: List<String> = emptyList()
): String {
    val words = transcription.words
    val rawJoined = if (transcription.text.isNotBlank()) {
        transcription.text
    } else if (words.isNotEmpty()) {
        words.joinToString(" ") { it.text }
    } else {
        ""
    }
    return normalizeTranscriptText(
        rawText = applyCustomVocabulary(rawJoined, customVocabulary),
        capitalizeLeadingWord = false
    )
}

private val LEADING_ORPHAN_PUNCT_REGEX = Regex("^[.,;:\\-–—]+\\s*")
private val SPACE_BEFORE_PUNCT_REGEX = Regex("\\s+([.,!?:;%€])")
private val DUPLICATE_PUNCT_REGEX = Regex("([,;:])\\s*[,;:]+")
private val MULTI_SPACE_REGEX = Regex("\\s+")

/**
 * Strips standalone unambiguous hesitation tokens (such as `"uh"`, `"uhm"`, `"erm"`, `"äh"`, `"ähm"`, `"hm"`,
 * `"hmm"`) from a raw text line while preserving surrounding sentence structure and capitalization.
 */
private fun stripUnambiguousTextHesitations(rawText: String): Pair<String, Boolean> {
    val tokens = rawText.trim().split(MULTI_SPACE_REGEX)
    if (tokens.isEmpty() || tokens.none { isUnambiguousHesitationToken(it) }) {
        return rawText to false
    }
    val kept = ArrayList<String>(tokens.size)
    var removedLeadingCapital = false
    var lastRemovedFillerHadCommaOrPeriod = false
    var trailingTerminalPunct: Char? = null

    for (token in tokens) {
        if (isUnambiguousHesitationToken(token)) {
            val trimmedToken = token.trim()
            if (kept.isEmpty()) {
                val firstLetter = trimmedToken.firstOrNull { it.isLetter() }
                if (firstLetter != null && firstLetter.isUpperCase()) {
                    removedLeadingCapital = true
                }
            } else {
                val prev = kept.last()
                val prevCore = extractWordCore(prev).lowercase(Locale.ROOT)
                if (prev.endsWith(",") && prevCore in NO_COMMA_AFTER_WORDS) {
                    kept[kept.lastIndex] = prev.dropLast(1)
                }
                if (trimmedToken.endsWith(",") || trimmedToken.endsWith(".")) {
                    lastRemovedFillerHadCommaOrPeriod = true
                }
                val lastChar = trimmedToken.lastOrNull()
                if (lastChar == '.' || lastChar == '!' || lastChar == '?') {
                    trailingTerminalPunct = lastChar
                }
            }
        } else {
            var adjustedToken = token
            if (lastRemovedFillerHadCommaOrPeriod && kept.isNotEmpty()) {
                val prevCore = extractWordCore(kept.last()).lowercase(Locale.ROOT)
                val currCore = extractWordCore(token)
                if (prevCore in NO_COMMA_AFTER_WORDS &&
                    currCore.length >= 2 &&
                    currCore[0].isUpperCase() &&
                    currCore.substring(1).all { it.isLowerCase() } &&
                    currCore != "I" &&
                    currCore.lowercase(Locale.ROOT) in LOWERCASEABLE_CONTINUATION_WORDS
                ) {
                    adjustedToken = lowercaseFirstLetterOfToken(token)
                }
            }
            lastRemovedFillerHadCommaOrPeriod = false
            trailingTerminalPunct = null
            kept.add(adjustedToken)
        }
    }

    if (kept.isEmpty()) return "" to false

    if (trailingTerminalPunct != null) {
        val last = kept.last()
        if (last.endsWith(",") || last.endsWith(";") || last.endsWith(":")) {
            kept[kept.lastIndex] = last.dropLast(1) + trailingTerminalPunct
        } else if (last.last().isLetterOrDigit()) {
            kept[kept.lastIndex] = last + trailingTerminalPunct
        }
    }

    return kept.joinToString(" ") to removedLeadingCapital
}

/**
 * Cleans up orphaned punctuation, duplicate spaces, unambiguous vocal hesitation tokens, and
 * re-capitalizes the new leading word when a sentence-initial filler word was removed.
 */
fun normalizeTranscriptText(
    rawText: String,
    capitalizeLeadingWord: Boolean
): String {
    if (rawText.isBlank()) return ""

    val (withoutHesitations, removedLeadingCap) = stripUnambiguousTextHesitations(rawText)
    if (withoutHesitations.isBlank()) return ""

    var cleaned = withoutHesitations
        .trim()
        // Strip leading orphaned punctuation left behind after a leading filler removal (e.g. ", ich...")
        .replace(LEADING_ORPHAN_PUNCT_REGEX, "")
        // Collapse spaces before punctuation
        .replace(SPACE_BEFORE_PUNCT_REGEX, "$1")
        // Collapse duplicate punctuation (e.g. ", ," -> ",")
        .replace(DUPLICATE_PUNCT_REGEX, "$1")
        // Collapse multiple spaces
        .replace(MULTI_SPACE_REGEX, " ")
        .trim()

    if (cleaned.isEmpty()) return ""

    if (capitalizeLeadingWord || removedLeadingCap) {
        val firstLetterIdx = cleaned.indexOfFirst { it.isLetter() }
        if (firstLetterIdx >= 0 && cleaned[firstLetterIdx].isLowerCase()) {
            val ch = cleaned[firstLetterIdx].titlecase(Locale.getDefault())
            cleaned = cleaned.substring(0, firstLetterIdx) + ch + cleaned.substring(firstLetterIdx + 1)
        }
    }

    return cleaned
}

/**
 * Words that cannot grammatically end a standalone sentence when another spoken chunk immediately follows.
 * If `Voz` placed a synthetic `.` or `,` at the end of a chunk after one of these words because of a
 * mid-clause pause, [stitchChunkTranscripts] strips the synthetic punctuation and continues the clause.
 */
private val DANGLING_CHUNK_END_WORDS = setOf(
    // English articles, determiners, prepositions, conjunctions, auxiliaries, degree adverbs
    "the", "a", "an", "my", "your", "our", "their", "his", "its", "every",
    "to", "of", "in", "into", "onto", "for", "with", "without", "from", "by", "at",
    "between", "among", "through", "during", "including", "against", "towards", "toward", "upon", "within",
    "and", "or", "nor", "but", "so", "because", "since", "if", "when", "while", "although", "though",
    "unless", "until", "whether", "that", "which", "who", "whom", "whose", "as", "than", "like",
    "very", "really", "quite", "extremely",
    // German articles, determiners, prepositions, conjunctions, degree adverbs
    "der", "die", "das", "den", "dem", "des", "ein", "eine", "einen", "einem", "einer", "eines",
    "mein", "meine", "meinen", "meinem", "meiner", "dein", "deine", "sein", "seine", "unser", "unsere",
    "kein", "keine", "keinen", "keinem", "keiner",
    "und", "oder", "aber", "denn", "sondern", "weil", "dass", "sodass", "ob", "wenn", "als", "falls",
    "damit", "obwohl", "obgleich", "während", "indem", "bevor", "nachdem", "sobald", "solange",
    "in", "im", "ins", "an", "am", "ans", "auf", "aufs", "für", "fürs", "mit", "von", "vom",
    "zu", "zum", "zur", "bei", "beim", "nach", "aus", "über", "unter", "vor", "hinter", "neben",
    "zwischen", "durch", "gegen", "ohne", "um", "ums", "seit", "trotz", "wegen", "statt", "anstatt",
    "sehr", "ganz", "ziemlich", "besonders",
    // Romance / Dutch common articles, prepositions & conjunctions
    "le", "la", "les", "un", "une", "des", "du", "au", "aux", "et", "ou", "mais", "que", "pour", "dans", "avec",
    "el", "los", "las", "una", "unos", "unas", "y", "o", "pero", "porque", "para", "con", "por",
    "il", "lo", "gli", "uno", "e", "ma", "perché", "per", "con", "nel", "nella",
    "os", "as", "um", "uma", "mas", "para", "com",
    "het", "een", "en", "maar", "omdat", "voor", "met", "van"
)

/**
 * Clause-continuation connectors at the start of Chunk $N+1$ that join directly onto Chunk $N$ without
 * a preceding comma (stripping any synthetic `.` that `Voz` placed at the end of Chunk $N$).
 */
private val NO_COMMA_CONTINUATION_CONNECTORS = setOf(
    "and", "or", "nor", "because", "since", "unless", "until", "whether", "than", "as", "like",
    "with", "without", "into", "onto", "from", "between", "through", "about", "of", "by", "via",
    "und", "oder", "sowie",
    "et", "ou", "y", "e", "en", "of"
)

/**
 * Clause-continuation connectors (subordinating, contrastive, or relative) at the start of Chunk $N+1$
 * that join onto Chunk $N$ with a comma `,` instead of a synthetic full stop `.`.
 */
private val COMMA_CONTINUATION_CONNECTORS = setOf(
    "but", "yet", "although", "though", "whereas", "while", "which", "who", "whom", "whose", "whereby",
    "especially", "particularly", "including",
    "aber", "denn", "sondern", "weil", "dass", "sodass", "ob", "obwohl", "obgleich",
    "während", "indem", "damit", "bevor", "nachdem", "sobald", "solange", "falls", "sofern",
    "insbesondere", "zumal",
    "mais", "car", "parce", "puisque", "quoique",
    "pero", "sino", "porque", "aunque",
    "ma", "perché", "sebbene",
    "mas", "embora",
    "maar", "want", "omdat", "hoewel"
)

/**
 * Words that can follow `"that"` at the start of Chunk $N+1$ when `"that"` is a relative/complementizer
 * continuation of Chunk $N$ (e.g. `"the text. That is spoken"` -> `"the text that is spoken"`).
 */
private val THAT_CLAUSE_FOLLOWERS = setOf(
    "is", "are", "was", "were", "be", "been", "has", "have", "had", "does", "do", "did",
    "doesn't", "don't", "didn't", "isn't", "aren't", "wasn't", "weren't", "won't", "wouldn't",
    "can't", "cannot", "couldn't", "shouldn't", "mustn't",
    "will", "would", "can", "could", "should", "must", "may", "might",
    "makes", "made", "works", "worked", "happens", "happened", "means", "meant", "needs", "needed",
    "looks", "looked", "feels", "felt", "seems", "seemed", "stays", "stayed", "comes", "came",
    "goes", "went", "takes", "took", "gives", "gave", "gets", "got", "keeps", "kept",
    "i", "you", "we", "they", "he", "she", "it", "there", "the", "a", "an", "this", "these", "those",
    "my", "your", "our", "their", "his", "her", "its"
)

/**
 * Infinitive verbs that follow `"to"` at the start of Chunk $N+1$ when `"to ..."` continues Chunk $N$.
 */
private val TO_INFINITIVE_FOLLOWERS = setOf(
    "be", "have", "do", "make", "get", "take", "go", "come", "see", "know", "think", "look",
    "want", "give", "use", "find", "tell", "ask", "work", "seem", "feel", "try", "leave", "call",
    "keep", "let", "begin", "help", "talk", "turn", "start", "show", "hear", "play", "run",
    "move", "like", "live", "believe", "hold", "bring", "happen", "write", "provide", "sit",
    "stand", "lose", "pay", "meet", "include", "continue", "set", "learn", "change", "lead",
    "understand", "watch", "follow", "stop", "create", "speak", "read", "allow", "add", "spend",
    "grow", "open", "walk", "win", "offer", "remember", "love", "consider", "appear", "buy",
    "wait", "serve", "die", "send", "expect", "build", "stay", "fall", "cut", "reach", "kill",
    "remain", "suggest", "raise", "pass", "sell", "require", "report", "decide", "pull",
    "test", "fix", "update", "optimize", "improve", "prevent", "avoid", "ensure", "check", "enable",
    "disable", "configure", "transcribe", "record", "split", "process", "release", "publish"
)

private val GERMAN_DA_SUBORDINATE_FOLLOWERS = setOf(
    "ich", "du", "er", "sie", "es", "wir", "ihr", "man", "sich",
    "der", "die", "das", "den", "dem", "ein", "eine", "einen", "einem", "kein", "keine",
    "dies", "diese", "dieser", "dieses", "mein", "meine", "dein", "deine", "sein", "seine", "unser", "unsere"
)

private val GERMAN_ARTICLE_OR_POSSESSIVE_WORDS = setOf(
    "der", "die", "das", "den", "dem", "des",
    "ein", "eine", "einen", "einem", "einer", "eines",
    "kein", "keine", "keinen", "keinem", "keiner", "keines",
    "mein", "meine", "meinen", "meinem", "meiner", "meines",
    "dein", "deine", "deinen", "deinem", "deiner", "deines",
    "sein", "seine", "seinen", "seinem", "seiner", "seines",
    "unser", "unsere", "unseren", "unserem", "unserer", "unseres",
    "euer", "eure", "euren", "eurem", "eurer",
    "dieser", "diese", "dieses", "diesen", "diesem",
    "jeder", "jede", "jedes", "jeden", "jedem",
    "welcher", "welche", "welches", "welchen", "welchem",
    "im", "ins", "am", "ans", "vom", "zum", "zur", "beim", "fürs", "aufs", "ums"
)

/**
 * Words across English, German, and supported European languages that are always lowercase when they
 * appear mid-sentence (excludes German nouns and English `"I"`).
 */
private val LOWERCASEABLE_CONTINUATION_WORDS = setOf(
    // English function words, pronouns (except I), auxiliaries, modals, common verbs, adverbs, adjectives
    "you", "he", "she", "it", "we", "they", "me", "him", "her", "us", "them",
    "my", "your", "his", "its", "our", "their", "mine", "yours", "ours", "theirs",
    "myself", "yourself", "himself", "herself", "itself", "ourselves", "themselves",
    "this", "that", "these", "those", "who", "whom", "whose", "which", "what", "where", "when", "why", "how",
    "there", "here", "whereby", "wherein", "wherever", "whenever", "whatever", "whichever", "whoever",
    "the", "a", "an", "some", "any", "no", "none", "every", "each", "all", "both", "either", "neither",
    "another", "other", "others", "such", "many", "much", "more", "most", "few", "fewer", "fewest",
    "little", "less", "least", "several", "enough", "own", "same", "different", "next", "last",
    "first", "second", "third", "new", "old", "good", "better", "best", "bad", "worse", "worst",
    "big", "small", "long", "short", "high", "low", "great", "little", "right", "wrong", "able",
    "available", "possible", "impossible", "sure", "certain", "clear", "free", "full", "empty",
    "ready", "easy", "hard", "fast", "slow", "early", "late", "important", "whole", "true", "false",
    "and", "or", "nor", "but", "so", "yet", "for", "because", "although", "though", "while", "whereas",
    "if", "unless", "until", "since", "whether", "as", "than", "like", "once",
    "in", "on", "at", "to", "of", "off", "from", "by", "with", "without", "into", "onto", "upon",
    "out", "up", "down", "over", "under", "above", "below", "between", "among", "through", "during",
    "before", "after", "around", "about", "against", "across", "behind", "beyond", "within", "along",
    "towards", "toward", "despite", "except", "plus", "via", "including", "excluding",
    "is", "are", "was", "were", "be", "been", "being",
    "have", "has", "had", "having", "do", "does", "did", "doing", "done",
    "will", "would", "shall", "should", "can", "could", "may", "might", "must", "need", "needs", "needed",
    "isn't", "aren't", "wasn't", "weren't", "haven't", "hasn't", "hadn't",
    "don't", "doesn't", "didn't", "won't", "wouldn't", "shan't", "shouldn't", "can't", "cannot", "couldn't", "mustn't",
    "you're", "you've", "you'll", "you'd", "he's", "he'll", "he'd", "she's", "she'll", "she'd",
    "it's", "it'll", "we're", "we've", "we'll", "we'd", "they're", "they've", "they'll", "they'd",
    "that's", "that'll", "that'd", "there's", "here's", "what's", "who's", "where's", "how's", "let's",
    "not", "no", "yes", "just", "only", "also", "too", "very", "really", "quite", "rather", "almost",
    "nearly", "still", "already", "even", "ever", "never", "always", "often", "sometimes", "usually",
    "maybe", "perhaps", "probably", "actually", "basically", "especially", "particularly", "specifically",
    "currently", "recently", "finally", "immediately", "directly", "completely", "totally", "exactly",
    "simply", "quickly", "slowly", "easily", "automatically", "properly", "correctly",
    "now", "then", "today", "tomorrow", "yesterday", "soon", "later", "again", "back", "away", "together",
    "well", "far", "near", "ahead", "instead", "otherwise", "however", "therefore", "thus", "furthermore",
    "go", "goes", "going", "went", "gone", "get", "gets", "getting", "got", "gotten",
    "make", "makes", "making", "made", "take", "takes", "taking", "took", "taken",
    "see", "sees", "seeing", "saw", "seen", "know", "knows", "knowing", "knew", "known",
    "think", "thinks", "thinking", "thought", "come", "comes", "coming", "came",
    "want", "wants", "wanted", "wanting", "use", "uses", "using", "used",
    "find", "finds", "finding", "found", "give", "gives", "giving", "gave", "given",
    "tell", "tells", "telling", "told", "work", "works", "working", "worked",
    "call", "calls", "calling", "called", "try", "tries", "trying", "tried",
    "ask", "asks", "asking", "asked", "feel", "feels", "feeling", "felt",
    "become", "becomes", "becoming", "became", "leave", "leaves", "leaving", "left",
    "put", "puts", "putting", "mean", "means", "meaning", "meant",
    "keep", "keeps", "keeping", "kept", "let", "lets", "letting",
    "begin", "begins", "beginning", "began", "begun", "seem", "seems", "seeming", "seemed",
    "help", "helps", "helping", "helped", "talk", "talks", "talking", "talked",
    "turn", "turns", "turning", "turned", "start", "starts", "starting", "started",
    "show", "shows", "showing", "showed", "shown", "hear", "hears", "hearing", "heard",
    "play", "plays", "playing", "played", "run", "runs", "running", "ran",
    "move", "moves", "moving", "moved", "live", "lives", "living", "lived",
    "believe", "believes", "believing", "believed", "bring", "brings", "bringing", "brought",
    "happen", "happens", "happening", "happened", "write", "writes", "writing", "wrote", "written",
    "sit", "sits", "sitting", "sat", "stand", "stands", "standing", "stood",
    "lose", "loses", "losing", "lost", "pay", "pays", "paying", "paid",
    "meet", "meets", "meeting", "met", "include", "includes", "including", "included",
    "continue", "continues", "continuing", "continued", "set", "sets", "setting",
    "learn", "learns", "learning", "learned", "change", "changes", "changing", "changed",
    "lead", "leads", "leading", "led", "understand", "understands", "understanding", "understood",
    "watch", "watches", "watching", "watched", "follow", "follows", "following", "followed",
    "stop", "stops", "stopping", "stopped", "create", "creates", "creating", "created",
    "speak", "speaks", "speaking", "spoke", "spoken", "read", "reads", "reading",
    "allow", "allows", "allowing", "allowed", "add", "adds", "adding", "added",
    "spend", "spends", "spending", "spent", "grow", "grows", "growing", "grew", "grown",
    "open", "opens", "opening", "opened", "walk", "walks", "walking", "walked",
    "win", "wins", "winning", "won", "offer", "offers", "offering", "offered",
    "remember", "remembers", "remembering", "remembered", "consider", "considers", "considering", "considered",
    "appear", "appears", "appearing", "appeared", "buy", "buys", "buying", "bought",
    "wait", "waits", "waiting", "waited", "send", "sends", "sending", "sent",
    "build", "builds", "building", "built", "stay", "stays", "staying", "stayed",
    "cut", "cuts", "cutting", "reach", "reaches", "reaching", "reached",
    "remain", "remains", "remaining", "remained", "suggest", "suggests", "suggesting", "suggested",
    "update", "updates", "updating", "updated", "fix", "fixes", "fixing", "fixed",
    "optimize", "optimizes", "optimizing", "optimized", "mess", "messes", "messing", "messed",
    // German function words, pronouns, articles, prepositions, conjunctions, auxiliaries, modals, verbs, adverbs, adjectives
    "ich", "du", "er", "sie", "es", "wir", "ihr", "mich", "dich", "sich", "uns", "euch", "mir", "dir", "ihm", "ihnen",
    "mein", "meine", "meinen", "meinem", "meiner", "meines",
    "dein", "deine", "deinen", "deinem", "deiner", "deines",
    "sein", "seine", "seinen", "seinem", "seiner", "seines",
    "unser", "unsere", "unseren", "unserem", "unserer", "unseres",
    "euer", "eure", "euren", "eurem", "eurer",
    "dies", "diese", "dieser", "dieses", "diesen", "diesem",
    "jener", "jene", "jenes", "jenen", "jenem",
    "welche", "welcher", "welches", "welchen", "welchem",
    "jeder", "jede", "jedes", "jeden", "jedem",
    "wer", "was", "wo", "wann", "warum", "wie", "wohin", "woher", "womit", "wofür", "worüber", "wodurch", "woran", "worauf",
    "man", "jemand", "niemand", "etwas", "nichts", "alles", "alle", "allen", "aller", "allem",
    "viele", "vielen", "vieler", "viel", "wenig", "wenige", "wenigen", "einige", "einigen", "manche", "manchen",
    "andere", "anderen", "anderer", "anderem", "anderes", "beide", "beiden",
    "kein", "keine", "keinen", "keinem", "keiner", "keines",
    "der", "die", "das", "den", "dem", "des", "ein", "eine", "einen", "einem", "einer", "eines",
    "und", "oder", "aber", "denn", "sondern", "doch", "jedoch", "weil", "da", "dass", "sodass",
    "ob", "wenn", "als", "falls", "sofern", "sobald", "solange", "bevor", "ehe", "nachdem", "während",
    "indem", "damit", "obwohl", "obgleich", "trotzdem", "deshalb", "deswegen", "darum", "daher",
    "sonst", "außerdem", "zudem", "sowie", "weder", "noch", "entweder", "je", "desto", "umso", "zumal",
    "in", "im", "ins", "an", "am", "ans", "auf", "aufs", "für", "fürs", "mit", "von", "vom",
    "zu", "zum", "zur", "bei", "beim", "nach", "aus", "über", "unter", "vor", "hinter", "neben",
    "zwischen", "durch", "gegen", "ohne", "um", "ums", "wider", "seit", "trotz", "wegen",
    "statt", "anstatt", "außer", "entlang", "gegenüber", "gemäß", "laut", "zufolge", "ab", "bis", "pro", "per",
    "ist", "sind", "war", "waren", "gewesen", "bin", "bist", "seid", "sei", "seien", "wäre", "wären",
    "wird", "werden", "wurde", "wurden", "geworden", "würde", "würden",
    "hat", "haben", "hatte", "hatten", "gehabt", "habe", "hast", "habt", "hätte", "hätten",
    "kann", "können", "konnte", "konnten", "gekonnt", "ре", "kanst", "kannst", "könnt", "könnte", "könnten",
    "muss", "müssen", "musste", "mussten", "gemusst", "musst", "müsst", "müsste", "müssten",
    "soll", "sollen", "sollte", "sollten", "gesollt", "sollst", "sollt",
    "will", "wollen", "wollte", "wollten", "gewollt", "willst", "wollt",
    "darf", "dürfen", "durfte", "durften", "gedurft", "darfst", "dürft", "dürfte", "dürften",
    "mag", "mögen", "mochte", "mochten", "gemocht", "möchte", "möchten", "möchtest",
    "nicht", "auch", "noch", "schon", "erst", "nur", "sehr", "ganz", "recht", "ziemlich", "etwa",
    "fast", "kaum", "vielleicht", "wahrscheinlich", "natürlich", "eigentlich", "wirklich", "immer",
    "nie", "niemals", "oft", "manchmal", "meistens", "heute", "morgen", "gestern", "jetzt", "nun",
    "dann", "danach", "dabei", "dafür", "dagegen", "dahin", "damit", "daneben", "darauf", "daran",
    "darin", "darüber", "darunter", "davon", "davor", "dazu", "dazwischen", "hier", "dort", "gerade",
    "gleich", "eben", "mal", "ja", "nein", "wohl", "ebenfalls", "besonders", "insbesondere",
    "vorbei", "weiter", "wieder", "zurück", "zusammen", "allein", "alleine", "bereit", "fertig",
    "gut", "besser", "besten", "schlecht", "schlechter", "neu", "neue", "neuen", "neuer", "neues", "neuem",
    "alt", "alte", "alten", "alter", "altes", "groß", "große", "großen", "großer", "großes",
    "klein", "kleine", "kleinen", "kleiner", "kleines", "lang", "lange", "langen", "kurz", "kurze", "kurzen",
    "erste", "ersten", "erster", "erstes", "letzte", "letzten", "letzter", "letztes",
    "nächste", "nächsten", "nächster", "nächstes", "eigene", "eigenen", "eigener", "eigenes",
    "gleiche", "gleichen", "ganze", "ganzen", "aktuelle", "aktuellen", "wichtig", "wichtige", "wichtigen",
    "möglich", "mögliche", "möglichen", "schnell", "schneller", "langsam", "einfach", "automatisch", "sofort",
    "mache", "machst", "macht", "machen", "gemacht", "gehe", "gehst", "geht", "gehen", "gegangen",
    "komme", "kommst", "kommt", "kommen", "gekommen", "sehe", "siehst", "sieht", "sehen", "gesehen",
    "sage", "sagst", "sagt", "sagen", "gesagt", "gebe", "gibst", "gibt", "geben", "gegeben",
    "nehme", "nimmst", "nimmt", "nehmen", "genommen", "finde", "findest", "findet", "finden", "gefunden",
    "bleibe", "bleibst", "bleibt", "bleiben", "geblieben", "lasse", "lässt", "lassen", "gelassen",
    "stehe", "stehst", "steht", "stehen", "gestanden", "liege", "liegst", "liegt", "liegen", "gelegen",
    "fahre", "fährst", "fährt", "fahren", "gefahren", "arbeite", "arbeitest", "arbeitet", "arbeiten", "gearbeitet",
    "spreche", "sprichst", "spricht", "sprechen", "gesprochen", "laufe", "läufst", "läuft", "laufen", "gelaufen",
    "versuche", "versuchst", "versucht", "versuchen", "funktioniere", "funktioniert", "funktionieren",
    "teste", "testest", "testet", "testen", "getestet", "nutze", "nutzt", "nutzen", "genutzt",
    "brauche", "brauchst", "braucht", "brauchen", "gebraucht", "denke", "denkst", "denkt", "denken", "gedacht",
    "glaube", "glaubst", "glaubt", "glauben", "weiß", "weißt", "wissen", "gewusst",
    // Romance / Dutch common continuation words
    "et", "ou", "mais", "donc", "car", "ni", "que", "qui", "quoi", "dont", "où", "si", "comme", "quand",
    "parce", "puisque", "lorsque", "quoique", "pour", "dans", "sur", "sous", "avec", "sans", "chez",
    "vers", "contre", "entre", "par", "de", "du", "des", "au", "aux", "le", "la", "les", "un", "une",
    "ce", "cet", "cette", "ces", "mon", "ma", "mes", "ton", "ta", "tes", "son", "sa", "ses",
    "notre", "nos", "votre", "vos", "leur", "leurs", "je", "tu", "il", "elle", "on", "nous", "vous", "ils", "elles",
    "est", "sont", "pas", "plus", "très", "bien", "aussi", "encore", "déjà", "toujours", "jamais",
    "y", "e", "o", "u", "pero", "sino", "porque", "pues", "aunque", "cuando", "donde", "como",
    "para", "por", "con", "sin", "sobre", "hacia", "hasta", "desde", "según", "durante", "mediante",
    "el", "los", "las", "una", "unos", "unas", "este", "esta", "estos", "estas", "ese", "esa", "esos", "esas",
    "mi", "mis", "tus", "su", "sus", "también", "ya", "muy", "más", "menos",
    "ma", "perché", "sebbene", "quando", "dove", "anche", "non", "più", "molto", "il", "lo", "gli", "uno",
    "mas", "embora", "onde", "não", "também", "muito", "mais", "os", "as", "um", "uma",
    "en", "maar", "want", "omdat", "hoewel", "dat", "dit", "deze", "het", "een", "voor", "met", "van", "aan", "op", "uit", "niet", "ook"
)

/**
 * Common proper nouns in English/European languages that must stay capitalized even mid-sentence when
 * `!isGerman` allows general mid-sentence lowercasing.
 */
private val PROPER_NOUNS_KEEP_CAPITALIZED = setOf(
    "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday",
    "january", "february", "march", "april", "june", "july", "august", "september", "october", "november", "december",
    "english", "german", "french", "spanish", "italian", "portuguese", "dutch", "russian", "polish",
    "chinese", "japanese", "korean", "arabic", "hindi", "turkish",
    "america", "american", "europe", "european", "germany", "france", "spain", "italy", "england", "britain", "british",
    "google", "android", "apple", "microsoft", "windows", "linux", "github", "openflow", "voz", "litert", "qualcomm", "snapdragon", "samsung", "pixel"
)

internal fun shouldLowercaseMidSentenceToken(
    firstToken: String,
    secondToken: String?,
    lastPrevWord: String,
    isGerman: Boolean,
    allowGeneralEnglishLowercase: Boolean,
    customVocabLower: Set<String>
): Boolean {
    val core = extractWordCore(firstToken)
    if (core.isEmpty()) return false
    val lower = core.lowercase(Locale.ROOT)
    if (lower in customVocabLower) return false
    // Never lowercase English "I" or contractions "I'm", "I've", "I'll", "I'd"
    if (core == "I" || core.startsWith("I'") || core.startsWith("I’")) return false
    // Never lowercase acronyms or CamelCase words (uppercase letter after index 0)
    for (idx in 1 until core.length) {
        if (core[idx].isUpperCase()) return false
    }
    if (!core[0].isUpperCase()) return false

    if (lower in LOWERCASEABLE_CONTINUATION_WORDS) return true

    if (isGerman) {
        // In German, if the previous chunk ended with an article/possessive ("der", "die", "das", "ein", "im")
        // and this word has an inflected adjective ending ("-en", "-em", "-er", "-es", "-e") followed by a
        // capitalized German noun, then this word is an attributive adjective and should be lowercase.
        if (lastPrevWord in GERMAN_ARTICLE_OR_POSSESSIVE_WORDS && secondToken != null) {
            val secondCore = extractWordCore(secondToken)
            val hasAdjectiveSuffix = lower.endsWith("en") || lower.endsWith("em") ||
                lower.endsWith("er") || lower.endsWith("es") || lower.endsWith("e")
            if (hasAdjectiveSuffix && secondCore.isNotEmpty() && secondCore[0].isUpperCase()) {
                return true
            }
        }
        return false
    }

    // In non-German languages (e.g. English), ordinary nouns/gerunds/verbs ("chunking", "text", "bubble")
    // are lowercase mid-sentence unless they are proper nouns.
    if (allowGeneralEnglishLowercase && lower !in PROPER_NOUNS_KEEP_CAPITALIZED) {
        return true
    }
    return false
}

internal fun lowercaseFirstLetterOfToken(token: String): String {
    val idx = token.indexOfFirst { it.isLetter() }
    if (idx < 0 || !token[idx].isUpperCase()) return token
    return token.substring(0, idx) + token[idx].lowercaseChar() + token.substring(idx + 1)
}

/**
 * Stitches the transcripts of sequential audio chunks (from either live pause-chunking or offline
 * auto-chunking) into a single, grammatically continuous transcript.
 *
 * Solves the root causes of chunked text degradation:
 * 1. **Boundary Word Deduplication:** Deduplicates 1- or 2-word stutters/overlaps across chunk cuts
 *    (e.g. `"so that."` + `"That the chunking"` -> `"so that the chunking"`).
 * 2. **Dangling Non-Terminal Word Repair:** When Chunk $N$ ends on an article, preposition, conjunction,
 *    or auxiliary (`"the."`, `"to."`, `"that."`, `"and."`, `"der."`, `"die."`, `"weil."`), strips the
 *    synthetic period `.` added by `Voz` and lowercases the continuation in Chunk $N+1$.
 * 3. **Clause-Continuation Punctuation & Casing Reconciliation:** When Chunk $N$ ends with `.` and
 *    Chunk $N+1$ begins with a coordinating or subordinating continuation (`"And ..."`, `"Because ..."`,
 *    `"Or ..."`, `"Which ..."`, `"But ..."`, `"Und ..."`, `"Weil ..."`, `"Dass ..."`), removes or converts
 *    the synthetic `.` to `,` and lowercases the connector while preserving legitimate multi-sentence
 *    boundaries and German noun capitalization.
 */
fun stitchChunkTranscripts(
    chunks: List<String>,
    language: String? = null,
    customVocabulary: List<String> = emptyList()
): String {
    if (chunks.isEmpty()) return ""
    val isGerman = language?.lowercase(Locale.ROOT)?.startsWith("de") == true
    val customVocabLower = if (customVocabulary.isEmpty()) {
        emptySet()
    } else {
        customVocabulary.mapNotNull { term ->
            val clean = extractWordCore(term.trim()).lowercase(Locale.ROOT)
            clean.ifEmpty { null }
        }.toSet()
    }

    val cleanedChunks = ArrayList<String>(chunks.size)
    for (raw in chunks) {
        val norm = normalizeTranscriptText(raw, capitalizeLeadingWord = false)
        if (norm.any { it.isLetterOrDigit() }) {
            cleanedChunks.add(norm)
        }
    }
    if (cleanedChunks.isEmpty()) return ""
    if (cleanedChunks.size == 1) {
        val single = normalizeTranscriptText(cleanedChunks[0], capitalizeLeadingWord = true)
        return applyCustomVocabulary(single, customVocabulary)
    }

    var accumulated = normalizeTranscriptText(cleanedChunks[0], capitalizeLeadingWord = true)
    for (idx in 1 until cleanedChunks.size) {
        accumulated = mergeTwoChunkTranscripts(
            prev = accumulated,
            next = cleanedChunks[idx],
            isGerman = isGerman,
            customVocabLower = customVocabLower
        )
    }

    val finalNormalized = normalizeTranscriptText(accumulated, capitalizeLeadingWord = true)
    return applyCustomVocabulary(finalNormalized, customVocabulary)
}

internal fun mergeTwoChunkTranscripts(
    prev: String,
    next: String,
    isGerman: Boolean,
    customVocabLower: Set<String>
): String {
    var prevTrimmed = prev.trim()
    val nextTrimmed = next.trim()
    if (prevTrimmed.isEmpty()) return nextTrimmed
    if (nextTrimmed.isEmpty()) return prevTrimmed

    val prevTokens = prevTrimmed.split(MULTI_SPACE_REGEX).toMutableList()
    val nextTokens = nextTrimmed.split(MULTI_SPACE_REGEX).toMutableList()
    if (prevTokens.isEmpty()) return nextTrimmed
    if (nextTokens.isEmpty()) return prevTrimmed

    // 1. Check 2-word boundary repetition (e.g. "... to the." + "To the store.")
    if (prevTokens.size >= 2 && nextTokens.size >= 2) {
        val prevCore1 = extractWordCore(prevTokens[prevTokens.size - 2]).lowercase(Locale.ROOT)
        val prevCore2 = extractWordCore(prevTokens[prevTokens.size - 1]).lowercase(Locale.ROOT)
        val nextCore1 = extractWordCore(nextTokens[0]).lowercase(Locale.ROOT)
        val nextCore2 = extractWordCore(nextTokens[1]).lowercase(Locale.ROOT)
        if (prevCore1.isNotEmpty() && prevCore2.isNotEmpty() &&
            prevCore1 == nextCore1 && prevCore2 == nextCore2
        ) {
            val secondNextTrailingPunct = nextTokens[1].takeLastWhile { !it.isLetterOrDigit() }
            nextTokens.removeAt(0)
            nextTokens.removeAt(0)
            val strippedLastPrev = prevTokens.last().dropLastWhile { it in ".,!?;:-–—" }
            prevTokens[prevTokens.lastIndex] = if (nextTokens.isEmpty() && secondNextTrailingPunct.isNotEmpty()) {
                strippedLastPrev + secondNextTrailingPunct
            } else {
                strippedLastPrev
            }
            if (nextTokens.isEmpty()) {
                return prevTokens.joinToString(" ")
            }
            prevTrimmed = prevTokens.joinToString(" ")
        }
    }

    // 2. Check 1-word boundary repetition (e.g. "... so that." + "That the chunking...")
    val lastPrevCore = extractWordCore(prevTokens.last()).lowercase(Locale.ROOT)
    val firstNextCore = extractWordCore(nextTokens.first()).lowercase(Locale.ROOT)
    if (lastPrevCore.isNotEmpty() && lastPrevCore == firstNextCore) {
        val dupNextTrailingPunct = nextTokens.first().takeLastWhile { !it.isLetterOrDigit() }
        nextTokens.removeAt(0)
        val strippedLastPrev = prevTokens.last().dropLastWhile { it in ".,!?;:-–—" }
        prevTokens[prevTokens.lastIndex] = if (nextTokens.isEmpty() && dupNextTrailingPunct.isNotEmpty()) {
            strippedLastPrev + dupNextTrailingPunct
        } else {
            strippedLastPrev
        }
        if (nextTokens.isEmpty()) {
            return prevTokens.joinToString(" ")
        }
        prevTrimmed = prevTokens.joinToString(" ")
    }

    val updatedLastPrevCore = extractWordCore(prevTokens.last()).lowercase(Locale.ROOT)
    val firstNextToken = nextTokens[0]
    val firstNextWord = extractWordCore(firstNextToken).lowercase(Locale.ROOT)
    val secondNextToken = nextTokens.getOrNull(1)
    val secondNextWord = secondNextToken?.let { extractWordCore(it).lowercase(Locale.ROOT) } ?: ""

    val prevEndsWithPeriod = prevTrimmed.endsWith(".") && !prevTrimmed.endsWith("...")
    val prevEndsWithTerminal = prevEndsWithPeriod ||
        prevTrimmed.endsWith("!") ||
        prevTrimmed.endsWith("?") ||
        prevTrimmed.endsWith("…") ||
        prevTrimmed.endsWith("...")

    // Case A: Previous chunk ends on a dangling word ("the.", "to.", "that.", "and.", "der.", "weil.")
    if (updatedLastPrevCore in DANGLING_CHUNK_END_WORDS) {
        val cleanedPrev = prevTrimmed.dropLastWhile { it in ".,!?;:-–—" }
        if (shouldLowercaseMidSentenceToken(
                firstToken = firstNextToken,
                secondToken = secondNextToken,
                lastPrevWord = updatedLastPrevCore,
                isGerman = isGerman,
                allowGeneralEnglishLowercase = true,
                customVocabLower = customVocabLower
            )
        ) {
            nextTokens[0] = lowercaseFirstLetterOfToken(firstNextToken)
        }
        return "$cleanedPrev ${nextTokens.joinToString(" ")}"
    }

    // Case B: Previous chunk does NOT end with terminal sentence punctuation (ends with bare word or `,`, `;`, `:`, `-`)
    if (!prevEndsWithTerminal) {
        val cleanedPrev = if (prevTrimmed.endsWith(",") && updatedLastPrevCore in NO_COMMA_AFTER_WORDS) {
            prevTrimmed.dropLast(1)
        } else {
            prevTrimmed
        }
        if (shouldLowercaseMidSentenceToken(
                firstToken = firstNextToken,
                secondToken = secondNextToken,
                lastPrevWord = updatedLastPrevCore,
                isGerman = isGerman,
                allowGeneralEnglishLowercase = true,
                customVocabLower = customVocabLower
            )
        ) {
            nextTokens[0] = lowercaseFirstLetterOfToken(firstNextToken)
        }
        return "$cleanedPrev ${nextTokens.joinToString(" ")}"
    }

    // Case C: Previous chunk ends with a synthetic `.` and next chunk begins with a clause-continuation connector
    if (prevEndsWithPeriod && firstNextWord !in customVocabLower) {
        val isTwoWordNoCommaConnector =
            (firstNextWord == "so" && secondNextWord == "that") ||
                (firstNextWord == "as" && secondNextWord == "well") ||
                (firstNextWord == "in" && secondNextWord == "order") ||
                (firstNextWord == "or" && secondNextWord == "at")
        val isThatContinuation = firstNextWord == "that" && secondNextWord in THAT_CLAUSE_FOLLOWERS
        val isToInfinitiveContinuation = firstNextWord == "to" && secondNextWord in TO_INFINITIVE_FOLLOWERS
        val isForContinuation = firstNextWord == "for" &&
            secondNextWord.isNotEmpty() &&
            secondNextWord != "example" &&
            secondNextWord != "instance" &&
            !firstNextToken.endsWith(",")

        val isNoCommaContinuation = firstNextWord in NO_COMMA_CONTINUATION_CONNECTORS ||
            isTwoWordNoCommaConnector ||
            isThatContinuation ||
            isToInfinitiveContinuation ||
            isForContinuation

        val isTwoWordCommaConnector =
            (firstNextWord == "even" && secondNextWord == "though") ||
                (firstNextWord == "such" && secondNextWord == "as") ||
                (firstNextWord == "vor" && secondNextWord == "allem")
        val isGermanDaSubordinate = isGerman && firstNextWord == "da" && secondNextWord in GERMAN_DA_SUBORDINATE_FOLLOWERS

        val isCommaContinuation = !isNoCommaContinuation && (
            firstNextWord in COMMA_CONTINUATION_CONNECTORS ||
                isTwoWordCommaConnector ||
                isGermanDaSubordinate
            )

        if (isNoCommaContinuation) {
            val prevWithoutPeriod = prevTrimmed.dropLast(1)
            nextTokens[0] = lowercaseFirstLetterOfToken(firstNextToken)
            return "$prevWithoutPeriod ${nextTokens.joinToString(" ")}"
        }

        if (isCommaContinuation) {
            val prevWithComma = prevTrimmed.dropLast(1) + ","
            nextTokens[0] = lowercaseFirstLetterOfToken(firstNextToken)
            return "$prevWithComma ${nextTokens.joinToString(" ")}"
        }
    }

    return "$prevTrimmed ${nextTokens.joinToString(" ")}"
}

/**
 * Compiled per-term regex cache. `applyCustomVocabulary` runs once per audio chunk (and again per word-level
 * pass), so recompiling `Regex(...)` for every vocabulary term on every call was pure allocation churn.
 */
private val CUSTOM_VOCAB_REGEX_CACHE = java.util.concurrent.ConcurrentHashMap<String, Regex>()
private const val CUSTOM_VOCAB_REGEX_CACHE_MAX = 512

private fun customVocabularyRegex(trimmed: String): Regex {
    CUSTOM_VOCAB_REGEX_CACHE[trimmed]?.let { return it }
    val escaped = Regex.escape(trimmed)
    val leadingBoundary = if (trimmed.first().isLetterOrDigit()) "\\b" else "(?<!\\w)"
    val trailingBoundary = if (trimmed.last().isLetterOrDigit()) "\\b" else "(?!\\w)"
    val compiled = Regex("$leadingBoundary$escaped$trailingBoundary", RegexOption.IGNORE_CASE)
    if (CUSTOM_VOCAB_REGEX_CACHE.size >= CUSTOM_VOCAB_REGEX_CACHE_MAX) {
        CUSTOM_VOCAB_REGEX_CACHE.clear()
    }
    CUSTOM_VOCAB_REGEX_CACHE[trimmed] = compiled
    return compiled
}

/**
 * Applies user-configured custom vocabulary terms (canonical casing and close phonetic/edit-distance
 * token biasing) to the transcript text.
 */
fun applyCustomVocabulary(text: String, customVocabulary: List<String>): String {
    if (text.isBlank() || customVocabulary.isEmpty()) return text
    var updated = text
    for (vocabTerm in customVocabulary) {
        val trimmed = vocabTerm.trim()
        if (trimmed.isEmpty()) continue
        // Replace case-insensitive matches with the user's canonical casing, supporting both
        // alphanumeric terms and terms starting/ending with punctuation (e.g. ".NET", "C++").
        updated = updated.replace(
            customVocabularyRegex(trimmed),
            Regex.escapeReplacement(trimmed)
        )
    }
    return updated
        .split(' ')
        .joinToString(" ") { token -> biasWordWithCustomVocabulary(token, customVocabulary) }
}

internal fun biasWordWithCustomVocabulary(wordText: String, customVocabulary: List<String>): String {
    if (wordText.isBlank() || customVocabulary.isEmpty()) return wordText
    val leadingPunct = wordText.takeWhile { !it.isLetterOrDigit() }
    val trailingPunct = wordText.takeLastWhile { !it.isLetterOrDigit() }
    val core = wordText.substring(leadingPunct.length, wordText.length - trailingPunct.length)
    if (core.isEmpty()) return wordText

    for (term in customVocabulary) {
        val cleanTerm = term.trim()
        if (cleanTerm.isEmpty() || cleanTerm.contains(' ')) continue
        if (core.equals(cleanTerm, ignoreCase = true)) {
            return leadingPunct + cleanTerm + trailingPunct
        }
        // Zero-allocation single-character edit distance biasing for words >= 5 characters
        if (core.length >= 5 && cleanTerm.length >= 5 && isSingleEditDistanceIgnoreCase(core, cleanTerm)) {
            return leadingPunct + cleanTerm + trailingPunct
        }
    }
    return wordText
}

/**
 * Fast $O(N)$ zero-allocation check for whether [a] and [b] are at most 1 Levenshtein edit apart
 * (case-insensitive), avoiding `IntArray` allocations per word-vocabulary pair.
 */
internal fun isSingleEditDistanceIgnoreCase(a: String, b: String): Boolean {
    val lenA = a.length
    val lenB = b.length
    if (abs(lenA - lenB) > 1) return false

    var i = 0
    var j = 0
    var edits = 0
    while (i < lenA && j < lenB) {
        if (a[i].equals(b[j], ignoreCase = true)) {
            i++
            j++
        } else {
            edits++
            if (edits > 1) return false
            when {
                lenA > lenB -> i++
                lenB > lenA -> j++
                else -> {
                    i++
                    j++
                }
            }
        }
    }
    if (i < lenA || j < lenB) {
        edits++
    }
    return edits == 1
}
