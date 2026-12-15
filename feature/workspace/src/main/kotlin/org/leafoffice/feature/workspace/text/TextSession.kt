package org.leafoffice.feature.workspace.text

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.leafoffice.core.model.DocumentRef
import org.leafoffice.feature.workspace.editor.DraftText
import org.leafoffice.feature.workspace.editor.EditorSession
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/** Larger text files open read-only: the first part is shown and editing is off. */
internal const val MAX_TEXT_BYTES = 2 * 1024 * 1024

/** A plain text file being read or edited. */
@Stable
internal class TextSession(windowId: Long, doc: DocumentRef) : EditorSession(windowId, doc) {

    sealed interface Load {
        data object Loading : Load
        data object Ready : Load
        data class Error(val message: String) : Load
    }

    var load by mutableStateOf<Load>(Load.Loading)
        private set
    var editing by mutableStateOf(false)

    /** Only the first [MAX_TEXT_BYTES] are shown; editing is off so nothing is cut on save. */
    var truncated by mutableStateOf(false)
        private set

    /** The file isn't UTF-8; it is shown as Latin-1 and saved only as a (UTF-8) copy. */
    var foreignEncoding by mutableStateOf(false)
        private set

    private var lineBreak = "\n"
    private var hadBom = false

    val draft = DraftText()

    override val isLoaded: Boolean get() = load == Load.Ready
    override val canUndo: Boolean get() = draft.canUndo
    override val canRedo: Boolean get() = draft.canRedo
    val canEdit: Boolean get() = !truncated

    override suspend fun load(context: Context) {
        if (load != Load.Loading) return
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val stream = context.contentResolver.openInputStream(Uri.parse(doc.uri)) ?: return@runCatching null
                stream.use { input ->
                    val buffer = ByteArray(MAX_TEXT_BYTES + 1)
                    var total = 0
                    while (total < buffer.size) {
                        val read = input.read(buffer, total, buffer.size - total)
                        if (read <= 0) break
                        total += read
                    }
                    buffer to total
                }
            }
        }
        val (buffer, total) = result.getOrElse {
            load = Load.Error("This file can't be read.")
            return
        } ?: run {
            load = Load.Error("Leaf Office can't reach this file anymore. Open it again from your files.")
            return
        }
        truncated = total > MAX_TEXT_BYTES
        val length = if (truncated) MAX_TEXT_BYTES else total
        hadBom = length >= 3 && buffer[0] == 0xEF.toByte() && buffer[1] == 0xBB.toByte() && buffer[2] == 0xBF.toByte()
        val start = if (hadBom) 3 else 0
        val text = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(buffer, start, length - start))
                .toString()
        } catch (_: CharacterCodingException) {
            if (truncated) {
                // The cut may have split a UTF-8 character; fall back to lenient decoding.
                String(buffer, start, length - start, Charsets.UTF_8)
            } else {
                foreignEncoding = true
                String(buffer, start, length - start, Charsets.ISO_8859_1)
            }
        }
        lineBreak = if (text.contains("\r\n")) "\r\n" else "\n"
        draft.reset(text.replace("\r\n", "\n"))
        saveTarget = if (truncated || foreignEncoding || doc.readOnlyCopy) null else Uri.parse(doc.uri)
        load = Load.Ready
    }

    fun onValueChange(next: TextFieldValue) {
        if (!canEdit) return
        if (draft.onValueChange(next)) {
            dirty = true
            status = null
        }
    }

    override fun undo() {
        if (draft.undo()) dirty = true
    }

    override fun redo() {
        if (draft.redo()) dirty = true
    }

    /** Same line breaks and byte-order mark as the original, so a one-word edit is a one-word diff. */
    override fun saveBytes(): ByteArray {
        val body = draft.text.replace("\n", lineBreak).toByteArray(Charsets.UTF_8)
        return if (hadBom) byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + body else body
    }

    override val copyMime: String = "text/plain"

    override fun copyName(): String = doc.name.ifBlank { "Text.txt" }
}
