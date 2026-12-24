package org.leafoffice.feature.workspace.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.leafoffice.feature.workspace.sheet.CellRef
import org.leafoffice.feature.workspace.sheet.SheetTable

class OfficeAiProposalsTest {

    @Test
    fun parsesOrdinaryReferences() {
        assertEquals(CellRef(11, 1), parseA1Ref("B12"))
        assertEquals(CellRef(0, 26), parseA1Ref(" aa1 "))
        assertEquals(CellRef(2, 0), parseA1Ref("Sheet1!A3"))
    }

    @Test
    fun refusesReferencesNoSpreadsheetHas() {
        assertNull(parseA1Ref("A99999999"))
        assertNull(parseA1Ref("A1048577"))
        assertNull(parseA1Ref("XFE1"))
        assertNull(parseA1Ref("ZZZZZZZZ1"))
        assertNull(parseA1Ref("A0"))
        assertNull(parseA1Ref("12"))
        assertNull(parseA1Ref("B"))
        assertEquals(CellRef(1_048_575, 16_383), parseA1Ref("XFD1048576"))
    }

    @Test
    fun onlyCellsNearTheDataCanBeEdited() {
        val table = SheetTable(name = "S", rows = listOf(listOf("Item", "Price"), listOf("Tea", "10")))
        assertTrue(isNearData(table, CellRef(2, 1)))
        assertTrue(isNearData(table, CellRef(1001, 101)))
        assertFalse(isNearData(table, CellRef(1002, 0)))
        assertFalse(isNearData(table, CellRef(0, 102)))
        assertTrue(isNearData(SheetTable(name = "Empty", rows = emptyList()), CellRef(0, 0)))
    }
}
