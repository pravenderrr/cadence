package com.cadence.music.ui.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import com.cadence.music.AppContainer
import com.cadence.music.config.AppConfig
import com.cadence.music.data.local.DownloadEntity
import com.cadence.music.data.local.PlayHistoryEntity
import com.cadence.music.data.local.PlaylistEntity
import com.cadence.music.data.local.PlaylistTrackCrossRef
import com.cadence.music.data.local.SavedAlbumEntity
import com.cadence.music.data.local.SavedArtistEntity
import com.cadence.music.data.local.SearchHistoryEntity
import com.cadence.music.data.local.TrackStatsEntity
import com.cadence.music.data.local.UserPreferences
import com.cadence.music.data.model.ArtistDetailState
import com.cadence.music.data.model.ArtistSummary
import com.cadence.music.data.model.AudioQualityPreset
import com.cadence.music.data.model.CollectionViewMode
import com.cadence.music.data.model.ContentSourceMode
import com.cadence.music.data.model.DownloadStatus
import com.cadence.music.data.model.HomeFeed
import com.cadence.music.data.model.MoodGenre
import com.cadence.music.data.model.NewFeed
import com.cadence.music.data.model.PlaylistDetailState
import com.cadence.music.data.model.PlaylistListSort
import com.cadence.music.data.model.PlaylistSummary
import com.cadence.music.data.model.PlaylistTrackSort
import com.cadence.music.data.model.PlaylistWallTheme
import com.cadence.music.data.model.RadioStation
import com.cadence.music.data.model.SearchFilter
import com.cadence.music.data.model.SearchResultsState
import com.cadence.music.data.model.Track
import com.cadence.music.data.recommender.FreshnessRanker
import com.cadence.music.data.recommender.TabRefreshState
import com.cadence.music.player.PlaybackProgress
import com.cadence.music.player.PlaybackUiState
import com.cadence.music.util.AudioFormatHelper
import com.cadence.music.util.LocalAudioStorage
import android.content.Intent
import com.cadence.music.data.model.AccentThemeMode
import com.cadence.music.util.ParsedYouTubeLink
import com.cadence.music.util.PlaylistBulkOrganize
import com.cadence.music.util.YouTubeLinkParser
import com.example.BuildConfig
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal suspend fun restoreStartupStateBeforeInitialLoad(
    timeoutMs: Long = 1_500L,
    restore: suspend () -> Unit,
    onInitialLoad: () -> Unit
) {
    runCatching {
        withTimeoutOrNull(timeoutMs) {
            restore()
        }
    }
    onInitialLoad()
}

enum class CadenceTab(val label: String) {
    HOME("Home"),
    NEW("New"),
    RADIO("Radio"),
    LIBRARY("Library"),
    SEARCH("Search")
}

enum class LibraryFilter {
    NONE,
    PLAYLISTS,
    ALBUMS,
    ARTISTS,
    DOWNLOADED,
    FAVORITES,
    HISTORY
}

sealed interface SharedLinkSheetState {
    data object Hidden : SharedLinkSheetState
    data class Loading(val url: String) : SharedLinkSheetState
    data class Ready(val track: Track) : SharedLinkSheetState
}

data class SnackbarActionEvent(
    val id: Long,
    val message: String,
    val actionLabel: String,
    val onAction: () -> Unit
)

@OptIn(FlowPreview::class)
class MainViewModel(
    private val container: AppContainer
) : ViewModel() {

    private val musicRepo = container.musicRepository
    private val lyricsRepo = container.lyricsRepository
    private val recommender = container.recommendationEngine
    private val database = container.database
    private val dao = container.dao
    private val prefsManager = container.preferencesManager
    private val downloadManager = container.downloadManager
    private val networkMonitor = container.networkMonitor
    val playerController = container.playerController

    val userPrefs: StateFlow<UserPreferences> = prefsManager.preferences.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = UserPreferences()
    )

    val playback: StateFlow<PlaybackUiState> = playerController.state
    val playbackProgress: StateFlow<PlaybackProgress> = playerController.playbackProgress
    val isOnline: StateFlow<Boolean> = networkMonitor.isOnline

    // Optimistic favorite toggle overrides for instant tactile feedback before Room emits.
    private val _optimisticFavorites = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    private val favoriteToggleSeq = java.util.concurrent.atomic.AtomicLong(0L)
    private val latestFavoriteTokens = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private val _sharedLinkState = MutableStateFlow<SharedLinkSheetState>(SharedLinkSheetState.Hidden)
    val sharedLinkState: StateFlow<SharedLinkSheetState> = _sharedLinkState.asStateFlow()
    private var sharedLinkJob: Job? = null
    private var lastHandledIntentSignature: String? = null

    private val _snackbarEvent = MutableStateFlow<SnackbarActionEvent?>(null)
    val snackbarEvent: StateFlow<SnackbarActionEvent?> = _snackbarEvent.asStateFlow()
    private val snackbarEventSeq = java.util.concurrent.atomic.AtomicLong(0L)

    val favoriteIds: StateFlow<Set<String>> = combine(
        dao.observeFavoriteIds().map { it.toSet() },
        _optimisticFavorites
    ) { dbIds, overrides ->
        val merged = dbIds.toMutableSet()
        overrides.forEach { (id, isFav) ->
            if (isFav) merged.add(id) else merged.remove(id)
        }
        merged
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    val favorites: StateFlow<List<Track>> = dao.observeFavorites()
        .map { list -> list.map { it.toTrack() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // Offline Downloads
    val downloads: StateFlow<List<DownloadEntity>> = dao.observeAllDownloads()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val completedDownloads: StateFlow<List<DownloadEntity>> = dao.observeCompletedDownloads()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val downloadMap: StateFlow<Map<String, DownloadEntity>> = downloads
        .map { list -> list.associateBy { it.trackId } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val completedDownloadIds: StateFlow<Set<String>> = completedDownloads
        .map { list -> list.map { it.trackId }.toSet() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    val totalDownloadBytes: StateFlow<Long> = dao.observeTotalDownloadBytes()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0L)

    val downloadMigrationState = downloadManager.migrationState

    val activeDownloadTelemetry = downloadManager.activeTelemetry

    // Search History
    val recentSearches: StateFlow<List<SearchHistoryEntity>> =
        dao.observeRecentSearches(AppConfig.MAX_SEARCH_HISTORY)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val recentHistory: StateFlow<List<PlayHistoryEntity>> = dao.observeRecentHistory(60)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val savedArtists: StateFlow<List<SavedArtistEntity>> = dao.observeSavedArtists()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val savedArtistKeys: StateFlow<Set<String>> = dao.observeSavedArtistKeys()
        .map { it.toSet() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    val savedAlbums: StateFlow<List<SavedAlbumEntity>> = dao.observeSavedAlbums()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val savedAlbumUrls: StateFlow<Set<String>> = savedAlbums
        .map { list -> list.map { it.albumUrl }.toSet() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    val pinnedAlbumUrls: StateFlow<Set<String>> = savedAlbums
        .map { list -> list.filter { it.isPinned }.map { it.albumUrl }.toSet() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    val localPlaylists: StateFlow<List<PlaylistEntity>> = dao.observePlaylists()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val playlistTrackCounts: StateFlow<Map<Long, Int>> = dao.observePlaylistTrackCounts()
        .map { list -> list.associate { it.playlistId to it.trackCount } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val playlistPreviews: StateFlow<Map<Long, List<String>>> = dao.observeAllPlaylistTrackRefs()
        .map { refs ->
            refs.groupBy { it.playlistId }
                .mapValues { (_, items) ->
                    items.map { it.artworkUrl }.filter { it.isNotBlank() }.distinct().take(4)
                }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    private val _playlistListSort = MutableStateFlow(PlaylistListSort.PINNED_RECENT)
    val playlistListSort: StateFlow<PlaylistListSort> = _playlistListSort.asStateFlow()

    private val _selectedPlaylistIdsForDialog = MutableStateFlow<Set<Long>>(emptySet())
    val selectedPlaylistIdsForDialog: StateFlow<Set<Long>> = _selectedPlaylistIdsForDialog.asStateFlow()

    private val _playlistSuggestions = MutableStateFlow<List<Track>>(emptyList())
    val playlistSuggestions: StateFlow<List<Track>> = _playlistSuggestions.asStateFlow()
    private val _isLoadingSuggestions = MutableStateFlow(false)
    val isLoadingSuggestions: StateFlow<Boolean> = _isLoadingSuggestions.asStateFlow()

    private val _addMusicQuery = MutableStateFlow("")
    val addMusicQuery: StateFlow<String> = _addMusicQuery.asStateFlow()
    private val _addMusicResults = MutableStateFlow<List<Track>>(emptyList())
    val addMusicResults: StateFlow<List<Track>> = _addMusicResults.asStateFlow()
    private val _isSearchingAddMusic = MutableStateFlow(false)
    val isSearchingAddMusic: StateFlow<Boolean> = _isSearchingAddMusic.asStateFlow()

    private val _activeTab = MutableStateFlow(CadenceTab.HOME)
    val activeTab: StateFlow<CadenceTab> = _activeTab.asStateFlow()

    private val _homeFeed = MutableStateFlow(HomeFeed(stations = musicRepo.getDefaultRadioStations()))
    val homeFeed: StateFlow<HomeFeed> = _homeFeed.asStateFlow()
    private val _isLoadingHome = MutableStateFlow(true)
    val isLoadingHome: StateFlow<Boolean> = _isLoadingHome.asStateFlow()
    private val _homeError = MutableStateFlow<String?>(null)
    val homeError: StateFlow<String?> = _homeError.asStateFlow()

    private val _newFeed = MutableStateFlow(NewFeed(moodsAndGenres = musicRepo.getDefaultMoodsAndGenres()))
    val newFeed: StateFlow<NewFeed> = _newFeed.asStateFlow()
    private val _isLoadingNew = MutableStateFlow(true)
    val isLoadingNew: StateFlow<Boolean> = _isLoadingNew.asStateFlow()
    private val _newError = MutableStateFlow<String?>(null)
    val newError: StateFlow<String?> = _newError.asStateFlow()

    val radioStations: StateFlow<List<RadioStation>> =
        MutableStateFlow(musicRepo.getDefaultRadioStations()).asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()
    private val _searchSuggestions = MutableStateFlow<List<String>>(emptyList())
    val searchSuggestions: StateFlow<List<String>> = _searchSuggestions.asStateFlow()
    private val _searchFilter = MutableStateFlow(SearchFilter.ALL)
    val searchFilter: StateFlow<SearchFilter> = _searchFilter.asStateFlow()
    private val _searchResults = MutableStateFlow(SearchResultsState())
    val searchResults: StateFlow<SearchResultsState> = _searchResults.asStateFlow()
    private val _isSearching = MutableStateFlow(false)
    val isSearching: StateFlow<Boolean> = _isSearching.asStateFlow()
    private val _isLoadingMoreSearch = MutableStateFlow(false)
    val isLoadingMoreSearch: StateFlow<Boolean> = _isLoadingMoreSearch.asStateFlow()
    private val _hasMoreSearch = MutableStateFlow(false)
    val hasMoreSearch: StateFlow<Boolean> = _hasMoreSearch.asStateFlow()
    private val _searchFocusClearTick = MutableStateFlow(0)
    val searchFocusClearTick: StateFlow<Int> = _searchFocusClearTick.asStateFlow()
    private val _homeReselectTick = MutableStateFlow(0)
    val homeReselectTick: StateFlow<Int> = _homeReselectTick.asStateFlow()
    private val _newReselectTick = MutableStateFlow(0)
    val newReselectTick: StateFlow<Int> = _newReselectTick.asStateFlow()
    private var lastHandledHomeReselectTick = 0
    private var lastHandledNewReselectTick = 0
    private val _searchError = MutableStateFlow<String?>(null)
    val searchError: StateFlow<String?> = _searchError.asStateFlow()
    private val _hasSearched = MutableStateFlow(false)
    val hasSearched: StateFlow<Boolean> = _hasSearched.asStateFlow()

    private val _artistDetail = MutableStateFlow<ArtistDetailState?>(null)
    val artistDetail: StateFlow<ArtistDetailState?> = _artistDetail.asStateFlow()

    private val _playlistDetail = MutableStateFlow<PlaylistDetailState?>(null)
    val playlistDetail: StateFlow<PlaylistDetailState?> = _playlistDetail.asStateFlow()

    private val _libraryFilter = MutableStateFlow(LibraryFilter.NONE)
    val libraryFilter: StateFlow<LibraryFilter> = _libraryFilter.asStateFlow()

    private val _showNowPlaying = MutableStateFlow(false)
    val showNowPlaying: StateFlow<Boolean> = _showNowPlaying.asStateFlow()

    private val _showSettings = MutableStateFlow(false)
    val showSettings: StateFlow<Boolean> = _showSettings.asStateFlow()

    private val _trackForPlaylistDialog = MutableStateFlow<Track?>(null)
    val trackForPlaylistDialog: StateFlow<Track?> = _trackForPlaylistDialog.asStateFlow()

    private val _isRefreshingHome = MutableStateFlow(false)
    val isRefreshingHome: StateFlow<Boolean> = _isRefreshingHome.asStateFlow()
    private val _isRefreshingNew = MutableStateFlow(false)
    val isRefreshingNew: StateFlow<Boolean> = _isRefreshingNew.asStateFlow()
    private val _isRefreshingRadio = MutableStateFlow(false)
    val isRefreshingRadio: StateFlow<Boolean> = _isRefreshingRadio.asStateFlow()
    private val _isRefreshingLibrary = MutableStateFlow(false)
    val isRefreshingLibrary: StateFlow<Boolean> = _isRefreshingLibrary.asStateFlow()
    private val _isRefreshingSearch = MutableStateFlow(false)
    val isRefreshingSearch: StateFlow<Boolean> = _isRefreshingSearch.asStateFlow()
    private val _isRefreshingPlaylist = MutableStateFlow(false)
    val isRefreshingPlaylist: StateFlow<Boolean> = _isRefreshingPlaylist.asStateFlow()
    private val _isRefreshingArtist = MutableStateFlow(false)
    val isRefreshingArtist: StateFlow<Boolean> = _isRefreshingArtist.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    private var searchJob: Job? = null
    private var searchRefreshJob: Job? = null
    private var loadMoreSearchJob: Job? = null
    private var addMusicSearchJob: Job? = null
    private var playlistSuggestionsJob: Job? = null
    private var openPlaylistJob: Job? = null
    private var refreshPlaylistJob: Job? = null
    private var openArtistJob: Job? = null
    private var refreshArtistJob: Job? = null
    private var radioStationJob: Job? = null
    private var homeRefreshJob: Job? = null
    private var newRefreshJob: Job? = null
    private var activeHomeRefreshRequestId: Long = 0L
    private var activeNewRefreshRequestId: Long = 0L
    private var activeSearchRefreshRequestId: Long = 0L
    private var activePlaylistRequestId: Long = 0L
    private var activeArtistRequestId: Long = 0L
    private var activeRadioRequestId: Long = 0L
    private val homeRefreshState = TabRefreshState()
    private val newRefreshState = TabRefreshState()
    private var rawHomeDiscovery: List<Track> = emptyList()

    init {
        playerController.setFavoriteToggleCallback { toggleFavorite(it) }
        viewModelScope.launch {
            favoriteIds.collect { ids ->
                val cur = playback.value.currentTrack?.id ?: return@collect
                playerController.updateCurrentFavoriteState(cur in ids)
            }
        }
        viewModelScope.launch {
            downloadManager.messageEvent.collect { msg ->
                if (!msg.isNullOrBlank()) {
                    showToast(msg)
                    downloadManager.consumeMessage()
                }
            }
        }
        viewModelScope.launch {
            _searchQuery
                .debounce(AppConfig.SEARCH_DEBOUNCE_MS)
                .map { it.trim() }
                .distinctUntilChanged()
                .collectLatest { q ->
                    if (q.isEmpty()) {
                        _searchSuggestions.value = emptyList()
                    } else if (!_isSearching.value) {
                        _searchSuggestions.value = musicRepo.getSuggestions(q)
                    }
                }
        }
        viewModelScope.launch {
            try {
                dao.deduplicateHistory()
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                if (BuildConfig.DEBUG) Log.w("MainViewModel", "History dedup failed on startup", t)
            }
            try {
                downloadManager.validateDownloadsOnDisk()
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                if (BuildConfig.DEBUG) Log.w("MainViewModel", "Download validation failed on startup", t)
            }
        }
        viewModelScope.launch {
            restoreStartupStateBeforeInitialLoad(
                timeoutMs = 1_500L,
                restore = {
                    val initialMode = prefsManager.preferences.first().contentSourceMode
                    musicRepo.contentSourceMode = initialMode
                    if (initialMode == ContentSourceMode.OFFICIAL_MUSIC_ONLY && _searchFilter.value == SearchFilter.VIDEOS) {
                        _searchFilter.value = SearchFilter.ALL
                    }
                    val (homeGen, homeIds) = prefsManager.readTabRefreshState("home")
                    homeRefreshState.restore(homeGen, homeIds)
                    val (newGen, newIds) = prefsManager.readTabRefreshState("new")
                    newRefreshState.restore(newGen, newIds)
                },
                onInitialLoad = {
                    loadHomeFeed()
                    loadNewFeed()
                }
            )
            // Keep ongoing updates flowing after the initial snapshot is restored.
            userPrefs.map { it.contentSourceMode }.distinctUntilChanged().collect { mode ->
                musicRepo.contentSourceMode = mode
                if (mode == ContentSourceMode.OFFICIAL_MUSIC_ONLY && _searchFilter.value == SearchFilter.VIDEOS) {
                    _searchFilter.value = SearchFilter.ALL
                }
            }
        }
    }

    fun selectTab(tab: CadenceTab, resetLibraryRoot: Boolean = true) {
        val currentTab = _activeTab.value
        val hadNestedOverlay = _artistDetail.value != null || _playlistDetail.value != null || _showSettings.value
        // Pop all nested overlays when selecting or reselecting any bottom tab (including Radio)
        closeArtist()
        closePlaylist()
        closeSettings()
        if (tab == CadenceTab.LIBRARY && resetLibraryRoot) {
            _libraryFilter.value = LibraryFilter.NONE
        }
        // Only trigger scroll-to-top / search reset when tapping an already-active root tab
        if (!hadNestedOverlay) {
            when {
                tab == CadenceTab.HOME && currentTab == CadenceTab.HOME -> {
                    _homeReselectTick.update { it + 1 }
                }
                tab == CadenceTab.NEW && currentTab == CadenceTab.NEW -> {
                    _newReselectTick.update { it + 1 }
                }
                tab == CadenceTab.SEARCH && currentTab == CadenceTab.SEARCH -> {
                    clearSearch()
                    _searchFilter.value = SearchFilter.ALL
                    _searchFocusClearTick.update { it + 1 }
                }
            }
        }
        _activeTab.value = tab
    }

    /**
     * External consumption guard so tab re-entry inside AnimatedContent never replays
     * a stale reselect tick and unexpectedly jumps the user back to index 0.
     */
    fun shouldConsumeHomeReselect(tick: Int): Boolean {
        if (tick <= lastHandledHomeReselectTick) return false
        lastHandledHomeReselectTick = tick
        return true
    }

    fun shouldConsumeNewReselect(tick: Int): Boolean {
        if (tick <= lastHandledNewReselectTick) return false
        lastHandledNewReselectTick = tick
        return true
    }

    fun openNowPlaying() {
        playerController.refreshVolumeAndOutput()
        _showNowPlaying.value = true
    }

    fun closeNowPlaying() {
        _showNowPlaying.value = false
    }

    fun openSettings() {
        _showSettings.value = true
    }

    fun closeSettings() {
        _showSettings.value = false
    }

    fun setLibraryFilter(filter: LibraryFilter) {
        _libraryFilter.value = filter
    }

    fun clearToast() {
        _toastMessage.value = null
    }

    fun showToast(message: String) {
        _toastMessage.value = message
    }

    fun toggleDarkMode() {
        viewModelScope.launch {
            prefsManager.setDarkMode(!userPrefs.value.isDarkMode)
        }
    }

    fun toggleCollectionViewMode() {
        viewModelScope.launch {
            val next = if (userPrefs.value.collectionViewMode == CollectionViewMode.GRID) {
                CollectionViewMode.LIST
            } else {
                CollectionViewMode.GRID
            }
            prefsManager.setCollectionViewMode(next)
        }
    }

    fun setStreamingQuality(preset: AudioQualityPreset) {
        viewModelScope.launch {
            prefsManager.setStreamingQuality(preset)
            musicRepo.clearStreamCache()
            container.queuePreloader.cancelAll()
            playerController.refreshQueuePreload()
            showToast("Streaming quality: ${preset.label}")
        }
    }

    fun setContentSourceMode(mode: ContentSourceMode) {
        viewModelScope.launch {
            // Race guard: cancel in-flight Home & New fetches and bump request IDs BEFORE clearing
            // Page tokens, cooldown buffers, and snapshots so old-mode results cannot pollute new mode.
            homeRefreshJob?.cancel()
            newRefreshJob?.cancel()
            activeHomeRefreshRequestId += 1L
            activeNewRefreshRequestId += 1L
            _isRefreshingHome.value = false
            _isRefreshingNew.value = false

            prefsManager.setContentSourceMode(mode)
            musicRepo.contentSourceMode = mode
            musicRepo.clearDiscoveryCaches()
            homeRefreshState.clear()
            newRefreshState.clear()
            prefsManager.clearTabRefreshStates()
            rawHomeDiscovery = emptyList()
            if (mode == ContentSourceMode.OFFICIAL_MUSIC_ONLY && _searchFilter.value == SearchFilter.VIDEOS) {
                _searchFilter.value = SearchFilter.ALL
            }
            showToast("Content source: ${mode.label}")
            loadHomeFeed()
            loadNewFeed()
            val q = _searchQuery.value.trim()
            if (_hasSearched.value && q.isNotEmpty()) {
                executeSearch(q)
            }
        }
    }

    fun setDownloadQuality(preset: AudioQualityPreset) {
        viewModelScope.launch {
            prefsManager.setDownloadQuality(preset)
            showToast("Download quality: ${preset.label}")
        }
    }

    fun setWifiOnlyDownloads(enabled: Boolean) {
        viewModelScope.launch {
            prefsManager.setWifiOnlyDownloads(enabled)
            showToast(if (enabled) "Downloads limited to Wi-Fi" else "Downloads allowed on Wi-Fi & mobile data")
        }
    }

    fun setDownloadLocation(treeUri: String, label: String) {
        viewModelScope.launch {
            prefsManager.setDownloadLocation(treeUri, label)
            // Retain any previous folder's permission if existing DownloadEntity rows still point to it.
            downloadManager.pruneUnusedPermissions()
            showToast("Download location: $label")
        }
    }

    fun resetDownloadLocation() {
        viewModelScope.launch {
            prefsManager.clearDownloadLocation()
            // Only release old persistable URI permission when zero downloads depend on it.
            downloadManager.pruneUnusedPermissions()
            showToast("Download location reset to ${LocalAudioStorage.DEFAULT_LOCATION_LABEL}")
        }
    }

    fun setCrossfadeSeconds(seconds: Int) {
        viewModelScope.launch {
            prefsManager.setCrossfadeSeconds(seconds)
            showToast(if (seconds == 0) "Crossfade turned off" else "Crossfade set to ${seconds}s")
        }
    }

    fun setVolumeNormalization(enabled: Boolean) {
        viewModelScope.launch {
            prefsManager.setVolumeNormalization(enabled)
            showToast(if (enabled) "Volume normalization enabled" else "Volume normalization disabled")
        }
    }

    fun setSkipSilence(enabled: Boolean) {
        viewModelScope.launch {
            prefsManager.setSkipSilence(enabled)
            showToast(if (enabled) "Skip silence enabled" else "Skip silence disabled")
        }
    }

    // ── Sleep Timer ──
    fun setSleepTimerMinutes(minutes: Int) {
        playerController.setSleepTimerMinutes(minutes)
        showToast("Sleep timer set for $minutes min")
    }

    fun setSleepTimerEndOfTrack() {
        playerController.setSleepTimerEndOfTrack()
        showToast("Playback will pause after this song")
    }

    fun cancelSleepTimer() {
        playerController.cancelSleepTimer()
        showToast("Sleep timer off")
    }

    // ── Offline Downloads ──
    fun downloadTrack(track: Track, collectionId: String = "", collectionTitle: String = "") {
        downloadManager.downloadTrack(track, collectionId, collectionTitle)
        showToast("Downloading \"${track.title}\"")
    }

    fun downloadCollection(tracks: List<Track>, collectionId: String, collectionTitle: String) {
        if (tracks.isEmpty()) return
        downloadManager.downloadCollection(tracks, collectionId, collectionTitle)
        showToast("Downloading ${tracks.size} songs")
    }

    fun cancelDownload(trackId: String) {
        downloadManager.cancelDownload(trackId)
        showToast("Download canceled")
    }

    fun retryDownload(trackId: String) {
        downloadManager.retryDownload(trackId)
        showToast("Retrying download…")
    }

    fun resumeDownload(trackId: String) {
        downloadManager.resumeDownload(trackId)
        showToast("Resuming download…")
    }

    fun resumeAllPausedDownloads() {
        downloadManager.resumeAllPausedDownloads()
        showToast("Resuming paused downloads…")
    }

    fun deleteDownload(trackId: String) {
        downloadManager.deleteDownload(trackId)
        showToast("Removed offline copy")
    }

    fun deleteCollectionDownloads(collectionId: String) {
        downloadManager.deleteCollectionDownloads(collectionId)
        val openDetail = _playlistDetail.value
        if (openDetail != null && openDetail.summary.url == "local://offline_collection/$collectionId") {
            closePlaylist()
        }
        showToast("Removed collection downloads")
    }

    fun deleteAllDownloads() {
        downloadManager.deleteAllDownloads()
        showToast("Deleted all offline downloads")
    }

    fun migrateExistingDownloads() {
        downloadManager.migrateExistingDownloads()
    }

    // ── Pull-to-Refresh Handlers ──
    fun refreshHome() {
        homeRefreshJob?.cancel()
        val requestId = ++activeHomeRefreshRequestId
        val refreshGen = homeRefreshState.nextGeneration()
        homeRefreshJob = viewModelScope.launch {
            _isRefreshingHome.value = true
            try {
                loadHomeFeedInternal(
                    forceRefresh = true,
                    requestId = requestId,
                    refreshGeneration = refreshGen
                )
            } catch (e: CancellationException) {
                throw e
            } finally {
                if (requestId == activeHomeRefreshRequestId) {
                    _isRefreshingHome.value = false
                }
            }
        }
    }

    fun refreshNew() {
        newRefreshJob?.cancel()
        val requestId = ++activeNewRefreshRequestId
        val refreshGen = newRefreshState.nextGeneration()
        newRefreshJob = viewModelScope.launch {
            _isRefreshingNew.value = true
            try {
                loadNewFeedInternal(
                    forceRefresh = true,
                    requestId = requestId,
                    refreshGeneration = refreshGen
                )
            } catch (e: CancellationException) {
                throw e
            } finally {
                if (requestId == activeNewRefreshRequestId) {
                    _isRefreshingNew.value = false
                }
            }
        }
    }

    fun refreshRadio() {
        _isRefreshingRadio.value = false
    }

    fun refreshLibrary() {
        viewModelScope.launch {
            _isRefreshingLibrary.value = true
            try {
                downloadManager.validateDownloadsOnDisk()
            } catch (e: CancellationException) {
                throw e
            } finally {
                _isRefreshingLibrary.value = false
            }
        }
    }

    fun refreshSearch() {
        val q = _searchQuery.value.trim()
        if (q.isEmpty()) return
        searchRefreshJob?.cancel()
        val requestId = ++activeSearchRefreshRequestId
        searchRefreshJob = viewModelScope.launch {
            _isRefreshingSearch.value = true
            try {
                musicRepo.searchAll(q).onSuccess {
                    if (requestId == activeSearchRefreshRequestId && _searchQuery.value.trim() == q) {
                        _searchResults.value = it
                        _hasMoreSearch.value = musicRepo.hasMoreSearch(q, _searchFilter.value)
                    }
                }
            } finally {
                if (requestId == activeSearchRefreshRequestId) {
                    _isRefreshingSearch.value = false
                }
            }
        }
    }

    fun refreshPlaylist() {
        val current = _playlistDetail.value ?: return
        refreshPlaylistJob?.cancel()
        openPlaylistJob?.cancel()
        val requestId = ++activePlaylistRequestId
        refreshPlaylistJob = viewModelScope.launch {
            _isRefreshingPlaylist.value = true
            try {
                openPlaylistInternal(current.summary, forceRefresh = true, requestId = requestId)
            } finally {
                if (requestId == activePlaylistRequestId) {
                    _isRefreshingPlaylist.value = false
                }
            }
        }
    }

    fun refreshArtist() {
        val current = _artistDetail.value ?: return
        refreshArtistJob?.cancel()
        openArtistJob?.cancel()
        val requestId = ++activeArtistRequestId
        refreshArtistJob = viewModelScope.launch {
            _isRefreshingArtist.value = true
            try {
                musicRepo.fetchArtistDetail(current.artist).onSuccess {
                    if (requestId == activeArtistRequestId) {
                        _artistDetail.value = it
                    }
                }
            } finally {
                if (requestId == activeArtistRequestId) {
                    _isRefreshingArtist.value = false
                }
            }
        }
    }

    fun setShowQualityBadge(enabled: Boolean) {
        viewModelScope.launch {
            prefsManager.setShowQualityBadge(enabled)
        }
    }

    fun setAutoFetchLyrics(enabled: Boolean) {
        viewModelScope.launch {
            prefsManager.setAutoFetchLyrics(enabled)
        }
    }

    fun setCooldownHours(hours: Int) {
        viewModelScope.launch {
            prefsManager.setCooldownHours(hours)
            showToast(if (hours == 0) "Repeat cooldown disabled" else "Repeat cooldown set to ${hours}h")
            loadHomeFeed()
        }
    }

    fun clearStreamCache() {
        musicRepo.clearStreamCache()
        showToast("Stream URL cache cleared")
    }

    fun clearLyricsCache() {
        viewModelScope.launch {
            lyricsRepo.clearMemoryCache()
            dao.clearLyricsCache()
            showToast("Cached lyrics cleared")
        }
    }

    fun clearCandidatePool() {
        viewModelScope.launch {
            dao.clearCandidates()
            showToast("Discovery pool cleared")
            loadHomeFeed()
        }
    }

    fun clearHistorySelectively() {
        viewModelScope.launch {
            dao.clearHistorySelectively()
            musicRepo.clearDiscoveryCaches()
            homeRefreshJob?.cancel()
            activeHomeRefreshRequestId += 1L
            homeRefreshState.clear()
            rawHomeDiscovery = emptyList()
            _homeFeed.update {
                it.copy(
                    recentlyPlayed = emptyList(),
                    listenAgain = emptyList(),
                    forgottenFavorites = emptyList()
                )
            }
            showToast("History cleared. Playlists, albums, liked songs & downloads kept.")
            val reqId = ++activeHomeRefreshRequestId
            loadHomeFeedInternal(forceRefresh = true, requestId = reqId, refreshGeneration = homeRefreshState.nextGeneration())
        }
    }

    fun setCountryCode(code: String) {
        viewModelScope.launch {
            prefsManager.setCountryCode(code)
            musicRepo.updateLocalization(code)
            loadHomeFeed()
            loadNewFeed()
            showToast("Region updated to $code")
        }
    }

    fun loadHomeFeed() {
        homeRefreshJob?.cancel()
        val requestId = ++activeHomeRefreshRequestId
        val currentGen = homeRefreshState.refreshGeneration
        homeRefreshJob = viewModelScope.launch {
            loadHomeFeedInternal(
                forceRefresh = false,
                requestId = requestId,
                refreshGeneration = currentGen
            )
        }
    }

    private suspend fun loadHomeFeedInternal(
        forceRefresh: Boolean,
        requestId: Long,
        refreshGeneration: Int
    ) {
        if (!forceRefresh) {
            _isLoadingHome.value = true
            _homeError.value = null
        }

        try {
            val prefs = prefsManager.preferences.first()
            val mode = prefs.contentSourceMode
            musicRepo.contentSourceMode = mode

            // One-time stale candidate cache prune strictly after executing in Official Music Only mode
            if (mode == ContentSourceMode.OFFICIAL_MUSIC_ONLY && !prefs.homeCachePrunedOfficialV1) {
                val pruned = recommender.pruneVideoCandidatesOnce()
                if (com.cadence.music.util.TrackContentFilter.debugLoggingEnabled) {
                    Log.d("TrackContentFilter", "rail=candidate_cache_prune removed=$pruned")
                }
                prefsManager.setHomeCachePrunedOfficialV1(true)
            }

            if (!forceRefresh) {
                val localHistory = com.cadence.music.util.TrackContentFilter.filterTracksWithStats(
                    railName = "home_recently_played_initial",
                    tracks = dao.getRecentHistory(24).map { it.toTrack() }.distinctBy { it.id },
                    mode = mode,
                    isCacheRead = true
                ).tracks.take(20)
                val listenAgain = recommender.getListenAgain(12, contentSourceMode = mode)
                val forgotten = recommender.getForgottenFavorites(12, contentSourceMode = mode)
                val initialRanked = recommender.rankTracks(
                    discoveryFallback = rawHomeDiscovery,
                    applyCooldown = prefs.cooldownHours > 0,
                    cooldownHours = prefs.cooldownHours,
                    limit = AppConfig.MAX_QUICK_PICKS,
                    contentSourceMode = mode
                )
                if (requestId != activeHomeRefreshRequestId) return
                if (initialRanked.isNotEmpty() || localHistory.isNotEmpty()) {
                    _homeFeed.update {
                        it.copy(
                            recentlyPlayed = localHistory,
                            listenAgain = listenAgain,
                            forgottenFavorites = forgotten,
                            quickPicks = initialRanked.take(AppConfig.MAX_QUICK_PICKS),
                            topPicks = initialRanked.take(AppConfig.MAX_TOP_PICKS)
                        )
                    }
                }
            }

            val seeds = recommender.getHomeSeedTracks(
                limit = 3,
                contentSourceMode = mode,
                refreshGeneration = refreshGeneration
            )
            val artistSeeds = recommender.getTopArtistNames(limit = 8)
            var fetchedFromMusicSongs = false
            val seedsUsed = mutableListOf<String>()
            var usedContinuationPage = false
            var rawFetched = 0

            val fetchedTracks = mutableListOf<Track>()
            var fetchSucceeded = false
            var fetchError: Throwable? = null

            if (seeds.isNotEmpty()) {
                val mixResult = musicRepo.fetchHomeMixBatch(
                    seedTracks = seeds,
                    forceRefresh = forceRefresh
                )
                mixResult.onSuccess { res ->
                    seedsUsed.addAll(res.seedsUsed)
                    if (res.usedContinuationPage) usedContinuationPage = true
                    rawFetched += res.rawFetched
                    fetchedTracks.addAll(res.tracks)
                    if (res.tracks.isNotEmpty()) fetchSucceeded = true
                }.onFailure { fetchError = it }
            }

            // On manual refresh (or empty mix), also pull rotated MUSIC_SONGS discovery seeds so unseen songs arrive.
            if (forceRefresh || fetchedTracks.size < AppConfig.MAX_TOP_PICKS + AppConfig.MAX_QUICK_PICKS) {
                fetchedFromMusicSongs = true
                val discResult = musicRepo.fetchHomeDiscoveryBatch(
                    countryCode = prefs.countryCode,
                    mode = mode,
                    refreshGeneration = refreshGeneration,
                    forceRefresh = forceRefresh,
                    artistSeeds = artistSeeds
                )
                discResult.onSuccess { res ->
                    seedsUsed.addAll(res.seedsUsed)
                    if (res.usedContinuationPage) usedContinuationPage = true
                    rawFetched += res.rawFetched
                    fetchedTracks.addAll(res.tracks)
                    if (res.tracks.isNotEmpty()) fetchSucceeded = true
                }.onFailure { if (fetchError == null) fetchError = it }
            }

            if (requestId != activeHomeRefreshRequestId) return

            if (!fetchSucceeded && fetchedTracks.isEmpty()) {
                if (forceRefresh) {
                    showToast("Couldn't load new songs — check connection")
                } else {
                    _homeError.value = fetchError?.localizedMessage ?: "Offline — showing your saved library."
                }
                return
            }

            var curated = recommender.filterLiveMixTracks(
                mixTracks = fetchedTracks.distinctBy { it.id },
                cooldownHours = if (forceRefresh) 0 else prefs.cooldownHours,
                limit = AppConfig.MAX_QUICK_PICKS + AppConfig.MAX_TOP_PICKS + 24,
                contentSourceMode = mode
            )

            // Cap MUSIC_SONGS backfill at 1 retry when a rail is sparse (< 3) and did not already come from MUSIC_SONGS.
            if (mode == ContentSourceMode.OFFICIAL_MUSIC_ONLY &&
                !fetchedFromMusicSongs &&
                curated.size < AppConfig.MIN_HOME_RAIL_SIZE
            ) {
                val backfill = musicRepo.fetchHomeDiscoveryBatch(
                    countryCode = prefs.countryCode,
                    mode = mode,
                    refreshGeneration = refreshGeneration + 1,
                    forceRefresh = true,
                    artistSeeds = artistSeeds
                ).getOrNull()
                if (backfill != null) {
                    seedsUsed.addAll(backfill.seedsUsed)
                    if (backfill.usedContinuationPage) usedContinuationPage = true
                    rawFetched += backfill.rawFetched
                    val merged = (curated + backfill.tracks).distinctBy { it.id }
                    curated = com.cadence.music.util.TrackContentFilter.filterTracksWithStats(
                        railName = "home_backfill_music_songs",
                        tracks = merged,
                        mode = mode,
                        fromMusicSongsEndpoint = true
                    ).tracks
                }
            }

            if (requestId != activeHomeRefreshRequestId) return

            // Persist newly discovered filtered tracks into candidate_pool (separate from stats/affinity).
            recommender.ingestDiscoveryCandidates(curated, seedLabel = "home_gen_$refreshGeneration")
            rawHomeDiscovery = curated

            val prevSnapshot = homeRefreshState.previousSnapshotIds
            val cooldownIds = homeRefreshState.recentlyShownIds.snapshot()
            val candidateFallback = recommender.getCandidateTracks(contentSourceMode = mode)
            val combinedPool = (curated + candidateFallback).distinctBy { it.id }
            val baseScores = recommender.getTrackBaseScores(combinedPool)
            val dislikedIds = recommender.getDislikedTrackIds()

            // Explicit Home cross-rail dedup priority:
            // Top Picks -> Quick Picks -> Forgotten Favorites -> Mixes (Recently Played stays truthful).
            val finalTopPicks = FreshnessRanker.rankRail(
                candidates = combinedPool.filter { it.id !in dislikedIds },
                previousSnapshotIds = prevSnapshot,
                recentlyShownIds = cooldownIds,
                targetCount = AppConfig.MAX_TOP_PICKS,
                maxPerArtist = 1,
                refreshGeneration = refreshGeneration,
                baseScores = baseScores
            ).let {
                com.cadence.music.util.TrackContentFilter.filterTracksWithStats(
                    railName = "home_top_picks",
                    tracks = it,
                    mode = mode,
                    fromMusicSongsEndpoint = fetchedFromMusicSongs
                ).tracks
            }
            val usedByTopPicks = finalTopPicks.map { it.id }.toSet()

            val finalQuickPicks = FreshnessRanker.rankRail(
                candidates = combinedPool.filter { it.id !in dislikedIds },
                previousSnapshotIds = prevSnapshot,
                recentlyShownIds = cooldownIds,
                excludeIds = usedByTopPicks,
                targetCount = AppConfig.MAX_QUICK_PICKS,
                maxPerArtist = 2,
                refreshGeneration = refreshGeneration,
                baseScores = baseScores
            ).let {
                com.cadence.music.util.TrackContentFilter.filterTracksWithStats(
                    railName = "home_quick_picks",
                    tracks = it,
                    mode = mode,
                    fromMusicSongsEndpoint = fetchedFromMusicSongs
                ).tracks
            }
            val usedByDiscovery = usedByTopPicks + finalQuickPicks.map { it.id }

            // Recently Played stays strictly truthful to real history without stripping discovery rails.
            val finalRecent = com.cadence.music.util.TrackContentFilter.filterTracksWithStats(
                railName = "home_recently_played",
                tracks = dao.getRecentHistory(24).map { it.toTrack() }.distinctBy { it.id },
                mode = mode,
                isCacheRead = true
            ).tracks.take(20)

            val rawListenAgain = recommender.getListenAgain(24, contentSourceMode = mode)
            val finalListenAgain = FreshnessRanker.rotateSlice(
                items = rawListenAgain,
                refreshGeneration = refreshGeneration,
                limit = 12,
                step = 3
            )

            val rawForgotten = recommender.getForgottenFavorites(24, contentSourceMode = mode)
            val finalForgotten = FreshnessRanker.rotateSlice(
                items = rawForgotten.filter { it.id !in usedByDiscovery }.ifEmpty { rawForgotten },
                refreshGeneration = refreshGeneration,
                limit = 12,
                step = 3
            )

            val usedForMix = usedByDiscovery + finalForgotten.map { it.id }
            val mixArtFallback = combinedPool.firstOrNull { it.id !in usedForMix } ?: finalTopPicks.firstOrNull()
            val seedArtist = seeds.firstOrNull()?.artist ?: artistSeeds.firstOrNull()
            val madeForYou = listOfNotNull(
                (finalTopPicks.getOrNull(refreshGeneration % finalTopPicks.size.coerceAtLeast(1)) ?: finalTopPicks.firstOrNull())?.let {
                    PlaylistSummary(
                        id = "mfy_favorites",
                        title = if (!seedArtist.isNullOrBlank()) "Inspired by $seedArtist" else "Cadence Heavy Rotation",
                        subtitle = "Live YouTube Music mix for your vibe",
                        artworkUrl = it.artworkUrl,
                        url = "local://heavy_rotation",
                        trackCount = finalQuickPicks.size
                    )
                },
                mixArtFallback?.let {
                    PlaylistSummary(
                        id = "mfy_discovery",
                        title = "New Music Mix",
                        subtitle = "Fresh songs chained from your recent plays",
                        artworkUrl = it.artworkUrl,
                        url = "local://new_mix",
                        trackCount = curated.size
                    )
                },
                finalListenAgain.firstOrNull()?.let {
                    PlaylistSummary(
                        id = "mfy_replay",
                        title = "On Repeat",
                        subtitle = "Tracks you keep coming back to",
                        artworkUrl = it.artworkUrl,
                        url = "local://on_repeat",
                        trackCount = finalListenAgain.size
                    )
                }
            )

            if (requestId != activeHomeRefreshRequestId) return

            val emittedIds = (finalTopPicks + finalQuickPicks).map { it.id }.toSet()
            val metrics = homeRefreshState.computeMetrics(emittedIds, prevSnapshot)
            homeRefreshState.recordEmitted(emittedIds)
            if (forceRefresh) {
                prefsManager.saveTabRefreshState(
                    tabKey = "home",
                    generation = refreshGeneration,
                    serializedIds = homeRefreshState.recentlyShownIds.serialize()
                )
            }

            if (BuildConfig.DEBUG) {
                Log.d(
                    "CadenceRefresh",
                    "tab=home refreshGen=$refreshGeneration seedsUsed=$seedsUsed usedContinuationPage=$usedContinuationPage rawFetched=$rawFetched filteredKept=${curated.size} newlyAddedCount=${metrics.newlyAddedCount} overlapCount=${metrics.overlapCount}"
                )
            }

            _homeFeed.value = HomeFeed(
                topPicks = finalTopPicks,
                recentlyPlayed = finalRecent,
                quickPicks = finalQuickPicks,
                listenAgain = finalListenAgain,
                forgottenFavorites = finalForgotten,
                madeForYou = madeForYou,
                stations = musicRepo.getDefaultRadioStations()
            )
            _homeError.value = null
        } catch (e: CancellationException) {
            throw e
        } catch (err: Throwable) {
            if (requestId == activeHomeRefreshRequestId) {
                if (forceRefresh) {
                    showToast("Couldn't load new songs — check connection")
                } else {
                    _homeError.value = err.localizedMessage ?: "Offline — showing your saved library."
                }
            }
        } finally {
            if (requestId == activeHomeRefreshRequestId) {
                _isLoadingHome.value = false
            }
        }
    }

    fun loadNewFeed() {
        newRefreshJob?.cancel()
        val requestId = ++activeNewRefreshRequestId
        val currentGen = newRefreshState.refreshGeneration
        newRefreshJob = viewModelScope.launch {
            loadNewFeedInternal(
                forceRefresh = false,
                requestId = requestId,
                refreshGeneration = currentGen
            )
        }
    }

    private suspend fun loadNewFeedInternal(
        forceRefresh: Boolean,
        requestId: Long,
        refreshGeneration: Int
    ) {
        if (!forceRefresh) {
            _isLoadingNew.value = true
            _newError.value = null
        }
        try {
            val prefs = prefsManager.preferences.first()
            val mode = prefs.contentSourceMode
            musicRepo.contentSourceMode = mode
            val artistSeeds = recommender.getTopArtistNames(limit = 8)

            val res = musicRepo.fetchNewReleasesAndChartsBatch(
                countryCode = prefs.countryCode,
                mode = mode,
                refreshGeneration = refreshGeneration,
                forceRefresh = forceRefresh,
                artistSeeds = artistSeeds
            )
            if (requestId != activeNewRefreshRequestId) return

            res.onSuccess { batch ->
                val prevSnapshot = newRefreshState.previousSnapshotIds
                val cooldownIds = newRefreshState.recentlyShownIds.snapshot()
                val dislikedIds = recommender.getDislikedTrackIds()
                val allLatest = batch.latest.filter { it.id !in dislikedIds }
                val allCharts = batch.charts.filter { it.id !in dislikedIds }
                val combined = (allLatest + allCharts).distinctBy { it.id }

                // Persist newly discovered filtered tracks into candidate_pool.
                recommender.ingestDiscoveryCandidates(combined, seedLabel = "new_gen_$refreshGeneration")

                // Freshness tier FIRST, then known upload/release dates desc (<= 0L pinned last).
                val banners = FreshnessRanker.rankRail(
                    candidates = allLatest.ifEmpty { combined },
                    previousSnapshotIds = prevSnapshot,
                    recentlyShownIds = cooldownIds,
                    targetCount = 6,
                    maxPerArtist = 1,
                    refreshGeneration = refreshGeneration,
                    uploadDatesMs = batch.uploadDatesMs,
                    sortByDateWithinTier = true
                )
                val usedBanners = banners.map { it.id }.toSet()

                val latestSongs = FreshnessRanker.rankRail(
                    candidates = allLatest.ifEmpty { combined },
                    previousSnapshotIds = prevSnapshot,
                    recentlyShownIds = cooldownIds,
                    excludeIds = usedBanners,
                    targetCount = 15,
                    maxPerArtist = 2,
                    refreshGeneration = refreshGeneration,
                    uploadDatesMs = batch.uploadDatesMs,
                    sortByDateWithinTier = true
                )
                val usedLatest = usedBanners + latestSongs.map { it.id }

                val topCharts = FreshnessRanker.rankRail(
                    candidates = allCharts.ifEmpty { combined },
                    previousSnapshotIds = prevSnapshot,
                    recentlyShownIds = cooldownIds,
                    excludeIds = usedLatest,
                    targetCount = 20,
                    maxPerArtist = 2,
                    refreshGeneration = refreshGeneration,
                    uploadDatesMs = batch.uploadDatesMs,
                    sortByDateWithinTier = true
                ).ifEmpty {
                    FreshnessRanker.rankRail(
                        candidates = allCharts.ifEmpty { combined },
                        previousSnapshotIds = prevSnapshot,
                        recentlyShownIds = cooldownIds,
                        targetCount = 20,
                        maxPerArtist = 2,
                        refreshGeneration = refreshGeneration,
                        uploadDatesMs = batch.uploadDatesMs,
                        sortByDateWithinTier = true
                    )
                }

                if (requestId != activeNewRefreshRequestId) return

                val emittedIds = (banners + latestSongs + topCharts).map { it.id }.toSet()
                val metrics = newRefreshState.computeMetrics(emittedIds, prevSnapshot)
                newRefreshState.recordEmitted(emittedIds)
                if (forceRefresh) {
                    prefsManager.saveTabRefreshState(
                        tabKey = "new",
                        generation = refreshGeneration,
                        serializedIds = newRefreshState.recentlyShownIds.serialize()
                    )
                }

                if (BuildConfig.DEBUG) {
                    Log.d(
                        "CadenceRefresh",
                        "tab=new refreshGen=$refreshGeneration seedsUsed=${batch.seedsUsed} usedContinuationPage=${batch.usedContinuationPage} rawFetched=${batch.rawFetched} filteredKept=${combined.size} newlyAddedCount=${metrics.newlyAddedCount} overlapCount=${metrics.overlapCount}"
                    )
                }

                _newFeed.value = NewFeed(
                    featuredBanners = banners,
                    latestSongs = latestSongs,
                    topCharts = topCharts,
                    moodsAndGenres = musicRepo.getDefaultMoodsAndGenres()
                )
                _newError.value = null
            }.onFailure { err ->
                if (requestId == activeNewRefreshRequestId) {
                    if (forceRefresh) {
                        showToast("Couldn't load new songs — check connection")
                    } else {
                        _newError.value = err.localizedMessage ?: "Couldn't load charts offline."
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (err: Throwable) {
            if (requestId == activeNewRefreshRequestId) {
                if (forceRefresh) {
                    showToast("Couldn't load new songs — check connection")
                } else {
                    _newError.value = err.localizedMessage ?: "Couldn't load charts offline."
                }
            }
        } finally {
            if (requestId == activeNewRefreshRequestId) {
                _isLoadingNew.value = false
            }
        }
    }

    fun playRadioStation(station: RadioStation) {
        radioStationJob?.cancel()
        val requestId = ++activeRadioRequestId
        radioStationJob = viewModelScope.launch {
            showToast("Tuning into ${station.title}...")
            musicRepo.searchSongs(station.seedQuery).onSuccess { tracks ->
                if (requestId != activeRadioRequestId) return@onSuccess
                val seed = tracks.firstOrNull()
                if (seed != null) {
                    val liveMix = musicRepo.fetchRadioMix(seed).getOrNull()?.tracks.orEmpty()
                    if (requestId != activeRadioRequestId) return@onSuccess
                    val queue = (listOf(seed) + liveMix.ifEmpty { tracks.drop(1) }).distinctBy { it.id }
                    playerController.playTracks(queue, 0, source = "radio:${station.id}")
                    openNowPlaying()
                } else {
                    showToast("No songs found for ${station.title}")
                }
            }.onFailure {
                if (requestId == activeRadioRequestId) {
                    showToast("Unable to start radio offline.")
                }
            }
        }
    }

    fun playMoodGenre(mood: MoodGenre) {
        _activeTab.value = CadenceTab.SEARCH
        onSearchQueryChanged(mood.title)
        executeSearch(mood.query)
    }

    fun onSearchQueryChanged(query: String) {
        _searchQuery.value = query
        if (query.isBlank()) {
            _searchSuggestions.value = emptyList()
            _hasSearched.value = false
            _searchResults.value = SearchResultsState()
            _searchError.value = null
        }
    }

    fun deleteSearchHistory(query: String) {
        viewModelScope.launch {
            dao.deleteSearchHistory(query)
        }
    }

    fun clearSearchHistory() {
        viewModelScope.launch {
            dao.clearSearchHistory()
        }
    }

    fun setSearchFilter(filter: SearchFilter) {
        _searchFilter.value = filter
        val q = _searchQuery.value.trim()
        _hasMoreSearch.value = q.isNotEmpty() && musicRepo.hasMoreSearch(q, filter)
    }

    fun executeSearch(queryOverride: String? = null) {
        val q = (queryOverride ?: _searchQuery.value).trim()
        if (q.isEmpty()) return
        if (queryOverride != null) _searchQuery.value = queryOverride
        _searchSuggestions.value = emptyList()
        searchJob?.cancel()
        loadMoreSearchJob?.cancel()
        _isLoadingMoreSearch.value = false
        searchJob = viewModelScope.launch {
            dao.upsertSearchHistory(SearchHistoryEntity(query = q, searchedAt = System.currentTimeMillis()))
            _isSearching.value = true
            _hasSearched.value = true
            _searchError.value = null
            musicRepo.searchAll(q).onSuccess { results ->
                _searchResults.value = results
                _hasMoreSearch.value = musicRepo.hasMoreSearch(q, _searchFilter.value)
            }.onFailure { err ->
                _searchError.value = err.localizedMessage ?: "Search failed. Check your connection."
                _hasMoreSearch.value = false
            }
            _isSearching.value = false
        }
    }

    fun loadMoreSearchResults() {
        val q = _searchQuery.value.trim()
        val filter = _searchFilter.value
        if (q.isEmpty() || _isSearching.value || _isLoadingMoreSearch.value) return
        if (!musicRepo.hasMoreSearch(q, filter)) {
            _hasMoreSearch.value = false
            return
        }
        loadMoreSearchJob?.cancel()
        loadMoreSearchJob = viewModelScope.launch {
            _isLoadingMoreSearch.value = true
            musicRepo.loadMoreSearch(q, filter).onSuccess { page ->
                _searchResults.update { cur ->
                    cur.copy(
                        songs = (cur.songs + page.songs).distinctBy { it.id },
                        videos = (cur.videos + page.videos).distinctBy { it.id },
                        albums = (cur.albums + page.albums).distinctBy { it.url },
                        artists = (cur.artists + page.artists).distinctBy { it.channelUrl.ifBlank { it.name } },
                        playlists = (cur.playlists + page.playlists).distinctBy { it.url }
                    )
                }
                _hasMoreSearch.value = musicRepo.hasMoreSearch(q, filter)
            }.onFailure {
                _hasMoreSearch.value = false
            }
            _isLoadingMoreSearch.value = false
        }
    }

    fun clearSearch() {
        searchJob?.cancel()
        loadMoreSearchJob?.cancel()
        _searchQuery.value = ""
        _searchSuggestions.value = emptyList()
        _searchResults.value = SearchResultsState()
        _isLoadingMoreSearch.value = false
        _hasMoreSearch.value = false
        _hasSearched.value = false
        _searchError.value = null
    }

    fun openArtist(artistName: String, channelUrl: String = "", avatarUrl: String = "") {
        openArtistJob?.cancel()
        refreshArtistJob?.cancel()
        val requestId = ++activeArtistRequestId
        val seed = ArtistSummary(
            id = artistName.hashCode().toString(),
            name = artistName,
            avatarUrl = avatarUrl,
            channelUrl = channelUrl
        )
        _isRefreshingArtist.value = false
        _artistDetail.value = ArtistDetailState(artist = seed, isLoading = true)
        openArtistJob = viewModelScope.launch {
            musicRepo.fetchArtistDetail(seed).onSuccess { detail ->
                if (requestId == activeArtistRequestId) {
                    _artistDetail.value = detail
                }
            }.onFailure { err ->
                if (requestId == activeArtistRequestId) {
                    _artistDetail.value = ArtistDetailState(
                        artist = seed,
                        isLoading = false,
                        error = err.localizedMessage ?: "Couldn't load artist page."
                    )
                }
            }
        }
    }

    fun closeArtist() {
        openArtistJob?.cancel()
        refreshArtistJob?.cancel()
        activeArtistRequestId += 1L
        _isRefreshingArtist.value = false
        _artistDetail.value = null
    }

    fun openDownloadedCollection(collectionId: String, title: String) {
        val isAlbum = collectionId.startsWith("album_") ||
            savedAlbumUrls.value.any { "album_${it.hashCode()}" == collectionId }
        val summary = PlaylistSummary(
            id = collectionId,
            title = title.ifBlank { if (isAlbum) "Downloaded Album" else "Downloaded Playlist" },
            subtitle = if (isAlbum) "Downloaded album · Offline" else "Downloaded playlist · Offline",
            artworkUrl = "",
            url = "local://offline_collection/$collectionId",
            isAlbum = isAlbum
        )
        openPlaylist(summary)
    }

    fun openPlaylist(summary: PlaylistSummary) {
        openPlaylistJob?.cancel()
        refreshPlaylistJob?.cancel()
        val requestId = ++activePlaylistRequestId
        _isRefreshingPlaylist.value = false
        _playlistDetail.value = PlaylistDetailState(summary = summary, isLoading = true)
        _playlistSuggestions.value = emptyList()
        openPlaylistJob = viewModelScope.launch {
            openPlaylistInternal(summary, forceRefresh = false, requestId = requestId)
        }
    }

    private suspend fun openPlaylistInternal(
        summary: PlaylistSummary,
        forceRefresh: Boolean,
        requestId: Long = activePlaylistRequestId
    ) {
        when {
            summary.url.startsWith("local://offline_collection/") -> {
                val colId = summary.url.removePrefix("local://offline_collection/")
                val entries = dao.getDownloadsByCollection(colId)
                    .filter {
                        it.status == DownloadStatus.COMPLETED.name &&
                            LocalAudioStorage.exists(container.appContext, it.localAudioPath)
                    }
                    .sortedBy { it.downloadedAt }
                if (requestId != activePlaylistRequestId) return
                val tracks = entries.map { e ->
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
                val totalBytes = entries.sumOf { it.fileSizeBytes }
                val previewUrls = tracks.map { it.artworkUrl }.filter { it.isNotBlank() }.distinct().take(4)
                val firstTitle = entries.firstOrNull()?.collectionTitle.orEmpty().ifBlank { summary.title }
                val isAlbum = summary.isAlbum || colId.startsWith("album_")
                val subtitleText = buildString {
                    append(if (isAlbum) "Downloaded album" else "Downloaded playlist")
                    if (tracks.isNotEmpty()) {
                        append(" · ")
                        append(if (tracks.size == 1) "1 song" else "${tracks.size} songs")
                        if (totalBytes > 0L) {
                            append(" · ")
                            append(AudioFormatHelper.formatBytes(totalBytes))
                        }
                    }
                }
                _playlistDetail.value = PlaylistDetailState(
                    summary = summary.copy(
                        title = firstTitle,
                        subtitle = subtitleText,
                        artworkUrl = tracks.firstOrNull()?.artworkUrl.orEmpty(),
                        trackCount = tracks.size,
                        previewArtworkUrls = previewUrls,
                        isAlbum = isAlbum
                    ),
                    tracks = tracks,
                    isLoading = false
                )
            }
            summary.isLocal && summary.localPlaylistId > 0 -> {
                val entity = dao.getPlaylistById(summary.localPlaylistId)
                val sortKey = entity?.sortOrder ?: summary.sortOrder
                val sort = runCatching { PlaylistTrackSort.valueOf(sortKey) }.getOrDefault(PlaylistTrackSort.CUSTOM)
                val rawRefs = dao.observePlaylistTracks(summary.localPlaylistId).first()
                if (requestId != activePlaylistRequestId) return
                val sortedTracks = sortPlaylistRefs(rawRefs, sort)
                val previewUrls = sortedTracks.map { it.artworkUrl }.filter { it.isNotBlank() }.distinct().take(4)
                val detail = PlaylistDetailState(
                    summary = summary.copy(
                        title = entity?.name ?: summary.title,
                        subtitle = (entity?.description ?: "").ifBlank { "Personal playlist" },
                        artworkUrl = entity?.coverUrl?.ifBlank { sortedTracks.firstOrNull()?.artworkUrl.orEmpty() }
                            ?: summary.artworkUrl,
                        trackCount = sortedTracks.size,
                        isPinned = entity?.isPinned ?: summary.isPinned,
                        sortOrder = sort.name,
                        coverTheme = entity?.coverTheme ?: summary.coverTheme,
                        previewArtworkUrls = previewUrls
                    ),
                    tracks = sortedTracks,
                    isLoading = false
                )
                _playlistDetail.value = detail
                if (sortedTracks.size < 10) {
                    loadPlaylistSuggestions(forceRefresh = forceRefresh)
                }
            }
            summary.url == "local://heavy_rotation" -> {
                if (requestId != activePlaylistRequestId) return
                val tracks = _homeFeed.value.quickPicks
                _playlistDetail.value = PlaylistDetailState(
                    summary.copy(previewArtworkUrls = tracks.map { it.artworkUrl }.filter { it.isNotBlank() }.distinct().take(4)),
                    tracks,
                    isLoading = false
                )
            }
            summary.url == "local://new_mix" -> {
                if (requestId != activePlaylistRequestId) return
                val tracks = rawHomeDiscovery.ifEmpty { _homeFeed.value.topPicks }
                _playlistDetail.value = PlaylistDetailState(
                    summary.copy(previewArtworkUrls = tracks.map { it.artworkUrl }.filter { it.isNotBlank() }.distinct().take(4)),
                    tracks,
                    isLoading = false
                )
            }
            summary.url == "local://on_repeat" -> {
                if (requestId != activePlaylistRequestId) return
                val tracks = _homeFeed.value.listenAgain
                _playlistDetail.value = PlaylistDetailState(
                    summary.copy(previewArtworkUrls = tracks.map { it.artworkUrl }.filter { it.isNotBlank() }.distinct().take(4)),
                    tracks,
                    isLoading = false
                )
            }
            else -> {
                if (summary.id.startsWith("shared_")) {
                    musicRepo.fetchRemotePlaylistDetail(summary.url).onSuccess { (resolvedSummary, tracks) ->
                        if (requestId == activePlaylistRequestId) {
                            _playlistDetail.value = PlaylistDetailState(
                                summary = resolvedSummary,
                                tracks = tracks,
                                isLoading = false
                            )
                        }
                    }.onFailure { err ->
                        if (requestId == activePlaylistRequestId) {
                            _playlistDetail.value = PlaylistDetailState(
                                summary = summary,
                                isLoading = false,
                                error = err.localizedMessage ?: "Couldn't load shared playlist."
                            )
                        }
                    }
                } else {
                    musicRepo.fetchPlaylistTracks(summary).onSuccess { tracks ->
                        if (requestId == activePlaylistRequestId) {
                            _playlistDetail.value = PlaylistDetailState(
                                summary = summary.copy(
                                    trackCount = tracks.size,
                                    previewArtworkUrls = tracks.map { it.artworkUrl }.filter { it.isNotBlank() }.distinct().take(4)
                                ),
                                tracks = tracks,
                                isLoading = false
                            )
                        }
                    }.onFailure { err ->
                        if (requestId == activePlaylistRequestId) {
                            _playlistDetail.value = PlaylistDetailState(
                                summary = summary,
                                isLoading = false,
                                error = err.localizedMessage ?: "Couldn't load playlist."
                            )
                        }
                    }
                }
            }
        }
    }

    fun closePlaylist() {
        openPlaylistJob?.cancel()
        refreshPlaylistJob?.cancel()
        activePlaylistRequestId += 1L
        _isRefreshingPlaylist.value = false
        playlistSuggestionsJob?.cancel()
        addMusicSearchJob?.cancel()
        _playlistSuggestions.value = emptyList()
        _isLoadingSuggestions.value = false
        clearAddMusicSearch()
        _playlistDetail.value = null
    }

    fun setPlaylistCoverTheme(playlistId: Long, theme: PlaylistWallTheme) {
        viewModelScope.launch {
            dao.setPlaylistCoverTheme(playlistId, theme.name)
            _playlistDetail.update { latest ->
                if (latest != null && latest.summary.localPlaylistId == playlistId) {
                    latest.copy(summary = latest.summary.copy(coverTheme = theme.name))
                } else {
                    latest
                }
            }
            showToast("Wall art theme set to ${theme.label}")
        }
    }

    fun loadPlaylistSuggestions(forceRefresh: Boolean = false) {
        val current = _playlistDetail.value ?: return
        if (!current.summary.isLocal || current.tracks.size >= 10) {
            _playlistSuggestions.value = emptyList()
            _isLoadingSuggestions.value = false
            return
        }
        playlistSuggestionsJob?.cancel()
        playlistSuggestionsJob = viewModelScope.launch {
            _isLoadingSuggestions.value = true
            val existingIds = current.tracks.map { it.id }.toSet()
            val seedTracks = current.tracks.shuffled().take(2)
            val suggested = if (seedTracks.isNotEmpty()) {
                musicRepo.fetchHomeMixFeed(seedTracks).getOrDefault(emptyList())
            } else {
                val prefs = prefsManager.preferences.first()
                musicRepo.fetchHomeDiscoveryTracks(prefs.countryCode).getOrDefault(emptyList())
            }
            val filtered = suggested
                .distinctBy { it.id }
                .filter { it.id !in existingIds }
                .take(12)
            if (forceRefresh && filtered.isEmpty()) {
                showToast("Couldn't refresh suggestions right now")
            }
            _playlistSuggestions.value = filtered
            _isLoadingSuggestions.value = false
        }
    }

    fun onAddMusicQueryChanged(query: String) {
        _addMusicQuery.value = query
        addMusicSearchJob?.cancel()
        if (query.isBlank()) {
            _addMusicResults.value = emptyList()
            _isSearchingAddMusic.value = false
            return
        }
        addMusicSearchJob = viewModelScope.launch {
            delay(300L)
            _isSearchingAddMusic.value = true
            musicRepo.searchSongs(query).onSuccess { songs ->
                _addMusicResults.value = songs
            }.onFailure {
                _addMusicResults.value = emptyList()
            }
            _isSearchingAddMusic.value = false
        }
    }

    fun executeAddMusicSearch(query: String) {
        val clean = query.trim()
        if (clean.isEmpty()) return
        _addMusicQuery.value = clean
        addMusicSearchJob?.cancel()
        addMusicSearchJob = viewModelScope.launch {
            _isSearchingAddMusic.value = true
            musicRepo.searchSongs(clean).onSuccess { songs ->
                _addMusicResults.value = songs
            }.onFailure {
                showToast("Couldn't search songs right now")
            }
            _isSearchingAddMusic.value = false
        }
    }

    fun clearAddMusicSearch() {
        addMusicSearchJob?.cancel()
        _addMusicQuery.value = ""
        _addMusicResults.value = emptyList()
        _isSearchingAddMusic.value = false
    }

    fun addTrackToOpenPlaylist(track: Track) {
        val current = _playlistDetail.value ?: return
        val playlistId = current.summary.localPlaylistId
        if (!current.summary.isLocal || playlistId <= 0L) return
        if (current.tracks.any { it.id == track.id }) {
            showToast("Already in playlist")
            return
        }
        viewModelScope.launch {
            val count = dao.countPlaylistTracks(playlistId)
            dao.addTrackToPlaylist(
                PlaylistTrackCrossRef(
                    playlistId = playlistId,
                    trackId = track.id,
                    title = track.title,
                    artist = track.artist,
                    artworkUrl = track.artworkUrl,
                    streamPageUrl = track.streamPageUrl,
                    durationMs = track.durationMs,
                    position = count
                )
            )
            val pl = dao.getPlaylistById(playlistId)
            if (pl != null && pl.coverUrl.isBlank() && track.artworkUrl.isNotBlank()) {
                dao.updatePlaylist(pl.copy(coverUrl = track.artworkUrl, updatedAt = System.currentTimeMillis()))
            } else {
                dao.touchPlaylistUpdatedAt(playlistId)
            }
            var updatedSize = 0
            _playlistDetail.update { latest ->
                if (latest != null && latest.summary.localPlaylistId == playlistId) {
                    val updatedTracks = if (latest.tracks.any { it.id == track.id }) {
                        latest.tracks
                    } else {
                        latest.tracks + track
                    }
                    updatedSize = updatedTracks.size
                    val previewUrls = updatedTracks.map { it.artworkUrl }.filter { it.isNotBlank() }.distinct().take(4)
                    latest.copy(
                        summary = latest.summary.copy(
                            artworkUrl = latest.summary.artworkUrl.ifBlank { track.artworkUrl },
                            trackCount = updatedTracks.size,
                            previewArtworkUrls = previewUrls
                        ),
                        tracks = updatedTracks
                    )
                } else {
                    latest
                }
            }
            if (updatedSize >= 10) {
                _playlistSuggestions.value = emptyList()
            } else {
                _playlistSuggestions.update { list -> list.filter { it.id != track.id } }
            }
            showToast("Added \"${track.title}\"")
        }
    }

    fun setPlaylistListSort(sort: PlaylistListSort) {
        _playlistListSort.value = sort
    }

    fun togglePinPlaylist(playlistId: Long, currentlyPinned: Boolean) {
        viewModelScope.launch {
            val nextPinned = !currentlyPinned
            dao.setPlaylistPinned(playlistId, nextPinned)
            _playlistDetail.update { latest ->
                if (latest != null && latest.summary.localPlaylistId == playlistId) {
                    latest.copy(summary = latest.summary.copy(isPinned = nextPinned))
                } else {
                    latest
                }
            }
            showToast(if (nextPinned) "Playlist pinned to top" else "Playlist unpinned")
        }
    }

    fun renamePlaylist(playlistId: Long, newName: String, newDescription: String) {
        val clean = newName.trim()
        if (clean.isEmpty()) return
        val cleanDesc = newDescription.trim()
        viewModelScope.launch {
            dao.renamePlaylist(playlistId, clean, cleanDesc)
            _playlistDetail.update { latest ->
                if (latest != null && latest.summary.localPlaylistId == playlistId) {
                    latest.copy(
                        summary = latest.summary.copy(
                            title = clean,
                            subtitle = cleanDesc.ifBlank { "Personal playlist" }
                        )
                    )
                } else {
                    latest
                }
            }
            showToast("Playlist updated")
        }
    }

    fun setPlaylistTrackSort(sort: PlaylistTrackSort) {
        val current = _playlistDetail.value ?: return
        val targetPlaylistId = current.summary.localPlaylistId
        val targetUrl = current.summary.url
        val isLocal = current.summary.isLocal && targetPlaylistId > 0L
        viewModelScope.launch {
            if (isLocal) {
                dao.setPlaylistSortOrder(targetPlaylistId, sort.name)
                val rawRefs = dao.observePlaylistTracks(targetPlaylistId).first()
                val sorted = sortPlaylistRefs(rawRefs, sort)
                _playlistDetail.update { latest ->
                    if (latest != null && latest.summary.localPlaylistId == targetPlaylistId) {
                        latest.copy(
                            summary = latest.summary.copy(sortOrder = sort.name),
                            tracks = sorted
                        )
                    } else {
                        latest
                    }
                }
            } else {
                _playlistDetail.update { latest ->
                    if (latest != null && latest.summary.url == targetUrl) {
                        latest.copy(
                            summary = latest.summary.copy(sortOrder = sort.name),
                            tracks = sortTracks(latest.tracks, sort)
                        )
                    } else {
                        latest
                    }
                }
            }
        }
    }

    fun moveTrackInPlaylist(playlistId: Long, fromIndex: Int, toIndex: Int) {
        var reordered: List<Track>? = null
        _playlistDetail.update { latest ->
            if (latest == null || latest.summary.localPlaylistId != playlistId) return@update latest
            if (fromIndex !in latest.tracks.indices || toIndex !in latest.tracks.indices || fromIndex == toIndex) {
                return@update latest
            }
            val mutable = latest.tracks.toMutableList()
            val moved = mutable.removeAt(fromIndex)
            mutable.add(toIndex, moved)
            reordered = mutable
            latest.copy(
                summary = latest.summary.copy(sortOrder = PlaylistTrackSort.CUSTOM.name),
                tracks = mutable
            )
        }
        val toPersist = reordered ?: return
        viewModelScope.launch {
            dao.setPlaylistSortOrder(playlistId, PlaylistTrackSort.CUSTOM.name)
            toPersist.forEachIndexed { idx, track ->
                dao.updatePlaylistTrackPosition(playlistId, track.id, idx)
            }
        }
    }

    private fun sortPlaylistRefs(refs: List<PlaylistTrackCrossRef>, sort: PlaylistTrackSort): List<Track> {
        val ordered = when (sort) {
            PlaylistTrackSort.CUSTOM -> refs.sortedWith(compareBy({ it.position }, { -it.addedAt }))
            PlaylistTrackSort.TITLE_ASC -> refs.sortedBy { it.title.lowercase() }
            PlaylistTrackSort.TITLE_DESC -> refs.sortedByDescending { it.title.lowercase() }
            PlaylistTrackSort.ARTIST_ASC -> refs.sortedBy { it.artist.lowercase() }
            PlaylistTrackSort.DURATION_SHORT -> refs.sortedBy { it.durationMs }
            PlaylistTrackSort.DURATION_LONG -> refs.sortedByDescending { it.durationMs }
            PlaylistTrackSort.RECENTLY_ADDED -> refs.sortedByDescending { it.addedAt }
        }
        return ordered.map { it.toTrack() }
    }

    private fun sortTracks(tracks: List<Track>, sort: PlaylistTrackSort): List<Track> = when (sort) {
        PlaylistTrackSort.CUSTOM, PlaylistTrackSort.RECENTLY_ADDED -> tracks
        PlaylistTrackSort.TITLE_ASC -> tracks.sortedBy { it.title.lowercase() }
        PlaylistTrackSort.TITLE_DESC -> tracks.sortedByDescending { it.title.lowercase() }
        PlaylistTrackSort.ARTIST_ASC -> tracks.sortedBy { it.artist.lowercase() }
        PlaylistTrackSort.DURATION_SHORT -> tracks.sortedBy { it.durationMs }
        PlaylistTrackSort.DURATION_LONG -> tracks.sortedByDescending { it.durationMs }
    }

    fun toggleFavorite(track: Track) {
        val previousFav = track.id in favoriteIds.value
        val nextFav = !previousFav
        val token = favoriteToggleSeq.incrementAndGet()
        latestFavoriteTokens[track.id] = token
        _optimisticFavorites.update { it + (track.id to nextFav) }
        if (playback.value.currentTrack?.id == track.id) {
            playerController.updateCurrentFavoriteState(nextFav)
        }
        viewModelScope.launch {
            executeFavoriteToggle(
                previousFav = previousFav,
                isLatest = { latestFavoriteTokens[track.id] == token },
                isCurrentTrack = { playback.value.currentTrack?.id == track.id },
                updateCurrentFavorite = playerController::updateCurrentFavoriteState,
                persistToggle = { recommender.toggleFavorite(track) },
                clearOptimistic = {
                    if (latestFavoriteTokens.remove(track.id, token)) {
                        _optimisticFavorites.update { it - track.id }
                    }
                },
                showToast = ::showToast
            )
        }
    }

    fun dislikeTrack(track: Track) {
        viewModelScope.launch {
            recommender.dislikeTrack(track)
            showToast("We'll play less like \"${track.title}\"")
            if (playback.value.currentTrack?.id == track.id) {
                playerController.skipToNext()
            }
        }
    }

    fun requestAddToPlaylist(track: Track) {
        _trackForPlaylistDialog.value = track
        viewModelScope.launch {
            val existing = dao.getPlaylistIdsContainingTrack(track.id).toSet()
            _selectedPlaylistIdsForDialog.value = existing
        }
    }

    fun dismissAddToPlaylist() {
        _trackForPlaylistDialog.value = null
        _selectedPlaylistIdsForDialog.value = emptySet()
    }

    fun saveTrackPlaylists(track: Track, selectedIds: Set<Long>) {
        viewModelScope.launch {
            var toAdd: Set<Long> = emptySet()
            var toRemove: Set<Long> = emptySet()
            var affectedIds: Set<Long> = emptySet()
            database.withTransaction {
                val existingIds = dao.getPlaylistIdsContainingTrack(track.id).toSet()
                toAdd = selectedIds - existingIds
                toRemove = existingIds - selectedIds
                affectedIds = toAdd + toRemove

                toAdd.forEach { playlistId ->
                    val count = dao.countPlaylistTracks(playlistId)
                    dao.addTrackToPlaylist(
                        PlaylistTrackCrossRef(
                            playlistId = playlistId,
                            trackId = track.id,
                            title = track.title,
                            artist = track.artist,
                            artworkUrl = track.artworkUrl,
                            streamPageUrl = track.streamPageUrl,
                            durationMs = track.durationMs,
                            position = count
                        )
                    )
                    val pl = dao.getPlaylistById(playlistId)
                    if (pl != null && pl.coverUrl.isBlank() && track.artworkUrl.isNotBlank()) {
                        dao.updatePlaylist(pl.copy(coverUrl = track.artworkUrl, updatedAt = System.currentTimeMillis()))
                    } else {
                        dao.touchPlaylistUpdatedAt(playlistId)
                    }
                }

                toRemove.forEach { playlistId ->
                    dao.removeTrackFromPlaylist(playlistId, track.id)
                    dao.touchPlaylistUpdatedAt(playlistId)
                }
            }

            // Refresh open playlist detail if affected
            val currentDetail = _playlistDetail.value
            if (currentDetail != null && currentDetail.summary.localPlaylistId in affectedIds) {
                openPlaylist(currentDetail.summary)
            }

            val message = when {
                toAdd.isEmpty() && toRemove.isEmpty() -> "No changes made"
                toAdd.isNotEmpty() && toRemove.isEmpty() ->
                    if (toAdd.size == 1) "Added to 1 playlist" else "Added to ${toAdd.size} playlists"
                toRemove.isNotEmpty() && toAdd.isEmpty() ->
                    if (toRemove.size == 1) "Removed from 1 playlist" else "Removed from ${toRemove.size} playlists"
                else -> "Playlists updated"
            }
            showToast(message)
            _trackForPlaylistDialog.value = null
            _selectedPlaylistIdsForDialog.value = emptySet()
        }
    }

    fun createPlaylist(name: String, initialTrack: Track? = null, alsoSelectInDialog: Boolean = false) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val id = dao.insertPlaylist(
                PlaylistEntity(
                    name = clean,
                    description = "Personal playlist",
                    coverUrl = initialTrack?.artworkUrl.orEmpty(),
                    createdAt = now,
                    updatedAt = now
                )
            )
            if (alsoSelectInDialog) {
                _selectedPlaylistIdsForDialog.update { it + id }
                showToast("Created \"$clean\"")
            } else if (initialTrack != null) {
                dao.addTrackToPlaylist(
                    PlaylistTrackCrossRef(
                        playlistId = id,
                        trackId = initialTrack.id,
                        title = initialTrack.title,
                        artist = initialTrack.artist,
                        artworkUrl = initialTrack.artworkUrl,
                        streamPageUrl = initialTrack.streamPageUrl,
                        durationMs = initialTrack.durationMs
                    )
                )
                showToast("Added to \"$clean\"")
                _trackForPlaylistDialog.value = null
            } else {
                showToast("Created playlist \"$clean\"")
            }
        }
    }

    fun addTrackToPlaylist(playlist: PlaylistEntity, track: Track) {
        viewModelScope.launch {
            val count = dao.countPlaylistTracks(playlist.id)
            dao.addTrackToPlaylist(
                PlaylistTrackCrossRef(
                    playlistId = playlist.id,
                    trackId = track.id,
                    title = track.title,
                    artist = track.artist,
                    artworkUrl = track.artworkUrl,
                    streamPageUrl = track.streamPageUrl,
                    durationMs = track.durationMs,
                    position = count
                )
            )
            if (playlist.coverUrl.isBlank() && track.artworkUrl.isNotBlank()) {
                dao.updatePlaylist(playlist.copy(coverUrl = track.artworkUrl))
            }
            showToast("Added to \"${playlist.name}\"")
            _trackForPlaylistDialog.value = null
        }
    }

    fun deletePlaylist(playlistId: Long) {
        viewModelScope.launch {
            dao.deletePlaylist(playlistId)
            closePlaylist()
            showToast("Playlist deleted")
        }
    }

    fun removeTrackFromLocalPlaylist(playlistId: Long, trackId: String) {
        viewModelScope.launch {
            dao.removeTrackFromPlaylist(playlistId, trackId)
            _playlistDetail.update { latest ->
                if (latest != null && latest.summary.localPlaylistId == playlistId) {
                    val remaining = latest.tracks.filterNot { it.id == trackId }
                    latest.copy(
                        summary = latest.summary.copy(
                            trackCount = remaining.size,
                            previewArtworkUrls = remaining.map { it.artworkUrl }.filter { it.isNotBlank() }.distinct().take(4)
                        ),
                        tracks = remaining
                    )
                } else {
                    latest
                }
            }
        }
    }

    fun clearHistory() {
        clearHistorySelectively()
    }

    fun toggleSaveArtist(artist: ArtistSummary) {
        val key = artist.name.trim().lowercase()
        if (key.isEmpty()) return
        viewModelScope.launch {
            val existing = dao.getSavedArtist(key)
            if (existing != null) {
                dao.deleteSavedArtist(key)
                showToast("Removed from Artists")
            } else {
                dao.upsertSavedArtist(
                    SavedArtistEntity(
                        artistKey = key,
                        name = artist.name.trim(),
                        channelUrl = artist.channelUrl,
                        avatarUrl = artist.avatarUrl,
                        subscriberText = artist.subscriberText,
                        savedAt = System.currentTimeMillis()
                    )
                )
                showToast("Saved to Artists")
            }
        }
    }

    fun removeSavedArtist(artistKey: String) {
        viewModelScope.launch {
            dao.deleteSavedArtist(artistKey)
            showToast("Removed from Artists")
        }
    }

    fun toggleSaveAlbum(summary: PlaylistSummary) {
        if (summary.isLocal || !summary.url.startsWith("http")) return
        viewModelScope.launch {
            val existing = dao.getSavedAlbum(summary.url)
            if (existing != null) {
                dao.deleteSavedAlbum(summary.url)
                showToast("Removed from Albums")
            } else {
                dao.upsertSavedAlbum(
                    SavedAlbumEntity(
                        albumUrl = summary.url,
                        title = summary.title,
                        subtitle = summary.subtitle,
                        artworkUrl = summary.artworkUrl,
                        trackCount = summary.trackCount,
                        isPinned = false,
                        savedAt = System.currentTimeMillis()
                    )
                )
                showToast("Saved to Albums")
            }
        }
    }

    fun togglePinAlbum(albumUrl: String, currentlyPinned: Boolean) {
        viewModelScope.launch {
            val nextPinned = !currentlyPinned
            dao.setSavedAlbumPinned(albumUrl, nextPinned)
            showToast(if (nextPinned) "Album pinned to top" else "Album unpinned")
        }
    }

    fun removeSavedAlbum(albumUrl: String) {
        viewModelScope.launch {
            dao.deleteSavedAlbum(albumUrl)
            showToast("Removed from Albums")
        }
    }

    fun openAudioOutputPicker(activityContext: Context) {
        playerController.openNativeAudioOutputPicker(activityContext)
    }

    fun setAccentThemeMode(mode: AccentThemeMode) {
        viewModelScope.launch {
            prefsManager.setAccentThemeMode(mode)
        }
    }

    fun clearSnackbarEvent(eventId: Long) {
        _snackbarEvent.update { current -> if (current?.id == eventId) null else current }
    }

    fun dismissSharedLinkSheet() {
        sharedLinkJob?.cancel()
        sharedLinkJob = null
        lastHandledIntentSignature = null
        _sharedLinkState.value = SharedLinkSheetState.Hidden
    }

    fun handleIncomingIntent(intent: Intent?, allowDuplicate: Boolean = false) {
        if (intent == null) return
        val action = intent.action ?: return
        val rawPayload = when (action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_VIEW -> intent.dataString
            else -> return
        }
        if (rawPayload.isNullOrBlank()) return
        val signature = "$action|$rawPayload"
        if (!allowDuplicate && signature == lastHandledIntentSignature) return
        lastHandledIntentSignature = signature

        when (val parsed = YouTubeLinkParser.parseFromSharedText(rawPayload)) {
            null -> {
                showToast("Unsupported or invalid YouTube link")
            }
            is ParsedYouTubeLink.TrackLink -> {
                sharedLinkJob?.cancel()
                _sharedLinkState.value = SharedLinkSheetState.Loading(parsed.url)
                sharedLinkJob = viewModelScope.launch {
                    musicRepo.fetchTrackByUrl(parsed.videoId, parsed.url)
                        .onSuccess { track ->
                            _sharedLinkState.value = SharedLinkSheetState.Ready(track)
                        }
                        .onFailure {
                            _sharedLinkState.value = SharedLinkSheetState.Hidden
                            showToast("Couldn't load shared track")
                        }
                }
            }
            is ParsedYouTubeLink.PlaylistLink -> {
                val placeholder = PlaylistSummary(
                    id = "shared_${parsed.playlistId}",
                    title = "Loading Playlist…",
                    subtitle = "Shared from YouTube",
                    artworkUrl = "",
                    url = parsed.url,
                    isLocal = false
                )
                openPlaylist(placeholder)
            }
            is ParsedYouTubeLink.ChannelLink -> {
                openArtist(
                    artistName = parsed.displayHint,
                    channelUrl = parsed.channelUrl
                )
            }
        }
    }

    fun saveRemotePlaylistCopy(summary: PlaylistSummary, tracks: List<Track>) {
        if (tracks.isEmpty()) return
        viewModelScope.launch {
            val cleanTitle = summary.title.trim().ifBlank { "Saved Playlist" }
            val now = System.currentTimeMillis()
            database.withTransaction {
                val newId = dao.insertPlaylist(
                    PlaylistEntity(
                        name = cleanTitle,
                        description = summary.subtitle.ifBlank { "Imported from YouTube" },
                        coverUrl = summary.artworkUrl.ifBlank { tracks.firstOrNull()?.artworkUrl.orEmpty() },
                        createdAt = now,
                        updatedAt = now
                    )
                )
                tracks.distinctBy { it.id }.forEachIndexed { idx, track ->
                    dao.addTrackToPlaylist(
                        PlaylistTrackCrossRef(
                            playlistId = newId,
                            trackId = track.id,
                            title = track.title,
                            artist = track.artist,
                            artworkUrl = track.artworkUrl,
                            streamPageUrl = track.streamPageUrl,
                            durationMs = track.durationMs,
                            addedAt = now,
                            position = idx
                        )
                    )
                }
            }
            showToast("Saved \"$cleanTitle\" to Library")
        }
    }

    fun removeDuplicatesFromLocalPlaylist(playlistId: Long, duplicateTracks: List<Track>) {
        if (playlistId <= 0L || duplicateTracks.isEmpty()) return
        viewModelScope.launch {
            val existingRefs = dao.observePlaylistTracks(playlistId).first()
            val keptIds = com.cadence.music.util.PlaylistCleaner.computeKeptTrackIds(existingRefs.map { it.toTrack() })
            val dupIds = com.cadence.music.util.PlaylistCleaner.computeSafeDuplicateIdsToRemove(
                duplicateTracks = duplicateTracks,
                keptIds = keptIds
            )
            val removedRefs = existingRefs.filter { it.trackId in dupIds }
            if (removedRefs.isEmpty()) return@launch

            database.withTransaction {
                removedRefs.forEach { ref ->
                    dao.removeTrackFromPlaylist(playlistId, ref.trackId)
                }
                dao.touchPlaylistUpdatedAt(playlistId)
            }

            val refreshedRefs = dao.observePlaylistTracks(playlistId).first()
            updateOpenPlaylistFromRefs(playlistId, refreshedRefs)

            val count = removedRefs.size
            val msg = if (count == 1) "Removed 1 duplicate" else "Removed $count duplicates"
            val eventId = snackbarEventSeq.incrementAndGet()
            _snackbarEvent.value = SnackbarActionEvent(
                id = eventId,
                message = msg,
                actionLabel = "Undo",
                onAction = {
                    viewModelScope.launch {
                        val restored = runCatching {
                            var didRestore = false
                            database.withTransaction {
                                if (dao.getPlaylistById(playlistId) != null) {
                                    removedRefs.forEach { ref ->
                                        dao.addTrackToPlaylist(ref)
                                    }
                                    dao.touchPlaylistUpdatedAt(playlistId)
                                    didRestore = true
                                }
                            }
                            didRestore
                        }.getOrDefault(false)
                        if (restored) {
                            val restoredRefs = dao.observePlaylistTracks(playlistId).first()
                            updateOpenPlaylistFromRefs(playlistId, restoredRefs)
                        }
                    }
                }
            )
        }
    }

    private fun updateOpenPlaylistFromRefs(playlistId: Long, refs: List<PlaylistTrackCrossRef>) {
        _playlistDetail.update { latest ->
            if (latest != null && latest.summary.localPlaylistId == playlistId) {
                val sort = runCatching { PlaylistTrackSort.valueOf(latest.summary.sortOrder) }
                    .getOrDefault(PlaylistTrackSort.CUSTOM)
                val sorted = sortPlaylistRefs(refs, sort)
                latest.copy(
                    summary = latest.summary.copy(
                        trackCount = sorted.size,
                        previewArtworkUrls = sorted.map { it.artworkUrl }.filter { it.isNotBlank() }.distinct().take(4)
                    ),
                    tracks = sorted
                )
            } else {
                latest
            }
        }
    }

    fun addTracksToPlaylists(
        tracks: List<Track>,
        targetPlaylistIds: Set<Long>,
        removeFromSourcePlaylistId: Long? = null
    ) {
        val orderedTracks = tracks.filter { it.id.isNotBlank() }.distinctBy { it.id }
        val cleanTargets = if (removeFromSourcePlaylistId != null && removeFromSourcePlaylistId > 0L) {
            targetPlaylistIds.filter { it > 0L && it != removeFromSourcePlaylistId }.toSet()
        } else {
            targetPlaylistIds.filter { it > 0L }.toSet()
        }
        if (orderedTracks.isEmpty() || cleanTargets.isEmpty()) return

        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val now = System.currentTimeMillis()
            var totalInserted = 0
            var validTargetsFound = 0
            val insertedIdsByTarget = LinkedHashMap<Long, List<String>>()
            val touchedTargetNames = mutableListOf<String>()
            var removedSourceRefs: List<PlaylistTrackCrossRef> = emptyList()
            val validSourceId = removeFromSourcePlaylistId?.takeIf { it > 0L }

            database.withTransaction {
                for (targetId in cleanTargets) {
                    val targetPlaylist = dao.getPlaylistById(targetId) ?: continue
                    validTargetsFound++
                    val existingRefs = dao.getPlaylistTrackRefs(targetId)
                    val newRefs = PlaylistBulkOrganize.buildNewTrackRefs(
                        playlistId = targetId,
                        orderedTracks = orderedTracks,
                        existingRefs = existingRefs,
                        now = now
                    )
                    if (newRefs.isNotEmpty()) {
                        dao.addTracksToPlaylist(newRefs)
                        insertedIdsByTarget[targetId] = newRefs.map { it.trackId }
                        if (targetPlaylist.coverUrl.isBlank()) {
                            val firstArt = newRefs.firstOrNull { it.artworkUrl.isNotBlank() }?.artworkUrl.orEmpty()
                            if (firstArt.isNotBlank()) {
                                dao.updatePlaylist(targetPlaylist.copy(coverUrl = firstArt, updatedAt = now))
                            } else {
                                dao.touchPlaylistUpdatedAt(targetId, now)
                            }
                        } else {
                            dao.touchPlaylistUpdatedAt(targetId, now)
                        }
                        totalInserted += newRefs.size
                        touchedTargetNames.add(targetPlaylist.name)
                    }
                }

                if (
                    validSourceId != null &&
                    PlaylistBulkOrganize.shouldDeleteSourceOnMove(validTargetsFound) &&
                    dao.getPlaylistById(validSourceId) != null
                ) {
                    val sourceIdsToRemove = orderedTracks.map { it.id }.toSet()
                    val existingSourceRefs = dao.getPlaylistTrackRefs(validSourceId)
                    removedSourceRefs = existingSourceRefs.filter { it.trackId in sourceIdsToRemove }
                    if (removedSourceRefs.isNotEmpty()) {
                        PlaylistBulkOrganize.chunkTrackIds(removedSourceRefs.map { it.trackId }).forEach { chunk ->
                            dao.removeTracksFromPlaylist(validSourceId, chunk)
                        }
                        dao.touchPlaylistUpdatedAt(validSourceId, now)
                    }
                }
            }

            if (validTargetsFound == 0) {
                showToast("Selected playlist no longer exists")
                return@launch
            }

            cleanTargets.forEach { targetId ->
                if (_playlistDetail.value?.summary?.localPlaylistId == targetId) {
                    updateOpenPlaylistFromRefs(targetId, dao.getPlaylistTrackRefs(targetId))
                }
            }
            if (validSourceId != null) {
                updateOpenPlaylistFromRefs(validSourceId, dao.getPlaylistTrackRefs(validSourceId))
            }

            val targetLabel = when {
                touchedTargetNames.size == 1 -> touchedTargetNames.first()
                touchedTargetNames.size > 1 -> "${touchedTargetNames.size} playlists"
                else -> {
                    val singleTarget = if (cleanTargets.size == 1) dao.getPlaylistById(cleanTargets.first())?.name else null
                    singleTarget ?: "${cleanTargets.size} playlists"
                }
            }
            if (validSourceId != null && removedSourceRefs.isNotEmpty()) {
                val movedCount = removedSourceRefs.size
                val msg = if (movedCount == 1) "Moved 1 song to $targetLabel" else "Moved $movedCount songs to $targetLabel"
                postUndoSnackbar(
                    message = msg,
                    playlistId = validSourceId,
                    removedRefs = removedSourceRefs,
                    insertedIdsByTarget = insertedIdsByTarget
                )
            } else if (totalInserted == 0) {
                val alreadyMsg = if (cleanTargets.size == 1) {
                    "Selected songs are already in that playlist"
                } else {
                    "Selected songs are already in those playlists"
                }
                showToast(alreadyMsg)
            } else {
                val msg = if (cleanTargets.size == 1) {
                    PlaylistBulkOrganize.formatSingleTargetCopyMessage(totalInserted, targetLabel)
                } else {
                    "Added to ${touchedTargetNames.size} playlists"
                }
                showToast(msg)
            }
        }
    }

    fun createPlaylistAndAddTracks(
        name: String,
        description: String,
        tracks: List<Track>,
        removeFromSourcePlaylistId: Long? = null
    ) {
        val cleanName = name.trim()
        val orderedTracks = tracks.filter { it.id.isNotBlank() }.distinctBy { it.id }
        if (cleanName.isBlank() || orderedTracks.isEmpty()) return

        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val validSourceId = removeFromSourcePlaylistId?.takeIf { it > 0L }
            var removedSourceRefs: List<PlaylistTrackCrossRef> = emptyList()
            var createdPlaylistId = 0L
            var createdTrackIds: List<String> = emptyList()

            database.withTransaction {
                val coverUrl = orderedTracks.firstOrNull { it.artworkUrl.isNotBlank() }?.artworkUrl.orEmpty()
                createdPlaylistId = dao.insertPlaylist(
                    PlaylistEntity(
                        name = cleanName,
                        description = description.trim(),
                        coverUrl = coverUrl,
                        createdAt = now,
                        updatedAt = now
                    )
                )
                val newRefs = PlaylistBulkOrganize.buildNewTrackRefs(
                    playlistId = createdPlaylistId,
                    orderedTracks = orderedTracks,
                    existingRefs = emptyList(),
                    now = now
                )
                if (newRefs.isNotEmpty()) {
                    dao.addTracksToPlaylist(newRefs)
                    dao.touchPlaylistUpdatedAt(createdPlaylistId, now)
                    createdTrackIds = newRefs.map { it.trackId }
                }

                if (
                    validSourceId != null &&
                    createdPlaylistId > 0L &&
                    dao.getPlaylistById(validSourceId) != null
                ) {
                    val sourceIdsToRemove = orderedTracks.map { it.id }.toSet()
                    val existingSourceRefs = dao.getPlaylistTrackRefs(validSourceId)
                    removedSourceRefs = existingSourceRefs.filter { it.trackId in sourceIdsToRemove }
                    if (removedSourceRefs.isNotEmpty()) {
                        PlaylistBulkOrganize.chunkTrackIds(removedSourceRefs.map { it.trackId }).forEach { chunk ->
                            dao.removeTracksFromPlaylist(validSourceId, chunk)
                        }
                        dao.touchPlaylistUpdatedAt(validSourceId, now)
                    }
                }
            }

            if (validSourceId != null) {
                updateOpenPlaylistFromRefs(validSourceId, dao.getPlaylistTrackRefs(validSourceId))
            }

            val countLabel = if (orderedTracks.size == 1) "1 song" else "${orderedTracks.size} songs"
            if (validSourceId != null && removedSourceRefs.isNotEmpty()) {
                val insertedMap = if (createdPlaylistId > 0L && createdTrackIds.isNotEmpty()) {
                    mapOf(createdPlaylistId to createdTrackIds)
                } else {
                    emptyMap()
                }
                postUndoSnackbar(
                    message = "Moved $countLabel to $cleanName",
                    playlistId = validSourceId,
                    removedRefs = removedSourceRefs,
                    insertedIdsByTarget = insertedMap,
                    createdPlaylistIdToDelete = createdPlaylistId.takeIf { it > 0L }
                )
            } else {
                showToast("Added $countLabel to $cleanName")
            }
        }
    }

    fun removeTracksFromLocalPlaylist(playlistId: Long, trackIds: Set<String>) {
        if (playlistId <= 0L || trackIds.isEmpty()) return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val now = System.currentTimeMillis()
            var removedRefs: List<PlaylistTrackCrossRef> = emptyList()

            database.withTransaction {
                if (dao.getPlaylistById(playlistId) == null) return@withTransaction
                val existingRefs = dao.getPlaylistTrackRefs(playlistId)
                removedRefs = existingRefs.filter { it.trackId in trackIds }
                if (removedRefs.isNotEmpty()) {
                    PlaylistBulkOrganize.chunkTrackIds(removedRefs.map { it.trackId }).forEach { chunk ->
                        dao.removeTracksFromPlaylist(playlistId, chunk)
                    }
                    dao.touchPlaylistUpdatedAt(playlistId, now)
                }
            }

            if (removedRefs.isEmpty()) return@launch
            updateOpenPlaylistFromRefs(playlistId, dao.getPlaylistTrackRefs(playlistId))

            val count = removedRefs.size
            val msg = if (count == 1) "Removed 1 song" else "Removed $count songs"
            postUndoSnackbar(
                message = msg,
                playlistId = playlistId,
                removedRefs = removedRefs
            )
        }
    }

    private fun postUndoSnackbar(
        message: String,
        playlistId: Long,
        removedRefs: List<PlaylistTrackCrossRef>,
        insertedIdsByTarget: Map<Long, List<String>> = emptyMap(),
        createdPlaylistIdToDelete: Long? = null
    ) {
        val eventId = snackbarEventSeq.incrementAndGet()
        _snackbarEvent.value = SnackbarActionEvent(
            id = eventId,
            message = message,
            actionLabel = "Undo",
            onAction = {
                viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    val undoResult = runCatching {
                        val undoNow = System.currentTimeMillis()
                        var didRestoreSource = false
                        val rolledBackTargetIds = mutableListOf<Long>()
                        var deletedCreatedPlaylist = false
                        database.withTransaction {
                            if (dao.getPlaylistById(playlistId) != null) {
                                dao.addTracksToPlaylist(removedRefs)
                                dao.touchPlaylistUpdatedAt(playlistId, undoNow)
                                didRestoreSource = true
                            }
                            if (createdPlaylistIdToDelete != null) {
                                if (dao.getPlaylistById(createdPlaylistIdToDelete) != null) {
                                    dao.deletePlaylist(createdPlaylistIdToDelete)
                                    deletedCreatedPlaylist = true
                                }
                            } else {
                                insertedIdsByTarget.forEach { (targetId, addedIds) ->
                                    if (addedIds.isNotEmpty() && dao.getPlaylistById(targetId) != null) {
                                        PlaylistBulkOrganize.chunkTrackIds(addedIds).forEach { chunk ->
                                            dao.removeTracksFromPlaylist(targetId, chunk)
                                        }
                                        dao.touchPlaylistUpdatedAt(targetId, undoNow)
                                        rolledBackTargetIds.add(targetId)
                                    }
                                }
                            }
                        }
                        Triple(didRestoreSource, rolledBackTargetIds, deletedCreatedPlaylist)
                    }.getOrNull()

                    if (undoResult != null) {
                        val (didRestoreSource, rolledBackTargetIds, deletedCreatedPlaylist) = undoResult
                        val openPlaylistId = _playlistDetail.value?.summary?.localPlaylistId
                        if (didRestoreSource && openPlaylistId == playlistId) {
                            updateOpenPlaylistFromRefs(playlistId, dao.getPlaylistTrackRefs(playlistId))
                        }
                        if (deletedCreatedPlaylist && createdPlaylistIdToDelete != null && openPlaylistId == createdPlaylistIdToDelete) {
                            closePlaylist()
                        } else {
                            rolledBackTargetIds.forEach { targetId ->
                                if (_playlistDetail.value?.summary?.localPlaylistId == targetId) {
                                    updateOpenPlaylistFromRefs(targetId, dao.getPlaylistTrackRefs(targetId))
                                }
                            }
                        }
                    }
                }
            }
        )
    }

    private fun TrackStatsEntity.toTrack() = Track(
        id = trackId,
        title = title,
        artist = artist,
        artworkUrl = artworkUrl,
        durationMs = durationMs,
        streamPageUrl = streamPageUrl,
        isFavorite = isFavorite
    )

    private fun PlayHistoryEntity.toTrack() = Track(
        id = trackId,
        title = title,
        artist = artist,
        artworkUrl = artworkUrl,
        durationMs = durationMs,
        streamPageUrl = streamPageUrl
    )

    private fun PlaylistTrackCrossRef.toTrack() = Track(
        id = trackId,
        title = title,
        artist = artist,
        artworkUrl = artworkUrl,
        durationMs = durationMs,
        streamPageUrl = streamPageUrl
    )
}

class MainViewModelFactory(private val container: AppContainer) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(MainViewModel::class.java)) {
            return MainViewModel(container) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
    }
}

internal suspend fun executeFavoriteToggle(
    previousFav: Boolean,
    isCurrentTrack: () -> Boolean,
    updateCurrentFavorite: (Boolean) -> Unit,
    persistToggle: suspend () -> Boolean,
    clearOptimistic: () -> Unit,
    showToast: (String) -> Unit,
    isLatest: () -> Boolean = { true }
) {
    try {
        val isNowFav = persistToggle()
        if (isLatest()) {
            if (isCurrentTrack()) {
                updateCurrentFavorite(isNowFav)
            }
            showToast(if (isNowFav) "Added to Favorites" else "Removed from Favorites")
        }
    } catch (e: CancellationException) {
        if (isLatest() && isCurrentTrack()) {
            updateCurrentFavorite(previousFav)
        }
        throw e
    } catch (_: Throwable) {
        if (isLatest()) {
            if (isCurrentTrack()) {
                updateCurrentFavorite(previousFav)
            }
            showToast("Couldn't update favorite")
        }
    } finally {
        clearOptimistic()
    }
}
