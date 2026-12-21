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

package com.voicebubble.openflow

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.google.accompanist.permissions.*
import com.voicebubble.openflow.core.accessibility.TextInjectionAccessibilityService
import com.voicebubble.openflow.core.debug.DebugLogManager
import com.voicebubble.openflow.core.speech.SmartPipeline
import com.voicebubble.openflow.overlay.BubbleInteractivePreview
import com.voicebubble.openflow.overlay.FloatingBubbleService
import com.voicebubble.openflow.settings.DesertAntModelStorage
import com.voicebubble.openflow.settings.ModelSettings
import com.voicebubble.openflow.ui.onboarding.OnboardingScreen
import com.voicebubble.openflow.ui.settings.DeveloperModeSection
import com.voicebubble.openflow.ui.settings.DictationChunkingSettingsSection
import com.voicebubble.openflow.ui.settings.SpeechRecognitionSettingsSection
import com.voicebubble.openflow.ui.theme.OpenFlowTheme
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    @OptIn(ExperimentalPermissionsApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        setContent {
            val darkTheme = isSystemInDarkTheme()
            DisposableEffect(darkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(
                        android.graphics.Color.TRANSPARENT,
                        android.graphics.Color.TRANSPARENT
                    ) { darkTheme },
                    navigationBarStyle = SystemBarStyle.auto(
                        android.graphics.Color.TRANSPARENT,
                        android.graphics.Color.TRANSPARENT
                    ) { darkTheme }
                )
                onDispose {}
            }
            val context = LocalContext.current
            val prefs = remember { getSharedPreferences("openflow_settings", Context.MODE_PRIVATE) }

            var modelSettings by remember { mutableStateOf(ModelSettings()) }
            var isCheckingModels by remember { mutableStateOf(true) }
            var requiresOnboarding by remember { mutableStateOf(false) }

            val isBubbleServiceRunning by FloatingBubbleService.isRunning.collectAsState()
            val isAccessibilityConnected by TextInjectionAccessibilityService.isServiceConnected.collectAsState()

            LaunchedEffect(Unit) {
                val loadedSettings = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val loaded = ModelSettings.load(context)
                    if (!ModelSettings.isOnboardingCompleted(context)) {
                        ModelSettings.setOnboardingCompleted(context, true)
                    }
                    loaded
                }
                modelSettings = loadedSettings
                requiresOnboarding = false
                isCheckingModels = false
                SmartPipeline.getInstance(context).refreshStatusSnapshotAsync()
                FloatingBubbleService.ensureRunningIfEnabled(context, reason = "main_activity_launch")
            }

            var showOnlyOnInputs by remember {
                mutableStateOf(prefs.getBoolean(FloatingBubbleService.KEY_SHOW_ONLY_ON_INPUTS, true))
            }
            var disappearDelayMs by remember {
                mutableLongStateOf(
                    prefs.getLong(
                        FloatingBubbleService.KEY_BUBBLE_DISAPPEAR_DELAY_MS,
                        FloatingBubbleService.DEFAULT_BUBBLE_DISAPPEAR_DELAY_MS
                    ).coerceIn(0L, 5_000L)
                )
            }
            var hapticFeedback by remember { mutableStateOf(prefs.getBoolean("haptic_feedback", true)) }
            var autoStartBubble by remember {
                mutableStateOf(FloatingBubbleService.isAutoStartEnabled(context))
            }
            var bubbleSize by remember {
                mutableFloatStateOf(
                    FloatingBubbleService.sanitizeBubbleSize(
                        prefs.getFloat(
                            FloatingBubbleService.KEY_BUBBLE_SIZE,
                            FloatingBubbleService.DEFAULT_BUBBLE_SIZE_DP
                        )
                    )
                )
            }
            var bubblePreviewExpanded by rememberSaveable { mutableStateOf(false) }

            val startOrRefreshBubbleService = {
                FloatingBubbleService.setBubbleEnabledByUser(context, true)
                val intent = Intent(context, FloatingBubbleService::class.java).apply {
                    if (isBubbleServiceRunning) {
                        action = FloatingBubbleService.ACTION_REFRESH_SETTINGS
                    }
                }
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        context.startForegroundService(intent)
                    } else {
                        context.startService(intent)
                    }
                } catch (e: Throwable) {
                    android.widget.Toast.makeText(
                        context,
                        "Could not start bubble service: ${e.localizedMessage ?: "check permissions"}",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            }

            OpenFlowTheme {
                if (isCheckingModels) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .safeDrawingPadding()
                                .padding(24.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            CircularProgressIndicator()
                            Spacer(modifier = Modifier.height(16.dp))
                            Text(
                                text = "Loading...",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                        }
                    }
                } else if (requiresOnboarding) {
                    OnboardingScreen(
                        initialSettings = modelSettings,
                        onOnboardingComplete = { completedSettings ->
                            modelSettings = completedSettings
                            requiresOnboarding = false
                            SmartPipeline.getInstance(context).reloadSettingsAsync(completedSettings)
                        }
                    )
                } else {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .safeDrawingPadding()
                                .padding(16.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            val isDeveloperModeUnlocked by DebugLogManager.isUnlocked.collectAsState()
                            val appVersionName = remember {
                                try {
                                    context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "2.12.2"
                                } catch (_: Throwable) {
                                    "2.12.2"
                                }
                            }
                            var versionTapCount by remember { mutableIntStateOf(0) }
                            var lastVersionTapMs by remember { mutableLongStateOf(0L) }
                            var activeToast by remember { mutableStateOf<android.widget.Toast?>(null) }

                            Text(
                                "OpenFlow",
                                style = MaterialTheme.typography.headlineMedium,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Text(
                                text = if (isDeveloperModeUnlocked) {
                                    "v$appVersionName · Dev"
                                } else {
                                    "v$appVersionName"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isDeveloperModeUnlocked) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier
                                    .padding(top = 2.dp)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) {
                                        val now = SystemClock.elapsedRealtime()
                                        if (now - lastVersionTapMs > 1_200L) {
                                            versionTapCount = 1
                                        } else {
                                            versionTapCount++
                                        }
                                        lastVersionTapMs = now

                                        if (versionTapCount >= 5) {
                                            versionTapCount = 0
                                            activeToast?.cancel()
                                            if (!isDeveloperModeUnlocked) {
                                                DebugLogManager.setUnlocked(context, true)
                                                activeToast = android.widget.Toast.makeText(
                                                    context,
                                                    "Dev Mode enabled",
                                                    android.widget.Toast.LENGTH_SHORT
                                                ).also { it.show() }
                                            } else {
                                                activeToast = android.widget.Toast.makeText(
                                                    context,
                                                    "Dev Mode already active",
                                                    android.widget.Toast.LENGTH_SHORT
                                                ).also { it.show() }
                                            }
                                        } else if (!isDeveloperModeUnlocked && versionTapCount >= 3) {
                                            val remaining = 5 - versionTapCount
                                            activeToast?.cancel()
                                            activeToast = android.widget.Toast.makeText(
                                                context,
                                                "$remaining more tap${if (remaining == 1) "" else "s"} for Dev Mode",
                                                android.widget.Toast.LENGTH_SHORT
                                            ).also { it.show() }
                                        }
                                    }
                            )
                            Spacer(modifier = Modifier.height(16.dp))

                            val micPermissionState = rememberPermissionState(android.Manifest.permission.RECORD_AUDIO)

                            var isIgnoringBattery by remember { mutableStateOf(false) }
                            var canDrawOverlaysState by remember { mutableStateOf(false) }
                            var isAccessibilityEnabledInSettings by remember {
                                mutableStateOf(TextInjectionAccessibilityService.isAccessibilityEnabledInSettings(context))
                            }
                            LaunchedEffect(isAccessibilityConnected) {
                                val enabledNow = TextInjectionAccessibilityService.isAccessibilityEnabledInSettings(context)
                                isAccessibilityEnabledInSettings = enabledNow
                                if ((isAccessibilityConnected || enabledNow) &&
                                    !prefs.getBoolean(FloatingBubbleService.KEY_AUTO_PASTE, true)
                                ) {
                                    prefs.edit().putBoolean(FloatingBubbleService.KEY_AUTO_PASTE, true).apply()
                                }
                            }
                            val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current

                            DisposableEffect(lifecycleOwner) {
                                val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                                    if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                                        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
                                        isIgnoringBattery = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
                                            pm.isIgnoringBatteryOptimizations(context.packageName)
                                        canDrawOverlaysState = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
                                            Settings.canDrawOverlays(context)
                                        val enabledNow = TextInjectionAccessibilityService.isAccessibilityEnabledInSettings(context)
                                        isAccessibilityEnabledInSettings = enabledNow
                                        if ((isAccessibilityConnected || enabledNow) &&
                                            !prefs.getBoolean(FloatingBubbleService.KEY_AUTO_PASTE, true)
                                        ) {
                                            prefs.edit().putBoolean(FloatingBubbleService.KEY_AUTO_PASTE, true).apply()
                                        }
                                        SmartPipeline.getInstance(context).refreshStatusSnapshotAsync()
                                    }
                                }
                                lifecycleOwner.lifecycle.addObserver(observer)
                                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                            }

                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !isIgnoringBattery) {
                                Button(
                                    onClick = {
                                        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                                        intent.data = Uri.parse("package:$packageName")
                                        try {
                                            startActivity(intent)
                                        } catch (_: android.content.ActivityNotFoundException) {
                                            android.widget.Toast.makeText(
                                                this@MainActivity,
                                                "Setting not found on this device.",
                                                android.widget.Toast.LENGTH_LONG
                                            ).show()
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Unrestricted Battery")
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                            } else {
                                Text("✓ Battery unrestricted", color = MaterialTheme.colorScheme.primary)
                                Spacer(modifier = Modifier.height(8.dp))
                            }

                            if (!micPermissionState.status.isGranted) {
                                Button(
                                    onClick = { micPermissionState.launchPermissionRequest() },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Allow Microphone")
                                }
                            } else {
                                Text("✓ Microphone", color = MaterialTheme.colorScheme.primary)
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !canDrawOverlaysState) {
                                Button(
                                    onClick = {
                                        val intent = Intent(
                                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                            Uri.parse("package:$packageName")
                                        )
                                        try {
                                            startActivity(intent)
                                        } catch (_: android.content.ActivityNotFoundException) {
                                            android.widget.Toast.makeText(
                                                this@MainActivity,
                                                "Setting not found on this device.",
                                                android.widget.Toast.LENGTH_LONG
                                            ).show()
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Allow Overlay")
                                }
                            } else {
                                Text("✓ Overlay", color = MaterialTheme.colorScheme.primary)
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            if (isAccessibilityConnected) {
                                Text(
                                    "✓ Auto-paste",
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                            } else if (isAccessibilityEnabledInSettings) {
                                Text(
                                    "Auto-paste reconnecting…",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                            }

                            OutlinedButton(
                                onClick = {
                                    val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                    try {
                                        startActivity(intent)
                                    } catch (_: android.content.ActivityNotFoundException) {
                                        android.widget.Toast.makeText(
                                            this@MainActivity,
                                            "Setting not found on this device.",
                                            android.widget.Toast.LENGTH_LONG
                                        ).show()
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    if (isAccessibilityConnected || isAccessibilityEnabledInSettings) {
                                        "Accessibility"
                                    } else {
                                        "Enable Auto-Paste"
                                    }
                                )
                            }

                            Spacer(modifier = Modifier.height(16.dp))

                            SpeechRecognitionSettingsSection(
                                settings = modelSettings,
                                onSettingsChanged = { updated ->
                                    modelSettings = updated
                                }
                            )

                            Spacer(modifier = Modifier.height(16.dp))

                            DictationChunkingSettingsSection(
                                earEnabled = modelSettings.earEnabled &&
                                    modelSettings.activeSttEngine == com.voicebubble.openflow.settings.SttEngine.VOZ_EAR,
                                isNemotronLiveMode = modelSettings.nemotronLiveModeEnabled,
                                nemotronChunkSize = modelSettings.nemotronChunkSize,
                                isParakeetUltraMode = modelSettings.parakeetUltraModeEnabled,
                                parakeetUltraVariant = modelSettings.parakeetUltraVariant,
                                isCohereTranscribeMode = modelSettings.cohereTranscribeModeEnabled,
                                cohereTranscribeVariant = modelSettings.cohereTranscribeVariant,
                                isParakeetReduxMode = modelSettings.parakeetReduxModeEnabled,
                                activeSttEngine = modelSettings.activeSttEngine,
                                modelSettings = modelSettings
                            )

                            Spacer(modifier = Modifier.height(16.dp))

                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceVariant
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
                                        Text(
                                            text = "Floating Bubble",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = if (isBubbleServiceRunning) {
                                                MaterialTheme.colorScheme.primaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.surface
                                            }
                                        ) {
                                            Text(
                                                text = if (isBubbleServiceRunning) "Running" else "Stopped",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (isBubbleServiceRunning) {
                                                    MaterialTheme.colorScheme.onPrimaryContainer
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                            )
                                        }
                                    }

                                    HorizontalDivider()

                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable {
                                                val updated = !showOnlyOnInputs
                                                showOnlyOnInputs = updated
                                                prefs.edit()
                                                    .putBoolean(FloatingBubbleService.KEY_SHOW_ONLY_ON_INPUTS, updated)
                                                    .putBoolean(FloatingBubbleService.LEGACY_KEY_SHOW_ONLY_ON_INPUTS, updated)
                                                    .apply()
                                                if (isBubbleServiceRunning) {
                                                    startOrRefreshBubbleService()
                                                }
                                            }
                                            .padding(vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = "Show with keyboard",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(end = 12.dp)
                                        )
                                        Switch(
                                            checked = showOnlyOnInputs,
                                            onCheckedChange = {
                                                showOnlyOnInputs = it
                                                prefs.edit()
                                                    .putBoolean(FloatingBubbleService.KEY_SHOW_ONLY_ON_INPUTS, it)
                                                    .putBoolean(FloatingBubbleService.LEGACY_KEY_SHOW_ONLY_ON_INPUTS, it)
                                                    .apply()
                                                if (isBubbleServiceRunning) {
                                                    startOrRefreshBubbleService()
                                                }
                                            }
                                        )
                                    }
                                    if (showOnlyOnInputs && !isAccessibilityConnected) {
                                        Text(
                                            text = "Enable Auto-Paste above to detect keyboard.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    if (showOnlyOnInputs) {
                                        val delaySecondsFormatted = if (disappearDelayMs == 0L) {
                                            "0s"
                                        } else {
                                            String.format(java.util.Locale.US, "%.2f", disappearDelayMs / 1000.0)
                                                .replace(Regex("\\.?0+$"), "") + "s"
                                        }
                                        Text(
                                            text = "Hide delay: $delaySecondsFormatted",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Slider(
                                            value = disappearDelayMs.toFloat(),
                                            onValueChange = { raw ->
                                                val snapped = ((raw / 250f).toInt() * 250L).coerceIn(0L, 5_000L)
                                                disappearDelayMs = snapped
                                            },
                                            onValueChangeFinished = {
                                                prefs.edit()
                                                    .putLong(FloatingBubbleService.KEY_BUBBLE_DISAPPEAR_DELAY_MS, disappearDelayMs)
                                                    .apply()
                                                if (isBubbleServiceRunning) {
                                                    startOrRefreshBubbleService()
                                                }
                                            },
                                            valueRange = 0f..5_000f,
                                            steps = 19,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }

                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable {
                                                val updated = !hapticFeedback
                                                hapticFeedback = updated
                                                prefs.edit().putBoolean("haptic_feedback", updated).apply()
                                                if (isBubbleServiceRunning) {
                                                    startOrRefreshBubbleService()
                                                }
                                            }
                                            .padding(vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = "Haptics",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(end = 12.dp)
                                        )
                                        Switch(
                                            checked = hapticFeedback,
                                            onCheckedChange = {
                                                hapticFeedback = it
                                                prefs.edit().putBoolean("haptic_feedback", it).apply()
                                                if (isBubbleServiceRunning) {
                                                    startOrRefreshBubbleService()
                                                }
                                            }
                                        )
                                    }

                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable {
                                                val updated = !autoStartBubble
                                                autoStartBubble = updated
                                                FloatingBubbleService.setAutoStartEnabled(context, updated)
                                            }
                                            .padding(vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = "Start on boot",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(end = 12.dp)
                                        )
                                        Switch(
                                            checked = autoStartBubble,
                                            onCheckedChange = {
                                                autoStartBubble = it
                                                FloatingBubbleService.setAutoStartEnabled(context, it)
                                            }
                                        )
                                    }

                                    Text(
                                        text = "Size: ${bubbleSize.roundToInt()} dp",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )

                                    Slider(
                                        value = bubbleSize,
                                        onValueChange = { bubbleSize = it.roundToInt().toFloat() },
                                        onValueChangeFinished = {
                                            prefs.edit()
                                                .putFloat(FloatingBubbleService.KEY_BUBBLE_SIZE, bubbleSize)
                                                .apply()
                                            if (isBubbleServiceRunning) {
                                                startOrRefreshBubbleService()
                                            }
                                        },
                                        valueRange = FloatingBubbleService.MIN_BUBBLE_SIZE_DP..FloatingBubbleService.MAX_BUBBLE_SIZE_DP,
                                        modifier = Modifier.fillMaxWidth()
                                    )

                                    Surface(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f)
                                    ) {
                                        Column(modifier = Modifier.fillMaxWidth()) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable { bubblePreviewExpanded = !bubblePreviewExpanded }
                                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text(
                                                    text = "Preview",
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.Medium,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                                Icon(
                                                    imageVector = if (bubblePreviewExpanded) {
                                                        Icons.Default.ExpandLess
                                                    } else {
                                                        Icons.Default.ExpandMore
                                                    },
                                                    contentDescription = if (bubblePreviewExpanded) {
                                                        "Collapse preview"
                                                    } else {
                                                        "Expand preview"
                                                    },
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            AnimatedVisibility(visible = bubblePreviewExpanded) {
                                                BubbleInteractivePreview(
                                                    bubbleSize = bubbleSize,
                                                    modifier = Modifier.padding(
                                                        start = 12.dp,
                                                        end = 12.dp,
                                                        bottom = 12.dp
                                                    )
                                                )
                                            }
                                        }
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Button(
                                            onClick = {
                                                FloatingBubbleService.setBubbleEnabledByUser(context, false)
                                                val stopIntent = Intent(context, FloatingBubbleService::class.java).apply {
                                                    action = FloatingBubbleService.ACTION_EXPLICIT_STOP
                                                }
                                                try {
                                                    context.startService(stopIntent)
                                                } catch (_: Throwable) {
                                                }
                                                context.stopService(Intent(context, FloatingBubbleService::class.java))
                                            },
                                            enabled = isBubbleServiceRunning,
                                            modifier = Modifier.weight(1f),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = MaterialTheme.colorScheme.error
                                            )
                                        ) {
                                            Text("Stop")
                                        }

                                        Button(
                                            onClick = {
                                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
                                                    !Settings.canDrawOverlays(context)
                                                ) {
                                                    android.widget.Toast.makeText(
                                                        context,
                                                        "Please grant Overlay Permission first!",
                                                        android.widget.Toast.LENGTH_LONG
                                                    ).show()
                                                    return@Button
                                                }
                                                if (!micPermissionState.status.isGranted) {
                                                    android.widget.Toast.makeText(
                                                        context,
                                                        "Please grant Microphone Permission first!",
                                                        android.widget.Toast.LENGTH_LONG
                                                    ).show()
                                                    return@Button
                                                }
                                                startOrRefreshBubbleService()
                                            },
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text(if (isBubbleServiceRunning) "Refresh" else "Start")
                                        }
                                    }
                                }
                            }

                            if (isDeveloperModeUnlocked) {
                                Spacer(modifier = Modifier.height(16.dp))
                                DeveloperModeSection(
                                    onHideDeveloperMode = {}
                                )
                            }

                            Spacer(modifier = Modifier.height(16.dp))
                        }
                    }
                }
            }
        }
    }
}
