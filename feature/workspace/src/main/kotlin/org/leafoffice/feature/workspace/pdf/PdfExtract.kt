package org.leafoffice.feature.workspace.pdf

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.leafoffice.core.engine.PdfContents
import org.leafoffice.core.engine.PdfPasswordException
import org.leafoffice.core.engine.ffi.ImageFormat
import org.leafoffice.core.model.DocumentRef
import org.leafoffice.core.model.FileKind
import org.leafoffice.feature.workspace.sheet.CellRef
import org.leafoffice.feature.workspace.sheet.CellStyle
import org.leafoffice.feature.workspace.sheet.SheetTable
import org.leafoffice.feature.workspace.sheet.SheetWriter
import java.io.File

private const val XLSX_MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

/** Pictures smaller than this on both sides are icons, bullets and rules, skipped by default. */
private const val SMALL_PICTURE_PX = 64

/** Copies the PDF to app storage so the Rust core can read it as a file. */
private suspend fun localCopy(context: Context, uri: String): File = withContext(Dispatchers.IO) {
    val dir = File(context.cacheDir, "pdf-extract").apply { mkdirs() }
    dir.listFiles()?.forEach { it.delete() }
    val target = File(dir, "source.pdf")
    val input = context.contentResolver.openInputStream(Uri.parse(uri)) ?: error("Can't read the PDF")
    input.use { i -> target.outputStream().use { o -> i.copyTo(o, 256 * 1024) } }
    target
}

private fun problemText(e: Exception): String = when (e) {
    is PdfPasswordException -> "This PDF is password protected. Remove the password in another app first."
    else -> "Leaf Office couldn't read inside this PDF."
}

/** Current page, all pages or a typed range; returns the chosen 0-based pages. */
@Composable
private fun PageScope(pageCount: Int, currentPage: Int, enabled: Boolean): List<Int> {
    var mode by remember { mutableStateOf("all") }
    var rangeText by remember { mutableStateOf("1-$pageCount") }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(selected = mode == "current", enabled = enabled, onClick = { mode = "current" }, label = { Text("This page") })
        FilterChip(selected = mode == "all", enabled = enabled, onClick = { mode = "all" }, label = { Text("All ($pageCount)") })
        FilterChip(selected = mode == "range", enabled = enabled, onClick = { mode = "range" }, label = { Text("Pages") })
    }
    if (mode == "range") {
        OutlinedTextField(
            value = rangeText,
            onValueChange = { rangeText = it },
            enabled = enabled,
            label = { Text("Pages (e.g. 1-3,7)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    return remember(mode, rangeText, currentPage, pageCount) {
        when (mode) {
            "current" -> listOf(currentPage.coerceIn(0, pageCount - 1))
            "all" -> (0 until pageCount).toList()
            else -> parsePageRange(rangeText, pageCount)
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Pictures
// ---------------------------------------------------------------------------------------------

@Composable
internal fun PdfPictureExtractDialog(
    uri: String,
    baseName: String,
    pageCount: Int,
    currentPage: Int,
    onDone: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var skipSmall by remember { mutableStateOf(true) }
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    val busy = job != null
    lateinit var pages: List<Int>

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree == null) return@rememberLauncherForActivityResult
        val chosen = pages
        job = scope.launch {
            var saved = 0
            var skipped = 0
            try {
                val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
                PdfContents.open(localCopy(context, uri).path).use { pdf ->
                    for ((i, page) in chosen.withIndex()) {
                        currentCoroutineContext().ensureActive()
                        progress = (i + 1) to chosen.size
                        val found = pdf.images(page, if (skipSmall) SMALL_PICTURE_PX else 1)
                        skipped += found.skipped.toInt()
                        found.images.forEachIndexed { k, img ->
                            val (mime, ext) = when (img.format) {
                                ImageFormat.JPEG -> "image/jpeg" to "jpg"
                                ImageFormat.PNG -> "image/png" to "png"
                                ImageFormat.JPEG2000 -> "image/jp2" to "jp2"
                            }
                            val name = "$baseName p${page + 1}-${k + 1}.$ext"
                            withContext(Dispatchers.IO) {
                                val out = DocumentsContract.createDocument(context.contentResolver, parent, mime, name)
                                    ?: return@withContext
                                context.contentResolver.openOutputStream(out)?.use { it.write(img.data) }
                                saved++
                            }
                        }
                    }
                }
                onDone(
                    when {
                        saved == 0 && skipped == 0 -> "No pictures found on those pages"
                        skipped == 0 -> "Saved $saved picture${if (saved == 1) "" else "s"}"
                        else -> "Saved $saved picture${if (saved == 1) "" else "s"}; $skipped couldn't be converted (try Export pages as PNG)"
                    },
                )
            } catch (_: CancellationException) {
                onDone(if (saved > 0) "Stopped after $saved pictures" else "Picture extraction cancelled")
            } catch (e: Exception) {
                onDone(problemText(e))
            } finally {
                progress = null
                job = null
                onDismiss()
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Extract pictures") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Saves the pictures inside the PDF at their original quality: photos as JPEG, others as PNG.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                pages = PageScope(pageCount, currentPage, enabled = !busy)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Skip icons and small graphics", modifier = Modifier.weight(1f))
                    Switch(checked = skipSmall, onCheckedChange = { skipSmall = it }, enabled = !busy)
                }
                progress?.let { (done, total) ->
                    LinearProgressIndicator(progress = { done.toFloat() / total }, modifier = Modifier.fillMaxWidth())
                    Text("Reading page $done of $total…")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { folderPicker.launch(null) }, enabled = !busy && pages.isNotEmpty()) {
                Text("Choose folder")
            }
        },
        dismissButton = {
            TextButton(onClick = { job?.cancel() ?: onDismiss() }) { Text("Cancel") }
        },
    )
}

// ---------------------------------------------------------------------------------------------
// Tables
// ---------------------------------------------------------------------------------------------

/** One sheet per table, named after its page; numbers become numbers, the first row bold. */
internal fun tablesToSheets(tables: List<FoundTable>): List<SheetTable> {
    val perPage = mutableMapOf<Int, Int>()
    return tables.map { t ->
        val k = perPage.merge(t.page, 1, Int::plus)!!
        val name = if (k == 1) "Page ${t.page + 1}" else "Page ${t.page + 1} ($k)"
        val rows = t.rows.mapIndexed { r, row -> if (r == 0) row else row.map(::asSheetValue) }
        SheetTable(
            name = name,
            rows = rows,
            styles = (0 until t.columns).associate { CellRef(0, it) to CellStyle(bold = true) },
            colWidths = (0 until t.columns).associate { c ->
                c to rows.maxOf { it[c].length }.coerceIn(6, 40) * 7f + 16f
            },
            frozenRows = 1,
        )
    }
}

@Composable
internal fun PdfTableExtractDialog(
    uri: String,
    baseName: String,
    pageCount: Int,
    currentPage: Int,
    onOpen: (DocumentRef) -> Unit,
    onDone: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var found by remember { mutableStateOf<List<FoundTable>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    val busy = job != null
    lateinit var pages: List<Int>

    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(XLSX_MIME)) { out ->
        val tables = found
        if (out == null || tables.isNullOrEmpty()) return@rememberLauncherForActivityResult
        job = scope.launch {
            try {
                val name = withContext(Dispatchers.IO) {
                    val bytes = SheetWriter.toXlsxBytes(tablesToSheets(tables))
                    context.contentResolver.openOutputStream(out, "wt")?.use { it.write(bytes) }
                        ?: error("Can't write the workbook")
                    runCatching {
                        context.contentResolver.takePersistableUriPermission(
                            out,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                        )
                    }
                    context.contentResolver.query(out, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    } ?: "$baseName tables.xlsx"
                }
                onDone("Saved ${tables.size} table${if (tables.size == 1) "" else "s"} to $name")
                onOpen(DocumentRef(out.toString(), name, FileKind.Spreadsheet, "Excel workbook"))
            } catch (_: Exception) {
                onDone("Couldn't save the tables")
            } finally {
                job = null
                onDismiss()
            }
        }
    }

    fun search(chosen: List<Int>) {
        job = scope.launch {
            try {
                val all = mutableListOf<FoundTable>()
                PdfContents.open(localCopy(context, uri).path).use { pdf ->
                    for ((i, page) in chosen.withIndex()) {
                        currentCoroutineContext().ensureActive()
                        progress = (i + 1) to chosen.size
                        val text = pdf.text(page)
                        val runs = text.runs.map { Run(it.x, it.y, it.width, it.size, it.text) }
                        all += withContext(Dispatchers.Default) { PdfTableFinder.find(page, runs) }
                    }
                }
                found = all
            } catch (_: CancellationException) {
                // Back to the choices.
            } catch (e: Exception) {
                problem = problemText(e)
            } finally {
                progress = null
                job = null
            }
        }
    }

    val tables = found
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Extract tables") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when {
                    problem != null -> Text(problem!!)
                    tables == null -> {
                        Text(
                            "Finds tables in the PDF's text and puts each on its own sheet of a new Excel workbook.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        pages = PageScope(pageCount, currentPage, enabled = !busy)
                    }
                    tables.isEmpty() -> Text(
                        "No tables found on those pages. Tables in scanned pages are pictures of text, " +
                            "which Leaf Office can't read yet.",
                    )
                    else -> {
                        val onPages = tables.map { it.page + 1 }.distinct()
                        Text(
                            "Found ${tables.size} table${if (tables.size == 1) "" else "s"} on " +
                                (if (onPages.size == 1) "page ${onPages[0]}" else "${onPages.size} pages") + ".",
                        )
                        TablePreview(tables.first())
                        Text(
                            "Check the result: tables without lines between columns are rebuilt from spacing.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                progress?.let { (done, total) ->
                    LinearProgressIndicator(progress = { done.toFloat() / total }, modifier = Modifier.fillMaxWidth())
                    Text("Reading page $done of $total…")
                }
            }
        },
        confirmButton = {
            when {
                problem != null || tables?.isEmpty() == true -> TextButton(onClick = onDismiss) { Text("Close") }
                tables == null -> TextButton(onClick = { search(pages) }, enabled = !busy && pages.isNotEmpty()) {
                    Text("Find tables")
                }
                else -> TextButton(onClick = { saver.launch("$baseName tables.xlsx") }, enabled = !busy) {
                    Text("Save as Excel")
                }
            }
        },
        dismissButton = {
            if (problem == null && tables?.isEmpty() != true) {
                TextButton(onClick = { job?.cancel() ?: onDismiss() }) { Text("Cancel") }
            }
        },
    )
}

/** The first rows of a found table, as plain columns. */
@Composable
private fun TablePreview(table: FoundTable) {
    Column(Modifier.padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        table.rows.take(5).forEachIndexed { r, row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.take(4).forEach { cell ->
                    Text(
                        cell,
                        style = if (r == 0) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        if (table.rows.size > 5 || table.columns > 4) {
            Text(
                "${table.rows.size} rows × ${table.columns} columns",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
