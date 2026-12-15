package org.leafoffice.feature.workspace.editor

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.leafoffice.core.model.DocumentRef
import java.io.FileNotFoundException

/** Undo/redo snapshots with a size limit. Snapshot-state backed, so buttons enable themselves. */
internal class History<T>(private val limit: Int) {
    private val undoStack = mutableStateListOf<T>()
    private val redoStack = mutableStateListOf<T>()

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    /** Remembers [current] as the state to return to; any redo future is dropped. */
    fun record(current: T) {
        undoStack.add(current)
        if (undoStack.size > limit) undoStack.removeAt(0)
        redoStack.clear()
    }

    fun undo(current: T): T? {
        val previous = undoStack.removeLastOrNull() ?: return null
        redoStack.add(current)
        return previous
    }

    fun redo(current: T): T? {
        val next = redoStack.removeLastOrNull() ?: return null
        undoStack.add(current)
        return next
    }

    fun clear() {
        undoStack.clear()
        redoStack.clear()
    }
}

/** What a "create file" request is for. */
internal enum class FilePurpose { SaveCopy, ExportPdf, ExportText, ExportCsv, PdfMarkup }

/** A pending system "Save as" dialog. [closeAfter]: close the tab once the file is written. */
internal data class FileRequest(
    val windowId: Long,
    val purpose: FilePurpose,
    val mime: String,
    val suggestedName: String,
    val closeAfter: Boolean = false,
)

/**
 * The editable state of one open document. It lives in the workspace, not in the composition,
 * so minimizing, switching tabs or entering split view never loses an edit. Only closing the tab
 * (after asking) throws it away.
 */
@Stable
internal abstract class EditorSession(val windowId: Long, val doc: DocumentRef) {
    var dirty by mutableStateOf(false)
    var status by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)

    /**
     * Where Save writes without asking. Null when overwriting would lose content the editor
     * doesn't keep (formatting, images, other formats): then Save creates a copy instead.
     */
    var saveTarget by mutableStateOf<Uri?>(null)

    abstract val isLoaded: Boolean
    open val canUndo: Boolean get() = false
    open val canRedo: Boolean get() = false
    open fun undo() = Unit
    open fun redo() = Unit

    /** Loads the file once; later calls (after a minimize or tab switch) return at once. */
    abstract suspend fun load(context: Context)

    /** The document in the format Save and "Save a copy" write. */
    abstract fun saveBytes(): ByteArray

    abstract val copyMime: String

    /** Suggested file name for "Save a copy". */
    abstract fun copyName(): String

    /** Writes an export (PDF, plain text, CSV) to [uri]. */
    open suspend fun export(context: Context, uri: Uri, purpose: FilePurpose): Boolean = false

    fun baseName(): String = doc.name.substringBeforeLast('.').ifBlank { "Document" }
}

/**
 * A text draft with undo. Typing is grouped: a pause or a new word starts a new undo step, so
 * undo removes words rather than single letters.
 */
internal class DraftText {
    var value by mutableStateOf(TextFieldValue(""))
        private set
    private val history = History<TextFieldValue>(200)
    private var lastEditAt = 0L
    private var lastWasSpace = false

    val canUndo: Boolean get() = history.canUndo
    val canRedo: Boolean get() = history.canRedo
    val text: String get() = value.text

    fun reset(text: String) {
        value = TextFieldValue(text, TextRange(text.length))
        history.clear()
    }

    /** Applies an edit from the text field. Returns true when the text itself changed. */
    fun onValueChange(next: TextFieldValue): Boolean {
        if (next.text == value.text) {
            value = next // cursor or selection only
            return false
        }
        val now = SystemClock.uptimeMillis()
        val typedSpace = next.text.length > value.text.length && next.text.getOrNull(next.selection.start - 1)?.isWhitespace() == true
        if (now - lastEditAt > 900 || (typedSpace && !lastWasSpace) || next.text.length < value.text.length - 1) {
            history.record(value)
        }
        lastEditAt = now
        lastWasSpace = typedSpace
        value = next
        return true
    }

    /** A whole-text change from a command (heading, bullet...): always its own undo step. */
    fun replace(text: String, selection: TextRange) {
        history.record(value)
        value = TextFieldValue(text, selection)
        lastEditAt = 0L
    }

    fun undo(): Boolean {
        val previous = history.undo(value) ?: return false
        value = previous
        lastEditAt = 0L
        return true
    }

    fun redo(): Boolean {
        val next = history.redo(value) ?: return false
        value = next
        lastEditAt = 0L
        return true
    }
}

/** The file's display name, as its provider reports it. */
internal suspend fun displayName(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
        }
    }.getOrNull()
}

/**
 * Replaces the file at [uri] with [bytes]. The bytes are complete before the file is opened, so a
 * failure can't leave a half-built document behind. "wt" truncates; providers that don't know it
 * get "w".
 */
internal suspend fun writeBytes(context: Context, uri: Uri, bytes: ByteArray): Boolean = withContext(Dispatchers.IO) {
    val resolver = context.contentResolver
    val stream = try {
        resolver.openOutputStream(uri, "wt")
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: FileNotFoundException) {
        null
    } catch (_: SecurityException) {
        return@withContext false
    } ?: runCatching { resolver.openOutputStream(uri, "w") }.getOrNull()
    stream ?: return@withContext false
    runCatching { stream.use { it.write(bytes) } }.isSuccess
}

/** Keeps access to a file the user just created, so Save can keep writing to it later. */
internal fun keepAccess(context: Context, uri: Uri) {
    try {
        context.contentResolver.takePersistableUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
    } catch (_: SecurityException) {
        // Some providers grant only for this session; saving still works until the app closes.
    }
}
