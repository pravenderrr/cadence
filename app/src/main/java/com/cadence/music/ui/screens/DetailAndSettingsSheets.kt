package com.cadence.music.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.LibraryAdd
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Sort
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cadence.music.config.AppConfig
import com.cadence.music.data.local.DownloadEntity
import com.cadence.music.data.local.PlaylistEntity
import com.cadence.music.data.local.UserPreferences
import com.cadence.music.data.model.ArtistDetailState
import com.cadence.music.data.model.AudioQualityPreset
import com.cadence.music.data.model.DownloadStatus
import com.cadence.music.data.model.PlaylistDetailState
import com.cadence.music.data.model.PlaylistSummary
import com.cadence.music.data.model.PlaylistTrackSort
import com.cadence.music.data.model.PlaylistWallTheme
import com.cadence.music.data.model.Track
import com.cadence.music.ui.components.ArtworkImage
import com.cadence.music.ui.components.BulkAddToPlaylistSheet
import com.cadence.music.ui.components.BulkOrganizeActionBar
import com.cadence.music.ui.components.CadenceArtworkImage
import com.cadence.music.ui.components.ClearHistoryConfirmDialog
import com.cadence.music.ui.components.ListShimmerSkeleton
import com.cadence.music.ui.components.OfflineBanner
import com.cadence.music.ui.components.RenamePlaylistDialog
import com.cadence.music.ui.components.SinglePlaylistCover
import com.cadence.music.ui.components.TrackRowItem
import com.cadence.music.ui.components.formatTime
import com.cadence.music.ui.theme.LocalCadenceColors
import com.cadence.music.ui.theme.MotionTokens
import com.cadence.music.ui.theme.pressScale
import com.cadence.music.ui.theme.rememberIsReducedMotion
import com.cadence.music.util.ArtworkKind
import com.cadence.music.util.AudioFormatHelper
import com.cadence.music.util.PaletteCache
import com.cadence.music.util.PlaylistBulkOrganize

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArtistDetailScreen(
    state: ArtistDetailState,
    currentTrackId: String?,
    favoriteIds: Set<String>,
    isSaved: Boolean,
    onToggleSaveArtist: () -> Unit,
    onBack: () -> Unit,
    onPlayTracks: (List<Track>, Int, String) -> Unit,
    onPlayNext: (Track) -> Unit,
    onAddToQueue: (Track) -> Unit,
    onToggleFavorite: (Track) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
    onDislike: (Track) -> Unit,
    downloadMap: Map<String, DownloadEntity> = emptyMap(),
    isRefreshing: Boolean = false,
    onRefresh: () -> Unit = {},
    onDownloadTrack: (Track) -> Unit = {},
    onCancelDownload: (String) -> Unit = {},
    onRetryDownload: (String) -> Unit = {},
    onDeleteDownload: (String) -> Unit = {}
) {
    val extras = LocalCadenceColors.current
    val ptrState = rememberPullToRefreshState()
    BackHandler(onBack = onBack)

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        state = ptrState,
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = ptrState,
                isRefreshing = isRefreshing,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .windowInsetsPadding(WindowInsets.statusBars),
                containerColor = extras.elevatedSurface,
                color = extras.accent
            )
        }
    ) {
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .pointerInput(Unit) {
                detectTapGestures {}
            },
        contentPadding = PaddingValues(bottom = 120.dp + navBarBottom)
    ) {
        item(contentType = "artist_header") {
            val hasBanner = state.artist.bannerUrl.isNotBlank()
            val heroUrl = if (hasBanner) state.artist.bannerUrl else state.artist.avatarUrl
            val heroKind = if (hasBanner) ArtworkKind.BANNER else ArtworkKind.AVATAR
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(280.dp)
            ) {
                CadenceArtworkImage(
                    url = heroUrl,
                    contentDescription = state.artist.name,
                    modifier = Modifier.fillMaxSize(),
                    shape = RoundedCornerShape(0.dp),
                    iconSize = 64.dp,
                    kind = heroKind
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Color.Black.copy(alpha = 0.45f),
                                    Color.Transparent,
                                    MaterialTheme.colorScheme.background
                                )
                            )
                        )
                )
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .padding(8.dp)
                        .testTag("artist_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = Color.White
                    )
                }
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    if (hasBanner && state.artist.avatarUrl.isNotBlank()) {
                        CadenceArtworkImage(
                            url = state.artist.avatarUrl,
                            contentDescription = "${state.artist.name} photo",
                            modifier = Modifier
                                .size(64.dp)
                                .border(1.5.dp, Color.White.copy(alpha = 0.25f), CircleShape),
                            shape = CircleShape,
                            iconSize = 28.dp,
                            kind = ArtworkKind.AVATAR
                        )
                    }
                    Column {
                        Text(
                            text = state.artist.name,
                            style = MaterialTheme.typography.displaySmall,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (state.artist.subscriberText.isNotBlank()) {
                            Text(
                                text = state.artist.subscriberText,
                                style = MaterialTheme.typography.bodyMedium,
                                color = extras.secondaryText
                            )
                        }
                    }
                }
            }
        }

        item(contentType = "artist_actions") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (isSaved) {
                    OutlinedButton(
                        onClick = onToggleSaveArtist,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = extras.accent),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("artist_save_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Bookmark,
                            contentDescription = null,
                            modifier = Modifier.size(19.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Saved in Artists", fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    Button(
                        onClick = onToggleSaveArtist,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = extras.elevatedSurface,
                            contentColor = extras.accent
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("artist_save_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.BookmarkBorder,
                            contentDescription = null,
                            modifier = Modifier.size(19.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Save Artist", fontWeight = FontWeight.SemiBold)
                    }
                }

                if (state.topTracks.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Button(
                            onClick = { onPlayTracks(state.topTracks, 0, "artist:${state.artist.name}") },
                            colors = ButtonDefaults.buttonColors(containerColor = extras.accent),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f).height(48.dp)
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Play", fontWeight = FontWeight.Bold)
                        }
                        Button(
                            onClick = { onPlayTracks(state.topTracks.shuffled(), 0, "artist_shuffle") },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = extras.elevatedSurface,
                                contentColor = extras.accent
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f).height(48.dp)
                        ) {
                            Icon(Icons.Rounded.Shuffle, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Shuffle", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        if (state.error != null) {
            item(contentType = "artist_error") { OfflineBanner(message = state.error, onRetry = onRefresh) }
        }

        if (state.isLoading) {
            item(contentType = "artist_loading") { ListShimmerSkeleton(rows = 6) }
        } else {
            itemsIndexed(
                items = state.topTracks,
                key = { _, t -> "at_${t.id}" },
                contentType = { _, _ -> "track_row" }
            ) { idx, track ->
                TrackRowItem(
                    track = track,
                    isCurrent = track.id == currentTrackId,
                    isFavorite = track.id in favoriteIds,
                    onClick = { onPlayTracks(state.topTracks, idx, "artist:${state.artist.name}") },
                    onPlayNext = { onPlayNext(track) },
                    onAddToQueue = { onAddToQueue(track) },
                    onToggleFavorite = { onToggleFavorite(track) },
                    onAddToPlaylist = { onAddToPlaylist(track) },
                    onDislike = { onDislike(track) },
                    onOpenArtist = {},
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistDetailScreen(
    state: PlaylistDetailState,
    currentTrackId: String?,
    favoriteIds: Set<String>,
    suggestedTracks: List<Track>,
    isLoadingSuggestions: Boolean,
    addMusicQuery: String,
    addMusicResults: List<Track>,
    isSearchingAddMusic: Boolean,
    isSavedAlbum: Boolean,
    isPinnedAlbum: Boolean,
    onToggleSaveAlbum: (PlaylistSummary) -> Unit,
    onTogglePinAlbum: (String, Boolean) -> Unit,
    onBack: () -> Unit,
    onTogglePinPlaylist: (Long, Boolean) -> Unit,
    onRenamePlaylist: (Long, String, String) -> Unit,
    onSelectWallTheme: (Long, PlaylistWallTheme) -> Unit,
    onDeletePlaylist: (Long) -> Unit,
    onChangeTrackSort: (PlaylistTrackSort) -> Unit,
    onMoveTrack: (Long, Int, Int) -> Unit,
    onRemoveTrack: (Long, String) -> Unit,
    onAddMusicQueryChange: (String) -> Unit,
    onSubmitAddMusicSearch: (String) -> Unit,
    onClearAddMusicSearch: () -> Unit,
    onQuickAddTrack: (Track) -> Unit,
    onRefreshSuggestions: () -> Unit,
    onPlayTracks: (List<Track>, Int, String) -> Unit,
    onPlayNext: (Track) -> Unit,
    onAddToQueue: (Track) -> Unit,
    onToggleFavorite: (Track) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
    onDislike: (Track) -> Unit,
    onOpenArtist: (Track) -> Unit,
    downloadMap: Map<String, DownloadEntity> = emptyMap(),
    isRefreshing: Boolean = false,
    onRefresh: () -> Unit = {},
    onDownloadTrack: (Track, String, String) -> Unit = { _, _, _ -> },
    onDownloadAll: (List<Track>, String, String) -> Unit = { _, _, _ -> },
    onDeleteCollectionDownloads: (String) -> Unit = {},
    onCancelDownload: (String) -> Unit = {},
    onRetryDownload: (String) -> Unit = {},
    onDeleteDownload: (String) -> Unit = {},
    onRemoveDuplicates: (Long, List<Track>) -> Unit = { _, _ -> },
    onSaveCopyToLibrary: (PlaylistSummary, List<Track>) -> Unit = { _, _ -> },
    localPlaylists: List<PlaylistEntity> = emptyList(),
    playlistTrackCounts: Map<Long, Int> = emptyMap(),
    playlistPreviews: Map<Long, List<String>> = emptyMap(),
    bottomOverlayPadding: Dp = 16.dp,
    onBulkAddOrMoveTracks: (List<Track>, Set<Long>, Long?) -> Unit = { _, _, _ -> },
    onBulkCreatePlaylistAndAddOrMove: (String, String, List<Track>, Long?) -> Unit = { _, _, _, _ -> },
    onBulkRemoveTracks: (Long, Set<String>) -> Unit = { _, _ -> }
) {
    val extras = LocalCadenceColors.current
    val context = LocalContext.current
    val isLocal = state.summary.isLocal && state.summary.localPlaylistId > 0L
    val isOfflineCollection = state.summary.url.startsWith("local://offline_collection/")
    val isAlbumCollection = state.summary.isAlbum || state.summary.id.startsWith("album_")
    val scopePrefix = when {
        isOfflineCollection && isAlbumCollection -> "offline_album"
        isOfflineCollection -> "offline_playlist"
        isAlbumCollection -> "album"
        else -> "playlist"
    }
    val isRemoteAlbum = !isLocal && !isOfflineCollection && state.summary.url.startsWith("http")
    var showSortMenu by rememberSaveable { mutableStateOf(false) }
    var showRenameDialog by rememberSaveable { mutableStateOf(false) }
    var showDeleteConfirm by rememberSaveable { mutableStateOf(false) }
    var showThemeSheet by rememberSaveable { mutableStateOf(false) }
    var showAddMusicSheet by rememberSaveable { mutableStateOf(false) }
    var showFilterBar by rememberSaveable(state.summary.id) { mutableStateOf(false) }
    var filterQuery by rememberSaveable(state.summary.id) { mutableStateOf("") }
    var isSelectionMode by rememberSaveable(state.summary.id) { mutableStateOf(false) }
    var selectedTrackIds by rememberSaveable(
        state.summary.id,
        stateSaver = listSaver(
            save = { it.toList() },
            restore = { it.toSet() }
        )
    ) { mutableStateOf(emptySet<String>()) }
    var showBulkAddSheet by rememberSaveable(state.summary.id) { mutableStateOf(false) }

    val activeSort = remember(state.summary.sortOrder) {
        runCatching { PlaylistTrackSort.valueOf(state.summary.sortOrder) }.getOrDefault(PlaylistTrackSort.CUSTOM)
    }
    val selectedTheme = remember(state.summary.coverTheme) {
        PlaylistWallTheme.fromKey(state.summary.coverTheme)
    }
    val previewUrls = remember(state.summary.previewArtworkUrls, state.tracks) {
        if (state.summary.previewArtworkUrls.isNotEmpty()) state.summary.previewArtworkUrls
        else state.tracks.map { it.artworkUrl }.filter { it.isNotBlank() }.distinct().take(4)
    }
    val primaryArtUrl = state.summary.artworkUrl.ifBlank { state.tracks.firstOrNull()?.artworkUrl.orEmpty() }

    // Dynamic Palette colors for AUTO transition wall art
    var autoTopColor by remember { mutableStateOf(Color(PlaylistWallTheme.AUTO.topHex)) }
    var autoMidColor by remember { mutableStateOf(Color(PlaylistWallTheme.AUTO.midHex)) }

    val ptrState = rememberPullToRefreshState()

    LaunchedEffect(primaryArtUrl, selectedTheme) {
        autoTopColor = Color(selectedTheme.topHex)
        autoMidColor = Color(selectedTheme.midHex)
        if (selectedTheme != PlaylistWallTheme.AUTO || primaryArtUrl.isBlank()) {
            return@LaunchedEffect
        }
        val colors = PaletteCache.extractFor(
            context = context,
            artworkUrl = primaryArtUrl,
            defaultVibrant = PlaylistWallTheme.AUTO.topHex.toInt(),
            defaultDarkVibrant = PlaylistWallTheme.AUTO.midHex.toInt(),
            defaultDarkMuted = PlaylistWallTheme.AUTO.midHex.toInt()
        )
        if (colors != null) {
            autoTopColor = Color(colors.vibrant).copy(alpha = 0.72f)
            autoMidColor = Color(colors.darkVibrant).copy(alpha = 0.42f)
        }
    }

    val targetTop = if (selectedTheme == PlaylistWallTheme.AUTO) autoTopColor else Color(selectedTheme.topHex).copy(alpha = 0.85f)
    val targetMid = if (selectedTheme == PlaylistWallTheme.AUTO) autoMidColor else Color(selectedTheme.midHex).copy(alpha = 0.50f)
    val isReducedMotion = rememberIsReducedMotion()
    val tintSpec = if (isReducedMotion) {
        snap()
    } else {
        tween<Color>(MotionTokens.AmbientTintDurationMs, easing = MotionTokens.StandardEaseOut)
    }
    val animTop by animateColorAsState(targetTop, tintSpec, label = "pl_wall_top")
    val animMid by animateColorAsState(targetMid, tintSpec, label = "pl_wall_mid")

    val displayTracks = remember(state.tracks) { state.tracks.distinctBy { it.id } }
    val duplicateTracks = remember(state.tracks, isLocal) {
        if (isLocal) com.cadence.music.util.PlaylistCleaner.findDuplicateTracks(state.tracks) else emptyList()
    }
    val trimmedFilter = filterQuery.trim()
    val isFiltering = trimmedFilter.isNotEmpty()
    val filteredTracks = remember(displayTracks, trimmedFilter) {
        if (trimmedFilter.isEmpty()) {
            displayTracks
        } else {
            val needle = trimmedFilter.lowercase()
            displayTracks.filter { track ->
                track.title.lowercase().contains(needle) || track.artist.lowercase().contains(needle)
            }
        }
    }
    val totalDurationMs = remember(displayTracks) { displayTracks.sumOf { it.durationMs.coerceAtLeast(0L) } }
    val totalMinutes = (totalDurationMs / 60_000L).coerceAtLeast(0L)
    val existingIds = remember(displayTracks) { displayTracks.map { it.id }.toSet() }
    val collectionId = state.summary.id
    val collectionTitle = state.summary.title

    val collectionDownloadStates = remember(state.tracks, downloadMap) {
        state.tracks.mapNotNull { downloadMap[it.id] }
    }
    val completedCount = remember(collectionDownloadStates) {
        collectionDownloadStates.count { DownloadStatus.fromName(it.status) == DownloadStatus.COMPLETED }
    }
    val activeCount = remember(collectionDownloadStates) {
        collectionDownloadStates.count {
            val st = DownloadStatus.fromName(it.status)
            st == DownloadStatus.QUEUED || st == DownloadStatus.DOWNLOADING
        }
    }
    val allDownloaded = state.tracks.isNotEmpty() && completedCount == state.tracks.size
    val aggregateProgress = remember(state.tracks, downloadMap) {
        if (state.tracks.isEmpty()) 0f
        else {
            val total = state.tracks.sumOf { t ->
                val dl = downloadMap[t.id]
                when (dl?.let { DownloadStatus.fromName(it.status) }) {
                    DownloadStatus.COMPLETED -> 100
                    DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING -> dl.progress.coerceIn(0, 100)
                    else -> 0
                }
            }
            (total.toFloat() / (state.tracks.size * 100f)).coerceIn(0f, 1f)
        }
    }

    val selectableTracks = if (isFiltering) filteredTracks else displayTracks
    val selectableIds = remember(selectableTracks) { selectableTracks.map { it.id }.toSet() }
    val allSelectableSelected = remember(selectedTrackIds, selectableIds) {
        PlaylistBulkOrganize.areAllSelected(selectedTrackIds, selectableIds)
    }
    val orderedSelectedTracks = remember(displayTracks, selectedTrackIds) {
        displayTracks.filter { it.id in selectedTrackIds }
    }

    LaunchedEffect(existingIds) {
        val pruned = PlaylistBulkOrganize.pruneSelection(selectedTrackIds, existingIds)
        if (pruned.size != selectedTrackIds.size) {
            selectedTrackIds = pruned
        }
        if (existingIds.isEmpty() && isSelectionMode) {
            isSelectionMode = false
            showBulkAddSheet = false
        }
    }

    BackHandler(onBack = onBack)
    BackHandler(enabled = isSelectionMode) {
        isSelectionMode = false
        selectedTrackIds = emptySet()
        showBulkAddSheet = false
    }

    if (showBulkAddSheet && isSelectionMode && orderedSelectedTracks.isNotEmpty()) {
        val sourceLocalId = if (isLocal) state.summary.localPlaylistId else null
        BulkAddToPlaylistSheet(
            selectedCount = orderedSelectedTracks.size,
            playlists = localPlaylists,
            playlistTrackCounts = playlistTrackCounts,
            playlistPreviews = playlistPreviews,
            currentLocalPlaylistId = sourceLocalId,
            isSourceLocal = isLocal,
            onDismiss = { showBulkAddSheet = false },
            onConfirmAddOrMove = { targetIds, moveFromCurrent ->
                showBulkAddSheet = false
                isSelectionMode = false
                selectedTrackIds = emptySet()
                onBulkAddOrMoveTracks(
                    orderedSelectedTracks,
                    targetIds,
                    if (moveFromCurrent) sourceLocalId else null
                )
            },
            onCreateAndAddOrMove = { name, moveFromCurrent ->
                showBulkAddSheet = false
                isSelectionMode = false
                selectedTrackIds = emptySet()
                onBulkCreatePlaylistAndAddOrMove(
                    name,
                    "",
                    orderedSelectedTracks,
                    if (moveFromCurrent) sourceLocalId else null
                )
            }
        )
    }

    if (showRenameDialog && isLocal) {
        RenamePlaylistDialog(
            initialName = state.summary.title,
            initialDescription = if (state.summary.subtitle == "Personal playlist") "" else state.summary.subtitle,
            onDismiss = { showRenameDialog = false },
            onConfirm = { name, desc ->
                showRenameDialog = false
                onRenamePlaylist(state.summary.localPlaylistId, name, desc)
            }
        )
    }

    if (showDeleteConfirm && isLocal) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete Playlist?", fontWeight = FontWeight.Bold) },
            text = { Text("Delete \"${state.summary.title}\"? This cannot be undone.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        onDeletePlaylist(state.summary.localPlaylistId)
                    }
                ) {
                    Text("Delete", color = extras.accent, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showThemeSheet && isLocal) {
        ModalBottomSheet(
            onDismissRequest = { showThemeSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = extras.elevatedSurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = "Wall Art Theme",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Choose how this playlist's cover blends into the background.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = extras.secondaryText
                )
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(vertical = 4.dp)
                ) {
                    items(PlaylistWallTheme.entries, key = { it.name }, contentType = { "theme_swatch" }) { theme ->
                        val isSelected = theme == selectedTheme
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .clickable {
                                    onSelectWallTheme(state.summary.localPlaylistId, theme)
                                    showThemeSheet = false
                                }
                                .padding(4.dp)
                                .testTag("playlist_theme_${theme.name}")
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(
                                        Brush.linearGradient(
                                            listOf(Color(theme.topHex), Color(theme.midHex))
                                        )
                                    )
                                    .then(
                                        if (isSelected) Modifier.border(2.5.dp, extras.accent, RoundedCornerShape(14.dp))
                                        else Modifier
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = "Selected",
                                        tint = Color.White,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = theme.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (isSelected) extras.accent else MaterialTheme.colorScheme.onSurface,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAddMusicSheet && isLocal) {
        ModalBottomSheet(
            onDismissRequest = {
                showAddMusicSheet = false
                onClearAddMusicSearch()
            },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.background
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding()
                    .heightIn(min = 380.dp, max = 640.dp)
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Add Music",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    TextButton(
                        onClick = {
                            showAddMusicSheet = false
                            onClearAddMusicSearch()
                        }
                    ) {
                        Text("Done", color = extras.accent, fontWeight = FontWeight.Bold)
                    }
                }
                OutlinedTextField(
                    value = addMusicQuery,
                    onValueChange = onAddMusicQueryChange,
                    placeholder = { Text("Search songs or artists") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    trailingIcon = {
                        if (addMusicQuery.isNotBlank()) {
                            IconButton(onClick = onClearAddMusicSearch) {
                                Icon(Icons.Rounded.Close, contentDescription = "Clear search")
                            }
                        }
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSubmitAddMusicSearch(addMusicQuery) }),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("add_music_search_input")
                )

                if (isSearchingAddMusic) {
                    ListShimmerSkeleton(rows = 5)
                } else if (addMusicQuery.isBlank()) {
                    Text(
                        text = "Type a song title or artist to search and tap + to add straight to \"${state.summary.title}\".",
                        style = MaterialTheme.typography.bodyMedium,
                        color = extras.secondaryText,
                        modifier = Modifier.padding(vertical = 18.dp)
                    )
                } else if (addMusicResults.isEmpty()) {
                    Text(
                        text = "No matching songs found.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = extras.secondaryText,
                        modifier = Modifier.padding(vertical = 18.dp)
                    )
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        itemsIndexed(addMusicResults, key = { _, t -> "addres_${t.id}" }) { _, song ->
                            val alreadyIn = song.id in existingIds
                            QuickAddSongRow(
                                track = song,
                                isAdded = alreadyIn,
                                onAdd = { onQuickAddTrack(song) }
                            )
                        }
                    }
                }
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        state = ptrState,
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = ptrState,
                isRefreshing = isRefreshing,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .windowInsetsPadding(WindowInsets.statusBars),
                containerColor = extras.elevatedSurface,
                color = extras.accent
            )
        }
    ) {
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .pointerInput(Unit) {
                detectTapGestures {}
            },
        contentPadding = PaddingValues(bottom = (if (isSelectionMode) 180.dp else 140.dp) + navBarBottom)
    ) {
        // Apple Music-style Transition Wall Art Header
        item(contentType = "playlist_header") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                animTop,
                                animMid,
                                MaterialTheme.colorScheme.background
                            )
                        )
                    )
                    .windowInsetsPadding(WindowInsets.statusBars)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Black.copy(alpha = 0.28f), Color.Transparent)
                            )
                        )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        IconButton(onClick = onBack, modifier = Modifier.testTag("playlist_back_button")) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Back",
                                tint = Color.White
                            )
                        }
                        if (isLocal) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { showThemeSheet = true },
                                    modifier = Modifier.testTag("playlist_theme_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Palette,
                                        contentDescription = "Wall art theme",
                                        tint = Color.White
                                    )
                                }
                                IconButton(
                                    onClick = { onTogglePinPlaylist(state.summary.localPlaylistId, state.summary.isPinned) },
                                    modifier = Modifier.testTag("playlist_pin_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.PushPin,
                                        contentDescription = if (state.summary.isPinned) "Unpin playlist" else "Pin playlist",
                                        tint = if (state.summary.isPinned) extras.accent else Color.White
                                    )
                                }
                                IconButton(
                                    onClick = { showRenameDialog = true },
                                    modifier = Modifier.testTag("playlist_rename_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Edit,
                                        contentDescription = "Edit playlist",
                                        tint = Color.White
                                    )
                                }
                                IconButton(
                                    onClick = { showDeleteConfirm = true },
                                    modifier = Modifier.testTag("playlist_delete_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Delete,
                                        contentDescription = "Delete playlist",
                                        tint = Color.White
                                    )
                                }
                            }
                        } else if (isRemoteAlbum) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (isSavedAlbum) {
                                    IconButton(
                                        onClick = { onTogglePinAlbum(state.summary.url, isPinnedAlbum) },
                                        modifier = Modifier.testTag("album_pin_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.PushPin,
                                            contentDescription = if (isPinnedAlbum) "Unpin album" else "Pin album",
                                            tint = if (isPinnedAlbum) extras.accent else Color.White
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = {
                                        onToggleSaveAlbum(
                                            state.summary.copy(
                                                artworkUrl = primaryArtUrl,
                                                trackCount = state.tracks.size.takeIf { it > 0 } ?: state.summary.trackCount
                                            )
                                        )
                                    },
                                    modifier = Modifier.testTag("album_save_button")
                                ) {
                                    Icon(
                                        imageVector = if (isSavedAlbum) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                                        contentDescription = if (isSavedAlbum) "Remove album from library" else "Save album to library",
                                        tint = if (isSavedAlbum) extras.accent else Color.White
                                    )
                                }
                            }
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        SinglePlaylistCover(
                            coverUrl = primaryArtUrl,
                            firstTrackArtworkUrl = state.tracks.firstOrNull()?.artworkUrl.orEmpty()
                                .ifBlank { previewUrls.firstOrNull().orEmpty() },
                            coverTheme = selectedTheme,
                            contentDescription = state.summary.title,
                            modifier = Modifier.size(228.dp),
                            shape = RoundedCornerShape(18.dp),
                            iconSize = 58.dp
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = state.summary.title,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = buildString {
                                if (state.summary.isPinned || (isRemoteAlbum && isPinnedAlbum)) append("Pinned · ")
                                append(state.summary.subtitle)
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = extras.secondaryText,
                            textAlign = TextAlign.Center
                        )
                        if (isRemoteAlbum && state.tracks.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                if (state.summary.isAlbum) {
                                    OutlinedButton(
                                        onClick = {
                                            onToggleSaveAlbum(
                                                state.summary.copy(
                                                    artworkUrl = primaryArtUrl,
                                                    trackCount = state.tracks.size.takeIf { it > 0 } ?: state.summary.trackCount
                                                )
                                            )
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            contentColor = if (isSavedAlbum) extras.accent else MaterialTheme.colorScheme.onBackground
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("album_save_full_button")
                                    ) {
                                        Icon(
                                            imageVector = if (isSavedAlbum) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = if (isSavedAlbum) "Saved" else "Save Album",
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                OutlinedButton(
                                    onClick = {
                                        onSaveCopyToLibrary(
                                            state.summary.copy(artworkUrl = primaryArtUrl),
                                            displayTracks
                                        )
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        contentColor = extras.accentText
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("playlist_save_copy_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.LibraryAdd,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (state.summary.isAlbum) "Save Copy" else "Save Copy to Library",
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                        if (state.tracks.isNotEmpty()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Button(
                                    onClick = { onPlayTracks(state.tracks, 0, "$scopePrefix:${state.summary.id}") },
                                    colors = ButtonDefaults.buttonColors(containerColor = extras.accent),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.weight(1f).height(48.dp)
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Play", fontWeight = FontWeight.Bold)
                                }
                                Button(
                                    onClick = { onPlayTracks(state.tracks.shuffled(), 0, "${scopePrefix}_shuffle") },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = extras.elevatedSurface,
                                        contentColor = extras.accent
                                    ),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.weight(1f).height(48.dp)
                                ) {
                                    Icon(Icons.Rounded.Shuffle, contentDescription = null)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Shuffle", fontWeight = FontWeight.Bold)
                                }
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        if (allDownloaded || isOfflineCollection) {
                                            onDeleteCollectionDownloads(collectionId)
                                        } else {
                                            onDownloadAll(state.tracks, collectionId, collectionTitle)
                                        }
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        contentColor = if (allDownloaded || isOfflineCollection || activeCount > 0) extras.accent else MaterialTheme.colorScheme.onBackground
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("playlist_download_all_button")
                                ) {
                                    Icon(
                                        imageVector = if (allDownloaded || isOfflineCollection) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = when {
                                            allDownloaded || isOfflineCollection -> "Remove Downloads"
                                            activeCount > 0 -> "Downloading ($completedCount/${state.tracks.size})"
                                            else -> "Download All"
                                        },
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (!isOfflineCollection) {
                                Box {
                                    FilterChip(
                                        selected = true,
                                        onClick = { showSortMenu = true },
                                        label = { Text("Sort: ${activeSort.label}", fontWeight = FontWeight.Medium) },
                                        leadingIcon = {
                                            Icon(
                                                Icons.Rounded.Sort,
                                                contentDescription = "Sort songs",
                                                modifier = Modifier.size(16.dp)
                                            )
                                        },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = extras.elevatedSurface,
                                            selectedLabelColor = extras.accent,
                                            selectedLeadingIconColor = extras.accent
                                        ),
                                        border = null,
                                        modifier = Modifier.testTag("playlist_tracks_sort_button")
                                    )
                                    DropdownMenu(
                                        expanded = showSortMenu,
                                        onDismissRequest = { showSortMenu = false }
                                    ) {
                                        PlaylistTrackSort.entries.forEach { option ->
                                            DropdownMenuItem(
                                                text = {
                                                    Text(
                                                        text = option.label,
                                                        color = if (option == activeSort) extras.accent else MaterialTheme.colorScheme.onSurface,
                                                        fontWeight = if (option == activeSort) FontWeight.Bold else FontWeight.Normal
                                                    )
                                                },
                                                onClick = {
                                                    showSortMenu = false
                                                    onChangeTrackSort(option)
                                                }
                                            )
                                        }
                                    }
                                }
                                }
                            }
                            if (activeCount > 0) {
                                Spacer(modifier = Modifier.height(8.dp))
                                LinearProgressIndicator(
                                    progress = { aggregateProgress },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(4.dp)
                                        .clip(RoundedCornerShape(999.dp)),
                                    color = extras.accent,
                                    trackColor = extras.elevatedSurface
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                }
            }
        }

        if (state.error != null) {
            item(contentType = "playlist_error") { OfflineBanner(message = state.error, onRetry = onRefresh) }
        }

        if (state.isLoading) {
            item(contentType = "playlist_loading") { ListShimmerSkeleton(rows = 6) }
        } else if (state.tracks.isEmpty()) {
            item(contentType = "playlist_empty") {
                Text(
                    text = "No songs in this playlist yet.",
                    color = extras.secondaryText,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 20.dp),
                    textAlign = TextAlign.Center
                )
            }
        } else {
            item(contentType = "playlist_tools") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        item(key = "filter_toggle") {
                            FilterChip(
                                selected = showFilterBar || isFiltering,
                                onClick = {
                                    if (showFilterBar && filterQuery.isNotEmpty()) {
                                        filterQuery = ""
                                    }
                                    showFilterBar = !showFilterBar
                                },
                                label = { Text("Filter tracks", fontWeight = FontWeight.Medium) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Search,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    containerColor = extras.elevatedSurface,
                                    labelColor = MaterialTheme.colorScheme.onSurface,
                                    iconColor = extras.secondaryText,
                                    selectedContainerColor = extras.accent.copy(alpha = 0.16f),
                                    selectedLabelColor = extras.accentText,
                                    selectedLeadingIconColor = extras.accentText
                                ),
                                border = null,
                                modifier = Modifier.testTag("playlist_filter_toggle_chip")
                            )
                        }
                        if (displayTracks.isNotEmpty() && !isSelectionMode) {
                            item(key = "organize_toggle") {
                                FilterChip(
                                    selected = false,
                                    onClick = {
                                        isSelectionMode = true
                                        selectedTrackIds = emptySet()
                                    },
                                    label = { Text("Organize", fontWeight = FontWeight.Medium) },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.Checklist,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        containerColor = extras.elevatedSurface,
                                        labelColor = MaterialTheme.colorScheme.onSurface,
                                        iconColor = extras.secondaryText
                                    ),
                                    border = null,
                                    modifier = Modifier.testTag("playlist_organize_chip")
                                )
                            }
                        }
                        if (isLocal && duplicateTracks.isNotEmpty() && !isSelectionMode) {
                            item(key = "remove_duplicates") {
                                FilterChip(
                                    selected = true,
                                    onClick = {
                                        onRemoveDuplicates(state.summary.localPlaylistId, duplicateTracks)
                                    },
                                    label = {
                                        Text(
                                            text = if (duplicateTracks.size == 1) "Remove 1 duplicate"
                                            else "Remove ${duplicateTracks.size} duplicates",
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.DeleteSweep,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = extras.accent.copy(alpha = 0.16f),
                                        selectedLabelColor = extras.accentText,
                                        selectedLeadingIconColor = extras.accentText
                                    ),
                                    border = null,
                                    modifier = Modifier.testTag("playlist_remove_duplicates_chip")
                                )
                            }
                        }
                    }

                    androidx.compose.animation.AnimatedVisibility(visible = showFilterBar) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            OutlinedTextField(
                                value = filterQuery,
                                onValueChange = { filterQuery = it },
                                placeholder = { Text("Filter by title or artist") },
                                singleLine = true,
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Search,
                                        contentDescription = null,
                                        tint = extras.secondaryText
                                    )
                                },
                                trailingIcon = {
                                    if (filterQuery.isNotEmpty()) {
                                        IconButton(
                                            onClick = { filterQuery = "" },
                                            modifier = Modifier.testTag("playlist_filter_clear_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Close,
                                                contentDescription = "Clear filter",
                                                tint = extras.secondaryText
                                            )
                                        }
                                    }
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("playlist_filter_input")
                            )
                            if (isFiltering) {
                                Text(
                                    text = "Showing ${filteredTracks.size} of ${displayTracks.size}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = extras.secondaryText,
                                    modifier = Modifier.padding(start = 4.dp)
                                )
                            }
                        }
                    }
                }
            }

            if (filteredTracks.isEmpty() && isFiltering) {
                item(contentType = "playlist_filter_empty") {
                    Text(
                        text = "No matching tracks for \"$trimmedFilter\".",
                        color = extras.secondaryText,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 32.dp, vertical = 24.dp),
                        textAlign = TextAlign.Center
                    )
                }
            }

            itemsIndexed(
                items = filteredTracks,
                key = { _, t -> "pt_${t.id}" },
                contentType = { _, _ -> "track_row" }
            ) { idx, track ->
                val dlEntity = downloadMap[track.id]
                val offlineMetaLabel = if (isOfflineCollection && dlEntity != null) {
                    buildString {
                        val fmt = AudioFormatHelper.formatExistingLabel(dlEntity.formatLabel)
                        if (fmt.isNotBlank()) append(fmt)
                        if (dlEntity.fileSizeBytes > 0L) {
                            if (isNotEmpty()) append(" · ")
                            append(AudioFormatHelper.formatBytes(dlEntity.fileSizeBytes))
                        }
                    }
                } else ""
                Column {
                    val isTrackSelected = track.id in selectedTrackIds
                    TrackRowItem(
                        track = track,
                        isCurrent = track.id == currentTrackId,
                        isFavorite = track.id in favoriteIds,
                        onClick = {
                            if (isSelectionMode) {
                                selectedTrackIds = PlaylistBulkOrganize.toggleSelection(selectedTrackIds, track.id)
                            } else {
                                onPlayTracks(filteredTracks, idx, "$scopePrefix:${state.summary.id}")
                            }
                        },
                        onLongClick = {
                            if (!isSelectionMode) {
                                isSelectionMode = true
                                selectedTrackIds = setOf(track.id)
                            } else {
                                selectedTrackIds = PlaylistBulkOrganize.toggleSelection(selectedTrackIds, track.id)
                            }
                        },
                        isSelectionMode = isSelectionMode,
                        isSelected = isTrackSelected,
                        onPlayNext = { onPlayNext(track) },
                        onAddToQueue = { onAddToQueue(track) },
                        onToggleFavorite = { onToggleFavorite(track) },
                        onAddToPlaylist = { onAddToPlaylist(track) },
                        onDislike = { onDislike(track) },
                        onOpenArtist = { onOpenArtist(track) },
                        onMoveUp = if (!isSelectionMode && isLocal && !isFiltering && idx > 0) {
                            { onMoveTrack(state.summary.localPlaylistId, idx, idx - 1) }
                        } else null,
                        onMoveDown = if (!isSelectionMode && isLocal && !isFiltering && idx < filteredTracks.lastIndex) {
                            { onMoveTrack(state.summary.localPlaylistId, idx, idx + 1) }
                        } else null,
                        onRemoveFromPlaylist = if (!isSelectionMode && isLocal) {
                            { onRemoveTrack(state.summary.localPlaylistId, track.id) }
                        } else null,
                        downloadState = dlEntity,
                        onDownload = { onDownloadTrack(track, collectionId, collectionTitle) },
                        onCancelDownload = { onCancelDownload(track.id) },
                        onRetryDownload = { onRetryDownload(track.id) },
                        onDeleteDownload = { onDeleteDownload(track.id) },
                        showDivider = !isOfflineCollection
                    )
                    if (isOfflineCollection) {
                        if (offlineMetaLabel.isNotBlank()) {
                            Text(
                                text = offlineMetaLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = extras.tertiaryText,
                                modifier = Modifier.padding(start = 74.dp, bottom = 6.dp)
                            )
                        }
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 74.dp, end = 16.dp),
                            thickness = 0.5.dp,
                            color = extras.hairline
                        )
                    }
                }
            }
        }

        // Apple Music-style footer: Add Music button + total songs & minutes
        item(contentType = "playlist_footer") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (isLocal) {
                    OutlinedButton(
                        onClick = { showAddMusicSheet = true },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = extras.accent),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("playlist_add_music_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Add Music", fontWeight = FontWeight.SemiBold)
                    }
                }
                Text(
                    text = buildString {
                        append(if (state.tracks.size == 1) "1 song" else "${state.tracks.size} songs")
                        append(", ")
                        append(if (totalMinutes == 1L) "1 minute" else "$totalMinutes minutes")
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = extras.secondaryText
                )
            }
        }

        // Suggested Songs (strictly shown only when local playlist has fewer than 10 songs)
        if (isLocal && !state.isLoading && state.tracks.size < 10) {
            item(contentType = "suggested_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = "Suggested Songs",
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "Live picks based on your playlist vibe",
                            style = MaterialTheme.typography.labelMedium,
                            color = extras.secondaryText
                        )
                    }
                    IconButton(
                        onClick = onRefreshSuggestions,
                        modifier = Modifier.testTag("refresh_playlist_suggestions_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Refresh suggested songs",
                            tint = extras.accent
                        )
                    }
                }
            }
            if (isLoadingSuggestions && suggestedTracks.isEmpty()) {
                item(contentType = "suggested_loading") { ListShimmerSkeleton(rows = 4) }
            } else {
                itemsIndexed(
                    items = suggestedTracks,
                    key = { _, t -> "sug_${t.id}" },
                    contentType = { _, _ -> "quick_add_row" }
                ) { _, song ->
                    QuickAddSongRow(
                        track = song,
                        isAdded = song.id in existingIds,
                        onAdd = { onQuickAddTrack(song) },
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                }
            }
        }
    }
    }

    // Sticky Selection Top Bar
    androidx.compose.animation.AnimatedVisibility(
        visible = isSelectionMode,
        modifier = Modifier.align(Alignment.TopCenter),
        enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.slideInVertically { -it },
        exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.slideOutVertically { -it }
    ) {
        Surface(
            color = extras.elevatedSurface.copy(alpha = 0.98f),
            tonalElevation = 6.dp,
            shadowElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(Unit) {
                    detectTapGestures {}
                }
                .testTag("playlist_selection_top_bar")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = {
                            isSelectionMode = false
                            selectedTrackIds = emptySet()
                            showBulkAddSheet = false
                        },
                        modifier = Modifier.testTag("playlist_selection_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Exit organize mode",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Text(
                        text = if (selectedTrackIds.isEmpty()) "Select songs" else "${selectedTrackIds.size} selected",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                TextButton(
                    onClick = {
                        selectedTrackIds = PlaylistBulkOrganize.toggleSelectAll(selectedTrackIds, selectableIds)
                    },
                    enabled = selectableIds.isNotEmpty(),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("playlist_selection_select_all_button")
                ) {
                    Text(
                        text = if (allSelectableSelected) "Deselect All" else "Select All",
                        color = if (selectableIds.isNotEmpty()) extras.accentText else extras.secondaryText,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }

    // Floating Bulk Action Bar
    val imeBottomPadding = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
    val effectiveBulkBarBottomPadding = if (imeBottomPadding + 8.dp > bottomOverlayPadding) {
        imeBottomPadding + 8.dp
    } else {
        bottomOverlayPadding
    }
    androidx.compose.animation.AnimatedVisibility(
        visible = isSelectionMode,
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(horizontal = 16.dp)
            .padding(bottom = effectiveBulkBarBottomPadding),
        enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.slideInVertically { it },
        exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.slideOutVertically { it }
    ) {
        BulkOrganizeActionBar(
            selectedCount = selectedTrackIds.size,
            showRemoveAction = isLocal,
            onAddToPlaylistClick = {
                if (selectedTrackIds.isNotEmpty()) showBulkAddSheet = true
            },
            onRemoveClick = {
                if (isLocal && selectedTrackIds.isNotEmpty()) {
                    val toRemove = selectedTrackIds
                    isSelectionMode = false
                    selectedTrackIds = emptySet()
                    showBulkAddSheet = false
                    onBulkRemoveTracks(state.summary.localPlaylistId, toRemove)
                }
            }
        )
    }
    }
}

@Composable
private fun QuickAddSongRow(
    track: Track,
    isAdded: Boolean,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier
) {
    val extras = LocalCadenceColors.current
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ArtworkImage(
                url = track.artworkUrl,
                contentDescription = track.title,
                modifier = Modifier.size(48.dp),
                shape = RoundedCornerShape(8.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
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
            IconButton(
                onClick = onAdd,
                enabled = !isAdded,
                modifier = Modifier.testTag("quick_add_track_${track.id}")
            ) {
                Icon(
                    imageVector = if (isAdded) Icons.Rounded.Check else Icons.Rounded.Add,
                    contentDescription = if (isAdded) "Added" else "Add ${track.title}",
                    tint = if (isAdded) extras.secondaryText else extras.accent,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
        HorizontalDivider(
            modifier = Modifier.padding(start = 60.dp),
            thickness = 0.5.dp,
            color = extras.hairline
        )
    }
}

@Composable
fun SettingsScreen(
    prefs: UserPreferences,
    currentOutputName: String,
    onBack: () -> Unit,
    onToggleDarkMode: () -> Unit,
    onToggleAutoplay: () -> Unit,
    onSelectStreamingQuality: (AudioQualityPreset) -> Unit,
    onSelectDownloadQuality: (AudioQualityPreset) -> Unit,
    onToggleWifiOnlyDownloads: (Boolean) -> Unit,
    onChooseDownloadFolder: () -> Unit = {},
    onResetDownloadFolder: () -> Unit = {},
    onSelectCrossfadeSeconds: (Int) -> Unit,
    onToggleVolumeNormalization: (Boolean) -> Unit,
    onToggleSkipSilence: (Boolean) -> Unit,
    onToggleShowQualityBadge: (Boolean) -> Unit,
    onToggleAutoFetchLyrics: (Boolean) -> Unit,
    onSelectCooldownHours: (Int) -> Unit,
    onSelectRegion: (String) -> Unit,
    onOpenOutputPicker: () -> Unit,
    onClearStreamCache: () -> Unit,
    onClearLyricsCache: () -> Unit,
    onClearCandidatePool: () -> Unit,
    onClearHistorySelectively: () -> Unit,
    migrationState: com.cadence.music.data.download.DownloadMigrationState = com.cadence.music.data.download.DownloadMigrationState(),
    onMigrateDownloads: () -> Unit = {},
    onSelectContentSource: (com.cadence.music.data.model.ContentSourceMode) -> Unit = {},
    onSelectAccentTheme: (com.cadence.music.data.model.AccentThemeMode) -> Unit = {}
) {
    val extras = LocalCadenceColors.current
    var showClearHistoryConfirm by rememberSaveable { mutableStateOf(false) }
    BackHandler(onBack = onBack)

    if (showClearHistoryConfirm) {
        ClearHistoryConfirmDialog(
            onDismiss = { showClearHistoryConfirm = false },
            onConfirm = {
                showClearHistoryConfirm = false
                onClearHistorySelectively()
            }
        )
    }

    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val isReducedMotion = rememberIsReducedMotion()
    val chipColorSpec = remember(isReducedMotion) {
        if (isReducedMotion) {
            snap()
        } else {
            tween<Color>(MotionTokens.MicroDurationMs, easing = MotionTokens.StandardEaseOut)
        }
    }
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .pointerInput(Unit) {
                detectTapGestures {}
            },
        contentPadding = PaddingValues(
            start = 20.dp,
            end = 20.dp,
            top = 12.dp + statusBarTop,
            bottom = 120.dp + navBarBottom
        ),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item(contentType = "settings_header") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, modifier = Modifier.testTag("settings_back_button")) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = extras.accent
                    )
                }
                Text(
                    text = "Settings",
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }
        }

        // APPEARANCE
        item(contentType = "settings_appearance") {
            SettingsGroupHeader("APPEARANCE")
            Spacer(modifier = Modifier.height(8.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = extras.elevatedSurface
            ) {
                Column {
                    SettingSwitchRow(
                        title = "True OLED Dark Mode",
                        subtitle = "Pure #000000 dark canvas default",
                        checked = prefs.isDarkMode,
                        onCheckedChange = { onToggleDarkMode() },
                        testTag = "settings_dark_mode_switch"
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = extras.hairline)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val supportsMaterialYou = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Accent Theme",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = prefs.accentThemeMode.description,
                                style = MaterialTheme.typography.labelMedium,
                                color = extras.secondaryText
                            )
                        }
                        SegmentedChipRow(
                            options = com.cadence.music.data.model.AccentThemeMode.entries,
                            selectedOption = prefs.accentThemeMode,
                            labelFor = { it.label },
                            keyFor = { it.name },
                            testTagFor = { "settings_accent_theme_${it.name.lowercase()}" },
                            onSelect = onSelectAccentTheme,
                            colorSpec = chipColorSpec,
                            animateSelection = true,
                            enabledFor = { mode ->
                                mode != com.cadence.music.data.model.AccentThemeMode.MATERIAL_YOU || supportsMaterialYou
                            },
                            subLabelFor = { mode ->
                                if (mode == com.cadence.music.data.model.AccentThemeMode.MATERIAL_YOU && !supportsMaterialYou) {
                                    "Android 12+"
                                } else null
                            }
                        )
                    }
                }
            }
        }

        // PLAYBACK & CONTENT
        item(contentType = "settings_playback") {
            SettingsGroupHeader("PLAYBACK & CONTENT")
            Spacer(modifier = Modifier.height(8.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = extras.elevatedSurface
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Content Source",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = prefs.contentSourceMode.description,
                            style = MaterialTheme.typography.labelMedium,
                            color = extras.secondaryText
                        )
                    }
                    SegmentedChipRow(
                        options = com.cadence.music.data.model.ContentSourceMode.entries,
                        selectedOption = prefs.contentSourceMode,
                        labelFor = { mode ->
                            if (mode == com.cadence.music.data.model.ContentSourceMode.OFFICIAL_MUSIC_ONLY) {
                                "Official Music"
                            } else {
                                "Music & Videos"
                            }
                        },
                        keyFor = { it.name },
                        testTagFor = { "settings_content_source_${it.name.lowercase()}" },
                        onSelect = onSelectContentSource,
                        shape = RoundedCornerShape(12.dp),
                        useLargeLabel = true,
                        colorSpec = chipColorSpec
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = extras.elevatedSurface
            ) {
                Column {
                    SettingSwitchRow(
                        title = "Autoplay Infinity Queue",
                        subtitle = "Queue personalized related tracks automatically",
                        checked = prefs.autoplayEnabled,
                        onCheckedChange = { onToggleAutoplay() },
                        testTag = "settings_autoplay_switch"
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = extras.hairline)
                    SettingSwitchRow(
                        title = "Volume Normalization",
                        subtitle = "Even out loudness across songs using audio enhancer",
                        checked = prefs.volumeNormalization,
                        onCheckedChange = { onToggleVolumeNormalization(it) },
                        testTag = "settings_normalization_switch"
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = extras.hairline)
                    SettingSwitchRow(
                        title = "Skip Silence",
                        subtitle = "Automatically trim silent gaps in audio playback",
                        checked = prefs.skipSilence,
                        onCheckedChange = { onToggleSkipSilence(it) },
                        testTag = "settings_skip_silence_switch"
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = extras.hairline)
                    SettingActionRow(
                        title = "Audio Output Device",
                        subtitle = "Active: $currentOutputName",
                        actionLabel = "Switch",
                        onClick = onOpenOutputPicker
                    )
                }
            }
        }

        // STREAMING AUDIO QUALITY
        item(contentType = "settings_stream_quality") {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = extras.elevatedSurface
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Streaming Audio Quality",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Controls codec and bitrate for live streaming",
                            style = MaterialTheme.typography.labelMedium,
                            color = extras.secondaryText
                        )
                    }
                    SegmentedChipRow(
                        options = AudioQualityPreset.entries,
                        selectedOption = prefs.streamingQuality,
                        labelFor = { it.label },
                        keyFor = { it.name },
                        testTagFor = { "settings_stream_quality_${it.name.lowercase()}" },
                        onSelect = onSelectStreamingQuality,
                        colorSpec = chipColorSpec
                    )
                }
            }
        }

        // CROSSFADE
        item(contentType = "settings_crossfade") {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = extras.elevatedSurface
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Crossfade",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Smoothly fade volume between consecutive songs",
                            style = MaterialTheme.typography.labelMedium,
                            color = extras.secondaryText
                        )
                    }
                    SegmentedChipRow(
                        options = AppConfig.CROSSFADE_OPTIONS_SECONDS,
                        selectedOption = prefs.crossfadeSeconds,
                        labelFor = { seconds -> if (seconds == 0) "Off" else "${seconds}s" },
                        keyFor = { it },
                        testTagFor = { "settings_crossfade_$it" },
                        onSelect = onSelectCrossfadeSeconds,
                        colorSpec = chipColorSpec,
                        animateSelection = true
                    )
                }
            }
        }

        // OFFLINE & DOWNLOADS
        item(contentType = "settings_downloads") {
            SettingsGroupHeader("OFFLINE & DOWNLOADS")
            Spacer(modifier = Modifier.height(8.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = extras.elevatedSurface
            ) {
                Column {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Download Quality",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Choose audio quality saved for offline playback",
                                style = MaterialTheme.typography.labelMedium,
                                color = extras.secondaryText
                            )
                        }
                        SegmentedChipRow(
                            options = AudioQualityPreset.entries,
                            selectedOption = prefs.downloadQuality,
                            labelFor = { it.label },
                            keyFor = { it.name },
                            testTagFor = { "settings_download_quality_${it.name.lowercase()}" },
                            onSelect = onSelectDownloadQuality,
                            colorSpec = chipColorSpec
                        )
                    }
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = extras.hairline)
                    SettingSwitchRow(
                        title = "Wi-Fi Only Downloads",
                        subtitle = "Pause offline downloads on cellular data",
                        checked = prefs.wifiOnlyDownloads,
                        onCheckedChange = { onToggleWifiOnlyDownloads(it) },
                        testTag = "settings_wifi_only_switch"
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = extras.hairline)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FolderOpen,
                                contentDescription = "Download location",
                                tint = extras.accent,
                                modifier = Modifier.size(22.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Download Location",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = prefs.downloadLocationLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = extras.secondaryText,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = onChooseDownloadFolder,
                                colors = ButtonDefaults.buttonColors(containerColor = extras.accent),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("settings_choose_folder_button")
                            ) {
                                Text(
                                    text = "Choose Folder",
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            OutlinedButton(
                                onClick = onResetDownloadFolder,
                                enabled = prefs.downloadTreeUri.isNotBlank(),
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = MaterialTheme.colorScheme.onSurface
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("settings_reset_folder_button")
                            ) {
                                Text(
                                    text = "Reset to Default",
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = extras.hairline)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SettingActionRow(
                            title = "Organize Existing Downloads",
                            subtitle = if (migrationState.isRunning) {
                                "Processing ${migrationState.processed}/${migrationState.total}: ${migrationState.currentTitle}"
                            } else {
                                "Move playlist/album songs into subfolders, fix .ext & backfill cover art"
                            },
                            actionLabel = if (migrationState.isRunning) "Working…" else "Organize",
                            onClick = { if (!migrationState.isRunning) onMigrateDownloads() }
                        )
                        if (migrationState.isRunning && migrationState.total > 0) {
                            LinearProgressIndicator(
                                progress = {
                                    (migrationState.processed.toFloat() / migrationState.total.toFloat())
                                        .coerceIn(0f, 1f)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(999.dp)),
                                color = extras.accent,
                                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                            )
                        }
                    }
                }
            }
        }

        // LYRICS & DISPLAY
        item(contentType = "settings_lyrics") {
            SettingsGroupHeader("LYRICS & DISPLAY")
            Spacer(modifier = Modifier.height(8.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = extras.elevatedSurface
            ) {
                Column {
                    SettingSwitchRow(
                        title = "Auto-fetch Synced Lyrics",
                        subtitle = "Load timestamped lyrics from LRCLIB automatically",
                        checked = prefs.autoFetchLyrics,
                        onCheckedChange = { onToggleAutoFetchLyrics(it) },
                        testTag = "settings_lyrics_switch"
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = extras.hairline)
                    SettingSwitchRow(
                        title = "Show Audio Quality Badge",
                        subtitle = "Display codec and bitrate in Now Playing",
                        checked = prefs.showQualityBadge,
                        onCheckedChange = { onToggleShowQualityBadge(it) },
                        testTag = "settings_quality_badge_switch"
                    )
                }
            }
        }

        // DISCOVERY & REGION (full-width card)
        item(contentType = "settings_region") {
            SettingsGroupHeader("DISCOVERY & REGION")
            Spacer(modifier = Modifier.height(8.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = extras.elevatedSurface
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Content Region",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Tunes charts, discovery feeds, and trending mixes",
                            style = MaterialTheme.typography.labelMedium,
                            color = extras.secondaryText
                        )
                    }
                    RegionRows.forEach { rowRegions ->
                        SegmentedChipRow(
                            options = rowRegions,
                            selectedOption = prefs.countryCode,
                            labelFor = { it },
                            keyFor = { it },
                            testTagFor = { "settings_region_${it.lowercase()}" },
                            onSelect = onSelectRegion,
                            colorSpec = chipColorSpec
                        )
                    }
                }
            }
        }

        // RECOMMENDATION COOLDOWN (full-width card)
        item(contentType = "settings_cooldown") {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = extras.elevatedSurface
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Repeat Cooldown Window",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Avoid repeating recently played songs in mixes & Autoplay",
                            style = MaterialTheme.typography.labelMedium,
                            color = extras.secondaryText
                        )
                    }
                    SegmentedChipRow(
                        options = CooldownOptions,
                        selectedOption = CooldownOptions.firstOrNull { it.first == prefs.cooldownHours },
                        labelFor = { it.second },
                        keyFor = { it.first },
                        testTagFor = { "settings_cooldown_${it.first}" },
                        onSelect = { onSelectCooldownHours(it.first) },
                        colorSpec = chipColorSpec
                    )
                }
            }
        }

        // STORAGE & PRIVACY
        item(contentType = "settings_storage") {
            SettingsGroupHeader("STORAGE & PRIVACY")
            Spacer(modifier = Modifier.height(8.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = extras.elevatedSurface
            ) {
                Column {
                    SettingActionRow(
                        title = "Stream URL Cache",
                        subtitle = "Force fresh stream extraction on next play",
                        actionLabel = "Clear",
                        onClick = onClearStreamCache
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = extras.hairline)
                    SettingActionRow(
                        title = "Cached Lyrics",
                        subtitle = "Remove offline synced and plain lyrics",
                        actionLabel = "Clear",
                        onClick = onClearLyricsCache
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = extras.hairline)
                    SettingActionRow(
                        title = "Discovery Pool",
                        subtitle = "Refresh cached related track suggestions",
                        actionLabel = "Clear",
                        onClick = onClearCandidatePool
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = extras.hairline)
                    SettingActionRow(
                        title = "Clear History",
                        subtitle = "Clears listening, search, and recommendation history safely",
                        actionLabel = "Clear",
                        onClick = { showClearHistoryConfirm = true }
                    )
                }
            }
        }

        // ABOUT
        item(contentType = "settings_about") {
            SettingsGroupHeader("ABOUT")
            Spacer(modifier = Modifier.height(8.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = extras.elevatedSurface
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "Cadence v1.0",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Native Android · Media3 ExoPlayer · NewPipeExtractor v0.27.1 · LRCLIB",
                        style = MaterialTheme.typography.labelMedium,
                        color = extras.secondaryText
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsGroupHeader(title: String) {
    val extras = LocalCadenceColors.current
    Text(
        text = title,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        color = extras.secondaryText,
        modifier = Modifier.padding(start = 6.dp)
    )
}

private val RegionRows = listOf(
    listOf("IN", "US", "GB", "CA"),
    listOf("AU", "JP", "DE", "BR")
)

private val CooldownOptions = listOf(
    0 to "Off",
    1 to "1h",
    3 to "3h",
    6 to "6h",
    12 to "12h"
)

@Composable
private fun <T> SegmentedChipRow(
    options: List<T>,
    selectedOption: T?,
    labelFor: (T) -> String,
    keyFor: (T) -> Any,
    testTagFor: (T) -> String,
    onSelect: (T) -> Unit,
    colorSpec: androidx.compose.animation.core.AnimationSpec<Color>,
    shape: RoundedCornerShape = RoundedCornerShape(10.dp),
    useLargeLabel: Boolean = false,
    animateSelection: Boolean = false,
    enabledFor: (T) -> Boolean = { true },
    subLabelFor: ((T) -> String?)? = null
) {
    val extras = LocalCadenceColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEach { option ->
            val key = keyFor(option)
            val isEnabled = enabledFor(option)
            val selected = option == selectedOption && isEnabled
            val subLabel = subLabelFor?.invoke(option)
            val chipInteraction = remember(key) { MutableInteractionSource() }
            val targetBg = when {
                selected -> extras.accent
                !isEnabled -> MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.48f)
                else -> MaterialTheme.colorScheme.surfaceContainerHighest
            }
            val targetFg = when {
                selected -> MaterialTheme.colorScheme.onPrimary
                !isEnabled -> extras.tertiaryText
                else -> MaterialTheme.colorScheme.onSurface
            }
            val containerColor = if (animateSelection) {
                animateColorAsState(
                    targetValue = targetBg,
                    animationSpec = colorSpec,
                    label = "seg_chip_bg_$key"
                ).value
            } else {
                targetBg
            }
            val labelColor = if (animateSelection) {
                animateColorAsState(
                    targetValue = targetFg,
                    animationSpec = colorSpec,
                    label = "seg_chip_fg_$key"
                ).value
            } else {
                targetFg
            }
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .then(
                        if (isEnabled) {
                            Modifier
                                .pressScale(chipInteraction, pressedScale = 0.94f)
                                .clip(shape)
                                .selectable(
                                    selected = selected,
                                    role = Role.RadioButton,
                                    interactionSource = chipInteraction,
                                    indication = androidx.compose.material3.ripple()
                                ) { onSelect(option) }
                        } else {
                            Modifier.clip(shape)
                        }
                    )
                    .testTag(testTagFor(option)),
                shape = shape,
                color = containerColor
            ) {
                Column(
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp)
                ) {
                    Text(
                        text = labelFor(option),
                        style = if (useLargeLabel) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = labelColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!subLabel.isNullOrBlank()) {
                        Text(
                            text = subLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = extras.tertiaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingActionRow(
    title: String,
    subtitle: String,
    actionLabel: String,
    onClick: () -> Unit
) {
    val extras = LocalCadenceColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelMedium,
                color = extras.secondaryText
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = actionLabel,
            style = MaterialTheme.typography.labelLarge,
            color = extras.accent,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    val extras = LocalCadenceColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = onCheckedChange
            )
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelMedium,
                color = extras.secondaryText
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = extras.accent
            )
        )
    }
}
