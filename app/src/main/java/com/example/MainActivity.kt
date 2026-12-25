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
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.cadence.music.CadenceApp
import com.cadence.music.data.model.ArtistDetailState
import com.cadence.music.data.model.PlaylistDetailState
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
import com.cadence.music.ui.theme.MotionTokens
import com.cadence.music.ui.theme.ProvideCadenceMotionLocals
import com.cadence.music.ui.theme.pressScale
import com.cadence.music.ui.theme.rememberIsReducedMotion
import com.cadence.music.ui.viewmodel.CadenceTab
import com.cadence.music.ui.viewmodel.LibraryFilter
import com.cadence.music.ui.viewmodel.MainViewModel
import com.cadence.music.ui.viewmodel.MainViewModelFactory
import com.cadence.music.util.LocalAudioStorage

class MainActivity : ComponentActivity() {
    private val incomingIntentState = androidx.compose.runtime.mutableStateOf<Pair<Intent, Boolean>?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null && intent != null) {
            incomingIntentState.value = intent to false
        }

        val appContainer = (application as CadenceApp).container
        setContent {
            val viewModel: MainViewModel = viewModel(factory = MainViewModelFactory(appContainer))
            val prefs by viewModel.userPrefs.collectAsStateWithLifecycle()
            val playbackForTheme by viewModel.playback.collectAsStateWithLifecycle()
            val context = LocalContext.current

            val pendingIntentPair = incomingIntentState.value
            LaunchedEffect(pendingIntentPair) {
                if (pendingIntentPair != null) {
                    val (incoming, fromNewIntent) = pendingIntentPair
                    viewModel.handleIncomingIntent(incoming, allowDuplicate = fromNewIntent)
                    incomingIntentState.value = null
                }
            }

            var dynamicSeedColor by remember { mutableStateOf<Color?>(null) }
            val currentArtUrl = playbackForTheme.currentTrack?.artworkUrl.orEmpty()
            LaunchedEffect(prefs.accentThemeMode, currentArtUrl) {
                if (prefs.accentThemeMode != com.cadence.music.data.model.AccentThemeMode.TRACK_ADAPTIVE ||
                    currentArtUrl.isBlank()
                ) {
                    dynamicSeedColor = null
                    return@LaunchedEffect
                }
                val palette = com.cadence.music.util.PaletteCache.extractFor(
                    context = context,
                    artworkUrl = currentArtUrl,
                    defaultVibrant = 0xFFFF2D55.toInt(),
                    defaultDarkVibrant = 0xFF420816.toInt(),
                    defaultDarkMuted = 0xFF1C1C1E.toInt()
                )
                dynamicSeedColor = palette?.let { Color(it.vibrant) }
            }

            CadenceTheme(
                darkTheme = prefs.isDarkMode,
                accentThemeMode = prefs.accentThemeMode,
                dynamicSeedColor = dynamicSeedColor
            ) {
                val view = LocalView.current
                LaunchedEffect(prefs.isDarkMode) {
                    val window = this@MainActivity.window
                    val insetsController = WindowCompat.getInsetsController(window, view)
                    insetsController.isAppearanceLightStatusBars = !prefs.isDarkMode
                    insetsController.isAppearanceLightNavigationBars = !prefs.isDarkMode
                }

                CadenceNotificationPermissionRequest()
                ProvideCadenceMotionLocals {
                    CadenceRoot(viewModel = viewModel)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        incomingIntentState.value = intent to true
    }

    override fun onResume() {
        super.onResume()
        (application as CadenceApp).container.playerController.onAppResumed()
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

    val artistDetail by viewModel.artistDetail.collectAsStateWithLifecycle()
    val playlistDetail by viewModel.playlistDetail.collectAsStateWithLifecycle()
    val showNowPlaying by viewModel.showNowPlaying.collectAsStateWithLifecycle()
    val showSettings by viewModel.showSettings.collectAsStateWithLifecycle()
    val trackForPlaylist by viewModel.trackForPlaylistDialog.collectAsStateWithLifecycle()
    val toastMessage by viewModel.toastMessage.collectAsStateWithLifecycle()
    val snackbarEvent by viewModel.snackbarEvent.collectAsStateWithLifecycle()
    val sharedLinkState by viewModel.sharedLinkState.collectAsStateWithLifecycle()
    val isOnline by viewModel.isOnline.collectAsStateWithLifecycle()

    // Retain last non-null overlay payloads via LaunchedEffect so exit animations slide out actual content
    var lastPlaylistDetail by remember { mutableStateOf<PlaylistDetailState?>(null) }
    LaunchedEffect(playlistDetail) {
        if (playlistDetail != null) lastPlaylistDetail = playlistDetail
    }
    var lastArtistDetail by remember { mutableStateOf<ArtistDetailState?>(null) }
    LaunchedEffect(artistDetail) {
        if (artistDetail != null) lastArtistDetail = artistDetail
    }
    var lastNowPlayingTrack by remember { mutableStateOf<com.cadence.music.data.model.Track?>(null) }
    val currentTrack = playback.currentTrack
    LaunchedEffect(currentTrack) {
        if (currentTrack != null) lastNowPlayingTrack = currentTrack
    }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(toastMessage) {
        val msg = toastMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearToast()
    }
    LaunchedEffect(snackbarEvent?.id) {
        val event = snackbarEvent ?: return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = event.message,
            actionLabel = event.actionLabel,
            duration = androidx.compose.material3.SnackbarDuration.Long
        )
        if (result == androidx.compose.material3.SnackbarResult.ActionPerformed) {
            event.onAction()
        }
        viewModel.clearSnackbarEvent(event.id)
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

    // Hoisted above AnimatedContent so switching tabs preserves scroll position
    val homeListState = rememberLazyListState()
    val newListState = rememberLazyListState()
    val searchListState = rememberLazyListState()
    val libraryListState = rememberLazyListState()
    val libraryGridState = rememberLazyGridState()

    val isReducedMotion = rememberIsReducedMotion()
    val navBarBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val chromeBottomPadding = navBarBottomPadding + 62.dp +
        (if (playback.currentTrack != null) 74.dp else 0.dp)
    // IME clearance is handled strictly inside SearchScreen's ↑ button layout-phase offset {}
    // so keyboard animation frames never recompose CadenceRoot or inactive tabs.
    val searchScrollTopBottomPadding = (chromeBottomPadding + 14.dp).coerceAtLeast(0.dp)
    val bottomContentPadding = (chromeBottomPadding + 32.dp).coerceAtLeast(0.dp)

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
            AnimatedVisibility(
                visible = !isOnline,
                enter = fadeIn(MotionTokens.enterTweenFloat(isReducedMotion, MotionTokens.ContentSwapDurationMs)) +
                    expandVertically(
                        if (isReducedMotion) androidx.compose.animation.core.snap()
                        else tween(MotionTokens.ContentSwapDurationMs, easing = MotionTokens.StandardEaseOut)
                    ),
                exit = fadeOut(MotionTokens.exitTweenFloat(isReducedMotion, MotionTokens.ContentExitDurationMs)) +
                    shrinkVertically(
                        if (isReducedMotion) androidx.compose.animation.core.snap()
                        else tween(MotionTokens.ContentExitDurationMs, easing = MotionTokens.ExitEaseIn)
                    )
            ) {
                OfflinePillBanner(
                    onOpenDownloads = {
                        viewModel.selectTab(CadenceTab.LIBRARY, resetLibraryRoot = false)
                        viewModel.setLibraryFilter(LibraryFilter.DOWNLOADED)
                    }
                )
            }
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            AnimatedContent(
                targetState = activeTab,
                transitionSpec = {
                    val enterFade = fadeIn(MotionTokens.enterTweenFloat(isReducedMotion, MotionTokens.ContentSwapDurationMs))
                    val enterScale = if (isReducedMotion) {
                        enterFade
                    } else {
                        enterFade + scaleIn(
                            initialScale = 0.985f,
                            animationSpec = tween(MotionTokens.ContentSwapDurationMs, easing = MotionTokens.StandardEaseOut)
                        )
                    }
                    enterScale togetherWith fadeOut(MotionTokens.exitTweenFloat(isReducedMotion, MotionTokens.ContentExitDurationMs))
                },
                label = "main_tab_transition"
            ) { tab ->
            when (tab) {
                CadenceTab.HOME -> {
                    val homeFeed by viewModel.homeFeed.collectAsStateWithLifecycle()
                    val isLoadingHome by viewModel.isLoadingHome.collectAsStateWithLifecycle()
                    val homeError by viewModel.homeError.collectAsStateWithLifecycle()
                    val isRefreshingHome by viewModel.isRefreshingHome.collectAsStateWithLifecycle()
                    val homeReselectTick by viewModel.homeReselectTick.collectAsStateWithLifecycle()
                    val homeDownloadMap by viewModel.downloadMap.collectAsStateWithLifecycle()
                    HomeScreen(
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
                        downloadMap = homeDownloadMap,
                        isRefreshing = isRefreshingHome,
                        onRefresh = viewModel::refreshHome,
                        onDownloadTrack = { t -> viewModel.downloadTrack(t) },
                        onCancelDownload = viewModel::cancelDownload,
                        onRetryDownload = viewModel::retryDownload,
                        onDeleteDownload = viewModel::deleteDownload,
                        isPlaying = playback.isPlaying,
                        onPlaySingleTrack = { track, src ->
                            viewModel.playerController.playSingleTrack(track, src)
                        },
                        listState = homeListState,
                        reselectTick = homeReselectTick,
                        onConsumeReselectTick = viewModel::shouldConsumeHomeReselect
                    )
                }

                CadenceTab.NEW -> {
                    val newFeed by viewModel.newFeed.collectAsStateWithLifecycle()
                    val isLoadingNew by viewModel.isLoadingNew.collectAsStateWithLifecycle()
                    val newError by viewModel.newError.collectAsStateWithLifecycle()
                    val isRefreshingNew by viewModel.isRefreshingNew.collectAsStateWithLifecycle()
                    val newReselectTick by viewModel.newReselectTick.collectAsStateWithLifecycle()
                    val newDownloadMap by viewModel.downloadMap.collectAsStateWithLifecycle()
                    NewScreen(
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
                        downloadMap = newDownloadMap,
                        isRefreshing = isRefreshingNew,
                        onRefresh = viewModel::refreshNew,
                        onDownloadTrack = { t -> viewModel.downloadTrack(t) },
                        onCancelDownload = viewModel::cancelDownload,
                        onRetryDownload = viewModel::retryDownload,
                        onDeleteDownload = viewModel::deleteDownload,
                        isPlaying = playback.isPlaying,
                        onPlaySingleTrack = { track, src ->
                            viewModel.playerController.playSingleTrack(track, src)
                        },
                        listState = newListState,
                        reselectTick = newReselectTick,
                        onConsumeReselectTick = viewModel::shouldConsumeNewReselect
                    )
                }

                CadenceTab.RADIO -> {
                    val radioStations by viewModel.radioStations.collectAsStateWithLifecycle()
                    val isRefreshingRadio by viewModel.isRefreshingRadio.collectAsStateWithLifecycle()
                    RadioScreen(
                        stations = radioStations,
                        bottomContentPadding = bottomContentPadding,
                        onPlayStation = viewModel::playRadioStation,
                        onBack = { viewModel.selectTab(CadenceTab.HOME) },
                        isRefreshing = isRefreshingRadio,
                        onRefresh = viewModel::refreshRadio
                    )
                }

                CadenceTab.LIBRARY -> {
                    val libraryFilter by viewModel.libraryFilter.collectAsStateWithLifecycle()
                    val favorites by viewModel.favorites.collectAsStateWithLifecycle()
                    val recentHistory by viewModel.recentHistory.collectAsStateWithLifecycle()
                    val savedArtists by viewModel.savedArtists.collectAsStateWithLifecycle()
                    val savedAlbums by viewModel.savedAlbums.collectAsStateWithLifecycle()
                    val localPlaylists by viewModel.localPlaylists.collectAsStateWithLifecycle()
                    val playlistTrackCounts by viewModel.playlistTrackCounts.collectAsStateWithLifecycle()
                    val playlistPreviews by viewModel.playlistPreviews.collectAsStateWithLifecycle()
                    val playlistListSort by viewModel.playlistListSort.collectAsStateWithLifecycle()
                    val totalDownloadBytes by viewModel.totalDownloadBytes.collectAsStateWithLifecycle()
                    val isRefreshingLibrary by viewModel.isRefreshingLibrary.collectAsStateWithLifecycle()
                    val libraryDownloads by viewModel.downloads.collectAsStateWithLifecycle()
                    val libraryDownloadMap by viewModel.downloadMap.collectAsStateWithLifecycle()
                    val libraryDownloadTelemetry by viewModel.activeDownloadTelemetry.collectAsStateWithLifecycle()
                    LibraryScreen(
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
                        downloads = libraryDownloads,
                        downloadMap = libraryDownloadMap,
                        downloadTelemetry = libraryDownloadTelemetry,
                        totalDownloadBytes = totalDownloadBytes,
                        isRefreshing = isRefreshingLibrary,
                        onRefresh = viewModel::refreshLibrary,
                        onDownloadTrack = { t -> viewModel.downloadTrack(t) },
                        onCancelDownload = viewModel::cancelDownload,
                        onRetryDownload = viewModel::retryDownload,
                        onResumeDownload = viewModel::resumeDownload,
                        onResumeAllDownloads = viewModel::resumeAllPausedDownloads,
                        onDeleteDownload = viewModel::deleteDownload,
                        onDeleteCollectionDownloads = viewModel::deleteCollectionDownloads,
                        onDeleteAllDownloads = viewModel::deleteAllDownloads,
                        onOpenDownloadedCollection = viewModel::openDownloadedCollection,
                        onOpenSettings = viewModel::openSettings,
                        collectionViewMode = prefs.collectionViewMode,
                        onToggleCollectionViewMode = viewModel::toggleCollectionViewMode,
                        listState = libraryListState,
                        gridState = libraryGridState
                    )
                }

                CadenceTab.SEARCH -> {
                    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
                    val searchSuggestions by viewModel.searchSuggestions.collectAsStateWithLifecycle()
                    val searchFilter by viewModel.searchFilter.collectAsStateWithLifecycle()
                    val searchResults by viewModel.searchResults.collectAsStateWithLifecycle()
                    val isSearching by viewModel.isSearching.collectAsStateWithLifecycle()
                    val isLoadingMoreSearch by viewModel.isLoadingMoreSearch.collectAsStateWithLifecycle()
                    val hasMoreSearch by viewModel.hasMoreSearch.collectAsStateWithLifecycle()
                    val searchFocusClearTick by viewModel.searchFocusClearTick.collectAsStateWithLifecycle()
                    val hasSearched by viewModel.hasSearched.collectAsStateWithLifecycle()
                    val searchError by viewModel.searchError.collectAsStateWithLifecycle()
                    val recentSearches by viewModel.recentSearches.collectAsStateWithLifecycle()
                    val isRefreshingSearch by viewModel.isRefreshingSearch.collectAsStateWithLifecycle()
                    val newFeed by viewModel.newFeed.collectAsStateWithLifecycle()
                    val searchDownloadMap by viewModel.downloadMap.collectAsStateWithLifecycle()
                    SearchScreen(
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
                        downloadMap = searchDownloadMap,
                        isRefreshing = isRefreshingSearch,
                        onRefresh = viewModel::refreshSearch,
                        onDownloadTrack = { t -> viewModel.downloadTrack(t) },
                        onCancelDownload = viewModel::cancelDownload,
                        onRetryDownload = viewModel::retryDownload,
                        onDeleteDownload = viewModel::deleteDownload,
                        isLoadingMore = isLoadingMoreSearch,
                        hasMore = hasMoreSearch,
                        onLoadMore = viewModel::loadMoreSearchResults,
                        clearFocusTick = searchFocusClearTick,
                        isPlaying = playback.isPlaying,
                        contentSourceMode = prefs.contentSourceMode,
                        onPlaySingleTrack = { track, src ->
                            viewModel.playerController.playSingleTrack(track, src)
                        },
                        listState = searchListState,
                        scrollToTopBottomPadding = searchScrollTopBottomPadding
                    )
                }
            }
            }
            }
        }

        // Secondary overlays: directional horizontal parallax slide + fade with exit tap-blocking
        val overlayEnter = fadeIn(MotionTokens.enterTweenFloat(isReducedMotion, MotionTokens.TransitionDurationMs)) +
            slideInHorizontally(
                animationSpec = MotionTokens.enterTweenIntOffset(isReducedMotion, MotionTokens.TransitionDurationMs),
                initialOffsetX = { it / 7 }
            )
        val overlayExit = fadeOut(MotionTokens.exitTweenFloat(isReducedMotion, MotionTokens.TransitionExitDurationMs)) +
            slideOutHorizontally(
                animationSpec = MotionTokens.exitTweenIntOffset(isReducedMotion, MotionTokens.TransitionExitDurationMs),
                targetOffsetX = { it / 7 }
            )

        AnimatedVisibility(
            visible = playlistDetail != null,
            enter = overlayEnter,
            exit = overlayExit
        ) {
            LaunchedEffect(transition.currentState, playlistDetail) {
                if (playlistDetail == null && transition.currentState == EnterExitState.PostExit) {
                    lastPlaylistDetail = null
                }
            }
            Box(modifier = Modifier.fillMaxSize()) {
                val detailToShow = playlistDetail ?: lastPlaylistDetail
                detailToShow?.let { detail ->
                    val playlistSuggestions by viewModel.playlistSuggestions.collectAsStateWithLifecycle()
                    val isLoadingSuggestions by viewModel.isLoadingSuggestions.collectAsStateWithLifecycle()
                    val addMusicQuery by viewModel.addMusicQuery.collectAsStateWithLifecycle()
                    val addMusicResults by viewModel.addMusicResults.collectAsStateWithLifecycle()
                    val isSearchingAddMusic by viewModel.isSearchingAddMusic.collectAsStateWithLifecycle()
                    val savedAlbumUrls by viewModel.savedAlbumUrls.collectAsStateWithLifecycle()
                    val pinnedAlbumUrls by viewModel.pinnedAlbumUrls.collectAsStateWithLifecycle()
                    val isRefreshingPlaylist by viewModel.isRefreshingPlaylist.collectAsStateWithLifecycle()
                    val playlistDownloadMap by viewModel.downloadMap.collectAsStateWithLifecycle()
                    val localPlaylists by viewModel.localPlaylists.collectAsStateWithLifecycle()
                    val playlistTrackCounts by viewModel.playlistTrackCounts.collectAsStateWithLifecycle()
                    val playlistPreviews by viewModel.playlistPreviews.collectAsStateWithLifecycle()
                    val organizeBarBottomPadding = if (playback.currentTrack != null) {
                        chromeBottomPadding + 8.dp
                    } else {
                        navBarBottomPadding + 70.dp
                    }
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
                        downloadMap = playlistDownloadMap,
                        isRefreshing = isRefreshingPlaylist,
                        onRefresh = viewModel::refreshPlaylist,
                        onDownloadTrack = { t, colId, colTitle -> viewModel.downloadTrack(t, colId, colTitle) },
                        onDownloadAll = { tracks, colId, colTitle -> viewModel.downloadCollection(tracks, colId, colTitle) },
                        onDeleteCollectionDownloads = viewModel::deleteCollectionDownloads,
                        onCancelDownload = viewModel::cancelDownload,
                        onRetryDownload = viewModel::retryDownload,
                        onDeleteDownload = viewModel::deleteDownload,
                        onRemoveDuplicates = viewModel::removeDuplicatesFromLocalPlaylist,
                        onSaveCopyToLibrary = viewModel::saveRemotePlaylistCopy,
                        localPlaylists = localPlaylists,
                        playlistTrackCounts = playlistTrackCounts,
                        playlistPreviews = playlistPreviews,
                        bottomOverlayPadding = organizeBarBottomPadding,
                        onBulkAddOrMoveTracks = viewModel::addTracksToPlaylists,
                        onBulkCreatePlaylistAndAddOrMove = viewModel::createPlaylistAndAddTracks,
                        onBulkRemoveTracks = viewModel::removeTracksFromLocalPlaylist
                    )
                }
                this@AnimatedVisibility.ExitInputBlocker()
            }
        }

        AnimatedVisibility(
            visible = artistDetail != null,
            enter = overlayEnter,
            exit = overlayExit
        ) {
            LaunchedEffect(transition.currentState, artistDetail) {
                if (artistDetail == null && transition.currentState == EnterExitState.PostExit) {
                    lastArtistDetail = null
                }
            }
            Box(modifier = Modifier.fillMaxSize()) {
                val detailToShow = artistDetail ?: lastArtistDetail
                detailToShow?.let { detail ->
                    val savedArtistKeys by viewModel.savedArtistKeys.collectAsStateWithLifecycle()
                    val isRefreshingArtist by viewModel.isRefreshingArtist.collectAsStateWithLifecycle()
                    val artistDownloadMap by viewModel.downloadMap.collectAsStateWithLifecycle()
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
                        downloadMap = artistDownloadMap,
                        isRefreshing = isRefreshingArtist,
                        onRefresh = viewModel::refreshArtist,
                        onDownloadTrack = { t -> viewModel.downloadTrack(t) },
                        onCancelDownload = viewModel::cancelDownload,
                        onRetryDownload = viewModel::retryDownload,
                        onDeleteDownload = viewModel::deleteDownload
                    )
                }
                this@AnimatedVisibility.ExitInputBlocker()
            }
        }

        AnimatedVisibility(
            visible = showSettings,
            enter = overlayEnter,
            exit = overlayExit
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                val downloadMigrationState by viewModel.downloadMigrationState.collectAsStateWithLifecycle()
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
                    onClearHistorySelectively = viewModel::clearHistorySelectively,
                    migrationState = downloadMigrationState,
                    onMigrateDownloads = viewModel::migrateExistingDownloads,
                    onSelectContentSource = viewModel::setContentSourceMode,
                    onSelectAccentTheme = viewModel::setAccentThemeMode
                )
                this@AnimatedVisibility.ExitInputBlocker()
            }
        }

        // Bottom Chrome: Floating Mini-Player + Translucent 5-Tab Bottom Navigation
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
        ) {
            AnimatedVisibility(
                visible = playback.currentTrack != null && !showNowPlaying && !showSettings,
                enter = slideInVertically(
                    animationSpec = MotionTokens.enterTweenIntOffset(isReducedMotion, MotionTokens.ContentSwapDurationMs),
                    initialOffsetY = { it }
                ) + fadeIn(MotionTokens.enterTweenFloat(isReducedMotion, MotionTokens.ContentSwapDurationMs)),
                exit = slideOutVertically(
                    animationSpec = MotionTokens.exitTweenIntOffset(isReducedMotion, MotionTokens.ContentExitDurationMs),
                    targetOffsetY = { it }
                ) + fadeOut(MotionTokens.exitTweenFloat(isReducedMotion, MotionTokens.ContentExitDurationMs))
            ) {
                Box(modifier = Modifier.padding(bottom = 8.dp)) {
                    MiniPlayer(
                        playback = playback,
                        onExpand = viewModel::openNowPlaying,
                        onPlayPause = viewModel.playerController::togglePlayPause,
                        onNext = viewModel.playerController::skipToNext,
                        progressFlow = viewModel.playbackProgress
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

        // Full-Screen Now Playing Sheet with single-driver spring expansion
        AnimatedVisibility(
            visible = showNowPlaying && playback.currentTrack != null,
            enter = slideInVertically(
                initialOffsetY = { it },
                animationSpec = if (isReducedMotion) androidx.compose.animation.core.snap() else MotionTokens.SettleSpringIntOffset
            ) + fadeIn(MotionTokens.enterTweenFloat(isReducedMotion, MotionTokens.ContentSwapDurationMs)),
            exit = slideOutVertically(
                targetOffsetY = { it },
                animationSpec = if (isReducedMotion) androidx.compose.animation.core.snap() else MotionTokens.SettleSpringIntOffset
            ) + fadeOut(MotionTokens.exitTweenFloat(isReducedMotion, MotionTokens.ContentExitDurationMs))
        ) {
            LaunchedEffect(transition.currentState, showNowPlaying, currentTrack) {
                if ((!showNowPlaying || currentTrack == null) && transition.currentState == EnterExitState.PostExit) {
                    lastNowPlayingTrack = null
                }
            }
            Box(modifier = Modifier.fillMaxSize()) {
                val recentHistory by viewModel.recentHistory.collectAsStateWithLifecycle()
                val nowPlayingDownloadMap by viewModel.downloadMap.collectAsStateWithLifecycle()
                val retainedPlayback = if (playback.currentTrack == null && lastNowPlayingTrack != null) {
                    playback.copy(currentTrack = lastNowPlayingTrack)
                } else {
                    playback
                }
                NowPlayingSheet(
                    playback = retainedPlayback,
                    isFavorite = retainedPlayback.currentTrack?.id in favoriteIds,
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
                    downloadState = playback.currentTrack?.id?.let { nowPlayingDownloadMap[it] },
                    onDownloadTrack = { t -> viewModel.downloadTrack(t) },
                    onDeleteDownload = viewModel::deleteDownload,
                    onSetSleepTimerMinutes = viewModel::setSleepTimerMinutes,
                    onSetSleepTimerEndOfTrack = viewModel::setSleepTimerEndOfTrack,
                    onCancelSleepTimer = viewModel::cancelSleepTimer,
                    progressFlow = viewModel.playbackProgress,
                    onVisibilityChange = viewModel.playerController::setNowPlayingVisible
                )
                this@AnimatedVisibility.ExitInputBlocker()
            }
        }

        // Top-level SnackbarHost rendered above NowPlayingSheet and all other overlays.
        val snackbarBottomPadding = when {
            showNowPlaying && playback.currentTrack != null -> navBarBottomPadding + 20.dp
            playback.currentTrack != null && !showSettings -> chromeBottomPadding + 8.dp
            else -> navBarBottomPadding + 70.dp
        }
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, bottom = snackbarBottomPadding)
        ) { data ->
            Snackbar(
                containerColor = extras.elevatedSurface,
                contentColor = MaterialTheme.colorScheme.onSurface,
                shape = RoundedCornerShape(12.dp),
                action = data.visuals.actionLabel?.let { label ->
                    {
                        androidx.compose.material3.TextButton(
                            onClick = { data.performAction() },
                            modifier = Modifier.testTag("snackbar_action_button")
                        ) {
                            Text(
                                text = label,
                                color = extras.accentText,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            ) {
                Text(data.visuals.message, style = MaterialTheme.typography.bodyMedium)
            }
        }

        // Add to Playlist modal dialog with pre-checked checkboxes
        trackForPlaylist?.let { track ->
            val localPlaylists by viewModel.localPlaylists.collectAsStateWithLifecycle()
            val selectedPlaylistIdsForDialog by viewModel.selectedPlaylistIdsForDialog.collectAsStateWithLifecycle()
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

        // Compact share-sheet / deep-link action sheet for YouTube track links
        if (sharedLinkState !is com.cadence.music.ui.viewmodel.SharedLinkSheetState.Hidden) {
            SharedTrackActionSheet(
                state = sharedLinkState,
                onDismiss = viewModel::dismissSharedLinkSheet,
                onPlayNow = { track ->
                    viewModel.dismissSharedLinkSheet()
                    viewModel.playerController.playSingleTrack(track, "shared_link")
                },
                onPlayNext = { track ->
                    viewModel.dismissSharedLinkSheet()
                    viewModel.playerController.enqueueNext(track)
                    viewModel.showToast("Playing next: ${track.title}")
                },
                onAddToPlaylist = { track ->
                    viewModel.dismissSharedLinkSheet()
                    viewModel.requestAddToPlaylist(track)
                }
            )
        }
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun SharedTrackActionSheet(
    state: com.cadence.music.ui.viewmodel.SharedLinkSheetState,
    onDismiss: () -> Unit,
    onPlayNow: (com.cadence.music.data.model.Track) -> Unit,
    onPlayNext: (com.cadence.music.data.model.Track) -> Unit,
    onAddToPlaylist: (com.cadence.music.data.model.Track) -> Unit
) {
    val extras = LocalCadenceColors.current
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = extras.elevatedSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            when (state) {
                is com.cadence.music.ui.viewmodel.SharedLinkSheetState.Loading -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 18.dp)
                    ) {
                        androidx.compose.material3.CircularProgressIndicator(
                            color = extras.accent,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(24.dp)
                        )
                        Text(
                            text = "Loading shared track…",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
                is com.cadence.music.ui.viewmodel.SharedLinkSheetState.Ready -> {
                    val track = state.track
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        com.cadence.music.ui.components.ArtworkImage(
                            url = track.artworkUrl,
                            contentDescription = track.title,
                            modifier = Modifier.size(56.dp),
                            shape = RoundedCornerShape(10.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = track.title,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                            )
                            Text(
                                text = track.artist,
                                style = MaterialTheme.typography.bodyMedium,
                                color = extras.secondaryText,
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        androidx.compose.material3.Button(
                            onClick = { onPlayNow(track) },
                            colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                                containerColor = extras.accent
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("shared_link_play_now_button")
                        ) {
                            Text("Play Now", fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                        androidx.compose.material3.OutlinedButton(
                            onClick = { onPlayNext(track) },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("shared_link_play_next_button")
                        ) {
                            Text("Play Next", fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                    }
                    androidx.compose.material3.OutlinedButton(
                        onClick = { onAddToPlaylist(track) },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("shared_link_add_playlist_button")
                    ) {
                        Text(
                            text = "Add to Playlist",
                            color = extras.accentText,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                com.cadence.music.ui.viewmodel.SharedLinkSheetState.Hidden -> Unit
            }
        }
    }
}

private data class NavTabItem(
    val tab: CadenceTab,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

private val MainNavTabs = listOf(
    NavTabItem(CadenceTab.HOME, Icons.Rounded.Home, Icons.Outlined.Home),
    NavTabItem(CadenceTab.NEW, Icons.Rounded.GridView, Icons.Outlined.GridView),
    NavTabItem(CadenceTab.SEARCH, Icons.Rounded.Search, Icons.Outlined.Search),
    NavTabItem(CadenceTab.LIBRARY, Icons.Rounded.LibraryMusic, Icons.Outlined.LibraryMusic)
)

@Composable
private fun TranslucentBottomNavBar(
    activeTab: CadenceTab,
    onSelectTab: (CadenceTab) -> Unit
) {
    val extras = LocalCadenceColors.current
    val isReducedMotion = rememberIsReducedMotion()
    // Layered translucent frosted scrim + 0.5dp top inner hairline (ZERO foreground blur so text/icons stay razor sharp)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = Color.Transparent
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        colors = if (extras.isDark) {
                            listOf(Color(0xDC101012), Color(0xF508080A))
                        } else {
                            listOf(Color(0xE0F9F9FC), Color(0xF5FFFFFF))
                        }
                    )
                )
        ) {
            HorizontalDivider(
                modifier = Modifier.align(Alignment.TopCenter),
                thickness = 0.5.dp,
                color = extras.hairline
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .height(62.dp)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceAround
            ) {
                MainNavTabs.forEach { navItem ->
                    val tab = navItem.tab
                    val selected = tab == activeTab
                    val icon = if (selected) navItem.selectedIcon else navItem.unselectedIcon
                    val targetTint = if (selected) extras.accent else extras.secondaryText
                    val tint by animateColorAsState(
                        targetValue = targetTint,
                        animationSpec = if (isReducedMotion) androidx.compose.animation.core.snap()
                        else tween(MotionTokens.MicroDurationMs, easing = MotionTokens.StandardEaseOut),
                        label = "nav_tab_tint"
                    )
                    val interaction = remember(tab) { MutableInteractionSource() }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .height(54.dp)
                            .pressScale(interaction, pressedScale = 0.90f)
                            .clip(RoundedCornerShape(12.dp))
                            .selectable(
                                selected = selected,
                                role = Role.Tab,
                                interactionSource = interaction,
                                indication = null
                            ) { onSelectTab(tab) }
                            .testTag("nav_tab_${tab.name.lowercase()}"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        AnimatedContent(
                            targetState = icon,
                            transitionSpec = {
                                (fadeIn(MotionTokens.enterTweenFloat(isReducedMotion, MotionTokens.MicroDurationMs)) +
                                    scaleIn(
                                        initialScale = 0.86f,
                                        animationSpec = if (isReducedMotion) androidx.compose.animation.core.snap()
                                        else tween(MotionTokens.MicroDurationMs, easing = MotionTokens.StandardEaseOut)
                                    )) togetherWith (
                                    fadeOut(MotionTokens.exitTweenFloat(isReducedMotion, 100)) +
                                        scaleOut(
                                            targetScale = 0.86f,
                                            animationSpec = if (isReducedMotion) androidx.compose.animation.core.snap()
                                            else tween(100, easing = MotionTokens.ExitEaseIn)
                                        )
                                    )
                            },
                            label = "nav_tab_icon"
                        ) { iconVector ->
                            Icon(
                                imageVector = iconVector,
                                contentDescription = null,
                                tint = tint,
                                modifier = Modifier.size(24.dp)
                            )
                        }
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
}

/**
 * Blocks stray taps and drags on nested overlays during their exit animation window
 * so users cannot accidentally double-navigate or trigger stale callbacks.
 */
@Composable
private fun AnimatedVisibilityScope.ExitInputBlocker() {
    if (transition.targetState == EnterExitState.PostExit) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            event.changes.forEach { it.consume() }
                        }
                    }
                }
        )
    }
}
