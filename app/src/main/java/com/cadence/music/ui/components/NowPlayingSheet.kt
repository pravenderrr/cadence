package com.cadence.music.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cadence.music.config.AppConfig
import com.cadence.music.data.local.DownloadEntity
import com.cadence.music.data.local.PlayHistoryEntity
import com.cadence.music.data.model.DownloadStatus
import com.cadence.music.data.model.SleepTimerState
import com.cadence.music.data.model.Track
import com.cadence.music.player.PlaybackUiState
import com.cadence.music.util.AudioFormatHelper
import com.cadence.music.util.PaletteCache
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
    onCancelSleepTimer: () -> Unit = {}
) {
    val track = playback.currentTrack ?: return
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    var overlayMode by remember { mutableStateOf(NowPlayingOverlayMode.ARTWORK) }
    var moreExpanded by remember { mutableStateOf(false) }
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

    val animA by animateColorAsState(colorA, tween(900), label = "meshA")
    val animB by animateColorAsState(colorB, tween(900), label = "meshB")
    val animC by animateColorAsState(colorC, tween(900), label = "meshC")

    val driftTransition = rememberInfiniteTransition(label = "mesh_drift")
    val phase by driftTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * Math.PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(18_000, easing = LinearEasing), RepeatMode.Restart),
        label = "mesh_phase"
    )

    // Scrubber state
    var isSeeking by remember { mutableStateOf(false) }
    var seekSliderValue by remember { mutableFloatStateOf(0f) }
    val safeDuration = playback.durationMs.coerceAtLeast(1L)
    val currentSliderFraction = if (isSeeking) seekSliderValue else {
        (playback.positionMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF09090B))
    ) {
        // Animated Mesh Gradient Background
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            drawRect(color = animC)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(animA.copy(alpha = 0.92f), Color.Transparent),
                    center = Offset(
                        x = w * (0.28f + 0.16f * cos(phase)),
                        y = h * (0.24f + 0.10f * sin(phase))
                    ),
                    radius = maxOf(w, h) * 0.72f
                ),
                radius = maxOf(w, h) * 0.72f,
                center = Offset(
                    x = w * (0.28f + 0.16f * cos(phase)),
                    y = h * (0.24f + 0.10f * sin(phase))
                )
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(animB.copy(alpha = 0.88f), Color.Transparent),
                    center = Offset(
                        x = w * (0.76f + 0.14f * sin(phase * 1.1f)),
                        y = h * (0.62f + 0.12f * cos(phase * 0.9f))
                    ),
                    radius = maxOf(w, h) * 0.68f
                ),
                radius = maxOf(w, h) * 0.68f,
                center = Offset(
                    x = w * (0.76f + 0.14f * sin(phase * 1.1f)),
                    y = h * (0.62f + 0.12f * cos(phase * 0.9f))
                )
            )
            // Subtle readability scrim
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.Black.copy(alpha = 0.12f),
                        Color.Black.copy(alpha = 0.34f),
                        Color.Black.copy(alpha = 0.56f)
                    )
                )
            )
        }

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
            // Top grabber / header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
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
                    transitionSpec = { fadeIn(tween(240)) togetherWith fadeOut(tween(200)) },
                    label = "np_overlay_mode"
                ) { mode ->
                    when (mode) {
                        NowPlayingOverlayMode.ARTWORK -> {
                            val artScale by animateFloatAsState(
                                targetValue = if (playback.isPlaying) 1f else 0.85f,
                                animationSpec = spring(dampingRatio = 0.72f, stiffness = 260f),
                                label = "art_scale"
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 30.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                ArtworkImage(
                                    url = track.artworkUrl,
                                    contentDescription = track.title,
                                    shape = RoundedCornerShape(18.dp),
                                    iconSize = 64.dp,
                                    preferHighRes = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(1f)
                                        .scale(artScale)
                                        .shadow(
                                            elevation = if (playback.isPlaying) 28.dp else 10.dp,
                                            shape = RoundedCornerShape(18.dp),
                                            ambientColor = Color.Black,
                                            spotColor = Color.Black
                                        )
                                )
                            }
                        }

                        NowPlayingOverlayMode.LYRICS -> {
                            LyricsOverlay(
                                lyrics = playback.lyrics,
                                isLoading = playback.isLoadingLyrics,
                                positionMs = playback.positionMs,
                                onSeek = onSeek
                            )
                        }

                        NowPlayingOverlayMode.QUEUE -> {
                            QueueOverlay(
                                playback = playback,
                                recentHistory = recentHistory,
                                onToggleShuffle = onToggleShuffle,
                                onCycleRepeat = onCycleRepeat,
                                onToggleAutoplay = onToggleAutoplay,
                                onJumpToIndex = onJumpToQueueIndex,
                                onMoveItem = onMoveQueueItem,
                                onRemoveItem = onRemoveQueueItem,
                                onPlayHistoryTrack = onPlayHistoryTrack
                            )
                        }
                    }
                }
            }

            // Track Info Row (shown in Artwork mode)
            if (overlayMode == NowPlayingOverlayMode.ARTWORK) {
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
                        Text(
                            text = track.artist,
                            color = Color.White.copy(alpha = 0.78f),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable {
                                    onDismiss()
                                    onOpenArtist(track)
                                }
                                .padding(vertical = 2.dp)
                        )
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
                                tint = if (isFavorite) Color(0xFFFF2D55) else Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }

            if (playback.errorMessage != null) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 28.dp, vertical = 4.dp)
                        .clickable { onRetryStream() },
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0x44FF2D55)
                ) {
                    Text(
                        text = "${playback.errorMessage}  Tap to retry",
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }

            // Scrubber + Elapsed / Quality Badge / Remaining
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
            ) {
                Slider(
                    value = currentSliderFraction,
                    onValueChange = {
                        isSeeking = true
                        seekSliderValue = it
                    },
                    onValueChangeFinished = {
                        onSeek((seekSliderValue * safeDuration).toLong())
                        isSeeking = false
                    },
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = Color.White.copy(alpha = 0.92f),
                        inactiveTrackColor = Color.White.copy(alpha = 0.25f)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("now_playing_scrubber")
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = formatTime(if (isSeeking) (seekSliderValue * safeDuration).toLong() else playback.positionMs),
                        color = Color.White.copy(alpha = 0.68f),
                        style = MaterialTheme.typography.labelMedium
                    )
                    if (showQualityBadge && playback.qualityBadge.isNotBlank()) {
                        val badgeText = remember(playback.qualityBadge) {
                            AudioFormatHelper.formatExistingLabel(playback.qualityBadge)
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
                                if (playback.isPlayingOffline) {
                                    Icon(
                                        imageVector = Icons.Rounded.CheckCircle,
                                        contentDescription = "Playing offline download",
                                        tint = Color(0xFFFF2D55),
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
                    Text(
                        text = formatRemaining(
                            if (isSeeking) (seekSliderValue * safeDuration).toLong() else playback.positionMs,
                            playback.durationMs
                        ),
                        color = Color.White.copy(alpha = 0.68f),
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Primary Transport Controls
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 32.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                IconButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onPrevious()
                    },
                    modifier = Modifier
                        .size(64.dp)
                        .testTag("now_playing_prev_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FastRewind,
                        contentDescription = "Previous track",
                        tint = Color.White,
                        modifier = Modifier.size(40.dp)
                    )
                }
                IconButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onPlayPause()
                    },
                    modifier = Modifier
                        .size(76.dp)
                        .testTag("now_playing_play_pause_button")
                ) {
                    if (playback.isExtracting || playback.isBuffering) {
                        CircularProgressIndicator(
                            color = Color.White,
                            strokeWidth = 3.dp,
                            modifier = Modifier.size(42.dp)
                        )
                    } else {
                        Icon(
                            imageVector = if (playback.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (playback.isPlaying) "Pause" else "Play",
                            tint = Color.White,
                            modifier = Modifier.size(56.dp)
                        )
                    }
                }
                IconButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onNext()
                    },
                    modifier = Modifier
                        .size(64.dp)
                        .testTag("now_playing_next_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FastForward,
                        contentDescription = "Next track",
                        tint = Color.White,
                        modifier = Modifier.size(40.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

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
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { onOpenOutputPicker() }
                        .testTag("now_playing_output_button"),
                    color = Color.White.copy(alpha = 0.14f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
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
    IconButton(onClick = onClick, modifier = modifier) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (active) Color.White else Color.Transparent),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (active) Color.Black else Color.White.copy(alpha = 0.85f),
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
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AppConfig.SLEEP_TIMER_OPTIONS_MINUTES.forEach { minutes ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSelectMinutes(minutes) }
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "$minutes minutes",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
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
