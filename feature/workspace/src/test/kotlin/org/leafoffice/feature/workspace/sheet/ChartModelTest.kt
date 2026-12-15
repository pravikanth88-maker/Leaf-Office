package org.leafoffice.feature.workspace.sheet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.leafoffice.feature.workspace.sheet.chart.extractChartData
import org.leafoffice.feature.workspace.sheet.chart.niceTicks

class ChartModelTest {

    @Test
    fun extractsCategoriesAndEvaluatedSeries() {
        val table = SheetTable(
            name = "Sales",
            rows = listOf(
                listOf("Month", "North", "South"),
                listOf("Jan", "10", "20"),
                listOf("Feb", "=10+5", "25"),
                listOf("Mar", "30", "35"),
            ),
        )
        val spec = ChartSpec(
            id = "c1",
            type = ChartType.Column,
            data = CellRange(0, 0, 3, 2),
            title = "Q1 Sales",
            seriesInColumns = true,
            anchor = CellRange(0, 4, 8, 8),
        )
        val data = extractChartData(spec, table)
        assertEquals(listOf("Jan", "Feb", "Mar"), data.categories)
        assertEquals(2, data.series.size)
        assertEquals("North", data.series[0].name)
        assertEquals(listOf(10.0, 15.0, 30.0), data.series[0].values)
        assertEquals("South", data.series[1].name)
        assertEquals(listOf(20.0, 25.0, 35.0), data.series[1].values)
    }

    @Test
    fun generatesNiceTicksAndRoundTripsChartXlsx() {
        val ticks = niceTicks(0.0, 93.0, 5)
        assertTrue(ticks.first() <= 0.0)
        assertTrue(ticks.last() >= 93.0)

        val table = SheetTable(
            name = "Data",
            rows = listOf(
                listOf("Quarter", "Rev"),
                listOf("Q1", "100"),
                listOf("Q2", "150"),
            ),
            charts = listOf(
                ChartSpec(
                    id = "c1",
                    type = ChartType.Line,
                    data = CellRange(0, 0, 2, 1),
                    title = "Revenue",
                    anchor = CellRange(1, 3, 9, 7),
                ),
            ),
        )
        val bytes = SheetWriter.toXlsxBytes(listOf(table))
        val parsed = SheetParser.parseWorkbook(bytes)
        assertTrue(parsed.lossless)
        assertEquals(1, parsed.sheets.first().charts.size)
        val parsedChart = parsed.sheets.first().charts.first()
        assertEquals(ChartType.Line, parsedChart.type)
        assertEquals("Revenue", parsedChart.title)
        assertEquals(CellRange(1, 3, 9, 7), parsedChart.anchor)
    }
}
