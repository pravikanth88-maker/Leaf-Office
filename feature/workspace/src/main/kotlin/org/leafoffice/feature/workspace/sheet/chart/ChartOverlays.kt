package org.leafoffice.feature.workspace.sheet.chart

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import org.leafoffice.core.designsystem.theme.LeafSpacing
import org.leafoffice.feature.workspace.sheet.CellRange
import org.leafoffice.feature.workspace.sheet.ChartSpec
import org.leafoffice.feature.workspace.sheet.ChartType
import org.leafoffice.feature.workspace.sheet.ColumnOffsets
import org.leafoffice.feature.workspace.sheet.SheetSession
import kotlin.math.max
import kotlin.math.roundToInt

@Composable
internal fun ChartOverlayLayer(
    session: SheetSession,
    colOffsets: ColumnOffsets,
    rowNumWidthPx: Float,
    colHeaderHeightPx: Float,
    rowHeightPx: Float,
    scrollX: Float,
    scrollY: Float,
) {
    val charts = session.sheet.charts
    if (charts.isEmpty()) return
    val density = LocalDensity.current
    var editingChart by remember { mutableStateOf<ChartSpec?>(null) }

    charts.forEach { spec ->
        val anchor = spec.anchor.normalized()
        val data = remember(spec, session.sheet.rows, session.evaluatedCache) {
            extractChartData(spec, session.sheet, session.evaluatedCache)
        }
        val baseX = rowNumWidthPx + colOffsets.leftPx(anchor.left) - scrollX
        val baseY = colHeaderHeightPx + anchor.top * rowHeightPx - scrollY
        val baseW = max(180f, colOffsets.leftPx(anchor.right.coerceAtMost(colOffsets.colCount - 1)) + colOffsets.widthPx(anchor.right.coerceAtMost(colOffsets.colCount - 1)) - colOffsets.leftPx(anchor.left))
        val baseH = max(140f, anchor.rowCount * rowHeightPx)

        var dragX by remember(spec.id, anchor) { mutableFloatStateOf(0f) }
        var dragY by remember(spec.id, anchor) { mutableFloatStateOf(0f) }
        var resizeW by remember(spec.id, anchor) { mutableFloatStateOf(0f) }
        var resizeH by remember(spec.id, anchor) { mutableFloatStateOf(0f) }

        val wDp = with(density) { (baseW + resizeW).coerceAtLeast(160f).toDp() }
        val hDp = with(density) { (baseH + resizeH).coerceAtLeast(120f).toDp() }

        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 4.dp,
            shadowElevation = 6.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .offset { IntOffset((baseX + dragX).roundToInt(), (baseY + dragY).roundToInt()) }
                .size(wDp, hDp)
                .pointerInput(spec.id, anchor) {
                    detectDragGestures(
                        onDrag = { change, dragAmount ->
                            change.consume()
                            dragX += dragAmount.x
                            dragY += dragAmount.y
                        },
                        onDragEnd = {
                            val dCols = (dragX / max(40f, colOffsets.widthPx(anchor.left))).roundToInt()
                            val dRows = (dragY / max(20f, rowHeightPx)).roundToInt()
                            dragX = 0f
                            dragY = 0f
                            if (dCols != 0 || dRows != 0) {
                                val nextLeft = (anchor.left + dCols).coerceAtLeast(0)
                                val nextTop = (anchor.top + dRows).coerceAtLeast(0)
                                session.updateChart(
                                    spec.copy(
                                        anchor = CellRange(
                                            nextTop,
                                            nextLeft,
                                            nextTop + anchor.rowCount - 1,
                                            nextLeft + anchor.colCount - 1,
                                        ),
                                    ),
                                )
                            }
                        },
                    )
                },
        ) {
            Box(Modifier.fillMaxSize()) {
                ChartView(
                    spec = spec,
                    data = data,
                    modifier = Modifier.fillMaxSize().padding(bottom = 14.dp),
                )
                IconButton(
                    onClick = { editingChart = spec },
                    modifier = Modifier.align(Alignment.TopEnd).size(28.dp),
                ) {
                    Icon(Icons.Rounded.Edit, contentDescription = "Edit chart", modifier = Modifier.size(16.dp))
                }
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .size(24.dp)
                        .pointerInput(spec.id, anchor) {
                            detectDragGestures(
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    resizeW += dragAmount.x
                                    resizeH += dragAmount.y
                                },
                                onDragEnd = {
                                    val dCols = (resizeW / 80f).roundToInt()
                                    val dRows = (resizeH / max(20f, rowHeightPx)).roundToInt()
                                    resizeW = 0f
                                    resizeH = 0f
                                    if (dCols != 0 || dRows != 0) {
                                        session.updateChart(
                                            spec.copy(
                                                anchor = CellRange(
                                                    anchor.top,
                                                    anchor.left,
                                                    (anchor.bottom + dRows).coerceAtLeast(anchor.top + 3),
                                                    (anchor.right + dCols).coerceAtLeast(anchor.left + 2),
                                                ),
                                            ),
                                        )
                                    }
                                },
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.OpenInFull,
                        contentDescription = "Resize chart",
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    editingChart?.let { target ->
        ChartEditDialog(
            spec = target,
            session = session,
            onDismiss = { editingChart = null },
        )
    }
}

@Composable
internal fun ChartPickerDialog(
    session: SheetSession,
    onDismiss: () -> Unit,
) {
    val norm = session.selection.normalized()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Insert chart (${norm.toA1()})") },
        text = {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth().height(340.dp),
            ) {
                items(ChartType.entries) { type ->
                    val previewSpec = ChartSpec(
                        id = "preview_${type.name}",
                        type = type,
                        data = norm,
                        title = type.name,
                        anchor = norm,
                    )
                    val data = remember(previewSpec, session.sheet.rows, session.evaluatedCache) {
                        extractChartData(previewSpec, session.sheet, session.evaluatedCache)
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.height(145.dp).clickable { session.addChart(type) },
                    ) {
                        ChartView(spec = previewSpec, data = data, animate = false, modifier = Modifier.fillMaxSize())
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChartEditDialog(
    spec: ChartSpec,
    session: SheetSession,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var title by remember(spec) { mutableStateOf(spec.title) }
    var type by remember(spec) { mutableStateOf(spec.type) }
    var seriesInCols by remember(spec) { mutableStateOf(spec.seriesInColumns) }

    val pngSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        if (uri != null) {
            val updated = spec.copy(type = type, title = title, seriesInColumns = seriesInCols)
            val data = extractChartData(updated, session.sheet, session.evaluatedCache)
            val bytes = renderChartToPngBytes(updated, data)
            try {
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                session.status = "Saved chart PNG"
            } catch (_: Exception) {
                session.status = "Couldn't export chart PNG"
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit chart") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(LeafSpacing.s)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ChartType.entries.forEach { t ->
                        FilterChip(
                            selected = type == t,
                            onClick = { type = t },
                            label = { Text(t.name) },
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Series in columns", modifier = Modifier.weight(1f))
                    Switch(checked = seriesInCols, onCheckedChange = { seriesInCols = it })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { pngSaver.launch("${title.ifBlank { "Chart" }}.png") }) {
                        Text("Export PNG")
                    }
                    OutlinedButton(onClick = { session.deleteChart(spec.id); onDismiss() }) {
                        Text("Delete", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                session.updateChart(spec.copy(type = type, title = title, seriesInColumns = seriesInCols))
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
