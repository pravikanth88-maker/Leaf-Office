package org.leafoffice.feature.workspace.doc

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.leafoffice.core.data.FileTooLargeException
import org.leafoffice.core.data.SafeZip
import org.leafoffice.core.model.DocumentRef
import org.leafoffice.feature.workspace.editor.DraftText
import org.leafoffice.feature.workspace.editor.EditorSession
import org.leafoffice.feature.workspace.editor.FilePurpose
import org.leafoffice.feature.workspace.editor.writeBytes

internal const val HEADING_PREFIX = "# "
internal const val BULLET_PREFIX = "• "
internal const val QUOTE_PREFIX = "> "
private val LINE_PREFIXES = listOf(HEADING_PREFIX, BULLET_PREFIX, QUOTE_PREFIX)

/** Words in [text]: one scan, no allocation, cheap enough to run on every keystroke. */
internal fun wordCount(text: String): Int {
    var count = 0
    var inWord = false
    for (c in text) {
        if (c.isWhitespace() || c == '|') inWord = false
        else if (!inWord) {
            inWord = true
            count++
        }
    }
    return count
}

internal const val DOCX_MIME = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"

/** A Word or OpenDocument text being read or edited. */
@Stable
internal class WordSession(windowId: Long, doc: DocumentRef) : EditorSession(windowId, doc) {

    sealed interface Load {
        data object Loading : Load
        data object Ready : Load
        data class Error(val message: String) : Load
    }

    var load by mutableStateOf<Load>(Load.Loading)
        private set
    var editing by mutableStateOf(false)

    /**
     * True when the original holds more than text and headings. Shown to the user, because Save
     * then makes a copy rather than overwrite it.
     */
    var keepsOriginal by mutableStateOf(false)
        private set

    val draft = DraftText()

    /** The document's pictures by file name, as picture lines in the draft name them. */
    var pictures: Map<String, DocImage> = emptyMap()
        private set
    var images: Map<String, ByteArray> = emptyMap()
        private set

    override val isLoaded: Boolean get() = load == Load.Ready
    override val canUndo: Boolean get() = draft.canUndo
    override val canRedo: Boolean get() = draft.canRedo

    override suspend fun load(context: Context) {
        if (load != Load.Loading) return
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val uri = Uri.parse(doc.uri)
                val bytes = context.contentResolver.openInputStream(uri)?.use { SafeZip.readAllBounded(it) }
                    ?: return@runCatching null
                DocxCodec.parseDocument(bytes)
            }
        }
        val parsed = result.getOrElse { e ->
            load = Load.Error(
                if (e is FileTooLargeException) e.message.orEmpty() else "This document can't be read. It may be damaged.",
            )
            return
        }
        if (parsed == null) {
            load = Load.Error("Leaf Office can't reach this file anymore. Open it again from your files.")
            return
        }
        if (parsed.blocks.isEmpty()) {
            load = Load.Error(
                if (doc.name.endsWith(".doc", ignoreCase = true)) {
                    "Old Word (.doc) files can't be opened yet. Save it as .docx in another app first."
                } else {
                    "This document has no text Leaf Office can show."
                },
            )
            return
        }
        images = parsed.images
        pictures = parsed.blocks.filterIsInstance<DocImage>().associateBy { it.name }
        draft.reset(blocksToLines(parsed.blocks))
        val isDocx = doc.name.endsWith(".docx", ignoreCase = true) || !doc.name.contains('.')
        keepsOriginal = !(parsed.lossless && isDocx)
        saveTarget = if (keepsOriginal || doc.readOnlyCopy) null else uri()
        load = Load.Ready
    }

    private fun uri(): Uri = Uri.parse(doc.uri)

    fun onValueChange(next: TextFieldValue) {
        if (draft.onValueChange(next)) markEdited()
    }

    private fun markEdited() {
        dirty = true
        status = null
    }

    override fun undo() {
        if (draft.undo()) markEdited()
    }

    override fun redo() {
        if (draft.redo()) markEdited()
    }

    /** Turns the line under the cursor into a heading, bullet or quote, or back into plain text. */
    fun toggleLinePrefix(prefix: String) {
        editing = true
        val value = draft.value
        val text = value.text
        val cursor = value.selection.start.coerceIn(0, text.length)
        val lineStart = text.lastIndexOf('\n', cursor - 1) + 1
        val lineEnd = text.indexOf('\n', cursor).let { if (it < 0) text.length else it }
        val line = text.substring(lineStart, lineEnd)
        val existing = LINE_PREFIXES.firstOrNull { line.startsWith(it) }
        val bare = if (existing != null) line.removePrefix(existing) else line
        val newLine = if (existing == prefix) bare else prefix + bare
        val shift = newLine.length - line.length
        val newCursor = (cursor + shift).coerceIn(lineStart, lineStart + newLine.length)
        draft.replace(text.replaceRange(lineStart, lineEnd, newLine), TextRange(newCursor))
        markEdited()
    }

    /** The prefix of the line under the cursor, to light up the matching button. */
    fun currentLinePrefix(): String? {
        val text = draft.text
        val cursor = draft.value.selection.start.coerceIn(0, text.length)
        val lineStart = text.lastIndexOf('\n', cursor - 1) + 1
        return LINE_PREFIXES.firstOrNull { text.startsWith(it, lineStart) }
    }

    override fun saveBytes(): ByteArray {
        return DocxCodec.toDocxBytes(linesToBlocks(draft.text, pictures), images)
    }

    override val copyMime: String = DOCX_MIME

    override fun copyName(): String = "${baseName()}.docx"

    override suspend fun export(context: Context, uri: Uri, purpose: FilePurpose): Boolean = when (purpose) {
        FilePurpose.ExportPdf -> exportWordPdf(context, draft.text, pictures, images, uri)
        FilePurpose.ExportText -> writeBytes(context, uri, plainText(draft.text).toByteArray(Charsets.UTF_8))
        else -> false
    }
}

/** The draft without the heading and quote markers (bullets stay: they are part of the text). */
private fun plainText(draft: String): String =
    draft.split('\n').joinToString("\n") { it.removePrefix(HEADING_PREFIX).removePrefix(QUOTE_PREFIX) }
