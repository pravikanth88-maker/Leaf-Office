package org.leafoffice.feature.workspace.sheet

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Functions
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.SaveAs
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.leafoffice.core.designsystem.theme.LeafSpacing
import org.leafoffice.feature.workspace.DocWindow
import org.leafoffice.feature.workspace.WorkspaceUi

private sealed interface SheetLoadState {
    data object Loading : SheetLoadState
    data class Loaded(val sheets: List<SheetTable>, val isCsv: Boolean) : SheetLoadState
    data class Error(val message: String) : SheetLoadState
}

private val quickFormulas = listOf(
    "SUM" to "=SUM(A1:A10)",
    "AVERAGE" to "=AVERAGE(A1:A10)",
    "MIN / MAX" to "=MAX(A1:A10)",
    "COUNTIF" to "=COUNTIF(A1:A10, \">0\")",
    "SUMIF" to "=SUMIF(A1:A10, \">0\", B1:B10)",
    "IF" to "=IF(A1>0, \"Yes\", \"No\")",
    "ROUND" to "=ROUND(A1, 2)",
    "CONCAT" to "=CONCAT(A1, \" \", B1)",
)

@Composable
internal fun SheetViewer(
    window: DocWindow,
    ui: WorkspaceUi,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var loadState by remember(window.doc.uri) { mutableStateOf<SheetLoadState>(SheetLoadState.Loading) }
    var selectedSheet by remember(window.doc.uri) { mutableIntStateOf(0) }
    var selectedRow by remember(window.doc.uri) { mutableIntStateOf(0) }
    var selectedCol by remember(window.doc.uri) { mutableIntStateOf(0) }
    var extraCols by remember(window.doc.uri) { mutableIntStateOf(0) }
    var formulaText by remember(window.doc.uri) { mutableStateOf("") }
    var dirty by remember(window.doc.uri) { mutableStateOf(false) }
    var statusMessage by remember(window.doc.uri) { mutableStateOf<String?>(null) }
    var fxMenuOpen by remember { mutableStateOf(false) }
    var moreMenuOpen by remember { mutableStateOf(false) }
    val undoStack = remember(window.doc.uri) { mutableStateListOf<List<SheetTable>>() }
    val redoStack = remember(window.doc.uri) { mutableStateListOf<List<SheetTable>>() }

    LaunchedEffect(window.doc.uri) {
        loadState = SheetLoadState.Loading
        val loaded = loadWorkbook(context, window.doc.uri, window.doc.name, window.doc.detail)
        loadState = loaded
        selectedSheet = 0
        selectedRow = 0
        selectedCol = 0
        extraCols = 0
        dirty = false
        statusMessage = null
        undoStack.clear()
        redoStack.clear()
        if (loaded is SheetLoadState.Loaded) {
            formulaText = loaded.sheets.firstOrNull()?.rows?.getOrNull(0)?.getOrNull(0).orEmpty()
        }
    }

    val saveAsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
    ) { targetUri ->
        val loaded = loadState as? SheetLoadState.Loaded ?: return@rememberLauncherForActivityResult
        if (targetUri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val isCsvTarget = targetUri.toString().endsWith(".csv", ignoreCase = true)
            val bytes = if (isCsvTarget) {
                SheetWriter.toCsvBytes(loaded.sheets.getOrNull(selectedSheet) ?: SheetTable("Sheet1", emptyList()))
            } else {
                SheetWriter.toXlsxBytes(loaded.sheets)
            }
            val ok = writeBytesToUri(context, targetUri, bytes)
            if (ok) {
                dirty = false
                statusMessage = "Saved copy"
            } else {
                statusMessage = "Could not write file"
            }
        }
    }

    fun applyMutation(transform: (List<SheetTable>) -> List<SheetTable>) {
        val loaded = loadState as? SheetLoadState.Loaded ?: return
        undoStack.add(loaded.sheets)
        if (undoStack.size > 40) undoStack.removeAt(0)
        redoStack.clear()
        loadState = loaded.copy(sheets = transform(loaded.sheets))
        dirty = true
        statusMessage = null
    }

    fun undo() {
        val loaded = loadState as? SheetLoadState.Loaded ?: return
        val prev = undoStack.removeLastOrNull() ?: return
        redoStack.add(loaded.sheets)
        loadState = loaded.copy(sheets = prev)
        formulaText = prev.getOrNull(selectedSheet)?.rows?.getOrNull(selectedRow)?.getOrNull(selectedCol).orEmpty()
        dirty = true
    }

    fun redo() {
        val loaded = loadState as? SheetLoadState.Loaded ?: return
        val next = redoStack.removeLastOrNull() ?: return
        undoStack.add(loaded.sheets)
        loadState = loaded.copy(sheets = next)
        formulaText = next.getOrNull(selectedSheet)?.rows?.getOrNull(selectedRow)?.getOrNull(selectedCol).orEmpty()
        dirty = true
    }

    fun updateCell(row: Int, col: Int, value: String) = applyMutation { sheets ->
        val table = sheets.getOrNull(selectedSheet) ?: return@applyMutation sheets
        val mutableRows = table.rows.map { it.toMutableList() }.toMutableList()
        while (mutableRows.size <= row) mutableRows.add(mutableListOf())
        val targetRow = mutableRows[row]
        while (targetRow.size <= col) targetRow.add("")
        targetRow[col] = value
        val updatedTable = table.copy(rows = mutableRows.map { it.toList() })
        sheets.toMutableList().apply { set(selectedSheet, updatedTable) }
    }

    fun addRow() = applyMutation { sheets ->
        val table = sheets.getOrNull(selectedSheet) ?: return@applyMutation sheets
        val updated = table.copy(rows = table.rows + listOf(emptyList()))
        sheets.toMutableList().apply { set(selectedSheet, updated) }
    }

    fun sortColumn(ascending: Boolean) = applyMutation { sheets ->
        val table = sheets.getOrNull(selectedSheet) ?: return@applyMutation sheets
        if (table.rows.size <= 1) return@applyMutation sheets
        val header = table.rows.first()
        val body = table.rows.drop(1).sortedWith { a, b ->
            val av = FormulaEngine.evaluate(a.getOrNull(selectedCol).orEmpty(), table.rows)
            val bv = FormulaEngine.evaluate(b.getOrNull(selectedCol).orEmpty(), table.rows)
            val an = av.toDoubleOrNull()
            val bn = bv.toDoubleOrNull()
            val cmp = if (an != null && bn != null) an.compareTo(bn) else av.compareTo(bv, ignoreCase = true)
            if (ascending) cmp else -cmp
        }
        val updated = table.copy(rows = listOf(header) + body)
        sheets.toMutableList().apply { set(selectedSheet, updated) }
    }

    fun addSheet() = applyMutation { sheets ->
        val nextIdx = sheets.size + 1
        sheets + SheetTable("Sheet $nextIdx", emptyList())
    }

    val transform = rememberTransformableState { _, zoomChange, _, _ ->
        ui.setZoom(window.id, ui.zoomOf(window.id) * zoomChange)
    }
    val zoom = ui.zoomOf(window.id)
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val cellBg = if (dark) Color(0xFF171C19) else Color.White
    val altBg = if (dark) Color(0xFF1D2420) else Color(0xFFF6FAF7)
    val headerBg = MaterialTheme.colorScheme.surfaceContainerHigh
    val gridLine = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
    val activeCellBorder = MaterialTheme.colorScheme.primary

    Box(
        modifier
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .transformable(transform),
    ) {
        when (val s = loadState) {
            SheetLoadState.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            is SheetLoadState.Error -> Text(
                s.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.align(Alignment.Center).padding(LeafSpacing.xl),
            )
            is SheetLoadState.Loaded -> {
                val sheet = s.sheets.getOrNull(selectedSheet) ?: SheetTable("Sheet 1", emptyList())
                val rowCount = sheet.rows.size.coerceAtLeast(14)
                val colCount = (sheet.columnCount + extraCols).coerceAtLeast(6)
                val cellW = (112f * zoom).dp
                val rowNumW = (46f * zoom).dp
                val rowH = (34f * zoom).dp
                val hScroll = rememberScrollState()

                // Live Excel-style column summary
                val colStats = remember(sheet.rows, selectedCol) {
                    val nums = sheet.rows.mapNotNull { row ->
                        val raw = row.getOrNull(selectedCol).orEmpty()
                        if (raw.isBlank()) null else FormulaEngine.evaluate(raw, sheet.rows).toDoubleOrNull()
                    }
                    if (nums.isEmpty()) null else Triple(nums.sum(), nums.average(), nums.size)
                }

                Column(Modifier.fillMaxSize()) {
                    // Formula / cell editor bar
                    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, tonalElevation = 2.dp) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = LeafSpacing.s, vertical = LeafSpacing.xs),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                            ) {
                                Text(
                                    "${SheetWriter.columnLabel(selectedCol)}${selectedRow + 1}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = LeafSpacing.s, vertical = 4.dp),
                                )
                            }
                            Box {
                                IconButton(onClick = { fxMenuOpen = true }, modifier = Modifier.size(34.dp)) {
                                    Icon(Icons.Rounded.Functions, contentDescription = "Insert formula", tint = MaterialTheme.colorScheme.primary)
                                }
                                DropdownMenu(expanded = fxMenuOpen, onDismissRequest = { fxMenuOpen = false }) {
                                    quickFormulas.forEach { (label, template) ->
                                        DropdownMenuItem(
                                            text = { Text("$label  ($template)") },
                                            onClick = {
                                                fxMenuOpen = false
                                                formulaText = template
                                            },
                                        )
                                    }
                                }
                            }
                            BasicTextField(
                                value = formulaText,
                                onValueChange = { formulaText = it },
                                singleLine = true,
                                textStyle = TextStyle(
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 14.sp,
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                decorationBox = { inner ->
                                    Box(
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(MaterialTheme.colorScheme.surface)
                                            .border(1.dp, gridLine, RoundedCornerShape(8.dp))
                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                    ) {
                                        if (formulaText.isEmpty()) {
                                            Text(
                                                "Value or =SUM(A1:A5)",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                            )
                                        }
                                        inner()
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = { updateCell(selectedRow, selectedCol, formulaText) },
                                modifier = Modifier.size(34.dp),
                            ) {
                                Icon(Icons.Rounded.Check, contentDescription = "Apply cell", tint = MaterialTheme.colorScheme.primary)
                            }
                            IconButton(
                                onClick = ::undo,
                                enabled = undoStack.isNotEmpty(),
                                modifier = Modifier.size(34.dp),
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.Undo, contentDescription = "Undo")
                            }
                            IconButton(
                                onClick = ::redo,
                                enabled = redoStack.isNotEmpty(),
                                modifier = Modifier.size(34.dp),
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.Redo, contentDescription = "Redo")
                            }
                            IconButton(
                                onClick = {
                                    scope.launch {
                                        val bytes = if (s.isCsv) {
                                            SheetWriter.toCsvBytes(sheet)
                                        } else {
                                            SheetWriter.toXlsxBytes(s.sheets)
                                        }
                                        val ok = writeBytesToUri(context, Uri.parse(window.doc.uri), bytes)
                                        if (ok) {
                                            dirty = false
                                            statusMessage = "Saved"
                                        } else {
                                            val fallbackName = window.doc.name.substringBeforeLast('.') + ".xlsx"
                                            saveAsLauncher.launch(fallbackName)
                                        }
                                    }
                                },
                                modifier = Modifier.size(34.dp),
                            ) {
                                Icon(
                                    Icons.Rounded.Save,
                                    contentDescription = "Save spreadsheet",
                                    tint = if (dirty) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Box {
                                IconButton(onClick = { moreMenuOpen = true }, modifier = Modifier.size(34.dp)) {
                                    Icon(Icons.Rounded.MoreVert, contentDescription = "More sheet actions")
                                }
                                DropdownMenu(expanded = moreMenuOpen, onDismissRequest = { moreMenuOpen = false }) {
                                    DropdownMenuItem(
                                        text = { Text("Add row") },
                                        onClick = {
                                            moreMenuOpen = false
                                            addRow()
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Add column") },
                                        onClick = {
                                            moreMenuOpen = false
                                            extraCols++
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Sort column A → Z") },
                                        onClick = {
                                            moreMenuOpen = false
                                            sortColumn(ascending = true)
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Sort column Z → A") },
                                        onClick = {
                                            moreMenuOpen = false
                                            sortColumn(ascending = false)
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Save As (.xlsx / .csv)") },
                                        leadingIcon = { Icon(Icons.Rounded.SaveAs, contentDescription = null) },
                                        onClick = {
                                            moreMenuOpen = false
                                            val fallbackName = window.doc.name.substringBeforeLast('.') + if (s.isCsv) ".csv" else ".xlsx"
                                            saveAsLauncher.launch(fallbackName)
                                        },
                                    )
                                }
                            }
                            if (statusMessage != null) {
                                Text(
                                    statusMessage!!,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(start = 4.dp),
                                )
                            }
                        }
                    }
                    HorizontalDivider(color = gridLine)

                    // Sticky column headers (A, B, C...)
                    Row(Modifier.fillMaxWidth().background(headerBg)) {
                        Box(Modifier.width(rowNumW).height(rowH).border(0.5.dp, gridLine))
                        Row(Modifier.horizontalScroll(hScroll)) {
                            repeat(colCount) { col ->
                                Box(
                                    Modifier
                                        .width(cellW)
                                        .height(rowH)
                                        .background(if (col == selectedCol) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f) else headerBg)
                                        .border(0.5.dp, gridLine),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        SheetWriter.columnLabel(col),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = gridLine)

                    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                        items(rowCount) { rowIndex ->
                            val row = sheet.rows.getOrNull(rowIndex).orEmpty()
                            val bg = if (rowIndex % 2 == 1) altBg else cellBg
                            Row(Modifier.fillMaxWidth()) {
                                Box(
                                    Modifier
                                        .width(rowNumW)
                                        .height(rowH)
                                        .background(if (rowIndex == selectedRow) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f) else headerBg)
                                        .border(0.5.dp, gridLine),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        "${rowIndex + 1}",
                                        fontSize = (11.5f * zoom).sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Row(Modifier.horizontalScroll(hScroll)) {
                                    repeat(colCount) { col ->
                                        val raw = row.getOrNull(col).orEmpty()
                                        val display = remember(raw, sheet.rows) { FormulaEngine.evaluate(raw, sheet.rows) }
                                        val numeric = display.toDoubleOrNull() != null
                                        val isSelected = rowIndex == selectedRow && col == selectedCol
                                        Box(
                                            Modifier
                                                .width(cellW)
                                                .height(rowH)
                                                .background(if (isSelected) activeCellBorder.copy(alpha = 0.12f) else bg)
                                                .border(
                                                    width = if (isSelected) 1.5.dp else 0.5.dp,
                                                    color = if (isSelected) activeCellBorder else gridLine,
                                                )
                                                .clickable {
                                                    selectedRow = rowIndex
                                                    selectedCol = col
                                                    formulaText = raw
                                                }
                                                .padding(horizontal = 8.dp),
                                            contentAlignment = if (numeric) Alignment.CenterEnd else Alignment.CenterStart,
                                        ) {
                                            Text(
                                                display,
                                                fontSize = (13f * zoom).sp,
                                                textAlign = if (numeric) TextAlign.End else TextAlign.Start,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Bottom bar: sheet tabs + Add Sheet + live Excel Sum/Avg/Count summary
                    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, tonalElevation = 2.dp) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = LeafSpacing.m, vertical = LeafSpacing.xs),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LazyRow(
                                Modifier.weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(LeafSpacing.xs),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                itemsIndexed(s.sheets) { index, tab ->
                                    val active = index == selectedSheet
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable {
                                                selectedSheet = index
                                                selectedRow = 0
                                                selectedCol = 0
                                                formulaText = tab.rows.getOrNull(0)?.getOrNull(0).orEmpty()
                                            },
                                    ) {
                                        Text(
                                            tab.name,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = LeafSpacing.m, vertical = LeafSpacing.xs),
                                        )
                                    }
                                }
                                if (!s.isCsv) {
                                    item {
                                        IconButton(onClick = ::addSheet, modifier = Modifier.size(28.dp)) {
                                            Icon(Icons.Rounded.Add, contentDescription = "Add sheet", modifier = Modifier.size(16.dp))
                                        }
                                    }
                                }
                            }
                            if (colStats != null) {
                                val (sum, avg, count) = colStats
                                val sumStr = if (sum % 1.0 == 0.0) sum.toLong().toString() else String.format("%.2f", sum)
                                val avgStr = if (avg % 1.0 == 0.0) avg.toLong().toString() else String.format("%.2f", avg)
                                Text(
                                    "Col ${SheetWriter.columnLabel(selectedCol)} · Sum: $sumStr · Avg: $avgStr · Count: $count",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private suspend fun writeBytesToUri(context: Context, uri: Uri, bytes: ByteArray): Boolean =
    withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) } ?: return@withContext false
            true
        }.getOrDefault(false)
    }

private suspend fun loadWorkbook(
    context: Context,
    uriString: String,
    fileName: String,
    detail: String,
): SheetLoadState = withContext(Dispatchers.IO) {
    runCatching {
        val uri = Uri.parse(uriString)
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: return@withContext SheetLoadState.Error("Could not open this spreadsheet.")

        val lower = fileName.lowercase()
        val isCsv = lower.endsWith(".csv") || lower.endsWith(".tsv") || detail.contains("Comma-separated", ignoreCase = true)
        val sheets = if (isCsv) {
            SheetParser.parseCsv(bytes, fileName.substringBeforeLast('.'))
        } else {
            val parsed = SheetParser.parseZipSpreadsheet(bytes)
            if (parsed.isEmpty()) {
                return@withContext SheetLoadState.Error(
                    "Legacy binary .xls is not supported yet; .xlsx, .ods, and .csv are supported.",
                )
            }
            parsed
        }
        SheetLoadState.Loaded(sheets, isCsv)
    }.getOrElse {
        SheetLoadState.Error(it.message ?: "Failed to read spreadsheet.")
    }
}
