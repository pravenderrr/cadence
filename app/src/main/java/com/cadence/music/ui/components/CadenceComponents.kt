package com.cadence.music.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PauseCircleOutline
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.runtime.State
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.request.transitionFactory
import coil3.transition.Transition
import com.cadence.music.data.local.DownloadEntity
import com.cadence.music.data.local.PlaylistEntity
import com.cadence.music.data.model.DownloadStatus
import com.cadence.music.data.model.PlaylistWallTheme
import com.cadence.music.data.model.Track
import com.cadence.music.player.ArtworkCacheTier
import com.cadence.music.player.buildArtworkMemoryCacheKey
import com.cadence.music.ui.theme.LiveEqualizerBars
import com.cadence.music.ui.theme.LocalCadenceColors
import com.cadence.music.ui.theme.MotionTokens
import com.cadence.music.ui.theme.pressScale
import com.cadence.music.ui.theme.rememberIsAppResumed
import com.cadence.music.ui.theme.rememberIsReducedMotion
import com.cadence.music.util.ArtworkKind
import com.cadence.music.util.ArtworkUrlResolver
import java.io.File

@Composable
fun CadenceArtworkImage(
    url: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(10.dp),
    iconSize: Dp = 24.dp,
    kind: ArtworkKind = ArtworkKind.SQUARE,
    targetSizePx: Int? = null,
    contentScale: ContentScale = ContentScale.Crop,
    cacheTier: ArtworkCacheTier = if (targetSizePx == 128) ArtworkCacheTier.BACKDROP_128 else ArtworkCacheTier.THUMB,
    disableCrossfade: Boolean = false,
    backgroundColor: Color? = null
) {
    val extras = LocalCadenceColors.current
    val context = LocalContext.current
    val isLocalPath = remember(url) { ArtworkUrlResolver.isLocalPath(url) }
    val candidates = remember(url, kind, isLocalPath) {
        ArtworkUrlResolver.buildFallbackUrls(url, kind)
    }
    var attemptIndex by remember(url, kind) { mutableIntStateOf(0) }
    val activeUrl = candidates.getOrNull(attemptIndex).orEmpty()
    val memoryCacheKey = remember(activeUrl, cacheTier) {
        buildArtworkMemoryCacheKey(activeUrl, cacheTier)
    }
    var loadFailed by remember(activeUrl, cacheTier) { mutableStateOf(false) }

    val model: Any? = remember(context, activeUrl, targetSizePx, memoryCacheKey, disableCrossfade) {
        val rawData: Any? = when {
            activeUrl.isBlank() -> null
            activeUrl.startsWith("/") -> File(activeUrl)
            activeUrl.startsWith("file://", ignoreCase = true) ->
                File(activeUrl.removePrefix("file://").removePrefix("FILE://"))
            else -> activeUrl
        }
        if (rawData == null) {
            null
        } else {
            ImageRequest.Builder(context)
                .data(rawData)
                .apply {
                    if (memoryCacheKey != null) {
                        memoryCacheKey(memoryCacheKey)
                    }
                    if (targetSizePx != null && targetSizePx > 0) {
                        size(targetSizePx, targetSizePx)
                    }
                    if (disableCrossfade) {
                        crossfade(false)
                        transitionFactory(Transition.Factory.NONE)
                    }
                }
                .build()
        }
    }

    val showFallbackIcon = iconSize > 0.dp &&
        (model == null || (loadFailed && attemptIndex >= candidates.lastIndex))

    Box(
        modifier = modifier
            .clip(shape)
            .background(backgroundColor ?: extras.elevatedSurface),
        contentAlignment = Alignment.Center
    ) {
        if (showFallbackIcon) {
            Icon(
                imageVector = Icons.Rounded.MusicNote,
                contentDescription = null,
                tint = extras.tertiaryText,
                modifier = Modifier.size(iconSize)
            )
        }
        if (model != null) {
            AsyncImage(
                model = model,
                contentDescription = contentDescription,
                contentScale = contentScale,
                onState = { state ->
                    when (state) {
                        is AsyncImagePainter.State.Error -> {
                            if (attemptIndex < candidates.lastIndex) {
                                attemptIndex += 1
                            } else {
                                loadFailed = true
                            }
                        }
                        is AsyncImagePainter.State.Success -> {
                            loadFailed = false
                        }
                        else -> Unit
                    }
                },
                modifier = Modifier.matchParentSize()
            )
        }
    }
}

@Composable
fun ArtworkImage(
    url: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(10.dp),
    iconSize: Dp = 24.dp,
    targetSizePx: Int? = null,
    kind: ArtworkKind = ArtworkKind.SQUARE,
    cacheTier: ArtworkCacheTier = if (targetSizePx == 128) ArtworkCacheTier.BACKDROP_128 else ArtworkCacheTier.THUMB,
    disableCrossfade: Boolean = false,
    backgroundColor: Color? = null
) {
    CadenceArtworkImage(
        url = url,
        contentDescription = contentDescription,
        modifier = modifier,
        shape = shape,
        iconSize = iconSize,
        kind = kind,
        targetSizePx = targetSizePx,
        cacheTier = cacheTier,
        disableCrossfade = disableCrossfade,
        backgroundColor = backgroundColor
    )
}

@Composable
fun SinglePlaylistCover(
    coverUrl: String,
    firstTrackArtworkUrl: String = "",
    coverTheme: PlaylistWallTheme = PlaylistWallTheme.AUTO,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(16.dp),
    iconSize: Dp = 44.dp
) {
    val resolvedUrl = remember(coverUrl, firstTrackArtworkUrl) {
        coverUrl.ifBlank { firstTrackArtworkUrl }
    }
    Box(
        modifier = modifier
            .clip(shape)
            .background(
                Brush.linearGradient(
                    colors = listOf(Color(coverTheme.topHex), Color(coverTheme.midHex))
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        if (resolvedUrl.isNotBlank()) {
            CadenceArtworkImage(
                url = resolvedUrl,
                contentDescription = contentDescription,
                modifier = Modifier.matchParentSize(),
                shape = shape,
                iconSize = iconSize,
                kind = ArtworkKind.SQUARE
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.MusicNote,
                contentDescription = contentDescription,
                tint = Color.White.copy(alpha = 0.72f),
                modifier = Modifier.size(iconSize)
            )
        }
    }
}

@Composable
private fun rememberSharedShimmerShift(): State<Float>? {
    val isResumed = rememberIsAppResumed()
    val isReducedMotion = rememberIsReducedMotion()
    if (!isResumed || isReducedMotion) return null
    val transition = rememberInfiniteTransition(label = "shimmer")
    return transition.animateFloat(
        initialValue = -350f,
        targetValue = 900f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "shimmer_shift"
    )
}

@Composable
fun ShimmerBox(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(10.dp),
    sharedShiftState: State<Float>? = null
) {
    val extras = LocalCadenceColors.current
    val shiftState = sharedShiftState ?: rememberSharedShimmerShift()
    if (shiftState == null) {
        Box(modifier = modifier.clip(shape).background(extras.shimmerBase))
        return
    }
    Box(
        modifier = modifier
            .clip(shape)
            .drawWithCache {
                val base = extras.shimmerBase
                val highlight = extras.shimmerHighlight
                val bandWidth = 350f
                val brush = Brush.linearGradient(
                    colors = listOf(base, highlight, base),
                    start = Offset.Zero,
                    end = Offset(bandWidth, 150f)
                )
                onDrawBehind {
                    drawRect(color = base)
                    translate(left = shiftState.value) {
                        drawRect(brush = brush, size = size.copy(width = bandWidth))
                    }
                }
            }
    )
}

@Composable
fun HomeShimmerSkeleton() {
    val sharedShift = rememberSharedShimmerShift()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        ShimmerBox(modifier = Modifier.width(180.dp).height(24.dp), sharedShiftState = sharedShift)
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            repeat(2) {
                ShimmerBox(
                    modifier = Modifier.width(240.dp).height(300.dp),
                    shape = RoundedCornerShape(16.dp),
                    sharedShiftState = sharedShift
                )
            }
        }
        ShimmerBox(modifier = Modifier.width(140.dp).height(22.dp), sharedShiftState = sharedShift)
        repeat(4) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                ShimmerBox(modifier = Modifier.size(54.dp), shape = RoundedCornerShape(8.dp), sharedShiftState = sharedShift)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ShimmerBox(modifier = Modifier.width(190.dp).height(14.dp), sharedShiftState = sharedShift)
                    ShimmerBox(modifier = Modifier.width(120.dp).height(12.dp), sharedShiftState = sharedShift)
                }
            }
        }
    }
}

@Composable
fun ListShimmerSkeleton(rows: Int = 6) {
    val sharedShift = rememberSharedShimmerShift()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        repeat(rows) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                ShimmerBox(modifier = Modifier.size(52.dp), shape = RoundedCornerShape(8.dp), sharedShiftState = sharedShift)
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ShimmerBox(modifier = Modifier.fillMaxWidth(0.7f).height(14.dp), sharedShiftState = sharedShift)
                    ShimmerBox(modifier = Modifier.fillMaxWidth(0.45f).height(12.dp), sharedShiftState = sharedShift)
                }
            }
        }
    }
}

@Composable
fun OfflineBanner(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    val extras = LocalCadenceColors.current
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        shape = RoundedCornerShape(12.dp),
        color = extras.elevatedSurface
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.CloudOff,
                contentDescription = null,
                tint = extras.accent,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            TextButton(
                onClick = onRetry,
                modifier = Modifier.testTag("offline_retry_button")
            ) {
                Text("Retry", color = extras.accent, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
fun OfflinePillBanner(
    onOpenDownloads: () -> Unit,
    modifier: Modifier = Modifier
) {
    val extras = LocalCadenceColors.current
    Surface(
        onClick = onOpenDownloads,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 4.dp)
            .testTag("offline_pill_banner"),
        shape = RoundedCornerShape(999.dp),
        color = extras.elevatedSurface
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.CloudOff,
                contentDescription = "Offline mode",
                tint = extras.accent,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = "You're offline · Showing saved library",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "Downloads",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = extras.accent
            )
        }
    }
}

@Composable
fun ClearHistoryConfirmDialog(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val extras = LocalCadenceColors.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Clear History?", fontWeight = FontWeight.Bold) },
        text = {
            Text(
                "Clears listening history, search history, and recommendation history. " +
                    "Your Playlists, Saved Albums, Liked Songs, and Downloads will NOT be deleted."
            )
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.testTag("confirm_clear_history_button")
            ) {
                Text("Clear History", color = extras.accent, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null
) {
    val extras = LocalCadenceColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (actionLabel != null && onActionClick != null) {
            TextButton(onClick = onActionClick) {
                Text(
                    text = actionLabel,
                    color = extras.accent,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TrackRowItem(
    track: Track,
    isCurrent: Boolean,
    isFavorite: Boolean,
    onClick: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    onToggleFavorite: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onDislike: () -> Unit,
    onOpenArtist: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIndex: Int? = null,
    showDivider: Boolean = true,
    onMoveUp: (() -> Unit)? = null,
    onMoveDown: (() -> Unit)? = null,
    onRemoveFromPlaylist: (() -> Unit)? = null,
    downloadState: DownloadEntity? = null,
    onDownload: (() -> Unit)? = null,
    onCancelDownload: (() -> Unit)? = null,
    onRetryDownload: (() -> Unit)? = null,
    onDeleteDownload: (() -> Unit)? = null,
    isPlaying: Boolean = true,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    onLongClick: (() -> Unit)? = null
) {
    val extras = LocalCadenceColors.current
    val haptics = LocalHapticFeedback.current
    var menuExpanded by remember { mutableStateOf(false) }
    val rowInteraction = remember { MutableInteractionSource() }
    val dlStatus = downloadState?.let { DownloadStatus.fromName(it.status) }
    val isReducedMotion = rememberIsReducedMotion()
    val favScaleAnim = remember { Animatable(1f) }
    LaunchedEffect(isFavorite, isReducedMotion) {
        val ctxScale = coroutineContext[androidx.compose.ui.MotionDurationScale]?.scaleFactor ?: 1f
        if (isFavorite && !isReducedMotion && ctxScale > 0f) {
            favScaleAnim.animateTo(1.26f, MotionTokens.AppleSpringColorBouncy)
            favScaleAnim.animateTo(1.0f, MotionTokens.AppleSpringSnappy)
        } else {
            favScaleAnim.snapTo(1f)
        }
    }
    val favTint by animateColorAsState(
        targetValue = if (isFavorite) extras.accent else extras.secondaryText,
        animationSpec = if (isReducedMotion) snap() else tween(MotionTokens.MicroDurationMs, easing = MotionTokens.StandardEaseOut),
        label = "track_fav_tint"
    )

    val rowBgColor = if (isSelectionMode && isSelected) extras.accent.copy(alpha = 0.10f) else Color.Transparent

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(rowBgColor)
                .pressScale(rowInteraction, pressedScale = 0.985f)
                .then(
                    if (onLongClick != null) {
                        Modifier.combinedClickable(
                            interactionSource = rowInteraction,
                            indication = androidx.compose.material3.ripple(),
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onClick()
                            },
                            onLongClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onLongClick()
                            }
                        )
                    } else {
                        Modifier.clickable(
                            interactionSource = rowInteraction,
                            indication = androidx.compose.material3.ripple()
                        ) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onClick()
                        }
                    }
                )
                .padding(start = 16.dp, end = if (isSelectionMode) 16.dp else 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isSelectionMode) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .then(
                            if (isSelected) {
                                Modifier.background(extras.accent)
                            } else {
                                Modifier.border(1.5.dp, extras.secondaryText.copy(alpha = 0.7f), CircleShape)
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = "Selected",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
            } else if (leadingIndex != null) {
                Text(
                    text = leadingIndex.toString(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (isCurrent) extras.accent else extras.secondaryText,
                    modifier = Modifier.width(28.dp)
                )
            }
            Box(contentAlignment = Alignment.Center) {
                val artTargetPx = with(LocalDensity.current) { 48.dp.roundToPx() }
                ArtworkImage(
                    url = track.artworkUrl,
                    contentDescription = track.title,
                    modifier = Modifier.size(48.dp),
                    shape = RoundedCornerShape(8.dp),
                    targetSizePx = artTargetPx
                )
                if (isCurrent) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.Black.copy(alpha = 0.52f)),
                        contentAlignment = Alignment.Center
                    ) {
                        LiveEqualizerBars(
                            isPlaying = isPlaying,
                            color = extras.accent,
                            modifier = Modifier.size(width = 18.dp, height = 16.dp)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (isCurrent) extras.accent else MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    AnimatedContent(
                        targetState = dlStatus,
                        transitionSpec = {
                            (fadeIn(MotionTokens.enterTweenFloat(isReducedMotion, MotionTokens.MicroDurationMs)) +
                                scaleIn(MotionTokens.enterTweenFloat(isReducedMotion, MotionTokens.MicroDurationMs), initialScale = 0.72f)) togetherWith
                                (fadeOut(MotionTokens.exitTweenFloat(isReducedMotion, MotionTokens.MicroDurationMs)) +
                                    scaleOut(MotionTokens.exitTweenFloat(isReducedMotion, MotionTokens.MicroDurationMs), targetScale = 0.72f))
                        },
                        label = "track_dl_status"
                    ) { status ->
                        when (status) {
                            DownloadStatus.COMPLETED -> Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = "Downloaded",
                                tint = extras.accent,
                                modifier = Modifier.size(13.dp)
                            )
                            DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING -> CircularProgressIndicator(
                                progress = { ((downloadState?.progress ?: 0).coerceIn(0, 100)) / 100f },
                                modifier = Modifier.size(12.dp),
                                color = extras.accent,
                                strokeWidth = 1.5.dp
                            )
                            DownloadStatus.PAUSED -> Icon(
                                imageVector = Icons.Rounded.PauseCircleOutline,
                                contentDescription = "Download paused",
                                tint = extras.secondaryText,
                                modifier = Modifier.size(13.dp)
                            )
                            DownloadStatus.FAILED -> Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = "Download failed",
                                tint = extras.accent,
                                modifier = Modifier.size(13.dp)
                            )
                            null -> {}
                        }
                    }
                    Text(
                        text = buildString {
                            append(track.artist)
                            if (track.durationMs > 0L) {
                                append(" · ")
                                append(formatTime(track.durationMs))
                            }
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = extras.secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (!isSelectionMode) {
            IconButton(
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onAddToPlaylist()
                },
                modifier = Modifier.testTag("track_add_playlist_${track.id}")
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlaylistAdd,
                    contentDescription = "Add ${track.title} to playlist",
                    tint = extras.secondaryText,
                    modifier = Modifier.size(20.dp)
                )
            }
            IconButton(
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onToggleFavorite()
                },
                modifier = Modifier.testTag("track_favorite_${track.id}")
            ) {
                Icon(
                    imageVector = if (isFavorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                    contentDescription = if (isFavorite) "Remove ${track.title} from favorites" else "Favorite ${track.title}",
                    tint = favTint,
                    modifier = Modifier
                        .size(20.dp)
                        .graphicsLayer {
                            val s = favScaleAnim.value
                            scaleX = s
                            scaleY = s
                        }
                )
            }
            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.testTag("track_more_${track.id}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = "More options for ${track.title}",
                        tint = extras.secondaryText,
                        modifier = Modifier.size(20.dp)
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("Play Next") },
                        leadingIcon = { Icon(Icons.Rounded.QueueMusic, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onPlayNext()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Add to Queue") },
                        leadingIcon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onAddToQueue()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(if (isFavorite) "Remove Favorite" else "Favorite") },
                        leadingIcon = {
                            Icon(
                                if (isFavorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                                contentDescription = null,
                                tint = if (isFavorite) extras.accent else MaterialTheme.colorScheme.onSurface
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onToggleFavorite()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Add to Playlist") },
                        leadingIcon = { Icon(Icons.Rounded.PlaylistAdd, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onAddToPlaylist()
                        }
                    )
                    when {
                        dlStatus == DownloadStatus.COMPLETED && onDeleteDownload != null -> {
                            DropdownMenuItem(
                                text = { Text("Remove Download") },
                                leadingIcon = {
                                    Icon(
                                        Icons.Rounded.DownloadDone,
                                        contentDescription = null,
                                        tint = extras.accent
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onDeleteDownload()
                                }
                            )
                        }
                        (dlStatus == DownloadStatus.QUEUED || dlStatus == DownloadStatus.DOWNLOADING) && onCancelDownload != null -> {
                            DropdownMenuItem(
                                text = { Text("Cancel Download (${downloadState.progress}%)") },
                                leadingIcon = {
                                    Icon(Icons.Rounded.CloudOff, contentDescription = null)
                                },
                                onClick = {
                                    menuExpanded = false
                                    onCancelDownload()
                                }
                            )
                        }
                        dlStatus == DownloadStatus.PAUSED && onRetryDownload != null -> {
                            DropdownMenuItem(
                                text = { Text("Resume Download") },
                                leadingIcon = {
                                    Icon(Icons.Rounded.Download, contentDescription = null, tint = extras.accent)
                                },
                                onClick = {
                                    menuExpanded = false
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onRetryDownload()
                                }
                            )
                        }
                        dlStatus == DownloadStatus.FAILED && onRetryDownload != null -> {
                            DropdownMenuItem(
                                text = { Text("Retry Download") },
                                leadingIcon = {
                                    Icon(Icons.Rounded.Download, contentDescription = null, tint = extras.accent)
                                },
                                onClick = {
                                    menuExpanded = false
                                    onRetryDownload()
                                }
                            )
                        }
                        onDownload != null -> {
                            DropdownMenuItem(
                                text = { Text("Download Offline") },
                                leadingIcon = { Icon(Icons.Rounded.Download, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onDownload()
                                }
                            )
                        }
                    }
                    DropdownMenuItem(
                        text = { Text("Go to Artist") },
                        leadingIcon = { Icon(Icons.Rounded.Person, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onOpenArtist()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Suggest Less") },
                        leadingIcon = { Icon(Icons.Rounded.ThumbDown, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onDislike()
                        }
                    )
                    if (onMoveUp != null) {
                        DropdownMenuItem(
                            text = { Text("Move Up") },
                            leadingIcon = { Icon(Icons.Rounded.ArrowUpward, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onMoveUp()
                            }
                        )
                    }
                    if (onMoveDown != null) {
                        DropdownMenuItem(
                            text = { Text("Move Down") },
                            leadingIcon = { Icon(Icons.Rounded.ArrowDownward, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onMoveDown()
                            }
                        )
                    }
                    if (onRemoveFromPlaylist != null) {
                        DropdownMenuItem(
                            text = { Text("Remove from Playlist", color = extras.accent) },
                            leadingIcon = { Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = extras.accent) },
                            onClick = {
                                menuExpanded = false
                                onRemoveFromPlaylist()
                            }
                        )
                    }
                }
            }
            }
        }
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = if (isSelectionMode) 110.dp else if (leadingIndex != null) 102.dp else 74.dp, end = 16.dp),
                thickness = 0.5.dp,
                color = extras.hairline
            )
        }
    }
}

@Composable
fun AddToPlaylistDialog(
    track: Track,
    playlists: List<PlaylistEntity>,
    initialSelectedIds: Set<Long>,
    onDismiss: () -> Unit,
    onSaveSelection: (Set<Long>) -> Unit,
    onCreateNewAndSelect: (String) -> Unit
) {
    var newName by remember { mutableStateOf("") }
    var showCreateField by remember { mutableStateOf(false) }
    val inCreateMode = showCreateField || playlists.isEmpty()
    var checkedIds by remember(track.id) { mutableStateOf(initialSelectedIds) }
    var lastSyncedIds by remember(track.id) { mutableStateOf(initialSelectedIds) }
    val extras = LocalCadenceColors.current

    // Sync only newly loaded or newly created IDs without overriding user unchecks
    LaunchedEffect(initialSelectedIds) {
        val newlyAdded = initialSelectedIds - lastSyncedIds
        if (newlyAdded.isNotEmpty()) {
            checkedIds = checkedIds + newlyAdded
        }
        lastSyncedIds = lastSyncedIds + initialSelectedIds
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add to Playlist", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = extras.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!inCreateMode) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 280.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        playlists.forEach { playlist ->
                        val isChecked = playlist.id in checkedIds
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    checkedIds = if (isChecked) {
                                        checkedIds - playlist.id
                                    } else {
                                        checkedIds + playlist.id
                                    }
                                },
                            color = extras.elevatedSurface
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 6.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = isChecked,
                                    onCheckedChange = { checked ->
                                        checkedIds = if (checked) {
                                            checkedIds + playlist.id
                                        } else {
                                            checkedIds - playlist.id
                                        }
                                    },
                                    colors = CheckboxDefaults.colors(
                                        checkedColor = extras.accent,
                                        checkmarkColor = MaterialTheme.colorScheme.onPrimary,
                                        uncheckedColor = extras.secondaryText
                                    ),
                                    modifier = Modifier.testTag("playlist_checkbox_${playlist.id}")
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        if (playlist.isPinned) {
                                            Icon(
                                                imageVector = Icons.Rounded.PushPin,
                                                contentDescription = "Pinned",
                                                tint = extras.accent,
                                                modifier = Modifier.size(13.dp)
                                            )
                                        }
                                        Text(
                                            text = playlist.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (playlist.id in initialSelectedIds) {
                                        Text(
                                            text = if (isChecked) "Already added" else "Will be removed",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (isChecked) extras.accent else extras.secondaryText
                                        )
                                    }
                                }
                            }
                        }
                    }
                    }
                    TextButton(
                        onClick = { showCreateField = true },
                        modifier = Modifier.padding(top = 2.dp)
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, tint = extras.accent)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("New Playlist", color = extras.accent, fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text("Playlist name") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("new_playlist_name_input")
                    )
                    if (playlists.isNotEmpty()) {
                        TextButton(onClick = { showCreateField = false }) {
                            Text("Back to playlists")
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (inCreateMode) {
                TextButton(
                    onClick = {
                        if (newName.isNotBlank()) {
                            onCreateNewAndSelect(newName)
                            newName = ""
                            showCreateField = false
                        }
                    },
                    enabled = newName.isNotBlank()
                ) {
                    Text("Create", color = extras.accent, fontWeight = FontWeight.SemiBold)
                }
            } else {
                TextButton(
                    onClick = { onSaveSelection(checkedIds) },
                    modifier = Modifier.testTag("save_playlist_selection_button")
                ) {
                    Text("Done", color = extras.accent, fontWeight = FontWeight.Bold)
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

@Composable
fun RenamePlaylistDialog(
    initialName: String,
    initialDescription: String,
    onDismiss: () -> Unit,
    onConfirm: (String, String) -> Unit
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    var description by remember(initialDescription) { mutableStateOf(initialDescription) }
    val extras = LocalCadenceColors.current

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit Playlist", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Description") },
                    singleLine = false,
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name, description) },
                enabled = name.isNotBlank()
            ) {
                Text("Save", color = extras.accent, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
fun CreatePlaylistDialog(
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    val extras = LocalCadenceColors.current

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New Playlist", fontWeight = FontWeight.Bold) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Title") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("create_playlist_input")
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onCreate(name) },
                enabled = name.isNotBlank(),
                modifier = Modifier.testTag("confirm_create_playlist_button")
            ) {
                Text("Create", color = extras.accent, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

fun formatTime(ms: Long): String {
    if (ms <= 0L) return "0:00"
    val totalSeconds = ms / 1000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return String.format(java.util.Locale.ROOT, "%d:%02d", minutes, seconds)
}

fun formatRemaining(positionMs: Long, durationMs: Long): String {
    val rem = (durationMs - positionMs).coerceAtLeast(0L)
    return "-${formatTime(rem)}"
}
