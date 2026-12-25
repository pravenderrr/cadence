package com.cadence.music.data.download

import com.cadence.music.config.AppConfig
import com.cadence.music.data.model.ExtractedStream
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowStatFs
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ParallelRangeDownloaderTest {

    @Test
    fun coordinated403RefreshAnd503ChunkRetryProduceExactPayload() = runBlocking {
        val totalSize = (AppConfig.DOWNLOAD_CHUNK_BYTES * 2L).toInt()
        val payload = ByteArray(totalSize) { idx -> ((idx * 31 + 17) and 0xFF).toByte() }

        val oldUrl = "https://rr1---sn-old.googlevideo.com/videoplayback?id=track1"
        val freshUrl = "https://rr2---sn-new.googlevideo.com/videoplayback?id=track1"

        val bothChunksHitOldUrl = CountDownLatch(2)
        val injected503 = AtomicBoolean(false)
        val refreshCount = AtomicInteger(0)
        val chunk503Attempts = AtomicInteger(0)

        val interceptor = Interceptor { chain ->
            val req = chain.request()
            val url = req.url.toString()
            val range = req.header("Range").orEmpty()

            if (range == "bytes=0-0") {
                return@Interceptor Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(206)
                    .message("Partial Content")
                    .header("Content-Range", "bytes 0-0/$totalSize")
                    .body(byteArrayOf(payload[0]).toResponseBody("audio/webm".toMediaType()))
                    .build()
            }

            if (url == oldUrl) {
                bothChunksHitOldUrl.countDown()
                // Force both chunk workers to encounter 403 concurrently to verify single coordinated refresh.
                bothChunksHitOldUrl.await(2, TimeUnit.SECONDS)
                return@Interceptor Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(403)
                    .message("Forbidden")
                    .body(ByteArray(0).toResponseBody("text/plain".toMediaType()))
                    .build()
            }

            val match = Regex("""bytes=(\d+)-(\d+)""").find(range)
                ?: return@Interceptor Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(400)
                    .message("Bad Range")
                    .body(ByteArray(0).toResponseBody("text/plain".toMediaType()))
                    .build()

            val start = match.groupValues[1].toInt()
            val end = match.groupValues[2].toInt()

            if (url == freshUrl && start > 0 && injected503.compareAndSet(false, true)) {
                chunk503Attempts.incrementAndGet()
                return@Interceptor Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(503)
                    .message("Service Unavailable")
                    .body(ByteArray(0).toResponseBody("text/plain".toMediaType()))
                    .build()
            }

            val slice = payload.copyOfRange(start, end + 1)
            Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(206)
                .message("Partial Content")
                .header("Content-Range", "bytes $start-$end/$totalSize")
                .body(slice.toResponseBody("audio/webm".toMediaType()))
                .build()
        }

        val client = OkHttpClient.Builder().addInterceptor(interceptor).build()
        val downloader = ParallelRangeDownloader(client, Semaphore(4))
        val initialStream = ExtractedStream(
            trackId = "track1",
            audioUrl = oldUrl,
            mimeType = "audio/webm",
            codecLabel = "OPUS",
            bitrateKbps = 160,
            durationMs = 180_000L,
            extractedAtMs = 1_000L,
            itag = 251,
            totalBytesHint = totalSize.toLong()
        )

        val tempFile = File.createTempFile("cadence_parallel_test_", ".webm")
        ShadowStatFs.registerStats(tempFile.parentFile ?: tempFile, 100_000, 100_000, 100_000)
        try {
            val result = downloader.download(
                initialStream = initialStream,
                destFile = tempFile,
                onRefreshStream = {
                    refreshCount.incrementAndGet()
                    initialStream.copy(audioUrl = freshUrl, extractedAtMs = 2_000L)
                },
                onProgress = {}
            )

            assertTrue("Expected parallel download success: $result", result.success)
            assertEquals("parallel", result.mode)
            assertEquals(totalSize.toLong(), result.totalBytes)
            assertEquals("Concurrent 403s must trigger exactly one stream refresh", 1, refreshCount.get())
            assertEquals(1, chunk503Attempts.get())
            assertTrue("Expected retries for 403 refresh + 503 chunk retry", result.chunkRetries >= 2)
            assertArrayEquals(payload, tempFile.readBytes())
        } finally {
            tempFile.delete()
        }
    }
}
