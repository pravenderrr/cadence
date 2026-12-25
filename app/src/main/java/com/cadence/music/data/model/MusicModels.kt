package com.cadence.music.data.model

import androidx.compose.runtime.Immutable
import com.cadence.music.util.AudioFormatHelper

@Immutable
data class Track(
    val id: String,
    val title: String,
    val artist: String,
    val artworkUrl: String,
    val durationMs: Long,
    val streamPageUrl: String,
    val album: String = "",
    val viewCount: Long = -1L,
    val uploaderUrl: String = "",
    val qualityLabel: String = "",
    val isFavorite: Boolean = false
) {
    val youtubeUrl: String
        get() = streamPageUrl.ifBlank { "https://www.youtube.com/watch?v=$id" }
}

@Immutable
data class ArtistSummary(
    val id: String,
    val name: String,
    val avatarUrl: String,
    val channelUrl: String,
    val subscriberText: String = "",
    val description: String = "",
    val bannerUrl: String = ""
)

enum class CollectionViewMode {
    GRID,
    LIST;

    companion object {
        fun fromKey(key: String?): CollectionViewMode =
            entries.firstOrNull { it.name.equals(key, ignoreCase = true) } ?: GRID
    }
}

@Immutable
data class PlaylistSummary(
    val id: String,
    val title: String,
    val subtitle: String,
    val artworkUrl: String,
    val url: String,
    val trackCount: Int = 0,
    val isLocal: Boolean = false,
    val localPlaylistId: Long = -1L,
    val isPinned: Boolean = false,
    val sortOrder: String = "CUSTOM",
    val coverTheme: String = "AUTO",
    val previewArtworkUrls: List<String> = emptyList(),
    val isAlbum: Boolean = false
)

enum class PlaylistWallTheme(
    val label: String,
    val topHex: Long,
    val midHex: Long
) {
    AUTO("Auto", 0xFF3A1C32L, 0xFF141418L),
    CRIMSON("Crimson", 0xFFB01238L, 0xFF3A0A1AL),
    INDIGO("Indigo", 0xFF283593L, 0xFF11153AL),
    OCEAN("Ocean", 0xFF006D77L, 0xFF0B252BL),
    VIOLET("Violet", 0xFF6A1B9AL, 0xFF250B38L),
    EMERALD("Emerald", 0xFF1B5E3AL, 0xFF0B2618L),
    AMBER("Amber", 0xFFB35A00L, 0xFF3D1E00L);

    companion object {
        fun fromKey(key: String): PlaylistWallTheme =
            entries.firstOrNull { it.name == key } ?: AUTO
    }
}

enum class PlaylistListSort(val label: String) {
    PINNED_RECENT("Recently Updated"),
    NAME_ASC("Title (A–Z)"),
    NAME_DESC("Title (Z–A)"),
    MOST_SONGS("Most Songs"),
    OLDEST("Oldest First")
}

enum class PlaylistTrackSort(val label: String) {
    CUSTOM("Custom Order"),
    TITLE_ASC("Title (A–Z)"),
    TITLE_DESC("Title (Z–A)"),
    ARTIST_ASC("Artist (A–Z)"),
    DURATION_SHORT("Shortest First"),
    DURATION_LONG("Longest First"),
    RECENTLY_ADDED("Recently Added")
}

@Immutable
data class RadioStation(
    val id: String,
    val title: String,
    val subtitle: String,
    val seedQuery: String,
    val accentHex: Long,
    val secondaryHex: Long,
    val artworkUrl: String = ""
)

@Immutable
data class MoodGenre(
    val id: String,
    val title: String,
    val query: String,
    val startHex: Long,
    val endHex: Long
)

@Immutable
data class ExtractedStream(
    val trackId: String,
    val audioUrl: String,
    val mimeType: String,
    val codecLabel: String,
    val bitrateKbps: Int,
    val durationMs: Long,
    val extractedAtMs: Long,
    val relatedTracks: List<Track> = emptyList(),
    val uploaderUrl: String = "",
    val artworkUrl: String = "",
    val itag: Int = -1,
    val totalBytesHint: Long = -1L
) {
    val qualityBadge: String
        get() = AudioFormatHelper.formatQualityBadge(codecLabel, bitrateKbps, mimeType)
}

enum class AudioQualityPreset(
    val label: String,
    val shortLabel: String,
    val preferOpus: Boolean,
    val maxBitrateKbps: Int
) {
    MAX_OPUS("MAX / OPUS", "MAX", true, 999),
    HIGH_AAC("HIGH / AAC", "HIGH", false, 256),
    DATA_SAVER("DATA SAVER", "SAVER", true, 96);

    companion object {
        fun fromKey(key: String?): AudioQualityPreset =
            entries.firstOrNull { it.name == key } ?: MAX_OPUS
    }
}

enum class DownloadStatus {
    QUEUED,
    DOWNLOADING,
    PAUSED,
    COMPLETED,
    FAILED;

    companion object {
        fun fromName(raw: String?): DownloadStatus =
            entries.firstOrNull { it.name == raw } ?: FAILED
    }
}

sealed interface SleepTimerState {
    data object Off : SleepTimerState
    data object EndOfTrack : SleepTimerState
    data class Countdown(val endsAtEpochMs: Long, val remainingMs: Long) : SleepTimerState
}

@Immutable
data class RadioMixResult(
    val seedTrackId: String,
    val playlistUrl: String,
    val tracks: List<Track>,
    val hasMore: Boolean = false,
    val source: String = "rdamvm"
)

@Immutable
data class LyricLine(
    val timeMs: Long,
    val text: String
)

sealed interface LyricsResult {
    data class Synced(val lines: List<LyricLine>, val source: String = "LRCLIB") : LyricsResult
    data class Plain(val text: String, val source: String = "LRCLIB") : LyricsResult
    data object Instrumental : LyricsResult
    data class Unavailable(val reason: String = "Lyrics aren't available for this song yet.") : LyricsResult
}

enum class ContentSourceMode(val label: String, val description: String) {
    OFFICIAL_MUSIC_ONLY(
        "Official Music Only",
        "Studio audio & Topic releases; skips music videos, skits, and intros"
    ),
    MUSIC_AND_VIDEOS(
        "Music & Videos",
        "Allows official audio, music videos, live performances, and covers"
    );

    companion object {
        fun fromKey(key: String?): ContentSourceMode =
            entries.firstOrNull { it.name == key } ?: OFFICIAL_MUSIC_ONLY
    }
}

enum class AccentThemeMode(val label: String, val description: String) {
    CRIMSON("Crimson", "Classic Cadence signature red accent"),
    MATERIAL_YOU("Material You", "Follows your Android 12+ wallpaper palette"),
    TRACK_ADAPTIVE("Track", "Subtly adapts to the current song's artwork");

    companion object {
        fun fromKey(key: String?): AccentThemeMode =
            entries.firstOrNull { it.name.equals(key, ignoreCase = true) } ?: CRIMSON
    }
}

enum class HomeQuickChipKind {
    CONTINUE_LISTENING,
    TIME_OF_DAY_MIX,
    MOOD
}

@Immutable
data class HomeQuickChip(
    val id: String,
    val label: String,
    val query: String = "",
    val kind: HomeQuickChipKind
)

enum class SearchFilter(val label: String) {
    ALL("Top Results"),
    SONGS("Songs"),
    VIDEOS("Videos"),
    ALBUMS("Albums"),
    ARTISTS("Artists"),
    PLAYLISTS("Playlists")
}

enum class RepeatMode {
    OFF,
    ALL,
    ONE
}

enum class PlaybackScope {
    GENERAL_FEED,
    PLAYLIST,
    ALBUM,
    RADIO;

    val isCollectionScoped: Boolean
        get() = this == PLAYLIST || this == ALBUM
}

enum class TimeOfDayBucket {
    MORNING,    // 05..11
    AFTERNOON,  // 12..16
    EVENING,    // 17..21
    LATE_NIGHT; // 22..04

    companion object {
        fun fromHour(hour: Int): TimeOfDayBucket = when (hour) {
            in 5..11 -> MORNING
            in 12..16 -> AFTERNOON
            in 17..21 -> EVENING
            else -> LATE_NIGHT
        }
    }
}

@Immutable
data class SearchResultsState(
    val songs: List<Track> = emptyList(),
    val videos: List<Track> = emptyList(),
    val albums: List<PlaylistSummary> = emptyList(),
    val artists: List<ArtistSummary> = emptyList(),
    val playlists: List<PlaylistSummary> = emptyList()
) {
    val isEmpty: Boolean
        get() = songs.isEmpty() && videos.isEmpty() && albums.isEmpty() && artists.isEmpty() && playlists.isEmpty()
}

@Immutable
data class HomeFeed(
    val topPicks: List<Track> = emptyList(),
    val recentlyPlayed: List<Track> = emptyList(),
    val quickPicks: List<Track> = emptyList(),
    val listenAgain: List<Track> = emptyList(),
    val forgottenFavorites: List<Track> = emptyList(),
    val madeForYou: List<PlaylistSummary> = emptyList(),
    val stations: List<RadioStation> = emptyList()
)

@Immutable
data class NewFeed(
    val featuredBanners: List<Track> = emptyList(),
    val latestSongs: List<Track> = emptyList(),
    val topCharts: List<Track> = emptyList(),
    val moodsAndGenres: List<MoodGenre> = emptyList()
)

@Immutable
data class ArtistDetailState(
    val artist: ArtistSummary,
    val topTracks: List<Track> = emptyList(),
    val isLoading: Boolean = true,
    val error: String? = null
)

@Immutable
data class PlaylistDetailState(
    val summary: PlaylistSummary,
    val tracks: List<Track> = emptyList(),
    val isLoading: Boolean = true,
    val error: String? = null
)
