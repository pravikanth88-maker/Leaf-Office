package org.leafoffice.feature.workspace.epub

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.leafoffice.core.data.FileTooLargeException
import org.leafoffice.core.data.SafeZip
import org.leafoffice.core.model.DocumentRef
import org.leafoffice.feature.workspace.reader.BookPager
import java.net.URLDecoder

internal data class EpubChapter(val title: String, val paragraphs: List<String>)

internal sealed interface EpubLoadState {
    data object Loading : EpubLoadState
    data class Loaded(val title: String, val chapters: List<EpubChapter>) : EpubLoadState
    data class Error(val message: String) : EpubLoadState
}

/** An open book: its text and where the reader is. Kept per tab, so switching tabs keeps the place. */
@Stable
internal class EpubSession {
    var load by mutableStateOf<EpubLoadState>(EpubLoadState.Loading)
        private set
    /** Chapter shown in scroll mode. */
    var chapterIndex by mutableIntStateOf(0)
    var pageMode by mutableStateOf<Boolean?>(null)
    private var started = false

    /** Page-turning mode: the laid-out pages and the turn state. */
    val pager = BookPager()
    var pages by mutableStateOf<List<BookPageText>>(emptyList())
    var layoutKey: Any? = null

    /** The reader's place, by content rather than page number, so it survives re-layout. */
    var anchorChapter = 0
    var anchorPara = 0

    fun rememberPlace() {
        pages.getOrNull(pager.page)?.let {
            anchorChapter = it.chapter
            anchorPara = it.para
        }
    }

    suspend fun load(context: Context, doc: DocumentRef) {
        if (started) return
        started = true
        // A book opens turning pages; scrolling is one tap away.
        if (pageMode == null) pageMode = true
        load = withContext(Dispatchers.IO) { readEpub(context, doc) }
    }
}

private val TAG_FLAGS = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
private val TITLE = Regex("<title[^>]*>(.*?)</title>", TAG_FLAGS)
private val BODY = Regex("<body[^>]*>(.*?)</body>", TAG_FLAGS)
private val BLOCK = Regex("<(?:p|h[1-6]|div|li|blockquote)[^>]*>(.*?)</(?:p|h[1-6]|div|li|blockquote)>", TAG_FLAGS)
private val SCRIPT_STYLE = Regex("<(script|style)[^>]*>.*?</\\1>", TAG_FLAGS)

private fun isHtml(name: String): Boolean {
    val n = name.lowercase()
    return n.endsWith(".xhtml") || n.endsWith(".html") || n.endsWith(".htm")
}

private fun readEpub(context: Context, doc: DocumentRef): EpubLoadState = try {
    val bytes = context.contentResolver.openInputStream(Uri.parse(doc.uri))?.use { SafeZip.readAllBounded(it) }
    if (bytes == null) {
        EpubLoadState.Error("Leaf Office can't reach this book anymore. Open it again from your files.")
    } else {
        parseEpub(bytes, doc.name.substringBeforeLast('.'))
    }
} catch (e: FileTooLargeException) {
    EpubLoadState.Error(e.message.orEmpty())
} catch (_: Exception) {
    EpubLoadState.Error("This book can't be read. It may be damaged or protected.")
}

internal fun parseEpub(bytes: ByteArray, fallbackTitle: String): EpubLoadState {
    val entries = SafeZip.readEntries(bytes) { name ->
        isHtml(name) || name.endsWith(".opf", ignoreCase = true) || name.equals("META-INF/container.xml", ignoreCase = true)
    }
    val html = entries.filterKeys(::isHtml)
    if (html.isEmpty()) return EpubLoadState.Error("No readable chapters found in this book.")

    val (bookTitle, order) = readingOrder(entries)
    // The spine first; anything it misses afterwards, in natural order (ch2 before ch10).
    val ordered = order.filter { it in html } +
        html.keys.filterNot { it in order }.sortedWith(naturalOrder)
    val chapters = ordered.mapIndexedNotNull { idx, name ->
        val text = html.getValue(name).toString(Charsets.UTF_8)
        val body = (BODY.find(text)?.groupValues?.get(1) ?: text).replace(SCRIPT_STYLE, " ")
        val blocks = BLOCK.findAll(body)
            .map { stripHtml(it.groupValues[1]) }
            .filter { it.isNotBlank() }
            .toList()
            .ifEmpty { listOf(stripHtml(body)).filter { it.isNotBlank() } }
        if (blocks.isEmpty()) return@mapIndexedNotNull null
        val title = TITLE.find(text)?.groupValues?.get(1)?.let(::stripHtml)?.takeIf { it.isNotBlank() && it != bookTitle }
            ?: blocks.first().takeIf { it.length <= 80 }
            ?: "Chapter ${idx + 1}"
        // A heading that only repeats the chapter title is shown once, as the title.
        val paragraphs = if (blocks.size > 1 && blocks.first().equals(title, ignoreCase = true)) blocks.drop(1) else blocks
        EpubChapter(title, paragraphs)
    }
    if (chapters.isEmpty()) return EpubLoadState.Error("This book has no readable text.")
    return EpubLoadState.Loaded(bookTitle ?: fallbackTitle, chapters)
}

/** The book title and its chapters' zip paths in reading order, from container.xml → OPF spine. */
private fun readingOrder(entries: Map<String, ByteArray>): Pair<String?, List<String>> {
    val container = entries.entries.firstOrNull { it.key.equals("META-INF/container.xml", ignoreCase = true) }
        ?.value?.toString(Charsets.UTF_8)
    val opfPath = container?.let { Regex("full-path\\s*=\\s*\"([^\"]+)\"").find(it)?.groupValues?.get(1) }
        ?: entries.keys.firstOrNull { it.endsWith(".opf", ignoreCase = true) }
        ?: return null to emptyList()
    val opf = entries[opfPath]?.toString(Charsets.UTF_8) ?: return null to emptyList()
    val base = opfPath.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }

    val title = Regex("<dc:title[^>]*>(.*?)</dc:title>", TAG_FLAGS).find(opf)?.groupValues?.get(1)
        ?.let(::stripHtml)?.takeIf { it.isNotBlank() }
    val manifest = HashMap<String, String>()
    Regex("<item\\b[^>]*>", TAG_FLAGS).findAll(opf).forEach { m ->
        val tag = m.value
        val id = attr(tag, "id") ?: return@forEach
        val href = attr(tag, "href") ?: return@forEach
        manifest[id] = resolve(base, href)
    }
    val spine = Regex("<itemref\\b[^>]*>", TAG_FLAGS).findAll(opf)
        .mapNotNull { attr(it.value, "idref")?.let(manifest::get) }
        .toList()
    return title to spine
}

private fun attr(tag: String, name: String): String? =
    Regex("\\b$name\\s*=\\s*([\"'])(.*?)\\1", RegexOption.IGNORE_CASE).find(tag)?.groupValues?.get(2)

/** "../Text/ch1.xhtml" against "OEBPS/Content/" → "OEBPS/Text/ch1.xhtml". */
private fun resolve(base: String, href: String): String {
    val clean = runCatching { URLDecoder.decode(href.substringBefore('#').replace("+", "%2B"), "UTF-8") }
        .getOrDefault(href.substringBefore('#'))
    val parts = ArrayDeque<String>()
    for (p in (base + clean).split('/')) {
        when (p) {
            "", "." -> Unit
            ".." -> parts.removeLastOrNull()
            else -> parts.addLast(p)
        }
    }
    return parts.joinToString("/")
}

/** Compares runs of digits by value, so "ch2" comes before "ch10". */
private val naturalOrder = Comparator<String> { a, b ->
    val ra = Regex("\\d+|\\D+").findAll(a.lowercase()).map { it.value }.toList()
    val rb = Regex("\\d+|\\D+").findAll(b.lowercase()).map { it.value }.toList()
    for (i in 0 until minOf(ra.size, rb.size)) {
        val x = ra[i]
        val y = rb[i]
        val cmp = if (x[0].isDigit() && y[0].isDigit()) {
            x.trimStart('0').length.compareTo(y.trimStart('0').length).takeIf { it != 0 } ?: x.trimStart('0').compareTo(y.trimStart('0'))
        } else {
            x.compareTo(y)
        }
        if (cmp != 0) return@Comparator cmp
    }
    ra.size.compareTo(rb.size)
}

private val ENTITY = Regex("&(#x[0-9a-fA-F]+|#\\d+|[a-zA-Z]+);")
private val NAMED = mapOf(
    "nbsp" to " ", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "amp" to "&",
    "mdash" to "—", "ndash" to "–", "hellip" to "…", "lsquo" to "‘", "rsquo" to "’",
    "ldquo" to "“", "rdquo" to "”", "copy" to "©",
)

internal fun stripHtml(raw: String): String =
    raw.replace(Regex("<[^>]+>"), " ")
        .replace(ENTITY) { m ->
            val e = m.groupValues[1]
            when {
                e.startsWith("#x") || e.startsWith("#X") -> e.substring(2).toIntOrNull(16)?.let(::codePoint)
                e.startsWith("#") -> e.substring(1).toIntOrNull()?.let(::codePoint)
                else -> NAMED[e]
            } ?: m.value
        }
        .replace(Regex("\\s+"), " ")
        .trim()

private fun codePoint(cp: Int): String? =
    if (Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else null
