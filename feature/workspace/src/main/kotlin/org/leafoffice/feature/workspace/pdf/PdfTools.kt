package org.leafoffice.feature.workspace.pdf

import org.json.JSONArray
import org.json.JSONObject
import org.leafoffice.core.ai.ToolParameter
import org.leafoffice.core.ai.ToolRequest
import org.leafoffice.core.ai.ToolSpec
import org.leafoffice.core.engine.ContextBudget
import org.leafoffice.core.engine.DocumentIntel
import org.leafoffice.core.engine.ffi.PackedContextDto
import org.leafoffice.feature.workspace.ai.DocumentTools
import org.leafoffice.feature.workspace.ai.TokenCounter
import org.leafoffice.feature.workspace.ai.fitText
import java.math.BigDecimal
import java.math.MathContext

/** What the tools need from the PDF engine. Pages are 0-based here, 1-based for the model. */
internal interface PdfReader {
    suspend fun pageCount(): Int
    suspend fun outlineJson(): String
    suspend fun pageText(page: Int): String?
    suspend fun find(query: String, budget: ContextBudget): PackedContextDto
    suspend fun overview(budget: ContextBudget): PackedContextDto
    suspend fun tableIds(page: Int): List<String>
    suspend fun blockJson(id: String): String?
}

internal class IntelPdfReader(private val intel: DocumentIntel) : PdfReader {
    override suspend fun pageCount() = intel.stats().units.toInt()
    override suspend fun outlineJson() = intel.outlineJson()
    override suspend fun pageText(page: Int) = intel.unitText(page)
    override suspend fun find(query: String, budget: ContextBudget) = intel.context(query, budget)
    override suspend fun overview(budget: ContextBudget) = intel.overview(budget)
    override suspend fun tableIds(page: Int) = intel.tableIds(page)
    override suspend fun blockJson(id: String) = intel.blockJson(id)
}

/**
 * The PDF engine as tools for the model. Every passage handed out gets a source number, so the
 * `[S3]` in an answer leads back to its page or block through [sources].
 */
internal class PdfTools(private val pdf: PdfReader, private val count: TokenCounter) : DocumentTools {

    private val found = LinkedHashMap<String, Pair<Int, AiCitation>>()

    val sources: List<Pair<Int, AiCitation>> get() = found.values.toList()

    override val specs = listOf(
        ToolSpec(
            "search",
            "Finds the passages about a topic, with their page numbers. Use this first for most questions.",
            listOf(ToolParameter("query", "string", "A few key words, for example: late payment penalty")),
        ),
        ToolSpec(
            "read_pages",
            "Reads the full text of one page or a few pages in a row.",
            listOf(
                ToolParameter("first_page", "integer", "Page number, starting at 1"),
                ToolParameter("last_page", "integer", "Last page to read; leave out for one page", required = false),
            ),
        ),
        ToolSpec(
            "read_table",
            "Reads a table with the exact sum, average, lowest and highest value of each number column. Use this for totals; never add numbers yourself.",
            listOf(
                ToolParameter("page", "integer", "Page the table is on"),
                ToolParameter("table", "integer", "Which table on that page, starting at 1; default 1", required = false),
            ),
        ),
        ToolSpec("get_outline", "Lists the document's headings with their page numbers."),
        ToolSpec("read_overview", "Reads the start of every page. Use this to summarise the whole document."),
    )

    override fun describe(request: ToolRequest): String = when (request.name) {
        "search" -> "Searching for “${request.text("query").take(40)}”…"
        "read_pages" -> {
            val first = request.number("first_page")
            val last = request.number("last_page")
            if (first != null && last != null && last > first) "Reading pages $first–$last…" else "Reading page ${first ?: ""}…"
        }
        "read_table" -> "Reading a table on page ${request.number("page") ?: ""}…"
        "get_outline" -> "Reading the outline…"
        else -> "Reading the document…"
    }

    override suspend fun run(request: ToolRequest, maxTokens: Int): String = when (request.name) {
        "search" -> search(request.text("query"), maxTokens)
        "read_pages" -> readPages(request.number("first_page") ?: request.number("page"), request.number("last_page"), maxTokens)
        "read_table" -> readTable(request.number("page"), request.number("table") ?: 1, maxTokens)
        "get_outline" -> outline(maxTokens)
        "read_overview" -> pdf.overview(budget(maxTokens)).let { packed ->
            passages(packed).ifEmpty { "The document has no readable text." } +
                if (packed.truncated) "\n\n(Only the start of some pages is shown.)" else ""
        }
        else -> "There is no tool named ${request.name}. Use one of: ${specs.joinToString { it.name }}."
    }

    private fun budget(maxTokens: Int, maxSources: Int = 5) =
        ContextBudget(contextTokens = maxTokens, reservedPrompt = 0, reservedReply = 0, maxSources = maxSources)

    private suspend fun search(query: String, maxTokens: Int): String {
        if (query.isBlank()) return "Give a query with a few key words."
        return passages(pdf.find(query, budget(maxTokens)))
            .ifEmpty { "Nothing found for \"$query\". Try other words, or read the outline." }
    }

    /** Passages under this conversation's own source numbers. */
    private fun passages(packed: PackedContextDto): String = packed.sources.joinToString("\n\n") { s ->
        val number = source(
            AiCitation(
                page = s.unitIndex.toInt(),
                label = s.unitLabel,
                nodeId = s.sourceNodes.firstOrNull(),
                snippet = s.text.replace('\n', ' ').trim().take(48),
            ),
        )
        "[S$number] ${s.header.substringAfter("] ")}\n${s.text}"
    }

    private suspend fun readPages(first: Int?, last: Int?, maxTokens: Int): String {
        val pages = pdf.pageCount()
        if (first == null || first !in 1..pages) return "first_page must be a number from 1 to $pages."
        val out = StringBuilder()
        for (page in first..(last ?: first).coerceIn(first, pages)) {
            val header = "[S${source(AiCitation(page = page - 1, label = "Page $page"))}] Page $page\n"
            val text = pdf.pageText(page - 1)?.ifBlank { null } ?: "(no readable text; it may be a scanned image)"
            val left = maxTokens - count(out.toString()) - NOTE_TOKENS
            val fitted = fitText(header + text, left, count)
            // Not even a useful start of this page fits.
            if (out.isNotEmpty() && left < MIN_PAGE_TOKENS && fitted.length < header.length + text.length) {
                return "$out(Stopped before page $page: too long. Read it separately.)"
            }
            out.append(fitted).append("\n\n")
            if (fitted.length < header.length + text.length) {
                return "$out(Page $page goes on. Use search to find a detail in the rest.)"
            }
        }
        return out.trimEnd().toString()
    }

    private suspend fun readTable(page: Int?, number: Int, maxTokens: Int): String {
        val pages = pdf.pageCount()
        if (page == null || page !in 1..pages) return "page must be a number from 1 to $pages."
        val ids = pdf.tableIds(page - 1)
        if (ids.isEmpty()) return "No table was recognised on page $page. Use read_pages instead."
        if (number !in 1..ids.size) return "Page $page has ${ids.size} table(s); table must be from 1 to ${ids.size}."
        val id = ids[number - 1]
        val json = pdf.blockJson(id)?.let(::JSONObject) ?: return "That table could not be read. Use read_pages instead."
        val header = json.optJSONArray("header").cells()
        val rowsJson = json.optJSONArray("rows") ?: JSONArray()
        val rows = List(rowsJson.length()) { rowsJson.optJSONArray(it).cells() }

        val source = source(AiCitation(page = page - 1, label = "Page $page", nodeId = id, snippet = header.joinToString(" ").take(48)))
        val out = StringBuilder("[S$source] Page $page, table $number of ${ids.size}, ${rows.size} rows\n")
        val figures = tableFigures(header, rows)
        if (figures.isNotEmpty()) {
            out.append(fitText("Exact figures, from every row:\n${figures.joinToString("\n")}", maxTokens / 2, count)).append('\n')
        }
        if (header.isNotEmpty()) out.append(header.joinToString(" | ")).append('\n')
        var left = maxTokens - count(out.toString()) - NOTE_TOKENS
        for ((i, row) in rows.withIndex()) {
            val line = row.joinToString(" | ")
            left -= count(line) + 1
            if (left < 0) return "$out(${rows.size - i} more rows not shown.)"
            out.append(line).append('\n')
        }
        return out.trimEnd().toString()
    }

    private suspend fun outline(maxTokens: Int): String {
        val entries = JSONArray(pdf.outlineJson())
        val pages = pdf.pageCount()
        if (entries.length() == 0) return "No headings were recognised. The document has $pages pages; use search or read_pages."
        val lines = List(entries.length()) { i ->
            val e = entries.getJSONObject(i)
            "  ".repeat((e.optInt("level", 1) - 1).coerceIn(0, 4)) + "${e.optString("title").take(100)} (page ${e.optInt("unit_index") + 1})"
        }
        return fitText("$pages pages.\n${lines.joinToString("\n")}", maxTokens, count)
    }

    private fun source(citation: AiCitation): Int =
        found.getOrPut(citation.dedupeKey) { found.size + 1 to citation }.first

    private companion object {
        /** Room for the closing remark when something was cut. */
        const val NOTE_TOKENS = 30
        const val MIN_PAGE_TOKENS = 80
    }
}

private fun JSONArray?.cells(): List<String> = if (this == null) emptyList() else List(length()) { optString(it) }

/** The text of argument [name], which models sometimes send as another type. */
private fun ToolRequest.text(name: String): String = arguments[name]?.toString()?.trim().orEmpty()

/** A whole number, also from `5.0` or `"5"`. */
private fun ToolRequest.number(name: String): Int? =
    arguments[name]?.toString()?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() && it % 1.0 == 0.0 }?.toInt()

private val AMOUNT_REGEX = Regex("""(?:₹|\$|€|£|Rs\.?|INR)?\s*(-?(?:\d{1,3}(?:,\d{2,3})*,\d{3}|\d+)(?:\.\d+)?)(?:\s*/-)?""", RegexOption.IGNORE_CASE)
private val TOTAL_ROW_REGEX = Regex("""^(?:sub|grand|net)?[\s-]*totals?\b""", RegexOption.IGNORE_CASE)

/** An amount as written in a document: `₹1,20,000.50`, `(350)` for minus 350. Null for anything unclear, like `12,50`. */
internal fun parseAmount(cell: String): BigDecimal? {
    val text = cell.trim()
    val negative = text.startsWith("(") && text.endsWith(")")
    val match = AMOUNT_REGEX.matchEntire(if (negative) text.substring(1, text.length - 1).trim() else text) ?: return null
    val value = BigDecimal(match.groupValues[1].replace(",", ""))
    return if (negative) value.negate() else value
}

/**
 * One line of exact figures per number column. Rows that are totals themselves are left out, or
 * they would be counted twice; a column with a cell that isn't a clear number gets no figures.
 */
internal fun tableFigures(header: List<String>, rows: List<List<String>>): List<String> {
    val items = rows.filterNot { row -> row.any { TOTAL_ROW_REGEX.containsMatchIn(it.trim()) } }
    val skipped = rows.size - items.size
    val width = rows.maxOfOrNull { it.size } ?: 0
    return (0 until width).mapNotNull { c ->
        val cells = items.map { it.getOrNull(c).orEmpty() }.filterNot { it.isBlank() || it.trim() in setOf("-", "–", "—") }
        val values = cells.mapNotNull(::parseAmount)
        if (values.size < 2 || values.size < cells.size) return@mapNotNull null
        val sum = values.fold(BigDecimal.ZERO, BigDecimal::add)
        val average = sum.divide(BigDecimal(values.size), MathContext(12)).stripTrailingZeros()
        val name = header.getOrNull(c)?.ifBlank { null } ?: "Column ${c + 1}"
        "$name: count=${values.size} sum=${sum.toPlainString()} average=${average.toPlainString()} " +
            "min=${values.min().toPlainString()} max=${values.max().toPlainString()}" +
            if (skipped > 0) " (without $skipped total row${if (skipped > 1) "s" else ""})" else ""
    }
}
