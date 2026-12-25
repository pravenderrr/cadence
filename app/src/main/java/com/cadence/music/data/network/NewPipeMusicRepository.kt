package com.cadence.music.data.network

import com.cadence.music.config.AppConfig
import com.cadence.music.data.model.ArtistDetailState
import com.cadence.music.data.model.ArtistSummary
import com.cadence.music.data.model.ContentSourceMode
import com.cadence.music.data.model.ExtractedStream
import com.cadence.music.data.model.MoodGenre
import com.cadence.music.data.model.PlaylistSummary
import com.cadence.music.data.model.RadioMixResult
import com.cadence.music.data.model.RadioStation
import com.cadence.music.data.model.SearchFilter
import com.cadence.music.data.model.SearchResultsState
import com.cadence.music.data.model.Track
import com.cadence.music.data.recommender.LruPageCache
import com.cadence.music.util.ArtworkKind
import com.cadence.music.util.ArtworkUrlResolver
import com.cadence.music.util.MusicContentFilter
import com.cadence.music.util.TrackContentFilter
import com.cadence.music.util.suspendRunCatching
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.kiosk.KioskInfo
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.io.IOException
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Pattern

data class DiscoveryFetchResult(
    val tracks: List<Track>,
    val seedsUsed: List<String>,
    val usedContinuationPage: Boolean,
    val rawFetched: Int,
    val uploadDatesMs: Map<String, Long> = emptyMap(),
    val fromMusicSongsEndpoint: Boolean = false
)

data class NewFeedFetchResult(
    val latest: List<Track>,
    val charts: List<Track>,
    val uploadDatesMs: Map<String, Long>,
    val seedsUsed: List<String>,
    val usedContinuationPage: Boolean,
    val rawFetched: Int
)

/**
 * Real NewPipeExtractor music engine backed by YouTube / YouTube Music search,
 * stream extraction, relatedItems radio graphs, and autocomplete suggestions.
 * Zero mock catalogs or fake stream URLs.
 */
internal data class StreamCacheKey(
    val trackId: String,
    val preferOpus: Boolean,
    val maxBitrateKbps: Int
)

internal class BoundedLruMap<K, V>(
    private val maxEntries: Int
) {
    private val lock = Any()
    private val delegate = object : LinkedHashMap<K, V>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean {
            return size > maxEntries
        }
    }

    operator fun get(key: K): V? = synchronized(lock) { delegate[key] }

    operator fun set(key: K, value: V) {
        synchronized(lock) { delegate[key] = value }
    }

    fun remove(key: K): V? = synchronized(lock) { delegate.remove(key) }

    fun removeIf(predicate: (K, V) -> Boolean) {
        synchronized(lock) {
            val iterator = delegate.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                if (predicate(entry.key, entry.value)) {
                    iterator.remove()
                }
            }
        }
    }

    fun firstMatchingValue(predicate: (K, V) -> Boolean): V? = synchronized(lock) {
        delegate.entries.firstOrNull { predicate(it.key, it.value) }?.value
    }

    fun clear() = synchronized(lock) { delegate.clear() }

    val size: Int get() = synchronized(lock) { delegate.size }
}

internal inline fun <K, R> executeLoadMoreCursor(
    key: K,
    removeCursor: (K) -> Unit,
    block: () -> R
): Result<R> {
    return try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        removeCursor(key)
        Result.failure(e)
    }
}

internal fun formatCompactCount(count: Long): String = when {
    count >= 1_000_000 -> String.format(Locale.ROOT, "%.1fM", count / 1_000_000.0)
    count >= 1_000 -> String.format(Locale.ROOT, "%.1fK", count / 1_000.0)
    else -> count.toString()
}

class NewPipeMusicRepository(
    downloader: OkHttpDownloader
) {
    private val service: StreamingService = ServiceList.YouTube
    private val streamCache = BoundedLruMap<StreamCacheKey, ExtractedStream>(maxEntries = 80)
    private val mixCache = BoundedLruMap<String, RadioMixResult>(maxEntries = 40)
    private val mixCursors = BoundedLruMap<String, MixCursor>(maxEntries = 40)
    private val searchCursors = ConcurrentHashMap<SearchFilter, SearchCursor>()
    // Bounded LRU of continuation Page tokens across Home & New rotated seeds (max 40 seeds).
    private val discoveryPageCache = LruPageCache<Page>(maxEntries = 40)
    private val discoverySemaphore = Semaphore(2)
    private val lastKioskUrls = ConcurrentHashMap<String, String>()
    private val videoIdPattern = Pattern.compile("(?:v=|youtu\\.be/|shorts/)([A-Za-z0-9_-]{11})")
    @Volatile
    var contentSourceMode: ContentSourceMode = ContentSourceMode.fromKey(AppConfig.DEFAULT_CONTENT_SOURCE_KEY)

    private data class MixCursor(
        val playlistUrl: String,
        val nextPage: Page?
    )

    private data class SearchCursor(
        val query: String,
        val effectiveQuery: String,
        val contentFilter: List<String>,
        val nextPage: Page?
    )

    init {
        NewPipe.init(
            downloader,
            Localization(AppConfig.DEFAULT_COUNTRY_CODE, AppConfig.DEFAULT_LANGUAGE_CODE)
        )
    }

    fun updateLocalization(countryCode: String, languageCode: String = AppConfig.DEFAULT_LANGUAGE_CODE) {
        NewPipe.setPreferredLocalization(Localization(countryCode, languageCode))
    }

    fun clearStreamCache(trackId: String? = null) {
        if (trackId == null) {
            streamCache.clear()
        } else {
            streamCache.removeIf { key, _ -> key.trackId == trackId }
        }
    }

    fun clearDiscoveryCaches() {
        mixCache.clear()
        mixCursors.clear()
        discoveryPageCache.clear()
        lastKioskUrls.clear()
    }

    fun clearAllCaches() {
        streamCache.clear()
        mixCache.clear()
        mixCursors.clear()
        discoveryPageCache.clear()
        lastKioskUrls.clear()
    }

    suspend fun getSuggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()
        suspendRunCatching {
            service.suggestionExtractor.suggestionList(query.trim()).take(8)
        }.getOrDefault(emptyList())
    }

    suspend fun searchSongs(
        query: String,
        mode: ContentSourceMode = contentSourceMode
    ): Result<List<Track>> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            val cleanQuery = query.trim()
            if (cleanQuery.isEmpty()) return@suspendRunCatching emptyList()

            val musicResults = suspendRunCatching {
                val qh = service.searchQHFactory.fromQuery(
                    cleanQuery,
                    listOf(YoutubeSearchQueryHandlerFactory.MUSIC_SONGS),
                    ""
                )
                SearchInfo.getInfo(service, qh).relatedItems
                    .filterIsInstance<StreamInfoItem>()
                    .filter {
                        MusicContentFilter.isAllowedStreamItem(
                            item = it,
                            mode = mode,
                            fromMusicSongsEndpoint = true
                        )
                    }
                    .map { it.toTrack() }
            }.getOrDefault(emptyList())

            if (musicResults.isNotEmpty() || mode == ContentSourceMode.OFFICIAL_MUSIC_ONLY) {
                TrackContentFilter.filterAndRankTracks(
                    tracks = musicResults,
                    mode = mode,
                    fromMusicSongsEndpoint = true,
                    railName = if (mode == ContentSourceMode.OFFICIAL_MUSIC_ONLY) "music_songs_search" else null
                )
            } else {
                val qh = service.searchQHFactory.fromQuery(
                    "$cleanQuery official audio",
                    listOf(YoutubeSearchQueryHandlerFactory.VIDEOS),
                    ""
                )
                val fallback = SearchInfo.getInfo(service, qh).relatedItems
                    .filterIsInstance<StreamInfoItem>()
                    .filter {
                        TrackContentFilter.evaluateStreamItem(
                            item = it,
                            mode = mode,
                            fromMusicSongsEndpoint = false
                        ).allowed
                    }
                    .map { it.toTrack() }
                TrackContentFilter.filterAndRankTracks(fallback, mode, fromMusicSongsEndpoint = false)
            }
        }
    }

    /**
     * Silent official studio audio fallback query used by Autoplay/Radio when
     * `Official Music Only` encounters only video-style related items.
     */
    suspend fun resolveOfficialAudioFallback(seedTrack: Track): List<Track> =
        withContext(Dispatchers.IO) {
            val cleanQuery = MusicContentFilter.buildCleanAudioQuery(seedTrack.title, seedTrack.artist)
            if (cleanQuery.isBlank()) return@withContext emptyList()
            suspendRunCatching {
                val qh = service.searchQHFactory.fromQuery(
                    cleanQuery,
                    listOf(YoutubeSearchQueryHandlerFactory.MUSIC_SONGS),
                    ""
                )
                SearchInfo.getInfo(service, qh).relatedItems
                    .filterIsInstance<StreamInfoItem>()
                    .filter {
                        MusicContentFilter.isAllowedStreamItem(
                            item = it,
                            mode = ContentSourceMode.OFFICIAL_MUSIC_ONLY,
                            enforceAutoplayDurationCap = true,
                            fromMusicSongsEndpoint = true
                        )
                    }
                    .map { it.toTrack() }
                    .filter { it.id != seedTrack.id }
                    .distinctBy { it.id }
            }.getOrDefault(emptyList())
        }

    fun hasMoreSearch(query: String, filter: SearchFilter): Boolean {
        val clean = query.trim()
        if (clean.isEmpty()) return false
        val effectiveFilter = if (filter == SearchFilter.ALL) SearchFilter.SONGS else filter
        val cursor = searchCursors[effectiveFilter] ?: return false
        return cursor.query.equals(clean, ignoreCase = true) && Page.isValid(cursor.nextPage)
    }

    suspend fun searchAll(
        query: String,
        mode: ContentSourceMode = contentSourceMode
    ): Result<SearchResultsState> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            val cleanQuery = query.trim()
            searchCursors.clear()
            if (cleanQuery.isEmpty()) return@suspendRunCatching SearchResultsState()

            val (songs, videos, albums, artists, playlists) = coroutineScope {
                val songsDeferred = async {
                    val songRes = suspendRunCatching {
                        val qh = service.searchQHFactory.fromQuery(
                            cleanQuery,
                            listOf(YoutubeSearchQueryHandlerFactory.MUSIC_SONGS),
                            ""
                        )
                        val info = SearchInfo.getInfo(service, qh)
                        val items = info.relatedItems
                            .filterIsInstance<StreamInfoItem>()
                            .filter {
                                MusicContentFilter.isAllowedStreamItem(
                                    item = it,
                                    mode = mode,
                                    fromMusicSongsEndpoint = true
                                )
                            }
                            .map { it.toTrack() }
                            .distinctBy { it.id }
                        if (items.isNotEmpty()) {
                            searchCursors[SearchFilter.SONGS] = SearchCursor(
                                query = cleanQuery,
                                effectiveQuery = cleanQuery,
                                contentFilter = listOf(YoutubeSearchQueryHandlerFactory.MUSIC_SONGS),
                                nextPage = info.nextPage
                            )
                        }
                        items
                    }.getOrDefault(emptyList())

                    if (songRes.isNotEmpty() || mode == ContentSourceMode.OFFICIAL_MUSIC_ONLY) {
                        songRes
                    } else {
                        suspendRunCatching {
                            val fallbackQ = "$cleanQuery official audio"
                            val qh = service.searchQHFactory.fromQuery(
                                fallbackQ,
                                listOf(YoutubeSearchQueryHandlerFactory.VIDEOS),
                                ""
                            )
                            val info = SearchInfo.getInfo(service, qh)
                            val items = info.relatedItems
                                .filterIsInstance<StreamInfoItem>()
                                .filter {
                                    TrackContentFilter.evaluateStreamItem(
                                        item = it,
                                        mode = mode,
                                        fromMusicSongsEndpoint = false
                                    ).allowed
                                }
                                .map { it.toTrack() }
                                .distinctBy { it.id }
                            if (items.isNotEmpty()) {
                                searchCursors[SearchFilter.SONGS] = SearchCursor(
                                    query = cleanQuery,
                                    effectiveQuery = fallbackQ,
                                    contentFilter = listOf(YoutubeSearchQueryHandlerFactory.VIDEOS),
                                    nextPage = info.nextPage
                                )
                            }
                            items
                        }.getOrDefault(emptyList())
                    }
                }

                // Strictly skip music video queries when Official Music Only is active
                val videosDeferred = async {
                    if (mode == ContentSourceMode.MUSIC_AND_VIDEOS) {
                        suspendRunCatching {
                            val qh = service.searchQHFactory.fromQuery(
                                cleanQuery,
                                listOf(YoutubeSearchQueryHandlerFactory.MUSIC_VIDEOS),
                                ""
                            )
                            val info = SearchInfo.getInfo(service, qh)
                            val items = info.relatedItems
                                .filterIsInstance<StreamInfoItem>()
                                .filter {
                                    MusicContentFilter.isAllowedStreamItem(
                                        item = it,
                                        mode = ContentSourceMode.MUSIC_AND_VIDEOS
                                    )
                                }
                                .map { it.toTrack() }
                                .distinctBy { it.id }
                            if (items.isNotEmpty()) {
                                searchCursors[SearchFilter.VIDEOS] = SearchCursor(
                                    query = cleanQuery,
                                    effectiveQuery = cleanQuery,
                                    contentFilter = listOf(YoutubeSearchQueryHandlerFactory.MUSIC_VIDEOS),
                                    nextPage = info.nextPage
                                )
                            }
                            items
                        }.getOrDefault(emptyList())
                    } else emptyList()
                }

                val albumsDeferred = async {
                    suspendRunCatching {
                        val qh = service.searchQHFactory.fromQuery(
                            cleanQuery,
                            listOf(YoutubeSearchQueryHandlerFactory.MUSIC_ALBUMS),
                            ""
                        )
                        val info = SearchInfo.getInfo(service, qh)
                        searchCursors[SearchFilter.ALBUMS] = SearchCursor(
                            query = cleanQuery,
                            effectiveQuery = cleanQuery,
                            contentFilter = listOf(YoutubeSearchQueryHandlerFactory.MUSIC_ALBUMS),
                            nextPage = info.nextPage
                        )
                        info.relatedItems
                            .filterIsInstance<PlaylistInfoItem>()
                            .map { it.toPlaylistSummary("Album") }
                            .distinctBy { it.url }
                    }.getOrDefault(emptyList())
                }

                val artistsDeferred = async {
                    suspendRunCatching {
                        val qh = service.searchQHFactory.fromQuery(
                            cleanQuery,
                            listOf(YoutubeSearchQueryHandlerFactory.MUSIC_ARTISTS),
                            ""
                        )
                        val info = SearchInfo.getInfo(service, qh)
                        searchCursors[SearchFilter.ARTISTS] = SearchCursor(
                            query = cleanQuery,
                            effectiveQuery = cleanQuery,
                            contentFilter = listOf(YoutubeSearchQueryHandlerFactory.MUSIC_ARTISTS),
                            nextPage = info.nextPage
                        )
                        info.relatedItems
                            .filterIsInstance<ChannelInfoItem>()
                            .map { it.toArtistSummary() }
                            .distinctBy { it.channelUrl.ifBlank { it.name } }
                    }.getOrDefault(emptyList())
                }

                val playlistsDeferred = async {
                    suspendRunCatching {
                        val qh = service.searchQHFactory.fromQuery(
                            cleanQuery,
                            listOf(YoutubeSearchQueryHandlerFactory.MUSIC_PLAYLISTS),
                            ""
                        )
                        val info = SearchInfo.getInfo(service, qh)
                        searchCursors[SearchFilter.PLAYLISTS] = SearchCursor(
                            query = cleanQuery,
                            effectiveQuery = cleanQuery,
                            contentFilter = listOf(YoutubeSearchQueryHandlerFactory.MUSIC_PLAYLISTS),
                            nextPage = info.nextPage
                        )
                        info.relatedItems
                            .filterIsInstance<PlaylistInfoItem>()
                            .map { it.toPlaylistSummary("Playlist") }
                            .distinctBy { it.url }
                    }.getOrDefault(emptyList())
                }

                awaitAll(songsDeferred, videosDeferred, albumsDeferred, artistsDeferred, playlistsDeferred)
                SearchResultsTuple(
                    songs = songsDeferred.await(),
                    videos = videosDeferred.await(),
                    albums = albumsDeferred.await(),
                    artists = artistsDeferred.await(),
                    playlists = playlistsDeferred.await()
                )
            }

            if (songs.isEmpty() && videos.isEmpty() && albums.isEmpty() && artists.isEmpty() && playlists.isEmpty()) {
                val fallbackFilter = if (mode == ContentSourceMode.OFFICIAL_MUSIC_ONLY) {
                    listOf(YoutubeSearchQueryHandlerFactory.MUSIC_SONGS)
                } else {
                    emptyList()
                }
                val check = service.searchQHFactory.fromQuery(cleanQuery, fallbackFilter, "")
                val info = SearchInfo.getInfo(service, check)
                searchCursors[SearchFilter.SONGS] = SearchCursor(
                    query = cleanQuery,
                    effectiveQuery = cleanQuery,
                    contentFilter = fallbackFilter,
                    nextPage = info.nextPage
                )
                val items = info.relatedItems
                return@suspendRunCatching SearchResultsState(
                    songs = items.filterIsInstance<StreamInfoItem>()
                        .filter {
                            MusicContentFilter.isAllowedStreamItem(
                                item = it,
                                mode = mode,
                                fromMusicSongsEndpoint = mode == ContentSourceMode.OFFICIAL_MUSIC_ONLY
                            )
                        }
                        .map { it.toTrack() }
                        .distinctBy { it.id },
                    albums = items.filterIsInstance<PlaylistInfoItem>()
                        .map { it.toPlaylistSummary("Album") }
                        .distinctBy { it.url },
                    artists = items.filterIsInstance<ChannelInfoItem>()
                        .map { it.toArtistSummary() }
                        .distinctBy { it.channelUrl.ifBlank { it.name } }
                )
            }

            SearchResultsState(
                songs = songs,
                videos = videos,
                albums = albums,
                artists = artists,
                playlists = playlists
            )
        }
    }

    private data class SearchResultsTuple(
        val songs: List<Track>,
        val videos: List<Track>,
        val albums: List<PlaylistSummary>,
        val artists: List<ArtistSummary>,
        val playlists: List<PlaylistSummary>
    )

    /**
     * Loads the next continuation page from NewPipeExtractor for the active search filter.
     * Returns only the newly fetched page items; caller appends with deduplication.
     */
    suspend fun loadMoreSearch(
        query: String,
        filter: SearchFilter,
        mode: ContentSourceMode = contentSourceMode
    ): Result<SearchResultsState> =
        withContext(Dispatchers.IO) {
            val clean = query.trim()
            val effectiveFilter = if (filter == SearchFilter.ALL) SearchFilter.SONGS else filter
            val cursor = searchCursors[effectiveFilter]
                ?: return@withContext Result.success(SearchResultsState())
            if (!cursor.query.equals(clean, ignoreCase = true) || !Page.isValid(cursor.nextPage)) {
                return@withContext Result.success(SearchResultsState())
            }
            executeLoadMoreCursor(
                key = effectiveFilter,
                removeCursor = { searchCursors.remove(it) }
            ) {
                val qh = service.searchQHFactory.fromQuery(cursor.effectiveQuery, cursor.contentFilter, "")
                val more = SearchInfo.getMoreItems(service, qh, cursor.nextPage)
                if (Page.isValid(more.nextPage)) {
                    searchCursors[effectiveFilter] = cursor.copy(nextPage = more.nextPage)
                } else {
                    searchCursors.remove(effectiveFilter)
                }

                when (effectiveFilter) {
                    SearchFilter.SONGS, SearchFilter.ALL -> SearchResultsState(
                        songs = more.items.filterIsInstance<StreamInfoItem>()
                            .filter {
                                MusicContentFilter.isAllowedStreamItem(
                                    item = it,
                                    mode = mode,
                                    fromMusicSongsEndpoint = YoutubeSearchQueryHandlerFactory.MUSIC_SONGS in cursor.contentFilter
                                )
                            }
                            .map { it.toTrack() }
                            .distinctBy { it.id }
                    )
                    SearchFilter.VIDEOS -> SearchResultsState(
                        videos = more.items.filterIsInstance<StreamInfoItem>()
                            .filter {
                                MusicContentFilter.isAllowedStreamItem(
                                    item = it,
                                    mode = ContentSourceMode.MUSIC_AND_VIDEOS
                                )
                            }
                            .map { it.toTrack() }
                            .distinctBy { it.id }
                    )
                    SearchFilter.ALBUMS -> SearchResultsState(
                        albums = more.items.filterIsInstance<PlaylistInfoItem>()
                            .map { it.toPlaylistSummary("Album") }
                            .distinctBy { it.url }
                    )
                    SearchFilter.ARTISTS -> SearchResultsState(
                        artists = more.items.filterIsInstance<ChannelInfoItem>()
                            .map { it.toArtistSummary() }
                            .distinctBy { it.channelUrl.ifBlank { it.name } }
                    )
                    SearchFilter.PLAYLISTS -> SearchResultsState(
                        playlists = more.items.filterIsInstance<PlaylistInfoItem>()
                            .map { it.toPlaylistSummary("Playlist") }
                            .distinctBy { it.url }
                    )
                }
            }
        }

    suspend fun extractStream(
        track: Track,
        forceRefresh: Boolean = false,
        preferOpus: Boolean = AppConfig.PREFER_OPUS,
        maxBitrateKbps: Int = AppConfig.DEFAULT_MAX_BITRATE_KBPS
    ): Result<ExtractedStream> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val cacheKey = StreamCacheKey(track.id, preferOpus, maxBitrateKbps)
        if (!forceRefresh) {
            val cached = streamCache[cacheKey]
            if (cached != null && (now - cached.extractedAtMs) < AppConfig.STREAM_CACHE_TTL_MS) {
                return@withContext Result.success(cached)
            }
        }

        suspendRunCatching {
            val info = StreamInfo.getInfo(service, track.youtubeUrl)
            val chosen = selectBestAudioStream(
                streams = info.audioStreams,
                preferOpus = preferOpus,
                maxBitrateKbps = maxBitrateKbps
            ) ?: throw IOException("No playable audio stream found for \"${track.title}\".")

            val codecLabel = when (chosen.format) {
                MediaFormat.OPUS, MediaFormat.WEBMA_OPUS -> "Opus"
                MediaFormat.M4A -> "AAC"
                MediaFormat.MP3 -> "MP3"
                else -> chosen.format?.name ?: "Audio"
            }

            val related = info.relatedItems
                .filterIsInstance<StreamInfoItem>()
                .filter { isMusicCandidate(it) }
                .map { it.toTrack() }
                .filter { it.id != track.id }
                .distinctBy { it.id }

            val extracted = ExtractedStream(
                trackId = track.id,
                audioUrl = chosen.content,
                mimeType = chosen.format?.mimeType ?: "audio/webm",
                codecLabel = codecLabel,
                bitrateKbps = chosen.averageBitrate.coerceAtLeast(0),
                durationMs = (info.duration.coerceAtLeast(0L)) * 1000L,
                extractedAtMs = now,
                relatedTracks = related,
                uploaderUrl = info.uploaderUrl.orEmpty(),
                artworkUrl = ArtworkUrlResolver.pickBestUrl(info.thumbnails, ArtworkKind.SQUARE)
                    .ifBlank { track.artworkUrl },
                itag = chosen.itag,
                totalBytesHint = runCatching { chosen.itagItem?.contentLength ?: -1L }.getOrDefault(-1L)
            )
            streamCache[cacheKey] = extracted
            extracted
        }
    }

    /**
     * Fetches NewPipe `StreamInfo.relatedItems` directly for single-track algorithmic radio,
     * applying [MusicContentFilter] and falling back silently to `music_songs` if
     * [ContentSourceMode.OFFICIAL_MUSIC_ONLY] yields only video results.
     */
    suspend fun fetchRelatedTracksDirect(
        track: Track,
        mode: ContentSourceMode = contentSourceMode
    ): List<Track> = withContext(Dispatchers.IO) {
        val fresh = suspendRunCatching {
            val info = StreamInfo.getInfo(service, track.youtubeUrl)
            info.relatedItems
                .filterIsInstance<StreamInfoItem>()
                .filter {
                    MusicContentFilter.isAllowedStreamItem(
                        item = it,
                        mode = mode,
                        enforceAutoplayDurationCap = true,
                        fromMusicSongsEndpoint = false
                    )
                }
                .map { it.toTrack() }
                .filter { it.id.isNotBlank() && it.id != track.id }
                .distinctBy { it.id }
        }.getOrDefault(emptyList())

        if (fresh.isNotEmpty()) {
            fresh
        } else if (mode == ContentSourceMode.OFFICIAL_MUSIC_ONLY) {
            resolveOfficialAudioFallback(track)
        } else {
            streamCache.firstMatchingValue { key, value ->
                key.trackId == track.id && value.relatedTracks.isNotEmpty()
            }?.relatedTracks
                ?.filter { it.id != track.id }
                ?.distinctBy { it.id }
                .orEmpty()
        }
    }

    suspend fun fetchRelatedTracks(track: Track): Result<List<Track>> = withContext(Dispatchers.IO) {
        fetchRadioMix(track).map { it.tracks }
    }

    /**
     * Fetches YouTube Music's live auto-generated radio mix for a track.
     * Ordered fallback chain:
     * 1. RDAMVM<videoId> (YouTube Music Radio — strongest language & mood match)
     * 2. RD<videoId>     (YouTube Video Mix)
     * 3. StreamInfo.relatedItems
     */
    suspend fun fetchRadioMix(
        seedTrack: Track,
        forceRefresh: Boolean = false
    ): Result<RadioMixResult> = withContext(Dispatchers.IO) {
        val videoId = seedTrack.id.takeIf { it.length == 11 }
            ?: extractVideoId(seedTrack.youtubeUrl).takeIf { it.length == 11 }

        if (!forceRefresh && videoId != null) {
            mixCache[videoId]?.let { cached ->
                if (cached.tracks.isNotEmpty()) return@withContext Result.success(cached)
            }
        }

        suspendRunCatching {
            if (videoId != null) {
                val mixAttempts = listOf(
                    "rdamvm" to "https://www.youtube.com/watch?v=$videoId&list=RDAMVM$videoId",
                    "rd" to "https://www.youtube.com/watch?v=$videoId&list=RD$videoId"
                )
                for ((sourceTag, mixUrl) in mixAttempts) {
                    val info = suspendRunCatching { PlaylistInfo.getInfo(service, mixUrl) }.getOrNull()
                    val rawItems = info?.relatedItems
                        ?.filterIsInstance<StreamInfoItem>()
                        .orEmpty()
                    val filtered = rawItems
                        .filter {
                            TrackContentFilter.evaluateStreamItem(
                                item = it,
                                mode = contentSourceMode,
                                enforceAutoplayDurationCap = true,
                                fromMusicSongsEndpoint = false
                            ).allowed
                        }
                        .map { it.toTrack() }
                        .filter { it.id.isNotBlank() && it.id != videoId }
                        .distinctBy { it.id }
                    val items = TrackContentFilter.filterTracksWithStats(
                        railName = "mix_$sourceTag",
                        tracks = filtered,
                        mode = contentSourceMode,
                        enforceAutoplayDurationCap = true,
                        fromMusicSongsEndpoint = false
                    ).tracks
                    if (items.isNotEmpty()) {
                        val nextPage = info?.nextPage
                        mixCursors[videoId] = MixCursor(playlistUrl = mixUrl, nextPage = nextPage)
                        val result = RadioMixResult(
                            seedTrackId = videoId,
                            playlistUrl = mixUrl,
                            tracks = items,
                            hasMore = Page.isValid(nextPage),
                            source = sourceTag
                        )
                        mixCache[videoId] = result
                        return@suspendRunCatching result
                    }
                }
            }

            // Final fallback: StreamInfo.relatedItems
            val related = streamCache.firstMatchingValue { key, value ->
                key.trackId == seedTrack.id && value.relatedTracks.isNotEmpty()
            }?.relatedTracks
                ?.takeIf { it.isNotEmpty() }
                ?: extractStream(seedTrack).getOrNull()?.relatedTracks.orEmpty()
            RadioMixResult(
                seedTrackId = seedTrack.id,
                playlistUrl = "",
                tracks = related.filter { it.id != seedTrack.id }.distinctBy { it.id },
                hasMore = false,
                source = "related"
            )
        }
    }

    /**
     * Loads the next continuation page from YouTube's live radio mix playlist.
     */
    suspend fun fetchMoreRadioMix(seedTrackId: String): Result<RadioMixResult> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                val cursor = mixCursors[seedTrackId]
                    ?: return@suspendRunCatching RadioMixResult(seedTrackId, "", emptyList(), hasMore = false)
                val page = cursor.nextPage
                if (!Page.isValid(page)) {
                    mixCursors.remove(seedTrackId)
                    return@suspendRunCatching RadioMixResult(seedTrackId, cursor.playlistUrl, emptyList(), hasMore = false)
                }
                val more = try {
                    PlaylistInfo.getMoreItems(service, cursor.playlistUrl, page)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    // Evict stale continuation token on error so future refreshes recover cleanly.
                    mixCursors.remove(seedTrackId)
                    throw e
                }
                val nextTracks = more.items
                    .filterIsInstance<StreamInfoItem>()
                    .filter { isMusicCandidate(it) }
                    .map { it.toTrack() }
                    .filter { it.id.isNotBlank() && it.id != seedTrackId }
                    .distinctBy { it.id }
                val nextPage = more.nextPage
                if (Page.isValid(nextPage)) {
                    mixCursors[seedTrackId] = MixCursor(cursor.playlistUrl, nextPage)
                } else {
                    mixCursors.remove(seedTrackId)
                }

                val existing = mixCache[seedTrackId]
                val combined = ((existing?.tracks.orEmpty()) + nextTracks).distinctBy { it.id }
                val updated = RadioMixResult(
                    seedTrackId = seedTrackId,
                    playlistUrl = cursor.playlistUrl,
                    tracks = nextTracks,
                    hasMore = Page.isValid(nextPage),
                    source = existing?.source ?: "rdamvm"
                )
                mixCache[seedTrackId] = updated.copy(tracks = combined)
                updated
            }
        }

    /**
     * Seeds the Home discovery feed purely from live YouTube Music mixes of
     * the user's recent & favorited tracks, interleaved round-robin for variety
     * while strictly matching the user's real language and mood vibe.
     */
    suspend fun fetchHomeMixFeed(seedTracks: List<Track>): Result<List<Track>> =
        fetchHomeMixBatch(seedTracks = seedTracks, forceRefresh = false).map { it.tracks }

    suspend fun fetchHomeMixBatch(
        seedTracks: List<Track>,
        forceRefresh: Boolean = false
    ): Result<DiscoveryFetchResult> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                val seeds = seedTracks.distinctBy { it.id }.take(3)
                if (seeds.isEmpty()) {
                    return@suspendRunCatching DiscoveryFetchResult(emptyList(), emptyList(), false, 0)
                }

                val seedIds = seeds.map { it.id }.toSet()
                val seedsUsed = mutableListOf<String>()
                var usedContinuation = false
                var rawFetched = 0

                val mixes = coroutineScope {
                    seeds.map { seed ->
                        async {
                            discoverySemaphore.withPermit {
                                val res = withTimeoutOrNull(10_000L) {
                                    val cursor = mixCursors[seed.id]
                                    if (forceRefresh && cursor != null && Page.isValid(cursor.nextPage)) {
                                        val more = fetchMoreRadioMix(seed.id).getOrNull()
                                        if (more != null && more.tracks.isNotEmpty()) {
                                            synchronized(seedsUsed) {
                                                usedContinuation = true
                                                seedsUsed.add("mix_cont:${seed.id}")
                                            }
                                            return@withTimeoutOrNull more.tracks
                                        }
                                        // Exhausted or stale -> clear & fall through to fresh fetch
                                        mixCursors.remove(seed.id)
                                    }
                                    val fresh = fetchRadioMix(seed, forceRefresh = forceRefresh).getOrNull()
                                    if (fresh != null) {
                                        synchronized(seedsUsed) {
                                            seedsUsed.add("mix:${seed.id}")
                                        }
                                    }
                                    fresh?.tracks.orEmpty()
                                }.orEmpty()
                                synchronized(seedsUsed) { rawFetched += res.size }
                                res
                            }
                        }
                    }.awaitAll()
                }

                // Round-robin interleave so every recent/favorite vibe shines
                val interleaved = mutableListOf<Track>()
                val maxLen = mixes.maxOfOrNull { it.size } ?: 0
                for (i in 0 until maxLen) {
                    for (list in mixes) {
                        val candidate = list.getOrNull(i)
                        if (candidate != null && candidate.id !in seedIds) {
                            interleaved.add(candidate)
                        }
                    }
                }
                DiscoveryFetchResult(
                    tracks = interleaved.distinctBy { it.id },
                    seedsUsed = seedsUsed.toList(),
                    usedContinuationPage = usedContinuation,
                    rawFetched = rawFetched,
                    fromMusicSongsEndpoint = false
                )
            }
        }

    private fun isMusicCandidate(
        item: StreamInfoItem,
        mode: ContentSourceMode = contentSourceMode,
        enforceAutoplayDurationCap: Boolean = true
    ): Boolean = MusicContentFilter.isAllowedStreamItem(
        item = item,
        mode = mode,
        enforceAutoplayDurationCap = enforceAutoplayDurationCap,
        fromMusicSongsEndpoint = false
    )

    suspend fun fetchPlaylistTracks(summary: PlaylistSummary): Result<List<Track>> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                val info = PlaylistInfo.getInfo(service, summary.url)
                info.relatedItems
                    .filterIsInstance<StreamInfoItem>()
                    .filter { !it.isShortFormContent && it.duration > 15L }
                    .map { it.toTrack() }
                    .distinctBy { it.id }
            }
        }

    suspend fun fetchRemotePlaylistDetail(url: String): Result<Pair<PlaylistSummary, List<Track>>> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                val info = PlaylistInfo.getInfo(service, url)
                val tracks = info.relatedItems
                    .filterIsInstance<StreamInfoItem>()
                    .filter { !it.isShortFormContent && it.duration > 15L }
                    .map { it.toTrack() }
                    .distinctBy { it.id }
                val art = ArtworkUrlResolver.pickBestUrl(info.thumbnails, ArtworkKind.SQUARE)
                    .ifBlank { tracks.firstOrNull()?.artworkUrl.orEmpty() }
                val subtitle = buildString {
                    val uploader = info.uploaderName.orEmpty().trim()
                    if (uploader.isNotBlank()) append(uploader)
                    if (tracks.isNotEmpty()) {
                        if (isNotEmpty()) append(" · ")
                        append(if (tracks.size == 1) "1 song" else "${tracks.size} songs")
                    }
                }.ifBlank { "Shared playlist" }
                val parsedPlaylistId = (com.cadence.music.util.YouTubeLinkParser.parseUrl(url)
                    as? com.cadence.music.util.ParsedYouTubeLink.PlaylistLink)?.playlistId
                val summary = PlaylistSummary(
                    id = if (!parsedPlaylistId.isNullOrBlank()) "shared_$parsedPlaylistId" else "shared_${url.hashCode()}",
                    title = info.name.orEmpty().ifBlank { "Shared Playlist" },
                    subtitle = subtitle,
                    artworkUrl = art,
                    url = url,
                    trackCount = tracks.size,
                    isLocal = false,
                    previewArtworkUrls = tracks.map { it.artworkUrl }.filter { it.isNotBlank() }.distinct().take(4)
                )
                summary to tracks
            }
        }

    suspend fun fetchTrackByUrl(videoId: String, url: String): Result<Track> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                val targetUrl = url.ifBlank { "https://www.youtube.com/watch?v=$videoId" }
                val info = StreamInfo.getInfo(service, targetUrl)
                val art = ArtworkUrlResolver.pickBestUrl(info.thumbnails, ArtworkKind.SQUARE)
                    .ifBlank { ArtworkUrlResolver.upgrade(info.thumbnails.firstOrNull()?.url.orEmpty(), ArtworkKind.SQUARE) }
                val resolvedId = info.id?.takeIf { it.isNotBlank() } ?: videoId
                val durationMs = if (info.duration > 0L) info.duration * 1000L else 0L
                Track(
                    id = resolvedId,
                    title = info.name.orEmpty().ifBlank { "Shared Track" },
                    artist = info.uploaderName.orEmpty().ifBlank { "Unknown Artist" },
                    artworkUrl = art,
                    durationMs = durationMs,
                    streamPageUrl = targetUrl,
                    uploaderUrl = info.uploaderUrl.orEmpty()
                )
            }
        }

    suspend fun fetchArtistDetail(artist: ArtistSummary): Result<ArtistDetailState> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                val songs = if (artist.channelUrl.isNotBlank()) {
                    suspendRunCatching {
                        val channel = ChannelInfo.getInfo(service, artist.channelUrl)
                        val fromTabs = channel.tabs.firstOrNull()?.let { tab ->
                            val tabExtractor = service.getChannelTabExtractor(tab)
                            tabExtractor.fetchPage()
                            tabExtractor.initialPage.items
                                .filterIsInstance<StreamInfoItem>()
                                .filter { !it.isShortFormContent && it.duration > 20L }
                                .map { it.toTrack() }
                        }.orEmpty()

                        val resolvedArtist = artist.copy(
                            avatarUrl = ArtworkUrlResolver.pickBestUrl(channel.avatars, ArtworkKind.AVATAR)
                                .ifBlank { ArtworkUrlResolver.upgrade(artist.avatarUrl, ArtworkKind.AVATAR) },
                            bannerUrl = ArtworkUrlResolver.pickBestUrl(channel.banners, ArtworkKind.BANNER)
                                .ifBlank { ArtworkUrlResolver.upgrade(artist.bannerUrl, ArtworkKind.BANNER) },
                            description = channel.description.orEmpty().ifBlank { artist.description },
                            subscriberText = if (channel.subscriberCount > 0) {
                                formatCount(channel.subscriberCount) + " subscribers"
                            } else artist.subscriberText
                        )

                        return@suspendRunCatching ArtistDetailState(
                            artist = resolvedArtist,
                            topTracks = fromTabs.ifEmpty {
                                searchSongs("${artist.name} songs").getOrDefault(emptyList())
                            },
                            isLoading = false
                        )
                    }.getOrNull()
                } else null

                songs ?: ArtistDetailState(
                    artist = artist,
                    topTracks = searchSongs("${artist.name} top songs").getOrDefault(emptyList()),
                    isLoading = false
                )
            }
        }

    private suspend fun searchMusicSongsPage(
        query: String,
        mode: ContentSourceMode,
        cacheKey: String,
        advancePage: Boolean
    ): Pair<DiscoveryFetchResult, Boolean> {
        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty()) {
            return DiscoveryFetchResult(emptyList(), emptyList(), false, 0, fromMusicSongsEndpoint = true) to false
        }
        val qh = service.searchQHFactory.fromQuery(
            cleanQuery,
            listOf(YoutubeSearchQueryHandlerFactory.MUSIC_SONGS),
            ""
        )
        val cachedPage = if (advancePage) discoveryPageCache.get(cacheKey) else null
        val useContinuation = advancePage && Page.isValid(cachedPage)

        return try {
            val rawItems: List<StreamInfoItem>
            val nextPage: Page?
            if (useContinuation) {
                val more = SearchInfo.getMoreItems(service, qh, cachedPage)
                rawItems = more.items.filterIsInstance<StreamInfoItem>()
                nextPage = more.nextPage
            } else {
                val info = SearchInfo.getInfo(service, qh)
                rawItems = info.relatedItems.filterIsInstance<StreamInfoItem>()
                nextPage = info.nextPage
            }

            if (Page.isValid(nextPage)) {
                discoveryPageCache.put(cacheKey, nextPage!!)
            } else {
                discoveryPageCache.remove(cacheKey)
            }

            val dateMap = HashMap<String, Long>()
            val kept = rawItems
                .filter {
                    MusicContentFilter.isAllowedStreamItem(
                        item = it,
                        mode = mode,
                        fromMusicSongsEndpoint = true
                    )
                }
                .map { item ->
                    val track = item.toTrack()
                    val ts = extractUploadEpochMs(item)
                    if (ts > 0L && track.id.isNotBlank()) dateMap[track.id] = ts
                    track
                }
                .distinctBy { it.id }

            DiscoveryFetchResult(
                tracks = kept,
                seedsUsed = listOf(if (useContinuation) "cont:$cleanQuery" else cleanQuery),
                usedContinuationPage = useContinuation,
                rawFetched = rawItems.size,
                uploadDatesMs = dateMap,
                fromMusicSongsEndpoint = true
            ) to true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Clear stale continuation token on any fetch error so future refreshes recover cleanly.
            discoveryPageCache.remove(cacheKey)
            DiscoveryFetchResult(emptyList(), listOf("err:$cleanQuery"), useContinuation, 0, fromMusicSongsEndpoint = true) to false
        }
    }

    suspend fun fetchHomeDiscoveryTracks(
        countryCode: String = AppConfig.DEFAULT_COUNTRY_CODE,
        mode: ContentSourceMode = contentSourceMode
    ): Result<List<Track>> =
        fetchHomeDiscoveryBatch(
            countryCode = countryCode,
            mode = mode,
            refreshGeneration = 0,
            forceRefresh = false,
            artistSeeds = emptyList()
        ).map { it.tracks }

    suspend fun fetchHomeDiscoveryBatch(
        countryCode: String = AppConfig.DEFAULT_COUNTRY_CODE,
        mode: ContentSourceMode = contentSourceMode,
        refreshGeneration: Int = 0,
        forceRefresh: Boolean = false,
        artistSeeds: List<String> = emptyList()
    ): Result<DiscoveryFetchResult> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                val basePack = when (countryCode.uppercase(Locale.US)) {
                    "IN" -> listOf(
                        "latest hindi songs official audio",
                        "trending punjabi songs official audio",
                        "top bollywood romantic hits audio",
                        "viral indian music hits",
                        "new indie hindi acoustic songs",
                        "latest tamil telugu hit songs audio",
                        "chill lofi bollywood beats",
                        "sufi acoustic soulful hindi songs"
                    )
                    "JP" -> listOf(
                        "latest jpop hits official audio",
                        "japanese viral music hits",
                        "tokyo city pop chill songs",
                        "anime ending theme music",
                        "new jrock indie releases audio",
                        "japanese r&b soul songs",
                        "shibuya chill acoustic japan",
                        "trending japan chart songs"
                    )
                    else -> AppConfig.DISCOVERY_QUERIES_HOME + listOf(
                        "indie alternative fresh songs audio",
                        "electronic melodic house new tracks",
                        "acoustic singer songwriter hits",
                        "modern hip hop chill beats audio"
                    )
                }
                val artistQueries = artistSeeds
                    .filter { it.isNotBlank() }
                    .map { "$it songs official audio" }
                val combinedPool = (basePack + artistQueries).distinct()
                val startIdx = if (combinedPool.isEmpty()) 0 else {
                    (refreshGeneration * 2) % combinedPool.size
                }
                val selectedQueries = buildList {
                    val count = minOf(3, combinedPool.size)
                    for (i in 0 until count) {
                        add(combinedPool[(startIdx + i) % combinedPool.size])
                    }
                    // Include one rotated top/liked artist query when available
                    if (artistQueries.isNotEmpty()) {
                        val aQuery = artistQueries[refreshGeneration % artistQueries.size]
                        if (aQuery !in this) add(aQuery)
                    }
                }.take(4)

                var usedContinuation = false
                var rawFetched = 0
                val seedsUsed = mutableListOf<String>()
                val collected = mutableListOf<Track>()

                val results = coroutineScope {
                    selectedQueries.map { query ->
                        async {
                            discoverySemaphore.withPermit {
                                val cacheKey = "home_search:${mode.name}:${query.lowercase(Locale.US)}"
                                withTimeoutOrNull(10_000L) {
                                    searchMusicSongsPage(
                                        query = query,
                                        mode = mode,
                                        cacheKey = cacheKey,
                                        advancePage = forceRefresh
                                    ).first
                                } ?: DiscoveryFetchResult(emptyList(), listOf("timeout:$query"), false, 0, fromMusicSongsEndpoint = true)
                            }
                        }
                    }.awaitAll()
                }

                val uploadDatesMs = HashMap<String, Long>()
                for (res in results) {
                    if (res.usedContinuationPage) usedContinuation = true
                    rawFetched += res.rawFetched
                    seedsUsed.addAll(res.seedsUsed)
                    uploadDatesMs.putAll(res.uploadDatesMs)
                    collected.addAll(res.tracks)
                }

                val filtered = TrackContentFilter.filterTracksWithStats(
                    railName = "home_discovery_songs",
                    tracks = collected.distinctBy { it.id },
                    mode = mode,
                    fromMusicSongsEndpoint = true
                ).tracks
                if (filtered.isEmpty()) throw IOException("Unable to load music discovery feed. Check your connection.")
                DiscoveryFetchResult(
                    tracks = filtered,
                    seedsUsed = seedsUsed,
                    usedContinuationPage = usedContinuation,
                    rawFetched = rawFetched,
                    uploadDatesMs = uploadDatesMs,
                    fromMusicSongsEndpoint = true
                )
            }
        }

    suspend fun fetchNewReleasesAndCharts(): Result<Pair<List<Track>, List<Track>>> =
        fetchNewReleasesAndChartsBatch(
            countryCode = AppConfig.DEFAULT_COUNTRY_CODE,
            mode = contentSourceMode,
            refreshGeneration = 0,
            forceRefresh = false,
            artistSeeds = emptyList()
        ).map { it.latest to it.charts }

    suspend fun fetchNewReleasesAndChartsBatch(
        countryCode: String = AppConfig.DEFAULT_COUNTRY_CODE,
        mode: ContentSourceMode = contentSourceMode,
        refreshGeneration: Int = 0,
        forceRefresh: Boolean = false,
        artistSeeds: List<String> = emptyList()
    ): Result<NewFeedFetchResult> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                val cal = Calendar.getInstance()
                val year = cal.get(Calendar.YEAR)
                val monthName = cal.getDisplayName(Calendar.MONTH, Calendar.LONG, Locale.US).orEmpty()
                val regionPacks = when (countryCode.uppercase(Locale.US)) {
                    "IN" -> listOf(
                        "new hindi songs $monthName $year",
                        "latest punjabi releases $year official audio",
                        "new bollywood songs $year",
                        "fresh indian indie music $year",
                        "new pop music releases this week official audio",
                        "latest tamil telugu songs $year",
                        "trending viral top songs $year",
                        "new romantic acoustic songs $year"
                    )
                    "JP" -> listOf(
                        "new jpop songs $monthName $year",
                        "latest japanese music releases $year",
                        "new anime theme songs $year",
                        "viral japan top songs $year",
                        "new pop music releases this week official audio",
                        "fresh city pop indie japan $year"
                    )
                    else -> listOf(
                        "new music releases $monthName $year official audio",
                        "new music releases this week official audio",
                        "fresh pop indie songs $year",
                        "latest hip hop r&b songs $year",
                        "trending viral top 50 music hits $year",
                        "new electronic melodic songs $year",
                        "new acoustic singer songwriter $year"
                    )
                }
                val artistQueries = artistSeeds
                    .filter { it.isNotBlank() }
                    .map { "$it new song $year" }
                val queryPool = (regionPacks + artistQueries).distinct()
                val startIdx = if (queryPool.isEmpty()) 0 else (refreshGeneration * 2) % queryPool.size
                val latestQueries = buildList {
                    val count = minOf(2, queryPool.size)
                    for (i in 0 until count) {
                        add(queryPool[(startIdx + i) % queryPool.size])
                    }
                    if (artistQueries.isNotEmpty()) {
                        val aQuery = artistQueries[refreshGeneration % artistQueries.size]
                        if (aQuery !in this) add(aQuery)
                    }
                }.take(3)

                val uploadDatesMs = HashMap<String, Long>()
                val seedsUsed = mutableListOf<String>()
                var usedContinuation = false
                var rawFetched = 0

                val latestResults = coroutineScope {
                    latestQueries.map { q ->
                        async {
                            discoverySemaphore.withPermit {
                                val key = "new_search:${mode.name}:${q.lowercase(Locale.US)}"
                                withTimeoutOrNull(10_000L) {
                                    searchMusicSongsPage(
                                        query = q,
                                        mode = mode,
                                        cacheKey = key,
                                        advancePage = forceRefresh
                                    ).first
                                } ?: DiscoveryFetchResult(emptyList(), listOf("timeout:$q"), false, 0, fromMusicSongsEndpoint = true)
                            }
                        }
                    }.awaitAll()
                }

                val latestCollected = mutableListOf<Track>()
                for (res in latestResults) {
                    if (res.usedContinuationPage) usedContinuation = true
                    rawFetched += res.rawFetched
                    seedsUsed.addAll(res.seedsUsed)
                    uploadDatesMs.putAll(res.uploadDatesMs)
                    latestCollected.addAll(res.tracks)
                }

                // Kiosk charts with validated continuation Page token; falls back cleanly to rotated MUSIC_SONGS query pack.
                val kioskCacheKey = "new_kiosk:${mode.name}:${countryCode.uppercase(Locale.US)}"
                var kioskItems: List<Track> = emptyList()
                val cachedKioskPage = if (forceRefresh) discoveryPageCache.get(kioskCacheKey) else null
                val cachedKioskUrl = lastKioskUrls[kioskCacheKey].orEmpty()
                if (forceRefresh && cachedKioskUrl.isNotBlank() && Page.isValid(cachedKioskPage)) {
                    kioskItems = withTimeoutOrNull(10_000L) {
                        try {
                            val more = KioskInfo.getMoreItems(service, cachedKioskUrl, cachedKioskPage)
                            val next = more.nextPage
                            if (Page.isValid(next)) {
                                discoveryPageCache.put(kioskCacheKey, next!!)
                            } else {
                                discoveryPageCache.remove(kioskCacheKey)
                            }
                            usedContinuation = true
                            seedsUsed.add("kiosk_cont:$countryCode")
                            val raw = more.items.filterIsInstance<StreamInfoItem>()
                            rawFetched += raw.size
                            raw.filter { !it.isShortFormContent && it.duration in 60L..600L }
                                .filter {
                                    TrackContentFilter.evaluateStreamItem(
                                        item = it,
                                        mode = mode,
                                        fromMusicSongsEndpoint = false
                                    ).allowed
                                }
                                .map { item ->
                                    val t = item.toTrack()
                                    val ts = extractUploadEpochMs(item)
                                    if (ts > 0L && t.id.isNotBlank()) uploadDatesMs[t.id] = ts
                                    t
                                }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Throwable) {
                            discoveryPageCache.remove(kioskCacheKey)
                            emptyList()
                        }
                    }.orEmpty()
                } else if (!forceRefresh || !Page.isValid(cachedKioskPage)) {
                    kioskItems = withTimeoutOrNull(10_000L) {
                        try {
                            val defaultKiosk = service.kioskList.defaultKioskExtractor
                            defaultKiosk.fetchPage()
                            lastKioskUrls[kioskCacheKey] = defaultKiosk.url
                            val page = defaultKiosk.initialPage
                            if (Page.isValid(page.nextPage)) {
                                discoveryPageCache.put(kioskCacheKey, page.nextPage!!)
                            } else {
                                discoveryPageCache.remove(kioskCacheKey)
                            }
                            seedsUsed.add("kiosk:$countryCode")
                            val raw = page.items.filterIsInstance<StreamInfoItem>()
                            rawFetched += raw.size
                            raw.filter { !it.isShortFormContent && it.duration in 60L..600L }
                                .filter {
                                    TrackContentFilter.evaluateStreamItem(
                                        item = it,
                                        mode = mode,
                                        fromMusicSongsEndpoint = false
                                    ).allowed
                                }
                                .map { item ->
                                    val t = item.toTrack()
                                    val ts = extractUploadEpochMs(item)
                                    if (ts > 0L && t.id.isNotBlank()) uploadDatesMs[t.id] = ts
                                    t
                                }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Throwable) {
                            discoveryPageCache.remove(kioskCacheKey)
                            emptyList()
                        }
                    }.orEmpty()
                }

                // If kiosk yielded nothing (or exhausted without next page), advance to next rotated MUSIC_SONGS query pack.
                val chartsFallbackQuery = queryPool[(startIdx + 2) % queryPool.size]
                val chartsRaw = if (kioskItems.size >= 6) {
                    kioskItems
                } else {
                    val chartKey = "new_charts_search:${mode.name}:${chartsFallbackQuery.lowercase(Locale.US)}"
                    val fallbackRes = withTimeoutOrNull(10_000L) {
                        searchMusicSongsPage(
                            query = chartsFallbackQuery,
                            mode = mode,
                            cacheKey = chartKey,
                            advancePage = forceRefresh
                        ).first
                    }
                    if (fallbackRes != null) {
                        if (fallbackRes.usedContinuationPage) usedContinuation = true
                        rawFetched += fallbackRes.rawFetched
                        seedsUsed.addAll(fallbackRes.seedsUsed)
                        uploadDatesMs.putAll(fallbackRes.uploadDatesMs)
                    }
                    (kioskItems + fallbackRes?.tracks.orEmpty()).distinctBy { it.id }
                }

                val filteredLatest = TrackContentFilter.filterTracksWithStats(
                    railName = "new_latest",
                    tracks = latestCollected.distinctBy { it.id },
                    mode = mode,
                    fromMusicSongsEndpoint = true
                ).tracks
                val filteredCharts = TrackContentFilter.filterTracksWithStats(
                    railName = "new_charts",
                    tracks = chartsRaw.distinctBy { it.id },
                    mode = mode,
                    fromMusicSongsEndpoint = kioskItems.size < 6
                ).tracks

                if (filteredLatest.isEmpty() && filteredCharts.isEmpty()) {
                    throw IOException("Could not reach streaming catalog.")
                }
                NewFeedFetchResult(
                    latest = filteredLatest,
                    charts = filteredCharts,
                    uploadDatesMs = uploadDatesMs,
                    seedsUsed = seedsUsed,
                    usedContinuationPage = usedContinuation,
                    rawFetched = rawFetched
                )
            }
        }

    private fun extractUploadEpochMs(item: StreamInfoItem): Long = runCatching {
        item.uploadDate?.offsetDateTime()?.toInstant()?.toEpochMilli() ?: -1L
    }.getOrDefault(-1L)

    fun getDefaultRadioStations(): List<RadioStation> {
        val palettes = listOf(
            0xFFFF2D55L to 0xFFFF7A59L,
            0xFF0A84FFL to 0xFF5E5CE6L,
            0xFFFF9F0AL to 0xFFFF375FL,
            0xFFBF5AF2L to 0xFF5E5CE6L,
            0xFF30D158L to 0xFF0A84FFL,
            0xFFFF375FL to 0xFFFFD60AL,
            0xFF64D2FFL to 0xFF0A84FFL,
            0xFFFF6961L to 0xFFFF9F0AL
        )
        return AppConfig.RADIO_SEED_QUERIES.mapIndexed { idx, (id, title, query) ->
            val (c1, c2) = palettes[idx % palettes.size]
            RadioStation(
                id = id,
                title = title,
                subtitle = "Endless station · Powered by Cadence",
                seedQuery = query,
                accentHex = c1,
                secondaryHex = c2
            )
        }
    }

    fun getDefaultMoodsAndGenres(): List<MoodGenre> = listOf(
        MoodGenre("pop", "Pop", "pop hits music official audio", 0xFFFF2D55L, 0xFFC01036L),
        MoodGenre("hiphop", "Hip-Hop", "hip hop rap hits audio", 0xFF5E5CE6L, 0xFF2D2B8CL),
        MoodGenre("chill", "Chill", "chill lofi beats music", 0xFF0A84FFL, 0xFF004C99L),
        MoodGenre("workout", "Workout", "high energy workout music", 0xFFFF9F0AL, 0xFFC65A00L),
        MoodGenre("rnb", "R&B / Soul", "smooth r&b soul music", 0xFFBF5AF2L, 0xFF6E1E99L),
        MoodGenre("indie", "Indie", "indie alternative music", 0xFF30D158L, 0xFF147A33L),
        MoodGenre("bollywood", "Bollywood", "latest hindi music hits", 0xFFFF375FL, 0xFF9E1432L),
        MoodGenre("electronic", "Electronic", "melodic house edm music", 0xFF32ADE6L, 0xFF0E5E87L)
    )

    private fun selectBestAudioStream(
        streams: List<AudioStream>,
        preferOpus: Boolean,
        maxBitrateKbps: Int
    ): AudioStream? {
        val progressive = streams.filter {
            it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.content.isNotBlank()
        }
        val pool = progressive.ifEmpty { streams.filter { it.content.isNotBlank() } }
        if (pool.isEmpty()) return null

        val capped = pool.filter { it.averageBitrate in 1..maxBitrateKbps }.ifEmpty {
            val minPositive = pool.filter { it.averageBitrate > 0 }.minOfOrNull { it.averageBitrate }
            if (minPositive != null) {
                pool.filter { it.averageBitrate == minPositive }
            } else {
                pool
            }
        }

        val opusFormats = setOf(MediaFormat.OPUS, MediaFormat.WEBMA_OPUS)
        val aacFormats = setOf(MediaFormat.M4A)

        return capped.maxWithOrNull(
            compareBy<AudioStream>(
                { stream ->
                    val isOpus = stream.format in opusFormats
                    val isAac = stream.format in aacFormats
                    when {
                        preferOpus && isOpus -> 2
                        preferOpus && isAac -> 1
                        !preferOpus && isAac -> 2
                        !preferOpus && isOpus -> 1
                        else -> 0
                    }
                },
                { it.averageBitrate }
            )
        )
    }

    private fun StreamInfoItem.toTrack(): Track {
        val id = extractVideoId(url)
        return Track(
            id = id,
            title = name.orEmpty().trim(),
            artist = uploaderName.orEmpty().trim().ifBlank { "Unknown Artist" },
            artworkUrl = ArtworkUrlResolver.pickBestUrl(thumbnails, ArtworkKind.SQUARE),
            durationMs = (duration.coerceAtLeast(0L)) * 1000L,
            streamPageUrl = url.orEmpty(),
            viewCount = viewCount,
            uploaderUrl = uploaderUrl.orEmpty()
        )
    }

    private fun PlaylistInfoItem.toPlaylistSummary(kind: String): PlaylistSummary = PlaylistSummary(
        id = url.orEmpty().hashCode().toString(),
        title = name.orEmpty(),
        subtitle = buildString {
            append(uploaderName.orEmpty().ifBlank { kind })
            if (streamCount > 0) append(" · $streamCount songs")
        },
        artworkUrl = ArtworkUrlResolver.pickBestUrl(thumbnails, ArtworkKind.SQUARE),
        url = url.orEmpty(),
        trackCount = streamCount.toInt().coerceAtLeast(0),
        isAlbum = kind.equals("Album", ignoreCase = true)
    )

    private fun ChannelInfoItem.toArtistSummary(): ArtistSummary = ArtistSummary(
        id = url.orEmpty().hashCode().toString(),
        name = name.orEmpty(),
        avatarUrl = ArtworkUrlResolver.pickBestUrl(thumbnails, ArtworkKind.AVATAR),
        channelUrl = url.orEmpty(),
        subscriberText = if (subscriberCount > 0) "${formatCount(subscriberCount)} subscribers" else "",
        description = description.orEmpty()
    )

    private fun extractVideoId(url: String?): String {
        if (url.isNullOrBlank()) return ""
        val matcher = videoIdPattern.matcher(url)
        return if (matcher.find()) matcher.group(1).orEmpty() else url.hashCode().toString()
    }

    private fun formatCount(count: Long): String = formatCompactCount(count)
}
