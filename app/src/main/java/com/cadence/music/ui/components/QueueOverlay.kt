package com.cadence.music.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AllInclusive
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.cadence.music.data.model.PlaybackScope
import com.cadence.music.player.PlaybackUiState
import com.cadence.music.ui.theme.LiveEqualizerBars
import com.cadence.music.ui.theme.LocalCadenceColors

private val QueueRowShape = RoundedCornerShape(12.dp)
private val QueueArtShape = RoundedCornerShape(8.dp)
private val DarkCrimson = Color(0xFFFF2D55)
private val LightCrimson = Color(0xFFFA243C)

@Composable
fun QueueOverlay(
    playback: PlaybackUiState,
    onToggleAutoplay: () -> Unit,
    onJumpToIndex: (Int) -> Unit,
    onMoveItem: (Int, Int) -> Unit,
    onRemoveItem: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = LocalCadenceColors.current.isDark
    val crimson = if (isDark) DarkCrimson else LightCrimson
    val activeRowBg = if (isDark) DarkCrimson.copy(alpha = 0.16f) else LightCrimson.copy(alpha = 0.12f)
    val activeRowBorder = DarkCrimson.copy(alpha = 0.65f)
    val draggedRowBg = if (isDark) Color(0xFF2C2C32) else Color(0xFF2A2A30)

    val density = LocalDensity.current
    val edgeZonePx = with(density) { 64.dp.toPx() }
    val maxAutoScrollPxPerSec = with(density) { 520.dp.toPx() }
    val draggedElevationPx = with(density) { 10.dp.toPx() }
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val latestOnMoveItem by rememberUpdatedState(onMoveItem)

    val latestHaptic by rememberUpdatedState(haptic)

    val dragState = remember(listState, scope) {
        QueueDragReorderState(
            listState = listState,
            scope = scope,
            edgeZonePx = edgeZonePx,
            maxAutoScrollPxPerSec = maxAutoScrollPxPerSec,
            onPickupHaptic = { latestHaptic.performHapticFeedback(HapticFeedbackType.LongPress) },
            onSwapHaptic = { latestHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) },
            onCommitMove = { from, to -> latestOnMoveItem(from, to) }
        )
    }

    SideEffect {
        dragState.updateConfig(
            edgeZonePx = edgeZonePx,
            maxAutoScrollPxPerSec = maxAutoScrollPxPerSec,
            onPickupHaptic = { latestHaptic.performHapticFeedback(HapticFeedbackType.LongPress) },
            onSwapHaptic = { latestHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
        )
    }

    DisposableEffect(dragState) {
        onDispose { dragState.dispose() }
    }

    // Sync external queue into frozen local entries only when idle.
    LaunchedEffect(playback.queue, playback.currentIndex) {
        dragState.syncExternalQueue(playback.queue, playback.currentIndex)
    }

    var hasInitialScrolled by remember { mutableStateOf(false) }
    var lastScrolledIndex by remember { mutableIntStateOf(-1) }

    LaunchedEffect(playback.currentIndex, playback.queue.isNotEmpty(), dragState.isBusy) {
        if (dragState.isBusy || playback.queue.isEmpty()) return@LaunchedEffect
        val targetIndex = playback.currentIndex.coerceIn(0, playback.queue.lastIndex)
        if (!hasInitialScrolled) {
            listState.scrollToItem(index = targetIndex, scrollOffset = 0)
            hasInitialScrolled = true
            lastScrolledIndex = targetIndex
        } else if (targetIndex != lastScrolledIndex) {
            // Yield one frame so queue mutations settle before animating scroll
            withFrameNanos { }
            if (!listState.isScrollInProgress && !dragState.isBusy) {
                listState.animateScrollToItem(index = targetIndex, scrollOffset = 0)
            }
            lastScrolledIndex = targetIndex
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp)
    ) {
        val isScoped = playback.isScopedPlayback
        val scopedLabel = when (playback.playbackScope) {
            PlaybackScope.ALBUM -> "Album Only"
            PlaybackScope.PLAYLIST -> "Playlist Only"
            else -> "Autoplay"
        }
        val displayedQueue = dragState.entries
        val queueCount = if (displayedQueue.isNotEmpty()) displayedQueue.size else playback.queue.size
        val countLabel = if (queueCount == 1) "1 track" else "$queueCount tracks"

        // Unified header: Up Next title + track count on left, Autoplay / Scope chip on right
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("queue_header"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Up Next",
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (queueCount > 0) {
                    Text(
                        text = countLabel,
                        color = Color.White.copy(alpha = 0.65f),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            QueueModeToggleChip(
                selected = if (isScoped) false else playback.autoplayEnabled,
                label = scopedLabel,
                icon = if (isScoped) Icons.Rounded.Lock else Icons.Rounded.AllInclusive,
                enabled = !isScoped,
                onClick = onToggleAutoplay,
                modifier = Modifier.testTag("queue_autoplay_chip")
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        if (playback.queue.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                if (playback.isLoadingUpNext) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.testTag("queue_loading_radio")
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = Color.White
                        )
                        Text(
                            text = "Building Up Next radio…",
                            color = Color.White.copy(alpha = 0.78f),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                } else {
                    Text(
                        text = when {
                            playback.playbackScope == PlaybackScope.ALBUM -> "End of album."
                            playback.playbackScope == PlaybackScope.PLAYLIST -> "End of playlist."
                            playback.autoplayEnabled -> "Autoplay will add similar songs shortly."
                            else -> "Your queue is clear."
                        },
                        color = Color.White.copy(alpha = 0.65f),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        } else {
            val latestDragState by rememberUpdatedState(dragState)
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .onGloballyPositioned { coords ->
                        dragState.updateListRootOrigin(coords.positionInRoot())
                    }
                    // Single non-restarting list-level drag handler; captures strictly inside `≡` handle bounds.
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val hitKey = latestDragState.findHitHandleKey(down.position)
                                ?: return@awaitEachGesture
                            if (!latestDragState.startDrag(hitKey)) return@awaitEachGesture
                            down.consume()
                            val finishedNormally = drag(down.id) { change ->
                                val dy = change.positionChange().y
                                change.consume()
                                latestDragState.onDragBy(dy)
                            }
                            if (finishedNormally) {
                                latestDragState.onDragEnd()
                            } else {
                                latestDragState.onDragCancel()
                            }
                        }
                    }
                    .testTag("queue_list"),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                itemsIndexed(
                    items = displayedQueue,
                    key = { _, entry -> entry.stableKey },
                    contentType = { _, _ -> "queue_item" }
                ) { index, entry ->
                    val track = entry.track
                    val isPast = index < playback.currentIndex
                    val isCurrent = index == playback.currentIndex
                    val isUpcoming = index > playback.currentIndex
                    val isDragged = entry.stableKey == dragState.draggingKey

                    DisposableEffect(entry.stableKey) {
                        onDispose {
                            dragState.removeHandleBounds(entry.stableKey)
                        }
                    }

                    // Disable placement animation on the actively dragged row so Compose never
                    // fights live graphicsLayer { translationY }; keep it smooth on neighbor rows.
                    val placementModifier = if (isDragged) {
                        Modifier.animateItem(
                            fadeInSpec = null,
                            placementSpec = null,
                            fadeOutSpec = null
                        )
                    } else {
                        Modifier.animateItem(
                            placementSpec = spring(
                                stiffness = Spring.StiffnessMediumLow,
                                dampingRatio = Spring.DampingRatioNoBouncy
                            )
                        )
                    }

                    val rowModifier = placementModifier
                        .fillMaxWidth()
                        .zIndex(if (isDragged) 1f else 0f)
                        .graphicsLayer {
                            if (isDragged) {
                                val lift = dragState.liftFraction
                                translationY = dragState.dragOffsetPx
                                val scale = 1f + (0.03f * lift)
                                scaleX = scale
                                scaleY = scale
                                shadowElevation = draggedElevationPx * lift
                                shape = QueueRowShape
                                clip = false
                            } else {
                                translationY = 0f
                                scaleX = 1f
                                scaleY = 1f
                                shadowElevation = 0f
                            }
                        }
                        .clip(QueueRowShape)
                        .then(
                            when {
                                isDragged -> Modifier
                                    .background(draggedRowBg, QueueRowShape)
                                    .border(0.75.dp, Color.White.copy(alpha = 0.28f), QueueRowShape)
                                isCurrent && isDark -> Modifier
                                    .background(activeRowBg, QueueRowShape)
                                    .border(0.75.dp, activeRowBorder, QueueRowShape)
                                isCurrent -> Modifier
                                    .background(activeRowBg, QueueRowShape)
                                isPast -> Modifier.alpha(0.6f)
                                else -> Modifier
                            }
                        )
                        .clickable(enabled = !dragState.isBusy) { onJumpToIndex(index) }
                        .padding(
                            start = 8.dp,
                            end = if (isUpcoming) 0.dp else 12.dp,
                            top = 6.dp,
                            bottom = 6.dp
                        )
                        .testTag(if (isCurrent) "queue_item_current" else "queue_item_$index")

                    Row(
                        modifier = rowModifier,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(46.dp)
                                .clip(QueueArtShape)
                        ) {
                            ArtworkImage(
                                url = track.artworkUrl,
                                contentDescription = track.title,
                                modifier = Modifier.fillMaxSize(),
                                shape = QueueArtShape,
                                iconSize = 18.dp
                            )
                            if (isCurrent) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(Color.Black.copy(alpha = 0.42f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    LiveEqualizerBars(
                                        isPlaying = playback.isPlaying,
                                        color = Color.White,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.width(12.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = track.title,
                                color = if (isCurrent) crimson else Color.White,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = track.artist,
                                color = if (isCurrent) Color.White.copy(alpha = 0.82f) else Color.White.copy(alpha = 0.65f),
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (isUpcoming) {
                            IconButton(
                                onClick = { if (!dragState.isBusy) onRemoveItem(index) },
                                enabled = !dragState.isBusy
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Remove from queue",
                                    tint = Color.White.copy(alpha = if (dragState.isBusy) 0.25f else 0.6f),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            // 48dp drag handle bounds reported to the single list-level gesture handler,
                            // plus TalkBack custom actions for accessible reordering.
                            val minUpcomingIdx = playback.currentIndex + 1
                            val lastIdx = displayedQueue.lastIndex
                            val reorderActions = buildList {
                                if (index > minUpcomingIdx) {
                                    add(
                                        CustomAccessibilityAction("Move up") {
                                            if (!dragState.isBusy) {
                                                onMoveItem(index, index - 1)
                                                true
                                            } else false
                                        }
                                    )
                                }
                                if (index < lastIdx) {
                                    add(
                                        CustomAccessibilityAction("Move down") {
                                            if (!dragState.isBusy) {
                                                onMoveItem(index, index + 1)
                                                true
                                            } else false
                                        }
                                    )
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .semantics {
                                        if (reorderActions.isNotEmpty()) {
                                            customActions = reorderActions
                                        }
                                    }
                                    .onGloballyPositioned { coords ->
                                        dragState.updateHandleBounds(entry.stableKey, coords.boundsInRoot())
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DragHandle,
                                    contentDescription = "Reorder track",
                                    tint = Color.White.copy(alpha = if (isDragged) 0.95f else 0.55f),
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }
                }

                if (playback.isLoadingUpNext) {
                    item(key = "queue_radio_loading_footer", contentType = "loading_footer") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 14.dp, horizontal = 8.dp)
                                .testTag("queue_loading_radio_inline"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 1.8.dp,
                                color = Color.White.copy(alpha = 0.85f)
                            )
                            Text(
                                text = "Building Up Next radio…",
                                color = Color.White.copy(alpha = 0.72f),
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                } else if (playback.currentIndex >= playback.queue.lastIndex) {
                    item(key = "queue_end_footer", contentType = "end_footer") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 16.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = when {
                                    playback.playbackScope == PlaybackScope.ALBUM -> "End of album."
                                    playback.playbackScope == PlaybackScope.PLAYLIST -> "End of playlist."
                                    playback.autoplayEnabled -> "Autoplay will add similar songs shortly."
                                    else -> "End of queue."
                                },
                                color = Color.White.copy(alpha = 0.55f),
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QueueModeToggleChip(
    selected: Boolean,
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val containerColor = when {
        !enabled -> Color.White.copy(alpha = 0.08f)
        selected -> Color.White
        else -> Color.White.copy(alpha = 0.14f)
    }
    val contentColor = when {
        !enabled -> Color.White.copy(alpha = 0.50f)
        selected -> Color.Black
        else -> Color.White
    }
    Surface(
        modifier = modifier
            .height(48.dp)
            .clip(QueueRowShape)
            .then(
                if (enabled) Modifier.clickable(onClick = onClick) else Modifier
            ),
        color = containerColor
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = contentColor,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = label,
                color = contentColor,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
