package com.cadence.music.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamPlaybackLogicTest {

    @Test
    fun byteCacheKeyFormatsAndIsolatesQualityPresets() {
        val opusMax = StreamCacheKey.byteCacheKey("abc123", preferOpus = true, maxBitrateKbps = 999)
        val aacHigh = StreamCacheKey.byteCacheKey("abc123", preferOpus = false, maxBitrateKbps = 256)
        val opusSaver = StreamCacheKey.byteCacheKey("abc123", preferOpus = true, maxBitrateKbps = 96)
        val otherTrack = StreamCacheKey.byteCacheKey("xyz789", preferOpus = true, maxBitrateKbps = 999)

        assertEquals("abc123#opus#999", opusMax)
        assertEquals("abc123#aac#256", aacHigh)
        assertEquals("abc123#opus#96", opusSaver)
        assertEquals("xyz789#opus#999", otherTrack)

        assertNotEquals(opusMax, aacHigh)
        assertNotEquals(opusMax, opusSaver)
        assertNotEquals(opusMax, otherTrack)

        // Calling repeatedly with identical parameters must be deterministic across preloader & player.
        assertEquals(opusMax, StreamCacheKey.byteCacheKey("abc123", preferOpus = true, maxBitrateKbps = 999))
    }

    @Test
    fun isExpiredStreamHttpCodeMatchesOnly403And410() {
        assertTrue(isExpiredStreamHttpCode(403))
        assertTrue(isExpiredStreamHttpCode(410))

        for (code in listOf(null, 200, 206, 302, 400, 401, 404, 416, 429, 500, 502, 503)) {
            assertFalse("Expected HTTP $code not to be treated as expired stream", isExpiredStreamHttpCode(code))
        }
    }
}
