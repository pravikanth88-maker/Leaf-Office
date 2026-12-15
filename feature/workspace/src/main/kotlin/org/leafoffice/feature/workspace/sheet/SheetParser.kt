package org.leafoffice.feature.workspace.sheet

import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import javax.xml.parsers.SAXParserFactory
import org.leafoffice.core.data.SafeZip
import org.leafoffice.feature.workspace.sheet.chart.ChartXml

internal data class ParsedWorkbook(
    val sheets: List<SheetTable>,
    val lossless: Boolean,
    /** Document properties and theme, written back unchanged on save. */
    val passthrough: Map<String, ByteArray> = emptyMap(),
)

/**
 * Pure-JVM parser for CSV/TSV, XLSX, and ODS files so spreadsheets work offline with zero native
 * dependencies and can be unit-tested directly on the JVM.
 */
internal object SheetParser {

    fun parseCsv(bytes: ByteArray, sheetName: String = "Sheet 1"): List<SheetTable> {
        val text = bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF")
        if (text.isBlank()) return listOf(SheetTable(sheetName, emptyList()))

        val delimiter = detectDelimiter(text)
        val rows = mutableListOf<List<String>>()
        val currentRow = mutableListOf<String>()
        val cell = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                inQuotes -> {
                    if (c == '"') {
                        if (i + 1 < text.length && text[i + 1] == '"') {
                            cell.append('"')
                            i++
                        } else {
                            inQuotes = false
                        }
                    } else {
                        cell.append(c)
                    }
                }
                c == '"' -> inQuotes = true
                c == delimiter -> {
                    currentRow.add(cell.toString())
                    cell.setLength(0)
                }
                c == '\r' || c == '\n' -> {
                    if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                    currentRow.add(cell.toString())
                    cell.setLength(0)
                    rows.add(currentRow.toList())
                    currentRow.clear()
                }
                else -> cell.append(c)
            }
            i++
        }
        if (cell.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow.add(cell.toString())
            rows.add(currentRow.toList())
        }
        return listOf(SheetTable(sheetName, rows))
    }

    fun parseZipSpreadsheet(bytes: ByteArray): List<SheetTable> = parseWorkbook(bytes).sheets

    /**
     * Reads an .xlsx or .ods workbook. [ParsedWorkbook.lossless] is true when everything in the file
     * is something Leaf Office models (values, formulas incl. shared ones, styles, widths, merges,
     * freeze panes, filters, hidden rows, charts) or carries through unchanged (document
     * properties, theme). Only then is it safe to save over the original.
     */
    fun parseWorkbook(bytes: ByteArray): ParsedWorkbook {
        val names = SafeZip.entryNames(bytes)
        val entries = SafeZip.readEntries(bytes) {
            it.endsWith(".xml", ignoreCase = true) || it.endsWith(".rels", ignoreCase = true)
        }
        val partsLossless = names.isNotEmpty() && names.all(::isLeafXlsxPart)
        var unmodeled = false
        val sheets = when {
            entries.containsKey("content.xml") -> parseOds(entries["content.xml"]!!)
            entries.keys.any { it.startsWith("xl/worksheets/") } -> {
                val (parsed, sheetLossless) = parseXlsxDetailed(entries, keepFormulas = true)
                unmodeled = !sheetLossless
                parsed
            }
            else -> emptyList()
        }
        val passthrough = entries.filterKeys(::isPassthroughPart)
        return ParsedWorkbook(sheets, partsLossless && !unmodeled && sheets.isNotEmpty(), passthrough)
    }

    private val SHEET_PART = Regex("xl/worksheets/sheet\\d+\\.xml")
    private val SHEET_RELS_PART = Regex("xl/worksheets/_rels/sheet\\d+\\.xml\\.rels")
    private val DRAWING_PART = Regex("xl/drawings/drawing\\d+\\.xml")
    private val DRAWING_RELS_PART = Regex("xl/drawings/_rels/drawing\\d+\\.xml\\.rels")
    private val CHART_PART = Regex("xl/charts/chart\\d+\\.xml")
    private val THEME_PART = Regex("xl/theme/theme\\d+\\.xml")
    private val PRINTER_PART = Regex("xl/printerSettings/printerSettings\\d+\\.bin")

    /** Parts carried into the saved file byte for byte. */
    internal fun isPassthroughPart(name: String): Boolean =
        name == "docProps/core.xml" || name == "docProps/app.xml" || THEME_PART.matches(name)

    private fun isLeafXlsxPart(name: String): Boolean =
        name == "[Content_Types].xml" || name == "_rels/.rels" || name == "xl/workbook.xml" ||
            name == "xl/_rels/workbook.xml.rels" || name == "xl/styles.xml" || name == "xl/sharedStrings.xml" ||
            SHEET_PART.matches(name) || SHEET_RELS_PART.matches(name) ||
            DRAWING_PART.matches(name) || DRAWING_RELS_PART.matches(name) || CHART_PART.matches(name) ||
            isPassthroughPart(name) ||
            // Safe to drop: Excel rebuilds the calc chain, and printer settings are per-device.
            name == "xl/calcChain.xml" || PRINTER_PART.matches(name)
    fun detectDelimiter(text: String): Char {
        val firstLine = text.lineSequence().firstOrNull().orEmpty()
        val tabs = firstLine.count { it == '\t' }
        val commas = firstLine.count { it == ',' }
        val semis = firstLine.count { it == ';' }
        return when {
            tabs > commas && tabs > semis -> '\t'
            semis > commas -> ';'
            else -> ','
        }
    }

    private fun parseXlsxDetailed(entries: Map<String, ByteArray>, keepFormulas: Boolean): Pair<List<SheetTable>, Boolean> {
        val (sharedStrings, richText) = entries["xl/sharedStrings.xml"]?.let(::parseSharedStrings) ?: (emptyList<String>() to false)
        val workbook = entries["xl/workbook.xml"]?.let(::parseWorkbookInfo) ?: WorkbookInfo(emptyList(), false)
        val cellXfs = entries["xl/styles.xml"]?.let(XlsxStyles::parseStylesXml) ?: emptyList()
        val workbookRels = entries["xl/_rels/workbook.xml.rels"]?.let(::parseRels).orEmpty()

        // Sheets in workbook order, each found through its relationship (not by file number:
        // after a reorder in Excel, sheet3.xml can be the first tab).
        val byRel = workbook.sheets.mapNotNull { (name, rId) ->
            val path = workbookRels[rId]?.let { target ->
                if (target.startsWith("/")) target.removePrefix("/") else resolveRelativeXlPath("xl/$target")
            }
            if (path != null && entries.containsKey(path)) name to path else null
        }
        val sheetList = byRel.ifEmpty {
            entries.keys
                .filter { it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }
                .sortedWith(compareBy({ it.removePrefix("xl/worksheets/sheet").removeSuffix(".xml").toIntOrNull() ?: Int.MAX_VALUE }, { it }))
                .mapIndexed { i, p -> (workbook.sheets.getOrNull(i)?.first ?: "Sheet ${i + 1}") to p }
        }

        var allLossless = !richText && !workbook.unmodeled && byRel.size == workbook.sheets.size
        val sheets = sheetList.map { (name, path) ->
            val (table, wsLossless) = parseXlsxWorksheet(name, entries[path]!!, sharedStrings, cellXfs, keepFormulas)
            if (!wsLossless) allLossless = false
            val sNum = path.substringAfterLast("/sheet").removeSuffix(".xml")
            val sheetRels = entries[path.replaceAfterLast("/", "_rels/" + path.substringAfterLast("/") + ".rels")]?.let(::parseRels).orEmpty()
            // Relationships we don't write back (hyperlinks, comments, tables, images…) make the sheet lossy.
            if (sheetRels.values.any { !("drawing" in it || "printerSettings" in it) }) allLossless = false
            val drawingTarget = sheetRels.values.firstOrNull { "drawing" in it }
            val drawingPath = drawingTarget?.let { resolveRelativeXlPath("xl/worksheets/$it") }
            val parsedCharts = if (drawingPath != null && entries[drawingPath] != null) {
                val drawRelsPath = drawingPath.replace("xl/drawings/", "xl/drawings/_rels/") + ".rels"
                val drawRels = entries[drawRelsPath]?.let(::parseRels).orEmpty()
                // Pictures, shapes or text boxes alongside the charts would be dropped on save.
                if (drawRels.values.any { "chart" !in it }) allLossless = false
                val anchorCount = Regex("<(?:\\w+:)?(?:twoCellAnchor|oneCellAnchor|absoluteAnchor)[\\s>]")
                    .findAll(entries[drawingPath]!!.toString(Charsets.UTF_8)).count()
                if (anchorCount != drawRels.values.count { "chart" in it }) allLossless = false
                ChartXml.parseDrawingAnchors(entries[drawingPath]!!).mapIndexedNotNull { idx, (rId, anchor) ->
                    val target = drawRels[rId]?.let { resolveRelativeXlPath("xl/drawings/$it") }
                    val chartBytes = target?.let { entries[it] } ?: return@mapIndexedNotNull null
                    val parsed = ChartXml.parseChartXml(chartBytes, id = "chart_${sNum}_$idx", anchor = anchor)
                    if (parsed == null) allLossless = false
                    parsed
                }
            } else emptyList()
            table.copy(charts = parsedCharts)
        }
        return sheets to allLossless
    }

    private fun parseRels(xmlBytes: ByteArray): Map<String, String> {
        val map = mutableMapOf<String, String>()
        parseXml(xmlBytes, object : DefaultHandler() {
            override fun startElement(uri: String?, localName: String?, qName: String, attrs: Attributes) {
                if (qName.substringAfter(':') == "Relationship") {
                    val id = attrs.getValue("Id")
                    val target = attrs.getValue("Target")
                    if (id != null && target != null) map[id] = target
                }
            }
        })
        return map
    }

    private fun resolveRelativeXlPath(raw: String): String {
        val parts = mutableListOf<String>()
        raw.split('/').forEach { seg ->
            when (seg) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
                else -> parts.add(seg)
            }
        }
        return parts.joinToString("/")
    }

    /** Shared strings, and whether any of them carried rich-text runs (formatting we'd flatten). */
    private fun parseSharedStrings(xmlBytes: ByteArray): Pair<List<String>, Boolean> {
        val result = mutableListOf<String>()
        var rich = false
        parseXml(xmlBytes, object : DefaultHandler() {
            private var inSi = false
            private var inT = false
            private var inPhonetic = false
            private val current = StringBuilder()

            override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
                when (qName.substringAfter(':')) {
                    "si" -> {
                        inSi = true
                        current.setLength(0)
                    }
                    "r" -> if (inSi) rich = true
                    "rPh" -> inPhonetic = true
                    "t" -> if (inSi && !inPhonetic) inT = true
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (inSi && inT) current.appendRange(ch, start, start + length)
            }

            override fun endElement(uri: String?, localName: String?, qName: String) {
                when (qName.substringAfter(':')) {
                    "t" -> inT = false
                    "rPh" -> inPhonetic = false
                    "si" -> {
                        inSi = false
                        result.add(current.toString())
                    }
                }
            }
        })
        return result to rich
    }

    private data class WorkbookInfo(val sheets: List<Pair<String, String>>, val unmodeled: Boolean)

    /** Sheet names with their relationship ids, plus whether workbook.xml holds things we don't keep. */
    private fun parseWorkbookInfo(xmlBytes: ByteArray): WorkbookInfo {
        val sheets = mutableListOf<Pair<String, String>>()
        var unmodeled = false
        parseXml(xmlBytes, object : DefaultHandler() {
            private var inDefinedName = false
            private var definedName = ""

            override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
                when (qName.substringAfter(':')) {
                    "sheet" -> {
                        val name = attributes.getValue("name") ?: return
                        val rId = (0 until attributes.length)
                            .firstOrNull { attributes.getQName(it).substringAfter(':') == "id" }
                            ?.let(attributes::getValue).orEmpty()
                        sheets.add(name to rId)
                        // Hidden sheets would come back visible.
                        if (attributes.getValue("state").let { it != null && it != "visible" }) unmodeled = true
                    }
                    "definedName" -> {
                        inDefinedName = true
                        definedName = attributes.getValue("name").orEmpty()
                    }
                    "workbookProtection", "externalReferences", "pivotCaches" -> unmodeled = true
                }
            }

            override fun endElement(uri: String?, localName: String?, qName: String) {
                if (qName.substringAfter(':') == "definedName") {
                    // Print areas and print titles are fine to drop; named ranges used by formulas are not.
                    if (!definedName.startsWith("_xlnm.")) unmodeled = true
                    inDefinedName = false
                }
            }
        })
        return WorkbookInfo(sheets, unmodeled)
    }
    private fun parseXlsxWorksheet(
        sheetName: String,
        xmlBytes: ByteArray,
        sharedStrings: List<String>,
        cellXfs: List<CellStyle>,
        keepFormulas: Boolean,
    ): Pair<SheetTable, Boolean> {
        val rows = mutableListOf<List<String>>()
        val styles = mutableMapOf<CellRef, CellStyle>()
        val colWidths = mutableMapOf<Int, Float>()
        val hiddenRows = mutableSetOf<Int>()
        val merged = mutableListOf<CellRange>()
        val tables = mutableListOf<TableStyleRange>()
        var frozenRows = 0
        var frozenCols = 0
        var lossless = true

        parseXml(xmlBytes, object : DefaultHandler() {
            private var currentRow = mutableListOf<String>()
            private var currentRowIdx = 0
            private var cellType: String? = null
            private var cellStyleIdx: Int? = null
            private var cellColIndex = -1
            private var inValue = false
            private var inInlineT = false
            private var inFormula = false
            private val textBuf = StringBuilder()
            private val formulaBuf = StringBuilder()
            private var formulaType: String? = null
            private var sharedIndex: String? = null
            // Shared formulas: the master cell holds the text; followers only point at it by index.
            private val sharedMasters = HashMap<String, Triple<String, Int, Int>>()

            override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
                when (qName.substringAfter(':')) {
                    "pane" -> {
                        if (attributes.getValue("state") == "frozen") {
                            frozenCols = attributes.getValue("xSplit")?.toDoubleOrNull()?.toInt() ?: 0
                            frozenRows = attributes.getValue("ySplit")?.toDoubleOrNull()?.toInt() ?: 0
                        }
                    }
                    "col" -> {
                        val minC = (attributes.getValue("min")?.toIntOrNull() ?: 1) - 1
                        val maxC = (attributes.getValue("max")?.toIntOrNull() ?: (minC + 1)) - 1
                        val w = attributes.getValue("width")?.toFloatOrNull()
                        if (w != null && attributes.getValue("customWidth") == "1") {
                            for (c in minC..maxC) colWidths[c] = w * 7f
                        }
                    }
                    "row" -> {
                        currentRowIdx = attributes.getValue("r")?.toIntOrNull()?.minus(1) ?: rows.size
                        while (rows.size < currentRowIdx) rows.add(emptyList())
                        if (attributes.getValue("hidden") == "1") hiddenRows.add(currentRowIdx)
                        currentRow = mutableListOf()
                    }
                    "c" -> {
                        cellType = attributes.getValue("t")
                        cellStyleIdx = attributes.getValue("s")?.toIntOrNull()
                        val ref = attributes.getValue("r")
                        cellColIndex = ref?.let(::columnIndexFromRef) ?: currentRow.size
                        textBuf.setLength(0)
                        formulaBuf.setLength(0)
                    }
                    "v" -> inValue = true
                    "f" -> {
                        inFormula = keepFormulas
                        formulaType = attributes.getValue("t")
                        sharedIndex = attributes.getValue("si")
                        // Array and data-table formulas can't be represented as one cell's text.
                        if (formulaType == "array" || formulaType == "dataTable") lossless = false
                    }
                    "t" -> if (cellType == "inlineStr") inInlineT = true
                    "autoFilter" -> {
                        attributes.getValue("ref")?.let(::parseRange)?.let { r ->
                            tables.add(TableStyleRange(r, styleIndex = 0))
                        }
                    }
                    "mergeCell" -> {
                        attributes.getValue("ref")?.let(::parseRange)?.let(merged::add)
                    }
                    "conditionalFormatting", "dataValidations", "legacyDrawing", "legacyDrawingHF",
                    "sparklineGroups", "hyperlinks", "sheetProtection", "protectedRanges", "tableParts",
                    "picture", "oleObjects", "controls", "scenarios", "customSheetViews",
                    -> lossless = false
                    "extLst" -> lossless = false
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                when {
                    inFormula -> formulaBuf.appendRange(ch, start, start + length)
                    inValue || inInlineT -> textBuf.appendRange(ch, start, start + length)
                }
            }

            override fun endElement(uri: String?, localName: String?, qName: String) {
                when (qName.substringAfter(':')) {
                    "v" -> inValue = false
                    "f" -> inFormula = false
                    "t" -> inInlineT = false
                    "c" -> {
                        val raw = textBuf.toString()
                        val sharedFollower = formulaType == "shared" && formulaBuf.isBlank() && sharedIndex != null
                        if (formulaType == "shared" && formulaBuf.isNotBlank() && sharedIndex != null) {
                            sharedMasters[sharedIndex!!] = Triple("=$formulaBuf", currentRowIdx, cellColIndex)
                        }
                        val value = when {
                            sharedFollower && keepFormulas -> {
                                val master = sharedMasters[sharedIndex!!]
                                if (master == null) {
                                    lossless = false
                                    raw
                                } else {
                                    shiftRefs(master.first, currentRowIdx - master.second, cellColIndex - master.third)
                                }
                            }
                            formulaBuf.isNotEmpty() -> "=$formulaBuf"
                            cellType == "s" -> raw.toIntOrNull()?.let { sharedStrings.getOrNull(it) }.orEmpty()
                            cellType == "b" -> if (raw == "1") "TRUE" else "FALSE"
                            else -> raw
                        }
                        if (cellColIndex >= 0) {
                            while (currentRow.size < cellColIndex) currentRow.add("")
                            currentRow.add(value)
                            cellStyleIdx?.let { idx ->
                                cellXfs.getOrNull(idx)?.takeIf { it != CellStyle() }?.let { st ->
                                    styles[CellRef(currentRowIdx, cellColIndex)] = st
                                }
                            }
                        }
                        cellType = null
                        cellStyleIdx = null
                        formulaType = null
                        sharedIndex = null
                    }
                    "row" -> rows.add(currentRow.toList())
                }
            }
        })
        return SheetTable(
            name = sheetName,
            rows = rows,
            styles = styles,
            colWidths = colWidths,
            frozenRows = frozenRows,
            frozenCols = frozenCols,
            tables = tables,
            hiddenRows = hiddenRows,
            merged = merged,
        ) to lossless
    }

    private fun parseOds(xmlBytes: ByteArray): List<SheetTable> {
        val tables = mutableListOf<SheetTable>()
        parseXml(xmlBytes, object : DefaultHandler() {
            private var currentTableName = "Sheet 1"
            private var currentRows = mutableListOf<List<String>>()
            private var currentRow = mutableListOf<String>()
            private var cellRepeat = 1
            private var inCell = false
            private var inTextP = false
            private val cellText = StringBuilder()

            override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
                when (qName.substringAfter(':')) {
                    "table" -> {
                        currentTableName = attributes.getValue("table:name")
                            ?: attributes.getValue("name")
                            ?: "Sheet ${tables.size + 1}"
                        currentRows = mutableListOf()
                    }
                    "table-row" -> currentRow = mutableListOf()
                    "table-cell" -> {
                        inCell = true
                        cellText.setLength(0)
                        val rep = attributes.getValue("table:number-columns-repeated")
                            ?: attributes.getValue("number-columns-repeated")
                        cellRepeat = (rep?.toIntOrNull() ?: 1).coerceIn(1, 64)
                    }
                    "p" -> if (inCell) {
                        if (cellText.isNotEmpty()) cellText.append('\n')
                        inTextP = true
                    }
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (inCell && inTextP) cellText.appendRange(ch, start, start + length)
            }

            override fun endElement(uri: String?, localName: String?, qName: String) {
                when (qName.substringAfter(':')) {
                    "p" -> inTextP = false
                    "table-cell" -> {
                        inCell = false
                        val value = cellText.toString()
                        if (value.isNotEmpty() || currentRow.size < 64) {
                            repeat(cellRepeat) { currentRow.add(value) }
                        }
                    }
                    "table-row" -> {
                        while (currentRow.isNotEmpty() && currentRow.last().isEmpty()) {
                            currentRow.removeAt(currentRow.lastIndex)
                        }
                        if (currentRow.isNotEmpty() || currentRows.size < 200) {
                            currentRows.add(currentRow.toList())
                        }
                    }
                    "table" -> {
                        while (currentRows.isNotEmpty() && currentRows.last().isEmpty()) {
                            currentRows.removeAt(currentRows.lastIndex)
                        }
                        tables.add(SheetTable(currentTableName, currentRows.toList()))
                    }
                }
            }
        })
        return tables
    }

    private fun columnIndexFromRef(ref: String): Int {
        var col = 0
        for (ch in ref) {
            if (!ch.isLetter()) break
            col = col * 26 + (ch.uppercaseChar() - 'A' + 1)
        }
        return (col - 1).coerceAtLeast(0)
    }

    private fun parseXml(bytes: ByteArray, handler: DefaultHandler) = parseUntrustedXml(bytes, handler)
}

/** SAX parsing of XML from user files, with external entities switched off. */
/**
 * Parses XML from a file the user opened. Office XML never has a DOCTYPE, so one is refused
 * outright: that blocks entity-expansion attacks on every parser, including Android's, which
 * doesn't support the "disallow-doctype-decl" feature (setting it throws there).
 */
internal fun parseUntrustedXml(bytes: ByteArray, handler: DefaultHandler) {
    if (containsDoctype(bytes)) throw org.xml.sax.SAXException("XML with a DOCTYPE is not accepted")
    val factory = SAXParserFactory.newInstance().apply { isNamespaceAware = false }
    for ((feature, value) in listOf(
        "http://apache.org/xml/features/disallow-doctype-decl" to true,
        "http://xml.org/sax/features/external-general-entities" to false,
        "http://xml.org/sax/features/external-parameter-entities" to false,
    )) {
        try {
            factory.setFeature(feature, value)
        } catch (_: Exception) {
            // Parser without this feature (Android): the DOCTYPE check above covers it.
        }
    }
    factory.newSAXParser().parse(ByteArrayInputStream(bytes), handler)
}

private val DOCTYPE = "<!DOCTYPE".toByteArray(Charsets.US_ASCII)

/** True when [bytes] contain "<!DOCTYPE" in any letter case (UTF-8 or ASCII). */
internal fun containsDoctype(bytes: ByteArray): Boolean {
    outer@ for (i in 0..bytes.size - DOCTYPE.size) {
        for (k in DOCTYPE.indices) {
            val b = bytes[i + k].toInt().toChar().let { if (k >= 2) it.uppercaseChar() else it }
            if (b != DOCTYPE[k].toInt().toChar()) continue@outer
        }
        return true
    }
    return false
}