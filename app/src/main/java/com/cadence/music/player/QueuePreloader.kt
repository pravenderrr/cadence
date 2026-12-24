package com.cadence.music.player

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheWriter
import coil3.SingletonImageLoader
import coil3.decode.BlackholeDecoder
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import com.cadence.music.config.AppConfig
import com.cadence.music.data.local.CadenceDao
import com.cadence.music.data.local.PreferencesManager
import com.cadence.music.data.model.Track
import com.cadence.music.data.network.LyricsRepository
import com.cadence.music.data.network.NewPipeMusicRepository
import com.cadence.music.util.ArtworkUrlHelper
import com.cadence.music.util.LocalAudioStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File

/**
 * Smart background queue preloader that keeps the next [AppConfig.PRELOAD_AHEAD_COUNT] (5)
 * upcoming tracks primed for instantaneous playback:
 * 1. Resolves fresh NewPipe stream URL + metadata into the in-memory stream cache.
 * 2. Pre-buffers the first ~512 KB into the shared Media3 [StreamCacheProvider]
 *    keyed by `customCacheKey = track.id` so URL expiry never invalidates cached bytes.
 * 3. Warms Coil 3 with high-resolution album artwork.
 * 4. Pre-fetches LRCLIB synced lyrics into Room.
 *
 * Uses bounded concurrency ([AppConfig.PRELOAD_CONCURRENCY] = 2) and immediately cancels
 * stale jobs on rapid skips or queue mutations.
 */
@OptIn(UnstableApi::class)
class QueuePreloader(
    context: Context,
    private val dao: CadenceDao,
    private val musicRepository: NewPipeMusicRepository,
    private val lyricsRepository: LyricsRepository,
    private val preferencesManager: PreferencesManager,
    private val streamCacheProvider: StreamCacheProvider
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val semaphore = Semaphore(AppConfig.PRELOAD_CONCURRENCY)

    @Volatile
    private var activeJob: Job? = null

    @Volatile
    private var lastSignature: String = ""

    @Volatile
    private var lastCompletedSignature: String = ""

    fun preloadNext(queue: List<Track>, currentIndex: Int) {
        if (queue.isEmpty() || currentIndex < 0) {
            cancelAll()
            return
        }
        val upcoming = queue
            .drop(currentIndex + 1)
            .take(AppConfig.PRELOAD_AHEAD_COUNT)

        if (upcoming.isEmpty()) {
            cancelAll()
            return
        }

        val queueKey = upcoming.joinToString("|") { it.id }
        if (queueKey == lastSignature && (activeJob?.isActive == true)) {
            return
        }
        lastSignature = queueKey

        activeJob?.cancel()
        activeJob = scope.launch {
            val quality = preferencesManager.preferences.first().streamingQuality
            val fullSignature = "$queueKey#${quality.preferOpus}#${quality.maxBitrateKbps}"
            if (fullSignature == lastCompletedSignature) {
                return@launch
            }
            val tasks = upcoming.map { track ->
                async {
                    semaphore.withPermit {
                        if (!isActive) return@withPermit
                        preloadSingleTrack(track, quality.preferOpus, quality.maxBitrateKbps)
                    }
                }
            }
            tasks.awaitAll()
            if (isActive) {
                lastCompletedSignature = fullSignature
            }
        }
    }

    private suspend fun preloadSingleTrack(
        track: Track,
        preferOpus: Boolean,
        maxBitrateKbps: Int
    ) {
        try {
            // Skip stream extraction & caching if a verified offline download exists on disk.
            val localDownload = dao.getCompletedDownload(track.id)
            val hasLocalFile = localDownload != null &&
                LocalAudioStorage.exists(appContext, localDownload.localAudioPath)

            // Always warm high-res artwork & LRCLIB lyrics even for downloaded tracks.
            warmArtwork(
                localDownload?.localArtworkPath
                    ?.takeIf { it.isNotBlank() && File(it).exists() }
                    ?: ArtworkUrlHelper.upgradeToHighRes(track.artworkUrl)
            )
            runCatching { lyricsRepository.getLyrics(track) }

            if (hasLocalFile) return

            val extracted = musicRepository.extractStream(
                track = track,
                forceRefresh = false,
                preferOpus = preferOpus,
                maxBitrateKbps = maxBitrateKbps
            ).getOrNull() ?: return

            if (extracted.artworkUrl.isNotBlank() && extracted.artworkUrl != track.artworkUrl) {
                warmArtwork(ArtworkUrlHelper.upgradeToHighRes(extracted.artworkUrl))
            }

            if (streamCacheProvider.isPrefixCached(track.id)) return

            val dataSpec = DataSpec.Builder()
                .setUri(Uri.parse(extracted.audioUrl))
                .setKey(track.id)
                .setPosition(0L)
                .setLength(AppConfig.PRELOAD_SEGMENT_BYTES)
                .build()

            val dataSource = streamCacheProvider.createPreloadCacheDataSource()
            val writer = CacheWriter(
                dataSource,
                dataSpec,
                ByteArray(AppConfig.DOWNLOAD_BUFFER_BYTES),
                null
            )

            val job = kotlinx.coroutines.currentCoroutineContext()[Job]
            val handle = job?.invokeOnCompletion {
                if (it != null) {
                    runCatching { writer.cancel() }
                }
            }
            try {
                runCatching { writer.cache() }
            } finally {
                handle?.dispose()
                runCatching { dataSource.close() }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            // Best-effort preload; ignore individual failures.
        }
    }

    private fun warmArtwork(urlOrPath: String) {
        if (urlOrPath.isBlank()) return
        runCatching {
            val request = ImageRequest.Builder(appContext)
                .data(if (urlOrPath.startsWith("/")) File(urlOrPath) else urlOrPath)
                .memoryCachePolicy(CachePolicy.DISABLED)
                .diskCachePolicy(CachePolicy.ENABLED)
                .decoderFactory(BlackholeDecoder.Factory())
                .build()
            SingletonImageLoader.get(appContext).enqueue(request)
        }
    }

    fun cancelAll() {
        lastSignature = ""
        lastCompletedSignature = ""
        activeJob?.cancel()
        activeJob = null
    }

    fun release() {
        cancelAll()
        scope.cancel()
    }
}
