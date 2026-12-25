package com.cadence.music.data.download

import android.os.StatFs
import android.os.SystemClock
import com.cadence.music.config.AppConfig
import com.cadence.music.data.model.ExtractedStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicLongArray
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.ceil

data class TransferProgress(
    val downloadedBytes: Long,
    val totalBytes: Long,
    val speedBytesPerSec: Long
)

data class DownloadTransferResult(
    val success: Boolean,
    val mode: String, // "parallel" | "single"
    val protocol: String,
    val totalBytes: Long,
    val elapsedMs: Long,
    val chunkRetries: Int,
    val httpStatus: Int,
    val lowStorage: Boolean = false,
    val errorMessage: String? = null
)

/**
 * Audio-tuned parallel byte-range downloader writing strictly into local `cacheDir` staging files.
 *
 * Guarantees:
 * - Parses total stream size from HTTP 206 `Content-Range` (`bytes start-end/total`), never chunk Content-Length.
 * - Independent `RandomAccessFile` / `FileChannel` per chunk worker (no shared seek pointer).
 * - Per-chunk `AtomicLongArray` counters so retries reset only that chunk and never exceed 100%.
 * - Confirms exact `expectedChunkSize` bytes read per chunk (early EOF treated as retryable failure).
 * - Verifies `itag`, `mimeType`, AND exact `totalBytes` on HTTP 403 stream re-extraction before resuming.
 * - Checks available storage (~2x staging/copy overhead) before `setLength` pre-allocation.
 * - Falls back cleanly to a single `128 KB` buffered stream if ranges are unsupported or stream <= 1 MB.
 */
class ParallelRangeDownloader(
    private val client: OkHttpClient,
    private val globalChunkSemaphore: Semaphore
) {
    private val contentRangeRegex = Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""", RegexOption.IGNORE_CASE)

    private data class ContentRangeInfo(
        val start: Long,
        val end: Long,
        val total: Long?
    )

    private data class ProbeResult(
        val supportsParallel: Boolean,
        val totalBytes: Long,
        val httpStatus: Int,
        val protocol: String
    )

    private class Http403Exception : IOException("HTTP 403 stream URL expired")
    private class LowStorageException(message: String) : IOException(message)

    suspend fun download(
        initialStream: ExtractedStream,
        destFile: File,
        onRefreshStream: suspend () -> ExtractedStream?,
        onProgress: (TransferProgress) -> Unit
    ): DownloadTransferResult = withContext(Dispatchers.IO) {
        val startMs = SystemClock.elapsedRealtime()
        var currentStream = initialStream
        val chunkRetries = AtomicInteger(0)
        var lastStatus = 0
        var protocol = "unknown"
        var hasRefreshed403 = false

        try {
            // Probe byte-range support and real total size (bytes=0-0)
            var probe = probeRange(currentStream.audioUrl)
            lastStatus = probe.httpStatus
            protocol = probe.protocol

            if (probe.httpStatus == 403 && !hasRefreshed403) {
                hasRefreshed403 = true
                val refreshed = onRefreshStream()
                if (refreshed != null) {
                    currentStream = refreshed
                    probe = probeRange(currentStream.audioUrl)
                    lastStatus = probe.httpStatus
                    protocol = probe.protocol
                }
            }

            if (probe.totalBytes > 0L) {
                ensureSufficientSpace(destFile.parentFile ?: destFile, probe.totalBytes * 2L)
            }

            if (probe.supportsParallel && probe.totalBytes > AppConfig.DOWNLOAD_PARALLEL_THRESHOLD_BYTES) {
                val parallelResult = runParallelDownload(
                    initialStream = currentStream,
                    originalTotalBytes = probe.totalBytes,
                    destFile = destFile,
                    chunkRetries = chunkRetries,
                    hasRefreshed403Init = hasRefreshed403,
                    onRefreshStream = onRefreshStream,
                    onProgress = onProgress,
                    startMs = startMs,
                    initialProtocol = protocol
                )
                if (parallelResult != null) return@withContext parallelResult
            }

            // Fallback: single streamed download with 128 KB buffer
            return@withContext runSingleStreamDownload(
                initialStream = currentStream,
                destFile = destFile,
                chunkRetries = chunkRetries,
                hasRefreshed403Init = hasRefreshed403,
                onRefreshStream = onRefreshStream,
                onProgress = onProgress,
                startMs = startMs
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (lse: LowStorageException) {
            runCatching { if (destFile.exists()) destFile.delete() }
            return@withContext DownloadTransferResult(
                success = false,
                mode = "none",
                protocol = protocol,
                totalBytes = 0L,
                elapsedMs = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L),
                chunkRetries = chunkRetries.get(),
                httpStatus = lastStatus,
                lowStorage = true,
                errorMessage = lse.message ?: "Not enough storage space."
            )
        } catch (e: Exception) {
            runCatching { if (destFile.exists()) destFile.delete() }
            return@withContext DownloadTransferResult(
                success = false,
                mode = "single",
                protocol = protocol,
                totalBytes = 0L,
                elapsedMs = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L),
                chunkRetries = chunkRetries.get(),
                httpStatus = lastStatus,
                errorMessage = e.localizedMessage
            )
        }
    }

    private fun probeRange(url: String): ProbeResult {
        val req = Request.Builder()
            .url(url)
            .header("Accept-Encoding", "identity")
            .header("Range", "bytes=0-0")
            .get()
            .build()
        return runCatching {
            client.newCall(req).execute().use { res ->
                val proto = res.protocol.toString()
                if (res.code == 206) {
                    val cr = parseContentRange(res.header("Content-Range"))
                    if (cr != null && cr.start == 0L && cr.total != null && cr.total > 0L) {
                        ProbeResult(true, cr.total, 206, proto)
                    } else {
                        ProbeResult(false, cr?.total ?: -1L, 206, proto)
                    }
                } else {
                    val len = res.header("Content-Length")?.toLongOrNull() ?: -1L
                    ProbeResult(false, len, res.code, proto)
                }
            }
        }.getOrDefault(ProbeResult(false, -1L, 0, "unknown"))
    }

    private suspend fun runParallelDownload(
        initialStream: ExtractedStream,
        originalTotalBytes: Long,
        destFile: File,
        chunkRetries: AtomicInteger,
        hasRefreshed403Init: Boolean,
        onRefreshStream: suspend () -> ExtractedStream?,
        onProgress: (TransferProgress) -> Unit,
        startMs: Long,
        initialProtocol: String
    ): DownloadTransferResult? {
        val chunkSize = AppConfig.DOWNLOAD_CHUNK_BYTES
        val chunkCount = ceil(originalTotalBytes.toDouble() / chunkSize.toDouble()).toInt().coerceAtLeast(1)
        val streamRef = AtomicReference(initialStream)
        val refreshMutex = Mutex()
        val hasRefreshed403 = AtomicBoolean(hasRefreshed403Init)
        val refreshFailed = AtomicBoolean(false)
        val streamVersion = AtomicInteger(0)
        val restartFromZero = AtomicBoolean(false)
        val mismatchRefreshedStream = AtomicReference<ExtractedStream?>(null)
        val lastStatus = AtomicInteger(206)
        val protocolRef = AtomicReference(initialProtocol)
        val chunkProgress = AtomicLongArray(chunkCount)
        val fallbackNeeded = AtomicBoolean(false)

        // Pre-allocate exact file size inside cacheDir staging file (space already verified in download()).
        RandomAccessFile(destFile, "rw").use { raf ->
            raf.setLength(originalTotalBytes)
        }

        val perTrackSemaphore = Semaphore(AppConfig.MAX_DOWNLOAD_CHUNKS_PER_TRACK)
        val speedAnchorTime = AtomicLong(startMs)
        val speedAnchorBytes = AtomicLong(0L)
        val currentSpeed = AtomicLong(0L)

        fun reportAggregatedProgress() {
            var sum = 0L
            for (i in 0 until chunkCount) {
                sum += chunkProgress.get(i)
            }
            val now = SystemClock.elapsedRealtime()
            val anchorTime = speedAnchorTime.get()
            val dt = now - anchorTime
            if (dt >= 250L && speedAnchorTime.compareAndSet(anchorTime, now)) {
                val prevBytes = speedAnchorBytes.getAndSet(sum)
                val deltaBytes = (sum - prevBytes).coerceAtLeast(0L)
                val instant = (deltaBytes * 1000L) / dt
                val prev = currentSpeed.get()
                val smoothed = if (prev <= 0L) instant else ((prev * 6L) + (instant * 4L)) / 10L
                currentSpeed.set(smoothed)
            }
            onProgress(
                TransferProgress(
                    downloadedBytes = sum.coerceIn(0L, originalTotalBytes),
                    totalBytes = originalTotalBytes,
                    speedBytesPerSec = currentSpeed.get()
                )
            )
        }

        val results = coroutineScope {
            (0 until chunkCount).map { chunkIdx ->
                async(Dispatchers.IO) {
                    val rangeStart = chunkIdx * chunkSize
                    val rangeEnd = minOf(originalTotalBytes - 1L, rangeStart + chunkSize - 1L)
                    val expectedLen = (rangeEnd - rangeStart + 1L)

                    perTrackSemaphore.withPermit {
                        globalChunkSemaphore.withPermit {
                            if (fallbackNeeded.get() || restartFromZero.get()) return@withPermit false

                            var attempt = 0
                            while (attempt <= AppConfig.DOWNLOAD_MAX_RETRIES) {
                                // Reset ONLY this chunk's counter on retry so progress never exceeds 100%
                                chunkProgress.set(chunkIdx, 0L)
                                val seenVersion = streamVersion.get()
                                val url = streamRef.get().audioUrl
                                val outcome = try {
                                    fetchChunk(
                                        url = url,
                                        destFile = destFile,
                                        rangeStart = rangeStart,
                                        rangeEnd = rangeEnd,
                                        expectedLen = expectedLen,
                                        expectedTotalBytes = originalTotalBytes,
                                        chunkIdx = chunkIdx,
                                        chunkProgress = chunkProgress,
                                        protocolRef = protocolRef,
                                        lastStatus = lastStatus,
                                        onProgress = ::reportAggregatedProgress
                                    )
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (_: Http403Exception) {
                                    val canRetry = refreshMutex.withLock {
                                        if (restartFromZero.get()) return@withLock false
                                        if (streamVersion.get() > seenVersion) return@withLock true
                                        if (refreshFailed.get() || hasRefreshed403.get()) return@withLock false
                                        hasRefreshed403.set(true)
                                        val refreshed = onRefreshStream()
                                        if (refreshed == null) {
                                            refreshFailed.set(true)
                                            return@withLock false
                                        }
                                        val refreshedProbe = probeRange(refreshed.audioUrl)
                                        val matchesIdentity =
                                            refreshed.itag == initialStream.itag &&
                                                refreshed.mimeType.equals(initialStream.mimeType, ignoreCase = true) &&
                                                refreshedProbe.totalBytes == originalTotalBytes
                                        if (matchesIdentity) {
                                            streamRef.set(refreshed)
                                            streamVersion.incrementAndGet()
                                            chunkRetries.incrementAndGet()
                                            true
                                        } else {
                                            // Stream metadata/size changed -> cache fresh stream & restart from 0
                                            mismatchRefreshedStream.set(refreshed)
                                            restartFromZero.set(true)
                                            false
                                        }
                                    }
                                    if (canRetry) {
                                        attempt++
                                        continue
                                    } else {
                                        return@withPermit false
                                    }
                                } catch (_: RangeMismatchException) {
                                    fallbackNeeded.set(true)
                                    return@withPermit false
                                } catch (io: IOException) {
                                    if (isNoSpaceError(io)) throw LowStorageException("Not enough storage space.")
                                    false
                                }

                                if (outcome) return@withPermit true
                                if (fallbackNeeded.get() || restartFromZero.get()) return@withPermit false
                                attempt++
                                chunkRetries.incrementAndGet()
                                if (attempt <= AppConfig.DOWNLOAD_MAX_RETRIES) {
                                    delay(backoffMs(attempt))
                                }
                            }
                            false
                        }
                    }
                }
            }.awaitAll()
        }

        if (restartFromZero.get()) {
            // Re-extract stream identity changed after 403 -> reuse cached refreshed stream & restart cleanly from byte 0
            runCatching { if (destFile.exists()) destFile.delete() }
            val fresh = mismatchRefreshedStream.get() ?: onRefreshStream() ?: return DownloadTransferResult(
                success = false,
                mode = "parallel",
                protocol = protocolRef.get(),
                totalBytes = 0L,
                elapsedMs = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L),
                chunkRetries = chunkRetries.get(),
                httpStatus = lastStatus.get(),
                errorMessage = "Stream expired during download."
            )
            return runSingleStreamDownload(
                initialStream = fresh,
                destFile = destFile,
                chunkRetries = chunkRetries,
                hasRefreshed403Init = true,
                onRefreshStream = onRefreshStream,
                onProgress = onProgress,
                startMs = startMs
            )
        }

        if (fallbackNeeded.get()) {
            runCatching { if (destFile.exists()) destFile.delete() }
            return null // Signal caller to fall back cleanly to single-stream download
        }

        val allOk = results.all { it }
        val finalSize = if (destFile.exists()) destFile.length() else 0L
        val elapsed = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L)
        if (!allOk || finalSize != originalTotalBytes) {
            return DownloadTransferResult(
                success = false,
                mode = "parallel",
                protocol = protocolRef.get(),
                totalBytes = finalSize,
                elapsedMs = elapsed,
                chunkRetries = chunkRetries.get(),
                httpStatus = lastStatus.get(),
                errorMessage = "Incomplete chunk download."
            )
        }

        onProgress(TransferProgress(originalTotalBytes, originalTotalBytes, (originalTotalBytes * 1000L) / elapsed))
        return DownloadTransferResult(
            success = true,
            mode = "parallel",
            protocol = protocolRef.get(),
            totalBytes = originalTotalBytes,
            elapsedMs = elapsed,
            chunkRetries = chunkRetries.get(),
            httpStatus = lastStatus.get()
        )
    }

    private class RangeMismatchException : IOException("Content-Range mismatch")

    private suspend fun fetchChunk(
        url: String,
        destFile: File,
        rangeStart: Long,
        rangeEnd: Long,
        expectedLen: Long,
        expectedTotalBytes: Long,
        chunkIdx: Int,
        chunkProgress: AtomicLongArray,
        protocolRef: AtomicReference<String>,
        lastStatus: AtomicInteger,
        onProgress: () -> Unit
    ): Boolean = coroutineScope {
        val req = Request.Builder()
            .url(url)
            .header("Accept-Encoding", "identity")
            .header("Range", "bytes=$rangeStart-$rangeEnd")
            .get()
            .build()

        val call = client.newCall(req)
        val lastProgressMs = AtomicLong(SystemClock.elapsedRealtime())
        val cancelHandle = coroutineContext[Job]?.invokeOnCompletion { cause ->
            if (cause != null) runCatching { call.cancel() }
        }
        val watchdog = launch(Dispatchers.IO) {
            while (isActive) {
                delay(1_000L)
                if (SystemClock.elapsedRealtime() - lastProgressMs.get() >= AppConfig.DOWNLOAD_STALL_WINDOW_MS) {
                    runCatching { call.cancel() }
                    break
                }
            }
        }

        try {
            call.execute().use { res ->
                lastProgressMs.set(SystemClock.elapsedRealtime())
                lastStatus.set(res.code)
                protocolRef.set(res.protocol.toString())
                if (res.code == 403) throw Http403Exception()
                if (res.code == 200 || res.code == 416) throw RangeMismatchException()
                if (res.code != 206) return@use false // 429 / 5xx / transient -> retry just this chunk

                val cr = parseContentRange(res.header("Content-Range"))
                    ?: throw RangeMismatchException()
                if (cr.start != rangeStart || (cr.total != null && cr.total != expectedTotalBytes)) {
                    throw RangeMismatchException()
                }

                val body = res.body ?: return@use false
                val buffer = ByteArray(64 * 1024)
                val byteBuf = ByteBuffer.wrap(buffer)
                var bytesReadTotal = 0L
                var windowStart = SystemClock.elapsedRealtime()
                var windowBytes = 0L

                // Independent RandomAccessFile / FileChannel handle per worker (safe concurrent offsets)
                RandomAccessFile(destFile, "rw").use { raf ->
                    raf.channel.use { channel ->
                        var writeOffset = rangeStart
                        body.byteStream().use { input ->
                            while (bytesReadTotal < expectedLen) {
                                val toRead = minOf(buffer.size.toLong(), expectedLen - bytesReadTotal).toInt()
                                val read = input.read(buffer, 0, toRead)
                                if (read == -1) {
                                    // Early EOF before expectedChunkSize -> retryable chunk failure
                                    return@use false
                                }
                                byteBuf.position(0)
                                byteBuf.limit(read)
                                while (byteBuf.hasRemaining()) {
                                    val written = channel.write(byteBuf, writeOffset)
                                    writeOffset += written
                                }
                                bytesReadTotal += read
                                windowBytes += read
                                val now = SystemClock.elapsedRealtime()
                                lastProgressMs.set(now)
                                chunkProgress.set(chunkIdx, bytesReadTotal)
                                onProgress()

                                val winMs = now - windowStart
                                if (winMs >= AppConfig.DOWNLOAD_STALL_WINDOW_MS) {
                                    val bps = (windowBytes * 1000L) / winMs
                                    if (bps < AppConfig.DOWNLOAD_STALL_BYTES_PER_SEC) {
                                        // Stalled socket -> retry chunk
                                        return@use false
                                    }
                                    windowStart = now
                                    windowBytes = 0L
                                }
                            }
                        }
                    }
                }
                bytesReadTotal == expectedLen
            }
        } finally {
            watchdog.cancel()
            cancelHandle?.dispose()
        }
    }

    private suspend fun runSingleStreamDownload(
        initialStream: ExtractedStream,
        destFile: File,
        chunkRetries: AtomicInteger,
        hasRefreshed403Init: Boolean,
        onRefreshStream: suspend () -> ExtractedStream?,
        onProgress: (TransferProgress) -> Unit,
        startMs: Long
    ): DownloadTransferResult {
        var currentStream = initialStream
        var refreshed403 = hasRefreshed403Init
        var lastStatus = 0
        var protocol = "unknown"
        var attempt = 0

        while (attempt <= AppConfig.DOWNLOAD_MAX_RETRIES) {
            runCatching { if (destFile.exists()) destFile.delete() }
            try {
                val req = Request.Builder()
                    .url(currentStream.audioUrl)
                    .header("Accept-Encoding", "identity")
                    .get()
                    .build()

                client.newCall(req).execute().use { res ->
                    lastStatus = res.code
                    protocol = res.protocol.toString()
                    if (res.code == 403 && !refreshed403) {
                        throw Http403Exception()
                    }
                    if (!res.isSuccessful) return@use false
                    val body = res.body ?: return@use false
                    val totalBytes = body.contentLength()
                    if (totalBytes > 0L) {
                        ensureSufficientSpace(destFile.parentFile ?: destFile, totalBytes * 2L)
                    }
                    var written = 0L
                    var anchorMs = SystemClock.elapsedRealtime()
                    var anchorBytes = 0L
                    var speed = 0L
                    val buf = ByteArray(AppConfig.DOWNLOAD_BUFFER_BYTES)

                    FileOutputStream(destFile).use { out ->
                        body.byteStream().use { input ->
                            while (true) {
                                val read = input.read(buf)
                                if (read == -1) break
                                out.write(buf, 0, read)
                                written += read
                                val now = SystemClock.elapsedRealtime()
                                val dt = now - anchorMs
                                if (dt >= 250L) {
                                    speed = ((written - anchorBytes) * 1000L) / dt
                                    anchorMs = now
                                    anchorBytes = written
                                }
                                onProgress(TransferProgress(written, totalBytes.coerceAtLeast(-1L), speed))
                            }
                            out.flush()
                        }
                    }

                    if (written <= 0L || (totalBytes > 0L && written != totalBytes)) {
                        return@use false
                    }
                    val elapsed = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L)
                    onProgress(TransferProgress(written, written, (written * 1000L) / elapsed))
                    return DownloadTransferResult(
                        success = true,
                        mode = "single",
                        protocol = protocol,
                        totalBytes = written,
                        elapsedMs = elapsed,
                        chunkRetries = chunkRetries.get(),
                        httpStatus = lastStatus
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (lse: LowStorageException) {
                throw lse
            } catch (_: Http403Exception) {
                refreshed403 = true
                val refreshed = onRefreshStream() ?: break
                currentStream = refreshed
                chunkRetries.incrementAndGet()
                attempt++
                continue
            } catch (io: IOException) {
                if (isNoSpaceError(io)) throw LowStorageException("Not enough storage space.")
            }

            attempt++
            chunkRetries.incrementAndGet()
            if (attempt <= AppConfig.DOWNLOAD_MAX_RETRIES) {
                delay(backoffMs(attempt))
            }
        }

        return DownloadTransferResult(
            success = false,
            mode = "single",
            protocol = protocol,
            totalBytes = 0L,
            elapsedMs = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L),
            chunkRetries = chunkRetries.get(),
            httpStatus = lastStatus,
            errorMessage = "Download failed after retries."
        )
    }

    private fun parseContentRange(header: String?): ContentRangeInfo? {
        if (header.isNullOrBlank()) return null
        val match = contentRangeRegex.find(header.trim()) ?: return null
        val start = match.groupValues[1].toLongOrNull() ?: return null
        val end = match.groupValues[2].toLongOrNull() ?: return null
        val total = match.groupValues[3].takeIf { it != "*" }?.toLongOrNull()
        return ContentRangeInfo(start, end, total)
    }

    private fun ensureSufficientSpace(dir: File, requiredBytes: Long) {
        if (requiredBytes <= 0L) return
        val available = runCatching {
            val stat = StatFs(dir.absolutePath)
            stat.availableBlocksLong * stat.blockSizeLong
        }.getOrDefault(Long.MAX_VALUE)
        if (available < requiredBytes) {
            throw LowStorageException("Not enough storage space for offline download.")
        }
    }

    private fun isNoSpaceError(io: IOException): Boolean {
        val msg = io.message.orEmpty()
        return msg.contains("ENOSPC", ignoreCase = true) ||
            msg.contains("No space left", ignoreCase = true)
    }

    private fun backoffMs(attempt: Int): Long = when (attempt) {
        1 -> 400L
        2 -> 900L
        else -> 1_800L
    }
}
