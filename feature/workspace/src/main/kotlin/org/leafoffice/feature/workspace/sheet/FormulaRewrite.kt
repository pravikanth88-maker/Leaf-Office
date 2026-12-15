package org.leafoffice.feature.workspace.sheet

/**
 * Rewrites the cell references inside a formula, the way a spreadsheet does when you fill, paste,
 * or insert and delete rows and columns.
 *
 * It scans the formula token by token instead of pattern-matching, so it never touches text in
 * quotes ("B2"), function names that end in digits (LOG10, ATAN2, DEC2BIN) or the digits inside
 * a sheet name (Sheet2!, 'Q1 2024'!).
 */
internal sealed interface RefEdit {
    /** Fill or paste: relative parts move by the offset; `$` parts stay put. */
    data class Move(val dRow: Int, val dCol: Int) : RefEdit

    /** Structural changes on [sheet]: every reference to that sheet moves, `$` or not. */
    data class InsertRows(val sheet: String, val at: Int, val count: Int = 1) : RefEdit
    data class DeleteRows(val sheet: String, val at: Int, val count: Int = 1) : RefEdit
    data class InsertCols(val sheet: String, val at: Int, val count: Int = 1) : RefEdit
    data class DeleteCols(val sheet: String, val at: Int, val count: Int = 1) : RefEdit
}

private const val REF_ERROR = "#REF!"

/** One end of a reference. A null row or column means a whole column (`A:A`) or row (`2:2`). */
private data class RefEnd(val col: Int?, val colAbs: Boolean, val row: Int?, val rowAbs: Boolean)

/**
 * Applies [edit] to every reference in [formula]. [formulaSheet] is the sheet the formula lives
 * on (unqualified references point there). Text that doesn't start with `=` is returned as is.
 */
internal fun rewriteFormula(formula: String, edit: RefEdit, formulaSheet: String): String {
    if (!formula.startsWith("=")) return formula
    val s = formula
    val out = StringBuilder(s.length + 8)
    out.append('=')
    var i = 1
    while (i < s.length) {
        val ch = s[i]
        when {
            ch == '"' -> {
                // String literal, with "" as an escaped quote.
                val start = i
                i++
                while (i < s.length) {
                    if (s[i] == '"') {
                        if (i + 1 < s.length && s[i + 1] == '"') i += 2 else { i++; break }
                    } else {
                        i++
                    }
                }
                out.append(s, start, i)
            }
            isWordChar(ch) || ch == '$' || ch == '\'' -> {
                val prev = if (i > 1) s[i - 1] else ' '
                val ref = if (isWordChar(prev) || prev == '.') null else matchRef(s, i)
                if (ref != null) {
                    out.append(applyEdit(ref, edit, formulaSheet))
                    i = ref.end
                } else {
                    // Not a reference: copy the whole word (or quoted name) untouched.
                    val start = i
                    if (ch == '\'') {
                        i++
                        while (i < s.length && s[i] != '\'') i++
                        if (i < s.length) i++
                    } else {
                        i++
                        while (i < s.length && (isWordChar(s[i]) || s[i] == '.' || s[i] == '$')) i++
                    }
                    out.append(s, start, i)
                }
            }
            else -> {
                out.append(ch)
                i++
            }
        }
    }
    return out.toString()
}

/** Shifts the relative parts of every reference by ([dRow], [dCol]) (fill and paste). */
internal fun shiftRefs(formula: String, dRow: Int, dCol: Int): String =
    if (dRow == 0 && dCol == 0) formula else rewriteFormula(formula, RefEdit.Move(dRow, dCol), "")

/** Applies [edit] to the formulas of every sheet in the workbook (structural edits reach across sheets). */
internal fun rewriteWorkbook(sheets: List<SheetTable>, edit: RefEdit, skipIndex: Int = -1): List<SheetTable> =
    sheets.mapIndexed { idx, table ->
        if (idx == skipIndex || table.rows.none { row -> row.any { it.startsWith("=") } }) {
            table
        } else {
            table.copy(rows = table.rows.map { row -> row.map { rewriteFormula(it, edit, table.name) } })
        }
    }

private fun isWordChar(c: Char) = c.isLetterOrDigit() || c == '_'

private class MatchedRef(val sheet: String?, val sheetText: String, val a: RefEnd, val b: RefEnd?, val end: Int)

/** Tries to read a reference starting at [start]: optional `Sheet!` prefix, then a cell, range, `A:C` or `2:5`. */
private fun matchRef(s: String, start: Int): MatchedRef? {
    var i = start
    var sheet: String? = null
    var sheetText = ""
    // Sheet prefix: 'Quoted name'! or Name!
    if (s[i] == '\'') {
        var j = i + 1
        val name = StringBuilder()
        while (j < s.length) {
            if (s[j] == '\'') {
                if (j + 1 < s.length && s[j + 1] == '\'') { name.append('\''); j += 2; continue }
                break
            }
            name.append(s[j]); j++
        }
        if (j + 1 >= s.length || s[j] != '\'' || s[j + 1] != '!') return null
        sheet = name.toString()
        sheetText = s.substring(i, j + 2)
        i = j + 2
    } else {
        var j = i
        while (j < s.length && (isWordChar(s[j]) || s[j] == '.')) j++
        if (j < s.length && s[j] == '!' && j > i) {
            sheet = s.substring(i, j)
            sheetText = s.substring(i, j + 1)
            i = j + 1
        }
    }
    val (a, afterA) = readEnd(s, i) ?: return null
    var b: RefEnd? = null
    var end = afterA
    if (afterA < s.length && s[afterA] == ':') {
        // A second end may repeat the sheet name (Sheet1!A1:Sheet1!B2); accept and drop it.
        var k = afterA + 1
        if (sheet != null && s.startsWith(sheetText, k)) k += sheetText.length
        val second = readEnd(s, k)
        if (second != null) {
            b = second.first
            end = second.second
        }
    }
    // Whole column / row forms must be ranges, and both ends must be the same kind.
    if (b == null && (a.row == null || a.col == null)) return null
    if (b != null && ((a.row == null) != (b.row == null) || (a.col == null) != (b.col == null))) return null
    // Must not run straight into more name characters or a call: LOG10( , DEC2BIN.
    if (end < s.length && (isWordChar(s[end]) || s[end] == '(' || s[end] == '.')) return null
    return MatchedRef(sheet, sheetText, a, b, end)
}

/** Reads `$A$1`, `A1`, `$A` (column only) or `$1` (row only). */
private fun readEnd(s: String, start: Int): Pair<RefEnd, Int>? {
    var i = start
    val colAbs = i < s.length && s[i] == '$'
    if (colAbs) i++
    val lettersStart = i
    while (i < s.length && i - lettersStart < 4 && s[i].isLetter() && s[i].code < 128) i++
    val letters = s.substring(lettersStart, i)
    if (letters.length > 3) return null
    var rowAbs = false
    var j = i
    if (j < s.length && s[j] == '$') { rowAbs = true; j++ }
    val digitsStart = j
    while (j < s.length && s[j].isDigit()) j++
    val digits = s.substring(digitsStart, j)
    return when {
        letters.isNotEmpty() && digits.isNotEmpty() -> {
            val row = digits.toIntOrNull()?.minus(1)?.takeIf { it >= 0 } ?: return null
            RefEnd(colIndex(letters), colAbs, row, rowAbs) to j
        }
        letters.isNotEmpty() && digits.isEmpty() && !rowAbs -> RefEnd(colIndex(letters), colAbs, null, false) to i
        letters.isEmpty() && digits.isNotEmpty() && !colAbs -> {
            val row = digits.toIntOrNull()?.minus(1)?.takeIf { it >= 0 } ?: return null
            RefEnd(null, false, row, rowAbs) to j
        }
        letters.isEmpty() && digits.isNotEmpty() && colAbs -> {
            // "$5" : absolute whole row.
            val row = digits.toIntOrNull()?.minus(1)?.takeIf { it >= 0 } ?: return null
            RefEnd(null, false, row, true) to j
        }
        else -> null
    }
}

private fun colIndex(letters: String): Int {
    var c = 0
    for (ch in letters.uppercase()) c = c * 26 + (ch - 'A' + 1)
    return c - 1
}

private fun applyEdit(ref: MatchedRef, edit: RefEdit, formulaSheet: String): String {
    val target = ref.sheet ?: formulaSheet
    val (na, nb) = when (edit) {
        is RefEdit.Move -> {
            val a = moveEnd(ref.a, edit.dRow, edit.dCol) ?: return REF_ERROR
            val b = ref.b?.let { moveEnd(it, edit.dRow, edit.dCol) ?: return REF_ERROR }
            a to b
        }
        is RefEdit.InsertRows -> if (!target.equals(edit.sheet, true)) ref.a to ref.b else
            spanInsert(ref, edit.at, edit.count, rows = true)
        is RefEdit.InsertCols -> if (!target.equals(edit.sheet, true)) ref.a to ref.b else
            spanInsert(ref, edit.at, edit.count, rows = false)
        is RefEdit.DeleteRows -> if (!target.equals(edit.sheet, true)) ref.a to ref.b else
            spanDelete(ref, edit.at, edit.count, rows = true) ?: return REF_ERROR
        is RefEdit.DeleteCols -> if (!target.equals(edit.sheet, true)) ref.a to ref.b else
            spanDelete(ref, edit.at, edit.count, rows = false) ?: return REF_ERROR
    }
    return buildString {
        append(ref.sheetText)
        append(endText(na))
        if (nb != null) append(':').append(endText(nb))
    }
}

private fun moveEnd(e: RefEnd, dRow: Int, dCol: Int): RefEnd? {
    val col = e.col?.let { if (e.colAbs) it else it + dCol }
    val row = e.row?.let { if (e.rowAbs) it else it + dRow }
    if ((col != null && col < 0) || (row != null && row < 0)) return null
    return e.copy(col = col, row = row)
}

private fun RefEnd.pos(rows: Boolean): Int? = if (rows) row else col
private fun RefEnd.withPos(rows: Boolean, v: Int): RefEnd = if (rows) copy(row = v) else copy(col = v)

/** Insert: everything at or after [at] moves by [count]; a range spanning [at] grows. */
private fun spanInsert(ref: MatchedRef, at: Int, count: Int, rows: Boolean): Pair<RefEnd, RefEnd?> {
    fun move(e: RefEnd): RefEnd {
        val p = e.pos(rows) ?: return e
        return if (p >= at) e.withPos(rows, p + count) else e
    }
    val b = ref.b
    if (b == null) return move(ref.a) to null
    // Grow when the insertion falls strictly inside the range: only the far end moves.
    val pa = ref.a.pos(rows)
    val pb = b.pos(rows)
    if (pa != null && pb != null) {
        val lo = minOf(pa, pb)
        val hi = maxOf(pa, pb)
        if (at in (lo + 1)..hi) {
            return if (pa <= pb) ref.a to b.withPos(rows, pb + count) else ref.a.withPos(rows, pa + count) to b
        }
    }
    return move(ref.a) to move(b)
}

/** Delete: references inside the band become #REF! (null); ranges shrink; later ones move up. */
private fun spanDelete(ref: MatchedRef, at: Int, count: Int, rows: Boolean): Pair<RefEnd, RefEnd?>? {
    val last = at + count - 1
    val b = ref.b
    if (b == null) {
        val p = ref.a.pos(rows) ?: return ref.a to null
        return when {
            p < at -> ref.a to null
            p <= last -> null
            else -> ref.a.withPos(rows, p - count) to null
        }
    }
    val pa = ref.a.pos(rows)
    val pb = b.pos(rows)
    if (pa == null || pb == null) return ref.a to b // whole rows/cols along the other axis
    val lo = minOf(pa, pb)
    val hi = maxOf(pa, pb)
    if (lo >= at && hi <= last) return null
    val newLo = when {
        lo < at -> lo
        lo <= last -> at
        else -> lo - count
    }
    val newHi = when {
        hi < at -> hi
        hi <= last -> at - 1
        else -> hi - count
    }
    return if (pa <= pb) ref.a.withPos(rows, newLo) to b.withPos(rows, newHi)
    else ref.a.withPos(rows, newHi) to b.withPos(rows, newLo)
}

private fun endText(e: RefEnd): String = buildString {
    if (e.col != null) {
        if (e.colAbs) append('$')
        append(SheetWriter.columnLabel(e.col))
    }
    if (e.row != null) {
        if (e.rowAbs) append('$')
        append(e.row + 1)
    }
}
