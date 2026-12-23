package com.cadence.music.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.NorthWest
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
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
import com.cadence.music.ui.theme.LocalCadenceColors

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
    onDeleteDownload: (String) -> Unit = {}
) {
    val extras = LocalCadenceColors.current
    val focusManager = LocalFocusManager.current
    val ptrState = rememberPullToRefreshState()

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
    LazyColumn(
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
                    modifier = Modifier.padding(top = 4.dp)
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
        if (suggestions.isNotEmpty() && (!hasSearched || isSearching.not())) {
            item {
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
            items(suggestions) { suggestion ->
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
                    items = recentSearches.take(8),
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
            items(moods.chunked(2), contentType = { "mood_row" }) { pair ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    pair.forEach { mood ->
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(98.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    Brush.linearGradient(
                                        listOf(Color(mood.startHex), Color(mood.endHex))
                                    )
                                )
                                .clickable { onSelectMood(mood) }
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
            // Filter tabs
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(SearchFilter.entries) { f ->
                        val selected = f == filter
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectFilter(f) },
                            label = { Text(f.label, fontWeight = FontWeight.SemiBold) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = extras.accent,
                                selectedLabelColor = Color.White,
                                containerColor = extras.elevatedSurface,
                                labelColor = MaterialTheme.colorScheme.onSurface
                            ),
                            border = null
                        )
                    }
                }
            }

            if (errorMessage != null) {
                item {
                    Spacer(modifier = Modifier.height(8.dp))
                    OfflineBanner(message = errorMessage, onRetry = { onSubmitSearch(null) })
                }
            }

            if (isSearching) {
                item {
                    Spacer(modifier = Modifier.height(10.dp))
                    ListShimmerSkeleton(rows = 7)
                }
            } else if (results.isEmpty && hasSearched && errorMessage == null) {
                item {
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
                val showArtists = filter == SearchFilter.ALL || filter == SearchFilter.ARTISTS
                val showAlbums = filter == SearchFilter.ALL || filter == SearchFilter.ALBUMS
                val showPlaylists = filter == SearchFilter.ALL || filter == SearchFilter.PLAYLISTS

                if (showSongs && results.songs.isNotEmpty()) {
                    item {
                        Spacer(modifier = Modifier.height(8.dp))
                        SectionHeader(title = "Songs")
                    }
                    val songSlice = if (filter == SearchFilter.ALL) results.songs.take(8) else results.songs
                    itemsIndexed(
                        items = songSlice,
                        key = { _, t -> "sr_${t.id}" },
                        contentType = { _, _ -> "track_row" }
                    ) { idx, track ->
                        TrackRowItem(
                            track = track,
                            isCurrent = track.id == currentTrackId,
                            isFavorite = track.id in favoriteIds,
                            onClick = { onPlayTracks(results.songs, idx, "search") },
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
                            onDeleteDownload = { onDeleteDownload(track.id) }
                        )
                    }
                }

                if (showArtists && results.artists.isNotEmpty()) {
                    item {
                        Spacer(modifier = Modifier.height(16.dp))
                        SectionHeader(title = "Artists")
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                    items(results.artists, key = { "ar_${it.id}" }) { artist ->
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
                                iconSize = 24.dp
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
                    item {
                        Spacer(modifier = Modifier.height(16.dp))
                        SectionHeader(title = "Albums")
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                    items(results.albums, key = { "al_${it.id}" }) { album ->
                        PlaylistSearchRow(album) { onOpenPlaylist(album) }
                    }
                }

                if (showPlaylists && results.playlists.isNotEmpty()) {
                    item {
                        Spacer(modifier = Modifier.height(16.dp))
                        SectionHeader(title = "Playlists")
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                    items(results.playlists, key = { "pl_${it.id}" }) { pl ->
                        PlaylistSearchRow(pl) { onOpenPlaylist(pl) }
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
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 8.dp),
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
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(item.subtitle, style = MaterialTheme.typography.bodyMedium, color = extras.secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
