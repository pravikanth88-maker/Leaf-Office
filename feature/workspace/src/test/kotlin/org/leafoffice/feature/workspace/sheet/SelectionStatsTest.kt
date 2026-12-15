package org.leafoffice.feature.workspace.sheet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SelectionStatsTest {

    @Test
    fun computesStatsIgnoringEmptyAndTextForNumericAggregates() {
        val s = stats(
            listOf(
                Value.Num(10.0),
                Value.Num(20.0),
                Value.Str("30"),
                Value.Str("label"),
                Value.Empty,
            ),
        )
        assertEquals(60.0, s.sum!!, 1e-9)
        assertEquals(20.0, s.average!!, 1e-9)
        assertEquals(4, s.count)
        assertEquals(3, s.numericCount)
        assertEquals(10.0, s.min!!, 1e-9)
        assertEquals(30.0, s.max!!, 1e-9)

        val textOnly = stats(listOf(Value.Str("abc"), Value.Empty))
        assertNull(textOnly.sum)
        assertEquals(1, textOnly.count)
        assertEquals(0, textOnly.numericCount)
    }

    @Test
    fun findsFirstEmptyCellBelowVerticalOrRightOfHorizontal() {
        val table = SheetTable(
            name = "S1",
            rows = listOf(
                listOf("10", "20"),
                listOf("30", ""),
                listOf("busy", ""),
            ),
        )
        assertEquals(CellRef(3, 0), findStatsInsertTarget(table, CellRange(0, 0, 1, 0)))
        assertEquals(CellRef(0, 2), findStatsInsertTarget(table, CellRange(0, 0, 0, 1)))
    }

    @Test
    fun removesDuplicateRowsKeepingFirstOccurrence() {
        val table = SheetTable(
            name = "S1",
            rows = listOf(
                listOf("A", "1"),
                listOf("B", "2"),
                listOf("A", "1"),
                listOf("C", "3"),
            ),
        )
        val deduped = removeDuplicateRowsInTable(table, CellRange(0, 0, 3, 1))
        assertEquals(3, deduped.rows.size)
        assertEquals(listOf("A", "1"), deduped.rows[0])
        assertEquals(listOf("B", "2"), deduped.rows[1])
        assertEquals(listOf("C", "3"), deduped.rows[2])
    }
}
