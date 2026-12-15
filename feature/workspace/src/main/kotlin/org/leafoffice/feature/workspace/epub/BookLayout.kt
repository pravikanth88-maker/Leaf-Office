package org.leafoffice.feature.workspace.epub

import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

internal data class PageBlock(val text: String, val isTitle: Boolean)

/** One screen of a book. [chapter]/[para] mark where it starts, to keep the place on re-layout. */
internal data class BookPageText(val chapter: Int, val para: Int, val blocks: List<PageBlock>)

/**
 * Splits [chapters] into pages that fit [width] × [height] pixels exactly, the way a printed
 * book would: paragraphs flow on, a paragraph too long for the rest of a page breaks between two
 * lines, and every chapter starts on a new page. Measured with the same styles the pages are
 * drawn with, so nothing is cut off.
 */
internal suspend fun paginate(
    chapters: List<EpubChapter>,
    measurer: TextMeasurer,
    width: Int,
    height: Int,
    body: TextStyle,
    title: TextStyle,
    gapPx: Float,
    titleGapPx: Float,
): List<BookPageText> {
    val pages = ArrayList<BookPageText>()
    val constraints = Constraints(maxWidth = width.coerceAtLeast(1))
    for ((ci, chapter) in chapters.withIndex()) {
        var blocks = ArrayList<PageBlock>()
        var y = 0f
        var anchor = 0
        fun flush() {
            if (blocks.isNotEmpty()) pages.add(BookPageText(ci, anchor, blocks))
            blocks = ArrayList()
            y = 0f
        }
        val items = buildList {
            // A title taken from the first paragraph would only repeat it.
            if (chapter.title != chapter.paragraphs.firstOrNull()) add(-1 to chapter.title)
            chapter.paragraphs.forEachIndexed { i, p -> add(i to p) }
        }
        for ((pi, original) in items) {
            var text = original
            val isTitle = pi == -1
            val style = if (isTitle) title else body
            val gap = if (isTitle) titleGapPx else gapPx
            while (text.isNotEmpty()) {
                coroutineContext.ensureActive()
                if (blocks.isEmpty()) anchor = pi.coerceAtLeast(0)
                val r = measurer.measure(text, style, constraints = constraints, skipCache = true)
                val room = height - y
                if (r.size.height <= room) {
                    blocks.add(PageBlock(text, isTitle))
                    y += r.size.height + gap
                    text = ""
                    continue
                }
                var last = -1
                for (line in 0 until r.lineCount) {
                    if (r.getLineBottom(line) <= room) last = line else break
                }
                val cut = if (last >= 0 && !isTitle) r.getLineEnd(last, visibleEnd = false) else 0
                when {
                    cut in 1 until text.length -> {
                        blocks.add(PageBlock(text.substring(0, cut).trimEnd(), isTitle))
                        text = text.substring(cut).trimStart()
                        flush()
                    }
                    blocks.isEmpty() -> {
                        // Not even one line fits an empty page (tiny window): show it anyway.
                        blocks.add(PageBlock(text, isTitle))
                        text = ""
                        flush()
                    }
                    else -> flush()
                }
            }
        }
        flush()
    }
    return pages
}

/** The page holding the place ([chapter], [para]) after a re-layout. */
internal fun pageForAnchor(pages: List<BookPageText>, chapter: Int, para: Int): Int {
    var found = 0
    for ((i, p) in pages.withIndex()) {
        if (p.chapter < chapter || (p.chapter == chapter && p.para <= para)) found = i else break
    }
    return found
}
