package com.cadence.music.util

import com.cadence.music.data.local.PlaylistTrackCrossRef
import com.cadence.music.data.model.Track

/**
 * Pure, testable helpers for Playlist Organize Mode (multi-select).
 * Keeps filter-aware Select All math, sequential position assignment, and
 * SQLite bind-parameter chunking consistent between UI, ViewModel, and unit tests.
 */
object PlaylistBulkOrganize {

    const val SQLITE_DELETE_CHUNK_SIZE = 500

    fun toggleSelection(selectedIds: Set<String>, trackId: String): Set<String> {
        if (trackId.isBlank()) return selectedIds
        return if (trackId in selectedIds) selectedIds - trackId else selectedIds + trackId
    }

    fun areAllSelected(selectedIds: Set<String>, selectableIds: Set<String>): Boolean {
        return selectableIds.isNotEmpty() && selectedIds.containsAll(selectableIds)
    }

    fun toggleSelectAll(selectedIds: Set<String>, selectableIds: Set<String>): Set<String> {
        if (selectableIds.isEmpty()) return selectedIds
        return if (areAllSelected(selectedIds, selectableIds)) {
            selectedIds - selectableIds
        } else {
            selectedIds + selectableIds
        }
    }

    fun pruneSelection(selectedIds: Set<String>, validIds: Set<String>): Set<String> {
        if (selectedIds.isEmpty()) return selectedIds
        return selectedIds.intersect(validIds)
    }

    /**
     * Builds new [PlaylistTrackCrossRef] entries for tracks not already in [existingRefs],
     * preserving the order of [orderedTracks] and assigning sequential `position` values
     * starting after the current max position.
     */
    fun buildNewTrackRefs(
        playlistId: Long,
        orderedTracks: List<Track>,
        existingRefs: List<PlaylistTrackCrossRef>,
        now: Long = System.currentTimeMillis()
    ): List<PlaylistTrackCrossRef> {
        val existingIds = existingRefs.mapTo(HashSet(existingRefs.size)) { it.trackId }
        val seenInBatch = HashSet<String>(orderedTracks.size)
        var nextPosition = (existingRefs.maxOfOrNull { it.position } ?: -1) + 1
        val result = ArrayList<PlaylistTrackCrossRef>(orderedTracks.size)
        for (track in orderedTracks) {
            if (track.id.isBlank()) continue
            if (track.id in existingIds || !seenInBatch.add(track.id)) continue
            result.add(
                PlaylistTrackCrossRef(
                    playlistId = playlistId,
                    trackId = track.id,
                    title = track.title,
                    artist = track.artist,
                    artworkUrl = track.artworkUrl,
                    streamPageUrl = track.streamPageUrl,
                    durationMs = track.durationMs,
                    addedAt = now,
                    position = nextPosition++
                )
            )
        }
        return result
    }

    fun chunkTrackIds(
        trackIds: Collection<String>,
        chunkSize: Int = SQLITE_DELETE_CHUNK_SIZE
    ): List<List<String>> {
        val safeSize = chunkSize.coerceAtLeast(1)
        if (trackIds.isEmpty()) return emptyList()
        return trackIds.filter { it.isNotBlank() }.distinct().chunked(safeSize)
    }

    /**
     * Source playlist tracks may only be deleted during a move when at least one
     * destination playlist was confirmed to exist inside the same transaction.
     */
    fun shouldDeleteSourceOnMove(validTargetsFound: Int): Boolean = validTargetsFound > 0

    /**
     * Formats the user-visible toast message when copying selected tracks into a single
     * destination playlist, accurately reflecting only newly inserted tracks.
     */
    fun formatSingleTargetCopyMessage(insertedCount: Int, targetName: String): String {
        if (insertedCount <= 0) return "Selected songs are already in that playlist"
        val countLabel = if (insertedCount == 1) "1 song" else "$insertedCount songs"
        return "Added $countLabel to $targetName"
    }
}
