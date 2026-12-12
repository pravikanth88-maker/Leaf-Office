package org.leafoffice.feature.workspace.pdf

import org.junit.Assert.assertEquals
import org.junit.Test
import org.leafoffice.core.pdf.PageSize

class PdfLayoutTest {

    private val a4 = PageSize(595f, 842f)
    private val landscape = PageSize(842f, 595f)

    private fun layout(pages: List<PageSize>, zoom: Float = 1f) =
        PdfLayout(pages, fitWidthPx = 1000f, zoom = zoom, gapPx = 20f, sidePx = 40f, viewportWidthPx = 1080f)

    @Test
    fun `items stack with a gap above each page and below the last`() {
        val l = layout(listOf(a4, a4, a4))
        val page = Math.round(842f * 1000f / 595f).toFloat()
        assertEquals(0f, l.itemTop(0))
        assertEquals(20f + page, l.itemHeight(0), 1f)
        assertEquals(2 * (20f + page), l.itemTop(2), 2f)
        assertEquals(3 * (20f + page) + 20f, l.totalHeight, 3f)
    }

    @Test
    fun `every page fits the width so a landscape page doesn't shrink the rest`() {
        val l = layout(listOf(a4, landscape))
        assertEquals(1000f, l.pageWidth, 0.5f)
        assertEquals(1000f * 842f / 595f, l.pageHeight(0), 0.5f)
        assertEquals(1000f * 595f / 842f, l.pageHeight(1), 0.5f)
    }

    @Test
    fun `itemAt finds the item under a content position`() {
        val l = layout(List(50) { a4 })
        for (i in listOf(0, 1, 17, 49)) {
            assertEquals(i, l.itemAt(l.itemTop(i) + 1f))
        }
        assertEquals(0, l.itemAt(-100f))
        assertEquals(49, l.itemAt(l.totalHeight + 100f))
    }

    @Test
    fun `zooming keeps the same spot on the same page`() {
        val from = layout(List(10) { a4 })
        val to = from.withZoom(2f)
        val y = from.itemTop(4) + from.gapPx + from.pageHeight(4) * 0.25f
        val mapped = to.mapY(y, to)
        assertEquals(y, from.mapY(y, from), 0.5f)
        val expected = to.itemTop(4) + to.gapPx + to.pageHeight(4) * 0.25f
        assertEquals(expected, from.mapY(y, to), 1f)
        assertEquals(mapped, to.mapY(mapped, to), 0.5f)
    }

    @Test
    fun `zooming in widens the content so it can be panned`() {
        val l = layout(listOf(a4), zoom = 2f)
        assertEquals(2000f + 80f, l.contentWidth, 1f)
        assertEquals(1080f, layout(listOf(a4), zoom = 0.5f).contentWidth, 1f)
    }
}
