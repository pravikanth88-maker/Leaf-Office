package org.leafoffice.feature.workspace

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.leafoffice.core.designsystem.theme.LeafSpacing
import org.leafoffice.feature.workspace.editor.EditorSession

/**
 * True while a ribbon (tablet) or command bar (phone) shows this document's commands. The
 * viewers then keep their own toolbars to status only, so no command appears twice.
 */
internal val LocalRibbonVisible = compositionLocalOf { false }

/** Runs a [Cmd] on a document: the same entry point for the ribbon and the viewers' toolbars. */
internal val LocalWorkspaceCommands = staticCompositionLocalOf<(Long, Cmd) -> Unit> { { _, _ -> } }

/** The strip above a document: what it is, what just happened, and (without a ribbon) its commands. */
@Composable
internal fun EditorBar(
    info: String,
    status: String?,
    hint: String?,
    actions: @Composable RowScope.() -> Unit,
) {
    // With a ribbon or toolbar showing the commands, the strip only repeats what the title, tabs or
    // status bar already say, so it appears just for a status message or a hint.
    val ribbon = LocalRibbonVisible.current
    AnimatedVisibility(!ribbon || status != null || hint != null) {
        EditorBarContent(info, status, hint, actions)
    }
}

@Composable
private fun EditorBarContent(
    info: String,
    status: String?,
    hint: String?,
    actions: @Composable RowScope.() -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = LeafSpacing.m, end = LeafSpacing.xs, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    info,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(vertical = LeafSpacing.s),
                )
                if (status != null) {
                    Text(
                        status,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .widthIn(max = 260.dp)
                            .padding(horizontal = LeafSpacing.s),
                    )
                }
                actions()
            }
            AnimatedVisibility(hint != null) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = LeafSpacing.m, end = LeafSpacing.m, bottom = LeafSpacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Outlined.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        hint.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.padding(start = LeafSpacing.xs),
                    )
                }
            }
        }
    }
}

/** A toolbar icon button: 40 dp target, tinted when [active]. */
@Composable
internal fun EditorBarButton(
    icon: ImageVector,
    label: String,
    enabled: Boolean = true,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(40.dp),
        colors = if (active) {
            IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.primary)
        } else {
            IconButtonDefaults.iconButtonColors()
        },
    ) {
        Icon(icon, contentDescription = label, modifier = Modifier.size(20.dp))
    }
}

/** Save (or "Save a copy" when the original must stay untouched) plus a menu of copies and exports. */
@Composable
internal fun EditorSaveButtons(
    windowId: Long,
    session: EditorSession,
    exports: List<Cmd>,
    extra: List<Cmd> = emptyList(),
) {
    val command = LocalWorkspaceCommands.current
    if (session.busy) {
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        }
    } else {
        val spec = if (session.saveTarget != null) Cmd.Save.spec else Cmd.SaveCopy.spec
        EditorBarButton(spec.icon, spec.label, active = session.dirty) {
            command(windowId, if (session.saveTarget != null) Cmd.Save else Cmd.SaveCopy)
        }
    }
    var open by remember { mutableStateOf(false) }
    Box {
        EditorBarButton(Icons.Rounded.MoreVert, "More") { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            val items = buildList {
                addAll(extra)
                if (session.saveTarget != null) add(Cmd.SaveCopy)
                addAll(exports)
            }
            items.forEach { cmd ->
                val spec = cmd.spec
                DropdownMenuItem(
                    text = { Text(spec.longLabel) },
                    leadingIcon = { Icon(spec.icon, contentDescription = null) },
                    onClick = {
                        open = false
                        command(windowId, cmd)
                    },
                )
            }
        }
    }
}

/** A friendly message in place of a document that can't be shown. */
@Composable
internal fun EditorMessage(message: String, modifier: Modifier = Modifier) {
    Text(
        message,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = modifier
            .widthIn(max = 420.dp)
            .padding(LeafSpacing.xl),
    )
}
