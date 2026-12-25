package com.cadence.music.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.NorthWest
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.launch
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cadence.music.data.local.DownloadEntity
import com.cadence.music.data.local.SearchHistoryEntity
import com.cadence.music.data.model.ArtistSummary
import com.cadence.music.data.model.MoodGenre
import com.cadence.music.data.model.PlaylistSummary
import com.cadence.music.data.model.SearchFilter
import com.cadence.music.data.model.SearchResultsState
import com.cadence.music.data.model.Track
import com.cadence.music.ui.components.ArtworkImage
import com.cadence.music.ui.components.ListShimmerSkeleton
import com.cadence.music.ui.components.OfflineBanner
import com.cadence.music.ui.components.SectionHeader
import com.cadence.music.ui.components.TrackRowItem
import com.cadence.music.ui.theme.CollapsingStickyHeader
import com.cadence.music.ui.theme.LocalCadenceColors
import com.cadence.music.ui.theme.MotionTokens
import com.cadence.music.ui.theme.pressScale
import com.cadence.music.ui.theme.rememberIsReducedMotion

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    query: String,
    suggestions: List<String>,
    filter: SearchFilter,
    results: SearchResultsState,
    isSearching: Boolean,
    hasSearched: Boolean,
    errorMessage: String?,
    moods: List<MoodGenre>,
    currentTrackId: String?,
    favoriteIds: Set<String>,
    bottomContentPadding: Dp,
    onQueryChange: (String) -> Unit,
    onSubmitSearch: (String?) -> Unit,
    onClearSearch: () -> Unit,
    onSelectFilter: (SearchFilter) -> Unit,
    onSelectMood: (MoodGenre) -> Unit,
    onPlayTracks: (List<Track>, Int, String) -> Unit,
    onPlayNext: (Track) -> Unit,
    onAddToQueue: (Track) -> Unit,
    onToggleFavorite: (Track) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
    onDislike: (Track) -> Unit,
    onOpenArtist: (ArtistSummary) -> Unit,
    onOpenArtistByName: (String) -> Unit,
    onOpenPlaylist: (PlaylistSummary) -> Unit,
    modifier: Modifier = Modifier,
    recentSearches: List<SearchHistoryEntity> = emptyList(),
    onDeleteRecentSearch: (String) -> Unit = {},
    onClearRecentSearches: () -> Unit = {},
    downloadMap: Map<String, DownloadEntity> = emptyMap(),
    isRefreshing: Boolean = false,
    onRefresh: () -> Unit = { onSubmitSearch(null) },
    onDownloadTrack: (Track) -> Unit = {},
    onCancelDownload: (String) -> Unit = {},
    onRetryDownload: (String) -> Unit = {},
    onDeleteDownload: (String) -> Unit = {},
    isLoadingMore: Boolean = false,
    hasMore: Boolean = false,
    onLoadMore: () -> Unit = {},
    clearFocusTick: Int = 0,
    isPlaying: Boolean = true,
    contentSourceMode: com.cadence.music.data.model.ContentSourceMode = com.cadence.music.data.model.ContentSourceMode.OFFICIAL_MUSIC_ONLY,
    onPlaySingleTrack: (Track, String) -> Unit = { t, src -> onPlayTracks(listOf(t), 0, src) },
    listState: LazyListState = rememberLazyListState(),
    scrollToTopBottomPadding: Dp = bottomContentPadding
) {
    val extras = LocalCadenceColors.current
    val focusManager = LocalFocusManager.current
    val haptic = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()
    val ptrState = rememberPullToRefreshState()
    val collapseFraction by remember {
        derivedStateOf {
            when {
                listState.firstVisibleItemIndex > 0 -> 1f
                else -> (listState.firstVisibleItemScrollOffset / 100f).coerceIn(0f, 1f)
            }
        }
    }
    val isEmptyResultsState = hasSearched && !isSearching && results.isEmpty && errorMessage == null
    // Monotonic threshold: avoids flicker at firstVisibleItemIndex == 1, offset == 0
    val showScrollToTop by remember(isSearching, isEmptyResultsState) {
        derivedStateOf {
            !isSearching && !isEmptyResultsState &&
                (listState.firstVisibleItemIndex >= 1 || listState.firstVisibleItemScrollOffset > 500)
        }
    }
    val visibleFilters = remember(contentSourceMode) {
        if (contentSourceMode == com.cadence.music.data.model.ContentSourceMode.MUSIC_AND_VIDEOS) {
            SearchFilter.entries
        } else {
            SearchFilter.entries.filter { it != SearchFilter.VIDEOS }
        }
    }
    val dedupedSuggestions = remember(suggestions) { suggestions.distinct() }
    val recentSearchesPreview = remember(recentSearches) { recentSearches.take(8) }
    val moodRows = remember(moods) { moods.chunked(2) }

    // Fresh submitted search starts cleanly at top
    LaunchedEffect(isSearching) {
        if (isSearching && (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0)) {
            listState.scrollToItem(0)
        }
    }

    LaunchedEffect(clearFocusTick) {
        if (clearFocusTick > 0) {
            focusManager.clearFocus()
            listState.scrollToItem(0)
        }
    }

    // Smooth infinite pagination when approaching the bottom of Search results
    LaunchedEffect(listState, hasSearched, isSearching, isLoadingMore, hasMore, filter) {
        if (!hasSearched || isSearching || isLoadingMore || !hasMore) return@LaunchedEffect
        snapshotFlow {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            val total = info.totalItemsCount
            lastVisible to total
        }.collect { (lastVisible, total) ->
            if (total > 0 && lastVisible >= total - 4) {
                onLoadMore()
            }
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
        contentPadding = PaddingValues(top = 8.dp, bottom = bottomContentPadding)
    ) {
        item(contentType = "search_header") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Search",
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier
                        .padding(top = 4.dp)
                        .graphicsLayer {
                            alpha = (1f - collapseFraction * 1.15f).coerceIn(0f, 1f)
                            translationY = -collapseFraction * 12f
                        }
                )

                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    placeholder = {
                        Text(
                            "Artists, Songs, Lyrics and More",
                            color = extras.secondaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingIcon = {
                        Icon(Icons.Rounded.Search, contentDescription = null, tint = extras.secondaryText)
                    },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(
                                onClick = {
                                    onClearSearch()
                                    focusManager.clearFocus()
                                },
                                modifier = Modifier.testTag("search_clear_button")
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = "Clear search", tint = extras.secondaryText)
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = extras.elevatedSurface,
                        unfocusedContainerColor = extras.elevatedSurface,
                        focusedBorderColor = extras.accent,
                        unfocusedBorderColor = Color.Transparent,
                        focusedTextColor = MaterialTheme.colorScheme.onBackground,
                        unfocusedTextColor = MaterialTheme.colorScheme.onBackground
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(
                        onSearch = {
                            focusManager.clearFocus()
                            onSubmitSearch(null)
                        }
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("search_input_field")
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
        }

        // Live debounced suggestions
        if (dedupedSuggestions.isNotEmpty() && !hasSearched && !isSearching) {
            item(contentType = "search_query_suggestion") {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                focusManager.clearFocus()
                                onSubmitSearch(query)
                            }
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            tint = extras.accent,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = "Search for \"$query\"",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = extras.accent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 20.dp),
                        thickness = 0.5.dp,
                        color = extras.hairline
                    )
                }
            }
            items(
                items = dedupedSuggestions,
                key = { "sug_$it" },
                contentType = { "suggestion_row" }
            ) { suggestion ->
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                focusManager.clearFocus()
                                onSubmitSearch(suggestion)
                            }
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            tint = extras.secondaryText,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = suggestion,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Normal,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { onQueryChange(suggestion) }) {
                            Icon(
                                imageVector = Icons.Rounded.NorthWest,
                                contentDescription = "Fill query",
                                tint = extras.tertiaryText,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 20.dp),
                        thickness = 0.5.dp,
                        color = extras.hairline
                    )
                }
            }
        } else if (!hasSearched && query.isBlank()) {
            // Recent Searches
            if (recentSearches.isNotEmpty()) {
                item(contentType = "recent_searches_header") {
                    Spacer(modifier = Modifier.height(8.dp))
                    SectionHeader(
                        title = "Recent Searches",
                        actionLabel = "Clear",
                        onActionClick = onClearRecentSearches
                    )
                }
                items(
                    items = recentSearchesPreview,
                    key = { "rs_${it.query}" },
                    contentType = { "recent_search_row" }
                ) { entry ->
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    focusManager.clearFocus()
                                    onSubmitSearch(entry.query)
                                }
                                .padding(start = 20.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.History,
                                contentDescription = null,
                                tint = extras.secondaryText,
                                modifier = Modifier.size(19.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = entry.query,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Normal,
                                color = MaterialTheme.colorScheme.onBackground,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = { onDeleteRecentSearch(entry.query) },
                                modifier = Modifier.testTag("delete_recent_search_${entry.query}")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Remove ${entry.query}",
                                    tint = extras.tertiaryText,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 20.dp),
                            thickness = 0.5.dp,
                            color = extras.hairline
                        )
                    }
                }
            }

            // Idle category browse tiles
            item(contentType = "browse_categories_header") {
                Spacer(modifier = Modifier.height(12.dp))
                SectionHeader(title = "Browse Categories")
                Spacer(modifier = Modifier.height(12.dp))
            }
            items(
                items = moodRows,
                key = { pair -> "mood_row_${pair.joinToString("_") { it.title }}" },
                contentType = { "mood_row" }
            ) { pair ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    pair.forEach { mood ->
                        val moodInteraction = remember(mood.title) { MutableInteractionSource() }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(98.dp)
                                .pressScale(moodInteraction, pressedScale = 0.96f)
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
        } else {
            // Filter tabs (Videos chip appears strictly in Music & Videos mode)
            item(contentType = "search_filter_bar") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(
                        items = visibleFilters,
                        key = { "filter_${it.name}" },
                        contentType = { "filter_chip" }
                    ) { f ->
                        val selected = f == filter
                        FilterChip(
                            selected = selected,
                            onClick = {
                                onSelectFilter(f)
                                coroutineScope.launch { listState.scrollToItem(0) }
                            },
                            label = { Text(f.label, fontWeight = FontWeight.SemiBold) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = extras.accent,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                                containerColor = extras.elevatedSurface,
                                labelColor = MaterialTheme.colorScheme.onSurface
                            ),
                            border = null
                        )
                    }
                }
            }

            if (errorMessage != null) {
                item(contentType = "search_error_banner") {
                    Spacer(modifier = Modifier.height(8.dp))
                    OfflineBanner(message = errorMessage, onRetry = { onSubmitSearch(null) })
                }
            }

            if (isSearching) {
                item(contentType = "search_loading") {
                    Spacer(modifier = Modifier.height(10.dp))
                    ListShimmerSkeleton(rows = 7)
                }
            } else if (results.isEmpty && hasSearched && errorMessage == null) {
                item(contentType = "search_empty") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 32.dp, vertical = 64.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            tint = extras.tertiaryText,
                            modifier = Modifier.size(44.dp)
                        )
                        Text(
                            text = "No results for \"$query\"",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            "Check the spelling or try a different song or artist.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = extras.secondaryText
                        )
                    }
                }
            } else {
                val showSongs = filter == SearchFilter.ALL || filter == SearchFilter.SONGS
                val showVideos = contentSourceMode == com.cadence.music.data.model.ContentSourceMode.MUSIC_AND_VIDEOS &&
                    (filter == SearchFilter.ALL || filter == SearchFilter.VIDEOS)
                val showArtists = filter == SearchFilter.ALL || filter == SearchFilter.ARTISTS
                val showAlbums = filter == SearchFilter.ALL || filter == SearchFilter.ALBUMS
                val showPlaylists = filter == SearchFilter.ALL || filter == SearchFilter.PLAYLISTS

                if (showSongs && results.songs.isNotEmpty()) {
                    item(contentType = "section_header") {
                        Spacer(modifier = Modifier.height(8.dp))
                        SectionHeader(title = "Songs")
                    }
                    itemsIndexed(
                        items = results.songs,
                        key = { _, t -> "sr_${t.id}" },
                        contentType = { _, _ -> "track_row" }
                    ) { idx, track ->
                        TrackRowItem(
                            track = track,
                            isCurrent = track.id == currentTrackId,
                            isFavorite = track.id in favoriteIds,
                            onClick = { onPlaySingleTrack(track, "search") },
                            onPlayNext = { onPlayNext(track) },
                            onAddToQueue = { onAddToQueue(track) },
                            onToggleFavorite = { onToggleFavorite(track) },
                            onAddToPlaylist = { onAddToPlaylist(track) },
                            onDislike = { onDislike(track) },
                            onOpenArtist = { onOpenArtistByName(track.artist) },
                            downloadState = downloadMap[track.id],
                            onDownload = { onDownloadTrack(track) },
                            onCancelDownload = { onCancelDownload(track.id) },
                            onRetryDownload = { onRetryDownload(track.id) },
                            onDeleteDownload = { onDeleteDownload(track.id) },
                            isPlaying = isPlaying
                        )
                    }
                }

                if (showVideos && results.videos.isNotEmpty()) {
                    item(contentType = "section_header") {
                        Spacer(modifier = Modifier.height(16.dp))
                        SectionHeader(title = "Videos")
                    }
                    itemsIndexed(
                        items = results.videos,
                        key = { _, t -> "sv_${t.id}" },
                        contentType = { _, _ -> "track_row" }
                    ) { idx, track ->
                        TrackRowItem(
                            track = track,
                            isCurrent = track.id == currentTrackId,
                            isFavorite = track.id in favoriteIds,
                            onClick = { onPlaySingleTrack(track, "search_videos") },
                            onPlayNext = { onPlayNext(track) },
                            onAddToQueue = { onAddToQueue(track) },
                            onToggleFavorite = { onToggleFavorite(track) },
                            onAddToPlaylist = { onAddToPlaylist(track) },
                            onDislike = { onDislike(track) },
                            onOpenArtist = { onOpenArtistByName(track.artist) },
                            downloadState = downloadMap[track.id],
                            onDownload = { onDownloadTrack(track) },
                            onCancelDownload = { onCancelDownload(track.id) },
                            onRetryDownload = { onRetryDownload(track.id) },
                            onDeleteDownload = { onDeleteDownload(track.id) },
                            isPlaying = isPlaying
                        )
                    }
                }

                if (showArtists && results.artists.isNotEmpty()) {
                    item(contentType = "section_header") {
                        Spacer(modifier = Modifier.height(16.dp))
                        SectionHeader(title = "Artists")
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                    items(
                        items = results.artists,
                        key = { "ar_${it.id}" },
                        contentType = { "artist_row" }
                    ) { artist ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenArtist(artist) }
                                .padding(horizontal = 20.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ArtworkImage(
                                url = artist.avatarUrl,
                                contentDescription = artist.name,
                                modifier = Modifier.size(54.dp),
                                shape = CircleShape,
                                iconSize = 24.dp,
                                kind = com.cadence.music.util.ArtworkKind.AVATAR
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = artist.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onBackground,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (artist.subscriberText.isNotBlank()) {
                                    Text(artist.subscriberText, style = MaterialTheme.typography.labelMedium, color = extras.secondaryText)
                                }
                            }
                        }
                    }
                }

                if (showAlbums && results.albums.isNotEmpty()) {
                    item(contentType = "section_header") {
                        Spacer(modifier = Modifier.height(16.dp))
                        SectionHeader(title = "Albums")
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                    items(
                        items = results.albums,
                        key = { "al_${it.id}" },
                        contentType = { "album_row" }
                    ) { album ->
                        PlaylistSearchRow(album) { onOpenPlaylist(album) }
                    }
                }

                if (showPlaylists && results.playlists.isNotEmpty()) {
                    item(contentType = "section_header") {
                        Spacer(modifier = Modifier.height(16.dp))
                        SectionHeader(title = "Playlists")
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                    items(
                        items = results.playlists,
                        key = { "pl_${it.id}" },
                        contentType = { "playlist_row" }
                    ) { pl ->
                        PlaylistSearchRow(pl) { onOpenPlaylist(pl) }
                    }
                }

                if (isLoadingMore) {
                    item(contentType = "search_loading_more") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 20.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(26.dp),
                                strokeWidth = 2.5.dp,
                                color = extras.accent
                            )
                        }
                    }
                }
            }
        }
    }
    CollapsingStickyHeader(
        title = "Search",
        collapseFraction = { collapseFraction },
        modifier = Modifier.align(Alignment.TopCenter)
    )

    // Sleek frosted-glass scroll-to-top button clearing bottom nav, Mini-Player & IME.
    // Reading WindowInsets.ime.getBottom(this) inside offset {} runs strictly in layout phase
    // so keyboard animation frames never recompose SearchScreen or CadenceRoot.
    val isReducedMotion = rememberIsReducedMotion()
    val density = LocalDensity.current
    val imeInsets = WindowInsets.ime
    val fourteenDpPx = remember(density) { with(density) { 14.dp.roundToPx() } }
    val baseChromePx = remember(density, scrollToTopBottomPadding) {
        (with(density) { scrollToTopBottomPadding.coerceAtLeast(0.dp).roundToPx() } - fourteenDpPx)
            .coerceAtLeast(0)
    }

    AnimatedVisibility(
        visible = showScrollToTop,
        enter = fadeIn(MotionTokens.enterTweenFloat(isReducedMotion, MotionTokens.ContentSwapDurationMs)) +
            scaleIn(
                initialScale = 0.85f,
                animationSpec = if (isReducedMotion) snap()
                else tween(MotionTokens.ContentSwapDurationMs, easing = MotionTokens.StandardEaseOut)
            ),
        exit = fadeOut(MotionTokens.exitTweenFloat(isReducedMotion, MotionTokens.ContentExitDurationMs)) +
            scaleOut(
                targetScale = 0.85f,
                animationSpec = if (isReducedMotion) snap()
                else tween(MotionTokens.ContentExitDurationMs, easing = MotionTokens.ExitEaseIn)
            ),
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End))
            .padding(end = 16.dp, bottom = 14.dp)
            .offset {
                val imePx = imeInsets.getBottom(this).coerceAtLeast(0)
                IntOffset(x = 0, y = -maxOf(baseChromePx, imePx))
            }
    ) {
        val scrollTopInteraction = remember { MutableInteractionSource() }
        Box(
            modifier = Modifier
                .size(48.dp)
                .pressScale(scrollTopInteraction, pressedScale = 0.90f)
                .clip(CircleShape)
                .clickable(
                    interactionSource = scrollTopInteraction,
                    indication = androidx.compose.material3.ripple()
                ) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    coroutineScope.launch {
                        if (listState.firstVisibleItemIndex > 25) {
                            listState.scrollToItem(15)
                        }
                        listState.animateScrollToItem(0)
                    }
                }
                .testTag("search_scroll_to_top_button"),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                modifier = Modifier
                    .size(44.dp)
                    .border(0.75.dp, extras.hairline, CircleShape),
                shape = CircleShape,
                color = if (extras.isDark) Color(0xD91A1A1E) else Color(0xE8FFFFFF),
                shadowElevation = 6.dp
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowUp,
                        contentDescription = "Scroll to top",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        }
    }
    }
    }
}

@Composable
private fun PlaylistSearchRow(
    item: PlaylistSummary,
    onClick: () -> Unit
) {
    val extras = LocalCadenceColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ArtworkImage(
            url = item.artworkUrl,
            contentDescription = item.title,
            modifier = Modifier.size(56.dp),
            shape = RoundedCornerShape(10.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(item.subtitle, style = MaterialTheme.typography.bodyMedium, color = extras.secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
