package org.leafoffice.feature.workspace.doc

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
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
        if (c.isWhitespace()) inWord = false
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
        if (parsed.paragraphs.isEmpty()) {
            load = Load.Error(
                if (doc.name.endsWith(".doc", ignoreCase = true)) {
                    "Old Word (.doc) files can't be opened yet. Save it as .docx in another app first."
                } else {
                    "This document has no text Leaf Office can show."
                },
            )
            return
        }
        val text = parsed.paragraphs.joinToString("\n") { p -> if (p.isHeading) HEADING_PREFIX + p.text else p.text }
        draft.reset(text)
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
        val paragraphs = draft.text.split('\n').map { line ->
            if (line.startsWith(HEADING_PREFIX)) DocParagraph(line.removePrefix(HEADING_PREFIX), isHeading = true)
            else DocParagraph(line, isHeading = false)
        }
        return DocxCodec.toDocxBytes(paragraphs)
    }

    override val copyMime: String = DOCX_MIME

    override fun copyName(): String = "${baseName()}.docx"

    override suspend fun export(context: Context, uri: Uri, purpose: FilePurpose): Boolean = when (purpose) {
        FilePurpose.ExportPdf -> exportPdf(context, draft.text, uri)
        FilePurpose.ExportText -> writeBytes(context, uri, plainText(draft.text).toByteArray(Charsets.UTF_8))
        else -> false
    }
}

/** The draft without the heading and quote markers (bullets stay: they are part of the text). */
private fun plainText(draft: String): String =
    draft.split('\n').joinToString("\n") { it.removePrefix(HEADING_PREFIX).removePrefix(QUOTE_PREFIX) }

/** A4 PDF with real headings (bold, larger) and italic quotes, paginated by line. */
private suspend fun exportPdf(context: Context, draft: String, outUri: Uri): Boolean = withContext(Dispatchers.Default) {
    val styled = SpannableStringBuilder()
    draft.split('\n').forEachIndexed { i, line ->
        if (i > 0) styled.append('\n')
        val start = styled.length
        when {
            line.startsWith(HEADING_PREFIX) -> {
                styled.append(line.removePrefix(HEADING_PREFIX))
                styled.setSpan(StyleSpan(Typeface.BOLD), start, styled.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                styled.setSpan(RelativeSizeSpan(1.4f), start, styled.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            line.startsWith(QUOTE_PREFIX) -> {
                styled.append(line.removePrefix(QUOTE_PREFIX))
                styled.setSpan(StyleSpan(Typeface.ITALIC), start, styled.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            else -> styled.append(line)
        }
    }
    val pdf = PdfDocument()
    try {
        val pageW = 595
        val pageH = 842
        val margin = 56
        val contentW = pageW - margin * 2
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.BLACK
            textSize = 11.5f
        }
        val layout = StaticLayout.Builder.obtain(styled, 0, styled.length, paint, contentW)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(3f, 1.15f)
            .build()
        val maxContentH = pageH - margin * 2
        var lineIdx = 0
        var pageNum = 1
        do {
            val page = pdf.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNum++).create())
            if (layout.lineCount > 0) {
                val startY = layout.getLineTop(lineIdx)
                var endLine = lineIdx
                while (endLine < layout.lineCount && layout.getLineBottom(endLine) - startY <= maxContentH) endLine++
                if (endLine == lineIdx) endLine++
                val canvas = page.canvas
                canvas.save()
                canvas.translate(margin.toFloat(), margin.toFloat() - startY)
                canvas.clipRect(0, startY, contentW, layout.getLineBottom(endLine - 1))
                layout.draw(canvas)
                canvas.restore()
                lineIdx = endLine
            }
            pdf.finishPage(page)
        } while (lineIdx < layout.lineCount)

        withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openOutputStream(outUri, "wt")?.use { pdf.writeTo(it) } != null
            }.getOrDefault(false)
        }
    } catch (_: Exception) {
        false
    } finally {
        pdf.close()
    }
}
