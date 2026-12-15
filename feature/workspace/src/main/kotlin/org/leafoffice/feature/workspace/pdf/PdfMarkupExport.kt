package org.leafoffice.feature.workspace.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlin.math.sqrt

/** Pages are redrawn at twice PDF resolution (144 dpi), capped so one page stays a few MB. */
private const val EXPORT_SCALE = 2f
private const val MAX_EXPORT_PIXELS = 8_000_000f

/**
 * Writes a copy of a PDF with highlights, ink and notes drawn into its pages. The pages are saved
 * as images, so the copy looks exactly like the screen but its text can't be selected; the
 * original file is never changed.
 */
internal suspend fun exportPdfWithMarkup(
    context: Context,
    source: Uri,
    target: Uri,
    strokes: List<PdfStroke>,
    notes: List<PdfNote>,
): Boolean = withContext(Dispatchers.IO) {
    runCatching {
        val resolver = context.contentResolver
        val input = resolver.openFileDescriptor(source, "r") ?: return@runCatching false
        input.use { fd ->
            PdfRenderer(fd).use { renderer ->
                val out = android.graphics.pdf.PdfDocument()
                try {
                    val strokesByPage = strokes.groupBy { it.page }
                    val notesByPage = notes.groupBy { it.page }
                    for (index in 0 until renderer.pageCount) {
                        coroutineContext.ensureActive()
                        renderer.openPage(index).use { page ->
                            val w = page.width.coerceAtLeast(1)
                            val h = page.height.coerceAtLeast(1)
                            val scale = minOf(EXPORT_SCALE, sqrt(MAX_EXPORT_PIXELS / (w.toFloat() * h)))
                            val bw = (w * scale).toInt().coerceAtLeast(1)
                            val bh = (h * scale).toInt().coerceAtLeast(1)
                            val bitmap = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
                            try {
                                bitmap.eraseColor(Color.WHITE)
                                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                                val canvas = Canvas(bitmap)
                                strokesByPage[index]?.forEach { drawStroke(canvas, it, bw, bh, scale) }
                                notesByPage[index]?.forEach { drawNote(canvas, it, bw, bh, scale) }
                                val info = android.graphics.pdf.PdfDocument.PageInfo.Builder(w, h, index + 1).create()
                                val outPage = out.startPage(info)
                                outPage.canvas.drawBitmap(bitmap, null, Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
                                out.finishPage(outPage)
                            } finally {
                                bitmap.recycle()
                            }
                        }
                    }
                    val stream = runCatching { resolver.openOutputStream(target, "wt") }.getOrNull()
                        ?: resolver.openOutputStream(target, "w")
                        ?: return@runCatching false
                    stream.use { out.writeTo(it) }
                    true
                } finally {
                    out.close()
                }
            }
        }
    }.getOrDefault(false)
}

private fun drawStroke(canvas: Canvas, stroke: PdfStroke, w: Int, h: Int, scale: Float) {
    if (stroke.points.size < 2) return
    val path = android.graphics.Path().apply {
        moveTo(stroke.points[0].x * w, stroke.points[0].y * h)
        for (i in 1 until stroke.points.size) lineTo(stroke.points[i].x * w, stroke.points[i].y * h)
    }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        if (stroke.isHighlight) {
            color = 0x73FFEB3B
            strokeWidth = 12f * scale
            xfermode = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
        } else {
            color = 0xFF1B6B47.toInt()
            strokeWidth = 1.8f * scale
        }
    }
    canvas.drawPath(path, paint)
}

/** A note becomes a marker with its text in a small card beside it. */
private fun drawNote(canvas: Canvas, note: PdfNote, w: Int, h: Int, scale: Float) {
    val cx = note.at.x * w
    val cy = note.at.y * h
    val r = 7f * scale
    canvas.drawCircle(cx, cy, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFB868.toInt() })
    canvas.drawCircle(
        cx, cy, r,
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.2f * scale
            color = 0xFF693C00.toInt()
        },
    )
    val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 9f * scale
        color = 0xFF2B1A00.toInt()
    }
    val pad = 4f * scale
    val maxWidth = (w * 0.4f).toInt().coerceAtLeast((60 * scale).toInt())
    val layout = StaticLayout.Builder.obtain(note.text, 0, note.text.length, text, maxWidth)
        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
        .setMaxLines(8)
        .build()
    val boxW = (0 until layout.lineCount).maxOf { layout.getLineWidth(it) } + 2 * pad
    val boxH = layout.height + 2 * pad
    // Beside the marker, flipped to stay on the page.
    var left = cx + r + pad
    if (left + boxW > w) left = (cx - r - pad - boxW).coerceAtLeast(0f)
    val top = (cy - boxH / 2).coerceIn(0f, (h - boxH).coerceAtLeast(0f))
    val box = RectF(left, top, left + boxW, top + boxH)
    canvas.drawRoundRect(box, pad, pad, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xF2FFF3D6.toInt() })
    canvas.drawRoundRect(
        box, pad, pad,
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 0.8f * scale
            color = 0xFFB07A2A.toInt()
        },
    )
    canvas.save()
    canvas.translate(left + pad, top + pad)
    layout.draw(canvas)
    canvas.restore()
}
