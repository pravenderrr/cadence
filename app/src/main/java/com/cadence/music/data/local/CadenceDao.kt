package com.cadence.music.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface CadenceDao {

    // Play History
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHistory(entry: PlayHistoryEntity)

    @Query("DELETE FROM play_history WHERE trackId = :trackId")
    suspend fun deleteHistoryByTrackId(trackId: String)

    /**
     * Zero-migration-risk atomic deduplication: keeps strictly the single latest
     * play entry per trackId so History and Recently Played never show duplicates.
     */
    @Transaction
    suspend fun upsertLatestHistory(entry: PlayHistoryEntity) {
        deleteHistoryByTrackId(entry.trackId)
        insertHistory(entry)
    }

    /**
     * One-time startup cleanup keeping only the single row with the highest timestamp
     * (tie-broken by highest id) for each trackId.
     */
    @Query(
        """
        DELETE FROM play_history
        WHERE id NOT IN (
            SELECT MAX(p1.id) FROM play_history p1
            WHERE p1.timestamp = (
                SELECT MAX(p2.timestamp) FROM play_history p2 WHERE p2.trackId = p1.trackId
            )
            GROUP BY p1.trackId
        )
        """
    )
    suspend fun deduplicateHistory()

    @Query("SELECT * FROM play_history ORDER BY timestamp DESC LIMIT :limit")
    fun observeRecentHistory(limit: Int = 60): Flow<List<PlayHistoryEntity>>

    @Query("SELECT * FROM play_history ORDER BY timestamp DESC LIMIT :limit")
    suspend fun getRecentHistory(limit: Int = 60): List<PlayHistoryEntity>

    @Query("SELECT COUNT(*) FROM play_history WHERE trackId = :trackId AND timestamp >= :since")
    suspend fun countPlaysSince(trackId: String, since: Long): Int

    @Query("SELECT COUNT(*) FROM play_history WHERE trackId = :trackId AND timestamp >= :since AND wasSkippedEarly = 0")
    suspend fun countCompletedPlaysSince(trackId: String, since: Long): Int

    @Query("SELECT DISTINCT trackId FROM play_history WHERE timestamp >= :since")
    suspend fun getTrackIdsPlayedSince(since: Long): List<String>

    @Query("DELETE FROM play_history")
    suspend fun clearHistory()

    // Search History
    @Query("SELECT * FROM search_history ORDER BY searchedAt DESC LIMIT :limit")
    fun observeRecentSearches(limit: Int = 12): Flow<List<SearchHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSearchHistory(entry: SearchHistoryEntity)

    @Query("DELETE FROM search_history WHERE query = :query")
    suspend fun deleteSearchHistory(query: String)

    @Query("DELETE FROM search_history")
    suspend fun clearSearchHistory()

    // Artist Affinity
    @Query("SELECT * FROM artist_affinity WHERE artistName = :artistName LIMIT 1")
    suspend fun getArtistAffinity(artistName: String): ArtistAffinityEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertArtistAffinity(entity: ArtistAffinityEntity)

    @Query("SELECT * FROM artist_affinity")
    suspend fun getAllArtistAffinities(): List<ArtistAffinityEntity>

    // Track Stats & Favorites
    @Query("SELECT * FROM track_stats WHERE trackId = :trackId LIMIT 1")
    suspend fun getTrackStats(trackId: String): TrackStatsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTrackStats(entity: TrackStatsEntity)

    @Query("SELECT * FROM track_stats WHERE isDisliked = 0 ORDER BY lastPlayedAt DESC")
    suspend fun getAllActiveTrackStats(): List<TrackStatsEntity>

    @Query("SELECT * FROM track_stats WHERE isDisliked = 1")
    suspend fun getDislikedTracks(): List<TrackStatsEntity>

    @Query("SELECT * FROM track_stats WHERE isFavorite = 1 AND isDisliked = 0 ORDER BY lastPlayedAt DESC")
    fun observeFavorites(): Flow<List<TrackStatsEntity>>

    @Query("SELECT * FROM track_stats WHERE isFavorite = 1 AND isDisliked = 0 ORDER BY lastPlayedAt DESC")
    suspend fun getFavorites(): List<TrackStatsEntity>

    @Query("SELECT * FROM track_stats WHERE isFavorite = 1 AND isDisliked = 0 AND lastPlayedAt > 0 AND lastPlayedAt < :olderThan ORDER BY baseScore DESC LIMIT :limit")
    suspend fun getForgottenFavorites(olderThan: Long, limit: Int = 20): List<TrackStatsEntity>

    @Query("SELECT * FROM track_stats WHERE isDisliked = 0 AND playCount >= 1 AND lastPlayedAt >= :since ORDER BY (fullPlayCount * 2 + repeatCount * 3 - earlySkipCount * 2) DESC LIMIT :limit")
    suspend fun getListenAgainCandidates(since: Long, limit: Int = 20): List<TrackStatsEntity>

    @Query("SELECT trackId FROM track_stats WHERE isFavorite = 1")
    fun observeFavoriteIds(): Flow<List<String>>

    @Query("SELECT isFavorite FROM track_stats WHERE trackId = :trackId LIMIT 1")
    suspend fun isTrackFavorite(trackId: String): Boolean?

    // Candidate Pool
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCandidates(entries: List<CandidatePoolEntity>)

    @Query("SELECT * FROM candidate_pool ORDER BY discoveredAt DESC LIMIT :limit")
    suspend fun getCandidates(limit: Int = 200): List<CandidatePoolEntity>

    @Query("DELETE FROM candidate_pool WHERE trackId IN (SELECT trackId FROM candidate_pool ORDER BY discoveredAt ASC LIMIT :excess)")
    suspend fun trimOldCandidates(excess: Int)

    @Query("SELECT COUNT(*) FROM candidate_pool")
    suspend fun countCandidates(): Int

    @Query("DELETE FROM candidate_pool WHERE trackId IN (:ids)")
    suspend fun deleteCandidatesByIds(ids: List<String>)

    // Playlists
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylist(playlist: PlaylistEntity): Long

    @Update
    suspend fun updatePlaylist(playlist: PlaylistEntity)

    @Query("DELETE FROM playlists WHERE id = :playlistId")
    suspend fun deletePlaylist(playlistId: Long)

    @Query("SELECT * FROM playlists ORDER BY isPinned DESC, updatedAt DESC, createdAt DESC")
    fun observePlaylists(): Flow<List<PlaylistEntity>>

    @Query("SELECT * FROM playlists WHERE id = :playlistId LIMIT 1")
    suspend fun getPlaylistById(playlistId: Long): PlaylistEntity?

    @Query("UPDATE playlists SET isPinned = :pinned, updatedAt = :now WHERE id = :playlistId")
    suspend fun setPlaylistPinned(playlistId: Long, pinned: Boolean, now: Long = System.currentTimeMillis())

    @Query("UPDATE playlists SET sortOrder = :sortOrder, updatedAt = :now WHERE id = :playlistId")
    suspend fun setPlaylistSortOrder(playlistId: Long, sortOrder: String, now: Long = System.currentTimeMillis())

    @Query("UPDATE playlists SET name = :name, description = :description, updatedAt = :now WHERE id = :playlistId")
    suspend fun renamePlaylist(playlistId: Long, name: String, description: String, now: Long = System.currentTimeMillis())

    @Query("UPDATE playlists SET coverTheme = :coverTheme, updatedAt = :now WHERE id = :playlistId")
    suspend fun setPlaylistCoverTheme(playlistId: Long, coverTheme: String, now: Long = System.currentTimeMillis())

    @Query("UPDATE playlists SET updatedAt = :now WHERE id = :playlistId")
    suspend fun touchPlaylistUpdatedAt(playlistId: Long, now: Long = System.currentTimeMillis())

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addTrackToPlaylist(ref: PlaylistTrackCrossRef)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addTracksToPlaylist(refs: List<PlaylistTrackCrossRef>)

    @Query("SELECT * FROM playlist_tracks WHERE playlistId = :playlistId ORDER BY position ASC, addedAt DESC")
    suspend fun getPlaylistTrackRefs(playlistId: Long): List<PlaylistTrackCrossRef>

    @Query("DELETE FROM playlist_tracks WHERE playlistId = :playlistId AND trackId = :trackId")
    suspend fun removeTrackFromPlaylist(playlistId: Long, trackId: String)

    @Query("DELETE FROM playlist_tracks WHERE playlistId = :playlistId AND trackId IN (:trackIds)")
    suspend fun removeTracksFromPlaylist(playlistId: Long, trackIds: List<String>)

    @Query("UPDATE playlist_tracks SET position = :position WHERE playlistId = :playlistId AND trackId = :trackId")
    suspend fun updatePlaylistTrackPosition(playlistId: Long, trackId: String, position: Int)

    @Query("SELECT playlistId FROM playlist_tracks WHERE trackId = :trackId")
    suspend fun getPlaylistIdsContainingTrack(trackId: String): List<Long>

    @Query("SELECT playlistId, COUNT(*) AS trackCount FROM playlist_tracks GROUP BY playlistId")
    fun observePlaylistTrackCounts(): Flow<List<PlaylistTrackCount>>

    @Query("SELECT * FROM playlist_tracks ORDER BY position ASC, addedAt DESC")
    fun observeAllPlaylistTrackRefs(): Flow<List<PlaylistTrackCrossRef>>

    @Query("SELECT * FROM playlist_tracks WHERE playlistId = :playlistId ORDER BY position ASC, addedAt DESC")
    fun observePlaylistTracks(playlistId: Long): Flow<List<PlaylistTrackCrossRef>>

    @Query("SELECT COUNT(*) FROM playlist_tracks WHERE playlistId = :playlistId")
    suspend fun countPlaylistTracks(playlistId: Long): Int

    // Cached Lyrics
    @Query("SELECT * FROM cached_lyrics WHERE cacheKey = :cacheKey LIMIT 1")
    suspend fun getCachedLyrics(cacheKey: String): CachedLyricsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCachedLyrics(entity: CachedLyricsEntity)

    @Query("DELETE FROM cached_lyrics")
    suspend fun clearLyricsCache()

    @Query("DELETE FROM candidate_pool")
    suspend fun clearCandidates()

    @Query("DELETE FROM artist_affinity")
    suspend fun clearArtistAffinities()

    @Query("DELETE FROM track_stats WHERE isFavorite = 0")
    suspend fun clearNonFavoriteTrackStats()

    @Query("UPDATE track_stats SET playCount = 0, fullPlayCount = 0, earlySkipCount = 0, repeatCount = 0, lastPlayedAt = 0 WHERE isFavorite = 1")
    suspend fun resetFavoriteHistoryCounters()

    /**
     * Atomic selective history reset:
     * - Deletes all PlayHistoryEntity, SearchHistoryEntity, CandidatePoolEntity, ArtistAffinityEntity
     * - Deletes non-favorite TrackStatsEntity rows
     * - Keeps favorite TrackStatsEntity rows with isFavorite = true intact, resetting only transient counters
     * - Strictly preserves playlists, playlist tracks, saved albums, saved artists, and downloads
     */
    @Transaction
    suspend fun clearHistorySelectively() {
        clearHistory()
        clearSearchHistory()
        clearCandidates()
        clearArtistAffinities()
        clearNonFavoriteTrackStats()
        resetFavoriteHistoryCounters()
    }

    // Saved Artists (explicit user saves only)
    @Query("SELECT * FROM saved_artists ORDER BY savedAt DESC")
    fun observeSavedArtists(): Flow<List<SavedArtistEntity>>

    @Query("SELECT artistKey FROM saved_artists")
    fun observeSavedArtistKeys(): Flow<List<String>>

    @Query("SELECT * FROM saved_artists WHERE artistKey = :artistKey LIMIT 1")
    suspend fun getSavedArtist(artistKey: String): SavedArtistEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSavedArtist(entity: SavedArtistEntity)

    @Query("DELETE FROM saved_artists WHERE artistKey = :artistKey")
    suspend fun deleteSavedArtist(artistKey: String)

    // Saved Albums (explicit user saves with pinning)
    @Query("SELECT * FROM saved_albums ORDER BY isPinned DESC, savedAt DESC")
    fun observeSavedAlbums(): Flow<List<SavedAlbumEntity>>

    @Query("SELECT * FROM saved_albums WHERE albumUrl = :albumUrl LIMIT 1")
    suspend fun getSavedAlbum(albumUrl: String): SavedAlbumEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSavedAlbum(entity: SavedAlbumEntity)

    @Query("UPDATE saved_albums SET isPinned = :pinned WHERE albumUrl = :albumUrl")
    suspend fun setSavedAlbumPinned(albumUrl: String, pinned: Boolean)

    @Query("DELETE FROM saved_albums WHERE albumUrl = :albumUrl")
    suspend fun deleteSavedAlbum(albumUrl: String)

    // Offline Downloads
    @Query("SELECT * FROM downloads ORDER BY downloadedAt DESC")
    fun observeAllDownloads(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE status = 'COMPLETED' ORDER BY downloadedAt DESC")
    fun observeCompletedDownloads(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads")
    suspend fun getAllDownloads(): List<DownloadEntity>

    @Query("SELECT * FROM downloads WHERE trackId = :trackId LIMIT 1")
    suspend fun getDownloadById(trackId: String): DownloadEntity?

    @Query("SELECT * FROM downloads WHERE trackId IN (:trackIds)")
    suspend fun getDownloadsByIds(trackIds: List<String>): List<DownloadEntity>

    @Query("SELECT * FROM downloads WHERE trackId = :trackId AND status = 'COMPLETED' LIMIT 1")
    suspend fun getCompletedDownload(trackId: String): DownloadEntity?

    @Query("SELECT * FROM downloads WHERE collectionId = :collectionId")
    suspend fun getDownloadsByCollection(collectionId: String): List<DownloadEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDownload(entity: DownloadEntity)

    @Query("UPDATE downloads SET status = :status, progress = :progress WHERE trackId = :trackId")
    suspend fun updateDownloadProgress(trackId: String, status: String, progress: Int)

    @Query("DELETE FROM downloads WHERE trackId = :trackId")
    suspend fun deleteDownload(trackId: String)

    @Query("DELETE FROM downloads WHERE collectionId = :collectionId")
    suspend fun deleteDownloadsByCollection(collectionId: String)

    @Query("DELETE FROM downloads")
    suspend fun deleteAllDownloads()

    @Query("SELECT COALESCE(SUM(fileSizeBytes), 0) FROM downloads WHERE status = 'COMPLETED'")
    fun observeTotalDownloadBytes(): Flow<Long>
}
