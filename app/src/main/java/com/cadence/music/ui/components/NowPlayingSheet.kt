package com.cadence.music.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.ui.MotionDurationScale
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cadence.music.config.AppConfig
import com.cadence.music.data.local.DownloadEntity
import com.cadence.music.data.local.PlayHistoryEntity
import com.cadence.music.data.model.DownloadStatus
import com.cadence.music.data.model.RepeatMode as CadenceRepeatMode
import com.cadence.music.data.model.SleepTimerState
import com.cadence.music.data.model.Track
import com.cadence.music.player.ArtworkCacheTier
import com.cadence.music.player.PlaybackProgress
import com.cadence.music.player.PlaybackTransitionState
import com.cadence.music.player.PlaybackUiState
import com.cadence.music.ui.theme.MotionTokens
import com.cadence.music.ui.theme.artworkBackdropBlur
import com.cadence.music.ui.theme.pressScale
import com.cadence.music.ui.theme.rememberIsAppResumed
import com.cadence.music.ui.theme.rememberIsReducedMotion
import com.cadence.music.util.PaletteCache
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin

private enum class NowPlayingOverlayMode {
    ARTWORK,
    LYRICS,
    QUEUE
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NowPlayingSheet(
    playback: PlaybackUiState,
    isFavorite: Boolean,
    recentHistory: List<PlayHistoryEntity>,
    onDismiss: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeek: (Long) -> Unit,
    onToggleFavorite: (Track) -> Unit,
    onDislike: (Track) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
    onOpenArtist: (Track) -> Unit,
    onRetryStream: () -> Unit,
    onVolumeChange: (Float) -> Unit,
    onOpenOutputPicker: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onToggleAutoplay: () -> Unit,
    onJumpToQueueIndex: (Int) -> Unit,
    onMoveQueueItem: (Int, Int) -> Unit,
    onRemoveQueueItem: (Int) -> Unit,
    onPlayHistoryTrack: (Track) -> Unit,
    showQualityBadge: Boolean = true,
    downloadState: DownloadEntity? = null,
    onDownloadTrack: (Track) -> Unit = {},
    onDeleteDownload: (String) -> Unit = {},
    onSetSleepTimerMinutes: (Int) -> Unit = {},
    onSetSleepTimerEndOfTrack: () -> Unit = {},
    onCancelSleepTimer: () -> Unit = {},
    progressFlow: StateFlow<PlaybackProgress>,
    onVisibilityChange: (Boolean) -> Unit = {}
) {
    val track = playback.currentTrack ?: return
    val context = LocalContext.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    var overlayMode by rememberSaveable { mutableStateOf(NowPlayingOverlayMode.ARTWORK) }
    var moreExpanded by rememberSaveable { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onVisibilityChange(true)
        onDispose { onVisibilityChange(false) }
    }
    var showSleepDialog by remember { mutableStateOf(false) }
    val dlStatus = downloadState?.let { DownloadStatus.fromName(it.status) }

    BackHandler {
        if (overlayMode != NowPlayingOverlayMode.ARTWORK) {
            overlayMode = NowPlayingOverlayMode.ARTWORK
        } else {
            onDismiss()
        }
    }

    if (showSleepDialog) {
        SleepTimerDialog(
            current = playback.sleepTimer,
            onDismiss = { showSleepDialog = false },
            onSelectMinutes = { mins ->
                showSleepDialog = false
                onSetSleepTimerMinutes(mins)
            },
            onSelectEndOfTrack = {
                showSleepDialog = false
                onSetSleepTimerEndOfTrack()
            },
            onTurnOff = {
                showSleepDialog = false
                onCancelSleepTimer()
            }
        )
    }

    // Extract dynamic Palette colors via LRU PaletteCache on Dispatchers.Default
    var colorA by remember { mutableStateOf(Color(0xFF4A1228)) }
    var colorB by remember { mutableStateOf(Color(0xFF1D1B3D)) }
    var colorC by remember { mutableStateOf(Color(0xFF0E2A38)) }

    LaunchedEffect(track.artworkUrl) {
        if (track.artworkUrl.isBlank()) {
            colorA = Color(0xFF5A1128)
            colorB = Color(0xFF1F1630)
            colorC = Color(0xFF0C1A24)
            return@LaunchedEffect
        }
        val extracted = PaletteCache.extractFor(
            context = context,
            artworkUrl = track.artworkUrl,
            defaultVibrant = 0xFF5A1128.toInt(),
            defaultDarkVibrant = 0xFF1D1B3D.toInt(),
            defaultDarkMuted = 0xFF0C1A24.toInt()
        )
        if (extracted != null) {
            colorA = Color(extracted.vibrant).darken(0.58f)
            colorB = Color(extracted.darkVibrant).darken(0.52f)
            colorC = Color(extracted.darkMuted).darken(0.45f)
        }
    }

    val isReducedMotion = rememberIsReducedMotion()
    val tintSpec = if (isReducedMotion) snap<Color>()
        else tween(MotionTokens.AmbientTintDurationMs, easing = MotionTokens.StandardEaseOut)
    val animAState = animateColorAsState(colorA, tintSpec, label = "meshA")
    val animBState = animateColorAsState(colorB, tintSpec, label = "meshB")
    val animCState = animateColorAsState(colorC, tintSpec, label = "meshC")

    // Persistent mesh drift phase (never resets when pausing/resuming or branching transitions)
    val isResumed = rememberIsAppResumed()
    val isArtExpanded = playback.isArtExpanded
    val shouldDriftMesh = isArtExpanded && isResumed && !isReducedMotion
    val phaseState = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(shouldDriftMesh) {
        if (!shouldDriftMesh) return@LaunchedEffect
        val twoPi = (2.0 * Math.PI).toFloat()
        val speedRadPerSec = twoPi / 18f
        var lastNanos = 0L
        while (true) {
            withFrameNanos { nowNanos ->
                if (lastNanos != 0L) {
                    val dtSec = ((nowNanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.1f)
                    phaseState.floatValue = (phaseState.floatValue + dtSec * speedRadPerSec) % twoPi
                }
                lastNanos = nowNanos
            }
        }
    }

    // Shared density-scaled drag-down-to-dismiss gesture with VelocityTracker (zero per-move coroutine launches)
    val coroutineScope = rememberCoroutineScope()
    val dismissOffsetY = remember { Animatable(0f) }
    val rawDragOffsetY = remember { mutableFloatStateOf(0f) }
    val isDraggingDismiss = remember { mutableStateOf(false) }
    val snapJobHolder = remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    LaunchedEffect(Unit) {
        snapJobHolder.value?.cancel()
        snapJobHolder.value = null
        dismissOffsetY.snapTo(0f)
        rawDragOffsetY.floatValue = 0f
        isDraggingDismiss.value = false
    }
    DisposableEffect(Unit) {
        onDispose {
            snapJobHolder.value?.cancel()
            snapJobHolder.value = null
        }
    }
    val latestOnDismiss by rememberUpdatedState(onDismiss)
    val latestHaptic by rememberUpdatedState(haptic)
    val dismissDistanceThresholdPx = with(density) { 100.dp.toPx() }
    val dismissVelocityThresholdPx = with(density) { 900.dp.toPx() }
    val dismissDragModifier = remember(dismissOffsetY, coroutineScope, dismissDistanceThresholdPx, dismissVelocityThresholdPx) {
        Modifier.pointerInput(dismissDistanceThresholdPx, dismissVelocityThresholdPx) {
            val velocityTracker = VelocityTracker()
            detectVerticalDragGestures(
                onDragStart = {
                    snapJobHolder.value?.cancel()
                    snapJobHolder.value = null
                    rawDragOffsetY.floatValue = dismissOffsetY.value.coerceAtLeast(0f)
                    isDraggingDismiss.value = true
                    velocityTracker.resetTracking()
                },
                onDragEnd = {
                    val velocityY = velocityTracker.calculateVelocity().y
                    val finalOffset = rawDragOffsetY.floatValue
                    isDraggingDismiss.value = false
                    if (finalOffset > dismissDistanceThresholdPx || velocityY > dismissVelocityThresholdPx) {
                        latestHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        latestOnDismiss()
                        snapJobHolder.value?.cancel()
                        snapJobHolder.value = coroutineScope.launch {
                            dismissOffsetY.snapTo(finalOffset)
                            kotlinx.coroutines.delay(450L)
                            dismissOffsetY.snapTo(0f)
                            rawDragOffsetY.floatValue = 0f
                        }
                    } else {
                        snapJobHolder.value?.cancel()
                        snapJobHolder.value = coroutineScope.launch {
                            dismissOffsetY.snapTo(finalOffset)
                            dismissOffsetY.animateTo(0f, MotionTokens.AppleSpringFluid)
                            rawDragOffsetY.floatValue = 0f
                        }
                    }
                },
                onDragCancel = {
                    val finalOffset = rawDragOffsetY.floatValue
                    isDraggingDismiss.value = false
                    snapJobHolder.value?.cancel()
                    snapJobHolder.value = coroutineScope.launch {
                        dismissOffsetY.snapTo(finalOffset)
                        dismissOffsetY.animateTo(0f, MotionTokens.AppleSpringFluid)
                        rawDragOffsetY.floatValue = 0f
                    }
                },
                onVerticalDrag = { change, dragAmount ->
                    velocityTracker.addPosition(change.uptimeMillis, change.position)
                    rawDragOffsetY.floatValue = (rawDragOffsetY.floatValue + dragAmount).coerceAtLeast(0f)
                }
            )
        }
    }

    val favScaleAnim = remember { Animatable(1f) }
    LaunchedEffect(isFavorite, isReducedMotion) {
        val ctxScale = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
        if (isFavorite && !isReducedMotion && ctxScale > 0f) {
            favScaleAnim.animateTo(1.30f, MotionTokens.AppleSpringColorBouncy)
            favScaleAnim.animateTo(1.0f, MotionTokens.SnappySpring)
        } else {
            favScaleAnim.snapTo(1f)
        }
    }

    val artScaleTarget = playback.albumArtScaleTarget
    val artScaleAnim = remember { Animatable(artScaleTarget) }
    LaunchedEffect(artScaleTarget, isReducedMotion) {
        val ctxScale = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
        if (isReducedMotion || ctxScale <= 0f) {
            artScaleAnim.snapTo(artScaleTarget)
        } else {
            artScaleAnim.animateTo(
                targetValue = artScaleTarget,
                animationSpec = MotionTokens.SmoothLayoutSpring
            )
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                val offset = if (isDraggingDismiss.value) rawDragOffsetY.floatValue else dismissOffsetY.value
                val clamped = offset.coerceAtLeast(0f)
                translationY = clamped
                alpha = (1f - (clamped / 1400f)).coerceIn(0.65f, 1f)
            }
            .background(Color(0xFF09090B))
            .pointerInput(Unit) {
                detectTapGestures {}
            }
    ) {
        // Dedicated low-res (128x128) blurred album artwork backdrop layer (NEVER blurs foreground text/icons!)
        ArtworkImage(
            url = track.artworkUrl,
            contentDescription = null,
            shape = RoundedCornerShape(0.dp),
            iconSize = 0.dp,
            targetSizePx = 128,
            cacheTier = ArtworkCacheTier.BACKDROP_128,
            disableCrossfade = true,
            backgroundColor = Color(0xFF09090B),
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = 1.28f
                    scaleY = 1.28f
                    alpha = 0.46f
                }
                .artworkBackdropBlur(radiusDp = 44.dp)
        )

        // Pre-cached tintable Palette Mesh Gradient (zero per-frame Brush allocations even during color fades!)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithCache {
                    val w = size.width
                    val h = size.height
                    val radiusA = maxOf(w, h) * 0.72f
                    val radiusB = maxOf(w, h) * 0.68f
                    val whiteMaskA = Brush.radialGradient(
                        colors = listOf(Color.White.copy(alpha = 0.92f), Color.Transparent),
                        center = Offset.Zero,
                        radius = radiusA
                    )
                    val whiteMaskB = Brush.radialGradient(
                        colors = listOf(Color.White.copy(alpha = 0.88f), Color.Transparent),
                        center = Offset.Zero,
                        radius = radiusB
                    )
                    val scrimBrush = Brush.verticalGradient(
                        colors = listOf(
                            Color.Black.copy(alpha = 0.12f),
                            Color.Black.copy(alpha = 0.34f),
                            Color.Black.copy(alpha = 0.56f)
                        )
                    )

                    onDrawBehind {
                        val phase = phaseState.floatValue
                        drawRect(color = animCState.value.copy(alpha = 0.60f))
                        val ax = w * (0.28f + 0.16f * cos(phase))
                        val ay = h * (0.24f + 0.10f * sin(phase))
                        translate(left = ax, top = ay) {
                            drawCircle(
                                brush = whiteMaskA,
                                radius = radiusA,
                                center = Offset.Zero,
                                colorFilter = ColorFilter.tint(animAState.value, BlendMode.Modulate)
                            )
                        }
                        val bx = w * (0.76f + 0.14f * sin(phase * 1.1f))
                        val by = h * (0.62f + 0.12f * cos(phase * 0.9f))
                        translate(left = bx, top = by) {
                            drawCircle(
                                brush = whiteMaskB,
                                radius = radiusB,
                                center = Offset.Zero,
                                colorFilter = ColorFilter.tint(animBState.value, BlendMode.Modulate)
                            )
                        }
                        drawRect(brush = scrimBrush)
                    }
                }
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .widthIn(max = 560.dp)
                .align(Alignment.Center)
                .padding(bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top grabber / header with drag-down-to-dismiss gesture
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(dismissDragModifier)
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("now_playing_dismiss_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "Minimize player",
                        tint = Color.White,
                        modifier = Modifier.size(30.dp)
                    )
                }
                if (overlayMode != NowPlayingOverlayMode.ARTWORK) {
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = track.title,
                            color = Color.White,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = track.artist,
                            color = Color.White.copy(alpha = 0.72f),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .width(40.dp)
                            .height(5.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(Color.White.copy(alpha = 0.35f))
                    )
                }
                Box {
                    IconButton(onClick = { moreExpanded = true }) {
                        Icon(
                            imageVector = Icons.Rounded.MoreHoriz,
                            contentDescription = "More track options",
                            tint = Color.White
                        )
                    }
                    DropdownMenu(
                        expanded = moreExpanded,
                        onDismissRequest = { moreExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Add to Playlist") },
                            leadingIcon = { Icon(Icons.Rounded.PlaylistAdd, contentDescription = null) },
                            onClick = {
                                moreExpanded = false
                                onAddToPlaylist(track)
                            }
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    when (dlStatus) {
                                        DownloadStatus.COMPLETED -> "Remove Offline Copy"
                                        DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING ->
                                            "Downloading (${downloadState.progress}%)…"
                                        DownloadStatus.PAUSED -> "Resume Download"
                                        else -> "Download Offline"
                                    }
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    if (dlStatus == DownloadStatus.COMPLETED) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
                                    contentDescription = null
                                )
                            },
                            onClick = {
                                moreExpanded = false
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                if (dlStatus == DownloadStatus.COMPLETED) onDeleteDownload(track.id)
                                else onDownloadTrack(track)
                            }
                        )
                        DropdownMenuItem(
                            text = {
                                val label = when (val t = playback.sleepTimer) {
                                    SleepTimerState.Off -> "Sleep Timer"
                                    SleepTimerState.EndOfTrack -> "Sleep Timer · End of Track"
                                    is SleepTimerState.Countdown -> "Sleep Timer · ${formatTime(t.remainingMs)}"
                                }
                                Text(label)
                            },
                            leadingIcon = { Icon(Icons.Rounded.Bedtime, contentDescription = null) },
                            onClick = {
                                moreExpanded = false
                                showSleepDialog = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Reload Stream") },
                            leadingIcon = { Icon(Icons.Rounded.Refresh, contentDescription = null) },
                            onClick = {
                                moreExpanded = false
                                onRetryStream()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Suggest Less") },
                            leadingIcon = { Icon(Icons.Rounded.ThumbDown, contentDescription = null) },
                            onClick = {
                                moreExpanded = false
                                onDislike(track)
                            }
                        )
                    }
                }
            }

            // Central area switches smoothly between Artwork / Lyrics / Queue
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                AnimatedContent(
                    targetState = overlayMode,
                    transitionSpec = {
                        val enter = if (isReducedMotion) {
                            fadeIn(snap())
                        } else {
                            fadeIn(tween(MotionTokens.ContentSwapDurationMs, easing = MotionTokens.StandardEaseOut)) +
                                scaleIn(
                                    initialScale = 0.985f,
                                    animationSpec = tween(MotionTokens.ContentSwapDurationMs, easing = MotionTokens.StandardEaseOut)
                                )
                        }
                        enter togetherWith fadeOut(MotionTokens.exitTweenFloat(isReducedMotion, MotionTokens.ContentExitDurationMs))
                    },
                    label = "np_overlay_mode"
                ) { mode ->
                    when (mode) {
                        NowPlayingOverlayMode.ARTWORK -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .then(dismissDragModifier)
                                    .padding(horizontal = 30.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                // Lightweight pre-cached radial glow tinted via ColorFilter (zero per-frame Brush allocations)
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(1f)
                                        .graphicsLayer {
                                            val s = artScaleAnim.value
                                            scaleX = s
                                            scaleY = s
                                        }
                                        .drawWithCache {
                                            val glowRadius = size.maxDimension * 0.62f
                                            val glowCenter = Offset(size.width / 2f, size.height * 0.56f)
                                            val glowMask = Brush.radialGradient(
                                                colors = listOf(
                                                    Color.White.copy(alpha = 0.62f),
                                                    Color.White.copy(alpha = 0.18f),
                                                    Color.Transparent
                                                ),
                                                center = glowCenter,
                                                radius = glowRadius
                                            )
                                            onDrawBehind {
                                                drawCircle(
                                                    brush = glowMask,
                                                    radius = glowRadius,
                                                    center = glowCenter,
                                                    colorFilter = ColorFilter.tint(animAState.value, BlendMode.Modulate)
                                                )
                                            }
                                        }
                                ) {
                                    ArtworkImage(
                                        url = track.artworkUrl,
                                        contentDescription = track.title,
                                        shape = RoundedCornerShape(18.dp),
                                        iconSize = 64.dp,
                                        cacheTier = ArtworkCacheTier.FULL,
                                        disableCrossfade = true,
                                        backgroundColor = Color(0xFF141417),
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }
                        }

                        NowPlayingOverlayMode.LYRICS -> {
                            LyricsOverlay(
                                lyrics = playback.lyrics,
                                isLoading = playback.isLoadingLyrics,
                                positionMs = playback.positionMs,
                                onSeek = onSeek,
                                trackId = track.id,
                                progressFlow = progressFlow
                            )
                        }

                        NowPlayingOverlayMode.QUEUE -> {
                            QueueOverlay(
                                playback = playback,
                                onToggleAutoplay = onToggleAutoplay,
                                onJumpToIndex = onJumpToQueueIndex,
                                onMoveItem = onMoveQueueItem,
                                onRemoveItem = onRemoveQueueItem
                            )
                        }
                    }
                }
            }

            // Track Info Row (shown in Artwork mode)
            AnimatedVisibility(
                visible = overlayMode == NowPlayingOverlayMode.ARTWORK,
                enter = fadeIn(MotionTokens.enterTweenFloat(isReducedMotion, MotionTokens.ContentSwapDurationMs)) +
                    expandVertically(
                        if (isReducedMotion) snap()
                        else tween(MotionTokens.ContentSwapDurationMs, easing = MotionTokens.StandardEaseOut)
                    ),
                exit = fadeOut(MotionTokens.exitTweenFloat(isReducedMotion, MotionTokens.ContentExitDurationMs)) +
                    shrinkVertically(
                        if (isReducedMotion) snap()
                        else tween(MotionTokens.ContentExitDurationMs, easing = MotionTokens.ExitEaseIn)
                    )
            ) {
                val npFavTint by animateColorAsState(
                    targetValue = if (isFavorite) Color(0xFFFF2D55) else Color.White,
                    animationSpec = if (isReducedMotion) snap()
                    else tween(MotionTokens.MicroDurationMs, easing = MotionTokens.StandardEaseOut),
                    label = "np_fav_tint"
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 28.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = track.title,
                            color = Color.White,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            modifier = Modifier.basicMarquee()
                        )
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .clickable {
                                    onDismiss()
                                    onOpenArtist(track)
                                },
                            contentAlignment = Alignment.CenterStart
                        ) {
                            Text(
                                text = track.artist,
                                color = Color.White.copy(alpha = 0.78f),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(vertical = 2.dp)
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onAddToPlaylist(track)
                        },
                        modifier = Modifier.testTag("now_playing_add_playlist_button")
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlaylistAdd,
                                contentDescription = "Add to playlist",
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onToggleFavorite(track)
                        },
                        modifier = Modifier.testTag("now_playing_favorite_button")
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isFavorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                                contentDescription = if (isFavorite) "Remove favorite" else "Favorite track",
                                tint = npFavTint,
                                modifier = Modifier
                                    .size(20.dp)
                                    .graphicsLayer {
                                        val s = favScaleAnim.value
                                        scaleX = s
                                        scaleY = s
                                    }
                            )
                        }
                    }
                }
            }

            if (playback.errorMessage != null) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 28.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onRetryStream() },
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0x44FF2D55)
                ) {
                    Box(contentAlignment = Alignment.CenterStart) {
                        Text(
                            text = "${playback.errorMessage}  Tap to retry",
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp)
                        )
                    }
                }
            }

            // Isolated draw-phase Scrubber + Elapsed / Quality Badge / Remaining
            PlaybackScrubber(
                trackId = track.id,
                fallbackDurationMs = playback.durationMs,
                isPlaying = playback.isPlaying,
                isBuffering = playback.isBuffering,
                isExtracting = playback.isExtracting,
                isCrossfading = playback.isCrossfading,
                isTrackReadyForProgress = playback.isTrackReadyForProgress,
                progressFlow = progressFlow,
                onSeek = onSeek,
                showQualityBadge = showQualityBadge,
                qualityBadge = playback.qualityBadge,
                isPlayingOffline = playback.isPlayingOffline
            )

            Spacer(modifier = Modifier.height(6.dp))

            // Balanced 5-button Transport Row: [Shuffle]  [Previous]  [Play/Pause]  [Next]  [Repeat]
            val shuffleInteraction = remember { MutableInteractionSource() }
            val prevInteraction = remember { MutableInteractionSource() }
            val playInteraction = remember { MutableInteractionSource() }
            val nextInteraction = remember { MutableInteractionSource() }
            val repeatInteraction = remember { MutableInteractionSource() }
            val crimson = Color(0xFFFF2D55)
            val isRepeatActive = playback.repeatMode != CadenceRepeatMode.OFF

            val shuffleBg by animateColorAsState(
                targetValue = if (playback.shuffleEnabled) crimson.copy(alpha = 0.22f) else Color.Transparent,
                animationSpec = if (isReducedMotion) snap() else tween(MotionTokens.MicroDurationMs, easing = MotionTokens.StandardEaseOut),
                label = "np_shuffle_bg"
            )
            val shuffleTint by animateColorAsState(
                targetValue = if (playback.shuffleEnabled) crimson else Color.White.copy(alpha = 0.56f),
                animationSpec = if (isReducedMotion) snap() else tween(MotionTokens.MicroDurationMs, easing = MotionTokens.StandardEaseOut),
                label = "np_shuffle_tint"
            )
            val repeatBg by animateColorAsState(
                targetValue = if (isRepeatActive) crimson.copy(alpha = 0.22f) else Color.Transparent,
                animationSpec = if (isReducedMotion) snap() else tween(MotionTokens.MicroDurationMs, easing = MotionTokens.StandardEaseOut),
                label = "np_repeat_bg"
            )
            val repeatTint by animateColorAsState(
                targetValue = if (isRepeatActive) crimson else Color.White.copy(alpha = 0.56f),
                animationSpec = if (isReducedMotion) snap() else tween(MotionTokens.MicroDurationMs, easing = MotionTokens.StandardEaseOut),
                label = "np_repeat_tint"
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                IconButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onToggleShuffle()
                    },
                    interactionSource = shuffleInteraction,
                    modifier = Modifier
                        .size(48.dp)
                        .pressScale(shuffleInteraction, pressedScale = 0.88f)
                        .testTag("now_playing_shuffle_button")
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(shuffleBg),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shuffle,
                            contentDescription = if (playback.shuffleEnabled) "Shuffle on" else "Shuffle off",
                            tint = shuffleTint,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                IconButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onPrevious()
                    },
                    interactionSource = prevInteraction,
                    modifier = Modifier
                        .size(58.dp)
                        .pressScale(prevInteraction, pressedScale = 0.88f)
                        .testTag("now_playing_prev_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FastRewind,
                        contentDescription = "Previous track",
                        tint = Color.White,
                        modifier = Modifier.size(38.dp)
                    )
                }
                val shouldShowLoadingRing = isArtExpanded &&
                    !playback.isCrossfading &&
                    (playback.isExtracting || playback.isBuffering)
                var loadingRingDebounced by remember(track.id) { mutableStateOf(false) }
                LaunchedEffect(track.id, shouldShowLoadingRing) {
                    if (shouldShowLoadingRing) {
                        loadingRingDebounced = false
                        delay(PlaybackTransitionState.LOADING_RING_DEBOUNCE_MS)
                        loadingRingDebounced = true
                    } else {
                        loadingRingDebounced = false
                    }
                }
                val loadingRingAlpha by animateFloatAsState(
                    targetValue = if (loadingRingDebounced) 1f else 0f,
                    animationSpec = if (isReducedMotion) snap()
                    else tween(MotionTokens.MicroDurationMs, easing = MotionTokens.StandardEaseOut),
                    label = "np_loading_ring_alpha"
                )
                Box(
                    modifier = Modifier.size(72.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (loadingRingDebounced || loadingRingAlpha > 0.01f) {
                        CircularProgressIndicator(
                            color = Color.White.copy(alpha = 0.72f),
                            trackColor = Color.White.copy(alpha = 0.12f),
                            strokeWidth = 2.5.dp,
                            modifier = Modifier
                                .size(66.dp)
                                .graphicsLayer { alpha = loadingRingAlpha }
                        )
                    }
                    IconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onPlayPause()
                        },
                        interactionSource = playInteraction,
                        modifier = Modifier
                            .size(72.dp)
                            .pressScale(playInteraction, pressedScale = 0.88f)
                            .testTag("now_playing_play_pause_button")
                    ) {
                        AnimatedContent(
                            targetState = isArtExpanded,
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
                            label = "np_play_pause_icon"
                        ) { showPause ->
                            if (showPause) {
                                Icon(
                                    imageVector = Icons.Rounded.Pause,
                                    contentDescription = "Pause",
                                    tint = Color.White,
                                    modifier = Modifier.size(54.dp)
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = "Play",
                                    tint = Color.White,
                                    modifier = Modifier.size(54.dp)
                                )
                            }
                        }
                    }
                }
                IconButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onNext()
                    },
                    interactionSource = nextInteraction,
                    modifier = Modifier
                        .size(58.dp)
                        .pressScale(nextInteraction, pressedScale = 0.88f)
                        .testTag("now_playing_next_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FastForward,
                        contentDescription = "Next track",
                        tint = Color.White,
                        modifier = Modifier.size(38.dp)
                    )
                }
                IconButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onCycleRepeat()
                    },
                    interactionSource = repeatInteraction,
                    modifier = Modifier
                        .size(48.dp)
                        .pressScale(repeatInteraction, pressedScale = 0.88f)
                        .testTag("now_playing_repeat_button")
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(repeatBg),
                        contentAlignment = Alignment.Center
                    ) {
                        AnimatedContent(
                            targetState = playback.repeatMode,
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
                            label = "np_repeat_icon"
                        ) { mode ->
                            Icon(
                                imageVector = if (mode == CadenceRepeatMode.ONE) {
                                    Icons.Rounded.RepeatOne
                                } else Icons.Rounded.Repeat,
                                contentDescription = when (mode) {
                                    CadenceRepeatMode.OFF -> "Repeat off"
                                    CadenceRepeatMode.ALL -> "Repeat all"
                                    CadenceRepeatMode.ONE -> "Repeat one"
                                },
                                tint = repeatTint,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // System Volume Slider wired to AudioManager
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.VolumeDown,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.65f),
                    modifier = Modifier.size(20.dp)
                )
                Slider(
                    value = playback.volumeFraction,
                    onValueChange = onVolumeChange,
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = Color.White.copy(alpha = 0.85f),
                        inactiveTrackColor = Color.White.copy(alpha = 0.22f)
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp)
                        .semantics { contentDescription = "Volume" }
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.65f),
                    modifier = Modifier.size(20.dp)
                )
            }

            // Bottom Action Row: Synced Lyrics | Native Audio Output Picker | Up Next Queue
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                NowPlayingModeButton(
                    icon = Icons.Rounded.Lyrics,
                    contentDescription = "Toggle synced lyrics",
                    active = overlayMode == NowPlayingOverlayMode.LYRICS,
                    onClick = {
                        overlayMode = if (overlayMode == NowPlayingOverlayMode.LYRICS) {
                            NowPlayingOverlayMode.ARTWORK
                        } else NowPlayingOverlayMode.LYRICS
                    },
                    modifier = Modifier.testTag("now_playing_lyrics_toggle")
                )

                Surface(
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { onOpenOutputPicker() }
                        .testTag("now_playing_output_button"),
                    color = Color.White.copy(alpha = 0.14f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Cast,
                            contentDescription = "Audio output picker",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = playback.currentOutputName,
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                NowPlayingModeButton(
                    icon = Icons.AutoMirrored.Rounded.QueueMusic,
                    contentDescription = "Toggle up next queue",
                    active = overlayMode == NowPlayingOverlayMode.QUEUE,
                    onClick = {
                        overlayMode = if (overlayMode == NowPlayingOverlayMode.QUEUE) {
                            NowPlayingOverlayMode.ARTWORK
                        } else NowPlayingOverlayMode.QUEUE
                    },
                    modifier = Modifier.testTag("now_playing_queue_toggle")
                )
            }
        }
    }
}

@Composable
private fun NowPlayingModeButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isReducedMotion = rememberIsReducedMotion()
    val bgColor by animateColorAsState(
        targetValue = if (active) Color.White else Color.Transparent,
        animationSpec = if (isReducedMotion) snap() else tween(MotionTokens.MicroDurationMs, easing = MotionTokens.StandardEaseOut),
        label = "np_mode_bg"
    )
    val tint by animateColorAsState(
        targetValue = if (active) Color.Black else Color.White.copy(alpha = 0.85f),
        animationSpec = if (isReducedMotion) snap() else tween(MotionTokens.MicroDurationMs, easing = MotionTokens.StandardEaseOut),
        label = "np_mode_tint"
    )
    val interaction = remember { MutableInteractionSource() }
    IconButton(
        onClick = onClick,
        interactionSource = interaction,
        modifier = modifier.pressScale(interaction, pressedScale = 0.90f)
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(bgColor),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

@Composable
private fun SleepTimerDialog(
    current: SleepTimerState,
    onDismiss: () -> Unit,
    onSelectMinutes: (Int) -> Unit,
    onSelectEndOfTrack: () -> Unit,
    onTurnOff: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sleep Timer", fontWeight = FontWeight.Bold) },
        text = {
            val activeMinutes = (current as? SleepTimerState.Countdown)?.let { countdown ->
                AppConfig.SLEEP_TIMER_OPTIONS_MINUTES.firstOrNull { mins ->
                    countdown.remainingMs in ((mins - 1) * 60_000L + 1L)..(mins * 60_000L)
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AppConfig.SLEEP_TIMER_OPTIONS_MINUTES.forEach { minutes ->
                    val isActiveOption = activeMinutes == minutes
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSelectMinutes(minutes) }
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "$minutes minutes",
                            style = MaterialTheme.typography.titleMedium,
                            color = if (isActiveOption) Color(0xFFFF2D55) else MaterialTheme.colorScheme.onSurface,
                            fontWeight = if (isActiveOption) FontWeight.Bold else FontWeight.Normal,
                            modifier = Modifier.weight(1f)
                        )
                        if (isActiveOption && current is SleepTimerState.Countdown) {
                            Text(
                                text = formatTime(current.remainingMs),
                                style = MaterialTheme.typography.labelMedium,
                                color = Color(0xFFFF2D55),
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onSelectEndOfTrack() }
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "End of Current Track",
                        style = MaterialTheme.typography.titleMedium,
                        color = if (current is SleepTimerState.EndOfTrack) Color(0xFFFF2D55) else MaterialTheme.colorScheme.onSurface,
                        fontWeight = if (current is SleepTimerState.EndOfTrack) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        },
        confirmButton = {
            if (current !is SleepTimerState.Off) {
                TextButton(onClick = onTurnOff) {
                    Text("Turn Off", color = Color(0xFFFF2D55), fontWeight = FontWeight.Bold)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

private fun Color.darken(factor: Float): Color = Color(
    red = (red * factor).coerceIn(0f, 1f),
    green = (green * factor).coerceIn(0f, 1f),
    blue = (blue * factor).coerceIn(0f, 1f),
    alpha = 1f
)
