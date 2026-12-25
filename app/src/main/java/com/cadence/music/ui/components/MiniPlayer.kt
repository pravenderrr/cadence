package com.cadence.music.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cadence.music.player.PlaybackProgress
import com.cadence.music.player.ArtworkCacheTier
import com.cadence.music.player.PlaybackUiState
import com.cadence.music.ui.theme.LocalCadenceColors
import com.cadence.music.ui.theme.MotionTokens
import com.cadence.music.ui.theme.artworkBackdropBlur
import com.cadence.music.ui.theme.pressScale
import com.cadence.music.ui.theme.rememberIsReducedMotion
import kotlinx.coroutines.flow.StateFlow

/**
 * Floating Mini-Player with Apple Music frosted-glass depth.
 *
 * `RenderEffect` blur (`artworkBackdropBlur`) is applied ONLY to the dedicated
 * background artwork layer beneath a translucent scrim — foreground text, progress
 * rail, and icons remain 100% razor sharp! Swipe-up gesture is isolated strictly here.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MiniPlayer(
    playback: PlaybackUiState,
    onExpand: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
    progressFlow: StateFlow<PlaybackProgress>? = null
) {
    val track = playback.currentTrack ?: return
    val extras = LocalCadenceColors.current
    val haptic = LocalHapticFeedback.current
    val cardInteraction = remember { MutableInteractionSource() }
    val latestOnExpand by rememberUpdatedState(onExpand)

    val isReducedMotion = rememberIsReducedMotion()
    val expandSwipeThresholdPx = with(androidx.compose.ui.platform.LocalDensity.current) { 36.dp.toPx() }
    val shape = RoundedCornerShape(16.dp)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .pressScale(cardInteraction, pressedScale = 0.985f)
            .clip(shape)
            .border(0.5.dp, extras.hairline, shape)
            .pointerInput(expandSwipeThresholdPx) {
                var dragAccumulated = 0f
                detectVerticalDragGestures(
                    onDragStart = { dragAccumulated = 0f },
                    onDragEnd = {
                        if (dragAccumulated < -expandSwipeThresholdPx) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            latestOnExpand()
                        }
                        dragAccumulated = 0f
                    },
                    onDragCancel = { dragAccumulated = 0f },
                    onVerticalDrag = { _, dragAmount ->
                        dragAccumulated += dragAmount
                    }
                )
            }
            .clickable(
                interactionSource = cardInteraction,
                indication = androidx.compose.material3.ripple(),
                onClick = onExpand
            )
            .testTag("mini_player_bar"),
        color = Color.Transparent,
        shadowElevation = if (extras.isDark) 6.dp else 4.dp,
        shape = shape
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            // Dedicated low-res (128x128) blurred background artwork layer (NEVER blurs foreground text/icons!)
            ArtworkImage(
                url = track.artworkUrl,
                contentDescription = null,
                shape = shape,
                iconSize = 0.dp,
                targetSizePx = 128,
                cacheTier = ArtworkCacheTier.BACKDROP_128,
                disableCrossfade = true,
                modifier = Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        scaleX = 1.25f
                        scaleY = 1.25f
                        alpha = if (extras.isDark) 0.42f else 0.26f
                    }
                    .artworkBackdropBlur(radiusDp = 28.dp)
            )
            // Layered translucent frosted scrim for razor-sharp text legibility
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            colors = if (extras.isDark) {
                                listOf(Color(0xD81C1C20), Color(0xEB101013))
                            } else {
                                listOf(Color(0xDCFFFFFF), Color(0xECF4F4F8))
                            }
                        )
                    )
            )

            // Crisp foreground controls & metadata
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ArtworkImage(
                        url = track.artworkUrl,
                        contentDescription = track.title,
                        modifier = Modifier.size(44.dp),
                        shape = RoundedCornerShape(8.dp),
                        iconSize = 20.dp,
                        cacheTier = ArtworkCacheTier.THUMB
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = track.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            modifier = Modifier.basicMarquee()
                        )
                        Text(
                            text = when {
                                playback.errorMessage != null -> playback.errorMessage
                                playback.isExtracting -> "Extracting stream…"
                                else -> track.artist
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = if (playback.errorMessage != null) extras.accent else extras.secondaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(0.dp)
                    ) {
                        IconButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onPlayPause()
                            },
                            modifier = Modifier.testTag("mini_play_pause_button")
                        ) {
                            AnimatedContent(
                                targetState = when {
                                    playback.isExtracting || playback.isBuffering -> 0
                                    playback.isPlaying -> 1
                                    else -> 2
                                },
                                transitionSpec = {
                                    (fadeIn(MotionTokens.enterTweenFloat(isReducedMotion, MotionTokens.MicroDurationMs)) +
                                        scaleIn(
                                            initialScale = 0.82f,
                                            animationSpec = if (isReducedMotion) snap()
                                            else tween(MotionTokens.MicroDurationMs, easing = MotionTokens.StandardEaseOut)
                                        )) togetherWith (
                                        fadeOut(MotionTokens.exitTweenFloat(isReducedMotion, 100)) +
                                            scaleOut(
                                                targetScale = 0.82f,
                                                animationSpec = if (isReducedMotion) snap()
                                                else tween(100, easing = MotionTokens.ExitEaseIn)
                                            )
                                        )
                                },
                                label = "mini_play_pause_icon"
                            ) { state ->
                                when (state) {
                                    0 -> CircularProgressIndicator(
                                        modifier = Modifier.size(22.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    1 -> Icon(
                                        imageVector = Icons.Rounded.Pause,
                                        contentDescription = "Pause",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(28.dp)
                                    )
                                    else -> Icon(
                                        imageVector = Icons.Rounded.PlayArrow,
                                        contentDescription = "Play",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(28.dp)
                                    )
                                }
                            }
                        }
                        IconButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onNext()
                            },
                            modifier = Modifier.testTag("mini_next_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SkipNext,
                                contentDescription = "Next track",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }
                }
                // Subtle integrated progress rail isolated to its own StateFlow collector & draw phase
                MiniPlayerProgressRail(
                    trackId = track.id,
                    fallbackPositionMs = playback.positionMs,
                    fallbackDurationMs = playback.durationMs,
                    progressFlow = progressFlow,
                    railColor = extras.hairline,
                    fillColor = extras.accent
                )
            }
        }
    }
}

@Composable
private fun MiniPlayerProgressRail(
    trackId: String,
    fallbackPositionMs: Long,
    fallbackDurationMs: Long,
    progressFlow: StateFlow<PlaybackProgress>?,
    railColor: Color,
    fillColor: Color
) {
    // Keep State un-delegated so reading `.value` inside drawBehind skips recomposition completely.
    val snapState = progressFlow?.collectAsStateWithLifecycle()
    val latestFallbackPositionMs by rememberUpdatedState(fallbackPositionMs)
    val latestFallbackDurationMs by rememberUpdatedState(fallbackDurationMs)
    val progressProvider: () -> Float = remember(trackId, snapState) {
        {
            if (snapState != null) {
                val snap = snapState.value
                if (snap.trackId == trackId && snap.durationMs > 0L) {
                    (snap.positionMs.toFloat() / snap.durationMs.toFloat()).coerceIn(0f, 1f)
                } else 0f
            } else {
                val dur = latestFallbackDurationMs
                if (dur > 0L) {
                    (latestFallbackPositionMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                } else 0f
            }
        }
    }
    MiniPlayerProgressRailBar(
        progressProvider = progressProvider,
        railColor = railColor,
        fillColor = fillColor
    )
}

@Composable
private fun MiniPlayerProgressRailBar(
    progressProvider: () -> Float,
    railColor: Color,
    fillColor: Color
) {
    Spacer(
        modifier = Modifier
            .fillMaxWidth()
            .height(2.dp)
            .drawBehind {
                drawRect(color = railColor)
                val progressFraction = progressProvider().coerceIn(0f, 1f)
                if (progressFraction > 0f) {
                    drawRect(
                        color = fillColor,
                        size = size.copy(width = size.width * progressFraction)
                    )
                }
            }
    )
}
