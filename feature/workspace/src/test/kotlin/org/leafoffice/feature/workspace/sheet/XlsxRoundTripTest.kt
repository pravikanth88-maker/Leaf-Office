package org.leafoffice.feature.workspace.sheet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class XlsxRoundTripTest {

    @Test
    fun roundTripsStylesMergesWidthsFreezeHiddenRowsAndAutoFilter() {
        val headerStyle = CellStyle(
            bold = true,
            italic = true,
            underline = true,
            textColor = 0xFFFFFFFF,
            fillColor = 0xFF2E6F40,
            hAlign = HAlign.Center,
            wrap = true,
            border = true,
            numFmt = NumFmt.Text,
        )
        val amountStyle = CellStyle(
            hAlign = HAlign.Right,
            numFmt = NumFmt.Currency,
            border = true,
        )
        val original = SheetTable(
            name = "Budget",
            rows = listOf(
                listOf("Item", "Amount"),
                listOf("Rent", "1200"),
                listOf("Hidden row", "50"),
                listOf("Total", "=SUM(B2:B3)"),
            ),
            styles = mapOf(
                CellRef(0, 0) to headerStyle,
                CellRef(0, 1) to headerStyle,
                CellRef(1, 1) to amountStyle,
            ),
            colWidths = mapOf(0 to 140f, 1 to 112f),
            frozenRows = 1,
            frozenCols = 1,
            tables = listOf(TableStyleRange(CellRange(0, 0, 3, 1), styleIndex = 0)),
            hiddenRows = setOf(2),
            merged = listOf(CellRange(3, 0, 3, 0)),
        )

        val bytes = SheetWriter.toXlsxBytes(listOf(original))
        val parsed = SheetParser.parseWorkbook(bytes)

        assertTrue("Expected lossless round-trip", parsed.lossless)
        assertEquals(1, parsed.sheets.size)
        val roundTripped = parsed.sheets.first()

        assertEquals(original.name, roundTripped.name)
        assertEquals(original.rows, roundTripped.rows)
        assertEquals(original.frozenRows, roundTripped.frozenRows)
        assertEquals(original.frozenCols, roundTripped.frozenCols)
        assertEquals(original.hiddenRows, roundTripped.hiddenRows)
        assertEquals(original.merged, roundTripped.merged)
        assertEquals(original.tables.map { it.range }, roundTripped.tables.map { it.range })
        assertEquals(original.styles[CellRef(0, 0)], roundTripped.styles[CellRef(0, 0)])
        assertEquals(original.styles[CellRef(1, 1)], roundTripped.styles[CellRef(1, 1)])
        assertEquals(original.colWidths[0]!!, roundTripped.colWidths[0]!!, 0.5f)
        assertEquals(original.colWidths[1]!!, roundTripped.colWidths[1]!!, 0.5f)
    }
}
