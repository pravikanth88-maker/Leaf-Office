package org.leafoffice.feature.workspace.pdf

import org.leafoffice.core.pdf.PageSize
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.round

/**
 * Where every page sits in the continuous scroll, in pixels, for one zoom level.
 *
 * Each list item is a gap followed by its page (the last one also has a gap below it), so an
 * item's top is simply the sum of the items before it. Every page is fitted to the same width, as
 * mobile readers do: one landscape page in a portrait report must not shrink all the others.
 *
 * Pure arithmetic, so it is unit-tested and cheap enough to run on every frame of a pinch.
 */
internal class PdfLayout(
    private val pages: List<PageSize>,
    /** Width of every page at 100 %: the "fit" width for this viewport. */
    private val fitWidthPx: Float,
    val zoom: Float,
    val gapPx: Float,
    /** Space kept either side of the widest page. */
    private val sidePx: Float,
    private val viewportWidthPx: Float,
) {
    private val width = fitWidthPx * zoom
    private val tops = FloatArray(pages.size + 1).also { t ->
        for (i in pages.indices) t[i + 1] = t[i] + itemHeightOf(i)
    }

    val pageCount: Int get() = pages.size
    val totalHeight: Float get() = tops[pages.size]

    /** Wider than the viewport once zoomed in; the extra is scrolled sideways. */
    val contentWidth: Float = ceil(max(viewportWidthPx, width + 2 * sidePx))

    val pageWidth: Float get() = width
    fun pageHeight(i: Int): Float = width * pages[i].aspect

    /** Pixels per PDF point on page [i]. */
    fun pageScale(i: Int): Float = width / pages[i].width

    /** Left edge of every page in content coordinates (pages are centred). */
    val pageLeft: Float get() = (contentWidth - width) / 2

    fun itemHeight(i: Int): Float = tops[i + 1] - tops[i]
    fun itemTop(i: Int): Float = tops[i]

    // Whole pixels, so the list's real item sizes match this arithmetic exactly on long documents.
    private fun itemHeightOf(i: Int): Float =
        round(gapPx + pageHeight(i) + if (i == pages.lastIndex) gapPx else 0f)

    /** The item covering content position [y] (clamped to the document). */
    fun itemAt(y: Float): Int {
        if (y <= 0f) return 0
        // Binary search over the prefix sums: fine for documents with thousands of pages.
        var lo = 0
        var hi = pages.lastIndex
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (tops[mid] <= y) lo = mid else hi = mid - 1
        }
        return lo
    }

    /** Where content point [y] of this layout lands in [other]: same page, same spot on it. */
    fun mapY(y: Float, other: PdfLayout): Float {
        val i = itemAt(y)
        val intoPage = y - tops[i] - gapPx
        if (intoPage <= 0f) return other.itemTop(i) + (y - tops[i]) // in the gap above the page
        val fraction = intoPage / pageHeight(i)
        return other.itemTop(i) + gapPx + fraction * other.pageHeight(i)
    }

    /** Horizontal counterpart of [mapY]: pages are centred, so scale about the centre line. */
    fun mapX(x: Float, other: PdfLayout): Float =
        other.contentWidth / 2 + (x - contentWidth / 2) * (other.zoom / zoom)

    fun withZoom(z: Float) = PdfLayout(pages, fitWidthPx, z, gapPx, sidePx, viewportWidthPx)
}
