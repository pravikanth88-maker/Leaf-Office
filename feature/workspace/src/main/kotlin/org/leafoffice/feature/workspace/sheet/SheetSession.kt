package org.leafoffice.feature.workspace.sheet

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
    var keepsOriginal by mutableStateOf(false)
        private set

    var selectedSheet by mutableIntStateOf(0)
    var selectedRow by mutableIntStateOf(0)
    var selectedCol by mutableIntStateOf(0)
    var extraCols by mutableIntStateOf(0)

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
                    Triple(wb.sheets, wb.lossless && lower.endsWith(".xlsx"), ',')
                }
            }
        }
        val (parsed, safeToOverwrite, delim) = result.getOrElse { e ->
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
        saveTarget = if (keepsOriginal) null else Uri.parse(doc.uri)
        formulaText = parsed.first().rows.firstOrNull()?.firstOrNull().orEmpty()
        load = Load.Ready
    }

    private fun mutate(transform: (List<SheetTable>) -> List<SheetTable>) {
        val before = sheets
        val after = transform(before)
        if (after == before) return
        history.record(before)
        sheets = after
        dirty = true
        status = null
    }

    override fun undo() {
        sheets = history.undo(sheets) ?: return
        selectedSheet = selectedSheet.coerceIn(0, sheets.lastIndex)
        syncFormula()
        dirty = true
    }

    override fun redo() {
        sheets = history.redo(sheets) ?: return
        selectedSheet = selectedSheet.coerceIn(0, sheets.lastIndex)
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
        selectedRow = row
        selectedCol = col
        syncFormula()
    }

    fun selectSheet(index: Int) {
        commitFormula()
        selectedSheet = index.coerceIn(0, sheets.lastIndex)
        selectedRow = 0
        selectedCol = 0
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

    fun addRow() = mutate { all ->
        val table = all.getOrNull(selectedSheet) ?: return@mutate all
        val at = (selectedRow + 1).coerceAtMost(table.rows.size)
        val rows = table.rows.toMutableList().apply { add(at, emptyList()) }
        all.toMutableList().apply { set(selectedSheet, table.copy(rows = rows)) }
    }

    fun addColumn() {
        extraCols++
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

    override fun saveBytes(): ByteArray {
        commitFormula()
        return if (isCsv) SheetWriter.toCsvBytes(sheet, delimiter) else SheetWriter.toXlsxBytes(sheets)
    }

    override val copyMime: String get() = if (isCsv) "text/csv" else XLSX_MIME

    override fun copyName(): String =
        if (isCsv) doc.name.ifBlank { "Sheet.csv" } else "${baseName()}.xlsx"

    override suspend fun export(context: Context, uri: Uri, purpose: FilePurpose): Boolean {
        if (purpose != FilePurpose.ExportCsv) return false
        commitFormula()
        // Values, not formulas: a CSV has nowhere to keep them.
        val table = sheet
        val values = table.copy(rows = table.rows.map { row -> row.map { FormulaEngine.evaluate(it, table.rows) } })
        return writeBytes(context, uri, SheetWriter.toCsvBytes(values))
    }
}
