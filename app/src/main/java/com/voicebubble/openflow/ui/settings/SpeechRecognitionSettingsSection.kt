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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import com.voicebubble.openflow.core.speech.CompiledNpuModelInfo
import com.voicebubble.openflow.core.speech.FlowFieldContext
import com.voicebubble.openflow.core.speech.GemmaTextProcessor
import com.voicebubble.openflow.core.speech.LlmBenchmarkResult
import com.voicebubble.openflow.core.speech.LlmSinglePassMetrics
import com.voicebubble.openflow.core.speech.ModelLoadState
import com.voicebubble.openflow.core.speech.NpuCompileState
import com.voicebubble.openflow.core.speech.NpuHardwareManager
import com.voicebubble.openflow.core.speech.NpuVendor
import com.voicebubble.openflow.core.speech.OnDeviceNpuCompiler
import com.voicebubble.openflow.core.speech.OpenAiCompatibleClient
import com.voicebubble.openflow.core.speech.PipelinePhase
import com.voicebubble.openflow.core.speech.SmartPipeline
import com.voicebubble.openflow.settings.Cleanup1Tone
import com.voicebubble.openflow.settings.CohereTranscribeVariant
import com.voicebubble.openflow.settings.CohereTranscriptMode
import com.voicebubble.openflow.settings.DesertAntModel
import com.voicebubble.openflow.settings.DesertAntModelStorage
import com.voicebubble.openflow.settings.DownloadSessionState
import com.voicebubble.openflow.settings.GemmaPromptPreset
import com.voicebubble.openflow.settings.HardwareAccelerator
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
import com.voicebubble.openflow.settings.PunctuationModelChoice
import com.voicebubble.openflow.settings.S1MiniContextMode
import com.voicebubble.openflow.settings.S1MiniStructure
import com.voicebubble.openflow.settings.S1MiniStyling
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpeechRecognitionSettingsSection(
    settings: ModelSettings,
    onSettingsChanged: (ModelSettings) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val smartPipeline = remember { SmartPipeline.getInstance(context) }
    val downloadState by ModelDownloadManager.sessionState.collectAsState()
    val npuCompileState by OnDeviceNpuCompiler.compileState.collectAsState()
    val pipelineStatus by smartPipeline.pipelineStatus.collectAsState()
    val storageVersion by DesertAntModelStorage.storageVersion.collectAsState()

    var storageRefreshTick by remember { mutableIntStateOf(0) }
    var newVocabInput by remember { mutableStateOf("") }
    var customPromptDraft by remember { mutableStateOf(settings.gemmaCustomPrompt) }
    LaunchedEffect(settings.gemmaCustomPrompt) {
        if (customPromptDraft != settings.gemmaCustomPrompt) {
            customPromptDraft = settings.gemmaCustomPrompt
        }
    }

    val downloadedStatusMap = remember { mutableStateMapOf<DesertAntModel, Boolean>() }
    val diskBytesMap = remember { mutableStateMapOf<DesertAntModel, Long>() }
    var cachedNemotronChunks by remember { mutableStateOf<Set<NemotronChunkSize>>(emptySet()) }
    var nemotronChunkBytesMap by remember { mutableStateOf<Map<NemotronChunkSize, Long>>(emptyMap()) }
    var nemotronSharedCoreBytes by remember { mutableStateOf(0L) }
    var cachedParakeetVariants by remember { mutableStateOf<Set<ParakeetUltraVariant>>(emptySet()) }
    var parakeetVariantBytesMap by remember { mutableStateOf<Map<ParakeetUltraVariant, Long>>(emptyMap()) }
    var parakeetSharedCoreBytes by remember { mutableStateOf(0L) }
    var cachedCohereVariants by remember { mutableStateOf<Set<CohereTranscribeVariant>>(emptySet()) }
    var cohereVariantBytesMap by remember { mutableStateOf<Map<CohereTranscribeVariant, Long>>(emptyMap()) }
    var cohereSharedCoreBytes by remember { mutableStateOf(0L) }
    var isDeletingStorage by remember { mutableStateOf(false) }
    var storageActionFeedback by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(
        settings,
        storageRefreshTick,
        storageVersion,
        downloadState.isRunning,
        downloadState.isCompleted,
        downloadState.pendingAutoEnableModels,
        downloadState.activeNemotronChunkSize,
        downloadState.activeParakeetVariant,
        downloadState.activeCohereVariant
    ) {
        val bundle = withContext(Dispatchers.IO) {
            val loaded = ModelSettings.load(context)
            val diskStatus = DesertAntModel.entries.associateWith { model ->
                when (model) {
                    DesertAntModel.NEMOTRON_3_5_INT8 ->
                        DesertAntModelStorage.isNemotronChunkDownloaded(context, loaded.nemotronChunkSize)
                    DesertAntModel.PARAKEET_ULTRA ->
                        DesertAntModelStorage.isParakeetVariantDownloaded(context, loaded.parakeetUltraVariant)
                    DesertAntModel.COHERE_TRANSCRIBE_2_NANO ->
                        DesertAntModelStorage.isCohereVariantDownloaded(context, loaded.cohereTranscribeVariant)
                    else ->
                        DesertAntModelStorage.isModelDownloaded(context, model)
                }
            }
            val diskBytes = DesertAntModel.entries.associateWith { model ->
                DesertAntModelStorage.modelCacheDirectoryBytes(context, model)
            }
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
            SnapshotRefreshBundle(
                settings = loaded,
                downloaded = diskStatus,
                bytes = diskBytes,
                nemotronChunks = chunks,
                nemotronChunkBytes = chunkBytes,
                nemotronSharedCoreBytes = sharedCoreBytes,
                parakeetVariants = parakeetVariants,
                parakeetVariantBytes = parakeetVariantBytes,
                parakeetSharedCoreBytes = parakeetSharedBytes,
                cohereVariants = cohereVariants,
                cohereVariantBytes = cohereVariantBytes,
                cohereSharedCoreBytes = cohereSharedBytes
            )
        }
        if (bundle.settings != settings) {
            onSettingsChanged(bundle.settings)
        }
        downloadedStatusMap.clear()
        downloadedStatusMap.putAll(bundle.downloaded)
        diskBytesMap.clear()
        diskBytesMap.putAll(bundle.bytes)
        cachedNemotronChunks = bundle.nemotronChunks
        nemotronChunkBytesMap = bundle.nemotronChunkBytes
        nemotronSharedCoreBytes = bundle.nemotronSharedCoreBytes
        cachedParakeetVariants = bundle.parakeetVariants
        parakeetVariantBytesMap = bundle.parakeetVariantBytes
        parakeetSharedCoreBytes = bundle.parakeetSharedCoreBytes
        cachedCohereVariants = bundle.cohereVariants
        cohereVariantBytesMap = bundle.cohereVariantBytes
        cohereSharedCoreBytes = bundle.cohereSharedCoreBytes
        smartPipeline.refreshStatusSnapshotAsync()
    }
    val downloadedCount = downloadedStatusMap.values.count { it }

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
                    val nextNemotron = if (DesertAntModel.NEMOTRON_3_5_INT8 in deletedModels) {
                        false
                    } else {
                        settings.nemotronLiveModeEnabled
                    }
                    val nextParakeet = if (DesertAntModel.PARAKEET_ULTRA in deletedModels) {
                        false
                    } else {
                        settings.parakeetUltraModeEnabled
                    }
                    val nextCohere = if (DesertAntModel.COHERE_TRANSCRIBE_2_NANO in deletedModels) {
                        false
                    } else {
                        settings.cohereTranscribeModeEnabled
                    }
                    val nextRedux = if (DesertAntModel.PARAKEET_REDUX in deletedModels) {
                        false
                    } else {
                        settings.parakeetReduxModeEnabled
                    }
                    if (nextEar != settings.earEnabled ||
                        nextPunct != settings.punctEnabled ||
                        nextGemma != settings.gemmaEnabled ||
                        nextNemotron != settings.nemotronLiveModeEnabled ||
                        nextParakeet != settings.parakeetUltraModeEnabled ||
                        nextCohere != settings.cohereTranscribeModeEnabled ||
                        nextRedux != settings.parakeetReduxModeEnabled
                    ) {
                        persistAndReload(
                            settings.copy(
                                earEnabled = nextEar,
                                punctEnabled = nextPunct,
                                gemmaEnabled = nextGemma,
                                nemotronLiveModeEnabled = nextNemotron,
                                parakeetUltraModeEnabled = nextParakeet,
                                cohereTranscribeModeEnabled = nextCohere,
                                parakeetReduxModeEnabled = nextRedux
                            )
                        )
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
                    if (remainingChunks.isEmpty() && settings.nemotronLiveModeEnabled) {
                        persistAndReload(settings.copy(nemotronLiveModeEnabled = false))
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
                                    deletedVariants.add(variant)
                                    freedBytes += variantFreed
                                }
                            }
                        }
                    }

                    val remainingVariants = withContext(Dispatchers.IO) {
                        DesertAntModelStorage.cachedOrPartialParakeetVariants(context)
                    }
                    if (remainingVariants.isEmpty() && settings.parakeetUltraModeEnabled) {
                        persistAndReload(settings.copy(parakeetUltraModeEnabled = false))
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
                                    deletedVariants.add(variant)
                                    freedBytes += variantFreed
                                }
                            }
                        }
                    }

                    val remainingVariants = withContext(Dispatchers.IO) {
                        DesertAntModelStorage.cachedOrPartialCohereVariants(context)
                    }
                    if (remainingVariants.isEmpty() && settings.cohereTranscribeModeEnabled) {
                        persistAndReload(settings.copy(cohereTranscribeModeEnabled = false))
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

    val freeAllUnusedStorageSafely: (List<DesertAntModel>, List<NemotronChunkSize>, List<ParakeetUltraVariant>, List<CohereTranscribeVariant>) -> Unit =
        { targetModels, targetChunks, targetParakeetVariants, targetCohereVariants ->
        if (!isDeletingStorage &&
            (targetModels.isNotEmpty() || targetChunks.isNotEmpty() || targetParakeetVariants.isNotEmpty() || targetCohereVariants.isNotEmpty())
        ) {
            scope.launch {
                isDeletingStorage = true
                storageActionFeedback = null
                try {
                    targetModels.forEach { ModelDownloadManager.cancelModelDownloadAndWait(it) }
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
                                    freedBytes += bytesBefore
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
                                    freedBytes += variantFreed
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
                    DesertAntModel.EAR -> settings.copy(earEnabled = false)
                    DesertAntModel.NEMOTRON_3_5_INT8 -> settings.copy(nemotronLiveModeEnabled = false)
                    DesertAntModel.PARAKEET_ULTRA -> settings.copy(parakeetUltraModeEnabled = false)
                    DesertAntModel.COHERE_TRANSCRIBE_2_NANO -> settings.copy(cohereTranscribeModeEnabled = false)
                    DesertAntModel.PARAKEET_REDUX -> settings.copy(parakeetReduxModeEnabled = false)
                    else -> settings
                }
                persistAndReload(updated)
            }
        } else if (model == DesertAntModel.NEMOTRON_3_5_INT8) {
            ModelDownloadManager.cancelAutoEnable(DesertAntModel.PARAKEET_ULTRA)
            ModelDownloadManager.cancelAutoEnable(DesertAntModel.COHERE_TRANSCRIBE_2_NANO)
            ModelDownloadManager.cancelAutoEnable(DesertAntModel.PARAKEET_REDUX)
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
        } else if (model == DesertAntModel.EAR && settings.remoteEarEnabled && settings.isRemoteEarConfigured) {
            persistAndReload(settings.copy(earEnabled = true))
        } else {
            scope.launch {
                val alreadyDownloaded = withContext(Dispatchers.IO) {
                    DesertAntModelStorage.isModelDownloaded(context, model)
                }
                if (alreadyDownloaded) {
                    if (model.isLlmModel) {
                        ModelDownloadManager.cancelAllLlmAutoEnables()
                        val llmChoice = LlmModelChoice.fromDesertAntModel(model) ?: settings.selectedLlmModel
                        val nextDisableThinking = if (llmChoice != settings.selectedLlmModel) {
                            llmChoice.defaultDisableThinking
                        } else {
                            settings.gemmaDisableThinking
                        }
                        persistAndReload(
                            settings.copy(
                                gemmaEnabled = true,
                                llmProvider = LlmProviderMode.LOCAL,
                                selectedLlmModel = llmChoice,
                                gemmaDisableThinking = nextDisableThinking
                            )
                        )
                    } else if (model.isPunctuationModel) {
                        ModelDownloadManager.cancelAllPunctAutoEnables()
                        val punctChoice = PunctuationModelChoice.fromDesertAntModel(model) ?: settings.selectedPunctModel
                        persistAndReload(
                            settings.copy(
                                punctEnabled = true,
                                selectedPunctModel = punctChoice
                            )
                        )
                    } else {
                        val updated = when (model) {
                            DesertAntModel.EAR -> settings.copy(earEnabled = true)
                            DesertAntModel.NEMOTRON_3_5_INT8 -> settings.copy(
                                nemotronLiveModeEnabled = true,
                                parakeetUltraModeEnabled = false,
                                cohereTranscribeModeEnabled = false,
                                parakeetReduxModeEnabled = false
                            )
                            DesertAntModel.PARAKEET_ULTRA -> settings.copy(
                                parakeetUltraModeEnabled = true,
                                nemotronLiveModeEnabled = false,
                                cohereTranscribeModeEnabled = false,
                                parakeetReduxModeEnabled = false
                            )
                            DesertAntModel.COHERE_TRANSCRIBE_2_NANO -> settings.copy(
                                cohereTranscribeModeEnabled = true,
                                nemotronLiveModeEnabled = false,
                                parakeetUltraModeEnabled = false,
                                parakeetReduxModeEnabled = false
                            )
                            DesertAntModel.PARAKEET_REDUX -> settings.copy(
                                parakeetReduxModeEnabled = true,
                                nemotronLiveModeEnabled = false,
                                parakeetUltraModeEnabled = false,
                                cohereTranscribeModeEnabled = false
                            )
                            else -> settings
                        }
                        persistAndReload(updated)
                    }
                } else {
                    if (model == DesertAntModel.PARAKEET_REDUX) {
                        ModelDownloadManager.cancelAutoEnable(DesertAntModel.NEMOTRON_3_5_INT8)
                        ModelDownloadManager.cancelAutoEnable(DesertAntModel.PARAKEET_ULTRA)
                        ModelDownloadManager.cancelAutoEnable(DesertAntModel.COHERE_TRANSCRIBE_2_NANO)
                        if (!settings.parakeetReduxModeEnabled ||
                            settings.nemotronLiveModeEnabled ||
                            settings.parakeetUltraModeEnabled ||
                            settings.cohereTranscribeModeEnabled
                        ) {
                            persistAndReload(
                                settings.copy(
                                    parakeetReduxModeEnabled = true,
                                    nemotronLiveModeEnabled = false,
                                    parakeetUltraModeEnabled = false,
                                    cohereTranscribeModeEnabled = false
                                )
                            )
                        }
                    } else if (model.isLlmModel) {
                        val llmChoice = LlmModelChoice.fromDesertAntModel(model) ?: settings.selectedLlmModel
                        val nextDisableThinking = if (llmChoice != settings.selectedLlmModel) {
                            llmChoice.defaultDisableThinking
                        } else {
                            settings.gemmaDisableThinking
                        }
                        ModelDownloadManager.cancelAllLlmAutoEnables(keepModel = model)
                        // Immediately unload any previously active LLM while downloading the newly chosen model
                        persistAndReload(
                            settings.copy(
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
                    ModelDownloadManager.startQueue(
                        context = context,
                        models = listOf(model),
                        autoEnableOnComplete = true,
                        onAllCompleted = {
                            storageRefreshTick++
                            val latest = ModelSettings.load(context)
                            onSettingsChanged(latest)
                            smartPipeline.reloadSettingsAsync(latest)
                            if (model.isLlmModel &&
                                latest.experimentalOnDeviceNpuCompilerEnabled &&
                                latest.selectedLlmModel.desertAntModel == model &&
                                latest.selectedLlmModel.runtimeBackend == LlmRuntimeBackend.LITERT_LM &&
                                !OnDeviceNpuCompiler.hasValidCompiledCache(context, latest.selectedLlmModel)
                            ) {
                                OnDeviceNpuCompiler.compileModelOnceAsync(
                                    context = context,
                                    llmChoice = latest.selectedLlmModel,
                                    smartPipeline = smartPipeline
                                )
                            }
                        }
                    )
                }
            }
        }
    }

    val isNemotronPendingDownload = DesertAntModel.NEMOTRON_3_5_INT8 in downloadState.pendingAutoEnableModels
    val isNemotronSelected = settings.nemotronLiveModeEnabled || isNemotronPendingDownload
    val activeNemotronChunkDisplay = if (downloadState.activeModel == DesertAntModel.NEMOTRON_3_5_INT8 &&
        (downloadState.isRunning || downloadState.isPaused)
    ) {
        downloadState.activeNemotronChunkSize ?: settings.nemotronChunkSize
    } else {
        settings.nemotronChunkSize
    }
    val isParakeetPendingDownload = DesertAntModel.PARAKEET_ULTRA in downloadState.pendingAutoEnableModels
    val isParakeetSelected = (settings.parakeetUltraModeEnabled || isParakeetPendingDownload) && !isNemotronSelected
    val activeParakeetVariantDisplay = settings.parakeetUltraVariant
    val isCoherePendingDownload = DesertAntModel.COHERE_TRANSCRIBE_2_NANO in downloadState.pendingAutoEnableModels
    val isCohereSelected = (settings.cohereTranscribeModeEnabled || isCoherePendingDownload) &&
        !isNemotronSelected &&
        !isParakeetSelected
    val isParakeetReduxPendingDownload = DesertAntModel.PARAKEET_REDUX in downloadState.pendingAutoEnableModels
    val isParakeetReduxSelected = (settings.parakeetReduxModeEnabled || isParakeetReduxPendingDownload) &&
        !isNemotronSelected &&
        !isParakeetSelected &&
        !isCohereSelected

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

        // 1. Top Speech Recognition Engine Dropdown Picker + Active Engine Supported Features
        var engineDropdownExpanded by remember { mutableStateOf(false) }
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

                Box(modifier = Modifier.fillMaxWidth()) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { engineDropdownExpanded = true },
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
                                        text = when {
                                            isNemotronSelected -> "Nemotron 3.5 Live"
                                            isParakeetSelected -> "Parakeet Ultra"
                                            isCohereSelected -> "Cohere Transcribe 2 Nano"
                                            isParakeetReduxSelected -> "Parakeet Redux"
                                            else -> "Voz + Ear"
                                        },
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    when {
                                        isNemotronSelected -> CapabilityBadge(
                                            text = "Beta",
                                            emphasized = true
                                        )
                                        isParakeetSelected -> CapabilityBadge(
                                            text = "NPU + ONNX",
                                            emphasized = true
                                        )
                                        isCohereSelected -> CapabilityBadge(
                                            text = "ONNX · 14 langs",
                                            emphasized = true
                                        )
                                        isParakeetReduxSelected -> CapabilityBadge(
                                            text = "Low RAM · 199 MB",
                                            emphasized = true
                                        )
                                        else -> CapabilityBadge(text = "Standard")
                                    }
                                }
                                Text(
                                    text = when {
                                        isNemotronSelected ->
                                            "${activeNemotronChunkDisplay.shortLabel} · Streaming"
                                        isParakeetSelected ->
                                            "${activeParakeetVariantDisplay.displayLabel} · 25 langs"
                                        isCohereSelected ->
                                            "${settings.cohereTranscribeVariant.shortLabel} · ${settings.cohereTranscriptMode.shortLabel} · ${if (settings.cohereAutoLanguage) "Auto" else settings.cohereLanguage.uppercase(Locale.ROOT)}"
                                        isParakeetReduxSelected ->
                                            "1.58-bit CPU · 25 langs"
                                        settings.isRemoteVozActive ->
                                            "Remote API"
                                        else ->
                                            "25 langs · On-device"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(
                                imageVector = Icons.Default.ArrowDropDown,
                                contentDescription = "Choose speech recognition engine",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    DropdownMenu(
                        expanded = engineDropdownExpanded,
                        onDismissRequest = { engineDropdownExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(
                                        text = "Voz + Ear",
                                        fontWeight = if (!isNemotronSelected && !isParakeetSelected && !isCohereSelected && !isParakeetReduxSelected) FontWeight.Bold else FontWeight.Medium
                                    )
                                    Text(
                                        text = "25 langs · Default",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            },
                            onClick = {
                                engineDropdownExpanded = false
                                ModelDownloadManager.cancelAutoEnable(DesertAntModel.NEMOTRON_3_5_INT8)
                                ModelDownloadManager.cancelAutoEnable(DesertAntModel.PARAKEET_ULTRA)
                                ModelDownloadManager.cancelAutoEnable(DesertAntModel.COHERE_TRANSCRIBE_2_NANO)
                                ModelDownloadManager.cancelAutoEnable(DesertAntModel.PARAKEET_REDUX)
                                if (settings.nemotronLiveModeEnabled ||
                                    settings.parakeetUltraModeEnabled ||
                                    settings.cohereTranscribeModeEnabled ||
                                    settings.parakeetReduxModeEnabled
                                ) {
                                    persistAndReload(
                                        settings.copy(
                                            nemotronLiveModeEnabled = false,
                                            parakeetUltraModeEnabled = false,
                                            cohereTranscribeModeEnabled = false,
                                            parakeetReduxModeEnabled = false
                                        )
                                    )
                                }
                            }
                        )
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(
                                        text = "Parakeet Ultra",
                                        fontWeight = if (isParakeetSelected) FontWeight.Bold else FontWeight.Medium
                                    )
                                    Text(
                                        text = "25 langs · NPU & ONNX",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            },
                            onClick = {
                                engineDropdownExpanded = false
                                ModelDownloadManager.cancelAutoEnable(DesertAntModel.NEMOTRON_3_5_INT8)
                                ModelDownloadManager.cancelAutoEnable(DesertAntModel.PARAKEET_ULTRA)
                                ModelDownloadManager.cancelAutoEnable(DesertAntModel.COHERE_TRANSCRIBE_2_NANO)
                                ModelDownloadManager.cancelAutoEnable(DesertAntModel.PARAKEET_REDUX)
                                if (!settings.parakeetUltraModeEnabled ||
                                    settings.nemotronLiveModeEnabled ||
                                    settings.cohereTranscribeModeEnabled ||
                                    settings.parakeetReduxModeEnabled
                                ) {
                                    persistAndReload(
                                        settings.copy(
                                            parakeetUltraModeEnabled = true,
                                            nemotronLiveModeEnabled = false,
                                            cohereTranscribeModeEnabled = false,
                                            parakeetReduxModeEnabled = false
                                        )
                                    )
                                }
                            }
                        )
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(
                                        text = "Parakeet Redux",
                                        fontWeight = if (isParakeetReduxSelected) FontWeight.Bold else FontWeight.Medium
                                    )
                                    Text(
                                        text = "199 MB · 25 langs · Low RAM",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            },
                            onClick = {
                                engineDropdownExpanded = false
                                ModelDownloadManager.cancelAutoEnable(DesertAntModel.NEMOTRON_3_5_INT8)
                                ModelDownloadManager.cancelAutoEnable(DesertAntModel.PARAKEET_ULTRA)
                                ModelDownloadManager.cancelAutoEnable(DesertAntModel.COHERE_TRANSCRIBE_2_NANO)
                                ModelDownloadManager.cancelAutoEnable(DesertAntModel.PARAKEET_REDUX)
                                if (!settings.parakeetReduxModeEnabled ||
                                    settings.nemotronLiveModeEnabled ||
                                    settings.parakeetUltraModeEnabled ||
                                    settings.cohereTranscribeModeEnabled
                                ) {
                                    persistAndReload(
                                        settings.copy(
                                            parakeetReduxModeEnabled = true,
                                            nemotronLiveModeEnabled = false,
                                            parakeetUltraModeEnabled = false,
                                            cohereTranscribeModeEnabled = false
                                        )
                                    )
                                }
                            }
                        )
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(
                                        text = "Cohere Transcribe 2 Nano",
                                        fontWeight = if (isCohereSelected) FontWeight.Bold else FontWeight.Medium
                                    )
                                    Text(
                                        text = "14 langs · Verbatim / Clean",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            },
                            onClick = {
                                engineDropdownExpanded = false
                                ModelDownloadManager.cancelAutoEnable(DesertAntModel.NEMOTRON_3_5_INT8)
                                ModelDownloadManager.cancelAutoEnable(DesertAntModel.PARAKEET_ULTRA)
                                ModelDownloadManager.cancelAutoEnable(DesertAntModel.COHERE_TRANSCRIBE_2_NANO)
                                ModelDownloadManager.cancelAutoEnable(DesertAntModel.PARAKEET_REDUX)
                                if (!settings.cohereTranscribeModeEnabled ||
                                    settings.nemotronLiveModeEnabled ||
                                    settings.parakeetUltraModeEnabled ||
                                    settings.parakeetReduxModeEnabled
                                ) {
                                    persistAndReload(
                                        settings.copy(
                                            cohereTranscribeModeEnabled = true,
                                            nemotronLiveModeEnabled = false,
                                            parakeetUltraModeEnabled = false,
                                            parakeetReduxModeEnabled = false
                                        )
                                    )
                                }
                            }
                        )
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(
                                        text = "Nemotron 3.5 Live",
                                        fontWeight = if (isNemotronSelected) FontWeight.Bold else FontWeight.Medium
                                    )
                                    Text(
                                        text = "40 locales · Live streaming",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            },
                            onClick = {
                                engineDropdownExpanded = false
                                ModelDownloadManager.cancelAutoEnable(DesertAntModel.PARAKEET_ULTRA)
                                ModelDownloadManager.cancelAutoEnable(DesertAntModel.COHERE_TRANSCRIBE_2_NANO)
                                ModelDownloadManager.cancelAutoEnable(DesertAntModel.PARAKEET_REDUX)
                                if (!isNemotronSelected) {
                                    handleOptionalToggle(DesertAntModel.NEMOTRON_3_5_INT8, true)
                                }
                            }
                        )
                    }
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
                                ModelDownloadManager.cancelAutoEnable(DesertAntModel.NEMOTRON_3_5_INT8)
                                ModelDownloadManager.cancelAutoEnable(DesertAntModel.COHERE_TRANSCRIBE_2_NANO)
                                ModelDownloadManager.cancelAutoEnable(DesertAntModel.PARAKEET_REDUX)
                                if (!settings.parakeetUltraModeEnabled ||
                                    settings.parakeetUltraVariant != targetVariant ||
                                    settings.nemotronLiveModeEnabled ||
                                    settings.cohereTranscribeModeEnabled ||
                                    settings.parakeetReduxModeEnabled
                                ) {
                                    persistAndReload(
                                        settings.copy(
                                            parakeetUltraModeEnabled = true,
                                            parakeetUltraVariant = targetVariant,
                                            nemotronLiveModeEnabled = false,
                                            cohereTranscribeModeEnabled = false,
                                            parakeetReduxModeEnabled = false
                                        )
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
                                ModelDownloadManager.cancelAutoEnable(DesertAntModel.NEMOTRON_3_5_INT8)
                                ModelDownloadManager.cancelAutoEnable(DesertAntModel.PARAKEET_ULTRA)
                                ModelDownloadManager.cancelAutoEnable(DesertAntModel.PARAKEET_REDUX)
                                if (!settings.cohereTranscribeModeEnabled ||
                                    settings.cohereTranscribeVariant != targetVariant ||
                                    settings.nemotronLiveModeEnabled ||
                                    settings.parakeetUltraModeEnabled ||
                                    settings.parakeetReduxModeEnabled
                                ) {
                                    persistAndReload(
                                        settings.copy(
                                            cohereTranscribeModeEnabled = true,
                                            cohereTranscribeVariant = targetVariant,
                                            nemotronLiveModeEnabled = false,
                                            parakeetUltraModeEnabled = false,
                                            parakeetReduxModeEnabled = false
                                        )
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
                            text = "Cohere Transcribe 2 Nano by Cohere Labs (Apache-2.0) · ONNX CPU",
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
                } else {
                    // Voz (Local or Remote API)
                    val vozTitle = if (settings.isRemoteVozActive) {
                        "Voz (Remote API)"
                    } else {
                        "Voz (${DesertAntModel.VOZ.sizeMb} MB)"
                    }
                    val vozSubtitle = when {
                        settings.isRemoteVozActive ->
                            "API · ${settings.remoteVozModel.trim()}"
                        settings.remoteVozEnabled ->
                            "Set URL & model below"
                        else ->
                            "Speech · 25 langs"
                    }
                    ModelToggleItem(
                        title = vozTitle,
                        subtitle = vozSubtitle,
                        loadState = pipelineStatus.modelStates[DesertAntModel.VOZ],
                        checked = true,
                        enabled = false,
                        isLocked = true,
                        activeDownloadState = if (!settings.isRemoteVozActive && downloadState.activeModel == DesertAntModel.VOZ && (downloadState.isRunning || downloadState.isPaused)) downloadState else null,
                        onPause = { ModelDownloadManager.pauseDownloads() },
                        onResume = { handleOptionalToggle(DesertAntModel.VOZ, true) },
                        onCheckedChange = {}
                    )
                    if (!settings.isRemoteVozActive &&
                        downloadedStatusMap[DesertAntModel.VOZ] == false &&
                        downloadState.activeModel != DesertAntModel.VOZ
                    ) {
                        OutlinedButton(
                            onClick = {
                                ModelDownloadManager.startQueue(
                                    context = context,
                                    models = listOf(DesertAntModel.VOZ),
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
                            Text("Download Voz (${DesertAntModel.VOZ.sizeMb} MB)")
                        }
                    }

                    HorizontalDivider()

                    // Ear (Local or Remote API)
                    val earTitle = if (settings.isRemoteEarActive) {
                        "Ear (Remote API)"
                    } else {
                        "Ear (${DesertAntModel.EAR.sizeMb} MB)"
                    }
                    val earSubtitle = if (settings.isRemoteEarActive) {
                        "API · ${settings.remoteEarModel.trim()}"
                    } else {
                        "Auto language detection"
                    }
                    ModelToggleItem(
                        title = earTitle,
                        subtitle = earSubtitle,
                        loadState = pipelineStatus.modelStates[DesertAntModel.EAR],
                        checked = settings.earEnabled || DesertAntModel.EAR in downloadState.pendingAutoEnableModels,
                        enabled = !(downloadState.isRunning && downloadState.activeModel == DesertAntModel.EAR),
                        isLocked = false,
                        activeDownloadState = if (!settings.isRemoteEarActive && downloadState.activeModel == DesertAntModel.EAR && (downloadState.isRunning || downloadState.isPaused)) downloadState else null,
                        onPause = { ModelDownloadManager.pauseDownloads() },
                        onResume = { handleOptionalToggle(DesertAntModel.EAR, true) },
                        onCheckedChange = { handleOptionalToggle(DesertAntModel.EAR, it) }
                    )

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

                    if (downloadState.errorMessage != null &&
                        downloadState.activeModel != DesertAntModel.NEMOTRON_3_5_INT8 &&
                        downloadState.activeModel != DesertAntModel.PARAKEET_ULTRA &&
                        downloadState.activeModel != DesertAntModel.COHERE_TRANSCRIBE_2_NANO &&
                        downloadState.activeModel != DesertAntModel.PARAKEET_REDUX &&
                        downloadState.activeModel?.isPunctuationModel != true
                    ) {
                        Text(
                            text = downloadState.errorMessage ?: "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                        val targetModels = (downloadState.pendingAutoEnableModels + listOfNotNull(downloadState.activeModel))
                            .filterNot {
                                it == DesertAntModel.NEMOTRON_3_5_INT8 ||
                                    it == DesertAntModel.PARAKEET_ULTRA ||
                                    it == DesertAntModel.COHERE_TRANSCRIBE_2_NANO ||
                                    it == DesertAntModel.PARAKEET_REDUX ||
                                    it.isPunctuationModel
                            }
                            .distinct()
                        if (targetModels.isNotEmpty()) {
                            Button(
                                onClick = {
                                    ModelDownloadManager.startQueue(
                                        context = context,
                                        models = targetModels,
                                        autoEnableOnComplete = downloadState.pendingAutoEnableModels.isNotEmpty(),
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
                    }

                    RemoteAudioModelsCollapsibleSection(
                        settings = settings,
                        onPersistSettings = persistAndReload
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
                val visibleStatusModels = when {
                    isNemotronSelected -> buildList {
                        add(DesertAntModel.NEMOTRON_3_5_INT8)
                        val selectedLlmModel = settings.selectedLlmModel.desertAntModel
                        if (settings.isLocalLlmEnabled || downloadedStatusMap[selectedLlmModel] == true) {
                            add(selectedLlmModel)
                        }
                    }
                    isParakeetSelected -> buildList {
                        add(DesertAntModel.PARAKEET_ULTRA)
                        add(settings.selectedPunctModel.desertAntModel)
                        add(settings.selectedLlmModel.desertAntModel)
                    }
                    isCohereSelected -> buildList {
                        add(DesertAntModel.COHERE_TRANSCRIBE_2_NANO)
                        val selectedLlmModel = settings.selectedLlmModel.desertAntModel
                        if (settings.isLocalLlmEnabled || downloadedStatusMap[selectedLlmModel] == true) {
                            add(selectedLlmModel)
                        }
                    }
                    isParakeetReduxSelected -> buildList {
                        add(DesertAntModel.PARAKEET_REDUX)
                        add(settings.selectedPunctModel.desertAntModel)
                        add(settings.selectedLlmModel.desertAntModel)
                    }
                    else -> listOf(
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
                val activeDiskGb = String.format(Locale.US, "%.2f GB", settings.activeDiskFootprintMb / 1024.0)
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
                            text = "Disk: $activeDiskGb ($downloadedCount cached)",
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

        // 3. Language Selector (Active for Voz+Ear, Parakeet Ultra hint, or Nemotron/Cohere manual language; grayed out when Auto is on)
        val languageSelectorEnabled = (!isNemotronSelected || !settings.nemotronAutoLanguage) &&
            (!isCohereSelected || !settings.cohereAutoLanguage)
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
                val selectorTitle = if (!isNemotronSelected &&
                    !isParakeetSelected &&
                    !isCohereSelected &&
                    !isParakeetReduxSelected &&
                    settings.earEnabled
                ) {
                    "Fallback Language"
                } else {
                    "Language"
                }
                val selectorSubtitle: String? = when {
                    isNemotronSelected && settings.nemotronAutoLanguage ->
                        "Auto-detected (disable above to pick)"
                    isCohereSelected && settings.cohereAutoLanguage ->
                        "Auto-detected (disable above to pick)"
                    isParakeetSelected || isParakeetReduxSelected ->
                        "Formatting & fallback hint"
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
                        isNemotronSelected && settings.nemotronAutoLanguage -> {
                            Spacer(modifier = Modifier.width(8.dp))
                            CapabilityBadge(text = "Auto · 40")
                        }
                        isCohereSelected && settings.cohereAutoLanguage -> {
                            Spacer(modifier = Modifier.width(8.dp))
                            CapabilityBadge(text = "Auto · 14")
                        }
                        isParakeetSelected || isParakeetReduxSelected -> {
                            Spacer(modifier = Modifier.width(8.dp))
                            CapabilityBadge(text = "Auto · 25")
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

                val availableLanguages = if (isCohereSelected) {
                    ModelSettings.COHERE_SUPPORTED_LANGUAGES
                } else {
                    Voz.supportedLanguages
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    availableLanguages.forEach { langCode ->
                        val selected = if (isCohereSelected) {
                            settings.cohereLanguage == langCode
                        } else {
                            settings.preferredLanguage == langCode
                        }
                        FilterChip(
                            selected = selected,
                            enabled = languageSelectorEnabled,
                            onClick = {
                                if (isCohereSelected) {
                                    persistAndReload(settings.copy(cohereLanguage = langCode))
                                } else {
                                    persistAndReload(settings.copy(preferredLanguage = langCode))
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
        val isS1MiniLocalSelected = isLocalModeSelected && selectedLlm == LlmModelChoice.S1_MINI
        val isCleanup1LocalSelected = isLocalModeSelected && selectedLlm == LlmModelChoice.CLEANUP_1
        var aiSectionExpanded by rememberSaveable { mutableStateOf(openAiSetupPending) }
        var llmModelDropdownExpanded by remember { mutableStateOf(false) }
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
                                // Local AI Model dropdown picker (S1-mini [Default] | Cleanup 1 | Gemma 4 E2B) — selection never auto-downloads
                                Box(modifier = Modifier.fillMaxWidth()) {
                                    val activeGemmaBackend = pipelineStatus.activeGemmaBackendLabel
                                    val selectedLlmTitle = when (selectedLlm) {
                                        LlmModelChoice.CLEANUP_1 -> "Spokenly Cleanup 1"
                                        else -> selectedLlm.title
                                    }
                                    val selectedLlmSubtitle = buildString {
                                        append(selectedLlm.sizeGbLabel)
                                        when (selectedLlm) {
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
                                            .clickable { llmModelDropdownExpanded = true },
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

                                    DropdownMenu(
                                        expanded = llmModelDropdownExpanded,
                                        onDismissRequest = { llmModelDropdownExpanded = false },
                                        modifier = Modifier.fillMaxWidth(0.86f)
                                    ) {
                                        LlmModelChoice.entries.forEach { choice ->
                                            val isChoiceSelected = selectedLlm == choice
                                            val isChoiceCached = downloadedStatusMap[choice.desertAntModel] == true
                                            val choiceSubtitle = when (choice) {
                                                LlmModelChoice.S1_MINI -> "${choice.sizeGbLabel} · English · by Superwhisper"
                                                LlmModelChoice.CLEANUP_1 -> "${choice.sizeGbLabel} · 7 langs · by Spokenly"
                                                LlmModelChoice.GEMMA_4_E2B -> "${choice.sizeGbLabel} · Multilingual"
                                            }
                                            DropdownMenuItem(
                                                text = {
                                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                        Row(
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                        ) {
                                                            Text(
                                                                text = choice.title,
                                                                style = MaterialTheme.typography.bodyMedium,
                                                                fontWeight = if (isChoiceSelected) FontWeight.Bold else FontWeight.Medium
                                                            )
                                                            CapabilityBadge(
                                                                text = choice.badgeLabel,
                                                                emphasized = isChoiceSelected
                                                            )
                                                        }
                                                        Row(
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                        ) {
                                                            if (isChoiceCached) {
                                                                Icon(
                                                                    imageVector = Icons.Default.CheckCircle,
                                                                    contentDescription = "Downloaded",
                                                                    tint = statusGreenText(),
                                                                    modifier = Modifier.size(12.dp)
                                                                )
                                                            }
                                                            Text(
                                                                text = choiceSubtitle,
                                                                style = MaterialTheme.typography.bodySmall,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                                            )
                                                        }
                                                    }
                                                },
                                                trailingIcon = {
                                                    if (isChoiceSelected) {
                                                        Icon(
                                                            imageVector = Icons.Default.CheckCircle,
                                                            contentDescription = "Selected",
                                                            tint = MaterialTheme.colorScheme.primary,
                                                            modifier = Modifier.size(18.dp)
                                                        )
                                                    }
                                                },
                                                onClick = {
                                                    llmModelDropdownExpanded = false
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
                                                }
                                            )
                                        }
                                    }
                                }

                                if (localDownloadActive) {
                                    ModelDownloadProgressSection(
                                        activeDownloadState = downloadState,
                                        onPause = { ModelDownloadManager.pauseDownloads() },
                                        onResume = { handleOptionalToggle(selectedDesertModel, true) }
                                    )
                                } else if (!isSelectedLlmDownloaded) {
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
                                        Text("Download ${selectedLlm.title} (${selectedLlm.sizeGbLabel})")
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

                                // Experimental One-Time On-Device NPU Compiler (S1-mini / Gemma 4 E2B) & Hexagon HTP Status (Cleanup 1)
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
                                        if (selectedLlm.runtimeBackend == LlmRuntimeBackend.LLAMA_CPP) {
                                            val npuProfile = remember { NpuHardwareManager.detectHardwareProfile() }
                                            val hexagonEnabled = npuProfile.vendor == NpuVendor.QUALCOMM_HEXAGON &&
                                                (settings.hardwareAccelerator == HardwareAccelerator.AUTO ||
                                                    settings.hardwareAccelerator == HardwareAccelerator.NPU)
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
                                                    "Hexagon HTP activates on Snapdragon devices with Acceleration set to Auto or NPU."
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        } else {
                                            SettingToggleRow(
                                                title = "On-Device NPU Compiler",
                                                subtitle = "Experimental · Compile once after download",
                                                checked = settings.experimentalOnDeviceNpuCompilerEnabled,
                                                onCheckedChange = { enabled ->
                                                    persistAndReload(
                                                        settings.copy(experimentalOnDeviceNpuCompilerEnabled = enabled)
                                                    )
                                                }
                                            )

                                            if (isSelectedLlmDownloaded) {
                                                var compiledInfo by remember(selectedLlm) {
                                                    mutableStateOf(
                                                        CompiledNpuModelInfo(
                                                            state = NpuCompileState.NOT_COMPILED,
                                                            cacheBytes = 0L,
                                                            backendLabel = null,
                                                            compileDurationMs = 0L,
                                                            errorMessage = null
                                                        )
                                                    )
                                                }
                                                LaunchedEffect(
                                                    selectedLlm,
                                                    isSelectedLlmDownloaded,
                                                    npuCompileState.isCompiling,
                                                    npuCompileState.lastResultMessage,
                                                    npuCompileState.lastError,
                                                    storageVersion,
                                                    storageRefreshTick
                                                ) {
                                                    compiledInfo = withContext(Dispatchers.IO) {
                                                        OnDeviceNpuCompiler.inspectStatus(context, selectedLlm)
                                                    }
                                                }

                                                val isCompilingThis = npuCompileState.isCompiling &&
                                                    npuCompileState.activeModel == selectedLlm
                                                val (badgeLabel, badgeEmphasized) = when {
                                                    isCompilingThis || compiledInfo.state == NpuCompileState.COMPILING ->
                                                        "Compiling..." to true
                                                    compiledInfo.state == NpuCompileState.COMPILED ->
                                                        "Compiled · ${formatStorageBytesLabel(compiledInfo.cacheBytes)}" to true
                                                    compiledInfo.state == NpuCompileState.STALE ->
                                                        "Stale" to false
                                                    compiledInfo.state == NpuCompileState.FAILED ->
                                                        "Failed" to false
                                                    else ->
                                                        "Not compiled" to false
                                                }
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text(
                                                        text = compiledInfo.backendLabel ?: "NPU Binary Cache",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        modifier = Modifier.weight(1f)
                                                    )
                                                    CapabilityBadge(
                                                        text = badgeLabel,
                                                        emphasized = badgeEmphasized
                                                    )
                                                }

                                                if (isCompilingThis && npuCompileState.statusMessage.isNotBlank()) {
                                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                                    Text(
                                                        text = npuCompileState.statusMessage,
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                } else if (compiledInfo.state == NpuCompileState.FAILED &&
                                                    !compiledInfo.errorMessage.isNullOrBlank()
                                                ) {
                                                    Text(
                                                        text = compiledInfo.errorMessage ?: "",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.error
                                                    )
                                                }

                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    OutlinedButton(
                                                        enabled = !npuCompileState.isCompiling,
                                                        onClick = {
                                                            OnDeviceNpuCompiler.compileModelOnceAsync(
                                                                context = context,
                                                                llmChoice = selectedLlm,
                                                                smartPipeline = smartPipeline
                                                            ) {
                                                                storageRefreshTick++
                                                            }
                                                        },
                                                        modifier = Modifier.weight(1f)
                                                    ) {
                                                        Text(
                                                            when (compiledInfo.state) {
                                                                NpuCompileState.COMPILED, NpuCompileState.STALE -> "Recompile"
                                                                else -> "Compile for NPU"
                                                            }
                                                        )
                                                    }
                                                    if (compiledInfo.cacheBytes > 0L ||
                                                        compiledInfo.state == NpuCompileState.FAILED
                                                    ) {
                                                        OutlinedButton(
                                                            enabled = !npuCompileState.isCompiling,
                                                            onClick = {
                                                                scope.launch(Dispatchers.IO) {
                                                                    smartPipeline.evictAllModels("clearing compiled NPU cache")
                                                                    OnDeviceNpuCompiler.clearCompiledCache(context, selectedLlm)
                                                                    storageRefreshTick++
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
                                        footerTip = "Audio stays local; only text is sent."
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
                                            persistAndReload(settings.copy(gemmaCustomPrompt = updatedText))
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
                                        if (!isS1MiniLocalSelected && !isCleanup1LocalSelected) {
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

                                        SettingToggleRow(
                                            title = "Chunk long text",
                                            subtitle = null,
                                            checked = settings.localLlmChunkingEnabled,
                                            onCheckedChange = { chunking ->
                                                persistAndReload(settings.copy(localLlmChunkingEnabled = chunking))
                                            }
                                        )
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

        // 5. Hardware Acceleration Selector (Auto / NPU / GPU / CPU)
        val parakeetUsesHwAccel = settings.parakeetUltraVariant == ParakeetUltraVariant.LITERT_NPU ||
            settings.parakeetUltraVariant == ParakeetUltraVariant.LITERT_FP16
        val localLlmUsesHwAccel = settings.isLocalLlmEnabled
        val accelEnabled = (!isNemotronSelected && !isParakeetSelected && !isCohereSelected && !isParakeetReduxSelected) ||
            (isParakeetSelected && parakeetUsesHwAccel) ||
            localLlmUsesHwAccel
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant
            )
        ) {
            Column(
                modifier = Modifier
                    .padding(16.dp)
                    .alpha(if (accelEnabled) 1f else DISABLED_SECTION_ALPHA),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Acceleration",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if ((isNemotronSelected || isCohereSelected || isParakeetReduxSelected || (isParakeetSelected && !parakeetUsesHwAccel)) &&
                                localLlmUsesHwAccel
                            ) {
                                CapabilityBadge(text = settings.selectedLlmModel.shortLabel)
                            } else if (!accelEnabled) {
                                CapabilityBadge(text = "CPU Only")
                            }
                        }
                        if (accelEnabled) {
                            Text(
                                text = "Active: ${pipelineStatus.activeAcceleratorLabel}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = if (isNemotronSelected || isCohereSelected || isParakeetReduxSelected || (isParakeetSelected && !parakeetUsesHwAccel)) {
                                    "Applies to ${settings.selectedLlmModel.shortLabel}"
                                } else {
                                    pipelineStatus.detectedNpuSummary
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            Text(
                                text = "Active models run on CPU only.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Icon(
                        imageVector = Icons.Default.Bolt,
                        contentDescription = null,
                        tint = if (accelEnabled) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }

                HardwareAccelerator.entries.forEach { accelerator ->
                    val selected = settings.hardwareAccelerator == accelerator
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = accelEnabled) {
                                if (!selected) {
                                    persistAndReload(settings.copy(hardwareAccelerator = accelerator))
                                }
                            }
                            .padding(vertical = 4.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = selected,
                            enabled = accelEnabled,
                            onClick = {
                                if (!selected) {
                                    persistAndReload(settings.copy(hardwareAccelerator = accelerator))
                                }
                            }
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = accelerator.displayName,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                            )
                            Text(
                                text = accelerator.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        // 6. Custom Vocabulary Editor (Supported by Voz and by AI Formatting under Nemotron)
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
            when {
                isNemotronSelected -> {
                    add(DesertAntModel.NEMOTRON_3_5_INT8)
                    add(DesertAntModel.PARAKEET_ULTRA)
                    add(DesertAntModel.PARAKEET_REDUX)
                    add(DesertAntModel.COHERE_TRANSCRIBE_2_NANO)
                    add(DesertAntModel.VOZ)
                    add(DesertAntModel.EAR)
                    add(activePunctStorageModel)
                    add(otherPunctStorageModel)
                    add(activeLlmStorageModel)
                    addAll(otherLlmStorageModels)
                }
                isParakeetSelected -> {
                    add(DesertAntModel.PARAKEET_ULTRA)
                    add(activePunctStorageModel)
                    add(otherPunctStorageModel)
                    add(activeLlmStorageModel)
                    addAll(otherLlmStorageModels)
                    add(DesertAntModel.PARAKEET_REDUX)
                    add(DesertAntModel.COHERE_TRANSCRIBE_2_NANO)
                    add(DesertAntModel.VOZ)
                    add(DesertAntModel.EAR)
                    add(DesertAntModel.NEMOTRON_3_5_INT8)
                }
                isParakeetReduxSelected -> {
                    add(DesertAntModel.PARAKEET_REDUX)
                    add(activePunctStorageModel)
                    add(otherPunctStorageModel)
                    add(activeLlmStorageModel)
                    addAll(otherLlmStorageModels)
                    add(DesertAntModel.PARAKEET_ULTRA)
                    add(DesertAntModel.COHERE_TRANSCRIBE_2_NANO)
                    add(DesertAntModel.VOZ)
                    add(DesertAntModel.EAR)
                    add(DesertAntModel.NEMOTRON_3_5_INT8)
                }
                isCohereSelected -> {
                    add(DesertAntModel.COHERE_TRANSCRIBE_2_NANO)
                    add(activeLlmStorageModel)
                    addAll(otherLlmStorageModels)
                    add(DesertAntModel.PARAKEET_ULTRA)
                    add(DesertAntModel.PARAKEET_REDUX)
                    add(DesertAntModel.VOZ)
                    add(DesertAntModel.EAR)
                    add(activePunctStorageModel)
                    add(otherPunctStorageModel)
                    add(DesertAntModel.NEMOTRON_3_5_INT8)
                }
                else -> {
                    add(DesertAntModel.VOZ)
                    add(DesertAntModel.EAR)
                    add(activePunctStorageModel)
                    add(otherPunctStorageModel)
                    add(activeLlmStorageModel)
                    addAll(otherLlmStorageModels)
                    add(DesertAntModel.PARAKEET_ULTRA)
                    add(DesertAntModel.PARAKEET_REDUX)
                    add(DesertAntModel.COHERE_TRANSCRIBE_2_NANO)
                    add(DesertAntModel.NEMOTRON_3_5_INT8)
                }
            }
            DesertAntModel.entries.forEach { candidate ->
                val hasCache = downloadedStatusMap[candidate] == true || (diskBytesMap[candidate] ?: 0L) > 0L
                if (candidate.isLlmModel && hasCache && candidate !in this) {
                    add(candidate)
                }
            }
        }
        val cachedOrPartialChunks = NemotronChunkSize.entries.filter { chunk ->
            (nemotronChunkBytesMap[chunk] ?: 0L) > 0L
        }
        val cachedOrPartialParakeetVariants = ParakeetUltraVariant.entries.filter { variant ->
            (parakeetVariantBytesMap[variant] ?: 0L) > 0L
        }
        val cachedOrPartialCohereVariants = CohereTranscribeVariant.entries.filter { variant ->
            (cohereVariantBytesMap[variant] ?: 0L) > 0L
        }
        val onDiskModels = storageModels.filter { model ->
            downloadedStatusMap[model] == true || (diskBytesMap[model] ?: 0L) > 0L
        }
        val notOnDiskModels = storageModels.filter { it !in onDiskModels }
        val totalUsedBytes = DesertAntModel.entries.sumOf { diskBytesMap[it] ?: 0L }
        val unusedModelsOnDisk = DesertAntModel.entries.filter { model ->
            val onDisk = downloadedStatusMap[model] == true || (diskBytesMap[model] ?: 0L) > 0L
            settings.canDeleteModel(model) && onDisk
        }
        val unusedNemotronChunksOnDisk = if (DesertAntModel.NEMOTRON_3_5_INT8 in unusedModelsOnDisk) {
            emptyList()
        } else {
            cachedOrPartialChunks.filter { settings.canDeleteNemotronChunk(it) }
        }
        val activeAotSoc = remember { ParakeetUltraAotSoc.detectCurrentDevice() }
        val unusedParakeetVariantsOnDisk = if (DesertAntModel.PARAKEET_ULTRA in unusedModelsOnDisk) {
            emptyList()
        } else {
            cachedOrPartialParakeetVariants.filter { settings.canDeleteParakeetVariant(it, activeAotSoc) }
        }
        val unusedCohereVariantsOnDisk = if (DesertAntModel.COHERE_TRANSCRIBE_2_NANO in unusedModelsOnDisk) {
            emptyList()
        } else {
            cachedOrPartialCohereVariants.filter { settings.canDeleteCohereVariant(it) }
        }
        val reclaimableBytes = (
            unusedModelsOnDisk.sumOf { model ->
                maxOf(diskBytesMap[model] ?: 0L, if (downloadedStatusMap[model] == true) model.expectedBytes else 0L)
            } + unusedNemotronChunksOnDisk.sumOf { chunk ->
                nemotronChunkBytesMap[chunk] ?: 0L
            } + unusedParakeetVariantsOnDisk.sumOf { variant ->
                parakeetVariantBytesMap[variant] ?: 0L
            } + unusedCohereVariantsOnDisk.sumOf { variant ->
                cohereVariantBytesMap[variant] ?: 0L
            }
        ).coerceAtMost(totalUsedBytes)
        val activeBytes = (totalUsedBytes - reclaimableBytes).coerceAtLeast(0L)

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
                            text = "${formatStorageBytesLabel(totalUsedBytes)} used",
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
                                    unusedNemotronChunksOnDisk,
                                    unusedParakeetVariantsOnDisk,
                                    unusedCohereVariantsOnDisk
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
                            text = "No local models (0 MB)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                onDiskModels.forEach { model ->
                    val isDownloaded = downloadedStatusMap[model] == true
                    val cachedBytes = diskBytesMap[model] ?: 0L
                    val isEnabled = settings.isModelEnabled(model)
                    val isBypassedByAi = model.isPunctuationModel && isEnabled && settings.isAiPostProcessingActive
                    val isLocallyRequired = settings.isModelLocallyRequired(model)
                    val canDelete = settings.canDeleteModel(model)
                    val loadState = pipelineStatus.modelStates[model]
                    val sizeLabel = if (cachedBytes > 0L) {
                        formatStorageBytesLabel(cachedBytes)
                    } else if (model.isLlmModel) {
                        model.sizeGbLabel
                    } else {
                        "${model.sizeMb} MB"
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
                        isBypassedByAi || ((settings.nemotronLiveModeEnabled || settings.parakeetUltraModeEnabled || settings.cohereTranscribeModeEnabled || settings.parakeetReduxModeEnabled) && !isEnabled) -> Triple(
                            "Bypassed",
                            statusAmberBg(),
                            statusAmberText()
                        )
                        isEnabled && (
                            isDownloaded ||
                                (model == DesertAntModel.NEMOTRON_3_5_INT8 && cachedOrPartialChunks.isNotEmpty()) ||
                                (model == DesertAntModel.PARAKEET_ULTRA && cachedOrPartialParakeetVariants.isNotEmpty()) ||
                                (model == DesertAntModel.COHERE_TRANSCRIBE_2_NANO && cachedOrPartialCohereVariants.isNotEmpty())
                            ) -> Triple(
                            "Active",
                            MaterialTheme.colorScheme.primaryContainer,
                            MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        !isDownloaded &&
                            model != DesertAntModel.NEMOTRON_3_5_INT8 &&
                            model != DesertAntModel.PARAKEET_ULTRA &&
                            model != DesertAntModel.COHERE_TRANSCRIBE_2_NANO -> Triple(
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
                        model == DesertAntModel.VOZ && settings.isRemoteVozActive ->
                            "Using Remote API"
                        model == DesertAntModel.EAR && settings.isRemoteEarActive ->
                            "Using Remote API"
                        isBypassedByAi ->
                            "Bypassed by ${if (settings.isOpenAiApiEnabled) "Cloud API" else settings.selectedLlmModel.shortLabel}"
                        !isDownloaded ->
                            "Incomplete"
                        else ->
                            null
                    }
                    val hasActionButton = !isLocallyRequired && !(
                        (model == DesertAntModel.NEMOTRON_3_5_INT8 &&
                            settings.nemotronLiveModeEnabled &&
                            unusedNemotronChunksOnDisk.isEmpty()) ||
                            (model == DesertAntModel.PARAKEET_ULTRA &&
                                settings.parakeetUltraModeEnabled &&
                                unusedParakeetVariantsOnDisk.isEmpty()) ||
                            (model == DesertAntModel.COHERE_TRANSCRIBE_2_NANO &&
                                settings.cohereTranscribeModeEnabled &&
                                unusedCohereVariantsOnDisk.isEmpty())
                        )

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
                                        model == DesertAntModel.COHERE_TRANSCRIBE_2_NANO -> Unit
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
                                        val canDeleteVariant = settings.canDeleteParakeetVariant(variant, activeAotSoc)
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
                                val expectedLabel = if (model.isLlmModel) {
                                    model.sizeGbLabel
                                } else {
                                    "${model.sizeMb} MB"
                                }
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

                Text(
                    text = "Powered by Desert Ant Labs",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                )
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
    val bytes: Map<DesertAntModel, Long>,
    val nemotronChunks: Set<NemotronChunkSize>,
    val nemotronChunkBytes: Map<NemotronChunkSize, Long>,
    val nemotronSharedCoreBytes: Long,
    val parakeetVariants: Set<ParakeetUltraVariant>,
    val parakeetVariantBytes: Map<ParakeetUltraVariant, Long>,
    val parakeetSharedCoreBytes: Long,
    val cohereVariants: Set<CohereTranscribeVariant>,
    val cohereVariantBytes: Map<CohereTranscribeVariant, Long>,
    val cohereSharedCoreBytes: Long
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
        val chunkDownloaded = withContext(Dispatchers.IO) {
            DesertAntModelStorage.isNemotronChunkDownloaded(context, targetChunk)
        }
        if (chunkDownloaded) {
            ModelDownloadManager.cancelAutoEnable(DesertAntModel.NEMOTRON_3_5_INT8)
            persistAndReload(
                settings.copy(
                    nemotronLiveModeEnabled = true,
                    nemotronChunkSize = targetChunk,
                    parakeetUltraModeEnabled = false,
                    cohereTranscribeModeEnabled = false,
                    parakeetReduxModeEnabled = false
                )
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
        val variantDownloaded = withContext(Dispatchers.IO) {
            DesertAntModelStorage.isParakeetVariantDownloaded(context, targetVariant)
        }
        if (variantDownloaded) {
            ModelDownloadManager.cancelAutoEnable(DesertAntModel.PARAKEET_ULTRA)
            persistAndReload(
                settings.copy(
                    parakeetUltraModeEnabled = true,
                    parakeetUltraVariant = targetVariant,
                    nemotronLiveModeEnabled = false,
                    cohereTranscribeModeEnabled = false,
                    parakeetReduxModeEnabled = false
                )
            )
        } else {
            if (!settings.parakeetUltraModeEnabled ||
                settings.parakeetUltraVariant != targetVariant ||
                settings.nemotronLiveModeEnabled ||
                settings.cohereTranscribeModeEnabled ||
                settings.parakeetReduxModeEnabled
            ) {
                persistAndReload(
                    settings.copy(
                        parakeetUltraModeEnabled = true,
                        parakeetUltraVariant = targetVariant,
                        nemotronLiveModeEnabled = false,
                        cohereTranscribeModeEnabled = false,
                        parakeetReduxModeEnabled = false
                    )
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
        val variantDownloaded = withContext(Dispatchers.IO) {
            DesertAntModelStorage.isCohereVariantDownloaded(context, targetVariant)
        }
        if (variantDownloaded) {
            ModelDownloadManager.cancelAutoEnable(DesertAntModel.COHERE_TRANSCRIBE_2_NANO)
            persistAndReload(
                settings.copy(
                    cohereTranscribeModeEnabled = true,
                    cohereTranscribeVariant = targetVariant,
                    nemotronLiveModeEnabled = false,
                    parakeetUltraModeEnabled = false,
                    parakeetReduxModeEnabled = false
                )
            )
        } else {
            if (!settings.cohereTranscribeModeEnabled ||
                settings.cohereTranscribeVariant != targetVariant ||
                settings.nemotronLiveModeEnabled ||
                settings.parakeetUltraModeEnabled ||
                settings.parakeetReduxModeEnabled
            ) {
                persistAndReload(
                    settings.copy(
                        cohereTranscribeModeEnabled = true,
                        cohereTranscribeVariant = targetVariant,
                        nemotronLiveModeEnabled = false,
                        parakeetUltraModeEnabled = false,
                        parakeetReduxModeEnabled = false
                    )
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
            Text(
                text = if (detectedSoc != null) {
                    "NPU ready: ${detectedSoc.chipDisplayName}"
                } else {
                    "Fallback: JIT NPU / GPU / CPU"
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (detectedSoc != null) statusGreenText() else MaterialTheme.colorScheme.onSurfaceVariant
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
