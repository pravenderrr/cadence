package com.cadence.music.util

import com.cadence.music.data.model.ContentSourceMode
import com.cadence.music.data.model.Track
import org.schabi.newpipe.extractor.stream.StreamInfoItem

/**
 * Compatibility facade delegating all filtering rules to the single shared
 * [TrackContentFilter] so Home, New, Radio, Search, and Autoplay stay 100% consistent.
 */
object MusicContentFilter {

    fun hasOfficialAudioSignal(
        artist: String,
        artworkUrl: String,
        fromMusicSongsEndpoint: Boolean = false
    ): Boolean {
        if (fromMusicSongsEndpoint) return true
        if (TrackContentFilter.isTopicUploader(artist)) return true
        val ratio = TrackContentFilter.resolveAspectRatio(artworkUrl, -1, -1)
        return ratio != null && ratio in 0.85f..1.15f
    }

    fun isNonMusicNoise(title: String): Boolean = TrackContentFilter.isNonMusicNoise(title)

    fun isMusicVideoStyle(title: String): Boolean = TrackContentFilter.isMusicVideoTitle(title)

    fun isAllowedStreamItem(
        item: StreamInfoItem,
        mode: ContentSourceMode,
        enforceAutoplayDurationCap: Boolean = false,
        fromMusicSongsEndpoint: Boolean = false,
        musicVideoType: String? = null
    ): Boolean = TrackContentFilter.evaluateStreamItem(
        item = item,
        mode = mode,
        enforceAutoplayDurationCap = enforceAutoplayDurationCap,
        fromMusicSongsEndpoint = fromMusicSongsEndpoint,
        musicVideoType = musicVideoType
    ).allowed

    fun filterAndRankTracks(
        tracks: List<Track>,
        mode: ContentSourceMode,
        enforceAutoplayDurationCap: Boolean = false,
        fromMusicSongsEndpoint: Boolean = false
    ): List<Track> = TrackContentFilter.filterAndRankTracks(
        tracks = tracks,
        mode = mode,
        enforceAutoplayDurationCap = enforceAutoplayDurationCap,
        fromMusicSongsEndpoint = fromMusicSongsEndpoint
    )

    fun needsOfficialAudioFallback(tracks: List<Track>, mode: ContentSourceMode): Boolean =
        TrackContentFilter.needsOfficialAudioFallback(tracks, mode)

    fun buildCleanAudioQuery(title: String, artist: String): String =
        TrackContentFilter.buildCleanAudioQuery(title, artist)
}
