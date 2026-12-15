package org.leafoffice.feature.workspace

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.AddComment
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.ClearAll
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.CropFree
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FormatBold
import androidx.compose.material.icons.outlined.FormatItalic
import androidx.compose.material.icons.outlined.FormatPaint
import androidx.compose.material.icons.outlined.FormatQuote
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material.icons.outlined.Gesture
import androidx.compose.material.icons.outlined.GridOn
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Highlight
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.PostAdd
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.SaveAs
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Title
import androidx.compose.material.icons.outlined.ViewColumn
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material.icons.outlined.ZoomOut
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.leafoffice.core.designsystem.component.pressScale
import org.leafoffice.core.designsystem.theme.LeafMotion
import org.leafoffice.core.designsystem.theme.LeafSpacing
import org.leafoffice.core.model.DocumentRef
import org.leafoffice.core.model.FileKind

@Immutable
internal data class CmdSpec(val label: String, val longLabel: String, val icon: ImageVector)

/**
 * Every command a document offers. Each one does something real: the ribbon, the phone command
 * bar and the viewers' own toolbars all run them through the same handler in [WorkspaceLayer].
 */
internal enum class Cmd(val spec: CmdSpec) {
    Undo(CmdSpec("Undo", "Undo", Icons.AutoMirrored.Outlined.Undo)),
    Redo(CmdSpec("Redo", "Redo", Icons.AutoMirrored.Outlined.Redo)),
    Heading(CmdSpec("Heading", "Heading", Icons.Outlined.Title)),
    Bullet(CmdSpec("Bullet", "Bullet", Icons.AutoMirrored.Outlined.FormatListBulleted)),
    Quote(CmdSpec("Quote", "Quote", Icons.Outlined.FormatQuote)),
    EditToggle(CmdSpec("Edit", "Edit / read", Icons.Outlined.Edit)),
    Save(CmdSpec("Save", "Save", Icons.Outlined.Save)),
    SaveCopy(CmdSpec("Save copy", "Save a copy…", Icons.Outlined.SaveAs)),
    ExportPdf(CmdSpec("PDF", "Export as PDF…", Icons.Outlined.PictureAsPdf)),
    ExportText(CmdSpec("Text", "Export as text…", Icons.Outlined.Description)),
    ExportCsv(CmdSpec("CSV", "Export sheet as CSV…", Icons.Outlined.GridOn)),
    AddRow(CmdSpec("Row", "Insert row below", Icons.AutoMirrored.Outlined.PlaylistAdd)),
    AddColumn(CmdSpec("Column", "Add column", Icons.Outlined.ViewColumn)),
    AddSheet(CmdSpec("Sheet", "Add sheet", Icons.Outlined.PostAdd)),
    SortAsc(CmdSpec("A → Z", "Sort column A → Z", Icons.Outlined.ArrowUpward)),
    SortDesc(CmdSpec("Z → A", "Sort column Z → A", Icons.Outlined.ArrowDownward)),
    Cut(CmdSpec("Cut", "Cut", Icons.Outlined.ContentCut)),
    Copy(CmdSpec("Copy", "Copy", Icons.Outlined.ContentCopy)),
    Paste(CmdSpec("Paste", "Paste", Icons.Outlined.ContentPaste)),
    ClearCells(CmdSpec("Clear", "Clear contents", Icons.Outlined.ClearAll)),
    FreezePanes(CmdSpec("Freeze", "Freeze panes", Icons.Outlined.Lock)),
    Bold(CmdSpec("Bold", "Bold", Icons.Outlined.FormatBold)),
    Italic(CmdSpec("Italic", "Italic", Icons.Outlined.FormatItalic)),
    FormatCells(CmdSpec("Format", "Format cells", Icons.Outlined.FormatPaint)),
    FormatTable(CmdSpec("Table", "Format as table", Icons.Outlined.TableChart)),
    InsertChart(CmdSpec("Chart", "Insert chart", Icons.Outlined.BarChart)),
    ZoomIn(CmdSpec("Zoom in", "Zoom in", Icons.Outlined.ZoomIn)),
    ZoomOut(CmdSpec("Zoom out", "Zoom out", Icons.Outlined.ZoomOut)),
    Search(CmdSpec("Search", "Search", Icons.Outlined.Search)),
    Thumbnails(CmdSpec("Pages", "Page thumbnails", Icons.Outlined.GridView)),
    Highlight(CmdSpec("Highlight", "Highlight", Icons.Outlined.Highlight)),
    Pen(CmdSpec("Pen", "Pen", Icons.Outlined.Gesture)),
    Note(CmdSpec("Note", "Note", Icons.Outlined.AddComment)),
    Signature(CmdSpec("Sign", "Signature", Icons.Outlined.Draw)),
    UndoMarkup(CmdSpec("Undo", "Undo markup", Icons.AutoMirrored.Outlined.Undo)),
    SaveMarkup(CmdSpec("Save copy", "Save a copy with markup…", Icons.Outlined.SaveAs)),
    NightMode(CmdSpec("Night", "Night pages", Icons.Outlined.DarkMode)),
    BookMode(CmdSpec("Book view", "Turn pages like a book", Icons.AutoMirrored.Outlined.MenuBook)),
    Capture(CmdSpec("Capture", "Capture & draw", Icons.Outlined.CropFree)),
    ExportPages(CmdSpec("Images", "Export pages as PNG…", Icons.Outlined.Image)),
    ExtractTables(CmdSpec("Tables", "Extract tables to Excel…", Icons.Outlined.TableChart)),
    ExtractPictures(CmdSpec("Pictures", "Extract pictures…", Icons.Outlined.PhotoLibrary)),
}

@Immutable
internal data class RibbonGroup(val title: String, val commands: List<Cmd>)

@Immutable
internal data class RibbonTab(val title: String, val groups: List<RibbonGroup>)

private fun group(title: String, vararg commands: Cmd) = RibbonGroup(title, commands.toList())

private val history = group("History", Cmd.Undo, Cmd.Redo)
private val zoom = group("Zoom", Cmd.ZoomIn, Cmd.ZoomOut)

/** The ribbon for a document: only commands that work for it. Empty for files we can't show. */
internal fun ribbonFor(doc: DocumentRef, readerScroll: Boolean = false): List<RibbonTab> {
    // Books read full-page; their own controls (tap the middle of a page) replace the ribbon.
    if (isBook(doc, readerScroll)) return emptyList()
    return when (doc.kind) {
        FileKind.Document -> listOf(
            RibbonTab(
                "Home",
                listOf(
                    history,
                    group("Paragraph", Cmd.Heading, Cmd.Bullet, Cmd.Quote),
                    group("Mode", Cmd.EditToggle),
                    group("File", Cmd.Save),
                ),
            ),
            RibbonTab("File", listOf(group("Save", Cmd.Save, Cmd.SaveCopy), group("Export", Cmd.ExportPdf, Cmd.ExportText))),
            RibbonTab("View", listOf(zoom, group("Capture", Cmd.Capture))),
        )

        FileKind.Spreadsheet -> {
            val csv = doc.name.lowercase().let { it.endsWith(".csv") || it.endsWith(".tsv") }
            listOf(
                RibbonTab(
                    "Home",
                    listOf(
                        history,
                        group("Clipboard", Cmd.Cut, Cmd.Copy, Cmd.Paste, Cmd.ClearCells),
                        group("Format", Cmd.Bold, Cmd.Italic, Cmd.FormatCells, Cmd.FormatTable),
                        group("Sort", Cmd.SortAsc, Cmd.SortDesc),
                        group("File", Cmd.Save),
                    ),
                ),
                RibbonTab(
                    "Insert",
                    listOf(
                        if (csv) group("Cells", Cmd.AddRow, Cmd.AddColumn)
                        else group("Cells", Cmd.AddRow, Cmd.AddColumn, Cmd.AddSheet),
                        group("Charts", Cmd.InsertChart),
                    ),
                ),
                RibbonTab(
                    "Data",
                    listOf(group("Sort", Cmd.SortAsc, Cmd.SortDesc)),
                ),
                RibbonTab(
                    "View",
                    listOf(zoom, group("Panes", Cmd.FreezePanes), group("Capture", Cmd.Capture)),
                ),
                RibbonTab(
                    "File",
                    listOfNotNull(
                        group("Save", Cmd.Save, Cmd.SaveCopy),
                        group("Export", *(if (csv) arrayOf(Cmd.ExportPdf) else arrayOf(Cmd.ExportPdf, Cmd.ExportCsv))),
                    ),
                ),
            )
        }

        FileKind.Text -> listOf(
            RibbonTab("Home", listOf(history, group("Mode", Cmd.EditToggle), group("File", Cmd.Save, Cmd.SaveCopy))),
            RibbonTab("View", listOf(zoom, group("Capture", Cmd.Capture))),
        )

        FileKind.Pdf -> run {
            listOf(
                RibbonTab("Home", listOf(group("Navigate", Cmd.Thumbnails, Cmd.Search), zoom)),
                RibbonTab(
                    "Markup",
                    listOf(
                        group("Draw", Cmd.Highlight, Cmd.Pen, Cmd.Note, Cmd.Signature),
                        group("Edit", Cmd.UndoMarkup),
                        group("Keep", Cmd.SaveMarkup),
                    ),
                ),
                RibbonTab(
                    "View",
                    if (doc.readingMode) listOf(group("Display", Cmd.NightMode, Cmd.BookMode), zoom, group("Capture", Cmd.Capture))
                    else listOf(group("Display", Cmd.NightMode), zoom, group("Capture", Cmd.Capture)),
                ),
                RibbonTab(
                    "Export",
                    listOf(group("Pages", Cmd.ExportPages), group("Extract", Cmd.ExtractTables, Cmd.ExtractPictures), group("Keep", Cmd.SaveMarkup)),
                ),
            )
        }

        else -> emptyList()
    }
}

/** An EPUB, or a PDF read as a book: shown full-page without the office chrome. */
internal fun isBook(doc: DocumentRef, readerScroll: Boolean = false): Boolean =
    doc.name.endsWith(".epub", ignoreCase = true) || (doc.kind == FileKind.Pdf && doc.readingMode && !readerScroll)

/** How a command looks right now: whether it can run, and whether it is switched on. */
internal class CmdState(val enabled: (Cmd) -> Boolean, val active: (Cmd) -> Boolean)

/** Office-style text tabs with a sliding underline. */
@Composable
internal fun RibbonTabRow(tabs: List<RibbonTab>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val primary = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(modifier.horizontalScroll(rememberScrollState())) {
        tabs.forEachIndexed { index, tab ->
            val isSelected = index == selected
            val indicator by animateFloatAsState(if (isSelected) 1f else 0f, LeafMotion.standard(), label = "ribbonTab")
            Box(
                Modifier
                    .clip(MaterialTheme.shapes.small)
                    .clickable { onSelect(index) }
                    .drawBehind {
                        if (indicator > 0f) {
                            val h = 3.dp.toPx()
                            val w = size.width * 0.6f * indicator
                            drawRoundRect(primary, Offset((size.width - w) / 2, size.height - h), Size(w, h), CornerRadius(h / 2))
                        }
                    }
                    .padding(horizontal = LeafSpacing.m, vertical = LeafSpacing.s + LeafSpacing.xxs),
            ) {
                Text(tab.title, style = MaterialTheme.typography.labelLarge, color = if (isSelected) primary else muted)
            }
        }
    }
}

/**
 * The tablet ribbon in one slim row: the tab names on the left, then the selected tab's commands as
 * icon-and-label buttons, with a divider between groups. One row instead of a tab strip plus a tall
 * panel keeps most of the screen for the document.
 */
@Composable
internal fun RibbonBar(
    tabs: List<RibbonTab>,
    selected: Int,
    onSelect: (Int) -> Unit,
    onCommand: (Cmd) -> Unit,
    state: CmdState,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .height(48.dp)
            .padding(horizontal = LeafSpacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RibbonTabRow(tabs, selected, onSelect)
        VerticalDivider(
            Modifier
                .height(24.dp)
                .padding(horizontal = LeafSpacing.xs),
        )
        AnimatedContent(
            targetState = tabs[selected],
            contentKey = { it.title },
            transitionSpec = {
                (fadeIn(LeafMotion.standard()) + slideInVertically(LeafMotion.standard()) { it / 3 }) togetherWith
                    fadeOut(LeafMotion.quick())
            },
            label = "ribbonCommands",
            modifier = Modifier.weight(1f),
        ) { current ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                current.groups.forEachIndexed { index, g ->
                    if (index > 0) {
                        VerticalDivider(
                            Modifier
                                .height(24.dp)
                                .padding(horizontal = LeafSpacing.xs),
                        )
                    }
                    g.commands.forEach { RibbonButton(it, onCommand, state.enabled(it), state.active(it)) }
                }
            }
        }
    }
}

@Composable
private fun RibbonButton(command: Cmd, onCommand: (Cmd) -> Unit, enabled: Boolean, active: Boolean) {
    val interaction = remember { MutableInteractionSource() }
    val tint = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        active -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurface
    }
    Row(
        Modifier
            .height(40.dp)
            .pressScale(interaction)
            .clip(MaterialTheme.shapes.small)
            .then(if (active) Modifier.background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)) else Modifier)
            .clickable(enabled = enabled, interactionSource = interaction, indication = ripple()) { onCommand(command) }
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(command.spec.icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(6.dp))
        Text(command.spec.label, style = MaterialTheme.typography.labelLarge, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
/** The phone toolbar's command strip: icon-only buttons for the selected tab. */
@Composable
internal fun CompactCommandRow(tab: RibbonTab, onCommand: (Cmd) -> Unit, state: CmdState, modifier: Modifier = Modifier) {
    AnimatedContent(
        targetState = tab,
        contentKey = { it.title },
        transitionSpec = {
            (fadeIn(LeafMotion.standard()) + slideInVertically(LeafMotion.standard()) { it / 3 }) togetherWith
                fadeOut(LeafMotion.quick())
        },
        label = "compactCommands",
        modifier = modifier,
    ) { current ->
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = LeafSpacing.s),
        ) {
            current.groups.flatMap { it.commands }.distinct().forEach { command ->
                val active = state.active(command)
                IconButton(
                    onClick = { onCommand(command) },
                    enabled = state.enabled(command),
                    colors = if (active) {
                        IconButtonDefaults.filledTonalIconButtonColors()
                    } else {
                        IconButtonDefaults.iconButtonColors()
                    },
                ) {
                    Icon(command.spec.icon, contentDescription = command.spec.longLabel)
                }
            }
        }
    }
}
