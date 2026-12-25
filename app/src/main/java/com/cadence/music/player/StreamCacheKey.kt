package com.cadence.music.player

/**
 * Shared quality-scoped Media3 SimpleCache byte-cache key helper used by
 * playback ([PlayerController]), queue preloading ([QueuePreloader]), and
 * cache prefix checks ([StreamCacheProvider]).
 */
internal object StreamCacheKey {
    fun byteCacheKey(
        trackId: String,
        preferOpus: Boolean,
        maxBitrateKbps: Int
    ): String {
        val codec = if (preferOpus) "opus" else "aac"
        return "$trackId#$codec#$maxBitrateKbps"
    }
}
