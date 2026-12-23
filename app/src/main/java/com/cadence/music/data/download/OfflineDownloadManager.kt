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
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class DownloadNotificationSnapshot(
    val activeCount: Int = 0,
    val currentTitle: String = "",
    val progressPercent: Int = 0,
    val isIndeterminate: Boolean = false
)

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
    private val stagingDir: File by lazy {
        File(appContext.cacheDir, "download_staging").apply { mkdirs() }
    }

    private val _notificationState = MutableStateFlow(DownloadNotificationSnapshot())
    val notificationState: StateFlow<DownloadNotificationSnapshot> = _notificationState.asStateFlow()

    private val _migrationState = MutableStateFlow(DownloadMigrationState())
    val migrationState: StateFlow<DownloadMigrationState> = _migrationState.asStateFlow()

    private val _messageEvent = MutableStateFlow<String?>(null)
    val messageEvent: StateFlow<String?> = _messageEvent.asStateFlow()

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

        // 1. Stage audio bytes inside app cacheDir so we can cleanly embed MP4 tags before writing out.
        val rawStageFile = File(stagingDir, "${safeId}_raw.$ext")
        val taggedStageFile = File(stagingDir, "${safeId}_tagged.$ext")
        if (rawStageFile.exists()) rawStageFile.delete()
        if (taggedStageFile.exists()) taggedStageFile.delete()

        val request = Request.Builder()
            .url(stream.audioUrl)
            .header("User-Agent", AppConfig.USER_AGENT)
            .header("Accept-Language", AppConfig.ACCEPT_LANGUAGE)
            .header("Cookie", AppConfig.YOUTUBE_CONSENT_COOKIE)
            .get()
            .build()

        var bytesWritten = 0L
        var lastReportedProgress = -1
        val downloadOk = runCatching {
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use false
                val body = response.body ?: return@use false
                val totalBytes = body.contentLength()
                body.byteStream().use { input ->
                    FileOutputStream(rawStageFile).use { output ->
                        val buffer = ByteArray(AppConfig.DOWNLOAD_BUFFER_BYTES)
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            bytesWritten += read
                            if (totalBytes > 0L) {
                                val pct = ((bytesWritten * 100L) / totalBytes).toInt().coerceIn(0, 96)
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
                bytesWritten > 0L
            }
        }.getOrDefault(false)

        if (!downloadOk) {
            rawStageFile.delete()
            taggedStageFile.delete()
            dao.updateDownloadProgress(track.id, DownloadStatus.FAILED.name, 0)
            return
        }

        // 2. Cache high-res album art locally FIRST (fast offline UI + Media3 notification art + MP4 covr).
        val artworkUrl = ArtworkUrlHelper.upgradeToHighRes(
            stream.artworkUrl.ifBlank { track.artworkUrl }
        )
        val localArtPath = saveArtworkLocally(safeId, artworkUrl)

        // 3. Embed spec-compliant ISO MP4 metadata + JPEG cover art on M4A files (strict runCatching fallback).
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

        // 4. Write staged file to active SAF folder (with guaranteed .ext & subfolder) or app-private storage.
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

        finalSourceFile.delete()
        rawStageFile.delete()
        taggedStageFile.delete()

        if (written == null) {
            dao.updateDownloadProgress(track.id, DownloadStatus.FAILED.name, 0)
            return
        }

        // 5. Pre-fetch LRCLIB lyrics so offline playback includes synced lyrics.
        runCatching { lyricsRepository.getLyrics(track) }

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
                    FileInputStream(sourceFile).use { input ->
                        out.use { output ->
                            input.copyTo(output, bufferSize = AppConfig.DOWNLOAD_BUFFER_BYTES)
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

        // App-private permanent storage fallback (root for singles, named subfolder for collections)
        return runCatching {
            val targetDir = if (subfolderName.isNotBlank()) {
                File(audioDir, subfolderName).apply { mkdirs() }
            } else {
                audioDir
            }
            var targetFile = File(targetDir, "$baseDisplayName.$ext")
            if (targetFile.exists()) {
                // Avoid colliding different tracks with the same title/artist
                val disambiguated = "${baseDisplayName.take(70)} (${safeId.take(6)}).$ext"
                targetFile = File(targetDir, disambiguated)
            }
            val tempFile = File(targetDir, "${safeId}.$ext.tmp")
            if (tempFile.exists()) tempFile.delete()
            sourceFile.copyTo(tempFile, overwrite = true)
            if (targetFile.exists()) targetFile.delete()
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }
            val size = targetFile.length().takeIf { it > 0L } ?: sourceFile.length()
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
            dao.getDownloadById(trackId)?.let { entry ->
                deleteFilesFor(entry)
                cleanUpEmptyFolderFor(entry)
            }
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
            // Delete empty collection subfolder in both app storage and SAF if applicable
            items.forEach { cleanUpEmptyFolderFor(it) }
            pruneUnusedPermissions()
        }
    }

    fun deleteAllDownloads() {
        activeJobs.values.forEach { it.cancel() }
        activeJobs.clear()
        scope.launch {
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

    private fun sanitizeId(raw: String): String =
        raw.replace(Regex("[^A-Za-z0-9_-]"), "_")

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
