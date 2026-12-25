package com.cadence.music.util

import com.cadence.music.data.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistCleanerTest {

    private fun track(id: String, title: String, artist: String) = Track(
        id = id,
        title = title,
        artist = artist,
        artworkUrl = "",
        durationMs = 200_000L,
        streamPageUrl = "https://www.youtube.com/watch?v=$id"
    )

    @Test
    fun detectsExactIdAndNormalizedTitleArtistDuplicatesKeepingFirst() {
        val tracks = listOf(
            track("id1", "Midnight City", "M83 - Topic"),
            track("id2", "Blinding Lights", "The Weeknd"),
            track("id1", "Midnight City", "M83 - Topic"),
            track("id3", "Midnight City (Official Audio)", "M83"),
            track("id4", "Midnight City (Remastered 2021)", "M83")
        )

        val duplicates = PlaylistCleaner.findDuplicateTracks(tracks)
        assertEquals(listOf("id1", "id3", "id4"), duplicates.map { it.id })
    }

    @Test
    fun returnsEmptyWhenAllTracksAreUnique() {
        val tracks = listOf(
            track("a", "Song One", "Artist A"),
            track("b", "Song Two", "Artist A"),
            track("c", "Song One", "Artist B")
        )
        assertTrue(PlaylistCleaner.findDuplicateTracks(tracks).isEmpty())
    }
}
