package com.cadence.music.data.recommender

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.cadence.music.data.local.CadenceDatabase
import com.cadence.music.data.model.ContentSourceMode
import com.cadence.music.data.model.Track
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FilterLiveMixModeTest {

    private lateinit var database: CadenceDatabase
    private lateinit var engine: RecommendationEngine

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            CadenceDatabase::class.java
        ).allowMainThreadQueries().build()
        engine = RecommendationEngine(database)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun filterLiveMixTracksHonorsMusicAndVideosMode() = runBlocking {
        val officialTrack = Track(
            id = "track_official",
            title = "Midnight Drive",
            artist = "Neon Echoes - Topic",
            artworkUrl = "",
            durationMs = 200_000L,
            streamPageUrl = "https://www.youtube.com/watch?v=track_official"
        )
        val musicVideoTrack = Track(
            id = "track_mv",
            title = "Midnight Drive (Official Music Video)",
            artist = "Neon Echoes",
            artworkUrl = "",
            durationMs = 215_000L,
            streamPageUrl = "https://www.youtube.com/watch?v=track_mv"
        )
        val mix = listOf(officialTrack, musicVideoTrack)

        val officialOnly = engine.filterLiveMixTracks(
            mixTracks = mix,
            contentSourceMode = ContentSourceMode.OFFICIAL_MUSIC_ONLY
        )
        assertEquals(listOf("track_official"), officialOnly.map { it.id })

        val musicAndVideos = engine.filterLiveMixTracks(
            mixTracks = mix,
            contentSourceMode = ContentSourceMode.MUSIC_AND_VIDEOS
        )
        assertEquals(listOf("track_official", "track_mv"), musicAndVideos.map { it.id })
    }
}
