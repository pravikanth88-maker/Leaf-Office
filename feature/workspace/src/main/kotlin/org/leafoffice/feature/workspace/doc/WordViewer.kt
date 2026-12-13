package org.leafoffice.feature.workspace.doc

import android.content.Context
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FormatQuote
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.SaveAs
import androidx.compose.material.icons.rounded.Title
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.leafoffice.core.designsystem.theme.LeafSpacing
import org.leafoffice.feature.workspace.DocWindow
import org.leafoffice.feature.workspace.WorkspaceUi

private sealed interface WordLoadState {
    data object Loading : WordLoadState
    data class Loaded(val text: String, val headingIndices: Set<Int>) : WordLoadState
    data class Error(val message: String) : WordLoadState
}

@Composable
internal fun WordViewer(
    window: DocWindow,
    ui: WorkspaceUi,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var loadState by remember(window.doc.uri) { mutableStateOf<WordLoadState>(WordLoadState.Loading) }
    var editing by remember(window.doc.uri) { mutableStateOf(false) }
    var draft by remember(window.doc.uri) { mutableStateOf("") }
    var dirty by remember(window.doc.uri) { mutableStateOf(false) }
    var statusMessage by remember(window.doc.uri) { mutableStateOf<String?>(null) }
    var exportMenuOpen by remember { mutableStateOf(false) }
    val undoStack = remember(window.doc.uri) { mutableStateListOf<String>() }
    val redoStack = remember(window.doc.uri) { mutableStateListOf<String>() }

    LaunchedEffect(window.doc.uri) {
        loadState = WordLoadState.Loading
        val loaded = loadWordDocument(context, window.doc.uri)
        loadState = loaded
        editing = false
        dirty = false
        statusMessage = null
        undoStack.clear()
        redoStack.clear()
        if (loaded is WordLoadState.Loaded) draft = loaded.text
    }

    fun updateDraft(next: String) {
        if (next == draft) return
        undoStack.add(draft)
        if (undoStack.size > 50) undoStack.removeAt(0)
        redoStack.clear()
        draft = next
        dirty = true
        statusMessage = null
    }

    fun undo() {
        val prev = undoStack.removeLastOrNull() ?: return
        redoStack.add(draft)
        draft = prev
        dirty = true
    }

    fun redo() {
        val next = redoStack.removeLastOrNull() ?: return
        undoStack.add(draft)
        draft = next
        dirty = true
    }

    val saveDocxLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
    ) { targetUri ->
        if (targetUri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = writeWordBytes(context, targetUri, buildDocxFromDraft(draft))
            if (ok) {
                dirty = false
                statusMessage = "Saved .docx"
            } else {
                statusMessage = "Could not write file"
            }
        }
    }

    val exportTxtLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain"),
    ) { targetUri ->
        if (targetUri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = writeWordBytes(context, targetUri, draft.toByteArray(Charsets.UTF_8))
            statusMessage = if (ok) "Exported .txt" else "Export failed"
        }
    }

    val exportPdfLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf"),
    ) { targetUri ->
        if (targetUri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = exportDraftToPdf(context, draft, targetUri)
            statusMessage = if (ok) "Exported .pdf" else "Export failed"
        }
    }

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
        when (val s = loadState) {
            WordLoadState.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            is WordLoadState.Error -> Text(
                s.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.align(Alignment.Center).padding(LeafSpacing.xl),
            )
            is WordLoadState.Loaded -> {
                val wordCount = remember(draft) {
                    draft.trim().takeIf { it.isNotEmpty() }?.split(Regex("\\s+"))?.size ?: 0
                }
                Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, tonalElevation = 2.dp) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = LeafSpacing.s, vertical = LeafSpacing.xs),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                if (editing) "Editing · $wordCount words" else "$wordCount words",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f).padding(start = LeafSpacing.xs),
                            )
                            if (statusMessage != null) {
                                Text(
                                    statusMessage!!,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(end = LeafSpacing.s),
                                )
                            }
                            if (editing) {
                                IconButton(
                                    onClick = { updateDraft(toggleLastLinePrefix(draft, "# ")) },
                                    modifier = Modifier.size(34.dp),
                                ) {
                                    Icon(Icons.Rounded.Title, contentDescription = "Toggle heading")
                                }
                                IconButton(
                                    onClick = { updateDraft(toggleLastLinePrefix(draft, "• ")) },
                                    modifier = Modifier.size(34.dp),
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.FormatListBulleted, contentDescription = "Toggle bullet")
                                }
                                IconButton(
                                    onClick = { updateDraft(toggleLastLinePrefix(draft, "> ")) },
                                    modifier = Modifier.size(34.dp),
                                ) {
                                    Icon(Icons.Rounded.FormatQuote, contentDescription = "Toggle quote")
                                }
                                IconButton(onClick = ::undo, enabled = undoStack.isNotEmpty(), modifier = Modifier.size(34.dp)) {
                                    Icon(Icons.AutoMirrored.Rounded.Undo, contentDescription = "Undo")
                                }
                                IconButton(onClick = ::redo, enabled = redoStack.isNotEmpty(), modifier = Modifier.size(34.dp)) {
                                    Icon(Icons.AutoMirrored.Rounded.Redo, contentDescription = "Redo")
                                }
                            }
                            IconButton(onClick = { editing = !editing }, modifier = Modifier.size(34.dp)) {
                                Icon(
                                    if (editing) Icons.Rounded.Visibility else Icons.Rounded.Edit,
                                    contentDescription = if (editing) "Preview mode" else "Edit document",
                                    tint = if (editing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(
                                onClick = {
                                    scope.launch {
                                        val bytes = buildDocxFromDraft(draft)
                                        val ok = writeWordBytes(context, Uri.parse(window.doc.uri), bytes)
                                        if (ok) {
                                            dirty = false
                                            statusMessage = "Saved"
                                        } else {
                                            saveDocxLauncher.launch(window.doc.name.substringBeforeLast('.') + ".docx")
                                        }
                                    }
                                },
                                modifier = Modifier.size(34.dp),
                            ) {
                                Icon(
                                    Icons.Rounded.Save,
                                    contentDescription = "Save document",
                                    tint = if (dirty) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Box {
                                IconButton(onClick = { exportMenuOpen = true }, modifier = Modifier.size(34.dp)) {
                                    Icon(Icons.Rounded.MoreVert, contentDescription = "Save As / Export")
                                }
                                DropdownMenu(expanded = exportMenuOpen, onDismissRequest = { exportMenuOpen = false }) {
                                    val baseName = window.doc.name.substringBeforeLast('.')
                                    DropdownMenuItem(
                                        text = { Text("Save As .docx") },
                                        leadingIcon = { Icon(Icons.Rounded.SaveAs, contentDescription = null) },
                                        onClick = {
                                            exportMenuOpen = false
                                            saveDocxLauncher.launch("$baseName.docx")
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Export as .pdf") },
                                        leadingIcon = { Icon(Icons.Rounded.PictureAsPdf, contentDescription = null) },
                                        onClick = {
                                            exportMenuOpen = false
                                            exportPdfLauncher.launch("$baseName.pdf")
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Export as .txt") },
                                        onClick = {
                                            exportMenuOpen = false
                                            exportTxtLauncher.launch("$baseName.txt")
                                        },
                                    )
                                }
                            }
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
                        val scroll = rememberScrollState()
                        if (editing) {
                            BasicTextField(
                                value = draft,
                                onValueChange = ::updateDraft,
                                textStyle = TextStyle(
                                    color = ink,
                                    fontSize = (15f * zoom).sp,
                                    lineHeight = (23f * zoom).sp,
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(scroll)
                                    .padding(LeafSpacing.xl),
                            )
                        } else {
                            val lines = remember(draft) { draft.split('\n') }
                            Column(
                                Modifier
                                    .fillMaxSize()
                                    .verticalScroll(scroll)
                                    .padding(LeafSpacing.xl),
                            ) {
                                lines.forEachIndexed { index, line ->
                                    val isHeading = index in s.headingIndices || line.startsWith("# ")
                                    val isQuote = line.startsWith("> ")
                                    val clean = line.removePrefix("# ").removePrefix("> ")
                                    if (clean.isEmpty()) {
                                        Spacer(Modifier.height((10f * zoom).dp))
                                    } else {
                                        Text(
                                            clean,
                                            fontSize = ((if (isHeading) 20f else 15f) * zoom).sp,
                                            lineHeight = ((if (isHeading) 28f else 23f) * zoom).sp,
                                            fontWeight = if (isHeading) FontWeight.SemiBold else FontWeight.Normal,
                                            fontStyle = if (isQuote) FontStyle.Italic else FontStyle.Normal,
                                            color = if (isQuote) ink.copy(alpha = 0.78f) else ink,
                                            modifier = if (isQuote) Modifier.padding(start = LeafSpacing.m) else Modifier,
                                        )
                                        Spacer(Modifier.height((6f * zoom).dp))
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

private fun toggleLastLinePrefix(text: String, prefix: String): String {
    val lines = text.split('\n').toMutableList()
    if (lines.isEmpty()) return prefix
    val last = lines.last()
    lines[lines.lastIndex] = if (last.startsWith(prefix)) last.removePrefix(prefix) else prefix + last
    return lines.joinToString("\n")
}

private fun buildDocxFromDraft(draft: String): ByteArray {
    val paragraphs = draft.split('\n').map { line ->
        if (line.startsWith("# ")) DocParagraph(line.removePrefix("# "), isHeading = true)
        else DocParagraph(line, isHeading = false)
    }
    return DocxCodec.toDocxBytes(paragraphs)
}

private suspend fun exportDraftToPdf(context: Context, draft: String, outUri: Uri): Boolean =
    withContext(Dispatchers.IO) {
        runCatching {
            val pdf = PdfDocument()
            try {
                val pageW = 595
                val pageH = 842
                val margin = 48
                val contentW = pageW - margin * 2
                val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.BLACK
                    textSize = 12f
                }
                val layout = StaticLayout.Builder.obtain(draft, 0, draft.length, paint, contentW)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setLineSpacing(4f, 1.15f)
                    .build()

                val maxPageContentH = pageH - margin * 2
                var lineIdx = 0
                var pageNum = 1
                while (lineIdx < layout.lineCount) {
                    val page = pdf.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNum++).create())
                    val canvas = page.canvas
                    val startY = layout.getLineTop(lineIdx)
                    var endLine = lineIdx
                    while (endLine < layout.lineCount && layout.getLineBottom(endLine) - startY <= maxPageContentH) {
                        endLine++
                    }
                    if (endLine == lineIdx) endLine++
                    canvas.save()
                    canvas.translate(margin.toFloat(), margin.toFloat() - startY)
                    canvas.clipRect(0, startY, contentW, layout.getLineBottom(endLine - 1))
                    layout.draw(canvas)
                    canvas.restore()
                    pdf.finishPage(page)
                    lineIdx = endLine
                }

                context.contentResolver.openOutputStream(outUri, "wt")?.use { pdf.writeTo(it) } ?: return@withContext false
                true
            } finally {
                pdf.close()
            }
        }.getOrDefault(false)
    }

private suspend fun writeWordBytes(context: Context, uri: Uri, bytes: ByteArray): Boolean =
    withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) } ?: return@withContext false
            true
        }.getOrDefault(false)
    }

private suspend fun loadWordDocument(context: Context, uriString: String): WordLoadState =
    withContext(Dispatchers.IO) {
        runCatching {
            val uri = Uri.parse(uriString)
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return@withContext WordLoadState.Error("Could not open this document.")
            val paragraphs = DocxCodec.parse(bytes)
            if (paragraphs.isEmpty()) {
                return@withContext WordLoadState.Error(
                    "Legacy binary .doc is not supported yet; .docx and .odt are supported.",
                )
            }
            val headings = paragraphs.mapIndexedNotNull { i, p -> if (p.isHeading) i else null }.toSet()
            val text = paragraphs.joinToString("\n") { p -> if (p.isHeading) "# ${p.text}" else p.text }
            WordLoadState.Loaded(text, headings)
        }.getOrElse {
            WordLoadState.Error(it.message ?: "Failed to read document.")
        }
    }
