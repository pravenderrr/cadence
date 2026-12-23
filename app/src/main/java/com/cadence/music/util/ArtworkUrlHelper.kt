package com.cadence.music.util

/**
 * Compatibility facade delegating to [ArtworkUrlResolver].
 */
object ArtworkUrlHelper {
    fun upgradeToHighRes(url: String): String =
        ArtworkUrlResolver.upgrade(url, ArtworkKind.SQUARE)

    /**
     * Returns an ordered candidate list from highest resolution down to the original URL.
     */
    fun candidates(originalUrl: String): List<String> =
        ArtworkUrlResolver.buildFallbackUrls(originalUrl, ArtworkKind.SQUARE)
}
