package com.cadence.music.util

import com.cadence.music.config.AppConfig
import org.schabi.newpipe.extractor.Image

enum class ArtworkKind {
    SQUARE,
    AVATAR,
    BANNER
}

/**
 * Centralized high-resolution artwork resolver for NewPipeExtractor images and
 * Google/YouTube CDN URLs.
 *
 * Guarantees:
 * - Always selects the largest source image from NewPipe lists (`width * height`).
 * - Upgrades square album art/avatars to [AppConfig.ARTWORK_SQUARE_TARGET_PX].
 * - Preserves `fcrop64=` safe-area crop flags on signed YouTube artist banner URLs
 *   by replacing only the `=w\d+` width token instead of overwriting the suffix.
 * - Provides an ordered fallback chain (`hq720.jpg` -> `sddefault.jpg` -> original)
 *   for Coil `onError` retries so older videos never render blank.
 */
object ArtworkUrlResolver {
    private val googleSizeSuffix = Regex("=([whs]\\d+)(-[whs]\\d+)*([^/?#]*)")
    private val googleWidthToken = Regex("=w\\d+")
    private val googleAvatarSizeToken = Regex("=s\\d+([^/?#]*)")
    private val ytImgRegex = Regex("https?://(?:i\\.ytimg\\.com|img\\.youtube\\.com)/vi/([A-Za-z0-9_-]{11})/[^/?#]+\\.jpg(?:\\?[^#]*)?")
    private val ytImgWebpRegex = Regex("https?://(?:i\\.ytimg\\.com|img\\.youtube\\.com)/vi_webp/([A-Za-z0-9_-]{11})/[^/?#]+\\.webp(?:\\?[^#]*)?")

    fun isLocalPath(url: String): Boolean =
        url.startsWith("/") || url.startsWith("file://", ignoreCase = true)

    fun pickBestUrl(images: List<Image>?, kind: ArtworkKind = ArtworkKind.SQUARE): String {
        if (images.isNullOrEmpty()) return ""
        val bestRaw = images
            .filter { it.url.isNotBlank() }
            .maxByOrNull { it.width.toLong() * it.height.toLong() }
            ?.url
            ?: images.lastOrNull { it.url.isNotBlank() }?.url.orEmpty()
        return upgrade(bestRaw, kind)
    }

    fun upgrade(url: String, kind: ArtworkKind = ArtworkKind.SQUARE): String {
        if (url.isBlank() || isLocalPath(url)) return url
        val sq = AppConfig.ARTWORK_SQUARE_TARGET_PX
        val bw = AppConfig.ARTWORK_BANNER_TARGET_WIDTH_PX
        val bh = AppConfig.ARTWORK_BANNER_TARGET_HEIGHT_PX

        return when {
            url.contains("lh3.googleusercontent.com", ignoreCase = true) ||
                url.contains("yt3.googleusercontent.com", ignoreCase = true) ||
                url.contains("googleusercontent.com", ignoreCase = true) ||
                url.contains("yt3.ggpht.com", ignoreCase = true) ||
                url.contains("ggpht.com", ignoreCase = true) -> {
                when (kind) {
                    ArtworkKind.BANNER -> {
                        if (url.contains("fcrop64=", ignoreCase = true)) {
                            // Preserve YouTube's safe-area crop & trailing signature flags.
                            if (googleWidthToken.containsMatchIn(url)) {
                                url.replaceFirst(googleWidthToken, "=w$bw")
                            } else {
                                url
                            }
                        } else if (googleSizeSuffix.containsMatchIn(url)) {
                            url.replace(googleSizeSuffix, "=w$bw-h$bh-l90-rj")
                        } else {
                            appendGoogleSizeSuffix(url, "=w$bw-h$bh-l90-rj")
                        }
                    }
                    ArtworkKind.AVATAR -> {
                        when {
                            googleAvatarSizeToken.containsMatchIn(url) ->
                                url.replace(googleAvatarSizeToken, "=s$sq-c-k-c0x00ffffff-no-rj")
                            googleSizeSuffix.containsMatchIn(url) ->
                                url.replace(googleSizeSuffix, "=w$sq-h$sq-l90-rj")
                            else -> appendGoogleSizeSuffix(url, "=w$sq-h$sq-l90-rj")
                        }
                    }
                    ArtworkKind.SQUARE -> {
                        if (googleSizeSuffix.containsMatchIn(url)) {
                            url.replace(googleSizeSuffix, "=w$sq-h$sq-l90-rj")
                        } else {
                            appendGoogleSizeSuffix(url, "=w$sq-h$sq-l90-rj")
                        }
                    }
                }
            }
            ytImgRegex.containsMatchIn(url) -> {
                val id = ytImgRegex.find(url)?.groupValues?.getOrNull(1) ?: return url
                "https://i.ytimg.com/vi/$id/hq720.jpg"
            }
            ytImgWebpRegex.containsMatchIn(url) -> {
                val id = ytImgWebpRegex.find(url)?.groupValues?.getOrNull(1) ?: return url
                "https://i.ytimg.com/vi/$id/hq720.jpg"
            }
            else -> url
        }
    }

    /**
     * Ordered URL fallback chain for Coil `onError` retries.
     * For YouTube video thumbnails: `hq720.jpg` -> `sddefault.jpg` -> original URL.
     */
    fun buildFallbackUrls(originalUrl: String, kind: ArtworkKind = ArtworkKind.SQUARE): List<String> {
        if (originalUrl.isBlank()) return emptyList()
        if (isLocalPath(originalUrl)) return listOf(originalUrl)

        val candidates = mutableListOf<String>()
        val upgraded = upgrade(originalUrl, kind)
        if (upgraded.isNotBlank()) candidates.add(upgraded)

        val ytId = ytImgRegex.find(originalUrl)?.groupValues?.getOrNull(1)
            ?: ytImgWebpRegex.find(originalUrl)?.groupValues?.getOrNull(1)
        if (ytId != null) {
            candidates.add("https://i.ytimg.com/vi/$ytId/hq720.jpg")
            candidates.add("https://i.ytimg.com/vi/$ytId/sddefault.jpg")
        }

        candidates.add(originalUrl)
        return candidates.filter { it.isNotBlank() }.distinct()
    }

    private fun appendGoogleSizeSuffix(url: String, suffix: String): String {
        val queryIdx = url.indexOf('?')
        val hashIdx = url.indexOf('#')
        val insertIdx = listOf(queryIdx, hashIdx)
            .filter { it >= 0 }
            .minOrNull()
            ?: -1
        return if (insertIdx >= 0) {
            url.substring(0, insertIdx) + suffix + url.substring(insertIdx)
        } else {
            url + suffix
        }
    }
}
