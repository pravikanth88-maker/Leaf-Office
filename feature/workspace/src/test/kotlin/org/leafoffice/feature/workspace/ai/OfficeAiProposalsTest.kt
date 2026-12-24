package org.leafoffice.feature.workspace.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.leafoffice.core.model.DocumentRef
import org.leafoffice.core.model.FileKind
import org.leafoffice.feature.workspace.doc.WordSession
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

    /** A header, 500 numbers (1 to 500) in B2:B501, and row totals in C. */
    private val longSheet = SheetTable(
        name = "Sales",
        rows = listOf(listOf("Item", "Price", "Double")) + (1..500).map { listOf("Item $it", "$it", "=B${it + 1}*2") },
    )

    @Test
    fun columnTotalsCoverEveryRow() {
        val p = columnFormulaProposal(listOf(longSheet), 0, 1, "SUM")!!
        assertEquals("B502", p.refA1)
        assertEquals("=SUM(B2:B501)", p.newRawValue)
        assertEquals("125250", p.evaluatedPreview)
        assertEquals("=AVERAGE(C2:C501)", columnFormulaProposal(listOf(longSheet), 0, 2, "AVERAGE")!!.newRawValue)
        assertNull(columnFormulaProposal(listOf(longSheet), 0, 0, "SUM"))
    }

    @Test
    fun columnTotalsLeaveOutTotalsAlreadyThere() {
        val rows = listOf("Price", "10", "20", "=SUM(A2:A3)", "5", "=SUM(A5:A5)").map { listOf(it) }
        val p = columnFormulaProposal(listOf(SheetTable("S", rows)), 0, 0, "SUM")!!
        assertEquals("=SUM(A2:A3,A5:A5)", p.newRawValue)
        assertEquals("35", p.evaluatedPreview)
        assertEquals("A7", p.refA1)
    }

    @Test
    fun sheetPromptHasExactFiguresAndStaysInBudget() {
        val count: TokenCounter = { (it.length + 3) / 4 }
        val text = buildSheetContextText(listOf(longSheet), 0, CellRef(0, 1), 800, count)
        assertTrue(count(text) <= 800)
        assertTrue(text, "B \"Price\": B2:B501 count=500 sum=125250 average=250.5 min=1 max=500" in text)
        assertTrue("more rows not shown" in text)
    }

    @Test
    fun warnsWhenAFormulaStopsBeforeTheData() {
        val target = CellRef(501, 1)
        assertTrue(cutRangeWarning("=SUM(B2:B41)", longSheet, target)!!.contains("row 501"))
        assertNull(cutRangeWarning("=SUM(B2:B501)", longSheet, target))
        assertNull(cutRangeWarning("=SUM(Other!B2:B41)", longSheet, target))
        assertNull(cutRangeWarning("=SUM(A2:C2)", longSheet, target))
    }

    @Test
    fun ignoresEditsWithMissingParts() {
        assertNull(parseWordProposal("""{"find":"rent"}""", "The rent is due."))
        assertNull(parseWordProposal("""{"find":"rent","replace":null}""", "The rent is due."))
        assertEquals("", parseWordProposal("""{"find":"rent","replace":""}""", "The rent is due.")!!.replacementText)
        assertNull(parseSheetProposal("""{"cell":"B2"}""", listOf(longSheet), 0))
        assertEquals("7", parseSheetProposal("""{"cell":"B2","value":7}""", listOf(longSheet), 0)!!.newRawValue)
    }

    @Test
    fun changesTheChosenOneOfSeveralMatches() {
        val session = WordSession(1, DocumentRef(uri = "content://x", name = "a.docx", kind = FileKind.Document, detail = ""))
        session.draft.reset("Pay rent. Late rent costs more. No rent, no stay.")
        val p = parseWordProposal("""{"find":"rent","replace":"fee","reason":"r"}""", session.draft.text)!!
        assertEquals(3, p.matches.size)
        assertTrue(applyWordEdit(session, p.copy(matchIndex = 1)))
        assertEquals("Pay rent. Late fee costs more. No rent, no stay.", session.draft.text)
        // The text moved on since the proposal: refuse rather than change something else.
        assertFalse(applyWordEdit(session, p.copy(matchIndex = 1)))
    }
}
