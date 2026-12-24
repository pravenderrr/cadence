package com.cadence.music.ui.screens

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Sort
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.ViewList
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cadence.music.data.download.DownloadTrackTelemetry
import com.cadence.music.data.download.formatDownloadRateAndEta
import com.cadence.music.data.local.DownloadEntity
import com.cadence.music.data.local.PlayHistoryEntity
import com.cadence.music.data.local.PlaylistEntity
import com.cadence.music.data.local.SavedAlbumEntity
import com.cadence.music.data.local.SavedArtistEntity
import com.cadence.music.data.model.CollectionViewMode
import com.cadence.music.data.model.DownloadStatus
import com.cadence.music.data.model.PlaylistListSort
import com.cadence.music.data.model.PlaylistSummary
import com.cadence.music.data.model.PlaylistWallTheme
import com.cadence.music.data.model.Track
import com.cadence.music.ui.components.ArtworkImage
import com.cadence.music.ui.components.CadenceArtworkImage
import com.cadence.music.ui.components.ClearHistoryConfirmDialog
import com.cadence.music.ui.components.CreatePlaylistDialog
import com.cadence.music.ui.components.RenamePlaylistDialog
import com.cadence.music.ui.components.SectionHeader
import com.cadence.music.ui.components.SinglePlaylistCover
import com.cadence.music.ui.components.TrackRowItem
import com.cadence.music.ui.theme.LocalCadenceColors
import com.cadence.music.ui.theme.MotionTokens
import com.cadence.music.ui.theme.pressScale
import com.cadence.music.ui.theme.rememberIsReducedMotion
import com.cadence.music.ui.viewmodel.LibraryFilter
import com.cadence.music.util.ArtworkKind
import com.cadence.music.util.AudioFormatHelper

private sealed interface PinnedLibraryItem {
    data class PinnedPlaylist(val entity: PlaylistEntity) : PinnedLibraryItem
    data class PinnedAlbum(val entity: SavedAlbumEntity) : PinnedLibraryItem
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    filter: LibraryFilter,
    favorites: List<Track>,
    recentHistory: List<PlayHistoryEntity>,
    savedArtists: List<SavedArtistEntity>,
    savedAlbums: List<SavedAlbumEntity>,
    playlists: List<PlaylistEntity>,
    playlistTrackCounts: Map<Long, Int>,
    playlistPreviews: Map<Long, List<String>>,
    playlistListSort: PlaylistListSort,
    currentTrackId: String?,
    favoriteIds: Set<String>,
    bottomContentPadding: Dp,
    onSelectFilter: (LibraryFilter) -> Unit,
    onSelectPlaylistSort: (PlaylistListSort) -> Unit,
    onCreatePlaylist: (String) -> Unit,
    onTogglePinPlaylist: (Long, Boolean) -> Unit,
    onRenamePlaylist: (Long, String, String) -> Unit,
    onDeletePlaylist: (Long) -> Unit,
    onTogglePinAlbum: (String, Boolean) -> Unit,
    onRemoveSavedAlbum: (String) -> Unit,
    onRemoveSavedArtist: (String) -> Unit,
    onClearHistory: () -> Unit,
    onOpenPlaylist: (PlaylistSummary) -> Unit,
    onOpenSavedArtist: (SavedArtistEntity) -> Unit,
    onPlayTracks: (List<Track>, Int, String) -> Unit,
    onPlayNext: (Track) -> Unit,
    onAddToQueue: (Track) -> Unit,
    onToggleFavorite: (Track) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
    onDislike: (Track) -> Unit,
    onOpenArtistByName: (String) -> Unit,
    modifier: Modifier = Modifier,
    downloads: List<DownloadEntity> = emptyList(),
    downloadMap: Map<String, DownloadEntity> = emptyMap(),
    downloadTelemetry: Map<String, DownloadTrackTelemetry> = emptyMap(),
    totalDownloadBytes: Long = 0L,
    isRefreshing: Boolean = false,
    onRefresh: () -> Unit = {},
    onDownloadTrack: (Track) -> Unit = {},
    onCancelDownload: (String) -> Unit = {},
    onRetryDownload: (String) -> Unit = {},
    onResumeDownload: (String) -> Unit = onRetryDownload,
    onResumeAllDownloads: () -> Unit = {},
    onDeleteDownload: (String) -> Unit = {},
    onDeleteCollectionDownloads: (String) -> Unit = {},
    onDeleteAllDownloads: () -> Unit = {},
    onOpenDownloadedCollection: (collectionId: String, title: String) -> Unit = { _, _ -> },
    onOpenSettings: () -> Unit = {},
    collectionViewMode: CollectionViewMode = CollectionViewMode.GRID,
    onToggleCollectionViewMode: () -> Unit = {}
) {
    val extras = LocalCadenceColors.current
    val haptics = LocalHapticFeedback.current
    var showCreateDialog by remember { mutableStateOf(false) }
    var showClearHistoryConfirm by remember { mutableStateOf(false) }
    var showDeleteAllDownloadsConfirm by remember { mutableStateOf(false) }
    var playlistToRename by remember { mutableStateOf<PlaylistEntity?>(null) }
    var playlistToDelete by remember { mutableStateOf<PlaylistEntity?>(null) }
    var showSortMenu by remember { mutableStateOf(false) }
    val ptrState = rememberPullToRefreshState()
    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    val isReducedMotion = rememberIsReducedMotion()
    val collapseFraction by remember {
        derivedStateOf {
            when {
                listState.firstVisibleItemIndex > 0 -> 1f
                else -> (listState.firstVisibleItemScrollOffset / 110f).coerceIn(0f, 1f)
            }
        }
    }

    if (filter != LibraryFilter.NONE) {
        BackHandler { onSelectFilter(LibraryFilter.NONE) }
    }

    if (showCreateDialog) {
        CreatePlaylistDialog(
            onDismiss = { showCreateDialog = false },
            onCreate = { name ->
                showCreateDialog = false
                onCreatePlaylist(name)
            }
        )
    }

    playlistToRename?.let { target ->
        RenamePlaylistDialog(
            initialName = target.name,
            initialDescription = target.description,
            onDismiss = { playlistToRename = null },
            onConfirm = { newName, newDesc ->
                playlistToRename = null
                onRenamePlaylist(target.id, newName, newDesc)
            }
        )
    }

    playlistToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { playlistToDelete = null },
            title = { Text("Delete Playlist?", fontWeight = FontWeight.Bold) },
            text = { Text("Delete \"${target.name}\" from your library? This cannot be undone.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        playlistToDelete = null
                        onDeletePlaylist(target.id)
                    }
                ) {
                    Text("Delete", color = extras.accent, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { playlistToDelete = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showClearHistoryConfirm) {
        ClearHistoryConfirmDialog(
            onDismiss = { showClearHistoryConfirm = false },
            onConfirm = {
                showClearHistoryConfirm = false
                onClearHistory()
            }
        )
    }

    if (showDeleteAllDownloadsConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteAllDownloadsConfirm = false },
            title = { Text("Delete All Downloads?", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Remove all offline copies (${AudioFormatHelper.formatBytes(totalDownloadBytes)}) from this device? " +
                        "Your Playlists, Saved Albums, and Favorites will stay intact."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteAllDownloadsConfirm = false
                        onDeleteAllDownloads()
                    },
                    modifier = Modifier.testTag("confirm_delete_all_downloads")
                ) {
                    Text("Delete All", color = extras.accent, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteAllDownloadsConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        state = ptrState,
        modifier = modifier.fillMaxSize(),
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = ptrState,
                isRefreshing = isRefreshing,
                modifier = Modifier.align(Alignment.TopCenter),
                color = extras.accent
            )
        }
    ) {
        val supportsViewToggle = filter == LibraryFilter.PLAYLISTS ||
            filter == LibraryFilter.ALBUMS ||
            filter == LibraryFilter.ARTISTS ||
            filter == LibraryFilter.DOWNLOADED

        val useGridContainer = collectionViewMode == CollectionViewMode.GRID && (
            (filter == LibraryFilter.PLAYLISTS && playlists.isNotEmpty()) ||
                (filter == LibraryFilter.ALBUMS && savedAlbums.isNotEmpty()) ||
                (filter == LibraryFilter.ARTISTS && savedArtists.isNotEmpty())
            )

        val sortedPlaylists = remember(playlists, playlistListSort, playlistTrackCounts) {
            when (playlistListSort) {
                PlaylistListSort.PINNED_RECENT -> playlists.sortedWith(
                    compareByDescending<PlaylistEntity> { it.isPinned }.thenByDescending { it.updatedAt }
                )
                PlaylistListSort.NAME_ASC -> playlists.sortedWith(
                    compareByDescending<PlaylistEntity> { it.isPinned }.thenBy { it.name.lowercase() }
                )
                PlaylistListSort.NAME_DESC -> playlists.sortedWith(
                    compareByDescending<PlaylistEntity> { it.isPinned }.thenByDescending { it.name.lowercase() }
                )
                PlaylistListSort.MOST_SONGS -> playlists.sortedWith(
                    compareByDescending<PlaylistEntity> { it.isPinned }
                        .thenByDescending { playlistTrackCounts[it.id] ?: 0 }
                )
                PlaylistListSort.OLDEST -> playlists.sortedWith(
                    compareByDescending<PlaylistEntity> { it.isPinned }.thenBy { it.createdAt }
                )
            }
        }

        val headerBar: @Composable (Modifier) -> Unit = { headerMod ->
            Row(
                modifier = headerMod
                    .fillMaxWidth()
                    .padding(horizontal = if (filter == LibraryFilter.NONE) 20.dp else 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    if (filter != LibraryFilter.NONE) {
                        IconButton(onClick = { onSelectFilter(LibraryFilter.NONE) }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Back to Library",
                                tint = extras.accent
                            )
                        }
                    }
                    Text(
                        text = when (filter) {
                            LibraryFilter.NONE -> "Library"
                            LibraryFilter.PLAYLISTS -> "Playlists"
                            LibraryFilter.ALBUMS -> "Albums"
                            LibraryFilter.ARTISTS -> "Artists"
                            LibraryFilter.DOWNLOADED -> "Downloaded"
                            LibraryFilter.FAVORITES -> "Favorites"
                            LibraryFilter.HISTORY -> "History"
                        },
                        style = MaterialTheme.typography.displaySmall,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    if (supportsViewToggle) {
                        val toggleInteraction = remember { MutableInteractionSource() }
                        IconButton(
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onToggleCollectionViewMode()
                            },
                            interactionSource = toggleInteraction,
                            modifier = Modifier
                                .pressScale(toggleInteraction, pressedScale = 0.88f)
                                .testTag("library_view_mode_toggle")
                        ) {
                            AnimatedContent(
                                targetState = collectionViewMode,
                                transitionSpec = {
                                    (fadeIn(MotionTokens.enterTweenFloat(isReducedMotion, MotionTokens.MicroDurationMs)) +
                                        scaleIn(MotionTokens.enterTweenFloat(isReducedMotion, MotionTokens.MicroDurationMs), initialScale = 0.8f)) togetherWith
                                        (fadeOut(MotionTokens.exitTweenFloat(isReducedMotion, MotionTokens.MicroDurationMs)) +
                                            scaleOut(MotionTokens.exitTweenFloat(isReducedMotion, MotionTokens.MicroDurationMs), targetScale = 0.8f))
                                },
                                label = "library_view_mode_icon"
                            ) { mode ->
                                Icon(
                                    imageVector = if (mode == CollectionViewMode.GRID) {
                                        Icons.Rounded.ViewList
                                    } else {
                                        Icons.Rounded.GridView
                                    },
                                    contentDescription = if (mode == CollectionViewMode.GRID) {
                                        "Switch to list view"
                                    } else {
                                        "Switch to grid view"
                                    },
                                    tint = extras.accent
                                )
                            }
                        }
                    }
                    when {
                        filter == LibraryFilter.HISTORY && recentHistory.isNotEmpty() -> {
                            TextButton(
                                onClick = { showClearHistoryConfirm = true },
                                modifier = Modifier.testTag("library_clear_history_button")
                            ) {
                                Text(
                                    text = "Clear",
                                    color = extras.accent,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                        filter == LibraryFilter.DOWNLOADED && downloads.isNotEmpty() -> {
                            TextButton(
                                onClick = { showDeleteAllDownloadsConfirm = true },
                                modifier = Modifier.testTag("library_delete_all_downloads_button")
                            ) {
                                Text(
                                    text = "Delete All",
                                    color = extras.accent,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                        else -> {
                            IconButton(
                                onClick = { showCreateDialog = true },
                                modifier = Modifier.testTag("library_create_playlist_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = "Create playlist",
                                    tint = extras.accent
                                )
                            }
                            if (filter == LibraryFilter.NONE) {
                                IconButton(
                                    onClick = onOpenSettings,
                                    modifier = Modifier.testTag("library_settings_button")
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
                }
            }
        }

        AnimatedContent(
            targetState = Pair(filter, useGridContainer),
            transitionSpec = {
                (fadeIn(MotionTokens.enterTweenFloat(isReducedMotion, MotionTokens.ContentSwapDurationMs)) +
                    scaleIn(MotionTokens.enterTweenFloat(isReducedMotion, MotionTokens.ContentSwapDurationMs), initialScale = 0.985f)) togetherWith
                    fadeOut(MotionTokens.exitTweenFloat(isReducedMotion, MotionTokens.ContentExitDurationMs))
            },
            label = "library_collection_layout"
        ) { (activeFilter, isGrid) ->
        if (isGrid) {
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Fixed(2),
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottomContentPadding),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                item(
                    key = "grid_header_${activeFilter.name}",
                    span = { GridItemSpan(maxLineSpan) },
                    contentType = "header"
                ) {
                    headerBar(Modifier)
                }

                when (activeFilter) {
                    LibraryFilter.PLAYLISTS -> {
                        item(
                            key = "grid_pl_sort",
                            span = { GridItemSpan(maxLineSpan) },
                            contentType = "sort_bar"
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "${playlists.size} playlists",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = extras.secondaryText
                                )
                                Box {
                                    FilterChip(
                                        selected = true,
                                        onClick = { showSortMenu = true },
                                        label = { Text(playlistListSort.label, fontWeight = FontWeight.SemiBold) },
                                        leadingIcon = {
                                            Icon(
                                                Icons.Rounded.Sort,
                                                contentDescription = "Sort playlists",
                                                modifier = Modifier.size(16.dp)
                                            )
                                        },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = extras.elevatedSurface,
                                            selectedLabelColor = extras.accent,
                                            selectedLeadingIconColor = extras.accent
                                        ),
                                        border = null,
                                        modifier = Modifier.testTag("playlists_sort_button")
                                    )
                                    DropdownMenu(
                                        expanded = showSortMenu,
                                        onDismissRequest = { showSortMenu = false }
                                    ) {
                                        PlaylistListSort.entries.forEach { option ->
                                            DropdownMenuItem(
                                                text = {
                                                    Text(
                                                        text = option.label,
                                                        color = if (option == playlistListSort) extras.accent else MaterialTheme.colorScheme.onSurface,
                                                        fontWeight = if (option == playlistListSort) FontWeight.Bold else FontWeight.Normal
                                                    )
                                                },
                                                onClick = {
                                                    showSortMenu = false
                                                    onSelectPlaylistSort(option)
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        gridItems(
                            items = sortedPlaylists,
                            key = { "gpl_${it.id}" },
                            contentType = { "playlist_grid_card" }
                        ) { pl ->
                            val count = playlistTrackCounts[pl.id] ?: 0
                            val previews = playlistPreviews[pl.id].orEmpty()
                            val theme = PlaylistWallTheme.fromKey(pl.coverTheme)
                            val summary = PlaylistSummary(
                                id = "local_${pl.id}",
                                title = pl.name,
                                subtitle = pl.description.ifBlank { "Personal playlist" },
                                artworkUrl = pl.coverUrl,
                                url = "local://playlist/${pl.id}",
                                trackCount = count,
                                isLocal = true,
                                localPlaylistId = pl.id,
                                isPinned = pl.isPinned,
                                sortOrder = pl.sortOrder,
                                coverTheme = pl.coverTheme,
                                previewArtworkUrls = previews
                            )
                            var menuOpen by remember { mutableStateOf(false) }
                            val cardInteraction = remember { MutableInteractionSource() }

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .wrapContentHeight()
                                    .pressScale(cardInteraction, pressedScale = 0.96f)
                                    .clickable(
                                        interactionSource = cardInteraction,
                                        indication = androidx.compose.material3.ripple()
                                    ) { onOpenPlaylist(summary) }
                                    .padding(bottom = 6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(1f)
                                ) {
                                    SinglePlaylistCover(
                                        coverUrl = pl.coverUrl,
                                        firstTrackArtworkUrl = previews.firstOrNull().orEmpty(),
                                        coverTheme = theme,
                                        contentDescription = pl.name,
                                        modifier = Modifier.fillMaxSize(),
                                        shape = RoundedCornerShape(14.dp),
                                        iconSize = 38.dp
                                    )
                                    Box(modifier = Modifier.align(Alignment.TopEnd)) {
                                        IconButton(
                                            onClick = { menuOpen = true },
                                            modifier = Modifier.testTag("playlist_more_${pl.id}")
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(30.dp)
                                                    .clip(CircleShape)
                                                    .background(Color.Black.copy(alpha = 0.45f)),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.MoreVert,
                                                    contentDescription = "Playlist options",
                                                    tint = Color.White,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                        DropdownMenu(
                                            expanded = menuOpen,
                                            onDismissRequest = { menuOpen = false }
                                        ) {
                                            DropdownMenuItem(
                                                text = { Text(if (pl.isPinned) "Unpin Playlist" else "Pin to Top") },
                                                leadingIcon = {
                                                    Icon(
                                                        Icons.Rounded.PushPin,
                                                        contentDescription = null,
                                                        tint = if (pl.isPinned) extras.accent else MaterialTheme.colorScheme.onSurface
                                                    )
                                                },
                                                onClick = {
                                                    menuOpen = false
                                                    onTogglePinPlaylist(pl.id, pl.isPinned)
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Edit / Rename") },
                                                leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                                                onClick = {
                                                    menuOpen = false
                                                    playlistToRename = pl
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Delete Playlist", color = extras.accent) },
                                                leadingIcon = {
                                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = extras.accent)
                                                },
                                                onClick = {
                                                    menuOpen = false
                                                    playlistToDelete = pl
                                                }
                                            )
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    if (pl.isPinned) {
                                        Icon(
                                            imageVector = Icons.Rounded.PushPin,
                                            contentDescription = "Pinned playlist",
                                            tint = extras.accent,
                                            modifier = Modifier.size(13.dp)
                                        )
                                    }
                                    Text(
                                        text = pl.name,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onBackground,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                }
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = if (count == 1) "1 song" else "$count songs",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = extras.secondaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    LibraryFilter.ALBUMS -> {
                        gridItems(
                            items = savedAlbums,
                            key = { "galb_${it.albumUrl}" },
                            contentType = { "album_grid_card" }
                        ) { album ->
                            val summary = PlaylistSummary(
                                id = "album_${album.albumUrl.hashCode()}",
                                title = album.title,
                                subtitle = album.subtitle.ifBlank { "Saved album" },
                                artworkUrl = album.artworkUrl,
                                url = album.albumUrl,
                                trackCount = album.trackCount,
                                isLocal = false,
                                isPinned = album.isPinned,
                                isAlbum = true
                            )
                            var menuOpen by remember { mutableStateOf(false) }
                            val albumInteraction = remember { MutableInteractionSource() }

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .wrapContentHeight()
                                    .pressScale(albumInteraction, pressedScale = 0.96f)
                                    .clickable(
                                        interactionSource = albumInteraction,
                                        indication = androidx.compose.material3.ripple()
                                    ) { onOpenPlaylist(summary) }
                                    .padding(bottom = 6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(1f)
                                ) {
                                    CadenceArtworkImage(
                                        url = album.artworkUrl,
                                        contentDescription = album.title,
                                        modifier = Modifier.fillMaxSize(),
                                        shape = RoundedCornerShape(14.dp),
                                        iconSize = 38.dp,
                                        kind = ArtworkKind.SQUARE
                                    )
                                    Box(modifier = Modifier.align(Alignment.TopEnd)) {
                                        IconButton(
                                            onClick = { menuOpen = true },
                                            modifier = Modifier.testTag("album_more_${album.albumUrl.hashCode()}")
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(30.dp)
                                                    .clip(CircleShape)
                                                    .background(Color.Black.copy(alpha = 0.45f)),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.MoreVert,
                                                    contentDescription = "Album options",
                                                    tint = Color.White,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                        DropdownMenu(
                                            expanded = menuOpen,
                                            onDismissRequest = { menuOpen = false }
                                        ) {
                                            DropdownMenuItem(
                                                text = { Text(if (album.isPinned) "Unpin Album" else "Pin to Top") },
                                                leadingIcon = {
                                                    Icon(
                                                        Icons.Rounded.PushPin,
                                                        contentDescription = null,
                                                        tint = if (album.isPinned) extras.accent else MaterialTheme.colorScheme.onSurface
                                                    )
                                                },
                                                onClick = {
                                                    menuOpen = false
                                                    onTogglePinAlbum(album.albumUrl, album.isPinned)
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Remove from Library", color = extras.accent) },
                                                leadingIcon = {
                                                    Icon(
                                                        Icons.Rounded.DeleteOutline,
                                                        contentDescription = null,
                                                        tint = extras.accent
                                                    )
                                                },
                                                onClick = {
                                                    menuOpen = false
                                                    onRemoveSavedAlbum(album.albumUrl)
                                                }
                                            )
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    if (album.isPinned) {
                                        Icon(
                                            imageVector = Icons.Rounded.PushPin,
                                            contentDescription = "Pinned album",
                                            tint = extras.accent,
                                            modifier = Modifier.size(13.dp)
                                        )
                                    }
                                    Text(
                                        text = album.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onBackground,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                }
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = buildString {
                                        append(album.subtitle.ifBlank { "Album" })
                                        if (album.trackCount > 0) {
                                            append(" · ")
                                            append(if (album.trackCount == 1) "1 song" else "${album.trackCount} songs")
                                        }
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = extras.secondaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    LibraryFilter.ARTISTS -> {
                        gridItems(
                            items = savedArtists,
                            key = { "gart_${it.artistKey}" },
                            contentType = { "artist_grid_card" }
                        ) { artist ->
                            var menuOpen by remember { mutableStateOf(false) }
                            val artistInteraction = remember { MutableInteractionSource() }

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .wrapContentHeight()
                                    .pressScale(artistInteraction, pressedScale = 0.96f)
                                    .clickable(
                                        interactionSource = artistInteraction,
                                        indication = androidx.compose.material3.ripple()
                                    ) { onOpenSavedArtist(artist) }
                                    .padding(top = 4.dp, bottom = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(0.88f)
                                        .aspectRatio(1f)
                                ) {
                                    if (artist.avatarUrl.isNotBlank()) {
                                        CadenceArtworkImage(
                                            url = artist.avatarUrl,
                                            contentDescription = artist.name,
                                            modifier = Modifier.fillMaxSize(),
                                            shape = CircleShape,
                                            iconSize = 36.dp,
                                            kind = ArtworkKind.AVATAR
                                        )
                                    } else {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .clip(CircleShape)
                                                .background(extras.elevatedSurface),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                Icons.Rounded.Person,
                                                contentDescription = null,
                                                tint = extras.accent,
                                                modifier = Modifier.size(40.dp)
                                            )
                                        }
                                    }
                                    Box(modifier = Modifier.align(Alignment.TopEnd)) {
                                        IconButton(
                                            onClick = { menuOpen = true },
                                            modifier = Modifier.testTag("saved_artist_more_${artist.artistKey}")
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(28.dp)
                                                    .clip(CircleShape)
                                                    .background(Color.Black.copy(alpha = 0.45f)),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.MoreVert,
                                                    contentDescription = "Artist options",
                                                    tint = Color.White,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }
                                        DropdownMenu(
                                            expanded = menuOpen,
                                            onDismissRequest = { menuOpen = false }
                                        ) {
                                            DropdownMenuItem(
                                                text = { Text("Remove from Library", color = extras.accent) },
                                                leadingIcon = {
                                                    Icon(
                                                        Icons.Rounded.DeleteOutline,
                                                        contentDescription = null,
                                                        tint = extras.accent
                                                    )
                                                },
                                                onClick = {
                                                    menuOpen = false
                                                    onRemoveSavedArtist(artist.artistKey)
                                                }
                                            )
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = artist.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onBackground,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = artist.subscriberText.ifBlank { "Saved artist" },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = extras.secondaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }

                    else -> {}
                }
            }
        } else {
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(top = 8.dp, bottom = bottomContentPadding)
    ) {
        item(contentType = "header") {
            headerBar(
                Modifier.graphicsLayer {
                    alpha = (1f - collapseFraction * 1.15f).coerceIn(0f, 1f)
                    translationY = -collapseFraction * 12f
                }
            )
        }

        when (activeFilter) {
            LibraryFilter.NONE -> {
                item(contentType = "menu") {
                    val completedCount = remember(downloads) {
                        downloads.count { it.status == DownloadStatus.COMPLETED.name }
                    }
                    Column(modifier = Modifier.padding(top = 8.dp)) {
                        LibraryMenuRow("Playlists", Icons.AutoMirrored.Rounded.QueueMusic, playlists.size) {
                            onSelectFilter(LibraryFilter.PLAYLISTS)
                        }
                        LibraryMenuRow("Albums", Icons.Rounded.Album, savedAlbums.size) {
                            onSelectFilter(LibraryFilter.ALBUMS)
                        }
                        LibraryMenuRow("Artists", Icons.Rounded.Person, savedArtists.size) {
                            onSelectFilter(LibraryFilter.ARTISTS)
                        }
                        LibraryMenuRow("Downloaded", Icons.Rounded.DownloadDone, completedCount) {
                            onSelectFilter(LibraryFilter.DOWNLOADED)
                        }
                        LibraryMenuRow("Favorites", Icons.Rounded.Star, favorites.size) {
                            onSelectFilter(LibraryFilter.FAVORITES)
                        }
                        LibraryMenuRow("History", Icons.Rounded.History, recentHistory.size, showDivider = false) {
                            onSelectFilter(LibraryFilter.HISTORY)
                        }
                    }
                }

                item {
                    Spacer(modifier = Modifier.height(24.dp))
                    SectionHeader(
                        title = "Pinned",
                        actionLabel = null,
                        onActionClick = null
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                }

                val pinnedItems: List<PinnedLibraryItem> =
                    playlists.filter { it.isPinned }.map { PinnedLibraryItem.PinnedPlaylist(it) } +
                        savedAlbums.filter { it.isPinned }.map { PinnedLibraryItem.PinnedAlbum(it) }

                if (pinnedItems.isEmpty()) {
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PushPin,
                                contentDescription = null,
                                tint = extras.tertiaryText,
                                modifier = Modifier.size(40.dp)
                            )
                            Text(
                                text = "Nothing pinned yet",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Text(
                                text = "Pin your favorite playlists or saved albums to keep them right here.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = extras.secondaryText
                            )
                        }
                    }
                } else {
                    val chunked = pinnedItems.chunked(2)
                    items(chunked.size) { rowIdx ->
                        val pair = chunked[rowIdx]
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            pair.forEach { pinned ->
                                when (pinned) {
                                    is PinnedLibraryItem.PinnedPlaylist -> {
                                        val pl = pinned.entity
                                        val count = playlistTrackCounts[pl.id] ?: 0
                                        val previews = playlistPreviews[pl.id].orEmpty()
                                        val theme = PlaylistWallTheme.fromKey(pl.coverTheme)
                                        val summary = PlaylistSummary(
                                            id = "local_${pl.id}",
                                            title = pl.name,
                                            subtitle = pl.description.ifBlank { "Personal playlist" },
                                            artworkUrl = pl.coverUrl,
                                            url = "local://playlist/${pl.id}",
                                            trackCount = count,
                                            isLocal = true,
                                            localPlaylistId = pl.id,
                                            isPinned = true,
                                            sortOrder = pl.sortOrder,
                                            coverTheme = pl.coverTheme,
                                            previewArtworkUrls = previews
                                        )
                                        Column(
                                            modifier = Modifier
                                                .weight(1f)
                                                .wrapContentHeight()
                                                .clickable { onOpenPlaylist(summary) }
                                                .padding(bottom = 6.dp)
                                        ) {
                                            SinglePlaylistCover(
                                                coverUrl = pl.coverUrl,
                                                firstTrackArtworkUrl = previews.firstOrNull().orEmpty(),
                                                coverTheme = theme,
                                                contentDescription = pl.name,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .aspectRatio(1f),
                                                shape = RoundedCornerShape(14.dp),
                                                iconSize = 38.dp
                                            )
                                            Spacer(modifier = Modifier.height(6.dp))
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.PushPin,
                                                    contentDescription = "Pinned",
                                                    tint = extras.accent,
                                                    modifier = Modifier.size(13.dp)
                                                )
                                                Text(
                                                    text = pl.name,
                                                    style = MaterialTheme.typography.titleMedium,
                                                    color = MaterialTheme.colorScheme.onBackground,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f, fill = false)
                                                )
                                            }
                                            Spacer(modifier = Modifier.height(2.dp))
                                            Text(
                                                text = if (count == 1) "1 song" else "$count songs",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = extras.secondaryText,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }

                                    is PinnedLibraryItem.PinnedAlbum -> {
                                        val album = pinned.entity
                                        val summary = PlaylistSummary(
                                            id = "album_${album.albumUrl.hashCode()}",
                                            title = album.title,
                                            subtitle = album.subtitle.ifBlank { "Saved album" },
                                            artworkUrl = album.artworkUrl,
                                            url = album.albumUrl,
                                            trackCount = album.trackCount,
                                            isLocal = false,
                                            isPinned = true,
                                            isAlbum = true
                                        )
                                        Column(
                                            modifier = Modifier
                                                .weight(1f)
                                                .wrapContentHeight()
                                                .clickable { onOpenPlaylist(summary) }
                                                .padding(bottom = 6.dp)
                                        ) {
                                            ArtworkImage(
                                                url = album.artworkUrl,
                                                contentDescription = album.title,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .aspectRatio(1f),
                                                shape = RoundedCornerShape(14.dp),
                                                iconSize = 38.dp
                                            )
                                            Spacer(modifier = Modifier.height(6.dp))
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.PushPin,
                                                    contentDescription = "Pinned album",
                                                    tint = extras.accent,
                                                    modifier = Modifier.size(13.dp)
                                                )
                                                Text(
                                                    text = album.title,
                                                    style = MaterialTheme.typography.titleMedium,
                                                    color = MaterialTheme.colorScheme.onBackground,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f, fill = false)
                                                )
                                            }
                                            Spacer(modifier = Modifier.height(2.dp))
                                            Text(
                                                text = buildString {
                                                    append("Album")
                                                    if (album.trackCount > 0) {
                                                        append(" · ")
                                                        append(if (album.trackCount == 1) "1 song" else "${album.trackCount} songs")
                                                    }
                                                },
                                                style = MaterialTheme.typography.labelMedium,
                                                color = extras.secondaryText,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                            if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }

            LibraryFilter.PLAYLISTS -> {
                if (playlists.isEmpty()) {
                    item {
                        EmptyFilterState("No playlists yet", "Tap + above to create your first playlist.")
                    }
                } else {
                    // Sort control bar
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${playlists.size} playlists",
                                style = MaterialTheme.typography.labelMedium,
                                color = extras.secondaryText
                            )
                            Box {
                                FilterChip(
                                    selected = true,
                                    onClick = { showSortMenu = true },
                                    label = { Text(playlistListSort.label, fontWeight = FontWeight.SemiBold) },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Rounded.Sort,
                                            contentDescription = "Sort playlists",
                                            modifier = Modifier.size(16.dp)
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = extras.elevatedSurface,
                                        selectedLabelColor = extras.accent,
                                        selectedLeadingIconColor = extras.accent
                                    ),
                                    border = null,
                                    modifier = Modifier.testTag("playlists_sort_button")
                                )
                                DropdownMenu(
                                    expanded = showSortMenu,
                                    onDismissRequest = { showSortMenu = false }
                                ) {
                                    PlaylistListSort.entries.forEach { option ->
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = option.label,
                                                    color = if (option == playlistListSort) extras.accent else MaterialTheme.colorScheme.onSurface,
                                                    fontWeight = if (option == playlistListSort) FontWeight.Bold else FontWeight.Normal
                                                )
                                            },
                                            onClick = {
                                                showSortMenu = false
                                                onSelectPlaylistSort(option)
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    val sortedPlaylists = when (playlistListSort) {
                        PlaylistListSort.PINNED_RECENT -> playlists.sortedWith(
                            compareByDescending<PlaylistEntity> { it.isPinned }.thenByDescending { it.updatedAt }
                        )
                        PlaylistListSort.NAME_ASC -> playlists.sortedWith(
                            compareByDescending<PlaylistEntity> { it.isPinned }.thenBy { it.name.lowercase() }
                        )
                        PlaylistListSort.NAME_DESC -> playlists.sortedWith(
                            compareByDescending<PlaylistEntity> { it.isPinned }.thenByDescending { it.name.lowercase() }
                        )
                        PlaylistListSort.MOST_SONGS -> playlists.sortedWith(
                            compareByDescending<PlaylistEntity> { it.isPinned }
                                .thenByDescending { playlistTrackCounts[it.id] ?: 0 }
                        )
                        PlaylistListSort.OLDEST -> playlists.sortedWith(
                            compareByDescending<PlaylistEntity> { it.isPinned }.thenBy { it.createdAt }
                        )
                    }

                    itemsIndexed(sortedPlaylists, key = { _, p -> "pl_${p.id}" }) { _, pl ->
                        val count = playlistTrackCounts[pl.id] ?: 0
                        val subtitle = buildString {
                            if (pl.isPinned) append("Pinned · ")
                            append(if (count == 1) "1 song" else "$count songs")
                        }
                        val previews = playlistPreviews[pl.id].orEmpty()
                        val theme = PlaylistWallTheme.fromKey(pl.coverTheme)
                        val summary = PlaylistSummary(
                            id = "local_${pl.id}",
                            title = pl.name,
                            subtitle = pl.description.ifBlank { "Personal playlist" },
                            artworkUrl = pl.coverUrl,
                            url = "local://playlist/${pl.id}",
                            trackCount = count,
                            isLocal = true,
                            localPlaylistId = pl.id,
                            isPinned = pl.isPinned,
                            sortOrder = pl.sortOrder,
                            coverTheme = pl.coverTheme,
                            previewArtworkUrls = previews
                        )
                        var menuOpen by remember { mutableStateOf(false) }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 64.dp)
                                .clickable { onOpenPlaylist(summary) }
                                .padding(start = 20.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SinglePlaylistCover(
                                coverUrl = pl.coverUrl,
                                firstTrackArtworkUrl = previews.firstOrNull().orEmpty(),
                                coverTheme = theme,
                                contentDescription = pl.name,
                                modifier = Modifier.size(56.dp),
                                shape = RoundedCornerShape(10.dp),
                                iconSize = 24.dp
                            )
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    if (pl.isPinned) {
                                        Icon(
                                            imageVector = Icons.Rounded.PushPin,
                                            contentDescription = "Pinned playlist",
                                            tint = extras.accent,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                    Text(
                                        text = pl.name,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onBackground,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                }
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = extras.secondaryText
                                )
                            }
                            Box {
                                IconButton(
                                    onClick = { menuOpen = true },
                                    modifier = Modifier.testTag("playlist_more_${pl.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.MoreVert,
                                        contentDescription = "Playlist options",
                                        tint = extras.secondaryText
                                    )
                                }
                                DropdownMenu(
                                    expanded = menuOpen,
                                    onDismissRequest = { menuOpen = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text(if (pl.isPinned) "Unpin Playlist" else "Pin to Top") },
                                        leadingIcon = {
                                            Icon(
                                                Icons.Rounded.PushPin,
                                                contentDescription = null,
                                                tint = if (pl.isPinned) extras.accent else MaterialTheme.colorScheme.onSurface
                                            )
                                        },
                                        onClick = {
                                            menuOpen = false
                                            onTogglePinPlaylist(pl.id, pl.isPinned)
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Edit / Rename") },
                                        leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                                        onClick = {
                                            menuOpen = false
                                            playlistToRename = pl
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Delete Playlist", color = extras.accent) },
                                        leadingIcon = {
                                            Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = extras.accent)
                                        },
                                        onClick = {
                                            menuOpen = false
                                            playlistToDelete = pl
                                        }
                                    )
                                }
                            }
                        }
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 90.dp, end = 20.dp),
                            thickness = 0.5.dp,
                            color = extras.hairline
                        )
                    }
                }
            }

            LibraryFilter.ALBUMS -> {
                if (savedAlbums.isEmpty()) {
                    item {
                        EmptyFilterState(
                            "No saved albums yet",
                            "Open any album and tap Save Album to keep it in your library."
                        )
                    }
                } else {
                    itemsIndexed(savedAlbums, key = { _, a -> "alb_${a.albumUrl}" }) { _, album ->
                        val summary = PlaylistSummary(
                            id = "album_${album.albumUrl.hashCode()}",
                            title = album.title,
                            subtitle = album.subtitle.ifBlank { "Saved album" },
                            artworkUrl = album.artworkUrl,
                            url = album.albumUrl,
                            trackCount = album.trackCount,
                            isLocal = false,
                            isPinned = album.isPinned,
                            isAlbum = true
                        )
                        var menuOpen by remember { mutableStateOf(false) }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 64.dp)
                                .clickable { onOpenPlaylist(summary) }
                                .padding(start = 20.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ArtworkImage(
                                url = album.artworkUrl,
                                contentDescription = album.title,
                                modifier = Modifier.size(56.dp),
                                shape = RoundedCornerShape(10.dp),
                                iconSize = 24.dp
                            )
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    if (album.isPinned) {
                                        Icon(
                                            imageVector = Icons.Rounded.PushPin,
                                            contentDescription = "Pinned album",
                                            tint = extras.accent,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                    Text(
                                        text = album.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onBackground,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                }
                                Text(
                                    text = buildString {
                                        if (album.isPinned) append("Pinned · ")
                                        val sub = album.subtitle.ifBlank { "Album" }
                                        append(sub)
                                        if (album.trackCount > 0) {
                                            append(" · ")
                                            append(if (album.trackCount == 1) "1 song" else "${album.trackCount} songs")
                                        }
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = extras.secondaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Box {
                                IconButton(
                                    onClick = { menuOpen = true },
                                    modifier = Modifier.testTag("album_more_${album.albumUrl.hashCode()}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.MoreVert,
                                        contentDescription = "Album options",
                                        tint = extras.secondaryText
                                    )
                                }
                                DropdownMenu(
                                    expanded = menuOpen,
                                    onDismissRequest = { menuOpen = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text(if (album.isPinned) "Unpin Album" else "Pin to Top") },
                                        leadingIcon = {
                                            Icon(
                                                Icons.Rounded.PushPin,
                                                contentDescription = null,
                                                tint = if (album.isPinned) extras.accent else MaterialTheme.colorScheme.onSurface
                                            )
                                        },
                                        onClick = {
                                            menuOpen = false
                                            onTogglePinAlbum(album.albumUrl, album.isPinned)
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Remove from Library", color = extras.accent) },
                                        leadingIcon = {
                                            Icon(
                                                Icons.Rounded.DeleteOutline,
                                                contentDescription = null,
                                                tint = extras.accent
                                            )
                                        },
                                        onClick = {
                                            menuOpen = false
                                            onRemoveSavedAlbum(album.albumUrl)
                                        }
                                    )
                                }
                            }
                        }
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 90.dp, end = 20.dp),
                            thickness = 0.5.dp,
                            color = extras.hairline
                        )
                    }
                }
            }

            LibraryFilter.ARTISTS -> {
                if (savedArtists.isEmpty()) {
                    item {
                        EmptyFilterState(
                            "No saved artists yet",
                            "Open any artist page and tap Save Artist to add them here."
                        )
                    }
                } else {
                    itemsIndexed(savedArtists, key = { _, a -> "sart_${a.artistKey}" }) { _, artist ->
                        var menuOpen by remember { mutableStateOf(false) }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 64.dp)
                                .clickable { onOpenSavedArtist(artist) }
                                .padding(start = 20.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (artist.avatarUrl.isNotBlank()) {
                                CadenceArtworkImage(
                                    url = artist.avatarUrl,
                                    contentDescription = artist.name,
                                    modifier = Modifier.size(48.dp),
                                    shape = CircleShape,
                                    iconSize = 22.dp,
                                    kind = ArtworkKind.AVATAR
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .background(extras.elevatedSurface),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Rounded.Person, contentDescription = null, tint = extras.accent)
                                }
                            }
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = artist.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onBackground,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = artist.subscriberText.ifBlank { "Saved artist" },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = extras.secondaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Box {
                                IconButton(
                                    onClick = { menuOpen = true },
                                    modifier = Modifier.testTag("saved_artist_more_${artist.artistKey}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.MoreVert,
                                        contentDescription = "Artist options",
                                        tint = extras.secondaryText
                                    )
                                }
                                DropdownMenu(
                                    expanded = menuOpen,
                                    onDismissRequest = { menuOpen = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("Remove from Library", color = extras.accent) },
                                        leadingIcon = {
                                            Icon(
                                                Icons.Rounded.DeleteOutline,
                                                contentDescription = null,
                                                tint = extras.accent
                                            )
                                        },
                                        onClick = {
                                            menuOpen = false
                                            onRemoveSavedArtist(artist.artistKey)
                                        }
                                    )
                                }
                            }
                        }
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 82.dp, end = 20.dp),
                            thickness = 0.5.dp,
                            color = extras.hairline
                        )
                    }
                }
            }

            LibraryFilter.DOWNLOADED -> {
                if (downloads.isEmpty()) {
                    item(contentType = "empty") {
                        EmptyFilterState(
                            "No offline downloads yet",
                            "Save songs, playlists, or albums for instant zero-data playback."
                        )
                    }
                } else {
                    val completedItems = downloads.filter { it.status == DownloadStatus.COMPLETED.name }
                    val activeOrFailed = downloads.filter { it.status != DownloadStatus.COMPLETED.name }
                    val groupedCollections = completedItems
                        .filter { it.collectionId.isNotBlank() && it.collectionTitle.isNotBlank() }
                        .groupBy { it.collectionId }

                    item(contentType = "storage_summary") {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 8.dp),
                            shape = RoundedCornerShape(14.dp),
                            color = extras.elevatedSurface
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column {
                                    Text(
                                        text = "${completedItems.size} songs offline",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Using ${AudioFormatHelper.formatBytes(totalDownloadBytes)} on device",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = extras.secondaryText
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Rounded.DownloadDone,
                                    contentDescription = null,
                                    tint = extras.accent,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                        }
                    }

                    if (activeOrFailed.isNotEmpty()) {
                        val hasPaused = activeOrFailed.any { DownloadStatus.fromName(it.status) == DownloadStatus.PAUSED }
                        item(contentType = "section_header") {
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(end = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                SectionHeader(
                                    title = if (hasPaused) "In Progress / Paused" else "In Progress / Failed",
                                    modifier = Modifier.weight(1f)
                                )
                                if (hasPaused) {
                                    TextButton(
                                        onClick = {
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onResumeAllDownloads()
                                        },
                                        modifier = Modifier.testTag("downloads_resume_all_button")
                                    ) {
                                        Text(
                                            text = "Resume All",
                                            color = extras.accent,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                        }
                        itemsIndexed(activeOrFailed, key = { _, d -> "dl_act_${d.trackId}" }, contentType = { _, _ -> "dl_row" }) { _, dl ->
                            val status = DownloadStatus.fromName(dl.status)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                ArtworkImage(
                                    url = dl.localArtworkPath.ifBlank { dl.artworkUrl },
                                    contentDescription = dl.title,
                                    modifier = Modifier.size(48.dp),
                                    shape = RoundedCornerShape(8.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = dl.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val telemetry = downloadTelemetry[dl.trackId]
                                    val liveRate = if (status == DownloadStatus.DOWNLOADING && telemetry != null) {
                                        formatDownloadRateAndEta(
                                            downloadedBytes = telemetry.downloadedBytes,
                                            totalBytes = telemetry.totalBytes,
                                            speedBytesPerSec = telemetry.speedBytesPerSec,
                                            etaSeconds = telemetry.etaSeconds
                                        )
                                    } else {
                                        ""
                                    }
                                    Text(
                                        text = when (status) {
                                            DownloadStatus.QUEUED -> "Queued…"
                                            DownloadStatus.DOWNLOADING -> {
                                                val pct = telemetry?.progressPercent ?: dl.progress
                                                if (liveRate.isNotBlank()) "Downloading $pct% · $liveRate" else "Downloading $pct%"
                                            }
                                            DownloadStatus.PAUSED -> "Paused · Tap to resume"
                                            DownloadStatus.FAILED -> "Failed · Tap retry"
                                            DownloadStatus.COMPLETED -> "Downloaded"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (status == DownloadStatus.FAILED) extras.accent else extras.secondaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                when (status) {
                                    DownloadStatus.PAUSED -> {
                                        IconButton(
                                            onClick = {
                                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                onResumeDownload(dl.trackId)
                                            },
                                            modifier = Modifier.testTag("download_resume_${dl.trackId}")
                                        ) {
                                            Icon(Icons.Rounded.PlayArrow, contentDescription = "Resume download", tint = extras.accent)
                                        }
                                        IconButton(onClick = { onCancelDownload(dl.trackId) }) {
                                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Remove paused download", tint = extras.secondaryText)
                                        }
                                    }
                                    DownloadStatus.FAILED -> {
                                        IconButton(onClick = { onRetryDownload(dl.trackId) }) {
                                            Icon(Icons.Rounded.Refresh, contentDescription = "Retry download", tint = extras.accent)
                                        }
                                        IconButton(onClick = { onDeleteDownload(dl.trackId) }) {
                                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Remove failed download", tint = extras.secondaryText)
                                        }
                                    }
                                    else -> {
                                        CircularProgressIndicator(
                                            progress = { dl.progress.coerceIn(0, 100) / 100f },
                                            modifier = Modifier.size(20.dp),
                                            color = extras.accent,
                                            strokeWidth = 2.dp
                                        )
                                        IconButton(onClick = { onCancelDownload(dl.trackId) }) {
                                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Cancel download", tint = extras.secondaryText)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (groupedCollections.isNotEmpty()) {
                        item(contentType = "section_header") {
                            Spacer(modifier = Modifier.height(12.dp))
                            SectionHeader(title = "Albums & Playlists")
                            Spacer(modifier = Modifier.height(6.dp))
                        }
                        if (collectionViewMode == CollectionViewMode.GRID) {
                            val pairs = groupedCollections.entries.toList().chunked(2)
                            itemsIndexed(
                                items = pairs,
                                key = { idx, pair -> "dl_col_row_${idx}_${pair.first().key}" },
                                contentType = { _, _ -> "dl_collection_grid_row" }
                            ) { _, pair ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 7.dp),
                                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    pair.forEach { (colId, entries) ->
                                        val first = entries.first()
                                        val colBytes = entries.sumOf { it.fileSizeBytes }
                                        Column(
                                            modifier = Modifier
                                                .weight(1f)
                                                .wrapContentHeight()
                                                .clickable {
                                                    onOpenDownloadedCollection(colId, first.collectionTitle)
                                                }
                                                .padding(bottom = 6.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .aspectRatio(1f)
                                            ) {
                                                SinglePlaylistCover(
                                                    coverUrl = first.localArtworkPath.ifBlank { first.artworkUrl },
                                                    contentDescription = first.collectionTitle,
                                                    modifier = Modifier.fillMaxSize(),
                                                    shape = RoundedCornerShape(14.dp),
                                                    iconSize = 36.dp
                                                )
                                                IconButton(
                                                    onClick = { onDeleteCollectionDownloads(colId) },
                                                    modifier = Modifier.align(Alignment.TopEnd)
                                                ) {
                                                    Box(
                                                        modifier = Modifier
                                                            .size(30.dp)
                                                            .clip(CircleShape)
                                                            .background(Color.Black.copy(alpha = 0.45f)),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Icon(
                                                            Icons.Rounded.DeleteOutline,
                                                            contentDescription = "Remove collection downloads",
                                                            tint = Color.White,
                                                            modifier = Modifier.size(16.dp)
                                                        )
                                                    }
                                                }
                                            }
                                            Spacer(modifier = Modifier.height(6.dp))
                                            Text(
                                                text = first.collectionTitle,
                                                style = MaterialTheme.typography.titleMedium,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Spacer(modifier = Modifier.height(2.dp))
                                            Text(
                                                text = "${entries.size} songs · ${AudioFormatHelper.formatBytes(colBytes)}",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = extras.secondaryText,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        } else {
                            groupedCollections.entries.forEach { (colId, entries) ->
                                item(key = "dl_col_$colId", contentType = "dl_collection") {
                                    val first = entries.first()
                                    val colBytes = entries.sumOf { it.fileSizeBytes }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 64.dp)
                                            .clickable {
                                                onOpenDownloadedCollection(colId, first.collectionTitle)
                                            }
                                            .padding(start = 20.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        SinglePlaylistCover(
                                            coverUrl = first.localArtworkPath.ifBlank { first.artworkUrl },
                                            contentDescription = first.collectionTitle,
                                            modifier = Modifier.size(52.dp),
                                            shape = RoundedCornerShape(10.dp),
                                            iconSize = 22.dp
                                        )
                                        Spacer(modifier = Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = first.collectionTitle,
                                                style = MaterialTheme.typography.titleMedium,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "${entries.size} songs · ${AudioFormatHelper.formatBytes(colBytes)}",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = extras.secondaryText,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        IconButton(onClick = { onDeleteCollectionDownloads(colId) }) {
                                            Icon(
                                                Icons.Rounded.DeleteOutline,
                                                contentDescription = "Remove collection downloads",
                                                tint = extras.secondaryText
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (completedItems.isNotEmpty()) {
                        val offlineTracks = completedItems.map { e ->
                            Track(
                                id = e.trackId,
                                title = e.title,
                                artist = e.artist,
                                artworkUrl = e.localArtworkPath.ifBlank { e.artworkUrl },
                                durationMs = e.durationMs,
                                streamPageUrl = e.streamPageUrl,
                                album = e.album,
                                qualityLabel = AudioFormatHelper.formatExistingLabel(e.formatLabel)
                            )
                        }
                        item(contentType = "section_header") {
                            Spacer(modifier = Modifier.height(12.dp))
                            SectionHeader(title = "Songs")
                        }
                        itemsIndexed(offlineTracks, key = { _, t -> "dl_${t.id}" }, contentType = { _, _ -> "track_row" }) { idx, track ->
                            val entity = completedItems[idx]
                            val metaLabel = buildString {
                                val fmt = AudioFormatHelper.formatExistingLabel(entity.formatLabel)
                                if (fmt.isNotBlank()) append("$fmt · ")
                                append(AudioFormatHelper.formatBytes(entity.fileSizeBytes))
                            }
                            Column {
                                TrackRowItem(
                                    track = track,
                                    isCurrent = track.id == currentTrackId,
                                    isFavorite = track.id in favoriteIds,
                                    onClick = { onPlayTracks(offlineTracks, idx, "library_downloads") },
                                    onPlayNext = { onPlayNext(track) },
                                    onAddToQueue = { onAddToQueue(track) },
                                    onToggleFavorite = { onToggleFavorite(track) },
                                    onAddToPlaylist = { onAddToPlaylist(track) },
                                    onDislike = { onDislike(track) },
                                    onOpenArtist = { onOpenArtistByName(track.artist) },
                                    downloadState = entity,
                                    onDeleteDownload = { onDeleteDownload(track.id) },
                                    showDivider = false
                                )
                                Text(
                                    text = metaLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = extras.tertiaryText,
                                    modifier = Modifier.padding(start = 74.dp, bottom = 6.dp)
                                )
                                HorizontalDivider(
                                    modifier = Modifier.padding(start = 74.dp, end = 16.dp),
                                    thickness = 0.5.dp,
                                    color = extras.hairline
                                )
                            }
                        }
                    }
                }
            }

            LibraryFilter.FAVORITES -> {
                if (favorites.isEmpty()) {
                    item(contentType = "empty") { EmptyFilterState("No favorites yet", "Tap the star icon on any song to save it here.") }
                } else {
                    itemsIndexed(favorites, key = { _, t -> "fav_${t.id}" }, contentType = { _, _ -> "track_row" }) { idx, track ->
                        TrackRowItem(
                            track = track,
                            isCurrent = track.id == currentTrackId,
                            isFavorite = true,
                            onClick = { onPlayTracks(favorites, idx, "library_favorites") },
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
            }

            LibraryFilter.HISTORY -> {
                val historyTracks = recentHistory.map {
                    Track(
                        id = it.trackId,
                        title = it.title,
                        artist = it.artist,
                        artworkUrl = it.artworkUrl,
                        durationMs = it.durationMs,
                        streamPageUrl = it.streamPageUrl
                    )
                }
                if (historyTracks.isEmpty()) {
                    item(contentType = "empty") { EmptyFilterState("No listening history", "Your recent plays will show up here.") }
                } else {
                    itemsIndexed(historyTracks, key = { idx, t -> "hist_${idx}_${t.id}" }, contentType = { _, _ -> "track_row" }) { idx, track ->
                        TrackRowItem(
                            track = track,
                            isCurrent = track.id == currentTrackId,
                            isFavorite = track.id in favoriteIds,
                            onClick = { onPlayTracks(historyTracks, idx, "library_history") },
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
            }
        }
    }
    }
    }
    }
}

@Composable
private fun LibraryMenuRow(
    title: String,
    icon: ImageVector,
    count: Int,
    showDivider: Boolean = true,
    onClick: () -> Unit
) {
    val extras = LocalCadenceColors.current
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = extras.accent,
                modifier = Modifier.size(24.dp)
            )
            Spacer(modifier = Modifier.width(14.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.weight(1f)
            )
            if (count > 0) {
                Text(
                    text = count.toString(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = extras.secondaryText,
                    modifier = Modifier.padding(end = 4.dp)
                )
            }
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = extras.tertiaryText
            )
        }
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = 58.dp, end = 20.dp),
                thickness = 0.5.dp,
                color = extras.hairline
            )
        }
    }
}

@Composable
private fun EmptyFilterState(title: String, subtitle: String) {
    val extras = LocalCadenceColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = Icons.Rounded.MusicNote,
            contentDescription = null,
            tint = extras.tertiaryText,
            modifier = Modifier.size(40.dp)
        )
        Text(text = title, style = MaterialTheme.typography.titleMedium)
        Text(text = subtitle, style = MaterialTheme.typography.bodyMedium, color = extras.secondaryText)
    }
}
