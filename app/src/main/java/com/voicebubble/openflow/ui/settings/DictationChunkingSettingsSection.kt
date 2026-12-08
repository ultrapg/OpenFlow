package com.voicebubble.openflow.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.voicebubble.openflow.settings.CohereTranscribeVariant
import com.voicebubble.openflow.settings.DictationChunkSettings
import com.voicebubble.openflow.settings.NemotronChunkSize
import com.voicebubble.openflow.settings.ParakeetUltraVariant
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Settings for live "transcribe while recording" and pause-split dictation chunking.
 * Changes are persisted immediately and picked up by the next dictation (no service restart needed).
 */
@Composable
fun DictationChunkingSettingsSection(
    modifier: Modifier = Modifier,
    earEnabled: Boolean = true,
    isNemotronLiveMode: Boolean = false,
    nemotronChunkSize: NemotronChunkSize = NemotronChunkSize.MS_560,
    isParakeetUltraMode: Boolean = false,
    parakeetUltraVariant: ParakeetUltraVariant = ParakeetUltraVariant.LITERT_NPU,
    isCohereTranscribeMode: Boolean = false,
    cohereTranscribeVariant: CohereTranscribeVariant = CohereTranscribeVariant.ONNX_INT8,
    isParakeetReduxMode: Boolean = false
) {
    val context = LocalContext.current
    var settings by remember { mutableStateOf(DictationChunkSettings.load(context)) }

    fun apply(updated: DictationChunkSettings, persist: Boolean) {
        settings = updated.sanitized()
        if (persist) DictationChunkSettings.save(context, settings)
    }

    Card(
        modifier = modifier.fillMaxWidth(),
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
                    text = "Dictation Chunking",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                if (isNemotronLiveMode) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Text(
                            text = "Nemotron · ${nemotronChunkSize.shortLabel}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                } else if (isParakeetUltraMode) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Text(
                            text = "Parakeet · ${parakeetUltraVariant.shortLabel}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                } else if (isCohereTranscribeMode) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Text(
                            text = "Cohere · ${cohereTranscribeVariant.shortLabel}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                } else if (isParakeetReduxMode) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Text(
                            text = "Redux · 199 MB",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            Text(
                text = if (isNemotronLiveMode) {
                    "Live vs batch decoding"
                } else {
                    "Splits long speech at pauses"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            HorizontalDivider()

            if (isNemotronLiveMode) {
                ChunkSwitchRow(
                    title = "Live transcription",
                    subtitle = if (settings.liveTranscriptionEnabled) {
                        "Streams ${nemotronChunkSize.shortLabel} chunks"
                    } else {
                        "Decodes on Stop"
                    },
                    checked = settings.liveTranscriptionEnabled,
                    onCheckedChange = { apply(settings.copy(liveTranscriptionEnabled = it), persist = true) }
                )

                if (!settings.liveTranscriptionEnabled) {
                    ChunkSwitchRow(
                        title = "Split at pauses",
                        subtitle = null,
                        checked = settings.chunkingEnabled,
                        onCheckedChange = { apply(settings.copy(chunkingEnabled = it), persist = true) }
                    )
                    if (settings.chunkingEnabled) {
                        ChunkSlider(
                            label = String.format(Locale.US, "Max chunk: %.0fs", settings.maxChunkSeconds),
                            value = settings.maxChunkSeconds,
                            range = DictationChunkSettings.MIN_MAX_CHUNK_SECONDS..DictationChunkSettings.MAX_MAX_CHUNK_SECONDS,
                            steps = 21,
                            enabled = true,
                            onChange = { apply(settings.copy(maxChunkSeconds = it.roundToInt().toFloat()), persist = false) },
                            onFinished = { apply(settings, persist = true) }
                        )
                        ChunkSlider(
                            label = String.format(Locale.US, "Silence threshold: %.3f", settings.silenceThreshold),
                            value = settings.silenceThreshold,
                            range = DictationChunkSettings.MIN_SILENCE_THRESHOLD..DictationChunkSettings.MAX_SILENCE_THRESHOLD,
                            steps = 0,
                            enabled = true,
                            onChange = { apply(settings.copy(silenceThreshold = (it * 1000f).roundToInt() / 1000f), persist = false) },
                            onFinished = { apply(settings, persist = true) }
                        )
                    }
                }
            } else {
                ChunkSwitchRow(
                    title = "Audio chunking",
                    subtitle = if (!settings.chunkingEnabled) {
                        "Single pass (auto-splits >60s)"
                    } else {
                        null
                    },
                    checked = settings.chunkingEnabled,
                    onCheckedChange = { apply(settings.copy(chunkingEnabled = it), persist = true) }
                )

                if (settings.chunkingEnabled) {
                    ChunkSwitchRow(
                        title = "Live transcription",
                        subtitle = null,
                        checked = settings.liveTranscriptionEnabled,
                        onCheckedChange = { apply(settings.copy(liveTranscriptionEnabled = it), persist = true) }
                    )
                }

                if (settings.liveActive) {
                    ChunkSlider(
                        label = String.format(Locale.US, "Pause split: %.2fs", settings.pauseMs / 1000.0),
                        value = settings.pauseMs.toFloat(),
                        range = DictationChunkSettings.MIN_PAUSE_MS.toFloat()..DictationChunkSettings.MAX_PAUSE_MS.toFloat(),
                        steps = 34,
                        enabled = true,
                        onChange = { apply(settings.copy(pauseMs = ((it / 50f).roundToInt() * 50)), persist = false) },
                        onFinished = { apply(settings, persist = true) }
                    )
                    ChunkSlider(
                        label = String.format(Locale.US, "Min chunk: %.0fs", settings.minLiveChunkSeconds),
                        value = settings.minLiveChunkSeconds,
                        range = DictationChunkSettings.MIN_LIVE_CHUNK_SECONDS_LOWER..DictationChunkSettings.MIN_LIVE_CHUNK_SECONDS_UPPER,
                        steps = 12,
                        enabled = true,
                        onChange = { apply(settings.copy(minLiveChunkSeconds = it.roundToInt().toFloat()), persist = false) },
                        onFinished = { apply(settings, persist = true) }
                    )
                    ChunkSwitchRow(
                        title = "Smart pause",
                        subtitle = "Shorter pauses in long speech",
                        checked = settings.adaptivePause,
                        onCheckedChange = { apply(settings.copy(adaptivePause = it), persist = true) }
                    )
                    if (earEnabled) {
                        ChunkSwitchRow(
                            title = "Reuse language",
                            subtitle = "Detect once per dictation",
                            checked = settings.reuseLanguage,
                            onCheckedChange = { apply(settings.copy(reuseLanguage = it), persist = true) }
                        )
                    }
                }

                if (settings.chunkingEnabled) {
                    ChunkSlider(
                        label = String.format(Locale.US, "Max chunk: %.0fs", settings.maxChunkSeconds),
                        value = settings.maxChunkSeconds,
                        range = DictationChunkSettings.MIN_MAX_CHUNK_SECONDS..DictationChunkSettings.MAX_MAX_CHUNK_SECONDS,
                        steps = 21,
                        enabled = true,
                        onChange = { apply(settings.copy(maxChunkSeconds = it.roundToInt().toFloat()), persist = false) },
                        onFinished = { apply(settings, persist = true) }
                    )
                    ChunkSlider(
                        label = String.format(Locale.US, "Silence threshold: %.3f", settings.silenceThreshold),
                        value = settings.silenceThreshold,
                        range = DictationChunkSettings.MIN_SILENCE_THRESHOLD..DictationChunkSettings.MAX_SILENCE_THRESHOLD,
                        steps = 0,
                        enabled = true,
                        onChange = { apply(settings.copy(silenceThreshold = (it * 1000f).roundToInt() / 1000f), persist = false) },
                        onFinished = { apply(settings, persist = true) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(2.dp))
            OutlinedButton(
                onClick = { apply(DictationChunkSettings(), persist = true) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Reset")
            }
        }
    }
}

@Composable
private fun ChunkSwitchRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

@Composable
private fun ChunkSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    enabled: Boolean = true,
    onChange: (Float) -> Unit,
    onFinished: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(top = 2.dp)
        )
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            onValueChangeFinished = onFinished,
            valueRange = range,
            steps = steps,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth()
        )
    }
}
