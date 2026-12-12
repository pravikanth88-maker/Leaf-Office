package org.leafoffice.feature.workspace

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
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
import androidx.compose.material.icons.automirrored.outlined.FormatAlignLeft
import androidx.compose.material.icons.automirrored.outlined.FormatAlignRight
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.automirrored.outlined.WrapText
import androidx.compose.material.icons.outlined.AddComment
import androidx.compose.material.icons.outlined.AttachMoney
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.BorderAll
import androidx.compose.material.icons.outlined.BorderColor
import androidx.compose.material.icons.outlined.Calculate
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.FormatAlignCenter
import androidx.compose.material.icons.outlined.FormatBold
import androidx.compose.material.icons.outlined.FormatColorFill
import androidx.compose.material.icons.outlined.FormatColorText
import androidx.compose.material.icons.outlined.FormatItalic
import androidx.compose.material.icons.outlined.FormatListNumbered
import androidx.compose.material.icons.outlined.FormatQuote
import androidx.compose.material.icons.outlined.FormatUnderlined
import androidx.compose.material.icons.outlined.Functions
import androidx.compose.material.icons.outlined.GridOn
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Highlight
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.InsertChart
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.automirrored.outlined.MergeType
import androidx.compose.material.icons.outlined.Percent
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.StayCurrentLandscape
import androidx.compose.material.icons.outlined.StrikethroughS
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.Title
import androidx.compose.material.icons.outlined.Today
import androidx.compose.material.icons.outlined.TrackChanges
import androidx.compose.material.icons.outlined.ViewColumn
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material.icons.outlined.ZoomOut
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import org.leafoffice.core.model.FileKind

@Immutable
internal data class RibbonCommand(val label: String, val icon: ImageVector)

@Immutable
internal data class RibbonGroup(val title: String, val commands: List<RibbonCommand>)

@Immutable
internal data class RibbonTab(val title: String, val groups: List<RibbonGroup>)

private fun group(title: String, vararg commands: Pair<String, ImageVector>) =
    RibbonGroup(title, commands.map { (label, icon) -> RibbonCommand(label, icon) })

private val history = group("History", "Undo" to Icons.AutoMirrored.Outlined.Undo, "Redo" to Icons.AutoMirrored.Outlined.Redo)
private val clipboard = group(
    "Clipboard",
    "Paste" to Icons.Outlined.ContentPaste,
    "Cut" to Icons.Outlined.ContentCut,
    "Copy" to Icons.Outlined.ContentCopy,
)
private val zoom = group("Zoom", "Zoom in" to Icons.Outlined.ZoomIn, "Zoom out" to Icons.Outlined.ZoomOut)

/** The ribbon for each kind of file, modelled on what desktop office suites offer. */
internal fun ribbonFor(kind: FileKind): List<RibbonTab> = when (kind) {
    FileKind.Document -> listOf(
        RibbonTab(
            "Home",
            listOf(
                history,
                clipboard,
                group(
                    "Font",
                    "Bold" to Icons.Outlined.FormatBold,
                    "Italic" to Icons.Outlined.FormatItalic,
                    "Underline" to Icons.Outlined.FormatUnderlined,
                    "Text colour" to Icons.Outlined.FormatColorText,
                    "Highlight" to Icons.Outlined.BorderColor,
                ),
                group(
                    "Paragraph",
                    "Bullets" to Icons.AutoMirrored.Outlined.FormatListBulleted,
                    "Numbering" to Icons.Outlined.FormatListNumbered,
                    "Left" to Icons.AutoMirrored.Outlined.FormatAlignLeft,
                    "Centre" to Icons.Outlined.FormatAlignCenter,
                    "Right" to Icons.AutoMirrored.Outlined.FormatAlignRight,
                ),
                group("Styles", "Heading" to Icons.Outlined.Title, "Quote" to Icons.Outlined.FormatQuote),
            ),
        ),
        RibbonTab(
            "Insert",
            listOf(
                group("Tables", "Table" to Icons.Outlined.TableChart),
                group("Media", "Picture" to Icons.Outlined.Image, "Link" to Icons.Outlined.Link),
                group("Comments", "Comment" to Icons.Outlined.AddComment),
            ),
        ),
        RibbonTab(
            "Layout",
            listOf(group("Page", "Orientation" to Icons.Outlined.StayCurrentLandscape, "Columns" to Icons.Outlined.ViewColumn)),
        ),
        RibbonTab(
            "Review",
            listOf(group("Review", "Comment" to Icons.Outlined.AddComment, "Track changes" to Icons.Outlined.TrackChanges)),
        ),
        RibbonTab(
            "View",
            listOf(group("Views", "Read mode" to Icons.AutoMirrored.Outlined.MenuBook, "Dark page" to Icons.Outlined.DarkMode), zoom),
        ),
    )

    FileKind.Spreadsheet -> listOf(
        RibbonTab(
            "Home",
            listOf(
                history,
                clipboard,
                group(
                    "Font",
                    "Bold" to Icons.Outlined.FormatBold,
                    "Italic" to Icons.Outlined.FormatItalic,
                    "Fill" to Icons.Outlined.FormatColorFill,
                    "Borders" to Icons.Outlined.BorderAll,
                ),
                group(
                    "Alignment",
                    "Left" to Icons.AutoMirrored.Outlined.FormatAlignLeft,
                    "Centre" to Icons.Outlined.FormatAlignCenter,
                    "Wrap" to Icons.AutoMirrored.Outlined.WrapText,
                ),
                group("Number", "Currency" to Icons.Outlined.AttachMoney, "Percent" to Icons.Outlined.Percent),
                group("Cells", "Insert" to Icons.AutoMirrored.Outlined.PlaylistAdd, "Delete" to Icons.Outlined.Delete),
            ),
        ),
        RibbonTab(
            "Insert",
            listOf(group("Insert", "Chart" to Icons.Outlined.InsertChart, "Table" to Icons.Outlined.TableChart, "Function" to Icons.Outlined.Functions)),
        ),
        RibbonTab(
            "Formulas",
            listOf(group("Formulas", "AutoSum" to Icons.Outlined.Functions, "Calculate" to Icons.Outlined.Calculate)),
        ),
        RibbonTab(
            "Data",
            listOf(group("Data", "Sort" to Icons.AutoMirrored.Outlined.Sort, "Filter" to Icons.Outlined.FilterList, "Freeze" to Icons.Outlined.GridOn)),
        ),
        RibbonTab("View", listOf(group("Show", "Gridlines" to Icons.Outlined.GridOn), zoom)),
    )

    FileKind.Pdf -> listOf(
        RibbonTab(
            "Home",
            listOf(
                group("View", "Two pages" to Icons.Outlined.AutoStories, "Thumbnails" to Icons.Outlined.GridView),
                zoom,
                group("Find", "Search" to Icons.Outlined.Search),
            ),
        ),
        RibbonTab(
            "Annotate",
            listOf(
                group(
                    "Markup",
                    "Highlight" to Icons.Outlined.Highlight,
                    "Underline" to Icons.Outlined.FormatUnderlined,
                    "Strike" to Icons.Outlined.StrikethroughS,
                ),
                group("Notes", "Note" to Icons.Outlined.AddComment, "Pen" to Icons.Outlined.Draw),
            ),
        ),
        RibbonTab(
            "Pages",
            listOf(group("Organise", "Rotate" to Icons.AutoMirrored.Outlined.RotateRight, "Extract" to Icons.Outlined.ContentCut, "Merge" to Icons.AutoMirrored.Outlined.MergeType)),
        ),
        RibbonTab(
            "Fill & Sign",
            listOf(group("Fill", "Text" to Icons.Outlined.TextFields, "Signature" to Icons.Outlined.Draw, "Date" to Icons.Outlined.Today)),
        ),
        RibbonTab("View", listOf(group("Display", "Night mode" to Icons.Outlined.DarkMode), zoom)),
    )

    else -> listOf(
        RibbonTab("Home", listOf(history, clipboard, group("Find", "Search" to Icons.Outlined.Search))),
        RibbonTab("View", listOf(zoom)),
    )
}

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
                    .padding(horizontal = LeafSpacing.l, vertical = LeafSpacing.s + LeafSpacing.xxs),
            ) {
                Text(tab.title, style = MaterialTheme.typography.labelLarge, color = if (isSelected) primary else muted)
            }
        }
    }
}

/** The full ribbon panel for tablets: labelled buttons in titled groups. */
@Composable
internal fun RibbonPanel(tab: RibbonTab, onCommand: (String) -> Unit, modifier: Modifier = Modifier) {
    AnimatedContent(
        targetState = tab,
        contentKey = { it.title },
        transitionSpec = {
            (fadeIn(LeafMotion.standard()) + slideInVertically(LeafMotion.standard()) { it / 4 }) togetherWith
                fadeOut(LeafMotion.quick())
        },
        label = "ribbonPanel",
        modifier = modifier,
    ) { current ->
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = LeafSpacing.m, vertical = LeafSpacing.s),
            verticalAlignment = Alignment.Top,
        ) {
            current.groups.forEachIndexed { index, g ->
                if (index > 0) {
                    VerticalDivider(
                        Modifier
                            .height(68.dp)
                            .padding(horizontal = LeafSpacing.s),
                    )
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Row { g.commands.forEach { RibbonButton(it, onCommand) } }
                    Text(
                        g.title,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun RibbonButton(command: RibbonCommand, onCommand: (String) -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Column(
        Modifier
            .width(68.dp)
            .pressScale(interaction)
            .clip(MaterialTheme.shapes.small)
            .clickable(interactionSource = interaction, indication = ripple()) { onCommand(command.label) }
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(command.icon, contentDescription = null, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(LeafSpacing.xs))
        Text(command.label, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The phone toolbar's command strip: icon-only buttons for the selected tab. */
@Composable
internal fun CompactCommandRow(tab: RibbonTab, onCommand: (String) -> Unit, modifier: Modifier = Modifier) {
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
            current.groups.flatMap { it.commands }.forEach { command ->
                IconButton(onClick = { onCommand(command.label) }) {
                    Icon(command.icon, contentDescription = command.label)
                }
            }
        }
    }
}
