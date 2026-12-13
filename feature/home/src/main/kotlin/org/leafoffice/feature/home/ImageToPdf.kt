package org.leafoffice.feature.home

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Packs a sequence of image URIs into a multi-page A4-proportioned PDF document and writes it to
 * [outUri]. Runs entirely off the main thread.
 */
internal suspend fun createPdfFromImages(
    context: Context,
    imageUris: List<Uri>,
    outUri: Uri,
): Boolean = withContext(Dispatchers.IO) {
    runCatching {
        val resolver = context.contentResolver
        val pdf = PdfDocument()
        try {
            val pageWidth = 595
            val pageHeight = 842
            val margin = 24f

            imageUris.forEachIndexed { index, uri ->
                val bmp = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                    ?: return@forEachIndexed
                try {
                    val info = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, index + 1).create()
                    val page = pdf.startPage(info)
                    val availW = pageWidth - margin * 2
                    val availH = pageHeight - margin * 2
                    val scale = minOf(availW / bmp.width.coerceAtLeast(1), availH / bmp.height.coerceAtLeast(1))
                    val drawW = bmp.width * scale
                    val drawH = bmp.height * scale
                    val left = (pageWidth - drawW) / 2f
                    val top = (pageHeight - drawH) / 2f
                    page.canvas.drawBitmap(bmp, null, RectF(left, top, left + drawW, top + drawH), null)
                    pdf.finishPage(page)
                } finally {
                    bmp.recycle()
                }
            }

            resolver.openOutputStream(outUri, "wt")?.use { out ->
                pdf.writeTo(out)
            } ?: return@withContext false
            true
        } finally {
            pdf.close()
        }
    }.getOrDefault(false)
}
