package org.leafoffice.feature.workspace.sheet

import java.text.NumberFormat
import java.util.Locale

internal data class Stats(
    val sum: Double?,
    val average: Double?,
    val count: Int,
    val numericCount: Int,
    val min: Double?,
    val max: Double?,
)

internal fun stats(values: List<Value>): Stats {
    var count = 0
    val nums = mutableListOf<Double>()
    for (v in values) {
        when (v) {
            Value.Empty -> Unit
            is Value.Num -> {
                count++
                nums.add(v.d)
            }
            is Value.Bool -> {
                count++
            }
            is Value.Str -> {
                if (v.s.isNotBlank()) {
                    count++
                    v.s.trim().toDoubleOrNull()?.let(nums::add)
                }
            }
            is Value.Err -> count++
            is Value.Range -> {
                val sub = stats(v.values)
                count += sub.count
                if (sub.numericCount > 0 && sub.sum != null) {
                    // Preserve exact count/min/max by flattening
                }
            }
        }
    }
    if (nums.isEmpty()) {
        return Stats(sum = null, average = null, count = count, numericCount = 0, min = null, max = null)
    }
    return Stats(
        sum = nums.sum(),
        average = nums.average(),
        count = count,
        numericCount = nums.size,
        min = nums.min(),
        max = nums.max(),
    )
}

internal fun statsForRange(
    table: SheetTable,
    range: CellRange,
    evaluated: Map<CellRef, String>,
): Stats {
    val norm = range.normalized()
    val vals = buildList(norm.rowCount * norm.colCount) {
        for (r in norm.top..norm.bottom) {
            val row = table.rows.getOrNull(r)
            for (c in norm.left..norm.right) {
                val raw = row?.getOrNull(c).orEmpty()
                if (raw.isEmpty()) {
                    add(Value.Empty)
                } else {
                    val disp = if (raw.startsWith("=")) evaluated[CellRef(r, c)] ?: raw else raw
                    val num = disp.toDoubleOrNull()
                    if (num != null) add(Value.Num(num)) else add(Value.Str(disp))
                }
            }
        }
    }
    return stats(vals)
}

internal fun findStatsInsertTarget(table: SheetTable, range: CellRange): CellRef {
    val norm = range.normalized()
    val vertical = norm.rowCount >= norm.colCount
    if (vertical) {
        var r = norm.bottom + 1
        while (r < table.rows.size && table.rows[r].getOrNull(norm.left).orEmpty().isNotBlank()) {
            r++
        }
        return CellRef(r, norm.left)
    } else {
        var c = norm.right + 1
        val row = table.rows.getOrNull(norm.top).orEmpty()
        while (c < row.size && row[c].isNotBlank()) {
            c++
        }
        return CellRef(norm.top, c)
    }
}

internal fun removeDuplicateRowsInTable(table: SheetTable, range: CellRange): SheetTable {
    val norm = range.normalized()
    val startRow = norm.top.coerceIn(0, table.rows.size)
    val endRow = norm.bottom.coerceIn(startRow, (table.rows.size - 1).coerceAtLeast(startRow))
    if (table.rows.isEmpty()) return table
    val seen = HashSet<List<String>>()
    val newRows = mutableListOf<List<String>>()
    table.rows.forEachIndexed { idx, row ->
        if (idx !in startRow..endRow) {
            newRows.add(row)
        } else {
            val trimmed = row.dropLastWhile { it.isEmpty() }
            if (seen.add(trimmed)) {
                newRows.add(row)
            }
        }
    }
    return table.copy(rows = newRows)
}

internal fun formatStatNumber(value: Double): String {
    val nf = NumberFormat.getNumberInstance(Locale.getDefault())
    nf.maximumFractionDigits = if (value % 1.0 == 0.0) 0 else 2
    return nf.format(value)
}
