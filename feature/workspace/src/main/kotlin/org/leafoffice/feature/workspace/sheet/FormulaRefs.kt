package org.leafoffice.feature.workspace.sheet

private val EXTRACT_RANGE_REGEX = Regex(
    "(?:(?:'[^']+'|[A-Za-z0-9_]+)!)?(\\\$?[A-Za-z]{1,3}\\\$?\\d+(?::\\\$?[A-Za-z]{1,3}\\\$?\\d+)?)",
)

internal data class ParsedSheetRef(
    val sheetName: String?,
    val startRow: Int?,
    val startCol: Int?,
    val endRow: Int?,
    val endCol: Int?,
)

/**
 * Insert/delete helpers kept for existing callers. [targetSheet] is the sheet being changed,
 * [currentSheet] the sheet the formula lives on. Both go through [rewriteFormula].
 */
internal fun adjustForInsert(
    formula: String,
    targetSheet: String?,
    currentSheet: String?,
    atRow: Int? = null,
    atCol: Int? = null,
    count: Int = 1,
): String {
    val sheet = targetSheet ?: currentSheet.orEmpty()
    val home = currentSheet ?: sheet
    var result = formula
    if (atRow != null) result = rewriteFormula(result, RefEdit.InsertRows(sheet, atRow, count), home)
    if (atCol != null) result = rewriteFormula(result, RefEdit.InsertCols(sheet, atCol, count), home)
    return result
}

internal fun adjustForDelete(
    formula: String,
    targetSheet: String?,
    currentSheet: String?,
    atRow: Int? = null,
    atCol: Int? = null,
    count: Int = 1,
): String {
    val sheet = targetSheet ?: currentSheet.orEmpty()
    val home = currentSheet ?: sheet
    var result = formula
    if (atRow != null) result = rewriteFormula(result, RefEdit.DeleteRows(sheet, atRow, count), home)
    if (atCol != null) result = rewriteFormula(result, RefEdit.DeleteCols(sheet, atCol, count), home)
    return result
}
internal fun extractFormulaRefs(formula: String): List<CellRange> {
    if (!formula.startsWith("=")) return emptyList()
    return EXTRACT_RANGE_REGEX.findAll(formula).mapNotNull { match ->
        parseRange(match.groupValues[1])
    }.toList()
}

internal fun parseColLetters(letters: String): Int? {
    val clean = letters.replace("$", "").uppercase()
    if (clean.isEmpty() || !clean.all { it in 'A'..'Z' }) return null
    var col = 0
    for (ch in clean) col = col * 26 + (ch - 'A' + 1)
    return col - 1
}

/** Parses `A:A`, `1:1`, `Sheet2!B3`, or `'My sheet'!B3:C9`. */
internal fun parseSheetRangeToken(token: String): ParsedSheetRef? {
    val trimmed = token.trim()
    val bangIdx = trimmed.lastIndexOf('!')
    val sheetName = if (bangIdx > 0) {
        trimmed.substring(0, bangIdx).trim().removeSurrounding("'")
    } else null
    val body = if (bangIdx >= 0) trimmed.substring(bangIdx + 1).trim() else trimmed
    val parts = body.split(':')
    if (parts.size == 1) {
        val ref = parseA1(parts[0]) ?: return null
        return ParsedSheetRef(sheetName, ref.row, ref.col, ref.row, ref.col)
    }
    if (parts.size == 2) {
        val a = parts[0].trim()
        val b = parts[1].trim()
        // Whole column e.g. A:A or $A:$B
        val colA = parseColLetters(a)
        val colB = parseColLetters(b)
        if (colA != null && colB != null) {
            return ParsedSheetRef(sheetName, null, minOf(colA, colB), null, maxOf(colA, colB))
        }
        // Whole row e.g. 1:1 or $2:$5
        val rowA = a.removePrefix("$").toIntOrNull()
        val rowB = b.removePrefix("$").toIntOrNull()
        if (rowA != null && rowB != null && rowA > 0 && rowB > 0) {
            return ParsedSheetRef(sheetName, minOf(rowA, rowB) - 1, null, maxOf(rowA, rowB) - 1, null)
        }
        val refA = parseA1(a) ?: return null
        val refB = parseA1(b) ?: return null
        return ParsedSheetRef(
            sheetName = sheetName,
            startRow = minOf(refA.row, refB.row),
            startCol = minOf(refA.col, refB.col),
            endRow = maxOf(refA.row, refB.row),
            endCol = maxOf(refA.col, refB.col),
        )
    }
    return null
}

/** Generates [count] fill values continuing numeric series or shifting formulas. */
internal fun fillSeriesValues(seed: List<String>, count: Int, vertical: Boolean): List<String> {
    if (seed.isEmpty() || count <= 0) return emptyList()
    val nums = seed.map { it.toDoubleOrNull() }
    if (nums.all { it != null } && seed.size >= 2) {
        val step = nums[1]!! - nums[0]!!
        val last = nums.last()!!
        return List(count) { idx ->
            val v = last + step * (idx + 1)
            if (v % 1.0 == 0.0) v.toLong().toString() else v.toString()
        }
    }
    return List(count) { idx ->
        val src = seed[idx % seed.size]
        val delta = idx + 1
        if (src.startsWith("=")) {
            if (vertical) shiftRefs(src, dRow = delta, dCol = 0)
            else shiftRefs(src, dRow = 0, dCol = delta)
        } else {
            src
        }
    }
}
