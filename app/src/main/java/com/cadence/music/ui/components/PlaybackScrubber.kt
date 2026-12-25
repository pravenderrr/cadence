package com.cadence.music.ui.components

import android.os.SystemClock
import android.util.Log
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cadence.music.player.PlaybackProgress
import com.cadence.music.ui.theme.LocalCadenceColors
import com.cadence.music.ui.theme.MotionTokens
import com.cadence.music.ui.theme.rememberIsAppResumed
import com.cadence.music.util.AudioFormatHelper
import com.cadence.music.util.TrackContentFilter
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive

/**
 * Isolated, lifecycle-safe, draw-phase playback scrubber.
 *
 * - Collects [progressFlow] strictly inside this composable so the parent Now Playing sheet
 *   (album art, mesh gradient, transport buttons, lyrics/queue shells) experiences zero
 *   recomposition per tick.
 * - Keyed by [trackId] so switching tracks cancels any active drag and snaps straight to 0f
 *   with zero backward-sweep animation.
 * - Interpolates playback smoothly via [SystemClock.elapsedRealtime] inside a frame loop gated
 *   strictly on `isPlaying && !isBuffering && !isExtracting && !isDragging && isResumed`.
 * - Draws track, buffered progress bar, active fill, and thumb purely inside [Canvas] draw phase.
 */
@Composable
fun PlaybackScrubber(
    trackId: String,
    fallbackDurationMs: Long,
    isPlaying: Boolean,
    isBuffering: Boolean,
    isExtracting: Boolean,
    progressFlow: StateFlow<PlaybackProgress>,
    onSeek: (Long) -> Unit,
    showQualityBadge: Boolean,
    qualityBadge: String,
    isPlayingOffline: Boolean,
    modifier: Modifier = Modifier,
    isCrossfading: Boolean = false,
    isTrackReadyForProgress: Boolean = isPlaying && !isBuffering && !isExtracting && !isCrossfading
) {
    val latestOnSeek by rememberUpdatedState(onSeek)
    var showRemainingTime by rememberSaveable { mutableStateOf(true) }

    key(trackId) {
        val haptic = LocalHapticFeedback.current
        val isResumed = rememberIsAppResumed()
        val rawProgress by progressFlow.collectAsStateWithLifecycle()

        // Guard against any lingering snapshot belonging to a previous track.
        val progress = if (rawProgress.trackId == trackId) {
            rawProgress
        } else {
            PlaybackProgress(
                trackId = trackId,
                positionMs = 0L,
                bufferedPositionMs = 0L,
                durationMs = fallbackDurationMs.coerceAtLeast(0L),
                positionTimestampMs = SystemClock.elapsedRealtime()
            )
        }

        val effectiveDurationMs = progress.durationMs
            .takeIf { it > 0L }
            ?: fallbackDurationMs.coerceAtLeast(0L)

        var isScrubbing by remember { mutableStateOf(false) }
        var dragFraction by remember { mutableFloatStateOf(0f) }

        fun safeTargetFromFraction(rawFraction: Float): Long? {
            if (!rawFraction.isFinite() || effectiveDurationMs <= 0L) return null
            val frac = rawFraction.coerceIn(0f, 1f)
            val maxSeekMs = (effectiveDurationMs - 500L).coerceAtLeast(0L)
            return (frac.toDouble() * effectiveDurationMs.toDouble()).toLong().coerceIn(0L, maxSeekMs)
        }

        // Read strictly inside Canvas draw phase for buttery 60/120Hz progress without relayout.
        val livePositionFraction = remember { mutableFloatStateOf(0f) }
        val displayedSeconds = remember { mutableLongStateOf(0L) }

        // Immediate sync whenever a fresh guarded snapshot arrives or track resets.
        val bufferedFraction = if (effectiveDurationMs > 0L) {
            (progress.bufferedPositionMs.toFloat() / effectiveDurationMs.toFloat()).coerceIn(0f, 1f)
        } else 0f

        LaunchedEffect(
            progress.positionMs,
            progress.durationMs,
            progress.positionTimestampMs,
            isScrubbing
        ) {
            if (!isScrubbing) {
                val frac = if (effectiveDurationMs > 0L) {
                    (progress.positionMs.toFloat() / effectiveDurationMs.toFloat()).coerceIn(0f, 1f)
                } else 0f
                livePositionFraction.floatValue = frac
                displayedSeconds.longValue = (progress.positionMs.coerceAtLeast(0L) / 1_000L)
            }
        }

        // Lifecycle-safe frame interpolation strictly while playing, token-ready, not crossfading, not scrubbing, and RESUMED.
        LaunchedEffect(
            isPlaying,
            isBuffering,
            isExtracting,
            isCrossfading,
            isTrackReadyForProgress,
            isScrubbing,
            isResumed,
            effectiveDurationMs,
            progress.positionMs,
            progress.positionTimestampMs
        ) {
            if (!isPlaying || !isTrackReadyForProgress || isBuffering || isExtracting || isCrossfading || isScrubbing || !isResumed || effectiveDurationMs <= 0L) {
                return@LaunchedEffect
            }
            val anchorPosMs = progress.positionMs.coerceAtLeast(0L)
            val anchorElapsedMs = progress.positionTimestampMs
                .takeIf { it > 0L }
                ?: SystemClock.elapsedRealtime()

            while (isActive) {
                withFrameNanos {
                    val elapsedSinceAnchor = (SystemClock.elapsedRealtime() - anchorElapsedMs).coerceAtLeast(0L)
                    val estimatedMs = (anchorPosMs + elapsedSinceAnchor).coerceIn(0L, effectiveDurationMs)
                    livePositionFraction.floatValue = (estimatedMs.toFloat() / effectiveDurationMs.toFloat()).coerceIn(0f, 1f)
                    val sec = estimatedMs / 1_000L
                    if (displayedSeconds.longValue != sec) {
                        displayedSeconds.longValue = sec
                    }
                }
            }
        }

        // Smooth track expansion & thumb pop while scrubbing (draw-phase only via Animatable).
        val activeDragAnim = remember { Animatable(0f) }
        LaunchedEffect(isScrubbing) {
            activeDragAnim.animateTo(
                targetValue = if (isScrubbing) 1f else 0f,
                animationSpec = MotionTokens.AppleSpringSnappy
            )
        }

        Column(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
        ) {
            val activeFracForA11y = if (isScrubbing) dragFraction else livePositionFraction.floatValue
            val a11yShownMs = if (isScrubbing) {
                safeTargetFromFraction(dragFraction) ?: 0L
            } else {
                displayedSeconds.longValue * 1_000L
            }
            val a11yStateDesc = if (effectiveDurationMs > 0L) {
                "${formatTime(a11yShownMs)} of ${formatTime(effectiveDurationMs)}"
            } else {
                formatTime(a11yShownMs)
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(32.dp)
                    .semantics {
                        progressBarRangeInfo = ProgressBarRangeInfo(
                            current = activeFracForA11y.coerceIn(0f, 1f),
                            range = 0f..1f
                        )
                        stateDescription = a11yStateDesc
                        setProgress { target ->
                            val clamped = target.coerceIn(0f, 1f)
                            val targetMs = safeTargetFromFraction(clamped) ?: return@setProgress false
                            livePositionFraction.floatValue = (targetMs.toFloat() / effectiveDurationMs.toFloat()).coerceIn(0f, 1f)
                            displayedSeconds.longValue = targetMs / 1_000L
                            latestOnSeek(targetMs)
                            true
                        }
                    }
                    .pointerInput(effectiveDurationMs) {
                        if (effectiveDurationMs <= 0L || size.width <= 0) return@pointerInput
                        detectTapGestures { offset ->
                            if (isScrubbing) return@detectTapGestures
                            val widthF = size.width.toFloat().takeIf { it > 0f } ?: return@detectTapGestures
                            val frac = (offset.x / widthF).coerceIn(0f, 1f)
                            val targetMs = safeTargetFromFraction(frac) ?: return@detectTapGestures
                            livePositionFraction.floatValue = (targetMs.toFloat() / effectiveDurationMs.toFloat()).coerceIn(0f, 1f)
                            displayedSeconds.longValue = targetMs / 1_000L
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            if (TrackContentFilter.debugLoggingEnabled) {
                                Log.d("CadenceSeek", "control=scrubber_tap trackId=$trackId targetMs=$targetMs durMs=$effectiveDurationMs")
                            }
                            latestOnSeek(targetMs)
                        }
                    }
                    .pointerInput(effectiveDurationMs) {
                        if (effectiveDurationMs <= 0L || size.width <= 0) return@pointerInput
                        detectHorizontalDragGestures(
                            onDragStart = { offset ->
                                val widthF = size.width.toFloat().takeIf { it > 0f } ?: return@detectHorizontalDragGestures
                                val frac = (offset.x / widthF).coerceIn(0f, 1f)
                                dragFraction = frac
                                livePositionFraction.floatValue = frac
                                safeTargetFromFraction(frac)?.let { displayedSeconds.longValue = it / 1_000L }
                                isScrubbing = true
                            },
                            onHorizontalDrag = { change, _ ->
                                change.consume()
                                val widthF = size.width.toFloat().takeIf { it > 0f } ?: return@detectHorizontalDragGestures
                                val frac = (change.position.x / widthF).coerceIn(0f, 1f)
                                dragFraction = frac
                                livePositionFraction.floatValue = frac
                                safeTargetFromFraction(frac)?.let { displayedSeconds.longValue = it / 1_000L }
                            },
                            onDragEnd = {
                                val targetMs = safeTargetFromFraction(dragFraction)
                                isScrubbing = false
                                if (targetMs != null) {
                                    livePositionFraction.floatValue = (targetMs.toFloat() / effectiveDurationMs.toFloat()).coerceIn(0f, 1f)
                                    displayedSeconds.longValue = targetMs / 1_000L
                                    if (TrackContentFilter.debugLoggingEnabled) {
                                        Log.d("CadenceSeek", "control=scrubber_drag trackId=$trackId targetMs=$targetMs durMs=$effectiveDurationMs")
                                    }
                                    latestOnSeek(targetMs)
                                }
                            },
                            onDragCancel = {
                                isScrubbing = false
                            }
                        )
                    }
                    .testTag("now_playing_scrubber"),
                contentAlignment = Alignment.Center
            ) {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(20.dp)
                ) {
                    val dragT = activeDragAnim.value
                    val trackHeight = (4.dp + 3.5.dp * dragT).toPx()
                    val centerY = size.height / 2f
                    val topY = centerY - trackHeight / 2f
                    val radius = CornerRadius(trackHeight / 2f, trackHeight / 2f)
                    val totalW = size.width
                    val activeFrac = if (isScrubbing) dragFraction else livePositionFraction.floatValue

                    // 1. Inactive base track
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.20f),
                        topLeft = Offset(0f, topY),
                        size = Size(totalW, trackHeight),
                        cornerRadius = radius
                    )

                    // 2. Subtle buffered indicator (visible while connecting/streaming)
                    if (bufferedFraction > activeFrac) {
                        drawRoundRect(
                            color = Color.White.copy(alpha = 0.30f),
                            topLeft = Offset(0f, topY),
                            size = Size(totalW * bufferedFraction, trackHeight),
                            cornerRadius = radius
                        )
                    }

                    // 3. Active playback fill
                    val fillW = (totalW * activeFrac).coerceIn(0f, totalW)
                    if (fillW > 0f) {
                        drawRoundRect(
                            color = Color.White.copy(alpha = 0.94f),
                            topLeft = Offset(0f, topY),
                            size = Size(fillW, trackHeight),
                            cornerRadius = radius
                        )
                    }

                    // 4. Tactile thumb dot (expands smoothly on drag)
                    val thumbRadius = (6.dp + 3.dp * dragT).toPx()
                    val thumbX = fillW.coerceIn(thumbRadius, (totalW - thumbRadius).coerceAtLeast(thumbRadius))
                    drawCircle(
                        color = Color.White,
                        radius = thumbRadius,
                        center = Offset(thumbX, centerY)
                    )
                }
            }

            // Elapsed / Quality Badge / Remaining row (tightly tucked under the seek track)
            val accentColor = LocalCadenceColors.current.accent
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val shownMs = if (isScrubbing) {
                    safeTargetFromFraction(dragFraction) ?: 0L
                } else {
                    displayedSeconds.longValue * 1_000L
                }
                Box(
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 32.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Button,
                            onClickLabel = "Toggle remaining time"
                        ) {
                            showRemainingTime = !showRemainingTime
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            if (TrackContentFilter.debugLoggingEnabled) {
                                Log.d("CadenceSeek", "control=elapsed_time_label trackId=$trackId action=toggle_display")
                            }
                        }
                        .testTag("now_playing_elapsed_time"),
                    contentAlignment = Alignment.TopStart
                ) {
                    Text(
                        text = formatTime(shownMs),
                        color = Color.White.copy(alpha = 0.68f),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 2.dp)
                    )
                }
                if (showQualityBadge && qualityBadge.isNotBlank()) {
                    val badgeText = remember(qualityBadge) {
                        AudioFormatHelper.formatExistingLabel(qualityBadge)
                    }
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = Color.White.copy(alpha = 0.14f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (isPlayingOffline) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = "Playing offline download",
                                    tint = accentColor,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                            Text(
                                text = badgeText,
                                color = Color.White.copy(alpha = 0.90f),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 32.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Button,
                            onClickLabel = "Toggle remaining time"
                        ) {
                            showRemainingTime = !showRemainingTime
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            if (TrackContentFilter.debugLoggingEnabled) {
                                Log.d("CadenceSeek", "control=remaining_time_label trackId=$trackId action=toggle_display")
                            }
                        }
                        .testTag("now_playing_remaining_time"),
                    contentAlignment = Alignment.TopEnd
                ) {
                    Text(
                        text = if (showRemainingTime) {
                            formatRemaining(shownMs, effectiveDurationMs)
                        } else {
                            formatTime(effectiveDurationMs)
                        },
                        color = Color.White.copy(alpha = 0.68f),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 2.dp)
                    )
                }
            }
        }
    }
}
