package com.cadence.music.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cadence.music.data.local.DownloadEntity
import com.cadence.music.data.model.HomeFeed
import com.cadence.music.data.model.PlaylistSummary
import com.cadence.music.data.model.RadioStation
import com.cadence.music.data.model.Track
import com.cadence.music.ui.components.ArtworkImage
import com.cadence.music.ui.components.HomeShimmerSkeleton
import com.cadence.music.ui.components.OfflineBanner
import com.cadence.music.ui.components.SectionHeader
import com.cadence.music.ui.components.TrackRowItem
import com.cadence.music.ui.theme.CollapsingStickyHeader
import com.cadence.music.ui.theme.LocalCadenceColors
import com.cadence.music.ui.theme.MotionTokens
import com.cadence.music.ui.theme.pressScale
import com.cadence.music.ui.theme.rememberIsAppResumed
import com.cadence.music.ui.theme.rememberIsReducedMotion

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    feed: HomeFeed,
    isLoading: Boolean,
    errorMessage: String?,
    currentTrackId: String?,
    favoriteIds: Set<String>,
    bottomContentPadding: Dp,
    onRetry: () -> Unit,
    onOpenRadio: () -> Unit,
    onOpenSettings: () -> Unit,
    onToggleTheme: () -> Unit,
    onPlayTracks: (List<Track>, Int, String) -> Unit,
    onPlayNext: (Track) -> Unit,
    onAddToQueue: (Track) -> Unit,
    onToggleFavorite: (Track) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
    onDislike: (Track) -> Unit,
    onOpenArtist: (Track) -> Unit,
    onOpenPlaylist: (PlaylistSummary) -> Unit,
    onPlayStation: (RadioStation) -> Unit,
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
    onConsumeReselectTick: (Int) -> Boolean = { true },
    activeMoodChipId: String? = null,
    onQuickChipClick: (com.cadence.music.data.model.HomeQuickChip) -> Unit = {}
) {
    val extras = LocalCadenceColors.current
    val isReducedMotion = rememberIsReducedMotion()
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
    val topPicks = remember(feed.topPicks) { feed.topPicks.distinctBy { it.id } }
    val recentlyPlayed = remember(feed.recentlyPlayed) { feed.recentlyPlayed.distinctBy { it.id } }
    val quickPickColumns = remember(feed.quickPicks) { feed.quickPicks.distinctBy { it.id }.chunked(4) }
    val listenAgain = remember(feed.listenAgain) { feed.listenAgain.distinctBy { it.id } }
    val forgottenFavorites = remember(feed.forgottenFavorites) { feed.forgottenFavorites.distinctBy { it.id } }
    val stationsPreview = remember(feed.stations) { feed.stations.take(6) }
    val isAppResumed = rememberIsAppResumed()
    var currentBucket by remember {
        mutableStateOf(
            com.cadence.music.data.model.TimeOfDayBucket.fromHour(
                java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
            )
        )
    }
    LaunchedEffect(isAppResumed) {
        if (isAppResumed) {
            currentBucket = com.cadence.music.data.model.TimeOfDayBucket.fromHour(
                java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
            )
        }
    }
    val quickChips = remember(currentTrackId, currentBucket) {
        buildList {
            if (!currentTrackId.isNullOrBlank()) {
                add(
                    com.cadence.music.data.model.HomeQuickChip(
                        id = "continue",
                        label = "Continue Listening",
                        kind = com.cadence.music.data.model.HomeQuickChipKind.CONTINUE_LISTENING
                    )
                )
            }
            val todLabel = when (currentBucket) {
                com.cadence.music.data.model.TimeOfDayBucket.MORNING -> "Morning Mix"
                com.cadence.music.data.model.TimeOfDayBucket.AFTERNOON -> "Afternoon Mix"
                com.cadence.music.data.model.TimeOfDayBucket.EVENING -> "Evening Mix"
                com.cadence.music.data.model.TimeOfDayBucket.LATE_NIGHT -> "Late Night Mix"
            }
            add(
                com.cadence.music.data.model.HomeQuickChip(
                    id = "tod_${currentBucket.name.lowercase()}",
                    label = todLabel,
                    kind = com.cadence.music.data.model.HomeQuickChipKind.TIME_OF_DAY_MIX
                )
            )
            add(
                com.cadence.music.data.model.HomeQuickChip(
                    id = "focus",
                    label = "Focus",
                    query = "deep focus instrumental study music",
                    kind = com.cadence.music.data.model.HomeQuickChipKind.MOOD
                )
            )
            add(
                com.cadence.music.data.model.HomeQuickChip(
                    id = "workout",
                    label = "Workout",
                    query = "high energy workout pump music",
                    kind = com.cadence.music.data.model.HomeQuickChipKind.MOOD
                )
            )
            add(
                com.cadence.music.data.model.HomeQuickChip(
                    id = "chill",
                    label = "Chill",
                    query = "chill acoustic indie vibes",
                    kind = com.cadence.music.data.model.HomeQuickChipKind.MOOD
                )
            )
        }
    }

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
        verticalArrangement = Arrangement.spacedBy(26.dp)
    ) {
        // Apple Music large header row with theme toggle & settings avatar
        item(contentType = "home_large_header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp)
                    .graphicsLayer {
                        alpha = (1f - collapseFraction * 1.15f).coerceIn(0f, 1f)
                        translationY = -collapseFraction * 12f
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Home",
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    IconButton(
                        onClick = onOpenRadio,
                        modifier = Modifier.testTag("home_radio_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Radio,
                            contentDescription = "Open Radio",
                            tint = extras.accent
                        )
                    }
                    IconButton(
                        onClick = onToggleTheme,
                        modifier = Modifier.testTag("home_theme_toggle_button")
                    ) {
                        AnimatedContent(
                            targetState = extras.isDark,
                            transitionSpec = {
                                (fadeIn(MotionTokens.enterTweenFloat(isReducedMotion, MotionTokens.MicroDurationMs)) +
                                    scaleIn(MotionTokens.enterTweenFloat(isReducedMotion, MotionTokens.MicroDurationMs), initialScale = 0.78f)) togetherWith
                                    (fadeOut(MotionTokens.exitTweenFloat(isReducedMotion, MotionTokens.MicroDurationMs)) +
                                        scaleOut(MotionTokens.exitTweenFloat(isReducedMotion, MotionTokens.MicroDurationMs), targetScale = 0.78f))
                            },
                            label = "home_theme_icon"
                        ) { dark ->
                            Icon(
                                imageVector = if (dark) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                                contentDescription = "Toggle light or dark mode",
                                tint = extras.accent
                            )
                        }
                    }
                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.testTag("home_settings_button")
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(extras.elevatedSurface),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Settings,
                                contentDescription = "Open settings",
                                tint = extras.accent,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }

        item(contentType = "home_quick_chips") {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                items(quickChips, key = { it.id }) { chip ->
                    val isSelected = chip.id == activeMoodChipId
                    val isContinue = chip.kind == com.cadence.music.data.model.HomeQuickChipKind.CONTINUE_LISTENING
                    val bgColor = when {
                        isSelected || isContinue -> extras.accent.copy(alpha = 0.16f)
                        else -> extras.elevatedSurface
                    }
                    val contentColor = when {
                        isSelected || isContinue -> extras.accentText
                        else -> MaterialTheme.colorScheme.onSurface
                    }
                    Surface(
                        onClick = { onQuickChipClick(chip) },
                        shape = RoundedCornerShape(999.dp),
                        color = bgColor,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("home_chip_${chip.id}")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(horizontal = 16.dp)
                        ) {
                            if (isContinue) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    tint = contentColor,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Text(
                                text = chip.label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (isSelected || isContinue) FontWeight.SemiBold else FontWeight.Medium,
                                color = contentColor,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        if (errorMessage != null) {
            item(contentType = "home_error_banner") {
                OfflineBanner(message = errorMessage, onRetry = onRetry)
            }
        }

        if (isLoading && topPicks.isEmpty() && recentlyPlayed.isEmpty()) {
            item(contentType = "home_loading") { HomeShimmerSkeleton() }
        } else {
            // Vertical editorial Top Picks
            if (topPicks.isNotEmpty()) {
                item(contentType = "shelf_top_picks") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SectionHeader(title = "Top Picks")
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            itemsIndexed(
                                items = topPicks,
                                key = { _, t -> "home_tp_${t.id}" },
                                contentType = { _, _ -> "top_pick_card" }
                            ) { _, track ->
                                TopPickCard(
                                    track = track,
                                    onClick = { onPlaySingleTrack(track, "home_top_picks") }
                                )
                            }
                        }
                    }
                }
            }

            // Square Recently Played Carousel
            if (recentlyPlayed.isNotEmpty()) {
                item(contentType = "shelf_recently_played") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SectionHeader(title = "Recently Played")
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            itemsIndexed(
                                items = recentlyPlayed,
                                key = { _, t -> "home_rp_${t.id}" },
                                contentType = { _, _ -> "square_track_card" }
                            ) { _, track ->
                                SquareTrackCard(
                                    track = track,
                                    isCurrent = track.id == currentTrackId,
                                    onClick = { onPlaySingleTrack(track, "home_recent") }
                                )
                            }
                        }
                    }
                }
            }

            // 4-Row Swipeable Quick Picks Grid
            if (quickPickColumns.isNotEmpty()) {
                item(contentType = "shelf_quick_picks") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionHeader(
                            title = "Quick Picks",
                            actionLabel = "Play All",
                            onActionClick = { onPlayTracks(feed.quickPicks, 0, "home_quick_picks") }
                        )
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(
                                items = quickPickColumns,
                                key = { col -> "home_qp_col_${col.joinToString("_") { it.id }}" },
                                contentType = { "quick_pick_col" }
                            ) { colTracks ->
                                Column(modifier = Modifier.fillParentMaxWidth(0.92f)) {
                                    colTracks.forEachIndexed { rowIdx, track ->
                                        androidx.compose.runtime.key("home_qp_${track.id}") {
                                            TrackRowItem(
                                                track = track,
                                                isCurrent = track.id == currentTrackId,
                                                isFavorite = track.id in favoriteIds,
                                                onClick = { onPlaySingleTrack(track, "home_quick_picks") },
                                                onPlayNext = { onPlayNext(track) },
                                                onAddToQueue = { onAddToQueue(track) },
                                                onToggleFavorite = { onToggleFavorite(track) },
                                                onAddToPlaylist = { onAddToPlaylist(track) },
                                                onDislike = { onDislike(track) },
                                                onOpenArtist = { onOpenArtist(track) },
                                                showDivider = rowIdx < colTracks.lastIndex,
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

            // Listen Again (14-day behavioral window)
            if (listenAgain.isNotEmpty()) {
                item(contentType = "shelf_listen_again") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SectionHeader(title = "Listen Again")
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            itemsIndexed(
                                items = listenAgain,
                                key = { _, t -> "home_la_${t.id}" },
                                contentType = { _, _ -> "square_track_card" }
                            ) { _, track ->
                                SquareTrackCard(
                                    track = track,
                                    isCurrent = track.id == currentTrackId,
                                    onClick = { onPlaySingleTrack(track, "home_listen_again") }
                                )
                            }
                        }
                    }
                }
            }

            // Forgotten Favorites (30+ days unplayed favorites)
            if (forgottenFavorites.isNotEmpty()) {
                item(contentType = "shelf_forgotten_favorites") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SectionHeader(title = "Forgotten Favorites")
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            itemsIndexed(
                                items = forgottenFavorites,
                                key = { _, t -> "home_ff_${t.id}" },
                                contentType = { _, _ -> "square_track_card" }
                            ) { _, track ->
                                SquareTrackCard(
                                    track = track,
                                    isCurrent = track.id == currentTrackId,
                                    onClick = { onPlaySingleTrack(track, "home_forgotten") }
                                )
                            }
                        }
                    }
                }
            }

            // Mixes
            if (feed.madeForYou.isNotEmpty()) {
                item(contentType = "shelf_mixes") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SectionHeader(title = "Mixes")
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            items(
                                items = feed.madeForYou,
                                key = { it.id },
                                contentType = { "mix_card" }
                            ) { mix ->
                                Column(
                                    modifier = Modifier
                                        .width(164.dp)
                                        .wrapContentHeight()
                                        .clickable { onOpenPlaylist(mix) }
                                        .padding(bottom = 6.dp)
                                ) {
                                    ArtworkImage(
                                        url = mix.artworkUrl,
                                        contentDescription = mix.title,
                                        modifier = Modifier.size(164.dp),
                                        shape = RoundedCornerShape(12.dp),
                                        iconSize = 36.dp
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = mix.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onBackground,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Stations
            if (stationsPreview.isNotEmpty()) {
                item(contentType = "shelf_stations") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SectionHeader(title = "Stations")
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(
                                items = stationsPreview,
                                key = { it.id },
                                contentType = { "station_card" }
                            ) { station ->
                                Surface(
                                    modifier = Modifier
                                        .width(156.dp)
                                        .height(92.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable { onPlayStation(station) },
                                    color = Color.Transparent
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(
                                                Brush.linearGradient(
                                                    listOf(Color(station.accentHex), Color(station.secondaryHex))
                                                )
                                            )
                                            .padding(14.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Radio,
                                            contentDescription = null,
                                            tint = Color.White.copy(alpha = 0.85f),
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .size(20.dp)
                                        )
                                        Text(
                                            text = station.title,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.align(Alignment.BottomStart)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    CollapsingStickyHeader(
        title = "Home",
        collapseFraction = { collapseFraction },
        modifier = Modifier.align(Alignment.TopCenter)
    )
    }
    }
}

@Composable
private fun TopPickCard(
    track: Track,
    onClick: () -> Unit
) {
    val extras = LocalCadenceColors.current
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = Modifier
            .width(236.dp)
            .pressScale(interaction, pressedScale = 0.96f)
            .clickable(
                interactionSource = interaction,
                indication = androidx.compose.material3.ripple(),
                onClick = onClick
            )
    ) {
        Box(
            modifier = Modifier
                .width(236.dp)
                .height(292.dp)
                .clip(RoundedCornerShape(16.dp))
        ) {
            ArtworkImage(
                url = track.artworkUrl,
                contentDescription = track.title,
                modifier = Modifier.fillMaxSize(),
                shape = RoundedCornerShape(16.dp),
                iconSize = 48.dp
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.25f), Color.Black.copy(alpha = 0.82f))
                        )
                    )
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(14.dp)
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(extras.accent),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(24.dp)
                )
            }
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 14.dp, end = 62.dp, bottom = 14.dp)
            ) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = track.artist,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.78f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun SquareTrackCard(
    track: Track,
    isCurrent: Boolean,
    onClick: () -> Unit
) {
    val extras = LocalCadenceColors.current
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = Modifier
            .width(152.dp)
            .wrapContentHeight()
            .pressScale(interaction, pressedScale = 0.96f)
            .clickable(
                interactionSource = interaction,
                indication = androidx.compose.material3.ripple(),
                onClick = onClick
            )
            .padding(bottom = 6.dp)
    ) {
        ArtworkImage(
            url = track.artworkUrl,
            contentDescription = track.title,
            modifier = Modifier.size(152.dp),
            shape = RoundedCornerShape(12.dp),
            iconSize = 36.dp
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = track.title,
            style = MaterialTheme.typography.titleMedium,
            color = if (isCurrent) extras.accent else MaterialTheme.colorScheme.onBackground,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = track.artist,
            style = MaterialTheme.typography.labelMedium,
            color = extras.secondaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
