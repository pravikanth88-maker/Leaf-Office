package org.leafoffice.feature.workspace.text

import android.content.Context
import android.net.Uri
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.SaveAs
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.leafoffice.core.designsystem.theme.LeafSpacing
import org.leafoffice.feature.workspace.DocWindow
import org.leafoffice.feature.workspace.WorkspaceUi

private const val MAX_TEXT_BYTES = 2 * 1024 * 1024

private sealed interface TextLoadState {
    data object Loading : TextLoadState
    data class Loaded(val text: String, val truncated: Boolean) : TextLoadState
    data class Error(val message: String) : TextLoadState
}

@Composable
internal fun TextViewer(
    window: DocWindow,
    ui: WorkspaceUi,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var loadState by remember(window.doc.uri) { mutableStateOf<TextLoadState>(TextLoadState.Loading) }
    var editing by remember(window.doc.uri) { mutableStateOf(false) }
    var draft by remember(window.doc.uri) { mutableStateOf("") }
    var dirty by remember(window.doc.uri) { mutableStateOf(false) }
    var statusMessage by remember(window.doc.uri) { mutableStateOf<String?>(null) }

    LaunchedEffect(window.doc.uri) {
        loadState = TextLoadState.Loading
        val loaded = loadTextContent(context, window.doc.uri)
        loadState = loaded
        editing = false
        dirty = false
        statusMessage = null
        if (loaded is TextLoadState.Loaded) draft = loaded.text
    }

    val saveAsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain"),
    ) { targetUri ->
        if (targetUri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = writeTextBytes(context, targetUri, draft.toByteArray(Charsets.UTF_8))
            if (ok) {
                dirty = false
                statusMessage = "Saved copy"
            } else {
                statusMessage = "Could not write file"
            }
        }
    }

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
        when (val s = loadState) {
            TextLoadState.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            is TextLoadState.Error -> Text(
                s.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.align(Alignment.Center).padding(LeafSpacing.xl),
            )
            is TextLoadState.Loaded -> {
                val lines = remember(draft) { draft.split("\r\n", "\n", "\r") }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = paper,
                    contentColor = ink,
                    shadowElevation = 4.dp,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = LeafSpacing.l, vertical = LeafSpacing.m),
                ) {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                .padding(horizontal = LeafSpacing.m, vertical = LeafSpacing.xs),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "${lines.size} lines" + if (s.truncated) " (showing first 2 MB)" else "",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            if (statusMessage != null) {
                                Text(
                                    statusMessage!!,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(end = LeafSpacing.s),
                                )
                            }
                            if (!s.truncated) {
                                IconButton(onClick = { editing = !editing }, modifier = Modifier.size(32.dp)) {
                                    Icon(
                                        if (editing) Icons.Rounded.Visibility else Icons.Rounded.Edit,
                                        contentDescription = if (editing) "Read mode" else "Edit text",
                                        tint = if (editing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        scope.launch {
                                            val ok = writeTextBytes(context, Uri.parse(window.doc.uri), draft.toByteArray(Charsets.UTF_8))
                                            if (ok) {
                                                dirty = false
                                                statusMessage = "Saved"
                                            } else {
                                                saveAsLauncher.launch(window.doc.name)
                                            }
                                        }
                                    },
                                    modifier = Modifier.size(32.dp),
                                ) {
                                    Icon(
                                        Icons.Rounded.Save,
                                        contentDescription = "Save text",
                                        tint = if (dirty) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                IconButton(
                                    onClick = { saveAsLauncher.launch(window.doc.name) },
                                    modifier = Modifier.size(32.dp),
                                ) {
                                    Icon(Icons.Rounded.SaveAs, contentDescription = "Save As", modifier = Modifier.size(18.dp))
                                }
                            }
                        }

                        if (editing) {
                            BasicTextField(
                                value = draft,
                                onValueChange = {
                                    draft = it
                                    dirty = true
                                    statusMessage = null
                                },
                                textStyle = TextStyle(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = (13.5f * zoom).sp,
                                    lineHeight = (20f * zoom).sp,
                                    color = ink,
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .verticalScroll(rememberScrollState())
                                    .padding(LeafSpacing.m),
                            )
                        } else {
                            SelectionContainer(Modifier.weight(1f).fillMaxWidth()) {
                                LazyColumn(
                                    Modifier
                                        .fillMaxSize()
                                        .padding(horizontal = LeafSpacing.m, vertical = LeafSpacing.s),
                                ) {
                                    itemsIndexed(lines) { index, line ->
                                        Row(
                                            Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 1.dp),
                                            verticalAlignment = Alignment.Top,
                                        ) {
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

private suspend fun writeTextBytes(context: Context, uri: Uri, bytes: ByteArray): Boolean =
    withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) } ?: return@withContext false
            true
        }.getOrDefault(false)
    }

private suspend fun loadTextContent(context: Context, uriString: String): TextLoadState =
    withContext(Dispatchers.IO) {
        runCatching {
            val uri = Uri.parse(uriString)
            val stream = context.contentResolver.openInputStream(uri)
                ?: return@withContext TextLoadState.Error("Could not open this file.")
            stream.use { input ->
                val buffer = ByteArray(MAX_TEXT_BYTES + 1)
                var total = 0
                while (total < buffer.size) {
                    val read = input.read(buffer, total, buffer.size - total)
                    if (read <= 0) break
                    total += read
                }
                val truncated = total > MAX_TEXT_BYTES
                val length = if (truncated) MAX_TEXT_BYTES else total
                val raw = String(buffer, 0, length, Charsets.UTF_8).removePrefix("\uFEFF")
                TextLoadState.Loaded(raw, truncated)
            }
        }.getOrElse {
            TextLoadState.Error(it.message ?: "Failed to read text file.")
        }
    }
