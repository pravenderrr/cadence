package com.cadence.music.data.recommender

import androidx.room.withTransaction
import com.cadence.music.config.AppConfig
import com.cadence.music.data.local.ArtistAffinityEntity
import com.cadence.music.data.local.CadenceDao
import com.cadence.music.data.local.CadenceDatabase
import com.cadence.music.data.local.CandidatePoolEntity
import com.cadence.music.data.local.PlayHistoryEntity
import com.cadence.music.data.local.TrackStatsEntity
import com.cadence.music.data.model.ContentSourceMode
import com.cadence.music.data.model.TimeOfDayBucket
import com.cadence.music.data.model.Track
import com.cadence.music.util.TrackContentFilter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Calendar
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max

/**
 * Full on-device weighted behavioral recommendation engine.
 *
 * Tracks play completions, early skips (<30s), repeats (<24h), favorites, and dislikes.
 * Applies exponential time decay and a strict 3-hour repeat cooldown.
 *
 * Formula:
 * Score = (ArtistAffinity * 0.35)
 *       + (CompletionRateScore * 0.25)
 *       + (TimeOfDayContextBoost * 0.15)
 *       + (RecencyDecay * 0.15)
 *       + (NoveltyDiscoveryBoost * 0.10)
 */
class RecommendationEngine(
    private val database: CadenceDatabase,
    private val dao: CadenceDao = database.cadenceDao()
) {
    private val decayLambda: Double = ln(2.0) / AppConfig.HALF_LIFE_DAYS

    fun currentBucket(): TimeOfDayBucket {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return TimeOfDayBucket.fromHour(hour)
    }

    suspend fun recordPlaybackSession(
        track: Track,
        listenedMs: Long,
        source: String
    ) = withContext(Dispatchers.IO) {
        if (listenedMs < 3_000L && track.durationMs > 10_000L) return@withContext

        val now = System.currentTimeMillis()
        val bucket = currentBucket().name
        val safeDuration = max(track.durationMs, 1L)
        val completionRatio = (listenedMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
        val wasEarlySkip = listenedMs < AppConfig.EARLY_SKIP_THRESHOLD_MS &&
            completionRatio < AppConfig.FULL_LISTEN_RATIO
        val wasFullListen = completionRatio >= AppConfig.FULL_LISTEN_RATIO

        // TODO(Room v6): Track lastCompletedPlayAt column directly on track_stats to avoid scanning play_history.
        database.withTransaction {
            val recentNonSkipPlays = dao.countCompletedPlaysSince(track.id, now - AppConfig.REPEAT_WINDOW_MS)
            val isRepeat = shouldAwardRepeatBoost(recentNonSkipPlays, wasEarlySkip)

            dao.upsertLatestHistory(
                PlayHistoryEntity(
                    trackId = track.id,
                    title = track.title,
                    artist = track.artist,
                    artworkUrl = track.artworkUrl,
                    streamPageUrl = track.streamPageUrl,
                    durationMs = track.durationMs,
                    listenedMs = listenedMs,
                    completionRatio = completionRatio,
                    wasSkippedEarly = wasEarlySkip,
                    timestamp = now,
                    timeOfDayBucket = bucket,
                    source = source
                )
            )

            // Update TrackStats
            val existingTrack = dao.getTrackStats(track.id)
            val trackDelta = when {
                wasEarlySkip -> AppConfig.SCORE_EARLY_SKIP_TRACK
                isRepeat -> AppConfig.SCORE_REPEAT_BOOST + if (wasFullListen) AppConfig.SCORE_FULL_LISTEN_TRACK else 0.0
                wasFullListen -> AppConfig.SCORE_FULL_LISTEN_TRACK
                else -> completionRatio * 1.5
            }
            val updatedTrack = TrackStatsEntity(
                trackId = track.id,
                title = track.title,
                artist = track.artist,
                artworkUrl = track.artworkUrl.ifBlank { existingTrack?.artworkUrl.orEmpty() },
                streamPageUrl = track.streamPageUrl.ifBlank { existingTrack?.streamPageUrl.orEmpty() },
                durationMs = if (track.durationMs > 0) track.durationMs else (existingTrack?.durationMs ?: 0L),
                playCount = (existingTrack?.playCount ?: 0) + 1,
                fullPlayCount = (existingTrack?.fullPlayCount ?: 0) + if (wasFullListen) 1 else 0,
                earlySkipCount = (existingTrack?.earlySkipCount ?: 0) + if (wasEarlySkip) 1 else 0,
                repeatCount = (existingTrack?.repeatCount ?: 0) + if (isRepeat) 1 else 0,
                baseScore = (existingTrack?.baseScore ?: 0.0) + trackDelta,
                isFavorite = existingTrack?.isFavorite ?: track.isFavorite,
                isDisliked = existingTrack?.isDisliked ?: false,
                preferredBucket = if (wasFullListen) bucket else (existingTrack?.preferredBucket ?: bucket),
                lastPlayedAt = now
            )
            dao.upsertTrackStats(updatedTrack)

            // Update ArtistAffinity
            val existingArtist = dao.getArtistAffinity(track.artist)
            val artistDelta = when {
                wasEarlySkip -> AppConfig.SCORE_EARLY_SKIP_ARTIST
                wasFullListen -> AppConfig.SCORE_FULL_LISTEN_ARTIST
                else -> 0.5 * completionRatio
            }
            dao.upsertArtistAffinity(
                ArtistAffinityEntity(
                    artistName = track.artist,
                    affinityScore = (existingArtist?.affinityScore ?: 0.0) + artistDelta,
                    playCount = (existingArtist?.playCount ?: 0) + 1,
                    skipCount = (existingArtist?.skipCount ?: 0) + if (wasEarlySkip) 1 else 0,
                    likeCount = existingArtist?.likeCount ?: 0,
                    lastPlayedAt = now
                )
            )
        }
    }

    suspend fun toggleFavorite(track: Track): Boolean = withContext(Dispatchers.IO) {
        database.withTransaction {
            val existing = dao.getTrackStats(track.id)
            val newFav = !(existing?.isFavorite ?: track.isFavorite)
            val boost = if (newFav) AppConfig.SCORE_FAVORITE_BOOST else -AppConfig.SCORE_FAVORITE_BOOST
            val now = System.currentTimeMillis()
            dao.upsertTrackStats(
                TrackStatsEntity(
                    trackId = track.id,
                    title = track.title,
                    artist = track.artist,
                    artworkUrl = track.artworkUrl.ifBlank { existing?.artworkUrl.orEmpty() },
                    streamPageUrl = track.streamPageUrl.ifBlank { existing?.streamPageUrl.orEmpty() },
                    durationMs = if (track.durationMs > 0) track.durationMs else (existing?.durationMs ?: 0L),
                    playCount = existing?.playCount ?: 0,
                    fullPlayCount = existing?.fullPlayCount ?: 0,
                    earlySkipCount = existing?.earlySkipCount ?: 0,
                    repeatCount = existing?.repeatCount ?: 0,
                    baseScore = (existing?.baseScore ?: 0.0) + boost,
                    isFavorite = newFav,
                    isDisliked = if (newFav) false else (existing?.isDisliked ?: false),
                    preferredBucket = existing?.preferredBucket ?: currentBucket().name,
                    lastPlayedAt = existing?.lastPlayedAt ?: now
                )
            )

            val artist = dao.getArtistAffinity(track.artist)
            dao.upsertArtistAffinity(
                ArtistAffinityEntity(
                    artistName = track.artist,
                    affinityScore = (artist?.affinityScore ?: 0.0) + if (newFav) 3.0 else -3.0,
                    playCount = artist?.playCount ?: 0,
                    skipCount = artist?.skipCount ?: 0,
                    likeCount = ((artist?.likeCount ?: 0) + if (newFav) 1 else -1).coerceAtLeast(0),
                    lastPlayedAt = now
                )
            )
            newFav
        }
    }

    suspend fun dislikeTrack(track: Track) = withContext(Dispatchers.IO) {
        database.withTransaction {
            val existing = dao.getTrackStats(track.id)
            dao.upsertTrackStats(
                TrackStatsEntity(
                    trackId = track.id,
                    title = track.title,
                    artist = track.artist,
                    artworkUrl = track.artworkUrl.ifBlank { existing?.artworkUrl.orEmpty() },
                    streamPageUrl = track.streamPageUrl.ifBlank { existing?.streamPageUrl.orEmpty() },
                    durationMs = if (track.durationMs > 0) track.durationMs else (existing?.durationMs ?: 0L),
                    playCount = existing?.playCount ?: 0,
                    fullPlayCount = existing?.fullPlayCount ?: 0,
                    earlySkipCount = (existing?.earlySkipCount ?: 0) + 1,
                    repeatCount = existing?.repeatCount ?: 0,
                    baseScore = (existing?.baseScore ?: 0.0) - 10.0,
                    isFavorite = false,
                    isDisliked = true,
                    preferredBucket = existing?.preferredBucket.orEmpty(),
                    lastPlayedAt = System.currentTimeMillis()
                )
            )
        }
    }

    suspend fun ingestCandidates(seedTrack: Track, related: List<Track>) = withContext(Dispatchers.IO) {
        if (related.isEmpty()) return@withContext
        val now = System.currentTimeMillis()
        val entities = related.map { item ->
            CandidatePoolEntity(
                trackId = item.id,
                title = item.title,
                artist = item.artist,
                artworkUrl = item.artworkUrl,
                streamPageUrl = item.streamPageUrl,
                durationMs = item.durationMs,
                seedTrackId = seedTrack.id,
                seedArtist = seedTrack.artist,
                discoveredAt = now
            )
        }
        dao.upsertCandidates(entities)

        val count = dao.countCandidates()
        if (count > AppConfig.MAX_CANDIDATE_POOL) {
            dao.trimOldCandidates(count - AppConfig.MAX_CANDIDATE_POOL)
        }
    }

    /**
     * Persists newly discovered filtered tracks into the separate `candidate_pool` table
     * (never touches `track_stats` or `artist_affinity`), refreshing `discoveredAt` so
     * `trimOldCandidates` always evicts oldest entries rather than newly fetched songs.
     */
    suspend fun ingestDiscoveryCandidates(
        tracks: List<Track>,
        seedLabel: String = "discovery"
    ) = withContext(Dispatchers.IO) {
        val clean = tracks.filter { it.id.isNotBlank() }.distinctBy { it.id }
        if (clean.isEmpty()) return@withContext
        val now = System.currentTimeMillis()
        val entities = clean.map { item ->
            CandidatePoolEntity(
                trackId = item.id,
                title = item.title,
                artist = item.artist,
                artworkUrl = item.artworkUrl,
                streamPageUrl = item.streamPageUrl,
                durationMs = item.durationMs,
                seedTrackId = seedLabel,
                seedArtist = item.artist,
                discoveredAt = now
            )
        }
        dao.upsertCandidates(entities)

        val count = dao.countCandidates()
        if (count > AppConfig.MAX_CANDIDATE_POOL) {
            dao.trimOldCandidates(count - AppConfig.MAX_CANDIDATE_POOL)
        }
    }

    suspend fun getTopArtistNames(limit: Int = 8): List<String> = withContext(Dispatchers.IO) {
        val fromAffinity = dao.getAllArtistAffinities()
            .sortedByDescending { it.affinityScore }
            .map { it.artistName.trim() }
            .filter { it.isNotBlank() && !it.equals("Unknown Artist", ignoreCase = true) }
        val fromFavorites = dao.getFavorites()
            .map { it.artist.trim() }
            .filter { it.isNotBlank() && !it.equals("Unknown Artist", ignoreCase = true) }
        (fromAffinity + fromFavorites)
            .map { it.removeSuffix(" - Topic").trim() }
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase() }
            .take(limit)
    }

    suspend fun getCandidateTracks(
        contentSourceMode: ContentSourceMode = ContentSourceMode.OFFICIAL_MUSIC_ONLY,
        limit: Int = AppConfig.MAX_CANDIDATE_POOL
    ): List<Track> = withContext(Dispatchers.IO) {
        val dislikedIds = dao.getDislikedTracks().map { it.trackId }.toSet()
        val raw = dao.getCandidates(limit).map { it.toTrack() }
        TrackContentFilter.filterTracksWithStats(
            railName = "candidate_pool_fallback",
            tracks = raw,
            mode = contentSourceMode,
            isCacheRead = true
        ).tracks.filter { it.id !in dislikedIds }
    }

    suspend fun getTrackBaseScores(tracks: List<Track>): Map<String, Double> = withContext(Dispatchers.IO) {
        if (tracks.isEmpty()) return@withContext emptyMap()
        val now = System.currentTimeMillis()
        val bucket = currentBucket().name
        val artistMap = dao.getAllArtistAffinities().associateBy { it.artistName.lowercase() }
        val statsMap = dao.getAllActiveTrackStats().associateBy { it.trackId }
        tracks.associate { track ->
            track.id to computeScore(
                track = track,
                stat = statsMap[track.id],
                artistAffinity = artistMap[track.artist.lowercase()],
                bucket = bucket,
                now = now
            )
        }
    }

    suspend fun getDislikedTrackIds(): Set<String> = withContext(Dispatchers.IO) {
        dao.getDislikedTracks().map { it.trackId }.toSet()
    }

    /**
     * One-time non-destructive cleanup of stale music video entries from candidate_pool
     * while leaving play_history, track_stats, playlists, likes, and downloads untouched.
     */
    suspend fun pruneVideoCandidatesOnce(): Int = withContext(Dispatchers.IO) {
        val candidates = dao.getCandidates(AppConfig.MAX_CANDIDATE_POOL)
        val toRemove = candidates.filter { cand ->
            !TrackContentFilter.evaluateTrack(
                title = cand.title,
                artist = cand.artist,
                artworkUrl = cand.artworkUrl,
                durationSec = if (cand.durationMs > 0L) cand.durationMs / 1000L else -1L,
                mode = ContentSourceMode.OFFICIAL_MUSIC_ONLY,
                isCacheRead = true
            ).allowed
        }.map { it.trackId }
        if (toRemove.isNotEmpty()) {
            toRemove.chunked(50).forEach { batch ->
                dao.deleteCandidatesByIds(batch)
            }
        }
        toRemove.size
    }

    suspend fun rankTracks(
        discoveryFallback: List<Track>,
        applyCooldown: Boolean = true,
        cooldownHours: Int = 3,
        limit: Int = AppConfig.MAX_QUICK_PICKS,
        contentSourceMode: ContentSourceMode = ContentSourceMode.OFFICIAL_MUSIC_ONLY
    ): List<Track> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val bucket = currentBucket().name
        val dislikedIds = dao.getDislikedTracks().map { it.trackId }.toSet()
        val cooldownMs = cooldownHours.coerceAtLeast(0) * 60L * 60L * 1000L
        val cooldownIds = if (applyCooldown && cooldownMs > 0L) {
            dao.getTrackIdsPlayedSince(now - cooldownMs).toSet()
        } else {
            emptySet()
        }

        val artistMap = dao.getAllArtistAffinities().associateBy { it.artistName.lowercase() }
        val statsMap = dao.getAllActiveTrackStats().associateBy { it.trackId }
        val candidates = dao.getCandidates(AppConfig.MAX_CANDIDATE_POOL)

        val merged = linkedMapOf<String, Track>()
        statsMap.values.forEach { stat ->
            merged[stat.trackId] = stat.toTrack()
        }
        candidates.forEach { cand ->
            merged.putIfAbsent(cand.trackId, cand.toTrack())
        }
        discoveryFallback.forEach { disc ->
            merged.putIfAbsent(disc.id, disc)
        }

        val modeFiltered = TrackContentFilter.filterTracksWithStats(
            railName = "rec_rank_pool",
            tracks = merged.values.toList(),
            mode = contentSourceMode,
            isCacheRead = true
        ).tracks
        val filtered = modeFiltered.filter { it.id !in dislikedIds }
        val preferred = if (applyCooldown && cooldownMs > 0L) {
            val notCooling = filtered.filter { it.id !in cooldownIds }
            if (notCooling.size >= limit / 2) notCooling else filtered
        } else {
            filtered
        }

        preferred
            .sortedByDescending { track ->
                computeScore(
                    track = track,
                    stat = statsMap[track.id],
                    artistAffinity = artistMap[track.artist.lowercase()],
                    bucket = bucket,
                    now = now
                )
            }
            .take(limit)
    }

    suspend fun getListenAgain(
        limit: Int = 12,
        contentSourceMode: ContentSourceMode = ContentSourceMode.OFFICIAL_MUSIC_ONLY
    ): List<Track> = withContext(Dispatchers.IO) {
        val since = System.currentTimeMillis() - AppConfig.LISTEN_AGAIN_WINDOW_MS
        val raw = dao.getListenAgainCandidates(since, limit * 2).map { it.toTrack() }
        TrackContentFilter.filterTracksWithStats(
            railName = "listen_again",
            tracks = raw,
            mode = contentSourceMode,
            isCacheRead = true
        ).tracks.take(limit)
    }

    suspend fun getForgottenFavorites(
        limit: Int = 12,
        contentSourceMode: ContentSourceMode = ContentSourceMode.OFFICIAL_MUSIC_ONLY
    ): List<Track> = withContext(Dispatchers.IO) {
        val olderThan = System.currentTimeMillis() - AppConfig.FORGOTTEN_FAVORITE_MIN_AGE_MS
        val raw = dao.getForgottenFavorites(olderThan, limit * 2).map { it.toTrack() }
        TrackContentFilter.filterTracksWithStats(
            railName = "forgotten_favorites",
            tracks = raw,
            mode = contentSourceMode,
            isCacheRead = true
        ).tracks.take(limit)
    }

    suspend fun pickAutoplayQueue(
        relatedPool: List<Track>,
        excludeIds: Set<String>,
        cooldownHours: Int = 3,
        limit: Int = AppConfig.AUTOPLAY_BATCH_SIZE
    ): List<Track> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val bucket = currentBucket().name
        val dislikedIds = dao.getDislikedTracks().map { it.trackId }.toSet()
        val cooldownMs = cooldownHours.coerceAtLeast(0) * 60L * 60L * 1000L
        val cooldownIds = if (cooldownMs > 0L) {
            dao.getTrackIdsPlayedSince(now - cooldownMs).toSet()
        } else {
            emptySet()
        }
        val artistMap = dao.getAllArtistAffinities().associateBy { it.artistName.lowercase() }
        val statsMap = dao.getAllActiveTrackStats().associateBy { it.trackId }

        val candidatePool = (relatedPool + dao.getCandidates(80).map { it.toTrack() })
            .distinctBy { it.id }
            .filter { it.id !in dislikedIds && it.id !in excludeIds }

        val fresh = if (cooldownMs > 0L) candidatePool.filter { it.id !in cooldownIds } else candidatePool
        val finalPool = if (fresh.size >= 3) fresh else candidatePool

        finalPool
            .sortedByDescending { track ->
                computeScore(
                    track = track,
                    stat = statsMap[track.id],
                    artistAffinity = artistMap[track.artist.lowercase()],
                    bucket = bucket,
                    now = now
                )
            }
            .take(limit)
    }

    /**
     * Picks up to [limit] distinct seed tracks (most recent full/played + favorites)
     * to seed live YouTube Music Radio Mixes on the Home screen.
     */
    suspend fun getHomeSeedTracks(
        limit: Int = 3,
        contentSourceMode: ContentSourceMode = ContentSourceMode.OFFICIAL_MUSIC_ONLY,
        refreshGeneration: Int = 0
    ): List<Track> = withContext(Dispatchers.IO) {
        val dislikedIds = dao.getDislikedTracks().map { it.trackId }.toSet()
        val recent = dao.getRecentHistory(30)
            .filter { !it.wasSkippedEarly && it.trackId !in dislikedIds }
            .distinctBy { it.trackId }
            .map {
                Track(
                    id = it.trackId,
                    title = it.title,
                    artist = it.artist,
                    artworkUrl = it.artworkUrl,
                    durationMs = it.durationMs,
                    streamPageUrl = it.streamPageUrl
                )
            }
            .let {
                TrackContentFilter.filterTracksWithStats(
                    railName = "home_seed_recent",
                    tracks = it,
                    mode = contentSourceMode,
                    isCacheRead = true
                ).tracks
            }
        val favorites = dao.getFavorites()
            .filter { it.trackId !in dislikedIds }
            .map { it.toTrack() }
            .let {
                TrackContentFilter.filterTracksWithStats(
                    railName = "home_seed_favorites",
                    tracks = it,
                    mode = contentSourceMode,
                    isCacheRead = true
                ).tracks
            }

        // Interleave recent & favorite tracks so rotation hits diverse artists across pulls.
        val combined = mutableListOf<Track>()
        val maxLen = maxOf(recent.size, favorites.size)
        for (i in 0 until maxLen) {
            recent.getOrNull(i)?.let { r -> if (combined.none { it.id == r.id }) combined.add(r) }
            favorites.getOrNull(i)?.let { f -> if (combined.none { it.id == f.id }) combined.add(f) }
        }
        if (combined.isEmpty()) return@withContext emptyList()
        if (refreshGeneration <= 0) return@withContext combined.take(limit)

        val offset = ((refreshGeneration * 2) % combined.size + combined.size) % combined.size
        val rotated = mutableListOf<Track>()
        val usedArtists = mutableSetOf<String>()
        // Prefer distinct artists for stronger mix variety on manual refreshes.
        for (i in combined.indices) {
            if (rotated.size >= limit) break
            val cand = combined[(offset + i) % combined.size]
            val artistKey = cand.artist.trim().lowercase()
            if (artistKey !in usedArtists) {
                rotated.add(cand)
                usedArtists.add(artistKey)
            }
        }
        for (i in combined.indices) {
            if (rotated.size >= limit) break
            val cand = combined[(offset + i) % combined.size]
            if (rotated.none { it.id == cand.id }) rotated.add(cand)
        }
        rotated.take(limit)
    }

    /**
     * Filters live YouTube Music Radio Mix tracks strictly in their original
     * algorithmic order (preserving exact language, mood, and vibe).
     * Applies content-source filtering, dislike exclusions, queue deduplication, and repeat cooldown.
     */
    suspend fun filterLiveMixTracks(
        mixTracks: List<Track>,
        excludeIds: Set<String> = emptySet(),
        cooldownHours: Int = 3,
        limit: Int = AppConfig.AUTOPLAY_BATCH_SIZE,
        contentSourceMode: ContentSourceMode = ContentSourceMode.OFFICIAL_MUSIC_ONLY
    ): List<Track> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val dislikedIds = dao.getDislikedTracks().map { it.trackId }.toSet()
        val cooldownMs = cooldownHours.coerceAtLeast(0) * 60L * 60L * 1000L
        val cooldownIds = if (cooldownMs > 0L) {
            dao.getTrackIdsPlayedSince(now - cooldownMs).toSet()
        } else {
            emptySet()
        }

        val contentClean = TrackContentFilter.filterTracksWithStats(
            railName = "home_live_mix",
            tracks = mixTracks,
            mode = contentSourceMode,
            enforceAutoplayDurationCap = true
        ).tracks

        val allowed = contentClean
            .distinctBy { it.id }
            .filter { it.id.isNotBlank() && it.id !in dislikedIds && it.id !in excludeIds }

        val fresh = if (cooldownMs > 0L) {
            allowed.filter { it.id !in cooldownIds }
        } else {
            allowed
        }

        (if (fresh.size >= minOf(3, limit)) fresh else allowed).take(limit)
    }

    private fun computeScore(
        track: Track,
        stat: TrackStatsEntity?,
        artistAffinity: ArtistAffinityEntity?,
        bucket: String,
        now: Long
    ): Double {
        val rawArtist = artistAffinity?.affinityScore ?: 0.0
        val artistScore = (rawArtist / 15.0).coerceIn(-1.0, 2.5)

        val completionRateScore = if (stat != null && stat.playCount > 0) {
            val fullRatio = stat.fullPlayCount.toDouble() / stat.playCount.toDouble()
            val skipPenalty = (stat.earlySkipCount.toDouble() / stat.playCount.toDouble()) * 0.7
            val favBonus = if (stat.isFavorite) 0.8 else 0.0
            (fullRatio - skipPenalty + favBonus).coerceIn(-1.0, 2.0)
        } else {
            0.25 // gentle baseline for unplayed tracks
        }

        val timeOfDayBoost = if (stat?.preferredBucket == bucket) 1.0 else 0.2

        val recencyDecay = if (stat != null && stat.lastPlayedAt > 0L) {
            val ageDays = ((now - stat.lastPlayedAt).coerceAtLeast(0L)) / (1000.0 * 60 * 60 * 24)
            exp(-decayLambda * ageDays)
        } else {
            0.65
        }

        val noveltyBoost = when {
            stat == null || stat.playCount == 0 -> 1.0
            stat.playCount in 1..2 -> 0.55
            else -> 0.15
        }

        return (artistScore * AppConfig.WEIGHT_ARTIST_AFFINITY) +
            (completionRateScore * AppConfig.WEIGHT_COMPLETION_RATE) +
            (timeOfDayBoost * AppConfig.WEIGHT_TIME_OF_DAY) +
            (recencyDecay * AppConfig.WEIGHT_RECENCY_DECAY) +
            (noveltyBoost * AppConfig.WEIGHT_NOVELTY)
    }

    private fun TrackStatsEntity.toTrack() = Track(
        id = trackId,
        title = title,
        artist = artist,
        artworkUrl = artworkUrl,
        durationMs = durationMs,
        streamPageUrl = streamPageUrl,
        isFavorite = isFavorite
    )

    private fun CandidatePoolEntity.toTrack() = Track(
        id = trackId,
        title = title,
        artist = artist,
        artworkUrl = artworkUrl,
        durationMs = durationMs,
        streamPageUrl = streamPageUrl
    )
}

internal fun shouldAwardRepeatBoost(
    priorNonSkipPlays: Int,
    wasCurrentEarlySkip: Boolean
): Boolean = priorNonSkipPlays >= 1 && !wasCurrentEarlySkip

internal fun groupHistoryByLocalHourBucket(
    history: List<PlayHistoryEntity>,
    timeZone: java.util.TimeZone = java.util.TimeZone.getDefault()
): Map<TimeOfDayBucket, List<PlayHistoryEntity>> {
    val cal = Calendar.getInstance(timeZone)
    return history.groupBy { entry ->
        cal.timeInMillis = entry.timestamp
        TimeOfDayBucket.fromHour(cal.get(Calendar.HOUR_OF_DAY))
    }
}

internal fun rankTimeOfDayMix(
    history: List<PlayHistoryEntity>,
    bucket: TimeOfDayBucket,
    limit: Int = 20,
    timeZone: java.util.TimeZone = java.util.TimeZone.getDefault(),
    excludedIds: Set<String> = emptySet()
): List<Track> {
    val inBucket = groupHistoryByLocalHourBucket(history, timeZone)[bucket].orEmpty()
    if (inBucket.isEmpty()) return emptyList()
    return inBucket
        .filter { it.trackId.isNotBlank() && it.trackId !in excludedIds }
        .sortedWith(
            compareByDescending<PlayHistoryEntity> { if (it.wasSkippedEarly) 0 else 1 }
                .thenByDescending { it.completionRatio }
                .thenByDescending { it.timestamp }
        )
        .distinctBy { it.trackId }
        .take(limit)
        .map { entry ->
            Track(
                id = entry.trackId,
                title = entry.title,
                artist = entry.artist,
                artworkUrl = entry.artworkUrl,
                durationMs = entry.durationMs,
                streamPageUrl = entry.streamPageUrl
            )
        }
}


