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

package com.voicebubble.openflow.ui.settings

import ai.desertant.voz.Voz
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.voicebubble.openflow.core.speech.AotArtifactKind
import com.voicebubble.openflow.core.speech.AotCompileSessionState
import com.voicebubble.openflow.core.speech.AotCompileState
import com.voicebubble.openflow.core.speech.AotCompileTarget
import com.voicebubble.openflow.core.speech.AotCompiledInfo
import com.voicebubble.openflow.core.speech.FlowFieldContext
import com.voicebubble.openflow.core.speech.GemmaTextProcessor
import com.voicebubble.openflow.core.speech.LlmBenchmarkResult
import com.voicebubble.openflow.core.speech.LlmSinglePassMetrics
import com.voicebubble.openflow.core.speech.ModelLoadState
import com.voicebubble.openflow.core.speech.NpuHardwareManager
import com.voicebubble.openflow.core.speech.NpuVendor
import com.voicebubble.openflow.core.speech.OnDeviceAotCompiler
import com.voicebubble.openflow.core.speech.OpenAiCompatibleClient
import com.voicebubble.openflow.core.speech.PipelinePhase
import com.voicebubble.openflow.core.speech.SmartPipeline
import com.voicebubble.openflow.settings.ExynosAotSoc
import com.voicebubble.openflow.settings.Cleanup1Tone
import com.voicebubble.openflow.settings.CleanupTaggerStyle
import com.voicebubble.openflow.settings.CohereTranscribeVariant
import com.voicebubble.openflow.settings.CohereTranscriptMode
import com.voicebubble.openflow.settings.DesertAntModel
import com.voicebubble.openflow.settings.DesertAntModelStorage
import com.voicebubble.openflow.settings.DownloadSessionState
import com.voicebubble.openflow.settings.FluidSpeechMode
import com.voicebubble.openflow.settings.FluidSpeechProVariant
import com.voicebubble.openflow.settings.GemmaPromptPreset
import com.voicebubble.openflow.settings.LlmBenchmarkSample
import com.voicebubble.openflow.settings.LlmModelChoice
import com.voicebubble.openflow.settings.LlmProviderMode
import com.voicebubble.openflow.settings.LlmRuntimeBackend
import com.voicebubble.openflow.settings.LlmThinkingEffort
import com.voicebubble.openflow.settings.ModelDownloadManager
import com.voicebubble.openflow.settings.ModelSettings
import com.voicebubble.openflow.settings.NemotronChunkSize
import com.voicebubble.openflow.settings.ParakeetUltraAotSoc
import com.voicebubble.openflow.settings.ParakeetUltraRuntime
import com.voicebubble.openflow.settings.ParakeetUltraVariant
import com.voicebubble.openflow.settings.ParakeetV3AotSoc
import com.voicebubble.openflow.settings.ParakeetV3Variant
import com.voicebubble.openflow.settings.PunctuationModelChoice
import com.voicebubble.openflow.settings.S1MiniContextMode
import com.voicebubble.openflow.settings.S1MiniStructure
import com.voicebubble.openflow.settings.S1MiniStyling
import com.voicebubble.openflow.settings.SttEngine
import com.voicebubble.openflow.settings.SttEngineCategory
import com.voicebubble.openflow.settings.VozVariant
import com.voicebubble.openflow.settings.WHISPER_SUPPORTED_LANGUAGES
import com.voicebubble.openflow.settings.WhisperModelFamily
import com.voicebubble.openflow.settings.WhisperRuntime
import com.voicebubble.openflow.settings.WhisperVariant
import com.voicebubble.openflow.settings.supportedLanguages
import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun SpeechRecognitionSettingsSection(
    settings: ModelSettings,
    onSettingsChanged: (ModelSettings) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val smartPipeline = remember { SmartPipeline.getInstance(context) }
    val downloadState by ModelDownloadManager.sessionState.collectAsState()
    val pipelineStatus by smartPipeline.pipelineStatus.collectAsState()
    val storageVersion by DesertAntModelStorage.storageVersion.collectAsState()
    val aotCompileSession by OnDeviceAotCompiler.compileState.collectAsState()

    var storageRefreshTick by remember { mutableIntStateOf(0) }
    var aotRefreshTick by remember { mutableIntStateOf(0) }
    var resumeRefreshTick by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                resumeRefreshTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var newVocabInput by remember { mutableStateOf("") }
    var customPromptDraft by remember { mutableStateOf(settings.gemmaCustomPrompt) }
    LaunchedEffect(settings.gemmaCustomPrompt) {
        if (customPromptDraft != settings.gemmaCustomPrompt) {
            customPromptDraft = settings.gemmaCustomPrompt
        }
    }
    LaunchedEffect(customPromptDraft) {
        if (customPromptDraft == settings.gemmaCustomPrompt) return@LaunchedEffect
        delay(250L)
        val latest = ModelSettings.load(context)
        if (latest.gemmaCustomPrompt != customPromptDraft) {
            ModelSettings.save(context, latest.copy(gemmaCustomPrompt = customPromptDraft))
            onSettingsChanged(latest.copy(gemmaCustomPrompt = customPromptDraft))
            smartPipeline.reloadSettingsAsync(latest.copy(gemmaCustomPrompt = customPromptDraft))
        }
    }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            OnDeviceAotCompiler.purgeUnsupportedLegacyCaches(context)
        }
    }

    val downloadedStatusMap = remember { mutableStateMapOf<DesertAntModel, Boolean>() }
    val anyVariantDownloadedMap = remember { mutableStateMapOf<DesertAntModel, Boolean>() }
    val diskBytesMap = remember { mutableStateMapOf<DesertAntModel, Long>() }
    var cachedVozVariants by remember { mutableStateOf<Set<VozVariant>>(emptySet()) }
    var vozVariantBytesMap by remember { mutableStateOf<Map<VozVariant, Long>>(emptyMap()) }
    var unusedVozDiskBytes by remember { mutableStateOf(0L) }
    var cachedNemotronChunks by remember { mutableStateOf<Set<NemotronChunkSize>>(emptySet()) }
    var nemotronChunkBytesMap by remember { mutableStateOf<Map<NemotronChunkSize, Long>>(emptyMap()) }
    var nemotronSharedCoreBytes by remember { mutableStateOf(0L) }
    var cachedParakeetVariants by remember { mutableStateOf<Set<ParakeetUltraVariant>>(emptySet()) }
    var parakeetVariantBytesMap by remember { mutableStateOf<Map<ParakeetUltraVariant, Long>>(emptyMap()) }
    var parakeetSharedCoreBytes by remember { mutableStateOf(0L) }
    var cachedCohereVariants by remember { mutableStateOf<Set<CohereTranscribeVariant>>(emptySet()) }
    var cohereVariantBytesMap by remember { mutableStateOf<Map<CohereTranscribeVariant, Long>>(emptyMap()) }
    var cohereSharedCoreBytes by remember { mutableStateOf(0L) }
    var cachedParakeetV3Variants by remember { mutableStateOf<Set<ParakeetV3Variant>>(emptySet()) }
    var parakeetV3VariantBytesMap by remember { mutableStateOf<Map<ParakeetV3Variant, Long>>(emptyMap()) }
    var cachedFluidSpeechVariants by remember { mutableStateOf<Set<FluidSpeechProVariant>>(emptySet()) }
    var fluidSpeechVariantBytesMap by remember { mutableStateOf<Map<FluidSpeechProVariant, Long>>(emptyMap()) }
    var cachedWhisperVariants by remember { mutableStateOf<Map<WhisperModelFamily, Set<WhisperVariant>>>(emptyMap()) }
    var whisperVariantBytesMap by remember { mutableStateOf<Map<Pair<WhisperModelFamily, WhisperVariant>, Long>>(emptyMap()) }
    var unusedParakeetDiskBytes by remember { mutableStateOf(0L) }
    var unusedParakeetV3DiskBytes by remember { mutableStateOf(0L) }
    var hasLoadedStorage by remember { mutableStateOf(false) }
    val activeParakeetAotSoc = remember { ParakeetUltraAotSoc.detectCurrentDevice() }
    val activeParakeetV3AotSoc = remember { ParakeetV3AotSoc.detectCurrentDevice() }
    var isDeletingStorage by remember { mutableStateOf(false) }
    var storageActionFeedback by remember { mutableStateOf<String?>(null) }
    val downloadProgressBucket = downloadState.modelDownloadedBytes / (5L * 1024L * 1024L)
    LaunchedEffect(
        settings,
        storageRefreshTick,
        resumeRefreshTick,
        storageVersion,
        aotRefreshTick,
        aotCompileSession.isCompiling,
        downloadState.isRunning,
        downloadState.isPaused,
        downloadState.isCompleted,
        downloadState.activeModel,
        downloadProgressBucket,
        downloadState.errorMessage,
        downloadState.pendingAutoEnableModels,
        downloadState.activeVozVariant,
        downloadState.activeNemotronChunkSize,
        downloadState.activeParakeetVariant,
        downloadState.activeCohereVariant,
        downloadState.activeParakeetV3Variant,
        downloadState.activeFluidSpeechVariant,
        downloadState.activeWhisperVariants
    ) {
        val bundle = withContext(Dispatchers.IO) {
            val loaded = ModelSettings.load(context)
            val diskStatus = DesertAntModel.entries.associateWith { model ->
                when (model) {
                    DesertAntModel.VOZ ->
                        DesertAntModelStorage.isVozVariantDownloaded(context, loaded.vozVariant)
                    DesertAntModel.NEMOTRON_3_5_INT8 ->
                        DesertAntModelStorage.isNemotronChunkDownloaded(context, loaded.nemotronChunkSize)
                    DesertAntModel.PARAKEET_ULTRA ->
                        DesertAntModelStorage.isParakeetVariantDownloaded(context, loaded.parakeetUltraVariant)
                    DesertAntModel.COHERE_TRANSCRIBE_2_NANO ->
                        DesertAntModelStorage.isCohereVariantDownloaded(context, loaded.cohereTranscribeVariant)
                    DesertAntModel.PARAKEET_V3 ->
                        DesertAntModelStorage.isParakeetV3VariantDownloaded(context, loaded.parakeetV3Variant)
                    DesertAntModel.FLUID_SPEECH_PRO ->
                        DesertAntModelStorage.isFluidSpeechProVariantDownloaded(context, loaded.fluidSpeechProVariant)
                    DesertAntModel.WHISPER_LARGE_V3_TURBO,
                    DesertAntModel.WHISPER_LARGE_V3,
                    DesertAntModel.WHISPER_MEDIUM,
                    DesertAntModel.WHISPER_SMALL -> {
                        val wf = WhisperModelFamily.fromDesertAntModel(model)!!
                        DesertAntModelStorage.isWhisperVariantDownloaded(context, wf, loaded.activeWhisperVariant(wf))
                    }
                    else ->
                        DesertAntModelStorage.isModelDownloaded(context, model)
                }
            }
            val diskBytes = DesertAntModel.entries.associateWith { model ->
                DesertAntModelStorage.modelCacheDirectoryBytes(context, model)
            }
            val vozVariants = DesertAntModelStorage.downloadedVozVariants(context)
            val vozVariantBytes = VozVariant.entries.associateWith { variant ->
                DesertAntModelStorage.vozVariantDiskBytes(context, variant)
            }
            val unusedVozVariantsForDisk = if (loaded.canDeleteModel(DesertAntModel.VOZ)) {
                emptyList()
            } else {
                VozVariant.entries.filter { v ->
                    (vozVariantBytes[v] ?: 0L) > 0L && loaded.canDeleteVozVariant(v)
                }
            }
            val keptVozVariantsForDisk = VozVariant.entries.filter { v ->
                (vozVariantBytes[v] ?: 0L) > 0L && !loaded.canDeleteVozVariant(v)
            }
            val measuredUnusedVozBytes = DesertAntModelStorage.unusedVozVariantFilesDiskBytes(
                context = context,
                unusedVariants = unusedVozVariantsForDisk,
                keptVariants = keptVozVariantsForDisk
            )
            val chunks = DesertAntModelStorage.downloadedNemotronChunks(context)
            val chunkBytes = NemotronChunkSize.entries.associateWith { chunk ->
                DesertAntModelStorage.nemotronChunkDiskBytes(context, chunk)
            }
            val sharedCoreBytes = DesertAntModelStorage.nemotronSharedCoreBytes(context)
            val parakeetVariants = DesertAntModelStorage.downloadedParakeetVariants(context)
            val parakeetVariantBytes = ParakeetUltraVariant.entries.associateWith { variant ->
                DesertAntModelStorage.parakeetVariantDiskBytes(context, variant)
            }
            val parakeetSharedBytes = DesertAntModelStorage.parakeetSharedCoreBytes(context)
            val cohereVariants = DesertAntModelStorage.downloadedCohereVariants(context)
            val cohereVariantBytes = CohereTranscribeVariant.entries.associateWith { variant ->
                DesertAntModelStorage.cohereVariantDiskBytes(context, variant)
            }
            val cohereSharedBytes = DesertAntModelStorage.cohereSharedCoreBytes(context)
            val parakeetV3Variants = DesertAntModelStorage.downloadedParakeetV3Variants(context)
            val parakeetV3VariantBytes = ParakeetV3Variant.entries.associateWith { variant ->
                DesertAntModelStorage.parakeetV3VariantDiskBytes(context, variant)
            }
            val fluidVariants = DesertAntModelStorage.downloadedFluidSpeechProVariants(context)
            val fluidVariantBytes = FluidSpeechProVariant.entries.associateWith { variant ->
                DesertAntModelStorage.fluidSpeechProVariantDiskBytes(context, variant)
            }
            val whisperVariants = WhisperModelFamily.entries.associateWith { wf ->
                DesertAntModelStorage.downloadedWhisperVariants(context, wf)
            }
            val whisperVariantBytes = buildMap {
                WhisperModelFamily.entries.forEach { wf ->
                    wf.supportedVariants().forEach { v ->
                        put(wf to v, DesertAntModelStorage.whisperVariantDiskBytes(context, wf, v))
                    }
                }
            }
            val unusedParakeetVariantsForDisk = if (loaded.canDeleteModel(DesertAntModel.PARAKEET_ULTRA)) {
                emptyList()
            } else {
                ParakeetUltraVariant.entries.filter { v ->
                    (parakeetVariantBytes[v] ?: 0L) > 0L && loaded.canDeleteParakeetVariant(v, activeParakeetAotSoc)
                }
            }
            val keptParakeetVariantsForDisk = ParakeetUltraVariant.entries.filter { v ->
                (parakeetVariantBytes[v] ?: 0L) > 0L && !loaded.canDeleteParakeetVariant(v, activeParakeetAotSoc)
            }
            val measuredUnusedParakeetBytes = DesertAntModelStorage.unusedParakeetVariantFilesDiskBytes(
                context = context,
                unusedVariants = unusedParakeetVariantsForDisk,
                keptVariants = keptParakeetVariantsForDisk,
                aotSoc = activeParakeetAotSoc
            ) + if (unusedParakeetVariantsForDisk.isNotEmpty() && keptParakeetVariantsForDisk.isEmpty()) {
                parakeetSharedBytes
            } else {
                0L
            }
            val unusedParakeetV3VariantsForDisk = if (loaded.canDeleteModel(DesertAntModel.PARAKEET_V3)) {
                emptyList()
            } else {
                ParakeetV3Variant.entries.filter { v ->
                    (parakeetV3VariantBytes[v] ?: 0L) > 0L && loaded.canDeleteParakeetV3Variant(v, activeParakeetV3AotSoc)
                }
            }
            val keptParakeetV3VariantsForDisk = ParakeetV3Variant.entries.filter { v ->
                (parakeetV3VariantBytes[v] ?: 0L) > 0L && !loaded.canDeleteParakeetV3Variant(v, activeParakeetV3AotSoc)
            }
            val measuredUnusedParakeetV3Bytes = DesertAntModelStorage.unusedParakeetV3VariantFilesDiskBytes(
                context = context,
                unusedVariants = unusedParakeetV3VariantsForDisk,
                keptVariants = keptParakeetV3VariantsForDisk,
                aotSoc = activeParakeetV3AotSoc
            )
            val anyVariantDownloaded = DesertAntModel.entries.associateWith { model ->
                when (model) {
                    DesertAntModel.VOZ -> vozVariants.isNotEmpty()
                    DesertAntModel.NEMOTRON_3_5_INT8 -> chunks.isNotEmpty()
                    DesertAntModel.PARAKEET_ULTRA -> parakeetVariants.isNotEmpty()
                    DesertAntModel.COHERE_TRANSCRIBE_2_NANO -> cohereVariants.isNotEmpty()
                    DesertAntModel.PARAKEET_V3 -> parakeetV3Variants.isNotEmpty()
                    DesertAntModel.FLUID_SPEECH_PRO -> fluidVariants.isNotEmpty()
                    DesertAntModel.WHISPER_LARGE_V3_TURBO,
                    DesertAntModel.WHISPER_LARGE_V3,
                    DesertAntModel.WHISPER_MEDIUM,
                    DesertAntModel.WHISPER_SMALL -> {
                        val wf = WhisperModelFamily.fromDesertAntModel(model)!!
                        whisperVariants[wf].orEmpty().isNotEmpty()
                    }
                    else -> diskStatus[model] == true
                }
            }
            SnapshotRefreshBundle(
                settings = loaded,
                downloaded = diskStatus,
                anyVariantDownloaded = anyVariantDownloaded,
                bytes = diskBytes,
                vozVariants = vozVariants,
                vozVariantBytes = vozVariantBytes,
                unusedVozBytes = measuredUnusedVozBytes,
                nemotronChunks = chunks,
                nemotronChunkBytes = chunkBytes,
                nemotronSharedCoreBytes = sharedCoreBytes,
                parakeetVariants = parakeetVariants,
                parakeetVariantBytes = parakeetVariantBytes,
                parakeetSharedCoreBytes = parakeetSharedBytes,
                cohereVariants = cohereVariants,
                cohereVariantBytes = cohereVariantBytes,
                cohereSharedCoreBytes = cohereSharedBytes,
                parakeetV3Variants = parakeetV3Variants,
                parakeetV3VariantBytes = parakeetV3VariantBytes,
                fluidSpeechVariants = fluidVariants,
                fluidSpeechVariantBytes = fluidVariantBytes,
                whisperVariants = whisperVariants,
                whisperVariantBytes = whisperVariantBytes,
                unusedParakeetBytes = measuredUnusedParakeetBytes,
                unusedParakeetV3Bytes = measuredUnusedParakeetV3Bytes
            )
        }
        if (bundle.settings != settings) {
            onSettingsChanged(bundle.settings)
        }
        downloadedStatusMap.clear()
        downloadedStatusMap.putAll(bundle.downloaded)
        anyVariantDownloadedMap.clear()
        anyVariantDownloadedMap.putAll(bundle.anyVariantDownloaded)
        diskBytesMap.clear()
        diskBytesMap.putAll(bundle.bytes)
        cachedVozVariants = bundle.vozVariants
        vozVariantBytesMap = bundle.vozVariantBytes
        unusedVozDiskBytes = bundle.unusedVozBytes
        cachedNemotronChunks = bundle.nemotronChunks
        nemotronChunkBytesMap = bundle.nemotronChunkBytes
        nemotronSharedCoreBytes = bundle.nemotronSharedCoreBytes
        cachedParakeetVariants = bundle.parakeetVariants
        parakeetVariantBytesMap = bundle.parakeetVariantBytes
        parakeetSharedCoreBytes = bundle.parakeetSharedCoreBytes
        cachedCohereVariants = bundle.cohereVariants
        cohereVariantBytesMap = bundle.cohereVariantBytes
        cohereSharedCoreBytes = bundle.cohereSharedCoreBytes
        cachedParakeetV3Variants = bundle.parakeetV3Variants
        parakeetV3VariantBytesMap = bundle.parakeetV3VariantBytes
        cachedFluidSpeechVariants = bundle.fluidSpeechVariants
        fluidSpeechVariantBytesMap = bundle.fluidSpeechVariantBytes
        cachedWhisperVariants = bundle.whisperVariants
        whisperVariantBytesMap = bundle.whisperVariantBytes
        unusedParakeetDiskBytes = bundle.unusedParakeetBytes
        unusedParakeetV3DiskBytes = bundle.unusedParakeetV3Bytes
        hasLoadedStorage = true
        smartPipeline.refreshStatusSnapshotAsync()
    }
    val downloadedCount = downloadedStatusMap.values.count { it }
    val summaryTotalUsedBytes = DesertAntModel.entries.sumOf { (diskBytesMap[it] ?: 0L).coerceAtLeast(0L) }
    val summaryOnDiskCount = DesertAntModel.entries.count {
        anyVariantDownloadedMap[it] == true || downloadedStatusMap[it] == true || (diskBytesMap[it] ?: 0L) > 0L
    }

    val persistAndReload: (ModelSettings) -> Unit = { updated ->
        ModelSettings.save(context, updated)
        onSettingsChanged(updated)
        smartPipeline.reloadSettingsAsync(updated)
    }

    val deleteLocalModelsSafely: (List<DesertAntModel>) -> Unit = { requestedTargets ->
        if (!isDeletingStorage && requestedTargets.isNotEmpty()) {
            scope.launch {
                isDeletingStorage = true
                storageActionFeedback = null
                try {
                    val deletedModels = mutableListOf<DesertAntModel>()
                    var freedBytes = 0L
                    var blockedByActiveDictation = false

                    requestedTargets.forEach { target ->
                        ModelDownloadManager.cancelModelDownloadAndWait(target)
                    }

                    withContext(Dispatchers.IO) {
                        requestedTargets.forEach { model ->
                            val unloaded = smartPipeline.unloadModelForDeletion(model)
                            if (!unloaded) {
                                blockedByActiveDictation = true
                            } else {
                                val bytesBefore = maxOf(
                                    DesertAntModelStorage.modelCacheDirectoryBytes(context, model),
                                    diskBytesMap[model] ?: 0L
                                )
                                if (DesertAntModelStorage.deleteModelCache(context, model, allowRequired = true)) {
                                    clearAotCachesForDesertModel(context, model)
                                    deletedModels.add(model)
                                    freedBytes += bytesBefore
                                }
                            }
                        }
                        DesertAntModelStorage.cleanupLegacyRemovedModels(context)
                    }

                    val nextEar = if (DesertAntModel.EAR in deletedModels) false else settings.earEnabled
                    val nextPunct = if (settings.selectedPunctModel.desertAntModel in deletedModels) {
                        false
                    } else {
                        settings.punctEnabled
                    }
                    val nextGemma = if (
                        settings.llmProvider == LlmProviderMode.LOCAL &&
                        settings.selectedLlmModel.desertAntModel in deletedModels
                    ) {
                        false
                    } else {
                        settings.gemmaEnabled
                    }
                    val activeEngineDeleted = settings.activeSttEngine != SttEngine.VOZ_EAR &&
                        settings.activeSttEngine.desertAntModel != null &&
                        settings.activeSttEngine.desertAntModel in deletedModels
                    val latest = ModelSettings.load(context)
                    var nextSettings = latest.copy(
                        earEnabled = if (DesertAntModel.EAR in deletedModels) false else latest.earEnabled,
                        sttApiUseLocalEar = if (DesertAntModel.EAR in deletedModels) false else latest.sttApiUseLocalEar,
                        punctEnabled = if (latest.selectedPunctModel.desertAntModel in deletedModels) false else latest.punctEnabled,
                        gemmaEnabled = if (latest.selectedLlmModel.desertAntModel in deletedModels) false else latest.gemmaEnabled
                    )
                    if (activeEngineDeleted) {
                        nextSettings = nextSettings.withSttEngine(SttEngine.VOZ_EAR)
                    }
                    if (nextSettings != latest) {
                        persistAndReload(nextSettings)
                    } else {
                        smartPipeline.refreshStatusSnapshotAsync()
                    }

                    storageRefreshTick++
                    storageActionFeedback = when {
                        deletedModels.isNotEmpty() -> {
                            val freedLabel = formatStorageBytesLabel(freedBytes)
                            if (deletedModels.size == 1) {
                                "Deleted ${deletedModels.first().shortLabel} ($freedLabel)"
                            } else {
                                "Deleted ${deletedModels.size} models ($freedLabel)"
                            }
                        }
                        blockedByActiveDictation ->
                            "Stop dictation first."
                        else ->
                            "Delete failed."
                    }
                } finally {
                    isDeletingStorage = false
                }
            }
        }
    }

    val deleteNemotronChunksSafely: (List<NemotronChunkSize>) -> Unit = { requestedChunks ->
        if (!isDeletingStorage && requestedChunks.isNotEmpty()) {
            scope.launch {
                isDeletingStorage = true
                storageActionFeedback = null
                try {
                    val targetSet = requestedChunks.toSet()
                    if (downloadState.activeModel == DesertAntModel.NEMOTRON_3_5_INT8 &&
                        (downloadState.activeNemotronChunkSize == null ||
                            downloadState.activeNemotronChunkSize in targetSet)
                    ) {
                        ModelDownloadManager.cancelModelDownloadAndWait(DesertAntModel.NEMOTRON_3_5_INT8)
                    }

                    val deletedChunks = mutableListOf<NemotronChunkSize>()
                    var freedBytes = 0L
                    var blockedByActiveDictation = false

                    withContext(Dispatchers.IO) {
                        requestedChunks.forEach { chunk ->
                            val unloaded = smartPipeline.unloadNemotronChunkForDeletion(chunk)
                            if (!unloaded) {
                                blockedByActiveDictation = true
                            } else {
                                val chunkFreed = DesertAntModelStorage.deleteNemotronChunkCache(context, chunk)
                                if (chunkFreed > 0L) {
                                    deletedChunks.add(chunk)
                                    freedBytes += chunkFreed
                                }
                            }
                        }
                    }

                    val remainingChunks = withContext(Dispatchers.IO) {
                        DesertAntModelStorage.cachedOrPartialNemotronChunks(context)
                    }
                    val latest = ModelSettings.load(context)
                    if (remainingChunks.isEmpty() && latest.nemotronLiveModeEnabled) {
                        persistAndReload(latest.copy(nemotronLiveModeEnabled = false))
                    } else {
                        smartPipeline.refreshStatusSnapshotAsync()
                    }

                    storageRefreshTick++
                    storageActionFeedback = when {
                        deletedChunks.isNotEmpty() -> {
                            val freedLabel = formatStorageBytesLabel(freedBytes)
                            if (deletedChunks.size == 1) {
                                "Deleted ${deletedChunks.first().shortLabel} ($freedLabel)"
                            } else {
                                "Deleted ${deletedChunks.size} windows ($freedLabel)"
                            }
                        }
                        blockedByActiveDictation ->
                            "Stop dictation first."
                        else ->
                            "Delete failed."
                    }
                } finally {
                    isDeletingStorage = false
                }
            }
        }
    }

    val deleteParakeetVariantsSafely: (List<ParakeetUltraVariant>) -> Unit = { requestedVariants ->
        if (!isDeletingStorage && requestedVariants.isNotEmpty()) {
            scope.launch {
                isDeletingStorage = true
                storageActionFeedback = null
                try {
                    val targetSet = requestedVariants.toSet()
                    if (downloadState.activeModel == DesertAntModel.PARAKEET_ULTRA &&
                        (downloadState.activeParakeetVariant == null ||
                            downloadState.activeParakeetVariant in targetSet)
                    ) {
                        ModelDownloadManager.cancelModelDownloadAndWait(DesertAntModel.PARAKEET_ULTRA)
                    }

                    val deletedVariants = mutableListOf<ParakeetUltraVariant>()
                    var freedBytes = 0L
                    var blockedByActiveDictation = false

                    withContext(Dispatchers.IO) {
                        requestedVariants.forEach { variant ->
                            val unloaded = smartPipeline.unloadParakeetVariantForDeletion(variant)
                            if (!unloaded) {
                                blockedByActiveDictation = true
                            } else {
                                val variantFreed = DesertAntModelStorage.deleteParakeetVariantCache(context, variant)
                                if (variantFreed > 0L) {
                                    OnDeviceAotCompiler.clearCompiledCache(context, "stt_parakeet_ultra_${variant.id}")
                                    deletedVariants.add(variant)
                                    freedBytes += variantFreed
                                }
                            }
                        }
                    }

                    val remainingVariants = withContext(Dispatchers.IO) {
                        DesertAntModelStorage.cachedOrPartialParakeetVariants(context)
                    }
                    val latest = ModelSettings.load(context)
                    if (remainingVariants.isEmpty() && latest.parakeetUltraModeEnabled) {
                        persistAndReload(latest.copy(parakeetUltraModeEnabled = false))
                    } else {
                        smartPipeline.refreshStatusSnapshotAsync()
                    }

                    storageRefreshTick++
                    storageActionFeedback = when {
                        deletedVariants.isNotEmpty() -> {
                            val freedLabel = formatStorageBytesLabel(freedBytes)
                            if (deletedVariants.size == 1) {
                                "Deleted ${deletedVariants.first().shortLabel} ($freedLabel)"
                            } else {
                                "Deleted ${deletedVariants.size} variants ($freedLabel)"
                            }
                        }
                        blockedByActiveDictation ->
                            "Stop dictation first."
                        else ->
                            "Delete failed."
                    }
                } finally {
                    isDeletingStorage = false
                }
            }
        }
    }

    val deleteCohereVariantsSafely: (List<CohereTranscribeVariant>) -> Unit = { requestedVariants ->
        if (!isDeletingStorage && requestedVariants.isNotEmpty()) {
            scope.launch {
                isDeletingStorage = true
                storageActionFeedback = null
                try {
                    val targetSet = requestedVariants.toSet()
                    if (downloadState.activeModel == DesertAntModel.COHERE_TRANSCRIBE_2_NANO &&
                        (downloadState.activeCohereVariant == null ||
                            downloadState.activeCohereVariant in targetSet)
                    ) {
                        ModelDownloadManager.cancelModelDownloadAndWait(DesertAntModel.COHERE_TRANSCRIBE_2_NANO)
                    }

                    val deletedVariants = mutableListOf<CohereTranscribeVariant>()
                    var freedBytes = 0L
                    var blockedByActiveDictation = false

                    withContext(Dispatchers.IO) {
                        requestedVariants.forEach { variant ->
                            val unloaded = smartPipeline.unloadCohereVariantForDeletion(variant)
                            if (!unloaded) {
                                blockedByActiveDictation = true
                            } else {
                                val variantFreed = DesertAntModelStorage.deleteCohereVariantCache(context, variant)
                                if (variantFreed > 0L) {
                                    OnDeviceAotCompiler.clearCompiledCache(context, "stt_cohere_${variant.id}")
                                    deletedVariants.add(variant)
                                    freedBytes += variantFreed
                                }
                            }
                        }
                    }

                    val remainingVariants = withContext(Dispatchers.IO) {
                        DesertAntModelStorage.cachedOrPartialCohereVariants(context)
                    }
                    val latest = ModelSettings.load(context)
                    if (remainingVariants.isEmpty() && latest.cohereTranscribeModeEnabled) {
                        persistAndReload(latest.copy(cohereTranscribeModeEnabled = false))
                    } else {
                        smartPipeline.refreshStatusSnapshotAsync()
                    }

                    storageRefreshTick++
                    storageActionFeedback = when {
                        deletedVariants.isNotEmpty() -> {
                            val freedLabel = formatStorageBytesLabel(freedBytes)
                            if (deletedVariants.size == 1) {
                                "Deleted ${deletedVariants.first().shortLabel} ($freedLabel)"
                            } else {
                                "Deleted ${deletedVariants.size} variants ($freedLabel)"
                            }
                        }
                        blockedByActiveDictation ->
                            "Stop dictation first."
                        else ->
                            "Delete failed."
                    }
                } finally {
                    isDeletingStorage = false
                }
            }
        }
    }

    val deleteParakeetV3VariantsSafely: (List<ParakeetV3Variant>) -> Unit = { requestedVariants ->
        if (!isDeletingStorage && requestedVariants.isNotEmpty()) {
            scope.launch {
                isDeletingStorage = true
                storageActionFeedback = null
                try {
                    val deleted = mutableListOf<ParakeetV3Variant>()
                    var freedBytes = 0L
                    var blocked = false
                    requestedVariants.forEach { variant ->
                        if (downloadState.activeModel == DesertAntModel.PARAKEET_V3 &&
                            (downloadState.activeParakeetV3Variant == null || downloadState.activeParakeetV3Variant == variant)
                        ) {
                            ModelDownloadManager.cancelModelDownloadAndWait(DesertAntModel.PARAKEET_V3)
                        }
                    }
                    withContext(Dispatchers.IO) {
                        requestedVariants.forEach { variant ->
                            if (!smartPipeline.unloadParakeetV3VariantForDeletion(variant)) {
                                blocked = true
                            } else {
                                val f = DesertAntModelStorage.deleteParakeetV3VariantCache(context, variant)
                                if (f > 0L) {
                                    OnDeviceAotCompiler.clearCompiledCache(context, "stt_parakeet_v3_${variant.id}")
                                    deleted.add(variant)
                                    freedBytes += f
                                }
                            }
                        }
                    }
                    val remaining = withContext(Dispatchers.IO) {
                        DesertAntModelStorage.cachedOrPartialParakeetV3Variants(context)
                    }
                    val latest = ModelSettings.load(context)
                    if (remaining.isEmpty() && latest.activeSttEngine == SttEngine.PARAKEET_V3) {
                        persistAndReload(latest.withSttEngine(SttEngine.VOZ_EAR))
                    } else {
                        smartPipeline.refreshStatusSnapshotAsync()
                    }
                    storageRefreshTick++
                    storageActionFeedback = when {
                        deleted.isNotEmpty() -> "Deleted ${deleted.size} variant(s) (${formatStorageBytesLabel(freedBytes)})"
                        blocked -> "Stop dictation first."
                        else -> "Delete failed."
                    }
                } finally {
                    isDeletingStorage = false
                }
            }
        }
    }

    val deleteFluidSpeechVariantsSafely: (List<FluidSpeechProVariant>) -> Unit = { requestedVariants ->
        if (!isDeletingStorage && requestedVariants.isNotEmpty()) {
            scope.launch {
                isDeletingStorage = true
                storageActionFeedback = null
                try {
                    val deleted = mutableListOf<FluidSpeechProVariant>()
                    var freedBytes = 0L
                    var blocked = false
                    requestedVariants.forEach { variant ->
                        if (downloadState.activeModel == DesertAntModel.FLUID_SPEECH_PRO &&
                            (downloadState.activeFluidSpeechVariant == null || downloadState.activeFluidSpeechVariant == variant)
                        ) {
                            ModelDownloadManager.cancelModelDownloadAndWait(DesertAntModel.FLUID_SPEECH_PRO)
                        }
                    }
                    withContext(Dispatchers.IO) {
                        requestedVariants.forEach { variant ->
                            if (!smartPipeline.unloadFluidSpeechVariantForDeletion(variant)) {
                                blocked = true
                            } else {
                                val f = DesertAntModelStorage.deleteFluidSpeechProVariantCache(context, variant)
                                if (f > 0L) {
                                    OnDeviceAotCompiler.clearCachesForModelPrefix(context, "stt_fluid_speech_pro_${variant.id}_")
                                    deleted.add(variant)
                                    freedBytes += f
                                }
                            }
                        }
                    }
                    val remaining = withContext(Dispatchers.IO) {
                        DesertAntModelStorage.cachedOrPartialFluidSpeechProVariants(context)
                    }
                    val latest = ModelSettings.load(context)
                    if (remaining.isEmpty() && latest.activeSttEngine == SttEngine.FLUID_SPEECH_PRO) {
                        persistAndReload(latest.withSttEngine(SttEngine.VOZ_EAR))
                    } else {
                        smartPipeline.refreshStatusSnapshotAsync()
                    }
                    storageRefreshTick++
                    storageActionFeedback = when {
                        deleted.isNotEmpty() -> "Deleted ${deleted.size} variant(s) (${formatStorageBytesLabel(freedBytes)})"
                        blocked -> "Stop dictation first."
                        else -> "Delete failed."
                    }
                } finally {
                    isDeletingStorage = false
                }
            }
        }
    }

    val deleteWhisperVariantsSafely: (WhisperModelFamily, List<WhisperVariant>) -> Unit = { wf, requestedVariants ->
        if (!isDeletingStorage && requestedVariants.isNotEmpty()) {
            scope.launch {
                isDeletingStorage = true
                storageActionFeedback = null
                try {
                    val deleted = mutableListOf<WhisperVariant>()
                    var freedBytes = 0L
                    var blocked = false
                    requestedVariants.forEach { variant ->
                        val activeForWf = downloadState.activeWhisperVariants[wf]
                        if (downloadState.activeModel == wf.desertAntModel &&
                            (activeForWf == null || activeForWf == variant)
                        ) {
                            ModelDownloadManager.cancelModelDownloadAndWait(wf.desertAntModel)
                        }
                    }
                    withContext(Dispatchers.IO) {
                        requestedVariants.forEach { variant ->
                            if (!smartPipeline.unloadWhisperVariantForDeletion(wf, variant)) {
                                blocked = true
                            } else {
                                val f = DesertAntModelStorage.deleteWhisperVariantCache(context, wf, variant)
                                if (f > 0L) {
                                    OnDeviceAotCompiler.clearCompiledCache(context, "stt_${wf.id}_${variant.id}")
                                    deleted.add(variant)
                                    freedBytes += f
                                }
                            }
                        }
                    }
                    val remaining = withContext(Dispatchers.IO) {
                        DesertAntModelStorage.cachedOrPartialWhisperVariants(context, wf)
                    }
                    val latest = ModelSettings.load(context)
                    if (remaining.isEmpty() && latest.activeSttEngine.whisperFamily == wf) {
                        persistAndReload(latest.withSttEngine(SttEngine.VOZ_EAR))
                    } else {
                        smartPipeline.refreshStatusSnapshotAsync()
                    }
                    storageRefreshTick++
                    storageActionFeedback = when {
                        deleted.isNotEmpty() -> "Deleted ${deleted.size} variant(s) (${formatStorageBytesLabel(freedBytes)})"
                        blocked -> "Stop dictation first."
                        else -> "Delete failed."
                    }
                } finally {
                    isDeletingStorage = false
                }
            }
        }
    }

    val deleteVozVariantsSafely: (List<VozVariant>) -> Unit = { requestedVariants ->
        if (!isDeletingStorage && requestedVariants.isNotEmpty()) {
            scope.launch {
                isDeletingStorage = true
                storageActionFeedback = null
                try {
                    val targetSet = requestedVariants.toSet()
                    if (downloadState.activeModel == DesertAntModel.VOZ &&
                        (downloadState.activeVozVariant == null || downloadState.activeVozVariant in targetSet)
                    ) {
                        ModelDownloadManager.cancelModelDownloadAndWait(DesertAntModel.VOZ)
                    }
                    val deletedVariants = mutableListOf<VozVariant>()
                    var freedBytes = 0L
                    var blockedByActiveDictation = false
                    withContext(Dispatchers.IO) {
                        requestedVariants.forEach { variant ->
                            if (!smartPipeline.unloadVozVariantForDeletion(variant)) {
                                blockedByActiveDictation = true
                            } else {
                                val variantFreed = DesertAntModelStorage.deleteVozVariantCache(context, variant)
                                if (variantFreed > 0L) {
                                    if (variant == VozVariant.LITERT_FP16) {
                                        OnDeviceAotCompiler.clearCompiledCache(context, "stt_voz_litert_fp16")
                                    }
                                    freedBytes += variantFreed
                                    deletedVariants.add(variant)
                                }
                            }
                        }
                    }
                    smartPipeline.refreshStatusSnapshotAsync()
                    storageRefreshTick++
                    storageActionFeedback = when {
                        deletedVariants.isNotEmpty() -> {
                            val freedLabel = formatStorageBytesLabel(freedBytes)
                            if (deletedVariants.size == 1) {
                                "Deleted Voz ${deletedVariants.first().shortLabel} ($freedLabel)"
                            } else {
                                "Deleted ${deletedVariants.size} Voz variants ($freedLabel)"
                            }
                        }
                        blockedByActiveDictation -> "Stop dictation first."
                        else -> "Delete failed."
                    }
                } finally {
                    isDeletingStorage = false
                }
            }
        }
    }

    val freeAllUnusedStorageSafely: (
        List<DesertAntModel>,
        List<VozVariant>,
        List<NemotronChunkSize>,
        List<ParakeetUltraVariant>,
        List<CohereTranscribeVariant>,
        List<ParakeetV3Variant>,
        List<FluidSpeechProVariant>,
        List<Pair<WhisperModelFamily, WhisperVariant>>
    ) -> Unit = { targetModels, targetVozVariants, targetChunks, targetParakeetVariants, targetCohereVariants, targetParakeetV3Variants, targetFluidVariants, targetWhisperVariants ->
        if (!isDeletingStorage &&
            (targetModels.isNotEmpty() ||
                targetVozVariants.isNotEmpty() ||
                targetChunks.isNotEmpty() ||
                targetParakeetVariants.isNotEmpty() ||
                targetCohereVariants.isNotEmpty() ||
                targetParakeetV3Variants.isNotEmpty() ||
                targetFluidVariants.isNotEmpty() ||
                targetWhisperVariants.isNotEmpty())
        ) {
            scope.launch {
                isDeletingStorage = true
                storageActionFeedback = null
                try {
                    targetModels.forEach { ModelDownloadManager.cancelModelDownloadAndWait(it) }
                    val vozSet = targetVozVariants.toSet()
                    if (targetVozVariants.isNotEmpty() &&
                        DesertAntModel.VOZ !in targetModels &&
                        downloadState.activeModel == DesertAntModel.VOZ &&
                        (downloadState.activeVozVariant == null || downloadState.activeVozVariant in vozSet)
                    ) {
                        ModelDownloadManager.cancelModelDownloadAndWait(DesertAntModel.VOZ)
                    }
                    val chunkSet = targetChunks.toSet()
                    if (targetChunks.isNotEmpty() &&
                        DesertAntModel.NEMOTRON_3_5_INT8 !in targetModels &&
                        downloadState.activeModel == DesertAntModel.NEMOTRON_3_5_INT8 &&
                        (downloadState.activeNemotronChunkSize == null ||
                            downloadState.activeNemotronChunkSize in chunkSet)
                    ) {
                        ModelDownloadManager.cancelModelDownloadAndWait(DesertAntModel.NEMOTRON_3_5_INT8)
                    }
                    val parakeetSet = targetParakeetVariants.toSet()
                    if (targetParakeetVariants.isNotEmpty() &&
                        DesertAntModel.PARAKEET_ULTRA !in targetModels &&
                        downloadState.activeModel == DesertAntModel.PARAKEET_ULTRA &&
                        (downloadState.activeParakeetVariant == null ||
                            downloadState.activeParakeetVariant in parakeetSet)
                    ) {
                        ModelDownloadManager.cancelModelDownloadAndWait(DesertAntModel.PARAKEET_ULTRA)
                    }
                    val cohereSet = targetCohereVariants.toSet()
                    if (targetCohereVariants.isNotEmpty() &&
                        DesertAntModel.COHERE_TRANSCRIBE_2_NANO !in targetModels &&
                        downloadState.activeModel == DesertAntModel.COHERE_TRANSCRIBE_2_NANO &&
                        (downloadState.activeCohereVariant == null ||
                            downloadState.activeCohereVariant in cohereSet)
                    ) {
                        ModelDownloadManager.cancelModelDownloadAndWait(DesertAntModel.COHERE_TRANSCRIBE_2_NANO)
                    }
                    if (targetParakeetV3Variants.isNotEmpty() &&
                        DesertAntModel.PARAKEET_V3 !in targetModels &&
                        downloadState.activeModel == DesertAntModel.PARAKEET_V3
                    ) {
                        ModelDownloadManager.cancelModelDownloadAndWait(DesertAntModel.PARAKEET_V3)
                    }
                    if (targetFluidVariants.isNotEmpty() &&
                        DesertAntModel.FLUID_SPEECH_PRO !in targetModels &&
                        downloadState.activeModel == DesertAntModel.FLUID_SPEECH_PRO
                    ) {
                        ModelDownloadManager.cancelModelDownloadAndWait(DesertAntModel.FLUID_SPEECH_PRO)
                    }
                    targetWhisperVariants.map { it.first.desertAntModel }.distinct().forEach { wm ->
                        if (wm !in targetModels && downloadState.activeModel == wm) {
                            ModelDownloadManager.cancelModelDownloadAndWait(wm)
                        }
                    }

                    var freedBytes = 0L
                    var removedCount = 0
                    var blockedByActiveDictation = false

                    withContext(Dispatchers.IO) {
                        targetModels.forEach { model ->
                            val unloaded = smartPipeline.unloadModelForDeletion(model)
                            if (!unloaded) {
                                blockedByActiveDictation = true
                            } else {
                                val bytesBefore = maxOf(
                                    DesertAntModelStorage.modelCacheDirectoryBytes(context, model),
                                    diskBytesMap[model] ?: 0L
                                )
                                if (DesertAntModelStorage.deleteModelCache(context, model, allowRequired = true)) {
                                    clearAotCachesForDesertModel(context, model)
                                    freedBytes += bytesBefore
                                    removedCount++
                                }
                            }
                        }
                        targetVozVariants.forEach { variant ->
                            if (!smartPipeline.unloadVozVariantForDeletion(variant)) {
                                blockedByActiveDictation = true
                            } else {
                                val freed = DesertAntModelStorage.deleteVozVariantCache(context, variant)
                                if (freed > 0L) {
                                    if (variant == VozVariant.LITERT_FP16) {
                                        OnDeviceAotCompiler.clearCompiledCache(context, "stt_voz_litert_fp16")
                                    }
                                    freedBytes += freed
                                    removedCount++
                                }
                            }
                        }
                        targetChunks.forEach { chunk ->
                            val unloaded = smartPipeline.unloadNemotronChunkForDeletion(chunk)
                            if (!unloaded) {
                                blockedByActiveDictation = true
                            } else {
                                val chunkFreed = DesertAntModelStorage.deleteNemotronChunkCache(context, chunk)
                                if (chunkFreed > 0L) {
                                    OnDeviceAotCompiler.clearCompiledCache(context, "stt_nemotron_${chunk.id}")
                                    freedBytes += chunkFreed
                                    removedCount++
                                }
                            }
                        }
                        targetParakeetVariants.forEach { variant ->
                            val unloaded = smartPipeline.unloadParakeetVariantForDeletion(variant)
                            if (!unloaded) {
                                blockedByActiveDictation = true
                            } else {
                                val variantFreed = DesertAntModelStorage.deleteParakeetVariantCache(context, variant)
                                if (variantFreed > 0L) {
                                    OnDeviceAotCompiler.clearCompiledCache(context, "stt_parakeet_ultra_${variant.id}")
                                    freedBytes += variantFreed
                                    removedCount++
                                }
                            }
                        }
                        targetCohereVariants.forEach { variant ->
                            val unloaded = smartPipeline.unloadCohereVariantForDeletion(variant)
                            if (!unloaded) {
                                blockedByActiveDictation = true
                            } else {
                                val variantFreed = DesertAntModelStorage.deleteCohereVariantCache(context, variant)
                                if (variantFreed > 0L) {
                                    OnDeviceAotCompiler.clearCompiledCache(context, "stt_cohere_${variant.id}")
                                    freedBytes += variantFreed
                                    removedCount++
                                }
                            }
                        }
                        targetParakeetV3Variants.forEach { variant ->
                            if (!smartPipeline.unloadParakeetV3VariantForDeletion(variant)) {
                                blockedByActiveDictation = true
                            } else {
                                val freed = DesertAntModelStorage.deleteParakeetV3VariantCache(context, variant)
                                if (freed > 0L) {
                                    OnDeviceAotCompiler.clearCompiledCache(context, "stt_parakeet_v3_${variant.id}")
                                    freedBytes += freed
                                    removedCount++
                                }
                            }
                        }
                        targetFluidVariants.forEach { variant ->
                            if (!smartPipeline.unloadFluidSpeechVariantForDeletion(variant)) {
                                blockedByActiveDictation = true
                            } else {
                                val freed = DesertAntModelStorage.deleteFluidSpeechProVariantCache(context, variant)
                                if (freed > 0L) {
                                    OnDeviceAotCompiler.clearCachesForModelPrefix(context, "stt_fluid_speech_pro_${variant.id}_")
                                    freedBytes += freed
                                    removedCount++
                                }
                            }
                        }
                        targetWhisperVariants.forEach { (wf, variant) ->
                            if (!smartPipeline.unloadWhisperVariantForDeletion(wf, variant)) {
                                blockedByActiveDictation = true
                            } else {
                                val freed = DesertAntModelStorage.deleteWhisperVariantCache(context, wf, variant)
                                if (freed > 0L) {
                                    OnDeviceAotCompiler.clearCompiledCache(context, "stt_${wf.id}_${variant.id}")
                                    freedBytes += freed
                                    removedCount++
                                }
                            }
                        }
                        DesertAntModelStorage.cleanupLegacyRemovedModels(context)
                    }

                    smartPipeline.refreshStatusSnapshotAsync()
                    storageRefreshTick++
                    storageActionFeedback = when {
                        removedCount > 0 ->
                            "Freed ${formatStorageBytesLabel(freedBytes)}"
                        blockedByActiveDictation ->
                            "Stop dictation first."
                        else ->
                            "Nothing removed."
                    }
                } finally {
                    isDeletingStorage = false
                }
            }
        }
    }

    val handleOptionalToggle: (DesertAntModel, Boolean) -> Unit = { model, targetEnabled ->
        if (!targetEnabled) {
            if (model.isLlmModel) {
                ModelDownloadManager.cancelAllLlmAutoEnables()
                persistAndReload(settings.copy(gemmaEnabled = false))
            } else if (model.isPunctuationModel) {
                ModelDownloadManager.cancelAllPunctAutoEnables()
                if (settings.selectedPunctModel.desertAntModel == model) {
                    persistAndReload(settings.copy(punctEnabled = false))
                }
            } else {
                ModelDownloadManager.cancelAutoEnable(model)
                val updated = when (model) {
                    DesertAntModel.EAR -> when (settings.activeSttEngine) {
                        SttEngine.STT_API -> settings.copy(sttApiUseLocalEar = false)
                        else -> settings.copy(earEnabled = false)
                    }
                    DesertAntModel.NEMOTRON_3_5_INT8 -> settings.copy(nemotronLiveModeEnabled = false)
                    DesertAntModel.PARAKEET_ULTRA -> settings.copy(parakeetUltraModeEnabled = false)
                    DesertAntModel.COHERE_TRANSCRIBE_2_NANO -> settings.copy(cohereTranscribeModeEnabled = false)
                    DesertAntModel.PARAKEET_REDUX -> settings.copy(parakeetReduxModeEnabled = false)
                    DesertAntModel.CANARY_1B_V2 -> settings.withSttEngine(SttEngine.VOZ_EAR)
                    else -> settings
                }
                persistAndReload(updated)
            }
        } else if (model == DesertAntModel.NEMOTRON_3_5_INT8) {
            ModelDownloadManager.cancelAutoEnable(DesertAntModel.PARAKEET_ULTRA)
            ModelDownloadManager.cancelAutoEnable(DesertAntModel.COHERE_TRANSCRIBE_2_NANO)
            ModelDownloadManager.cancelAutoEnable(DesertAntModel.PARAKEET_REDUX)
            ModelDownloadManager.cancelAutoEnable(DesertAntModel.CANARY_1B_V2)
            triggerNemotronChunkSelection(
                context = context,
                scope = scope,
                settings = settings,
                targetChunk = settings.nemotronChunkSize,
                persistAndReload = persistAndReload,
                onDownloadCompleted = {
                    storageRefreshTick++
                    val latest = ModelSettings.load(context)
                    onSettingsChanged(latest)
                    smartPipeline.reloadSettingsAsync(latest)
                }
            )
        } else if (model == DesertAntModel.PARAKEET_ULTRA) {
            ModelDownloadManager.cancelAutoEnable(DesertAntModel.NEMOTRON_3_5_INT8)
            ModelDownloadManager.cancelAutoEnable(DesertAntModel.COHERE_TRANSCRIBE_2_NANO)
            ModelDownloadManager.cancelAutoEnable(DesertAntModel.PARAKEET_REDUX)
            ModelDownloadManager.cancelAutoEnable(DesertAntModel.CANARY_1B_V2)
            startParakeetVariantDownload(
                context = context,
                scope = scope,
                settings = settings,
                targetVariant = settings.parakeetUltraVariant,
                persistAndReload = persistAndReload,
                onDownloadCompleted = {
                    storageRefreshTick++
                    val latest = ModelSettings.load(context)
                    onSettingsChanged(latest)
                    smartPipeline.reloadSettingsAsync(latest)
                }
            )
        } else if (model == DesertAntModel.COHERE_TRANSCRIBE_2_NANO) {
            ModelDownloadManager.cancelAutoEnable(DesertAntModel.NEMOTRON_3_5_INT8)
            ModelDownloadManager.cancelAutoEnable(DesertAntModel.PARAKEET_ULTRA)
            ModelDownloadManager.cancelAutoEnable(DesertAntModel.PARAKEET_REDUX)
            ModelDownloadManager.cancelAutoEnable(DesertAntModel.CANARY_1B_V2)
            startCohereVariantDownload(
                context = context,
                scope = scope,
                settings = settings,
                targetVariant = settings.cohereTranscribeVariant,
                persistAndReload = persistAndReload,
                onDownloadCompleted = {
                    storageRefreshTick++
                    val latest = ModelSettings.load(context)
                    onSettingsChanged(latest)
                    smartPipeline.reloadSettingsAsync(latest)
                }
            )
        } else if (model == DesertAntModel.PARAKEET_V3) {
            ModelDownloadManager.cancelAllSttAutoEnables(keepModel = DesertAntModel.PARAKEET_V3)
            if (settings.activeSttEngine != SttEngine.PARAKEET_V3) {
                persistAndReload(settings.withSttEngine(SttEngine.PARAKEET_V3))
            }
            ModelDownloadManager.startParakeetV3VariantQueue(
                context = context,
                variant = settings.parakeetV3Variant,
                autoEnableOnComplete = true,
                onAllCompleted = {
                    storageRefreshTick++
                    val latest = ModelSettings.load(context)
                    onSettingsChanged(latest)
                    smartPipeline.reloadSettingsAsync(latest)
                }
            )
        } else if (model == DesertAntModel.FLUID_SPEECH_PRO) {
            ModelDownloadManager.cancelAllSttAutoEnables(keepModel = DesertAntModel.FLUID_SPEECH_PRO)
            if (settings.activeSttEngine != SttEngine.FLUID_SPEECH_PRO) {
                persistAndReload(settings.withSttEngine(SttEngine.FLUID_SPEECH_PRO))
            }
            ModelDownloadManager.startFluidSpeechProVariantQueue(
                context = context,
                variant = settings.fluidSpeechProVariant,
                autoEnableOnComplete = true,
                onAllCompleted = {
                    storageRefreshTick++
                    val latest = ModelSettings.load(context)
                    onSettingsChanged(latest)
                    smartPipeline.reloadSettingsAsync(latest)
                }
            )
        } else if (WhisperModelFamily.fromDesertAntModel(model) != null) {
            val wf = WhisperModelFamily.fromDesertAntModel(model)!!
            val engine = SttEngine.entries.first { it.whisperFamily == wf }
            ModelDownloadManager.cancelAllSttAutoEnables(keepModel = model)
            if (settings.activeSttEngine != engine) {
                persistAndReload(settings.withSttEngine(engine))
            }
            ModelDownloadManager.startWhisperVariantQueue(
                context = context,
                family = wf,
                variant = settings.activeWhisperVariant(wf),
                autoEnableOnComplete = true,
                onAllCompleted = {
                    storageRefreshTick++
                    val latest = ModelSettings.load(context)
                    onSettingsChanged(latest)
                    smartPipeline.reloadSettingsAsync(latest)
                }
            )
        } else {
            scope.launch {
                val alreadyDownloaded = withContext(Dispatchers.IO) {
                    DesertAntModelStorage.isModelDownloaded(context, model)
                }
                val latest = ModelSettings.load(context)
                if (alreadyDownloaded) {
                    if (model.isLlmModel) {
                        ModelDownloadManager.cancelAllLlmAutoEnables()
                        val llmChoice = LlmModelChoice.fromDesertAntModel(model) ?: latest.selectedLlmModel
                        val nextDisableThinking = if (llmChoice != latest.selectedLlmModel) {
                            llmChoice.defaultDisableThinking
                        } else {
                            latest.gemmaDisableThinking
                        }
                        persistAndReload(
                            latest.copy(
                                gemmaEnabled = true,
                                llmProvider = LlmProviderMode.LOCAL,
                                selectedLlmModel = llmChoice,
                                gemmaDisableThinking = nextDisableThinking
                            )
                        )
                    } else if (model.isPunctuationModel) {
                        ModelDownloadManager.cancelAllPunctAutoEnables()
                        val punctChoice = PunctuationModelChoice.fromDesertAntModel(model) ?: latest.selectedPunctModel
                        persistAndReload(
                            latest.copy(
                                punctEnabled = true,
                                selectedPunctModel = punctChoice
                            )
                        )
                    } else {
                        val updated = when (model) {
                            DesertAntModel.EAR ->
                                when (latest.activeSttEngine) {
                                    SttEngine.CANARY_1B_V2 -> latest.copy(canaryAutoLanguage = true)
                                    SttEngine.STT_API -> latest.copy(sttApiUseLocalEar = true)
                                    else -> latest.copy(earEnabled = true)
                                }
                            DesertAntModel.NEMOTRON_3_5_INT8 -> latest.withSttEngine(SttEngine.NEMOTRON_3_5_LIVE)
                            DesertAntModel.PARAKEET_ULTRA -> latest.withSttEngine(SttEngine.PARAKEET_ULTRA)
                            DesertAntModel.COHERE_TRANSCRIBE_2_NANO -> latest.withSttEngine(SttEngine.COHERE_TRANSCRIBE_2_NANO)
                            DesertAntModel.PARAKEET_REDUX -> latest.withSttEngine(SttEngine.PARAKEET_REDUX)
                            DesertAntModel.CANARY_1B_V2 -> latest.withSttEngine(SttEngine.CANARY_1B_V2)
                            else -> latest
                        }
                        if (updated.activeSttEngine != latest.activeSttEngine) {
                            ModelDownloadManager.cancelAllSttAutoEnables(keepModel = model)
                        }
                        persistAndReload(updated)
                    }
                } else {
                    if (model == DesertAntModel.PARAKEET_REDUX) {
                        ModelDownloadManager.cancelAllSttAutoEnables(keepModel = DesertAntModel.PARAKEET_REDUX)
                        if (latest.activeSttEngine != SttEngine.PARAKEET_REDUX) {
                            persistAndReload(latest.withSttEngine(SttEngine.PARAKEET_REDUX))
                        }
                    } else if (model == DesertAntModel.CANARY_1B_V2) {
                        ModelDownloadManager.cancelAllSttAutoEnables(keepModel = DesertAntModel.CANARY_1B_V2)
                        if (latest.activeSttEngine != SttEngine.CANARY_1B_V2) {
                            persistAndReload(latest.withSttEngine(SttEngine.CANARY_1B_V2))
                        }
                    } else if (model.isLlmModel) {
                        val llmChoice = LlmModelChoice.fromDesertAntModel(model) ?: latest.selectedLlmModel
                        val nextDisableThinking = if (llmChoice != latest.selectedLlmModel) {
                            llmChoice.defaultDisableThinking
                        } else {
                            latest.gemmaDisableThinking
                        }
                        ModelDownloadManager.cancelAllLlmAutoEnables(keepModel = model)
                        // Immediately unload any previously active LLM while downloading the newly chosen model
                        persistAndReload(
                            latest.copy(
                                gemmaEnabled = false,
                                llmProvider = LlmProviderMode.LOCAL,
                                selectedLlmModel = llmChoice,
                                gemmaDisableThinking = nextDisableThinking
                            )
                        )
                    } else if (model.isPunctuationModel) {
                        ModelDownloadManager.cancelAllPunctAutoEnables(keepModel = model)
                    }
                    // Settings Toggle-On Background Resumable Download Flow (supports queuing multiple models)
                    val modelsToQueue = if (model == DesertAntModel.CANARY_1B_V2 &&
                        latest.canaryAutoLanguage &&
                        !withContext(Dispatchers.IO) { DesertAntModelStorage.isModelDownloaded(context, DesertAntModel.EAR) }
                    ) {
                        listOf(DesertAntModel.EAR, DesertAntModel.CANARY_1B_V2)
                    } else {
                        listOf(model)
                    }
                    ModelDownloadManager.startQueue(
                        context = context,
                        models = modelsToQueue,
                        autoEnableOnComplete = true,
                        onAllCompleted = {
                            storageRefreshTick++
                            val latest = ModelSettings.load(context)
                            onSettingsChanged(latest)
                            smartPipeline.reloadSettingsAsync(latest)
                        }
                    )
                }
            }
        }
    }

    val activeEngine = settings.activeSttEngine
    val activeWhisperFamily = activeEngine.whisperFamily
    val isNemotronSelected = activeEngine == SttEngine.NEMOTRON_3_5_LIVE
    val activeNemotronChunkDisplay = if (downloadState.activeModel == DesertAntModel.NEMOTRON_3_5_INT8 &&
        (downloadState.isRunning || downloadState.isPaused)
    ) {
        downloadState.activeNemotronChunkSize ?: settings.nemotronChunkSize
    } else {
        settings.nemotronChunkSize
    }
    val isParakeetSelected = activeEngine == SttEngine.PARAKEET_ULTRA
    val activeParakeetVariantDisplay = settings.parakeetUltraVariant
    val isCohereSelected = activeEngine == SttEngine.COHERE_TRANSCRIBE_2_NANO
    val isParakeetReduxSelected = activeEngine == SttEngine.PARAKEET_REDUX
    val isParakeetV3Selected = activeEngine == SttEngine.PARAKEET_V3
    val isFluidSpeechSelected = activeEngine == SttEngine.FLUID_SPEECH_PRO
    val isCanarySelected = activeEngine == SttEngine.CANARY_1B_V2
    val isSttApiSelected = activeEngine == SttEngine.STT_API
    val isWhisperSelected = activeWhisperFamily != null

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Speech & AI",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground
        )

        // 1. Top Speech Recognition Engine Sheet Picker + Active Engine Controls
        var engineSheetExpanded by remember { mutableStateOf(false) }
        val isActiveEngineDownloaded = when (activeEngine) {
            SttEngine.STT_API ->
                settings.isSttApiConfigured &&
                    (!settings.sttApiUseLocalEar || downloadedStatusMap[DesertAntModel.EAR] == true)
            SttEngine.VOZ_EAR ->
                downloadedStatusMap[DesertAntModel.VOZ] == true &&
                    (!settings.earEnabled || downloadedStatusMap[DesertAntModel.EAR] == true)
            SttEngine.CANARY_1B_V2 ->
                downloadedStatusMap[DesertAntModel.CANARY_1B_V2] == true &&
                    (!settings.canaryAutoLanguage || downloadedStatusMap[DesertAntModel.EAR] == true)
            else -> activeEngine.desertAntModel?.let { downloadedStatusMap[it] == true } == true
        }
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant
            )
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Recognition Engine",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { engineSheetExpanded = true },
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = activeEngine.title,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                CapabilityBadge(
                                    text = activeEngine.badgeText,
                                    emphasized = activeEngine != SttEngine.VOZ_EAR
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                if (isActiveEngineDownloaded) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = "Downloaded",
                                        tint = statusGreenText(),
                                        modifier = Modifier.size(13.dp)
                                    )
                                }
                                val engineSubtitle = when (activeEngine) {
                                    SttEngine.NEMOTRON_3_5_LIVE ->
                                        "${activeNemotronChunkDisplay.shortLabel} · Streaming"
                                    SttEngine.PARAKEET_ULTRA ->
                                        "${activeParakeetVariantDisplay.displayLabel} · 25 langs"
                                    SttEngine.COHERE_TRANSCRIBE_2_NANO ->
                                        "${settings.cohereTranscribeVariant.shortLabel} · ${settings.cohereTranscriptMode.shortLabel} · ${if (settings.cohereAutoLanguage) "Auto" else settings.cohereLanguage.uppercase(Locale.ROOT)}"
                                    SttEngine.PARAKEET_REDUX ->
                                        "1.58-bit CPU · 25 langs"
                                    SttEngine.PARAKEET_V3 ->
                                        "${settings.parakeetV3Variant.displayLabel} · 25 langs"
                                    SttEngine.FLUID_SPEECH_PRO ->
                                        "${settings.fluidSpeechProVariant.shortLabel} · ${settings.fluidSpeechProMode.label} · by FluidVoice"
                                    SttEngine.STT_API -> when {
                                        settings.isSttApiConfigured ->
                                            "${settings.sttApiModel.trim()}${if (settings.sttApiUseLocalEar) " · Local Ear" else " · Auto lang"}"
                                        else ->
                                            "Enter Base URL & Model below"
                                    }
                                    SttEngine.CANARY_1B_V2 -> {
                                        val earReady = downloadedStatusMap[DesertAntModel.EAR] == true
                                        val srcLabel = if (settings.canaryAutoLanguage) {
                                            if (earReady) "Auto" else "${settings.preferredLanguage.uppercase(Locale.ROOT)} · Ear needed"
                                        } else {
                                            settings.preferredLanguage.uppercase(Locale.ROOT)
                                        }
                                        val tgt = settings.canaryTargetLanguage
                                        val modeLabel = if (tgt != null && (settings.canaryAutoLanguage || !tgt.equals(settings.preferredLanguage, ignoreCase = true))) {
                                            "$srcLabel→${tgt.uppercase(Locale.ROOT)}"
                                        } else {
                                            srcLabel
                                        }
                                        "INT8 · $modeLabel · 25 langs"
                                    }
                                    SttEngine.WHISPER_LARGE_V3_TURBO,
                                    SttEngine.WHISPER_LARGE_V3,
                                    SttEngine.WHISPER_MEDIUM,
                                    SttEngine.WHISPER_SMALL -> {
                                        val wf = activeEngine.whisperFamily!!
                                        val wv = settings.activeWhisperVariant(wf)
                                        val langLabel = if (settings.whisperAutoLanguage) "Auto" else settings.whisperLanguage.uppercase(Locale.ROOT)
                                        "${wv.displayLabel} · $langLabel · 99 langs"
                                    }
                                    SttEngine.VOZ_EAR ->
                                        "${settings.vozVariant.shortLabel} · 25 langs"
                                }
                                Text(
                                    text = engineSubtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Icon(
                            imageVector = Icons.Default.ArrowDropDown,
                            contentDescription = "Choose speech recognition engine",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (engineSheetExpanded) {
                    SttEnginePickerSheet(
                        settings = settings,
                        activeEngine = activeEngine,
                        downloadedStatusMap = downloadedStatusMap,
                        anyVariantDownloadedMap = anyVariantDownloadedMap,
                        onSelectEngine = { engine ->
                            engineSheetExpanded = false
                            ModelDownloadManager.cancelAllSttAutoEnables()
                            var nextSettings = settings.withSttEngine(engine)
                            nextSettings = when (engine) {
                                SttEngine.NEMOTRON_3_5_LIVE ->
                                    if (nextSettings.nemotronChunkSize !in cachedNemotronChunks && cachedNemotronChunks.isNotEmpty()) {
                                        nextSettings.copy(nemotronChunkSize = cachedNemotronChunks.first())
                                    } else {
                                        nextSettings
                                    }
                                SttEngine.PARAKEET_ULTRA ->
                                    if (nextSettings.parakeetUltraVariant !in cachedParakeetVariants && cachedParakeetVariants.isNotEmpty()) {
                                        nextSettings.copy(parakeetUltraVariant = cachedParakeetVariants.first())
                                    } else {
                                        nextSettings
                                    }
                                SttEngine.COHERE_TRANSCRIBE_2_NANO ->
                                    if (nextSettings.cohereTranscribeVariant !in cachedCohereVariants && cachedCohereVariants.isNotEmpty()) {
                                        nextSettings.copy(cohereTranscribeVariant = cachedCohereVariants.first())
                                    } else {
                                        nextSettings
                                    }
                                SttEngine.PARAKEET_V3 ->
                                    if (nextSettings.parakeetV3Variant !in cachedParakeetV3Variants && cachedParakeetV3Variants.isNotEmpty()) {
                                        nextSettings.copy(parakeetV3Variant = cachedParakeetV3Variants.first())
                                    } else {
                                        nextSettings
                                    }
                                SttEngine.FLUID_SPEECH_PRO ->
                                    if (nextSettings.fluidSpeechProVariant !in cachedFluidSpeechVariants && cachedFluidSpeechVariants.isNotEmpty()) {
                                        nextSettings.copy(fluidSpeechProVariant = cachedFluidSpeechVariants.first())
                                    } else {
                                        nextSettings
                                    }
                                SttEngine.WHISPER_LARGE_V3_TURBO,
                                SttEngine.WHISPER_LARGE_V3,
                                SttEngine.WHISPER_MEDIUM,
                                SttEngine.WHISPER_SMALL -> {
                                    val wf = engine.whisperFamily!!
                                    val wfCached = cachedWhisperVariants[wf].orEmpty()
                                    val current = nextSettings.activeWhisperVariant(wf)
                                    if (current !in wfCached && wfCached.isNotEmpty()) {
                                        nextSettings.withWhisperVariant(wf, wfCached.first())
                                    } else {
                                        nextSettings
                                    }
                                }
                                SttEngine.VOZ_EAR ->
                                    if (nextSettings.vozVariant !in cachedVozVariants &&
                                        cachedVozVariants.isNotEmpty()
                                    ) {
                                        nextSettings.copy(vozVariant = cachedVozVariants.first())
                                    } else {
                                        nextSettings
                                    }
                                SttEngine.STT_API, SttEngine.PARAKEET_REDUX, SttEngine.CANARY_1B_V2 -> nextSettings
                            }
                            if (nextSettings != settings) {
                                persistAndReload(nextSettings)
                            }
                        },
                        onDismiss = { engineSheetExpanded = false }
                    )
                }

                HorizontalDivider()

                if (isNemotronSelected) {
                    val nemotronDownloadState = if (downloadState.activeModel == DesertAntModel.NEMOTRON_3_5_INT8 &&
                        (downloadState.isRunning || downloadState.isPaused)
                    ) {
                        downloadState
                    } else {
                        null
                    }
                    val nemotronDownloaded = downloadedStatusMap[DesertAntModel.NEMOTRON_3_5_INT8] == true

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        NemotronChunkSizeSelector(
                            selectedChunkSize = settings.nemotronChunkSize,
                            cachedChunks = cachedNemotronChunks,
                            downloadState = downloadState,
                            onSelectChunk = { targetChunk ->
                                triggerNemotronChunkSelection(
                                    context = context,
                                    scope = scope,
                                    settings = settings,
                                    targetChunk = targetChunk,
                                    persistAndReload = persistAndReload,
                                    onDownloadCompleted = {
                                        storageRefreshTick++
                                        val latest = ModelSettings.load(context)
                                        onSettingsChanged(latest)
                                        smartPipeline.reloadSettingsAsync(latest)
                                    }
                                )
                            }
                        )

                        if (nemotronDownloadState != null) {
                            ModelDownloadProgressSection(
                                activeDownloadState = nemotronDownloadState,
                                onPause = { ModelDownloadManager.pauseDownloads() },
                                onResume = {
                                    val resumeTarget = nemotronDownloadState.activeNemotronChunkSize
                                        ?: settings.nemotronChunkSize
                                    triggerNemotronChunkSelection(
                                        context = context,
                                        scope = scope,
                                        settings = settings,
                                        targetChunk = resumeTarget,
                                        persistAndReload = persistAndReload,
                                        onDownloadCompleted = {
                                            storageRefreshTick++
                                            val latest = ModelSettings.load(context)
                                            onSettingsChanged(latest)
                                            smartPipeline.reloadSettingsAsync(latest)
                                        }
                                    )
                                }
                            )
                        } else if (!nemotronDownloaded) {
                            OutlinedButton(
                                onClick = { handleOptionalToggle(DesertAntModel.NEMOTRON_3_5_INT8, true) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CloudDownload,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Download (${settings.nemotronChunkSize.shortLabel})")
                            }
                        }

                        if (downloadState.errorMessage != null &&
                            downloadState.activeModel == DesertAntModel.NEMOTRON_3_5_INT8
                        ) {
                            Text(
                                text = downloadState.errorMessage ?: "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                            Button(
                                onClick = {
                                    val retryChunk = downloadState.activeNemotronChunkSize
                                        ?: settings.nemotronChunkSize
                                    triggerNemotronChunkSelection(
                                        context = context,
                                        scope = scope,
                                        settings = settings,
                                        targetChunk = retryChunk,
                                        persistAndReload = persistAndReload,
                                        onDownloadCompleted = {
                                            storageRefreshTick++
                                            val latest = ModelSettings.load(context)
                                            onSettingsChanged(latest)
                                            smartPipeline.reloadSettingsAsync(latest)
                                        }
                                    )
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Resume")
                            }
                        }

                        HorizontalDivider()

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    persistAndReload(settings.copy(nemotronAutoLanguage = !settings.nemotronAutoLanguage))
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 12.dp)
                            ) {
                                Text(
                                    text = "Auto language",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = if (settings.nemotronAutoLanguage) {
                                        "40 locales"
                                    } else {
                                        "Manual: ${ModelSettings.languageDisplayName(settings.preferredLanguage)}"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = settings.nemotronAutoLanguage,
                                onCheckedChange = {
                                    persistAndReload(settings.copy(nemotronAutoLanguage = it))
                                }
                            )
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    persistAndReload(
                                        settings.copy(nemotronLivePreviewInBubble = !settings.nemotronLivePreviewInBubble)
                                    )
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 12.dp)
                            ) {
                                Text(
                                    text = "Live bubble preview",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = "Show text while recording",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = settings.nemotronLivePreviewInBubble,
                                onCheckedChange = {
                                    persistAndReload(settings.copy(nemotronLivePreviewInBubble = it))
                                }
                            )
                        }
                    }
                } else if (isParakeetSelected) {
                    val parakeetDownloadState = if (downloadState.activeModel == DesertAntModel.PARAKEET_ULTRA &&
                        (downloadState.isRunning || downloadState.isPaused)
                    ) {
                        downloadState
                    } else {
                        null
                    }
                    val selectedVariantDownloaded = settings.parakeetUltraVariant in cachedParakeetVariants
                    val isDownloadingSelectedVariant = parakeetDownloadState != null &&
                        (parakeetDownloadState.activeParakeetVariant == null ||
                            parakeetDownloadState.activeParakeetVariant == settings.parakeetUltraVariant)

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        ParakeetUltraVariantSelector(
                            selectedVariant = settings.parakeetUltraVariant,
                            cachedVariants = cachedParakeetVariants,
                            downloadState = downloadState,
                            onSelectVariant = { targetVariant ->
                                ModelDownloadManager.cancelAllSttAutoEnables(keepModel = DesertAntModel.PARAKEET_ULTRA)
                                if (settings.activeSttEngine != SttEngine.PARAKEET_ULTRA ||
                                    settings.parakeetUltraVariant != targetVariant
                                ) {
                                    persistAndReload(
                                        settings.withSttEngine(SttEngine.PARAKEET_ULTRA)
                                            .copy(parakeetUltraVariant = targetVariant)
                                    )
                                }
                            }
                        )

                        if (parakeetDownloadState != null) {
                            ModelDownloadProgressSection(
                                activeDownloadState = parakeetDownloadState,
                                onPause = { ModelDownloadManager.pauseDownloads() },
                                onResume = {
                                    val resumeTarget = parakeetDownloadState.activeParakeetVariant
                                        ?: settings.parakeetUltraVariant
                                    startParakeetVariantDownload(
                                        context = context,
                                        scope = scope,
                                        settings = settings,
                                        targetVariant = resumeTarget,
                                        persistAndReload = persistAndReload,
                                        onDownloadCompleted = {
                                            storageRefreshTick++
                                            val latest = ModelSettings.load(context)
                                            onSettingsChanged(latest)
                                            smartPipeline.reloadSettingsAsync(latest)
                                        }
                                    )
                                }
                            )
                        }
                        if (!selectedVariantDownloaded && !isDownloadingSelectedVariant) {
                            OutlinedButton(
                                onClick = {
                                    startParakeetVariantDownload(
                                        context = context,
                                        scope = scope,
                                        settings = settings,
                                        targetVariant = settings.parakeetUltraVariant,
                                        persistAndReload = persistAndReload,
                                        onDownloadCompleted = {
                                            storageRefreshTick++
                                            val latest = ModelSettings.load(context)
                                            onSettingsChanged(latest)
                                            smartPipeline.reloadSettingsAsync(latest)
                                        }
                                    )
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CloudDownload,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Download ${settings.parakeetUltraVariant.shortLabel} (${settings.parakeetUltraVariant.approxSizeLabel})")
                            }
                        }

                        if (downloadState.errorMessage != null &&
                            downloadState.activeModel == DesertAntModel.PARAKEET_ULTRA
                        ) {
                            Text(
                                text = downloadState.errorMessage ?: "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                            Button(
                                onClick = {
                                    val retryVariant = downloadState.activeParakeetVariant
                                        ?: settings.parakeetUltraVariant
                                    startParakeetVariantDownload(
                                        context = context,
                                        scope = scope,
                                        settings = settings,
                                        targetVariant = retryVariant,
                                        persistAndReload = persistAndReload,
                                        onDownloadCompleted = {
                                            storageRefreshTick++
                                            val latest = ModelSettings.load(context)
                                            onSettingsChanged(latest)
                                            smartPipeline.reloadSettingsAsync(latest)
                                        }
                                    )
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Resume")
                            }
                        }

                        HorizontalDivider()

                        PunctuationFormatterPickerSection(
                            settings = settings,
                            selectedLoadState = pipelineStatus.modelStates[settings.selectedPunctModel.desertAntModel],
                            downloadState = downloadState,
                            downloadedStatusMap = downloadedStatusMap,
                            onSelectOff = {
                                ModelDownloadManager.cancelAllPunctAutoEnables()
                                if (settings.punctEnabled) {
                                    persistAndReload(settings.copy(punctEnabled = false))
                                }
                            },
                            onSelectChoice = { choice ->
                                val targetDesert = choice.desertAntModel
                                val otherModel = PunctuationModelChoice.entries
                                    .firstOrNull { it != choice }
                                    ?.desertAntModel
                                if (otherModel != null) {
                                    ModelDownloadManager.cancelAutoEnable(otherModel)
                                }
                                persistAndReload(
                                    settings.copy(
                                        punctEnabled = true,
                                        selectedPunctModel = choice
                                    )
                                )
                            },
                            onStartDownload = { model ->
                                handleOptionalToggle(model, true)
                            },
                            onPauseDownload = { ModelDownloadManager.pauseDownloads() }
                        )
                    }
                } else if (isCohereSelected) {
                    val cohereDownloadState = if (downloadState.activeModel == DesertAntModel.COHERE_TRANSCRIBE_2_NANO &&
                        (downloadState.isRunning || downloadState.isPaused)
                    ) {
                        downloadState
                    } else {
                        null
                    }
                    val selectedVariantDownloaded = settings.cohereTranscribeVariant in cachedCohereVariants
                    val isDownloadingSelectedVariant = cohereDownloadState != null &&
                        (cohereDownloadState.activeCohereVariant == null ||
                            cohereDownloadState.activeCohereVariant == settings.cohereTranscribeVariant)

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        CohereTranscribeVariantSelector(
                            selectedVariant = settings.cohereTranscribeVariant,
                            cachedVariants = cachedCohereVariants,
                            onSelectVariant = { targetVariant ->
                                ModelDownloadManager.cancelAllSttAutoEnables(keepModel = DesertAntModel.COHERE_TRANSCRIBE_2_NANO)
                                if (settings.activeSttEngine != SttEngine.COHERE_TRANSCRIBE_2_NANO ||
                                    settings.cohereTranscribeVariant != targetVariant
                                ) {
                                    persistAndReload(
                                        settings.withSttEngine(SttEngine.COHERE_TRANSCRIBE_2_NANO)
                                            .copy(cohereTranscribeVariant = targetVariant)
                                    )
                                }
                            }
                        )

                        if (cohereDownloadState != null) {
                            ModelDownloadProgressSection(
                                activeDownloadState = cohereDownloadState,
                                onPause = { ModelDownloadManager.pauseDownloads() },
                                onResume = {
                                    val resumeTarget = cohereDownloadState.activeCohereVariant
                                        ?: settings.cohereTranscribeVariant
                                    startCohereVariantDownload(
                                        context = context,
                                        scope = scope,
                                        settings = settings,
                                        targetVariant = resumeTarget,
                                        persistAndReload = persistAndReload,
                                        onDownloadCompleted = {
                                            storageRefreshTick++
                                            val latest = ModelSettings.load(context)
                                            onSettingsChanged(latest)
                                            smartPipeline.reloadSettingsAsync(latest)
                                        }
                                    )
                                }
                            )
                        }
                        if (!selectedVariantDownloaded && !isDownloadingSelectedVariant) {
                            OutlinedButton(
                                onClick = {
                                    startCohereVariantDownload(
                                        context = context,
                                        scope = scope,
                                        settings = settings,
                                        targetVariant = settings.cohereTranscribeVariant,
                                        persistAndReload = persistAndReload,
                                        onDownloadCompleted = {
                                            storageRefreshTick++
                                            val latest = ModelSettings.load(context)
                                            onSettingsChanged(latest)
                                            smartPipeline.reloadSettingsAsync(latest)
                                        }
                                    )
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CloudDownload,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Download ${settings.cohereTranscribeVariant.shortLabel} (${settings.cohereTranscribeVariant.approxSizeLabel})")
                            }
                        }

                        if (downloadState.errorMessage != null &&
                            downloadState.activeModel == DesertAntModel.COHERE_TRANSCRIBE_2_NANO
                        ) {
                            Text(
                                text = downloadState.errorMessage ?: "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                            Button(
                                onClick = {
                                    val retryVariant = downloadState.activeCohereVariant
                                        ?: settings.cohereTranscribeVariant
                                    startCohereVariantDownload(
                                        context = context,
                                        scope = scope,
                                        settings = settings,
                                        targetVariant = retryVariant,
                                        persistAndReload = persistAndReload,
                                        onDownloadCompleted = {
                                            storageRefreshTick++
                                            val latest = ModelSettings.load(context)
                                            onSettingsChanged(latest)
                                            smartPipeline.reloadSettingsAsync(latest)
                                        }
                                    )
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Resume")
                            }
                        }

                        HorizontalDivider()

                        Text(
                            text = "Mode",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CohereTranscriptMode.entries.forEach { mode ->
                                val selected = settings.cohereTranscriptMode == mode
                                Surface(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable {
                                            if (settings.cohereTranscriptMode != mode) {
                                                persistAndReload(settings.copy(cohereTranscriptMode = mode))
                                            }
                                        },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surface
                                    },
                                    border = BorderStroke(
                                        width = if (selected) 1.5.dp else 1.dp,
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.outlineVariant
                                        }
                                    )
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 8.dp, horizontal = 10.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = mode.shortLabel,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            color = if (selected) {
                                                MaterialTheme.colorScheme.onPrimaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            }
                                        )
                                        Text(
                                            text = mode.summary,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    persistAndReload(settings.copy(cohereAutoLanguage = !settings.cohereAutoLanguage))
                                }
                                .padding(vertical = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp)
                            ) {
                                Text(
                                    text = "Auto language",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = if (settings.cohereAutoLanguage) {
                                        "14 languages"
                                    } else {
                                        "Manual: ${ModelSettings.languageDisplayName(settings.cohereLanguage)}"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = settings.cohereAutoLanguage,
                                onCheckedChange = {
                                    persistAndReload(settings.copy(cohereAutoLanguage = it))
                                }
                            )
                        }

                        Text(
                            text = "Cohere Transcribe 2 Nano by Cohere Labs (Apache-2.0) · ONNX QNN/NNAPI/CPU",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else if (isParakeetReduxSelected) {
                    val reduxDownloadState = if (downloadState.activeModel == DesertAntModel.PARAKEET_REDUX &&
                        (downloadState.isRunning || downloadState.isPaused)
                    ) {
                        downloadState
                    } else {
                        null
                    }
                    val reduxDownloaded = downloadedStatusMap[DesertAntModel.PARAKEET_REDUX] == true

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (reduxDownloadState != null) {
                            ModelDownloadProgressSection(
                                activeDownloadState = reduxDownloadState,
                                onPause = { ModelDownloadManager.pauseDownloads() },
                                onResume = { handleOptionalToggle(DesertAntModel.PARAKEET_REDUX, true) }
                            )
                        }
                        if (!reduxDownloaded && reduxDownloadState == null) {
                            OutlinedButton(
                                onClick = { handleOptionalToggle(DesertAntModel.PARAKEET_REDUX, true) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CloudDownload,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Download Parakeet Redux (~199 MB)")
                            }
                        }

                        if (downloadState.errorMessage != null &&
                            downloadState.activeModel == DesertAntModel.PARAKEET_REDUX
                        ) {
                            Text(
                                text = downloadState.errorMessage ?: "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                            Button(
                                onClick = { handleOptionalToggle(DesertAntModel.PARAKEET_REDUX, true) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Resume")
                            }
                        }

                        Text(
                            text = "Parakeet Redux (1.58-bit) by Moondream (CC-BY-4.0) · Low-RAM ONNX CPU",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        HorizontalDivider()

                        PunctuationFormatterPickerSection(
                            settings = settings,
                            selectedLoadState = pipelineStatus.modelStates[settings.selectedPunctModel.desertAntModel],
                            downloadState = downloadState,
                            downloadedStatusMap = downloadedStatusMap,
                            onSelectOff = {
                                ModelDownloadManager.cancelAllPunctAutoEnables()
                                if (settings.punctEnabled) {
                                    persistAndReload(settings.copy(punctEnabled = false))
                                }
                            },
                            onSelectChoice = { choice ->
                                val targetDesert = choice.desertAntModel
                                val otherModel = PunctuationModelChoice.entries
                                    .firstOrNull { it != choice }
                                    ?.desertAntModel
                                if (otherModel != null) {
                                    ModelDownloadManager.cancelAutoEnable(otherModel)
                                }
                                persistAndReload(
                                    settings.copy(
                                        punctEnabled = true,
                                        selectedPunctModel = choice
                                    )
                                )
                            },
                            onStartDownload = { model ->
                                handleOptionalToggle(model, true)
                            },
                            onPauseDownload = { ModelDownloadManager.pauseDownloads() }
                        )
                    }
                } else if (isCanarySelected) {
                    val canaryDownloadState = if (downloadState.activeModel in setOf(DesertAntModel.CANARY_1B_V2, DesertAntModel.EAR) &&
                        (downloadState.isRunning || downloadState.isPaused)
                    ) {
                        downloadState
                    } else {
                        null
                    }
                    val canaryDownloaded = downloadedStatusMap[DesertAntModel.CANARY_1B_V2] == true
                    val earDownloaded = downloadedStatusMap[DesertAntModel.EAR] == true
                    val earReady = earDownloaded
                    var autoQueuedCanaryEar by rememberSaveable { mutableStateOf(false) }

                    LaunchedEffect(isCanarySelected, canaryDownloaded, settings.canaryAutoLanguage, earReady) {
                        if (isCanarySelected &&
                            canaryDownloaded &&
                            settings.canaryAutoLanguage &&
                            !earReady &&
                            !autoQueuedCanaryEar &&
                            !downloadState.isRunning &&
                            !downloadState.isPaused &&
                            downloadState.errorMessage == null
                        ) {
                            autoQueuedCanaryEar = true
                            ModelDownloadManager.startQueue(
                                context = context,
                                models = listOf(DesertAntModel.EAR),
                                autoEnableOnComplete = true,
                                onAllCompleted = {
                                    storageRefreshTick++
                                    val latest = ModelSettings.load(context)
                                    onSettingsChanged(latest)
                                    smartPipeline.reloadSettingsAsync(latest)
                                }
                            )
                        }
                    }

                    val onToggleCanaryAuto: (Boolean) -> Unit = { enabled ->
                        persistAndReload(settings.copy(canaryAutoLanguage = enabled))
                        if (enabled && canaryDownloaded && !earReady) {
                            handleOptionalToggle(DesertAntModel.EAR, true)
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (canaryDownloadState != null) {
                            ModelDownloadProgressSection(
                                activeDownloadState = canaryDownloadState,
                                onPause = { ModelDownloadManager.pauseDownloads() },
                                onResume = {
                                    val target = canaryDownloadState.activeModel ?: DesertAntModel.CANARY_1B_V2
                                    handleOptionalToggle(target, true)
                                }
                            )
                        }
                        if (!canaryDownloaded && canaryDownloadState == null) {
                            val needsEarToo = settings.canaryAutoLanguage && !earDownloaded
                            OutlinedButton(
                                onClick = { handleOptionalToggle(DesertAntModel.CANARY_1B_V2, true) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CloudDownload,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    if (needsEarToo) {
                                        "Download Canary 1B v2 + Ear (~1,012 MB)"
                                    } else {
                                        "Download Canary 1B v2 (~1,002 MB)"
                                    }
                                )
                            }
                        } else if (canaryDownloaded && settings.canaryAutoLanguage && !earReady && canaryDownloadState == null) {
                            Button(
                                onClick = { handleOptionalToggle(DesertAntModel.EAR, true) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CloudDownload,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Download Ear for Auto language (~10 MB)")
                            }
                        }

                        if (downloadState.errorMessage != null &&
                            downloadState.activeModel in setOf(DesertAntModel.CANARY_1B_V2, DesertAntModel.EAR)
                        ) {
                            Text(
                                text = downloadState.errorMessage ?: "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                            Button(
                                onClick = {
                                    val target = downloadState.activeModel ?: DesertAntModel.CANARY_1B_V2
                                    handleOptionalToggle(target, true)
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Resume")
                            }
                        }

                        HorizontalDivider()

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onToggleCanaryAuto(!settings.canaryAutoLanguage) }
                                .padding(vertical = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp)
                            ) {
                                Text(
                                    text = "Auto language",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = when {
                                        canaryDownloadState?.activeModel == DesertAntModel.EAR ->
                                            "Downloading Ear (10 MB) for 25-language auto detection..."
                                        settings.canaryAutoLanguage && earReady ->
                                            "25 languages via Ear · fallback: ${ModelSettings.languageDisplayName(settings.preferredLanguage)}"
                                        settings.canaryAutoLanguage ->
                                            "Download Ear (10 MB) above · currently using ${ModelSettings.languageDisplayName(settings.preferredLanguage)}"
                                        else ->
                                            "Manual: ${ModelSettings.languageDisplayName(settings.preferredLanguage)}"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = settings.canaryAutoLanguage,
                                onCheckedChange = onToggleCanaryAuto
                            )
                        }

                        if (!settings.canaryAutoLanguage) {
                            HorizontalDivider()

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Spoken language",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                CapabilityBadge(
                                    text = settings.preferredLanguage.uppercase(Locale.ROOT)
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                ModelSettings.CANARY_SUPPORTED_LANGUAGES.forEach { langCode ->
                                    FilterChip(
                                        selected = settings.preferredLanguage == langCode,
                                        onClick = {
                                            if (settings.preferredLanguage != langCode) {
                                                persistAndReload(settings.copy(preferredLanguage = langCode))
                                            }
                                        },
                                        label = { Text(ModelSettings.languageDisplayName(langCode)) }
                                    )
                                }
                            }
                        }

                        HorizontalDivider()

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Translate output",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            CapabilityBadge(
                                text = settings.canaryTargetLanguage?.let { "→ ${it.uppercase(Locale.ROOT)}" } ?: "Same lang",
                                emphasized = settings.canaryTargetLanguage != null
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = settings.canaryTargetLanguage == null,
                                onClick = {
                                    if (settings.canaryTargetLanguage != null) {
                                        persistAndReload(settings.copy(canaryTargetLanguage = null))
                                    }
                                },
                                label = { Text("Off (Same language)") }
                            )
                            ModelSettings.CANARY_SUPPORTED_LANGUAGES.forEach { langCode ->
                                FilterChip(
                                    selected = settings.canaryTargetLanguage == langCode,
                                    onClick = {
                                        if (settings.canaryTargetLanguage != langCode) {
                                            persistAndReload(settings.copy(canaryTargetLanguage = langCode))
                                        }
                                    },
                                    label = { Text(ModelSettings.languageDisplayName(langCode)) }
                                )
                            }
                        }

                        Text(
                            text = "Canary 1B v2 by NVIDIA (CC-BY-4.0) · 25 langs · ONNX INT8",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else if (isParakeetV3Selected) {
                    val v3DownloadState = if (downloadState.activeModel == DesertAntModel.PARAKEET_V3 &&
                        (downloadState.isRunning || downloadState.isPaused)
                    ) {
                        downloadState
                    } else {
                        null
                    }
                    val v3Downloaded = settings.parakeetV3Variant in cachedParakeetV3Variants
                    val isDownloadingSelectedVariant = v3DownloadState != null &&
                        (v3DownloadState.activeParakeetV3Variant == null ||
                            v3DownloadState.activeParakeetV3Variant == settings.parakeetV3Variant)
                    val hasSelectedVariantError = downloadState.errorMessage != null &&
                        downloadState.activeModel == DesertAntModel.PARAKEET_V3 &&
                        (downloadState.activeParakeetV3Variant == null ||
                            downloadState.activeParakeetV3Variant == settings.parakeetV3Variant)
                    val detectedV3Soc = remember { ParakeetV3AotSoc.detectCurrentDevice() }
                    val onV3DownloadCompleted: () -> Unit = {
                        storageRefreshTick++
                        val latest = ModelSettings.load(context)
                        onSettingsChanged(latest)
                        smartPipeline.reloadSettingsAsync(latest)
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        ParakeetV3VariantSelector(
                            selectedVariant = settings.parakeetV3Variant,
                            cachedVariants = cachedParakeetV3Variants,
                            detectedSoc = detectedV3Soc,
                            onSelectVariant = { variant ->
                                ModelDownloadManager.cancelAllSttAutoEnables()
                                if (settings.parakeetV3Variant != variant) {
                                    persistAndReload(settings.copy(parakeetV3Variant = variant))
                                }
                            }
                        )

                        VariantDownloadControlBlock(
                            activeDownloadState = v3DownloadState,
                            isSelectedVariantDownloaded = v3Downloaded,
                            isDownloadingSelectedVariant = isDownloadingSelectedVariant,
                            hasSelectedVariantError = hasSelectedVariantError,
                            errorMessage = downloadState.errorMessage,
                            downloadButtonText = "Download Parakeet V3 (${settings.parakeetV3Variant.approxSizeLabel})",
                            onDownloadSelected = { handleOptionalToggle(DesertAntModel.PARAKEET_V3, true) },
                            onPause = { ModelDownloadManager.pauseDownloads() },
                            onResume = {
                                val resumeVariant = v3DownloadState?.activeParakeetV3Variant
                                    ?: downloadState.activeParakeetV3Variant?.takeIf {
                                        downloadState.activeModel == DesertAntModel.PARAKEET_V3
                                    }
                                    ?: settings.parakeetV3Variant
                                ModelDownloadManager.cancelAllSttAutoEnables(keepModel = DesertAntModel.PARAKEET_V3)
                                ModelDownloadManager.startParakeetV3VariantQueue(
                                    context = context,
                                    variant = resumeVariant,
                                    autoEnableOnComplete = true,
                                    onAllCompleted = onV3DownloadCompleted
                                )
                            }
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Punctuation",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            CapabilityBadge(text = "Built-in", emphasized = true)
                        }
                        Text(
                            text = "NVIDIA Parakeet TDT 0.6B V3 (CC-BY-4.0)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else if (isFluidSpeechSelected) {
                    val fluidDownloadState = if (downloadState.activeModel == DesertAntModel.FLUID_SPEECH_PRO &&
                        (downloadState.isRunning || downloadState.isPaused)
                    ) {
                        downloadState
                    } else {
                        null
                    }
                    val fluidDownloaded = settings.fluidSpeechProVariant in cachedFluidSpeechVariants
                    val isDownloadingSelectedVariant = fluidDownloadState != null &&
                        (fluidDownloadState.activeFluidSpeechVariant == null ||
                            fluidDownloadState.activeFluidSpeechVariant == settings.fluidSpeechProVariant)
                    val hasSelectedVariantError = downloadState.errorMessage != null &&
                        downloadState.activeModel == DesertAntModel.FLUID_SPEECH_PRO &&
                        (downloadState.activeFluidSpeechVariant == null ||
                            downloadState.activeFluidSpeechVariant == settings.fluidSpeechProVariant)
                    val onFluidDownloadCompleted: () -> Unit = {
                        storageRefreshTick++
                        val latest = ModelSettings.load(context)
                        onSettingsChanged(latest)
                        smartPipeline.reloadSettingsAsync(latest)
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        FluidSpeechProVariantSelector(
                            selectedVariant = settings.fluidSpeechProVariant,
                            cachedVariants = cachedFluidSpeechVariants,
                            onSelectVariant = { variant ->
                                ModelDownloadManager.cancelAllSttAutoEnables()
                                if (settings.fluidSpeechProVariant != variant) {
                                    persistAndReload(settings.copy(fluidSpeechProVariant = variant))
                                }
                            }
                        )

                        ModelSettingChipGroup(
                            label = "Transcript Mode",
                            items = FluidSpeechMode.entries,
                            selected = settings.fluidSpeechProMode,
                            labelOf = { it.label },
                            onSelect = { mode ->
                                if (settings.fluidSpeechProMode != mode) {
                                    persistAndReload(settings.copy(fluidSpeechProMode = mode))
                                }
                            }
                        )

                        VariantDownloadControlBlock(
                            activeDownloadState = fluidDownloadState,
                            isSelectedVariantDownloaded = fluidDownloaded,
                            isDownloadingSelectedVariant = isDownloadingSelectedVariant,
                            hasSelectedVariantError = hasSelectedVariantError,
                            errorMessage = downloadState.errorMessage,
                            downloadButtonText = "Download Fluid Speech Pro (${settings.fluidSpeechProVariant.approxSizeLabel})",
                            onDownloadSelected = { handleOptionalToggle(DesertAntModel.FLUID_SPEECH_PRO, true) },
                            onPause = { ModelDownloadManager.pauseDownloads() },
                            onResume = {
                                val resumeVariant = fluidDownloadState?.activeFluidSpeechVariant
                                    ?: downloadState.activeFluidSpeechVariant?.takeIf {
                                        downloadState.activeModel == DesertAntModel.FLUID_SPEECH_PRO
                                    }
                                    ?: settings.fluidSpeechProVariant
                                ModelDownloadManager.cancelAllSttAutoEnables(keepModel = DesertAntModel.FLUID_SPEECH_PRO)
                                ModelDownloadManager.startFluidSpeechProVariantQueue(
                                    context = context,
                                    variant = resumeVariant,
                                    autoEnableOnComplete = true,
                                    onAllCompleted = onFluidDownloadCompleted
                                )
                            }
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Punctuation",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            CapabilityBadge(text = "Built-in", emphasized = true)
                        }
                        Text(
                            text = "Fluid Speech Pro by FluidVoice (CC-BY-4.0)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else if (activeWhisperFamily != null) {
                    val wf = activeWhisperFamily
                    val activeVariant = settings.activeWhisperVariant(wf)
                    val wfDownloadState = if (downloadState.activeModel == wf.desertAntModel &&
                        (downloadState.isRunning || downloadState.isPaused)
                    ) {
                        downloadState
                    } else {
                        null
                    }
                    val wfCached = cachedWhisperVariants[wf].orEmpty()
                    val wfDownloaded = activeVariant in wfCached
                    val downloadingVariant = wfDownloadState?.activeWhisperVariants?.get(wf)
                    val isDownloadingSelectedVariant = wfDownloadState != null &&
                        (downloadingVariant == null || downloadingVariant == activeVariant)
                    val errorVariant = downloadState.activeWhisperVariants[wf]
                    val hasSelectedVariantError = downloadState.errorMessage != null &&
                        downloadState.activeModel == wf.desertAntModel &&
                        (errorVariant == null || errorVariant == activeVariant)
                    val onWhisperDownloadCompleted: () -> Unit = {
                        storageRefreshTick++
                        val latest = ModelSettings.load(context)
                        onSettingsChanged(latest)
                        smartPipeline.reloadSettingsAsync(latest)
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        WhisperVariantSelector(
                            family = wf,
                            selectedVariant = activeVariant,
                            cachedVariants = wfCached,
                            onSelectVariant = { variant ->
                                ModelDownloadManager.cancelAllSttAutoEnables()
                                if (settings.activeWhisperVariant(wf) != variant) {
                                    persistAndReload(settings.withWhisperVariant(wf, variant))
                                }
                            }
                        )

                        VariantDownloadControlBlock(
                            activeDownloadState = wfDownloadState,
                            isSelectedVariantDownloaded = wfDownloaded,
                            isDownloadingSelectedVariant = isDownloadingSelectedVariant,
                            hasSelectedVariantError = hasSelectedVariantError,
                            errorMessage = downloadState.errorMessage,
                            downloadButtonText = "Download ${wf.shortLabel} (${wf.approxSizeLabel(activeVariant)})",
                            onDownloadSelected = { handleOptionalToggle(wf.desertAntModel, true) },
                            onPause = { ModelDownloadManager.pauseDownloads() },
                            onResume = {
                                val resumeVariant = downloadingVariant
                                    ?: errorVariant?.takeIf { downloadState.activeModel == wf.desertAntModel }
                                    ?: activeVariant
                                ModelDownloadManager.cancelAllSttAutoEnables(keepModel = wf.desertAntModel)
                                ModelDownloadManager.startWhisperVariantQueue(
                                    context = context,
                                    family = wf,
                                    variant = resumeVariant,
                                    autoEnableOnComplete = true,
                                    onAllCompleted = onWhisperDownloadCompleted
                                )
                            }
                        )

                        HorizontalDivider()

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    persistAndReload(settings.copy(whisperAutoLanguage = !settings.whisperAutoLanguage))
                                }
                                .padding(vertical = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp)
                            ) {
                                Text(
                                    text = "Auto language",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = if (settings.whisperAutoLanguage) {
                                        "99 languages"
                                    } else {
                                        "Manual: ${ModelSettings.languageDisplayName(settings.whisperLanguage)}"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = settings.whisperAutoLanguage,
                                onCheckedChange = {
                                    persistAndReload(settings.copy(whisperAutoLanguage = it))
                                }
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Punctuation",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            CapabilityBadge(text = "Built-in", emphasized = true)
                        }
                        Text(
                            text = "OpenAI ${wf.title} (MIT)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else if (isSttApiSelected) {
                    val earDownloaded = downloadedStatusMap[DesertAntModel.EAR] == true
                    val earDownloadState = if (downloadState.activeModel == DesertAntModel.EAR &&
                        (downloadState.isRunning || downloadState.isPaused)
                    ) {
                        downloadState
                    } else {
                        null
                    }
                    val earError = downloadState.errorMessage != null &&
                        downloadState.activeModel == DesertAntModel.EAR

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        key("universal_stt_api_endpoint") {
                            RemoteEndpointFieldsBlock(
                                baseUrl = settings.sttApiBaseUrl,
                                apiKey = settings.sttApiApiKey,
                                model = settings.sttApiModel,
                                timeoutSeconds = settings.sttApiTimeoutSeconds,
                                presets = OpenAiCompatibleClient.AUDIO_PRESETS.asCompat(),
                                urlPlaceholder = "https://api.openai.com/v1",
                                modelPlaceholder = "e.g. gpt-4o-mini-transcribe, whisper-1",
                                urlSupportingDefault = "Any OpenAI-compatible STT API URL",
                                resolveEndpointPreview = OpenAiCompatibleClient::resolveAudioTranscriptionsUrl,
                                includeAudioModelsInFetch = true,
                                prioritizeAudioModels = true,
                                timeoutOptions = listOf(10, 20, 30, 60),
                                testButtonLabel = "Test",
                                testingButtonLabel = "Testing...",
                                onFieldsCommit = { url, key, model ->
                                    persistAndReload(
                                        settings.copy(
                                            sttApiBaseUrl = url,
                                            sttApiApiKey = key,
                                            sttApiModel = model
                                        )
                                    )
                                },
                                onTimeoutChange = { seconds ->
                                    persistAndReload(settings.copy(sttApiTimeoutSeconds = seconds))
                                },
                                onTestConnection = { url, key, model, timeout ->
                                    OpenAiCompatibleClient.testAudioConnection(
                                        baseUrl = url,
                                        apiKey = key,
                                        model = model,
                                        timeoutSeconds = timeout
                                    )
                                },
                                footerTip = "Audio is sent to this endpoint for transcription."
                            )
                        }

                        HorizontalDivider()

                        SettingToggleRow(
                            title = "Local Ear language detection (${DesertAntModel.EAR.sizeMb} MB)",
                            subtitle = when {
                                !settings.sttApiUseLocalEar -> "Off · API model detects language automatically"
                                earDownloaded -> "On-device Ear detects language and passes hint to API"
                                else -> "Download Ear (${DesertAntModel.EAR.sizeMb} MB) below to enable"
                            },
                            checked = settings.sttApiUseLocalEar,
                            enabled = earDownloadState == null || !earDownloadState.isRunning,
                            onCheckedChange = { enabled ->
                                if (!enabled) {
                                    ModelDownloadManager.cancelAutoEnable(DesertAntModel.EAR)
                                }
                                persistAndReload(settings.copy(sttApiUseLocalEar = enabled))
                            }
                        )

                        if (settings.sttApiUseLocalEar) {
                            when {
                                earDownloadState != null -> {
                                    ModelDownloadProgressSection(
                                        activeDownloadState = earDownloadState,
                                        onPause = { ModelDownloadManager.pauseDownloads() },
                                        onResume = {
                                            ModelDownloadManager.startQueue(
                                                context = context,
                                                models = listOf(DesertAntModel.EAR),
                                                autoEnableOnComplete = false,
                                                onAllCompleted = {
                                                    storageRefreshTick++
                                                    val latest = ModelSettings.load(context)
                                                    onSettingsChanged(latest)
                                                    smartPipeline.reloadSettingsAsync(latest)
                                                }
                                            )
                                        }
                                    )
                                }
                                earError -> {
                                    Text(
                                        text = downloadState.errorMessage ?: "",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                    Button(
                                        onClick = {
                                            ModelDownloadManager.startQueue(
                                                context = context,
                                                models = listOf(DesertAntModel.EAR),
                                                autoEnableOnComplete = false,
                                                onAllCompleted = {
                                                    storageRefreshTick++
                                                    val latest = ModelSettings.load(context)
                                                    onSettingsChanged(latest)
                                                    smartPipeline.reloadSettingsAsync(latest)
                                                }
                                            )
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.PlayArrow,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Resume")
                                    }
                                }
                                !earDownloaded -> {
                                    OutlinedButton(
                                        onClick = {
                                            ModelDownloadManager.startQueue(
                                                context = context,
                                                models = listOf(DesertAntModel.EAR),
                                                autoEnableOnComplete = false,
                                                onAllCompleted = {
                                                    storageRefreshTick++
                                                    val latest = ModelSettings.load(context)
                                                    onSettingsChanged(latest)
                                                    smartPipeline.reloadSettingsAsync(latest)
                                                }
                                            )
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.CloudDownload,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Download Ear (${DesertAntModel.EAR.sizeMb} MB)")
                                    }
                                }
                            }
                        }
                    }
                } else {
                    val vozDownloaded = downloadedStatusMap[DesertAntModel.VOZ] == true
                    val earDownloaded = downloadedStatusMap[DesertAntModel.EAR] == true

                    // Voz (always local on-device when Voz + Ear is selected)
                    val vozTitle = "Voz (${ModelSettings.formatModelSizeMb(settings.vozVariant.sizeMb)})"
                    val vozSubtitle = when {
                        vozDownloaded ->
                            if (settings.vozVariant == VozVariant.ANT_INT8) {
                                "INT8 Ant Kernels · Fast load · 25 langs"
                            } else {
                                "FP16 LiteRT · AoT & persistent cache · 25 langs"
                            }
                        else ->
                            "${settings.vozVariant.displayLabel} · Not downloaded"
                    }
                    val vozLoadState = pipelineStatus.modelStates[DesertAntModel.VOZ]
                    val vozDownloadState = if (
                        downloadState.activeModel == DesertAntModel.VOZ &&
                        (downloadState.isRunning || downloadState.isPaused)
                    ) {
                        downloadState
                    } else {
                        null
                    }
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 10.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = vozTitle,
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Icon(
                                        imageVector = Icons.Default.Lock,
                                        contentDescription = "Required",
                                        modifier = Modifier.size(16.dp),
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Text(
                                    text = vozSubtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (vozLoadState != null && vozLoadState != ModelLoadState.DISABLED) {
                                    val statusColor = when (vozLoadState) {
                                        ModelLoadState.LOADED -> statusGreenText()
                                        ModelLoadState.ACTIVE -> MaterialTheme.colorScheme.primary
                                        ModelLoadState.LOADING -> statusAmberText()
                                        ModelLoadState.ERROR -> MaterialTheme.colorScheme.error
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                    Text(
                                        text = vozLoadState.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = statusColor
                                    )
                                }
                            }
                        }
                        if (vozDownloadState != null) {
                            ModelDownloadProgressSection(
                                activeDownloadState = vozDownloadState,
                                onPause = { ModelDownloadManager.pauseDownloads() },
                                onResume = {
                                    ModelDownloadManager.startVozVariantQueue(
                                        context = context,
                                        variant = vozDownloadState.activeVozVariant ?: settings.vozVariant,
                                        autoEnableOnComplete = false,
                                        onAllCompleted = {
                                            storageRefreshTick++
                                            val latest = ModelSettings.load(context)
                                            onSettingsChanged(latest)
                                            smartPipeline.reloadSettingsAsync(latest)
                                        }
                                    )
                                }
                            )
                        }
                        VozVariantSelector(
                            selectedVariant = settings.vozVariant,
                            cachedVariants = cachedVozVariants,
                            onSelectVariant = { variant ->
                                if (variant != settings.vozVariant) {
                                    persistAndReload(settings.copy(vozVariant = variant))
                                }
                            }
                        )
                    }

                    HorizontalDivider()

                    // Ear (local on-device toggle)
                    val earTitle = "Ear (${DesertAntModel.EAR.sizeMb} MB)"
                    val earSubtitle = when {
                        !settings.earEnabled ->
                            "Auto language detection"
                        earDownloaded ->
                            "On-device · Auto language"
                        else ->
                            "On-device · Not downloaded"
                    }
                    ModelToggleItem(
                        title = earTitle,
                        subtitle = earSubtitle,
                        loadState = pipelineStatus.modelStates[DesertAntModel.EAR],
                        checked = settings.earEnabled,
                        enabled = !(downloadState.isRunning && downloadState.activeModel == DesertAntModel.EAR),
                        isLocked = false,
                        activeDownloadState = if (downloadState.activeModel == DesertAntModel.EAR && (downloadState.isRunning || downloadState.isPaused)) downloadState else null,
                        onPause = { ModelDownloadManager.pauseDownloads() },
                        onResume = {
                            ModelDownloadManager.startQueue(
                                context = context,
                                models = listOf(DesertAntModel.EAR),
                                autoEnableOnComplete = false,
                                onAllCompleted = {
                                    storageRefreshTick++
                                    val latest = ModelSettings.load(context)
                                    onSettingsChanged(latest)
                                    smartPipeline.reloadSettingsAsync(latest)
                                }
                            )
                        },
                        onCheckedChange = { enabled ->
                            if (!enabled) {
                                ModelDownloadManager.cancelAutoEnable(DesertAntModel.EAR)
                            }
                            persistAndReload(settings.copy(earEnabled = enabled))
                        }
                    )

                    val vozNeedsDownload = downloadedStatusMap[DesertAntModel.VOZ] == false
                    val earNeedsDownload = settings.earEnabled && downloadedStatusMap[DesertAntModel.EAR] == false
                    val vozOrEarBusy = (downloadState.isRunning || downloadState.isPaused) &&
                        downloadState.activeModel in setOf(DesertAntModel.VOZ, DesertAntModel.EAR)
                    val genericVozError = downloadState.errorMessage != null &&
                        downloadState.activeModel in setOf(DesertAntModel.VOZ, DesertAntModel.EAR)
                    val missingModels = buildList {
                        if (vozNeedsDownload) add(DesertAntModel.VOZ)
                        if (earNeedsDownload) add(DesertAntModel.EAR)
                    }
                    if (!vozOrEarBusy && !genericVozError && missingModels.isNotEmpty()) {
                        val downloadLabel = when {
                            vozNeedsDownload && earNeedsDownload ->
                                "Download Voz + Ear (${ModelSettings.formatModelSizeMb(settings.vozVariant.sizeMb + DesertAntModel.EAR.sizeMb)})"
                            vozNeedsDownload ->
                                "Download Voz ${settings.vozVariant.shortLabel} (${ModelSettings.formatModelSizeMb(settings.vozVariant.sizeMb)})"
                            else ->
                                "Download Ear (${DesertAntModel.EAR.sizeMb} MB)"
                        }
                        OutlinedButton(
                            onClick = {
                                val onDone: () -> Unit = {
                                    storageRefreshTick++
                                    val latest = ModelSettings.load(context)
                                    onSettingsChanged(latest)
                                    smartPipeline.reloadSettingsAsync(latest)
                                }
                                if (vozNeedsDownload) {
                                    ModelDownloadManager.startVozVariantQueue(
                                        context = context,
                                        variant = settings.vozVariant,
                                        extraModels = if (earNeedsDownload) listOf(DesertAntModel.EAR) else emptyList(),
                                        autoEnableOnComplete = false,
                                        onAllCompleted = onDone
                                    )
                                } else {
                                    ModelDownloadManager.startQueue(
                                        context = context,
                                        models = missingModels,
                                        autoEnableOnComplete = false,
                                        onAllCompleted = onDone
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = Icons.Default.CloudDownload,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(downloadLabel)
                        }
                    }

                    if (genericVozError) {
                        Text(
                            text = downloadState.errorMessage ?: "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                        val targetModels = missingModels.ifEmpty {
                            listOfNotNull(downloadState.activeModel).filter { it in setOf(DesertAntModel.VOZ, DesertAntModel.EAR) }
                        }
                        if (targetModels.isNotEmpty()) {
                            Button(
                                onClick = {
                                    val onDone: () -> Unit = {
                                        storageRefreshTick++
                                        val latest = ModelSettings.load(context)
                                        onSettingsChanged(latest)
                                        smartPipeline.reloadSettingsAsync(latest)
                                    }
                                    if (DesertAntModel.VOZ in targetModels) {
                                        ModelDownloadManager.startVozVariantQueue(
                                            context = context,
                                            variant = downloadState.activeVozVariant ?: settings.vozVariant,
                                            extraModels = targetModels.filter { it != DesertAntModel.VOZ },
                                            autoEnableOnComplete = false,
                                            onAllCompleted = onDone
                                        )
                                    } else {
                                        ModelDownloadManager.startQueue(
                                            context = context,
                                            models = targetModels,
                                            autoEnableOnComplete = false,
                                            onAllCompleted = onDone
                                        )
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Resume")
                            }
                        }
                    }

                    HorizontalDivider()

                    // Punctuation & Casing (Off by default — choose between Punct 282 MB or MiniLM V2 35 MB)
                    PunctuationFormatterPickerSection(
                        settings = settings,
                        selectedLoadState = pipelineStatus.modelStates[settings.selectedPunctModel.desertAntModel],
                        downloadState = downloadState,
                        downloadedStatusMap = downloadedStatusMap,
                        onSelectOff = {
                            ModelDownloadManager.cancelAllPunctAutoEnables()
                            if (settings.punctEnabled) {
                                persistAndReload(settings.copy(punctEnabled = false))
                            }
                        },
                        onSelectChoice = { choice ->
                            val otherModel = PunctuationModelChoice.entries
                                .firstOrNull { it != choice }
                                ?.desertAntModel
                            if (otherModel != null) {
                                ModelDownloadManager.cancelAutoEnable(otherModel)
                            }
                            persistAndReload(
                                settings.copy(
                                    punctEnabled = true,
                                    selectedPunctModel = choice
                                )
                            )
                        },
                        onStartDownload = { model ->
                            handleOptionalToggle(model, true)
                        },
                        onPauseDownload = { ModelDownloadManager.pauseDownloads() }
                    )
                }

                val sttAotTarget = remember(settings, storageRefreshTick, storageVersion, aotRefreshTick) {
                    OnDeviceAotCompiler.resolveSttTarget(context, settings)
                }
                val isSelectedSttDownloaded = when (activeEngine) {
                    SttEngine.STT_API -> false
                    SttEngine.VOZ_EAR -> settings.vozVariant in cachedVozVariants
                    SttEngine.PARAKEET_ULTRA -> settings.parakeetUltraVariant in cachedParakeetVariants
                    SttEngine.PARAKEET_V3 -> settings.parakeetV3Variant in cachedParakeetV3Variants
                    SttEngine.FLUID_SPEECH_PRO -> settings.fluidSpeechProVariant in cachedFluidSpeechVariants
                    SttEngine.COHERE_TRANSCRIBE_2_NANO -> settings.cohereTranscribeVariant in cachedCohereVariants
                    SttEngine.NEMOTRON_3_5_LIVE -> downloadedStatusMap[DesertAntModel.NEMOTRON_3_5_INT8] == true
                    SttEngine.PARAKEET_REDUX -> downloadedStatusMap[DesertAntModel.PARAKEET_REDUX] == true
                    SttEngine.CANARY_1B_V2 -> downloadedStatusMap[DesertAntModel.CANARY_1B_V2] == true
                    SttEngine.WHISPER_LARGE_V3_TURBO,
                    SttEngine.WHISPER_LARGE_V3,
                    SttEngine.WHISPER_MEDIUM,
                    SttEngine.WHISPER_SMALL -> {
                        val wf = activeEngine.whisperFamily
                        wf != null && settings.activeWhisperVariant(wf) in cachedWhisperVariants[wf].orEmpty()
                    }
                }
                if (sttAotTarget != null && isSelectedSttDownloaded) {
                    OnDeviceAotCompileCard(
                        target = sttAotTarget,
                        isModelDownloaded = true,
                        compileSession = aotCompileSession,
                        refreshTick = aotRefreshTick + storageRefreshTick + storageVersion,
                        smartPipeline = smartPipeline,
                        onStateChanged = {
                            aotRefreshTick++
                            smartPipeline.reloadSettingsAsync(ModelSettings.load(context))
                        }
                    )
                }
            }
        }

        // 2. Resource Summary & Live Model Status Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer
            )
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val isBusy = pipelineStatus.phase == PipelinePhase.LOADING ||
                            pipelineStatus.phase == PipelinePhase.WARMING_UP ||
                            pipelineStatus.phase == PipelinePhase.TRANSCRIBING
                        if (isBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary
                            )
                        } else {
                            val dotColor = when {
                                pipelineStatus.isReady -> statusGreenText()
                                pipelineStatus.phase == PipelinePhase.ERROR -> MaterialTheme.colorScheme.error
                                else -> MaterialTheme.colorScheme.outline
                            }
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(dotColor)
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = pipelineStatus.phase.label,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                    Text(
                        text = "${pipelineStatus.loadedCount}/${pipelineStatus.enabledCount} in RAM",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }

                Text(
                    text = pipelineStatus.statusMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )

                // Per-model live status pills filtered strictly to the active engine
                val visibleStatusModels = when (activeEngine) {
                    SttEngine.STT_API -> buildList {
                        if (settings.sttApiUseLocalEar) add(DesertAntModel.EAR)
                        val selectedLlmModel = settings.selectedLlmModel.desertAntModel
                        if (settings.isLocalLlmEnabled || downloadedStatusMap[selectedLlmModel] == true) {
                            add(selectedLlmModel)
                        }
                    }
                    SttEngine.NEMOTRON_3_5_LIVE -> buildList {
                        add(DesertAntModel.NEMOTRON_3_5_INT8)
                        val selectedLlmModel = settings.selectedLlmModel.desertAntModel
                        if (settings.isLocalLlmEnabled || downloadedStatusMap[selectedLlmModel] == true) {
                            add(selectedLlmModel)
                        }
                    }
                    SttEngine.PARAKEET_ULTRA -> buildList {
                        add(DesertAntModel.PARAKEET_ULTRA)
                        add(settings.selectedPunctModel.desertAntModel)
                        add(settings.selectedLlmModel.desertAntModel)
                    }
                    SttEngine.COHERE_TRANSCRIBE_2_NANO -> buildList {
                        add(DesertAntModel.COHERE_TRANSCRIBE_2_NANO)
                        val selectedLlmModel = settings.selectedLlmModel.desertAntModel
                        if (settings.isLocalLlmEnabled || downloadedStatusMap[selectedLlmModel] == true) {
                            add(selectedLlmModel)
                        }
                    }
                    SttEngine.PARAKEET_REDUX -> buildList {
                        add(DesertAntModel.PARAKEET_REDUX)
                        add(settings.selectedPunctModel.desertAntModel)
                        add(settings.selectedLlmModel.desertAntModel)
                    }
                    SttEngine.CANARY_1B_V2 -> buildList {
                        add(DesertAntModel.CANARY_1B_V2)
                        if (settings.canaryAutoLanguage) add(DesertAntModel.EAR)
                        val selectedLlmModel = settings.selectedLlmModel.desertAntModel
                        if (settings.isLocalLlmEnabled || downloadedStatusMap[selectedLlmModel] == true) {
                            add(selectedLlmModel)
                        }
                    }
                    SttEngine.PARAKEET_V3,
                    SttEngine.FLUID_SPEECH_PRO,
                    SttEngine.WHISPER_LARGE_V3_TURBO,
                    SttEngine.WHISPER_LARGE_V3,
                    SttEngine.WHISPER_MEDIUM,
                    SttEngine.WHISPER_SMALL -> buildList {
                        activeEngine.desertAntModel?.let { add(it) }
                        val selectedLlmModel = settings.selectedLlmModel.desertAntModel
                        if (settings.isLocalLlmEnabled || downloadedStatusMap[selectedLlmModel] == true) {
                            add(selectedLlmModel)
                        }
                    }
                    SttEngine.VOZ_EAR -> listOf(
                        DesertAntModel.VOZ,
                        DesertAntModel.EAR,
                        settings.selectedPunctModel.desertAntModel,
                        settings.selectedLlmModel.desertAntModel
                    )
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (isSttApiSelected) {
                        val apiConfigured = settings.isSttApiConfigured
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (apiConfigured) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.errorContainer
                            }
                        ) {
                            Text(
                                text = if (apiConfigured) {
                                    "API · ${settings.sttApiModel.trim()}"
                                } else {
                                    "API · Setup needed"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (apiConfigured) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onErrorContainer
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                    visibleStatusModels.forEach { model ->
                        val state = pipelineStatus.modelStates[model] ?: ModelLoadState.STANDBY
                        ModelStatusChip(model = model, state = state)
                    }
                }

                // Last inference latency & speed telemetry
                val lastInferenceMs = pipelineStatus.lastInferenceMs
                val lastAudioMs = pipelineStatus.lastAudioDurationMs
                if (lastInferenceMs != null && lastAudioMs != null && lastAudioMs > 0L) {
                    val speedup = lastAudioMs.toDouble() / lastInferenceMs.coerceAtLeast(1L).toDouble()
                    val speedupFormatted = String.format(Locale.US, "%.1f×", speedup)
                    val audioSecFormatted = String.format(Locale.US, "%.1fs", lastAudioMs / 1000.0)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Speed,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Last: ${lastInferenceMs} ms ($audioSecFormatted · $speedupFormatted)",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.15f))

                var idleTimerExpanded by rememberSaveable { mutableStateOf(false) }
                val activeDiskText = if (hasLoadedStorage) {
                    "Disk: ${formatStorageBytesLabel(summaryTotalUsedBytes)} ($summaryOnDiskCount cached)"
                } else {
                    "Disk: Calculating..."
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Storage,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                            tint = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = activeDiskText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.55f),
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { idleTimerExpanded = !idleTimerExpanded }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Memory,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            Text(
                                text = "Idle: ${ModelSettings.autoUnloadChipLabel(settings.modelAutoUnloadMinutes)}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            Icon(
                                imageVector = if (idleTimerExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = if (idleTimerExpanded) "Hide idle unload timer" else "Configure idle unload timer",
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                }

                AnimatedVisibility(visible = idleTimerExpanded) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = settings.autoUnloadSummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
                        )
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            ModelSettings.AUTO_UNLOAD_OPTIONS_MINUTES.forEach { minutes ->
                                val selected = settings.modelAutoUnloadMinutes == minutes
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        if (!selected) {
                                            persistAndReload(settings.copy(modelAutoUnloadMinutes = minutes))
                                        }
                                    },
                                    label = {
                                        Text(ModelSettings.autoUnloadChipLabel(minutes))
                                    }
                                )
                            }
                        }
                    }
                }

                val isWorking = pipelineStatus.phase == PipelinePhase.LOADING ||
                    pipelineStatus.phase == PipelinePhase.WARMING_UP ||
                    pipelineStatus.phase == PipelinePhase.TRANSCRIBING
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { smartPipeline.initializeAsync(warmUp = true, forceReload = pipelineStatus.isReady) },
                        enabled = !isWorking && !downloadState.isRunning,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = if (pipelineStatus.isReady) Icons.Default.CheckCircle else Icons.Default.Bolt,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            when {
                                isWorking -> "Loading..."
                                settings.enabledModels().isEmpty() && pipelineStatus.isReady -> "Refresh"
                                pipelineStatus.loadedCount == pipelineStatus.enabledCount && pipelineStatus.isReady ->
                                    "Re-warm"
                                else -> "Load"
                            }
                        )
                    }
                    if (pipelineStatus.loadedCount > 0) {
                        OutlinedButton(
                            onClick = { smartPipeline.evictAllModelsAsync(reason = "manual unload from Settings") },
                            enabled = !isWorking
                        ) {
                            Text("Unload")
                        }
                    }
                }
            }
        }

        // 3. Language Selector (Active for Voz+Ear, hint, or Nemotron/Cohere/Whisper manual language; grayed out when Auto is on)
        val languageSelectorEnabled = (!isNemotronSelected || !settings.nemotronAutoLanguage) &&
            (!isCohereSelected || !settings.cohereAutoLanguage) &&
            (!isWhisperSelected || !settings.whisperAutoLanguage)
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant
            )
        ) {
            Column(
                modifier = Modifier
                    .padding(16.dp)
                    .alpha(if (languageSelectorEnabled) 1f else DISABLED_SECTION_ALPHA),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val selectorTitle = if ((activeEngine == SttEngine.VOZ_EAR && settings.earEnabled) ||
                    (isCanarySelected && settings.canaryAutoLanguage) ||
                    (isSttApiSelected && settings.sttApiUseLocalEar)
                ) {
                    "Fallback Language"
                } else {
                    "Language"
                }
                val selectorSubtitle: String? = when {
                    isSttApiSelected && settings.sttApiUseLocalEar -> {
                        val earReady = downloadedStatusMap[DesertAntModel.EAR] == true
                        if (earReady) {
                            "Fallback when Ear is unsure"
                        } else {
                            "Used until Ear (${DesertAntModel.EAR.sizeMb} MB) is downloaded above"
                        }
                    }
                    isSttApiSelected ->
                        "API auto-detects · formatting hint"
                    isNemotronSelected && settings.nemotronAutoLanguage ->
                        "Auto-detected (disable above to pick)"
                    isCohereSelected && settings.cohereAutoLanguage ->
                        "Auto-detected (disable above to pick)"
                    isWhisperSelected && settings.whisperAutoLanguage ->
                        "Auto-detected (disable above to pick)"
                    isParakeetSelected || isParakeetReduxSelected || isParakeetV3Selected || isFluidSpeechSelected ->
                        "Formatting & fallback hint"
                    isCanarySelected && settings.canaryAutoLanguage -> {
                        val earReady = downloadedStatusMap[DesertAntModel.EAR] == true
                        if (earReady) {
                            "Fallback when Ear is unsure"
                        } else {
                            "Used until Ear (${DesertAntModel.EAR.sizeMb} MB) is downloaded above"
                        }
                    }
                    isCanarySelected ->
                        "Spoken language (25 European langs)"
                    else ->
                        null
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = selectorTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    when {
                        isSttApiSelected && settings.sttApiUseLocalEar -> {
                            val earReady = downloadedStatusMap[DesertAntModel.EAR] == true
                            Spacer(modifier = Modifier.width(8.dp))
                            CapabilityBadge(text = if (earReady) "Ear · 25" else "Ear needed")
                        }
                        isSttApiSelected -> {
                            Spacer(modifier = Modifier.width(8.dp))
                            CapabilityBadge(text = "Auto · API")
                        }
                        isNemotronSelected && settings.nemotronAutoLanguage -> {
                            Spacer(modifier = Modifier.width(8.dp))
                            CapabilityBadge(text = "Auto · 40")
                        }
                        isCohereSelected && settings.cohereAutoLanguage -> {
                            Spacer(modifier = Modifier.width(8.dp))
                            CapabilityBadge(text = "Auto · 14")
                        }
                        isWhisperSelected && settings.whisperAutoLanguage -> {
                            Spacer(modifier = Modifier.width(8.dp))
                            CapabilityBadge(text = "Auto · 99")
                        }
                        isParakeetSelected || isParakeetReduxSelected || isParakeetV3Selected || isFluidSpeechSelected -> {
                            Spacer(modifier = Modifier.width(8.dp))
                            CapabilityBadge(text = "Auto · 25")
                        }
                        isCanarySelected && settings.canaryAutoLanguage -> {
                            val earReady = downloadedStatusMap[DesertAntModel.EAR] == true
                            Spacer(modifier = Modifier.width(8.dp))
                            CapabilityBadge(text = if (earReady) "Auto · 25" else "Ear needed")
                        }
                        isCanarySelected -> {
                            Spacer(modifier = Modifier.width(8.dp))
                            CapabilityBadge(text = "25 langs")
                        }
                    }
                }
                if (!selectorSubtitle.isNullOrBlank()) {
                    Text(
                        text = selectorSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (isWhisperSelected) {
                    if (!settings.whisperAutoLanguage) {
                        var whisperLangSheetOpen by remember { mutableStateOf(false) }
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { whisperLangSheetOpen = true },
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = ModelSettings.languageDisplayName(settings.whisperLanguage),
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium
                                )
                                Icon(
                                    imageVector = Icons.Default.ExpandMore,
                                    contentDescription = "Choose Whisper language",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (whisperLangSheetOpen) {
                            WhisperLanguagePickerSheet(
                                selectedLanguage = settings.whisperLanguage,
                                onSelectLanguage = { code ->
                                    whisperLangSheetOpen = false
                                    if (settings.whisperLanguage != code) {
                                        persistAndReload(settings.copy(whisperLanguage = code))
                                    }
                                },
                                onDismiss = { whisperLangSheetOpen = false }
                            )
                        }
                    }
                } else {
                    val availableLanguages = when {
                        isCohereSelected -> ModelSettings.COHERE_SUPPORTED_LANGUAGES
                        isCanarySelected -> ModelSettings.CANARY_SUPPORTED_LANGUAGES
                        else -> Voz.supportedLanguages
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        availableLanguages.forEach { langCode ->
                            val selected = when {
                                isCohereSelected -> settings.cohereLanguage == langCode
                                else -> settings.preferredLanguage == langCode
                            }
                            FilterChip(
                                selected = selected,
                                enabled = languageSelectorEnabled,
                                onClick = {
                                    when {
                                        isCohereSelected -> persistAndReload(settings.copy(cohereLanguage = langCode))
                                        else -> persistAndReload(settings.copy(preferredLanguage = langCode))
                                    }
                                },
                                label = {
                                    Text(ModelSettings.languageDisplayName(langCode))
                                }
                            )
                        }
                    }
                }
            }
        }

        // 4. Text Formatting & AI (Works with BOTH Voz + Ear and Nemotron 3.5 Live)
        val selectedLlm = settings.selectedLlmModel
        val selectedDesertModel = selectedLlm.desertAntModel
        val anyLlmPendingAutoEnable = downloadState.pendingAutoEnableModels.any { it.isLlmModel }
        val isLocalModeSelected = (settings.gemmaEnabled && settings.llmProvider == LlmProviderMode.LOCAL) ||
            anyLlmPendingAutoEnable
        val isCloudModeSelected = settings.gemmaEnabled &&
            settings.llmProvider == LlmProviderMode.OPENAI_API &&
            !anyLlmPendingAutoEnable
        val isAiModeOff = !isLocalModeSelected && !isCloudModeSelected
        val openAiSetupPending = isCloudModeSelected && !settings.isOpenAiApiEnabled
        val isCleanupTaggerLocalSelected = isLocalModeSelected && selectedLlm == LlmModelChoice.CLEANUP_TAGGER_V3_1
        val isS1MiniLocalSelected = isLocalModeSelected && selectedLlm == LlmModelChoice.S1_MINI
        val isCleanup1LocalSelected = isLocalModeSelected && selectedLlm == LlmModelChoice.CLEANUP_1
        var aiSectionExpanded by rememberSaveable { mutableStateOf(openAiSetupPending) }
        var llmModelSheetExpanded by remember { mutableStateOf(false) }
        var styleDropdownExpanded by remember { mutableStateOf(false) }
        var advancedOptionsExpanded by rememberSaveable { mutableStateOf(false) }
        val isSelectedLlmDownloaded = downloadedStatusMap[selectedDesertModel] == true
        val localDownloadActive = downloadState.activeModel == selectedDesertModel &&
            (downloadState.isRunning || downloadState.isPaused)

        val headerBadgeText = when {
            anyLlmPendingAutoEnable && localDownloadActive -> "Downloading..."
            anyLlmPendingAutoEnable -> "Pending"
            isLocalModeSelected && !isSelectedLlmDownloaded -> "Not downloaded"
            else -> settings.aiSectionSummaryLabel
        }
        val isAiActive = settings.isAiPostProcessingActive

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant
            )
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { aiSectionExpanded = !aiSectionExpanded }
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        tint = if (isAiActive) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(20.dp)
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "AI Formatting",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (!aiSectionExpanded) {
                            Text(
                                text = "Cleans dictated text",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = when {
                                isAiActive || anyLlmPendingAutoEnable -> MaterialTheme.colorScheme.primaryContainer
                                isCloudModeSelected || isLocalModeSelected -> MaterialTheme.colorScheme.secondaryContainer
                                else -> MaterialTheme.colorScheme.surface
                            },
                            modifier = Modifier.padding(top = 2.dp)
                        ) {
                            Text(
                                text = headerBadgeText,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = when {
                                    isAiActive || anyLlmPendingAutoEnable -> MaterialTheme.colorScheme.onPrimaryContainer
                                    isCloudModeSelected || isLocalModeSelected -> MaterialTheme.colorScheme.onSecondaryContainer
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                    Icon(
                        imageVector = if (aiSectionExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = if (aiSectionExpanded) "Collapse Text Formatting & AI" else "Expand Text Formatting & AI",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                AnimatedVisibility(visible = aiSectionExpanded) {
                    Column(
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // 1. 3-option AI Mode picker (Off | Local AI | Cloud API) — selection never auto-downloads
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AiFormatterModeCard(
                                title = "Off",
                                subtitle = "None",
                                selected = isAiModeOff,
                                icon = Icons.Default.Close,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    ModelDownloadManager.cancelAllLlmAutoEnables()
                                    if (settings.gemmaEnabled) {
                                        persistAndReload(settings.copy(gemmaEnabled = false))
                                    }
                                }
                            )
                            AiFormatterModeCard(
                                title = "Local AI",
                                subtitle = selectedLlm.shortLabel,
                                selected = isLocalModeSelected,
                                icon = Icons.Default.Memory,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    ModelDownloadManager.cancelAllLlmAutoEnables()
                                    persistAndReload(
                                        settings.copy(
                                            gemmaEnabled = true,
                                            llmProvider = LlmProviderMode.LOCAL
                                        )
                                    )
                                }
                            )
                            AiFormatterModeCard(
                                title = "Cloud API",
                                subtitle = "API",
                                selected = isCloudModeSelected,
                                icon = Icons.Default.Cloud,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    ModelDownloadManager.cancelAllLlmAutoEnables()
                                    persistAndReload(
                                        settings.copy(
                                            gemmaEnabled = true,
                                            llmProvider = LlmProviderMode.OPENAI_API
                                        )
                                    )
                                }
                            )
                        }

                        // 2. Active Mode Status / Local Model Picker / Endpoint Config
                        when {
                            isAiModeOff -> Unit
                            isLocalModeSelected -> {
                                // Local AI Model picker sheet (CleanupTagger V3.1 [Default] | S1-mini | Cleanup 1 | Gemma 4 E2B) — selection never auto-downloads
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    val activeGemmaBackend = pipelineStatus.activeGemmaBackendLabel
                                    val activeLlmSizeLabel = selectedLlm.displaySizeLabel
                                    val selectedLlmTitle = when (selectedLlm) {
                                        LlmModelChoice.CLEANUP_1 -> "Spokenly Cleanup 1"
                                        else -> selectedLlm.title
                                    }
                                    val selectedLlmSubtitle = buildString {
                                        append(activeLlmSizeLabel)
                                        when (selectedLlm) {
                                            LlmModelChoice.CLEANUP_TAGGER_V3_1 -> append(" · by Anomaly")
                                            LlmModelChoice.S1_MINI -> append(" · by Superwhisper")
                                            LlmModelChoice.CLEANUP_1 -> append(" · by Spokenly")
                                            LlmModelChoice.GEMMA_4_E2B -> append(" · Multilingual")
                                        }
                                        if (!activeGemmaBackend.isNullOrBlank()) {
                                            append(" · $activeGemmaBackend")
                                        }
                                    }
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable { llmModelSheetExpanded = true },
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.surface,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 14.dp, vertical = 12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Column(
                                                modifier = Modifier.weight(1f),
                                                verticalArrangement = Arrangement.spacedBy(2.dp)
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Text(
                                                        text = selectedLlmTitle,
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        fontWeight = FontWeight.SemiBold,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    CapabilityBadge(
                                                        text = selectedLlm.badgeLabel,
                                                        emphasized = true
                                                    )
                                                }
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                ) {
                                                    if (isSelectedLlmDownloaded) {
                                                        Icon(
                                                            imageVector = Icons.Default.CheckCircle,
                                                            contentDescription = "Downloaded",
                                                            tint = statusGreenText(),
                                                            modifier = Modifier.size(13.dp)
                                                        )
                                                    }
                                                    Text(
                                                        text = selectedLlmSubtitle,
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                            Icon(
                                                imageVector = Icons.Default.ArrowDropDown,
                                                contentDescription = "Choose local AI model",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }

                                    if (llmModelSheetExpanded) {
                                        LocalAiModelPickerSheet(
                                            selectedLlm = selectedLlm,
                                            downloadedStatusMap = downloadedStatusMap,
                                            onSelectLlm = { choice ->
                                                llmModelSheetExpanded = false
                                                ModelDownloadManager.cancelAllLlmAutoEnables()
                                                if (settings.selectedLlmModel != choice ||
                                                    !settings.gemmaEnabled ||
                                                    settings.llmProvider != LlmProviderMode.LOCAL
                                                ) {
                                                    val nextDisableThinking = if (choice != settings.selectedLlmModel) {
                                                        choice.defaultDisableThinking
                                                    } else {
                                                        settings.gemmaDisableThinking
                                                    }
                                                    persistAndReload(
                                                        settings.copy(
                                                            gemmaEnabled = true,
                                                            llmProvider = LlmProviderMode.LOCAL,
                                                            selectedLlmModel = choice,
                                                            gemmaDisableThinking = nextDisableThinking
                                                        )
                                                    )
                                                }
                                            },
                                            onDismiss = { llmModelSheetExpanded = false }
                                        )
                                    }
                                }

                                if (localDownloadActive) {
                                    ModelDownloadProgressSection(
                                        activeDownloadState = downloadState,
                                        onPause = { ModelDownloadManager.pauseDownloads() },
                                        onResume = { handleOptionalToggle(selectedDesertModel, true) }
                                    )
                                } else if (!isSelectedLlmDownloaded) {
                                    val downloadLabel = "Download ${selectedLlm.title} (${selectedLlm.displaySizeLabel})"
                                    OutlinedButton(
                                        onClick = { handleOptionalToggle(selectedDesertModel, true) },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.CloudDownload,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(downloadLabel)
                                    }
                                }
                                if (downloadState.errorMessage != null &&
                                    downloadState.activeModel == selectedDesertModel
                                ) {
                                    Text(
                                        text = downloadState.errorMessage ?: "",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                    Button(
                                        onClick = { handleOptionalToggle(selectedDesertModel, true) },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.PlayArrow,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Resume")
                                    }
                                }

                                // Qualcomm Hexagon HTP NPU status for llama.cpp (S1-mini & Cleanup 1)
                                if (selectedLlm.runtimeBackend == LlmRuntimeBackend.LLAMA_CPP) {
                                    Surface(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(10.dp),
                                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            val npuProfile = remember { NpuHardwareManager.detectHardwareProfile() }
                                            val hexagonEnabled = npuProfile.vendor == NpuVendor.QUALCOMM_HEXAGON
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = "On-Device NPU",
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                                CapabilityBadge(
                                                    text = if (hexagonEnabled) "Hexagon HTP" else "CPU Only",
                                                    emphasized = hexagonEnabled
                                                )
                                            }
                                            Text(
                                                text = if (hexagonEnabled) {
                                                    "Runs GGUF Q8_0 directly on Qualcomm Hexagon HTP (no compile needed)."
                                                } else {
                                                    "Hexagon HTP activates automatically on supported Snapdragon devices."
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }

                                val localAiAotTarget = remember(
                                    selectedLlm,
                                    isSelectedLlmDownloaded,
                                    storageRefreshTick,
                                    storageVersion,
                                    aotRefreshTick
                                ) {
                                    OnDeviceAotCompiler.resolveLocalAiTarget(context, selectedLlm, settings)
                                }
                                if (localAiAotTarget != null && isSelectedLlmDownloaded) {
                                    OnDeviceAotCompileCard(
                                        target = localAiAotTarget,
                                        isModelDownloaded = true,
                                        compileSession = aotCompileSession,
                                        refreshTick = aotRefreshTick + storageRefreshTick + storageVersion,
                                        smartPipeline = smartPipeline,
                                        onStateChanged = {
                                            aotRefreshTick++
                                            smartPipeline.reloadSettingsAsync(ModelSettings.load(context))
                                        }
                                    )
                                }
                            }
                            else -> {
                                key("openai_llm_endpoint") {
                                    RemoteEndpointFieldsBlock(
                                        baseUrl = settings.openAiBaseUrl,
                                        apiKey = settings.openAiApiKey,
                                        model = settings.openAiModel,
                                        timeoutSeconds = settings.openAiTimeoutSeconds,
                                        presets = OpenAiCompatibleClient.PRESETS.asCompat(),
                                        urlPlaceholder = "https://api.openai.com/v1",
                                        modelPlaceholder = "gpt-4o-mini",
                                        urlSupportingDefault = "Base URL or /chat/completions",
                                        resolveEndpointPreview = OpenAiCompatibleClient::resolveChatCompletionsUrl,
                                        includeAudioModelsInFetch = false,
                                        timeoutOptions = listOf(10, 20, 30, 45),
                                        testButtonLabel = "Test",
                                        testingButtonLabel = "Testing...",
                                        onFieldsCommit = { url, key, model ->
                                            persistAndReload(
                                                settings.copy(
                                                    llmProvider = LlmProviderMode.OPENAI_API,
                                                    gemmaEnabled = true,
                                                    openAiBaseUrl = url,
                                                    openAiApiKey = key,
                                                    openAiModel = model
                                                )
                                            )
                                        },
                                        onTimeoutChange = { seconds ->
                                            persistAndReload(
                                                settings.copy(
                                                    llmProvider = LlmProviderMode.OPENAI_API,
                                                    openAiTimeoutSeconds = seconds
                                                )
                                            )
                                        },
                                        onTestConnection = { url, key, model, timeout ->
                                            OpenAiCompatibleClient.testConnection(
                                                baseUrl = url,
                                                apiKey = key,
                                                model = model,
                                                timeoutSeconds = timeout,
                                                thinkingEffort = settings.openAiThinkingEffort,
                                                customReasoningEffort = settings.openAiCustomReasoningEffort
                                            )
                                        },
                                        footerTip = if (activeEngine == SttEngine.STT_API) {
                                            "Only text is sent to this endpoint."
                                        } else {
                                            "Audio stays local; only text is sent."
                                        }
                                    )
                                }
                            }
                        }

                        // 3. Formatting Controls (S1-mini control tags, Cleanup 1 tone, OR Gemma/Cloud Formatting Style dropdown)
                        if (isS1MiniLocalSelected) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                ModelSettingChipGroup(
                                    label = "Styling",
                                    items = S1MiniStyling.entries,
                                    selected = settings.s1MiniStyling,
                                    labelOf = { it.label },
                                    onSelect = { styling ->
                                        if (settings.s1MiniStyling != styling) {
                                            persistAndReload(settings.copy(s1MiniStyling = styling))
                                        }
                                    }
                                )
                                ModelSettingChipGroup(
                                    label = "Structure",
                                    items = S1MiniStructure.entries,
                                    selected = settings.s1MiniStructure,
                                    labelOf = { it.label },
                                    onSelect = { structure ->
                                        if (settings.s1MiniStructure != structure) {
                                            persistAndReload(settings.copy(s1MiniStructure = structure))
                                        }
                                    }
                                )
                                ModelSettingChipGroup(
                                    label = "Context",
                                    items = S1MiniContextMode.entries,
                                    selected = settings.s1MiniContextMode,
                                    labelOf = { it.label },
                                    onSelect = { contextMode ->
                                        if (settings.s1MiniContextMode != contextMode) {
                                            persistAndReload(settings.copy(s1MiniContextMode = contextMode))
                                        }
                                    }
                                )
                                if (settings.s1MiniContextMode == S1MiniContextMode.AUTO) {
                                    Text(
                                        text = "Auto uses Email in mail apps.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        } else if (isCleanup1LocalSelected) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                ModelSettingChipGroup(
                                    label = "Tone",
                                    items = Cleanup1Tone.entries,
                                    selected = settings.cleanup1Tone,
                                    labelOf = { it.label },
                                    onSelect = { tone ->
                                        if (settings.cleanup1Tone != tone) {
                                            persistAndReload(settings.copy(cleanup1Tone = tone))
                                        }
                                    }
                                )
                                if (settings.cleanup1Tone == Cleanup1Tone.AUTO) {
                                    Text(
                                        text = "Auto matches text before cursor.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        } else if (isCleanupTaggerLocalSelected) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                ModelSettingChipGroup(
                                    label = "Style",
                                    items = CleanupTaggerStyle.entries,
                                    selected = settings.cleanupTaggerStyle,
                                    labelOf = { it.label },
                                    onSelect = { style ->
                                        if (settings.cleanupTaggerStyle != style) {
                                            persistAndReload(settings.copy(cleanupTaggerStyle = style))
                                        }
                                    }
                                )
                                Text(
                                    text = "${settings.cleanupTaggerStyle.summary} · Anomaly (MIT)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else if (!isAiModeOff) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = "Style",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Box(modifier = Modifier.fillMaxWidth()) {
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable { styleDropdownExpanded = true },
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.surface,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 14.dp, vertical = 12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Column(
                                                modifier = Modifier.weight(1f),
                                                verticalArrangement = Arrangement.spacedBy(2.dp)
                                            ) {
                                                Text(
                                                    text = settings.gemmaPromptPreset.title,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = settings.gemmaPromptPreset.subtitle,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            Icon(
                                                imageVector = Icons.Default.ArrowDropDown,
                                                contentDescription = "Choose formatting style",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }

                                    DropdownMenu(
                                        expanded = styleDropdownExpanded,
                                        onDismissRequest = { styleDropdownExpanded = false },
                                        modifier = Modifier.fillMaxWidth(0.86f)
                                    ) {
                                        GemmaPromptPreset.entries.forEach { preset ->
                                            val selected = settings.gemmaPromptPreset == preset
                                            DropdownMenuItem(
                                                text = {
                                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                        Text(
                                                            text = preset.title,
                                                            style = MaterialTheme.typography.bodyMedium,
                                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                                        )
                                                        Text(
                                                            text = preset.subtitle,
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                    }
                                                },
                                                trailingIcon = {
                                                    if (selected) {
                                                        Icon(
                                                            imageVector = Icons.Default.CheckCircle,
                                                            contentDescription = "Selected",
                                                            tint = MaterialTheme.colorScheme.primary,
                                                            modifier = Modifier.size(18.dp)
                                                        )
                                                    }
                                                },
                                                onClick = {
                                                    styleDropdownExpanded = false
                                                    if (!selected) {
                                                        persistAndReload(settings.copy(gemmaPromptPreset = preset))
                                                    }
                                                }
                                            )
                                        }
                                    }
                                }

                                if (settings.gemmaPromptPreset == GemmaPromptPreset.CUSTOM) {
                                    val customPromptMode = if (isCloudModeSelected) {
                                        LlmProviderMode.OPENAI_API
                                    } else {
                                        LlmProviderMode.LOCAL
                                    }
                                    OutlinedTextField(
                                        value = customPromptDraft,
                                        onValueChange = { updatedText ->
                                            customPromptDraft = updatedText
                                        },
                                        label = { Text("Custom Prompt") },
                                        placeholder = {
                                            Text(
                                                GemmaPromptPreset.CUSTOM.promptForProvider(
                                                    provider = customPromptMode,
                                                    llmChoice = selectedLlm
                                                )
                                            )
                                        },
                                        minLines = 3,
                                        maxLines = 8,
                                        modifier = Modifier.fillMaxWidth()
                                    )

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (customPromptDraft.isBlank()) {
                                            Text(
                                                text = "Blank uses default.",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.weight(1f)
                                            )
                                        } else {
                                            Spacer(modifier = Modifier.weight(1f))
                                        }
                                        if (customPromptDraft.isNotBlank()) {
                                            Spacer(modifier = Modifier.width(8.dp))
                                            OutlinedButton(
                                                onClick = {
                                                    customPromptDraft = ""
                                                    persistAndReload(settings.copy(gemmaCustomPrompt = ""))
                                                }
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.RestartAlt,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("Reset")
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // 4. Collapsible Advanced AI Options Drawer (keeps primary view clean & scannable)
                        if (!isAiModeOff) {
                            HorizontalDivider()

                            val advancedSummary = when {
                                isCloudModeSelected ->
                                    "Reasoning: ${settings.openAiThinkingEffort.title} · Chunks: ${if (settings.openAiChunkingEnabled) "On" else "Off"}"
                                isCleanupTaggerLocalSelected ->
                                    "Benchmark"
                                isS1MiniLocalSelected || isCleanup1LocalSelected ->
                                    "Chunks: ${if (settings.localLlmChunkingEnabled) "On" else "Off"} · Prompt · Benchmark"
                                else -> {
                                    val thinkSummary = if (settings.gemmaDisableThinking) {
                                        "Off"
                                    } else {
                                        settings.localThinkingEffort.title
                                    }
                                    "Think: $thinkSummary · Chunks: ${if (settings.localLlmChunkingEnabled) "On" else "Off"}"
                                }
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { advancedOptionsExpanded = !advancedOptionsExpanded }
                                    .padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 8.dp)
                                ) {
                                    Text(
                                        text = "Advanced",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = advancedSummary,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Icon(
                                    imageVector = if (advancedOptionsExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                    contentDescription = if (advancedOptionsExpanded) "Collapse advanced AI options" else "Expand advanced AI options",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            AnimatedVisibility(visible = advancedOptionsExpanded) {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    if (isLocalModeSelected) {
                                        if (!isS1MiniLocalSelected && !isCleanup1LocalSelected && !isCleanupTaggerLocalSelected) {
                                            val activeThinkingSupported = selectedLlm.supportsThinking
                                            SettingToggleRow(
                                                title = "Disable thinking",
                                                subtitle = "Faster, skips reasoning",
                                                checked = if (activeThinkingSupported) settings.gemmaDisableThinking else true,
                                                enabled = activeThinkingSupported,
                                                onCheckedChange = { disableThinking ->
                                                    if (activeThinkingSupported) {
                                                        persistAndReload(settings.copy(gemmaDisableThinking = disableThinking))
                                                    }
                                                }
                                            )

                                            if (activeThinkingSupported) {
                                                SettingToggleRow(
                                                    title = "Adaptive thinking",
                                                    subtitle = "Only on complex edits",
                                                    checked = settings.gemmaAdaptiveThinking && !settings.gemmaDisableThinking,
                                                    enabled = !settings.gemmaDisableThinking,
                                                    onCheckedChange = { adaptive ->
                                                        persistAndReload(settings.copy(gemmaAdaptiveThinking = adaptive))
                                                    }
                                                )

                                                if (!settings.gemmaDisableThinking) {
                                                    ThinkingEffortDropdown(
                                                        title = "Thinking effort",
                                                        subtitle = null,
                                                        options = LlmThinkingEffort.LOCAL_OPTIONS,
                                                        selected = settings.localThinkingEffort,
                                                        onSelect = { effort ->
                                                            persistAndReload(settings.copy(localThinkingEffort = effort))
                                                        }
                                                    )
                                                }
                                            }
                                        }

                                        if (!isCleanupTaggerLocalSelected) {
                                            SettingToggleRow(
                                                title = "Chunk long text",
                                                subtitle = null,
                                                checked = settings.localLlmChunkingEnabled,
                                                onCheckedChange = { chunking ->
                                                    persistAndReload(settings.copy(localLlmChunkingEnabled = chunking))
                                                }
                                            )
                                        }
                                    } else {
                                        ThinkingEffortDropdown(
                                            title = "Reasoning effort",
                                            subtitle = null,
                                            options = LlmThinkingEffort.API_OPTIONS,
                                            selected = settings.openAiThinkingEffort,
                                            allowCustom = true,
                                            customValue = settings.openAiCustomReasoningEffort,
                                            showApiBadges = true,
                                            onSelect = { effort ->
                                                persistAndReload(settings.copy(openAiThinkingEffort = effort))
                                            },
                                            onCustomValueChange = { custom ->
                                                persistAndReload(
                                                    settings.copy(
                                                        openAiThinkingEffort = LlmThinkingEffort.CUSTOM,
                                                        openAiCustomReasoningEffort = custom
                                                    )
                                                )
                                            }
                                        )

                                        SettingToggleRow(
                                            title = "Chunk long text",
                                            subtitle = null,
                                            checked = settings.openAiChunkingEnabled,
                                            onCheckedChange = { chunking ->
                                                persistAndReload(settings.copy(openAiChunkingEnabled = chunking))
                                            }
                                        )
                                    }

                                    if (isS1MiniLocalSelected) {
                                        var s1PromptExpanded by rememberSaveable { mutableStateOf(false) }
                                        val activeS1ControlLine = GemmaTextProcessor.buildS1MiniControlLine(
                                            styling = settings.s1MiniStyling,
                                            structure = settings.s1MiniStructure,
                                            contextMode = settings.s1MiniContextMode
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Column(modifier = Modifier.fillMaxWidth()) {
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clickable { s1PromptExpanded = !s1PromptExpanded }
                                                        .padding(12.dp),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Column(
                                                        modifier = Modifier
                                                            .weight(1f)
                                                            .padding(end = 8.dp)
                                                    ) {
                                                        Text(
                                                            text = "Prompt (S1-mini)",
                                                            style = MaterialTheme.typography.labelMedium,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = MaterialTheme.colorScheme.primary
                                                        )
                                                        if (!s1PromptExpanded) {
                                                            Text(
                                                                text = activeS1ControlLine,
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                        }
                                                    }
                                                    Icon(
                                                        imageVector = if (s1PromptExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                                        contentDescription = if (s1PromptExpanded) "Collapse prompt" else "Expand prompt",
                                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                                AnimatedVisibility(visible = s1PromptExpanded) {
                                                    Column(
                                                        modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        Text(
                                                            text = activeS1ControlLine,
                                                            style = MaterialTheme.typography.labelSmall,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = MaterialTheme.colorScheme.onSurface
                                                        )
                                                        Text(
                                                            text = GemmaTextProcessor.S1_MINI_SYSTEM_PROMPT,
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    } else if (isCleanup1LocalSelected) {
                                        var cleanup1PromptExpanded by rememberSaveable { mutableStateOf(false) }
                                        val sampleCleanup1Prompt = GemmaTextProcessor.buildCleanup1Prompt(
                                            transcript = "um wait let us meet tomorrow at three pm",
                                            tone = settings.cleanup1Tone,
                                            fieldContext = FlowFieldContext(
                                                textBeforeCursor = "Hey Sam, "
                                            )
                                        ).trimEnd()
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Column(modifier = Modifier.fillMaxWidth()) {
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clickable { cleanup1PromptExpanded = !cleanup1PromptExpanded }
                                                        .padding(12.dp),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Column(
                                                        modifier = Modifier
                                                            .weight(1f)
                                                            .padding(end = 8.dp)
                                                    ) {
                                                        Text(
                                                            text = "Prompt (Cleanup 1)",
                                                            style = MaterialTheme.typography.labelMedium,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = MaterialTheme.colorScheme.primary
                                                        )
                                                        if (!cleanup1PromptExpanded) {
                                                            Text(
                                                                text = settings.cleanup1Tone.controlValue?.let { "tone: $it · text: ... · out:" }
                                                                    ?: "before: ... · text: ... · out:",
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                        }
                                                    }
                                                    Icon(
                                                        imageVector = if (cleanup1PromptExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                                        contentDescription = if (cleanup1PromptExpanded) "Collapse prompt" else "Expand prompt",
                                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                                AnimatedVisibility(visible = cleanup1PromptExpanded) {
                                                    Column(
                                                        modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        Text(
                                                            text = sampleCleanup1Prompt,
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    } else if (settings.gemmaPromptPreset != GemmaPromptPreset.CUSTOM) {
                                        val activeModeForPrompt = if (isCloudModeSelected) {
                                            LlmProviderMode.OPENAI_API
                                        } else {
                                            LlmProviderMode.LOCAL
                                        }
                                        val activeOptimizedPrompt = settings.gemmaPromptPreset.promptForProvider(
                                            provider = activeModeForPrompt,
                                            llmChoice = selectedLlm
                                        )
                                        var instructionPreviewExpanded by rememberSaveable { mutableStateOf(false) }
                                        val instructionHeaderTitle = "Prompt (${settings.gemmaPromptPreset.shortLabel})"
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Column(modifier = Modifier.fillMaxWidth()) {
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clickable { instructionPreviewExpanded = !instructionPreviewExpanded }
                                                        .padding(12.dp),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Column(
                                                        modifier = Modifier
                                                            .weight(1f)
                                                            .padding(end = 8.dp)
                                                    ) {
                                                        Text(
                                                            text = instructionHeaderTitle,
                                                            style = MaterialTheme.typography.labelMedium,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = MaterialTheme.colorScheme.primary
                                                        )
                                                        if (!instructionPreviewExpanded) {
                                                            Text(
                                                                text = "Tap to view",
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                                            )
                                                        }
                                                    }
                                                    Icon(
                                                        imageVector = if (instructionPreviewExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                                        contentDescription = if (instructionPreviewExpanded) "Collapse system prompt" else "Expand system prompt",
                                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                                AnimatedVisibility(visible = instructionPreviewExpanded) {
                                                    Column(
                                                        modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                                    ) {
                                                        Text(
                                                            text = activeOptimizedPrompt,
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                        OutlinedButton(
                                                            onClick = {
                                                                customPromptDraft = activeOptimizedPrompt
                                                                persistAndReload(
                                                                    settings.copy(
                                                                        gemmaPromptPreset = GemmaPromptPreset.CUSTOM,
                                                                        gemmaCustomPrompt = activeOptimizedPrompt
                                                                    )
                                                                )
                                                            },
                                                            modifier = Modifier.fillMaxWidth()
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Default.ContentCopy,
                                                                contentDescription = null,
                                                                modifier = Modifier.size(16.dp)
                                                            )
                                                            Spacer(modifier = Modifier.width(6.dp))
                                                            Text("Edit as Custom")
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    if (isLocalModeSelected && isSelectedLlmDownloaded) {
                                        HorizontalDivider()
                                        LlmSpeedBenchmarkSection(
                                            selectedLlm = selectedLlm,
                                            smartPipeline = smartPipeline,
                                            isPipelineBusy = pipelineStatus.phase == PipelinePhase.TRANSCRIBING || downloadState.isRunning
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 5. Custom Vocabulary Editor (Supported by Voz and by AI Formatting under Nemotron)
        val vocabEnabled = !isNemotronSelected || settings.isAiPostProcessingActive
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant
            )
        ) {
            Column(
                modifier = Modifier
                    .padding(16.dp)
                    .alpha(if (vocabEnabled) 1f else DISABLED_SECTION_ALPHA),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Vocabulary",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    if (isNemotronSelected) {
                        Spacer(modifier = Modifier.width(8.dp))
                        CapabilityBadge(
                            text = if (settings.isAiPostProcessingActive) "AI" else "Needs AI"
                        )
                    }
                }
                Text(
                    text = when {
                        !isNemotronSelected ->
                            "Names, jargon & acronyms"
                        settings.isAiPostProcessingActive ->
                            "Applied via ${if (settings.isOpenAiApiEnabled) settings.openAiModel.trim() else settings.selectedLlmModel.shortLabel}"
                        else ->
                            "Requires AI Formatting"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = newVocabInput,
                        onValueChange = { newVocabInput = it },
                        label = { Text("Add word") },
                        singleLine = true,
                        enabled = vocabEnabled,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            val trimmed = newVocabInput.trim()
                            if (trimmed.isNotEmpty() && trimmed !in settings.customVocabulary) {
                                val updatedVocab = settings.customVocabulary + trimmed
                                newVocabInput = ""
                                persistAndReload(settings.copy(customVocabulary = updatedVocab))
                            } else {
                                newVocabInput = ""
                            }
                        },
                        enabled = vocabEnabled && newVocabInput.trim().isNotEmpty()
                    ) {
                        Text("Add")
                    }
                }

                if (settings.customVocabulary.isNotEmpty()) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        settings.customVocabulary.forEach { term ->
                            InputChip(
                                selected = false,
                                enabled = vocabEnabled,
                                onClick = {
                                    val updatedVocab = settings.customVocabulary.filterNot { it == term }
                                    persistAndReload(settings.copy(customVocabulary = updatedVocab))
                                },
                                label = { Text(term) },
                                trailingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Remove $term",
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            )
                        }
                    }
                }
            }
        }

        // 7. Storage Management Section (Always active — active engine models listed first)
        var notDownloadedExpanded by rememberSaveable { mutableStateOf(false) }
        val activePunctStorageModel = settings.selectedPunctModel.desertAntModel
        val otherPunctStorageModel = if (activePunctStorageModel == DesertAntModel.PUNCT) {
            DesertAntModel.MINILM_V2
        } else {
            DesertAntModel.PUNCT
        }
        val activeLlmStorageModel = settings.selectedLlmModel.desertAntModel
        val otherLlmStorageModels = LlmModelChoice.entries
            .map { it.desertAntModel }
            .filter { it != activeLlmStorageModel }
        val storageModels = buildList {
            activeEngine.desertAntModel?.let { add(it) }
            if (activeEngine == SttEngine.VOZ_EAR || (activeEngine == SttEngine.STT_API && settings.sttApiUseLocalEar)) {
                add(DesertAntModel.EAR)
            }
            add(activePunctStorageModel)
            add(otherPunctStorageModel)
            add(activeLlmStorageModel)
            addAll(otherLlmStorageModels)
            DesertAntModel.entries.forEach { candidate ->
                if (candidate !in this) {
                    add(candidate)
                }
            }
        }
        val cachedOrPartialChunks = NemotronChunkSize.entries.filter { chunk ->
            (nemotronChunkBytesMap[chunk] ?: 0L) > 0L
        }
        val rawCachedOrPartialParakeetVariants = ParakeetUltraVariant.entries.filter { variant ->
            (parakeetVariantBytesMap[variant] ?: 0L) > 0L
        }
        val cachedOrPartialParakeetVariants = if (activeParakeetAotSoc == null) {
            val keepAlias = if (settings.parakeetUltraModeEnabled && settings.parakeetUltraVariant == ParakeetUltraVariant.LITERT_NPU) {
                ParakeetUltraVariant.LITERT_NPU
            } else {
                ParakeetUltraVariant.LITERT_FP16
            }
            val dropAlias = if (keepAlias == ParakeetUltraVariant.LITERT_NPU) {
                ParakeetUltraVariant.LITERT_FP16
            } else {
                ParakeetUltraVariant.LITERT_NPU
            }
            if (keepAlias in rawCachedOrPartialParakeetVariants && dropAlias in rawCachedOrPartialParakeetVariants) {
                rawCachedOrPartialParakeetVariants.filter { it != dropAlias }
            } else {
                rawCachedOrPartialParakeetVariants
            }
        } else {
            rawCachedOrPartialParakeetVariants
        }
        val cachedOrPartialCohereVariants = CohereTranscribeVariant.entries.filter { variant ->
            (cohereVariantBytesMap[variant] ?: 0L) > 0L
        }
        val rawCachedOrPartialParakeetV3Variants = ParakeetV3Variant.entries.filter { variant ->
            (parakeetV3VariantBytesMap[variant] ?: 0L) > 0L
        }
        val cachedOrPartialParakeetV3Variants = if (activeParakeetV3AotSoc == null) {
            val keepAlias = if (isParakeetV3Selected && settings.parakeetV3Variant == ParakeetV3Variant.LITERT_NPU) {
                ParakeetV3Variant.LITERT_NPU
            } else {
                ParakeetV3Variant.LITERT_INT8
            }
            val dropAlias = if (keepAlias == ParakeetV3Variant.LITERT_NPU) {
                ParakeetV3Variant.LITERT_INT8
            } else {
                ParakeetV3Variant.LITERT_NPU
            }
            if (keepAlias in rawCachedOrPartialParakeetV3Variants && dropAlias in rawCachedOrPartialParakeetV3Variants) {
                rawCachedOrPartialParakeetV3Variants.filter { it != dropAlias }
            } else {
                rawCachedOrPartialParakeetV3Variants
            }
        } else {
            rawCachedOrPartialParakeetV3Variants
        }
        val cachedOrPartialFluidVariants = FluidSpeechProVariant.entries.filter { variant ->
            (fluidSpeechVariantBytesMap[variant] ?: 0L) > 0L
        }
        val cachedOrPartialWhisperByFamily = WhisperModelFamily.entries.associateWith { wf ->
            wf.supportedVariants().filter { variant ->
                (whisperVariantBytesMap[wf to variant] ?: 0L) > 0L
            }
        }
        val onDiskModels = storageModels.filter { model ->
            downloadedStatusMap[model] == true || (diskBytesMap[model] ?: 0L) > 0L
        }
        val notOnDiskModels = storageModels.filter { it !in onDiskModels }
        val orphanedPartialModels = onDiskModels.filter { model ->
            val hasBytes = (diskBytesMap[model] ?: 0L) > 0L
            val wf = WhisperModelFamily.entries.firstOrNull { it.desertAntModel == model }
            hasBytes && when {
                model == DesertAntModel.NEMOTRON_3_5_INT8 -> cachedOrPartialChunks.isEmpty()
                model == DesertAntModel.PARAKEET_ULTRA -> cachedOrPartialParakeetVariants.isEmpty()
                model == DesertAntModel.COHERE_TRANSCRIBE_2_NANO -> cachedOrPartialCohereVariants.isEmpty()
                model == DesertAntModel.PARAKEET_V3 -> cachedOrPartialParakeetV3Variants.isEmpty()
                model == DesertAntModel.FLUID_SPEECH_PRO -> cachedOrPartialFluidVariants.isEmpty()
                wf != null -> cachedOrPartialWhisperByFamily[wf].orEmpty().isEmpty()
                else -> false
            }
        }.toSet()
        val unusedModelsOnDisk = DesertAntModel.entries.filter { model ->
            val onDisk = downloadedStatusMap[model] == true || (diskBytesMap[model] ?: 0L) > 0L
            onDisk && (settings.canDeleteModel(model) || model in orphanedPartialModels)
        }
        val cachedOrPartialVozVariants = VozVariant.entries.filter { variant ->
            (vozVariantBytesMap[variant] ?: 0L) > 0L
        }
        val unusedVozVariantsOnDisk = if (DesertAntModel.VOZ in unusedModelsOnDisk) {
            emptyList()
        } else {
            cachedOrPartialVozVariants.filter { settings.canDeleteVozVariant(it) }
        }
        val unusedNemotronChunksOnDisk = if (DesertAntModel.NEMOTRON_3_5_INT8 in unusedModelsOnDisk) {
            emptyList()
        } else {
            cachedOrPartialChunks.filter { settings.canDeleteNemotronChunk(it) }
        }
        val unusedParakeetVariantsOnDisk = if (DesertAntModel.PARAKEET_ULTRA in unusedModelsOnDisk) {
            emptyList()
        } else {
            cachedOrPartialParakeetVariants.filter { settings.canDeleteParakeetVariant(it, activeParakeetAotSoc) }
        }
        val unusedCohereVariantsOnDisk = if (DesertAntModel.COHERE_TRANSCRIBE_2_NANO in unusedModelsOnDisk) {
            emptyList()
        } else {
            cachedOrPartialCohereVariants.filter { settings.canDeleteCohereVariant(it) }
        }
        val unusedParakeetV3VariantsOnDisk = if (DesertAntModel.PARAKEET_V3 in unusedModelsOnDisk) {
            emptyList()
        } else {
            cachedOrPartialParakeetV3Variants.filter { settings.canDeleteParakeetV3Variant(it, activeParakeetV3AotSoc) }
        }
        val unusedFluidVariantsOnDisk = if (DesertAntModel.FLUID_SPEECH_PRO in unusedModelsOnDisk) {
            emptyList()
        } else {
            cachedOrPartialFluidVariants.filter { settings.canDeleteFluidSpeechProVariant(it) }
        }
        val unusedWhisperVariantsOnDisk = WhisperModelFamily.entries.flatMap { wf ->
            if (wf.desertAntModel in unusedModelsOnDisk) {
                emptyList()
            } else {
                cachedOrPartialWhisperByFamily[wf].orEmpty()
                    .filter { settings.canDeleteWhisperVariant(wf, it) }
                    .map { wf to it }
            }
        }
        val unusedVariantBytesByModel = buildMap<DesertAntModel, Long> {
            put(DesertAntModel.VOZ, unusedVozDiskBytes)
            put(
                DesertAntModel.NEMOTRON_3_5_INT8,
                unusedNemotronChunksOnDisk.sumOf { nemotronChunkBytesMap[it] ?: 0L }
            )
            put(
                DesertAntModel.PARAKEET_ULTRA,
                unusedParakeetDiskBytes
            )
            put(
                DesertAntModel.COHERE_TRANSCRIBE_2_NANO,
                unusedCohereVariantsOnDisk.sumOf { cohereVariantBytesMap[it] ?: 0L }
            )
            put(
                DesertAntModel.PARAKEET_V3,
                unusedParakeetV3DiskBytes
            )
            put(
                DesertAntModel.FLUID_SPEECH_PRO,
                unusedFluidVariantsOnDisk.sumOf { fluidSpeechVariantBytesMap[it] ?: 0L }
            )
            WhisperModelFamily.entries.forEach { wf ->
                val wfUnusedBytes = unusedWhisperVariantsOnDisk
                    .filter { it.first == wf }
                    .sumOf { whisperVariantBytesMap[it] ?: 0L }
                put(wf.desertAntModel, wfUnusedBytes)
            }
        }
        val storageBreakdown = DesertAntModelStorage.computeStorageBreakdown(
            diskBytesByModel = diskBytesMap,
            unusedModels = unusedModelsOnDisk,
            unusedVariantBytesByModel = unusedVariantBytesByModel
        )
        val totalUsedBytes = storageBreakdown.totalUsedBytes
        val reclaimableBytes = storageBreakdown.reclaimableBytes
        val activeBytes = storageBreakdown.activeBytes

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant
            )
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Storage",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Text(
                            text = if (!hasLoadedStorage) "Calculating..." else "${formatStorageBytesLabel(totalUsedBytes)} used",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }

                if (totalUsedBytes > 0L) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(MaterialTheme.colorScheme.surface)
                        ) {
                            if (activeBytes > 0L) {
                                Box(
                                    modifier = Modifier
                                        .weight(activeBytes.toFloat().coerceAtLeast(1f))
                                        .height(8.dp)
                                        .background(MaterialTheme.colorScheme.primary)
                                )
                            }
                            if (reclaimableBytes > 0L) {
                                Box(
                                    modifier = Modifier
                                        .weight(reclaimableBytes.toFloat().coerceAtLeast(1f))
                                        .height(8.dp)
                                        .background(statusAmberText())
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary)
                                )
                                Text(
                                    text = "In use: ${formatStorageBytesLabel(activeBytes)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(statusAmberText())
                                )
                                Text(
                                    text = "Unused: ${formatStorageBytesLabel(reclaimableBytes)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (reclaimableBytes > 0L) statusAmberText() else MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontWeight = if (reclaimableBytes > 0L) FontWeight.SemiBold else FontWeight.Normal
                                )
                            }
                        }
                    }

                    if (reclaimableBytes > 0L) {
                        Button(
                            onClick = {
                                freeAllUnusedStorageSafely(
                                    unusedModelsOnDisk,
                                    unusedVozVariantsOnDisk,
                                    unusedNemotronChunksOnDisk,
                                    unusedParakeetVariantsOnDisk,
                                    unusedCohereVariantsOnDisk,
                                    unusedParakeetV3VariantsOnDisk,
                                    unusedFluidVariantsOnDisk,
                                    unusedWhisperVariantsOnDisk
                                )
                            },
                            enabled = !isDeletingStorage,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (isDeletingStorage) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Cleaning...")
                            } else {
                                Icon(
                                    imageVector = Icons.Default.DeleteOutline,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Free ${formatStorageBytesLabel(reclaimableBytes)}")
                            }
                        }
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (!hasLoadedStorage) "Calculating storage..." else "No local models (0 MB)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                onDiskModels.forEach { model ->
                    val isDownloaded = anyVariantDownloadedMap[model] == true || downloadedStatusMap[model] == true
                    val cachedBytes = diskBytesMap[model] ?: 0L
                    val isEnabled = settings.isModelEnabled(model)
                    val isBypassedByAi = model.isPunctuationModel && isEnabled && settings.isAiPostProcessingActive
                    val isLocallyRequired = settings.isModelLocallyRequired(model)
                    val canDelete = settings.canDeleteModel(model)
                    val loadState = pipelineStatus.modelStates[model]
                    val whisperFamilyForModel = WhisperModelFamily.entries.firstOrNull { it.desertAntModel == model }
                    val wfVariantsOnDisk = whisperFamilyForModel?.let { cachedOrPartialWhisperByFamily[it].orEmpty() }.orEmpty()
                    val wfUnusedVariantsOnDisk = whisperFamilyForModel?.let { wf ->
                        unusedWhisperVariantsOnDisk.filter { it.first == wf }.map { it.second }
                    }.orEmpty()
                    val sizeLabel = if (cachedBytes > 0L) {
                        formatStorageBytesLabel(cachedBytes)
                    } else {
                        model.compactSizeLabel
                    }
                    val (badgeText, badgeBg, badgeFg) = when {
                        loadState == ModelLoadState.LOADED || loadState == ModelLoadState.ACTIVE -> Triple(
                            "In RAM",
                            statusGreenBg(),
                            statusGreenText()
                        )
                        isLocallyRequired -> Triple(
                            "Required",
                            MaterialTheme.colorScheme.primaryContainer,
                            MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        isBypassedByAi || (activeEngine != SttEngine.VOZ_EAR && (model == DesertAntModel.VOZ || model == DesertAntModel.EAR || model.isPunctuationModel) && !isEnabled) -> Triple(
                            "Bypassed",
                            statusAmberBg(),
                            statusAmberText()
                        )
                        model in orphanedPartialModels -> Triple(
                            "Partial",
                            MaterialTheme.colorScheme.errorContainer,
                            MaterialTheme.colorScheme.onErrorContainer
                        )
                        isEnabled && (
                            isDownloaded ||
                                (model == DesertAntModel.VOZ && cachedOrPartialVozVariants.isNotEmpty()) ||
                                (model == DesertAntModel.NEMOTRON_3_5_INT8 && cachedOrPartialChunks.isNotEmpty()) ||
                                (model == DesertAntModel.PARAKEET_ULTRA && cachedOrPartialParakeetVariants.isNotEmpty()) ||
                                (model == DesertAntModel.COHERE_TRANSCRIBE_2_NANO && cachedOrPartialCohereVariants.isNotEmpty()) ||
                                (model == DesertAntModel.PARAKEET_V3 && cachedOrPartialParakeetV3Variants.isNotEmpty()) ||
                                (model == DesertAntModel.FLUID_SPEECH_PRO && cachedOrPartialFluidVariants.isNotEmpty()) ||
                                (whisperFamilyForModel != null && wfVariantsOnDisk.isNotEmpty())
                            ) -> Triple(
                            "Active",
                            MaterialTheme.colorScheme.primaryContainer,
                            MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        !isDownloaded &&
                            model != DesertAntModel.NEMOTRON_3_5_INT8 &&
                            model != DesertAntModel.PARAKEET_ULTRA &&
                            model != DesertAntModel.COHERE_TRANSCRIBE_2_NANO &&
                            model != DesertAntModel.PARAKEET_V3 &&
                            model != DesertAntModel.FLUID_SPEECH_PRO &&
                            whisperFamilyForModel == null -> Triple(
                            "Partial",
                            MaterialTheme.colorScheme.errorContainer,
                            MaterialTheme.colorScheme.onErrorContainer
                        )
                        else -> Triple(
                            "Unused",
                            MaterialTheme.colorScheme.surface,
                            MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    val detailText: String? = when {
                        model in orphanedPartialModels ->
                            "Incomplete"
                        model == DesertAntModel.VOZ && unusedVozVariantsOnDisk.isNotEmpty() -> {
                            val variantWord = if (cachedOrPartialVozVariants.size == 1) "variant" else "variants"
                            "${cachedOrPartialVozVariants.size} $variantWord"
                        }
                        model == DesertAntModel.NEMOTRON_3_5_INT8 -> {
                            val windowWord = if (cachedOrPartialChunks.size == 1) "window" else "windows"
                            "${cachedOrPartialChunks.size} $windowWord"
                        }
                        model == DesertAntModel.PARAKEET_ULTRA -> {
                            val variantWord = if (cachedOrPartialParakeetVariants.size == 1) "variant" else "variants"
                            "${cachedOrPartialParakeetVariants.size} $variantWord"
                        }
                        model == DesertAntModel.COHERE_TRANSCRIBE_2_NANO -> {
                            val variantWord = if (cachedOrPartialCohereVariants.size == 1) "variant" else "variants"
                            "${cachedOrPartialCohereVariants.size} $variantWord"
                        }
                        model == DesertAntModel.PARAKEET_V3 -> {
                            val variantWord = if (cachedOrPartialParakeetV3Variants.size == 1) "variant" else "variants"
                            "${cachedOrPartialParakeetV3Variants.size} $variantWord"
                        }
                        model == DesertAntModel.FLUID_SPEECH_PRO -> {
                            val variantWord = if (cachedOrPartialFluidVariants.size == 1) "variant" else "variants"
                            "${cachedOrPartialFluidVariants.size} $variantWord"
                        }
                        whisperFamilyForModel != null -> {
                            val variantWord = if (wfVariantsOnDisk.size == 1) "variant" else "variants"
                            "${wfVariantsOnDisk.size} $variantWord"
                        }
                        isBypassedByAi ->
                            "Bypassed by ${if (settings.isOpenAiApiEnabled) "Cloud API" else settings.selectedLlmModel.shortLabel}"
                        !isDownloaded ->
                            "Incomplete"
                        else ->
                            null
                    }
                    val hasActionButton = model in orphanedPartialModels ||
                        (model == DesertAntModel.VOZ && unusedVozVariantsOnDisk.isNotEmpty()) ||
                        (!isLocallyRequired && !(
                        (model == DesertAntModel.NEMOTRON_3_5_INT8 &&
                            settings.nemotronLiveModeEnabled &&
                            unusedNemotronChunksOnDisk.isEmpty()) ||
                            (model == DesertAntModel.PARAKEET_ULTRA &&
                                settings.parakeetUltraModeEnabled &&
                                unusedParakeetVariantsOnDisk.isEmpty()) ||
                            (model == DesertAntModel.COHERE_TRANSCRIBE_2_NANO &&
                                settings.cohereTranscribeModeEnabled &&
                                unusedCohereVariantsOnDisk.isEmpty()) ||
                            (model == DesertAntModel.PARAKEET_V3 &&
                                isParakeetV3Selected &&
                                unusedParakeetV3VariantsOnDisk.isEmpty()) ||
                            (model == DesertAntModel.FLUID_SPEECH_PRO &&
                                isFluidSpeechSelected &&
                                unusedFluidVariantsOnDisk.isEmpty()) ||
                            (whisperFamilyForModel != null &&
                                activeWhisperFamily == whisperFamilyForModel &&
                                wfUnusedVariantsOnDisk.isEmpty())
                        ))

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = model.shortLabel,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = badgeBg
                                    ) {
                                        Text(
                                            text = badgeText,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = badgeFg,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                    if (isLocallyRequired) {
                                        Icon(
                                            imageVector = Icons.Default.Lock,
                                            contentDescription = "Required",
                                            modifier = Modifier.size(15.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = sizeLabel,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }

                            if (!detailText.isNullOrBlank() || hasActionButton) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (!detailText.isNullOrBlank()) {
                                        Text(
                                            text = detailText,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(end = 8.dp)
                                        )
                                    } else {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                    when {
                                        isLocallyRequired -> Unit
                                        model == DesertAntModel.NEMOTRON_3_5_INT8 && !settings.nemotronLiveModeEnabled -> {
                                            OutlinedButton(
                                                enabled = !isDeletingStorage,
                                                onClick = { deleteLocalModelsSafely(listOf(model)) },
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.DeleteOutline,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.error,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text(
                                                    text = "Delete All",
                                                    color = MaterialTheme.colorScheme.error,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                        model == DesertAntModel.VOZ && unusedVozVariantsOnDisk.isNotEmpty() -> {
                                            OutlinedButton(
                                                enabled = !isDeletingStorage,
                                                onClick = { deleteVozVariantsSafely(unusedVozVariantsOnDisk) },
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.DeleteOutline,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.error,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text(
                                                    text = "Clean Unused",
                                                    color = MaterialTheme.colorScheme.error,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                        model == DesertAntModel.NEMOTRON_3_5_INT8 && unusedNemotronChunksOnDisk.isNotEmpty() -> {
                                            OutlinedButton(
                                                enabled = !isDeletingStorage,
                                                onClick = { deleteNemotronChunksSafely(unusedNemotronChunksOnDisk) },
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.DeleteOutline,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.error,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text(
                                                    text = "Clean Unused",
                                                    color = MaterialTheme.colorScheme.error,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                        model == DesertAntModel.NEMOTRON_3_5_INT8 -> Unit
                                        model == DesertAntModel.PARAKEET_ULTRA && !settings.parakeetUltraModeEnabled -> {
                                            OutlinedButton(
                                                enabled = !isDeletingStorage,
                                                onClick = { deleteLocalModelsSafely(listOf(model)) },
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.DeleteOutline,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.error,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text(
                                                    text = "Delete All",
                                                    color = MaterialTheme.colorScheme.error,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                        model == DesertAntModel.PARAKEET_ULTRA && unusedParakeetVariantsOnDisk.isNotEmpty() -> {
                                            OutlinedButton(
                                                enabled = !isDeletingStorage,
                                                onClick = { deleteParakeetVariantsSafely(unusedParakeetVariantsOnDisk) },
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.DeleteOutline,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.error,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text(
                                                    text = "Clean Unused",
                                                    color = MaterialTheme.colorScheme.error,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                        model == DesertAntModel.PARAKEET_ULTRA -> Unit
                                        model == DesertAntModel.COHERE_TRANSCRIBE_2_NANO && !settings.cohereTranscribeModeEnabled -> {
                                            OutlinedButton(
                                                enabled = !isDeletingStorage,
                                                onClick = { deleteLocalModelsSafely(listOf(model)) },
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.DeleteOutline,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.error,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text(
                                                    text = "Delete All",
                                                    color = MaterialTheme.colorScheme.error,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                        model == DesertAntModel.COHERE_TRANSCRIBE_2_NANO && unusedCohereVariantsOnDisk.isNotEmpty() -> {
                                            OutlinedButton(
                                                enabled = !isDeletingStorage,
                                                onClick = { deleteCohereVariantsSafely(unusedCohereVariantsOnDisk) },
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.DeleteOutline,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.error,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text(
                                                    text = "Clean Unused",
                                                    color = MaterialTheme.colorScheme.error,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                        model in orphanedPartialModels -> {
                                            OutlinedButton(
                                                enabled = !isDeletingStorage,
                                                onClick = { deleteLocalModelsSafely(listOf(model)) },
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.DeleteOutline,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.error,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text(
                                                    text = "Delete",
                                                    color = MaterialTheme.colorScheme.error,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                        model == DesertAntModel.COHERE_TRANSCRIBE_2_NANO -> Unit
                                        (model == DesertAntModel.PARAKEET_V3 && !isParakeetV3Selected) ||
                                            (model == DesertAntModel.FLUID_SPEECH_PRO && !isFluidSpeechSelected) ||
                                            (whisperFamilyForModel != null && activeWhisperFamily != whisperFamilyForModel) -> {
                                            OutlinedButton(
                                                enabled = !isDeletingStorage,
                                                onClick = { deleteLocalModelsSafely(listOf(model)) },
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.DeleteOutline,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.error,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text(
                                                    text = "Delete All",
                                                    color = MaterialTheme.colorScheme.error,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                        (model == DesertAntModel.PARAKEET_V3 && unusedParakeetV3VariantsOnDisk.isNotEmpty()) ||
                                            (model == DesertAntModel.FLUID_SPEECH_PRO && unusedFluidVariantsOnDisk.isNotEmpty()) ||
                                            (whisperFamilyForModel != null && wfUnusedVariantsOnDisk.isNotEmpty()) -> {
                                            OutlinedButton(
                                                enabled = !isDeletingStorage,
                                                onClick = {
                                                    when {
                                                        model == DesertAntModel.PARAKEET_V3 ->
                                                            deleteParakeetV3VariantsSafely(unusedParakeetV3VariantsOnDisk)
                                                        model == DesertAntModel.FLUID_SPEECH_PRO ->
                                                            deleteFluidSpeechVariantsSafely(unusedFluidVariantsOnDisk)
                                                        whisperFamilyForModel != null ->
                                                            deleteWhisperVariantsSafely(whisperFamilyForModel, wfUnusedVariantsOnDisk)
                                                    }
                                                },
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.DeleteOutline,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.error,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text(
                                                    text = "Clean Unused",
                                                    color = MaterialTheme.colorScheme.error,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                        model == DesertAntModel.PARAKEET_V3 ||
                                            model == DesertAntModel.FLUID_SPEECH_PRO ||
                                            whisperFamilyForModel != null -> Unit
                                        canDelete -> {
                                            OutlinedButton(
                                                enabled = !isDeletingStorage,
                                                onClick = { deleteLocalModelsSafely(listOf(model)) },
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.DeleteOutline,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.error,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text(
                                                    text = "Delete",
                                                    color = MaterialTheme.colorScheme.error,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                        else -> {
                                            OutlinedButton(
                                                enabled = !isDeletingStorage,
                                                onClick = { deleteLocalModelsSafely(listOf(model)) },
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.DeleteOutline,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("Remove", maxLines = 1)
                                            }
                                        }
                                    }
                                }
                            }

                            if (model == DesertAntModel.NEMOTRON_3_5_INT8 && cachedOrPartialChunks.isNotEmpty()) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                                Text(
                                    text = "Chunk Windows",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    cachedOrPartialChunks.forEach { chunk ->
                                        val chunkBytes = nemotronChunkBytesMap[chunk] ?: 0L
                                        val isChunkComplete = chunk in cachedNemotronChunks
                                        val isActiveChunk = settings.nemotronLiveModeEnabled && settings.nemotronChunkSize == chunk
                                        val chunkStateLabel = when {
                                            isActiveChunk -> "Active"
                                            isChunkComplete -> "Cached"
                                            else -> "Partial"
                                        }
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 2.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Row(
                                                modifier = Modifier.weight(1f),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    text = chunk.shortLabel,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    fontWeight = FontWeight.Bold
                                                )
                                                Surface(
                                                    shape = RoundedCornerShape(6.dp),
                                                    color = if (isActiveChunk) {
                                                        MaterialTheme.colorScheme.primaryContainer
                                                    } else {
                                                        MaterialTheme.colorScheme.surfaceVariant
                                                    }
                                                ) {
                                                    Text(
                                                        text = chunkStateLabel,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = if (isActiveChunk) {
                                                            MaterialTheme.colorScheme.onPrimaryContainer
                                                        } else {
                                                            MaterialTheme.colorScheme.onSurfaceVariant
                                                        },
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                                    )
                                                }
                                                Text(
                                                    text = formatStorageBytesLabel(chunkBytes),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            if (isActiveChunk) {
                                                Icon(
                                                    imageVector = Icons.Default.CheckCircle,
                                                    contentDescription = "Active chunk window",
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            } else {
                                                Row(
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    if (settings.nemotronLiveModeEnabled && isChunkComplete) {
                                                        Surface(
                                                            shape = RoundedCornerShape(8.dp),
                                                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                                                            modifier = Modifier
                                                                .clip(RoundedCornerShape(8.dp))
                                                                .clickable(enabled = !isDeletingStorage) {
                                                                    persistAndReload(settings.copy(nemotronChunkSize = chunk))
                                                                }
                                                        ) {
                                                            Text(
                                                                text = "Use",
                                                                style = MaterialTheme.typography.labelSmall,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                                            )
                                                        }
                                                    }
                                                    Surface(
                                                        shape = RoundedCornerShape(8.dp),
                                                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f),
                                                        modifier = Modifier
                                                            .clip(RoundedCornerShape(8.dp))
                                                            .clickable(enabled = !isDeletingStorage) {
                                                                deleteNemotronChunksSafely(listOf(chunk))
                                                            }
                                                    ) {
                                                        Row(
                                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Default.DeleteOutline,
                                                                contentDescription = "Delete ${chunk.shortLabel} chunk window",
                                                                tint = MaterialTheme.colorScheme.error,
                                                                modifier = Modifier.size(14.dp)
                                                            )
                                                            Text(
                                                                text = "Delete",
                                                                style = MaterialTheme.typography.labelSmall,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = MaterialTheme.colorScheme.error
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            if (model == DesertAntModel.PARAKEET_ULTRA && cachedOrPartialParakeetVariants.isNotEmpty()) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                                Text(
                                    text = "Quantizations",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    cachedOrPartialParakeetVariants.forEach { variant ->
                                        val variantBytes = parakeetVariantBytesMap[variant] ?: 0L
                                        val isVariantComplete = variant in cachedParakeetVariants
                                        val isActiveVariant = settings.parakeetUltraModeEnabled &&
                                            settings.parakeetUltraVariant == variant
                                        val canDeleteVariant = settings.canDeleteParakeetVariant(variant, activeParakeetAotSoc)
                                        val variantStateLabel = when {
                                            isActiveVariant -> "Active"
                                            !canDeleteVariant -> "Shared Core"
                                            isVariantComplete -> "Cached"
                                            else -> "Partial"
                                        }
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 2.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Row(
                                                modifier = Modifier.weight(1f),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    text = variant.shortLabel,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    fontWeight = FontWeight.Bold
                                                )
                                                Surface(
                                                    shape = RoundedCornerShape(6.dp),
                                                    color = if (isActiveVariant) {
                                                        MaterialTheme.colorScheme.primaryContainer
                                                    } else {
                                                        MaterialTheme.colorScheme.surfaceVariant
                                                    }
                                                ) {
                                                    Text(
                                                        text = variantStateLabel,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = if (isActiveVariant) {
                                                            MaterialTheme.colorScheme.onPrimaryContainer
                                                        } else {
                                                            MaterialTheme.colorScheme.onSurfaceVariant
                                                        },
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                                    )
                                                }
                                                Text(
                                                    text = formatStorageBytesLabel(variantBytes),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            if (isActiveVariant) {
                                                Icon(
                                                    imageVector = Icons.Default.CheckCircle,
                                                    contentDescription = "Active Parakeet quantization",
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            } else {
                                                Row(
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    if (settings.parakeetUltraModeEnabled && isVariantComplete) {
                                                        Surface(
                                                            shape = RoundedCornerShape(8.dp),
                                                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                                                            modifier = Modifier
                                                                .clip(RoundedCornerShape(8.dp))
                                                                .clickable(enabled = !isDeletingStorage) {
                                                                    persistAndReload(
                                                                        settings.copy(parakeetUltraVariant = variant)
                                                                    )
                                                                }
                                                        ) {
                                                            Text(
                                                                text = "Use",
                                                                style = MaterialTheme.typography.labelSmall,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                                            )
                                                        }
                                                    }
                                                    if (canDeleteVariant) {
                                                        Surface(
                                                            shape = RoundedCornerShape(8.dp),
                                                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f),
                                                            modifier = Modifier
                                                                .clip(RoundedCornerShape(8.dp))
                                                                .clickable(enabled = !isDeletingStorage) {
                                                                    deleteParakeetVariantsSafely(listOf(variant))
                                                                }
                                                        ) {
                                                            Row(
                                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                                verticalAlignment = Alignment.CenterVertically,
                                                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                                                            ) {
                                                                Icon(
                                                                    imageVector = Icons.Default.DeleteOutline,
                                                                    contentDescription = "Delete ${variant.shortLabel} quantization",
                                                                    tint = MaterialTheme.colorScheme.error,
                                                                    modifier = Modifier.size(14.dp)
                                                                )
                                                                Text(
                                                                    text = "Delete",
                                                                    style = MaterialTheme.typography.labelSmall,
                                                                    fontWeight = FontWeight.SemiBold,
                                                                    color = MaterialTheme.colorScheme.error
                                                                )
                                                            }
                                                        }
                                                    } else {
                                                        Icon(
                                                            imageVector = Icons.Default.Lock,
                                                            contentDescription = "Shared fallback encoder",
                                                            modifier = Modifier.size(16.dp),
                                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            if (model == DesertAntModel.COHERE_TRANSCRIBE_2_NANO && cachedOrPartialCohereVariants.isNotEmpty()) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                                Text(
                                    text = "Quantizations",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    cachedOrPartialCohereVariants.forEach { variant ->
                                        val variantBytes = cohereVariantBytesMap[variant] ?: 0L
                                        val isVariantComplete = variant in cachedCohereVariants
                                        val isActiveVariant = settings.cohereTranscribeModeEnabled &&
                                            settings.cohereTranscribeVariant == variant
                                        val variantStateLabel = when {
                                            isActiveVariant -> "Active"
                                            isVariantComplete -> "Cached"
                                            else -> "Partial"
                                        }
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 2.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Row(
                                                modifier = Modifier.weight(1f),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    text = variant.shortLabel,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    fontWeight = FontWeight.Bold
                                                )
                                                Surface(
                                                    shape = RoundedCornerShape(6.dp),
                                                    color = if (isActiveVariant) {
                                                        MaterialTheme.colorScheme.primaryContainer
                                                    } else {
                                                        MaterialTheme.colorScheme.surfaceVariant
                                                    }
                                                ) {
                                                    Text(
                                                        text = variantStateLabel,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = if (isActiveVariant) {
                                                            MaterialTheme.colorScheme.onPrimaryContainer
                                                        } else {
                                                            MaterialTheme.colorScheme.onSurfaceVariant
                                                        },
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                                    )
                                                }
                                                Text(
                                                    text = formatStorageBytesLabel(variantBytes),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            if (isActiveVariant) {
                                                Icon(
                                                    imageVector = Icons.Default.CheckCircle,
                                                    contentDescription = "Active Cohere quantization",
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            } else {
                                                Row(
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    if (settings.cohereTranscribeModeEnabled && isVariantComplete) {
                                                        Surface(
                                                            shape = RoundedCornerShape(8.dp),
                                                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                                                            modifier = Modifier
                                                                .clip(RoundedCornerShape(8.dp))
                                                                .clickable(enabled = !isDeletingStorage) {
                                                                    persistAndReload(
                                                                        settings.copy(cohereTranscribeVariant = variant)
                                                                    )
                                                                }
                                                        ) {
                                                            Text(
                                                                text = "Use",
                                                                style = MaterialTheme.typography.labelSmall,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                                            )
                                                        }
                                                    }
                                                    Surface(
                                                        shape = RoundedCornerShape(8.dp),
                                                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f),
                                                        modifier = Modifier
                                                            .clip(RoundedCornerShape(8.dp))
                                                            .clickable(enabled = !isDeletingStorage) {
                                                                deleteCohereVariantsSafely(listOf(variant))
                                                            }
                                                    ) {
                                                        Row(
                                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Default.DeleteOutline,
                                                                contentDescription = "Delete ${variant.shortLabel} quantization",
                                                                tint = MaterialTheme.colorScheme.error,
                                                                modifier = Modifier.size(14.dp)
                                                            )
                                                            Text(
                                                                text = "Delete",
                                                                style = MaterialTheme.typography.labelSmall,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = MaterialTheme.colorScheme.error
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            if (model == DesertAntModel.PARAKEET_V3 && cachedOrPartialParakeetV3Variants.isNotEmpty()) {
                                StorageVariantListBlock(
                                    variants = cachedOrPartialParakeetV3Variants,
                                    isEngineActive = isParakeetV3Selected,
                                    isDeletingStorage = isDeletingStorage,
                                    labelOf = { it.shortLabel },
                                    bytesOf = { parakeetV3VariantBytesMap[it] ?: 0L },
                                    isCompleteOf = { it in cachedParakeetV3Variants },
                                    isActiveOf = { isParakeetV3Selected && settings.parakeetV3Variant == it },
                                    canDeleteOf = { settings.canDeleteParakeetV3Variant(it, activeParakeetV3AotSoc) },
                                    onUse = { variant ->
                                        persistAndReload(settings.copy(parakeetV3Variant = variant))
                                    },
                                    onDelete = { variant ->
                                        deleteParakeetV3VariantsSafely(listOf(variant))
                                    }
                                )
                            }

                            if (model == DesertAntModel.FLUID_SPEECH_PRO && cachedOrPartialFluidVariants.isNotEmpty()) {
                                StorageVariantListBlock(
                                    variants = cachedOrPartialFluidVariants,
                                    isEngineActive = isFluidSpeechSelected,
                                    isDeletingStorage = isDeletingStorage,
                                    labelOf = { it.shortLabel },
                                    bytesOf = { fluidSpeechVariantBytesMap[it] ?: 0L },
                                    isCompleteOf = { it in cachedFluidSpeechVariants },
                                    isActiveOf = { isFluidSpeechSelected && settings.fluidSpeechProVariant == it },
                                    canDeleteOf = { settings.canDeleteFluidSpeechProVariant(it) },
                                    onUse = { variant ->
                                        persistAndReload(settings.copy(fluidSpeechProVariant = variant))
                                    },
                                    onDelete = { variant ->
                                        deleteFluidSpeechVariantsSafely(listOf(variant))
                                    }
                                )
                            }

                            if (whisperFamilyForModel != null && wfVariantsOnDisk.isNotEmpty()) {
                                val wf = whisperFamilyForModel
                                val wfComplete = cachedWhisperVariants[wf].orEmpty()
                                val isWfActiveEngine = activeWhisperFamily == wf
                                StorageVariantListBlock(
                                    variants = wfVariantsOnDisk,
                                    isEngineActive = isWfActiveEngine,
                                    isDeletingStorage = isDeletingStorage,
                                    labelOf = { it.shortLabel },
                                    bytesOf = { whisperVariantBytesMap[wf to it] ?: 0L },
                                    isCompleteOf = { it in wfComplete },
                                    isActiveOf = { isWfActiveEngine && settings.activeWhisperVariant(wf) == it },
                                    canDeleteOf = { settings.canDeleteWhisperVariant(wf, it) },
                                    onUse = { variant ->
                                        persistAndReload(settings.withWhisperVariant(wf, variant))
                                    },
                                    onDelete = { variant ->
                                        deleteWhisperVariantsSafely(wf, listOf(variant))
                                    }
                                )
                            }
                        }
                    }
                }

                if (notOnDiskModels.isNotEmpty()) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { notDownloadedExpanded = !notDownloadedExpanded }
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Not Downloaded (${notOnDiskModels.size})",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Icon(
                            imageVector = if (notDownloadedExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = if (notDownloadedExpanded) "Collapse undownloaded models" else "Expand undownloaded models",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    AnimatedVisibility(visible = notDownloadedExpanded) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            notOnDiskModels.forEach { model ->
                                val expectedLabel = model.compactSizeLabel
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 4.dp, vertical = 2.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = model.shortLabel,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(end = 8.dp)
                                    )
                                    Text(
                                        text = expectedLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }

                if (storageActionFeedback != null) {
                    Text(
                        text = storageActionFeedback ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

@Composable
private fun ModelStatusChip(
    model: DesertAntModel,
    state: ModelLoadState
) {
    val (bgColor, textColor, dotColor) = when (state) {
        ModelLoadState.LOADED -> Triple(
            statusGreenBg(),
            statusGreenText(),
            statusGreenText()
        )
        ModelLoadState.REMOTE -> Triple(
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
            MaterialTheme.colorScheme.primary
        )
        ModelLoadState.ACTIVE -> Triple(
            MaterialTheme.colorScheme.primary.copy(alpha = 0.20f),
            MaterialTheme.colorScheme.primary,
            MaterialTheme.colorScheme.primary
        )
        ModelLoadState.LOADING -> Triple(
            statusAmberBg(),
            statusAmberText(),
            statusAmberText()
        )
        ModelLoadState.STANDBY -> Triple(
            MaterialTheme.colorScheme.surface.copy(alpha = 0.70f),
            MaterialTheme.colorScheme.onSurfaceVariant,
            MaterialTheme.colorScheme.outline
        )
        ModelLoadState.ERROR -> Triple(
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
            MaterialTheme.colorScheme.error
        )
        ModelLoadState.DISABLED,
        ModelLoadState.BYPASSED,
        ModelLoadState.NOT_DOWNLOADED -> Triple(
            MaterialTheme.colorScheme.surface.copy(alpha = 0.45f),
            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
        )
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = bgColor
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = "${model.shortLabel}: ${state.label}",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = textColor
            )
        }
    }
}

@Composable
private fun ModelToggleItem(
    title: String,
    subtitle: String,
    loadState: ModelLoadState?,
    checked: Boolean,
    enabled: Boolean,
    isLocked: Boolean,
    activeDownloadState: DownloadSessionState?,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCheckedChange: (Boolean) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium
                    )
                    if (isLocked) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = "Required",
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (loadState != null &&
                    loadState != ModelLoadState.DISABLED &&
                    (checked || loadState != ModelLoadState.STANDBY)
                ) {
                    val statusColor = when (loadState) {
                        ModelLoadState.LOADED -> statusGreenText()
                        ModelLoadState.ACTIVE -> MaterialTheme.colorScheme.primary
                        ModelLoadState.LOADING -> statusAmberText()
                        ModelLoadState.ERROR -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Text(
                        text = loadState.label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = statusColor
                    )
                }
            }
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                enabled = enabled
            )
        }

        if (activeDownloadState != null) {
            ModelDownloadProgressSection(
                activeDownloadState = activeDownloadState,
                onPause = onPause,
                onResume = onResume
            )
        }
    }
}

private const val DISABLED_SECTION_ALPHA = 0.45f

@Composable
private fun CapabilityBadge(
    text: String,
    emphasized: Boolean = false
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (emphasized) {
            MaterialTheme.colorScheme.tertiaryContainer
        } else {
            MaterialTheme.colorScheme.surface
        }
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (emphasized) FontWeight.Bold else FontWeight.Medium,
            color = if (emphasized) {
                MaterialTheme.colorScheme.onTertiaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
internal fun ModelDownloadProgressSection(
    activeDownloadState: DownloadSessionState,
    onPause: () -> Unit,
    onResume: () -> Unit
) {
    LinearProgressIndicator(
        progress = { activeDownloadState.modelProgress.coerceIn(0f, 1f) },
        modifier = Modifier
            .fillMaxWidth()
            .height(6.dp)
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (activeDownloadState.isRunning) {
                    "${(activeDownloadState.modelProgress * 100).roundToInt()}% (${activeDownloadState.formattedModelBytes}) • ${activeDownloadState.formattedSpeed} • ${activeDownloadState.formattedEta}"
                } else {
                    "Paused at ${(activeDownloadState.modelProgress * 100).roundToInt()}% (${activeDownloadState.formattedModelBytes})"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
            if (activeDownloadState.statusNote != null) {
                Text(
                    text = activeDownloadState.statusNote,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (activeDownloadState.isRunning) {
            OutlinedButton(onClick = onPause) {
                Icon(
                    imageVector = Icons.Default.Pause,
                    contentDescription = "Pause",
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text("Pause")
            }
        } else if (activeDownloadState.isPaused) {
            Button(onClick = onResume) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = "Resume",
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text("Resume")
            }
        }
    }
}

@Composable
private fun LlmSpeedBenchmarkSection(
    selectedLlm: LlmModelChoice,
    smartPipeline: SmartPipeline,
    isPipelineBusy: Boolean
) {
    val scope = rememberCoroutineScope()
    val localView = LocalView.current

    // Collapsed by default, expandable / collapsible by tapping the header
    var expanded by remember { mutableStateOf(false) }
    var dropdownExpanded by remember { mutableStateOf(false) }
    var selectedSample by remember { mutableStateOf(LlmBenchmarkSample.EXAMPLE_1_CASUAL_FILLERS) }
    var customInputText by remember { mutableStateOf(LlmBenchmarkSample.CUSTOM_INPUT.sampleText) }

    var isRunning by remember { mutableStateOf(false) }
    var progressLabel by remember { mutableStateOf("") }
    var benchmarkJob by remember { mutableStateOf<Job?>(null) }
    var benchmarkResult by remember { mutableStateOf<LlmBenchmarkResult?>(null) }
    var benchmarkError by remember { mutableStateOf<String?>(null) }

    // Keep the display awake while benchmarking in Settings
    DisposableEffect(isRunning) {
        val prevKeepOn = localView.keepScreenOn
        if (isRunning) {
            localView.keepScreenOn = true
        }
        onDispose {
            localView.keepScreenOn = prevKeepOn
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable { expanded = !expanded }
                .padding(vertical = 4.dp, horizontal = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Speed,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column {
                    Text(
                        text = "Benchmark",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Measure speed (tok/s)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Icon(
                imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = if (expanded) "Collapse benchmark" else "Expand benchmark",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Sample selector dropdown (5 examples + 2 really complex ones + Custom Input)
                Box(modifier = Modifier.fillMaxWidth()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                width = 1.dp,
                                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
                                shape = RoundedCornerShape(10.dp)
                            )
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(enabled = !isRunning) { dropdownExpanded = true }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Sample",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = selectedSample.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            if (selectedSample.isComplex) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = MaterialTheme.colorScheme.tertiaryContainer
                                ) {
                                    Text(
                                        text = "COMPLEX",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(4.dp))
                            }
                            Icon(
                                imageVector = Icons.Default.ArrowDropDown,
                                contentDescription = "Choose benchmark input"
                            )
                        }
                    }

                    DropdownMenu(
                        expanded = dropdownExpanded,
                        onDismissRequest = { dropdownExpanded = false },
                        modifier = Modifier.fillMaxWidth(0.88f)
                    ) {
                        LlmBenchmarkSample.entries.forEach { sample ->
                            DropdownMenuItem(
                                text = {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = sample.label,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (sample == selectedSample) {
                                                FontWeight.SemiBold
                                            } else {
                                                FontWeight.Normal
                                            },
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (sample.isComplex) {
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = MaterialTheme.colorScheme.tertiaryContainer
                                            ) {
                                                Text(
                                                    text = "COMPLEX",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                    }
                                },
                                onClick = {
                                    selectedSample = sample
                                    dropdownExpanded = false
                                }
                            )
                        }
                    }
                }

                val activeInputText = if (selectedSample.isCustom) {
                    customInputText
                } else {
                    selectedSample.sampleText
                }

                if (selectedSample.isCustom) {
                    OutlinedTextField(
                        value = customInputText,
                        onValueChange = { customInputText = it },
                        enabled = !isRunning,
                        label = { Text("Custom Benchmark Input") },
                        placeholder = { Text("Type or dictate text to benchmark...") },
                        minLines = 2,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.55f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = "Raw Input (${activeInputText.length} chars):",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = activeInputText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = {
                            val inputToRun = activeInputText.trim()
                            if (inputToRun.isEmpty()) return@Button
                            benchmarkError = null
                            isRunning = true
                            progressLabel = "Preparing ${selectedLlm.title}..."
                            benchmarkJob = scope.launch {
                                try {
                                    val result = smartPipeline.runLlmBenchmark(
                                        inputText = inputToRun,
                                        onProgress = { msg ->
                                            scope.launch(Dispatchers.Main) {
                                                progressLabel = msg
                                            }
                                        }
                                    )
                                    benchmarkResult = result
                                } catch (ce: CancellationException) {
                                    benchmarkError = null
                                } catch (t: Throwable) {
                                    benchmarkError = if (t is LinkageError) {
                                        "${t.javaClass.simpleName}: ${t.message ?: "initialization error"}"
                                    } else {
                                        t.message?.takeIf { it.isNotBlank() } ?: "${t.javaClass.simpleName}: Benchmark failed"
                                    }
                                } finally {
                                    isRunning = false
                                    progressLabel = ""
                                    benchmarkJob = null
                                }
                            }
                        },
                        enabled = !isRunning && !isPipelineBusy && activeInputText.trim().isNotEmpty(),
                        modifier = Modifier.weight(1f)
                    ) {
                        if (isRunning) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Running...")
                        } else {
                            Icon(
                                imageVector = Icons.Default.Bolt,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Run Benchmark")
                        }
                    }

                    if (isRunning) {
                        OutlinedButton(
                            onClick = {
                                benchmarkJob?.cancel()
                            }
                        ) {
                            Text("Cancel")
                        }
                    }
                }

                if (isRunning && progressLabel.isNotBlank()) {
                    Text(
                        text = progressLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                if (!benchmarkError.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = benchmarkError.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                val result = benchmarkResult
                if (result != null) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "${result.modelTitle} • ${result.backendSummary}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "Preset: ${result.promptPresetTitle} • ${result.thinkingModeSummary}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                BenchmarkMetricPassCard(
                                    title = "Uncached",
                                    metrics = result.uncached,
                                    highlighted = false,
                                    extraNote = "Prefill: ${result.uncached.prefillTokens} tok (${String.format(Locale.US, "%.0f", result.uncached.prefillTokensPerSec)} tok/s)",
                                    modifier = Modifier.weight(1f)
                                )
                                if (result.cached != null) {
                                    BenchmarkMetricPassCard(
                                        title = "Cached",
                                        metrics = result.cached,
                                        highlighted = true,
                                        extraNote = if (result.cachedSystemPromptTokens > 0) {
                                            "Cached ${result.cachedSystemPromptTokens} tok (prewarm ${result.cachePrewarmMs} ms)"
                                        } else {
                                            "KV prewarm: ${result.cachePrewarmMs} ms"
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }

                            val cachedPass = result.cached
                            val speedup = result.speedupFactor
                            if (cachedPass != null && speedup != null) {
                                val savedMs = result.uncached.totalMs - cachedPass.totalMs
                                val summaryText = if (savedMs > 0L) {
                                    String.format(
                                        Locale.US,
                                        "KV Cache Speedup: %.2f× faster end-to-end (saved %d ms • TTFT %d ms → %d ms)",
                                        speedup,
                                        savedMs,
                                        result.uncached.ttftMs,
                                        cachedPass.ttftMs
                                    )
                                } else {
                                    String.format(
                                        Locale.US,
                                        "TTFT: %d ms uncached → %d ms cached (one-time prewarm %d ms)",
                                        result.uncached.ttftMs,
                                        cachedPass.ttftMs,
                                        result.cachePrewarmMs
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = summaryText,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }
                            } else if (!result.cacheUnavailableReason.isNullOrBlank()) {
                                Text(
                                    text = result.cacheUnavailableReason,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            HorizontalDivider()

                            Text(
                                text = "Output",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                SelectionContainer {
                                    Text(
                                        text = result.cleanedOutput,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(10.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BenchmarkMetricPassCard(
    title: String,
    metrics: LlmSinglePassMetrics,
    highlighted: Boolean,
    extraNote: String,
    modifier: Modifier = Modifier
) {
    val borderColor = if (highlighted) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
    } else {
        MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
    }
    val containerColor = if (highlighted) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.32f)
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
    }
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = containerColor,
        modifier = modifier.border(1.dp, borderColor, RoundedCornerShape(8.dp))
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = String.format(Locale.US, "%.1f tok/s", metrics.effectiveTokensPerSec),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = String.format(Locale.US, "Decode: %.1f tok/s (%d tok)", metrics.decodeTokensPerSec, metrics.decodeTokens),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "Total: ${metrics.totalMs} ms • TTFT: ${metrics.ttftMs} ms",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = extraNote,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private data class SnapshotRefreshBundle(
    val settings: ModelSettings,
    val downloaded: Map<DesertAntModel, Boolean>,
    val anyVariantDownloaded: Map<DesertAntModel, Boolean>,
    val bytes: Map<DesertAntModel, Long>,
    val vozVariants: Set<VozVariant>,
    val vozVariantBytes: Map<VozVariant, Long>,
    val unusedVozBytes: Long,
    val nemotronChunks: Set<NemotronChunkSize>,
    val nemotronChunkBytes: Map<NemotronChunkSize, Long>,
    val nemotronSharedCoreBytes: Long,
    val parakeetVariants: Set<ParakeetUltraVariant>,
    val parakeetVariantBytes: Map<ParakeetUltraVariant, Long>,
    val parakeetSharedCoreBytes: Long,
    val cohereVariants: Set<CohereTranscribeVariant>,
    val cohereVariantBytes: Map<CohereTranscribeVariant, Long>,
    val cohereSharedCoreBytes: Long,
    val parakeetV3Variants: Set<ParakeetV3Variant>,
    val parakeetV3VariantBytes: Map<ParakeetV3Variant, Long>,
    val fluidSpeechVariants: Set<FluidSpeechProVariant>,
    val fluidSpeechVariantBytes: Map<FluidSpeechProVariant, Long>,
    val whisperVariants: Map<WhisperModelFamily, Set<WhisperVariant>>,
    val whisperVariantBytes: Map<Pair<WhisperModelFamily, WhisperVariant>, Long>,
    val unusedParakeetBytes: Long,
    val unusedParakeetV3Bytes: Long
)

internal fun triggerNemotronChunkSelection(
    context: Context,
    scope: CoroutineScope,
    settings: ModelSettings,
    targetChunk: NemotronChunkSize,
    persistAndReload: (ModelSettings) -> Unit,
    onDownloadCompleted: () -> Unit
) {
    scope.launch {
        ModelDownloadManager.cancelAutoEnable(DesertAntModel.PARAKEET_ULTRA)
        ModelDownloadManager.cancelAutoEnable(DesertAntModel.COHERE_TRANSCRIBE_2_NANO)
        ModelDownloadManager.cancelAutoEnable(DesertAntModel.PARAKEET_REDUX)
        ModelDownloadManager.cancelAutoEnable(DesertAntModel.CANARY_1B_V2)
        val chunkDownloaded = withContext(Dispatchers.IO) {
            DesertAntModelStorage.isNemotronChunkDownloaded(context, targetChunk)
        }
        if (chunkDownloaded) {
            ModelDownloadManager.cancelAutoEnable(DesertAntModel.NEMOTRON_3_5_INT8)
            persistAndReload(
                settings.withSttEngine(SttEngine.NEMOTRON_3_5_LIVE)
                    .copy(nemotronChunkSize = targetChunk)
            )
        } else {
            ModelDownloadManager.startNemotronChunkQueue(
                context = context,
                chunkSize = targetChunk,
                autoEnableOnComplete = true,
                onAllCompleted = onDownloadCompleted
            )
        }
    }
}

internal fun startParakeetVariantDownload(
    context: Context,
    scope: CoroutineScope,
    settings: ModelSettings,
    targetVariant: ParakeetUltraVariant,
    persistAndReload: (ModelSettings) -> Unit,
    onDownloadCompleted: () -> Unit
) {
    scope.launch {
        ModelDownloadManager.cancelAutoEnable(DesertAntModel.NEMOTRON_3_5_INT8)
        ModelDownloadManager.cancelAutoEnable(DesertAntModel.COHERE_TRANSCRIBE_2_NANO)
        ModelDownloadManager.cancelAutoEnable(DesertAntModel.PARAKEET_REDUX)
        ModelDownloadManager.cancelAutoEnable(DesertAntModel.CANARY_1B_V2)
        val variantDownloaded = withContext(Dispatchers.IO) {
            DesertAntModelStorage.isParakeetVariantDownloaded(context, targetVariant)
        }
        if (variantDownloaded) {
            ModelDownloadManager.cancelAutoEnable(DesertAntModel.PARAKEET_ULTRA)
            persistAndReload(
                settings.withSttEngine(SttEngine.PARAKEET_ULTRA)
                    .copy(parakeetUltraVariant = targetVariant)
            )
        } else {
            if (settings.activeSttEngine != SttEngine.PARAKEET_ULTRA ||
                settings.parakeetUltraVariant != targetVariant
            ) {
                persistAndReload(
                    settings.withSttEngine(SttEngine.PARAKEET_ULTRA)
                        .copy(parakeetUltraVariant = targetVariant)
                )
            }
            ModelDownloadManager.startParakeetUltraVariantQueue(
                context = context,
                variant = targetVariant,
                autoEnableOnComplete = true,
                onAllCompleted = onDownloadCompleted
            )
        }
    }
}

internal fun startCohereVariantDownload(
    context: Context,
    scope: CoroutineScope,
    settings: ModelSettings,
    targetVariant: CohereTranscribeVariant,
    persistAndReload: (ModelSettings) -> Unit,
    onDownloadCompleted: () -> Unit
) {
    scope.launch {
        ModelDownloadManager.cancelAutoEnable(DesertAntModel.NEMOTRON_3_5_INT8)
        ModelDownloadManager.cancelAutoEnable(DesertAntModel.PARAKEET_ULTRA)
        ModelDownloadManager.cancelAutoEnable(DesertAntModel.PARAKEET_REDUX)
        ModelDownloadManager.cancelAutoEnable(DesertAntModel.CANARY_1B_V2)
        val variantDownloaded = withContext(Dispatchers.IO) {
            DesertAntModelStorage.isCohereVariantDownloaded(context, targetVariant)
        }
        if (variantDownloaded) {
            ModelDownloadManager.cancelAutoEnable(DesertAntModel.COHERE_TRANSCRIBE_2_NANO)
            persistAndReload(
                settings.withSttEngine(SttEngine.COHERE_TRANSCRIBE_2_NANO)
                    .copy(cohereTranscribeVariant = targetVariant)
            )
        } else {
            if (settings.activeSttEngine != SttEngine.COHERE_TRANSCRIBE_2_NANO ||
                settings.cohereTranscribeVariant != targetVariant
            ) {
                persistAndReload(
                    settings.withSttEngine(SttEngine.COHERE_TRANSCRIBE_2_NANO)
                        .copy(cohereTranscribeVariant = targetVariant)
                )
            }
            ModelDownloadManager.startCohereTranscribeVariantQueue(
                context = context,
                variant = targetVariant,
                autoEnableOnComplete = true,
                onAllCompleted = onDownloadCompleted
            )
        }
    }
}

@Composable
internal fun NemotronChunkSizeSelector(
    selectedChunkSize: NemotronChunkSize,
    cachedChunks: Set<NemotronChunkSize>,
    downloadState: DownloadSessionState,
    onSelectChunk: (NemotronChunkSize) -> Unit
) {
    val activeDownloadingChunk = if (downloadState.activeModel == DesertAntModel.NEMOTRON_3_5_INT8 &&
        (downloadState.isRunning || downloadState.isPaused)
    ) {
        downloadState.activeNemotronChunkSize
    } else {
        null
    }
    val displayChunk = activeDownloadingChunk ?: selectedChunkSize

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Chunk Window",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            if (cachedChunks.isNotEmpty()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(statusGreenText())
                    )
                    Text(
                        text = "Cached",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            NemotronChunkSize.entries.forEach { chunk ->
                val isSelected = displayChunk == chunk
                val isCached = chunk in cachedChunks
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onSelectChunk(chunk) },
                    shape = RoundedCornerShape(10.dp),
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surface
                    },
                    border = BorderStroke(
                        width = if (isSelected) 1.5.dp else 1.dp,
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outlineVariant
                        }
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp, horizontal = 2.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (isCached) {
                            Box(
                                modifier = Modifier
                                    .size(5.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (isSelected) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            statusGreenText()
                                        }
                                    )
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                        }
                        Text(
                            text = chunk.shortLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
        Text(
            text = "${displayChunk.summary} · ~627 MB",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
internal fun ParakeetUltraVariantSelector(
    selectedVariant: ParakeetUltraVariant,
    cachedVariants: Set<ParakeetUltraVariant>,
    downloadState: DownloadSessionState,
    onSelectVariant: (ParakeetUltraVariant) -> Unit
) {
    val displayVariant = selectedVariant
    val detectedSoc = remember { ParakeetUltraAotSoc.detectCurrentDevice() }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Quantization",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            if (cachedVariants.isNotEmpty()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(statusGreenText())
                    )
                    Text(
                        text = "Cached",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = "LiteRT",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            ParakeetVariantPillRow(
                variants = ParakeetUltraVariant.litertEntries,
                displayVariant = displayVariant,
                cachedVariants = cachedVariants,
                onSelectVariant = onSelectVariant
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = "ONNX",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            ParakeetVariantPillRow(
                variants = ParakeetUltraVariant.onnxEntries,
                displayVariant = displayVariant,
                cachedVariants = cachedVariants,
                onSelectVariant = onSelectVariant
            )
        }

        Text(
            text = "${displayVariant.approxSizeLabel} · ${displayVariant.summary}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (displayVariant == ParakeetUltraVariant.LITERT_NPU) {
            val exynosSoc = remember { ExynosAotSoc.detectCurrentDevice() }
            val npuProfile = remember { NpuHardwareManager.detectHardwareProfile() }
            val hasOnDeviceJit = npuProfile.vendor == NpuVendor.QUALCOMM_HEXAGON ||
                npuProfile.vendor == NpuVendor.MEDIATEK_NEUROPILOT ||
                npuProfile.vendor == NpuVendor.GOOGLE_TENSOR
            Text(
                text = when {
                    detectedSoc != null -> "NPU ready: ${detectedSoc.chipDisplayName}"
                    exynosSoc != null -> "Exynos AI LiteCore ENN (${exynosSoc.chipDisplayName}) · GPU/CPU cache for portable graphs"
                    hasOnDeviceJit -> "On-device NPU JIT ready: ${npuProfile.npuArchitecture}"
                    else -> "Fallback: JIT NPU / GPU / CPU"
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (detectedSoc != null || hasOnDeviceJit) statusGreenText() else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ParakeetVariantPillRow(
    variants: List<ParakeetUltraVariant>,
    displayVariant: ParakeetUltraVariant,
    cachedVariants: Set<ParakeetUltraVariant>,
    onSelectVariant: (ParakeetUltraVariant) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        variants.forEach { variant ->
            val isSelected = displayVariant == variant
            val isCached = variant in cachedVariants
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onSelectVariant(variant) },
                shape = RoundedCornerShape(10.dp),
                color = if (isSelected) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surface
                },
                border = BorderStroke(
                    width = if (isSelected) 1.5.dp else 1.dp,
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.outlineVariant
                    }
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp, horizontal = 2.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isCached) {
                        Box(
                            modifier = Modifier
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isSelected) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        statusGreenText()
                                    }
                                )
                        )
                        Spacer(modifier = Modifier.width(3.dp))
                    }
                    Text(
                        text = variant.shortLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

@Composable
internal fun CohereTranscribeVariantSelector(
    selectedVariant: CohereTranscribeVariant,
    cachedVariants: Set<CohereTranscribeVariant>,
    onSelectVariant: (CohereTranscribeVariant) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Quantization",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            if (cachedVariants.isNotEmpty()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(statusGreenText())
                    )
                    Text(
                        text = "Cached",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            CohereTranscribeVariant.entries.forEach { variant ->
                val isSelected = selectedVariant == variant
                val isCached = variant in cachedVariants
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onSelectVariant(variant) },
                    shape = RoundedCornerShape(10.dp),
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surface
                    },
                    border = BorderStroke(
                        width = if (isSelected) 1.5.dp else 1.dp,
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outlineVariant
                        }
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp, horizontal = 4.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (isCached) {
                            Box(
                                modifier = Modifier
                                    .size(5.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (isSelected) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            statusGreenText()
                                        }
                                    )
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                        }
                        Text(
                            text = variant.shortLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }

        Text(
            text = "${selectedVariant.approxSizeLabel} · ${selectedVariant.summary}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        val npuProfile = remember { NpuHardwareManager.detectHardwareProfile() }
        val isQualcomm = npuProfile.vendor == NpuVendor.QUALCOMM_HEXAGON
        val hasNnapiNpu = npuProfile.vendor == NpuVendor.SAMSUNG_EXYNOS ||
            npuProfile.vendor == NpuVendor.MEDIATEK_NEUROPILOT ||
            npuProfile.vendor == NpuVendor.GOOGLE_TENSOR
        val (npuStatusText, isNpuHighlight) = when (selectedVariant) {
            CohereTranscribeVariant.ONNX_FP16 -> when {
                isQualcomm -> "NPU ready: ${npuProfile.npuArchitecture} (QNN HTP FP16)" to true
                hasNnapiNpu -> "NPU / NNAPI (${npuProfile.npuArchitecture}) · XNNPACK fallback" to false
                else -> "CPU XNNPACK" to false
            }
            CohereTranscribeVariant.ONNX_INT8 -> when {
                isQualcomm -> "NPU ready: ${npuProfile.npuArchitecture} (QNN HTP INT8)" to true
                else -> "CPU XNNPACK (switch to FP16 for NNAPI NPU)" to false
            }
            CohereTranscribeVariant.ONNX_W4A8 -> "CPU XNNPACK (4-bit MatMulNBits)" to false
        }
        Text(
            text = npuStatusText,
            style = MaterialTheme.typography.labelSmall,
            color = if (isNpuHighlight) statusGreenText() else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun PunctuationFormatterPickerSection(
    settings: ModelSettings,
    selectedLoadState: ModelLoadState?,
    downloadState: DownloadSessionState,
    downloadedStatusMap: Map<DesertAntModel, Boolean>,
    onSelectOff: () -> Unit,
    onSelectChoice: (PunctuationModelChoice) -> Unit,
    onStartDownload: (DesertAntModel) -> Unit,
    onPauseDownload: () -> Unit
) {
    val selectedChoice = settings.selectedPunctModel
    val selectedModel = selectedChoice.desertAntModel
    val isSelectedDownloaded = downloadedStatusMap[selectedModel] == true
    val isAiBypassed = settings.isAiPostProcessingActive
    val isDownloadingSelected = downloadState.activeModel == selectedModel &&
        (downloadState.isRunning || downloadState.isPaused)
    val isPendingDownload = selectedModel in downloadState.pendingAutoEnableModels

    val (badgeText, badgeBg, badgeFg) = when {
        !settings.punctEnabled && !isPendingDownload -> Triple(
            "Off",
            MaterialTheme.colorScheme.surface,
            MaterialTheme.colorScheme.onSurfaceVariant
        )
        isAiBypassed -> Triple(
            "Bypassed",
            statusAmberBg(),
            statusAmberText()
        )
        isDownloadingSelected && downloadState.isPaused -> Triple(
            "Paused",
            statusAmberBg(),
            statusAmberText()
        )
        isDownloadingSelected -> Triple(
            "Downloading",
            statusAmberBg(),
            statusAmberText()
        )
        selectedLoadState == ModelLoadState.LOADED || selectedLoadState == ModelLoadState.ACTIVE -> Triple(
            "In RAM",
            statusGreenBg(),
            statusGreenText()
        )
        isSelectedDownloaded -> Triple(
            "Ready",
            statusGreenBg(),
            statusGreenText()
        )
        else -> Triple(
            "Not Downloaded",
            MaterialTheme.colorScheme.surface,
            MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    val subtitleText: String? = when {
        !settings.punctEnabled && !isPendingDownload ->
            null
        isAiBypassed && settings.isOpenAiApiEnabled ->
            "Bypassed by Cloud API"
        isAiBypassed ->
            "Bypassed by ${settings.selectedLlmModel.shortLabel}"
        else ->
            selectedChoice.summary
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Punctuation",
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp)
            )
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = badgeBg
            ) {
                Text(
                    text = badgeText,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = badgeFg,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }

        if (!subtitleText.isNullOrBlank()) {
            Text(
                text = subtitleText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SelectableModelOptionChip(
                title = "Off",
                subtitle = "Raw",
                selected = !settings.punctEnabled && !isPendingDownload,
                isCached = false,
                modifier = Modifier.weight(1f),
                onClick = onSelectOff
            )
            PunctuationModelChoice.entries.forEach { choice ->
                val model = choice.desertAntModel
                val isSelected = (settings.punctEnabled && selectedChoice == choice) ||
                    (model in downloadState.pendingAutoEnableModels)
                SelectableModelOptionChip(
                    title = choice.shortLabel,
                    subtitle = "${model.sizeMb} MB",
                    selected = isSelected,
                    isCached = downloadedStatusMap[model] == true,
                    modifier = Modifier.weight(1f),
                    onClick = { onSelectChoice(choice) }
                )
            }
        }

        if (settings.punctEnabled || isPendingDownload) {
            if (isDownloadingSelected) {
                ModelDownloadProgressSection(
                    activeDownloadState = downloadState,
                    onPause = onPauseDownload,
                    onResume = { onStartDownload(selectedModel) }
                )
            } else if (!isSelectedDownloaded && !isAiBypassed) {
                OutlinedButton(
                    onClick = { onStartDownload(selectedModel) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Default.CloudDownload,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Download ${selectedChoice.shortLabel} (${selectedModel.sizeMb} MB)")
                }
            }

            if (downloadState.errorMessage != null && downloadState.activeModel == selectedModel) {
                Text(
                    text = downloadState.errorMessage ?: "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
                Button(
                    onClick = { onStartDownload(selectedModel) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Resume")
                }
            }
        }
    }
}

@Composable
private fun SelectableModelOptionChip(
    title: String,
    subtitle: String,
    selected: Boolean,
    isCached: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surface
    }
    val contentColor = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val subtitleColor = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = containerColor,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = contentColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                if (isCached) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = "Downloaded",
                        tint = statusGreenText(),
                        modifier = Modifier.size(12.dp)
                    )
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = subtitleColor,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> ModelSettingChipGroup(
    label: String,
    items: List<T>,
    selected: T,
    labelOf: (T) -> String,
    onSelect: (T) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items.forEach { item ->
                FilterChip(
                    selected = item == selected,
                    onClick = { onSelect(item) },
                    label = { Text(labelOf(item), maxLines = 1, softWrap = false) }
                )
            }
        }
    }
}

@Composable
private fun AiFormatterModeCard(
    title: String,
    subtitle: String,
    selected: Boolean,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surface
    }
    val contentColor = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val subtitleColor = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = containerColor,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = subtitleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun statusGreenText(): Color =
    if (MaterialTheme.colorScheme.background.luminance() < 0.5f) {
        Color(0xFF81C784)
    } else {
        Color(0xFF1B5E20)
    }

@Composable
private fun statusGreenBg(): Color =
    if (MaterialTheme.colorScheme.background.luminance() < 0.5f) {
        Color(0xFF1B5E20).copy(alpha = 0.45f)
    } else {
        Color(0xFF2E7D32).copy(alpha = 0.14f)
    }

@Composable
private fun statusAmberText(): Color =
    if (MaterialTheme.colorScheme.background.luminance() < 0.5f) {
        Color(0xFFFFB74D)
    } else {
        Color(0xFFE65100)
    }

@Composable
private fun statusAmberBg(): Color =
    if (MaterialTheme.colorScheme.background.luminance() < 0.5f) {
        Color(0xFFE65100).copy(alpha = 0.28f)
    } else {
        Color(0xFFEF6C00).copy(alpha = 0.14f)
    }

private fun formatStorageBytesLabel(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val gb = bytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
    if (gb >= 1.0) {
        return String.format(Locale.US, "%.2f GB", gb)
    }
    val mb = (bytes.toDouble() / (1024.0 * 1024.0)).roundToInt().coerceAtLeast(1)
    return "$mb MB"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SttEnginePickerSheet(
    settings: ModelSettings,
    activeEngine: SttEngine,
    downloadedStatusMap: Map<DesertAntModel, Boolean>,
    anyVariantDownloadedMap: Map<DesertAntModel, Boolean>,
    onSelectEngine: (SttEngine) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Speech Recognition Engine",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            SttEngineCategory.entries.forEach { category ->
                val engines = SttEngine.entries.filter { it.category == category }
                if (engines.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = category.label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        engines.forEach { engine ->
                            val cardSubtitle = when (engine) {
                                SttEngine.STT_API -> if (settings.isSttApiConfigured) {
                                    "API · ${settings.sttApiModel.trim()}"
                                } else {
                                    engine.shortSummary
                                }
                                SttEngine.VOZ_EAR -> "25 langs · Default"
                                else -> engine.shortSummary
                            }
                            val cardDownloaded = when (engine) {
                                SttEngine.STT_API -> settings.isSttApiConfigured
                                SttEngine.VOZ_EAR ->
                                    anyVariantDownloadedMap[DesertAntModel.VOZ] == true ||
                                        downloadedStatusMap[DesertAntModel.VOZ] == true
                                else -> engine.desertAntModel?.let { sttModel ->
                                    anyVariantDownloadedMap[sttModel] == true ||
                                        downloadedStatusMap[sttModel] == true
                                } == true
                            }
                            ModelPickerOptionCard(
                                title = engine.title,
                                badgeText = engine.badgeText,
                                subtitle = cardSubtitle,
                                sizeMbLabel = ModelSettings.formatModelSizeMb(
                                    settings.estimatedSttEngineSizeMb(engine)
                                ),
                                isSelected = engine == activeEngine,
                                isDownloaded = cardDownloaded,
                                onClick = { onSelectEngine(engine) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LocalAiModelPickerSheet(
    selectedLlm: LlmModelChoice,
    downloadedStatusMap: Map<DesertAntModel, Boolean>,
    onSelectLlm: (LlmModelChoice) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Local AI Model",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            LlmModelChoice.entries.forEach { choice ->
                ModelPickerOptionCard(
                    title = choice.title,
                    badgeText = choice.badgeLabel,
                    subtitle = choice.description,
                    sizeMbLabel = ModelSettings.formatModelSizeMb(choice.desertAntModel.sizeMb),
                    isSelected = selectedLlm == choice,
                    isDownloaded = downloadedStatusMap[choice.desertAntModel] == true,
                    onClick = { onSelectLlm(choice) }
                )
            }
        }
    }
}

@Composable
private fun ModelPickerOptionCard(
    title: String,
    badgeText: String,
    subtitle: String,
    sizeMbLabel: String,
    isSelected: Boolean,
    isDownloaded: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        },
        border = BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = if (isSelected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    CapabilityBadge(
                        text = badgeText,
                        emphasized = isSelected
                    )
                }
                if (isSelected) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = "Selected",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (isDownloaded) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = "Downloaded",
                            tint = statusGreenText(),
                            modifier = Modifier.size(13.dp)
                        )
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = sizeMbLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
private fun <T> GenericVariantPillRow(
    variants: List<T>,
    selectedVariant: T,
    cachedVariants: Set<T>,
    labelOf: (T) -> String,
    onSelectVariant: (T) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        variants.forEach { variant ->
            val isSelected = selectedVariant == variant
            val isCached = variant in cachedVariants
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onSelectVariant(variant) },
                shape = RoundedCornerShape(10.dp),
                color = if (isSelected) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surface
                },
                border = BorderStroke(
                    width = if (isSelected) 1.5.dp else 1.dp,
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.outlineVariant
                    }
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp, horizontal = 4.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isCached) {
                        Box(
                            modifier = Modifier
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isSelected) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        statusGreenText()
                                    }
                                )
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                    }
                    Text(
                        text = labelOf(variant),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

@Composable
private fun VariantSelectorHeaderRow(hasCachedVariants: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "Quantization",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold
        )
        if (hasCachedVariants) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(statusGreenText())
                )
                Text(
                    text = "Cached",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
internal fun ParakeetV3VariantSelector(
    selectedVariant: ParakeetV3Variant,
    cachedVariants: Set<ParakeetV3Variant>,
    detectedSoc: ParakeetV3AotSoc?,
    onSelectVariant: (ParakeetV3Variant) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        VariantSelectorHeaderRow(hasCachedVariants = cachedVariants.isNotEmpty())
        GenericVariantPillRow(
            variants = ParakeetV3Variant.entries,
            selectedVariant = selectedVariant,
            cachedVariants = cachedVariants,
            labelOf = { it.shortLabel },
            onSelectVariant = onSelectVariant
        )
        val summaryText = if (selectedVariant == ParakeetV3Variant.LITERT_NPU) {
            val exynosSoc = remember { ExynosAotSoc.detectCurrentDevice() }
            val npuProfile = remember { NpuHardwareManager.detectHardwareProfile() }
            val hasOnDeviceJit = npuProfile.vendor == NpuVendor.QUALCOMM_HEXAGON ||
                npuProfile.vendor == NpuVendor.MEDIATEK_NEUROPILOT ||
                npuProfile.vendor == NpuVendor.GOOGLE_TENSOR
            when {
                detectedSoc != null ->
                    "${selectedVariant.approxSizeLabel} · ${selectedVariant.summary} · ${detectedSoc.chipDisplayName}"
                hasOnDeviceJit ->
                    "~587 MB · On-device NPU JIT · ${npuProfile.npuArchitecture}"
                exynosSoc != null ->
                    "~587 MB · Exynos ENN / GPU OpenCL · ${exynosSoc.chipDisplayName}"
                else ->
                    "${selectedVariant.approxSizeLabel} · ${selectedVariant.summary} · Fallback: LiteRT INT8"
            }
        } else {
            "${selectedVariant.approxSizeLabel} · ${selectedVariant.summary}"
        }
        Text(
            text = summaryText,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
internal fun FluidSpeechProVariantSelector(
    selectedVariant: FluidSpeechProVariant,
    cachedVariants: Set<FluidSpeechProVariant>,
    onSelectVariant: (FluidSpeechProVariant) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        VariantSelectorHeaderRow(hasCachedVariants = cachedVariants.isNotEmpty())
        GenericVariantPillRow(
            variants = FluidSpeechProVariant.entries,
            selectedVariant = selectedVariant,
            cachedVariants = cachedVariants,
            labelOf = { it.shortLabel },
            onSelectVariant = onSelectVariant
        )
        Text(
            text = "${selectedVariant.approxSizeLabel} · ${selectedVariant.summary}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
internal fun WhisperVariantSelector(
    family: WhisperModelFamily,
    selectedVariant: WhisperVariant,
    cachedVariants: Set<WhisperVariant>,
    onSelectVariant: (WhisperVariant) -> Unit
) {
    val supported = family.supportedVariants()
    val onnxRow = supported.filter { it.runtime == WhisperRuntime.ONNX }
    val liteRtRow = supported.filter { it.runtime == WhisperRuntime.LITERT }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        VariantSelectorHeaderRow(hasCachedVariants = cachedVariants.isNotEmpty())
        if (onnxRow.isNotEmpty()) {
            GenericVariantPillRow(
                variants = onnxRow,
                selectedVariant = selectedVariant,
                cachedVariants = cachedVariants,
                labelOf = { it.shortLabel },
                onSelectVariant = onSelectVariant
            )
        }
        if (liteRtRow.isNotEmpty()) {
            GenericVariantPillRow(
                variants = liteRtRow,
                selectedVariant = selectedVariant,
                cachedVariants = cachedVariants,
                labelOf = { it.shortLabel },
                onSelectVariant = onSelectVariant
            )
        }
        Text(
            text = "${family.approxSizeLabel(selectedVariant)} · ${selectedVariant.summary}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun VariantDownloadControlBlock(
    activeDownloadState: DownloadSessionState?,
    isSelectedVariantDownloaded: Boolean,
    isDownloadingSelectedVariant: Boolean,
    hasSelectedVariantError: Boolean,
    errorMessage: String?,
    downloadButtonText: String,
    onDownloadSelected: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit
) {
    if (activeDownloadState != null) {
        ModelDownloadProgressSection(
            activeDownloadState = activeDownloadState,
            onPause = onPause,
            onResume = onResume
        )
    }
    if (!isSelectedVariantDownloaded && !isDownloadingSelectedVariant && !hasSelectedVariantError) {
        OutlinedButton(
            onClick = onDownloadSelected,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(
                imageVector = Icons.Default.CloudDownload,
                contentDescription = null,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(downloadButtonText)
        }
    }
    if (hasSelectedVariantError) {
        Text(
            text = errorMessage ?: "",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error
        )
        Button(
            onClick = onResume,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(imageVector = Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Resume")
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WhisperLanguagePickerSheet(
    selectedLanguage: String,
    onSelectLanguage: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var query by remember { mutableStateOf("") }
    val filtered = remember(query) {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) {
            WHISPER_SUPPORTED_LANGUAGES
        } else {
            WHISPER_SUPPORTED_LANGUAGES.filter { code ->
                code.contains(q) ||
                    ModelSettings.languageDisplayName(code).lowercase(Locale.ROOT).contains(q)
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Whisper Language",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search language or ISO code") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(filtered, key = { it }) { code ->
                    val isSelected = code == selectedLanguage
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSelectLanguage(code) },
                        shape = RoundedCornerShape(10.dp),
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                        },
                        border = BorderStroke(
                            width = if (isSelected) 1.5.dp else 1.dp,
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            }
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${ModelSettings.languageDisplayName(code)} (${code.uppercase(Locale.ROOT)})",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                            )
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = "Selected",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun <T> StorageVariantListBlock(
    variants: List<T>,
    isEngineActive: Boolean,
    isDeletingStorage: Boolean,
    labelOf: (T) -> String,
    bytesOf: (T) -> Long,
    isCompleteOf: (T) -> Boolean,
    isActiveOf: (T) -> Boolean,
    canDeleteOf: (T) -> Boolean,
    onUse: (T) -> Unit,
    onDelete: (T) -> Unit
) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
    Text(
        text = "Quantizations",
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        variants.forEach { variant ->
            val variantBytes = bytesOf(variant)
            val isComplete = isCompleteOf(variant)
            val isActive = isActiveOf(variant)
            val canDelete = canDeleteOf(variant)
            val stateLabel = when {
                isActive -> "Active"
                !canDelete -> "Shared Core"
                isComplete -> "Cached"
                else -> "Partial"
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = labelOf(variant),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (isActive) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        }
                    ) {
                        Text(
                            text = stateLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isActive) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                        )
                    }
                    Text(
                        text = formatStorageBytesLabel(variantBytes),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (isActive) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = "Active quantization",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                } else {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (isEngineActive && isComplete) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(enabled = !isDeletingStorage) {
                                        onUse(variant)
                                    }
                            ) {
                                Text(
                                    text = "Use",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                        if (canDelete) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(enabled = !isDeletingStorage) {
                                        onDelete(variant)
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.DeleteOutline,
                                        contentDescription = "Delete ${labelOf(variant)} quantization",
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = "Delete",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        } else {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = "Shared core files",
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun clearAotCachesForDesertModel(context: Context, model: DesertAntModel) {
    when (model) {
        DesertAntModel.VOZ -> {
            OnDeviceAotCompiler.clearCompiledCache(context, "stt_voz_litert_fp16")
            runCatching {
                DesertAntModelStorage.deleteModelDirectoryTree(
                    java.io.File(context.applicationContext.noBackupFilesDir, "litert_persistent_cache/voz_litert_fp16")
                )
                DesertAntModelStorage.deleteModelDirectoryTree(
                    java.io.File(context.applicationContext.noBackupFilesDir, "desertant_cache/voz_gpu")
                )
            }
        }
        DesertAntModel.PARAKEET_ULTRA -> OnDeviceAotCompiler.clearCachesForModelPrefix(context, "stt_parakeet_ultra_")
        DesertAntModel.COHERE_TRANSCRIBE_2_NANO -> OnDeviceAotCompiler.clearCachesForModelPrefix(context, "stt_cohere_")
        DesertAntModel.PARAKEET_V3 -> OnDeviceAotCompiler.clearCachesForModelPrefix(context, "stt_parakeet_v3_")
        DesertAntModel.FLUID_SPEECH_PRO -> OnDeviceAotCompiler.clearCachesForModelPrefix(context, "stt_fluid_speech_pro_")
        DesertAntModel.WHISPER_LARGE_V3_TURBO,
        DesertAntModel.WHISPER_LARGE_V3,
        DesertAntModel.WHISPER_MEDIUM,
        DesertAntModel.WHISPER_SMALL -> OnDeviceAotCompiler.clearCachesForModelPrefix(context, "stt_${model.id}_")
        DesertAntModel.PARAKEET_REDUX -> OnDeviceAotCompiler.clearCompiledCache(context, "stt_parakeet_redux")
        DesertAntModel.CANARY_1B_V2 -> OnDeviceAotCompiler.clearCompiledCache(context, "stt_canary_1b_v2")
        DesertAntModel.NEMOTRON_3_5_INT8 -> OnDeviceAotCompiler.clearCachesForModelPrefix(context, "stt_nemotron_")
        DesertAntModel.CLEANUP_TAGGER_V3_1,
        DesertAntModel.S1_MINI,
        DesertAntModel.GEMMA_4_E2B -> OnDeviceAotCompiler.clearCompiledCache(context, "llm_${model.id}")
        else -> Unit
    }
}

@Composable
private fun VozVariantSelector(
    selectedVariant: VozVariant,
    cachedVariants: Set<VozVariant>,
    onSelectVariant: (VozVariant) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "Model variant",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            VozVariant.entries.forEach { variant ->
                val isSelected = variant == selectedVariant
                val isCached = variant in cachedVariants
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surface
                    },
                    border = BorderStroke(
                        width = if (isSelected) 1.5.dp else 1.dp,
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outlineVariant
                        }
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onSelectVariant(variant) }
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = variant.displayLabel,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (isCached) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = "Downloaded",
                                    tint = statusGreenText(),
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                        Text(
                            text = if (variant == VozVariant.ANT_INT8) {
                                "Fast load · ${variant.sizeMb} MB"
                            } else {
                                "AoT cache · ${ModelSettings.formatModelSizeMb(variant.sizeMb)}"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OnDeviceAotCompileCard(
    target: AotCompileTarget,
    isModelDownloaded: Boolean,
    compileSession: AotCompileSessionState,
    refreshTick: Int,
    smartPipeline: SmartPipeline,
    onStateChanged: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var aotInfo by remember(target.targetKey) { mutableStateOf<AotCompiledInfo?>(null) }

    LaunchedEffect(
        target.targetKey,
        refreshTick,
        compileSession.isCompiling,
        compileSession.activeTargetKey
    ) {
        val loaded = withContext(Dispatchers.IO) {
            OnDeviceAotCompiler.inspectStatus(context, target)
        }
        aotInfo = loaded
    }

    val info = aotInfo
    val isThisCompiling = compileSession.isCompiling && compileSession.activeTargetKey == target.targetKey
    if (!isThisCompiling && info == null) {
        return
    }
    val effectiveState = if (isThisCompiling) AotCompileState.COMPILING else info!!.state
    if (effectiveState == AotCompileState.UNSUPPORTED) {
        return
    }

    val badgeText = when (effectiveState) {
        AotCompileState.COMPILING -> "Compiling..."
        AotCompileState.PRECOMPILED_AOT -> "Pre-compiled AoT"
        AotCompileState.COMPILED -> "AoT Ready"
        AotCompileState.STALE -> "Stale"
        AotCompileState.FAILED -> "Failed"
        AotCompileState.NOT_COMPILED -> "Not Compiled"
        AotCompileState.UNSUPPORTED -> return
    }
    val badgeEmphasized = effectiveState == AotCompileState.PRECOMPILED_AOT ||
        effectiveState == AotCompileState.COMPILED ||
        effectiveState == AotCompileState.COMPILING

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "On-Device AoT",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                CapabilityBadge(
                    text = badgeText,
                    emphasized = badgeEmphasized
                )
            }

            if (isThisCompiling) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    text = compileSession.statusMessage.ifBlank { "Compiling ${target.displayName}..." },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                val hardwareSummary = remember(target.targetKey) {
                    OnDeviceAotCompiler.hardwareAoTCapabilitySummary(context)
                }
                val detailText = when (effectiveState) {
                    AotCompileState.PRECOMPILED_AOT -> {
                        val sizeStr = info?.cacheBytes?.let { formatStorageBytesLabel(it) } ?: ""
                        "Using pre-compiled ${info?.backendLabel ?: "NPU"} AoT binary${if (sizeStr.isNotEmpty()) " ($sizeStr)" else ""}."
                    }
                    AotCompileState.COMPILED -> {
                        val sizeStr = info?.cacheBytes?.let { formatStorageBytesLabel(it) } ?: ""
                        val durStr = if ((info?.compileDurationMs ?: 0L) > 0L) {
                            String.format(Locale.US, " · %.1fs", (info?.compileDurationMs ?: 0L) / 1000.0)
                        } else ""
                        "${info?.backendLabel ?: info?.artifactKind?.label ?: "AoT"} · $sizeStr$durStr"
                    }
                    AotCompileState.FAILED -> info?.errorMessage ?: "On-device AoT compilation failed."
                    else -> hardwareSummary
                }
                Text(
                    text = detailText,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (effectiveState == AotCompileState.FAILED) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
                if (effectiveState == AotCompileState.COMPILED && !info?.errorMessage.isNullOrBlank()) {
                    Text(
                        text = info?.errorMessage ?: "",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (effectiveState != AotCompileState.PRECOMPILED_AOT) {
                val showClear = !isThisCompiling && info != null &&
                    (info.cacheBytes > 0L ||
                        effectiveState == AotCompileState.FAILED ||
                        effectiveState == AotCompileState.STALE)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = {
                            OnDeviceAotCompiler.compileTargetAsync(
                                context = context,
                                target = target,
                                smartPipeline = smartPipeline,
                                onFinished = {
                                    scope.launch(Dispatchers.Main) {
                                        onStateChanged()
                                    }
                                }
                            )
                        },
                        enabled = isModelDownloaded && !compileSession.isCompiling,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Bolt,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            when {
                                isThisCompiling -> "Compiling..."
                                effectiveState == AotCompileState.STALE || effectiveState == AotCompileState.FAILED -> "Recompile AoT"
                                else -> "Compile AoT"
                            }
                        )
                    }
                    if (showClear) {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        OnDeviceAotCompiler.clearCompiledCache(context, target.targetKey)
                                    }
                                    onStateChanged()
                                }
                            }
                        ) {
                            Text("Clear")
                        }
                    }
                }
            }
        }
    }
}
