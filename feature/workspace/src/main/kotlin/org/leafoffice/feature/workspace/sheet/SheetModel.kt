package org.leafoffice.feature.workspace.sheet

data class CellRef(val row: Int, val col: Int)

data class CellRange(
    val top: Int,
    val left: Int,
    val bottom: Int,
    val right: Int,
) {
    fun normalized(): CellRange = CellRange(
        top = minOf(top, bottom),
        left = minOf(left, right),
        bottom = maxOf(top, bottom),
        right = maxOf(left, right),
    )

    val rowCount: Int get() = kotlin.math.abs(bottom - top) + 1
    val colCount: Int get() = kotlin.math.abs(right - left) + 1

    operator fun contains(ref: CellRef): Boolean = contains(ref.row, ref.col)

    fun contains(r: Int, c: Int): Boolean {
        val n = normalized()
        return r in n.top..n.bottom && c in n.left..n.right
    }

    fun cells(): List<CellRef> {
        val n = normalized()
        return buildList(rowCount * colCount) {
            for (r in n.top..n.bottom) {
                for (c in n.left..n.right) {
                    add(CellRef(r, c))
                }
            }
        }
    }

    fun toA1(): String {
        val n = normalized()
        return "${a1(CellRef(n.top, n.left))}:${a1(CellRef(n.bottom, n.right))}"
    }

    companion object {
        fun of(a: CellRef, b: CellRef): CellRange = CellRange(
            top = minOf(a.row, b.row),
            left = minOf(a.col, b.col),
            bottom = maxOf(a.row, b.row),
            right = maxOf(a.col, b.col),
        )

        fun single(ref: CellRef): CellRange = CellRange(ref.row, ref.col, ref.row, ref.col)
    }
}

enum class HAlign { Auto, Left, Center, Right }

enum class NumFmt(val xlsxId: Int) {
    General(0),
    Number2(4),
    Currency(164),
    Percent(10),
    Date(14),
    Text(49),
}

data class CellStyle(
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val textColor: Long? = null,
    val fillColor: Long? = null,
    val hAlign: HAlign = HAlign.Auto,
    val wrap: Boolean = false,
    val border: Boolean = false,
    val numFmt: NumFmt = NumFmt.General,
    val decimals: Int? = null,
)

data class TableStyleRange(
    val range: CellRange,
    val styleIndex: Int,
    val headerRow: Boolean = true,
    val totalRow: Boolean = false,
)

enum class ChartType { Column, Bar, Line, Pie, Area, Scatter }

data class ChartSpec(
    val id: String,
    val type: ChartType,
    val data: CellRange,
    val title: String,
    val seriesInColumns: Boolean = true,
    val anchor: CellRange,
)

data class SheetTable(
    val name: String,
    val rows: List<List<String>>,
    val styles: Map<CellRef, CellStyle> = emptyMap(),
    val colWidths: Map<Int, Float> = emptyMap(),
    val frozenRows: Int = 0,
    val frozenCols: Int = 0,
    val tables: List<TableStyleRange> = emptyList(),
    val charts: List<ChartSpec> = emptyList(),
    val hiddenRows: Set<Int> = emptySet(),
    val merged: List<CellRange> = emptyList(),
) {
    val columnCount: Int = rows.maxOfOrNull { it.size } ?: 0
}

fun a1(ref: CellRef): String {
    require(ref.row >= 0 && ref.col >= 0) { "CellRef must be non-negative: $ref" }
    return "${SheetWriter.columnLabel(ref.col)}${ref.row + 1}"
}

private val A1_REGEX = Regex("^\\$?([A-Za-z]{1,3})\\$?(\\d+)$")

fun parseA1(s: String): CellRef? {
    val match = A1_REGEX.matchEntire(s.trim()) ?: return null
    val colStr = match.groupValues[1].uppercase()
    val rowNum = match.groupValues[2].toIntOrNull() ?: return null
    if (rowNum <= 0) return null
    var col = 0
    for (ch in colStr) {
        col = col * 26 + (ch - 'A' + 1)
    }
    return CellRef(row = rowNum - 1, col = col - 1)
}

fun parseRange(s: String): CellRange? {
    val trimmed = s.trim()
    if (trimmed.isEmpty()) return null
    val parts = trimmed.split(':')
    return when (parts.size) {
        1 -> parseA1(parts[0])?.let { CellRange.single(it) }
        2 -> {
            val start = parseA1(parts[0]) ?: return null
            val end = parseA1(parts[1]) ?: return null
            CellRange.of(start, end)
        }
        else -> null
    }
}
