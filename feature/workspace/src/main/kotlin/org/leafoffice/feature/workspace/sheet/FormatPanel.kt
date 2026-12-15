package org.leafoffice.feature.workspace.sheet

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatAlignLeft
import androidx.compose.material.icons.automirrored.rounded.FormatAlignRight
import androidx.compose.material.icons.rounded.BorderAll
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FormatAlignCenter
import androidx.compose.material.icons.rounded.FormatBold
import androidx.compose.material.icons.rounded.FormatItalic
import androidx.compose.material.icons.rounded.FormatUnderlined
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.leafoffice.core.designsystem.theme.LeafSpacing

internal data class TableStylePreset(
    val name: String,
    val headerFill: Long,
    val headerText: Long,
    val bandFill: Long,
)

internal val tableStylePresets = listOf(
    TableStylePreset("Leaf", 0xFF2E6F40, 0xFFFFFFFF, 0xFFEAF4EC),
    TableStylePreset("Ocean", 0xFF1E5F74, 0xFFFFFFFF, 0xFFE8F1F5),
    TableStylePreset("Slate", 0xFF3E4C59, 0xFFFFFFFF, 0xFFEDF0F3),
    TableStylePreset("Sunset", 0xFFB85D19, 0xFFFFFFFF, 0xFFFDF0E6),
    TableStylePreset("Plum", 0xFF6B3FA0, 0xFFFFFFFF, 0xFFF2ECF8),
    TableStylePreset("Charcoal", 0xFF262A2E, 0xFFFFFFFF, 0xFFF1F2F4),
)

internal val colorSwatches: List<Long?> = listOf(
    null,
    0xFF1C1B1F,
    0xFF49454F,
    0xFF2E6F40,
    0xFF1E5F74,
    0xFF1565C0,
    0xFF6B3FA0,
    0xFFB85D19,
    0xFFC62828,
    0xFFF9A825,
    0xFFEAF4EC,
    0xFFFFF8E1,
    0xFFE3F2FD,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FormatCellsPanel(
    session: SheetSession,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val style = session.activeCellStyle
    var totalRow by remember { mutableStateOf(false) }

    Column(
        modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(LeafSpacing.m),
        verticalArrangement = Arrangement.spacedBy(LeafSpacing.m),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Format cells (${session.selection.toA1()})", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Rounded.Close, contentDescription = "Close")
            }
        }

        // Style toggles & alignment
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(selected = style.bold, onClick = session::toggleBold, label = {
                Icon(Icons.Rounded.FormatBold, contentDescription = "Bold", modifier = Modifier.size(18.dp))
            })
            FilterChip(selected = style.italic, onClick = session::toggleItalic, label = {
                Icon(Icons.Rounded.FormatItalic, contentDescription = "Italic", modifier = Modifier.size(18.dp))
            })
            FilterChip(selected = style.underline, onClick = session::toggleUnderline, label = {
                Icon(Icons.Rounded.FormatUnderlined, contentDescription = "Underline", modifier = Modifier.size(18.dp))
            })
            FilterChip(selected = style.border, onClick = session::toggleBorders, label = {
                Icon(Icons.Rounded.BorderAll, contentDescription = "Borders", modifier = Modifier.size(18.dp))
            })
            FilterChip(selected = style.wrap, onClick = session::toggleWrap, label = { Text("Wrap") })
        }

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = style.hAlign == HAlign.Left, onClick = { session.setAlignment(HAlign.Left) }, label = {
                Icon(Icons.AutoMirrored.Rounded.FormatAlignLeft, contentDescription = "Align left", modifier = Modifier.size(18.dp))
            })
            FilterChip(selected = style.hAlign == HAlign.Center, onClick = { session.setAlignment(HAlign.Center) }, label = {
                Icon(Icons.Rounded.FormatAlignCenter, contentDescription = "Align center", modifier = Modifier.size(18.dp))
            })
            FilterChip(selected = style.hAlign == HAlign.Right, onClick = { session.setAlignment(HAlign.Right) }, label = {
                Icon(Icons.AutoMirrored.Rounded.FormatAlignRight, contentDescription = "Align right", modifier = Modifier.size(18.dp))
            })
        }

        Text("Text colour", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SwatchRow(selected = style.textColor, onSelect = session::setTextColor)

        Text("Fill colour", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SwatchRow(selected = style.fillColor, onSelect = session::setFillColor)

        Text("Number format", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            NumFmt.entries.forEach { fmt ->
                FilterChip(
                    selected = style.numFmt == fmt,
                    onClick = { session.setNumFmt(fmt) },
                    label = { Text(fmt.name) },
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { session.adjustDecimals(1) }) { Text(".00 ← More") }
            OutlinedButton(onClick = { session.adjustDecimals(-1) }) { Text("Less → .0") }
        }

        HorizontalDivider()
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Format as table", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text("Totals", style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.width(6.dp))
            Switch(checked = totalRow, onCheckedChange = { totalRow = it })
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(tableStylePresets.indices.toList()) { idx ->
                val p = tableStylePresets[idx]
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.clickable {
                        session.formatAsTable(idx, totalRow)
                        onDismiss()
                    },
                ) {
                    Column(Modifier.width(74.dp)) {
                        Box(
                            Modifier.fillMaxWidth().height(22.dp).background(Color(p.headerFill)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(p.name, style = MaterialTheme.typography.labelSmall, color = Color(p.headerText))
                        }
                        Box(Modifier.fillMaxWidth().height(12.dp).background(Color(p.bandFill)))
                        Box(Modifier.fillMaxWidth().height(12.dp).background(Color.White))
                    }
                }
            }
        }
    }
}

@Composable
private fun SwatchRow(selected: Long?, onSelect: (Long?) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(colorSwatches) { argb ->
            val isSel = selected == argb
            Box(
                Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(argb?.let(::Color) ?: Color.Transparent)
                    .border(
                        width = if (isSel) 2.5.dp else 1.dp,
                        color = if (isSel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                        shape = CircleShape,
                    )
                    .clickable { onSelect(argb) },
                contentAlignment = Alignment.Center,
            ) {
                if (argb == null) {
                    Icon(Icons.Rounded.Close, contentDescription = "None", modifier = Modifier.size(14.dp))
                } else if (isSel) {
                    Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(14.dp), tint = Color.White)
                }
            }
        }
    }
}

@Composable
internal fun TableFilterDialog(
    session: SheetSession,
    tableRange: CellRange,
    col: Int,
    onDismiss: () -> Unit,
) {
    val norm = tableRange.normalized()
    val distinctValues = remember(session.sheet.rows, norm, col) {
        ((norm.top + 1)..norm.bottom)
            .map { r -> session.displayValue(r, col) }
            .distinct()
            .take(500)
    }
    var search by remember { mutableStateOf("") }
    var checked by remember(distinctValues) { mutableStateOf(distinctValues.toSet()) }
    var minText by remember { mutableStateOf("") }
    var maxText by remember { mutableStateOf("") }

    val filteredList = remember(distinctValues, search) {
        val q = search.trim().lowercase()
        if (q.isEmpty()) distinctValues else distinctValues.filter { it.lowercase().contains(q) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Filter ${SheetWriter.columnLabel(col)}") },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { session.sortColumn(true); onDismiss() }, modifier = Modifier.weight(1f)) {
                        Text("Sort A → Z")
                    }
                    OutlinedButton(onClick = { session.sortColumn(false); onDismiss() }, modifier = Modifier.weight(1f)) {
                        Text("Sort Z → A")
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = minText,
                        onValueChange = { minText = it },
                        label = { Text("Min >=") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = maxText,
                        onValueChange = { maxText = it },
                        label = { Text("Max <=") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = { Text("Search values...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 200.dp)) {
                    items(filteredList) { v ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    checked = if (v in checked) checked - v else checked + v
                                }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = v in checked,
                                onCheckedChange = { isOn ->
                                    checked = if (isOn) checked + v else checked - v
                                },
                            )
                            Text(v.ifEmpty { "(Blanks)" }, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val lo = minText.toDoubleOrNull()
                val hi = maxText.toDoubleOrNull()
                val pred: ((Double) -> Boolean)? = if (lo != null || hi != null) {
                    { x -> (lo == null || x >= lo) && (hi == null || x <= hi) }
                } else null
                session.applyColumnFilter(norm, col, checked, pred)
                onDismiss()
            }) { Text("Apply") }
        },
        dismissButton = {
            TextButton(onClick = {
                session.clearAllFilters()
                onDismiss()
            }) { Text("Clear all") }
        },
    )
}
