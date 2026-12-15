package org.leafoffice.feature.workspace.sheet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class FormulaEngineTest {

    @Test
    fun everyCatalogFunctionIsImplementedInEngine() {
        val sampleRows = listOf(
            listOf("10", "20", "30"),
            listOf("40", "50", "60"),
        )
        for (fn in formulaCatalog) {
            val args = when (fn.name) {
                "PI", "RAND", "TODAY", "NOW", "ROW", "COLUMN" -> ""
                "RANDBETWEEN" -> "1, 10"
                "DATE" -> "2024, 3, 1"
                "TIME" -> "12, 30, 0"
                "DATEDIF" -> "45292, 45352, \"D\""
                "NETWORKDAYS" -> "45292, 45299"
                "DAYS" -> "45352, 45292"
                "TEXT" -> "1234.5, \"#,##0\""
                "TEXTJOIN" -> "\",\", TRUE, A1:C1"
                "CHAR" -> "65"
                "CODE" -> "\"A\""
                "MID" -> "\"hello\", 2, 3"
                "REPLACE" -> "\"hello\", 2, 2, \"i\""
                "REPT" -> "\"a\", 3"
                "SUBSTITUTE" -> "\"aba\", \"a\", \"x\""
                "FIND", "SEARCH" -> "\"b\", \"abc\""
                "EXACT" -> "\"a\", \"a\""
                "PROPER" -> "\"hello world\""
                "VALUE" -> "\"42\""
                "VLOOKUP" -> "10, A1:C2, 2, FALSE"
                "HLOOKUP" -> "10, A1:C2, 2, FALSE"
                "XLOOKUP" -> "10, A1:A2, B1:B2"
                "INDEX" -> "A1:C2, 1, 2"
                "MATCH" -> "20, A1:C1, 0"
                "CHOOSE" -> "1, \"a\", \"b\""
                "LARGE", "SMALL" -> "A1:C1, 1"
                "RANK", "RANK.EQ" -> "20, A1:C1"
                "PERCENTILE", "PERCENTILE.INC" -> "A1:C1, 0.5"
                "QUARTILE", "QUARTILE.INC" -> "A1:C1, 2"
                "SUMIF", "AVERAGEIF" -> "A1:C1, \">10\", A1:C1"
                "COUNTIF" -> "A1:C1, \">10\""
                "SUMIFS", "AVERAGEIFS", "MAXIFS", "MINIFS" -> "A1:C1, A1:C1, \">10\""
                "COUNTIFS" -> "A1:C1, \">10\""
                "SWITCH" -> "1, 1, \"one\", \"other\""
                "IFS" -> "TRUE, 1"
                "IFERROR", "IFNA" -> "1, 0"
                "PMT" -> "0.05/12, 360, 200000"
                "IPMT", "PPMT" -> "0.05/12, 1, 360, 200000"
                "FV", "PV" -> "0.05, 10, -100"
                "NPER" -> "0.05, -100, 500"
                "RATE" -> "12, -100, 1000"
                "NPV" -> "0.1, 100, 200"
                "IRR" -> "{-100, 30, 40, 50}"
                "SUMPRODUCT" -> "A1:C1, A2:C2"
                "CEILING", "FLOOR" -> "7, 5"
                "MOD" -> "7, 3"
                "POWER", "POW" -> "2, 3"
                "LOG" -> "100, 10"
                "EDATE", "EOMONTH" -> "45292, 1"
                else -> "A1:C2"
            }
            val res = FormulaEngine.evaluate("=${fn.name}($args)", sampleRows)
            assertNotEquals("Catalog function ${fn.name} returned #NAME?", "#NAME?", res)
        }
    }

    @Test
    fun financeFunctionsMatchExcelValues() {
        val rows = emptyList<List<String>>()
        val pmt = FormulaEngine.evaluate("=PMT(0.05/12, 360, 200000)", rows).toDouble()
        assertEquals(-1073.6432, pmt, 0.01)

        val irr = FormulaEngine.evaluate("=IRR({-100, 30, 40, 50})", rows).toDouble()
        assertEquals(0.0889, irr, 0.001)
    }

    @Test
    fun mathStatsLookupTextDateAndEdgeCases() {
        val rows = listOf(
            listOf("Key", "Val", "Note"),
            listOf("alpha", "10", "hello"),
            listOf("beta", "20", "world"),
            listOf("gamma", "text", ""),
        )
        assertEquals("30", FormulaEngine.evaluate("=SUM(B2:B4)", rows))
        assertEquals("15", FormulaEngine.evaluate("=AVERAGE(B2:B4)", rows))
        assertEquals("2", FormulaEngine.evaluate("=COUNT(B2:B4)", rows))
        assertEquals("1", FormulaEngine.evaluate("=COUNTBLANK(C2:C4)", rows))
        assertEquals("#DIV/0!", FormulaEngine.evaluate("=AVERAGE(C4:C4)", rows))
        assertEquals("20", FormulaEngine.evaluate("=VLOOKUP(\"beta\", A2:B4, 2, FALSE)", rows))
        assertEquals("#N/A", FormulaEngine.evaluate("=VLOOKUP(\"missing\", A2:B4, 2, FALSE)", rows))
        assertEquals("fallback", FormulaEngine.evaluate("=IFNA(VLOOKUP(\"missing\", A2:B4, 2, FALSE), \"fallback\")", rows))
        assertEquals("10", FormulaEngine.evaluate("=XLOOKUP(\"alpha\", A2:A4, B2:B4, 0, 0)", rows))
        assertEquals("ell", FormulaEngine.evaluate("=MID(\"hello\", 2, 3)", rows))
        assertEquals("1,234", FormulaEngine.evaluate("=TEXT(1234, \"#,##0\")", rows))
        assertEquals("2024", FormulaEngine.evaluate("=YEAR(DATE(2024, 3, 15))", rows))
        assertEquals("3", FormulaEngine.evaluate("=MONTH(DATE(2024, 3, 15))", rows))
        assertEquals("15", FormulaEngine.evaluate("=DAY(DATE(2024, 3, 15))", rows))
    }

    @Test
    fun crossSheetRefsCircularDetectionAndShiftRefs() {
        val sheets = listOf(
            SheetTable("Main", listOf(listOf("=Sheet2!A1 + 5", "=B1"), listOf("=A2"))),
            SheetTable("Sheet2", listOf(listOf("10"))),
        )
        assertEquals("15", FormulaEngine.evaluate("=Sheet2!A1 + 5", sheets[0].rows, sheets, 0, CellRef(0, 0)))
        assertEquals("#CIRC!", FormulaEngine.evaluate("=A2", sheets[0].rows, sheets, 0, CellRef(1, 0)))

        assertEquals("=\$A\$1+B\$1+\$C2+D3", shiftRefs("=\$A\$1+A\$1+\$C1+C2", dRow = 1, dCol = 1))
        val active = activeSignatureCall("=VLOOKUP(B2, D2:E9, ", 20)
        assertTrue(active != null && active.first.name == "VLOOKUP" && active.second == 2)
    }
}
