package org.leafoffice.feature.workspace.pdf

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.leafoffice.core.ai.ToolRequest
import org.leafoffice.core.engine.ContextBudget
import org.leafoffice.core.engine.ffi.PackedContextDto
import org.leafoffice.core.engine.ffi.PackedSourceDto
import org.leafoffice.feature.workspace.ai.TokenCounter

class PdfToolsTest {

    private val count: TokenCounter = { (it.length + 3) / 4 }

    private class FakePdf(private val rows: Int = 3) : PdfReader {
        override suspend fun pageCount() = 3
        override suspend fun outlineJson() =
            """[{"id":"a","title":"Lease","level":1,"unit_index":0},{"id":"b","title":"Rent","level":2,"unit_index":1}]"""
        override suspend fun pageText(page: Int) = when (page) {
            0 -> "This lease is between two parties."
            1 -> "Rent is due monthly. ".repeat(400)
            else -> ""
        }
        override suspend fun find(query: String, budget: ContextBudget) = PackedContextDto(
            sources = if (query == "rent") {
                listOf(PackedSourceDto(1u, "[S1] Page 2 · Lease > Rent", "c1", 1u, "Page 2", listOf("p1-b00"), false, "Rent is due monthly."))
            } else {
                emptyList()
            },
            usedTokens = 0u,
            truncated = false,
        )
        override suspend fun overview(budget: ContextBudget) = find("rent", budget)
        override suspend fun tableIds(page: Int) = if (page == 0) listOf("p0-t00") else emptyList()
        override suspend fun blockJson(id: String): String {
            val body = (1..rows).joinToString(",") { """["Item $it","₹${it},000.50"]""" }
            return """{"type":"table","header":["Item","Price"],"rows":[$body,["Total","₹6,001.50"]]}"""
        }
    }

    private fun PdfTools.call(name: String, vararg args: Pair<String, Any?>, maxTokens: Int = 1_000) =
        runBlocking { run(ToolRequest(name, mapOf(*args)), maxTokens) }

    @Test
    fun searchNumbersSourcesOncePerPassage() {
        val tools = PdfTools(FakePdf(), count)
        tools.call("read_pages", "first_page" to 1)
        assertEquals("[S2] Page 2 · Lease > Rent\nRent is due monthly.", tools.call("search", "query" to "rent"))
        // The same passage keeps its number.
        assertTrue(tools.call("search", "query" to "rent").startsWith("[S2]"))
        assertEquals(listOf(1 to 0, 2 to 1), tools.sources.map { it.first to it.second.page })
        assertEquals("p1-b00", tools.sources[1].second.nodeId)
        assertTrue("Nothing found" in tools.call("search", "query" to "cats"))
        assertTrue("Give a query" in tools.call("search"))
    }

    @Test
    fun readsPagesWithinTheLimit() {
        val tools = PdfTools(FakePdf(), count)
        assertEquals("[S1] Page 1\nThis lease is between two parties.", tools.call("read_pages", "first_page" to "1.0"))
        val long = tools.call("read_pages", "first_page" to 1.0, "last_page" to 99, maxTokens = 500)
        assertTrue(count(long) <= 500)
        assertTrue("Page 2 goes on" in long)
        assertTrue("no readable text" in tools.call("read_pages", "first_page" to 3))
        assertEquals("first_page must be a number from 1 to 3.", tools.call("read_pages", "first_page" to 9))
        assertEquals("first_page must be a number from 1 to 3.", tools.call("read_pages", "first_page" to "two"))
    }

    @Test
    fun tableFiguresCoverRowsThatAreNotShown() {
        val tools = PdfTools(FakePdf(rows = 3), count)
        val text = tools.call("read_table", "page" to 1)
        assertTrue(text, "Price: count=3 sum=6001.50 average=2000.5 min=1000.50 max=3000.50 (without 1 total row)" in text)
        assertTrue("Item 2 | ₹2,000.50" in text)
        assertEquals("p0-t00", tools.sources.single().second.nodeId)

        val long = PdfTools(FakePdf(rows = 900), count).call("read_table", "page" to 1, maxTokens = 300)
        assertTrue("count=900" in long)
        assertTrue("more rows not shown" in long)
        assertTrue(count(long) <= 300)

        assertTrue("No table" in tools.call("read_table", "page" to 2))
        assertTrue("table must be from 1 to 1" in tools.call("read_table", "page" to 1, "table" to 4))
    }

    @Test
    fun outlineAndUnknownTools() {
        val tools = PdfTools(FakePdf(), count)
        assertEquals("3 pages.\nLease (page 1)\n  Rent (page 2)", tools.call("get_outline"))
        assertTrue("There is no tool named delete" in tools.call("delete"))
        assertEquals("Reading pages 2–4…", tools.describe(ToolRequest("read_pages", mapOf("first_page" to 2, "last_page" to 4))))
    }

    @Test
    fun readsOnlyClearAmounts() {
        assertEquals("120000.50", parseAmount("₹1,20,000.50")?.toPlainString())
        assertEquals("-350", parseAmount("(350)")?.toPlainString())
        assertEquals("1500", parseAmount("Rs. 1,500/-")?.toPlainString())
        for (unclear in listOf("12,50", "1.234,56", "5 kg", "12%", "2024-01-05", "", "n/a")) assertNull(unclear, parseAmount(unclear))
    }

    @Test
    fun noFiguresForColumnsThatAreNotAllNumbers() {
        val figures = tableFigures(listOf("Qty", "Mixed", "Gap"), listOf(listOf("1", "2", "4"), listOf("3", "two", "-"), listOf("5", "7", "6")))
        assertEquals(2, figures.size)
        assertFalse(figures.any { it.startsWith("Mixed") })
        assertTrue(figures[1].startsWith("Gap: count=2 sum=10"))
    }
}
