package com.cadence.music.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.cadence.music.config.AppConfig

// TODO(Room v6):
// - Enable exportSchema = true with committed schema JSONs and migration test suite.
// - Remove duplicate PK indexes on artist_affinity(artistName) and track_stats(trackId).
// - Add composite index on play_history(trackId, timestamp).
// - Consider lastCompletedPlayAt column on track_stats and scheduled cached_lyrics TTL pruning.
// - Revisit fallbackToDestructiveMigration(dropAllTables = true) once schema export is in place.
@Database(
    entities = [
        PlayHistoryEntity::class,
        ArtistAffinityEntity::class,
        TrackStatsEntity::class,
        CandidatePoolEntity::class,
        PlaylistEntity::class,
        PlaylistTrackCrossRef::class,
        CachedLyricsEntity::class,
        SavedArtistEntity::class,
        SavedAlbumEntity::class,
        DownloadEntity::class,
        SearchHistoryEntity::class
    ],
    version = 5,
    exportSchema = false
)
abstract class CadenceDatabase : RoomDatabase() {
    abstract fun cadenceDao(): CadenceDao

    companion object {
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE playlists ADD COLUMN isPinned INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE playlists ADD COLUMN sortOrder TEXT NOT NULL DEFAULT 'CUSTOM'")
                db.execSQL("ALTER TABLE playlists ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE playlists SET updatedAt = createdAt WHERE updatedAt = 0")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE playlists ADD COLUMN coverTheme TEXT NOT NULL DEFAULT 'AUTO'")
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS saved_artists (
                        artistKey TEXT NOT NULL PRIMARY KEY,
                        name TEXT NOT NULL,
                        channelUrl TEXT NOT NULL,
                        avatarUrl TEXT NOT NULL,
                        subscriberText TEXT NOT NULL,
                        savedAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS saved_albums (
                        albumUrl TEXT NOT NULL PRIMARY KEY,
                        title TEXT NOT NULL,
                        subtitle TEXT NOT NULL,
                        artworkUrl TEXT NOT NULL,
                        trackCount INTEGER NOT NULL,
                        isPinned INTEGER NOT NULL,
                        savedAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS downloads (
                        trackId TEXT NOT NULL PRIMARY KEY,
                        title TEXT NOT NULL,
                        artist TEXT NOT NULL,
                        album TEXT NOT NULL,
                        artworkUrl TEXT NOT NULL,
                        streamPageUrl TEXT NOT NULL,
                        durationMs INTEGER NOT NULL,
                        localAudioPath TEXT NOT NULL,
                        localArtworkPath TEXT NOT NULL,
                        formatLabel TEXT NOT NULL,
                        bitrateKbps INTEGER NOT NULL,
                        fileSizeBytes INTEGER NOT NULL,
                        status TEXT NOT NULL,
                        progress INTEGER NOT NULL,
                        collectionId TEXT NOT NULL,
                        collectionTitle TEXT NOT NULL,
                        downloadedAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_downloads_status ON downloads(status)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_downloads_collectionId ON downloads(collectionId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_downloads_downloadedAt ON downloads(downloadedAt)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS search_history (
                        query TEXT NOT NULL PRIMARY KEY,
                        searchedAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_search_history_searchedAt ON search_history(searchedAt)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_artist_affinity_artistName ON artist_affinity(artistName)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_track_stats_trackId ON track_stats(trackId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_track_stats_lastPlayedAt ON track_stats(lastPlayedAt)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_track_stats_isFavorite ON track_stats(isFavorite)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_track_stats_isDisliked ON track_stats(isDisliked)")
            }
        }

        fun build(context: Context): CadenceDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                CadenceDatabase::class.java,
                AppConfig.DATABASE_NAME
            ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                .fallbackToDestructiveMigration(dropAllTables = true)
                .build()
        }
    }
}
