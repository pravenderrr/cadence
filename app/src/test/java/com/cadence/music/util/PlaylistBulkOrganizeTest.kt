package com.cadence.music.util

import com.cadence.music.data.local.PlaylistTrackCrossRef
import com.cadence.music.data.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistBulkOrganizeTest {

    private fun track(id: String, title: String = "Song $id", artist: String = "Artist") = Track(
        id = id,
        title = title,
        artist = artist,
        artworkUrl = "https://example.com/$id.jpg",
        durationMs = 180_000L,
        streamPageUrl = "https://www.youtube.com/watch?v=$id"
    )

    private fun ref(playlistId: Long, trackId: String, position: Int) = PlaylistTrackCrossRef(
        playlistId = playlistId,
        trackId = trackId,
        title = "Song $trackId",
        artist = "Artist",
        artworkUrl = "",
        streamPageUrl = "",
        durationMs = 180_000L,
        addedAt = 1_000L,
        position = position
    )

    @Test
    fun individualToggleAndSelectAllRespectActiveFilter() {
        var selected = emptySet<String>()
        selected = PlaylistBulkOrganize.toggleSelection(selected, "a")
        assertEquals(setOf("a"), selected)

        selected = PlaylistBulkOrganize.toggleSelection(selected, "a")
        assertTrue(selected.isEmpty())

        // Filter shows only b & c while a is already selected.
        selected = setOf("a")
        val filteredIds = setOf("b", "c")
        assertFalse(PlaylistBulkOrganize.areAllSelected(selected, filteredIds))

        selected = PlaylistBulkOrganize.toggleSelectAll(selected, filteredIds)
        assertEquals(setOf("a", "b", "c"), selected)
        assertTrue(PlaylistBulkOrganize.areAllSelected(selected, filteredIds))

        // Toggling again when all filtered items are selected removes only filtered IDs.
        selected = PlaylistBulkOrganize.toggleSelectAll(selected, filteredIds)
        assertEquals(setOf("a"), selected)

        // Pruning drops externally removed track IDs.
        assertEquals(emptySet<String>(), PlaylistBulkOrganize.pruneSelection(selected, setOf("b", "c")))
    }

    @Test
    fun buildNewTrackRefsDeduplicatesAndAssignsSequentialPositions() {
        val existing = listOf(
            ref(playlistId = 7L, trackId = "t1", position = 0),
            ref(playlistId = 7L, trackId = "t3", position = 4)
        )
        val ordered = listOf(track("t1"), track("t2"), track("t3"), track("t4"), track("t2"))

        val toInsert = PlaylistBulkOrganize.buildNewTrackRefs(
            playlistId = 7L,
            orderedTracks = ordered,
            existingRefs = existing,
            now = 99_999L
        )

        assertEquals(listOf("t2", "t4"), toInsert.map { it.trackId })
        assertEquals(listOf(5, 6), toInsert.map { it.position })
        assertTrue(toInsert.all { it.playlistId == 7L && it.addedAt == 99_999L })
    }

    @Test
    fun chunkTrackIdsSplitsLargeSetsForSqliteBindParameterSafety() {
        val ids = (1..1205).map { "track_$it" }
        val chunks = PlaylistBulkOrganize.chunkTrackIds(ids)

        assertEquals(3, chunks.size)
        assertEquals(500, chunks[0].size)
        assertEquals(500, chunks[1].size)
        assertEquals(205, chunks[2].size)
        assertEquals(ids, chunks.flatten())
        assertTrue(PlaylistBulkOrganize.chunkTrackIds(emptyList()).isEmpty())
    }

    @Test
    fun shouldDeleteSourceOnMoveGuardsAgainstVanishedTargets() {
        assertFalse(PlaylistBulkOrganize.shouldDeleteSourceOnMove(validTargetsFound = 0))
        assertFalse(PlaylistBulkOrganize.shouldDeleteSourceOnMove(validTargetsFound = -1))
        assertTrue(PlaylistBulkOrganize.shouldDeleteSourceOnMove(validTargetsFound = 1))
        assertTrue(PlaylistBulkOrganize.shouldDeleteSourceOnMove(validTargetsFound = 3))
    }

    @Test
    fun formatSingleTargetCopyMessageUsesInsertedCount() {
        assertEquals(
            "Selected songs are already in that playlist",
            PlaylistBulkOrganize.formatSingleTargetCopyMessage(insertedCount = 0, targetName = "Road Trip")
        )
        assertEquals(
            "Added 1 song to Road Trip",
            PlaylistBulkOrganize.formatSingleTargetCopyMessage(insertedCount = 1, targetName = "Road Trip")
        )
        assertEquals(
            "Added 2 songs to Road Trip",
            PlaylistBulkOrganize.formatSingleTargetCopyMessage(insertedCount = 2, targetName = "Road Trip")
        )
    }
}
