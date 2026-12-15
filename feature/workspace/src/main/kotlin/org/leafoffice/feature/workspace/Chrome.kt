package org.leafoffice.feature.workspace

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CropSquare
import androidx.compose.material.icons.rounded.FilterNone
import androidx.compose.material.icons.rounded.Minimize
import androidx.compose.material.icons.rounded.VerticalSplit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.leafoffice.core.designsystem.component.FileKindBadge
import org.leafoffice.core.designsystem.component.LeafMark
import org.leafoffice.core.designsystem.theme.LeafMotion
import org.leafoffice.core.designsystem.theme.LeafSpacing
import org.leafoffice.core.model.FileKind
import org.leafoffice.feature.workspace.doc.WordSession
import org.leafoffice.feature.workspace.doc.wordCount
import org.leafoffice.feature.workspace.sheet.SheetSession
import org.leafoffice.feature.workspace.sheet.SheetWriter
import org.leafoffice.feature.workspace.text.TextSession
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import kotlin.math.roundToInt

/** Minimize, maximize/restore and close. Close reports where it sits, so the fire starts there. */
@Composable
internal fun WindowControls(
    maximized: Boolean,
    actions: WorkspaceActions,
    onClose: (Offset) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = actions.minimize) {
            Icon(Icons.Rounded.Minimize, contentDescription = "Minimize")
        }
        IconButton(onClick = actions.toggleMaximize) {
            Icon(
                if (maximized) Icons.Rounded.FilterNone else Icons.Rounded.CropSquare,
                contentDescription = if (maximized) "Restore" else "Maximize",
            )
        }
        var center by remember { mutableStateOf(Offset.Unspecified) }
        IconButton(
            onClick = { onClose(center) },
            modifier = Modifier.onGloballyPositioned { center = it.boundsInRoot().center },
        ) {
            Icon(Icons.Rounded.Close, contentDescription = "Close", tint = MaterialTheme.colorScheme.error)
        }
    }
}

/** Open documents as tabs: Office/browser style on tablets, pill chips on phones. */
@Composable
internal fun DocumentTabs(
    windows: List<DocWindow>,
    activeId: Long?,
    actions: WorkspaceActions,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(if (compact) LeafSpacing.s else LeafSpacing.xxs),
        verticalAlignment = Alignment.Bottom,
    ) {
        items(windows, key = { it.id }) { window ->
            DocumentTab(
                window = window,
                selected = window.id == activeId,
                compact = compact,
                canSplit = windows.size > 1 && window.id != activeId,
                unsaved = actions.hasUnsavedWork(window.id),
                onClick = { actions.activate(window.id) },
                onSplit = { actions.toggleSplit(window.id) },
                onClose = { origin -> actions.close(window.id, origin) },
                modifier = Modifier.animateItem(
                    fadeInSpec = LeafMotion.standard(),
                    placementSpec = LeafMotion.emphasized(),
                    fadeOutSpec = LeafMotion.standard(),
                ),
            )
        }
    }
}

@Composable
private fun DocumentTab(
    window: DocWindow,
    selected: Boolean,
    compact: Boolean,
    canSplit: Boolean,
    unsaved: Boolean,
    onClick: () -> Unit,
    onSplit: () -> Unit,
    onClose: (Offset) -> Unit,
    modifier: Modifier = Modifier,
) {
    val selectedColor = if (compact) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface
    val background by animateColorAsState(
        if (selected) selectedColor else Color.Transparent,
        LeafMotion.standard(),
        label = "tabBackground",
    )
    val shape = if (compact) RoundedCornerShape(50) else RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)
    Row(
        modifier
            .clip(shape)
            .background(background)
            .clickable(onClick = onClick)
            .padding(start = LeafSpacing.m, end = LeafSpacing.xxs, top = LeafSpacing.xxs, bottom = LeafSpacing.xxs)
            .widthIn(max = 240.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FileKindBadge(window.doc.kind, size = 22.dp)
        Spacer(Modifier.width(LeafSpacing.s))
        Text(
            window.doc.name,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (unsaved) {
            // Unsaved changes, as in desktop editors.
            Box(
                Modifier
                    .padding(start = LeafSpacing.xs)
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
                    .semantics { contentDescription = "Unsaved changes" },
            )
        }
        if (canSplit && !compact) {
            IconButton(
                onClick = onSplit,
                modifier = Modifier.size(28.dp),
            ) {
                Icon(
                    Icons.Rounded.VerticalSplit,
                    contentDescription = "Split screen with ${window.doc.name}",
                    modifier = Modifier.size(15.dp),
                )
            }
        }
        var center by remember { mutableStateOf(Offset.Unspecified) }
        IconButton(
            onClick = { onClose(center) },
            modifier = Modifier
                .size(32.dp)
                .onGloballyPositioned { center = it.boundsInRoot().center },
        ) {
            Icon(Icons.Rounded.Close, contentDescription = "Close ${window.doc.name}", modifier = Modifier.size(16.dp))
        }
    }
}

/** Tablet title bar: app name, document tabs, window controls. */
@Composable
internal fun SuiteTitleBar(state: WorkspaceState, actions: WorkspaceActions, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .height(46.dp)
            .padding(start = LeafSpacing.l, end = LeafSpacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The logo: the leaf stands for "Leaf", so the name reads "🍃 Office".
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .padding(end = LeafSpacing.l)
                .semantics(mergeDescendants = true) { contentDescription = "Leaf Office" },
        ) {
            LeafMark(Modifier.size(22.dp))
            Spacer(Modifier.width(4.dp))
            Text(
                "Office",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clearAndSetSemantics { },
            )
        }
        DocumentTabs(
            state.windows,
            state.activeId,
            actions,
            compact = false,
            modifier = Modifier
                .weight(1f)
                .align(Alignment.Bottom),
        )
        val activeId = state.activeId
        WindowControls(state.maximized, actions, onClose = { origin -> activeId?.let { actions.close(it, origin) } })
    }
}

/** Tablet status bar with a working zoom slider. */
@Composable
internal fun StatusBar(window: DocWindow, ui: WorkspaceUi, modifier: Modifier = Modifier) {
    val zoom = ui.zoomOf(window.id)
    Row(
        modifier
            .fillMaxWidth()
            .height(36.dp)
            .padding(horizontal = LeafSpacing.l),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val pdf = ui.pdfViewerOrNull(window.id)
        val editor = ui.editor(window.id)
        Text(
            when {
                window.doc.kind == FileKind.Pdf && !window.doc.readingMode ->
                    pdf?.layout?.let { "Page ${pdf.currentPage + 1} of ${it.pageCount}" } ?: "PDF"
                editor is SheetSession && editor.isLoaded ->
                    "${editor.sheet.name} · ${SheetWriter.columnLabel(editor.selectedCol)}${editor.selectedRow + 1}"
                editor is WordSession && editor.isLoaded -> "${wordCount(editor.draft.text)} words"
                editor is TextSession && editor.isLoaded -> "${editor.draft.text.count { it == '\n' } + 1} lines"
                else -> window.doc.detail
            } + if (editor?.dirty == true) " · Unsaved changes" else "",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.weight(1f))
        Text(
            "${(zoom * 100).roundToInt()}%",
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.width(52.dp),
        )
        @Suppress("DEPRECATION") // the SliderState overload adds state syncing for no benefit here
        Slider(
            value = zoom,
            onValueChange = { ui.setZoom(window.id, it) },
            valueRange = MIN_ZOOM..MAX_ZOOM,
            modifier = Modifier.width(200.dp),
        )
    }
}

/** In focus mode, a small floating pill keeps the window controls within reach. */
@Composable
internal fun FloatingControls(
    visible: Boolean,
    state: WorkspaceState,
    actions: WorkspaceActions,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(LeafMotion.standard()) + scaleIn(LeafMotion.emphasized(), initialScale = 0.7f),
        exit = fadeOut(LeafMotion.quick()) + scaleOut(LeafMotion.quick(), targetScale = 0.7f),
        modifier = modifier.padding(LeafSpacing.l),
    ) {
        Surface(
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.94f),
            shadowElevation = 8.dp,
        ) {
            val activeId = state.activeId
            WindowControls(maximized = true, actions = actions, onClose = { o -> activeId?.let { actions.close(it, o) } })
        }
    }
}
