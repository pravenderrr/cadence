package com.cadence.music.util

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Spec-compliant pure-Kotlin ISO BMFF (MP4 / M4A) iTunes metadata writer.
 *
 * Writes a valid ISO `meta` FullBox (4-byte version/flags `0x00000000` + `hdlr` `mdir` box
 * + `ilst` with `©nam`, `©ART`, `©alb`, and `covr` JPEG type `13`) inside `moov/udta`.
 *
 * Offset preservation:
 * - If `moov` is at the end of the file (after `mdat`/`moof`), zero offsets change.
 * - Progressive MP4 (`moov` before `mdat`): patches every `stco` (32-bit) and `co64` (64-bit)
 *   chunk offset inside `moov` pointing at or after `oldMoovEnd`.
 * - Fragmented YouTube DASH MP4 (`mvex` present, `moov` before `moof`): inspects every
 *   subsequent top-level `moof` -> `traf` -> `tfhd` and patches `base_data_offset` when
 *   flag `0x000001` is set (`trun` `data_offset` stays relative and valid).
 *
 * Fails safely via `runCatching` and NEVER corrupts the input audio file.
 */
object Mp4MetadataWriter {

    private data class BoxHeader(
        val offset: Long,
        val size: Long,
        val headerSize: Int,
        val type: String
    ) {
        val end: Long get() = offset + size
        val contentOffset: Long get() = offset + headerSize
    }

    /**
     * Tags [sourceFile] into [outputFile] (which may be a different staging file).
     * Returns true if metadata was written cleanly, false if caller should fall back to untagged copy.
     */
    fun tagFile(
        sourceFile: File,
        outputFile: File,
        title: String,
        artist: String,
        album: String,
        coverJpegBytes: ByteArray?
    ): Boolean {
        if (!sourceFile.exists() || sourceFile.length() < 32L) return false
        if (title.isBlank() && artist.isBlank() && album.isBlank() && (coverJpegBytes == null || coverJpegBytes.isEmpty())) {
            return false
        }

        val tempOut = File(outputFile.parentFile, "${outputFile.name}.tagtmp")
        return runCatching {
            val fileLen = sourceFile.length()
            val topBoxes = readTopLevelBoxes(sourceFile, fileLen) ?: return@runCatching false
            val moovBox = topBoxes.firstOrNull { it.type == "moov" } ?: return@runCatching false
            if (moovBox.size < 8L || moovBox.size > 32L * 1024L * 1024L) {
                return@runCatching false // Guard against abnormal moov size on mobile RAM
            }

            val oldMoovBytes = ByteArray(moovBox.size.toInt())
            RandomAccessFile(sourceFile, "r").use { raf ->
                raf.seek(moovBox.offset)
                raf.readFully(oldMoovBytes)
            }

            val metaBox = buildMetaFullBox(
                title = title,
                artist = artist,
                album = album,
                coverJpegBytes = coverJpegBytes
            )
            val newMoovBytesUnsized = injectMetaIntoMoov(oldMoovBytes, metaBox) ?: return@runCatching false
            val sizeDelta = (newMoovBytesUnsized.size - oldMoovBytes.size).toLong()

            val hasDataAfterMoov = topBoxes.any { (it.type == "mdat" || it.type == "moof") && it.offset > moovBox.offset }
            val isFragmented = moovContainsBoxType(oldMoovBytes, "mvex")

            val finalMoovBytes = if (sizeDelta != 0L && hasDataAfterMoov) {
                if (!patchMoovChunkOffsets(newMoovBytesUnsized, moovBox.end, sizeDelta)) {
                    return@runCatching false
                }
                newMoovBytesUnsized
            } else {
                newMoovBytesUnsized
            }

            // Stream file to tempOut, swapping moov and patching moof/tfhd base_data_offset when needed.
            if (tempOut.exists()) tempOut.delete()
            RandomAccessFile(sourceFile, "r").use { src ->
                tempOut.outputStream().buffered(64 * 1024).use { out ->
                    for (box in topBoxes) {
                        when {
                            box.type == "moov" -> {
                                out.write(finalMoovBytes)
                            }
                            box.type == "moof" && isFragmented && sizeDelta != 0L && box.offset > moovBox.offset -> {
                                if (box.size > 16L * 1024L * 1024L) return@runCatching false
                                val moofBytes = ByteArray(box.size.toInt())
                                src.seek(box.offset)
                                src.readFully(moofBytes)
                                patchMoofBaseDataOffsets(moofBytes, moovBox.end, sizeDelta)
                                out.write(moofBytes)
                            }
                            else -> {
                                copyRange(src, box.offset, box.size, out)
                            }
                        }
                    }
                    out.flush()
                }
            }

            if (tempOut.length() != sourceFile.length() + sizeDelta) {
                tempOut.delete()
                return@runCatching false
            }

            if (outputFile.exists()) outputFile.delete()
            if (!tempOut.renameTo(outputFile)) {
                tempOut.copyTo(outputFile, overwrite = true)
                tempOut.delete()
            }
            true
        }.getOrElse {
            runCatching { tempOut.delete() }
            false
        }
    }

    private fun readTopLevelBoxes(file: File, fileLen: Long): List<BoxHeader>? {
        val boxes = mutableListOf<BoxHeader>()
        RandomAccessFile(file, "r").use { raf ->
            var offset = 0L
            while (offset + 8L <= fileLen) {
                val hdr = readBoxHeader(raf, offset, fileLen) ?: return null
                boxes.add(hdr)
                offset = hdr.end
            }
            if (offset != fileLen || boxes.none { it.type == "ftyp" || it.type == "moov" }) {
                return null
            }
        }
        return boxes
    }

    private fun readBoxHeader(raf: RandomAccessFile, offset: Long, limit: Long): BoxHeader? {
        if (offset + 8L > limit) return null
        raf.seek(offset)
        val size32 = raf.readInt().toLong() and 0xFFFFFFFFL
        val typeBytes = ByteArray(4)
        raf.readFully(typeBytes)
        val type = String(typeBytes, Charsets.ISO_8859_1)
        val (fullSize, hdrSize) = when (size32) {
            0L -> (limit - offset) to 8
            1L -> {
                if (offset + 16L > limit) return null
                val size64 = raf.readLong()
                if (size64 < 16L || offset + size64 > limit) return null
                size64 to 16
            }
            else -> {
                if (size32 < 8L || offset + size32 > limit) return null
                size32 to 8
            }
        }
        return BoxHeader(offset = offset, size = fullSize, headerSize = hdrSize, type = type)
    }

    private fun copyRange(src: RandomAccessFile, start: Long, length: Long, out: java.io.OutputStream) {
        src.seek(start)
        val buf = ByteArray(64 * 1024)
        var remaining = length
        while (remaining > 0L) {
            val toRead = minOf(buf.size.toLong(), remaining).toInt()
            val read = src.read(buf, 0, toRead)
            if (read <= 0) break
            out.write(buf, 0, read)
            remaining -= read
        }
    }

    private fun buildMetaFullBox(
        title: String,
        artist: String,
        album: String,
        coverJpegBytes: ByteArray?
    ): ByteArray {
        val hdlr = buildMdirHandlerBox()
        val ilstItems = ByteArrayOutputStream()
        if (title.isNotBlank()) {
            ilstItems.write(buildTextItem(byteArrayOf(0xA9.toByte(), 'n'.code.toByte(), 'a'.code.toByte(), 'm'.code.toByte()), title))
        }
        if (artist.isNotBlank()) {
            ilstItems.write(buildTextItem(byteArrayOf(0xA9.toByte(), 'A'.code.toByte(), 'R'.code.toByte(), 'T'.code.toByte()), artist))
        }
        if (album.isNotBlank()) {
            ilstItems.write(buildTextItem(byteArrayOf(0xA9.toByte(), 'a'.code.toByte(), 'l'.code.toByte(), 'b'.code.toByte()), album))
        }
        if (coverJpegBytes != null && coverJpegBytes.isNotEmpty()) {
            ilstItems.write(buildCoverItem(coverJpegBytes))
        }
        val ilstBox = wrapBox("ilst".toByteArray(Charsets.ISO_8859_1), ilstItems.toByteArray())

        // Spec-compliant ISO `meta` FullBox: 4-byte version/flags (0x00000000) + hdlr + ilst
        val metaPayload = ByteArrayOutputStream()
        metaPayload.write(byteArrayOf(0, 0, 0, 0))
        metaPayload.write(hdlr)
        metaPayload.write(ilstBox)
        return wrapBox("meta".toByteArray(Charsets.ISO_8859_1), metaPayload.toByteArray())
    }

    private fun buildMdirHandlerBox(): ByteArray {
        val payload = ByteArrayOutputStream()
        payload.write(byteArrayOf(0, 0, 0, 0)) // version & flags
        payload.write(byteArrayOf(0, 0, 0, 0)) // pre_defined
        payload.write("mdir".toByteArray(Charsets.ISO_8859_1))
        payload.write("appl".toByteArray(Charsets.ISO_8859_1)) // reserved[0] (iTunes convention)
        payload.write(ByteArray(8)) // reserved[1..2]
        payload.write(0) // null-terminated empty name string
        return wrapBox("hdlr".toByteArray(Charsets.ISO_8859_1), payload.toByteArray())
    }

    private fun buildTextItem(atomType: ByteArray, value: String): ByteArray {
        val utf8 = value.toByteArray(Charsets.UTF_8)
        val dataPayload = ByteArrayOutputStream()
        dataPayload.write(byteArrayOf(0, 0, 0, 1)) // data type indicator: 1 = UTF-8 text
        dataPayload.write(byteArrayOf(0, 0, 0, 0)) // locale
        dataPayload.write(utf8)
        val dataBox = wrapBox("data".toByteArray(Charsets.ISO_8859_1), dataPayload.toByteArray())
        return wrapBox(atomType, dataBox)
    }

    private fun buildCoverItem(jpegBytes: ByteArray): ByteArray {
        val dataPayload = ByteArrayOutputStream()
        dataPayload.write(byteArrayOf(0, 0, 0, 13)) // data type indicator: 13 = JPEG
        dataPayload.write(byteArrayOf(0, 0, 0, 0)) // locale
        dataPayload.write(jpegBytes)
        val dataBox = wrapBox("data".toByteArray(Charsets.ISO_8859_1), dataPayload.toByteArray())
        return wrapBox("covr".toByteArray(Charsets.ISO_8859_1), dataBox)
    }

    private fun wrapBox(type4: ByteArray, payload: ByteArray): ByteArray {
        val total = 8 + payload.size
        val buf = ByteBuffer.allocate(total).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(total)
        buf.put(type4, 0, 4)
        buf.put(payload)
        return buf.array()
    }

    private fun injectMetaIntoMoov(moovBytes: ByteArray, metaBox: ByteArray): ByteArray? {
        if (moovBytes.size < 8) return null
        val moovHeaderSize = headerSizeOf(moovBytes, 0, moovBytes.size) ?: return null
        val out = ByteArrayOutputStream()
        var replacedUdta = false
        var pos = moovHeaderSize
        while (pos + 8 <= moovBytes.size) {
            val childSize = readBoxSize(moovBytes, pos, moovBytes.size) ?: return null
            val childType = String(moovBytes, pos + 4, 4, Charsets.ISO_8859_1)
            if (childType == "udta") {
                val newUdta = replaceMetaInUdta(moovBytes, pos, pos + childSize, metaBox) ?: return null
                out.write(newUdta)
                replacedUdta = true
            } else {
                out.write(moovBytes, pos, childSize)
            }
            pos += childSize
        }
        if (pos != moovBytes.size) return null
        if (!replacedUdta) {
            out.write(wrapBox("udta".toByteArray(Charsets.ISO_8859_1), metaBox))
        }
        return wrapBox("moov".toByteArray(Charsets.ISO_8859_1), out.toByteArray())
    }

    private fun replaceMetaInUdta(
        src: ByteArray,
        udtaStart: Int,
        udtaEnd: Int,
        metaBox: ByteArray
    ): ByteArray? {
        val hdrSize = headerSizeOf(src, udtaStart, udtaEnd) ?: return null
        val payload = ByteArrayOutputStream()
        var pos = udtaStart + hdrSize
        while (pos + 8 <= udtaEnd) {
            val childSize = readBoxSize(src, pos, udtaEnd) ?: return null
            val childType = String(src, pos + 4, 4, Charsets.ISO_8859_1)
            if (childType != "meta") {
                payload.write(src, pos, childSize)
            }
            pos += childSize
        }
        payload.write(metaBox)
        return wrapBox("udta".toByteArray(Charsets.ISO_8859_1), payload.toByteArray())
    }

    private fun moovContainsBoxType(moovBytes: ByteArray, targetType: String): Boolean {
        val hdrSize = headerSizeOf(moovBytes, 0, moovBytes.size) ?: return false
        var pos = hdrSize
        while (pos + 8 <= moovBytes.size) {
            val childSize = readBoxSize(moovBytes, pos, moovBytes.size) ?: return false
            val childType = String(moovBytes, pos + 4, 4, Charsets.ISO_8859_1)
            if (childType == targetType) return true
            pos += childSize
        }
        return false
    }

    private fun patchMoovChunkOffsets(
        moovBytes: ByteArray,
        oldMoovEnd: Long,
        sizeDelta: Long
    ): Boolean {
        val hdrSize = headerSizeOf(moovBytes, 0, moovBytes.size) ?: return false
        return patchContainerOffsets(moovBytes, hdrSize, moovBytes.size, oldMoovEnd, sizeDelta)
    }

    private fun patchContainerOffsets(
        bytes: ByteArray,
        start: Int,
        end: Int,
        oldMoovEnd: Long,
        sizeDelta: Long
    ): Boolean {
        val containers = setOf("trak", "mdia", "minf", "stbl", "edts", "dinf")
        var pos = start
        while (pos + 8 <= end) {
            val childSize = readBoxSize(bytes, pos, end) ?: return false
            val childHdr = headerSizeOf(bytes, pos, end) ?: return false
            val childType = String(bytes, pos + 4, 4, Charsets.ISO_8859_1)
            val contentStart = pos + childHdr
            val contentEnd = pos + childSize
            when (childType) {
                in containers -> {
                    if (!patchContainerOffsets(bytes, contentStart, contentEnd, oldMoovEnd, sizeDelta)) {
                        return false
                    }
                }
                "stco" -> {
                    if (contentStart + 8 > contentEnd) return false
                    val bb = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
                    val entryCount = bb.getInt(contentStart + 4)
                    val entriesStart = contentStart + 8
                    if (entryCount < 0 || entriesStart + entryCount * 4L > contentEnd) return false
                    for (i in 0 until entryCount) {
                        val entryPos = entriesStart + i * 4
                        val oldVal = bb.getInt(entryPos).toLong() and 0xFFFFFFFFL
                        if (oldVal >= oldMoovEnd) {
                            val newVal = oldVal + sizeDelta
                            if (newVal < 0L || newVal > 0xFFFFFFFFL) return false
                            bb.putInt(entryPos, newVal.toInt())
                        }
                    }
                }
                "co64" -> {
                    if (contentStart + 8 > contentEnd) return false
                    val bb = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
                    val entryCount = bb.getInt(contentStart + 4)
                    val entriesStart = contentStart + 8
                    if (entryCount < 0 || entriesStart + entryCount * 8L > contentEnd) return false
                    for (i in 0 until entryCount) {
                        val entryPos = entriesStart + i * 8
                        val oldVal = bb.getLong(entryPos)
                        if (oldVal >= oldMoovEnd) {
                            val newVal = oldVal + sizeDelta
                            if (newVal < 0L) return false
                            bb.putLong(entryPos, newVal)
                        }
                    }
                }
            }
            pos = contentEnd
        }
        return true
    }

    /**
     * Patches `base_data_offset` (flag `0x000001`) inside every `moof/traf/tfhd` box for
     * fragmented YouTube DASH MP4 files when `moov` sits before `moof`.
     */
    private fun patchMoofBaseDataOffsets(
        moofBytes: ByteArray,
        oldMoovEnd: Long,
        sizeDelta: Long
    ) {
        val moofHdr = headerSizeOf(moofBytes, 0, moofBytes.size) ?: return
        val bb = ByteBuffer.wrap(moofBytes).order(ByteOrder.BIG_ENDIAN)
        var pos = moofHdr
        while (pos + 8 <= moofBytes.size) {
            val childSize = readBoxSize(moofBytes, pos, moofBytes.size) ?: return
            val childHdr = headerSizeOf(moofBytes, pos, moofBytes.size) ?: return
            val childType = String(moofBytes, pos + 4, 4, Charsets.ISO_8859_1)
            val childEnd = pos + childSize
            if (childType == "traf") {
                var tPos = pos + childHdr
                while (tPos + 8 <= childEnd) {
                    val subSize = readBoxSize(moofBytes, tPos, childEnd) ?: break
                    val subHdr = headerSizeOf(moofBytes, tPos, childEnd) ?: break
                    val subType = String(moofBytes, tPos + 4, 4, Charsets.ISO_8859_1)
                    if (subType == "tfhd") {
                        val cStart = tPos + subHdr
                        // version(1) + flags(3) + track_id(4) + base_data_offset(8)
                        if (cStart + 16 <= tPos + subSize) {
                            val versionFlags = bb.getInt(cStart)
                            val flags = versionFlags and 0x00FFFFFF
                            if ((flags and 0x000001) != 0) {
                                val oldOffset = bb.getLong(cStart + 8)
                                if (oldOffset >= oldMoovEnd) {
                                    val newOffset = oldOffset + sizeDelta
                                    if (newOffset >= 0L) {
                                        bb.putLong(cStart + 8, newOffset)
                                    }
                                }
                            }
                        }
                    }
                    tPos += subSize
                }
            }
            pos = childEnd
        }
    }

    private fun headerSizeOf(bytes: ByteArray, offset: Int, limit: Int): Int? {
        if (offset + 8 > limit) return null
        val size32 = ByteBuffer.wrap(bytes, offset, 4).order(ByteOrder.BIG_ENDIAN).int.toLong() and 0xFFFFFFFFL
        return if (size32 == 1L) {
            if (offset + 16 > limit) null else 16
        } else 8
    }

    private fun readBoxSize(bytes: ByteArray, offset: Int, limit: Int): Int? {
        if (offset + 8 > limit) return null
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val size32 = bb.getInt(offset).toLong() and 0xFFFFFFFFL
        val full = when (size32) {
            0L -> (limit - offset).toLong()
            1L -> {
                if (offset + 16 > limit) return null
                bb.getLong(offset + 8)
            }
            else -> size32
        }
        if (full < 8L || offset + full > limit || full > Int.MAX_VALUE) return null
        return full.toInt()
    }
}
