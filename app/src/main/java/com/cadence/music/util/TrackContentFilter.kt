package com.cadence.music.util

import android.util.Log
import com.cadence.music.config.AppConfig
import com.cadence.music.data.model.ContentSourceMode
import com.cadence.music.data.model.Track
import org.schabi.newpipe.extractor.stream.StreamInfoItem

enum class ContentDropReason {
    OMV_UGC,
    NON_MUSIC_NOISE,
    DURATION,
    TITLE_PATTERN,
    WIDESCREEN_NON_TOPIC,
    CACHE_PRUNED
}

data class FilterDecision(
    val allowed: Boolean,
    val reason: ContentDropReason? = null
)

data class RailFilterResult(
    val tracks: List<Track>,
    val rawCount: Int,
    val droppedByReason: Map<ContentDropReason, Int>
)

/**
 * Single shared content classifier for Home, New, Radio, recommendations,
 * history hydration, and discovery cache reads.
 *
 * Enforces Official Music Only purity without inventing unsupported fields on
 * NewPipeExtractor [StreamInfoItem]:
 * 1. Checks explicit `musicVideoType` when available (ATV kept; OMV/UGC rejected).
 * 2. Rejects shorts, abnormal durations, and non-music noise titles.
 * 3. Uses non-word lookaround regexes (`(?<!\w)` / `(?!\w)`) so punctuation-wrapped
 *    video markers like `(MV)`, `[MV]`, and `M/V` are reliably rejected while keeping
 *    legitimate `official audio`, `audio`, `remastered`, `single`, and `feat.` songs.
 * 4. Checks widescreen thumbnail aspect ratio (`>= 1.4f`) ONLY when unverified,
 *    non-Topic, and dimensions are known (from `Image.width/height` or `lh3` `w-h` tokens).
 */
object TrackContentFilter {

    private const val TAG = "TrackContentFilter"

    private const val MUSIC_VIDEO_TYPE_ATV = "MUSIC_VIDEO_TYPE_ATV"
    private const val MUSIC_VIDEO_TYPE_OMV = "MUSIC_VIDEO_TYPE_OMV"
    private const val MUSIC_VIDEO_TYPE_UGC = "MUSIC_VIDEO_TYPE_UGC"

    @Volatile
    var debugLoggingEnabled: Boolean = false

    private val whitespaceCollapseRegex = Regex("""\s+""")

    // Uses non-word lookarounds instead of \b so "(MV)", "[MV]", "M/V" match reliably.
    private val videoTitleRegex = Regex(
        pattern = """(?<!\w)(?:official\s+music\s+video|official\s+video|music\s+video|full\s+video(?:\s+song)?|video\s+song|lyric(?:al|s)?\s+video|official\s+visualizer|visualizer|performance\s+video|dance\s+practice|4k\s+video|hd\s+video|m/v|\(\s*mv\s*\)|\[\s*mv\s*\])(?!\w)""",
        option = RegexOption.IGNORE_CASE
    )

    internal val videoNoiseStripRegex = Regex(
        pattern = """\s*[\(\[\{](official\s*(music\s*)?video|full\s*video|music\s*video|m/?v|official\s*audio|lyric(al|s)?\s*video|official\s*visualizer|visualizer|performance\s*video|dance\s*practice|hd\s*video|4k\s*video|hd|4k|status\s*video|video\s*song)[\)\]\}]""",
        option = RegexOption.IGNORE_CASE
    )

    private val nonMusicNoiseRegex = Regex(
        pattern = AppConfig.NON_MUSIC_BLOCKED_KEYWORDS
            .joinToString(separator = "|", prefix = """(?<!\w)(?:""", postfix = """)(?!\w)""") {
                Regex.escape(it.trim())
            },
        option = RegexOption.IGNORE_CASE
    )

    private val lh3DimRegex = Regex("""[=\-]w(\d+)-h(\d+)""", RegexOption.IGNORE_CASE)
    private val topicSuffixRegex = Regex("""\s*-\s*Topic$""", RegexOption.IGNORE_CASE)
    private val vevoSuffixRegex = Regex("""VEVO$""", RegexOption.IGNORE_CASE)

    fun isTopicUploader(artist: String): Boolean =
        artist.trim().endsWith(" - Topic", ignoreCase = true)

    fun isNonMusicNoise(title: String): Boolean {
        if (title.isBlank()) return false
        return nonMusicNoiseRegex.containsMatchIn(title)
    }

    fun isMusicVideoTitle(title: String): Boolean {
        if (title.isBlank()) return false
        return videoTitleRegex.containsMatchIn(title)
    }

    fun isMusicVideo(
        title: String,
        artist: String = "",
        artworkUrl: String = "",
        thumbnailWidth: Int = -1,
        thumbnailHeight: Int = -1,
        musicVideoType: String? = null,
        fromMusicSongsEndpoint: Boolean = false
    ): Boolean = !evaluateTrack(
        title = title,
        artist = artist,
        artworkUrl = artworkUrl,
        durationSec = -1L,
        mode = ContentSourceMode.OFFICIAL_MUSIC_ONLY,
        thumbnailWidth = thumbnailWidth,
        thumbnailHeight = thumbnailHeight,
        musicVideoType = musicVideoType,
        fromMusicSongsEndpoint = fromMusicSongsEndpoint,
        enforceAutoplayDurationCap = false
    ).allowed

    fun evaluateStreamItem(
        item: StreamInfoItem,
        mode: ContentSourceMode,
        enforceAutoplayDurationCap: Boolean = false,
        fromMusicSongsEndpoint: Boolean = false,
        musicVideoType: String? = null
    ): FilterDecision {
        if (item.isShortFormContent) {
            return FilterDecision(false, ContentDropReason.DURATION)
        }
        val durationSec = item.duration
        if (durationSec in 1L..24L) {
            return FilterDecision(false, ContentDropReason.DURATION)
        }
        if (durationSec > 1200L) {
            return FilterDecision(false, ContentDropReason.DURATION)
        }

        val bestThumb = item.thumbnails.maxByOrNull { it.width * it.height }
        return evaluateTrack(
            title = item.name.orEmpty(),
            artist = item.uploaderName.orEmpty(),
            artworkUrl = bestThumb?.url.orEmpty(),
            durationSec = durationSec,
            mode = mode,
            thumbnailWidth = bestThumb?.width ?: -1,
            thumbnailHeight = bestThumb?.height ?: -1,
            musicVideoType = musicVideoType,
            fromMusicSongsEndpoint = fromMusicSongsEndpoint,
            enforceAutoplayDurationCap = enforceAutoplayDurationCap
        )
    }

    fun evaluateTrack(
        title: String,
        artist: String,
        artworkUrl: String,
        durationSec: Long,
        mode: ContentSourceMode,
        thumbnailWidth: Int = -1,
        thumbnailHeight: Int = -1,
        musicVideoType: String? = null,
        fromMusicSongsEndpoint: Boolean = false,
        enforceAutoplayDurationCap: Boolean = false,
        isCacheRead: Boolean = false
    ): FilterDecision {
        if (isNonMusicNoise(title)) {
            return FilterDecision(false, if (isCacheRead) ContentDropReason.CACHE_PRUNED else ContentDropReason.NON_MUSIC_NOISE)
        }

        if (mode == ContentSourceMode.MUSIC_AND_VIDEOS) {
            if (durationSec > 1200L) return FilterDecision(false, ContentDropReason.DURATION)
            return FilterDecision(true)
        }

        // 1. Explicit InnerTube musicVideoType check when available
        when (musicVideoType?.uppercase()) {
            MUSIC_VIDEO_TYPE_OMV, MUSIC_VIDEO_TYPE_UGC ->
                return FilterDecision(false, if (isCacheRead) ContentDropReason.CACHE_PRUNED else ContentDropReason.OMV_UGC)
            MUSIC_VIDEO_TYPE_ATV -> {
                if (enforceAutoplayDurationCap && durationSec > AppConfig.MAX_AUTOPLAY_DURATION_SECONDS) {
                    return FilterDecision(false, ContentDropReason.DURATION)
                }
                return FilterDecision(true)
            }
        }

        // 2. Duration caps in Official Music Only mode
        if (durationSec > 720L) {
            return FilterDecision(false, if (isCacheRead) ContentDropReason.CACHE_PRUNED else ContentDropReason.DURATION)
        }
        if (enforceAutoplayDurationCap && durationSec > AppConfig.MAX_AUTOPLAY_DURATION_SECONDS) {
            return FilterDecision(false, if (isCacheRead) ContentDropReason.CACHE_PRUNED else ContentDropReason.DURATION)
        }

        // 3. Verified songs endpoint keeps legitimate label/VEVO tracks unless clearly a video title
        val topicSignal = isTopicUploader(artist)
        if (isMusicVideoTitle(title)) {
            return FilterDecision(false, if (isCacheRead) ContentDropReason.CACHE_PRUNED else ContentDropReason.TITLE_PATTERN)
        }

        // 4. Safe widescreen thumbnail heuristic (skip if Topic, verified MUSIC_SONGS, or unknown dims)
        if (!fromMusicSongsEndpoint && !topicSignal) {
            val ratio = resolveAspectRatio(artworkUrl, thumbnailWidth, thumbnailHeight)
            if (ratio != null && ratio >= 1.4f) {
                return FilterDecision(
                    false,
                    if (isCacheRead) ContentDropReason.CACHE_PRUNED else ContentDropReason.WIDESCREEN_NON_TOPIC
                )
            }
        }

        return FilterDecision(true)
    }

    /**
     * Resolves thumbnail width/height ratio strictly when reliable dimensions exist.
     * Falls back to parsing `=w(\d+)-h(\d+)` on `lh3.googleusercontent.com` / `yt3.googleusercontent.com`
     * URLs when explicit dimensions are unavailable. Returns `null` if unknown.
     */
    fun resolveAspectRatio(
        artworkUrl: String,
        explicitWidth: Int,
        explicitHeight: Int
    ): Float? {
        if (explicitWidth > 0 && explicitHeight > 0) {
            return explicitWidth.toFloat() / explicitHeight.toFloat()
        }
        if (artworkUrl.contains("lh3.googleusercontent.com", ignoreCase = true) ||
            artworkUrl.contains("yt3.googleusercontent.com", ignoreCase = true)
        ) {
            val match = lh3DimRegex.find(artworkUrl)
            if (match != null) {
                val w = match.groupValues[1].toIntOrNull() ?: return null
                val h = match.groupValues[2].toIntOrNull() ?: return null
                if (w > 0 && h > 0) {
                    return w.toFloat() / h.toFloat()
                }
            }
        }
        return null
    }

    fun filterAndRankTracks(
        tracks: List<Track>,
        mode: ContentSourceMode,
        enforceAutoplayDurationCap: Boolean = false,
        fromMusicSongsEndpoint: Boolean = false,
        railName: String? = null,
        isCacheRead: Boolean = false
    ): List<Track> {
        val result = filterTracksWithStats(
            railName = railName,
            tracks = tracks,
            mode = mode,
            enforceAutoplayDurationCap = enforceAutoplayDurationCap,
            fromMusicSongsEndpoint = fromMusicSongsEndpoint,
            isCacheRead = isCacheRead
        )
        if (mode == ContentSourceMode.MUSIC_AND_VIDEOS) {
            return result.tracks.distinctBy { it.id }
        }
        return result.tracks
            .sortedByDescending { track ->
                when {
                    isTopicUploader(track.artist) -> 2
                    isSquareArtwork(track.artworkUrl) -> 1
                    else -> 0
                }
            }
            .distinctBy { it.id }
    }

    fun filterTracksWithStats(
        railName: String?,
        tracks: List<Track>,
        mode: ContentSourceMode,
        enforceAutoplayDurationCap: Boolean = false,
        fromMusicSongsEndpoint: Boolean = false,
        isCacheRead: Boolean = false
    ): RailFilterResult {
        val kept = ArrayList<Track>(tracks.size)
        val drops = mutableMapOf<ContentDropReason, Int>()

        for (track in tracks) {
            val decision = evaluateTrack(
                title = track.title,
                artist = track.artist,
                artworkUrl = track.artworkUrl,
                durationSec = if (track.durationMs > 0L) track.durationMs / 1000L else -1L,
                mode = mode,
                fromMusicSongsEndpoint = fromMusicSongsEndpoint,
                enforceAutoplayDurationCap = enforceAutoplayDurationCap,
                isCacheRead = isCacheRead
            )
            if (decision.allowed) {
                kept.add(track)
            } else {
                val reason = decision.reason ?: ContentDropReason.TITLE_PATTERN
                drops[reason] = (drops[reason] ?: 0) + 1
            }
        }

        val deduped = kept.distinctBy { it.id }
        if (debugLoggingEnabled && railName != null) {
            val dropSummary = if (drops.isEmpty()) "none" else drops.entries.joinToString(",") { "${it.key}=${it.value}" }
            Log.d(TAG, "rail=$railName raw=${tracks.size} kept=${deduped.size} dropped={$dropSummary}")
        }
        return RailFilterResult(
            tracks = deduped,
            rawCount = tracks.size,
            droppedByReason = drops
        )
    }

    private fun isSquareArtwork(url: String): Boolean {
        val ratio = resolveAspectRatio(url, -1, -1) ?: return false
        return ratio in 0.85f..1.15f
    }

    fun needsOfficialAudioFallback(tracks: List<Track>, mode: ContentSourceMode): Boolean {
        if (mode != ContentSourceMode.OFFICIAL_MUSIC_ONLY) return false
        if (tracks.isEmpty()) return true
        val cleanCount = tracks.count { !isMusicVideoTitle(it.title) && !isNonMusicNoise(it.title) }
        return cleanCount == 0
    }

    fun buildCleanAudioQuery(title: String, artist: String): String {
        val cleanTitle = title.replace(videoNoiseStripRegex, " ").replace(whitespaceCollapseRegex, " ").trim()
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
