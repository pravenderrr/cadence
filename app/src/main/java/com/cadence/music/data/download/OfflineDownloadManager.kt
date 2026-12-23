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
import com.cadence.music.data.model.DownloadStatus
import com.cadence.music.data.model.Track
import com.cadence.music.data.network.LyricsRepository
import com.cadence.music.data.network.NewPipeMusicRepository
import com.cadence.music.player.CadenceDownloadService
import com.cadence.music.util.ArtworkUrlHelper
import com.cadence.music.util.AudioFormatHelper
import com.cadence.music.util.LocalAudioStorage
import com.cadence.music.util.NetworkMonitor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class DownloadNotificationSnapshot(
    val activeCount: Int = 0,
    val currentTitle: String = "",
    val progressPercent: Int = 0,
    val isIndeterminate: Boolean = false
)

/**
 * Reliable offline download manager backed by Room + app-private permanent storage
 * (`filesDir/offline_downloads/{trackId}.{ext}` and `filesDir/offline_artwork/{trackId}.jpg`).
 *
 * Completely separate from Media3's LRU streaming cache so expiring YouTube URLs and
 * cache eviction never affect saved offline songs.
 */
class OfflineDownloadManager(
    context: Context,
    private val dao: CadenceDao,
    private val musicRepository: NewPipeMusicRepository,
    private val lyricsRepository: LyricsRepository,
    private val okHttpClient: OkHttpClient,
    private val preferencesManager: PreferencesManager,
    private val networkMonitor: NetworkMonitor
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val semaphore = Semaphore(AppConfig.MAX_CONCURRENT_DOWNLOADS)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val activeCount = AtomicInteger(0)

    private val audioDir: File by lazy {
        File(appContext.filesDir, AppConfig.OFFLINE_DOWNLOADS_DIR_NAME).apply { mkdirs() }
    }
    private val artworkDir: File by lazy {
        File(appContext.filesDir, AppConfig.OFFLINE_ARTWORK_DIR_NAME).apply { mkdirs() }
    }

    private val _notificationState = MutableStateFlow(DownloadNotificationSnapshot())
    val notificationState: StateFlow<DownloadNotificationSnapshot> = _notificationState.asStateFlow()

    private val _messageEvent = MutableStateFlow<String?>(null)
    val messageEvent: StateFlow<String?> = _messageEvent.asStateFlow()

    @Volatile
    private var latestWifiOnly: Boolean = AppConfig.DEFAULT_WIFI_ONLY_DOWNLOADS

    @Volatile
    private var latestDownloadQuality = com.cadence.music.data.model.AudioQualityPreset.fromKey(
        AppConfig.DEFAULT_DOWNLOAD_QUALITY_KEY
    )

    @Volatile
    private var latestDownloadTreeUri: String = ""

    init {
        scope.launch {
            preferencesManager.preferences.collect { prefs ->
                latestWifiOnly = prefs.wifiOnlyDownloads
                latestDownloadQuality = prefs.downloadQuality
                latestDownloadTreeUri = prefs.downloadTreeUri
            }
        }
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
        if (latestWifiOnly && !networkMonitor.isWifiOrUnmetered.value) {
            _messageEvent.value = "Wi-Fi only downloads is enabled in Settings."
            return
        }
        scope.launch {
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
        if (latestWifiOnly && !networkMonitor.isWifiOrUnmetered.value) {
            _messageEvent.value = "Wi-Fi only downloads is enabled in Settings."
            return
        }
        scope.launch {
            var queuedAny = false
            tracks.distinctBy { it.id }.forEach { track ->
                val existing = dao.getDownloadById(track.id)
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
        if (activeJobs[track.id]?.isActive == true) return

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
        dao.upsertDownload(entity)

        val count = activeCount.incrementAndGet()
        _notificationState.value = DownloadNotificationSnapshot(
            activeCount = count,
            currentTitle = track.title,
            progressPercent = 0,
            isIndeterminate = true
        )
        startForegroundServiceSafe()

        val job = scope.launch {
            try {
                semaphore.withPermit {
                    performDownload(track, entity)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                dao.updateDownloadProgress(track.id, DownloadStatus.FAILED.name, 0)
            } finally {
                activeJobs.remove(track.id)
                val remaining = activeCount.decrementAndGet().coerceAtLeast(0)
                if (remaining == 0) {
                    _notificationState.value = DownloadNotificationSnapshot(activeCount = 0)
                    stopForegroundServiceSafe()
                } else {
                    _notificationState.value = _notificationState.value.copy(activeCount = remaining)
                }
            }
        }
        activeJobs[track.id] = job
    }

    private suspend fun performDownload(track: Track, seed: DownloadEntity) {
        if (latestWifiOnly && !networkMonitor.isWifiOrUnmetered.value) {
            dao.updateDownloadProgress(track.id, DownloadStatus.FAILED.name, 0)
            _messageEvent.value = "Paused: waiting for Wi-Fi connection."
            return
        }

        dao.updateDownloadProgress(track.id, DownloadStatus.DOWNLOADING.name, 0)
        _notificationState.value = DownloadNotificationSnapshot(
            activeCount = activeCount.get().coerceAtLeast(1),
            currentTitle = track.title,
            progressPercent = 0,
            isIndeterminate = true
        )

        val preset = latestDownloadQuality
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
        val safeId = track.id.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val baseDisplayName = AudioFormatHelper.sanitizeFileBaseName(track.title, track.artist, safeId)
        val formatLabel = AudioFormatHelper.formatQualityBadge(
            stream.codecLabel,
            stream.bitrateKbps,
            stream.mimeType
        )

        val request = Request.Builder()
            .url(stream.audioUrl)
            .header("User-Agent", AppConfig.USER_AGENT)
            .header("Accept-Language", AppConfig.ACCEPT_LANGUAGE)
            .header("Cookie", AppConfig.YOUTUBE_CONSENT_COOKIE)
            .get()
            .build()

        // Try custom SAF folder first if configured & writable; otherwise fall back safely to app storage.
        val configuredTree = latestDownloadTreeUri
        var safDoc: DocumentFile? = null
        if (configuredTree.isNotBlank()) {
            safDoc = createSafAudioDocument(configuredTree, containerMime, baseDisplayName, safeId)
            if (safDoc == null) {
                _messageEvent.value = "Selected download folder unavailable. Saving to App Storage instead."
            }
        }

        var savedLocationPath = ""
        var savedFileSizeBytes = 0L
        var lastReportedProgress = -1
        var bytesWritten = 0L

        if (safDoc != null) {
            val writeOk = runCatching {
                okHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use false
                    val body = response.body ?: return@use false
                    val totalBytes = body.contentLength()
                    val out = appContext.contentResolver.openOutputStream(safDoc.uri, "w") ?: return@use false
                    body.byteStream().use { input ->
                        out.use { output ->
                            val buffer = ByteArray(AppConfig.DOWNLOAD_BUFFER_BYTES)
                            while (true) {
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                bytesWritten += read
                                if (totalBytes > 0L) {
                                    val pct = ((bytesWritten * 100L) / totalBytes).toInt().coerceIn(0, 99)
                                    if (pct - lastReportedProgress >= AppConfig.DOWNLOAD_PROGRESS_MIN_STEP) {
                                        lastReportedProgress = pct
                                        dao.updateDownloadProgress(track.id, DownloadStatus.DOWNLOADING.name, pct)
                                        _notificationState.value = DownloadNotificationSnapshot(
                                            activeCount = activeCount.get().coerceAtLeast(1),
                                            currentTitle = track.title,
                                            progressPercent = pct,
                                            isIndeterminate = false
                                        )
                                    }
                                }
                            }
                            output.flush()
                        }
                    }
                    true
                }
            }.getOrDefault(false)

            if (!writeOk || bytesWritten <= 0L) {
                runCatching { safDoc.delete() }
                dao.updateDownloadProgress(track.id, DownloadStatus.FAILED.name, 0)
                return
            }

            savedLocationPath = safDoc.uri.toString()
            savedFileSizeBytes = LocalAudioStorage.fileSizeBytes(appContext, savedLocationPath)
                .takeIf { it > 0L } ?: bytesWritten
        } else {
            val targetFile = File(audioDir, "$safeId.$ext")
            val tempFile = File(audioDir, "$safeId.$ext.tmp")
            if (tempFile.exists()) tempFile.delete()

            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    dao.updateDownloadProgress(track.id, DownloadStatus.FAILED.name, 0)
                    return
                }
                val body = response.body ?: run {
                    dao.updateDownloadProgress(track.id, DownloadStatus.FAILED.name, 0)
                    return
                }
                val totalBytes = body.contentLength()
                body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buffer = ByteArray(AppConfig.DOWNLOAD_BUFFER_BYTES)
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            bytesWritten += read
                            if (totalBytes > 0L) {
                                val pct = ((bytesWritten * 100L) / totalBytes).toInt().coerceIn(0, 99)
                                if (pct - lastReportedProgress >= AppConfig.DOWNLOAD_PROGRESS_MIN_STEP) {
                                    lastReportedProgress = pct
                                    dao.updateDownloadProgress(track.id, DownloadStatus.DOWNLOADING.name, pct)
                                    _notificationState.value = DownloadNotificationSnapshot(
                                        activeCount = activeCount.get().coerceAtLeast(1),
                                        currentTitle = track.title,
                                        progressPercent = pct,
                                        isIndeterminate = false
                                    )
                                }
                            }
                        }
                        output.flush()
                    }
                }
            }

            if (bytesWritten <= 0L) {
                tempFile.delete()
                dao.updateDownloadProgress(track.id, DownloadStatus.FAILED.name, 0)
                return
            }

            if (targetFile.exists()) targetFile.delete()
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }

            savedLocationPath = targetFile.absolutePath
            savedFileSizeBytes = targetFile.length().takeIf { it > 0L } ?: bytesWritten
        }

        // Cache album art locally for fast offline display & MediaSession artwork.
        val artworkUrl = ArtworkUrlHelper.upgradeToHighRes(
            stream.artworkUrl.ifBlank { track.artworkUrl }
        )
        val localArtPath = saveArtworkLocally(safeId, artworkUrl)

        // Pre-fetch LRCLIB lyrics so offline playback includes synced lyrics.
        runCatching { lyricsRepository.getLyrics(track) }

        dao.upsertDownload(
            seed.copy(
                artworkUrl = artworkUrl,
                durationMs = if (stream.durationMs > 0L) stream.durationMs else seed.durationMs,
                localAudioPath = savedLocationPath,
                localArtworkPath = localArtPath,
                formatLabel = formatLabel,
                bitrateKbps = stream.bitrateKbps,
                fileSizeBytes = savedFileSizeBytes,
                status = DownloadStatus.COMPLETED.name,
                progress = 100,
                downloadedAt = System.currentTimeMillis()
            )
        )
    }

    /**
     * Creates a flat SAF document using the container MIME type and clean base filename
     * (NO duplicate extension). Appends a short trackId suffix only on name collisions.
     */
    private fun createSafAudioDocument(
        treeUriString: String,
        containerMime: String,
        baseDisplayName: String,
        safeId: String
    ): DocumentFile? {
        return runCatching {
            val tree = DocumentFile.fromTreeUri(appContext, Uri.parse(treeUriString))
                ?: return@runCatching null
            if (!tree.exists() || !tree.canWrite()) return@runCatching null

            val existingBaseNames = tree.listFiles()
                .mapNotNull { doc ->
                    doc.name?.substringBeforeLast('.')?.lowercase()
                }
                .toSet()
            val uniqueBase = if (baseDisplayName.lowercase() in existingBaseNames) {
                "${baseDisplayName.take(70)} (${safeId.take(6)})"
            } else {
                baseDisplayName
            }
            tree.createFile(containerMime, uniqueBase)
        }.getOrNull()
    }

    private fun saveArtworkLocally(safeId: String, url: String): String {
        if (url.isBlank()) return ""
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
                val bytes = res.body?.bytes() ?: return@use ""
                if (bytes.isEmpty()) return@use ""
                FileOutputStream(tempFile).use { it.write(bytes) }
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
        activeJobs.remove(trackId)?.cancel()
        scope.launch {
            val existing = dao.getDownloadById(trackId)
            if (existing != null && existing.status != DownloadStatus.COMPLETED.name) {
                deleteFilesFor(existing)
                dao.deleteDownload(trackId)
            }
        }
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
        activeJobs.remove(trackId)?.cancel()
        scope.launch {
            dao.getDownloadById(trackId)?.let { deleteFilesFor(it) }
            dao.deleteDownload(trackId)
            pruneUnusedPermissions()
        }
    }

    fun deleteCollectionDownloads(collectionId: String) {
        scope.launch {
            val items = dao.getDownloadsByCollection(collectionId)
            items.forEach { entry ->
                activeJobs.remove(entry.trackId)?.cancel()
                deleteFilesFor(entry)
            }
            dao.deleteDownloadsByCollection(collectionId)
            pruneUnusedPermissions()
        }
    }

    fun deleteAllDownloads() {
        activeJobs.values.forEach { it.cancel() }
        activeJobs.clear()
        scope.launch {
            dao.getAllDownloads().forEach { deleteFilesFor(it) }
            dao.deleteAllDownloads()
            audioDir.listFiles()?.forEach { runCatching { it.delete() } }
            artworkDir.listFiles()?.forEach { runCatching { it.delete() } }
            pruneUnusedPermissions()
        }
    }

    /**
     * Reconciles Room download rows with actual files/SAF documents on disk.
     */
    suspend fun validateDownloadsOnDisk() {
        val all = dao.getAllDownloads()
        all.forEach { entry ->
            if (entry.status == DownloadStatus.COMPLETED.name) {
                if (entry.localAudioPath.isBlank() || !LocalAudioStorage.exists(appContext, entry.localAudioPath)) {
                    dao.deleteDownload(entry.trackId)
                }
            } else if ((entry.status == DownloadStatus.QUEUED.name ||
                    entry.status == DownloadStatus.DOWNLOADING.name) &&
                activeJobs[entry.trackId]?.isActive != true
            ) {
                dao.updateDownloadProgress(entry.trackId, DownloadStatus.FAILED.name, 0)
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
