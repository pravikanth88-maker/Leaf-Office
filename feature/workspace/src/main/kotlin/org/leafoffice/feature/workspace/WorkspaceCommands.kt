package org.leafoffice.feature.workspace

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.leafoffice.core.data.LeafData
import org.leafoffice.core.model.DocumentRef
import org.leafoffice.core.model.FileKind
import org.leafoffice.feature.workspace.doc.BULLET_PREFIX
import org.leafoffice.feature.workspace.doc.HEADING_PREFIX
import org.leafoffice.feature.workspace.doc.QUOTE_PREFIX
import org.leafoffice.feature.workspace.doc.WordSession
import org.leafoffice.feature.workspace.editor.EditorSession
import org.leafoffice.feature.workspace.editor.FilePurpose
import org.leafoffice.feature.workspace.editor.FileRequest
import org.leafoffice.feature.workspace.editor.displayName
import org.leafoffice.feature.workspace.editor.keepAccess
import org.leafoffice.feature.workspace.editor.writeBytes
import org.leafoffice.feature.workspace.pdf.PdfTool
import org.leafoffice.feature.workspace.pdf.exportPdfWithMarkup
import org.leafoffice.feature.workspace.sheet.SheetSession
import org.leafoffice.feature.workspace.text.TextSession

private const val ZOOM_STEP = 1.25f

/**
 * Runs document commands for the ribbon, the phone command bar and the viewers' toolbars, and
 * says which are available. Saving lives here too, so a tab saves the same way from anywhere.
 */
internal class WorkspaceCommander(
    private val ui: WorkspaceUi,
    private val context: Context,
    private val data: LeafData,
    private val scope: CoroutineScope,
    private val snackbar: SnackbarHostState,
    private val windows: () -> List<DocWindow>,
    /** Closes a tab for good, without asking again. */
    private val forceClose: (Long) -> Unit,
) {
    private fun window(id: Long) = windows().firstOrNull { it.id == id }

    private fun isEpub(doc: DocumentRef) = doc.name.endsWith(".epub", ignoreCase = true)

    fun run(id: Long, cmd: Cmd) {
        val window = window(id) ?: return
        val editor = ui.editor(id)
        val word = editor as? WordSession
        val sheet = editor as? SheetSession
        val text = editor as? TextSession
        val pdf = if (window.doc.kind == FileKind.Pdf) ui.pdfViewer(id) else null
        when (cmd) {
            Cmd.Undo -> editor?.undo()
            Cmd.Redo -> editor?.redo()
            Cmd.Heading -> word?.toggleLinePrefix(HEADING_PREFIX)
            Cmd.Bullet -> word?.toggleLinePrefix(BULLET_PREFIX)
            Cmd.Quote -> word?.toggleLinePrefix(QUOTE_PREFIX)
            Cmd.EditToggle -> when {
                word != null -> word.editing = !word.editing
                text != null && text.canEdit -> text.editing = !text.editing
            }
            Cmd.Save -> editor?.let { save(it) }
            Cmd.SaveCopy -> editor?.let { requestCopy(it) }
            Cmd.ExportPdf -> if (sheet != null) {
                sheet.pdfSetupOpen = true
            } else {
                editor?.let {
                    ui.fileRequest = FileRequest(id, FilePurpose.ExportPdf, "application/pdf", "${it.baseName()}.pdf")
                }
            }
            Cmd.ExportText -> editor?.let {
                ui.fileRequest = FileRequest(id, FilePurpose.ExportText, "text/plain", "${it.baseName()}.txt")
            }
            Cmd.ExportCsv -> sheet?.let {
                ui.fileRequest = FileRequest(id, FilePurpose.ExportCsv, "text/csv", "${it.baseName()} - ${it.sheet.name}.csv")
            }
            Cmd.AddRow -> sheet?.addRow()
            Cmd.AddColumn -> sheet?.addColumn()
            Cmd.AddSheet -> sheet?.addSheet()
            Cmd.SortAsc -> sheet?.sortColumn(ascending = true)
            Cmd.SortDesc -> sheet?.sortColumn(ascending = false)
            Cmd.Cut -> sheet?.cutSelection(context)
            Cmd.Copy -> sheet?.copySelection(context)
            Cmd.Paste -> sheet?.pasteFromClipboard(context)
            Cmd.ClearCells -> sheet?.clearSelection()
            Cmd.FreezePanes -> sheet?.toggleFreezeAtSelection()
            Cmd.Bold -> sheet?.toggleBold()
            Cmd.Italic -> sheet?.toggleItalic()
            Cmd.FormatCells -> sheet?.let { it.formatPanelOpen = !it.formatPanelOpen }
            Cmd.FormatTable -> sheet?.formatAsTable(0)
            Cmd.InsertChart -> sheet?.let { it.chartPickerOpen = true }
            Cmd.ZoomIn -> ui.setZoom(id, ui.zoomOf(id) * ZOOM_STEP)
            Cmd.ZoomOut -> ui.setZoom(id, ui.zoomOf(id) / ZOOM_STEP)
            Cmd.Search -> pdf?.let {
                if (it.searchOpen) it.closeSearch() else {
                    it.activeTool = PdfTool.None
                    it.searchOpen = true
                }
            }
            Cmd.Thumbnails -> pdf?.let { it.thumbnailsOpen = !it.thumbnailsOpen }
            Cmd.Highlight -> pdf?.toggleTool(PdfTool.Highlight)
            Cmd.Pen -> pdf?.toggleTool(PdfTool.Draw)
            Cmd.Note -> pdf?.toggleTool(PdfTool.Note)
            Cmd.Signature -> pdf?.toggleTool(PdfTool.Sign)
            Cmd.UndoMarkup -> pdf?.undoAnnotation()
            Cmd.SaveMarkup -> pdf?.let {
                val base = window.doc.name.substringBeforeLast('.').ifBlank { "Document" }
                ui.fileRequest = FileRequest(id, FilePurpose.PdfMarkup, "application/pdf", "$base (marked up).pdf")
            }
            Cmd.NightMode -> data.setNightPages(!ui.nightPages)
            Cmd.BookMode -> ui.readerScroll.remove(id)
            Cmd.Capture -> ui.captureRequestWindowId = id
            Cmd.ExportPages -> pdf?.let { it.exportPagesOpen = true }
            Cmd.ExtractTables -> pdf?.let { it.extractTablesOpen = true }
            Cmd.ExtractPictures -> pdf?.let { it.extractPicturesOpen = true }
        }
    }

    fun state(id: Long): CmdState = CmdState(
        enabled = { cmd -> enabled(id, cmd) },
        active = { cmd -> active(id, cmd) },
    )

    private fun enabled(id: Long, cmd: Cmd): Boolean {
        val editor = ui.editor(id)
        val loaded = editor?.isLoaded == true && !editor.busy
        val pdf = ui.pdfViewerOrNull(id)
        return when (cmd) {
            Cmd.Undo -> editor?.canUndo == true
            Cmd.Redo -> editor?.canRedo == true
            Cmd.Heading, Cmd.Bullet, Cmd.Quote -> loaded
            Cmd.EditToggle -> loaded && (editor as? TextSession)?.canEdit != false
            Cmd.Save, Cmd.SaveCopy, Cmd.ExportPdf, Cmd.ExportText, Cmd.ExportCsv -> loaded
            Cmd.AddRow, Cmd.AddColumn, Cmd.AddSheet, Cmd.SortAsc, Cmd.SortDesc,
            Cmd.Cut, Cmd.Copy, Cmd.Paste, Cmd.ClearCells, Cmd.FreezePanes,
            Cmd.Bold, Cmd.Italic, Cmd.FormatCells, Cmd.FormatTable, Cmd.InsertChart -> loaded
            Cmd.UndoMarkup -> pdf?.canUndoAnnotation == true
            Cmd.SaveMarkup -> pdf?.canUndoAnnotation == true && !pdf.exporting
            else -> true
        }
    }

    private fun active(id: Long, cmd: Cmd): Boolean {
        val editor = ui.editor(id)
        val pdf = ui.pdfViewerOrNull(id)
        return when (cmd) {
            Cmd.EditToggle -> (editor as? WordSession)?.editing ?: (editor as? TextSession)?.editing ?: false
            Cmd.Heading -> (editor as? WordSession)?.let { it.editing && it.currentLinePrefix() == HEADING_PREFIX } ?: false
            Cmd.Bullet -> (editor as? WordSession)?.let { it.editing && it.currentLinePrefix() == BULLET_PREFIX } ?: false
            Cmd.Quote -> (editor as? WordSession)?.let { it.editing && it.currentLinePrefix() == QUOTE_PREFIX } ?: false
            Cmd.Save -> editor?.dirty == true
            Cmd.Search -> pdf?.searchOpen == true
            Cmd.Thumbnails -> pdf?.thumbnailsOpen == true
            Cmd.Highlight -> pdf?.activeTool == PdfTool.Highlight
            Cmd.Pen -> pdf?.activeTool == PdfTool.Draw
            Cmd.Note -> pdf?.activeTool == PdfTool.Note
            Cmd.Signature -> pdf?.activeTool == PdfTool.Sign
            Cmd.SaveMarkup -> pdf?.hasMarkup == true
            Cmd.NightMode -> ui.nightPages
            else -> false
        }
    }

    /** Overwrites the file when that is safe; otherwise asks where to put a copy. */
    fun save(editor: EditorSession, closeAfter: Boolean = false) {
        if (!editor.isLoaded || editor.busy) return
        val target = editor.saveTarget
        if (target == null) {
            requestCopy(editor, closeAfter)
            return
        }
        scope.launch {
            editor.busy = true
            val ok = runCatching { writeBytes(context, target, editor.saveBytes()) }.getOrDefault(false)
            editor.busy = false
            if (ok) {
                editor.dirty = false
                editor.status = "Saved"
                if (closeAfter) forceClose(editor.windowId)
            } else {
                // The file may be read-only or gone: a copy still keeps the work.
                editor.status = "Couldn't save here"
                editor.saveTarget = null
                requestCopy(editor, closeAfter)
            }
        }
    }

    private fun requestCopy(editor: EditorSession, closeAfter: Boolean = false) {
        if (!editor.isLoaded) return
        ui.fileRequest = FileRequest(editor.windowId, FilePurpose.SaveCopy, editor.copyMime, editor.copyName(), closeAfter)
    }

    /** The user picked where a copy or export goes ([uri]), or cancelled (null). */
    fun onFileChosen(request: FileRequest, uri: Uri?) {
        if (uri == null) return
        val window = window(request.windowId) ?: return
        if (request.purpose == FilePurpose.PdfMarkup) {
            val viewer = ui.pdfViewerOrNull(request.windowId) ?: return
            scope.launch {
                viewer.exporting = true
                val ok = exportPdfWithMarkup(context, Uri.parse(window.doc.uri), uri, viewer.strokes.toList(), viewer.notes.toList())
                viewer.exporting = false
                if (ok) {
                    viewer.markupSaved()
                    val name = displayName(context, uri) ?: "copy"
                    showMessage("Saved $name")
                    if (request.closeAfter) forceClose(request.windowId)
                } else {
                    showMessage("Couldn't save the marked-up copy.")
                }
            }
            return
        }
        val editor = ui.editor(request.windowId) ?: return
        scope.launch {
            editor.busy = true
            val ok = runCatching {
                if (request.purpose == FilePurpose.SaveCopy) {
                    writeBytes(context, uri, editor.saveBytes())
                } else {
                    editor.export(context, uri, request.purpose)
                }
            }.getOrDefault(false)
            editor.busy = false
            val name = displayName(context, uri) ?: "file"
            if (!ok) {
                editor.status = "Couldn't write $name"
                return@launch
            }
            if (request.purpose == FilePurpose.SaveCopy) {
                // The copy is now the document: later saves go straight to it.
                keepAccess(context, uri)
                editor.saveTarget = uri
                editor.dirty = false
                editor.status = "Saved as $name"
                data.addRecent(editor.doc.copy(uri = uri.toString(), name = name))
                if (request.closeAfter) forceClose(request.windowId)
            } else {
                editor.status = "Exported $name"
            }
        }
    }

    private fun showMessage(message: String) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(message)
        }
    }
}

/** ACTION_CREATE_DOCUMENT with a MIME type and a suggested name. */
private class CreateFile : ActivityResultContract<FileRequest, Uri?>() {
    override fun createIntent(context: Context, input: FileRequest): Intent =
        Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(input.mime)
            .putExtra(Intent.EXTRA_TITLE, input.suggestedName)

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? = intent?.data?.takeIf { resultCode == android.app.Activity.RESULT_OK }
}

/** Shows the system "save as" screen whenever a tab asks for one. */
@Composable
internal fun FileRequestHost(ui: WorkspaceUi, commander: WorkspaceCommander, onUnavailable: () -> Unit) {
    val current by rememberUpdatedState(commander)
    val launcher = rememberLauncherForActivityResult(CreateFile()) { uri ->
        val request = ui.launchedRequest ?: return@rememberLauncherForActivityResult
        ui.launchedRequest = null
        current.onFileChosen(request, uri)
    }
    val request = ui.fileRequest
    LaunchedEffect(request) {
        request ?: return@LaunchedEffect
        ui.fileRequest = null
        ui.launchedRequest = request
        try {
            launcher.launch(request)
        } catch (_: ActivityNotFoundException) {
            ui.launchedRequest = null
            onUnavailable()
        }
    }
}

/** "Save changes?" before a tab with unsaved work closes. */
@Composable
internal fun ClosePrompt(ui: WorkspaceUi, commander: WorkspaceCommander, windows: List<DocWindow>, onDiscard: (PendingClose) -> Unit) {
    val pending = ui.pendingClose ?: return
    val window = windows.firstOrNull { it.id == pending.id }
    if (window == null) {
        ui.pendingClose = null
        return
    }
    val editor = ui.editor(pending.id)
    val markupOnly = editor?.dirty != true
    val canSaveInPlace = editor?.saveTarget != null
    AlertDialog(
        onDismissRequest = { ui.pendingClose = null },
        title = { Text(if (markupOnly) "Keep your markup?" else "Save changes?") },
        text = {
            Text(
                if (markupOnly) {
                    "Your highlights and notes on ${window.doc.name} aren't saved. Save a marked-up copy before closing?"
                } else {
                    "${window.doc.name} has changes that aren't saved yet."
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = {
            TextButton(onClick = {
                ui.pendingClose = null
                when {
                    markupOnly -> {
                        val base = window.doc.name.substringBeforeLast('.').ifBlank { "Document" }
                        ui.fileRequest = FileRequest(window.id, FilePurpose.PdfMarkup, "application/pdf", "$base (marked up).pdf", closeAfter = true)
                    }
                    else -> commander.save(editor, closeAfter = true)
                }
            }) { Text(if (markupOnly || !canSaveInPlace) "Save a copy…" else "Save") }
        },
        dismissButton = {
            androidx.compose.foundation.layout.Row {
                TextButton(onClick = {
                    ui.pendingClose = null
                    onDiscard(pending)
                }) { Text("Discard", color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = { ui.pendingClose = null }) { Text("Cancel") }
            }
        },
    )
}
