package org.leafoffice.feature.workspace.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfTablesTest {

    /** A run of [text] at column x, line y, with a width of half an em per character at 10 pt. */
    private fun run(x: Float, y: Float, text: String, size: Float = 10f) = Run(x, y, text.length * size * 0.5f, size, text)

    @Test
    fun simpleGridBecomesTable() {
        val runs = listOf(
            run(72f, 100f, "Item"), run(192f, 100f, "Qty"), run(312f, 100f, "Price"),
            run(72f, 114f, "Pens"), run(192f, 114f, "40"), run(312f, 114f, "0.80"),
            run(72f, 128f, "Folders"), run(192f, 128f, "15"), run(312f, 128f, "1.20"),
        )
        val tables = PdfTableFinder.find(0, runs)
        assertEquals(1, tables.size)
        assertEquals(
            listOf(listOf("Item", "Qty", "Price"), listOf("Pens", "40", "0.80"), listOf("Folders", "15", "1.20")),
            tables[0].rows,
        )
    }

    @Test
    fun paragraphTextIsNotATable() {
        val runs = listOf(
            run(72f, 100f, "This is an ordinary paragraph of text that runs"),
            run(72f, 114f, "across several lines and has no columns at all,"),
            run(72f, 128f, "so nothing should be found here."),
        )
        assertTrue(PdfTableFinder.find(0, runs).isEmpty())
    }

    @Test
    fun wordsDrawnSeparatelyJoinIntoOneCell() {
        // "Sticky" and "notes" drawn as two runs with a word-sized gap.
        val runs = listOf(
            run(72f, 100f, "Sticky"), run(105f, 100f, "notes"), run(192f, 100f, "20"),
            run(72f, 114f, "Pens"), run(192f, 114f, "40"),
        )
        val t = PdfTableFinder.find(0, runs).single()
        assertEquals(listOf("Sticky notes", "20"), t.rows[0])
    }

    @Test
    fun missingCellsLandInTheRightColumn() {
        val runs = listOf(
            run(72f, 100f, "Name"), run(192f, 100f, "Phone"), run(312f, 100f, "Email"),
            run(72f, 114f, "Asha"), run(312f, 114f, "asha@example.org"),
            run(72f, 128f, "Ben"), run(192f, 128f, "555-0101"), run(312f, 128f, "ben@example.org"),
        )
        val t = PdfTableFinder.find(0, runs).single()
        assertEquals(listOf("Asha", "", "asha@example.org"), t.rows[1])
    }

    @Test
    fun wrappedCellTextContinuesTheRowAbove() {
        val runs = listOf(
            run(72f, 100f, "Task"), run(250f, 100f, "Owner"),
            run(72f, 114f, "Write the release"), run(250f, 114f, "Ravi"),
            run(72f, 125f, "notes for v1.0"),
            run(72f, 139f, "Test"), run(250f, 139f, "Asha"),
        )
        val t = PdfTableFinder.find(0, runs).single()
        assertEquals(3, t.rows.size)
        assertEquals("Write the release notes for v1.0", t.rows[1][0])
    }

    @Test
    fun twoTablesSeparatedByAGap() {
        val a = listOf(run(72f, 100f, "A"), run(192f, 100f, "1"), run(72f, 114f, "B"), run(192f, 114f, "2"))
        val b = listOf(run(72f, 300f, "C"), run(192f, 300f, "3"), run(72f, 314f, "D"), run(192f, 314f, "4"))
        val tables = PdfTableFinder.find(2, a + b)
        assertEquals(2, tables.size)
        assertEquals(2, tables[1].page)
        assertEquals(listOf("C", "3"), tables[1].rows[0])
    }

    @Test
    fun extractedTablesRoundTripThroughXlsx() {
        val tables = listOf(
            FoundTable(0, listOf(listOf("Region", "Q1"), listOf("North", "1,250.00"), listOf("West", "(120.00)"))),
            FoundTable(0, listOf(listOf("A", "B"), listOf("x", "2"))),
        )
        val bytes = org.leafoffice.feature.workspace.sheet.SheetWriter.toXlsxBytes(tablesToSheets(tables))
        val wb = org.leafoffice.feature.workspace.sheet.SheetParser.parseWorkbook(bytes)
        assertEquals(listOf("Page 1", "Page 1 (2)"), wb.sheets.map { it.name })
        assertEquals(listOf("North", "1250"), wb.sheets[0].rows[1])
        assertEquals(listOf("West", "-120"), wb.sheets[0].rows[2])
    }

    @Test
    fun numbersBecomePlainForTheSheet() {
        assertEquals("1234.5", asSheetValue("1,234.50"))
        assertEquals("12", asSheetValue("$12"))
        assertEquals("-40", asSheetValue("(40)"))
        assertEquals("-3.5", asSheetValue("-3.5"))
        assertEquals("12%", asSheetValue("12%"))
        assertEquals("555-0101", asSheetValue("555-0101"))
        assertEquals("v1.0", asSheetValue("v1.0"))
    }
}
