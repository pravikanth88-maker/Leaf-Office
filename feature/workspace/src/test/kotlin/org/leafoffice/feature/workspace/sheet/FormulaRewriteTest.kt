package org.leafoffice.feature.workspace.sheet

import org.junit.Assert.assertEquals
import org.junit.Test

class FormulaRewriteTest {

    private fun fill(f: String, dRow: Int, dCol: Int = 0) = shiftRefs(f, dRow, dCol)
    private fun ins(f: String, at: Int, sheet: String = "Sheet1", home: String = "Sheet1") =
        rewriteFormula(f, RefEdit.InsertRows(sheet, at), home)
    private fun del(f: String, at: Int, count: Int = 1, sheet: String = "Sheet1", home: String = "Sheet1") =
        rewriteFormula(f, RefEdit.DeleteRows(sheet, at, count), home)
    private fun delCol(f: String, at: Int) = rewriteFormula(f, RefEdit.DeleteCols("Sheet1", at), "Sheet1")

    @Test fun fillMovesRelativeKeepsAbsolute() {
        assertEquals("=\$A\$1+B\$1+\$C2+D3", fill("=\$A\$1+A\$1+\$C1+C2", 1, 1))
        assertEquals("=SUM(C4:C7)+\$C\$1+E\$2+\$E5", fill("=SUM(B2:B5)+\$C\$1+D\$2+\$E3", 2, 1))
    }

    @Test fun fillLeavesTextFunctionsAndSheetNamesAlone() {
        assertEquals("=Sheet2!A2+\"B2\"", fill("=Sheet2!A1+\"B2\"", 1))
        assertEquals("=LOG10(A2)", fill("=LOG10(A1)", 1))
        assertEquals("=ATAN2(A2,B2)", fill("=ATAN2(A1,B1)", 1))
        assertEquals("=DEC2BIN(A2)", fill("=DEC2BIN(A1)", 1))
        assertEquals("='Q1 2024'!B4", fill("='Q1 2024'!B3", 1))
        assertEquals("=A2&\"A1\"", fill("=A1&\"A1\"", 1))
        assertEquals("=\"say \"\"B2\"\"\"&B3", fill("=\"say \"\"B2\"\"\"&B2", 1))
        assertEquals("=TRUE+1.5+A2", fill("=TRUE+1.5+A1", 1))
    }

    @Test fun fillOffGridIsRefError() {
        assertEquals("=#REF!", fill("=A1", -1))
    }

    @Test fun wholeColumnsAndRowsShift() {
        assertEquals("=SUM(B:B)", fill("=SUM(A:A)", 0, 1))
        assertEquals("=SUM(3:6)", fill("=SUM(2:5)", 1))
        assertEquals("=SUM(\$A:\$A)", fill("=SUM(\$A:\$A)", 0, 3))
    }

    @Test fun insertRowGrowsRangeAndMovesLaterRefs() {
        assertEquals("=SUM(B2:B6)", ins("=SUM(B2:B5)", at = 3))   // insert inside: grows
        assertEquals("=SUM(B3:B6)", ins("=SUM(B2:B5)", at = 1))   // insert above: moves
        assertEquals("=SUM(B2:B5)", ins("=SUM(B2:B5)", at = 5))   // insert below: unchanged
        assertEquals("=\$A\$4", ins("=\$A\$3", at = 1))           // absolute still moves on insert
    }

    @Test fun deleteRowShrinksRangeOrGivesRefError() {
        assertEquals("=SUM(B2:B4)", del("=SUM(B2:B5)", at = 1))   // delete the first row of the range
        assertEquals("=SUM(B2:B4)", del("=SUM(B2:B5)", at = 4))   // delete the last row
        assertEquals("=SUM(B2:B3)", del("=SUM(B2:B5)", at = 2, count = 2))
        assertEquals("=SUM(#REF!)", del("=SUM(B2:B3)", at = 1, count = 2))
        assertEquals("=#REF!+1", del("=A3+1", at = 2))
        assertEquals("=A2", del("=A3", at = 0))
        assertEquals("=A1", del("=A1", at = 3))
    }

    @Test fun deleteColumn() {
        assertEquals("=SUM(A1:B1)", delCol("=SUM(A1:C1)", at = 1))
        assertEquals("=#REF!", delCol("=B1", at = 1))
    }

    @Test fun structuralEditsRespectSheets() {
        // Formula on Sheet2 pointing at Sheet1: a row inserted on Sheet1 moves it.
        assertEquals("=Sheet1!A3+A2", ins("=Sheet1!A2+A2", at = 0, sheet = "Sheet1", home = "Sheet2"))
        // Formula on Sheet1 pointing at Sheet2: unaffected by inserting on Sheet1.
        assertEquals("=Sheet2!A2+A3", ins("=Sheet2!A2+A2", at = 0, sheet = "Sheet1", home = "Sheet1"))
        assertEquals("='My sheet'!B4", ins("='My sheet'!B3", at = 1, sheet = "my sheet", home = "Other"))
    }

    @Test fun workbookRewriteReachesOtherSheets() {
        val sheets = listOf(
            SheetTable("Data", listOf(listOf("1"), listOf("2"))),
            SheetTable("Summary", listOf(listOf("=SUM(Data!A1:A2)"))),
        )
        val out = rewriteWorkbook(sheets, RefEdit.InsertRows("Data", 0), skipIndex = 0)
        assertEquals("=SUM(Data!A2:A3)", out[1].rows[0][0])
    }

    @Test fun exponentIsLeftAssociative() {
        assertEquals("64", FormulaEngine.evaluate("=2^3^2", emptyList()))
        assertEquals("4", FormulaEngine.evaluate("=-2^2", emptyList()))
    }
}
