package org.leafoffice.feature.workspace.ai

import androidx.compose.ui.text.TextRange
import org.json.JSONObject
import org.leafoffice.feature.workspace.doc.WordSession
import org.leafoffice.feature.workspace.sheet.CellRef
import org.leafoffice.feature.workspace.sheet.FormulaEngine
import org.leafoffice.feature.workspace.sheet.SheetSession
import org.leafoffice.feature.workspace.sheet.SheetTable

private fun colLabel(index: Int): String {
    var n = index + 1
    val sb = StringBuilder()
    while (n > 0) {
        val rem = (n - 1) % 26
        sb.append(('A' + rem))
        n = (n - 1) / 26
    }
    return sb.reverse().toString()
}

/**
 * A proposed edit to a Word document, anchored to exact text (never fragile line numbers).
 * [matches] is every place that text occurs; the edit changes only the one at [matchIndex].
 */
internal data class WordEditProposal(
    val anchorText: String,
    val replacementText: String,
    val rationale: String,
    val matches: List<Int>,
    val matchIndex: Int = 0,
) {
    val start: Int get() = matches[matchIndex]

    /** The words around the chosen place, to tell equal passages apart. */
    fun surroundings(docText: String, chars: Int = 40): String {
        val from = (start - chars).coerceAtLeast(0)
        val to = (start + anchorText.length + chars).coerceAtMost(docText.length)
        return buildString {
            if (from > 0) append('…')
            append(docText, from, to)
            if (to < docText.length) append('…')
        }.replace('\n', ' ')
    }
}

/** Every place [part] occurs in [text]. */
private fun allMatches(text: String, part: String): List<Int> =
    generateSequence(text.indexOf(part)) { text.indexOf(part, it + part.length) }.takeWhile { it >= 0 }.toList()

/** Shown when the model proposed an edit that can't be used, instead of its raw JSON. */
internal const val UNUSABLE_EDIT = "The model's suggested edit doesn't fit this document. Try again, or describe the change more exactly."

/** A proposed edit to a spreadsheet cell, with its formula pre-checked by [FormulaEngine]. */
internal data class SheetEditProposal(
    val sheetIndex: Int,
    val sheetName: String,
    val ref: CellRef,
    val refA1: String,
    val oldRawValue: String,
    val newRawValue: String,
    val evaluatedPreview: String,
    val rationale: String,
) {
    val isFormulaError: Boolean get() = evaluatedPreview.startsWith("#")
}

/** The size of an Excel sheet; references outside it are never valid. */
private const val MAX_SHEET_ROWS = 1_048_576
private const val MAX_SHEET_COLS = 16_384

/** How far past the existing data an AI edit may reach. */
private const val EXTRA_ROWS = 1_000
private const val EXTRA_COLS = 100

/**
 * True when [ref] is inside the sheet's data or a little past it. A model can name any cell, and
 * writing to a very distant one would fill memory with empty rows.
 */
internal fun isNearData(sheet: SheetTable, ref: CellRef): Boolean =
    ref.row in 0 until sheet.rows.size + EXTRA_ROWS &&
        ref.col in 0 until (sheet.rows.maxOfOrNull { it.size } ?: 0) + EXTRA_COLS

internal fun parseA1Ref(raw: String): CellRef? {
    val s = raw.trim().uppercase().substringAfterLast('!')
    var i = 0
    while (i < s.length && s[i] in 'A'..'Z') i++
    if (i == 0 || i > 3 || i >= s.length) return null
    val colLetters = s.substring(0, i)
    val rowNum = s.substring(i).toIntOrNull() ?: return null
    if (rowNum !in 1..MAX_SHEET_ROWS) return null
    var col = 0
    for (ch in colLetters) col = col * 26 + (ch - 'A' + 1)
    if (col > MAX_SHEET_COLS) return null
    return CellRef(row = rowNum - 1, col = col - 1)
}

internal fun extractJsonObject(text: String): JSONObject? {
    val start = text.indexOf('{')
    val end = text.lastIndexOf('}')
    if (start < 0 || end <= start) return null
    return runCatching { JSONObject(text.substring(start, end + 1)) }.getOrNull()
}

internal fun parseWordProposal(response: String, docText: String): WordEditProposal? {
    val obj = extractJsonObject(response) ?: return null
    val find = obj.optString("find", "")
    // Without this check a forgotten "replace" would delete the text.
    if (!obj.has("replace") || obj.isNull("replace")) return null
    val reason = obj.optString("reason", "Suggested edit")
    if (find.isBlank()) return null
    val matches = allMatches(docText, find).ifEmpty { return null }
    return WordEditProposal(find, obj.getString("replace"), reason, matches)
}

internal fun parseSheetProposal(
    response: String,
    sheets: List<SheetTable>,
    activeSheetIndex: Int,
): SheetEditProposal? {
    val obj = extractJsonObject(response) ?: return null
    val cellStr = obj.optString("cell", "")
    // Without this check a forgotten "value" would empty the cell.
    if (!obj.has("value") || obj.isNull("value")) return null
    val value = obj.optString("value")
    val reason = obj.optString("reason", "Suggested change")
    val ref = parseA1Ref(cellStr) ?: return null
    val sheet = sheets.getOrNull(activeSheetIndex) ?: return null
    if (!isNearData(sheet, ref)) return null
    val oldVal = sheet.rows.getOrNull(ref.row)?.getOrNull(ref.col).orEmpty()
    val preview = if (value.startsWith("=")) {
        FormulaEngine.evaluate(value, sheet.rows, sheets, activeSheetIndex, ref)
    } else {
        value
    }
    return SheetEditProposal(
        sheetIndex = activeSheetIndex,
        sheetName = sheet.name,
        ref = ref,
        refA1 = "${colLabel(ref.col)}${ref.row + 1}",
        oldRawValue = oldVal,
        newRawValue = value,
        evaluatedPreview = preview,
        rationale = reason,
    )
}

/** Applies a validated [WordEditProposal] as one undoable step in [WordSession.draft]. */
internal fun applyWordEdit(session: WordSession, proposal: WordEditProposal): Boolean {
    val current = session.draft.text
    val idx = proposal.start
    if (!current.startsWith(proposal.anchorText, idx)) return false
    session.editing = true
    val next = current.replaceRange(idx, idx + proposal.anchorText.length, proposal.replacementText)
    session.draft.replace(next, TextRange(idx + proposal.replacementText.length))
    session.dirty = true
    session.status = "Applied AI edit (Undo available)"
    return true
}

/** Applies a validated [SheetEditProposal] as one undoable step in [SheetSession]. */
internal fun applySheetEdit(session: SheetSession, proposal: SheetEditProposal): Boolean {
    val sheet = session.sheets.getOrNull(proposal.sheetIndex) ?: return false
    if (!isNearData(sheet, proposal.ref)) return false
    val preview = if (proposal.newRawValue.startsWith("=")) {
        FormulaEngine.evaluate(proposal.newRawValue, sheet.rows, session.sheets, proposal.sheetIndex, proposal.ref)
    } else {
        proposal.newRawValue
    }
    if (preview.startsWith("#")) return false
    session.applyAiCellEdit(proposal.sheetIndex, proposal.ref, proposal.newRawValue)
    session.status = "Updated ${proposal.refA1} (Undo available)"
    return true
}

/** Cells whose formula totals part of their own column, as opposed to values to be totalled. */
private val COLUMN_TOTAL_REGEX = Regex("""^=\s*(?:SUM|AVERAGE|AVG|SUBTOTAL|COUNT|COUNTA|MIN|MAX)\(""", RegexOption.IGNORE_CASE)

private fun isColumnTotal(raw: String, col: Int): Boolean {
    if (!COLUMN_TOTAL_REGEX.containsMatchIn(raw)) return false
    val label = colLabel(col)
    return Regex("""\$?\b$label\$?\d+\s*:\s*\$?$label\$?\d+""", RegexOption.IGNORE_CASE).containsMatchIn(raw)
}

/** The numbers in one column. [ranges] are 0-based rows, split around totals inside the column. */
internal data class ColumnNumbers(val header: String, val ranges: List<IntRange>, val values: List<Double>) {
    fun a1(col: Int): String = ranges.joinToString(",") { "${colLabel(col)}${it.first + 1}:${colLabel(col)}${it.last + 1}" }
}

/** Reads every row of column [col], leaving out existing totals. Null when it has no numbers. */
internal fun columnNumbers(sheets: List<SheetTable>, sheetIndex: Int, col: Int): ColumnNumbers? {
    val sheet = sheets.getOrNull(sheetIndex) ?: return null
    var header = ""
    val ranges = mutableListOf<IntRange>()
    val values = mutableListOf<Double>()
    var start = -1
    var last = -1
    fun close() {
        if (start >= 0) ranges += start..last
        start = -1
    }
    for ((r, row) in sheet.rows.withIndex()) {
        val raw = row.getOrNull(col).orEmpty()
        if (raw.isBlank()) continue
        if (isColumnTotal(raw, col)) {
            close()
            continue
        }
        val shown = if (raw.startsWith("=")) FormulaEngine.evaluate(raw, sheet.rows, sheets, sheetIndex, CellRef(r, col)) else raw
        val number = shown.trim().toDoubleOrNull()?.takeIf { it.isFinite() }
        if (number == null) {
            if (values.isEmpty()) header = shown.trim()
            continue
        }
        values += number
        if (start < 0) start = r
        last = r
    }
    close()
    return if (values.isEmpty()) null else ColumnNumbers(header, ranges, values)
}

/**
 * A formula such as SUM over every number in column [col], placed in the first free cell below
 * it. Worked out here rather than by the model, which only sees part of a long sheet.
 */
internal fun columnFormulaProposal(sheets: List<SheetTable>, sheetIndex: Int, col: Int, function: String): SheetEditProposal? {
    val sheet = sheets.getOrNull(sheetIndex) ?: return null
    val numbers = columnNumbers(sheets, sheetIndex, col) ?: return null
    val ref = CellRef(sheet.rows.indexOfLast { it.getOrNull(col).orEmpty().isNotBlank() } + 1, col)
    if (!isNearData(sheet, ref)) return null
    val formula = "=$function(${numbers.a1(col)})"
    return SheetEditProposal(
        sheetIndex = sheetIndex,
        sheetName = sheet.name,
        ref = ref,
        refA1 = "${colLabel(col)}${ref.row + 1}",
        oldRawValue = "",
        newRawValue = formula,
        evaluatedPreview = FormulaEngine.evaluate(formula, sheet.rows, sheets, sheetIndex, ref),
        rationale = "$function of ${numbers.values.size} numbers" + if (numbers.header.isEmpty()) "" else " in ${numbers.header}",
    )
}

private val COLUMN_RANGE_REGEX = Regex("""(?<![!\w$])\$?([A-Z]{1,3})\$?(\d{1,7}):\$?([A-Z]{1,3})\$?(\d{1,7})\b""", RegexOption.IGNORE_CASE)

/** A warning when [formula] reads a column but stops before the column's data does. */
internal fun cutRangeWarning(formula: String, sheet: SheetTable, target: CellRef): String? {
    if (!formula.startsWith("=")) return null
    for (match in COLUMN_RANGE_REGEX.findAll(formula)) {
        val (from, _, to, endRow) = match.destructured
        if (!from.equals(to, ignoreCase = true)) continue
        val end = parseA1Ref(to + endRow) ?: continue
        val lastRow = sheet.rows.indices.lastOrNull { r ->
            val raw = sheet.rows[r].getOrNull(end.col).orEmpty()
            raw.isNotBlank() && !isColumnTotal(raw, end.col) && CellRef(r, end.col) != target
        } ?: continue
        // Data right below the range means it was cut short; a gap may be a separate table.
        val next = sheet.rows.getOrNull(end.row + 1)?.getOrNull(end.col).orEmpty()
        if (lastRow > end.row && next.isNotBlank() && !isColumnTotal(next, end.col)) {
            return "${match.value} stops early: column ${colLabel(end.col)} has data down to row ${lastRow + 1}."
        }
    }
    return null
}

private fun plainNumber(value: Double): String =
    java.math.BigDecimal(value).round(java.math.MathContext(12)).stripTrailingZeros().toPlainString()

/**
 * The sheet for a prompt, at most [maxTokens]: exact figures for each column, worked out from
 * every row, then as many rows as fit. The model can't see or add up a long sheet by itself.
 */
internal fun buildSheetContextText(
    sheets: List<SheetTable>,
    sheetIndex: Int,
    active: CellRef,
    maxTokens: Int,
    count: TokenCounter,
    maxCols: Int = 26,
): String {
    val sheet = sheets.getOrNull(sheetIndex) ?: return ""
    val width = sheet.rows.maxOfOrNull { it.size } ?: 0
    val out = StringBuilder()
    var left = maxTokens
    fun add(line: String, budget: Int = left): Boolean {
        val cost = count(line) + 1
        if (cost > budget || cost > left) return false
        out.appendLine(line)
        left -= cost
        return true
    }
    add("Sheet: ${sheet.name}, ${sheet.rows.size} rows (active cell: ${colLabel(active.col)}${active.row + 1})")

    // The active column first, so it is never the one that doesn't fit.
    val cols = (listOf(active.col) + (0 until width.coerceAtMost(maxCols))).filter { it < width }.distinct()
    val statsFloor = left / 2
    var titled = false
    for (c in cols) {
        val n = columnNumbers(sheets, sheetIndex, c) ?: continue
        if (!titled) titled = add("Number columns (exact, from every row; use these ranges in formulas):")
        val name = if (n.header.isEmpty()) "" else " \"${n.header.take(40)}\""
        val sum = n.values.sum()
        val line = "${colLabel(c)}$name: ${n.a1(c).take(120)} count=${n.values.size} sum=${plainNumber(sum)} " +
            "average=${plainNumber(sum / n.values.size)} min=${plainNumber(n.values.min())} max=${plainNumber(n.values.max())}"
        if (!add(line, left - statsFloor)) break
    }

    val moreNote = "...[more rows not shown]"
    val reserve = count(moreNote) + 1
    for ((r, row) in sheet.rows.withIndex()) {
        val cells = (0 until row.size.coerceAtMost(maxCols)).mapNotNull { c ->
            val raw = row[c]
            if (raw.isEmpty()) null else "${colLabel(c)}${r + 1}=${raw.take(80)}"
        }
        if (cells.isNotEmpty() && !add(cells.joinToString(" | "), left - reserve)) {
            add(moreNote)
            break
        }
    }
    return out.toString()
}
