package org.leafoffice.feature.home

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.text.format.Formatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.leafoffice.core.model.DocumentRef
import org.leafoffice.core.model.FileKind

private data class RawDownloadItem(
    val uri: String,
    val name: String,
    val size: Long,
    val modifiedMs: Long,
    val folder: String,
)

private data class DedupKey(val name: String, val size: Long, val modifiedMs: Long)

/**
 * Finds supported office/book files in linked folders (recursively scanning subfolders up to
 * depth 6 / 2,000 files) merged with [MediaStore.Downloads], de-duplicated and sorted newest first.
 */
internal suspend fun scanRecentDownloads(
    context: Context,
    linkedTreeUris: List<String>,
    limit: Int = 200,
): List<DocumentRef> = withContext(Dispatchers.IO) {
    val items = mutableListOf<RawDownloadItem>()
    for (treeStr in linkedTreeUris) {
        currentCoroutineContext().ensureActive()
        try {
            items.addAll(queryTree(context, Uri.parse(treeStr)))
        } catch (_: Exception) {
        }
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        try {
            items.addAll(queryMediaStoreDownloads(context))
        } catch (_: Exception) {
        }
    }
    items
        .distinctBy { DedupKey(it.name, it.size, it.modifiedMs) }
        .sortedByDescending { it.modifiedMs }
        .take(limit)
        .map { item ->
            val kind = kindFromName(item.name)
            val sizeStr = if (item.size > 0) Formatter.formatShortFileSize(context, item.size) else ""
            val detail = listOfNotNull(
                item.folder.takeIf { it.isNotBlank() },
                sizeStr.takeIf { it.isNotEmpty() },
            ).joinToString(" · ")
            DocumentRef(
                uri = item.uri,
                name = item.name,
                kind = kind,
                detail = detail,
            )
        }
}

private suspend fun queryTree(context: Context, treeUri: Uri): List<RawDownloadItem> {
    val out = mutableListOf<RawDownloadItem>()
    val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
    val rootLabel = rootDocId.substringAfterLast(':').substringAfterLast('/').ifBlank { "Folder" }

    val queue = ArrayDeque<Triple<String, String, Int>>()
    queue.add(Triple(rootDocId, rootLabel, 0))

    while (queue.isNotEmpty() && out.size < 2000) {
        currentCoroutineContext().ensureActive()
        val (dirId, relPath, depth) = queue.removeFirst()
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, dirId)
        context.contentResolver.query(
            childrenUri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            ),
            null,
            null,
            null,
        )?.use { c ->
            while (c.moveToNext() && out.size < 2000) {
                val id = c.getString(0) ?: continue
                val name = c.getString(1).orEmpty()
                if (name.startsWith(".")) continue
                val mime = c.getString(2).orEmpty()
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    if (depth < 6) {
                        val subPath = if (relPath.isBlank()) name else "$relPath/$name"
                        queue.add(Triple(id, subPath, depth + 1))
                    }
                    continue
                }
                if (!isSupportedName(name)) continue
                val size = if (!c.isNull(3)) c.getLong(3) else 0L
                val mod = if (!c.isNull(4)) c.getLong(4) else 0L
                val fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id).toString()
                out.add(RawDownloadItem(fileUri, name, size, mod, relPath))
            }
        }
    }
    return out
}

private fun queryMediaStoreDownloads(context: Context): List<RawDownloadItem> {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return emptyList()
    val out = mutableListOf<RawDownloadItem>()
    val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
    context.contentResolver.query(
        collection,
        arrayOf(
            MediaStore.Downloads._ID,
            MediaStore.Downloads.DISPLAY_NAME,
            MediaStore.Downloads.SIZE,
            MediaStore.Downloads.DATE_MODIFIED,
        ),
        null,
        null,
        "${MediaStore.Downloads.DATE_MODIFIED} DESC",
    )?.use { c ->
        while (c.moveToNext()) {
            val id = c.getLong(0)
            val name = c.getString(1).orEmpty()
            if (name.startsWith(".") || !isSupportedName(name)) continue
            val size = if (!c.isNull(2)) c.getLong(2) else 0L
            val modSec = if (!c.isNull(3)) c.getLong(3) else 0L
            val uri = ContentUris.withAppendedId(collection, id).toString()
            out.add(RawDownloadItem(uri, name, size, modSec * 1000L, "Downloads"))
        }
    }
    return out
}

internal fun folderDisplayName(treeUriStr: String): String =
    runCatching {
        val docId = DocumentsContract.getTreeDocumentId(Uri.parse(treeUriStr))
        docId.substringAfterLast(':').substringAfterLast('/').ifBlank { docId }
    }.getOrDefault("Folder")

private fun isSupportedName(name: String): Boolean {
    val ext = name.substringAfterLast('.', "").lowercase()
    return ext in setOf("pdf", "docx", "doc", "odt", "epub", "xlsx", "xls", "ods", "csv", "tsv", "txt", "pptx", "ppt", "odp")
}

private fun kindFromName(name: String): FileKind = when (name.substringAfterLast('.', "").lowercase()) {
    "pdf" -> FileKind.Pdf
    "docx", "doc", "odt", "epub" -> FileKind.Document
    "xlsx", "xls", "ods", "csv", "tsv" -> FileKind.Spreadsheet
    "pptx", "ppt", "odp" -> FileKind.Presentation
    "txt" -> FileKind.Text
    else -> FileKind.Other
}
