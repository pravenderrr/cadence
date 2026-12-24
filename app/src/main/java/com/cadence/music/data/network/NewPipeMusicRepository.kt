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
import com.cadence.music.util.ArtworkKind
import com.cadence.music.util.ArtworkUrlResolver
import com.cadence.music.util.MusicContentFilter
import com.cadence.music.util.TrackContentFilter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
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
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Pattern

/**
 * Real NewPipeExtractor music engine backed by YouTube / YouTube Music search,
 * stream extraction, relatedItems radio graphs, and autocomplete suggestions.
 * Zero mock catalogs or fake stream URLs.
 */
class NewPipeMusicRepository(
    downloader: OkHttpDownloader
) {
    private val service: StreamingService = ServiceList.YouTube
    private val streamCache = ConcurrentHashMap<String, ExtractedStream>()
    private val mixCache = ConcurrentHashMap<String, RadioMixResult>()
    private val mixCursors = ConcurrentHashMap<String, MixCursor>()
    private val searchCursors = ConcurrentHashMap<SearchFilter, SearchCursor>()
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
        if (trackId == null) streamCache.clear() else streamCache.remove(trackId)
    }

    fun clearDiscoveryCaches() {
        mixCache.clear()
        mixCursors.clear()
    }

    fun clearAllCaches() {
        streamCache.clear()
        mixCache.clear()
        mixCursors.clear()
    }

    suspend fun getSuggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()
        runCatching {
            service.suggestionExtractor.suggestionList(query.trim()).take(8)
        }.getOrDefault(emptyList())
    }

    suspend fun searchSongs(
        query: String,
        mode: ContentSourceMode = contentSourceMode
    ): Result<List<Track>> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanQuery = query.trim()
            if (cleanQuery.isEmpty()) return@runCatching emptyList()

            val musicResults = runCatching {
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
            runCatching {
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
        runCatching {
            val cleanQuery = query.trim()
            searchCursors.clear()
            if (cleanQuery.isEmpty()) return@runCatching SearchResultsState()

            val songRes = runCatching {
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

            val songs = if (songRes.isNotEmpty() || mode == ContentSourceMode.OFFICIAL_MUSIC_ONLY) {
                songRes
            } else {
                runCatching {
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

            // Strictly skip music video queries when Official Music Only is active
            val videos = if (mode == ContentSourceMode.MUSIC_AND_VIDEOS) {
                runCatching {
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

            val albums = runCatching {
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

            val artists = runCatching {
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

            val playlists = runCatching {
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
                return@runCatching SearchResultsState(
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
            runCatching {
                val clean = query.trim()
                val effectiveFilter = if (filter == SearchFilter.ALL) SearchFilter.SONGS else filter
                val cursor = searchCursors[effectiveFilter]
                    ?: return@runCatching SearchResultsState()
                if (!cursor.query.equals(clean, ignoreCase = true) || !Page.isValid(cursor.nextPage)) {
                    return@runCatching SearchResultsState()
                }
                val qh = service.searchQHFactory.fromQuery(cursor.effectiveQuery, cursor.contentFilter, "")
                val more = SearchInfo.getMoreItems(service, qh, cursor.nextPage)
                searchCursors[effectiveFilter] = cursor.copy(nextPage = more.nextPage)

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
        if (!forceRefresh) {
            val cached = streamCache[track.id]
            if (cached != null && (now - cached.extractedAtMs) < AppConfig.STREAM_CACHE_TTL_MS) {
                return@withContext Result.success(cached)
            }
        }

        runCatching {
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
            streamCache[track.id] = extracted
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
        val fresh = runCatching {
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
            streamCache[track.id]?.relatedTracks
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

        runCatching {
            if (videoId != null) {
                val mixAttempts = listOf(
                    "rdamvm" to "https://www.youtube.com/watch?v=$videoId&list=RDAMVM$videoId",
                    "rd" to "https://www.youtube.com/watch?v=$videoId&list=RD$videoId"
                )
                for ((sourceTag, mixUrl) in mixAttempts) {
                    val info = runCatching { PlaylistInfo.getInfo(service, mixUrl) }.getOrNull()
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
                        return@runCatching result
                    }
                }
            }

            // Final fallback: StreamInfo.relatedItems
            val related = streamCache[seedTrack.id]?.relatedTracks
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
            runCatching {
                val cursor = mixCursors[seedTrackId]
                    ?: return@runCatching RadioMixResult(seedTrackId, "", emptyList(), hasMore = false)
                val page = cursor.nextPage
                if (!Page.isValid(page)) {
                    return@runCatching RadioMixResult(seedTrackId, cursor.playlistUrl, emptyList(), hasMore = false)
                }
                val more = PlaylistInfo.getMoreItems(service, cursor.playlistUrl, page)
                val nextTracks = more.items
                    .filterIsInstance<StreamInfoItem>()
                    .filter { isMusicCandidate(it) }
                    .map { it.toTrack() }
                    .filter { it.id.isNotBlank() && it.id != seedTrackId }
                    .distinctBy { it.id }
                val nextPage = more.nextPage
                mixCursors[seedTrackId] = MixCursor(cursor.playlistUrl, nextPage)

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
        withContext(Dispatchers.IO) {
            runCatching {
                val seeds = seedTracks.distinctBy { it.id }.take(3)
                if (seeds.isEmpty()) return@runCatching emptyList()

                val seedIds = seeds.map { it.id }.toSet()
                val mixes = coroutineScope {
                    seeds.map { seed ->
                        async { fetchRadioMix(seed).getOrNull()?.tracks.orEmpty() }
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
                interleaved.distinctBy { it.id }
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
            runCatching {
                val info = PlaylistInfo.getInfo(service, summary.url)
                info.relatedItems
                    .filterIsInstance<StreamInfoItem>()
                    .filter { !it.isShortFormContent && it.duration > 15L }
                    .map { it.toTrack() }
                    .distinctBy { it.id }
            }
        }

    suspend fun fetchArtistDetail(artist: ArtistSummary): Result<ArtistDetailState> =
        withContext(Dispatchers.IO) {
            runCatching {
                val songs = if (artist.channelUrl.isNotBlank()) {
                    runCatching {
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

                        return@runCatching ArtistDetailState(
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

    suspend fun fetchHomeDiscoveryTracks(
        countryCode: String = AppConfig.DEFAULT_COUNTRY_CODE,
        mode: ContentSourceMode = contentSourceMode
    ): Result<List<Track>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val queries = when (countryCode.uppercase()) {
                    "IN" -> listOf(
                        "latest hindi songs official audio",
                        "trending punjabi songs official audio",
                        "top bollywood romantic hits audio",
                        "viral indian music hits"
                    )
                    "JP" -> listOf(
                        "latest jpop hits official audio",
                        "japanese viral music hits",
                        "tokyo city pop chill songs",
                        "anime ending theme music"
                    )
                    else -> AppConfig.DISCOVERY_QUERIES_HOME
                }
                val collected = mutableListOf<Track>()
                for (query in queries) {
                    val res = searchSongs(query, mode = mode).getOrDefault(emptyList())
                    collected.addAll(res.take(10))
                }
                val filtered = TrackContentFilter.filterTracksWithStats(
                    railName = "home_discovery_songs",
                    tracks = collected,
                    mode = mode,
                    fromMusicSongsEndpoint = true
                ).tracks
                if (filtered.isEmpty()) throw IOException("Unable to load music discovery feed. Check your connection.")
                filtered.distinctBy { it.id }
            }
        }

    suspend fun fetchNewReleasesAndCharts(): Result<Pair<List<Track>, List<Track>>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val latest = searchSongs(AppConfig.DISCOVERY_QUERIES_NEW[0]).getOrDefault(emptyList())
                val charts = runCatching {
                    val kioskList = service.kioskList
                    val defaultKiosk = kioskList.defaultKioskExtractor
                    defaultKiosk.fetchPage()
                    defaultKiosk.initialPage.items
                        .filterIsInstance<StreamInfoItem>()
                        .filter { !it.isShortFormContent && it.duration in 60L..600L }
                        .map { it.toTrack() }
                }.getOrDefault(emptyList()).ifEmpty {
                    searchSongs(AppConfig.DISCOVERY_QUERIES_NEW[1]).getOrDefault(emptyList())
                }

                if (latest.isEmpty() && charts.isEmpty()) {
                    throw IOException("Could not reach streaming catalog.")
                }
                latest.distinctBy { it.id } to charts.distinctBy { it.id }
            }
        }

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

        val capped = pool.filter { it.averageBitrate in 1..maxBitrateKbps }.ifEmpty { pool }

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

    private fun formatCount(count: Long): String = when {
        count >= 1_000_000 -> String.format("%.1fM", count / 1_000_000.0)
        count >= 1_000 -> String.format("%.1fK", count / 1_000.0)
        else -> count.toString()
    }
}
