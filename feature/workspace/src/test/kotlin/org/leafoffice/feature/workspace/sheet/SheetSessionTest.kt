package org.leafoffice.feature.workspace.sheet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.leafoffice.feature.workspace.editor.History

class SheetSessionTest {

    @Test
    fun pasteGrowsSheetAndFormatsTsvAndHtml() {
        val table = SheetTable(
            name = "Sheet1",
            rows = listOf(listOf("Item", "Price")),
        )
        val grid = parseClipboardGrid("Apple\t2.5\nBanana\t3.0")
        val pasted = applyPasteToTable(table, CellRef(1, 0), grid)

        assertEquals(3, pasted.rows.size)
        assertEquals(listOf("Apple", "2.5"), pasted.rows[1])
        assertEquals(listOf("Banana", "3.0"), pasted.rows[2])

        val range = CellRange.of(CellRef(1, 0), CellRef(2, 1))
        assertEquals("Apple\t2.5\nBanana\t3.0", formatRangeAsTsv(pasted.rows, range))
        assertEquals(
            "<table><tr><td>Apple</td><td>2.5</td></tr><tr><td>Banana</td><td>3.0</td></tr></table>",
            formatRangeAsHtml(pasted.rows, range),
        )
    }

    @Test
    fun insertAndDeleteRowShiftsStylesAndFormulas() {
        val base = SheetTable(
            name = "Budget",
            rows = listOf(
                listOf("Name", "Amount"),
                listOf("Rent", "100"),
                listOf("Food", "50"),
                listOf("Gas", "30"),
                listOf("Misc", "20"),
                listOf("Total", "=SUM(B2:B5)"),
            ),
            styles = mapOf(
                CellRef(5, 1) to CellStyle(bold = true),
            ),
        )

        val inserted = insertRowInTable(base, at = 2)
        assertEquals(7, inserted.rows.size)
        assertEquals("=SUM(B2:B6)", inserted.rows[6][1])
        assertNull(inserted.styles[CellRef(5, 1)])
        assertEquals(CellStyle(bold = true), inserted.styles[CellRef(6, 1)])

        val deletedBack = deleteRowInTable(inserted, at = 2)
        assertEquals(6, deletedBack.rows.size)
        assertEquals("=SUM(B2:B5)", deletedBack.rows[5][1])
        assertEquals(CellStyle(bold = true), deletedBack.styles[CellRef(5, 1)])

        // Deleting a referenced boundary row marks that reference #REF!
        val refBroken = deleteRowInTable(base, at = 1)
        assertEquals("=SUM(#REF!:B4)", refBroken.rows[4][1])
    }

    @Test
    fun undoRestoresPreviousState() {
        val history = History<List<SheetTable>>(40)
        val initial = listOf(SheetTable("S1", listOf(listOf("A"))))
        val edited = listOf(SheetTable("S1", listOf(listOf("B"))))
        history.record(initial)

        val undone = history.undo(edited)
        assertEquals(initial, undone)
        val redone = history.redo(undone!!)
        assertEquals(edited, redone)
    }
}
