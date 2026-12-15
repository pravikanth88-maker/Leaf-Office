package org.leafoffice.feature.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.leafoffice.core.data.SafeZip
import org.leafoffice.core.model.DocumentRef
import org.leafoffice.core.model.FileKind
import java.io.File
import java.io.FileOutputStream

/**
 * Extracts and caches a cover thumbnail (first PDF page or EPUB cover image) into `filesDir/covers/`
 * bucketed to multiples of 240 px so tiles render crisply at any size.
 */
internal suspend fun extractCoverThumbnail(
    context: Context,
    doc: DocumentRef,
    widthPx: Int = 480,
): String? =
    withContext(Dispatchers.IO) {
        runCatching {
            val bucket = (((widthPx.coerceIn(240, 1080) + 239) / 240) * 240).coerceIn(240, 1080)
            val coversDir = File(context.filesDir, "covers").apply { mkdirs() }
            val outFile = File(coversDir, "${doc.uri.hashCode().toUInt()}_w$bucket.webp")
            if (outFile.exists() && outFile.length() > 0L) {
                return@withContext outFile.absolutePath
            }
            val bitmap: Bitmap? = when {
                doc.kind == FileKind.Pdf -> extractPdfCover(context, Uri.parse(doc.uri), bucket)
                doc.name.endsWith(".epub", ignoreCase = true) -> extractEpubCover(context, Uri.parse(doc.uri), bucket)
                else -> null
            }
            if (bitmap == null) return@withContext null
            try {
                val fmt = if (Build.VERSION.SDK_INT >= 30) {
                    Bitmap.CompressFormat.WEBP_LOSSY
                } else {
                    @Suppress("DEPRECATION")
                    Bitmap.CompressFormat.WEBP
                }
                FileOutputStream(outFile).use { fos ->
                    bitmap.compress(fmt, 90, fos)
                }
                outFile.absolutePath
            } finally {
                bitmap.recycle()
            }
        }.getOrNull()
    }

internal fun coverCacheFile(context: Context, doc: DocumentRef, widthPx: Int): File {
    val bucket = (((widthPx.coerceIn(240, 1080) + 239) / 240) * 240).coerceIn(240, 1080)
    return File(File(context.filesDir, "covers"), "${doc.uri.hashCode().toUInt()}_w$bucket.webp")
}

private fun extractPdfCover(context: Context, uri: Uri, widthPx: Int): Bitmap? {
    val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return null
    return pfd.use { fd ->
        PdfRenderer(fd).use { renderer ->
            if (renderer.pageCount <= 0) return@use null
            renderer.openPage(0).use { page ->
                val targetW = widthPx.coerceIn(240, 1080)
                val targetH = ((targetW.toFloat() / page.width.coerceAtLeast(1)) * page.height)
                    .toInt()
                    .coerceAtLeast(1)
                val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                Canvas(bmp).drawColor(Color.WHITE)
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bmp
            }
        }
    }
}

private fun extractEpubCover(context: Context, uri: Uri, widthPx: Int): Bitmap? {
    val bytes = context.contentResolver.openInputStream(uri)?.use { SafeZip.readAllBounded(it) } ?: return null
    val images = SafeZip.entryNames(bytes).filter { name ->
        val lower = name.lowercase()
        lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") || lower.endsWith(".webp")
    }
    val candidates = images.filter { it.lowercase().contains("cover") }.take(1).ifEmpty { images.take(6) }.toSet()
    if (candidates.isEmpty()) return null
    val read = SafeZip.readEntries(bytes) { it in candidates }
    val chosen = read.values.firstOrNull { candidates.size == 1 || it.size > 4096 } ?: return null
    return decodeSampled(chosen, widthPx.coerceIn(240, 1080))
}

private fun decodeSampled(bytes: ByteArray, target: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= target) sample *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
}
