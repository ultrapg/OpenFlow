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

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.voicebubble.openflow.core.speech.GeminiNanoAvailability
import com.voicebubble.openflow.core.speech.GeminiNanoBenchmarkResult
import com.voicebubble.openflow.core.speech.GeminiNanoCatalogState
import com.voicebubble.openflow.core.speech.GeminiNanoManager
import com.voicebubble.openflow.core.speech.GeminiNanoTextProcessor
import com.voicebubble.openflow.core.speech.GeminiNanoVariantStatus
import com.voicebubble.openflow.settings.GeminiNanoVariant
import com.voicebubble.openflow.settings.GemmaPromptPreset
import com.voicebubble.openflow.settings.LlmBenchmarkSample
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Compact pill showing active Gemini Nano status inside the live resource overview card.
 */
@Composable
internal fun GeminiNanoStatusChip(
    variant: GeminiNanoVariant,
    isActive: Boolean,
    status: GeminiNanoVariantStatus
) {
    val containerColor = when {
        status.isDownloading -> MaterialTheme.colorScheme.secondaryContainer
        status.isAvailable && isActive -> MaterialTheme.colorScheme.primaryContainer
        status.isAvailable -> Color(0xFF2E7D32).copy(alpha = 0.14f)
        status.isDownloadable -> MaterialTheme.colorScheme.tertiaryContainer
        else -> MaterialTheme.colorScheme.surface.copy(alpha = 0.7f)
    }
    val contentColor = when {
        status.isDownloading -> MaterialTheme.colorScheme.onSecondaryContainer
        status.isAvailable && isActive -> MaterialTheme.colorScheme.onPrimaryContainer
        status.isAvailable -> Color(0xFF1B5E20)
        status.isDownloadable -> MaterialTheme.colorScheme.onTertiaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val statusWord = when {
        status.isDownloading -> "${(status.progressFraction * 100).roundToInt()}%"
        status.isAvailable && isActive -> "Active"
        status.isAvailable -> "Ready"
        status.isDownloadable -> "Download"
        status.availability == GeminiNanoAvailability.CHECKING -> "Checking"
        else -> status.availability.label
    }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = containerColor
    ) {
        Text(
            text = "${variant.shortLabel}: $statusWord",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = contentColor,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

/**
 * Clean 2-card Fast / Full picker and explicit on-demand download control for Gemini Nano (AICore).
 * Selecting a variant never triggers an automatic download.
 */
@Composable
internal fun GeminiNanoLocalPickerPanel(
    selectedVariant: GeminiNanoVariant,
    nanoCatalog: GeminiNanoCatalogState,
    onSelectVariant: (GeminiNanoVariant) -> Unit,
    onRefreshStatus: () -> Unit,
    onDownloadVariant: (GeminiNanoVariant) -> Unit,
    onCancelDownload: (GeminiNanoVariant) -> Unit
) {
    val selectedStatus = nanoCatalog.statusOf(selectedVariant)

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "Gemini Nano",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Text(
                            text = "AICore · 0 MB",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                IconButton(
                    onClick = onRefreshStatus,
                    enabled = !nanoCatalog.isRefreshing,
                    modifier = Modifier.size(30.dp)
                ) {
                    if (nanoCatalog.isRefreshing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Refresh AICore status",
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Side-by-side picker: Fast vs Full (strictly selection-only, no auto-download)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(GeminiNanoVariant.FAST, GeminiNanoVariant.FULL).forEach { variant ->
                    val status = nanoCatalog.statusOf(variant)
                    val selected = selectedVariant == variant
                    val badgeLabel = when {
                        status.isDownloading -> "${(status.progressFraction * 100).roundToInt()}%"
                        status.isAvailable -> "Ready"
                        status.isDownloadable -> "Downloadable"
                        status.availability == GeminiNanoAvailability.CHECKING -> "Checking"
                        status.availability == GeminiNanoAvailability.UNKNOWN -> "Check"
                        else -> "Unavailable"
                    }
                    val tokenBadge = status.tokenLimit?.let { "$it tok" }

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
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
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSelectVariant(variant) }
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (variant == GeminiNanoVariant.FAST) "Fast" else "Full",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }
                                )
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = "Selected",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            Text(
                                text = if (variant == GeminiNanoVariant.FAST) {
                                    "Lowest latency"
                                } else {
                                    "Higher accuracy"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.82f)
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (tokenBadge != null) "$badgeLabel · $tokenBadge" else badgeLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = when {
                                    status.isAvailable -> Color(0xFF1B5E20)
                                    status.isDownloadable || status.isDownloading -> MaterialTheme.colorScheme.primary
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            when {
                selectedStatus.isAvailable -> {
                    val details = buildList {
                        add("Ready via AICore")
                        selectedStatus.baseModelName?.let { add(it) }
                        selectedStatus.tokenLimit?.let { add("$it tok window") }
                    }.joinToString(" · ")
                    Text(
                        text = details,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = Color(0xFF1B5E20)
                    )
                    Text(
                        text = "Short context window — long text auto-chunks safely.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                selectedStatus.isDownloading -> {
                    LinearProgressIndicator(
                        progress = { selectedStatus.progressFraction.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Downloading ${selectedVariant.shortLabel}… ${(selectedStatus.progressFraction * 100).roundToInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        OutlinedButton(onClick = { onCancelDownload(selectedVariant) }) {
                            Text("Cancel")
                        }
                    }
                }

                selectedStatus.isDownloadable -> {
                    OutlinedButton(
                        onClick = { onDownloadVariant(selectedVariant) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Default.CloudDownload,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Download ${selectedVariant.shortLabel}")
                    }
                    Text(
                        text = "Managed by Android AICore (no app storage used).",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                selectedStatus.availability == GeminiNanoAvailability.CHECKING -> {
                    Text(
                        text = "Checking AICore availability...",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                else -> {
                    Text(
                        text = selectedStatus.errorMessage
                            ?: "${selectedVariant.shortLabel} is not available on this device.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(
                        onClick = onRefreshStatus,
                        enabled = !nanoCatalog.isRefreshing,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Recheck AICore")
                    }
                }
            }

            nanoCatalog.lastRuntimeWarning?.takeIf { it.isNotBlank() }?.let { warning ->
                Text(
                    text = warning,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

/**
 * Compact single-tap test action inside Advanced AI Options for verifying Gemini Nano output & speed.
 */
@Composable
internal fun GeminiNanoQuickTestButton(
    selectedVariant: GeminiNanoVariant,
    selectedStatus: GeminiNanoVariantStatus,
    preset: GemmaPromptPreset,
    customPrompt: String,
    languageCode: String?,
    customVocabulary: List<String>,
    disableThinking: Boolean
) {
    val scope = rememberCoroutineScope()
    var isRunning by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<GeminiNanoBenchmarkResult?>(null) }
    var testError by remember { mutableStateOf<String?>(null) }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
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
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Quick Test (${selectedVariant.shortLabel})",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Runs a sample cleanup pass on AICore",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                OutlinedButton(
                    enabled = selectedStatus.isAvailable && !isRunning,
                    onClick = {
                        isRunning = true
                        testError = null
                        scope.launch {
                            try {
                                testResult = GeminiNanoTextProcessor.runQuickBenchmark(
                                    inputText = LlmBenchmarkSample.EXAMPLE_1_CASUAL_FILLERS.sampleText,
                                    variant = selectedVariant,
                                    preset = preset,
                                    customPrompt = customPrompt,
                                    languageCode = languageCode,
                                    customVocabulary = customVocabulary,
                                    disableThinking = disableThinking
                                )
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (t: Throwable) {
                                testError = GeminiNanoManager.describeGenAiException(t)
                            } finally {
                                isRunning = false
                            }
                        }
                    }
                ) {
                    if (isRunning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Testing...")
                    } else {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Test")
                    }
                }
            }

            testResult?.let { res ->
                val meta = buildList {
                    add("${res.latencyMs} ms")
                    res.baseModelName?.let { add(it) }
                    res.tokenLimit?.let { add("$it tok") }
                }.joinToString(" · ")
                Text(
                    text = "$meta\n${res.cleanedOutput}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            testError?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}
