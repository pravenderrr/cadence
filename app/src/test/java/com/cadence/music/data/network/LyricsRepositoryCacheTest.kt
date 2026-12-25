package com.cadence.music.data.network

import com.cadence.music.data.local.CadenceDao
import com.cadence.music.data.model.LyricsResult
import com.cadence.music.data.model.Track
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LyricsRepositoryCacheTest {

    private fun stubDao(): CadenceDao =
        Proxy.newProxyInstance(
            CadenceDao::class.java.classLoader,
            arrayOf(CadenceDao::class.java)
        ) { _, method, _ ->
            when (method.name) {
                "getCachedLyrics" -> null
                "upsertCachedLyrics" -> Unit
                else -> null
            }
        } as CadenceDao

    private fun clientWithHandler(handler: (Int, okhttp3.Request) -> Response): Pair<OkHttpClient, AtomicInteger> {
        val calls = AtomicInteger(0)
        val interceptor = Interceptor { chain ->
            val attempt = calls.incrementAndGet()
            handler(attempt, chain.request())
        }
        return OkHttpClient.Builder().addInterceptor(interceptor).build() to calls
    }

    private fun jsonResponse(request: okhttp3.Request, code: Int, body: String): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code == 200) "OK" else "ERR")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()

    private val sampleTrack = Track(
        id = "abc12345678",
        title = "Midnight Test",
        artist = "Cadence Artist",
        artworkUrl = "",
        durationMs = 180_000L,
        streamPageUrl = "https://www.youtube.com/watch?v=abc12345678"
    )

    // ── B1: clearMemoryCache() forces re-fetch for positive cache entries ──
    @Test
    fun clearMemoryCacheForcesRefetchForPositiveLyricsEntry() = runBlocking {
        val (client, calls) = clientWithHandler { attempt, req ->
            jsonResponse(req, 200, """{"plainLyrics":"Line $attempt","instrumental":false}""")
        }
        val repo = LyricsRepository(client, stubDao())

        val first = repo.getLyrics(sampleTrack)
        assertTrue(first is LyricsResult.Plain)
        assertEquals("Line 1", (first as LyricsResult.Plain).text)
        assertEquals(1, calls.get())

        val cached = repo.getLyrics(sampleTrack)
        assertEquals("Line 1", (cached as LyricsResult.Plain).text)
        assertEquals("Second fetch must hit memory cache", 1, calls.get())

        repo.clearMemoryCache()

        val afterClear = repo.getLyrics(sampleTrack)
        assertEquals("Line 2", (afterClear as LyricsResult.Plain).text)
        assertEquals("After clearMemoryCache, repository must re-fetch", 2, calls.get())
    }

    // ── P4: 404 is negative-cached, cleared by clearMemoryCache(), and expires after TTL ──
    @Test
    fun http404IsNegativeCachedUntilClearedOrTtlExpires() = runBlocking {
        val now = AtomicLong(1_000_000L)
        val (client, calls) = clientWithHandler { attempt, req ->
            if (attempt <= 1) jsonResponse(req, 404, "")
            else jsonResponse(req, 200, """{"plainLyrics":"Found later","instrumental":false}""")
        }
        val repo = LyricsRepository(client, stubDao(), clockMs = { now.get() })

        assertTrue(repo.getLyrics(sampleTrack) is LyricsResult.Unavailable)
        assertEquals(1, calls.get())

        // Immediate retry hits negative cache
        assertTrue(repo.getLyrics(sampleTrack) is LyricsResult.Unavailable)
        assertEquals("404 must be negative-cached", 1, calls.get())

        // clearMemoryCache clears negative cache entry
        repo.clearMemoryCache()
        val recovered = repo.getLyrics(sampleTrack)
        assertTrue(recovered is LyricsResult.Plain)
        assertEquals("Found later", (recovered as LyricsResult.Plain).text)
        assertEquals(2, calls.get())

        // Blank 200 body is also negative-cached until TTL expires
        val (blankClient, blankCalls) = clientWithHandler { attempt, req ->
            if (attempt == 1) jsonResponse(req, 200, "   ")
            else jsonResponse(req, 200, """{"plainLyrics":"After TTL","instrumental":false}""")
        }
        val blankRepo = LyricsRepository(blankClient, stubDao(), clockMs = { now.get() })
        assertTrue(blankRepo.getLyrics(sampleTrack) is LyricsResult.Unavailable)
        assertTrue(blankRepo.getLyrics(sampleTrack) is LyricsResult.Unavailable)
        assertEquals(1, blankCalls.get())

        now.addAndGet(LyricsRepository.NEGATIVE_CACHE_TTL_MS + 1L)
        val afterTtl = blankRepo.getLyrics(sampleTrack)
        assertTrue(afterTtl is LyricsResult.Plain)
        assertEquals(2, blankCalls.get())
    }

    // ── P4: 429, 5xx, and IOException MUST NOT be negative-cached ──
    @Test
    fun transient429And5xxAndOfflineErrorsAreNotNegativeCached() = runBlocking {
        for (statusCode in listOf(429, 500, 503)) {
            val (client, calls) = clientWithHandler { attempt, req ->
                if (attempt == 1) jsonResponse(req, statusCode, "")
                else jsonResponse(req, 200, """{"plainLyrics":"Recovered $statusCode","instrumental":false}""")
            }
            val repo = LyricsRepository(client, stubDao())
            assertTrue(repo.getLyrics(sampleTrack) is LyricsResult.Unavailable)
            assertEquals(1, calls.get())
            val retry = repo.getLyrics(sampleTrack)
            assertTrue("HTTP $statusCode must NOT be negative-cached", retry is LyricsResult.Plain)
            assertEquals(2, calls.get())
        }

        val ioCalls = AtomicInteger(0)
        val ioClient = OkHttpClient.Builder().addInterceptor { chain ->
            if (ioCalls.incrementAndGet() == 1) {
                throw IOException("offline")
            }
            jsonResponse(chain.request(), 200, """{"plainLyrics":"Online again","instrumental":false}""")
        }.build()
        val ioRepo = LyricsRepository(ioClient, stubDao())
        assertTrue(ioRepo.getLyrics(sampleTrack) is LyricsResult.Unavailable)
        assertEquals(1, ioCalls.get())
        val recoveredIo = ioRepo.getLyrics(sampleTrack)
        assertTrue("IOException must NOT be negative-cached", recoveredIo is LyricsResult.Plain)
        assertEquals(2, ioCalls.get())
    }

    @Test
    fun cleanTrackTitleStripsVideoNoiseAndPreservesLiveSuffix() {
        val repo = LyricsRepository(OkHttpClient(), stubDao())

        assertEquals(
            "Midnight Echoes",
            repo.cleanTrackTitle("Midnight Echoes (Official Music Video)", "Cadence Artist")
        )
        assertEquals(
            "Midnight Echoes",
            repo.cleanTrackTitle("Midnight Echoes [Official Video] [4K]", "Cadence Artist")
        )
        assertEquals(
            "Midnight Echoes",
            repo.cleanTrackTitle("Cadence Artist - Midnight Echoes (feat. Guest)", "Cadence Artist")
        )
        assertEquals(
            "Song - Live",
            repo.cleanTrackTitle("Song - Live", "Cadence Artist")
        )
        assertEquals(
            "Song - Live",
            repo.cleanTrackTitle("Song - Live (Official Video)", "Cadence Artist")
        )
    }

    @Test
    fun parseLrcExpandsMultiTimestampLinesAndSortsFractionalSeconds() {
        val repo = LyricsRepository(OkHttpClient(), stubDao())
        val parsed = repo.parseLrc(
            """
            [00:10.50][01:20.2]Chorus line
            [00:05.125]Intro line
            [00:40]Plain seconds line
            [00:50.00]
            """.trimIndent()
        )

        assertEquals(4, parsed.size)
        assertEquals(5_125L, parsed[0].timeMs)
        assertEquals("Intro line", parsed[0].text)
        assertEquals(10_500L, parsed[1].timeMs)
        assertEquals("Chorus line", parsed[1].text)
        assertEquals(40_000L, parsed[2].timeMs)
        assertEquals("Plain seconds line", parsed[2].text)
        assertEquals(80_200L, parsed[3].timeMs)
        assertEquals("Chorus line", parsed[3].text)
    }
}
