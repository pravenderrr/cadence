package com.cadence.music.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "play_history",
    indices = [
        Index(value = ["trackId"]),
        Index(value = ["timestamp"])
    ]
)
data class PlayHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val trackId: String,
    val title: String,
    val artist: String,
    val artworkUrl: String,
    val streamPageUrl: String,
    val durationMs: Long,
    val listenedMs: Long,
    val completionRatio: Float,
    val wasSkippedEarly: Boolean,
    val timestamp: Long,
    val timeOfDayBucket: String,
    val source: String
)

@Entity(
    tableName = "artist_affinity",
    indices = [Index(value = ["artistName"])]
)
data class ArtistAffinityEntity(
    @PrimaryKey val artistName: String,
    val affinityScore: Double = 0.0,
    val playCount: Int = 0,
    val skipCount: Int = 0,
    val likeCount: Int = 0,
    val lastPlayedAt: Long = 0L
)

@Entity(
    tableName = "track_stats",
    indices = [
        Index(value = ["trackId"]),
        Index(value = ["lastPlayedAt"]),
        Index(value = ["isFavorite"]),
        Index(value = ["isDisliked"])
    ]
)
data class TrackStatsEntity(
    @PrimaryKey val trackId: String,
    val title: String,
    val artist: String,
    val artworkUrl: String,
    val streamPageUrl: String,
    val durationMs: Long,
    val playCount: Int = 0,
    val fullPlayCount: Int = 0,
    val earlySkipCount: Int = 0,
    val repeatCount: Int = 0,
    val baseScore: Double = 0.0,
    val isFavorite: Boolean = false,
    val isDisliked: Boolean = false,
    val preferredBucket: String = "",
    val lastPlayedAt: Long = 0L
)

@Entity(
    tableName = "candidate_pool",
    indices = [Index(value = ["seedTrackId"]), Index(value = ["discoveredAt"])]
)
data class CandidatePoolEntity(
    @PrimaryKey val trackId: String,
    val title: String,
    val artist: String,
    val artworkUrl: String,
    val streamPageUrl: String,
    val durationMs: Long,
    val seedTrackId: String,
    val seedArtist: String,
    val discoveredAt: Long
)

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val description: String = "",
    val coverUrl: String = "",
    val coverTheme: String = "AUTO",
    val isPinned: Boolean = false,
    val sortOrder: String = "CUSTOM",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "playlist_tracks",
    primaryKeys = ["playlistId", "trackId"],
    foreignKeys = [
        ForeignKey(
            entity = PlaylistEntity::class,
            parentColumns = ["id"],
            childColumns = ["playlistId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["playlistId"]), Index(value = ["trackId"])]
)
data class PlaylistTrackCrossRef(
    val playlistId: Long,
    val trackId: String,
    val title: String,
    val artist: String,
    val artworkUrl: String,
    val streamPageUrl: String,
    val durationMs: Long,
    val addedAt: Long = System.currentTimeMillis(),
    val position: Int = 0
)

@Entity(tableName = "cached_lyrics")
data class CachedLyricsEntity(
    @PrimaryKey val cacheKey: String,
    val trackId: String,
    val syncedLyrics: String?,
    val plainLyrics: String?,
    val isInstrumental: Boolean,
    val fetchedAt: Long
)

data class PlaylistTrackCount(
    val playlistId: Long,
    val trackCount: Int
)

@Entity(tableName = "saved_artists")
data class SavedArtistEntity(
    @PrimaryKey val artistKey: String,
    val name: String,
    val channelUrl: String = "",
    val avatarUrl: String = "",
    val subscriberText: String = "",
    val savedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "saved_albums")
data class SavedAlbumEntity(
    @PrimaryKey val albumUrl: String,
    val title: String,
    val subtitle: String = "",
    val artworkUrl: String = "",
    val trackCount: Int = 0,
    val isPinned: Boolean = false,
    val savedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "downloads",
    indices = [
        Index(value = ["status"]),
        Index(value = ["collectionId"]),
        Index(value = ["downloadedAt"])
    ]
)
data class DownloadEntity(
    @PrimaryKey val trackId: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val artworkUrl: String = "",
    val streamPageUrl: String = "",
    val durationMs: Long = 0L,
    val localAudioPath: String = "",
    val localArtworkPath: String = "",
    val formatLabel: String = "",
    val bitrateKbps: Int = 0,
    val fileSizeBytes: Long = 0L,
    val status: String = "QUEUED",
    val progress: Int = 0,
    val collectionId: String = "",
    val collectionTitle: String = "",
    val downloadedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "search_history",
    indices = [Index(value = ["searchedAt"])]
)
data class SearchHistoryEntity(
    @PrimaryKey val query: String,
    val searchedAt: Long = System.currentTimeMillis()
)
