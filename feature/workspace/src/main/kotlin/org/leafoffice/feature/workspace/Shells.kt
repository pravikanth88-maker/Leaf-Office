package org.leafoffice.feature.workspace

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.leafoffice.core.designsystem.component.FileKindBadge
import org.leafoffice.core.designsystem.theme.LeafMotion
import org.leafoffice.core.designsystem.theme.LeafSpacing

private val chromeEnter = expandVertically(LeafMotion.standard()) + fadeIn(LeafMotion.standard())
private val chromeExit = shrinkVertically(LeafMotion.standard()) + fadeOut(LeafMotion.quick())

/**
 * Tablet: a full office suite. Title bar with document tabs and window controls, a ribbon, the
 * document, and a status bar. Maximize hides all chrome for distraction-free work.
 */
@Composable
internal fun TabletSuite(state: WorkspaceState, ui: WorkspaceUi, actions: WorkspaceActions) {
    val active = state.active ?: return
    val readerScroll = active.id in ui.readerScroll
    val tabs = remember(active.doc, readerScroll) { ribbonFor(active.doc, readerScroll) }
    val selected = ui.ribbonTab.coerceIn(0, (tabs.size - 1).coerceAtLeast(0))
    val chrome = !state.maximized
    val ribbon = chrome && tabs.isNotEmpty()
    val cmdState = actions.cmdState(active.id)

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            AnimatedVisibility(chrome, enter = chromeEnter, exit = chromeExit) {
                Column {
                    SuiteTitleBar(state, actions)
                    Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                        Column {
                            if (tabs.isNotEmpty()) {
                                RibbonBar(tabs, selected, onSelect = { ui.ribbonTab = it }, { actions.command(active.id, it) }, cmdState)
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            }
                        }
                    }
                }
            }
            CompositionLocalProvider(LocalRibbonVisible provides ribbon) {
                DocumentStage(
                    state,
                    ui,
                    Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    onCloseSplit = actions.closeSplit,
                )
            }
            AnimatedVisibility(chrome && !isBook(active.doc, readerScroll), enter = chromeEnter, exit = chromeExit) {
                Surface(color = MaterialTheme.colorScheme.surface) {
                    StatusBar(active, ui, Modifier.navigationBarsPadding())
                }
            }
        }
        FloatingControls(state.maximized, state, actions, Modifier.align(Alignment.TopEnd))
    }
}

/**
 * Phone: the document fills the screen. Title bar with window controls on top, tabs when more than
 * one document is open, and a thumb-reachable toolbar at the bottom.
 */
@Composable
internal fun PhoneWorkspace(state: WorkspaceState, ui: WorkspaceUi, actions: WorkspaceActions) {
    val active = state.active ?: return
    val readerScroll = active.id in ui.readerScroll
    val tabs = remember(active.doc, readerScroll) { ribbonFor(active.doc, readerScroll) }
    val selected = ui.ribbonTab.coerceIn(0, (tabs.size - 1).coerceAtLeast(0))
    val chrome = !state.maximized
    val ribbon = chrome && tabs.isNotEmpty()
    val cmdState = actions.cmdState(active.id)

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            AnimatedVisibility(chrome, enter = chromeEnter, exit = chromeExit) {
                Column(Modifier.statusBarsPadding()) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                            .padding(start = LeafSpacing.l, end = LeafSpacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FileKindBadge(active.doc.kind, size = 28.dp)
                        Spacer(Modifier.width(LeafSpacing.m))
                        Column(Modifier.weight(1f)) {
                            Text(active.doc.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            // Phones have no status bar, so unsaved work shows here.
                            val unsaved = ui.editor(active.id)?.dirty == true
                            Text(
                                if (unsaved) "Unsaved changes" else active.doc.detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (unsaved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        WindowControls(state.maximized, actions, onClose = { origin -> actions.close(active.id, origin) })
                    }
                    if (state.windows.size > 1) {
                        DocumentTabs(
                            state.windows,
                            state.activeId,
                            actions,
                            compact = true,
                            modifier = Modifier.padding(start = LeafSpacing.m, end = LeafSpacing.m, bottom = LeafSpacing.s),
                        )
                    }
                }
            }
            CompositionLocalProvider(LocalRibbonVisible provides ribbon) {
                DocumentStage(
                    state,
                    ui,
                    Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    onCloseSplit = actions.closeSplit,
                )
            }
            AnimatedVisibility(ribbon, enter = chromeEnter, exit = chromeExit) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                ) {
                    Column(
                        Modifier
                            .navigationBarsPadding()
                            .padding(vertical = LeafSpacing.s),
                    ) {
                        RibbonTabRow(tabs, selected, onSelect = { ui.ribbonTab = it }, Modifier.padding(horizontal = LeafSpacing.s))
                        CompactCommandRow(tabs[selected], { actions.command(active.id, it) }, cmdState)
                    }
                }
            }
        }
        FloatingControls(state.maximized, state, actions, Modifier.align(Alignment.TopEnd))
    }
}
