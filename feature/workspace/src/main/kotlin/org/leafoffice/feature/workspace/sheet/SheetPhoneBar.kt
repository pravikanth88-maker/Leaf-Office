package org.leafoffice.feature.workspace.sheet

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.leafoffice.core.designsystem.theme.LeafSpacing
import org.leafoffice.feature.workspace.Cmd
import org.leafoffice.feature.workspace.RibbonTab

@Composable
internal fun SheetPhoneTopBar(
    session: SheetSession,
    onOpenTools: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var sheetMenuOpen by remember { mutableStateOf(false) }
    var renameDialogOpen by remember { mutableStateOf(false) }
    var renameText by remember { mutableStateOf("") }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 1.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = LeafSpacing.s, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.clickable { sheetMenuOpen = true },
                ) {
                    Row(
                        Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            session.sheet.name,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                        )
                        Spacer(Modifier.width(2.dp))
                        Icon(Icons.Rounded.ArrowDropDown, contentDescription = "Sheets", modifier = Modifier.size(18.dp))
                    }
                }
                DropdownMenu(expanded = sheetMenuOpen, onDismissRequest = { sheetMenuOpen = false }) {
                    session.sheets.forEachIndexed { idx, s ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    s.name,
                                    fontWeight = if (idx == session.selectedSheet) FontWeight.Bold else FontWeight.Normal,
                                )
                            },
                            onClick = {
                                sheetMenuOpen = false
                                session.selectSheet(idx)
                            },
                        )
                    }
                    if (!session.isCsv) {
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text("Rename sheet") },
                            leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                            onClick = {
                                sheetMenuOpen = false
                                renameText = session.sheet.name
                                renameDialogOpen = true
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Add sheet") },
                            leadingIcon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                            onClick = {
                                sheetMenuOpen = false
                                session.addSheet()
                            },
                        )
                        if (session.sheets.size > 1) {
                            DropdownMenuItem(
                                text = { Text("Delete sheet") },
                                leadingIcon = { Icon(Icons.Rounded.Delete, contentDescription = null) },
                                onClick = {
                                    sheetMenuOpen = false
                                    session.deleteSheet(session.selectedSheet)
                                },
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.weight(1f))

            IconButton(onClick = session::undo, enabled = session.canUndo) {
                Icon(Icons.AutoMirrored.Rounded.Undo, contentDescription = "Undo")
            }
            IconButton(onClick = session::redo, enabled = session.canRedo) {
                Icon(Icons.AutoMirrored.Rounded.Redo, contentDescription = "Redo")
            }
            IconButton(onClick = onOpenTools) {
                Icon(Icons.Rounded.MoreVert, contentDescription = "Tools")
            }
        }
    }

    if (renameDialogOpen) {
        AlertDialog(
            onDismissRequest = { renameDialogOpen = false },
            title = { Text("Rename sheet") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    label = { Text("Sheet name") },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    session.renameSheet(session.selectedSheet, renameText)
                    renameDialogOpen = false
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { renameDialogOpen = false }) { Text("Cancel") }
            },
        )
    }
}

private data class AccessoryKey(val label: String, val insert: String, val cursorBack: Int = 0)

private val accessoryKeys = listOf(
    AccessoryKey("=", "="),
    AccessoryKey("(", "("),
    AccessoryKey(")", ")"),
    AccessoryKey(":", ":"),
    AccessoryKey(",", ","),
    AccessoryKey("$", "$"),
    AccessoryKey("+", "+"),
    AccessoryKey("−", "-"),
    AccessoryKey("×", "*"),
    AccessoryKey("÷", "/"),
    AccessoryKey("Σ", "SUM()", cursorBack = 1),
    AccessoryKey("\"", "\""),
)

@Composable
internal fun SheetPhoneFormulaBar(
    session: SheetSession,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    var jumpOpen by remember { mutableStateOf(false) }
    var jumpAddr by remember { mutableStateOf("") }
    var tfv by remember(session.active, session.selectedSheet) {
        val text = session.formulaText
        mutableStateOf(TextFieldValue(text, TextRange(text.length)))
    }
    if (tfv.text != session.formulaText) {
        tfv = TextFieldValue(session.formulaText, TextRange(session.formulaText.length))
    }

    val selLabel = if (session.selection.rowCount == 1 && session.selection.colCount == 1) {
        a1(session.active)
    } else {
        session.selection.toA1()
    }

    fun applyInsert(insert: String, cursorBack: Int = 0) {
        val start = tfv.selection.start.coerceIn(0, tfv.text.length)
        val end = tfv.selection.end.coerceIn(0, tfv.text.length)
        val lo = minOf(start, end)
        val hi = maxOf(start, end)
        val nextText = tfv.text.substring(0, lo) + insert + tfv.text.substring(hi)
        val nextCursor = (lo + insert.length - cursorBack).coerceIn(0, nextText.length)
        tfv = TextFieldValue(nextText, TextRange(nextCursor))
        session.formulaText = nextText
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 2.dp,
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        Column(Modifier.fillMaxWidth()) {
            val prefix = remember(tfv.text, tfv.selection) {
                activeFunctionPrefix(tfv.text, tfv.selection.start)
            }
            val sigCall = remember(tfv.text, tfv.selection) {
                activeSignatureCall(tfv.text, tfv.selection.start)
            }
            if ((focused || session.editingInPlace) && prefix != null) {
                val matches = remember(prefix) { matchFunctions(prefix, limit = 6) }
                FormulaAutocompletePopup(
                    matches = matches,
                    onSelect = { fn ->
                        val (nextText, nextCursor) = insertFunctionCompletion(tfv.text, tfv.selection.start, fn.name)
                        tfv = TextFieldValue(nextText, TextRange(nextCursor))
                        session.formulaText = nextText
                    },
                    modifier = Modifier.padding(top = 4.dp),
                )
            } else if ((focused || session.editingInPlace) && sigCall != null) {
                FormulaSignatureHintChip(
                    fn = sigCall.first,
                    activeArgIndex = sigCall.second,
                )
            }
            AnimatedVisibility(visible = focused || session.editingInPlace) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = LeafSpacing.s, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    accessoryKeys.forEach { key ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.clickable { applyInsert(key.insert, key.cursorBack) },
                        ) {
                            Text(
                                key.label,
                                style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.clickable {
                            val next = (tfv.selection.start - 1).coerceAtLeast(0)
                            tfv = tfv.copy(selection = TextRange(next))
                        },
                    ) {
                        Text("←", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.clickable {
                            val next = (tfv.selection.end + 1).coerceAtMost(tfv.text.length)
                            tfv = tfv.copy(selection = TextRange(next))
                        },
                    ) {
                        Text("→", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.clickable { session.commitEditing(moveRowDelta = 1) },
                    ) {
                        Text("↵", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                    }
                }
            }

            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LeafSpacing.s, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.clickable {
                        jumpAddr = selLabel
                        jumpOpen = true
                    },
                ) {
                    Text(
                        selLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    )
                }
                Spacer(Modifier.width(6.dp))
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
                    keyboardActions = KeyboardActions(onDone = { session.commitEditing(moveRowDelta = 1) }),
                    decorationBox = { inner ->
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.surface)
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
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
                    modifier = Modifier
                        .weight(1f)
                        .onFocusChanged { focused = it.isFocused },
                )
                IconButton(onClick = { session.cancelEditing() }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = "Cancel", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = { session.commitEditing() }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Rounded.Check, contentDescription = "Apply", tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }

    if (jumpOpen) {
        AlertDialog(
            onDismissRequest = { jumpOpen = false },
            title = { Text("Go to cell or range") },
            text = {
                OutlinedTextField(
                    value = jumpAddr,
                    onValueChange = { jumpAddr = it },
                    singleLine = true,
                    placeholder = { Text("e.g. B7 or B2:D9") },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    session.jumpToAddress(jumpAddr)
                    jumpOpen = false
                }) { Text("Go") }
            },
            dismissButton = {
                TextButton(onClick = { jumpOpen = false }) { Text("Cancel") }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun SheetToolsBottomSheet(
    tabs: List<RibbonTab>,
    isEnabled: (Cmd) -> Boolean,
    onCommand: (Cmd) -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val safeIndex = selectedTab.coerceIn(0, (tabs.size - 1).coerceAtLeast(0))

    ModalBottomSheet(onDismissRequest = onDismiss) {
        if (tabs.isNotEmpty()) {
            PrimaryScrollableTabRow(selectedTabIndex = safeIndex, edgePadding = LeafSpacing.m) {
                tabs.forEachIndexed { idx, tab ->
                    Tab(
                        selected = idx == safeIndex,
                        onClick = { selectedTab = idx },
                        text = { Text(tab.title) },
                    )
                }
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(LeafSpacing.m)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(LeafSpacing.m),
            ) {
                tabs[safeIndex].groups.forEach { group ->
                    Column(verticalArrangement = Arrangement.spacedBy(LeafSpacing.xs)) {
                        Text(
                            group.title,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(LeafSpacing.s),
                            verticalArrangement = Arrangement.spacedBy(LeafSpacing.s),
                        ) {
                            group.commands.forEach { cmd ->
                                val enabled = isEnabled(cmd)
                                OutlinedButton(
                                    onClick = {
                                        onCommand(cmd)
                                        onDismiss()
                                    },
                                    enabled = enabled,
                                ) {
                                    Icon(cmd.spec.icon, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(cmd.spec.longLabel)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(LeafSpacing.s))
            }
        }
    }
}
