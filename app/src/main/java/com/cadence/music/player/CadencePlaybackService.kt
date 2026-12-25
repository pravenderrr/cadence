package com.cadence.music.player

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.media.audiofx.LoudnessEnhancer
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.app.ServiceCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.cadence.music.CadenceApp
import com.cadence.music.config.AppConfig
import com.example.BuildConfig
import com.example.MainActivity
import com.example.R
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Android 14+ compliant foreground MediaSessionService:
 * - Routes `http/https` streams through Cadence's shared 300 MB [StreamCacheProvider]
 *   (keyed by `customCacheKey = trackId`) and `file://` downloads directly through [FileDataSource].
 * - Wraps ExoPlayer in a [ForwardingPlayer] so lock-screen & notification Prev/Next
 *   controls are always enabled and route through [PlaybackActionBridge] -> [PlayerController]
 *   (including triggering Autoplay Infinity when tapping Next at the end of the queue).
 * - Exposes a custom Favorite Star [CommandButton] synced two-way in real time with Room.
 * - Supports opt-in Skip Silence and Volume Normalization (`LoudnessEnhancer`).
 */
class CadencePlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private var exoPlayer: ExoPlayer? = null
    private var audioSessionListener: Player.Listener? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var activeEnhancerSessionId: Int = C.AUDIO_SESSION_ID_UNSET
    private var activeEnhancerEnabled: Boolean = false
    private var activeEnhancerGainMb: Int = 0
    private var normalizationEnabled: Boolean = AppConfig.DEFAULT_VOLUME_NORMALIZATION
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val shutdownFlushScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val shutdownLock = Any()
    private val isReleased = AtomicBoolean(false)
    private val isFlushingOnTaskRemoved = AtomicBoolean(false)
    @Volatile
    private var isShuttingDownForTaskRemoval = false

    private val favoriteCommand = SessionCommand(AppConfig.ACTION_TOGGLE_FAVORITE, Bundle.EMPTY)

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()

        val appContainer = (application as CadenceApp).container
        // Warm SimpleCache off the main thread so playback DataSource construction stays non-blocking.
        serviceScope.launch(Dispatchers.IO) {
            runCatching { appContainer.streamCacheProvider.getCache() }
        }
        val dataSourceFactory = appContainer.streamCacheProvider.createPlaybackDataSourceFactory()

        val mediaSourceFactory = DefaultMediaSourceFactory(this)
            .setDataSourceFactory(dataSourceFactory)

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val rawPlayer = ExoPlayer.Builder(this)
            .setMediaSourceFactory(mediaSourceFactory)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        exoPlayer = rawPlayer

        val listener = object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                if (isShuttingDownForTaskRemoval || isReleased.get()) return
                reconfigureLoudnessEnhancer(audioSessionId)
            }
        }
        audioSessionListener = listener
        rawPlayer.addListener(listener)

        // ForwardingPlayer exposes real Prev/Next actions on lock-screen & notification
        // even when ExoPlayer holds only a single active MediaItem at a time.
        val forwardingPlayer = object : ForwardingPlayer(rawPlayer) {
            override fun getAvailableCommands(): Player.Commands =
                super.getAvailableCommands().buildUpon()
                    .addAll(
                        Player.COMMAND_SEEK_TO_PREVIOUS,
                        Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                        Player.COMMAND_SEEK_TO_NEXT,
                        Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM
                    )
                    .build()

            override fun isCommandAvailable(command: Int): Boolean =
                when (command) {
                    Player.COMMAND_SEEK_TO_PREVIOUS,
                    Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                    Player.COMMAND_SEEK_TO_NEXT,
                    Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> true
                    else -> super.isCommandAvailable(command)
                }

            override fun hasNextMediaItem(): Boolean = true
            override fun hasPreviousMediaItem(): Boolean = true

            override fun seekToNext() {
                if (isShuttingDownForTaskRemoval || isReleased.get()) return
                appContainer.playbackActionBridge.dispatchSkipNext()
            }

            override fun seekToNextMediaItem() {
                if (isShuttingDownForTaskRemoval || isReleased.get()) return
                appContainer.playbackActionBridge.dispatchSkipNext()
            }

            override fun seekToPrevious() {
                if (isShuttingDownForTaskRemoval || isReleased.get()) return
                appContainer.playbackActionBridge.dispatchSkipPrevious()
            }

            override fun seekToPreviousMediaItem() {
                if (isShuttingDownForTaskRemoval || isReleased.get()) return
                appContainer.playbackActionBridge.dispatchSkipPrevious()
            }
        }

        val sessionCallback = object : MediaSession.Callback {
            override fun onConnect(
                session: MediaSession,
                controller: MediaSession.ControllerInfo
            ): MediaSession.ConnectionResult {
                val sessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS
                    .buildUpon()
                    .add(favoriteCommand)
                    .build()
                val playerCommands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS
                    .buildUpon()
                    .addAll(
                        Player.COMMAND_SEEK_TO_PREVIOUS,
                        Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                        Player.COMMAND_SEEK_TO_NEXT,
                        Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM
                    )
                    .build()
                return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                    .setAvailableSessionCommands(sessionCommands)
                    .setAvailablePlayerCommands(playerCommands)
                    .build()
            }

            override fun onCustomCommand(
                session: MediaSession,
                controller: MediaSession.ControllerInfo,
                customCommand: SessionCommand,
                args: Bundle
            ): ListenableFuture<SessionResult> {
                if (customCommand.customAction == AppConfig.ACTION_TOGGLE_FAVORITE) {
                    if (!isShuttingDownForTaskRemoval && !isReleased.get()) {
                        appContainer.playbackActionBridge.dispatchToggleFavorite()
                    }
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                return super.onCustomCommand(session, controller, customCommand, args)
            }
        }

        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val sessionActivityPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val session = MediaSession.Builder(this, forwardingPlayer)
            .setSessionActivity(sessionActivityPendingIntent)
            .setCallback(sessionCallback)
            .setCustomLayout(listOf(buildFavoriteButton(appContainer.playbackActionBridge.isCurrentFavorite.value)))
            .build()
        mediaSession = session

        serviceScope.launch {
            appContainer.preferencesManager.preferences
                .map { it.skipSilence }
                .distinctUntilChanged()
                .collect { enabled ->
                    rawPlayer.skipSilenceEnabled = enabled
                }
        }

        serviceScope.launch {
            appContainer.preferencesManager.preferences
                .map { it.volumeNormalization }
                .distinctUntilChanged()
                .collect { enabled ->
                    normalizationEnabled = enabled
                    reconfigureLoudnessEnhancer(rawPlayer.audioSessionId)
                }
        }

        serviceScope.launch {
            appContainer.playbackActionBridge.isCurrentFavorite
                .collect { isFav ->
                    mediaSession?.setCustomLayout(listOf(buildFavoriteButton(isFav)))
                }
        }
    }

    @OptIn(UnstableApi::class)
    private fun buildFavoriteButton(isFavorite: Boolean): CommandButton {
        val iconRes = if (isFavorite) R.drawable.ic_star_filled else R.drawable.ic_star_outline
        val label = getString(if (isFavorite) R.string.action_unfavorite else R.string.action_favorite)
        return CommandButton.Builder()
            .setSessionCommand(favoriteCommand)
            .setDisplayName(label)
            .setIconResId(iconRes)
            .setEnabled(true)
            .build()
    }

    private fun reconfigureLoudnessEnhancer(audioSessionId: Int) {
        val targetGainMb = AppConfig.NORMALIZATION_TARGET_GAIN_MB
        val shouldEnable = normalizationEnabled &&
            audioSessionId != C.AUDIO_SESSION_ID_UNSET &&
            audioSessionId > 0
        if (activeEnhancerSessionId == audioSessionId &&
            activeEnhancerEnabled == shouldEnable &&
            activeEnhancerGainMb == targetGainMb &&
            (shouldEnable == (loudnessEnhancer != null))
        ) {
            return
        }
        runCatching {
            if (!shouldEnable) {
                loudnessEnhancer?.release()
                loudnessEnhancer = null
                activeEnhancerSessionId = C.AUDIO_SESSION_ID_UNSET
                activeEnhancerEnabled = false
                activeEnhancerGainMb = 0
            } else if (loudnessEnhancer != null && activeEnhancerSessionId == audioSessionId) {
                loudnessEnhancer?.setTargetGain(targetGainMb)
                loudnessEnhancer?.enabled = true
                activeEnhancerEnabled = true
                activeEnhancerGainMb = targetGainMb
            } else {
                loudnessEnhancer?.release()
                loudnessEnhancer = null
                activeEnhancerSessionId = C.AUDIO_SESSION_ID_UNSET
                activeEnhancerEnabled = false
                activeEnhancerGainMb = 0
                loudnessEnhancer = LoudnessEnhancer(audioSessionId).apply {
                    setTargetGain(targetGainMb)
                    enabled = true
                }
                activeEnhancerSessionId = audioSessionId
                activeEnhancerEnabled = true
                activeEnhancerGainMb = targetGainMb
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    @OptIn(UnstableApi::class)
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (isReleased.get()) {
            stopSelf()
            return
        }
        isShuttingDownForTaskRemoval = true
        val appContainer = (application as CadenceApp).container
        val player = exoPlayer

        // 1. Capture playback position synchronously on the main thread BEFORE stop/clearMediaItems.
        val capturedPosMs = player?.currentPosition?.takeIf { it >= 0L && it != C.TIME_UNSET } ?: 0L
        val capturedDurMs = player?.duration?.takeIf { it > 0L && it != C.TIME_UNSET } ?: 0L
        val wasPlaying = player?.isPlaying == true

        // 2. Detach service-level listener and tell PlayerController to suppress its listener BEFORE clearing.
        audioSessionListener?.let { listener ->
            runCatching { player?.removeListener(listener) }
        }
        audioSessionListener = null
        appContainer.playbackActionBridge.dispatchTaskRemoved(capturedPosMs, capturedDurMs, wasPlaying)

        // 3. Non-blocking bounded async flush on IO so main thread never blocks/ANRs during task removal.
        synchronized(shutdownLock) {
            isFlushingOnTaskRemoved.set(true)
        }
        shutdownFlushScope.launch {
            try {
                runCatching {
                    withTimeoutOrNull(400L) {
                        appContainer.playbackActionBridge.flushOnTaskRemoved(capturedPosMs, capturedDurMs)
                    }
                }
            } finally {
                val shouldCancel = synchronized(shutdownLock) {
                    isFlushingOnTaskRemoved.set(false)
                    isReleased.get()
                }
                if (shouldCancel) {
                    runCatching { shutdownFlushScope.cancel() }
                }
            }
        }

        // 4. Stop & clear media items so API 33+ System UI drops the media card immediately.
        runCatching {
            player?.playWhenReady = false
            player?.pause()
            player?.stop()
            player?.clearMediaItems()
        }

        // 5. Media3 documented shutdown + explicit notification removal.
        runCatching { pauseAllPlayersAndStopSelf() }
        runCatching {
            getSystemService(NotificationManager::class.java)
                ?.cancel(AppConfig.PLAYBACK_NOTIFICATION_ID)
        }
        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }

        // 6. Single-run idempotent release of enhancer, session, player, and coroutines.
        releaseResourcesOnce()
        stopSelf()
    }

    override fun onDestroy() {
        releaseResourcesOnce()
        super.onDestroy()
    }

    private fun releaseResourcesOnce() {
        val cancelFlushNow = synchronized(shutdownLock) {
            if (!isReleased.compareAndSet(false, true)) return
            !isFlushingOnTaskRemoved.get()
        }
        runCatching { serviceScope.cancel() }
        if (cancelFlushNow) {
            runCatching { shutdownFlushScope.cancel() }
        }
        audioSessionListener?.let { listener ->
            runCatching { exoPlayer?.removeListener(listener) }
        }
        audioSessionListener = null
        runCatching { loudnessEnhancer?.release() }
        loudnessEnhancer = null
        activeEnhancerSessionId = C.AUDIO_SESSION_ID_UNSET
        activeEnhancerEnabled = false
        activeEnhancerGainMb = 0
        runCatching {
            mediaSession?.release()
        }
        mediaSession = null
        runCatching {
            exoPlayer?.release()
        }
        exoPlayer = null
        runCatching {
            getSystemService(NotificationManager::class.java)
                ?.cancel(AppConfig.PLAYBACK_NOTIFICATION_ID)
        }
        if (BuildConfig.DEBUG) {
            Log.d("CadencePlaybackService", "Playback service resources released cleanly")
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                AppConfig.PLAYBACK_NOTIFICATION_CHANNEL_ID,
                getString(R.string.notification_channel_playback),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_playback_desc)
                setShowBadge(false)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }
}
