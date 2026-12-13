package org.leafoffice.feature.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.leafoffice.core.model.DocumentRef
import org.leafoffice.core.model.FileKind
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

/**
 * Extracts and caches a cover thumbnail (first PDF page or EPUB cover image) into `filesDir/covers/`
 * so the Library catalogue renders instantly without reopening every book.
 */
internal suspend fun extractCoverThumbnail(context: Context, doc: DocumentRef): String? =
    withContext(Dispatchers.IO) {
        runCatching {
            val coversDir = File(context.filesDir, "covers").apply { mkdirs() }
            val outFile = File(coversDir, "${doc.uri.hashCode().toUInt()}.png")
            val bitmap: Bitmap? = when {
                doc.kind == FileKind.Pdf -> extractPdfCover(context, Uri.parse(doc.uri))
                doc.name.endsWith(".epub", ignoreCase = true) -> extractEpubCover(context, Uri.parse(doc.uri))
                else -> null
            }
            if (bitmap == null) return@withContext null
            try {
                FileOutputStream(outFile).use { fos ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 90, fos)
                }
                outFile.absolutePath
            } finally {
                bitmap.recycle()
            }
        }.getOrNull()
    }

private fun extractPdfCover(context: Context, uri: Uri): Bitmap? {
    val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return null
    return pfd.use { fd ->
        PdfRenderer(fd).use { renderer ->
            if (renderer.pageCount <= 0) return@use null
            renderer.openPage(0).use { page ->
                val targetW = 320
                val targetH = ((targetW.toFloat() / page.width.coerceAtLeast(1)) * page.height).toInt().coerceIn(200, 560)
                val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                Canvas(bmp).drawColor(Color.WHITE)
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bmp
            }
        }
    }
}

private fun extractEpubCover(context: Context, uri: Uri): Bitmap? {
    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
    var bestEntryBytes: ByteArray? = null
    var fallbackBytes: ByteArray? = null

    ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
        var entry = zis.nextEntry
        while (entry != null) {
            val lower = entry.name.lowercase()
            if (!entry.isDirectory && (lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") || lower.endsWith(".webp"))) {
                val imgBytes = zis.readBytes()
                if (lower.contains("cover")) {
                    bestEntryBytes = imgBytes
                    break
                } else if (fallbackBytes == null && imgBytes.size > 4096) {
                    fallbackBytes = imgBytes
                }
            }
            zis.closeEntry()
            entry = zis.nextEntry
        }
    }
    val chosen = bestEntryBytes ?: fallbackBytes ?: return null
    return BitmapFactory.decodeByteArray(chosen, 0, chosen.size)
}
