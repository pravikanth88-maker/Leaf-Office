package org.leafoffice.feature.workspace.sheet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SheetPdfLayoutTest {

    @Test
    fun paginatesDownThenOverWithHeaderRepeat() {
        val colWidths = listOf(100f, 100f, 100f)
        val pages = computeSheetPdfLayout(
            colWidthsPt = colWidths,
            rowCount = 5,
            rowHeightPt = 20f,
            contentWidthPt = 210f, // fits 2 cols, then 1 col
            contentHeightPt = 65f, // fits 3 rows first page, 2 rows later when repeating header
            repeatHeaderRow = true,
        )
        assertEquals(4, pages.size)
        // Down first (col 0..1), then over (col 2..2)
        assertEquals(0..1, pages[0].colStart..pages[0].colEnd)
        assertEquals(0..2, pages[0].rowStart..pages[0].rowEnd)
        assertFalse(pages[0].repeatHeader)

        assertEquals(0..1, pages[1].colStart..pages[1].colEnd)
        assertEquals(3..4, pages[1].rowStart..pages[1].rowEnd)
        assertTrue(pages[1].repeatHeader)

        assertEquals(2..2, pages[2].colStart..pages[2].colEnd)
        assertEquals(0..2, pages[2].rowStart..pages[2].rowEnd)
        assertFalse(pages[2].repeatHeader)

        assertEquals(2..2, pages[3].colStart..pages[3].colEnd)
        assertEquals(3..4, pages[3].rowStart..pages[3].rowEnd)
        assertTrue(pages[3].repeatHeader)
        assertEquals(4, pages[3].pageNumber)
        assertEquals(4, pages[3].totalPages)
    }
}
