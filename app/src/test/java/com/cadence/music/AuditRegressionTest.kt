package com.cadence.music

import com.cadence.music.data.network.BoundedLruMap
import com.cadence.music.data.network.StreamCacheKey
import com.cadence.music.data.network.executeLoadMoreCursor
import com.cadence.music.data.network.formatCompactCount
import com.cadence.music.data.network.OkHttpDownloader
import com.cadence.music.data.recommender.shouldAwardRepeatBoost
import com.cadence.music.ui.components.formatTime
import com.cadence.music.ui.viewmodel.restoreStartupStateBeforeInitialLoad
import com.cadence.music.util.ActiveNetworkTracker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class AuditRegressionTest {

    // ── B2: Quality-scoped StreamCacheKey & BoundedLruMap eviction ──
    @Test
    fun streamCacheKeyIsolatesQualityPresetsAndLruEvictsOldest() {
        val cache = BoundedLruMap<StreamCacheKey, String>(maxEntries = 3)
        val opusHigh = StreamCacheKey("track1", preferOpus = true, maxBitrateKbps = 256)
        val aacMed = StreamCacheKey("track1", preferOpus = false, maxBitrateKbps = 128)
        val k3 = StreamCacheKey("track2", preferOpus = true, maxBitrateKbps = 256)
        val k4 = StreamCacheKey("track3", preferOpus = true, maxBitrateKbps = 256)

        cache[opusHigh] = "opus_256_url"
        cache[aacMed] = "aac_128_url"
        cache[k3] = "track2_url"

        assertEquals("aac_128_url", cache[aacMed])
        assertEquals("opus_256_url", cache[opusHigh])
        // Order is now [k3, aacMed, opusHigh]; inserting k4 evicts k3.
        cache[k4] = "track3_url"

        assertEquals(3, cache.size)
        assertNull("Expected LRU entry k3 to be evicted", cache[k3])
        assertEquals("aac_128_url", cache[aacMed])
        assertEquals("opus_256_url", cache[opusHigh])

        // removeIf clears all quality presets for a given trackId.
        cache.removeIf { key, _ -> key.trackId == "track1" }
        assertNull(cache[opusHigh])
        assertNull(cache[aacMed])
        assertEquals(1, cache.size)
    }

    // ── B3: Async startup restore completes before initial load without runBlocking ──
    @Test
    fun startupRestoreCompletesBeforeInitialLoadAndRecoversOnTimeout() = runTest {
        val events = mutableListOf<String>()
        restoreStartupStateBeforeInitialLoad(
            timeoutMs = 1_000L,
            restore = {
                delay(20L)
                events.add("restored")
            },
            onInitialLoad = {
                events.add("loaded")
            }
        )
        assertEquals(listOf("restored", "loaded"), events)

        val timeoutEvents = mutableListOf<String>()
        restoreStartupStateBeforeInitialLoad(
            timeoutMs = 50L,
            restore = {
                delay(5_000L)
                timeoutEvents.add("never")
            },
            onInitialLoad = {
                timeoutEvents.add("loaded_after_timeout")
            }
        )
        assertEquals(listOf("loaded_after_timeout"), timeoutEvents)
    }

    // ── B4: loadMoreSearch rethrows CancellationException and preserves cursor ──
    @Test
    fun loadMoreCursorPreservesCursorOnCancellationAndClearsOnRealError() {
        val cursors = mutableMapOf("SONGS" to "page_token_1")
        var caughtCancel = false
        try {
            executeLoadMoreCursor(
                key = "SONGS",
                removeCursor = { cursors.remove(it) }
            ) {
                throw CancellationException("superseded by new query")
            }
        } catch (_: CancellationException) {
            caughtCancel = true
        }
        assertTrue("CancellationException must be rethrown", caughtCancel)
        assertEquals("Cursor must NOT be cleared on cancellation", "page_token_1", cursors["SONGS"])

        val failure = executeLoadMoreCursor(
            key = "SONGS",
            removeCursor = { cursors.remove(it) }
        ) {
            throw IOException("network reset")
        }
        assertTrue(failure.isFailure)
        assertNull("Cursor MUST be cleared on real error", cursors["SONGS"])
    }

    // ── B5: ActiveNetworkTracker ignores non-active onLost and is thread-safe ──
    @Test
    fun activeNetworkTrackerIgnoresStaleOnLostAndHandlesConcurrency() {
        val tracker = ActiveNetworkTracker<String>()
        assertTrue(tracker.onAvailable("wifi"))
        assertFalse("Duplicate same network should not report change", tracker.onAvailable("wifi"))

        // Switch to cellular, then receive delayed onLost("wifi")
        assertTrue(tracker.onAvailable("cell"))
        assertFalse("Stale onLost must be ignored", tracker.onLost("wifi"))
        assertEquals("cell", tracker.current())

        // Active onLost clears tracker so next reconnect reports change
        assertTrue(tracker.onLost("cell"))
        assertNull(tracker.current())
        assertTrue(tracker.onAvailable("cell"))

        // Concurrent stress test
        val pool = Executors.newFixedThreadPool(4)
        val latch = CountDownLatch(4)
        val errors = AtomicInteger(0)
        try {
            repeat(4) { idx ->
                pool.submit {
                    try {
                        val name = "net_$idx"
                        repeat(200) {
                            tracker.onAvailable(name)
                            tracker.onLost("other_$idx")
                            tracker.onLost(name)
                        }
                    } catch (_: Throwable) {
                        errors.incrementAndGet()
                    } finally {
                        latch.countDown()
                    }
                }
            }
            assertTrue(latch.await(5, TimeUnit.SECONDS))
            assertEquals(0, errors.get())
        } finally {
            pool.shutdownNow()
        }
    }

    // ── B6: Repeat boost requires prior non-skip play and non-early-skip current play ──
    @Test
    fun repeatBoostRequiresPriorCompletedPlayAndCurrentNonSkip() {
        assertFalse("0 prior non-skip plays (e.g. only early skips) must not boost", shouldAwardRepeatBoost(0, false))
        assertFalse("Current early skip must not receive repeat boost", shouldAwardRepeatBoost(2, true))
        assertFalse("Both zero prior and current early skip", shouldAwardRepeatBoost(0, true))
        assertTrue("Prior non-skip play + current non-skip play awards repeat boost", shouldAwardRepeatBoost(1, false))
        assertTrue("Multiple prior non-skip plays + current non-skip awards boost", shouldAwardRepeatBoost(4, false))
    }

    // ── B7: Locale.ROOT formatting under comma-decimal locales ──
    @Test
    fun formattingUsesLocaleRootUnderGermanAndFrenchLocales() {
        val original = Locale.getDefault()
        try {
            for (locale in listOf(Locale.GERMAN, Locale.FRANCE)) {
                Locale.setDefault(locale)
                assertEquals("3:05", formatTime(185_000L))
                assertEquals("0:00", formatTime(0L))
                assertEquals("1.5K", formatCompactCount(1_500L))
                assertEquals("2.3M", formatCompactCount(2_340_000L))
            }
        } finally {
            Locale.setDefault(original)
        }
    }

    // ── R2: YouTube host check scopes cookies strictly ──
    @Test
    fun isYouTubeHostMatchesOnlyYouTubeDomainsWithBoundarySafety() {
        assertTrue(OkHttpDownloader.isYouTubeHost("www.youtube.com"))
        assertTrue(OkHttpDownloader.isYouTubeHost("music.youtube.com"))
        assertTrue(OkHttpDownloader.isYouTubeHost("rr1---sn.googlevideo.com"))
        assertTrue(OkHttpDownloader.isYouTubeHost("youtu.be"))
        assertFalse(OkHttpDownloader.isYouTubeHost("lrclib.net"))
        assertFalse(OkHttpDownloader.isYouTubeHost("notyoutube.com"))
        assertFalse(OkHttpDownloader.isYouTubeHost("evilgooglevideo.com"))
        assertFalse(OkHttpDownloader.isYouTubeHost("lh3.googleusercontent.com"))
    }
}
