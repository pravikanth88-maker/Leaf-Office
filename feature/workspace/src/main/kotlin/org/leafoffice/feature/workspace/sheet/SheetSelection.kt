package org.leafoffice.feature.workspace.sheet

import kotlin.math.max
import kotlin.math.min

private val CELL_REF_REGEX = Regex("(\\\$?)([A-Za-z]{1,3})(\\\$?)(\\d+)")

/**
 * Shifts cell references inside a formula when a row or column is inserted or deleted.
 * References pointing directly to a deleted row/column become `#REF!`.
 */
internal fun shiftFormulaRefs(
    formula: String,
    insertRow: Int? = null,
    deleteRow: Int? = null,
    insertCol: Int? = null,
    deleteCol: Int? = null,
): String {
    if (!formula.startsWith("=")) return formula
    return CELL_REF_REGEX.replace(formula) { match ->
        val colDollar = match.groupValues[1]
        val colLetters = match.groupValues[2]
        val rowDollar = match.groupValues[3]
        val rowStr = match.groupValues[4]
        val parsed = parseA1("$colLetters$rowStr") ?: return@replace match.value

        var r = parsed.row
        var c = parsed.col

        if (deleteRow != null) {
            if (r == deleteRow) return@replace "#REF!"
            if (r > deleteRow) r -= 1
        } else if (insertRow != null && r >= insertRow) {
            r += 1
        }

        if (deleteCol != null) {
            if (c == deleteCol) return@replace "#REF!"
            if (c > deleteCol) c -= 1
        } else if (insertCol != null && c >= insertCol) {
            c += 1
        }

        val newCol = SheetWriter.columnLabel(c)
        "$colDollar$newCol$rowDollar${r + 1}"
    }
}

internal fun shiftStylesForRowInsert(styles: Map<CellRef, CellStyle>, at: Int): Map<CellRef, CellStyle> =
    styles.mapKeys { (ref, _) -> if (ref.row >= at) ref.copy(row = ref.row + 1) else ref }

internal fun shiftStylesForRowDelete(styles: Map<CellRef, CellStyle>, at: Int): Map<CellRef, CellStyle> =
    buildMap {
        for ((ref, style) in styles) {
            when {
                ref.row < at -> put(ref, style)
                ref.row > at -> put(ref.copy(row = ref.row - 1), style)
            }
        }
    }

internal fun shiftStylesForColInsert(styles: Map<CellRef, CellStyle>, at: Int): Map<CellRef, CellStyle> =
    styles.mapKeys { (ref, _) -> if (ref.col >= at) ref.copy(col = ref.col + 1) else ref }

internal fun shiftStylesForColDelete(styles: Map<CellRef, CellStyle>, at: Int): Map<CellRef, CellStyle> =
    buildMap {
        for ((ref, style) in styles) {
            when {
                ref.col < at -> put(ref, style)
                ref.col > at -> put(ref.copy(col = ref.col - 1), style)
            }
        }
    }

internal fun shiftColWidthsForInsert(widths: Map<Int, Float>, at: Int): Map<Int, Float> =
    widths.mapKeys { (col, _) -> if (col >= at) col + 1 else col }

internal fun shiftColWidthsForDelete(widths: Map<Int, Float>, at: Int): Map<Int, Float> =
    buildMap {
        for ((col, w) in widths) {
            when {
                col < at -> put(col, w)
                col > at -> put(col - 1, w)
            }
        }
    }

private fun CellRange.shiftRowInsert(at: Int): CellRange {
    val n = normalized()
    val t = if (n.top >= at) n.top + 1 else n.top
    val b = if (n.bottom >= at) n.bottom + 1 else n.bottom
    return CellRange(t, n.left, b, n.right)
}

private fun CellRange.shiftRowDelete(at: Int): CellRange? {
    val n = normalized()
    if (n.top == at && n.bottom == at) return null
    val t = if (n.top > at) n.top - 1 else n.top
    val b = if (n.bottom >= at) max(t, n.bottom - 1) else n.bottom
    return CellRange(t, n.left, b, n.right)
}

private fun CellRange.shiftColInsert(at: Int): CellRange {
    val n = normalized()
    val l = if (n.left >= at) n.left + 1 else n.left
    val r = if (n.right >= at) n.right + 1 else n.right
    return CellRange(n.top, l, n.bottom, r)
}

private fun CellRange.shiftColDelete(at: Int): CellRange? {
    val n = normalized()
    if (n.left == at && n.right == at) return null
    val l = if (n.left > at) n.left - 1 else n.left
    val r = if (n.right >= at) max(l, n.right - 1) else n.right
    return CellRange(n.top, l, n.bottom, r)
}

internal fun insertRowInTable(table: SheetTable, at: Int): SheetTable {
    val safeAt = at.coerceIn(0, table.rows.size)
    val newRows = table.rows.map { row ->
        row.map { cell -> shiftFormulaRefs(cell, insertRow = safeAt) }
    }.toMutableList().apply {
        add(safeAt, emptyList())
    }
    return table.copy(
        rows = newRows,
        styles = shiftStylesForRowInsert(table.styles, safeAt),
        tables = table.tables.map { it.copy(range = it.range.shiftRowInsert(safeAt)) },
        charts = table.charts.map {
            it.copy(data = it.data.shiftRowInsert(safeAt), anchor = it.anchor.shiftRowInsert(safeAt))
        },
        frozenRows = if (table.frozenRows > safeAt) table.frozenRows + 1 else table.frozenRows,
    )
}

internal fun deleteRowInTable(table: SheetTable, at: Int): SheetTable {
    if (at !in table.rows.indices) return table
    val newRows = table.rows.filterIndexed { idx, _ -> idx != at }.map { row ->
        row.map { cell -> shiftFormulaRefs(cell, deleteRow = at) }
    }
    return table.copy(
        rows = newRows,
        styles = shiftStylesForRowDelete(table.styles, at),
        tables = table.tables.mapNotNull { t -> t.range.shiftRowDelete(at)?.let { t.copy(range = it) } },
        charts = table.charts.mapNotNull { c ->
            val d = c.data.shiftRowDelete(at) ?: return@mapNotNull null
            c.copy(data = d, anchor = c.anchor.shiftRowDelete(at) ?: c.anchor)
        },
        frozenRows = if (table.frozenRows > at) (table.frozenRows - 1).coerceAtLeast(0) else table.frozenRows,
    )
}

internal fun insertColInTable(table: SheetTable, at: Int): SheetTable {
    val safeAt = at.coerceAtLeast(0)
    val newRows = table.rows.map { row ->
        val shifted = row.map { cell -> shiftFormulaRefs(cell, insertCol = safeAt) }.toMutableList()
        if (safeAt <= shifted.size) {
            shifted.add(safeAt, "")
        }
        shifted.toList()
    }
    return table.copy(
        rows = newRows,
        styles = shiftStylesForColInsert(table.styles, safeAt),
        colWidths = shiftColWidthsForInsert(table.colWidths, safeAt),
        tables = table.tables.map { it.copy(range = it.range.shiftColInsert(safeAt)) },
        charts = table.charts.map {
            it.copy(data = it.data.shiftColInsert(safeAt), anchor = it.anchor.shiftColInsert(safeAt))
        },
        frozenCols = if (table.frozenCols > safeAt) table.frozenCols + 1 else table.frozenCols,
    )
}

internal fun deleteColInTable(table: SheetTable, at: Int): SheetTable {
    if (at < 0) return table
    val newRows = table.rows.map { row ->
        row.filterIndexed { idx, _ -> idx != at }
            .map { cell -> shiftFormulaRefs(cell, deleteCol = at) }
    }
    return table.copy(
        rows = newRows,
        styles = shiftStylesForColDelete(table.styles, at),
        colWidths = shiftColWidthsForDelete(table.colWidths, at),
        tables = table.tables.mapNotNull { t -> t.range.shiftColDelete(at)?.let { t.copy(range = it) } },
        charts = table.charts.mapNotNull { c ->
            val d = c.data.shiftColDelete(at) ?: return@mapNotNull null
            c.copy(data = d, anchor = c.anchor.shiftColDelete(at) ?: c.anchor)
        },
        frozenCols = if (table.frozenCols > at) (table.frozenCols - 1).coerceAtLeast(0) else table.frozenCols,
    )
}

internal fun formatRangeAsTsv(rows: List<List<String>>, range: CellRange): String {
    val n = range.normalized()
    return (n.top..n.bottom).joinToString("\n") { r ->
        val row = rows.getOrNull(r).orEmpty()
        (n.left..n.right).joinToString("\t") { c ->
            val raw = row.getOrNull(c).orEmpty()
            FormulaEngine.evaluate(raw, rows)
        }
    }
}

internal fun formatRangeAsHtml(rows: List<List<String>>, range: CellRange): String {
    val n = range.normalized()
    return buildString {
        append("<table>")
        for (r in n.top..n.bottom) {
            append("<tr>")
            val row = rows.getOrNull(r).orEmpty()
            for (c in n.left..n.right) {
                val valStr = FormulaEngine.evaluate(row.getOrNull(c).orEmpty(), rows)
                    .replace("&", "&amp;")
                    .replace("<", "&lt;")
                    .replace(">", "&gt;")
                append("<td>").append(valStr).append("</td>")
            }
            append("</tr>")
        }
        append("</table>")
    }
}

internal fun parseClipboardGrid(text: String): List<List<String>> {
    if (text.isEmpty()) return emptyList()
    val lines = text.replace("\r\n", "\n").replace('\r', '\n').trimEnd('\n').split('\n')
    val usesTab = lines.any { '\t' in it }
    return if (usesTab) {
        lines.map { it.split('\t') }
    } else if (lines.size == 1 && ',' !in lines.first()) {
        listOf(listOf(lines.first()))
    } else {
        SheetParser.parseCsv(text.toByteArray(Charsets.UTF_8)).firstOrNull()?.rows ?: listOf(listOf(text))
    }
}

internal fun applyPasteToTable(table: SheetTable, active: CellRef, grid: List<List<String>>): SheetTable {
    if (grid.isEmpty()) return table
    val rows = table.rows.map { it.toMutableList() }.toMutableList()
    val neededRows = active.row + grid.size
    while (rows.size < neededRows) rows.add(mutableListOf())
    for ((dr, srcRow) in grid.withIndex()) {
        val targetRow = rows[active.row + dr]
        val neededCols = active.col + srcRow.size
        while (targetRow.size < neededCols) targetRow.add("")
        for ((dc, value) in srcRow.withIndex()) {
            targetRow[active.col + dc] = value
        }
    }
    return table.copy(rows = rows.map { it.toList() })
}

internal fun clearRangeInTable(table: SheetTable, range: CellRange): SheetTable {
    val n = range.normalized()
    val rows = table.rows.mapIndexed { r, row ->
        if (r !in n.top..n.bottom) row
        else row.mapIndexed { c, v -> if (c in n.left..n.right) "" else v }
    }
    return table.copy(rows = rows)
}
