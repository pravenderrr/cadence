package com.cadence.music.util

import java.util.Locale

/**
 * Single source of truth for displaying audio format & bitrate badges across
 * Now Playing, track details, and Downloads. Always returns ALL CAPS (e.g., OPUS 160K).
 */
object AudioFormatHelper {

    private val whitespaceRegex = Regex("\\s+")
    private val nonDigitRegex = Regex("[^0-9]")
    private val illegalFileCharRegex = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")
    private val unsafeIdRegex = Regex("[^A-Za-z0-9_-]")

    fun sanitizeId(raw: String): String = raw.replace(unsafeIdRegex, "_")

    fun normalizeCodec(rawCodec: String?, mimeType: String? = null): String {
        val codec = rawCodec.orEmpty().trim().lowercase(Locale.ROOT)
        val mime = mimeType.orEmpty().trim().lowercase(Locale.ROOT)
        return when {
            codec.contains("opus") || mime.contains("opus") -> "OPUS"
            codec.contains("mp4a") -> "AAC"
            codec.contains("aac") || mime.contains("aac") -> "AAC"
            codec.contains("m4a") || mime.contains("mp4") -> "M4A"
            codec.contains("mp3") || mime.contains("mpeg") -> "MP3"
            codec.contains("flac") || mime.contains("flac") -> "FLAC"
            codec.contains("vorbis") || mime.contains("vorbis") -> "OGG"
            codec.contains("webm") || mime.contains("webm") -> "OPUS"
            codec.isNotBlank() -> codec.uppercase(Locale.ROOT).take(8)
            else -> "AUDIO"
        }
    }

    fun formatQualityBadge(
        rawCodec: String?,
        bitrateKbps: Int,
        mimeType: String? = null
    ): String {
        val codec = normalizeCodec(rawCodec, mimeType)
        val roundedKbps = roundBitrate(bitrateKbps)
        return if (roundedKbps > 0) {
            "$codec ${roundedKbps}K".uppercase(Locale.ROOT)
        } else {
            codec.uppercase(Locale.ROOT)
        }
    }

    fun formatExistingLabel(label: String?): String {
        val clean = label.orEmpty().trim()
        if (clean.isEmpty()) return ""
        val parts = clean.split(whitespaceRegex).filter { it.isNotBlank() }
        val codec = normalizeCodec(parts.firstOrNull())
        val kbpsRaw = parts.getOrNull(1)?.replace(nonDigitRegex, "")?.toIntOrNull() ?: 0
        return if (kbpsRaw > 0) {
            "$codec ${roundBitrate(kbpsRaw)}K".uppercase(Locale.ROOT)
        } else {
            clean.uppercase(Locale.ROOT)
        }
    }

    fun extensionFor(rawCodec: String?, mimeType: String? = null): String {
        val normalized = normalizeCodec(rawCodec, mimeType)
        return when (normalized) {
            "OPUS" -> "webm"
            "AAC", "M4A" -> "m4a"
            "MP3" -> "mp3"
            "FLAC" -> "flac"
            "OGG" -> "ogg"
            else -> "m4a"
        }
    }

    /**
     * Real container MIME type for `DocumentFile.createFile(mimeType, displayName)`
     * so Android's SAF assigns the correct file extension automatically without doubling.
     */
    fun containerMimeType(rawCodec: String?, mimeType: String? = null): String {
        return when (extensionFor(rawCodec, mimeType)) {
            "webm" -> "audio/webm"
            "m4a" -> "audio/mp4"
            "mp3" -> "audio/mpeg"
            "flac" -> "audio/flac"
            "ogg" -> "audio/ogg"
            else -> "audio/mp4"
        }
    }

    /**
     * Produces a clean base filename (NO extension) safe for SAF and POSIX filesystems.
     */
    fun sanitizeFileBaseName(title: String, artist: String, fallbackId: String): String {
        val joined = if (artist.isNotBlank()) "$title - $artist" else title
        val cleaned = joined
            .replace(illegalFileCharRegex, "_")
            .replace(whitespaceRegex, " ")
            .trim()
            .trimEnd('.')
            .take(80)
        return cleaned.ifBlank {
            sanitizeId(fallbackId).ifBlank { "cadence_track" }
        }
    }

    /**
     * Produces a safe directory name for playlist/album subfolders across SAF and POSIX filesystems.
     */
    fun sanitizeFolderName(rawTitle: String, fallback: String = "Collection"): String {
        val cleaned = rawTitle
            .replace(illegalFileCharRegex, "_")
            .replace(whitespaceRegex, " ")
            .trim()
            .trimEnd('.', ' ')
            .take(64)
        return cleaned.ifBlank {
            sanitizeId(fallback).ifBlank { "Collection" }
        }
    }

    fun mimeTypeForPath(path: String): String {
        val cleanPath = path.substringBefore('?').substringBefore('#')
        val ext = cleanPath.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when (ext) {
            "webm", "opus" -> "audio/webm"
            "m4a", "mp4", "aac" -> "audio/mp4"
            "mp3" -> "audio/mpeg"
            "flac" -> "audio/flac"
            "ogg" -> "audio/ogg"
            else -> "audio/mp4"
        }
    }

    private fun roundBitrate(bitrateKbps: Int): Int {
        if (bitrateKbps <= 0) return 0
        return when {
            bitrateKbps in 42..56 -> 48
            bitrateKbps in 57..72 -> 64
            bitrateKbps in 88..104 -> 96
            bitrateKbps in 118..138 -> 128
            bitrateKbps in 148..172 -> 160
            bitrateKbps in 182..205 -> 192
            bitrateKbps in 240..272 -> 256
            bitrateKbps in 304..336 -> 320
            else -> bitrateKbps
        }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 MB"
        val kb = bytes / 1024.0
        val mb = kb / 1024.0
        val gb = mb / 1024.0
        return when {
            gb >= 1.0 -> String.format(Locale.ROOT, "%.2f GB", gb)
            mb >= 1.0 -> String.format(Locale.ROOT, "%.1f MB", mb)
            else -> String.format(Locale.ROOT, "%.0f KB", kb.coerceAtLeast(1.0))
        }
    }
}
