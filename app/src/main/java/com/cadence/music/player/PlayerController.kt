package com.cadence.music.player

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.HttpDataSource
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.cadence.music.config.AppConfig
import com.example.BuildConfig
import com.cadence.music.data.local.CadenceDao
import com.cadence.music.data.local.PreferencesManager
import com.cadence.music.data.local.ResumePlaybackSnapshot
import com.cadence.music.data.model.ContentSourceMode
import com.cadence.music.data.model.LyricsResult
import com.cadence.music.data.model.PlaybackScope
import com.cadence.music.data.model.RepeatMode
import com.cadence.music.data.model.SleepTimerState
import com.cadence.music.data.model.Track
import com.cadence.music.data.network.LyricsRepository
import com.cadence.music.data.network.NewPipeMusicRepository
import com.cadence.music.data.recommender.RecommendationEngine
import com.cadence.music.util.AudioFormatHelper
import com.cadence.music.util.LocalAudioStorage
import com.cadence.music.util.MusicContentFilter
import com.cadence.music.util.NetworkMonitor
import com.cadence.music.util.TrackContentFilter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.math.abs

internal fun isExpiredStreamHttpCode(httpCode: Int?): Boolean =
    httpCode == 403 || httpCode == 410

data class PlaybackProgress(
    val trackId: String? = null,
    val positionMs: Long = 0L,
    val bufferedPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val positionTimestampMs: Long = 0L
)

data class PlaybackUiState(
    val currentTrack: Track? = null,
    val queue: List<Track> = emptyList(),
    val currentIndex: Int = -1,
    val isPlaying: Boolean = false,
    val playWhenReady: Boolean = false,
    val isUserPaused: Boolean = true,
    val isCrossfading: Boolean = false,
    val playbackState: Int = Player.STATE_IDLE,
    val isTrackReadyForProgress: Boolean = false,
    val isBuffering: Boolean = false,
    val isExtracting: Boolean = false,
    val isPlayingOffline: Boolean = false,
    val isOnline: Boolean = true,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val qualityBadge: String = "",
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val autoplayEnabled: Boolean = true,
    val playbackScope: PlaybackScope = PlaybackScope.GENERAL_FEED,
    val sleepTimer: SleepTimerState = SleepTimerState.Off,
    val errorMessage: String? = null,
    val lyrics: LyricsResult = LyricsResult.Unavailable(),
    val isLoadingLyrics: Boolean = false,
    val volumeFraction: Float = 0.75f,
    val currentOutputName: String = "Speaker",
    val isLoadingUpNext: Boolean = false
) {
    val isScopedPlayback: Boolean
        get() = playbackScope.isCollectionScoped

    val isArtExpanded: Boolean
        get() = PlaybackTransitionState.deriveIsArtExpanded(playWhenReady, isUserPaused)

    val albumArtScaleTarget: Float
        get() = PlaybackTransitionState.deriveAlbumArtScale(isArtExpanded)
}

/**
 * Coordinates MediaController <-> CadencePlaybackService, offline-first local playback,
 * queue management, QueuePreloader (next 5 songs), HTTP 403/410 stream re-extraction,
 * Autoplay Infinity Queue, optional Crossfade, Sleep Timer, NetworkMonitor auto-recovery,
 * behavioral recommendation session recording, LRCLIB synced lyrics, and audio output routing.
 */
class PlayerController(
    private val context: Context,
    private val dao: CadenceDao,
    private val musicRepository: NewPipeMusicRepository,
    private val lyricsRepository: LyricsRepository,
    private val recommendationEngine: RecommendationEngine,
    private val preferencesManager: PreferencesManager,
    private val queuePreloader: QueuePreloader,
    private val networkMonitor: NetworkMonitor,
    private val playbackActionBridge: PlaybackActionBridge
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private var mediaController: MediaController? = null
    private var progressJob: Job? = null
    private var extractJob: Job? = null
    private var lyricsJob: Job? = null
    private var autoplayJob: Job? = null
    private var autoplayAdvanceJob: Job? = null
    private var mixSeedJob: Job? = null
    private var radioFetchJob: Job? = null
    private var fadeJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var forcedSnapshotJob: Job? = null

    private val controllerLock = Any()
    private var controllerDeferred: CompletableDeferred<MediaController> = CompletableDeferred()
    private val autoplayMutex = Mutex()
    private val snapshotMutex = Mutex()

    @Volatile
    private var pendingFadeInToken: Long = 0L
    private var pendingFadeInDeferred: CompletableDeferred<Unit>? = null

    private var reExtractAttempts = 0
    private var radioSessionToken = 0L
    private var autoplayAdvanceToken = 0L
    private var accumulatedListenMs = 0L
    private var lastTickTimeMs = 0L
    private var lastKnownPositionMs = 0L
    private var pendingSeekTargetMs: Long? = null
    private var pendingSeekSetAtMs: Long = 0L
    private var lastSnapshotSavedAtMs: Long = 0L
    private var lastSnapshotSavedPosMs: Long = -1L
    @Volatile
    private var isShuttingDownForTaskRemoval: Boolean = false
    @Volatile
    private var isConnectingController: Boolean = false
    @Volatile
    private var isNowPlayingVisible: Boolean = false
    @Volatile
    private var targetPlayWhenReady: Boolean = false
    @Volatile
    private var isUserPaused: Boolean = true
    @Volatile
    private var isInternalTransition: Boolean = false
    @Volatile
    private var isCrossfading: Boolean = false
    @Volatile
    private var transitionToken: Long = 0L
    @Volatile
    private var appliedTransitionToken: Long = 0L
    @Volatile
    private var readyTransitionToken: Long = 0L
    @Volatile
    private var pendingStartPositionMs: Long = 0L
    @Volatile
    private var currentPlaybackState: Int = Player.STATE_IDLE
    private var currentSourceTag = "manual"
    private var activeMixSeedId: String? = null
    private var activeMixHasMore: Boolean = false
    private var crossfadeSeconds: Int = AppConfig.DEFAULT_CROSSFADE_SECONDS
    private var endOfTrackSleepArmed: Boolean = false
    private val activeMixTracks = mutableListOf<Track>()
    private val activeMixFallbackRelated = mutableListOf<Track>()
    private var shuffledOrder: List<Int> = emptyList()

    private var favoriteToggleCallback: ((Track) -> Unit)? = null

    private val _state = MutableStateFlow(
        PlaybackUiState(
            isOnline = networkMonitor.isOnline.value,
            volumeFraction = getCurrentSystemVolumeFraction(),
            currentOutputName = detectOutputDeviceName()
        )
    )
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    private val _playbackProgress = MutableStateFlow(PlaybackProgress())
    val playbackProgress: StateFlow<PlaybackProgress> = _playbackProgress.asStateFlow()

    fun setNowPlayingVisible(visible: Boolean) {
        isNowPlayingVisible = visible
        if (visible) {
            // Wake immediately with an accurate snapshot when NowPlaying opens.
            pushGuardedProgressSnapshot()
            if (mediaController?.isPlaying == true && progressJob?.isActive != true) {
                startProgressTicker()
            }
        }
    }

    private fun isCurrentTrackReadyForProgress(controller: Player? = mediaController): Boolean {
        val activeTrackId = _state.value.currentTrack?.id
        val activeMediaId = controller?.currentMediaItem?.mediaId
        val stateInt = controller?.playbackState ?: currentPlaybackState
        return PlaybackTransitionState.isTrackReadyForProgress(
            isExtracting = _state.value.isExtracting,
            isCrossfading = isCrossfading,
            playbackState = stateInt,
            activeMediaId = activeMediaId,
            currentTrackId = activeTrackId,
            transitionToken = transitionToken,
            appliedTransitionToken = appliedTransitionToken,
            readyTransitionToken = readyTransitionToken
        )
    }

    private fun logSkipDebug(
        event: String,
        trackId: String? = _state.value.currentTrack?.id,
        posMs: Long = _playbackProgress.value.positionMs
    ) {
        if (BuildConfig.DEBUG) {
            val s = _state.value
            Log.d(
                "CadenceSkip",
                "event=$event trackId=$trackId token=$transitionToken applied=$appliedTransitionToken " +
                    "ready=$readyTransitionToken playWhenReady=$targetPlayWhenReady " +
                    "isUserPaused=$isUserPaused isCrossfading=$isCrossfading " +
                    "isPlaying=${s.isPlaying} playbackState=$currentPlaybackState " +
                    "isExtracting=${s.isExtracting} posMs=$posMs artScale=${s.albumArtScaleTarget}"
            )
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (isShuttingDownForTaskRemoval || mediaItem == null) return
            val activeTrack = _state.value.currentTrack ?: return
            if (mediaItem.mediaId == activeTrack.id && appliedTransitionToken == transitionToken) {
                val nowElapsed = SystemClock.elapsedRealtime()
                val controller = mediaController
                val dur = controller?.duration?.takeIf { it > 0L } ?: activeTrack.durationMs.coerceAtLeast(0L)
                val targetPos = pendingSeekTargetMs ?: pendingStartPositionMs
                _playbackProgress.update {
                    it.copy(
                        trackId = activeTrack.id,
                        positionMs = targetPos,
                        bufferedPositionMs = 0L,
                        durationMs = dur,
                        positionTimestampMs = nowElapsed
                    )
                }
                logSkipDebug("onMediaItemTransition(reason=$reason)", activeTrack.id, targetPos)
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (isShuttingDownForTaskRemoval) return
            val nextUserPaused = PlaybackTransitionState.resolveUserPausedOnPlayWhenReadyChange(
                playWhenReady = playWhenReady,
                reason = reason,
                isInternalTransition = isInternalTransition,
                currentIsUserPaused = isUserPaused
            )
            isUserPaused = nextUserPaused
            if (playWhenReady) {
                targetPlayWhenReady = true
            } else if (!isInternalTransition && reason != Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
                targetPlayWhenReady = false
            }
            _state.update {
                it.copy(
                    playWhenReady = targetPlayWhenReady,
                    isUserPaused = isUserPaused,
                    isTrackReadyForProgress = isCurrentTrackReadyForProgress(mediaController)
                )
            }
            logSkipDebug("onPlayWhenReadyChanged(pwr=$playWhenReady,reason=$reason)")
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isShuttingDownForTaskRemoval) return
            currentPlaybackState = mediaController?.playbackState ?: currentPlaybackState
            if (isPlaying) {
                lastTickTimeMs = System.currentTimeMillis()
            } else {
                flushAccumulatedTime()
                persistResumeSnapshotAsync(force = true)
            }
            val readyForProgress = isCurrentTrackReadyForProgress(mediaController)
            _state.update {
                it.copy(
                    isPlaying = isPlaying,
                    playbackState = currentPlaybackState,
                    isTrackReadyForProgress = readyForProgress,
                    currentOutputName = detectOutputDeviceName()
                )
            }
            pushGuardedProgressSnapshot()
            if (isPlaying) {
                startProgressTicker()
            } else {
                progressJob?.cancel()
                progressJob = null
            }
            logSkipDebug("onIsPlayingChanged($isPlaying)")
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (isShuttingDownForTaskRemoval) return
            currentPlaybackState = playbackState
            val buffering = playbackState == Player.STATE_BUFFERING
            if (playbackState == Player.STATE_READY) {
                reExtractAttempts = 0
                val controller = mediaController
                val activeTrack = _state.value.currentTrack
                val matchesTransition = controller != null &&
                    activeTrack != null &&
                    controller.currentMediaItem?.mediaId == activeTrack.id &&
                    appliedTransitionToken == transitionToken &&
                    !_state.value.isExtracting
                if (matchesTransition && pendingFadeInToken == transitionToken) {
                    pendingFadeInDeferred?.complete(Unit)
                }
                val tokenReady = matchesTransition && !isCrossfading
                if (tokenReady) {
                    readyTransitionToken = transitionToken
                    isInternalTransition = false
                    val dur = controller!!.duration.takeIf { it > 0 } ?: _state.value.durationMs
                    val pos = controller.currentPosition.coerceAtLeast(0L)
                    val buffered = controller.bufferedPosition.coerceAtLeast(pos)
                    val pending = pendingSeekTargetMs
                    val resolvedPos = if (pending != null && abs(pos - pending) >= 1_500L &&
                        SystemClock.elapsedRealtime() - pendingSeekSetAtMs < 2_000L
                    ) {
                        pending
                    } else {
                        pendingSeekTargetMs = null
                        pos
                    }
                    lastKnownPositionMs = resolvedPos
                    pendingStartPositionMs = resolvedPos
                    _state.update {
                        it.copy(
                            playbackState = playbackState,
                            isBuffering = false,
                            isCrossfading = false,
                            durationMs = dur,
                            isExtracting = false,
                            isTrackReadyForProgress = true,
                            errorMessage = null
                        )
                    }
                    _playbackProgress.value = PlaybackProgress(
                        trackId = activeTrack.id,
                        positionMs = resolvedPos,
                        bufferedPositionMs = buffered,
                        durationMs = dur,
                        positionTimestampMs = SystemClock.elapsedRealtime()
                    )
                    logSkipDebug("STATE_READY", activeTrack.id, resolvedPos)
                } else {
                    _state.update {
                        it.copy(
                            playbackState = playbackState,
                            isBuffering = false,
                            isTrackReadyForProgress = false
                        )
                    }
                    logSkipDebug("STATE_READY_STALE")
                }
            } else if (playbackState == Player.STATE_ENDED) {
                _state.update {
                    it.copy(
                        playbackState = playbackState,
                        isBuffering = false,
                        isTrackReadyForProgress = false
                    )
                }
                handleTrackEnded()
            } else {
                _state.update {
                    it.copy(
                        playbackState = playbackState,
                        isBuffering = buffering,
                        isTrackReadyForProgress = false
                    )
                }
                logSkipDebug("STATE_$playbackState")
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            if (isShuttingDownForTaskRemoval) return
            val cause = error.cause
            val httpCode = (cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode
            val isExpiredUrl = isExpiredStreamHttpCode(httpCode)

            val track = _state.value.currentTrack
            // Prefer pendingSeekTargetMs on seek-triggered errors so recovery resumes the SAME track at the requested position.
            val resumePos = (pendingSeekTargetMs
                ?: mediaController
                    ?.takeIf { it.currentMediaItem?.mediaId == track?.id && appliedTransitionToken == transitionToken }
                    ?.currentPosition
                    ?.takeIf { it >= 0L && it != C.TIME_UNSET }
                ?: lastKnownPositionMs).coerceAtLeast(0L)

            if (TrackContentFilter.debugLoggingEnabled) {
                Log.d(
                    "CadenceSeek",
                    "error trackId=${track?.id} http=$httpCode code=${error.errorCode} resumePos=$resumePos shuffle=${_state.value.shuffleEnabled}"
                )
            }

            if (isExpiredUrl && track != null && !_state.value.isPlayingOffline &&
                reExtractAttempts < AppConfig.MAX_RETRY_REEXTRACTIONS
            ) {
                reExtractAttempts += 1
                pendingStartPositionMs = resumePos
                lastKnownPositionMs = resumePos
                _playbackProgress.update { cur ->
                    cur.copy(
                        trackId = track.id,
                        positionMs = resumePos,
                        bufferedPositionMs = 0L,
                        positionTimestampMs = SystemClock.elapsedRealtime()
                    )
                }
                _state.update {
                    it.copy(
                        isExtracting = true,
                        isCrossfading = false,
                        isTrackReadyForProgress = false,
                        positionMs = resumePos,
                        errorMessage = null
                    )
                }
                logSkipDebug("error_reextract_http_$httpCode", track.id, resumePos)
                playTrackInternal(
                    track = track,
                    forceRefresh = true,
                    startPositionMs = resumePos
                )
            } else {
                isInternalTransition = false
                isCrossfading = false
                targetPlayWhenReady = false
                isUserPaused = true
                _state.update {
                    it.copy(
                        isPlaying = false,
                        playWhenReady = false,
                        isUserPaused = true,
                        isCrossfading = false,
                        isExtracting = false,
                        isBuffering = false,
                        isTrackReadyForProgress = false,
                        errorMessage = when {
                            httpCode == 403 || httpCode == 410 -> "Stream link expired. Tap retry to re-extract."
                            !networkMonitor.isOnline.value && !it.isPlayingOffline -> "You're offline. Play downloaded songs from Library."
                            else -> error.localizedMessage ?: "Playback failed. Check connection."
                        }
                    )
                }
                logSkipDebug("error_fatal_http_$httpCode", track?.id, resumePos)
            }
        }
    }

    private val controllerListener = object : MediaController.Listener {
        override fun onDisconnected(controller: MediaController) {
            if (mediaController === controller) {
                runCatching { controller.removeListener(playerListener) }
                mediaController = null
            }
            synchronized(controllerLock) {
                controllerDeferred = CompletableDeferred()
                isConnectingController = false
            }
            progressJob?.cancel()
            progressJob = null
            isInternalTransition = false
            isCrossfading = false
            targetPlayWhenReady = false
            isUserPaused = true
            flushAccumulatedTime()
            _state.update {
                it.copy(
                    isPlaying = false,
                    playWhenReady = false,
                    isUserPaused = true,
                    isCrossfading = false,
                    isBuffering = false,
                    isExtracting = false,
                    isTrackReadyForProgress = false
                )
            }
        }
    }

    init {
        restoreResumeSnapshotIfEmpty()
        connectToService()
        observePreferences()
        observeConnectivity()
        if (mediaController?.isPlaying == true) {
            startProgressTicker()
        }

        playbackActionBridge.registerHandlers(
            onSkipNext = { skipToNext() },
            onSkipPrevious = { skipToPrevious() },
            onToggleFavorite = {
                _state.value.currentTrack?.let { favoriteToggleCallback?.invoke(it) }
            },
            onTaskRemoved = { capturedPosMs, capturedDurMs, _ ->
                handleTaskRemovedPrepare(capturedPosMs, capturedDurMs)
            },
            onTaskRemovedFlush = { capturedPosMs, capturedDurMs ->
                flushTaskRemovedSnapshotAndSession(capturedPosMs, capturedDurMs)
            }
        )
    }

    fun onAppResumed() {
        isShuttingDownForTaskRemoval = false
        if (mediaController == null && !isConnectingController) {
            connectToService()
        }
        if (mediaController?.isPlaying == true && progressJob?.isActive != true) {
            startProgressTicker()
        }
    }

    private fun restoreResumeSnapshotIfEmpty() {
        scope.launch {
            if (_state.value.currentTrack != null) return@launch
            val snap = preferencesManager.readResumePlaybackSnapshot() ?: return@launch
            if (_state.value.currentTrack != null) return@launch
            val dur = snap.durationMs.coerceAtLeast(snap.track.durationMs).coerceAtLeast(0L)
            val maxResumePos = if (dur > 500L) dur - 500L else dur
            val pos = snap.positionMs.coerceIn(0L, maxResumePos)
            lastKnownPositionMs = pos
            pendingStartPositionMs = pos
            targetPlayWhenReady = false
            isUserPaused = true
            isInternalTransition = false
            isCrossfading = false
            currentPlaybackState = Player.STATE_IDLE
            appliedTransitionToken = 0L
            readyTransitionToken = 0L
            currentSourceTag = snap.sourceTag.ifBlank { "manual" }
            _state.update {
                it.copy(
                    currentTrack = snap.track,
                    queue = listOf(snap.track),
                    currentIndex = 0,
                    isPlaying = false,
                    playWhenReady = false,
                    isUserPaused = true,
                    isCrossfading = false,
                    playbackState = Player.STATE_IDLE,
                    isTrackReadyForProgress = false,
                    isBuffering = false,
                    isExtracting = false,
                    isPlayingOffline = snap.isPlayingOffline,
                    positionMs = pos,
                    durationMs = dur,
                    qualityBadge = snap.qualityBadge,
                    errorMessage = null
                )
            }
            _playbackProgress.value = PlaybackProgress(
                trackId = snap.track.id,
                positionMs = pos,
                bufferedPositionMs = 0L,
                durationMs = dur,
                positionTimestampMs = SystemClock.elapsedRealtime()
            )
            syncFavoriteStatusFor(snap.track)
        }
    }

    private fun handleTaskRemovedPrepare(capturedPosMs: Long, capturedDurMs: Long) {
        isShuttingDownForTaskRemoval = true
        progressJob?.cancel()
        progressJob = null
        fadeJob?.cancel()
        fadeJob = null
        extractJob?.cancel()
        extractJob = null
        autoplayJob?.cancel()
        autoplayAdvanceJob?.cancel()
        forcedSnapshotJob?.cancel()
        radioFetchJob?.cancel()
        mixSeedJob?.cancel()
        sleepTimerJob?.cancel()
        queuePreloader.cancelAll()
        pendingFadeInDeferred?.cancel()
        pendingFadeInDeferred = null
        pendingFadeInToken = 0L

        // Detach listener BEFORE service calls pause/stop/clearMediaItems so null/0L cannot overwrite state.
        mediaController?.removeListener(playerListener)
        mediaController?.release()
        mediaController = null
        synchronized(controllerLock) {
            controllerDeferred = CompletableDeferred()
            isConnectingController = false
        }

        val activeTrack = _state.value.currentTrack
        val effectiveDur = capturedDurMs
            .takeIf { it > 0L }
            ?: _playbackProgress.value.durationMs.takeIf { it > 0L }
            ?: _state.value.durationMs.coerceAtLeast(0L)
        val safePos = if (capturedPosMs > 0L) capturedPosMs else lastKnownPositionMs
        val clampedPos = if (effectiveDur > 500L) safePos.coerceIn(0L, effectiveDur - 500L) else safePos.coerceAtLeast(0L)
        lastKnownPositionMs = clampedPos
        pendingStartPositionMs = clampedPos
        targetPlayWhenReady = false
        isUserPaused = true
        isInternalTransition = false
        isCrossfading = false
        currentPlaybackState = Player.STATE_IDLE

        flushAccumulatedTime()
        _state.update {
            it.copy(
                isPlaying = false,
                playWhenReady = false,
                isUserPaused = true,
                isCrossfading = false,
                playbackState = Player.STATE_IDLE,
                isTrackReadyForProgress = false,
                isBuffering = false,
                isExtracting = false,
                positionMs = clampedPos,
                durationMs = effectiveDur
            )
        }
        if (activeTrack != null) {
            _playbackProgress.value = PlaybackProgress(
                trackId = activeTrack.id,
                positionMs = clampedPos,
                bufferedPositionMs = 0L,
                durationMs = effectiveDur,
                positionTimestampMs = SystemClock.elapsedRealtime()
            )
        }
    }

    private suspend fun flushTaskRemovedSnapshotAndSession(capturedPosMs: Long, capturedDurMs: Long) {
        val track = _state.value.currentTrack ?: return
        val effectiveDur = capturedDurMs
            .takeIf { it > 0L }
            ?: _state.value.durationMs.takeIf { it > 0L }
            ?: track.durationMs.coerceAtLeast(0L)
        val safePos = if (capturedPosMs > 0L) capturedPosMs else lastKnownPositionMs
        val clampedPos = if (effectiveDur > 500L) safePos.coerceIn(0L, effectiveDur - 500L) else safePos.coerceAtLeast(0L)
        val listened = accumulatedListenMs
        accumulatedListenMs = 0L

        runCatching {
            preferencesManager.saveResumePlaybackSnapshot(
                ResumePlaybackSnapshot(
                    track = track,
                    positionMs = clampedPos,
                    durationMs = effectiveDur,
                    isPlayingOffline = _state.value.isPlayingOffline,
                    qualityBadge = _state.value.qualityBadge,
                    sourceTag = currentSourceTag,
                    savedAtMs = System.currentTimeMillis()
                )
            )
        }
        runCatching {
            recommendationEngine.recordPlaybackSession(track, listened, currentSourceTag)
        }
    }

    private fun persistResumeSnapshotAsync(force: Boolean = false, overridePosMs: Long? = null) {
        if (isShuttingDownForTaskRemoval && !force) return
        val s = _state.value
        val track = s.currentTrack ?: return
        val now = SystemClock.elapsedRealtime()
        val effectiveDur = _playbackProgress.value.durationMs
            .takeIf { it > 0L }
            ?: s.durationMs.takeIf { it > 0L }
            ?: track.durationMs.coerceAtLeast(0L)
        val rawPos = overridePosMs ?: lastKnownPositionMs
        val clampedPos = if (effectiveDur > 500L) rawPos.coerceIn(0L, effectiveDur - 500L) else rawPos.coerceAtLeast(0L)

        if (!force && now - lastSnapshotSavedAtMs < 4_000L && abs(clampedPos - lastSnapshotSavedPosMs) < 3_000L) {
            return
        }
        lastSnapshotSavedAtMs = now
        lastSnapshotSavedPosMs = clampedPos
        val snapshot = ResumePlaybackSnapshot(
            track = track,
            positionMs = clampedPos,
            durationMs = effectiveDur,
            isPlayingOffline = s.isPlayingOffline,
            qualityBadge = s.qualityBadge,
            sourceTag = currentSourceTag,
            savedAtMs = System.currentTimeMillis()
        )
        if (force) {
            forcedSnapshotJob?.cancel()
            forcedSnapshotJob = scope.launch {
                snapshotMutex.withLock {
                    runCatching { preferencesManager.saveResumePlaybackSnapshot(snapshot) }
                }
            }
        } else {
            scope.launch {
                snapshotMutex.withLock {
                    runCatching { preferencesManager.saveResumePlaybackSnapshot(snapshot) }
                }
            }
        }
    }

    fun setFavoriteToggleCallback(callback: (Track) -> Unit) {
        favoriteToggleCallback = callback
    }

    fun updateCurrentFavoriteState(isFavorite: Boolean) {
        playbackActionBridge.setCurrentFavorite(isFavorite)
    }

    private fun observePreferences() {
        scope.launch {
            preferencesManager.preferences.collect { prefs ->
                crossfadeSeconds = prefs.crossfadeSeconds
                musicRepository.contentSourceMode = prefs.contentSourceMode
                _state.update { it.copy(autoplayEnabled = prefs.autoplayEnabled) }
            }
        }
    }

    private fun observeConnectivity() {
        scope.launch {
            networkMonitor.isOnline.collect { online ->
                _state.update { it.copy(isOnline = online) }
            }
        }
        scope.launch {
            networkMonitor.networkChanges.collect {
                // Auto-recover stalled/failed live streams when switching Wi-Fi <-> cellular or reconnecting.
                val s = _state.value
                val track = s.currentTrack
                if (track != null && !s.isPlayingOffline && s.errorMessage != null && networkMonitor.isOnline.value) {
                    reExtractAttempts = 0
                    playTrackInternal(track, forceRefresh = true, startPositionMs = lastKnownPositionMs)
                }
            }
        }
    }

    private fun connectToService(attempt: Int = 0) {
        if (isShuttingDownForTaskRemoval) return
        if (mediaController != null) return
        val deferredToComplete = synchronized(controllerLock) {
            if (isConnectingController) return
            isConnectingController = true
            if (controllerDeferred.isCompleted) {
                controllerDeferred = CompletableDeferred()
            }
            controllerDeferred
        }
        val sessionToken = SessionToken(
            context,
            ComponentName(context, CadencePlaybackService::class.java)
        )
        val future = MediaController.Builder(context, sessionToken)
            .setListener(controllerListener)
            .buildAsync()
        future.addListener(
            {
                val result = runCatching { future.get() }
                result.onSuccess { controller ->
                    if (isShuttingDownForTaskRemoval) {
                        runCatching { controller.release() }
                        synchronized(controllerLock) {
                            isConnectingController = false
                            controllerDeferred = CompletableDeferred()
                        }
                        return@onSuccess
                    }
                    mediaController?.removeListener(playerListener)
                    mediaController?.release()
                    mediaController = controller
                    controller.addListener(playerListener)
                    synchronized(controllerLock) {
                        isConnectingController = false
                        deferredToComplete.complete(controller)
                    }
                    syncFromPlayer(controller)
                }.onFailure { err ->
                    if (BuildConfig.DEBUG) {
                        Log.w("PlayerController", "MediaController connection failed (attempt=$attempt)", err)
                    }
                    synchronized(controllerLock) {
                        isConnectingController = false
                        // Guardrail #3: replace failed deferred so future retries actually re-bind.
                        controllerDeferred = CompletableDeferred()
                    }
                    deferredToComplete.cancel()
                    if (!isShuttingDownForTaskRemoval && attempt < 2) {
                        scope.launch {
                            delay(400L * (attempt + 1))
                            if (!isShuttingDownForTaskRemoval && mediaController == null) {
                                connectToService(attempt + 1)
                            }
                        }
                    }
                }
            },
            ContextCompat.getMainExecutor(context)
        )
    }

    private suspend fun awaitMediaController(timeoutMs: Long = 5_000L): MediaController? {
        mediaController?.let { return it }
        if (isShuttingDownForTaskRemoval) return null
        connectToService()
        val pending = synchronized(controllerLock) { controllerDeferred }
        val connected = withTimeoutOrNull(timeoutMs) {
            runCatching { pending.await() }.getOrNull()
        }
        if (connected != null) return connected
        synchronized(controllerLock) {
            if (controllerDeferred === pending || controllerDeferred.isCompleted) {
                // Guardrail #3: reset timed-out deferred so next retry initiates a fresh bind.
                controllerDeferred = CompletableDeferred()
                isConnectingController = false
            }
        }
        return mediaController
    }



    private fun syncFromPlayer(controller: Player) {
        val activeTrack = _state.value.currentTrack
        val matchesActive = activeTrack != null && controller.currentMediaItem?.mediaId == activeTrack.id
        if (matchesActive && transitionToken == 0L) {
            transitionToken += 1L
            appliedTransitionToken = transitionToken
            if (controller.playbackState == Player.STATE_READY) {
                readyTransitionToken = transitionToken
            }
        }
        currentPlaybackState = controller.playbackState
        targetPlayWhenReady = controller.playWhenReady
        isUserPaused = if (controller.playWhenReady) false else if (!isInternalTransition) true else isUserPaused
        val pos = if (matchesActive) controller.currentPosition.coerceAtLeast(0L) else lastKnownPositionMs
        val dur = if (matchesActive) controller.duration.takeIf { d -> d > 0 } ?: _state.value.durationMs else _state.value.durationMs
        val readyForProgress = isCurrentTrackReadyForProgress(controller)
        _state.update {
            it.copy(
                isPlaying = controller.isPlaying,
                playWhenReady = targetPlayWhenReady,
                isUserPaused = isUserPaused,
                playbackState = controller.playbackState,
                isTrackReadyForProgress = readyForProgress,
                isBuffering = controller.playbackState == Player.STATE_BUFFERING,
                durationMs = dur
            )
        }
        if (matchesActive && readyForProgress) {
            lastKnownPositionMs = pos
            pendingStartPositionMs = pos
            _playbackProgress.value = PlaybackProgress(
                trackId = activeTrack!!.id,
                positionMs = pos,
                bufferedPositionMs = controller.bufferedPosition.coerceAtLeast(pos),
                durationMs = dur,
                positionTimestampMs = SystemClock.elapsedRealtime()
            )
        }
        if (controller.isPlaying) {
            startProgressTicker()
        } else {
            progressJob?.cancel()
            progressJob = null
        }
    }

    private fun resetProgressForTrack(track: Track, startPositionMs: Long = 0L) {
        val safeStart = startPositionMs.coerceAtLeast(0L)
        pendingSeekTargetMs = null
        pendingSeekSetAtMs = 0L
        pendingStartPositionMs = safeStart
        lastKnownPositionMs = safeStart
        accumulatedListenMs = 0L
        _playbackProgress.value = PlaybackProgress(
            trackId = track.id,
            positionMs = safeStart,
            bufferedPositionMs = 0L,
            durationMs = track.durationMs.coerceAtLeast(0L),
            positionTimestampMs = SystemClock.elapsedRealtime()
        )
    }

    private fun pushGuardedProgressSnapshot() {
        val controller = mediaController ?: return
        val activeTrack = _state.value.currentTrack ?: return
        if (controller.currentMediaItem?.mediaId != activeTrack.id) return

        val nowElapsed = SystemClock.elapsedRealtime()
        val buffered = controller.bufferedPosition.coerceAtLeast(0L)
        val dur = controller.duration.takeIf { it > 0L } ?: _playbackProgress.value.durationMs.coerceAtLeast(activeTrack.durationMs.coerceAtLeast(0L))

        // Hold displayed position at pendingStartPositionMs until the active transitionToken reaches STATE_READY.
        if (!isCurrentTrackReadyForProgress(controller)) {
            if (appliedTransitionToken == transitionToken && !isCrossfading) {
                _playbackProgress.update { cur ->
                    if (cur.trackId == activeTrack.id && (cur.bufferedPositionMs != buffered || cur.durationMs != dur)) {
                        cur.copy(bufferedPositionMs = buffered, durationMs = dur)
                    } else cur
                }
            }
            return
        }

        val rawPos = controller.currentPosition.coerceAtLeast(0L)
        val pending = pendingSeekTargetMs
        val effectivePos = if (pending != null) {
            if (abs(rawPos - pending) < 1_500L || nowElapsed - pendingSeekSetAtMs > 2_000L) {
                pendingSeekTargetMs = null
                rawPos
            } else {
                pending
            }
        } else {
            rawPos
        }

        lastKnownPositionMs = effectivePos
        pendingStartPositionMs = effectivePos
        _playbackProgress.value = PlaybackProgress(
            trackId = activeTrack.id,
            positionMs = effectivePos,
            bufferedPositionMs = buffered.coerceAtLeast(effectivePos),
            durationMs = dur,
            positionTimestampMs = nowElapsed
        )
    }

    private fun startProgressTicker() {
        if (progressJob?.isActive == true) return
        progressJob = scope.launch {
            while (isActive) {
                val controller = mediaController ?: break
                val activeTrack = _state.value.currentTrack
                if (!controller.isPlaying) {
                    pushGuardedProgressSnapshot()
                    break
                }
                if (activeTrack != null && controller.currentMediaItem?.mediaId == activeTrack.id) {
                    val now = System.currentTimeMillis()
                    if (lastTickTimeMs > 0L) {
                        val delta = (now - lastTickTimeMs).coerceIn(0L, 1_500L)
                        accumulatedListenMs += delta
                    }
                    lastTickTimeMs = now
                    persistResumeSnapshotAsync(force = false)
                    pushGuardedProgressSnapshot()
                }
                val intervalMs = if (isNowPlayingVisible) 120L else 400L
                delay(intervalMs)
            }
            progressJob = null
        }
    }

    private fun flushAccumulatedTime() {
        if (lastTickTimeMs > 0L && _state.value.isPlaying) {
            val delta = (System.currentTimeMillis() - lastTickTimeMs).coerceIn(0L, 1_500L)
            accumulatedListenMs += delta
        }
        lastTickTimeMs = 0L
    }

    private fun commitCurrentSession() {
        flushAccumulatedTime()
        val previous = _state.value.currentTrack ?: return
        val listened = accumulatedListenMs
        val source = currentSourceTag
        accumulatedListenMs = 0L
        scope.launch {
            recommendationEngine.recordPlaybackSession(previous, listened, source)
        }
    }

    fun inferScopeFromSource(source: String): PlaybackScope = when {
        source.startsWith("album:") || source.startsWith("album_shuffle") || source.startsWith("offline_album") ->
            PlaybackScope.ALBUM
        source.startsWith("playlist:") || source.startsWith("playlist_shuffle") ||
            source.startsWith("offline_playlist") || source.startsWith("offline_collection") ->
            PlaybackScope.PLAYLIST
        source.startsWith("radio:") -> PlaybackScope.RADIO
        else -> PlaybackScope.GENERAL_FEED
    }

    fun playTracks(
        tracks: List<Track>,
        startIndex: Int = 0,
        source: String = "manual",
        scope: PlaybackScope = inferScopeFromSource(source)
    ) {
        if (tracks.isEmpty()) return
        isShuttingDownForTaskRemoval = false
        if (mediaController == null) connectToService()
        radioSessionToken += 1L
        autoplayAdvanceToken += 1L
        autoplayAdvanceJob?.cancel()
        autoplayAdvanceJob = null
        radioFetchJob?.cancel()
        radioFetchJob = null
        val safeIndex = startIndex.coerceIn(tracks.indices)
        commitCurrentSession()
        currentSourceTag = source
        val selected = tracks[safeIndex]
        targetPlayWhenReady = true
        isUserPaused = false
        isCrossfading = false
        resetProgressForTrack(selected, startPositionMs = 0L)
        if (_state.value.shuffleEnabled) {
            rebuildShuffledOrder(tracks.size, safeIndex)
        } else {
            shuffledOrder = emptyList()
        }
        _state.update {
            it.copy(
                queue = tracks,
                currentIndex = safeIndex,
                currentTrack = selected,
                playWhenReady = true,
                isUserPaused = false,
                isCrossfading = false,
                isTrackReadyForProgress = false,
                positionMs = 0L,
                durationMs = selected.durationMs.coerceAtLeast(0L),
                errorMessage = null,
                qualityBadge = "",
                playbackScope = scope,
                isLoadingUpNext = false
            )
        }
        logSkipDebug("playTracks", selected.id, 0L)
        reExtractAttempts = 0
        syncFavoriteStatusFor(selected)
        if (scope.isCollectionScoped) {
            // Strict playlist/album isolation: cancel any pending mix seed or Autoplay prefetch.
            mixSeedJob?.cancel()
            autoplayJob?.cancel()
            activeMixSeedId = null
            activeMixHasMore = false
            activeMixTracks.clear()
            activeMixFallbackRelated.clear()
        } else if (scope != PlaybackScope.RADIO) {
            resetLiveMixSeed(selected)
        } else {
            activeMixSeedId = selected.id
            activeMixTracks.clear()
            activeMixFallbackRelated.clear()
            activeMixHasMore = true
        }
        playTrackInternal(selected, forceRefresh = false, startPositionMs = 0L, withCrossfade = crossfadeSeconds > 0)
        fetchLyricsFor(selected)
        triggerPreloadForCurrentQueue()
    }

    /**
     * Starts a single track immediately in [PlaybackScope.GENERAL_FEED], clears stale Up Next
     * entries, cancels any prior in-flight radio job, and asynchronously builds an algorithmic
     * Up Next radio queue from NewPipe `relatedItems` -> [MusicContentFilter] -> [RecommendationEngine]
     * guarded by a monotonic [radioSessionToken].
     */
    fun playSingleTrack(track: Track, source: String = "search") {
        isShuttingDownForTaskRemoval = false
        if (mediaController == null) connectToService()
        val token = ++radioSessionToken
        autoplayAdvanceToken += 1L
        autoplayAdvanceJob?.cancel()
        autoplayAdvanceJob = null
        radioFetchJob?.cancel()
        mixSeedJob?.cancel()
        autoplayJob?.cancel()
        commitCurrentSession()
        currentSourceTag = source
        activeMixSeedId = track.id
        activeMixHasMore = false
        activeMixTracks.clear()
        activeMixFallbackRelated.clear()

        val online = networkMonitor.isOnline.value
        targetPlayWhenReady = true
        isUserPaused = false
        isCrossfading = false
        shuffledOrder = if (_state.value.shuffleEnabled) listOf(0) else emptyList()
        resetProgressForTrack(track, startPositionMs = 0L)
        _state.update {
            it.copy(
                queue = listOf(track),
                currentIndex = 0,
                currentTrack = track,
                playWhenReady = true,
                isUserPaused = false,
                isCrossfading = false,
                isTrackReadyForProgress = false,
                positionMs = 0L,
                durationMs = track.durationMs.coerceAtLeast(0L),
                errorMessage = null,
                qualityBadge = "",
                playbackScope = PlaybackScope.GENERAL_FEED,
                isLoadingUpNext = online
            )
        }
        logSkipDebug("playSingleTrack", track.id, 0L)
        reExtractAttempts = 0
        syncFavoriteStatusFor(track)
        playTrackInternal(track, forceRefresh = false, startPositionMs = 0L, withCrossfade = crossfadeSeconds > 0)
        fetchLyricsFor(track)
        queuePreloader.preloadNext(listOf(track), 0)

        if (!online) return

        radioFetchJob = scope.launch {
            try {
                val prefs = preferencesManager.preferences.first()
                val mode = prefs.contentSourceMode
                musicRepository.contentSourceMode = mode

                val rawRelated = musicRepository.fetchRelatedTracksDirect(track, mode)
                val filtered = MusicContentFilter.filterAndRankTracks(
                    rawRelated,
                    mode = mode,
                    enforceAutoplayDurationCap = true
                )
                val ranked = recommendationEngine.filterLiveMixTracks(
                    mixTracks = filtered,
                    excludeIds = setOf(track.id),
                    cooldownHours = prefs.cooldownHours,
                    limit = 15,
                    contentSourceMode = mode
                )

                // Safeguard: discard stale completions if the user rapidly tapped another track.
                if (token != radioSessionToken || _state.value.playbackScope != PlaybackScope.GENERAL_FEED) {
                    return@launch
                }

                if (ranked.isNotEmpty()) {
                    activeMixFallbackRelated.clear()
                    activeMixFallbackRelated.addAll(filtered)
                    launch { recommendationEngine.ingestCandidates(track, filtered) }

                    var updatedQueue: List<Track> = emptyList()
                    var updatedIndex = 0
                    _state.update { s ->
                        val existingIds = s.queue.map { it.id }.toSet()
                        val uniqueToAdd = ranked.filter { it.id !in existingIds }
                        updatedQueue = s.queue + uniqueToAdd
                        updatedIndex = s.currentIndex
                        if (s.shuffleEnabled && uniqueToAdd.isNotEmpty()) {
                            appendIndicesToShuffledOrder(s.queue.size, uniqueToAdd.size, updatedQueue.size, updatedIndex)
                        }
                        s.copy(queue = updatedQueue, isLoadingUpNext = false)
                    }
                    triggerPreloadForCurrentQueue()
                } else {
                    _state.update { it.copy(isLoadingUpNext = false) }
                    resetLiveMixSeed(track)
                }
            } catch (_: kotlinx.coroutines.CancellationException) {
                // Intentionally cancelled by a newer tap.
            } catch (_: Throwable) {
                if (token == radioSessionToken) {
                    _state.update { it.copy(isLoadingUpNext = false) }
                }
            } finally {
                if (token == radioSessionToken && _state.value.isLoadingUpNext) {
                    _state.update { it.copy(isLoadingUpNext = false) }
                }
            }
        }
    }

    fun enqueueNext(track: Track) {
        val current = _state.value
        if (current.currentTrack == null) {
            playSingleTrack(track, source = "queue")
            return
        }
        _state.update { s ->
            val mutable = s.queue.toMutableList()
            val insertAt = (s.currentIndex + 1).coerceIn(0, mutable.size)
            mutable.add(insertAt, track)
            if (s.shuffleEnabled) {
                insertIndexIntoShuffledOrder(insertAt, mutable.size, s.currentIndex)
            }
            s.copy(queue = mutable)
        }
        triggerPreloadForCurrentQueue()
    }

    fun addToQueue(track: Track) {
        if (_state.value.currentTrack == null) {
            playSingleTrack(track, source = "queue")
            return
        }
        _state.update { s ->
            val newQueue = s.queue + track
            if (s.shuffleEnabled) {
                appendIndicesToShuffledOrder(s.queue.size, 1, newQueue.size, s.currentIndex)
            }
            s.copy(queue = newQueue)
        }
        triggerPreloadForCurrentQueue()
    }

    fun removeFromQueue(index: Int) {
        _state.update { current ->
            if (index !in current.queue.indices || index == current.currentIndex) return@update current
            val updated = current.queue.toMutableList().apply { removeAt(index) }
            val newIndex = if (index < current.currentIndex) current.currentIndex - 1 else current.currentIndex
            if (current.shuffleEnabled) {
                shuffledOrder = shuffledOrder
                    .filter { it != index }
                    .map { if (it > index) it - 1 else it }
                if (shuffledOrder.size != updated.size) {
                    rebuildShuffledOrder(updated.size, newIndex)
                }
            }
            current.copy(queue = updated, currentIndex = newIndex)
        }
        triggerPreloadForCurrentQueue()
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        _state.update { current ->
            if (fromIndex !in current.queue.indices || toIndex !in current.queue.indices) return@update current
            if (fromIndex == toIndex) return@update current
            val mutable = current.queue.toMutableList()
            val moved = mutable.removeAt(fromIndex)
            mutable.add(toIndex, moved)
            val newCurrentIndex = when (current.currentIndex) {
                fromIndex -> toIndex
                in (minOf(fromIndex, toIndex)..maxOf(fromIndex, toIndex)) -> {
                    if (fromIndex < toIndex) current.currentIndex - 1 else current.currentIndex + 1
                }
                else -> current.currentIndex
            }
            if (current.shuffleEnabled) {
                shuffledOrder = shuffledOrder.map { idx ->
                    when (idx) {
                        fromIndex -> toIndex
                        in (minOf(fromIndex, toIndex)..maxOf(fromIndex, toIndex)) -> {
                            if (fromIndex < toIndex) idx - 1 else idx + 1
                        }
                        else -> idx
                    }
                }
                if (shuffledOrder.size != mutable.size) {
                    rebuildShuffledOrder(mutable.size, newCurrentIndex)
                }
            }
            current.copy(queue = mutable, currentIndex = newCurrentIndex)
        }
        triggerPreloadForCurrentQueue()
    }

    fun jumpToQueueIndex(index: Int) {
        val q = _state.value.queue
        if (index !in q.indices) return
        isShuttingDownForTaskRemoval = false
        if (mediaController == null) connectToService()
        autoplayAdvanceToken += 1L
        autoplayAdvanceJob?.cancel()
        autoplayAdvanceJob = null
        commitCurrentSession()
        val track = q[index]
        targetPlayWhenReady = true
        isUserPaused = false
        isCrossfading = false
        resetProgressForTrack(track, startPositionMs = 0L)
        if (_state.value.shuffleEnabled && shuffledOrder.size != q.size) {
            rebuildShuffledOrder(q.size, index)
        }
        _state.update {
            it.copy(
                currentIndex = index,
                currentTrack = track,
                playWhenReady = true,
                isUserPaused = false,
                isCrossfading = false,
                isTrackReadyForProgress = false,
                positionMs = 0L,
                durationMs = track.durationMs.coerceAtLeast(0L),
                errorMessage = null
            )
        }
        logSkipDebug("jumpToQueueIndex($index)", track.id, 0L)
        reExtractAttempts = 0
        syncFavoriteStatusFor(track)
        playTrackInternal(track, forceRefresh = false, startPositionMs = 0L, withCrossfade = crossfadeSeconds > 0)
        fetchLyricsFor(track)
        triggerPreloadForCurrentQueue()
    }

    private fun rebuildShuffledOrder(queueSize: Int, currentIndex: Int) {
        if (queueSize <= 0) {
            shuffledOrder = emptyList()
            return
        }
        val safeCurrent = currentIndex.coerceIn(0, queueSize - 1)
        val others = (0 until queueSize).filter { it != safeCurrent }.shuffled()
        shuffledOrder = listOf(safeCurrent) + others
    }

    private fun appendIndicesToShuffledOrder(oldSize: Int, addedCount: Int, newSize: Int, currentIndex: Int) {
        if (shuffledOrder.size != oldSize) {
            rebuildShuffledOrder(newSize, currentIndex)
            return
        }
        val newIndices = (oldSize until newSize).shuffled()
        shuffledOrder = shuffledOrder + newIndices
    }

    private fun insertIndexIntoShuffledOrder(insertAt: Int, newSize: Int, currentIndex: Int) {
        val shifted = shuffledOrder.map { if (it >= insertAt) it + 1 else it }
        val curPos = shifted.indexOf(currentIndex)
        shuffledOrder = if (shifted.size == newSize - 1 && curPos >= 0) {
            shifted.toMutableList().apply { add((curPos + 1).coerceAtMost(size), insertAt) }
        } else {
            val safeCurrent = currentIndex.coerceIn(0, (newSize - 1).coerceAtLeast(0))
            val others = (0 until newSize).filter { it != safeCurrent }.shuffled()
            listOf(safeCurrent) + others
        }
    }

    private fun nextShuffledQueueIndex(currentIndex: Int, queueSize: Int): Int? {
        if (queueSize <= 1) return null
        if (shuffledOrder.size != queueSize) {
            rebuildShuffledOrder(queueSize, currentIndex)
        }
        val pos = shuffledOrder.indexOf(currentIndex)
        if (pos in 0 until shuffledOrder.lastIndex) {
            return shuffledOrder[pos + 1]
        }
        return null
    }

    private fun previousShuffledQueueIndex(currentIndex: Int, queueSize: Int): Int? {
        if (queueSize <= 1) return null
        if (shuffledOrder.size != queueSize) {
            rebuildShuffledOrder(queueSize, currentIndex)
        }
        val pos = shuffledOrder.indexOf(currentIndex)
        if (pos > 0) {
            return shuffledOrder[pos - 1]
        }
        return null
    }

    fun refreshQueuePreload() {
        triggerPreloadForCurrentQueue()
    }

    private fun triggerPreloadForCurrentQueue() {
        val s = _state.value
        if (s.shuffleEnabled && s.queue.size > 1) {
            if (shuffledOrder.size != s.queue.size) {
                rebuildShuffledOrder(s.queue.size, s.currentIndex)
            }
            val ordered = shuffledOrder.mapNotNull { s.queue.getOrNull(it) }
            val mappedIdx = shuffledOrder.indexOf(s.currentIndex).coerceAtLeast(0)
            queuePreloader.preloadNext(ordered, mappedIdx)
        } else {
            queuePreloader.preloadNext(s.queue, s.currentIndex)
        }
    }

    private fun syncFavoriteStatusFor(track: Track) {
        scope.launch(Dispatchers.IO) {
            val isFav = dao.isTrackFavorite(track.id) ?: false
            playbackActionBridge.setCurrentFavorite(isFav)
        }
    }

    private fun resetLiveMixSeed(seed: Track) {
        if (_state.value.playbackScope.isCollectionScoped) return
        mixSeedJob?.cancel()
        activeMixSeedId = seed.id
        activeMixHasMore = false
        activeMixTracks.clear()
        activeMixFallbackRelated.clear()
        if (!networkMonitor.isOnline.value) return
        mixSeedJob = scope.launch {
            musicRepository.fetchRadioMix(seed).onSuccess { mix ->
                if (activeMixSeedId == seed.id && !_state.value.playbackScope.isCollectionScoped) {
                    activeMixTracks.clear()
                    activeMixTracks.addAll(mix.tracks)
                    activeMixHasMore = mix.hasMore
                    maybePrefetchAutoplay()
                }
            }
        }
    }

    private fun playTrackInternal(
        track: Track,
        forceRefresh: Boolean,
        startPositionMs: Long,
        withCrossfade: Boolean = false
    ) {
        extractJob?.cancel()
        fadeJob?.cancel()
        val token = ++transitionToken
        readyTransitionToken = 0L
        val safeStartPos = startPositionMs.coerceAtLeast(0L)
        pendingStartPositionMs = safeStartPos
        // Keep isInternalTransition scoped strictly around synchronous setMediaItem/prepare calls
        // so notification/headset/focus pauses during async extraction still pause playback intent.
        isCrossfading = false
        _playbackProgress.update {
            PlaybackProgress(
                trackId = track.id,
                positionMs = safeStartPos,
                bufferedPositionMs = 0L,
                durationMs = track.durationMs.coerceAtLeast(0L),
                positionTimestampMs = SystemClock.elapsedRealtime()
            )
        }
        _state.update {
            it.copy(
                isExtracting = true,
                isCrossfading = false,
                isTrackReadyForProgress = false,
                errorMessage = null
            )
        }
        logSkipDebug("playTrackInternal_start", track.id, safeStartPos)

        extractJob = scope.launch {
            // 1. Offline-first priority: check permanent DownloadEntity on disk first.
            val localDownload = kotlinx.coroutines.withContext(Dispatchers.IO) {
                dao.getCompletedDownload(track.id)
            }
            if (token != transitionToken || isShuttingDownForTaskRemoval) return@launch
            if (localDownload != null && LocalAudioStorage.exists(context, localDownload.localAudioPath)) {
                val localMediaUri = LocalAudioStorage.toMediaUri(localDownload.localAudioPath)
                val localMimeType = LocalAudioStorage.mimeTypeFor(context, localDownload.localAudioPath)
                val localArt = localDownload.localArtworkPath.takeIf { it.isNotBlank() && File(it).exists() }
                val artworkBytes = kotlinx.coroutines.withContext(Dispatchers.IO) {
                    localArt?.let { LocalAudioStorage.loadNotificationArtworkBytes(it) }
                }
                if (token != transitionToken || isShuttingDownForTaskRemoval) return@launch
                val resolvedArtUri = localArt?.let { Uri.fromFile(File(it)) }
                    ?: track.artworkUrl.takeIf { it.isNotBlank() }?.let(Uri::parse)
                val badge = AudioFormatHelper.formatExistingLabel(localDownload.formatLabel)
                    .ifBlank { AudioFormatHelper.formatQualityBadge("", localDownload.bitrateKbps, "") }

                val updatedTrack = track.copy(
                    artworkUrl = localArt ?: track.artworkUrl,
                    durationMs = if (localDownload.durationMs > 0L) localDownload.durationMs else track.durationMs,
                    qualityLabel = badge
                )

                _state.update { s ->
                    s.copy(
                        currentTrack = updatedTrack,
                        queue = s.queue.map { if (it.id == updatedTrack.id) updatedTrack else it },
                        durationMs = updatedTrack.durationMs,
                        qualityBadge = badge,
                        isPlayingOffline = true,
                        errorMessage = null
                    )
                }
                _playbackProgress.update { cur ->
                    if (cur.trackId == updatedTrack.id) cur.copy(durationMs = updatedTrack.durationMs.coerceAtLeast(0L))
                    else cur
                }

                val metaBuilder = MediaMetadata.Builder()
                    .setTitle(updatedTrack.title)
                    .setArtist(updatedTrack.artist)
                    .setAlbumTitle(updatedTrack.album.ifBlank { AppConfig.APP_NAME })
                    .setArtworkUri(resolvedArtUri)
                if (artworkBytes != null && artworkBytes.isNotEmpty()) {
                    metaBuilder.setArtworkData(artworkBytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                }

                val mediaItem = MediaItem.Builder()
                    .setMediaId(updatedTrack.id)
                    .setUri(localMediaUri)
                    .setMimeType(localMimeType)
                    .setMediaMetadata(metaBuilder.build())
                    .build()

                applyMediaItemToController(token, mediaItem, safeStartPos, withCrossfade)
                maybePrefetchAutoplay()
                triggerPreloadForCurrentQueue()
                return@launch
            }

            // 2. Live streaming path via NewPipeExtractor + shared 300 MB SimpleCache (customCacheKey = trackId).
            val prefs = preferencesManager.preferences.first()
            val quality = prefs.streamingQuality
            val result = musicRepository.extractStream(
                track = track,
                forceRefresh = forceRefresh,
                preferOpus = quality.preferOpus,
                maxBitrateKbps = quality.maxBitrateKbps
            )
            if (token != transitionToken || isShuttingDownForTaskRemoval) return@launch

            result.onSuccess { extracted ->
                val resolvedArt = extracted.artworkUrl.ifBlank { track.artworkUrl }
                val badge = AudioFormatHelper.formatQualityBadge(
                    extracted.codecLabel,
                    extracted.bitrateKbps,
                    extracted.mimeType
                )
                val updatedTrack = track.copy(
                    artworkUrl = resolvedArt,
                    durationMs = if (extracted.durationMs > 0) extracted.durationMs else track.durationMs,
                    uploaderUrl = extracted.uploaderUrl.ifBlank { track.uploaderUrl },
                    qualityLabel = badge
                )

                if (extracted.relatedTracks.isNotEmpty()) {
                    activeMixFallbackRelated.clear()
                    activeMixFallbackRelated.addAll(extracted.relatedTracks)
                    launch { recommendationEngine.ingestCandidates(updatedTrack, extracted.relatedTracks) }
                }

                _state.update { s ->
                    s.copy(
                        currentTrack = updatedTrack,
                        queue = s.queue.map { if (it.id == updatedTrack.id) updatedTrack else it },
                        durationMs = updatedTrack.durationMs,
                        qualityBadge = badge,
                        isPlayingOffline = false,
                        errorMessage = null
                    )
                }
                _playbackProgress.update { cur ->
                    if (cur.trackId == updatedTrack.id) cur.copy(durationMs = updatedTrack.durationMs.coerceAtLeast(0L))
                    else cur
                }

                val cacheKey = StreamCacheKey.byteCacheKey(
                    trackId = updatedTrack.id,
                    preferOpus = quality.preferOpus,
                    maxBitrateKbps = quality.maxBitrateKbps
                )
                val mediaItem = MediaItem.Builder()
                    .setMediaId(updatedTrack.id)
                    .setCustomCacheKey(cacheKey)
                    .setUri(extracted.audioUrl)
                    .setMimeType(extracted.mimeType)
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setTitle(updatedTrack.title)
                            .setArtist(updatedTrack.artist)
                            .setAlbumTitle(updatedTrack.album.ifBlank { AppConfig.APP_NAME })
                            .setArtworkUri(resolvedArt.takeIf { it.isNotBlank() }?.let(Uri::parse))
                            .build()
                    )
                    .build()

                applyMediaItemToController(token, mediaItem, safeStartPos, withCrossfade)
                maybePrefetchAutoplay()
                triggerPreloadForCurrentQueue()
            }.onFailure { err ->
                if (token != transitionToken) return@onFailure
                isInternalTransition = false
                isCrossfading = false
                targetPlayWhenReady = false
                isUserPaused = true
                _state.update {
                    it.copy(
                        isExtracting = false,
                        isCrossfading = false,
                        isBuffering = false,
                        isPlaying = false,
                        playWhenReady = false,
                        isUserPaused = true,
                        isTrackReadyForProgress = false,
                        isPlayingOffline = false,
                        errorMessage = if (!networkMonitor.isOnline.value) {
                            "You're offline. Play downloaded songs from Library."
                        } else {
                            err.localizedMessage ?: "Couldn't extract audio stream."
                        }
                    )
                }
                logSkipDebug("playTrackInternal_failure", track.id, safeStartPos)
            }
        }
    }

    private suspend fun applyMediaItemToController(
        token: Long,
        mediaItem: MediaItem,
        startPositionMs: Long,
        withCrossfade: Boolean
    ) {
        if (token != transitionToken || isShuttingDownForTaskRemoval) return
        val controller = awaitMediaController(timeoutMs = 5_000L) ?: run {
            if (token == transitionToken) {
                isInternalTransition = false
                isCrossfading = false
                targetPlayWhenReady = false
                isUserPaused = true
                _state.update {
                    it.copy(
                        isExtracting = false,
                        isCrossfading = false,
                        isPlaying = false,
                        playWhenReady = false,
                        isUserPaused = true,
                        isTrackReadyForProgress = false,
                        errorMessage = "Playback service unavailable. Tap play to retry."
                    )
                }
            }
            return
        }
        if (token != transitionToken || isShuttingDownForTaskRemoval) return

        val shouldCrossfade = withCrossfade &&
            crossfadeSeconds > 0 &&
            controller.isPlaying &&
            (targetPlayWhenReady && !isUserPaused)
        val fadeMs = if (shouldCrossfade) {
            (crossfadeSeconds * 500L).coerceIn(300L, 3000L)
        } else 0L

        fadeJob?.cancel()
        pendingFadeInDeferred?.cancel()
        pendingFadeInDeferred = null
        pendingFadeInToken = 0L

        if (fadeMs > 0L) {
            isCrossfading = true
            _state.update {
                it.copy(
                    isCrossfading = true,
                    isExtracting = false,
                    isTrackReadyForProgress = false
                )
            }
            logSkipDebug("crossfade_start", mediaItem.mediaId, startPositionMs)
            fadeJob = scope.launch {
                val readySignal = CompletableDeferred<Unit>()
                try {
                    val steps = 8
                    for (i in steps downTo 1) {
                        if (token != transitionToken || isShuttingDownForTaskRemoval) return@launch
                        controller.volume = i.toFloat() / steps.toFloat()
                        delay(fadeMs / steps)
                    }
                    if (token != transitionToken || isShuttingDownForTaskRemoval) return@launch

                    // Check latest pause intent so a pause tapped during extraction/crossfade prepares paused.
                    val playIntent = targetPlayWhenReady && !isUserPaused
                    controller.volume = if (playIntent) 0f else 1f
                    pendingFadeInToken = if (playIntent) token else 0L
                    pendingFadeInDeferred = if (playIntent) readySignal else null
                    appliedTransitionToken = token
                    isInternalTransition = true
                    try {
                        controller.setMediaItem(mediaItem, startPositionMs)
                        controller.prepare()
                        controller.playWhenReady = playIntent
                    } finally {
                        isInternalTransition = false
                    }
                    if (playIntent) {
                        lastTickTimeMs = System.currentTimeMillis()
                    } else {
                        lastTickTimeMs = 0L
                    }
                    _state.update {
                        it.copy(
                            isCrossfading = playIntent,
                            isExtracting = false,
                            playWhenReady = playIntent,
                            isUserPaused = !playIntent,
                            isTrackReadyForProgress = false
                        )
                    }
                    logSkipDebug("media_item_applied_crossfade", mediaItem.mediaId, startPositionMs)

                    if (playIntent) {
                        // Begin fade-in only once STATE_READY arrives for the active transitionToken.
                        withTimeoutOrNull(4_000L) { readySignal.await() }
                        if (token != transitionToken || isShuttingDownForTaskRemoval || !(targetPlayWhenReady && !isUserPaused)) {
                            return@launch
                        }
                        isCrossfading = false
                        _state.update { it.copy(isCrossfading = false) }
                        for (i in 1..steps) {
                            if (token != transitionToken || isShuttingDownForTaskRemoval || !(targetPlayWhenReady && !isUserPaused)) {
                                return@launch
                            }
                            controller.volume = i.toFloat() / steps.toFloat()
                            delay(fadeMs / steps)
                        }
                    }
                } finally {
                    withContext(NonCancellable) {
                        runCatching { controller.volume = 1f }
                        if (pendingFadeInToken == token) {
                            pendingFadeInToken = 0L
                            pendingFadeInDeferred = null
                        }
                        if (token == transitionToken) {
                            isCrossfading = false
                            isInternalTransition = false
                            _state.update { if (it.isCrossfading) it.copy(isCrossfading = false) else it }
                        }
                    }
                }
            }
        } else {
            // Check latest pause intent so a pause tapped during extraction prepares paused instead of auto-playing.
            val playIntent = targetPlayWhenReady && !isUserPaused
            runCatching { controller.volume = 1f }
            appliedTransitionToken = token
            isCrossfading = false
            isInternalTransition = true
            try {
                controller.setMediaItem(mediaItem, startPositionMs)
                controller.prepare()
                controller.playWhenReady = playIntent
            } finally {
                isInternalTransition = false
            }
            if (playIntent) {
                lastTickTimeMs = System.currentTimeMillis()
            } else {
                lastTickTimeMs = 0L
            }
            _state.update {
                it.copy(
                    isCrossfading = false,
                    isExtracting = false,
                    playWhenReady = playIntent,
                    isUserPaused = !playIntent,
                    isTrackReadyForProgress = false
                )
            }
            logSkipDebug("media_item_applied", mediaItem.mediaId, startPositionMs)
        }
    }

    private fun fetchLyricsFor(track: Track) {
        lyricsJob?.cancel()
        _state.update { it.copy(isLoadingLyrics = true, lyrics = LyricsResult.Unavailable()) }
        lyricsJob = scope.launch {
            val prefs = preferencesManager.preferences.first()
            if (!prefs.autoFetchLyrics) {
                _state.update {
                    if (it.currentTrack?.id == track.id) {
                        it.copy(
                            lyrics = LyricsResult.Unavailable("Auto-fetch lyrics is turned off in Settings."),
                            isLoadingLyrics = false
                        )
                    } else it
                }
                return@launch
            }
            val res = lyricsRepository.getLyrics(track)
            _state.update {
                if (it.currentTrack?.id == track.id) {
                    it.copy(lyrics = res, isLoadingLyrics = false)
                } else it
            }
        }
    }

    private fun handleTrackEnded() {
        if (isShuttingDownForTaskRemoval) return
        // Ignore spurious STATE_ENDED fired immediately after a seek tap before ExoPlayer settles.
        val pendingSeek = pendingSeekTargetMs
        val dur = _playbackProgress.value.durationMs.takeIf { it > 0L } ?: _state.value.durationMs
        if (pendingSeek != null && SystemClock.elapsedRealtime() - pendingSeekSetAtMs < 1_500L &&
            dur > 2_000L && pendingSeek < dur - 1_200L
        ) {
            if (TrackContentFilter.debugLoggingEnabled) {
                Log.d("CadenceSeek", "ignored spurious STATE_ENDED after seek=$pendingSeek dur=$dur")
            }
            return
        }
        if (endOfTrackSleepArmed) {
            endOfTrackSleepArmed = false
            cancelSleepTimer()
            commitCurrentSession()
            targetPlayWhenReady = false
            isUserPaused = true
            isInternalTransition = false
            isCrossfading = false
            mediaController?.pause()
            _state.update {
                it.copy(
                    isPlaying = false,
                    playWhenReady = false,
                    isUserPaused = true,
                    isCrossfading = false,
                    isTrackReadyForProgress = false
                )
            }
            return
        }

        val s = _state.value
        when {
            s.repeatMode == RepeatMode.ONE && s.currentTrack != null -> {
                autoplayAdvanceToken += 1L
                autoplayAdvanceJob?.cancel()
                autoplayAdvanceJob = null
                commitCurrentSession()
                targetPlayWhenReady = true
                isUserPaused = false
                pendingSeekTargetMs = null
                pendingSeekSetAtMs = 0L
                lastKnownPositionMs = 0L
                pendingStartPositionMs = 0L
                _playbackProgress.update {
                    it.copy(
                        trackId = s.currentTrack.id,
                        positionMs = 0L,
                        positionTimestampMs = SystemClock.elapsedRealtime()
                    )
                }
                isInternalTransition = true
                try {
                    mediaController?.seekTo(0L)
                    mediaController?.play()
                } finally {
                    isInternalTransition = false
                }
            }
            s.currentIndex + 1 < s.queue.size || (s.shuffleEnabled && nextShuffledQueueIndex(s.currentIndex, s.queue.size) != null) -> {
                skipToNext()
            }
            s.repeatMode == RepeatMode.ALL && s.queue.isNotEmpty() -> {
                val target = if (s.shuffleEnabled) {
                    rebuildShuffledOrder(s.queue.size, s.currentIndex)
                    shuffledOrder.getOrNull(1) ?: 0
                } else 0
                jumpToQueueIndex(target)
            }
            s.autoplayEnabled && !s.playbackScope.isCollectionScoped && networkMonitor.isOnline.value -> {
                autoplayAdvanceJob?.cancel()
                val advanceToken = ++autoplayAdvanceToken
                autoplayAdvanceJob = scope.launch {
                    val appended = appendAutoplayBatch()
                    if (advanceToken != autoplayAdvanceToken) return@launch
                    val fresh = _state.value
                    if (appended && fresh.currentIndex + 1 < fresh.queue.size) {
                        jumpToQueueIndex(fresh.currentIndex + 1)
                    } else if (!appended) {
                        isInternalTransition = false
                        targetPlayWhenReady = false
                        isUserPaused = true
                        _state.update {
                            it.copy(
                                isPlaying = false,
                                playWhenReady = false,
                                isUserPaused = true,
                                isTrackReadyForProgress = false
                            )
                        }
                    }
                }
            }
            else -> {
                commitCurrentSession()
                isInternalTransition = false
                targetPlayWhenReady = false
                isUserPaused = true
                _state.update {
                    it.copy(
                        isPlaying = false,
                        playWhenReady = false,
                        isUserPaused = true,
                        isTrackReadyForProgress = false
                    )
                }
            }
        }
    }

    private fun maybePrefetchAutoplay() {
        val s = _state.value
        if (s.playbackScope.isCollectionScoped || !s.autoplayEnabled || !networkMonitor.isOnline.value) return
        val remaining = s.queue.size - s.currentIndex - 1
        if (remaining <= AppConfig.AUTOPLAY_PREFETCH_THRESHOLD && autoplayJob?.isActive != true) {
            autoplayJob = scope.launch {
                appendAutoplayBatch()
            }
        }
    }

    private suspend fun appendAutoplayBatch(): Boolean = autoplayMutex.withLock {
        val snapshot = _state.value
        if (snapshot.playbackScope.isCollectionScoped) return@withLock false
        val currentQueue = snapshot.queue
        val excludeIds = currentQueue.map { it.id }.toSet()
        val prefs = preferencesManager.preferences.first()

        val seedTrack = snapshot.currentTrack ?: currentQueue.lastOrNull() ?: return@withLock false
        val seedId = activeMixSeedId ?: seedTrack.id
        val mode = prefs.contentSourceMode
        musicRepository.contentSourceMode = mode

        if (activeMixTracks.isEmpty()) {
            val fetched = musicRepository.fetchRadioMix(seedTrack).getOrNull()
            if (fetched != null && fetched.tracks.isNotEmpty()) {
                activeMixSeedId = fetched.seedTrackId
                activeMixTracks.clear()
                activeMixTracks.addAll(
                    MusicContentFilter.filterAndRankTracks(
                        fetched.tracks,
                        mode = mode,
                        enforceAutoplayDurationCap = true
                    )
                )
                activeMixHasMore = fetched.hasMore
            }
        }

        var picked = recommendationEngine.filterLiveMixTracks(
            mixTracks = activeMixTracks,
            excludeIds = excludeIds,
            cooldownHours = prefs.cooldownHours,
            limit = AppConfig.AUTOPLAY_BATCH_SIZE,
            contentSourceMode = mode
        )

        if (picked.isEmpty() && activeMixHasMore) {
            val more = musicRepository.fetchMoreRadioMix(seedId).getOrNull()
            if (more != null) {
                activeMixHasMore = more.hasMore
                val filteredMore = MusicContentFilter.filterAndRankTracks(
                    more.tracks,
                    mode = mode,
                    enforceAutoplayDurationCap = true
                )
                if (filteredMore.isNotEmpty()) {
                    activeMixTracks.addAll(filteredMore)
                    picked = recommendationEngine.filterLiveMixTracks(
                        mixTracks = filteredMore,
                        excludeIds = excludeIds,
                        cooldownHours = prefs.cooldownHours,
                        limit = AppConfig.AUTOPLAY_BATCH_SIZE,
                        contentSourceMode = mode
                    )
                }
            }
        }

        if (picked.isEmpty()) {
            val tailTrack = currentQueue.lastOrNull()
            if (tailTrack != null && tailTrack.id != seedId) {
                val chained = musicRepository.fetchRadioMix(tailTrack, forceRefresh = true).getOrNull()
                val filteredChained = MusicContentFilter.filterAndRankTracks(
                    chained?.tracks.orEmpty(),
                    mode = mode,
                    enforceAutoplayDurationCap = true
                )
                if (chained != null && filteredChained.isNotEmpty()) {
                    activeMixSeedId = chained.seedTrackId
                    activeMixTracks.clear()
                    activeMixTracks.addAll(filteredChained)
                    activeMixHasMore = chained.hasMore
                    picked = recommendationEngine.filterLiveMixTracks(
                        mixTracks = filteredChained,
                        excludeIds = excludeIds,
                        cooldownHours = prefs.cooldownHours,
                        limit = AppConfig.AUTOPLAY_BATCH_SIZE,
                        contentSourceMode = mode
                    )
                }
            }
        }

        if (picked.isEmpty() && activeMixFallbackRelated.isNotEmpty()) {
            picked = recommendationEngine.filterLiveMixTracks(
                mixTracks = MusicContentFilter.filterAndRankTracks(
                    activeMixFallbackRelated,
                    mode = mode,
                    enforceAutoplayDurationCap = true
                ),
                excludeIds = excludeIds,
                cooldownHours = prefs.cooldownHours,
                limit = AppConfig.AUTOPLAY_BATCH_SIZE,
                contentSourceMode = mode
            )
        }

        // Balanced Official Music Only fallback: silently re-query `music_songs` using "$cleanTitle $artist"
        if (picked.isEmpty() && mode == ContentSourceMode.OFFICIAL_MUSIC_ONLY) {
            val audioFallback = musicRepository.resolveOfficialAudioFallback(seedTrack)
            if (audioFallback.isNotEmpty()) {
                picked = recommendationEngine.filterLiveMixTracks(
                    mixTracks = audioFallback,
                    excludeIds = excludeIds,
                    cooldownHours = prefs.cooldownHours,
                    limit = AppConfig.AUTOPLAY_BATCH_SIZE,
                    contentSourceMode = mode
                )
            }
        }

        if (picked.isEmpty()) return@withLock false
        _state.update { cur ->
            val merged = cur.queue + picked
            if (cur.shuffleEnabled) {
                appendIndicesToShuffledOrder(cur.queue.size, picked.size, merged.size, cur.currentIndex)
            }
            cur.copy(queue = merged)
        }
        triggerPreloadForCurrentQueue()
        return@withLock true
    }

    // ── Sleep Timer ──
    fun setSleepTimerMinutes(minutes: Int) {
        cancelSleepTimer()
        if (minutes <= 0) return
        val endsAt = System.currentTimeMillis() + minutes * 60_000L
        endOfTrackSleepArmed = false
        _state.update {
            it.copy(sleepTimer = SleepTimerState.Countdown(endsAt, minutes * 60_000L))
        }
        sleepTimerJob = scope.launch {
            while (isActive) {
                val remaining = endsAt - System.currentTimeMillis()
                if (remaining <= 0L) {
                    targetPlayWhenReady = false
                    isUserPaused = true
                    isInternalTransition = false
                    isCrossfading = false
                    mediaController?.pause()
                    _state.update {
                        it.copy(
                            sleepTimer = SleepTimerState.Off,
                            isPlaying = false,
                            playWhenReady = false,
                            isUserPaused = true,
                            isCrossfading = false,
                            isTrackReadyForProgress = false
                        )
                    }
                    break
                }
                _state.update { it.copy(sleepTimer = SleepTimerState.Countdown(endsAt, remaining)) }
                delay(1_000L)
            }
        }
    }

    fun setSleepTimerEndOfTrack() {
        cancelSleepTimer()
        endOfTrackSleepArmed = true
        _state.update { it.copy(sleepTimer = SleepTimerState.EndOfTrack) }
    }

    fun cancelSleepTimer() {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        endOfTrackSleepArmed = false
        _state.update { it.copy(sleepTimer = SleepTimerState.Off) }
    }

    fun togglePlayPause() {
        isShuttingDownForTaskRemoval = false
        val track = _state.value.currentTrack ?: return
        val controller = mediaController

        if (controller == null) {
            if (_state.value.isExtracting && targetPlayWhenReady && !isUserPaused) {
                targetPlayWhenReady = false
                isUserPaused = true
                isInternalTransition = false
                _state.update {
                    it.copy(playWhenReady = false, isUserPaused = true, isTrackReadyForProgress = false)
                }
                logSkipDebug("toggle_pause_mid_extract_no_controller", track.id)
                return
            }
            // Reconnect after Recents teardown and re-extract/resume at saved position.
            targetPlayWhenReady = true
            isUserPaused = false
            connectToService()
            if (progressJob?.isActive != true) startProgressTicker()
            playTrackInternal(
                track = track,
                forceRefresh = true,
                startPositionMs = lastKnownPositionMs.coerceAtLeast(0L)
            )
            return
        }

        if (_state.value.errorMessage != null) {
            targetPlayWhenReady = true
            isUserPaused = false
            playTrackInternal(track, forceRefresh = true, startPositionMs = lastKnownPositionMs.coerceAtLeast(0L))
            return
        }

        val intendingToPlay = targetPlayWhenReady && !isUserPaused
        if (intendingToPlay) {
            targetPlayWhenReady = false
            isUserPaused = true
            isInternalTransition = false
            if (isCrossfading) {
                fadeJob?.cancel()
                isCrossfading = false
                controller.volume = 1f
            }
            if (controller.isPlaying || controller.playWhenReady) {
                controller.pause()
            }
            _state.update {
                it.copy(
                    playWhenReady = false,
                    isUserPaused = true,
                    isCrossfading = false,
                    isTrackReadyForProgress = isCurrentTrackReadyForProgress(controller)
                )
            }
            persistResumeSnapshotAsync(force = true)
            logSkipDebug("toggle_pause(extracting=${_state.value.isExtracting})", track.id)
        } else {
            targetPlayWhenReady = true
            isUserPaused = false
            if (_state.value.isExtracting) {
                // Extraction already running for this track; let it apply with playWhenReady = true.
                _state.update { it.copy(playWhenReady = true, isUserPaused = false) }
                logSkipDebug("toggle_resume_mid_extract", track.id)
            } else if (controller.mediaItemCount == 0 ||
                controller.currentMediaItem?.mediaId != track.id ||
                appliedTransitionToken != transitionToken
            ) {
                // Force refresh so any expired YouTube audio URL re-extracts cleanly and resumes at lastKnownPositionMs.
                playTrackInternal(
                    track = track,
                    forceRefresh = true,
                    startPositionMs = lastKnownPositionMs.coerceAtLeast(0L)
                )
            } else {
                _state.update { it.copy(playWhenReady = true, isUserPaused = false) }
                controller.play()
                logSkipDebug("toggle_play", track.id)
            }
        }
    }

    fun seekTo(positionMs: Long) {
        val activeTrack = _state.value.currentTrack ?: return
        val rawDur = _playbackProgress.value.durationMs
            .takeIf { it > 0L && it != C.TIME_UNSET }
            ?: _state.value.durationMs.takeIf { it > 0L && it != C.TIME_UNSET }
            ?: activeTrack.durationMs.takeIf { it > 0L && it != C.TIME_UNSET }
            ?: return
        // Clamp 500ms shy of EOF so seeking near the end never instantly triggers STATE_ENDED -> random shuffled next track.
        val maxSeekableMs = (rawDur - 500L).coerceAtLeast(0L)
        val safePos = positionMs.coerceIn(0L, maxSeekableMs)
        val nowElapsed = SystemClock.elapsedRealtime()
        val stateBefore = _state.value.isPlaying
        pendingSeekTargetMs = safePos
        pendingSeekSetAtMs = nowElapsed
        pendingStartPositionMs = safePos
        lastKnownPositionMs = safePos

        // Optimistic update so the scrubber thumb never jumps backward while ExoPlayer seeks/buffers.
        _playbackProgress.update { cur ->
            cur.copy(
                trackId = activeTrack.id,
                positionMs = safePos,
                durationMs = rawDur,
                positionTimestampMs = nowElapsed
            )
        }
        persistResumeSnapshotAsync(force = true, overridePosMs = safePos)

        val controller = mediaController
        val errorIfAny = if (controller != null && controller.currentMediaItem?.mediaId == activeTrack.id) {
            runCatching { controller.seekTo(safePos) }.exceptionOrNull()?.message
        } else {
            "controller_unprepared"
        }
        if (TrackContentFilter.debugLoggingEnabled) {
            Log.d(
                "CadenceSeek",
                "control=seekTo trackId=${activeTrack.id} rawTargetMs=$positionMs clampedTargetMs=$safePos durationMs=$rawDur shuffleEnabled=${_state.value.shuffleEnabled} stateBefore=$stateBefore errorIfAny=${errorIfAny ?: "none"}"
            )
        }
    }

    fun skipToNext() {
        autoplayAdvanceToken += 1L
        autoplayAdvanceJob?.cancel()
        autoplayAdvanceJob = null
        val s = _state.value
        if (s.queue.isEmpty()) return
        val nextIndex = if (s.shuffleEnabled && s.queue.size > 1) {
            nextShuffledQueueIndex(s.currentIndex, s.queue.size) ?: -1
        } else {
            s.currentIndex + 1
        }

        if (nextIndex in s.queue.indices) {
            jumpToQueueIndex(nextIndex)
        } else if (s.repeatMode == RepeatMode.ALL) {
            val wrapIndex = if (s.shuffleEnabled && s.queue.size > 1) {
                rebuildShuffledOrder(s.queue.size, s.currentIndex)
                shuffledOrder.getOrNull(1) ?: 0
            } else 0
            jumpToQueueIndex(wrapIndex)
        } else if (s.autoplayEnabled && !s.playbackScope.isCollectionScoped && networkMonitor.isOnline.value) {
            val advanceToken = ++autoplayAdvanceToken
            autoplayAdvanceJob = scope.launch {
                val added = appendAutoplayBatch()
                if (advanceToken != autoplayAdvanceToken) return@launch
                val fresh = _state.value
                if (added && fresh.currentIndex + 1 < fresh.queue.size) {
                    jumpToQueueIndex(fresh.currentIndex + 1)
                }
            }
        }
    }

    fun skipToPrevious() {
        autoplayAdvanceToken += 1L
        autoplayAdvanceJob?.cancel()
        autoplayAdvanceJob = null
        val activeTrackId = _state.value.currentTrack?.id
        val pos = mediaController
            ?.takeIf { activeTrackId != null && it.currentMediaItem?.mediaId == activeTrackId }
            ?.currentPosition
            ?: lastKnownPositionMs
        if (pos > 3_500L) {
            seekTo(0L)
            return
        }
        val s = _state.value
        val prevIndex = if (s.shuffleEnabled && s.queue.size > 1) {
            previousShuffledQueueIndex(s.currentIndex, s.queue.size) ?: -1
        } else {
            s.currentIndex - 1
        }
        if (prevIndex in s.queue.indices) {
            jumpToQueueIndex(prevIndex)
        } else if (s.repeatMode == RepeatMode.ALL && s.queue.isNotEmpty()) {
            val wrapPrev = if (s.shuffleEnabled) shuffledOrder.lastOrNull() ?: s.queue.lastIndex else s.queue.lastIndex
            jumpToQueueIndex(wrapPrev)
        } else {
            seekTo(0L)
        }
    }

    fun toggleShuffle() {
        _state.update { s ->
            val next = !s.shuffleEnabled
            if (next) {
                rebuildShuffledOrder(s.queue.size, s.currentIndex)
            } else {
                shuffledOrder = emptyList()
            }
            s.copy(shuffleEnabled = next)
        }
        triggerPreloadForCurrentQueue()
    }

    fun cycleRepeatMode() {
        _state.update {
            val next = when (it.repeatMode) {
                RepeatMode.OFF -> RepeatMode.ALL
                RepeatMode.ALL -> RepeatMode.ONE
                RepeatMode.ONE -> RepeatMode.OFF
            }
            it.copy(repeatMode = next)
        }
    }

    fun toggleAutoplay() {
        val next = !_state.value.autoplayEnabled
        scope.launch { preferencesManager.setAutoplayEnabled(next) }
    }

    fun retryCurrentTrack() {
        val track = _state.value.currentTrack ?: return
        reExtractAttempts = 0
        targetPlayWhenReady = true
        isUserPaused = false
        playTrackInternal(track, forceRefresh = true, startPositionMs = lastKnownPositionMs)
    }

    fun setVolumeFraction(fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val targetVol = (clamped * maxVol).toInt().coerceIn(0, maxVol)
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
        _state.update { it.copy(volumeFraction = clamped) }
    }

    fun refreshVolumeAndOutput() {
        _state.update {
            it.copy(
                volumeFraction = getCurrentSystemVolumeFraction(),
                currentOutputName = detectOutputDeviceName()
            )
        }
    }

    fun openNativeAudioOutputPicker(activityContext: Context) {
        val intents = listOfNotNull(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Intent("com.android.settings.panel.action.MEDIA_OUTPUT")
                    .putExtra("com.android.settings.panel.extra.PACKAGE_NAME", context.packageName)
            } else null,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                Intent(Settings.Panel.ACTION_VOLUME)
            } else null,
            Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
        )

        for (intent in intents) {
            val resolved = intent.resolveActivity(activityContext.packageManager)
            if (resolved != null) {
                runCatching {
                    activityContext.startActivity(intent)
                    return
                }
            }
        }
        audioManager.adjustStreamVolume(
            AudioManager.STREAM_MUSIC,
            AudioManager.ADJUST_SAME,
            AudioManager.FLAG_SHOW_UI
        )
    }

    private fun getCurrentSystemVolumeFraction(): Float {
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        return (curVol.toFloat() / maxVol.toFloat()).coerceIn(0f, 1f)
    }

    private fun detectOutputDeviceName(): String {
        val devices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val preferred = devices.firstOrNull { device ->
            device.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                device.type == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET ||
                device.type == android.media.AudioDeviceInfo.TYPE_BLE_SPEAKER ||
                device.type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                device.type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                device.type == android.media.AudioDeviceInfo.TYPE_USB_HEADSET
        }
        return when (preferred?.type) {
            android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            android.media.AudioDeviceInfo.TYPE_BLE_HEADSET,
            android.media.AudioDeviceInfo.TYPE_BLE_SPEAKER ->
                preferred.productName?.toString()?.ifBlank { "Bluetooth" } ?: "Bluetooth"
            android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Headphones"
            android.media.AudioDeviceInfo.TYPE_USB_HEADSET -> "USB Audio"
            else -> "Speaker"
        }
    }

    fun release() {
        commitCurrentSession()
        playbackActionBridge.clearHandlers()
        progressJob?.cancel()
        extractJob?.cancel()
        lyricsJob?.cancel()
        autoplayJob?.cancel()
        autoplayAdvanceJob?.cancel()
        forcedSnapshotJob?.cancel()
        mixSeedJob?.cancel()
        radioFetchJob?.cancel()
        fadeJob?.cancel()
        pendingFadeInDeferred?.cancel()
        sleepTimerJob?.cancel()
        queuePreloader.cancelAll()
        mediaController?.removeListener(playerListener)
        mediaController?.release()
        mediaController = null
        scope.cancel()
    }
}
