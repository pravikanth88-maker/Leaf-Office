package org.leafoffice.feature.workspace.doc

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FormatQuote
import androidx.compose.material.icons.rounded.Title
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import org.leafoffice.feature.workspace.ai.WordAiSheet
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.leafoffice.core.designsystem.theme.LeafSpacing
import org.leafoffice.feature.workspace.input.leafStylusHandwriting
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
internal fun WordViewer(
    window: DocWindow,
    ui: WorkspaceUi,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val session = remember(window.id) { ui.word(window) }
    LaunchedEffect(session) { session.load(context) }
    val command = LocalWorkspaceCommands.current
    val ribbon = LocalRibbonVisible.current
    var aiOpen by remember { mutableStateOf(false) }

    val transform = rememberTransformableState { _, zoomChange, _, _ ->
        ui.setZoom(window.id, ui.zoomOf(window.id) * zoomChange)
    }
    val zoom = ui.zoomOf(window.id)
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val paper = if (dark) Color(0xFF1F2521) else Color.White
    val ink = if (dark) Color(0xFFE3E7E3) else Color(0xFF1B1F1C)

    Box(
        modifier
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .transformable(transform),
    ) {
        when (val load = session.load) {
            WordSession.Load.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            is WordSession.Load.Error -> EditorMessage(load.message, Modifier.align(Alignment.Center))
            WordSession.Load.Ready -> {
                if (aiOpen) WordAiSheet(session) { aiOpen = false }
                val text = session.draft.text
                val wordCount = remember(text) { wordCount(text) }
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                    EditorBar(
                        info = buildString {
                            if (session.editing) append("Editing · ")
                            append("$wordCount words")
                            if (session.dirty) append(" · unsaved")
                        },
                        status = session.status,
                        hint = if (session.editing && session.keepsOriginal) {
                            "Text, tables and pictures are kept, not formatting: Save makes a .docx copy and leaves the original untouched."
                        } else null,
                    ) {
                        if (!ribbon) {
                            if (session.editing) {
                                val prefix = session.currentLinePrefix()
                                EditorBarButton(Icons.Rounded.Title, "Heading", active = prefix == HEADING_PREFIX) {
                                    command(window.id, Cmd.Heading)
                                }
                                EditorBarButton(Icons.AutoMirrored.Rounded.FormatListBulleted, "Bullet", active = prefix == BULLET_PREFIX) {
                                    command(window.id, Cmd.Bullet)
                                }
                                EditorBarButton(Icons.Rounded.FormatQuote, "Quote", active = prefix == QUOTE_PREFIX) {
                                    command(window.id, Cmd.Quote)
                                }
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
                            EditorSaveButtons(window.id, session, exports = listOf(Cmd.ExportPdf, Cmd.ExportText))
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = paper,
                        contentColor = ink,
                        shadowElevation = 6.dp,
                        modifier = Modifier
                            .weight(1f)
                            .widthIn(max = 820.dp)
                            .fillMaxWidth()
                            .padding(horizontal = LeafSpacing.l, vertical = LeafSpacing.m),
                    ) {
                        if (session.editing) {
                            BasicTextField(
                                value = session.draft.value,
                                onValueChange = session::onValueChange,
                                textStyle = TextStyle(
                                    color = ink,
                                    fontSize = (15f * zoom).sp,
                                    lineHeight = (23f * zoom).sp,
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(LeafSpacing.xl)
                                    .leafStylusHandwriting { },
                            )
                        } else {
                            // Lazy, so long documents open and scroll without laying out every line.
                            val lines = remember(text) { text.split('\n') }
                            SelectionContainer {
                                LazyColumn(
                                    Modifier.fillMaxSize(),
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(LeafSpacing.xl),
                                ) {
                                    itemsIndexed(lines) { _, line ->
                                        val picture = pictureName(line, session.pictures)
                                        when {
                                            picture != null -> DocPicture(session.pictures.getValue(picture), session.images[picture], zoom)
                                            line.startsWith(TABLE_PREFIX) -> DocTableRow(tableCells(line), ink, zoom)
                                            else -> DocLine(line, ink, zoom)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                SmallFloatingActionButton(
                    onClick = { aiOpen = true },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(LeafSpacing.l),
                ) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = "Ask local AI")
                }
            }
        }
    }
}

@Composable
private fun DocLine(line: String, ink: Color, zoom: Float) {
    val isHeading = line.startsWith(HEADING_PREFIX)
    val isQuote = line.startsWith(QUOTE_PREFIX)
    val clean = line.removePrefix(HEADING_PREFIX).removePrefix(QUOTE_PREFIX)
    if (clean.isBlank()) {
        Spacer(Modifier.height((10f * zoom).dp))
        return
    }
    Text(
        clean,
        fontSize = ((if (isHeading) 20f else 15f) * zoom).sp,
        lineHeight = ((if (isHeading) 28f else 23f) * zoom).sp,
        fontWeight = if (isHeading) FontWeight.SemiBold else FontWeight.Normal,
        fontStyle = if (isQuote) FontStyle.Italic else FontStyle.Normal,
        color = if (isQuote) ink.copy(alpha = 0.78f) else ink,
        modifier = Modifier
            .then(if (isQuote) Modifier.padding(start = LeafSpacing.m) else Modifier)
            .padding(bottom = (6f * zoom).dp),
    )
}

@Composable
private fun DocTableRow(cells: List<String>, ink: Color, zoom: Float) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        cells.forEach { cell ->
            Text(
                cell,
                fontSize = (13f * zoom).sp,
                lineHeight = (18f * zoom).sp,
                color = ink,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .border(0.5.dp, ink.copy(alpha = 0.35f))
                    .padding(horizontal = 6.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun DocPicture(image: DocImage, bytes: ByteArray?, zoom: Float) {
    val bitmap = remember(bytes) {
        bytes?.let {
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1600) sample *= 2
            runCatching {
                android.graphics.BitmapFactory.decodeByteArray(
                    it, 0, it.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample },
                )?.asImageBitmap()
            }.getOrNull()
        }
    }
    if (bitmap == null) {
        Text("[Picture: ${image.name}]", fontStyle = FontStyle.Italic, modifier = Modifier.padding(vertical = 4.dp))
        return
    }
    val (w, _) = pictureSizePt(image, bytes)
    Image(
        bitmap,
        contentDescription = image.name,
        contentScale = ContentScale.Fit,
        modifier = Modifier
            .padding(vertical = (6f * zoom).dp)
            .widthIn(max = (w * 1.33f * zoom).dp)
            .fillMaxWidth()
            .aspectRatio(bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1)),
    )
}