package com.cadence.music.player

import androidx.media3.common.Player

/**
 * Pure, JVM-testable transition, intent, progress-hold, and artwork cache-key rules
 * shared across [PlayerController], [NowPlayingSheet], [MiniPlayer], and [CadenceArtworkImage].
 */
object PlaybackTransitionState {
    const val ART_SCALE_EXPANDED = 1.0f
    const val ART_SCALE_PAUSED = 0.88f
    const val LOADING_RING_DEBOUNCE_MS = 275L

    /**
     * Resolves the new `isUserPaused` intent whenever Media3 fires `onPlayWhenReadyChanged`.
     *
     * - Whenever `playWhenReady` becomes `true` (including notification/headset resume),
     *   `isUserPaused` is cleared immediately.
     * - When `playWhenReady` becomes `false`, internal track switches/crossfades and
     *   `PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM` do NOT collapse the artwork.
     * - Only explicit pause / interruption reasons set `isUserPaused = true`.
     */
    fun resolveUserPausedOnPlayWhenReadyChange(
        playWhenReady: Boolean,
        reason: Int,
        isInternalTransition: Boolean,
        currentIsUserPaused: Boolean
    ): Boolean {
        if (playWhenReady) return false
        if (isInternalTransition) return currentIsUserPaused
        if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
            return currentIsUserPaused
        }
        return when (reason) {
            Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST,
            Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS,
            Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY,
            Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE -> true
            else -> currentIsUserPaused
        }
    }

    /**
     * Playback intent driving album art scale and the center Play/Pause icon.
     * Stays `true` during buffering, extraction, seeking, crossfading, and auto-advance.
     */
    fun deriveIsArtExpanded(
        playWhenReady: Boolean,
        isUserPaused: Boolean
    ): Boolean = playWhenReady && !isUserPaused

    fun deriveAlbumArtScale(isArtExpanded: Boolean): Float =
        if (isArtExpanded) ART_SCALE_EXPANDED else ART_SCALE_PAUSED

    /**
     * Returns `true` when elapsed progress MUST be held at `pendingStartPositionMs`
     * instead of reading `controller.currentPosition` or extrapolating frames.
     *
     * Pairing `mediaId == currentTrackId` with monotonic `transitionToken` guarantees
     * that replaying the same track ID or skipping between duplicate queue entries
     * cannot leak the outgoing item's elapsed position.
     */
    fun shouldHoldProgress(
        isExtracting: Boolean,
        isCrossfading: Boolean,
        playbackState: Int,
        activeMediaId: String?,
        currentTrackId: String?,
        transitionToken: Long,
        appliedTransitionToken: Long,
        readyTransitionToken: Long
    ): Boolean {
        if (currentTrackId.isNullOrBlank()) return true
        if (isExtracting || isCrossfading) return true
        if (playbackState != Player.STATE_READY) return true
        if (activeMediaId != currentTrackId) return true
        if (transitionToken <= 0L) return true
        return appliedTransitionToken != transitionToken || readyTransitionToken != transitionToken
    }

    fun isTrackReadyForProgress(
        isExtracting: Boolean,
        isCrossfading: Boolean,
        playbackState: Int,
        activeMediaId: String?,
        currentTrackId: String?,
        transitionToken: Long,
        appliedTransitionToken: Long,
        readyTransitionToken: Long
    ): Boolean = !shouldHoldProgress(
        isExtracting = isExtracting,
        isCrossfading = isCrossfading,
        playbackState = playbackState,
        activeMediaId = activeMediaId,
        currentTrackId = currentTrackId,
        transitionToken = transitionToken,
        appliedTransitionToken = appliedTransitionToken,
        readyTransitionToken = readyTransitionToken
    )
}

/**
 * Resolution-tiered Coil memory cache suffixes so low-res thumbnails and blurred
 * backdrops can never overwrite or be returned into full-resolution cover slots.
 */
enum class ArtworkCacheTier(val keySuffix: String) {
    FULL("::full"),
    THUMB("::thumb"),
    BACKDROP_128("::128")
}

/**
 * Builds a canonical Coil `memoryCacheKey` for an artwork URL/path and resolution tier.
 * Identical URLs across tracks (e.g., songs sharing an album cover) map to the exact same key.
 */
fun buildArtworkMemoryCacheKey(
    canonicalUrl: String,
    tier: ArtworkCacheTier
): String? {
    val normalized = canonicalUrl.trim()
    if (normalized.isEmpty()) return null
    val cleaned = if (normalized.startsWith("file://", ignoreCase = true)) {
        normalized.removePrefix("file://").removePrefix("FILE://")
    } else {
        normalized
    }
    return cleaned + tier.keySuffix
}
