package com.cadence.music.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cadence.music.data.local.DownloadEntity
import com.cadence.music.data.model.MoodGenre
import com.cadence.music.data.model.NewFeed
import com.cadence.music.data.model.Track
import com.cadence.music.ui.components.ArtworkImage
import com.cadence.music.ui.components.ListShimmerSkeleton
import com.cadence.music.ui.components.OfflineBanner
import com.cadence.music.ui.components.SectionHeader
import com.cadence.music.ui.components.TrackRowItem
import com.cadence.music.ui.theme.CollapsingStickyHeader
import com.cadence.music.ui.theme.LocalCadenceColors
import com.cadence.music.ui.theme.pressScale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewScreen(
    feed: NewFeed,
    isLoading: Boolean,
    errorMessage: String?,
    currentTrackId: String?,
    favoriteIds: Set<String>,
    bottomContentPadding: Dp,
    onRetry: () -> Unit,
    onPlayTracks: (List<Track>, Int, String) -> Unit,
    onPlayNext: (Track) -> Unit,
    onAddToQueue: (Track) -> Unit,
    onToggleFavorite: (Track) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
    onDislike: (Track) -> Unit,
    onOpenArtist: (Track) -> Unit,
    onSelectMood: (MoodGenre) -> Unit,
    modifier: Modifier = Modifier,
    downloadMap: Map<String, DownloadEntity> = emptyMap(),
    isRefreshing: Boolean = false,
    onRefresh: () -> Unit = onRetry,
    onDownloadTrack: (Track) -> Unit = {},
    onCancelDownload: (String) -> Unit = {},
    onRetryDownload: (String) -> Unit = {},
    onDeleteDownload: (String) -> Unit = {},
    isPlaying: Boolean = true,
    onPlaySingleTrack: (Track, String) -> Unit = { t, src -> onPlayTracks(listOf(t), 0, src) },
    listState: LazyListState = rememberLazyListState(),
    reselectTick: Int = 0,
    onConsumeReselectTick: (Int) -> Boolean = { true }
) {
    val extras = LocalCadenceColors.current
    val ptrState = rememberPullToRefreshState()
    LaunchedEffect(reselectTick) {
        if (reselectTick > 0 && onConsumeReselectTick(reselectTick)) {
            if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) {
                if (listState.firstVisibleItemIndex > 20) {
                    listState.scrollToItem(15)
                }
                listState.animateScrollToItem(0)
            }
        }
    }
    val collapseFraction by remember {
        derivedStateOf {
            when {
                listState.firstVisibleItemIndex > 0 -> 1f
                else -> (listState.firstVisibleItemScrollOffset / 110f).coerceIn(0f, 1f)
            }
        }
    }
    val featuredBanners = remember(feed.featuredBanners) { feed.featuredBanners.distinctBy { it.id } }
    val latestColumns = remember(feed.latestSongs) { feed.latestSongs.distinctBy { it.id }.chunked(3) }
    val moodRows = remember(feed.moodsAndGenres) { feed.moodsAndGenres.chunked(2) }
    val dedupedTopCharts = remember(feed.topCharts) { feed.topCharts.distinctBy { it.id } }

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        state = ptrState,
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = ptrState,
                isRefreshing = isRefreshing,
                modifier = Modifier.align(Alignment.TopCenter),
                containerColor = extras.elevatedSurface,
                color = extras.accent
            )
        }
    ) {
    Box(modifier = Modifier.fillMaxSize()) {
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(top = 8.dp, bottom = bottomContentPadding),
        verticalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        item(contentType = "new_header") {
            Text(
                text = "New",
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier
                    .padding(horizontal = 20.dp, vertical = 4.dp)
                    .graphicsLayer {
                        alpha = (1f - collapseFraction * 1.15f).coerceIn(0f, 1f)
                        translationY = -collapseFraction * 12f
                    }
            )
        }

        if (errorMessage != null) {
            item(contentType = "new_error_banner") { OfflineBanner(message = errorMessage, onRetry = onRetry) }
        }

        if (isLoading && featuredBanners.isEmpty() && dedupedTopCharts.isEmpty()) {
            item(contentType = "new_loading") { ListShimmerSkeleton(rows = 8) }
        } else {
            // Featured Hero Banners
            if (featuredBanners.isNotEmpty()) {
                item(contentType = "new_featured_shelf") {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        itemsIndexed(
                            items = featuredBanners,
                            key = { _, t -> "new_hero_${t.id}" },
                            contentType = { _, _ -> "featured_banner_card" }
                        ) { _, track ->
                            val heroInteraction = remember(track.id) { MutableInteractionSource() }
                            Column(
                                modifier = Modifier
                                    .width(300.dp)
                                    .wrapContentHeight()
                                    .pressScale(heroInteraction, pressedScale = 0.96f)
                                    .clickable(
                                        interactionSource = heroInteraction,
                                        indication = androidx.compose.material3.ripple()
                                    ) { onPlaySingleTrack(track, "new_featured") }
                                    .padding(bottom = 4.dp)
                            ) {
                                Text(
                                    text = track.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(start = 2.dp)
                                )
                                Text(
                                    text = track.artist,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = extras.secondaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(start = 2.dp, bottom = 8.dp)
                                )
                                ArtworkImage(
                                    url = track.artworkUrl,
                                    contentDescription = track.title,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(176.dp),
                                    shape = RoundedCornerShape(14.dp),
                                    iconSize = 44.dp
                                )
                            }
                        }
                    }
                }
            }

            // 3-row horizontal Latest Songs
            if (latestColumns.isNotEmpty()) {
                item(contentType = "new_latest_shelf") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionHeader(title = "Latest Songs")
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(
                                items = latestColumns,
                                key = { col -> "new_latest_col_${col.joinToString("_") { it.id }}" },
                                contentType = { "latest_song_col" }
                            ) { col ->
                                Column(modifier = Modifier.fillParentMaxWidth(0.92f)) {
                                    col.forEachIndexed { rowIdx, track ->
                                        androidx.compose.runtime.key("new_latest_${track.id}") {
                                            TrackRowItem(
                                                track = track,
                                                isCurrent = track.id == currentTrackId,
                                                isFavorite = track.id in favoriteIds,
                                                onClick = { onPlaySingleTrack(track, "new_latest") },
                                                onPlayNext = { onPlayNext(track) },
                                                onAddToQueue = { onAddToQueue(track) },
                                                onToggleFavorite = { onToggleFavorite(track) },
                                                onAddToPlaylist = { onAddToPlaylist(track) },
                                                onDislike = { onDislike(track) },
                                                onOpenArtist = { onOpenArtist(track) },
                                                showDivider = rowIdx < col.lastIndex,
                                                downloadState = downloadMap[track.id],
                                                onDownload = { onDownloadTrack(track) },
                                                onCancelDownload = { onCancelDownload(track.id) },
                                                onRetryDownload = { onRetryDownload(track.id) },
                                                onDeleteDownload = { onDeleteDownload(track.id) },
                                                isPlaying = isPlaying
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Browse by Mood & Genre Grid
            item(contentType = "new_moods_grid") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SectionHeader(title = "Moods & Genres")
                    Column(
                        modifier = Modifier.padding(horizontal = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        moodRows.forEach { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                pair.forEach { mood ->
                                    val moodInteraction = remember(mood.title) { MutableInteractionSource() }
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(74.dp)
                                            .pressScale(moodInteraction, pressedScale = 0.95f)
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(
                                                Brush.linearGradient(
                                                    listOf(Color(mood.startHex), Color(mood.endHex))
                                                )
                                            )
                                            .clickable(
                                                interactionSource = moodInteraction,
                                                indication = androidx.compose.material3.ripple()
                                            ) { onSelectMood(mood) }
                                            .padding(14.dp),
                                        contentAlignment = Alignment.BottomStart
                                    ) {
                                        Text(
                                            text = mood.title,
                                            color = Color.White,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                                if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }

            // Numbered Top Charts
            if (dedupedTopCharts.isNotEmpty()) {
                item(contentType = "section_header") {
                    SectionHeader(
                        title = "Top Charts",
                        actionLabel = "Play All",
                        onActionClick = { onPlayTracks(dedupedTopCharts, 0, "new_charts") }
                    )
                }
                itemsIndexed(
                    items = dedupedTopCharts,
                    key = { _, t -> "new_chart_${t.id}" },
                    contentType = { _, _ -> "track_row" }
                ) { idx, track ->
                    TrackRowItem(
                        track = track,
                        isCurrent = track.id == currentTrackId,
                        isFavorite = track.id in favoriteIds,
                        leadingIndex = idx + 1,
                        onClick = { onPlaySingleTrack(track, "new_charts") },
                        onPlayNext = { onPlayNext(track) },
                        onAddToQueue = { onAddToQueue(track) },
                        onToggleFavorite = { onToggleFavorite(track) },
                        onAddToPlaylist = { onAddToPlaylist(track) },
                        onDislike = { onDislike(track) },
                        onOpenArtist = { onOpenArtist(track) },
                        showDivider = idx < dedupedTopCharts.lastIndex,
                        downloadState = downloadMap[track.id],
                        onDownload = { onDownloadTrack(track) },
                        onCancelDownload = { onCancelDownload(track.id) },
                        onRetryDownload = { onRetryDownload(track.id) },
                        onDeleteDownload = { onDeleteDownload(track.id) },
                        isPlaying = isPlaying
                    )
                }
            }
        }
    }
    CollapsingStickyHeader(
        title = "New",
        collapseFraction = { collapseFraction },
        modifier = Modifier.align(Alignment.TopCenter)
    )
    }
    }
}
