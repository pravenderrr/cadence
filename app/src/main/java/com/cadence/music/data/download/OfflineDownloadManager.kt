package com.cadence.music.data.download

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import com.cadence.music.config.AppConfig
import com.cadence.music.data.local.CadenceDao
import com.cadence.music.data.local.DownloadEntity
import com.cadence.music.data.local.PreferencesManager
import com.cadence.music.data.model.AudioQualityPreset
import com.cadence.music.data.model.DownloadStatus
import com.cadence.music.data.model.Track
import com.cadence.music.data.network.LyricsRepository
import com.cadence.music.data.network.NewPipeMusicRepository
import com.cadence.music.player.CadenceDownloadService
import com.cadence.music.util.ArtworkUrlHelper
import com.cadence.music.util.AudioFormatHelper
import com.cadence.music.util.LocalAudioStorage
import com.cadence.music.util.Mp4MetadataWriter
import com.cadence.music.util.NetworkMonitor
import android.os.SystemClock
import android.util.Log
import com.cadence.music.data.network.OkHttpDownloader
import com.cadence.music.util.TrackContentFilter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

data class DownloadTrackTelemetry(
    val trackId: String,
    val title: String,
    val progressPercent: Int = 0,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = -1L,
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long = -1L
)

data class DownloadNotificationSnapshot(
    val activeCount: Int = 0,
    val currentTitle: String = "",
    val progressPercent: Int = 0,
    val isIndeterminate: Boolean = false,
    val speedBytesPerSec: Long = 0L,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = -1L,
    val etaSeconds: Long = -1L
)

fun formatDownloadRateAndEta(
    downloadedBytes: Long,
    totalBytes: Long,
    speedBytesPerSec: Long,
    etaSeconds: Long
): String {
    val parts = mutableListOf<String>()
    if (speedBytesPerSec > 0L) {
        parts.add(
            if (speedBytesPerSec >= 1024L * 1024L) {
                String.format(Locale.US, "%.1f MB/s", speedBytesPerSec / (1024.0 * 1024.0))
            } else {
                String.format(Locale.US, "%d KB/s", (speedBytesPerSec / 1024L).coerceAtLeast(1L))
            }
        )
    }
    if (downloadedBytes > 0L) {
        val dlMb = downloadedBytes / (1024.0 * 1024.0)
        parts.add(
            if (totalBytes > 0L) {
                val totMb = totalBytes / (1024.0 * 1024.0)
                String.format(Locale.US, "%.1f/%.1f MB", dlMb, totMb)
            } else {
                String.format(Locale.US, "%.1f MB", dlMb)
            }
        )
    }
    if (etaSeconds in 0L..3599L) {
        parts.add(
            if (etaSeconds >= 60L) {
                "${etaSeconds / 60L}m ${etaSeconds % 60L}s left"
            } else {
                "${etaSeconds}s left"
            }
        )
    }
    return parts.joinToString(" · ")
}

data class DownloadMigrationState(
    val isRunning: Boolean = false,
    val processed: Int = 0,
    val total: Int = 0,
    val currentTitle: String = ""
)

/**
 * Reliable offline download manager backed by Room + app-private permanent storage
 * (or user-selected SAF tree URI) completely separate from Media3's LRU streaming cache.
 *
 * Upgrades:
 * - Default downloads prefer M4A/AAC (`HIGH_AAC`) while streaming stays Opus.
 * - Guaranteed visible file extensions (`Title - Artist.ext`) on both SAF & File storage.
 * - Single songs save to root; playlists & albums save inside sanitized named subfolders.
 * - Stages M4A downloads in cacheDir, embeds spec-compliant ISO MP4 tags (`©nam`, `©ART`,
 *   `©alb`, `covr` JPEG) via `Mp4MetadataWriter`, and caches local JPEG artwork first.
 * - Non-destructive `migrateExistingDownloads()` relocates legacy downloads into subfolders,
 *   fixes extensions, and backfills missing `localArtworkPath` JPEGs / MP4 tags when online.
 */
class OfflineDownloadManager(
    context: Context,
    private val dao: CadenceDao,
    private val musicRepository: NewPipeMusicRepository,
    private val lyricsRepository: LyricsRepository,
    private val okHttpClient: OkHttpClient,
    private val preferencesManager: PreferencesManager,
    private val networkMonitor: NetworkMonitor,
    private val downloadHttpClient: OkHttpClient = OkHttpDownloader.createDownloadClient()
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // Up to 3 tracks transfer audio bytes concurrently; URL extraction runs ahead outside this semaphore.
    private val transferSemaphore = Semaphore(AppConfig.MAX_CONCURRENT_DOWNLOADS)
    private val globalChunkSemaphore = Semaphore(AppConfig.MAX_GLOBAL_DOWNLOAD_CHUNK_WORKERS)
    private val rangeDownloader = ParallelRangeDownloader(downloadHttpClient, globalChunkSemaphore)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val pausedTrackIds = ConcurrentHashMap.newKeySet<String>()
    private val cancelledTrackIds = ConcurrentHashMap.newKeySet<String>()
    private val orphanSweepDone = AtomicBoolean(false)
    private val activeCount = AtomicInteger(0)
    private val notificationGeneration = AtomicLong(0L)

    private val audioDir: File by lazy {
        File(appContext.filesDir, AppConfig.OFFLINE_DOWNLOADS_DIR_NAME).apply { mkdirs() }
    }
    private val artworkDir: File by lazy {
        File(appContext.filesDir, AppConfig.OFFLINE_ARTWORK_DIR_NAME).apply { mkdirs() }
    }
    private val stagingDir: File by lazy {
        File(appContext.cacheDir, "download_staging").apply { mkdirs() }
    }

    private val _notificationState = MutableStateFlow(DownloadNotificationSnapshot())
    val notificationState: StateFlow<DownloadNotificationSnapshot> = _notificationState.asStateFlow()

    private val _activeTelemetry = MutableStateFlow<Map<String, DownloadTrackTelemetry>>(emptyMap())
    val activeTelemetry: StateFlow<Map<String, DownloadTrackTelemetry>> = _activeTelemetry.asStateFlow()

    private val _migrationState = MutableStateFlow(DownloadMigrationState())
    val migrationState: StateFlow<DownloadMigrationState> = _migrationState.asStateFlow()

    private val _messageEvent = MutableStateFlow<String?>(null)
    val messageEvent: StateFlow<String?> = _messageEvent.asStateFlow()

    private val prefsInitialized = CompletableDeferred<Unit>()

    @Volatile
    private var latestWifiOnly: Boolean = AppConfig.DEFAULT_WIFI_ONLY_DOWNLOADS

    @Volatile
    private var latestDownloadQuality = AudioQualityPreset.fromKey(AppConfig.DEFAULT_DOWNLOAD_QUALITY_KEY)

    @Volatile
    private var latestDownloadTreeUri: String = ""

    init {
        scope.launch {
            preferencesManager.preferences.collect { prefs ->
                latestWifiOnly = prefs.wifiOnlyDownloads
                latestDownloadQuality = prefs.downloadQuality
                latestDownloadTreeUri = prefs.downloadTreeUri
                if (!prefsInitialized.isCompleted) {
                    prefsInitialized.complete(Unit)
                }
            }
        }
    }

    private fun publishNotificationState(fallbackTitle: String = "") {
        val count = activeCount.get().coerceAtLeast(0)
        if (count <= 0) {
            _notificationState.value = DownloadNotificationSnapshot(activeCount = 0)
            return
        }
        val entries = _activeTelemetry.value.values.toList()
        if (entries.isEmpty()) {
            val prev = _notificationState.value
            _notificationState.value = DownloadNotificationSnapshot(
                activeCount = count,
                currentTitle = fallbackTitle.ifBlank { prev.currentTitle },
                progressPercent = 0,
                isIndeterminate = true
            )
            return
        }
        val totalDownloaded = entries.sumOf { it.downloadedBytes.coerceAtLeast(0L) }
        val allHaveTotals = entries.all { it.totalBytes > 0L }
        val totalSize = if (allHaveTotals) entries.sumOf { it.totalBytes } else -1L
        val totalSpeed = entries.sumOf { it.speedBytesPerSec.coerceAtLeast(0L) }
        val progressPct = if (totalSize > 0L) {
            ((totalDownloaded * 100L) / totalSize).toInt().coerceIn(0, 99)
        } else {
            entries.map { it.progressPercent }.average().toInt().coerceIn(0, 99)
        }
        val eta = if (totalSize > 0L && totalSpeed > 0L) {
            (totalSize - totalDownloaded).coerceAtLeast(0L) / totalSpeed
        } else {
            -1L
        }
        val lead = entries.maxByOrNull { it.progressPercent }
        _notificationState.value = DownloadNotificationSnapshot(
            activeCount = count,
            currentTitle = lead?.title?.ifBlank { fallbackTitle }.orEmpty().ifBlank { fallbackTitle },
            progressPercent = progressPct,
            isIndeterminate = totalSize <= 0L && entries.all { it.progressPercent == 0 },
            speedBytesPerSec = totalSpeed,
            downloadedBytes = totalDownloaded,
            totalBytes = totalSize,
            etaSeconds = eta
        )
    }

    suspend fun pruneUnusedPermissions() {
        val remainingPaths = dao.getAllDownloads().map { it.localAudioPath }
        LocalAudioStorage.pruneOrphanedTreePermissions(
            context = appContext,
            activeTreeUriString = latestDownloadTreeUri,
            allDownloadAudioPaths = remainingPaths
        )
    }

    fun consumeMessage() {
        _messageEvent.value = null
    }

    fun downloadTrack(
        track: Track,
        collectionId: String = "",
        collectionTitle: String = ""
    ) {
        scope.launch {
            prefsInitialized.await()
            if (latestWifiOnly && !networkMonitor.isWifiOrUnmetered.value) {
                _messageEvent.value = "Wi-Fi only downloads is enabled in Settings."
                return@launch
            }
            val existing = dao.getDownloadById(track.id)
            if (existing != null && existing.status == DownloadStatus.COMPLETED.name &&
                LocalAudioStorage.exists(appContext, existing.localAudioPath)
            ) {
                if (collectionId.isNotBlank() && existing.collectionId.isBlank()) {
                    dao.upsertDownload(existing.copy(collectionId = collectionId, collectionTitle = collectionTitle))
                }
                return@launch
            }
            enqueueInternal(track, collectionId, collectionTitle)
        }
    }

    fun downloadCollection(
        tracks: List<Track>,
        collectionId: String,
        collectionTitle: String
    ) {
        if (tracks.isEmpty()) return
        scope.launch {
            prefsInitialized.await()
            if (latestWifiOnly && !networkMonitor.isWifiOrUnmetered.value) {
                _messageEvent.value = "Wi-Fi only downloads is enabled in Settings."
                return@launch
            }
            val uniqueTracks = tracks.distinctBy { it.id }
            val existingById = uniqueTracks.map { it.id }
                .chunked(500)
                .flatMap { batch -> dao.getDownloadsByIds(batch) }
                .associateBy { it.trackId }
            var queuedAny = false
            uniqueTracks.forEach { track ->
                val existing = existingById[track.id]
                if (existing != null && existing.status == DownloadStatus.COMPLETED.name &&
                    LocalAudioStorage.exists(appContext, existing.localAudioPath)
                ) {
                    if (existing.collectionId != collectionId) {
                        dao.upsertDownload(
                            existing.copy(
                                collectionId = collectionId,
                                collectionTitle = collectionTitle
                            )
                        )
                    }
                } else {
                    enqueueInternal(track, collectionId, collectionTitle)
                    queuedAny = true
                }
            }
            if (!queuedAny) {
                _messageEvent.value = "All songs are already downloaded."
            }
        }
    }

    private suspend fun enqueueInternal(
        track: Track,
        collectionId: String,
        collectionTitle: String
    ) {
        val entity = DownloadEntity(
            trackId = track.id,
            title = track.title,
            artist = track.artist,
            album = track.album,
            artworkUrl = ArtworkUrlHelper.upgradeToHighRes(track.artworkUrl),
            streamPageUrl = track.youtubeUrl,
            durationMs = track.durationMs,
            status = DownloadStatus.QUEUED.name,
            progress = 0,
            collectionId = collectionId,
            collectionTitle = collectionTitle,
            downloadedAt = System.currentTimeMillis()
        )

        val jobGen = notificationGeneration.incrementAndGet()
        lateinit var job: Job
        job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                performDownload(track, entity, job)
            } catch (ce: CancellationException) {
                val isUserCancel = cancelledTrackIds.remove(track.id)
                pausedTrackIds.remove(track.id)
                if (!isUserCancel) {
                    // Task removal / pause: persist PAUSED with honest progress=0 (staging chunks are discarded).
                    withContext(NonCancellable) {
                        runCatching {
                            dao.updateDownloadProgress(track.id, DownloadStatus.PAUSED.name, 0)
                        }
                    }
                }
                throw ce
            } catch (_: Exception) {
                if (!pausedTrackIds.remove(track.id) && !cancelledTrackIds.remove(track.id)) {
                    dao.updateDownloadProgress(track.id, DownloadStatus.FAILED.name, 0)
                }
            } finally {
                withContext(NonCancellable) {
                    activeJobs.remove(track.id, job)
                    _activeTelemetry.update { it - track.id }
                    val remaining = activeCount.decrementAndGet().coerceAtLeast(0)
                    if (remaining == 0) {
                        if (jobGen == notificationGeneration.get() && activeJobs.isEmpty()) {
                            _notificationState.value = DownloadNotificationSnapshot(activeCount = 0)
                            stopForegroundServiceSafe()
                        }
                    } else {
                        publishNotificationState()
                    }
                }
            }
        }

        // Atomically reserve slot BEFORE Room upsert so concurrent enqueue calls never race.
        if (activeJobs.putIfAbsent(track.id, job) != null) {
            job.cancel()
            return
        }
        pausedTrackIds.remove(track.id)
        cancelledTrackIds.remove(track.id)

        var countIncremented = false
        try {
            dao.upsertDownload(entity)
            activeCount.incrementAndGet()
            countIncremented = true
            publishNotificationState(fallbackTitle = track.title)
            startForegroundServiceSafe()
            job.start()
        } catch (t: Throwable) {
            activeJobs.remove(track.id, job)
            job.cancel()
            if (countIncremented) {
                val remaining = activeCount.decrementAndGet().coerceAtLeast(0)
                if (remaining == 0) {
                    if (jobGen == notificationGeneration.get() && activeJobs.isEmpty()) {
                        _notificationState.value = DownloadNotificationSnapshot(activeCount = 0)
                        stopForegroundServiceSafe()
                    }
                } else {
                    publishNotificationState()
                }
            }
            throw t
        }
    }

    private suspend fun performDownload(track: Track, seed: DownloadEntity, currentJob: Job) {
        if (latestWifiOnly && !networkMonitor.isWifiOrUnmetered.value) {
            dao.updateDownloadProgress(track.id, DownloadStatus.PAUSED.name, 0)
            _messageEvent.value = "Paused: waiting for Wi-Fi connection."
            return
        }

        val preset = latestDownloadQuality
        // Pipeline URL extraction OUTSIDE transferSemaphore so next track extracts while bytes flow.
        val stream = musicRepository.extractStream(
            track = track,
            forceRefresh = true,
            preferOpus = preset.preferOpus,
            maxBitrateKbps = preset.maxBitrateKbps
        ).getOrNull() ?: run {
            dao.updateDownloadProgress(track.id, DownloadStatus.FAILED.name, 0)
            return
        }

        val ext = AudioFormatHelper.extensionFor(stream.codecLabel, stream.mimeType)
        val containerMime = AudioFormatHelper.containerMimeType(stream.codecLabel, stream.mimeType)
        val safeId = sanitizeId(track.id)
        val baseDisplayName = AudioFormatHelper.sanitizeFileBaseName(track.title, track.artist, safeId)
        val subfolderName = seed.collectionTitle.takeIf { it.isNotBlank() }?.let {
            AudioFormatHelper.sanitizeFolderName(it, seed.collectionId.ifBlank { "Collection" })
        }.orEmpty()
        val formatLabel = AudioFormatHelper.formatQualityBadge(
            stream.codecLabel,
            stream.bitrateKbps,
            stream.mimeType
        )

        val rawStageFile = File(stagingDir, "${safeId}_raw.$ext")
        val taggedStageFile = File(stagingDir, "${safeId}_tagged.$ext")

        val lastUiUpdateMs = AtomicLong(0L)
        val lastUiPct = AtomicInteger(-1)
        val lastDbUpdateMs = AtomicLong(0L)
        val isTerminal = AtomicBoolean(false)

        try {
            // 1. Download audio bytes strictly inside cacheDir using parallel byte-range workers.
            val transferResult = transferSemaphore.withPermit {
                if (rawStageFile.exists()) rawStageFile.delete()
                if (taggedStageFile.exists()) taggedStageFile.delete()

                dao.updateDownloadProgress(track.id, DownloadStatus.DOWNLOADING.name, 0)
                lastDbUpdateMs.set(SystemClock.elapsedRealtime())
                publishNotificationState(fallbackTitle = track.title)

                rangeDownloader.download(
                    initialStream = stream,
                    destFile = rawStageFile,
                    onRefreshStream = {
                        musicRepository.extractStream(
                            track = track,
                            forceRefresh = true,
                            preferOpus = preset.preferOpus,
                            maxBitrateKbps = preset.maxBitrateKbps
                        ).getOrNull()
                    },
                    onProgress = { progress ->
                        if (isTerminal.get()) return@download
                        val pct = if (progress.totalBytes > 0L) {
                            ((progress.downloadedBytes * 100L) / progress.totalBytes).toInt().coerceIn(0, 96)
                        } else {
                            0
                        }
                        val eta = if (progress.totalBytes > 0L && progress.speedBytesPerSec > 0L) {
                            ((progress.totalBytes - progress.downloadedBytes).coerceAtLeast(0L) /
                                progress.speedBytesPerSec)
                        } else {
                            -1L
                        }
                        val now = SystemClock.elapsedRealtime()
                        val prevUiMs = lastUiUpdateMs.get()
                        val prevUiPct = lastUiPct.get()
                        if ((now - prevUiMs >= AppConfig.DOWNLOAD_UI_THROTTLE_MS ||
                                pct - prevUiPct >= AppConfig.DOWNLOAD_PROGRESS_MIN_STEP) &&
                            lastUiUpdateMs.compareAndSet(prevUiMs, now)
                        ) {
                            lastUiPct.set(pct)
                            val telemetry = DownloadTrackTelemetry(
                                trackId = track.id,
                                title = track.title,
                                progressPercent = pct,
                                downloadedBytes = progress.downloadedBytes,
                                totalBytes = progress.totalBytes,
                                speedBytesPerSec = progress.speedBytesPerSec,
                                etaSeconds = eta
                            )
                            _activeTelemetry.update { it + (track.id to telemetry) }
                            publishNotificationState(fallbackTitle = track.title)
                        }
                        val prevDbMs = lastDbUpdateMs.get()
                        if (now - prevDbMs >= AppConfig.DOWNLOAD_DB_THROTTLE_MS &&
                            lastDbUpdateMs.compareAndSet(prevDbMs, now)
                        ) {
                            scope.launch {
                                if (!isTerminal.get() &&
                                    track.id !in pausedTrackIds &&
                                    track.id !in cancelledTrackIds &&
                                    activeJobs[track.id] === currentJob &&
                                    currentJob.isActive
                                ) {
                                    runCatching {
                                        dao.updateDownloadProgress(track.id, DownloadStatus.DOWNLOADING.name, pct)
                                    }
                                }
                            }
                        }
                    }
                )
            }

            // Compact diagnostic line for every completed or failed transfer
            if (TrackContentFilter.debugLoggingEnabled) {
                val avgMBps = if (transferResult.elapsedMs > 0L) {
                    (transferResult.totalBytes / (1024.0 * 1024.0)) / (transferResult.elapsedMs / 1000.0)
                } else 0.0
                val sizeMb = transferResult.totalBytes / (1024.0 * 1024.0)
                val elapsedS = transferResult.elapsedMs / 1000.0
                Log.d(
                    "CadenceDownload",
                    String.format(
                        Locale.US,
                        "track=%s ok=%s mode=%s protocol=%s avgMBps=%.2f sizeMB=%.2f elapsedS=%.2f chunkRetries=%d httpStatus=%d",
                        safeId,
                        transferResult.success,
                        transferResult.mode,
                        transferResult.protocol,
                        avgMBps,
                        sizeMb,
                        elapsedS,
                        transferResult.chunkRetries,
                        transferResult.httpStatus
                    )
                )
            }

            if (!transferResult.success) {
                isTerminal.set(true)
                if (transferResult.lowStorage) {
                    _messageEvent.value = transferResult.errorMessage ?: "Not enough storage space for offline download."
                }
                dao.updateDownloadProgress(track.id, DownloadStatus.FAILED.name, 0)
                return
            }

            // 2. Post-transfer artwork fetch runs OUTSIDE transferSemaphore so next track isn't delayed.
            val artworkUrl = ArtworkUrlHelper.upgradeToHighRes(
                stream.artworkUrl.ifBlank { track.artworkUrl }
            )
            val localArtPath = saveArtworkLocally(safeId, artworkUrl)

            // 3. Embed ISO MP4 tags strictly inside local cacheDir staging file BEFORE final copy
            //    and BEFORE marking complete (never rewrite a final/SAF file that may be open in playback).
            val albumLabel = track.album.ifBlank { seed.collectionTitle }
            val finalSourceFile = if (ext.equals("m4a", ignoreCase = true)) {
                val coverBytes = LocalAudioStorage.loadJpegCoverBytes(localArtPath)
                val tagged = Mp4MetadataWriter.tagFile(
                    sourceFile = rawStageFile,
                    outputFile = taggedStageFile,
                    title = track.title,
                    artist = track.artist,
                    album = albumLabel,
                    coverJpegBytes = coverBytes
                )
                if (tagged && taggedStageFile.exists() && taggedStageFile.length() > 0L) {
                    rawStageFile.delete()
                    taggedStageFile
                } else {
                    taggedStageFile.delete()
                    rawStageFile
                }
            } else {
                rawStageFile
            }

            // 4. Single sequential 256 KB buffered copy into final destination with exact size check.
            val expectedFinalSize = finalSourceFile.length()
            val written = writeToFinalDestination(
                sourceFile = finalSourceFile,
                configuredTreeUri = latestDownloadTreeUri,
                subfolderName = subfolderName,
                baseDisplayName = baseDisplayName,
                ext = ext,
                containerMime = containerMime,
                safeId = safeId,
                notifyFallback = true
            )

            if (written == null || written.second <= 0L || written.second != expectedFinalSize) {
                isTerminal.set(true)
                if (written != null) {
                    LocalAudioStorage.delete(appContext, written.first)
                }
                dao.updateDownloadProgress(track.id, DownloadStatus.FAILED.name, 0)
                return
            }

            // 5. Mark COMPLETED only after verified final copy; fetch lyrics asynchronously outside semaphore.
            isTerminal.set(true)
            dao.upsertDownload(
                seed.copy(
                    artworkUrl = artworkUrl,
                    album = albumLabel,
                    durationMs = if (stream.durationMs > 0L) stream.durationMs else seed.durationMs,
                    localAudioPath = written.first,
                    localArtworkPath = localArtPath,
                    formatLabel = formatLabel,
                    bitrateKbps = stream.bitrateKbps,
                    fileSizeBytes = written.second,
                    status = DownloadStatus.COMPLETED.name,
                    progress = 100,
                    downloadedAt = System.currentTimeMillis()
                )
            )
            scope.launch {
                runCatching { lyricsRepository.getLyrics(track) }
            }
        } finally {
            isTerminal.set(true)
            // NonCancellable per-track cleanup: never touches sibling active downloads.
            withContext(NonCancellable) {
                runCatching { if (rawStageFile.exists()) rawStageFile.delete() }
                runCatching { if (taggedStageFile.exists()) taggedStageFile.delete() }
            }
        }
    }

    /**
     * Writes [sourceFile] either to a SAF destination (subfolder for collections, root for singles,
     * verified visible `.ext` extension) or to app-private `filesDir/offline_downloads/[subfolder]/Title - Artist.ext`.
     * Returns `(savedPathOrUri, fileSizeBytes)` or `null` on failure.
     */
    private fun writeToFinalDestination(
        sourceFile: File,
        configuredTreeUri: String,
        subfolderName: String,
        baseDisplayName: String,
        ext: String,
        containerMime: String,
        safeId: String,
        notifyFallback: Boolean
    ): Pair<String, Long>? {
        if (!sourceFile.exists() || sourceFile.length() <= 0L) return null

        if (configuredTreeUri.isNotBlank()) {
            val safDoc = createSafAudioDocumentWithExtension(
                treeUriString = configuredTreeUri,
                subfolderName = subfolderName,
                containerMime = containerMime,
                baseDisplayName = baseDisplayName,
                ext = ext,
                safeId = safeId
            )
            if (safDoc != null) {
                val ok = runCatching {
                    val out = appContext.contentResolver.openOutputStream(safDoc.uri, "w") ?: return@runCatching false
                    out.use { output ->
                        FileInputStream(sourceFile).use { input ->
                            input.copyTo(output, bufferSize = AppConfig.DOWNLOAD_COPY_BUFFER_BYTES)
                            output.flush()
                        }
                    }
                    true
                }.getOrDefault(false)
                if (ok) {
                    val uriStr = safDoc.uri.toString()
                    val size = LocalAudioStorage.fileSizeBytes(appContext, uriStr)
                        .takeIf { it > 0L } ?: sourceFile.length()
                    return uriStr to size
                } else {
                    runCatching { safDoc.delete() }
                }
            } else if (notifyFallback) {
                _messageEvent.value = "Selected download folder unavailable. Saving to App Storage instead."
            }
        }

        // App-private permanent storage fallback (single 256 KB sequential buffered copy)
        return runCatching {
            val targetDir = if (subfolderName.isNotBlank()) {
                File(audioDir, subfolderName).apply { mkdirs() }
            } else {
                audioDir
            }
            var targetFile = File(targetDir, "$baseDisplayName.$ext")
            if (targetFile.exists()) {
                val disambiguated = "${baseDisplayName.take(70)} (${safeId.take(6)}).$ext"
                targetFile = File(targetDir, disambiguated)
            }
            val tempFile = File(targetDir, "${safeId}.$ext.tmp")
            if (tempFile.exists()) tempFile.delete()
            FileInputStream(sourceFile).use { input ->
                FileOutputStream(tempFile).use { output ->
                    input.copyTo(output, bufferSize = AppConfig.DOWNLOAD_COPY_BUFFER_BYTES)
                    output.flush()
                }
            }
            if (targetFile.exists()) targetFile.delete()
            if (!tempFile.renameTo(targetFile)) {
                FileInputStream(tempFile).use { input ->
                    FileOutputStream(targetFile).use { output ->
                        input.copyTo(output, bufferSize = AppConfig.DOWNLOAD_COPY_BUFFER_BYTES)
                        output.flush()
                    }
                }
                tempFile.delete()
            }
            val size = targetFile.length().takeIf { it > 0L } ?: 0L
            targetFile.absolutePath to size
        }.getOrNull()
    }

    /**
     * Creates a SAF audio document inside the root folder (single songs) or a sanitized named
     * subfolder (playlists/albums), using `application/octet-stream` + `"Title - Artist.$ext"`
     * and verifying/renaming the result so OEM DocumentsProviders never strip or double the extension.
     */
    private fun createSafAudioDocumentWithExtension(
        treeUriString: String,
        subfolderName: String,
        containerMime: String,
        baseDisplayName: String,
        ext: String,
        safeId: String
    ): DocumentFile? {
        return runCatching {
            val targetDir = LocalAudioStorage.getOrCreateSafSubfolder(
                context = appContext,
                treeUriString = treeUriString,
                folderName = subfolderName
            ) ?: return@runCatching null

            val existingNames = targetDir.listFiles()
                .mapNotNull { it.name?.lowercase() }
                .toSet()

            val targetExt = ext.lowercase().trimStart('.')
            val candidateName = "$baseDisplayName.$targetExt"
            val uniqueBase = if (candidateName.lowercase() in existingNames ||
                baseDisplayName.lowercase() in existingNames.map { it.substringBeforeLast('.') }
            ) {
                "${baseDisplayName.take(70)} (${safeId.take(6)})"
            } else {
                baseDisplayName
            }
            val desiredFileName = "$uniqueBase.$targetExt"

            // Primary attempt: octet-stream preserves literal extension across strict OEM providers.
            val doc = targetDir.createFile("application/octet-stream", desiredFileName)
                ?: targetDir.createFile(containerMime, uniqueBase)
                ?: return@runCatching null

            val actualName = doc.name.orEmpty()
            if (!actualName.equals(desiredFileName, ignoreCase = true) &&
                !actualName.lowercase().endsWith(".$targetExt")
            ) {
                runCatching { doc.renameTo(desiredFileName) }
            }
            doc
        }.getOrNull()
    }

    /**
     * One-tap non-destructive migration & backfill tool:
     * - Relocates legacy flat downloads into sanitized playlist/album subfolders with visible `.ext`.
     * - Backfills missing `localArtworkPath` JPEGs when online.
     * - Embeds ISO MP4 metadata + JPEG cover art on M4A files when staged.
     * - Copy -> verify -> update Room -> delete old file & empty old subfolder.
     */
    fun migrateExistingDownloads() {
        if (_migrationState.value.isRunning) return
        scope.launch {
            val completed = dao.getAllDownloads().filter {
                it.status == DownloadStatus.COMPLETED.name &&
                    LocalAudioStorage.exists(appContext, it.localAudioPath)
            }
            if (completed.isEmpty()) {
                _messageEvent.value = "No downloaded songs to organize."
                return@launch
            }

            _migrationState.value = DownloadMigrationState(
                isRunning = true,
                processed = 0,
                total = completed.size,
                currentTitle = "Scanning library…"
            )

            var movedCount = 0
            var artBackfilledCount = 0
            var taggedCount = 0
            val activeTree = latestDownloadTreeUri
            val isOnline = networkMonitor.isOnline.value

            completed.forEachIndexed { index, entry ->
                _migrationState.value = DownloadMigrationState(
                    isRunning = true,
                    processed = index,
                    total = completed.size,
                    currentTitle = entry.title
                )

                val safeId = sanitizeId(entry.trackId)
                var currentArtPath = entry.localArtworkPath.takeIf { it.isNotBlank() && File(it).exists() }.orEmpty()
                var backfilledArtNow = false

                // Backfill missing offline artwork JPEG when online
                if (currentArtPath.isBlank() && isOnline && entry.artworkUrl.isNotBlank()) {
                    val savedArt = saveArtworkLocally(safeId, ArtworkUrlHelper.upgradeToHighRes(entry.artworkUrl))
                    if (savedArt.isNotBlank()) {
                        currentArtPath = savedArt
                        backfilledArtNow = true
                        artBackfilledCount++
                    }
                }

                val ext = AudioFormatHelper.extensionFor(
                    rawCodec = entry.formatLabel.ifBlank { entry.localAudioPath.substringAfterLast('.', "") },
                    mimeType = LocalAudioStorage.mimeTypeFor(appContext, entry.localAudioPath)
                )
                val containerMime = AudioFormatHelper.containerMimeType(ext, null)
                val baseDisplayName = AudioFormatHelper.sanitizeFileBaseName(entry.title, entry.artist, safeId)
                val desiredFileName = "$baseDisplayName.$ext"
                val subfolderName = entry.collectionTitle.takeIf { it.isNotBlank() }?.let {
                    AudioFormatHelper.sanitizeFolderName(it, entry.collectionId.ifBlank { "Collection" })
                }.orEmpty()

                val oldPath = entry.localAudioPath
                val oldDisplayName = LocalAudioStorage.extractDisplayName(appContext, oldPath)
                val alreadyInSubfolder = if (LocalAudioStorage.isContentUri(oldPath)) {
                    activeTree.isNotBlank() &&
                        LocalAudioStorage.uriBelongsToTree(appContext, oldPath, activeTree) &&
                        (subfolderName.isBlank() || oldPath.contains(Uri.encode(subfolderName), ignoreCase = true))
                } else {
                    val expectedDir = if (subfolderName.isNotBlank()) File(audioDir, subfolderName) else audioDir
                    runCatching { File(oldPath).parentFile?.canonicalPath == expectedDir.canonicalPath }.getOrDefault(false)
                }
                val alreadyNamedCleanly = oldDisplayName.equals(desiredFileName, ignoreCase = true) ||
                    (oldDisplayName.lowercase().startsWith(baseDisplayName.take(40).lowercase()) &&
                        oldDisplayName.lowercase().endsWith(".$ext"))

                val needsMove = !(alreadyInSubfolder && alreadyNamedCleanly)
                val needsTag = ext.equals("m4a", ignoreCase = true) && (backfilledArtNow || needsMove)

                if (!needsMove && !needsTag && !backfilledArtNow) {
                    return@forEachIndexed
                }

                // If only art backfilled and non-M4A, just update Room
                if (!needsMove && !needsTag && backfilledArtNow) {
                    dao.upsertDownload(entry.copy(localArtworkPath = currentArtPath))
                    return@forEachIndexed
                }

                // Stage old audio locally for safe copy + optional MP4 tagging
                val stageRaw = File(stagingDir, "mig_${safeId}_raw.$ext")
                val stageTagged = File(stagingDir, "mig_${safeId}_tagged.$ext")
                stageRaw.delete()
                stageTagged.delete()

                val copiedToStage = runCatching {
                    val input = if (LocalAudioStorage.isContentUri(oldPath)) {
                        appContext.contentResolver.openInputStream(Uri.parse(oldPath))
                    } else {
                        FileInputStream(File(oldPath))
                    } ?: return@runCatching false
                    input.use { src ->
                        FileOutputStream(stageRaw).use { dst ->
                            src.copyTo(dst, bufferSize = AppConfig.DOWNLOAD_BUFFER_BYTES)
                            dst.flush()
                        }
                    }
                    stageRaw.exists() && stageRaw.length() > 0L
                }.getOrDefault(false)

                if (!copiedToStage) {
                    stageRaw.delete()
                    if (backfilledArtNow) dao.upsertDownload(entry.copy(localArtworkPath = currentArtPath))
                    return@forEachIndexed
                }

                val sourceForWrite = if (ext.equals("m4a", ignoreCase = true)) {
                    val coverBytes = LocalAudioStorage.loadJpegCoverBytes(currentArtPath)
                    val okTag = Mp4MetadataWriter.tagFile(
                        sourceFile = stageRaw,
                        outputFile = stageTagged,
                        title = entry.title,
                        artist = entry.artist,
                        album = entry.album.ifBlank { entry.collectionTitle },
                        coverJpegBytes = coverBytes
                    )
                    if (okTag && stageTagged.exists() && stageTagged.length() > 0L) {
                        taggedCount++
                        stageRaw.delete()
                        stageTagged
                    } else {
                        stageTagged.delete()
                        stageRaw
                    }
                } else {
                    stageRaw
                }

                val minExpectedSize = minOf(sourceForWrite.length(), 1024L)
                val written = writeToFinalDestination(
                    sourceFile = sourceForWrite,
                    configuredTreeUri = activeTree,
                    subfolderName = subfolderName,
                    baseDisplayName = baseDisplayName,
                    ext = ext,
                    containerMime = containerMime,
                    safeId = safeId,
                    notifyFallback = false
                )
                sourceForWrite.delete()
                stageRaw.delete()
                stageTagged.delete()

                if (written != null && written.second >= minExpectedSize &&
                    LocalAudioStorage.exists(appContext, written.first)
                ) {
                    val newPath = written.first
                    dao.upsertDownload(
                        entry.copy(
                            localAudioPath = newPath,
                            localArtworkPath = currentArtPath,
                            fileSizeBytes = written.second
                        )
                    )
                    if (newPath != oldPath) {
                        LocalAudioStorage.delete(appContext, oldPath)
                        LocalAudioStorage.deleteEmptyAppSubfolder(oldPath, audioDir)
                        movedCount++
                    }
                } else if (backfilledArtNow) {
                    dao.upsertDownload(entry.copy(localArtworkPath = currentArtPath))
                }
            }

            pruneUnusedPermissions()
            _migrationState.value = DownloadMigrationState(
                isRunning = false,
                processed = completed.size,
                total = completed.size
            )
            _messageEvent.value = if (movedCount == 0 && taggedCount == 0 && artBackfilledCount == 0) {
                "All ${completed.size} downloads are already organized."
            } else {
                buildString {
                    append("Organized downloads: ")
                    append("$movedCount moved")
                    if (taggedCount > 0) append(", $taggedCount tagged")
                    if (artBackfilledCount > 0) append(", $artBackfilledCount art saved")
                }
            }
        }
    }

    private fun saveArtworkLocally(safeId: String, url: String): String {
        if (url.isBlank()) return ""
        val maxArtworkBytes = 10L * 1024L * 1024L
        val artFile = File(artworkDir, "$safeId.jpg")
        val tempFile = File(artworkDir, "$safeId.jpg.tmp")
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", AppConfig.USER_AGENT)
                .get()
                .build()
            okHttpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use ""
                val body = res.body ?: return@use ""
                if (body.contentLength() > maxArtworkBytes) return@use ""
                var totalRead = 0L
                body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buffer = ByteArray(8 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            totalRead += read
                            if (totalRead > maxArtworkBytes) {
                                tempFile.delete()
                                return@use ""
                            }
                            output.write(buffer, 0, read)
                        }
                        output.flush()
                    }
                }
                if (totalRead <= 0L) {
                    tempFile.delete()
                    return@use ""
                }
                // Normalize to valid JPEG if server returned WebP/PNG so MP4 covr type 13 & notifications always decode.
                val normalized = LocalAudioStorage.loadJpegCoverBytes(tempFile.absolutePath, maxDimensionPx = 800, maxBytes = 512 * 1024)
                if (normalized != null && normalized.isNotEmpty()) {
                    FileOutputStream(tempFile).use { it.write(normalized) }
                }
                if (artFile.exists()) artFile.delete()
                if (!tempFile.renameTo(artFile)) {
                    tempFile.copyTo(artFile, overwrite = true)
                    tempFile.delete()
                }
                artFile.absolutePath
            }
        }.getOrElse {
            tempFile.delete()
            ""
        }
    }

    fun cancelDownload(trackId: String) {
        cancelledTrackIds.add(trackId)
        pausedTrackIds.remove(trackId)
        activeJobs.remove(trackId)?.cancel()
        scope.launch {
            val existing = dao.getDownloadById(trackId)
            if (existing != null && existing.status != DownloadStatus.COMPLETED.name) {
                deleteFilesFor(existing)
                dao.deleteDownload(trackId)
            }
            cancelledTrackIds.remove(trackId)
        }
    }

    fun pauseDownload(trackId: String) {
        pausedTrackIds.add(trackId)
        val cancelledJob = activeJobs.remove(trackId)?.also { it.cancel() }
        _activeTelemetry.update { it - trackId }
        if (cancelledJob == null) {
            scope.launch {
                val existing = dao.getDownloadById(trackId)
                if (existing != null && existing.status != DownloadStatus.COMPLETED.name) {
                    dao.updateDownloadProgress(trackId, DownloadStatus.PAUSED.name, 0)
                }
            }
        }
    }

    fun pauseAllActiveDownloadsAsync() {
        val idsToPause = cancelActiveJobsAndClearState()
        scope.launch {
            persistPausedRowsAndCleanStaging(idsToPause)
        }
    }

    suspend fun pauseAllActiveDownloadsAndWait() {
        val idsToPause = cancelActiveJobsAndClearState()
        persistPausedRowsAndCleanStaging(idsToPause)
    }

    private fun cancelActiveJobsAndClearState(): List<String> {
        val idsToPause = activeJobs.keys.toList()
        idsToPause.forEach { id ->
            pausedTrackIds.add(id)
            activeJobs.remove(id)?.cancel()
        }
        _activeTelemetry.value = emptyMap()
        // Only clear notification immediately if no active jobs are still unwinding;
        // otherwise their generation-gated finally blocks will clear/stop cleanly.
        if (idsToPause.isEmpty() && activeCount.get() == 0 && activeJobs.isEmpty()) {
            _notificationState.value = DownloadNotificationSnapshot(activeCount = 0)
            stopForegroundServiceSafe()
        }
        return idsToPause
    }

    private suspend fun persistPausedRowsAndCleanStaging(idsToPause: List<String>) {
        withContext(NonCancellable) {
            val all = runCatching { dao.getAllDownloads() }.getOrDefault(emptyList())
            all.forEach { entry ->
                if (entry.status == DownloadStatus.QUEUED.name ||
                    entry.status == DownloadStatus.DOWNLOADING.name ||
                    entry.trackId in idsToPause
                ) {
                    runCatching {
                        dao.updateDownloadProgress(entry.trackId, DownloadStatus.PAUSED.name, 0)
                    }
                }
            }
            runCatching {
                stagingDir.listFiles()?.forEach { runCatching { it.delete() } }
            }
        }
    }

    fun resumeDownload(trackId: String) {
        pausedTrackIds.remove(trackId)
        cancelledTrackIds.remove(trackId)
        scope.launch {
            prefsInitialized.await()
            if (latestWifiOnly && !networkMonitor.isWifiOrUnmetered.value) {
                _messageEvent.value = "Wi-Fi only downloads is enabled in Settings."
                return@launch
            }
            retryDownloadInternal(trackId)
        }
    }

    fun resumeAllPausedDownloads() {
        scope.launch {
            prefsInitialized.await()
            if (latestWifiOnly && !networkMonitor.isWifiOrUnmetered.value) {
                _messageEvent.value = "Wi-Fi only downloads is enabled in Settings."
                return@launch
            }
            val paused = dao.getAllDownloads().filter { it.status == DownloadStatus.PAUSED.name }
            paused.forEach { existing ->
                pausedTrackIds.remove(existing.trackId)
                cancelledTrackIds.remove(existing.trackId)
                val track = Track(
                    id = existing.trackId,
                    title = existing.title,
                    artist = existing.artist,
                    artworkUrl = existing.artworkUrl,
                    durationMs = existing.durationMs,
                    streamPageUrl = existing.streamPageUrl,
                    album = existing.album
                )
                enqueueInternal(track, existing.collectionId, existing.collectionTitle)
            }
        }
    }

    private suspend fun retryDownloadInternal(trackId: String) {
        val existing = dao.getDownloadById(trackId) ?: return
        val track = Track(
            id = existing.trackId,
            title = existing.title,
            artist = existing.artist,
            artworkUrl = existing.artworkUrl,
            durationMs = existing.durationMs,
            streamPageUrl = existing.streamPageUrl,
            album = existing.album
        )
        enqueueInternal(track, existing.collectionId, existing.collectionTitle)
    }

    fun retryDownload(trackId: String) {
        scope.launch {
            val existing = dao.getDownloadById(trackId) ?: return@launch
            val track = Track(
                id = existing.trackId,
                title = existing.title,
                artist = existing.artist,
                artworkUrl = existing.artworkUrl,
                durationMs = existing.durationMs,
                streamPageUrl = existing.streamPageUrl,
                album = existing.album
            )
            enqueueInternal(track, existing.collectionId, existing.collectionTitle)
        }
    }

    fun deleteDownload(trackId: String) {
        cancelledTrackIds.add(trackId)
        activeJobs.remove(trackId)?.cancel()
        scope.launch {
            try {
                dao.getDownloadById(trackId)?.let { entry ->
                    deleteFilesFor(entry)
                    cleanUpEmptyFolderFor(entry)
                }
                dao.deleteDownload(trackId)
                pruneUnusedPermissions()
            } finally {
                cancelledTrackIds.remove(trackId)
            }
        }
    }

    fun deleteCollectionDownloads(collectionId: String) {
        scope.launch {
            val items = dao.getDownloadsByCollection(collectionId)
            val ids = items.map { it.trackId }
            try {
                items.forEach { entry ->
                    cancelledTrackIds.add(entry.trackId)
                    activeJobs.remove(entry.trackId)?.cancel()
                    deleteFilesFor(entry)
                }
                dao.deleteDownloadsByCollection(collectionId)
                // Delete empty collection subfolder in both app storage and SAF if applicable
                items.forEach { cleanUpEmptyFolderFor(it) }
                pruneUnusedPermissions()
            } finally {
                ids.forEach { cancelledTrackIds.remove(it) }
            }
        }
    }

    fun deleteAllDownloads() {
        val jobsToCancel = activeJobs.values.toList()
        activeJobs.clear()
        jobsToCancel.forEach { it.cancel() }
        scope.launch {
            jobsToCancel.forEach { job -> runCatching { job.cancelAndJoin() } }
            val all = dao.getAllDownloads()
            all.forEach { deleteFilesFor(it) }
            all.forEach { cleanUpEmptyFolderFor(it) }
            dao.deleteAllDownloads()
            audioDir.deleteRecursively()
            audioDir.mkdirs()
            artworkDir.listFiles()?.forEach { runCatching { it.delete() } }
            stagingDir.listFiles()?.forEach { runCatching { it.delete() } }
            pruneUnusedPermissions()
        }
    }

    private fun cleanUpEmptyFolderFor(entry: DownloadEntity) {
        LocalAudioStorage.deleteEmptyAppSubfolder(entry.localAudioPath, audioDir)
        if (entry.collectionTitle.isNotBlank() && latestDownloadTreeUri.isNotBlank() &&
            LocalAudioStorage.isContentUri(entry.localAudioPath)
        ) {
            val folderName = AudioFormatHelper.sanitizeFolderName(
                entry.collectionTitle,
                entry.collectionId.ifBlank { "Collection" }
            )
            LocalAudioStorage.deleteEmptySafSubfolder(appContext, latestDownloadTreeUri, folderName)
        }
    }

    /**
     * Reconciles Room download rows with actual files/SAF documents on disk.
     * Orphaned QUEUED/DOWNLOADING rows are normalized to PAUSED strictly once per cold app process start
     * so Activity recreation or pull-to-refresh never disrupts active transfers.
     */
    suspend fun validateDownloadsOnDisk() {
        val runColdStartOrphanSweep = orphanSweepDone.compareAndSet(false, true)
        val all = dao.getAllDownloads()
        all.forEach { entry ->
            if (entry.status == DownloadStatus.COMPLETED.name) {
                if (entry.localAudioPath.isBlank() || !LocalAudioStorage.exists(appContext, entry.localAudioPath)) {
                    dao.deleteDownload(entry.trackId)
                }
            } else if (runColdStartOrphanSweep &&
                (entry.status == DownloadStatus.QUEUED.name ||
                    entry.status == DownloadStatus.DOWNLOADING.name) &&
                activeJobs[entry.trackId]?.isActive != true
            ) {
                dao.updateDownloadProgress(entry.trackId, DownloadStatus.PAUSED.name, 0)
            }
        }
        if (runColdStartOrphanSweep && activeJobs.isEmpty()) {
            runCatching {
                stagingDir.listFiles()?.forEach { runCatching { it.delete() } }
            }
        }
        pruneUnusedPermissions()
    }

    private fun deleteFilesFor(entry: DownloadEntity) {
        if (entry.localAudioPath.isNotBlank()) {
            LocalAudioStorage.delete(appContext, entry.localAudioPath)
        }
        if (entry.localArtworkPath.isNotBlank()) {
            LocalAudioStorage.delete(appContext, entry.localArtworkPath)
        }
    }

    private fun sanitizeId(raw: String): String =
        AudioFormatHelper.sanitizeId(raw)

    private fun startForegroundServiceSafe() {
        runCatching {
            val intent = Intent(appContext, CadenceDownloadService::class.java)
            ContextCompat.startForegroundService(appContext, intent)
        }
    }

    private fun stopForegroundServiceSafe() {
        runCatching {
            appContext.stopService(Intent(appContext, CadenceDownloadService::class.java))
        }
    }

    fun release() {
        activeJobs.values.forEach { it.cancel() }
        activeJobs.clear()
        scope.cancel()
    }
}
