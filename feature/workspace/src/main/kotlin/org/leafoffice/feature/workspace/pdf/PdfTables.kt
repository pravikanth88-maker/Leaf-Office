package org.leafoffice.feature.workspace.pdf

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A piece of text on a page: left edge, baseline and width in points (top-left origin). */
internal data class Run(val x: Float, val y: Float, val width: Float, val size: Float, val text: String) {
    val right: Float get() = x + width
}

/** A table found on a page: rows of cell texts, all rows the same length. */
internal data class FoundTable(val page: Int, val rows: List<List<String>>) {
    val columns: Int get() = rows.firstOrNull()?.size ?: 0
}

/** Text runs on one line, joined into cells where they sit close together. */
internal data class Line(val y: Float, val size: Float, val cells: List<Run>)

/**
 * Rebuilds tables from where text sits on a page.
 *
 * Text drawn on the same baseline forms a line; pieces of a line separated by a wide gap are
 * cells. A table is a run of consecutive lines with two or more cells, whose columns are taken
 * from the most common cell count and widened to fit every row. Lines with one cell inside a table
 * continue the cell above (wrapped text) or start a row of their own.
 */
internal object PdfTableFinder {

    /** Gap, in font sizes, above which two pieces on a line are separate cells. */
    private const val CELL_GAP = 0.9f
    /** Gap, in font sizes, above which pieces of one cell are joined with a space. */
    private const val WORD_GAP = 0.12f
    /** Largest vertical step, in font sizes, between rows of the same table. */
    private const val ROW_STEP = 3.2f
    /** A wrapped cell continues the row above when it sits closer than this many font sizes. */
    private const val WRAP_STEP = 1.6f

    fun find(page: Int, runs: List<Run>): List<FoundTable> {
        val lines = lines(runs)
        val tables = mutableListOf<FoundTable>()
        var i = 0
        while (i < lines.size) {
            if (lines[i].cells.size < 2) {
                i++
                continue
            }
            // Grow the block while rows stay close together; single-cell lines may sit inside.
            var end = i + 1
            var lastMulti = i
            while (end < lines.size) {
                val step = lines[end].y - lines[end - 1].y
                if (step > ROW_STEP * max(lines[end].size, lines[end - 1].size)) break
                if (lines[end].cells.size >= 2) lastMulti = end
                else if (end - lastMulti > 2) break
                end++
            }
            val block = lines.subList(i, lastMulti + 1)
            if (block.count { it.cells.size >= 2 } >= 2) {
                build(block)?.let { tables += FoundTable(page, it) }
            }
            i = lastMulti + 1
        }
        return tables
    }

    /** Groups runs into lines (by baseline) and each line's runs into cells (by gaps). */
    internal fun lines(runs: List<Run>): List<Line> {
        val sorted = runs.filter { it.text.isNotBlank() && it.size > 0f }.sortedWith(compareBy({ it.y }, { it.x }))
        val rows = mutableListOf<MutableList<Run>>()
        for (r in sorted) {
            val row = rows.lastOrNull()
            if (row != null && abs(row.first().y - r.y) <= 0.35f * max(row.first().size, r.size)) row += r
            else rows += mutableListOf(r)
        }
        return rows.map { row ->
            val byX = row.sortedBy { it.x }
            val cells = mutableListOf<Run>()
            for (r in byX) {
                val last = cells.lastOrNull()
                val size = max(last?.size ?: r.size, r.size)
                val gap = if (last == null) Float.MAX_VALUE else r.x - last.right
                if (last != null && gap < CELL_GAP * size) {
                    val sep = if (gap > WORD_GAP * size && !last.text.endsWith(' ') && !r.text.startsWith(' ')) " " else ""
                    cells[cells.size - 1] = last.copy(
                        width = max(last.right, r.right) - last.x,
                        text = last.text + sep + r.text,
                    )
                } else {
                    cells += r
                }
            }
            Line(row.map { it.y }.average().toFloat(), row.maxOf { it.size }, cells.map { it.copy(text = it.text.trim()) })
        }
    }

    private fun build(block: List<Line>): List<List<String>>? {
        val multi = block.filter { it.cells.size >= 2 }
        // Columns: from the most common cell count (ties: more columns).
        val n = multi.groupingBy { it.cells.size }.eachCount().entries
            .maxWith(compareBy({ it.value }, { it.key })).key
        val model = multi.filter { it.cells.size == n }
        val bounds = FloatArray(n - 1) { k ->
            val endK = model.maxOf { it.cells[k].right }
            val startNext = model.minOf { it.cells[k + 1].x }
            if (endK < startNext) (endK + startNext) / 2f
            else (model.map { it.cells[k].right }.average() + model.map { it.cells[k + 1].x }.average()).toFloat() / 2f
        }
        for (k in 1 until bounds.size) if (bounds[k] <= bounds[k - 1]) return null
        fun column(cell: Run): Int {
            // A cell belongs to the column its left part falls in.
            val probe = cell.x + min(cell.width, 6f) / 2f
            return bounds.indexOfFirst { probe < it }.let { if (it < 0) n - 1 else it }
        }

        val rows = mutableListOf<Array<String>>()
        var prev: Line? = null
        for (line in block) {
            val wrapped = line.cells.size == 1 && prev != null && rows.isNotEmpty() &&
                line.y - prev.y < WRAP_STEP * max(line.size, prev.size) &&
                rows.last()[column(line.cells[0])].isNotEmpty()
            if (wrapped) {
                val c = column(line.cells[0])
                rows.last()[c] = rows.last()[c] + " " + line.cells[0].text
            } else {
                val row = Array(n) { "" }
                for (cell in line.cells) {
                    val c = column(cell)
                    row[c] = if (row[c].isEmpty()) cell.text else row[c] + " " + cell.text
                }
                rows += row
            }
            prev = line
        }
        // Drop columns that ended up empty.
        val used = (0 until n).filter { c -> rows.any { it[c].isNotEmpty() } }
        if (used.size < 2) return null
        return rows.map { r -> used.map { r[it] } }
    }
}

private val GROUPED_NUMBER = Regex("""^\(?[-+]?[$€£¥₹]?\s?\d{1,3}(,\d{3})+(\.\d+)?\)?%?$|^\(?[-+]?[$€£¥₹]?\s?\d+(\.\d+)?\)?%?$""")

/**
 * The cell as a plain number when it reads as one ("1,234.50", "$12", "(40)", "-3.5"), so the
 * spreadsheet can calculate with it; otherwise the text unchanged. Percentages stay text, so
 * "12%" isn't silently turned into 12.
 */
internal fun asSheetValue(text: String): String {
    val t = text.trim()
    if (t.endsWith('%') || !GROUPED_NUMBER.matches(t)) return text
    val negative = t.startsWith('(') && t.endsWith(')') || t.startsWith('-')
    val digits = t.filter { it.isDigit() || it == '.' }
    val value = digits.toBigDecimalOrNull() ?: return text
    val plain = value.stripTrailingZeros().toPlainString()
    return if (negative && value.signum() != 0) "-$plain" else plain
}
