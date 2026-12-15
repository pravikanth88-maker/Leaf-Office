package org.leafoffice.feature.workspace.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.leafoffice.core.pdf.PdfDocument
import java.io.OutputStream
import kotlin.math.min
import kotlin.math.roundToInt

private const val STRIP_HEIGHT_PX = 512

internal fun parsePageRange(spec: String, pageCount: Int): List<Int> {
    if (pageCount <= 0) return emptyList()
    val clean = spec.trim().lowercase()
    if (clean.isEmpty() || clean == "all") return (0 until pageCount).toList()
    val out = linkedSetOf<Int>()
    for (part in clean.split(',')) {
        val token = part.trim()
        if ('-' in token) {
            val bounds = token.split('-')
            val a = bounds.getOrNull(0)?.trim()?.toIntOrNull()
            val b = bounds.getOrNull(1)?.trim()?.toIntOrNull()
            if (a != null && b != null) {
                val lo = minOf(a, b).coerceIn(1, pageCount)
                val hi = maxOf(a, b).coerceIn(1, pageCount)
                for (p in lo..hi) out.add(p - 1)
            }
        } else {
            token.toIntOrNull()?.takeIf { it in 1..pageCount }?.let { out.add(it - 1) }
        }
    }
    return out.toList()
}

internal suspend fun exportPdfPageAsPng(
    doc: PdfDocument,
    pageIndex: Int,
    dpi: Int,
    out: OutputStream,
) = withContext(Dispatchers.IO) {
    val size = doc.pageSizes[pageIndex]
    val scale = dpi / 72f
    val widthPx = (size.width * scale).roundToInt().coerceAtLeast(1)
    val heightPx = (size.height * scale).roundToInt().coerceAtLeast(1)

    val stripBmp = Bitmap.createBitmap(widthPx, min(STRIP_HEIGHT_PX, heightPx), Bitmap.Config.ARGB_8888)
    val pixels = IntArray(widthPx * stripBmp.height)
    val writer = PngStreamWriter(out, widthPx, heightPx)
    try {
        writer.writeHeader()
        var y = 0
        while (y < heightPx) {
            currentCoroutineContext().ensureActive()
            val h = min(STRIP_HEIGHT_PX, heightPx - y)
            val targetBmp = if (h == stripBmp.height) stripBmp else Bitmap.createBitmap(widthPx, h, Bitmap.Config.ARGB_8888)
            try {
                doc.renderRegion(pageIndex, scale, Rect(0, y, widthPx, y + h), targetBmp)
                targetBmp.getPixels(pixels, 0, widthPx, 0, 0, widthPx, h)
                writer.writeArgbStrip(pixels, h)
            } finally {
                if (targetBmp !== stripBmp) targetBmp.recycle()
            }
            y += h
        }
        writer.finish()
    } finally {
        stripBmp.recycle()
    }
}

@Composable
internal fun PdfImageExportDialog(
    doc: PdfDocument,
    baseName: String,
    currentPage: Int,
    onDone: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf("current") }
    var rangeText by remember { mutableStateOf("1-${doc.pageCount}") }
    var dpi by remember { mutableIntStateOf(300) }
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var activeJob by remember { mutableStateOf<Job?>(null) }

    val pages = remember(mode, rangeText, currentPage, doc.pageCount) {
        when (mode) {
            "current" -> listOf(currentPage.coerceIn(0, doc.pageCount - 1))
            "all" -> (0 until doc.pageCount).toList()
            else -> parsePageRange(rangeText, doc.pageCount)
        }
    }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        if (treeUri == null || pages.isEmpty()) return@rememberLauncherForActivityResult
        activeJob = scope.launch {
            var exported = 0
            try {
                val parentDocId = DocumentsContract.getTreeDocumentId(treeUri)
                val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
                for ((idx, pageIdx) in pages.withIndex()) {
                    progress = (idx + 1) to pages.size
                    val fileName = "$baseName-p${(pageIdx + 1).toString().padStart(3, '0')}.png"
                    val outUri = withContext(Dispatchers.IO) {
                        DocumentsContract.createDocument(context.contentResolver, parentDocUri, "image/png", fileName)
                    } ?: continue
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(outUri)?.use { os ->
                            exportPdfPageAsPng(doc, pageIdx, dpi, os)
                        }
                    }
                    exported++
                }
                onDone("Exported $exported PNG(s) at $dpi DPI")
                onDismiss()
            } catch (_: CancellationException) {
                onDone("PNG export cancelled")
                onDismiss()
            } catch (_: Exception) {
                onDone("Couldn't export all PNG pages")
                onDismiss()
            } finally {
                progress = null
                activeJob = null
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (activeJob == null) onDismiss() },
        title = { Text("Export pages as PNG") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = mode == "current", onClick = { mode = "current" }, label = { Text("Current") })
                    FilterChip(selected = mode == "all", onClick = { mode = "all" }, label = { Text("All (${doc.pageCount})") })
                    FilterChip(selected = mode == "range", onClick = { mode = "range" }, label = { Text("Range") })
                }
                if (mode == "range") {
                    OutlinedTextField(
                        value = rangeText,
                        onValueChange = { rangeText = it },
                        label = { Text("Pages (e.g. 1-3,7)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(150, 300, 600).forEach { d ->
                        FilterChip(selected = dpi == d, onClick = { dpi = d }, label = { Text("$d DPI") })
                    }
                }
                progress?.let { (done, total) ->
                    LinearProgressIndicator(
                        progress = { done.toFloat() / total.coerceAtLeast(1) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("Exporting page $done of $total...")
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { folderPicker.launch(null) },
                enabled = activeJob == null && pages.isNotEmpty(),
            ) {
                Text("Choose folder")
            }
        },
        dismissButton = {
            TextButton(onClick = {
                activeJob?.cancel()
                onDismiss()
            }) {
                Text("Cancel")
            }
        },
    )
}
