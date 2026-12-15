package org.leafoffice.feature.workspace.sheet

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.text.TextPaint
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.leafoffice.feature.workspace.sheet.chart.drawChartToAndroidCanvas
import org.leafoffice.feature.workspace.sheet.chart.extractChartData
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

internal enum class PdfPaperSize(val label: String, val widthPt: Int, val heightPt: Int) {
    A4("A4", 595, 842),
    Letter("Letter", 612, 792);

    companion object {
        fun localeDefault(): PdfPaperSize {
            val c = Locale.getDefault().country.uppercase()
            return if (c in setOf("US", "CA", "MX", "PH")) Letter else A4
        }
    }
}

internal data class SheetPdfOptions(
    val paper: PdfPaperSize = PdfPaperSize.localeDefault(),
    val landscape: Boolean = true,
    val fitAllColumns: Boolean = true,
    val printGridlines: Boolean = true,
    val repeatHeaderRow: Boolean = true,
    val selectionOnly: Boolean = false,
)

internal data class PdfPageSlice(
    val rowStart: Int,
    val rowEnd: Int,
    val colStart: Int,
    val colEnd: Int,
    val repeatHeader: Boolean,
    val pageNumber: Int,
    val totalPages: Int,
)

/**
 * Pure pagination math: breaks columns into page widths, then rows into page heights;
 * order is down, then over.
 */
internal fun computeSheetPdfLayout(
    colWidthsPt: List<Float>,
    rowCount: Int,
    rowHeightPt: Float,
    contentWidthPt: Float,
    contentHeightPt: Float,
    repeatHeaderRow: Boolean,
): List<PdfPageSlice> {
    if (colWidthsPt.isEmpty() || rowCount <= 0) return emptyList()

    val colGroups = mutableListOf<IntRange>()
    var cStart = 0
    while (cStart < colWidthsPt.size) {
        var acc = 0f
        var cEnd = cStart
        while (cEnd < colWidthsPt.size) {
            val w = colWidthsPt[cEnd].coerceAtLeast(24f)
            if (cEnd > cStart && acc + w > contentWidthPt) break
            acc += w
            cEnd++
        }
        colGroups.add(cStart until cEnd)
        cStart = cEnd
    }

    val rowGroups = mutableListOf<Pair<IntRange, Boolean>>()
    val maxRowsFirst = max(1, (contentHeightPt / rowHeightPt).toInt())
    val maxRowsLater = if (repeatHeaderRow && rowCount > 1) max(1, ((contentHeightPt - rowHeightPt) / rowHeightPt).toInt()) else maxRowsFirst

    var rStart = 0
    var firstBand = true
    while (rStart < rowCount) {
        val cap = if (firstBand) maxRowsFirst else maxRowsLater
        val rEnd = min(rowCount, rStart + cap)
        rowGroups.add((rStart until rEnd) to (!firstBand && repeatHeaderRow))
        rStart = rEnd
        firstBand = false
    }

    val total = colGroups.size * rowGroups.size
    val pages = mutableListOf<PdfPageSlice>()
    var pageNum = 1
    for (cRange in colGroups) {
        for ((rRange, repeat) in rowGroups) {
            pages.add(
                PdfPageSlice(
                    rowStart = rRange.first,
                    rowEnd = rRange.last,
                    colStart = cRange.first,
                    colEnd = cRange.last,
                    repeatHeader = repeat,
                    pageNumber = pageNum++,
                    totalPages = total,
                ),
            )
        }
    }
    return pages
}

internal suspend fun exportSheetToPdf(
    context: Context,
    sheet: SheetTable,
    evaluated: Map<CellRef, String>,
    selection: CellRange,
    options: SheetPdfOptions,
    outUri: Uri,
): Boolean = withContext(Dispatchers.Default) {
    val pageW = if (options.landscape) options.paper.heightPt else options.paper.widthPt
    val pageH = if (options.landscape) options.paper.widthPt else options.paper.heightPt
    val margin = 28f
    val headerH = 20f
    val footerH = 18f
    val contentW = pageW - margin * 2
    val contentH = pageH - margin * 2 - headerH - footerH
    val rowHeightPt = 18f

    val norm = selection.normalized()
    val rMin = if (options.selectionOnly) norm.top else 0
    val rMax = if (options.selectionOnly) norm.bottom else (sheet.rows.size - 1).coerceAtLeast(0)
    val cMin = if (options.selectionOnly) norm.left else 0
    val cMax = if (options.selectionOnly) norm.right else (sheet.columnCount - 1).coerceAtLeast(0)

    val rawColWidths = (cMin..cMax).map { c -> ((sheet.colWidths[c] ?: 96f) * 0.75f).coerceAtLeast(36f) }
    val totalRawW = rawColWidths.sum().coerceAtLeast(1f)
    val scale = if (options.fitAllColumns && totalRawW > contentW) contentW / totalRawW else 1f
    val scaledWidths = rawColWidths.map { it * scale }

    val rowIndices = (rMin..rMax).filter { it !in sheet.hiddenRows }
    val pages = computeSheetPdfLayout(
        colWidthsPt = scaledWidths,
        rowCount = rowIndices.size,
        rowHeightPt = rowHeightPt,
        contentWidthPt = contentW,
        contentHeightPt = contentH,
        repeatHeaderRow = options.repeatHeaderRow,
    ).ifEmpty {
        listOf(PdfPageSlice(0, 0, 0, 0, false, 1, 1))
    }

    val pdf = PdfDocument()
    try {
        val fillPaint = Paint().apply { style = Paint.Style.FILL }
        val borderPaint = Paint().apply {
            style = Paint.Style.STROKE
            color = Color.LTGRAY
            strokeWidth = 0.6f
        }
        val strongBorderPaint = Paint().apply {
            style = Paint.Style.STROKE
            color = Color.DKGRAY
            strokeWidth = 1.1f
        }
        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 9.5f * scale.coerceIn(0.65f, 1f)
            color = Color.BLACK
        }
        val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 8.5f
            color = Color.DKGRAY
        }

        for (slice in pages) {
            currentCoroutineContext().ensureActive()
            val page = pdf.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, slice.pageNumber).create())
            val canvas = page.canvas

            canvas.drawText(sheet.name, margin, margin + 11f, metaPaint)

            var y = margin + headerH
            val rowsToDraw = buildList {
                if (slice.repeatHeader && rowIndices.isNotEmpty()) add(rowIndices.first())
                for (i in slice.rowStart..slice.rowEnd) {
                    rowIndices.getOrNull(i)?.let(::add)
                }
            }

            for (r in rowsToDraw) {
                var x = margin
                val row = sheet.rows.getOrNull(r)
                for (localC in slice.colStart..slice.colEnd) {
                    val c = cMin + localC
                    val w = scaledWidths[localC]
                    val style = sheet.styles[CellRef(r, c)]
                    if (style?.fillColor != null) {
                        fillPaint.color = (style.fillColor and 0xFFFFFFFFL).toInt()
                        canvas.drawRect(x, y, x + w, y + rowHeightPt, fillPaint)
                    }
                    if (options.printGridlines) {
                        canvas.drawRect(x, y, x + w, y + rowHeightPt, borderPaint)
                    }
                    if (style?.border == true) {
                        canvas.drawRect(x, y, x + w, y + rowHeightPt, strongBorderPaint)
                    }

                    val raw = row?.getOrNull(c).orEmpty()
                    if (raw.isNotEmpty()) {
                        val disp = XlsxStyles.formatDisplay(
                            if (raw.startsWith("=")) evaluated[CellRef(r, c)] ?: raw else raw,
                            style,
                        )
                        textPaint.color = style?.textColor?.let { (it and 0xFFFFFFFFL).toInt() } ?: Color.BLACK
                        val tfStyle = when {
                            style?.bold == true && style.italic -> Typeface.BOLD_ITALIC
                            style?.bold == true -> Typeface.BOLD
                            style?.italic == true -> Typeface.ITALIC
                            else -> Typeface.NORMAL
                        }
                        textPaint.typeface = Typeface.create(Typeface.DEFAULT, tfStyle)
                        textPaint.isUnderlineText = style?.underline == true

                        val tw = textPaint.measureText(disp)
                        val isNum = disp.toDoubleOrNull() != null
                        val align = style?.hAlign ?: HAlign.Auto
                        val tx = when {
                            align == HAlign.Center -> x + (w - tw) / 2f
                            align == HAlign.Right || (align == HAlign.Auto && isNum) -> x + w - 4f - tw
                            else -> x + 4f
                        }
                        canvas.save()
                        canvas.clipRect(x + 2f, y, x + w - 2f, y + rowHeightPt)
                        canvas.drawText(disp, tx, y + rowHeightPt * 0.72f, textPaint)
                        canvas.restore()
                    }
                    x += w
                }
                y += rowHeightPt
            }

            // Render charts on page 1 if space remains below table
            if (slice.pageNumber == 1 && sheet.charts.isNotEmpty() && y + 140f <= pageH - margin - footerH) {
                val chart = sheet.charts.first()
                val data = extractChartData(chart, sheet, evaluated)
                val chartH = min(200f, pageH - margin - footerH - y - 8f)
                canvas.save()
                canvas.translate(margin, y + 8f)
                drawChartToAndroidCanvas(canvas, min(contentW, 380f), chartH, chart, data)
                canvas.restore()
            }

            val footerText = "Page ${slice.pageNumber} of ${slice.totalPages}"
            canvas.drawText(footerText, pageW - margin - metaPaint.measureText(footerText), pageH - margin, metaPaint)
            pdf.finishPage(page)
        }

        context.contentResolver.openOutputStream(outUri)?.use { out ->
            pdf.writeTo(out)
        } ?: return@withContext false
        true
    } catch (_: Exception) {
        false
    } finally {
        pdf.close()
    }
}

@Composable
internal fun SheetPdfSetupDialog(
    initial: SheetPdfOptions,
    hasSelection: Boolean,
    onExport: (SheetPdfOptions) -> Unit,
    onDismiss: () -> Unit,
) {
    var paper by remember { mutableStateOf(initial.paper) }
    var landscape by remember { mutableStateOf(initial.landscape) }
    var fitCols by remember { mutableStateOf(initial.fitAllColumns) }
    var gridlines by remember { mutableStateOf(initial.printGridlines) }
    var repeatHdr by remember { mutableStateOf(initial.repeatHeaderRow) }
    var selOnly by remember { mutableStateOf(initial.selectionOnly) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Export as PDF") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PdfPaperSize.entries.forEach { p ->
                        FilterChip(selected = paper == p, onClick = { paper = p }, label = { Text(p.label) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !landscape, onClick = { landscape = false }, label = { Text("Portrait") })
                    FilterChip(selected = landscape, onClick = { landscape = true }, label = { Text("Landscape") })
                }
                ToggleRow("Fit all columns on 1 page", fitCols) { fitCols = it }
                ToggleRow("Print gridlines", gridlines) { gridlines = it }
                ToggleRow("Repeat header row", repeatHdr) { repeatHdr = it }
                if (hasSelection) {
                    ToggleRow("Selection only", selOnly) { selOnly = it }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onExport(SheetPdfOptions(paper, landscape, fitCols, gridlines, repeatHdr, selOnly))
            }) { Text("Export") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
