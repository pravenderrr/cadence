package com.cadence.music.util

/**
 * Upgrades YouTube & Google Music thumbnail URLs to high-resolution variants
 * with ordered fallbacks so album art is razor-sharp in Now Playing,
 * Featured Releases, and Playlist headers without breaking older uploads.
 */
object ArtworkUrlHelper {
    private val googleSizeSuffix = Regex("=([whs]\\d+)(-[whs]\\d+)*([^/?#]*)")
    private val ytImgRegex = Regex("https?://i\\.ytimg\\.com/vi/([A-Za-z0-9_-]{11})/[^/?#]+\\.jpg")
    private val ytImgWebpRegex = Regex("https?://i\\.ytimg\\.com/vi_webp/([A-Za-z0-9_-]{11})/[^/?#]+\\.webp")

    fun upgradeToHighRes(url: String): String {
        if (url.isBlank()) return ""
        return when {
            url.contains("googleusercontent.com") || url.contains("ggpht.com") -> {
                if (googleSizeSuffix.containsMatchIn(url)) {
                    url.replace(googleSizeSuffix, "=w1200-h1200-l90-rj")
                } else {
                    "$url=w1200-h1200-l90-rj"
                }
            }
            ytImgRegex.containsMatchIn(url) -> {
                val id = ytImgRegex.find(url)?.groupValues?.getOrNull(1) ?: return url
                "https://i.ytimg.com/vi/$id/maxresdefault.jpg"
            }
            ytImgWebpRegex.containsMatchIn(url) -> {
                val id = ytImgWebpRegex.find(url)?.groupValues?.getOrNull(1) ?: return url
                "https://i.ytimg.com/vi/$id/maxresdefault.jpg"
            }
            else -> url
        }
    }

    /**
     * Returns an ordered candidate list from highest resolution down to the original URL.
     */
    fun candidates(originalUrl: String): List<String> {
        if (originalUrl.isBlank()) return emptyList()
        val list = mutableListOf<String>()
        val high = upgradeToHighRes(originalUrl)
        if (high.isNotBlank()) list.add(high)

        val ytId = ytImgRegex.find(originalUrl)?.groupValues?.getOrNull(1)
            ?: ytImgWebpRegex.find(originalUrl)?.groupValues?.getOrNull(1)
        if (ytId != null) {
            list.add("https://i.ytimg.com/vi/$ytId/sddefault.jpg")
            list.add("https://i.ytimg.com/vi/$ytId/hqdefault.jpg")
        }
        list.add(originalUrl)
        return list.distinct()
    }
}
