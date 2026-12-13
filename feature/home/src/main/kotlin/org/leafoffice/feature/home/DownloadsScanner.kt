package org.leafoffice.feature.home

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.text.format.Formatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.leafoffice.core.model.DocumentRef
import org.leafoffice.core.model.FileKind

private data class RawDownloadItem(
    val uri: String,
    val name: String,
    val size: Long,
    val modifiedMs: Long,
)

/**
 * Finds recent supported office/book files in Downloads—first from a user-linked Downloads folder
 * (SAF tree URI, which sees all browser/app downloads on Android 11+), and falling back to
 * [MediaStore.Downloads].
 */
internal suspend fun scanRecentDownloads(
    context: Context,
    linkedTreeUri: String?,
    limit: Int = 8,
): List<DocumentRef> = withContext(Dispatchers.IO) {
    val items = mutableListOf<RawDownloadItem>()
    if (!linkedTreeUri.isNullOrBlank()) {
        runCatching { items.addAll(queryTree(context, Uri.parse(linkedTreeUri))) }
    }
    if (items.isEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        runCatching { items.addAll(queryMediaStoreDownloads(context)) }
    }
    items
        .distinctBy { it.uri }
        .sortedByDescending { it.modifiedMs }
        .take(limit)
        .map { item ->
            val kind = kindFromName(item.name)
            val sizeStr = if (item.size > 0) Formatter.formatShortFileSize(context, item.size) else ""
            val detail = listOfNotNull("Downloads", sizeStr.takeIf { it.isNotEmpty() }).joinToString(" · ")
            DocumentRef(
                uri = item.uri,
                name = item.name,
                kind = kind,
                detail = detail,
            )
        }
}

private fun queryTree(context: Context, treeUri: Uri): List<RawDownloadItem> {
    val out = mutableListOf<RawDownloadItem>()
    val docId = DocumentsContract.getTreeDocumentId(treeUri)
    val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
    context.contentResolver.query(
        childrenUri,
        arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        ),
        null,
        null,
        null,
    )?.use { c ->
        while (c.moveToNext()) {
            val id = c.getString(0) ?: continue
            val name = c.getString(1).orEmpty()
            if (!isSupportedName(name)) continue
            val size = if (!c.isNull(2)) c.getLong(2) else 0L
            val mod = if (!c.isNull(3)) c.getLong(3) else 0L
            val fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id).toString()
            out.add(RawDownloadItem(fileUri, name, size, mod))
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
            if (!isSupportedName(name)) continue
            val size = if (!c.isNull(2)) c.getLong(2) else 0L
            val modSec = if (!c.isNull(3)) c.getLong(3) else 0L
            val uri = ContentUris.withAppendedId(collection, id).toString()
            out.add(RawDownloadItem(uri, name, size, modSec * 1000L))
        }
    }
    return out
}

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
