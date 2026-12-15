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
import org.leafoffice.core.data.SafeZip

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
    val bytes = context.contentResolver.openInputStream(uri)?.use { SafeZip.readAllBounded(it) } ?: return null
    val images = SafeZip.entryNames(bytes).filter { name ->
        val lower = name.lowercase()
        lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") || lower.endsWith(".webp")
    }
    // The image named "cover" if there is one; otherwise the first real (not icon-sized) image.
    val candidates = images.filter { it.lowercase().contains("cover") }.take(1).ifEmpty { images.take(6) }.toSet()
    if (candidates.isEmpty()) return null
    val read = SafeZip.readEntries(bytes) { it in candidates }
    val chosen = read.values.firstOrNull { candidates.size == 1 || it.size > 4096 } ?: return null
    return decodeSampled(chosen, COVER_TARGET_PX)
}

/** Covers are shown small: decode at roughly [target] px wide instead of full size. */
private const val COVER_TARGET_PX = 480

private fun decodeSampled(bytes: ByteArray, target: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= target) sample *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
}
