package com.cadence.music.util

import com.cadence.music.data.model.Track

/**
 * Detects duplicate tracks inside a playlist (keeping first occurrence).
 * Matches exact track IDs first, plus normalized title+artist signatures for
 * re-uploaded duplicates of the same song in local playlists.
 */
object PlaylistCleaner {

    private val topicSuffixRegex = Regex("""\s*-\s*topic$""", RegexOption.IGNORE_CASE)
    private val parenNoiseRegex = Regex(
        """\s*[\(\[\{](?:official\s*(?:music\s*)?video|official\s*audio|audio|lyrics?|lyric\s*video|visualizer|remaster(?:ed)?(?:\s*\d{4})?|hd|4k|hq|explicit|clean)[\)\]\}]""",
        RegexOption.IGNORE_CASE
    )
    private val nonAlnumRegex = Regex("""[^a-z0-9\s]""")
    private val whitespaceRegex = Regex("""\s+""")

    fun normalizeTrackSignature(title: String, artist: String): String {
        val cleanTitle = title
            .replace(parenNoiseRegex, "")
            .lowercase()
            .replace(nonAlnumRegex, " ")
            .replace(whitespaceRegex, " ")
            .trim()
        val cleanArtist = artist
            .replace(topicSuffixRegex, "")
            .lowercase()
            .replace(nonAlnumRegex, " ")
            .replace(whitespaceRegex, " ")
            .trim()
        if (cleanTitle.isBlank()) return ""
        return "$cleanTitle|$cleanArtist"
    }

    fun findDuplicateTracks(tracks: List<Track>): List<Track> {
        val seenIds = HashSet<String>(tracks.size)
        val seenSignatures = HashSet<String>(tracks.size)
        val duplicates = mutableListOf<Track>()

        for (track in tracks) {
            val isExactDup = track.id.isNotBlank() && !seenIds.add(track.id)
            if (isExactDup) {
                duplicates.add(track)
                continue
            }
            val sig = normalizeTrackSignature(track.title, track.artist)
            val isSigDup = sig.isNotEmpty() && !seenSignatures.add(sig)
            if (isSigDup) {
                duplicates.add(track)
            }
        }
        return duplicates
    }

    /**
     * Returns the track IDs of the first occurrence kept for each unique normalized signature.
     */
    fun computeKeptTrackIds(tracks: List<Track>): Set<String> {
        val seenIds = HashSet<String>(tracks.size)
        val seenSignatures = HashSet<String>(tracks.size)
        val keptIds = HashSet<String>(tracks.size)

        for (track in tracks) {
            if (track.id.isNotBlank() && !seenIds.add(track.id)) continue
            val sig = normalizeTrackSignature(track.title, track.artist)
            if (sig.isNotEmpty() && !seenSignatures.add(sig)) continue
            if (track.id.isNotBlank()) keptIds.add(track.id)
        }
        return keptIds
    }

    /**
     * Excludes any kept first-occurrence IDs so exact-ID duplicates can never delete the kept track.
     */
    fun computeSafeDuplicateIdsToRemove(
        duplicateTracks: List<Track>,
        keptIds: Set<String>
    ): Set<String> = duplicateTracks.mapNotNull { it.id.takeIf { id -> id.isNotBlank() && id !in keptIds } }.toSet()
}
