package org.leafoffice.feature.workspace.sheet

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.leafoffice.core.data.FileTooLargeException
import org.leafoffice.core.data.SafeZip
import org.leafoffice.core.model.DocumentRef
import org.leafoffice.feature.workspace.editor.EditorSession
import org.leafoffice.feature.workspace.editor.FilePurpose
import org.leafoffice.feature.workspace.editor.History
import org.leafoffice.feature.workspace.editor.writeBytes

internal const val XLSX_MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

/** A spreadsheet (xlsx, ods, csv, tsv) being viewed or edited. */
@Stable
internal class SheetSession(windowId: Long, doc: DocumentRef) : EditorSession(windowId, doc) {

    sealed interface Load {
        data object Loading : Load
        data object Ready : Load
        data class Error(val message: String) : Load
    }

    var load by mutableStateOf<Load>(Load.Loading)
        private set
    var sheets by mutableStateOf<List<SheetTable>>(emptyList())
        private set
    var isCsv by mutableStateOf(false)
        private set
    private var delimiter = ','

    /** The original holds formatting or other content this editor doesn't keep. */
    /** Document properties and theme from the original file, written back unchanged. */
    private var passthrough: Map<String, ByteArray> = emptyMap()

    var keepsOriginal by mutableStateOf(false)
        private set

    var selectedSheet by mutableIntStateOf(0)
    var selection by mutableStateOf(CellRange(0, 0, 0, 0))
    var active by mutableStateOf(CellRef(0, 0))
    var editingInPlace by mutableStateOf(false)
    var formatPanelOpen by mutableStateOf(false)
    var chartPickerOpen by mutableStateOf(false)
    var pdfSetupOpen by mutableStateOf(false)
    var pdfOptions by mutableStateOf(SheetPdfOptions())
    var extraCols by mutableIntStateOf(0)
    var evaluatedCache by mutableStateOf<Map<CellRef, String>>(emptyMap())
        private set

    val selectedRow: Int get() = active.row
    val selectedCol: Int get() = active.col

    /** What the formula bar shows; committed to the selected cell by [commitFormula]. */
    var formulaText by mutableStateOf("")

    private val history = History<List<SheetTable>>(40)

    override val isLoaded: Boolean get() = load == Load.Ready
    override val canUndo: Boolean get() = history.canUndo
    override val canRedo: Boolean get() = history.canRedo

    val sheet: SheetTable get() = sheets.getOrNull(selectedSheet) ?: SheetTable("Sheet1", emptyList())

    override suspend fun load(context: Context) {
        if (load != Load.Loading) return
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val bytes = context.contentResolver.openInputStream(Uri.parse(doc.uri))?.use { SafeZip.readAllBounded(it) }
                    ?: return@runCatching null
                val lower = doc.name.lowercase()
                val csv = lower.endsWith(".csv") || lower.endsWith(".tsv") || doc.detail.contains("Comma-separated", ignoreCase = true)
                if (csv) {
                    val text = bytes.toString(Charsets.UTF_8).removePrefix("﻿")
                    Triple(SheetParser.parseCsv(bytes, doc.name.substringBeforeLast('.')), true, SheetParser.detectDelimiter(text))
                } else {
                    val wb = SheetParser.parseWorkbook(bytes)
                    passthrough = wb.passthrough
                    Triple(wb.sheets, wb.lossless && lower.endsWith(".xlsx"), ',')
                }
            }
        }
        val (parsed, safeToOverwrite, delim) = result.getOrElse { e ->
            android.util.Log.w("LeafSheet", "Couldn't read a spreadsheet", e)
            load = Load.Error(if (e is FileTooLargeException) e.message.orEmpty() else "This spreadsheet can't be read. It may be damaged.")
            return
        } ?: run {
            load = Load.Error("Leaf Office can't reach this file anymore. Open it again from your files.")
            return
        }
        val csv = doc.name.lowercase().let { it.endsWith(".csv") || it.endsWith(".tsv") } ||
            doc.detail.contains("Comma-separated", ignoreCase = true)
        if (parsed.isEmpty()) {
            load = Load.Error(
                if (doc.name.endsWith(".xls", ignoreCase = true)) {
                    "Old Excel (.xls) files can't be opened yet. Save it as .xlsx in another app first."
                } else {
                    "This spreadsheet has no sheets Leaf Office can show."
                },
            )
            return
        }
        sheets = parsed
        isCsv = csv
        delimiter = delim
        keepsOriginal = !(csv || safeToOverwrite)
        saveTarget = if (keepsOriginal || doc.readOnlyCopy) null else Uri.parse(doc.uri)
        formulaText = parsed.first().rows.firstOrNull()?.firstOrNull().orEmpty()
        recalculate()
        load = Load.Ready
    }

    private fun recalculate() {
        evaluatedCache = FormulaEngine.recalculateSheet(sheets, selectedSheet)
    }

    fun displayValue(row: Int, col: Int): String {
        val raw = rawAt(row, col)
        if (!raw.startsWith("=")) return raw
        return evaluatedCache[CellRef(row, col)] ?: FormulaEngine.evaluate(raw, sheet.rows, sheets, selectedSheet, CellRef(row, col))
    }

    private fun mutate(transform: (List<SheetTable>) -> List<SheetTable>) {
        val before = sheets
        val after = transform(before)
        if (after == before) return
        history.record(before)
        sheets = after
        recalculate()
        dirty = true
        status = null
    }

    override fun undo() {
        sheets = history.undo(sheets) ?: return
        selectedSheet = selectedSheet.coerceIn(0, sheets.lastIndex)
        recalculate()
        syncFormula()
        dirty = true
    }

    override fun redo() {
        sheets = history.redo(sheets) ?: return
        selectedSheet = selectedSheet.coerceIn(0, sheets.lastIndex)
        recalculate()
        syncFormula()
        dirty = true
    }

    private fun rawAt(row: Int, col: Int): String = sheet.rows.getOrNull(row)?.getOrNull(col).orEmpty()

    private fun syncFormula() {
        formulaText = rawAt(selectedRow, selectedCol)
    }

    /** Selects a cell, first saving whatever was typed into the formula bar for the old one. */
    fun select(row: Int, col: Int) {
        commitFormula()
        editingInPlace = false
        val target = CellRef(row.coerceAtLeast(0), col.coerceAtLeast(0))
        active = target
        selection = CellRange.single(target)
        syncFormula()
    }

    fun selectRange(anchor: CellRef, end: CellRef) {
        commitFormula()
        editingInPlace = false
        val safeAnchor = CellRef(anchor.row.coerceAtLeast(0), anchor.col.coerceAtLeast(0))
        val safeEnd = CellRef(end.row.coerceAtLeast(0), end.col.coerceAtLeast(0))
        active = safeAnchor
        selection = CellRange.of(safeAnchor, safeEnd)
        syncFormula()
    }

    fun extendSelection(end: CellRef) {
        val safeEnd = CellRef(end.row.coerceAtLeast(0), end.col.coerceAtLeast(0))
        selection = CellRange.of(active, safeEnd)
    }

    fun moveActive(dRow: Int, dCol: Int, extend: Boolean = false) {
        if (extend) {
            val cur = selection.normalized()
            val endRow = if (active.row == cur.top) cur.bottom else cur.top
            val endCol = if (active.col == cur.left) cur.right else cur.left
            extendSelection(CellRef((endRow + dRow).coerceAtLeast(0), (endCol + dCol).coerceAtLeast(0)))
        } else {
            select((active.row + dRow).coerceAtLeast(0), (active.col + dCol).coerceAtLeast(0))
        }
    }

    fun startEditing(initialText: String? = null) {
        if (initialText != null) {
            formulaText = initialText
        }
        editingInPlace = true
    }

    fun cancelEditing() {
        editingInPlace = false
        syncFormula()
    }

    fun commitEditing(moveRowDelta: Int = 0, moveColDelta: Int = 0) {
        commitFormula()
        editingInPlace = false
        if (moveRowDelta != 0 || moveColDelta != 0) {
            select((active.row + moveRowDelta).coerceAtLeast(0), (active.col + moveColDelta).coerceAtLeast(0))
        }
    }

    fun selectSheet(index: Int) {
        commitFormula()
        editingInPlace = false
        selectedSheet = index.coerceIn(0, sheets.lastIndex)
        active = CellRef(0, 0)
        selection = CellRange(0, 0, 0, 0)
        recalculate()
        syncFormula()
    }

    fun insertPointRef(refText: String) {
        if (!formulaText.startsWith("=")) return
        val last = formulaText.lastOrNull()
        val needsComma = last != null && (last.isLetterOrDigit() || last == ')' || last == '$')
        formulaText = if (needsComma) "$formulaText,$refText" else "$formulaText$refText"
    }

    fun fillSelectionTo(end: CellRef) {
        val norm = selection.normalized()
        val targetRow = end.row.coerceAtLeast(norm.bottom)
        val targetCol = end.col.coerceAtLeast(norm.right)
        val vertical = (targetRow - norm.bottom) >= (targetCol - norm.right)
        if (vertical && targetRow > norm.bottom) {
            val count = targetRow - norm.bottom
            mutate { all ->
                val table = all.getOrNull(selectedSheet) ?: return@mutate all
                val rows = table.rows.map { it.toMutableList() }.toMutableList()
                while (rows.size <= targetRow) rows.add(mutableListOf())
                for (c in norm.left..norm.right) {
                    val seed = (norm.top..norm.bottom).map { r -> rows[r].getOrNull(c).orEmpty() }
                    val filled = fillSeriesValues(seed, count, vertical = true)
                    filled.forEachIndexed { idx, v ->
                        val r = norm.bottom + 1 + idx
                        while (rows[r].size <= c) rows[r].add("")
                        rows[r][c] = v
                    }
                }
                all.toMutableList().apply { set(selectedSheet, table.copy(rows = rows.map { it.toList() })) }
            }
            selection = CellRange(norm.top, norm.left, targetRow, norm.right)
        } else if (!vertical && targetCol > norm.right) {
            val count = targetCol - norm.right
            mutate { all ->
                val table = all.getOrNull(selectedSheet) ?: return@mutate all
                val rows = table.rows.map { it.toMutableList() }.toMutableList()
                for (r in norm.top..norm.bottom) {
                    while (rows.size <= r) rows.add(mutableListOf())
                    val seed = (norm.left..norm.right).map { c -> rows[r].getOrNull(c).orEmpty() }
                    val filled = fillSeriesValues(seed, count, vertical = false)
                    while (rows[r].size <= targetCol) rows[r].add("")
                    filled.forEachIndexed { idx, v -> rows[r][norm.right + 1 + idx] = v }
                }
                all.toMutableList().apply { set(selectedSheet, table.copy(rows = rows.map { it.toList() })) }
            }
            selection = CellRange(norm.top, norm.left, norm.bottom, targetCol)
        }
        syncFormula()
    }

    /** Writes the formula bar into the selected cell, if it changed. */
    fun commitFormula() {
        if (formulaText == rawAt(selectedRow, selectedCol)) return
        setCell(selectedRow, selectedCol, formulaText)
    }

    private fun setCell(row: Int, col: Int, value: String) = mutate { all ->
        val table = all.getOrNull(selectedSheet) ?: return@mutate all
        val rows = table.rows.map { it.toMutableList() }.toMutableList()
        while (rows.size <= row) rows.add(mutableListOf())
        val target = rows[row]
        while (target.size <= col) target.add("")
        target[col] = value
        all.toMutableList().apply { set(selectedSheet, table.copy(rows = rows.map { it.toList() })) }
    }

    fun addRow() = insertRowBelow()

    fun insertRowAbove() = insertRowAt(selectedRow)

    fun insertRowBelow() = insertRowAt((selectedRow + 1).coerceAtMost(sheet.rows.size))

    private fun insertRowAt(at: Int) {
        commitFormula()
        mutate { all ->
            val table = all.getOrNull(selectedSheet) ?: return@mutate all
            rewriteWorkbook(all, RefEdit.InsertRows(table.name, at), skipIndex = selectedSheet).toMutableList().apply { set(selectedSheet, insertRowInTable(table, at)) }
        }
        syncFormula()
    }

    fun deleteSelectedRow() {
        commitFormula()
        mutate { all ->
            val table = all.getOrNull(selectedSheet) ?: return@mutate all
            rewriteWorkbook(all, RefEdit.DeleteRows(table.name, selectedRow), skipIndex = selectedSheet).toMutableList().apply { set(selectedSheet, deleteRowInTable(table, selectedRow)) }
        }
        val maxRow = (sheet.rows.size - 1).coerceAtLeast(0)
        if (active.row > maxRow) {
            active = active.copy(row = maxRow)
            selection = CellRange.single(active)
        }
        syncFormula()
    }

    fun addColumn() {
        extraCols++
    }

    fun insertColLeft() = insertColAt(selectedCol)

    fun insertColRight() = insertColAt(selectedCol + 1)

    private fun insertColAt(at: Int) {
        commitFormula()
        mutate { all ->
            val table = all.getOrNull(selectedSheet) ?: return@mutate all
            rewriteWorkbook(all, RefEdit.InsertCols(table.name, at), skipIndex = selectedSheet).toMutableList().apply { set(selectedSheet, insertColInTable(table, at)) }
        }
        syncFormula()
    }

    fun deleteSelectedCol() {
        commitFormula()
        mutate { all ->
            val table = all.getOrNull(selectedSheet) ?: return@mutate all
            rewriteWorkbook(all, RefEdit.DeleteCols(table.name, selectedCol), skipIndex = selectedSheet).toMutableList().apply { set(selectedSheet, deleteColInTable(table, selectedCol)) }
        }
        syncFormula()
    }

    fun clearSelection() {
        commitFormula()
        mutate { all ->
            val table = all.getOrNull(selectedSheet) ?: return@mutate all
            all.toMutableList().apply { set(selectedSheet, clearRangeInTable(table, selection)) }
        }
        syncFormula()
    }

    fun copySelection(context: Context) {
        commitFormula()
        val tsv = formatRangeAsTsv(sheet.rows, selection)
        val html = formatRangeAsHtml(sheet.rows, selection)
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newHtmlText("Leaf Office", tsv, html))
        status = "Copied ${selection.rowCount}×${selection.colCount}"
    }

    fun cutSelection(context: Context) {
        copySelection(context)
        clearSelection()
    }

    fun pasteFromClipboard(context: Context) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val text = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString() ?: return
        pasteGrid(parseClipboardGrid(text))
    }

    fun pasteGrid(grid: List<List<String>>) {
        if (grid.isEmpty()) return
        commitFormula()
        mutate { all ->
            val table = all.getOrNull(selectedSheet) ?: return@mutate all
            all.toMutableList().apply { set(selectedSheet, applyPasteToTable(table, active, grid)) }
        }
        val endRow = (active.row + grid.size - 1).coerceAtLeast(active.row)
        val endCol = (active.col + (grid.maxOfOrNull { it.size } ?: 1) - 1).coerceAtLeast(active.col)
        selection = CellRange.of(active, CellRef(endRow, endCol))
        syncFormula()
    }

    fun setColumnWidth(col: Int, widthDp: Float) {
        val clamped = widthDp.coerceIn(48f, 360f)
        mutate { all ->
            val table = all.getOrNull(selectedSheet) ?: return@mutate all
            val nextWidths = table.colWidths.toMutableMap().apply { put(col, clamped) }
            all.toMutableList().apply { set(selectedSheet, table.copy(colWidths = nextWidths)) }
        }
    }

    val activeCellStyle: CellStyle get() = sheet.styles[active] ?: CellStyle()

    fun updateSelectionStyle(transform: (CellStyle) -> CellStyle) {
        val norm = selection.normalized()
        mutate { all ->
            val table = all.getOrNull(selectedSheet) ?: return@mutate all
            val next = table.styles.toMutableMap()
            for (r in norm.top..norm.bottom) {
                for (c in norm.left..norm.right) {
                    val ref = CellRef(r, c)
                    val updated = transform(next[ref] ?: CellStyle())
                    if (updated == CellStyle()) next.remove(ref) else next[ref] = updated
                }
            }
            all.toMutableList().apply { set(selectedSheet, table.copy(styles = next)) }
        }
    }

    fun toggleBold() = updateSelectionStyle { it.copy(bold = !activeCellStyle.bold) }
    fun toggleItalic() = updateSelectionStyle { it.copy(italic = !activeCellStyle.italic) }
    fun toggleUnderline() = updateSelectionStyle { it.copy(underline = !activeCellStyle.underline) }
    fun setAlignment(align: HAlign) = updateSelectionStyle { it.copy(hAlign = align) }
    fun toggleWrap() = updateSelectionStyle { it.copy(wrap = !activeCellStyle.wrap) }
    fun toggleBorders() = updateSelectionStyle { it.copy(border = !activeCellStyle.border) }
    fun setTextColor(argb: Long?) = updateSelectionStyle { it.copy(textColor = argb) }
    fun setFillColor(argb: Long?) = updateSelectionStyle { it.copy(fillColor = argb) }
    fun setNumFmt(fmt: NumFmt) = updateSelectionStyle { it.copy(numFmt = fmt) }
    fun adjustDecimals(delta: Int) = updateSelectionStyle {
        val cur = it.decimals ?: 2
        it.copy(decimals = (cur + delta).coerceIn(0, 6))
    }

    fun formatAsTable(styleIndex: Int, totalRow: Boolean = false) {
        val norm = selection.normalized()
        val preset = tableStylePresets[styleIndex.coerceIn(0, tableStylePresets.lastIndex)]
        mutate { all ->
            val table = all.getOrNull(selectedSheet) ?: return@mutate all
            val nextStyles = table.styles.toMutableMap()
            for (c in norm.left..norm.right) {
                val hRef = CellRef(norm.top, c)
                nextStyles[hRef] = (nextStyles[hRef] ?: CellStyle()).copy(
                    bold = true,
                    fillColor = preset.headerFill,
                    textColor = preset.headerText,
                    border = true,
                )
                for (r in (norm.top + 1)..norm.bottom) {
                    val ref = CellRef(r, c)
                    val band = (r - norm.top) % 2 == 1
                    nextStyles[ref] = (nextStyles[ref] ?: CellStyle()).copy(
                        fillColor = if (band) preset.bandFill else null,
                        border = true,
                    )
                }
            }
            val tbl = TableStyleRange(norm, styleIndex = styleIndex, headerRow = true, totalRow = totalRow)
            val nextTables = table.tables.filterNot { it.range == norm } + tbl
            all.toMutableList().apply { set(selectedSheet, table.copy(styles = nextStyles, tables = nextTables)) }
        }
        if (totalRow) {
            addTotalsRow()
        }
    }

    fun applyColumnFilter(tableRange: CellRange, col: Int, allowedValues: Set<String>?, predicate: ((Double) -> Boolean)? = null) {
        val norm = tableRange.normalized()
        mutate { all ->
            val table = all.getOrNull(selectedSheet) ?: return@mutate all
            val hidden = table.hiddenRows.toMutableSet()
            val lastDataRow = if (table.tables.any { it.range == norm && it.totalRow }) norm.bottom - 1 else norm.bottom
            for (r in (norm.top + 1)..lastDataRow) {
                val valStr = displayValue(r, col)
                val matchSet = allowedValues == null || valStr in allowedValues
                val matchNum = predicate == null || (valStr.toDoubleOrNull()?.let(predicate) == true)
                if (matchSet && matchNum) hidden.remove(r) else hidden.add(r)
            }
            all.toMutableList().apply { set(selectedSheet, table.copy(hiddenRows = hidden)) }
        }
    }

    /** Sets one cell value or formula as a single undoable step (used by AI edit proposals). */
    fun applyAiCellEdit(sheetIndex: Int, ref: CellRef, value: String) {
        mutate { all ->
            val table = all.getOrNull(sheetIndex) ?: return@mutate all
            val rows = table.rows.map { it.toMutableList() }.toMutableList()
            while (rows.size <= ref.row) rows.add(mutableListOf())
            while (rows[ref.row].size <= ref.col) rows[ref.row].add("")
            rows[ref.row][ref.col] = value
            all.toMutableList().apply { set(sheetIndex, table.copy(rows = rows)) }
        }
        if (sheetIndex == selectedSheet && ref == active) syncFormula()
    }

    fun clearAllFilters() {
        mutate { all ->
            val table = all.getOrNull(selectedSheet) ?: return@mutate all
            all.toMutableList().apply { set(selectedSheet, table.copy(hiddenRows = emptySet())) }
        }
    }

    fun addChart(type: ChartType) {
        val norm = selection.normalized()
        val anchor = CellRange(norm.top, norm.right + 1, norm.top + 8, norm.right + 5)
        val spec = ChartSpec(
            id = "chart_${System.currentTimeMillis()}",
            type = type,
            data = norm,
            title = "${type.name} Chart",
            seriesInColumns = true,
            anchor = anchor,
        )
        mutate { all ->
            val table = all.getOrNull(selectedSheet) ?: return@mutate all
            all.toMutableList().apply { set(selectedSheet, table.copy(charts = table.charts + spec)) }
        }
        chartPickerOpen = false
    }

    fun updateChart(spec: ChartSpec) {
        mutate { all ->
            val table = all.getOrNull(selectedSheet) ?: return@mutate all
            all.toMutableList().apply {
                set(selectedSheet, table.copy(charts = table.charts.map { if (it.id == spec.id) spec else it }))
            }
        }
    }

    fun deleteChart(id: String) {
        mutate { all ->
            val table = all.getOrNull(selectedSheet) ?: return@mutate all
            all.toMutableList().apply {
                set(selectedSheet, table.copy(charts = table.charts.filterNot { it.id == id }))
            }
        }
    }

    fun insertStatsFormula(fnName: String) {
        commitFormula()
        val norm = selection.normalized()
        val target = findStatsInsertTarget(sheet, norm)
        val formula = "=$fnName(${norm.toA1()})"
        setCell(target.row, target.col, formula)
        select(target.row, target.col)
    }

    fun addTotalsRow() {
        commitFormula()
        val norm = selection.normalized()
        val targetRow = norm.bottom + 1
        mutate { all ->
            val table = all.getOrNull(selectedSheet) ?: return@mutate all
            val rows = table.rows.map { it.toMutableList() }.toMutableList()
            while (rows.size <= targetRow) rows.add(mutableListOf())
            for (c in norm.left..norm.right) {
                while (rows[targetRow].size <= c) rows[targetRow].add("")
                val colRange = CellRange(norm.top, c, norm.bottom, c).toA1()
                rows[targetRow][c] = "=SUM($colRange)"
            }
            all.toMutableList().apply { set(selectedSheet, table.copy(rows = rows.map { it.toList() })) }
        }
        selectRange(CellRef(targetRow, norm.left), CellRef(targetRow, norm.right))
    }

    fun removeDuplicates() {
        commitFormula()
        mutate { all ->
            val table = all.getOrNull(selectedSheet) ?: return@mutate all
            all.toMutableList().apply { set(selectedSheet, removeDuplicateRowsInTable(table, selection)) }
        }
        syncFormula()
    }

    fun sortColumn(ascending: Boolean) {
        commitFormula()
        mutate { all ->
            val table = all.getOrNull(selectedSheet) ?: return@mutate all
            if (table.rows.size <= 2) return@mutate all
            val col = selectedCol
            val header = table.rows.first()
            val keyed = table.rows.drop(1).map { row ->
                val v = FormulaEngine.evaluate(row.getOrNull(col).orEmpty(), table.rows)
                Triple(row, v.toDoubleOrNull(), v)
            }
            val sorted = keyed.sortedWith { a, b ->
                val cmp = when {
                    a.third.isEmpty() && b.third.isEmpty() -> 0
                    a.third.isEmpty() -> return@sortedWith 1 // blanks always last
                    b.third.isEmpty() -> return@sortedWith -1
                    a.second != null && b.second != null -> a.second!!.compareTo(b.second!!)
                    else -> a.third.compareTo(b.third, ignoreCase = true)
                }
                if (ascending) cmp else -cmp
            }.map { it.first }
            all.toMutableList().apply { set(selectedSheet, table.copy(rows = listOf(header) + sorted)) }
        }
        syncFormula()
    }

    fun addSheet() {
        commitFormula()
        mutate { all -> all + SheetTable("Sheet${all.size + 1}", emptyList()) }
        selectSheet(sheets.lastIndex)
    }

    fun renameSheet(index: Int, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty() || index !in sheets.indices) return
        mutate { all ->
            all.toMutableList().apply { set(index, all[index].copy(name = trimmed)) }
        }
    }

    fun deleteSheet(index: Int) {
        if (sheets.size <= 1 || index !in sheets.indices) return
        commitFormula()
        mutate { all -> all.filterIndexed { i, _ -> i != index } }
        selectSheet(selectedSheet.coerceIn(0, sheets.lastIndex))
    }

    fun jumpToAddress(addr: String): Boolean {
        val range = parseRange(addr)
        if (range != null) {
            val n = range.normalized()
            selectRange(CellRef(n.top, n.left), CellRef(n.bottom, n.right))
            return true
        }
        val ref = parseA1(addr) ?: return false
        select(ref.row, ref.col)
        return true
    }

    fun toggleFreezeAtSelection() {
        mutate { all ->
            val table = all.getOrNull(selectedSheet) ?: return@mutate all
            val nextRows = if (table.frozenRows > 0 || table.frozenCols > 0) 0 else active.row
            val nextCols = if (table.frozenRows > 0 || table.frozenCols > 0) 0 else active.col
            all.toMutableList().apply { set(selectedSheet, table.copy(frozenRows = nextRows, frozenCols = nextCols)) }
        }
    }

    override fun saveBytes(): ByteArray {
        commitFormula()
        return if (isCsv) SheetWriter.toCsvBytes(sheet, delimiter) else SheetWriter.toXlsxBytes(sheets, passthrough)
    }

    override val copyMime: String get() = if (isCsv) "text/csv" else XLSX_MIME

    override fun copyName(): String =
        if (isCsv) doc.name.ifBlank { "Sheet.csv" } else "${baseName()}.xlsx"

    override suspend fun export(context: Context, uri: Uri, purpose: FilePurpose): Boolean = when (purpose) {
        FilePurpose.ExportCsv -> {
            commitFormula()
            val table = sheet
            val values = table.copy(rows = table.rows.map { row -> row.map { FormulaEngine.evaluate(it, table.rows) } })
            writeBytes(context, uri, SheetWriter.toCsvBytes(values))
        }
        FilePurpose.ExportPdf -> {
            commitFormula()
            exportSheetToPdf(context, sheet, evaluatedCache, selection, pdfOptions, uri)
        }
        else -> false
    }
}
