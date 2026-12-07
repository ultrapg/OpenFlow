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

package com.voicebubble.openflow.overlay

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.voicebubble.openflow.core.audio.AudioRecordingController
import com.voicebubble.openflow.core.speech.PipelinePhase
import com.voicebubble.openflow.core.speech.ProcessingProgress
import com.voicebubble.openflow.core.speech.ProcessingStageKind
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin

private data class BubbleStyleTokens(
    val containerColor: Color,
    val contentColor: Color,
    val borderColor: Color,
    val borderWidth: Dp,
    val tonalElevation: Dp,
    val idleShadowElevation: Dp,
    val idleCornerRatio: Float
)

private fun resolveBubbleStyleTokens(
    style: BubbleStyle,
    state: OverlayBubbleState,
    colorScheme: ColorScheme,
    isDark: Boolean
): BubbleStyleTokens {
    val successGreen = Color(0xFF00C853)
    return when (style) {
        BubbleStyle.SQUIRCLE -> {
            val container = when (state) {
                OverlayBubbleState.IDLE -> colorScheme.primaryContainer
                OverlayBubbleState.RECORDING -> colorScheme.errorContainer
                OverlayBubbleState.PROCESSING -> colorScheme.secondaryContainer
                OverlayBubbleState.SUCCESS -> successGreen
            }
            val content = when (state) {
                OverlayBubbleState.IDLE -> colorScheme.onPrimaryContainer
                OverlayBubbleState.RECORDING -> colorScheme.onErrorContainer
                OverlayBubbleState.PROCESSING -> colorScheme.onSecondaryContainer
                OverlayBubbleState.SUCCESS -> Color.White
            }
            BubbleStyleTokens(
                containerColor = container,
                contentColor = content,
                borderColor = content.copy(alpha = 0.14f),
                borderWidth = 1.dp,
                tonalElevation = 3.dp,
                idleShadowElevation = 4.dp,
                idleCornerRatio = 0.34f
            )
        }

        BubbleStyle.CIRCLE -> {
            val container = when (state) {
                OverlayBubbleState.IDLE -> colorScheme.primary
                OverlayBubbleState.RECORDING -> colorScheme.error
                OverlayBubbleState.PROCESSING -> colorScheme.tertiary
                OverlayBubbleState.SUCCESS -> successGreen
            }
            val content = when (state) {
                OverlayBubbleState.IDLE -> colorScheme.onPrimary
                OverlayBubbleState.RECORDING -> colorScheme.onError
                OverlayBubbleState.PROCESSING -> colorScheme.onTertiary
                OverlayBubbleState.SUCCESS -> Color.White
            }
            BubbleStyleTokens(
                containerColor = container,
                contentColor = content,
                borderColor = Color.White.copy(alpha = 0.22f),
                borderWidth = 1.dp,
                tonalElevation = 0.dp,
                idleShadowElevation = 6.dp,
                idleCornerRatio = 0.50f
            )
        }

        BubbleStyle.GLASS -> {
            val (container, content, border) = when (state) {
                OverlayBubbleState.IDLE -> Triple(
                    colorScheme.surfaceContainerHigh.copy(alpha = if (isDark) 0.72f else 0.80f),
                    colorScheme.onSurface,
                    if (isDark) Color.White.copy(alpha = 0.34f) else colorScheme.outline.copy(alpha = 0.38f)
                )
                OverlayBubbleState.RECORDING -> {
                    val accent = if (isDark) Color(0xFFFF6B7A) else Color(0xFFD32F2F)
                    val bg = if (isDark) Color(0xFF3E1218) else Color(0xFFFFE5E8)
                    Triple(bg.copy(alpha = 0.82f), accent, accent.copy(alpha = 0.48f))
                }
                OverlayBubbleState.PROCESSING -> Triple(
                    colorScheme.surfaceContainerHigh.copy(alpha = if (isDark) 0.76f else 0.84f),
                    colorScheme.primary,
                    colorScheme.primary.copy(alpha = 0.42f)
                )
                OverlayBubbleState.SUCCESS -> Triple(
                    successGreen.copy(alpha = 0.84f),
                    Color.White,
                    Color.White.copy(alpha = 0.42f)
                )
            }
            BubbleStyleTokens(
                containerColor = container,
                contentColor = content,
                borderColor = border,
                borderWidth = 1.25.dp,
                tonalElevation = 0.dp,
                idleShadowElevation = 2.dp,
                idleCornerRatio = 0.42f
            )
        }

        BubbleStyle.MINIMAL -> {
            val (container, content, border) = when (state) {
                OverlayBubbleState.IDLE -> Triple(
                    colorScheme.surface.copy(alpha = 0.95f),
                    colorScheme.onSurface,
                    colorScheme.outline.copy(alpha = 0.55f)
                )
                OverlayBubbleState.RECORDING -> Triple(
                    colorScheme.surface.copy(alpha = 0.96f),
                    colorScheme.error,
                    colorScheme.error.copy(alpha = 0.82f)
                )
                OverlayBubbleState.PROCESSING -> Triple(
                    colorScheme.surface.copy(alpha = 0.96f),
                    colorScheme.onSurface,
                    colorScheme.outline.copy(alpha = 0.65f)
                )
                OverlayBubbleState.SUCCESS -> Triple(
                    colorScheme.surface.copy(alpha = 0.96f),
                    successGreen,
                    successGreen.copy(alpha = 0.85f)
                )
            }
            BubbleStyleTokens(
                containerColor = container,
                contentColor = content,
                borderColor = border,
                borderWidth = 1.5.dp,
                tonalElevation = 0.dp,
                idleShadowElevation = 1.dp,
                idleCornerRatio = 0.28f
            )
        }

        BubbleStyle.NEON -> {
            val (container, accent) = when (state) {
                OverlayBubbleState.IDLE -> Color(0xFF10131C) to Color(0xFF38BDF8)
                OverlayBubbleState.RECORDING -> Color(0xFF1A0D14) to Color(0xFFFF3B6B)
                OverlayBubbleState.PROCESSING -> Color(0xFF131124) to Color(0xFFA78BFA)
                OverlayBubbleState.SUCCESS -> Color(0xFF0A1D14) to Color(0xFF34D399)
            }
            BubbleStyleTokens(
                containerColor = container,
                contentColor = accent,
                borderColor = accent.copy(alpha = 0.88f),
                borderWidth = 1.5.dp,
                tonalElevation = 0.dp,
                idleShadowElevation = 6.dp,
                idleCornerRatio = 0.50f
            )
        }
    }
}

@Composable
fun BubbleOverlayComponent(
    audioController: AudioRecordingController,
    bubbleState: OverlayBubbleState,
    isInputFieldFocused: Boolean,
    processingProgress: String,
    processingState: ProcessingProgress = ProcessingProgress.EMPTY,
    bubbleSize: Float = FloatingBubbleService.DEFAULT_BUBBLE_SIZE_DP,
    bubbleStyle: BubbleStyle = BubbleStyle.DEFAULT,
    pipelinePhase: PipelinePhase = PipelinePhase.READY,
    isModelLoaded: Boolean = true,
    liveTranscriptText: String = "",
    isLiveStreamingMode: Boolean = false,
    onDragDelta: (Float, Float) -> Unit,
    onStartRecording: () -> Unit,
    onStopRecording: () -> Unit
) {
    val isVisible = isInputFieldFocused || bubbleState != OverlayBubbleState.IDLE
    val rms by audioController.rmsLevel.collectAsState()
    val latestBubbleState by rememberUpdatedState(bubbleState)
    val latestStartRecording by rememberUpdatedState(onStartRecording)
    val latestStopRecording by rememberUpdatedState(onStopRecording)

    BubbleVisualSurface(
        bubbleState = bubbleState,
        rms = rms,
        isVisible = isVisible,
        processingProgress = processingProgress,
        processingState = processingState,
        bubbleSize = bubbleSize,
        bubbleStyle = bubbleStyle,
        isLoadingModels = pipelinePhase == PipelinePhase.LOADING || pipelinePhase == PipelinePhase.WARMING_UP,
        liveTranscriptText = liveTranscriptText,
        isLiveStreamingMode = isLiveStreamingMode,
        onDragDelta = onDragDelta,
        onClick = {
            when (latestBubbleState) {
                OverlayBubbleState.IDLE, OverlayBubbleState.SUCCESS -> latestStartRecording()
                OverlayBubbleState.RECORDING -> latestStopRecording()
                OverlayBubbleState.PROCESSING -> {}
            }
        }
    )
}

@Composable
private fun BubbleVisualSurface(
    bubbleState: OverlayBubbleState,
    rms: Float,
    isVisible: Boolean,
    processingProgress: String,
    processingState: ProcessingProgress,
    bubbleSize: Float,
    bubbleStyle: BubbleStyle,
    isLoadingModels: Boolean,
    liveTranscriptText: String,
    isLiveStreamingMode: Boolean,
    onDragDelta: ((Float, Float) -> Unit)?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val safeSize = bubbleSize.coerceIn(
        FloatingBubbleService.MIN_BUBBLE_SIZE_DP,
        FloatingBubbleService.MAX_BUBBLE_SIZE_DP
    )
    val isCompact = safeSize < 36f

    val visibilityProgress by animateFloatAsState(
        targetValue = if (isVisible) 1f else 0f,
        animationSpec = if (isVisible) {
            spring(
                dampingRatio = 0.74f,
                stiffness = Spring.StiffnessMedium
            )
        } else {
            tween(durationMillis = 150, easing = FastOutSlowInEasing)
        },
        label = "m3BubbleVisibilityProgress"
    )

    val colorScheme = MaterialTheme.colorScheme
    val isDark = isSystemInDarkTheme()
    val styleTokens = resolveBubbleStyleTokens(
        style = bubbleStyle,
        state = bubbleState,
        colorScheme = colorScheme,
        isDark = isDark
    )

    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    var isDragging by remember { mutableStateOf(false) }

    val effectiveState = remember(processingState, processingProgress) {
        if (processingState.label.isNotBlank()) {
            processingState
        } else if (processingProgress.isNotBlank()) {
            ProcessingProgress(label = processingProgress)
        } else {
            ProcessingProgress.EMPTY
        }
    }
    val hasAnyProgressText = effectiveState.label.isNotBlank()
    val hasChunkCounter = effectiveState.hasChunkProgress
    val chunkBadgeText = if (hasChunkCounter) {
        "${effectiveState.chunkCurrent}/${effectiveState.chunkTotal}"
    } else {
        ""
    }
    val detailTagText = effectiveState.detail?.trim()?.takeIf { it.isNotEmpty() }.orEmpty()

    val pillHorizontalPad = if (isCompact) 8.dp else 12.dp
    val spinnerSize = if (hasAnyProgressText) {
        (safeSize * 0.30f).coerceIn(11f, 15f).dp
    } else {
        (safeSize * 0.44f).dp
    }
    val spinnerStroke = if (isCompact) 1.6.dp else 2.dp
    val spinnerLabelGap = if (isCompact) 5.dp else 7.dp

    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val labelStyle = MaterialTheme.typography.labelMedium.copy(
        fontSize = if (isCompact) 11.sp else 12.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.1.sp
    )
    val detailStyle = MaterialTheme.typography.labelSmall.copy(
        fontSize = if (isCompact) 9.sp else 10.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.2.sp
    )
    val counterStyle = MaterialTheme.typography.labelSmall.copy(
        fontSize = if (isCompact) 9.sp else 10.sp,
        fontWeight = FontWeight.SemiBold,
        fontFeatureSettings = "tnum"
    )

    val measuredContentWidthDp = remember(
        effectiveState.label,
        detailTagText,
        chunkBadgeText,
        labelStyle,
        detailStyle,
        counterStyle,
        density
    ) {
        if (effectiveState.label.isEmpty()) {
            0.dp
        } else {
            val labelWidthPx = textMeasurer.measure(
                text = effectiveState.label,
                style = labelStyle,
                maxLines = 1,
                softWrap = false
            ).size.width
            val detailWidthPx = if (detailTagText.isNotEmpty()) {
                textMeasurer.measure(
                    text = detailTagText,
                    style = detailStyle,
                    maxLines = 1,
                    softWrap = false
                ).size.width
            } else 0
            val counterWidthPx = if (chunkBadgeText.isNotEmpty()) {
                textMeasurer.measure(
                    text = chunkBadgeText,
                    style = counterStyle,
                    maxLines = 1,
                    softWrap = false
                ).size.width
            } else 0
            val labelDp = with(density) { labelWidthPx.toDp() }
            val detailDp = if (detailTagText.isNotEmpty()) with(density) { detailWidthPx.toDp() } + 15.dp else 0.dp
            val counterDp = if (chunkBadgeText.isNotEmpty()) with(density) { counterWidthPx.toDp() } + 11.dp else 0.dp
            labelDp + detailDp + counterDp
        }
    }

    val livePreviewText = remember(isLiveStreamingMode, liveTranscriptText, effectiveState.label) {
        if (!isLiveStreamingMode) {
            ""
        } else {
            val clean = liveTranscriptText.trim()
            when {
                clean.length > 36 -> "…" + clean.takeLast(35).trimStart()
                clean.isNotEmpty() -> clean
                effectiveState.label.isNotBlank() -> effectiveState.label
                else -> "Live"
            }
        }
    }

    val measuredLivePreviewDp = remember(livePreviewText, labelStyle, density) {
        if (livePreviewText.isEmpty()) {
            0.dp
        } else {
            val widthPx = textMeasurer.measure(
                text = livePreviewText,
                style = labelStyle,
                maxLines = 1,
                softWrap = false
            ).size.width
            with(density) { widthPx.toDp() }
        }
    }

    val targetWidth = when (bubbleState) {
        OverlayBubbleState.RECORDING -> {
            val baseRecordingDp = (safeSize + 36f).coerceAtLeast(62f).dp
            if (isLiveStreamingMode && livePreviewText.isNotEmpty()) {
                val extraGap = if (isCompact) 14.dp else 18.dp
                (baseRecordingDp + measuredLivePreviewDp + extraGap).coerceIn(baseRecordingDp, 248.dp)
            } else {
                baseRecordingDp
            }
        }
        OverlayBubbleState.PROCESSING -> {
            if (hasAnyProgressText) {
                (measuredContentWidthDp + pillHorizontalPad * 2 + spinnerSize + spinnerLabelGap + 2.dp)
                    .coerceAtLeast(safeSize.dp)
            } else {
                safeSize.dp
            }
        }
        OverlayBubbleState.SUCCESS -> safeSize.dp
        OverlayBubbleState.IDLE -> safeSize.dp
    }

    val width by animateDpAsState(
        targetValue = targetWidth,
        animationSpec = spring(
            dampingRatio = 0.76f,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "m3BubbleWidth"
    )

    val height by animateDpAsState(
        targetValue = safeSize.dp,
        animationSpec = spring(
            dampingRatio = 0.80f,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "m3BubbleHeight"
    )

    val cornerRadius by animateDpAsState(
        targetValue = when (bubbleState) {
            OverlayBubbleState.IDLE -> (safeSize * styleTokens.idleCornerRatio).dp
            else -> (safeSize * 0.50f).dp
        },
        animationSpec = spring(
            dampingRatio = 0.78f,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "m3CornerRadius"
    )

    val targetScale = when {
        isDragging -> 1.05f
        isPressed -> 0.93f
        else -> 1.0f
    }
    val scale by animateFloatAsState(
        targetValue = targetScale,
        animationSpec = spring(
            dampingRatio = 0.68f,
            stiffness = Spring.StiffnessMedium
        ),
        label = "m3BubbleScale"
    )

    val shadowElevation by animateDpAsState(
        targetValue = when {
            !isVisible -> 0.dp
            isDragging -> 10.dp
            isPressed -> 2.dp
            bubbleState == OverlayBubbleState.PROCESSING -> (styleTokens.idleShadowElevation + 2.dp)
            else -> styleTokens.idleShadowElevation
        },
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "m3BubbleElevation"
    )

    val containerColor by animateColorAsState(
        targetValue = styleTokens.containerColor,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "m3ContainerColor"
    )

    val contentColor by animateColorAsState(
        targetValue = styleTokens.contentColor,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "m3ContentColor"
    )

    val borderColor by animateColorAsState(
        targetValue = styleTokens.borderColor,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "m3BorderColor"
    )

    val targetFraction = effectiveState.chunkFraction ?: 0f
    val animatedChunkFraction by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "m3ChunkProgress"
    )

    val bubbleShape = RoundedCornerShape(cornerRadius)
    val effectiveScale = if (isVisible) {
        (scale * (0.86f + 0.14f * visibilityProgress)).coerceAtLeast(0.86f)
    } else {
        (scale * (0.4f + 0.6f * visibilityProgress)).coerceAtLeast(0.01f)
    }
    val effectiveAlpha = if (isVisible) 1f else visibilityProgress.coerceIn(0f, 1f)

    val latestDragDelta by rememberUpdatedState(onDragDelta)
    val dragModifier = if (onDragDelta != null) {
        Modifier.pointerInput(Unit) {
            detectDragGestures(
                onDragStart = { isDragging = true },
                onDragEnd = { isDragging = false },
                onDragCancel = { isDragging = false },
                onDrag = { change, dragAmount ->
                    change.consume()
                    if (!dragAmount.x.isNaN() && !dragAmount.y.isNaN()) {
                        latestDragDelta?.invoke(dragAmount.x, dragAmount.y)
                    }
                }
            )
        }
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .padding(4.dp)
            .graphicsLayer {
                scaleX = effectiveScale
                scaleY = effectiveScale
                alpha = effectiveAlpha
            },
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .size(width, height)
                .then(dragModifier)
                .clip(bubbleShape)
                .clickable(
                    interactionSource = interactionSource,
                    indication = androidx.compose.material3.ripple(),
                    onClick = onClick
                ),
            shape = bubbleShape,
            color = containerColor,
            contentColor = contentColor,
            tonalElevation = styleTokens.tonalElevation,
            shadowElevation = shadowElevation,
            border = BorderStroke(styleTokens.borderWidth, borderColor)
        ) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                AnimatedContent(
                    targetState = bubbleState,
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                    transitionSpec = {
                        (fadeIn(animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing)))
                            .togetherWith(
                                fadeOut(animationSpec = tween(durationMillis = 110, easing = FastOutSlowInEasing))
                            )
                            .using(null)
                    },
                    label = "m3BubbleStateContent"
                ) { state ->
                    when (state) {
                        OverlayBubbleState.IDLE -> {
                            IdleBubbleContent(
                                bubbleSize = safeSize,
                                contentColor = contentColor,
                                isLoadingModels = isLoadingModels,
                                strokeWidth = spinnerStroke
                            )
                        }

                        OverlayBubbleState.RECORDING -> {
                            if (isLiveStreamingMode && livePreviewText.isNotEmpty()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(horizontal = pillHorizontalPad),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(if (isCompact) 6.dp else 8.dp)
                                ) {
                                    RecordingBarsComponent(
                                        rms = rms,
                                        bubbleSize = safeSize,
                                        contentColor = contentColor,
                                        modifier = Modifier
                                    )
                                    Box(
                                        modifier = Modifier
                                            .width(1.dp)
                                            .height((safeSize * 0.36f).dp)
                                            .background(contentColor.copy(alpha = 0.22f))
                                    )
                                    Text(
                                        text = livePreviewText,
                                        color = contentColor,
                                        style = labelStyle,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                }
                            } else {
                                RecordingBarsComponent(
                                    rms = rms,
                                    bubbleSize = safeSize,
                                    contentColor = contentColor
                                )
                            }
                        }

                        OverlayBubbleState.PROCESSING -> {
                            Box(modifier = Modifier.fillMaxSize()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(horizontal = if (hasAnyProgressText) pillHorizontalPad else 0.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    if (hasChunkCounter && hasAnyProgressText) {
                                        ChunkProgressRing(
                                            fraction = animatedChunkFraction,
                                            color = contentColor,
                                            strokeWidth = spinnerStroke,
                                            modifier = Modifier.size(spinnerSize)
                                        )
                                    } else {
                                        CircularProgressIndicator(
                                            color = contentColor,
                                            strokeWidth = spinnerStroke,
                                            modifier = Modifier.size(spinnerSize)
                                        )
                                    }

                                    if (hasAnyProgressText) {
                                        Spacer(modifier = Modifier.width(spinnerLabelGap))
                                        AnimatedContent(
                                            targetState = effectiveState.label,
                                            transitionSpec = {
                                                (fadeIn(tween(150)) + slideInVertically(tween(160)) { it / 3 })
                                                    .togetherWith(
                                                        fadeOut(tween(100)) + slideOutVertically(tween(120)) { -it / 3 }
                                                    )
                                            },
                                            label = "m3StageLabel"
                                        ) { currentLabel ->
                                            Text(
                                                text = currentLabel,
                                                color = contentColor,
                                                style = labelStyle,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }

                                        if (detailTagText.isNotEmpty()) {
                                            Spacer(modifier = Modifier.width(5.dp))
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .background(contentColor.copy(alpha = 0.12f))
                                                    .padding(horizontal = 5.dp, vertical = 1.5.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = detailTagText,
                                                    color = contentColor.copy(alpha = 0.85f),
                                                    style = detailStyle,
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                            }
                                        }

                                        if (hasChunkCounter) {
                                            Spacer(modifier = Modifier.width(5.dp))
                                            Text(
                                                text = chunkBadgeText,
                                                color = contentColor.copy(alpha = 0.68f),
                                                style = counterStyle,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    }
                                }

                                // Minimalistic whisper-thin bottom progress strip for chunked dictations
                                if (hasChunkCounter && hasAnyProgressText) {
                                    val barHeight = if (isCompact) 1.5.dp else 2.dp
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomCenter)
                                            .fillMaxWidth()
                                            .height(barHeight)
                                            .background(contentColor.copy(alpha = 0.12f))
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth(animatedChunkFraction)
                                                .height(barHeight)
                                                .background(contentColor.copy(alpha = 0.68f))
                                        )
                                    }
                                }
                            }
                        }

                        OverlayBubbleState.SUCCESS -> {
                            SuccessCheckComponent(
                                bubbleSize = safeSize,
                                contentColor = contentColor
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChunkProgressRing(
    fraction: Float,
    color: Color,
    strokeWidth: Dp = 2.dp,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val strokePx = strokeWidth.toPx()
        val inset = strokePx / 2f
        val arcSize = Size(size.width - strokePx, size.height - strokePx)
        val topLeft = Offset(inset, inset)
        drawArc(
            color = color.copy(alpha = 0.22f),
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokePx, cap = StrokeCap.Round)
        )
        drawArc(
            color = color,
            startAngle = -90f,
            sweepAngle = 360f * fraction.coerceIn(0.05f, 1f),
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokePx, cap = StrokeCap.Round)
        )
    }
}

@Composable
private fun SuccessCheckComponent(
    bubbleSize: Float,
    contentColor: Color
) {
    var popped by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { popped = true }
    val checkScale by animateFloatAsState(
        targetValue = if (popped) 1f else 0.55f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "m3SuccessPop"
    )
    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                scaleX = checkScale
                scaleY = checkScale
            },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Rounded.Check,
            contentDescription = "Transcription complete",
            tint = contentColor,
            modifier = Modifier.size((bubbleSize * 0.46f).dp)
        )
    }
}

@Composable
fun RecordingBarsComponent(
    rms: Float,
    bubbleSize: Float,
    contentColor: Color,
    modifier: Modifier = Modifier.fillMaxSize()
) {
    val safeSize = bubbleSize.coerceIn(
        FloatingBubbleService.MIN_BUBBLE_SIZE_DP,
        FloatingBubbleService.MAX_BUBBLE_SIZE_DP
    )
    val isCompact = safeSize < 36f
    val clampedRms = rms.coerceIn(0f, 1f)
    val maxBarHeight = (safeSize * 0.48f).coerceAtLeast(11f)
    val minBarHeight = (safeSize * 0.14f).coerceAtLeast(3.5f)
    val bar2Boost = (safeSize * 0.055f).coerceIn(1.2f, 3f)
    val bar3Boost = (safeSize * 0.028f).coerceIn(0.6f, 1.5f)
    val barWidth = if (isCompact) 2.25.dp else 3.dp
    val barSpacing = if (isCompact) 2.25.dp else 3.dp
    val stopGap = (safeSize * 0.17f).coerceIn(5.5f, 10f).dp
    val stopIconSize = (safeSize * 0.38f).coerceIn(12f, 22f).dp

    val barSpring = spring<Dp>(
        dampingRatio = Spring.DampingRatioMediumBouncy,
        stiffness = Spring.StiffnessMedium
    )

    val bar1 by animateDpAsState(
        targetValue = (minBarHeight + (maxBarHeight - minBarHeight) * max(0.08f, clampedRms * 0.55f)).dp,
        animationSpec = barSpring,
        label = "bar1"
    )
    val bar2 by animateDpAsState(
        targetValue = (minBarHeight + bar2Boost + (maxBarHeight - minBarHeight - bar2Boost) * max(0.14f, clampedRms)).dp,
        animationSpec = barSpring,
        label = "bar2"
    )
    val bar3 by animateDpAsState(
        targetValue = (minBarHeight + bar3Boost + (maxBarHeight - minBarHeight - bar3Boost) * max(0.10f, clampedRms * 0.80f)).dp,
        animationSpec = barSpring,
        label = "bar3"
    )
    val bar4 by animateDpAsState(
        targetValue = (minBarHeight + (maxBarHeight - minBarHeight) * max(0.06f, clampedRms * 0.48f)).dp,
        animationSpec = barSpring,
        label = "bar4"
    )

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(barSpacing)
        ) {
            listOf(
                bar1 to 0.78f,
                bar2 to 1.0f,
                bar3 to 0.90f,
                bar4 to 0.72f
            ).forEach { (barHeight, alpha) ->
                Box(
                    modifier = Modifier
                        .width(barWidth)
                        .height(barHeight)
                        .clip(CircleShape)
                        .background(contentColor.copy(alpha = alpha))
                )
            }
        }

        Spacer(modifier = Modifier.width(stopGap))

        Icon(
            imageVector = Icons.Rounded.Stop,
            contentDescription = "Stop recording",
            tint = contentColor,
            modifier = Modifier.size(stopIconSize)
        )
    }
}

private enum class BubblePreviewMode(val label: String) {
    IDLE("Idle"),
    RECORDING("Recording"),
    LIVE("Live"),
    PROCESSING("Processing"),
    DONE("Done")
}

/**
 * Interactive preview rendering the live [BubbleVisualSurface] across all dictation states
 * with animated simulated speech RMS, live caption text, and chunk progress.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BubbleInteractivePreview(
    bubbleSize: Float,
    bubbleStyle: BubbleStyle,
    modifier: Modifier = Modifier
) {
    var previewMode by remember { mutableStateOf(BubblePreviewMode.RECORDING) }
    var simulatedRms by remember { mutableFloatStateOf(0.55f) }
    var simTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(previewMode) {
        simTick = 0
        when (previewMode) {
            BubblePreviewMode.RECORDING, BubblePreviewMode.LIVE -> {
                while (true) {
                    val phase = simTick * 0.45
                    val wave = 0.48f +
                        0.28f * sin(phase).toFloat() +
                        0.16f * sin(phase * 1.9 + PI / 3.0).toFloat()
                    val breathDip = if (simTick % 24 in 18..20) 0.16f else wave
                    simulatedRms = breathDip.coerceIn(0.12f, 0.94f)
                    simTick++
                    delay(80L)
                }
            }
            BubblePreviewMode.PROCESSING -> {
                while (true) {
                    delay(950L)
                    simTick = (simTick + 1) % 3
                }
            }
            else -> {
                simulatedRms = 0f
            }
        }
    }

    val overlayState = when (previewMode) {
        BubblePreviewMode.IDLE -> OverlayBubbleState.IDLE
        BubblePreviewMode.RECORDING, BubblePreviewMode.LIVE -> OverlayBubbleState.RECORDING
        BubblePreviewMode.PROCESSING -> OverlayBubbleState.PROCESSING
        BubblePreviewMode.DONE -> OverlayBubbleState.SUCCESS
    }

    val sampleLiveText = when ((simTick / 10) % 3) {
        0 -> "Meeting"
        1 -> "Meeting at 10..."
        else -> "Meeting at 10 tomorrow"
    }

    val sampleProgress = if (previewMode == BubblePreviewMode.PROCESSING) {
        val chunk = (simTick % 3) + 1
        ProcessingProgress(
            label = if (chunk < 3) "Transcribing" else "Formatting",
            detail = "EN",
            stage = if (chunk < 3) ProcessingStageKind.TRANSCRIBING else ProcessingStageKind.FORMATTING,
            chunkCurrent = chunk,
            chunkTotal = 3
        )
    } else {
        ProcessingProgress.EMPTY
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(100.dp),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                BubbleVisualSurface(
                    bubbleState = overlayState,
                    rms = simulatedRms,
                    isVisible = true,
                    processingProgress = sampleProgress.label,
                    processingState = sampleProgress,
                    bubbleSize = bubbleSize,
                    bubbleStyle = bubbleStyle,
                    isLoadingModels = false,
                    liveTranscriptText = sampleLiveText,
                    isLiveStreamingMode = previewMode == BubblePreviewMode.LIVE,
                    onDragDelta = null,
                    onClick = {
                        val all = BubblePreviewMode.entries
                        previewMode = all[(previewMode.ordinal + 1) % all.size]
                    }
                )
            }
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            BubblePreviewMode.entries.forEach { mode ->
                FilterChip(
                    selected = previewMode == mode,
                    onClick = { previewMode = mode },
                    label = { Text(mode.label) }
                )
            }
        }
    }
}

@Composable
private fun IdleBubbleContent(
    bubbleSize: Float,
    contentColor: Color,
    isLoadingModels: Boolean = false,
    strokeWidth: Dp = 2.dp,
    contentDescription: String? = "Start dictation"
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        if (isLoadingModels) {
            CircularProgressIndicator(
                color = contentColor.copy(alpha = 0.6f),
                strokeWidth = strokeWidth,
                modifier = Modifier.size((bubbleSize * 0.68f).dp)
            )
        }
        Icon(
            imageVector = Icons.Rounded.Mic,
            contentDescription = contentDescription,
            tint = contentColor,
            modifier = Modifier.size((bubbleSize * 0.46f).dp)
        )
    }
}
