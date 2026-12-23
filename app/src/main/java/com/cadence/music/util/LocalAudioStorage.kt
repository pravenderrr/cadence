package com.cadence.music.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import java.io.File

/**
 * Unified helper handling both SAF `content://` URIs and standard `File` paths
 * for existence checks, sizes, deletion, MIME lookup, Media3 URI conversion,
 * and safe persistable permission retention.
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
