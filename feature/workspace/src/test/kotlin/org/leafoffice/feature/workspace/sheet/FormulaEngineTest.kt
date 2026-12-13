package org.leafoffice.feature.workspace.sheet

import org.junit.Assert.assertEquals
import org.junit.Test

class FormulaEngineTest {

    private val sampleRows = listOf(
        listOf("Item", "Price", "Qty", "Total"),
        listOf("Apples", "10", "3", "=B2*C2"),
        listOf("Bananas", "5", "4", "=B3*C3"),
        listOf("Oranges", "12", "2", "=B4*C4"),
    )

    @Test
    fun evaluatesArithmeticAndChainedCellReferences() {
        assertEquals("30", FormulaEngine.evaluate("=B2*C2", sampleRows))
        assertEquals("74", FormulaEngine.evaluate("=SUM(D2:D4)", sampleRows))
        assertEquals("24.6667", FormulaEngine.evaluate("=AVERAGE(D2:D4)", sampleRows))
    }

    @Test
    fun evaluatesLogicTextAndConditionalAggregates() {
        assertEquals("High", FormulaEngine.evaluate("=IF(SUM(D2:D4)>50, \"High\", \"Low\")", sampleRows))
        assertEquals("2", FormulaEngine.evaluate("=COUNTIF(B2:B4, \">=10\")", sampleRows))
        assertEquals("54", FormulaEngine.evaluate("=SUMIF(B2:B4, \">=10\", D2:D4)", sampleRows))
        assertEquals("APPLES", FormulaEngine.evaluate("=UPPER(A2)", sampleRows))
    }

    @Test
    fun detectsDivisionByZeroAndCycles() {
        val cyclic = listOf(listOf("=B1", "=A1"))
        assertEquals("#DIV/0!", FormulaEngine.evaluate("=10/0", sampleRows))
        assertEquals("#CYCLE!", FormulaEngine.evaluate("=A1", cyclic))
    }
}
