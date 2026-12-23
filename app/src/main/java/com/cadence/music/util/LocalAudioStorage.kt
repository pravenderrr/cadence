package com.cadence.music.util

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Unified helper handling both SAF `content://` URIs and standard `File` paths
 * for existence checks, sizes, deletion, MIME lookup, Media3 URI conversion,
 * JPEG artwork sizing, subfolder cleanup, and safe persistable permission retention.
 */
object LocalAudioStorage {

    const val DEFAULT_LOCATION_LABEL = "App Storage (Default)"

    fun isContentUri(path: String): Boolean =
        path.startsWith("content://", ignoreCase = true)

    /**
     * Explicit Media3 URI conversion:
     * - `content://...` -> `Uri.parse(path)`
     * - raw filesystem path -> `Uri.fromFile(File(path))`
     */
    fun toMediaUri(path: String): Uri =
        if (isContentUri(path)) {
            Uri.parse(path)
        } else {
            val clean = if (path.startsWith("file://", ignoreCase = true)) {
                Uri.parse(path).path ?: path
            } else path
            Uri.fromFile(File(clean))
        }

    fun exists(context: Context, path: String): Boolean {
        if (path.isBlank()) return false
        return if (isContentUri(path)) {
            runCatching {
                val uri = Uri.parse(path)
                DocumentFile.fromSingleUri(context, uri)?.exists() == true
            }.getOrDefault(false)
        } else {
            runCatching { File(path).exists() }.getOrDefault(false)
        }
    }

    fun fileSizeBytes(context: Context, path: String): Long {
        if (path.isBlank()) return 0L
        return if (isContentUri(path)) {
            runCatching {
                val uri = Uri.parse(path)
                DocumentFile.fromSingleUri(context, uri)?.length()?.coerceAtLeast(0L) ?: 0L
            }.getOrDefault(0L)
        } else {
            runCatching { File(path).length().coerceAtLeast(0L) }.getOrDefault(0L)
        }
    }

    fun delete(context: Context, path: String): Boolean {
        if (path.isBlank()) return false
        return if (isContentUri(path)) {
            runCatching {
                val uri = Uri.parse(path)
                DocumentFile.fromSingleUri(context, uri)?.delete() == true
            }.getOrDefault(false)
        } else {
            runCatching {
                val file = File(path)
                val deleted = if (file.exists()) file.delete() else false
                val tmp = File("$path.tmp")
                if (tmp.exists()) tmp.delete()
                deleted
            }.getOrDefault(false)
        }
    }

    fun extractDisplayName(context: Context, path: String): String {
        if (path.isBlank()) return ""
        return if (isContentUri(path)) {
            runCatching {
                DocumentFile.fromSingleUri(context, Uri.parse(path))?.name.orEmpty()
            }.getOrDefault("")
        } else {
            runCatching { File(path).name }.getOrDefault("")
        }
    }

    /**
     * Deletes an app-private subfolder ONLY when it is strictly inside [rootDir] and empty.
     */
    fun deleteEmptyAppSubfolder(filePath: String, rootDir: File) {
        if (filePath.isBlank() || isContentUri(filePath)) return
        runCatching {
            val parent = File(filePath).parentFile ?: return
            val rootCanonical = rootDir.canonicalPath
            val parentCanonical = parent.canonicalPath
            if (parentCanonical != rootCanonical && parentCanonical.startsWith(rootCanonical + File.separator)) {
                if (parent.isDirectory && parent.listFiles().isNullOrEmpty()) {
                    parent.delete()
                }
            }
        }
    }

    /**
     * Deletes a SAF subfolder under [treeUriString] with name [folderName] if it exists and is empty.
     */
    fun deleteEmptySafSubfolder(context: Context, treeUriString: String, folderName: String) {
        if (treeUriString.isBlank() || folderName.isBlank()) return
        runCatching {
            val root = DocumentFile.fromTreeUri(context, Uri.parse(treeUriString)) ?: return
            val sub = root.findFile(folderName) ?: return
            if (sub.isDirectory && sub.listFiles().isEmpty()) {
                sub.delete()
            }
        }
    }

    /**
     * Finds or creates a sanitized subfolder inside an active SAF tree.
     */
    fun getOrCreateSafSubfolder(context: Context, treeUriString: String, folderName: String): DocumentFile? {
        if (treeUriString.isBlank()) return null
        return runCatching {
            val root = DocumentFile.fromTreeUri(context, Uri.parse(treeUriString)) ?: return@runCatching null
            if (!root.exists() || !root.canWrite()) return@runCatching null
            if (folderName.isBlank()) return@runCatching root
            root.findFile(folderName)?.takeIf { it.isDirectory && it.canWrite() }
                ?: root.createDirectory(folderName)
        }.getOrNull()
    }

    /**
     * Decodes a local artwork image into valid JPEG bytes sized safely for MP4 `covr` atoms.
     */
    fun loadJpegCoverBytes(
        localArtworkPath: String,
        maxDimensionPx: Int = 600,
        maxBytes: Int = 512 * 1024
    ): ByteArray? {
        if (localArtworkPath.isBlank()) return null
        val file = File(localArtworkPath)
        if (!file.exists() || file.length() <= 0L) return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

            var sample = 1
            while (bounds.outWidth / sample > maxDimensionPx * 2 || bounds.outHeight / sample > maxDimensionPx * 2) {
                sample *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
            var bitmap = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return@runCatching null

            val maxSide = maxOf(bitmap.width, bitmap.height)
            if (maxSide > maxDimensionPx) {
                val scale = maxDimensionPx.toFloat() / maxSide.toFloat()
                val targetW = (bitmap.width * scale).toInt().coerceAtLeast(1)
                val targetH = (bitmap.height * scale).toInt().coerceAtLeast(1)
                val scaled = Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
                if (scaled !== bitmap) bitmap.recycle()
                bitmap = scaled
            }

            try {
                var quality = 88
                val out = ByteArrayOutputStream()
                while (quality >= 40) {
                    out.reset()
                    bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
                    if (out.size() <= maxBytes) break
                    quality -= 12
                }
                val bytes = out.toByteArray()
                bytes.takeIf { it.isNotEmpty() && it.size <= maxBytes }
            } finally {
                bitmap.recycle()
            }
        }.getOrNull()
    }

    /**
     * Loads a Binder-safe (`<= 256 KB`) JPEG byte array from [localArtworkPath] for
     * Android 13+ Media3 `MediaMetadata.setArtworkData(bytes, PICTURE_TYPE_FRONT_COVER)`.
     */
    fun loadNotificationArtworkBytes(localArtworkPath: String): ByteArray? =
        loadJpegCoverBytes(localArtworkPath = localArtworkPath, maxDimensionPx = 512, maxBytes = 256 * 1024)

    fun mimeTypeFor(context: Context, path: String): String {
        if (isContentUri(path)) {
            val fromResolver = runCatching {
                context.contentResolver.getType(Uri.parse(path))
            }.getOrNull()
            if (!fromResolver.isNullOrBlank() && fromResolver.startsWith("audio/")) {
                return fromResolver
            }
        }
        return AudioFormatHelper.mimeTypeForPath(path)
    }

    fun isTreeWritable(context: Context, treeUriString: String): Boolean {
        if (treeUriString.isBlank()) return false
        return runCatching {
            val treeUri = Uri.parse(treeUriString)
            val tree = DocumentFile.fromTreeUri(context, treeUri)
            tree != null && tree.exists() && tree.canWrite()
        }.getOrDefault(false)
    }

    fun friendlyFolderLabel(context: Context, treeUriString: String): String {
        if (treeUriString.isBlank()) return DEFAULT_LOCATION_LABEL
        return runCatching {
            val treeUri = Uri.parse(treeUriString)
            val treeDoc = DocumentFile.fromTreeUri(context, treeUri)
            val docName = treeDoc?.name?.takeIf { it.isNotBlank() }
            val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull().orEmpty()
            when {
                docId.startsWith("primary:", ignoreCase = true) -> {
                    val rel = docId.substringAfter(':').trim('/')
                    if (rel.isNotBlank()) rel else (docName ?: "Internal Storage")
                }
                docId.contains(':') -> {
                    val vol = docId.substringBefore(':')
                    val rel = docId.substringAfter(':').trim('/')
                    if (rel.isNotBlank()) "$vol/$rel" else (docName ?: vol)
                }
                docName != null -> docName
                else -> "Custom Folder"
            }
        }.getOrDefault("Custom Folder")
    }

    /**
     * Checks whether a single `content://` download URI belongs to the given SAF tree URI.
     */
    fun uriBelongsToTree(context: Context, singleUriString: String, treeUriString: String): Boolean {
        if (!isContentUri(singleUriString) || treeUriString.isBlank()) return false
        return runCatching {
            val singleUri = Uri.parse(singleUriString)
            val treeUri = Uri.parse(treeUriString)
            if (singleUri.authority != treeUri.authority) return false
            val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val docId = if (DocumentsContract.isDocumentUri(context, singleUri)) {
                runCatching { DocumentsContract.getDocumentId(singleUri) }
                    .getOrNull() ?: singleUri.lastPathSegment.orEmpty()
            } else {
                singleUriString
            }
            singleUriString.contains(Uri.encode(treeDocId)) ||
                docId.startsWith(treeDocId, ignoreCase = false)
        }.getOrDefault(singleUriString.startsWith(treeUriString.substringBeforeLast('/')))
    }

    /**
     * Releases a previously persisted SAF tree URI permission ONLY if it is no longer
     * the active download location AND zero existing `DownloadEntity` rows reference it.
     */
    fun releaseUnusedTreePermission(
        context: Context,
        candidateTreeUriString: String,
        activeTreeUriString: String,
        allDownloadAudioPaths: List<String>
    ) {
        if (candidateTreeUriString.isBlank() || candidateTreeUriString == activeTreeUriString) return
        val stillReferenced = allDownloadAudioPaths.any { path ->
            uriBelongsToTree(context, path, candidateTreeUriString)
        }
        if (stillReferenced) return

        runCatching {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.releasePersistableUriPermission(
                Uri.parse(candidateTreeUriString),
                flags
            )
        }
    }

    /**
     * Cleans up any persisted SAF permissions that are neither active nor referenced by any download.
     */
    fun pruneOrphanedTreePermissions(
        context: Context,
        activeTreeUriString: String,
        allDownloadAudioPaths: List<String>
    ) {
        runCatching {
            val persisted = context.contentResolver.persistedUriPermissions
            persisted.forEach { perm ->
                val uriStr = perm.uri.toString()
                releaseUnusedTreePermission(context, uriStr, activeTreeUriString, allDownloadAudioPaths)
            }
        }
    }
}
