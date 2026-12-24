package com.cadence.music.data.network

import com.cadence.music.config.AppConfig
import com.cadence.music.data.local.CachedLyricsEntity
import com.cadence.music.data.local.CadenceDao
import com.cadence.music.data.model.LyricLine
import com.cadence.music.data.model.LyricsResult
import com.cadence.music.data.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.Collections
import java.util.LinkedHashMap
import java.util.regex.Pattern

/**
 * Integrates the free, keyless LRCLIB REST API (https://lrclib.net/api/get)
 * using the shared OkHttpClient, caches results in bounded LRU memory + Room, and parses
 * [mm:ss.xx] synced LRC timestamps into sorted LyricLine entries.
 */
class LyricsRepository(
    private val okHttpClient: OkHttpClient,
    private val dao: CadenceDao,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val cacheLock = Any()
    private val memoryCache: MutableMap<String, LyricsResult> =
        Collections.synchronizedMap(object : LinkedHashMap<String, LyricsResult>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, LyricsResult>?): Boolean =
                size > MAX_MEMORY_CACHE_ENTRIES
        })
    private val negativeCache: MutableMap<String, Long> =
        Collections.synchronizedMap(object : LinkedHashMap<String, Long>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean =
                size > MAX_NEGATIVE_CACHE_ENTRIES
        })

    fun clearMemoryCache() {
        synchronized(cacheLock) {
            memoryCache.clear()
            negativeCache.clear()
        }
    }

    suspend fun getLyrics(track: Track): LyricsResult = withContext(Dispatchers.IO) {
        val cleanTitle = cleanTrackTitle(track.title)
        val cleanArtist = cleanArtistName(track.artist)
        val cacheKey = "${cleanArtist.lowercase()}::${cleanTitle.lowercase()}"
        val now = clockMs()

        synchronized(cacheLock) {
            memoryCache[cacheKey]?.let { return@withContext it }
            val negAt = negativeCache[cacheKey]
            if (negAt != null) {
                if ((now - negAt) < NEGATIVE_CACHE_TTL_MS) {
                    return@withContext LyricsResult.Unavailable("No matching lyrics found on LRCLIB.")
                } else {
                    negativeCache.remove(cacheKey)
                }
            }
        }

        // Check persistent Room cache
        val cached = dao.getCachedLyrics(cacheKey)
        if (cached != null && (now - cached.fetchedAt) < AppConfig.LYRICS_CACHE_TTL_MS) {
            val result = decodeLyrics(cached.syncedLyrics, cached.plainLyrics, cached.isInstrumental)
            if (result !is LyricsResult.Unavailable) {
                synchronized(cacheLock) { memoryCache[cacheKey] = result }
                return@withContext result
            }
        }

        // Fetch from keyless LRCLIB endpoint
        val urlBuilder = AppConfig.LRCLIB_BASE_URL.toHttpUrlOrNull()?.newBuilder()
            ?: return@withContext LyricsResult.Unavailable()

        urlBuilder.addQueryParameter("track_name", cleanTitle)
        urlBuilder.addQueryParameter("artist_name", cleanArtist)
        if (track.album.isNotBlank()) {
            urlBuilder.addQueryParameter("album_name", track.album)
        }
        val durationSec = (track.durationMs / 1000L).toInt()
        if (durationSec > 0) {
            urlBuilder.addQueryParameter("duration", durationSec.toString())
        }

        val request = Request.Builder()
            .url(urlBuilder.build())
            .header("User-Agent", "Cadence-Android/1.0 (https://github.com/cadence-music)")
            .get()
            .build()

        var shouldNegativeCache = false
        val result = runCatching {
            okHttpClient.newCall(request).execute().use { response ->
                if (response.code == 404) {
                    shouldNegativeCache = true
                    return@use LyricsResult.Unavailable("No matching lyrics found on LRCLIB.")
                }
                if (!response.isSuccessful) {
                    // Never negative-cache 429 or 5xx transient failures.
                    return@use LyricsResult.Unavailable("Lyrics service temporarily unavailable (${response.code}).")
                }
                val body = response.body?.string().orEmpty()
                if (body.isBlank()) {
                    shouldNegativeCache = true
                    return@use LyricsResult.Unavailable()
                }
                val json = JSONObject(body)
                val isInstrumental = json.optBoolean("instrumental", false)
                val synced = json.optString("syncedLyrics").takeIf { it.isNotBlank() && it != "null" }
                val plain = json.optString("plainLyrics").takeIf { it.isNotBlank() && it != "null" }

                val decoded = decodeLyrics(synced, plain, isInstrumental)
                if (decoded is LyricsResult.Unavailable) {
                    shouldNegativeCache = true
                    return@use decoded
                }

                dao.upsertCachedLyrics(
                    CachedLyricsEntity(
                        cacheKey = cacheKey,
                        trackId = track.id,
                        syncedLyrics = synced,
                        plainLyrics = plain,
                        isInstrumental = isInstrumental,
                        fetchedAt = now
                    )
                )
                decoded
            }
        }.getOrElse {
            // Never negative-cache offline or IO exceptions.
            LyricsResult.Unavailable("Couldn't load lyrics offline.")
        }

        synchronized(cacheLock) {
            if (result !is LyricsResult.Unavailable) {
                negativeCache.remove(cacheKey)
                memoryCache[cacheKey] = result
            } else if (shouldNegativeCache) {
                negativeCache[cacheKey] = now
            }
        }
        result
    }

    private fun decodeLyrics(
        syncedLyrics: String?,
        plainLyrics: String?,
        isInstrumental: Boolean
    ): LyricsResult {
        if (isInstrumental) return LyricsResult.Instrumental
        if (!syncedLyrics.isNullOrBlank()) {
            val parsed = parseLrc(syncedLyrics)
            if (parsed.isNotEmpty()) return LyricsResult.Synced(parsed)
        }
        if (!plainLyrics.isNullOrBlank()) {
            return LyricsResult.Plain(plainLyrics.trim())
        }
        return LyricsResult.Unavailable()
    }

    fun parseLrc(rawLrc: String): List<LyricLine> {
        val lines = mutableListOf<LyricLine>()
        rawLrc.lineSequence().forEach { rawLine ->
            val matcher = lrcLinePattern.matcher(rawLine.trim())
            if (matcher.matches()) {
                val min = matcher.group(1)?.toLongOrNull() ?: 0L
                val sec = matcher.group(2)?.toLongOrNull() ?: 0L
                val fracRaw = matcher.group(3).orEmpty()
                val millis = when (fracRaw.length) {
                    1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
                    2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
                    3 -> fracRaw.toLongOrNull() ?: 0L
                    else -> 0L
                }
                val text = matcher.group(4).orEmpty().trim()
                val timestampMs = (min * 60_000L) + (sec * 1_000L) + millis
                if (text.isNotEmpty()) {
                    lines.add(LyricLine(timestampMs, text))
                }
            }
        }
        return lines.sortedBy { it.timeMs }
    }

    private fun cleanTrackTitle(raw: String): String {
        var cleaned = raw.trim()
        if (cleaned.contains(" - ")) {
            val parts = cleaned.split(" - ", limit = 2)
            if (parts.size == 2 && parts[1].length >= 2) {
                cleaned = parts[1].trim()
            }
        }
        cleaned = titleCleanPattern.matcher(cleaned).replaceAll("").trim()
        return cleaned.ifBlank { raw.trim() }
    }

    private fun cleanArtistName(raw: String): String {
        return raw
            .replace(topicSuffixRegex, "")
            .replace(vevoSuffixRegex, "")
            .trim()
            .ifBlank { raw.trim() }
    }

    companion object {
        const val MAX_MEMORY_CACHE_ENTRIES = 100
        const val MAX_NEGATIVE_CACHE_ENTRIES = 120
        const val NEGATIVE_CACHE_TTL_MS = 6L * 60 * 60 * 1000L

        private val lrcLinePattern = Pattern.compile("\\[(\\d{1,2}):(\\d{2})(?:[.:](\\d{1,3}))?](.*)")
        private val titleCleanPattern = Pattern.compile(
            "\\s*[(\\[](official|lyric|audio|video|hd|4k|hq|mv|visualizer|music video|feat\\.?[^)\\]]*)[)\\]]",
            Pattern.CASE_INSENSITIVE
        )
        private val topicSuffixRegex = Regex("\\s*-\\s*Topic$", RegexOption.IGNORE_CASE)
        private val vevoSuffixRegex = Regex("\\s*VEVO$", RegexOption.IGNORE_CASE)
    }
}
