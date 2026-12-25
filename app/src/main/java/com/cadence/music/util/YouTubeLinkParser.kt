package com.cadence.music.util

import java.net.URI
import java.net.URLDecoder

sealed interface ParsedYouTubeLink {
    data class TrackLink(val videoId: String, val url: String) : ParsedYouTubeLink
    data class PlaylistLink(val playlistId: String, val url: String) : ParsedYouTubeLink
    data class ChannelLink(val channelUrl: String, val displayHint: String) : ParsedYouTubeLink
}

/**
 * Extracts and validates YouTube / YouTube Music URLs from shared text or deep-link intents.
 * Rejects non-YouTube hosts and malformed URLs without throwing.
 */
object YouTubeLinkParser {

    private val allowedHosts = setOf(
        "music.youtube.com",
        "www.youtube.com",
        "youtube.com",
        "m.youtube.com",
        "youtu.be"
    )

    private val urlRegex = Regex("""https?://[^\s<>"')]+""", RegexOption.IGNORE_CASE)
    private val videoIdRegex = Regex("""^[A-Za-z0-9_-]{11}$""")
    private val playlistIdRegex = Regex("""^[A-Za-z0-9_-]{2,}$""")

    fun parseFromSharedText(rawText: String?): ParsedYouTubeLink? {
        if (rawText.isNullOrBlank()) return null
        val match = urlRegex.find(rawText)?.value ?: rawText.trim()
        return parseUrl(match)
    }

    fun parseUrl(rawUrl: String?): ParsedYouTubeLink? {
        if (rawUrl.isNullOrBlank()) return null
        val cleaned = rawUrl.trim().trimEnd('.', ',', ';', '!', '?', ')', ']', ':', '”', '’', '>')
        val uri = runCatching { URI(cleaned) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null

        val host = uri.host?.lowercase() ?: return null
        if (host !in allowedHosts) return null

        val path = uri.rawPath.orEmpty()
        val queryParams = parseQueryParams(uri.rawQuery)

        if (host == "youtu.be") {
            val candidate = path.trim('/').substringBefore('/')
            if (videoIdRegex.matches(candidate)) {
                return ParsedYouTubeLink.TrackLink(
                    videoId = candidate,
                    url = "https://www.youtube.com/watch?v=$candidate"
                )
            }
            return null
        }

        // Video watch / shorts / live / embed links
        val watchVideoId = queryParams["v"]
        if (path.trimEnd('/') == "/watch" && watchVideoId != null && videoIdRegex.matches(watchVideoId)) {
            return ParsedYouTubeLink.TrackLink(
                videoId = watchVideoId,
                url = "https://www.youtube.com/watch?v=$watchVideoId"
            )
        }
        val pathPrefixes = listOf("/shorts/", "/live/", "/embed/")
        for (prefix in pathPrefixes) {
            if (path.startsWith(prefix)) {
                val candidate = path.removePrefix(prefix).substringBefore('/').substringBefore('?')
                if (videoIdRegex.matches(candidate)) {
                    return ParsedYouTubeLink.TrackLink(
                        videoId = candidate,
                        url = "https://www.youtube.com/watch?v=$candidate"
                    )
                }
            }
        }

        // Playlist / album links
        val listId = queryParams["list"]
        if (listId != null && playlistIdRegex.matches(listId)) {
            val canonicalHost = if (host == "music.youtube.com") "music.youtube.com" else "www.youtube.com"
            return ParsedYouTubeLink.PlaylistLink(
                playlistId = listId,
                url = "https://$canonicalHost/playlist?list=$listId"
            )
        }

        // Channel / artist links
        when {
            path.startsWith("/channel/") -> {
                val id = path.removePrefix("/channel/").substringBefore('/').trim()
                if (id.isNotBlank()) {
                    return ParsedYouTubeLink.ChannelLink(
                        channelUrl = "https://www.youtube.com/channel/$id",
                        displayHint = "Artist"
                    )
                }
            }
            path.startsWith("/@") -> {
                val handle = path.removePrefix("/@").substringBefore('/').trim()
                if (handle.isNotBlank()) {
                    return ParsedYouTubeLink.ChannelLink(
                        channelUrl = "https://www.youtube.com/@$handle",
                        displayHint = handle.replace('_', ' ')
                    )
                }
            }
            path.startsWith("/c/") -> {
                val slug = path.removePrefix("/c/").substringBefore('/').trim()
                if (slug.isNotBlank()) {
                    return ParsedYouTubeLink.ChannelLink(
                        channelUrl = "https://www.youtube.com/c/$slug",
                        displayHint = slug.replace('-', ' ')
                    )
                }
            }
            path.startsWith("/user/") -> {
                val user = path.removePrefix("/user/").substringBefore('/').trim()
                if (user.isNotBlank()) {
                    return ParsedYouTubeLink.ChannelLink(
                        channelUrl = "https://www.youtube.com/user/$user",
                        displayHint = user.replace('_', ' ')
                    )
                }
            }
        }

        return null
    }

    private fun parseQueryParams(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        val map = LinkedHashMap<String, String>()
        rawQuery.split('&').forEach { pair ->
            if (pair.isBlank()) return@forEach
            val idx = pair.indexOf('=')
            if (idx > 0) {
                val k = pair.substring(0, idx).lowercase()
                val rawVal = pair.substring(idx + 1)
                val decoded = runCatching { URLDecoder.decode(rawVal, "UTF-8") }.getOrDefault(rawVal)
                if (decoded.isNotBlank() && !map.containsKey(k)) map[k] = decoded
            }
        }
        return map
    }
}
