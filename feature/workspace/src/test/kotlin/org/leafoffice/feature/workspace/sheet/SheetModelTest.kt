package org.leafoffice.feature.workspace.sheet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SheetModelTest {

    @Test
    fun a1RoundTripAndDollarHandling() {
        assertEquals("A1", a1(CellRef(0, 0)))
        assertEquals("B2", a1(CellRef(1, 1)))
        assertEquals("AA10", a1(CellRef(9, 26)))

        assertEquals(CellRef(0, 0), parseA1("A1"))
        assertEquals(CellRef(1, 1), parseA1("\$B\$2"))
        assertEquals(CellRef(9, 26), parseA1("aa10"))
        assertEquals(CellRef(9, 26), parseA1("\$AA10"))
        assertNull(parseA1("A0"))
        assertNull(parseA1("123"))
        assertNull(parseA1(""))
    }

    @Test
    fun rangeNormalisationAndHelpers() {
        val reversed = parseRange("\$D\$9:\$B\$2")
        assertEquals(CellRange(1, 1, 8, 3), reversed)
        assertEquals("B2:D9", reversed?.toA1())
        assertEquals(8, reversed?.rowCount)
        assertEquals(3, reversed?.colCount)
        assertTrue(reversed!!.contains(1, 1))
        assertTrue(reversed.contains(8, 3))
        assertFalse(reversed.contains(0, 1))
        assertEquals(24, reversed.cells().size)

        val unnormalized = CellRange(5, 4, 2, 1).normalized()
        assertEquals(CellRange(2, 1, 5, 4), unnormalized)
        assertEquals(CellRange(1, 1, 1, 1), parseRange("B2"))
        assertNull(parseRange("B2:Z"))
    }
}
