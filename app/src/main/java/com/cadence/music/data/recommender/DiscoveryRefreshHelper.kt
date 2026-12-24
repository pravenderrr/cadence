package com.cadence.music.data.recommender

import com.cadence.music.data.model.Track
import org.json.JSONArray
import kotlin.math.abs

/**
 * Thread-safe bounded LRU/ring buffer of track IDs used to avoid repeating
 * recently displayed songs across consecutive pull-to-refresh gestures.
 */
class BoundedIdRingBuffer(val maxSize: Int = DEFAULT_COOLDOWN_CAPACITY) {

    private val ids = LinkedHashSet<String>()

    @Synchronized
    fun addAll(newIds: Collection<String>) {
        for (raw in newIds) {
            val id = raw.trim()
            if (id.isEmpty()) continue
            // Re-insert so most recently shown IDs stay at the tail.
            ids.remove(id)
            ids.add(id)
            while (ids.size > maxSize) {
                val iter = ids.iterator()
                if (iter.hasNext()) {
                    iter.next()
                    iter.remove()
                }
            }
        }
    }

    @Synchronized
    fun snapshot(): Set<String> = ids.toSet()

    @Synchronized
    fun orderedList(): List<String> = ids.toList()

    @Synchronized
    fun size(): Int = ids.size

    @Synchronized
    fun loadFrom(restoredIds: Collection<String>) {
        ids.clear()
        addAll(restoredIds)
    }

    @Synchronized
    fun clear() {
        ids.clear()
    }

    fun serialize(): String = JSONArray(orderedList()).toString()

    companion object {
        const val DEFAULT_COOLDOWN_CAPACITY = 200

        fun deserialize(raw: String?): List<String> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                buildList(arr.length()) {
                    for (i in 0 until arr.length()) {
                        val value = arr.optString(i).trim()
                        if (value.isNotEmpty()) add(value)
                    }
                }
            }.getOrDefault(emptyList())
        }
    }
}

/**
 * Per-tab refresh state (generation counter, last emitted snapshot, and bounded cooldown buffer).
 */
class TabRefreshState(maxCooldownIds: Int = BoundedIdRingBuffer.DEFAULT_COOLDOWN_CAPACITY) {

    @Volatile
    var refreshGeneration: Int = 0
        private set

    val recentlyShownIds = BoundedIdRingBuffer(maxCooldownIds)

    @Volatile
    var previousSnapshotIds: Set<String> = emptySet()
        private set

    @Synchronized
    fun restore(generation: Int, restoredRecentIds: Collection<String>) {
        if (refreshGeneration == 0 && generation > 0) {
            refreshGeneration = generation
        }
        if (recentlyShownIds.size() == 0 && restoredRecentIds.isNotEmpty()) {
            recentlyShownIds.loadFrom(restoredRecentIds)
        }
    }

    @Synchronized
    fun nextGeneration(): Int {
        refreshGeneration += 1
        return refreshGeneration
    }

    @Synchronized
    fun recordEmitted(emittedIds: Collection<String>) {
        val clean = emittedIds.filter { it.isNotBlank() }.toSet()
        previousSnapshotIds = clean
        recentlyShownIds.addAll(clean)
    }

    @Synchronized
    fun clear() {
        refreshGeneration = 0
        previousSnapshotIds = emptySet()
        recentlyShownIds.clear()
    }

    fun computeMetrics(newIds: Set<String>, oldIds: Set<String>): RefreshOverlapMetrics {
        if (oldIds.isEmpty()) {
            return RefreshOverlapMetrics(newlyAddedCount = newIds.size, overlapCount = 0)
        }
        val overlap = newIds.count { it in oldIds }
        val newlyAdded = newIds.size - overlap
        return RefreshOverlapMetrics(newlyAddedCount = newlyAdded, overlapCount = overlap)
    }
}

data class RefreshOverlapMetrics(
    val newlyAddedCount: Int,
    val overlapCount: Int
)

/**
 * Thread-safe bounded LRU cache for continuation Page tokens so long sessions
 * do not accumulate unbounded tokens in memory.
 */
class LruPageCache<V>(private val maxEntries: Int = 40) {

    private val map = object : LinkedHashMap<String, V>(maxEntries + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, V>?): Boolean {
            return size > maxEntries
        }
    }

    @Synchronized
    fun get(key: String): V? = map[key]

    @Synchronized
    fun put(key: String, value: V) {
        map[key] = value
    }

    @Synchronized
    fun remove(key: String) {
        map.remove(key)
    }

    @Synchronized
    fun clear() {
        map.clear()
    }

    @Synchronized
    fun size(): Int = map.size
}

/**
 * Pure, deterministic freshness-aware rail ranker shared by Home and New tabs.
 *
 * Partition order:
 * 1. Fresh/unseen (`id !in previousSnapshotIds && id !in recentlyShownIds`)
 * 2. Cooldown pool (`id in recentlyShownIds && id !in previousSnapshotIds`)
 * 3. Previous snapshot fallback (`id in previousSnapshotIds`)
 */
object FreshnessRanker {

    fun rankRail(
        candidates: List<Track>,
        previousSnapshotIds: Set<String>,
        recentlyShownIds: Set<String>,
        excludeIds: Set<String> = emptySet(),
        targetCount: Int,
        maxPerArtist: Int = 2,
        refreshGeneration: Int = 0,
        uploadDatesMs: Map<String, Long> = emptyMap(),
        sortByDateWithinTier: Boolean = false,
        baseScores: Map<String, Double> = emptyMap()
    ): List<Track> {
        if (targetCount <= 0 || candidates.isEmpty()) return emptyList()

        val deduped = candidates
            .filter { it.id.isNotBlank() && it.id !in excludeIds }
            .distinctBy { it.id }

        if (deduped.isEmpty()) return emptyList()

        val fresh = mutableListOf<Track>()
        val cooldown = mutableListOf<Track>()
        val prevFallback = mutableListOf<Track>()

        for (track in deduped) {
            when {
                track.id !in previousSnapshotIds && track.id !in recentlyShownIds -> fresh.add(track)
                track.id !in previousSnapshotIds -> cooldown.add(track)
                else -> prevFallback.add(track)
            }
        }

        val comparator = if (sortByDateWithinTier) {
            compareByDescending<Track> {
                val ts = uploadDatesMs[it.id] ?: -1L
                if (ts > 0L) 1 else 0
            }.thenByDescending {
                val ts = uploadDatesMs[it.id] ?: -1L
                if (ts > 0L) ts else Long.MIN_VALUE
            }.thenBy {
                stableRotationKey(it.id, refreshGeneration)
            }
        } else {
            compareByDescending<Track> { track ->
                val base = baseScores[track.id] ?: 0.0
                // Mild deterministic jitter keeps high-affinity songs relevant while rotating ties & near-ties.
                val jitter = (stableRotationKey(track.id, refreshGeneration) % 100) / 500.0
                base + jitter
            }.thenBy {
                stableRotationKey(it.id, refreshGeneration)
            }
        }

        val orderedTiers = listOf(
            fresh.sortedWith(comparator),
            cooldown.sortedWith(comparator),
            prevFallback.sortedWith(comparator)
        )

        val picked = mutableListOf<Track>()
        val pickedIds = HashSet<String>(targetCount)
        val artistCounts = HashMap<String, Int>()
        val artistCap = maxPerArtist.coerceAtLeast(1)

        // Pass 1: respect freshness tiers AND per-artist cap.
        for (tier in orderedTiers) {
            for (track in tier) {
                if (picked.size >= targetCount) break
                val artistKey = normalizeArtistKey(track.artist)
                val used = artistCounts[artistKey] ?: 0
                if (used < artistCap) {
                    picked.add(track)
                    pickedIds.add(track.id)
                    artistCounts[artistKey] = used + 1
                }
            }
            if (picked.size >= targetCount) break
        }

        // Pass 2: if strict artist cap left the rail below targetCount, relax artist cap only
        // (preserving freshness tier priority and cross-rail excludeIds).
        if (picked.size < targetCount) {
            for (tier in orderedTiers) {
                for (track in tier) {
                    if (picked.size >= targetCount) break
                    if (track.id !in pickedIds) {
                        picked.add(track)
                        pickedIds.add(track.id)
                    }
                }
                if (picked.size >= targetCount) break
            }
        }

        return picked
    }

    /**
     * Rotates a list by a deterministic step derived from [refreshGeneration] without losing items.
     */
    fun <T> rotateSlice(
        items: List<T>,
        refreshGeneration: Int,
        limit: Int,
        step: Int = 3
    ): List<T> {
        if (items.isEmpty() || limit <= 0) return emptyList()
        if (items.size <= 1 || refreshGeneration <= 0) return items.take(limit)
        val offset = ((refreshGeneration * step) % items.size + items.size) % items.size
        return buildList(minOf(limit, items.size)) {
            for (i in 0 until minOf(limit, items.size)) {
                add(items[(offset + i) % items.size])
            }
        }
    }

    private fun normalizeArtistKey(artist: String): String =
        artist.trim()
            .lowercase()
            .removeSuffix(" - topic")
            .trim()
            .ifBlank { "unknown" }

    private fun stableRotationKey(id: String, generation: Int): Int {
        var h = 1125899907
        for (ch in id) {
            h = 31 * h + ch.code
        }
        h = 31 * h + (generation * 2654435761L).toInt()
        return abs(h)
    }
}
