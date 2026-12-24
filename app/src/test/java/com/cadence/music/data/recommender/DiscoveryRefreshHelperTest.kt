package com.cadence.music.data.recommender

import com.cadence.music.data.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoveryRefreshHelperTest {

    private fun track(id: String, artist: String = "Artist $id", title: String = "Song $id") =
        Track(
            id = id,
            title = title,
            artist = artist,
            artworkUrl = "",
            durationMs = 180_000L,
            streamPageUrl = "https://www.youtube.com/watch?v=$id"
        )

    @Test
    fun freshTracksRankAheadOfCooldownAndPreviousSnapshot() {
        val candidates = listOf(
            track("prev1", "A1"),
            track("cool1", "A2"),
            track("fresh1", "A3"),
            track("fresh2", "A4"),
            track("cool2", "A5"),
            track("prev2", "A6")
        )
        val ranked = FreshnessRanker.rankRail(
            candidates = candidates,
            previousSnapshotIds = setOf("prev1", "prev2"),
            recentlyShownIds = setOf("cool1", "cool2", "prev1", "prev2"),
            targetCount = 6,
            maxPerArtist = 2,
            refreshGeneration = 1
        )
        val ids = ranked.map { it.id }
        assertEquals(setOf("fresh1", "fresh2"), ids.subList(0, 2).toSet())
        assertEquals(setOf("cool1", "cool2"), ids.subList(2, 4).toSet())
        assertEquals(setOf("prev1", "prev2"), ids.subList(4, 6).toSet())
    }

    @Test
    fun boundedRingBufferCapsSizeAndRollsOverOldest() {
        val buffer = BoundedIdRingBuffer(maxSize = 3)
        buffer.addAll(listOf("t1", "t2", "t3"))
        assertEquals(setOf("t1", "t2", "t3"), buffer.snapshot())

        buffer.addAll(listOf("t4"))
        // Oldest ("t1") evicted so it becomes eligible as unseen again.
        assertEquals(setOf("t2", "t3", "t4"), buffer.snapshot())

        val rolled = FreshnessRanker.rankRail(
            candidates = listOf(track("t1"), track("t2"), track("t3"), track("t4")),
            previousSnapshotIds = setOf("t4"),
            recentlyShownIds = buffer.snapshot(),
            targetCount = 1,
            refreshGeneration = 2
        )
        assertEquals("t1", rolled.first().id)
    }

    @Test
    fun crossRailDedupAndPerArtistCapEnforced() {
        val pool = listOf(
            track("a1", "SameArtist"),
            track("a2", "SameArtist"),
            track("a3", "SameArtist"),
            track("b1", "ArtistB"),
            track("c1", "ArtistC"),
            track("d1", "ArtistD")
        )
        val topPicks = FreshnessRanker.rankRail(
            candidates = pool,
            previousSnapshotIds = emptySet(),
            recentlyShownIds = emptySet(),
            targetCount = 3,
            maxPerArtist = 1,
            refreshGeneration = 1
        )
        // Top Picks has at most 1 track per artist.
        assertEquals(3, topPicks.map { it.artist }.toSet().size)

        val quickPicks = FreshnessRanker.rankRail(
            candidates = pool,
            previousSnapshotIds = emptySet(),
            recentlyShownIds = emptySet(),
            excludeIds = topPicks.map { it.id }.toSet(),
            targetCount = 3,
            maxPerArtist = 2,
            refreshGeneration = 1
        )
        // Zero overlap between Top Picks and Quick Picks.
        assertTrue(topPicks.map { it.id }.intersect(quickPicks.map { it.id }.toSet()).isEmpty())
        assertEquals(3, quickPicks.size)
    }

    @Test
    fun newTabSortsByFreshnessFirstThenDateDescWithUndatedPinnedLast() {
        val candidates = listOf(
            track("fresh_undated", "A1"),
            track("fresh_old", "A2"),
            track("fresh_new", "A3"),
            track("prev_newest", "A4")
        )
        val dates = mapOf(
            "fresh_old" to 1_700_000_000_000L,
            "fresh_new" to 1_750_000_000_000L,
            "prev_newest" to 1_900_000_000_000L,
            "fresh_undated" to -1L
        )
        val ranked = FreshnessRanker.rankRail(
            candidates = candidates,
            previousSnapshotIds = setOf("prev_newest"),
            recentlyShownIds = setOf("prev_newest"),
            targetCount = 4,
            maxPerArtist = 1,
            refreshGeneration = 1,
            uploadDatesMs = dates,
            sortByDateWithinTier = true
        )
        assertEquals(
            listOf("fresh_new", "fresh_old", "fresh_undated", "prev_newest"),
            ranked.map { it.id }
        )
    }

    @Test
    fun lruPageCacheEvictsLeastRecentlyUsedSeed() {
        val cache = LruPageCache<String>(maxEntries = 2)
        cache.put("k1", "p1")
        cache.put("k2", "p2")
        // Touch k1 so k2 becomes least recently used.
        assertEquals("p1", cache.get("k1"))
        cache.put("k3", "p3")
        assertEquals(2, cache.size())
        assertEquals("p1", cache.get("k1"))
        assertNull(cache.get("k2"))
        assertEquals("p3", cache.get("k3"))
    }

    @Test
    fun refreshMetricsAndMalformedDeserializeAreSafe() {
        val state = TabRefreshState(maxCooldownIds = 10)
        val metrics = state.computeMetrics(
            newIds = setOf("a", "b", "c", "d"),
            oldIds = setOf("a", "x", "y")
        )
        assertEquals(3, metrics.newlyAddedCount)
        assertEquals(1, metrics.overlapCount)
        assertTrue(BoundedIdRingBuffer.deserialize("{not-json").isEmpty())
        assertTrue(BoundedIdRingBuffer.deserialize(null).isEmpty())
    }
}
