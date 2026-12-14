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

package com.voicebubble.openflow.ui.onboarding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.voicebubble.openflow.core.speech.SmartPipeline
import com.voicebubble.openflow.settings.DesertAntModel
import com.voicebubble.openflow.settings.DesertAntModelStorage
import com.voicebubble.openflow.settings.DownloadSessionState
import com.voicebubble.openflow.settings.LlmModelChoice
import com.voicebubble.openflow.settings.LlmProviderMode
import com.voicebubble.openflow.settings.ModelDownloadManager
import com.voicebubble.openflow.settings.ModelQueueStatus
import com.voicebubble.openflow.settings.ModelSettings
import com.voicebubble.openflow.settings.PunctuationModelChoice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

private enum class OnboardingStep {
    CUSTOMIZE,
    DOWNLOADING
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OnboardingScreen(
    initialSettings: ModelSettings,
    onOnboardingComplete: (ModelSettings) -> Unit
) {
    val context = LocalContext.current
    val sessionState by ModelDownloadManager.sessionState.collectAsState()

    var remoteVozSelected by remember { mutableStateOf(initialSettings.remoteVozEnabled) }
    var earSelected by remember { mutableStateOf(initialSettings.earEnabled) }
    var remoteEarSelected by remember { mutableStateOf(initialSettings.remoteEarEnabled) }
    var punctSelected by remember { mutableStateOf(initialSettings.punctEnabled) }
    var selectedPunctModel by remember { mutableStateOf(initialSettings.selectedPunctModel) }
    var gemmaSelected by remember { mutableStateOf(initialSettings.gemmaEnabled) }
    var selectedLlmModel by remember { mutableStateOf(initialSettings.selectedLlmModel) }
    var llmProvider by remember { mutableStateOf(initialSettings.llmProvider) }

    var step by remember {
        mutableStateOf(
            if (sessionState.isRunning || sessionState.isPaused || sessionState.errorMessage != null) {
                OnboardingStep.DOWNLOADING
            } else {
                OnboardingStep.CUSTOMIZE
            }
        )
    }

    val configuredSettings = initialSettings.copy(
        remoteVozEnabled = remoteVozSelected,
        earEnabled = earSelected,
        remoteEarEnabled = earSelected && remoteEarSelected,
        punctEnabled = punctSelected,
        selectedPunctModel = selectedPunctModel,
        gemmaEnabled = gemmaSelected,
        selectedLlmModel = selectedLlmModel,
        gemmaDisableThinking = if (selectedLlmModel == initialSettings.selectedLlmModel) {
            initialSettings.gemmaDisableThinking
        } else {
            selectedLlmModel.defaultDisableThinking
        },
        llmProvider = llmProvider
    )

    val modelsToDownload = configuredSettings.plannedLocalModels()
    val plannedDiskMb = modelsToDownload.sumOf { it.sizeMb }
    val plannedPeakRamMb = configuredSettings.plannedPeakRamMb()

    val totalSelectedBytes = modelsToDownload.sumOf { ModelDownloadManager.modelTotalBytes(it) }
    var cachedOrPartialBytes by remember { mutableLongStateOf(0L) }

    val completeOnboarding: (ModelSettings) -> Unit = { finalSettings ->
        ModelSettings.save(context, finalSettings)
        ModelSettings.setOnboardingCompleted(context, true)
        SmartPipeline.getInstance(context).reloadSettingsAsync(finalSettings)
        onOnboardingComplete(finalSettings)
    }

    LaunchedEffect(modelsToDownload, sessionState.overallDownloadedBytes, step) {
        cachedOrPartialBytes = withContext(Dispatchers.IO) {
            modelsToDownload.sumOf { ModelDownloadManager.getCachedOrPartialBytes(context, it) }
        }
    }

    LaunchedEffect(sessionState.isCompleted, modelsToDownload) {
        if (sessionState.isCompleted) {
            val allReady = withContext(Dispatchers.IO) {
                modelsToDownload.all { DesertAntModelStorage.isModelDownloaded(context, it) }
            }
            if (allReady) {
                completeOnboarding(configuredSettings)
            }
        }
    }

    val remainingBytesToDownload = max(0L, totalSelectedBytes - cachedOrPartialBytes)
    val hasPartialProgress = cachedOrPartialBytes > 0L && remainingBytesToDownload > 0L

    val launchDownloadQueue: () -> Unit = {
        if (modelsToDownload.isEmpty()) {
            completeOnboarding(configuredSettings)
        } else {
            step = OnboardingStep.DOWNLOADING
            ModelSettings.save(context, configuredSettings)
            ModelDownloadManager.startQueue(
                context = context,
                models = modelsToDownload,
                onAllCompleted = {
                    completeOnboarding(configuredSettings)
                }
            )
        }
    }

    val notificationPermissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) {
        launchDownloadQueue()
    }

    val startOrResumeDownloads: () -> Unit = {
        if (modelsToDownload.isEmpty()) {
            completeOnboarding(configuredSettings)
        } else if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
            androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        } else {
            launchDownloadQueue()
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(20.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "Welcome to OpenFlow",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground
            )

            Text(
                text = "Use offline models or remote APIs.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (step == OnboardingStep.CUSTOMIZE) {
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
                            text = "Setup Mode",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )

                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FilterChip(
                                selected = !remoteVozSelected && llmProvider == LlmProviderMode.LOCAL,
                                onClick = {
                                    remoteVozSelected = false
                                    remoteEarSelected = false
                                    llmProvider = LlmProviderMode.LOCAL
                                },
                                label = { Text("Offline") }
                            )
                            FilterChip(
                                selected = remoteVozSelected && llmProvider == LlmProviderMode.OPENAI_API,
                                onClick = {
                                    remoteVozSelected = true
                                    if (earSelected) remoteEarSelected = true
                                    punctSelected = false
                                    gemmaSelected = true
                                    llmProvider = LlmProviderMode.OPENAI_API
                                },
                                label = { Text("Cloud APIs (0 MB)") }
                            )
                        }

                        HorizontalDivider()

                        Text(
                            text = "Models",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )

                        // Voz (Always enabled; Local or Remote API)
                        OnboardingModelRow(
                            title = if (remoteVozSelected) {
                                "Voz (API · 0 MB)"
                            } else {
                                "Voz (${DesertAntModel.VOZ.sizeMb} MB)"
                            },
                            subtitle = if (remoteVozSelected) {
                                "Remote transcription"
                            } else {
                                "Speech · 25 langs"
                            },
                            checked = true,
                            enabled = false,
                            isLocked = !remoteVozSelected,
                            onCheckedChange = {}
                        )
                        OnboardingModeChipRow(
                            localLabel = "Local (${DesertAntModel.VOZ.sizeMb} MB)",
                            remoteLabel = "Remote API (0 MB)",
                            isRemote = remoteVozSelected,
                            onSelectRemote = { remoteVozSelected = it }
                        )

                        HorizontalDivider()

                        // Ear
                        OnboardingModelRow(
                            title = when {
                                !earSelected -> "Ear (${DesertAntModel.EAR.sizeMb} MB)"
                                remoteEarSelected -> "Ear (API · 0 MB)"
                                else -> "Ear (${DesertAntModel.EAR.sizeMb} MB)"
                            },
                            subtitle = "Auto language detection",
                            checked = earSelected,
                            enabled = true,
                            isLocked = false,
                            onCheckedChange = { earSelected = it }
                        )
                        if (earSelected) {
                            OnboardingModeChipRow(
                                localLabel = "Local (${DesertAntModel.EAR.sizeMb} MB)",
                                remoteLabel = "Remote API (0 MB)",
                                isRemote = remoteEarSelected,
                                onSelectRemote = { remoteEarSelected = it }
                            )
                        }

                        HorizontalDivider()

                        // Punct / MiniLM V2 (Off by default)
                        val activeOnboardingPunctModel = selectedPunctModel.desertAntModel
                        OnboardingModelRow(
                            title = "${selectedPunctModel.shortLabel} (${activeOnboardingPunctModel.sizeMb} MB)",
                            subtitle = if (gemmaSelected) {
                                "Bypassed by AI"
                            } else {
                                "Punctuation & casing"
                            },
                            checked = punctSelected,
                            enabled = true,
                            isLocked = false,
                            onCheckedChange = { punctSelected = it }
                        )
                        if (punctSelected) {
                            OnboardingModeChipRow(
                                localLabel = "Punct (${DesertAntModel.PUNCT.sizeMb} MB)",
                                remoteLabel = "MiniLM V2 (${DesertAntModel.MINILM_V2.sizeMb} MB)",
                                isRemote = selectedPunctModel == PunctuationModelChoice.MINILM_V2,
                                onSelectRemote = { useMiniLm ->
                                    selectedPunctModel = if (useMiniLm) {
                                        PunctuationModelChoice.MINILM_V2
                                    } else {
                                        PunctuationModelChoice.PUNCT
                                    }
                                }
                            )
                        }

                        HorizontalDivider()

                        // AI Post-Processing (CleanupTagger V3.1, S1-mini, Spokenly Cleanup 1, Gemma 4 E2B, or OpenAI-Compatible API)
                        val onboardingLlm = configuredSettings.selectedLlmModel
                        val onboardingLlmSubtitle = when {
                            gemmaSelected && llmProvider == LlmProviderMode.OPENAI_API ->
                                "OpenAI-compatible endpoint"
                            onboardingLlm == LlmModelChoice.CLEANUP_TAGGER_V3_1 ->
                                "CleanupTagger V3.1 by Anomaly · Fast cleanup"
                            onboardingLlm == LlmModelChoice.S1_MINI ->
                                "S1-mini by Superwhisper · English"
                            onboardingLlm == LlmModelChoice.CLEANUP_1 ->
                                "Spokenly Cleanup 1 by Spokenly · 7 langs"
                            else ->
                                "Gemma 4 E2B · Multilingual"
                        }
                        OnboardingModelRow(
                            title = if (gemmaSelected && llmProvider == LlmProviderMode.OPENAI_API) {
                                "AI Formatting (API · 0 MB)"
                            } else {
                                "AI Formatting (${onboardingLlm.desertAntModel.sizeMb} MB)"
                            },
                            subtitle = onboardingLlmSubtitle,
                            checked = gemmaSelected,
                            enabled = true,
                            isLocked = false,
                            onCheckedChange = { gemmaSelected = it }
                        )
                        if (gemmaSelected) {
                            FlowRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 40.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                FilterChip(
                                    selected = llmProvider == LlmProviderMode.LOCAL && selectedLlmModel == LlmModelChoice.CLEANUP_TAGGER_V3_1,
                                    onClick = {
                                        llmProvider = LlmProviderMode.LOCAL
                                        selectedLlmModel = LlmModelChoice.CLEANUP_TAGGER_V3_1
                                    },
                                    label = { Text("CleanupTagger V3.1 (${DesertAntModel.CLEANUP_TAGGER_V3_1.sizeMb} MB)", maxLines = 1, softWrap = false) }
                                )
                                FilterChip(
                                    selected = llmProvider == LlmProviderMode.LOCAL && selectedLlmModel == LlmModelChoice.S1_MINI,
                                    onClick = {
                                        llmProvider = LlmProviderMode.LOCAL
                                        selectedLlmModel = LlmModelChoice.S1_MINI
                                    },
                                    label = { Text("S1-mini (${DesertAntModel.S1_MINI.sizeMb} MB)", maxLines = 1, softWrap = false) }
                                )
                                FilterChip(
                                    selected = llmProvider == LlmProviderMode.LOCAL && selectedLlmModel == LlmModelChoice.CLEANUP_1,
                                    onClick = {
                                        llmProvider = LlmProviderMode.LOCAL
                                        selectedLlmModel = LlmModelChoice.CLEANUP_1
                                    },
                                    label = { Text("Cleanup 1 (${DesertAntModel.CLEANUP_1.sizeMb} MB)", maxLines = 1, softWrap = false) }
                                )
                                FilterChip(
                                    selected = llmProvider == LlmProviderMode.LOCAL && selectedLlmModel == LlmModelChoice.GEMMA_4_E2B,
                                    onClick = {
                                        llmProvider = LlmProviderMode.LOCAL
                                        selectedLlmModel = LlmModelChoice.GEMMA_4_E2B
                                    },
                                    label = { Text("Gemma 4 E2B (${DesertAntModel.GEMMA_4_E2B.sizeGbLabel})", maxLines = 1, softWrap = false) }
                                )
                                FilterChip(
                                    selected = llmProvider == LlmProviderMode.OPENAI_API,
                                    onClick = { llmProvider = LlmProviderMode.OPENAI_API },
                                    label = { Text("OpenAI API (0 MB)", maxLines = 1, softWrap = false) }
                                )
                            }
                        }
                    }
                }

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = when {
                                    modelsToDownload.isEmpty() -> "No downloads (0 MB)"
                                    hasPartialProgress ->
                                        "Remaining: ${DownloadSessionState.formatBytesMb(remainingBytesToDownload)}"
                                    else -> "Download: $plannedDiskMb MB"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            if (modelsToDownload.isEmpty()) {
                                Text(
                                    text = "Configure API keys in Settings.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            } else {
                                if (hasPartialProgress) {
                                    Text(
                                        text = "${DownloadSessionState.formatBytesMb(cachedOrPartialBytes)} saved",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                }
                                Text(
                                    text = "~$plannedPeakRamMb MB RAM",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                        Icon(
                            imageVector = if (modelsToDownload.isEmpty()) Icons.Default.Cloud else Icons.Default.CloudDownload,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                Button(
                    onClick = startOrResumeDownloads,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val label = when {
                        modelsToDownload.isEmpty() -> "Continue"
                        hasPartialProgress ->
                            "Resume (${DownloadSessionState.formatBytesMb(remainingBytesToDownload)})"
                        else -> "Download ($plannedDiskMb MB)"
                    }
                    Text(label)
                }

                if (modelsToDownload.isNotEmpty()) {
                    OutlinedButton(
                        onClick = { completeOnboarding(configuredSettings) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Download later")
                    }

                    OutlinedButton(
                        onClick = {
                            val apiSettings = configuredSettings.copy(
                                remoteVozEnabled = true,
                                earEnabled = earSelected,
                                remoteEarEnabled = earSelected,
                                punctEnabled = false,
                                gemmaEnabled = true,
                                llmProvider = LlmProviderMode.OPENAI_API
                            )
                            completeOnboarding(apiSettings)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Use Remote APIs")
                    }
                }
            } else {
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
                        val activeModel = sessionState.activeModel
                        val headerText = when {
                            sessionState.isRunning && activeModel != null -> {
                                "Downloading ${activeModel.shortLabel} (${sessionState.currentModelIndex}/${sessionState.totalModelsInQueue})"
                            }
                            sessionState.isPaused -> "Paused"
                            sessionState.errorMessage != null -> "Connection lost"
                            else -> "Preparing..."
                        }

                        Text(
                            text = headerText,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )

                        if (sessionState.currentFileName.isNotBlank()) {
                            Text(
                                text = "${sessionState.currentFileName} (${sessionState.formattedModelBytes})",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        // Overall progress bar
                        LinearProgressIndicator(
                            progress = { sessionState.overallProgress.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                        )

                        // Speed, ETA, and Byte progress telemetry card
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.secondaryContainer
                            )
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = Icons.Default.Speed,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                            tint = MaterialTheme.colorScheme.onSecondaryContainer
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = if (sessionState.isRunning) {
                                                sessionState.formattedSpeed
                                            } else if (sessionState.isPaused) {
                                                "Paused"
                                            } else {
                                                "Waiting"
                                            },
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer
                                        )
                                    }
                                    Text(
                                        text = if (sessionState.isRunning) {
                                            sessionState.formattedEta
                                        } else {
                                            "${(sessionState.overallProgress * 100f).roundToInt()}% Complete"
                                        },
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "Total: ${sessionState.formattedOverallBytes}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                    Text(
                                        text = "${(sessionState.overallProgress * 100f).roundToInt()}%",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                }
                            }
                        }

                        Text(
                            text = sessionState.statusNote
                                ?: "Continues in background.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )

                        // Pause / Resume / Customize Controls
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (sessionState.isRunning) {
                                OutlinedButton(
                                    onClick = { ModelDownloadManager.pauseDownloads() },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Pause,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Pause")
                                }
                            } else {
                                OutlinedButton(
                                    onClick = { step = OnboardingStep.CUSTOMIZE },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Back")
                                }
                                Button(
                                    onClick = startOrResumeDownloads,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.PlayArrow,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Resume")
                                }
                            }
                        }

                        if (sessionState.errorMessage != null) {
                            Text(
                                text = sessionState.errorMessage ?: "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }

                        HorizontalDivider()

                        modelsToDownload.forEach { model ->
                            val state = sessionState.modelStatuses[model] ?: ModelQueueStatus.QUEUED
                            val modelTotal = ModelDownloadManager.modelTotalBytes(model)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${model.displayName} (${DownloadSessionState.formatBytesMb(modelTotal)})",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium
                                    )
                                    val statusLabel = when (state) {
                                        ModelQueueStatus.DONE -> "Done"
                                        ModelQueueStatus.VERIFYING -> "Verifying..."
                                        ModelQueueStatus.DOWNLOADING ->
                                            "${(sessionState.modelProgress * 100).roundToInt()}% · ${sessionState.formattedModelBytes}"
                                        ModelQueueStatus.PAUSED -> "Paused"
                                        ModelQueueStatus.QUEUED -> "Queued"
                                        ModelQueueStatus.ERROR -> "Failed — tap Resume"
                                    }
                                    Text(
                                        text = statusLabel,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (state == ModelQueueStatus.ERROR) {
                                            MaterialTheme.colorScheme.error
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                }

                                when (state) {
                                    ModelQueueStatus.DONE -> Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = "Done",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                    ModelQueueStatus.DOWNLOADING, ModelQueueStatus.VERIFYING -> CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp),
                                        strokeWidth = 2.dp
                                    )
                                    ModelQueueStatus.PAUSED, ModelQueueStatus.QUEUED -> Icon(
                                        imageVector = Icons.Default.Schedule,
                                        contentDescription = "Queued",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    ModelQueueStatus.ERROR -> Icon(
                                        imageVector = Icons.Default.ErrorOutline,
                                        contentDescription = "Error",
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "Powered by Desert Ant Labs",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.CenterHorizontally)
            )
        }
    }
}

@Composable
private fun OnboardingModelRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    isLocked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled
        )
        Spacer(modifier = Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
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
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OnboardingModeChipRow(
    localLabel: String,
    remoteLabel: String,
    isRemote: Boolean,
    onSelectRemote: (Boolean) -> Unit
) {
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 40.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        FilterChip(
            selected = !isRemote,
            onClick = { onSelectRemote(false) },
            label = { Text(localLabel, maxLines = 1, softWrap = false) }
        )
        FilterChip(
            selected = isRemote,
            onClick = { onSelectRemote(true) },
            label = { Text(remoteLabel, maxLines = 1, softWrap = false) }
        )
    }
}
