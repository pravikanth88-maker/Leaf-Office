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

/** A proposed edit to a Word document, anchored to exact text (never fragile line numbers). */
internal data class WordEditProposal(
    val anchorText: String,
    val replacementText: String,
    val rationale: String,
)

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
    val replace = obj.optString("replace", "")
    val reason = obj.optString("reason", "Suggested edit")
    if (find.isBlank() || !docText.contains(find)) return null
    return WordEditProposal(anchorText = find, replacementText = replace, rationale = reason)
}

internal fun parseSheetProposal(
    response: String,
    sheets: List<SheetTable>,
    activeSheetIndex: Int,
): SheetEditProposal? {
    val obj = extractJsonObject(response) ?: return null
    val cellStr = obj.optString("cell", "")
    val value = obj.optString("value", "")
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
    val idx = current.indexOf(proposal.anchorText)
    if (idx < 0) return false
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

internal fun buildWordContextText(session: WordSession, maxChars: Int = 8000): String {
    val text = session.draft.text
    return if (text.length <= maxChars) text else text.take(maxChars) + "\n...[truncated]"
}

internal fun buildSheetContextText(session: SheetSession, maxRows: Int = 40, maxCols: Int = 12): String {
    val sheet = session.sheet
    val activeA1 = "${colLabel(session.selectedCol)}${session.selectedRow + 1}"
    return buildString {
        appendLine("Sheet: ${sheet.name} (active cell: $activeA1)")
        val rowCount = sheet.rows.size.coerceAtMost(maxRows)
        for (r in 0 until rowCount) {
            val row = sheet.rows[r]
            val colCount = row.size.coerceAtMost(maxCols)
            val cells = (0 until colCount).mapNotNull { c ->
                val raw = row.getOrNull(c).orEmpty()
                if (raw.isEmpty()) null else "${colLabel(c)}${r + 1}=$raw"
            }
            if (cells.isNotEmpty()) appendLine(cells.joinToString(" | "))
        }
        if (sheet.rows.size > maxRows) appendLine("...[${sheet.rows.size - maxRows} more rows]")
    }
}
