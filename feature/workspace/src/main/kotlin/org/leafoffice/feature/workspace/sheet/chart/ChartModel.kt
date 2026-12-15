package org.leafoffice.feature.workspace.sheet.chart

import org.leafoffice.feature.workspace.sheet.CellRef
import org.leafoffice.feature.workspace.sheet.ChartSpec
import org.leafoffice.feature.workspace.sheet.FormulaEngine
import org.leafoffice.feature.workspace.sheet.SheetTable
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow

internal data class ChartSeries(
    val name: String,
    val values: List<Double>,
)

internal data class ChartData(
    val title: String,
    val categories: List<String>,
    val series: List<ChartSeries>,
)

internal fun extractChartData(
    spec: ChartSpec,
    table: SheetTable,
    evaluated: Map<CellRef, String> = emptyMap(),
): ChartData {
    val norm = spec.data.normalized()
    fun cellStr(r: Int, c: Int): String {
        val raw = table.rows.getOrNull(r)?.getOrNull(c).orEmpty()
        return if (raw.startsWith("=")) evaluated[CellRef(r, c)] ?: FormulaEngine.evaluate(raw, table.rows) else raw
    }

    if (spec.seriesInColumns) {
        val hasHeaderRow = norm.rowCount > 1 && (norm.left..norm.right).any { c ->
            val s = cellStr(norm.top, c)
            s.isNotBlank() && s.toDoubleOrNull() == null
        }
        val hasCatCol = norm.colCount > 1 && ((norm.top + if (hasHeaderRow) 1 else 0)..norm.bottom).any { r ->
            val s = cellStr(r, norm.left)
            s.isNotBlank() && s.toDoubleOrNull() == null
        }
        val dataTop = norm.top + if (hasHeaderRow) 1 else 0
        val dataLeft = norm.left + if (hasCatCol) 1 else 0
        val categories = (dataTop..norm.bottom).mapIndexed { idx, r ->
            if (hasCatCol) cellStr(r, norm.left).ifBlank { "${idx + 1}" } else "${idx + 1}"
        }
        val series = (dataLeft..norm.right).mapIndexed { sIdx, c ->
            val name = if (hasHeaderRow) cellStr(norm.top, c).ifBlank { "Series ${sIdx + 1}" } else "Series ${sIdx + 1}"
            val vals = (dataTop..norm.bottom).map { r -> cellStr(r, c).toDoubleOrNull() ?: 0.0 }
            ChartSeries(name, vals)
        }
        return ChartData(spec.title, categories, series)
    } else {
        val hasHeaderCol = norm.colCount > 1 && (norm.top..norm.bottom).any { r ->
            val s = cellStr(r, norm.left)
            s.isNotBlank() && s.toDoubleOrNull() == null
        }
        val hasCatRow = norm.rowCount > 1 && ((norm.left + if (hasHeaderCol) 1 else 0)..norm.right).any { c ->
            val s = cellStr(norm.top, c)
            s.isNotBlank() && s.toDoubleOrNull() == null
        }
        val dataLeft = norm.left + if (hasHeaderCol) 1 else 0
        val dataTop = norm.top + if (hasCatRow) 1 else 0
        val categories = (dataLeft..norm.right).mapIndexed { idx, c ->
            if (hasCatRow) cellStr(norm.top, c).ifBlank { "${idx + 1}" } else "${idx + 1}"
        }
        val series = (dataTop..norm.bottom).mapIndexed { sIdx, r ->
            val name = if (hasHeaderCol) cellStr(r, norm.left).ifBlank { "Series ${sIdx + 1}" } else "Series ${sIdx + 1}"
            val vals = (dataLeft..norm.right).map { c -> cellStr(r, c).toDoubleOrNull() ?: 0.0 }
            ChartSeries(name, vals)
        }
        return ChartData(spec.title, categories, series)
    }
}

/** Produces 1/2/5 × 10^n axis ticks covering [minVal, maxVal]. */
internal fun niceTicks(minVal: Double, maxVal: Double, targetCount: Int = 5): List<Double> {
    val lo = minOf(0.0, minVal)
    val hi = max(maxVal, lo + 1.0)
    val range = niceNum(hi - lo, round = false)
    val step = niceNum(range / (targetCount - 1).coerceAtLeast(1), round = true)
    val tickMin = floor(lo / step) * step
    val tickMax = ceil(hi / step) * step
    val ticks = mutableListOf<Double>()
    var cur = tickMin
    while (cur <= tickMax + step * 0.5 && ticks.size < 20) {
        ticks.add(cur)
        cur += step
    }
    return ticks
}

private fun niceNum(range: Double, round: Boolean): Double {
    val exp = floor(log10(range.coerceAtLeast(1e-9)))
    val f = range / 10.0.pow(exp)
    val nf = if (round) {
        when {
            f < 1.5 -> 1.0
            f < 3.0 -> 2.0
            f < 7.0 -> 5.0
            else -> 10.0
        }
    } else {
        when {
            f <= 1.0 -> 1.0
            f <= 2.0 -> 2.0
            f <= 5.0 -> 5.0
            else -> 10.0
        }
    }
    return nf * 10.0.pow(exp)
}
