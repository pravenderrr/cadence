package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.cadence.music.CadenceApp
import com.cadence.music.ui.components.AddToPlaylistDialog
import com.cadence.music.ui.components.MiniPlayer
import com.cadence.music.ui.components.NowPlayingSheet
import com.cadence.music.ui.components.OfflinePillBanner
import com.cadence.music.ui.screens.ArtistDetailScreen
import com.cadence.music.ui.screens.HomeScreen
import com.cadence.music.ui.screens.LibraryScreen
import com.cadence.music.ui.screens.NewScreen
import com.cadence.music.ui.screens.PlaylistDetailScreen
import com.cadence.music.ui.screens.RadioScreen
import com.cadence.music.ui.screens.SearchScreen
import com.cadence.music.ui.screens.SettingsScreen
import com.cadence.music.ui.theme.CadenceTheme
import com.cadence.music.ui.theme.LocalCadenceColors
import com.cadence.music.ui.viewmodel.CadenceTab
import com.cadence.music.ui.viewmodel.LibraryFilter
import com.cadence.music.ui.viewmodel.MainViewModel
import com.cadence.music.ui.viewmodel.MainViewModelFactory
import com.cadence.music.util.LocalAudioStorage

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val appContainer = (application as CadenceApp).container
        setContent {
            val viewModel: MainViewModel = viewModel(factory = MainViewModelFactory(appContainer))
            val prefs by viewModel.userPrefs.collectAsStateWithLifecycle()

            CadenceTheme(darkTheme = prefs.isDarkMode) {
                val view = LocalView.current
                SideEffect {
                    val window = this@MainActivity.window
                    val insetsController = WindowCompat.getInsetsController(window, view)
                    insetsController.isAppearanceLightStatusBars = !prefs.isDarkMode
                    insetsController.isAppearanceLightNavigationBars = !prefs.isDarkMode
                }

                CadenceNotificationPermissionRequest()
                CadenceRoot(viewModel = viewModel)
            }
        }
    }
}

@Composable
private fun CadenceNotificationPermissionRequest() {
    val context = LocalContext.current
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val launcher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { _ -> }

        LaunchedEffect(Unit) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}

@Composable
private fun CadenceRoot(viewModel: MainViewModel) {
    val context = LocalContext.current
    val extras = LocalCadenceColors.current

    val prefs by viewModel.userPrefs.collectAsStateWithLifecycle()
    val activeTab by viewModel.activeTab.collectAsStateWithLifecycle()
    val playback by viewModel.playback.collectAsStateWithLifecycle()
    val favoriteIds by viewModel.favoriteIds.collectAsStateWithLifecycle()
    val favorites by viewModel.favorites.collectAsStateWithLifecycle()
    val recentHistory by viewModel.recentHistory.collectAsStateWithLifecycle()
    val savedArtists by viewModel.savedArtists.collectAsStateWithLifecycle()
    val savedArtistKeys by viewModel.savedArtistKeys.collectAsStateWithLifecycle()
    val savedAlbums by viewModel.savedAlbums.collectAsStateWithLifecycle()
    val savedAlbumUrls by viewModel.savedAlbumUrls.collectAsStateWithLifecycle()
    val pinnedAlbumUrls by viewModel.pinnedAlbumUrls.collectAsStateWithLifecycle()
    val localPlaylists by viewModel.localPlaylists.collectAsStateWithLifecycle()
    val playlistTrackCounts by viewModel.playlistTrackCounts.collectAsStateWithLifecycle()
    val playlistPreviews by viewModel.playlistPreviews.collectAsStateWithLifecycle()
    val playlistListSort by viewModel.playlistListSort.collectAsStateWithLifecycle()
    val selectedPlaylistIdsForDialog by viewModel.selectedPlaylistIdsForDialog.collectAsStateWithLifecycle()
    val playlistSuggestions by viewModel.playlistSuggestions.collectAsStateWithLifecycle()
    val isLoadingSuggestions by viewModel.isLoadingSuggestions.collectAsStateWithLifecycle()
    val addMusicQuery by viewModel.addMusicQuery.collectAsStateWithLifecycle()
    val addMusicResults by viewModel.addMusicResults.collectAsStateWithLifecycle()
    val isSearchingAddMusic by viewModel.isSearchingAddMusic.collectAsStateWithLifecycle()

    val homeFeed by viewModel.homeFeed.collectAsStateWithLifecycle()
    val isLoadingHome by viewModel.isLoadingHome.collectAsStateWithLifecycle()
    val homeError by viewModel.homeError.collectAsStateWithLifecycle()

    val newFeed by viewModel.newFeed.collectAsStateWithLifecycle()
    val isLoadingNew by viewModel.isLoadingNew.collectAsStateWithLifecycle()
    val newError by viewModel.newError.collectAsStateWithLifecycle()

    val radioStations by viewModel.radioStations.collectAsStateWithLifecycle()

    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val searchSuggestions by viewModel.searchSuggestions.collectAsStateWithLifecycle()
    val searchFilter by viewModel.searchFilter.collectAsStateWithLifecycle()
    val searchResults by viewModel.searchResults.collectAsStateWithLifecycle()
    val isSearching by viewModel.isSearching.collectAsStateWithLifecycle()
    val hasSearched by viewModel.hasSearched.collectAsStateWithLifecycle()
    val searchError by viewModel.searchError.collectAsStateWithLifecycle()

    val libraryFilter by viewModel.libraryFilter.collectAsStateWithLifecycle()
    val artistDetail by viewModel.artistDetail.collectAsStateWithLifecycle()
    val playlistDetail by viewModel.playlistDetail.collectAsStateWithLifecycle()
    val showNowPlaying by viewModel.showNowPlaying.collectAsStateWithLifecycle()
    val showSettings by viewModel.showSettings.collectAsStateWithLifecycle()
    val trackForPlaylist by viewModel.trackForPlaylistDialog.collectAsStateWithLifecycle()
    val toastMessage by viewModel.toastMessage.collectAsStateWithLifecycle()

    val isOnline by viewModel.isOnline.collectAsStateWithLifecycle()
    val downloads by viewModel.downloads.collectAsStateWithLifecycle()
    val downloadMap by viewModel.downloadMap.collectAsStateWithLifecycle()
    val totalDownloadBytes by viewModel.totalDownloadBytes.collectAsStateWithLifecycle()
    val recentSearches by viewModel.recentSearches.collectAsStateWithLifecycle()

    val isRefreshingHome by viewModel.isRefreshingHome.collectAsStateWithLifecycle()
    val isRefreshingNew by viewModel.isRefreshingNew.collectAsStateWithLifecycle()
    val isRefreshingRadio by viewModel.isRefreshingRadio.collectAsStateWithLifecycle()
    val isRefreshingLibrary by viewModel.isRefreshingLibrary.collectAsStateWithLifecycle()
    val isRefreshingSearch by viewModel.isRefreshingSearch.collectAsStateWithLifecycle()
    val isRefreshingPlaylist by viewModel.isRefreshingPlaylist.collectAsStateWithLifecycle()
    val isRefreshingArtist by viewModel.isRefreshingArtist.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(toastMessage) {
        val msg = toastMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearToast()
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            val granted = runCatching {
                context.contentResolver.takePersistableUriPermission(treeUri, flags)
            }.isSuccess
            if (granted) {
                val label = LocalAudioStorage.friendlyFolderLabel(context, treeUri.toString())
                viewModel.setDownloadLocation(treeUri.toString(), label)
            } else {
                viewModel.showToast("Could not persist access to that folder.")
            }
        }
    }

    val bottomContentPadding = if (playback.currentTrack != null) 168.dp else 96.dp

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
        // Primary 4-tab content area (+ optional offline pill banner)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars)
        ) {
            AnimatedVisibility(visible = !isOnline) {
                OfflinePillBanner(
                    onOpenDownloads = {
                        viewModel.selectTab(CadenceTab.LIBRARY, resetLibraryRoot = false)
                        viewModel.setLibraryFilter(LibraryFilter.DOWNLOADED)
                    }
                )
            }
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (activeTab) {
                CadenceTab.HOME -> HomeScreen(
                    feed = homeFeed,
                    isLoading = isLoadingHome,
                    errorMessage = homeError,
                    currentTrackId = playback.currentTrack?.id,
                    favoriteIds = favoriteIds,
                    bottomContentPadding = bottomContentPadding,
                    onRetry = viewModel::loadHomeFeed,
                    onOpenRadio = { viewModel.selectTab(CadenceTab.RADIO) },
                    onOpenSettings = viewModel::openSettings,
                    onToggleTheme = viewModel::toggleDarkMode,
                    onPlayTracks = { list, idx, src ->
                        viewModel.playerController.playTracks(list, idx, src)
                    },
                    onPlayNext = viewModel.playerController::enqueueNext,
                    onAddToQueue = viewModel.playerController::addToQueue,
                    onToggleFavorite = viewModel::toggleFavorite,
                    onAddToPlaylist = viewModel::requestAddToPlaylist,
                    onDislike = viewModel::dislikeTrack,
                    onOpenArtist = { t -> viewModel.openArtist(t.artist, t.uploaderUrl) },
                    onOpenPlaylist = viewModel::openPlaylist,
                    onPlayStation = viewModel::playRadioStation,
                    downloadMap = downloadMap,
                    isRefreshing = isRefreshingHome,
                    onRefresh = viewModel::refreshHome,
                    onDownloadTrack = { t -> viewModel.downloadTrack(t) },
                    onCancelDownload = viewModel::cancelDownload,
                    onRetryDownload = viewModel::retryDownload,
                    onDeleteDownload = viewModel::deleteDownload
                )

                CadenceTab.NEW -> NewScreen(
                    feed = newFeed,
                    isLoading = isLoadingNew,
                    errorMessage = newError,
                    currentTrackId = playback.currentTrack?.id,
                    favoriteIds = favoriteIds,
                    bottomContentPadding = bottomContentPadding,
                    onRetry = viewModel::loadNewFeed,
                    onPlayTracks = { list, idx, src ->
                        viewModel.playerController.playTracks(list, idx, src)
                    },
                    onPlayNext = viewModel.playerController::enqueueNext,
                    onAddToQueue = viewModel.playerController::addToQueue,
                    onToggleFavorite = viewModel::toggleFavorite,
                    onAddToPlaylist = viewModel::requestAddToPlaylist,
                    onDislike = viewModel::dislikeTrack,
                    onOpenArtist = { t -> viewModel.openArtist(t.artist, t.uploaderUrl) },
                    onSelectMood = viewModel::playMoodGenre,
                    downloadMap = downloadMap,
                    isRefreshing = isRefreshingNew,
                    onRefresh = viewModel::refreshNew,
                    onDownloadTrack = { t -> viewModel.downloadTrack(t) },
                    onCancelDownload = viewModel::cancelDownload,
                    onRetryDownload = viewModel::retryDownload,
                    onDeleteDownload = viewModel::deleteDownload
                )

                CadenceTab.RADIO -> RadioScreen(
                    stations = radioStations,
                    bottomContentPadding = bottomContentPadding,
                    onPlayStation = viewModel::playRadioStation,
                    onBack = { viewModel.selectTab(CadenceTab.HOME) },
                    isRefreshing = isRefreshingRadio,
                    onRefresh = viewModel::refreshRadio
                )

                CadenceTab.LIBRARY -> LibraryScreen(
                    filter = libraryFilter,
                    favorites = favorites,
                    recentHistory = recentHistory,
                    savedArtists = savedArtists,
                    savedAlbums = savedAlbums,
                    playlists = localPlaylists,
                    playlistTrackCounts = playlistTrackCounts,
                    playlistPreviews = playlistPreviews,
                    playlistListSort = playlistListSort,
                    currentTrackId = playback.currentTrack?.id,
                    favoriteIds = favoriteIds,
                    bottomContentPadding = bottomContentPadding,
                    onSelectFilter = viewModel::setLibraryFilter,
                    onSelectPlaylistSort = viewModel::setPlaylistListSort,
                    onCreatePlaylist = { name -> viewModel.createPlaylist(name, null) },
                    onTogglePinPlaylist = viewModel::togglePinPlaylist,
                    onRenamePlaylist = viewModel::renamePlaylist,
                    onDeletePlaylist = viewModel::deletePlaylist,
                    onTogglePinAlbum = viewModel::togglePinAlbum,
                    onRemoveSavedAlbum = viewModel::removeSavedAlbum,
                    onRemoveSavedArtist = viewModel::removeSavedArtist,
                    onClearHistory = viewModel::clearHistorySelectively,
                    onOpenPlaylist = viewModel::openPlaylist,
                    onOpenSavedArtist = { artist ->
                        viewModel.openArtist(artist.name, artist.channelUrl, artist.avatarUrl)
                    },
                    onPlayTracks = { list, idx, src ->
                        viewModel.playerController.playTracks(list, idx, src)
                    },
                    onPlayNext = viewModel.playerController::enqueueNext,
                    onAddToQueue = viewModel.playerController::addToQueue,
                    onToggleFavorite = viewModel::toggleFavorite,
                    onAddToPlaylist = viewModel::requestAddToPlaylist,
                    onDislike = viewModel::dislikeTrack,
                    onOpenArtistByName = { name -> viewModel.openArtist(name) },
                    downloads = downloads,
                    downloadMap = downloadMap,
                    totalDownloadBytes = totalDownloadBytes,
                    isRefreshing = isRefreshingLibrary,
                    onRefresh = viewModel::refreshLibrary,
                    onDownloadTrack = { t -> viewModel.downloadTrack(t) },
                    onCancelDownload = viewModel::cancelDownload,
                    onRetryDownload = viewModel::retryDownload,
                    onDeleteDownload = viewModel::deleteDownload,
                    onDeleteCollectionDownloads = viewModel::deleteCollectionDownloads,
                    onDeleteAllDownloads = viewModel::deleteAllDownloads,
                    onOpenDownloadedCollection = viewModel::openDownloadedCollection
                )

                CadenceTab.SEARCH -> SearchScreen(
                    query = searchQuery,
                    suggestions = searchSuggestions,
                    filter = searchFilter,
                    results = searchResults,
                    isSearching = isSearching,
                    hasSearched = hasSearched,
                    errorMessage = searchError,
                    moods = newFeed.moodsAndGenres,
                    currentTrackId = playback.currentTrack?.id,
                    favoriteIds = favoriteIds,
                    bottomContentPadding = bottomContentPadding,
                    onQueryChange = viewModel::onSearchQueryChanged,
                    onSubmitSearch = viewModel::executeSearch,
                    onClearSearch = viewModel::clearSearch,
                    onSelectFilter = viewModel::setSearchFilter,
                    onSelectMood = viewModel::playMoodGenre,
                    onPlayTracks = { list, idx, src ->
                        viewModel.playerController.playTracks(list, idx, src)
                    },
                    onPlayNext = viewModel.playerController::enqueueNext,
                    onAddToQueue = viewModel.playerController::addToQueue,
                    onToggleFavorite = viewModel::toggleFavorite,
                    onAddToPlaylist = viewModel::requestAddToPlaylist,
                    onDislike = viewModel::dislikeTrack,
                    onOpenArtist = { a -> viewModel.openArtist(a.name, a.channelUrl, a.avatarUrl) },
                    onOpenArtistByName = { name -> viewModel.openArtist(name) },
                    onOpenPlaylist = viewModel::openPlaylist,
                    recentSearches = recentSearches,
                    onDeleteRecentSearch = viewModel::deleteSearchHistory,
                    onClearRecentSearches = viewModel::clearSearchHistory,
                    downloadMap = downloadMap,
                    isRefreshing = isRefreshingSearch,
                    onRefresh = viewModel::refreshSearch,
                    onDownloadTrack = { t -> viewModel.downloadTrack(t) },
                    onCancelDownload = viewModel::cancelDownload,
                    onRetryDownload = viewModel::retryDownload,
                    onDeleteDownload = viewModel::deleteDownload
                )
            }
            }
        }

        // Secondary overlays: Artist Detail, Playlist Detail, Settings
        AnimatedVisibility(
            visible = playlistDetail != null,
            enter = fadeIn() + slideInVertically { it / 6 },
            exit = fadeOut() + slideOutVertically { it / 6 }
        ) {
            playlistDetail?.let { detail ->
                PlaylistDetailScreen(
                    state = detail,
                    currentTrackId = playback.currentTrack?.id,
                    favoriteIds = favoriteIds,
                    suggestedTracks = playlistSuggestions,
                    isLoadingSuggestions = isLoadingSuggestions,
                    addMusicQuery = addMusicQuery,
                    addMusicResults = addMusicResults,
                    isSearchingAddMusic = isSearchingAddMusic,
                    isSavedAlbum = detail.summary.url in savedAlbumUrls,
                    isPinnedAlbum = detail.summary.url in pinnedAlbumUrls,
                    onToggleSaveAlbum = viewModel::toggleSaveAlbum,
                    onTogglePinAlbum = viewModel::togglePinAlbum,
                    onBack = viewModel::closePlaylist,
                    onTogglePinPlaylist = viewModel::togglePinPlaylist,
                    onRenamePlaylist = viewModel::renamePlaylist,
                    onSelectWallTheme = viewModel::setPlaylistCoverTheme,
                    onDeletePlaylist = viewModel::deletePlaylist,
                    onChangeTrackSort = viewModel::setPlaylistTrackSort,
                    onMoveTrack = viewModel::moveTrackInPlaylist,
                    onRemoveTrack = viewModel::removeTrackFromLocalPlaylist,
                    onAddMusicQueryChange = viewModel::onAddMusicQueryChanged,
                    onSubmitAddMusicSearch = viewModel::executeAddMusicSearch,
                    onClearAddMusicSearch = viewModel::clearAddMusicSearch,
                    onQuickAddTrack = viewModel::addTrackToOpenPlaylist,
                    onRefreshSuggestions = { viewModel.loadPlaylistSuggestions(forceRefresh = true) },
                    onPlayTracks = { list, idx, src ->
                        viewModel.playerController.playTracks(list, idx, src)
                    },
                    onPlayNext = viewModel.playerController::enqueueNext,
                    onAddToQueue = viewModel.playerController::addToQueue,
                    onToggleFavorite = viewModel::toggleFavorite,
                    onAddToPlaylist = viewModel::requestAddToPlaylist,
                    onDislike = viewModel::dislikeTrack,
                    onOpenArtist = { t -> viewModel.openArtist(t.artist, t.uploaderUrl) },
                    downloadMap = downloadMap,
                    isRefreshing = isRefreshingPlaylist,
                    onRefresh = viewModel::refreshPlaylist,
                    onDownloadTrack = { t, colId, colTitle -> viewModel.downloadTrack(t, colId, colTitle) },
                    onDownloadAll = { tracks, colId, colTitle -> viewModel.downloadCollection(tracks, colId, colTitle) },
                    onDeleteCollectionDownloads = viewModel::deleteCollectionDownloads,
                    onCancelDownload = viewModel::cancelDownload,
                    onRetryDownload = viewModel::retryDownload,
                    onDeleteDownload = viewModel::deleteDownload
                )
            }
        }

        AnimatedVisibility(
            visible = artistDetail != null,
            enter = fadeIn() + slideInVertically { it / 6 },
            exit = fadeOut() + slideOutVertically { it / 6 }
        ) {
            artistDetail?.let { detail ->
                ArtistDetailScreen(
                    state = detail,
                    currentTrackId = playback.currentTrack?.id,
                    favoriteIds = favoriteIds,
                    isSaved = detail.artist.name.trim().lowercase() in savedArtistKeys,
                    onToggleSaveArtist = { viewModel.toggleSaveArtist(detail.artist) },
                    onBack = viewModel::closeArtist,
                    onPlayTracks = { list, idx, src ->
                        viewModel.playerController.playTracks(list, idx, src)
                    },
                    onPlayNext = viewModel.playerController::enqueueNext,
                    onAddToQueue = viewModel.playerController::addToQueue,
                    onToggleFavorite = viewModel::toggleFavorite,
                    onAddToPlaylist = viewModel::requestAddToPlaylist,
                    onDislike = viewModel::dislikeTrack,
                    downloadMap = downloadMap,
                    isRefreshing = isRefreshingArtist,
                    onRefresh = viewModel::refreshArtist,
                    onDownloadTrack = { t -> viewModel.downloadTrack(t) },
                    onCancelDownload = viewModel::cancelDownload,
                    onRetryDownload = viewModel::retryDownload,
                    onDeleteDownload = viewModel::deleteDownload
                )
            }
        }

        AnimatedVisibility(
            visible = showSettings,
            enter = fadeIn() + slideInVertically { it / 6 },
            exit = fadeOut() + slideOutVertically { it / 6 }
        ) {
            SettingsScreen(
                prefs = prefs,
                currentOutputName = playback.currentOutputName,
                onBack = viewModel::closeSettings,
                onToggleDarkMode = viewModel::toggleDarkMode,
                onToggleAutoplay = viewModel.playerController::toggleAutoplay,
                onSelectStreamingQuality = viewModel::setStreamingQuality,
                onSelectDownloadQuality = viewModel::setDownloadQuality,
                onToggleWifiOnlyDownloads = viewModel::setWifiOnlyDownloads,
                onChooseDownloadFolder = { folderPickerLauncher.launch(null) },
                onResetDownloadFolder = viewModel::resetDownloadLocation,
                onSelectCrossfadeSeconds = viewModel::setCrossfadeSeconds,
                onToggleVolumeNormalization = viewModel::setVolumeNormalization,
                onToggleSkipSilence = viewModel::setSkipSilence,
                onToggleShowQualityBadge = viewModel::setShowQualityBadge,
                onToggleAutoFetchLyrics = viewModel::setAutoFetchLyrics,
                onSelectCooldownHours = viewModel::setCooldownHours,
                onSelectRegion = viewModel::setCountryCode,
                onOpenOutputPicker = { viewModel.openAudioOutputPicker(context) },
                onClearStreamCache = viewModel::clearStreamCache,
                onClearLyricsCache = viewModel::clearLyricsCache,
                onClearCandidatePool = viewModel::clearCandidatePool,
                onClearHistorySelectively = viewModel::clearHistorySelectively
            )
        }

        // Bottom Chrome: Floating Mini-Player + Translucent 5-Tab Bottom Navigation
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
        ) {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            ) { data ->
                Snackbar(
                    containerColor = extras.elevatedSurface,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(data.visuals.message, style = MaterialTheme.typography.bodyMedium)
                }
            }

            AnimatedVisibility(
                visible = playback.currentTrack != null && !showNowPlaying && !showSettings,
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut()
            ) {
                Box(modifier = Modifier.padding(bottom = 8.dp)) {
                    MiniPlayer(
                        playback = playback,
                        onExpand = viewModel::openNowPlaying,
                        onPlayPause = viewModel.playerController::togglePlayPause,
                        onNext = viewModel.playerController::skipToNext
                    )
                }
            }

            TranslucentBottomNavBar(
                activeTab = activeTab,
                onSelectTab = { tab ->
                    viewModel.selectTab(tab)
                }
            )
        }

        // Full-Screen Now Playing Sheet with Spring Expansion
        AnimatedVisibility(
            visible = showNowPlaying && playback.currentTrack != null,
            enter = slideInVertically(
                initialOffsetY = { it },
                animationSpec = spring(dampingRatio = 0.86f, stiffness = 260f)
            ) + fadeIn(),
            exit = slideOutVertically(
                targetOffsetY = { it },
                animationSpec = spring(dampingRatio = 0.9f, stiffness = 300f)
            ) + fadeOut()
        ) {
            NowPlayingSheet(
                playback = playback,
                isFavorite = playback.currentTrack?.id in favoriteIds,
                recentHistory = recentHistory,
                onDismiss = viewModel::closeNowPlaying,
                onPlayPause = viewModel.playerController::togglePlayPause,
                onNext = viewModel.playerController::skipToNext,
                onPrevious = viewModel.playerController::skipToPrevious,
                onSeek = viewModel.playerController::seekTo,
                onToggleFavorite = viewModel::toggleFavorite,
                onDislike = viewModel::dislikeTrack,
                onAddToPlaylist = viewModel::requestAddToPlaylist,
                onOpenArtist = { t -> viewModel.openArtist(t.artist, t.uploaderUrl) },
                onRetryStream = viewModel.playerController::retryCurrentTrack,
                onVolumeChange = viewModel.playerController::setVolumeFraction,
                onOpenOutputPicker = { viewModel.openAudioOutputPicker(context) },
                onToggleShuffle = viewModel.playerController::toggleShuffle,
                onCycleRepeat = viewModel.playerController::cycleRepeatMode,
                onToggleAutoplay = viewModel.playerController::toggleAutoplay,
                onJumpToQueueIndex = viewModel.playerController::jumpToQueueIndex,
                onMoveQueueItem = viewModel.playerController::moveQueueItem,
                onRemoveQueueItem = viewModel.playerController::removeFromQueue,
                onPlayHistoryTrack = { t -> viewModel.playerController.playSingleTrack(t, "history") },
                showQualityBadge = prefs.showQualityBadge,
                downloadState = playback.currentTrack?.id?.let { downloadMap[it] },
                onDownloadTrack = { t -> viewModel.downloadTrack(t) },
                onDeleteDownload = viewModel::deleteDownload,
                onSetSleepTimerMinutes = viewModel::setSleepTimerMinutes,
                onSetSleepTimerEndOfTrack = viewModel::setSleepTimerEndOfTrack,
                onCancelSleepTimer = viewModel::cancelSleepTimer
            )
        }

        // Add to Playlist modal dialog with pre-checked checkboxes
        trackForPlaylist?.let { track ->
            AddToPlaylistDialog(
                track = track,
                playlists = localPlaylists,
                initialSelectedIds = selectedPlaylistIdsForDialog,
                onDismiss = viewModel::dismissAddToPlaylist,
                onSaveSelection = { ids -> viewModel.saveTrackPlaylists(track, ids) },
                onCreateNewAndSelect = { name ->
                    viewModel.createPlaylist(name, initialTrack = null, alsoSelectInDialog = true)
                }
            )
        }
        }
    }
}

@Composable
private fun TranslucentBottomNavBar(
    activeTab: CadenceTab,
    onSelectTab: (CadenceTab) -> Unit
) {
    val extras = LocalCadenceColors.current
    val navTabs = listOf(
        CadenceTab.HOME,
        CadenceTab.NEW,
        CadenceTab.SEARCH,   // Search placed where Radio used to be
        CadenceTab.LIBRARY
    )
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .border(width = 0.5.dp, color = extras.hairline),
        color = extras.glassSurface
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .height(62.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceAround
        ) {
            navTabs.forEach { tab ->
                val selected = tab == activeTab
                val icon: ImageVector = when (tab) {
                    CadenceTab.HOME -> if (selected) Icons.Rounded.Home else Icons.Outlined.Home
                    CadenceTab.NEW -> if (selected) Icons.Rounded.GridView else Icons.Outlined.GridView
                    CadenceTab.SEARCH -> if (selected) Icons.Rounded.Search else Icons.Outlined.Search
                    CadenceTab.LIBRARY -> if (selected) Icons.Rounded.LibraryMusic else Icons.Outlined.LibraryMusic
                    CadenceTab.RADIO -> Icons.Rounded.Home
                }
                val tint = if (selected) extras.accent else extras.secondaryText

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .height(54.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onSelectTab(tab) }
                        .testTag("nav_tab_${tab.name.lowercase()}"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = tab.label,
                        tint = tint,
                        modifier = Modifier.size(24.dp)
                    )
                    Text(
                        text = tab.label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = tint,
                        maxLines = 1
                    )
                }
            }
        }
    }
}
