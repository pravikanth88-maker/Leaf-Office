package org.leafoffice.feature.workspace.doc

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val PAGE_W = 595
private const val PAGE_H = 842
private const val MARGIN = 56f
private const val CONTENT_W = PAGE_W - 2 * MARGIN
private const val BOTTOM = PAGE_H - MARGIN
private const val CELL_PAD = 4f
private const val GAP = 8f

/** A4 pages filled top to bottom; a block that doesn't fit starts a new page. */
private class Flow(private val pdf: PdfDocument) {
    private var number = 0
    private var page: PdfDocument.Page? = null
    var y = MARGIN
        private set
    val canvas: Canvas get() = (page ?: newPage().let { page!! }).canvas

    fun newPage() {
        page?.let(pdf::finishPage)
        page = pdf.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, ++number).create())
        y = MARGIN
    }

    val room: Float get() = BOTTOM - y
    val atTop: Boolean get() = y <= MARGIN + 0.5f

    /** Starts a new page unless [height] fits (or we're at the top already and it never will). */
    fun need(height: Float) {
        if (page == null) newPage()
        if (height > room && !atTop) newPage()
    }

    fun advance(by: Float) {
        y += by
    }

    fun finish() {
        if (page == null) newPage()
        page?.let(pdf::finishPage)
        page = null
    }
}

private fun styledText(lines: List<String>): SpannableStringBuilder {
    val styled = SpannableStringBuilder()
    lines.forEachIndexed { i, line ->
        if (i > 0) styled.append('\n')
        val start = styled.length
        when {
            line.startsWith(HEADING_PREFIX) -> {
                styled.append(line.removePrefix(HEADING_PREFIX))
                styled.setSpan(StyleSpan(Typeface.BOLD), start, styled.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                styled.setSpan(RelativeSizeSpan(1.4f), start, styled.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            line.startsWith(QUOTE_PREFIX) -> {
                styled.append(line.removePrefix(QUOTE_PREFIX))
                styled.setSpan(StyleSpan(Typeface.ITALIC), start, styled.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            else -> styled.append(line)
        }
    }
    return styled
}

private fun layout(text: CharSequence, paint: TextPaint, width: Float): StaticLayout =
    StaticLayout.Builder.obtain(text, 0, text.length, paint, width.toInt().coerceAtLeast(1))
        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
        .setLineSpacing(3f, 1.15f)
        .build()

private fun drawText(flow: Flow, lines: List<String>, paint: TextPaint) {
    val l = layout(styledText(lines), paint, CONTENT_W)
    var line = 0
    while (line < l.lineCount) {
        flow.need(l.getLineBottom(line) - l.getLineTop(line).toFloat())
        val top = l.getLineTop(line)
        var end = line
        while (end < l.lineCount && l.getLineBottom(end) - top <= flow.room) end++
        if (end == line) end++
        val bottom = l.getLineBottom(end - 1)
        val c = flow.canvas
        c.save()
        c.translate(MARGIN, flow.y - top)
        c.clipRect(0, top, CONTENT_W.toInt(), bottom)
        l.draw(c)
        c.restore()
        flow.advance((bottom - top).toFloat())
        line = end
        if (line < l.lineCount) flow.newPage()
    }
}

private fun drawTable(flow: Flow, rows: List<List<String>>, paint: TextPaint) {
    val cols = rows.maxOf { it.size }.coerceAtLeast(1)
    // Column widths follow the longest text in each column, with a floor so none vanish.
    val weights = (0 until cols).map { c -> rows.maxOf { it.getOrElse(c) { "" }.length }.coerceIn(3, 40).toFloat() }
    val widths = weights.map { it / weights.sum() * CONTENT_W }
    val cellPaint = TextPaint(paint).apply { textSize = paint.textSize * 0.9f }
    val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.6f
        color = android.graphics.Color.GRAY
    }
    flow.advance(GAP / 2)
    fun measure(row: List<String>): Pair<List<StaticLayout>, Float> {
        val layouts = (0 until cols).map { c -> layout(row.getOrElse(c) { "" }, cellPaint, widths[c] - 2 * CELL_PAD) }
        return layouts to (layouts.maxOf { it.height } + 2 * CELL_PAD).coerceAtMost(BOTTOM - MARGIN)
    }
    val header = measure(rows.first())
    for ((index, row) in rows.withIndex()) {
        val (layouts, height) = if (index == 0) header else measure(row)
        flow.need(height)
        // A table continuing on a new page starts again with its header row.
        if (index > 0 && flow.atTop && rows.size > 2 && header.second + height <= BOTTOM - MARGIN) {
            drawRow(flow, header.first, header.second, widths, border)
        }
        drawRow(flow, layouts, height, widths, border)
    }
    flow.advance(GAP)
}

private fun drawRow(flow: Flow, layouts: List<StaticLayout>, height: Float, widths: List<Float>, border: Paint) {
    val c = flow.canvas
    var x = MARGIN
    for (i in layouts.indices) {
        c.drawRect(x, flow.y, x + widths[i], flow.y + height, border)
        c.save()
        c.translate(x + CELL_PAD, flow.y + CELL_PAD)
        c.clipRect(0f, 0f, widths[i] - 2 * CELL_PAD, height - 2 * CELL_PAD)
        layouts[i].draw(c)
        c.restore()
        x += widths[i]
    }
    flow.advance(height)
}

private fun decodeForPage(bytes: ByteArray, maxSidePx: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSidePx) sample *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
}

private fun drawImage(flow: Flow, image: DocImage, bytes: ByteArray) {
    val bitmap = decodeForPage(bytes, 2000) ?: return
    try {
        var (w, h) = pictureSizePt(image, bytes)
        if (image.widthPt <= 0f) h = w * bitmap.height / bitmap.width
        val maxH = BOTTOM - MARGIN
        if (h > maxH) {
            w *= maxH / h
            h = maxH
        }
        flow.need(h + GAP)
        flow.canvas.drawBitmap(bitmap, null, RectF(MARGIN, flow.y, MARGIN + w, flow.y + h), Paint(Paint.FILTER_BITMAP_FLAG))
        flow.advance(h + GAP)
    } finally {
        bitmap.recycle()
    }
}

/**
 * Writes the draft as an A4 PDF: headings bold and larger, quotes in italics, tables as bordered
 * grids and pictures at their document size (scaled to fit the page).
 */
internal suspend fun exportWordPdf(
    context: Context,
    draft: String,
    pictures: Map<String, DocImage>,
    images: Map<String, ByteArray>,
    outUri: Uri,
): Boolean = withContext(Dispatchers.Default) {
    val pdf = PdfDocument()
    try {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.BLACK
            textSize = 11.5f
        }
        val flow = Flow(pdf)
        val text = mutableListOf<String>()
        val table = mutableListOf<List<String>>()
        fun flushText() {
            if (text.isNotEmpty()) drawText(flow, text, paint)
            text.clear()
        }
        fun flushTable() {
            if (table.isNotEmpty()) drawTable(flow, table.toList(), paint)
            table.clear()
        }
        for (line in draft.split('\n')) {
            val picture = pictureName(line, pictures)
            when {
                line.startsWith(TABLE_PREFIX) -> {
                    flushText()
                    table += tableCells(line)
                }
                picture != null -> {
                    flushText()
                    flushTable()
                    images[picture]?.let { drawImage(flow, pictures.getValue(picture), it) }
                }
                else -> {
                    flushTable()
                    text += line
                }
            }
        }
        flushText()
        flushTable()
        flow.finish()

        withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openOutputStream(outUri, "wt")?.use { pdf.writeTo(it) } != null
            }.getOrDefault(false)
        }
    } catch (_: Exception) {
        false
    } finally {
        pdf.close()
    }
}
