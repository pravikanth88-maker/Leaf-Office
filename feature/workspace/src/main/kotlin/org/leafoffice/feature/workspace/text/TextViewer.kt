package org.leafoffice.feature.workspace.text

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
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

@Composable
internal fun TextViewer(
    window: DocWindow,
    ui: WorkspaceUi,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val session = remember(window.id) { ui.text(window) }
    LaunchedEffect(session) { session.load(context) }
    val command = LocalWorkspaceCommands.current
    val ribbon = LocalRibbonVisible.current

    val transform = rememberTransformableState { _, zoomChange, _, _ ->
        ui.setZoom(window.id, ui.zoomOf(window.id) * zoomChange)
    }
    val zoom = ui.zoomOf(window.id)
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val paper = if (dark) Color(0xFF171C19) else Color.White
    val ink = if (dark) Color(0xFFE3E7E3) else Color(0xFF1B1F1C)
    val lineNumColor = ink.copy(alpha = 0.42f)

    Box(
        modifier
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .transformable(transform),
    ) {
        when (val load = session.load) {
            TextSession.Load.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            is TextSession.Load.Error -> EditorMessage(load.message, Modifier.align(Alignment.Center))
            TextSession.Load.Ready -> {
                val text = session.draft.text
                val lines = remember(text) { text.split('\n') }
                Column(Modifier.fillMaxSize()) {
                    EditorBar(
                        info = buildString {
                            if (session.editing) append("Editing · ")
                            append("${lines.size} lines")
                            if (session.dirty) append(" · unsaved")
                        },
                        status = session.status,
                        hint = when {
                            session.truncated -> "Large file: showing the first 2 MB, read-only."
                            session.foreignEncoding && session.editing -> "Not UTF-8: Save makes a UTF-8 copy and leaves the original untouched."
                            else -> null
                        },
                    ) {
                        if (!ribbon && session.canEdit) {
                            if (session.editing) {
                                EditorBarButton(Icons.AutoMirrored.Rounded.Undo, "Undo", enabled = session.canUndo) {
                                    command(window.id, Cmd.Undo)
                                }
                                EditorBarButton(Icons.AutoMirrored.Rounded.Redo, "Redo", enabled = session.canRedo) {
                                    command(window.id, Cmd.Redo)
                                }
                            }
                            EditorBarButton(
                                if (session.editing) Icons.Rounded.Visibility else Icons.Rounded.Edit,
                                if (session.editing) "Read" else "Edit",
                                active = session.editing,
                            ) { command(window.id, Cmd.EditToggle) }
                            EditorSaveButtons(window.id, session, exports = emptyList())
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = paper,
                        contentColor = ink,
                        shadowElevation = 4.dp,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = LeafSpacing.l, vertical = LeafSpacing.m),
                    ) {
                        if (session.editing && session.canEdit) {
                            BasicTextField(
                                value = session.draft.value,
                                onValueChange = session::onValueChange,
                                textStyle = TextStyle(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = (13.5f * zoom).sp,
                                    lineHeight = (20f * zoom).sp,
                                    color = ink,
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(LeafSpacing.m),
                            )
                        } else {
                            SelectionContainer(Modifier.fillMaxSize()) {
                                LazyColumn(
                                    Modifier
                                        .fillMaxSize()
                                        .padding(horizontal = LeafSpacing.m, vertical = LeafSpacing.s),
                                ) {
                                    itemsIndexed(lines) { index, line ->
                                        Row(Modifier.fillMaxWidth().padding(vertical = 1.dp), verticalAlignment = Alignment.Top) {
                                            Text(
                                                text = "${index + 1}",
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = (12f * zoom).sp,
                                                color = lineNumColor,
                                                textAlign = TextAlign.End,
                                                modifier = Modifier.width((36f * zoom).dp),
                                            )
                                            Spacer(Modifier.width(LeafSpacing.m))
                                            Text(
                                                text = line.ifEmpty { " " },
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = (13.5f * zoom).sp,
                                                lineHeight = (20f * zoom).sp,
                                                color = ink,
                                                modifier = Modifier.weight(1f),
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
    }
}
