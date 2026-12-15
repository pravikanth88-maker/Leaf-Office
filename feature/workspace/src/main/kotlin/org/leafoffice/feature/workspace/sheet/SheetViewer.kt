package org.leafoffice.feature.workspace.sheet

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Functions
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.leafoffice.core.designsystem.theme.LeafSpacing
import org.leafoffice.feature.workspace.Cmd
import org.leafoffice.feature.workspace.DocWindow
import org.leafoffice.feature.workspace.EditorBar
import org.leafoffice.feature.workspace.EditorBarButton
import org.leafoffice.feature.workspace.EditorMessage
import org.leafoffice.feature.workspace.EditorSaveButtons
import org.leafoffice.feature.workspace.LocalRibbonVisible
import org.leafoffice.feature.workspace.LocalWorkspaceCommands
import org.leafoffice.feature.workspace.WorkspaceUi
import org.leafoffice.feature.workspace.ribbonFor
import java.util.Locale

@Composable
internal fun SheetViewer(
    window: DocWindow,
    ui: WorkspaceUi,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val session = remember(window.id) { ui.sheet(window) }
    LaunchedEffect(session) { session.load(context) }
    val command = LocalWorkspaceCommands.current
    val ribbon = LocalRibbonVisible.current
    var fxMenuOpen by remember { mutableStateOf(false) }
    var toolsOpen by remember { mutableStateOf(false) }

    val zoom = ui.zoomOf(window.id)
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val cellBg = if (dark) Color(0xFF171C19) else Color.White
    val altBg = if (dark) Color(0xFF1D2420) else Color(0xFFF6FAF7)
    val headerBg = MaterialTheme.colorScheme.surfaceContainerHigh
    val gridLine = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
    val activeCellBorder = MaterialTheme.colorScheme.primary
    val selectionTint = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)

    BoxWithConstraints(
        modifier
            .background(MaterialTheme.colorScheme.surfaceContainer),
    ) {
        val isPhone = maxWidth < 600.dp
        when (val load = session.load) {
            SheetSession.Load.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            is SheetSession.Load.Error -> EditorMessage(load.message, Modifier.align(Alignment.Center))
            SheetSession.Load.Ready -> {
                val sheet = session.sheet
                val rows = sheet.rows
                val selectedCol = session.selectedCol

                // Excel-style summary of the selected column.
                val colStats = remember(rows, selectedCol) {
                    val nums = rows.mapNotNull { row ->
                        val raw = row.getOrNull(selectedCol).orEmpty()
                        if (raw.isBlank()) null else FormulaEngine.evaluate(raw, rows).toDoubleOrNull()
                    }
                    if (nums.isEmpty()) null else Triple(nums.sum(), nums.average(), nums.size)
                }

                if (isPhone) {
                    Column(Modifier.fillMaxSize()) {
                        SheetPhoneTopBar(
                            session = session,
                            onOpenTools = { toolsOpen = true },
                        )
                        SheetGrid(
                            session = session,
                            zoom = zoom,
                            onZoomChange = { ui.setZoom(window.id, it) },
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                        )
                        SheetPhoneFormulaBar(session = session)
                    }
                    if (toolsOpen) {
                        val tabs = remember(window.doc) { ribbonFor(window.doc) }
                        SheetToolsBottomSheet(
                            tabs = tabs,
                            isEnabled = { cmd ->
                                when (cmd) {
                                    Cmd.Undo -> session.canUndo
                                    Cmd.Redo -> session.canRedo
                                    else -> session.isLoaded && !session.busy
                                }
                            },
                            onCommand = { cmd -> command(window.id, cmd) },
                            onDismiss = { toolsOpen = false },
                        )
                    }
                } else {
                Column(Modifier.fillMaxSize()) {
                    EditorBar(
                        info = buildString {
                            append(sheet.name)
                            if (session.dirty) append(" · unsaved")
                        },
                        status = session.status,
                        hint = if (session.dirty && session.keepsOriginal) {
                            "Values-only editing: Save makes an .xlsx copy and leaves the original untouched."
                        } else null,
                    ) {
                        if (!ribbon) {
                            EditorBarButton(Icons.AutoMirrored.Rounded.Undo, "Undo", enabled = session.canUndo) {
                                command(window.id, Cmd.Undo)
                            }
                            EditorBarButton(Icons.AutoMirrored.Rounded.Redo, "Redo", enabled = session.canRedo) {
                                command(window.id, Cmd.Redo)
                            }
                            EditorSaveButtons(
                                window.id,
                                session,
                                exports = if (session.isCsv) emptyList() else listOf(Cmd.ExportCsv),
                                extra = listOf(Cmd.AddRow, Cmd.AddColumn, Cmd.SortAsc, Cmd.SortDesc),
                            )
                        }
                    }

                    // Formula bar: cell reference, function browser, the entry field, apply.
                    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
                        var tfv by remember(session.active, session.selectedSheet) {
                            mutableStateOf(TextFieldValue(session.formulaText, TextRange(session.formulaText.length)))
                        }
                        if (tfv.text != session.formulaText) {
                            tfv = TextFieldValue(session.formulaText, TextRange(session.formulaText.length))
                        }
                        Column(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = LeafSpacing.s, vertical = LeafSpacing.xs),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                                val selLabel = if (session.selection.rowCount == 1 && session.selection.colCount == 1) {
                                    a1(session.active)
                                } else {
                                    session.selection.toA1()
                                }
                                Text(
                                    selLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = LeafSpacing.s, vertical = 4.dp),
                                )
                            }
                            Box {
                                IconButton(onClick = { fxMenuOpen = true }) {
                                    Icon(Icons.Rounded.Functions, contentDescription = "Insert function", tint = MaterialTheme.colorScheme.primary)
                                }
                            }
                            if (fxMenuOpen) {
                                FunctionBrowserDialog(
                                    onSelect = { fn ->
                                        fxMenuOpen = false
                                        session.formulaText = "=${fn.name}("
                                    },
                                    onDismiss = { fxMenuOpen = false },
                                )
                            }
                            BasicTextField(
                                value = tfv,
                                onValueChange = {
                                    tfv = it
                                    session.formulaText = it.text
                                },
                                singleLine = true,
                                textStyle = TextStyle(color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(onDone = { session.commitFormula() }),
                                decorationBox = { inner ->
                                    Box(
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(MaterialTheme.colorScheme.surface)
                                            .border(1.dp, gridLine, RoundedCornerShape(8.dp))
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                    ) {
                                        if (tfv.text.isEmpty()) {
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
                            IconButton(onClick = session::commitFormula) {
                                Icon(Icons.Rounded.Check, contentDescription = "Apply to cell", tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                        val prefix = remember(tfv.text, tfv.selection) {
                            activeFunctionPrefix(tfv.text, tfv.selection.start)
                        }
                        val sigCall = remember(tfv.text, tfv.selection) {
                            activeSignatureCall(tfv.text, tfv.selection.start)
                        }
                        if (prefix != null) {
                            val matches = remember(prefix) { matchFunctions(prefix, limit = 6) }
                            FormulaAutocompletePopup(
                                matches = matches,
                                onSelect = { fn ->
                                    val (nextText, nextCursor) = insertFunctionCompletion(tfv.text, tfv.selection.start, fn.name)
                                    tfv = TextFieldValue(nextText, TextRange(nextCursor))
                                    session.formulaText = nextText
                                },
                                modifier = Modifier.padding(bottom = 4.dp),
                            )
                        } else if (sigCall != null) {
                            FormulaSignatureHintChip(
                                fn = sigCall.first,
                                activeArgIndex = sigCall.second,
                                modifier = Modifier.padding(bottom = 4.dp),
                            )
                        }
                        }
                    }
                    HorizontalDivider(color = gridLine)

                    SheetGrid(
                        session = session,
                        zoom = zoom,
                        onZoomChange = { ui.setZoom(window.id, it) },
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )

                    // Sheet tabs, add sheet, and the column summary.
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
                                itemsIndexed(session.sheets) { index, tab ->
                                    val active = index == session.selectedSheet
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable { session.selectSheet(index) },
                                    ) {
                                        Text(
                                            tab.name,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = LeafSpacing.m, vertical = LeafSpacing.s),
                                        )
                                    }
                                }
                                if (!session.isCsv) {
                                    item {
                                        IconButton(onClick = { command(window.id, Cmd.AddSheet) }, modifier = Modifier.size(36.dp)) {
                                            Icon(Icons.Rounded.Add, contentDescription = "Add sheet", modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }
                            }
                            if (colStats != null) {
                                val (sum, avg, count) = colStats
                                Text(
                                    "Sum ${formatStat(sum)} · Avg ${formatStat(avg)} · Count $count",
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
}

private fun formatStat(value: Double): String =
    if (value % 1.0 == 0.0 && kotlin.math.abs(value) < 1e15) value.toLong().toString()
    else String.format(Locale.ROOT, "%.2f", value)
