package com.cadence.music.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AllInclusive
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cadence.music.data.local.PlayHistoryEntity
import com.cadence.music.data.model.PlaybackScope
import com.cadence.music.data.model.Track
import com.cadence.music.player.PlaybackUiState

@Composable
fun QueueOverlay(
    playback: PlaybackUiState,
    recentHistory: List<PlayHistoryEntity>,
    onToggleAutoplay: () -> Unit,
    onJumpToIndex: (Int) -> Unit,
    onMoveItem: (Int, Int) -> Unit,
    onRemoveItem: (Int) -> Unit,
    onPlayHistoryTrack: (Track) -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Up Next, 1 = History
    val density = LocalDensity.current
    val rowHeightPx = with(density) { 64.dp.toPx() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp)
    ) {
        // Clean Queue header: Playing Next / History switcher + Autoplay / Scope indicator (Shuffle & Repeat live in Now Playing)
        val isScoped = playback.isScopedPlayback
        val scopedLabel = when (playback.playbackScope) {
            PlaybackScope.ALBUM -> "Album Only"
            PlaybackScope.PLAYLIST -> "Playlist Only"
            else -> "Autoplay"
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                label = { Text("Playing Next", fontWeight = FontWeight.SemiBold) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = Color.White.copy(alpha = 0.24f),
                    selectedLabelColor = Color.White,
                    labelColor = Color.White.copy(alpha = 0.72f),
                    containerColor = Color.White.copy(alpha = 0.08f)
                ),
                border = null
            )
            FilterChip(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                label = { Text("History", fontWeight = FontWeight.SemiBold) },
                leadingIcon = {
                    Icon(
                        Icons.Rounded.History,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = Color.White.copy(alpha = 0.24f),
                    selectedLabelColor = Color.White,
                    selectedLeadingIconColor = Color.White,
                    labelColor = Color.White.copy(alpha = 0.72f),
                    iconColor = Color.White.copy(alpha = 0.72f),
                    containerColor = Color.White.copy(alpha = 0.08f)
                ),
                border = null
            )
            Spacer(modifier = Modifier.weight(1f))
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

        if (selectedTab == 0) {
            val upcoming = remember(playback.queue, playback.currentIndex) {
                if (playback.currentIndex in playback.queue.indices) {
                    playback.queue.drop(playback.currentIndex + 1).mapIndexed { offset, track ->
                        (playback.currentIndex + 1 + offset) to track
                    }
                } else emptyList()
            }

            if (upcoming.isEmpty()) {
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
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (playback.isLoadingUpNext) {
                        item(key = "queue_radio_loading_header", contentType = "loading_header") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp, horizontal = 4.dp)
                                    .testTag("queue_loading_radio_inline"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 1.8.dp,
                                    color = Color.White.copy(alpha = 0.85f)
                                )
                                Text(
                                    text = "Updating Up Next radio…",
                                    color = Color.White.copy(alpha = 0.72f),
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                    }
                    itemsIndexed(
                        items = upcoming,
                        key = { _, pair -> "${pair.first}_${pair.second.id}" },
                        contentType = { _, _ -> "queue_item" }
                    ) { _, (actualIndex, track) ->
                        var dragDelta by remember(actualIndex) { mutableFloatStateOf(0f) }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onJumpToIndex(actualIndex) }
                                .padding(vertical = 6.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ArtworkImage(
                                url = track.artworkUrl,
                                contentDescription = track.title,
                                modifier = Modifier.size(46.dp),
                                shape = RoundedCornerShape(8.dp),
                                iconSize = 18.dp
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = track.title,
                                    color = Color.White,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = track.artist,
                                    color = Color.White.copy(alpha = 0.65f),
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(
                                onClick = { onRemoveItem(actualIndex) }
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Remove from queue",
                                    tint = Color.White.copy(alpha = 0.6f),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            // Drag-to-reorder handle
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .pointerInput(actualIndex, playback.queue.size) {
                                        detectVerticalDragGestures(
                                            onDragStart = { dragDelta = 0f },
                                            onDragEnd = { dragDelta = 0f },
                                            onVerticalDrag = { _, dragAmount ->
                                                dragDelta += dragAmount
                                                if (dragDelta > rowHeightPx * 0.7f && actualIndex < playback.queue.lastIndex) {
                                                    onMoveItem(actualIndex, actualIndex + 1)
                                                    dragDelta = 0f
                                                } else if (dragDelta < -rowHeightPx * 0.7f && actualIndex > playback.currentIndex + 1) {
                                                    onMoveItem(actualIndex, actualIndex - 1)
                                                    dragDelta = 0f
                                                }
                                            }
                                        )
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DragHandle,
                                    contentDescription = "Reorder track",
                                    tint = Color.White.copy(alpha = 0.55f),
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }
                }
            }
        } else {
            if (recentHistory.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Songs you play appear here.",
                        color = Color.White.copy(alpha = 0.65f),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    itemsIndexed(
                        items = recentHistory,
                        key = { _, item -> "hist_${item.id}" },
                        contentType = { _, _ -> "history_item" }
                    ) { _, entry ->
                        val track = Track(
                            id = entry.trackId,
                            title = entry.title,
                            artist = entry.artist,
                            artworkUrl = entry.artworkUrl,
                            durationMs = entry.durationMs,
                            streamPageUrl = entry.streamPageUrl
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onPlayHistoryTrack(track) }
                                .padding(vertical = 6.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ArtworkImage(
                                url = entry.artworkUrl,
                                contentDescription = entry.title,
                                modifier = Modifier.size(46.dp),
                                shape = RoundedCornerShape(8.dp),
                                iconSize = 18.dp
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = entry.title,
                                    color = Color.White,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = entry.artist,
                                    color = Color.White.copy(alpha = 0.65f),
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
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
            .clip(RoundedCornerShape(12.dp))
            .then(
                if (enabled) Modifier.clickable(onClick = onClick) else Modifier
            ),
        color = containerColor
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp),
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
