package com.cadence.music.util

import com.cadence.music.config.AppConfig
import com.cadence.music.data.model.ContentSourceMode
import com.cadence.music.data.model.Track
import org.schabi.newpipe.extractor.stream.StreamInfoItem

/**
 * Balanced content source filter separating official YouTube Music audio releases
 * from music videos, storytelling intros/outros, interviews, podcasts, and skits.
 *
 * All keyword lists and duration thresholds are centralized in [AppConfig].
 */
object MusicContentFilter {

    private val videoNoiseRegex = Regex(
        pattern = """\s*[\(\[\{](official\s*(music\s*)?video|full\s*video|music\s*video|m/?v|official\s*audio|lyric(al|s)?\s*video|hd|4k|status\s*video|video\s*song|visualizer)[\)\]\}]""",
        option = RegexOption.IGNORE_CASE
    )
    private val topicSuffixRegex = Regex("""\s*-\s*Topic$""", RegexOption.IGNORE_CASE)
    private val vevoSuffixRegex = Regex("""VEVO$""", RegexOption.IGNORE_CASE)

    fun hasOfficialAudioSignal(
        artist: String,
        artworkUrl: String,
        fromMusicSongsEndpoint: Boolean = false
    ): Boolean {
        if (fromMusicSongsEndpoint) return true
        if (artist.trim().endsWith(" - Topic", ignoreCase = true)) return true
        if (artworkUrl.contains("lh3.googleusercontent.com", ignoreCase = true)) return true
        return false
    }

    fun isNonMusicNoise(title: String): Boolean {
        val lower = title.lowercase()
        return AppConfig.NON_MUSIC_BLOCKED_KEYWORDS.any { lower.contains(it) }
    }

    fun isMusicVideoStyle(title: String): Boolean {
        val lower = title.lowercase()
        return AppConfig.MUSIC_VIDEO_BLOCKED_KEYWORDS.any { lower.contains(it) }
    }

    /**
     * Checks whether a raw NewPipe [StreamInfoItem] is eligible for playback/feeds
     * under the active [ContentSourceMode].
     */
    fun isAllowedStreamItem(
        item: StreamInfoItem,
        mode: ContentSourceMode,
        enforceAutoplayDurationCap: Boolean = false,
        fromMusicSongsEndpoint: Boolean = false
    ): Boolean {
        if (item.isShortFormContent) return false
        val durationSec = item.duration
        if (durationSec < 25L) return false

        val title = item.name.orEmpty()
        if (isNonMusicNoise(title)) return false

        if (mode == ContentSourceMode.MUSIC_AND_VIDEOS) {
            return durationSec <= 1200L
        }

        // OFFICIAL_MUSIC_ONLY (balanced): drop obvious MVs and abnormally long clips.
        if (enforceAutoplayDurationCap && durationSec > AppConfig.MAX_AUTOPLAY_DURATION_SECONDS) {
            return false
        }
        if (durationSec > 720L) return false

        val artist = item.uploaderName.orEmpty()
        val thumb = item.thumbnails.maxByOrNull { it.width * it.height }?.url.orEmpty()
        val isOfficial = hasOfficialAudioSignal(artist, thumb, fromMusicSongsEndpoint)

        if (!isOfficial && isMusicVideoStyle(title)) return false
        if (isMusicVideoStyle(title) && !fromMusicSongsEndpoint) return false
        return true
    }

    /**
     * Sorts and filters candidate [Track]s under the active [ContentSourceMode].
     * In [ContentSourceMode.OFFICIAL_MUSIC_ONLY], obvious music videos and non-music clips
     * are removed and official Topic / YouTube Music artwork tracks are ranked first.
     */
    fun filterAndRankTracks(
        tracks: List<Track>,
        mode: ContentSourceMode,
        enforceAutoplayDurationCap: Boolean = false
    ): List<Track> {
        if (mode == ContentSourceMode.MUSIC_AND_VIDEOS) {
            return tracks.filter { !isNonMusicNoise(it.title) }.distinctBy { it.id }
        }
        val clean = tracks.filter { track ->
            val durSec = track.durationMs / 1000L
            if (isNonMusicNoise(track.title)) return@filter false
            if (isMusicVideoStyle(track.title)) return@filter false
            if (enforceAutoplayDurationCap && durSec > AppConfig.MAX_AUTOPLAY_DURATION_SECONDS) {
                return@filter false
            }
            true
        }
        return clean
            .sortedByDescending { track ->
                if (hasOfficialAudioSignal(track.artist, track.artworkUrl)) 1 else 0
            }
            .distinctBy { it.id }
    }

    /**
     * Checks if a batch of tracks is dominated by video-style uploads so Autoplay/Radio
     * can silently re-query `music_songs` for studio audio alternatives.
     */
    fun needsOfficialAudioFallback(tracks: List<Track>, mode: ContentSourceMode): Boolean {
        if (mode != ContentSourceMode.OFFICIAL_MUSIC_ONLY) return false
        if (tracks.isEmpty()) return true
        val cleanCount = tracks.count { !isMusicVideoStyle(it.title) && !isNonMusicNoise(it.title) }
        return cleanCount == 0
    }

    /**
     * Builds a clean `"$cleanTitle $cleanArtist"` query for finding the studio audio release
     * when a video-style track is encountered in Official Music Only mode.
     */
    fun buildCleanAudioQuery(title: String, artist: String): String {
        val cleanTitle = title.replace(videoNoiseRegex, " ").replace(Regex("""\s+"""), " ").trim()
        val cleanArtist = artist
            .replace(topicSuffixRegex, "")
            .replace(vevoSuffixRegex, "")
            .trim()
        return if (cleanArtist.equals("Unknown Artist", ignoreCase = true) || cleanArtist.isBlank()) {
            cleanTitle
        } else {
            "$cleanTitle $cleanArtist"
        }.trim()
    }
}
