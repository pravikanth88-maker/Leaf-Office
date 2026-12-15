package org.leafoffice.feature.workspace.sheet

import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import javax.xml.parsers.SAXParserFactory
import org.leafoffice.core.data.SafeZip
import org.leafoffice.feature.workspace.sheet.chart.ChartXml

internal data class ParsedWorkbook(val sheets: List<SheetTable>, val lossless: Boolean)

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
     * Reads an .xlsx or .ods workbook. [ParsedWorkbook.lossless] is true only for workbooks Leaf
     * Office wrote itself (nothing but cell values and formulas), which are safe to overwrite.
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
        return ParsedWorkbook(sheets, partsLossless && !unmodeled && sheets.isNotEmpty())
    }

    private fun isLeafXlsxPart(name: String): Boolean =
        name == "[Content_Types].xml" || name == "_rels/.rels" || name == "xl/workbook.xml" ||
            name == "xl/_rels/workbook.xml.rels" || name == "xl/styles.xml" || name == "xl/sharedStrings.xml" ||
            Regex("xl/worksheets/sheet\\d+\\.xml").matches(name) ||
            Regex("xl/worksheets/_rels/sheet\\d+\\.xml\\.rels").matches(name) ||
            Regex("xl/drawings/drawing\\d+\\.xml").matches(name) ||
            Regex("xl/drawings/_rels/drawing\\d+\\.xml\\.rels").matches(name) ||
            Regex("xl/charts/chart\\d+\\.xml").matches(name)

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
        val sharedStrings = entries["xl/sharedStrings.xml"]?.let(::parseSharedStrings) ?: emptyList()
        val sheetNames = entries["xl/workbook.xml"]?.let(::parseWorkbookSheetNames) ?: emptyList()
        val cellXfs = entries["xl/styles.xml"]?.let(XlsxStyles::parseStylesXml) ?: emptyList()
        val sheetPaths = entries.keys
            .filter { it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }
            .sortedWith(compareBy({ it.removePrefix("xl/worksheets/sheet").removeSuffix(".xml").toIntOrNull() ?: Int.MAX_VALUE }, { it }))

        var allLossless = true
        val sheets = sheetPaths.mapIndexed { index, path ->
            val name = sheetNames.getOrNull(index) ?: "Sheet ${index + 1}"
            val (table, wsLossless) = parseXlsxWorksheet(name, entries[path]!!, sharedStrings, cellXfs, keepFormulas)
            if (!wsLossless) allLossless = false
            val sNum = path.removePrefix("xl/worksheets/sheet").removeSuffix(".xml")
            val drawingTarget = entries["xl/worksheets/_rels/sheet$sNum.xml.rels"]?.let(::parseRels)
                ?.values?.firstOrNull { "drawing" in it }
            val drawingPath = drawingTarget?.let { resolveRelativeXlPath("xl/worksheets/$it") }
            val parsedCharts = if (drawingPath != null && entries[drawingPath] != null) {
                val drawRelsPath = drawingPath.replace("xl/drawings/", "xl/drawings/_rels/") + ".rels"
                val drawRels = entries[drawRelsPath]?.let(::parseRels).orEmpty()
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

    private fun parseSharedStrings(xmlBytes: ByteArray): List<String> {
        val result = mutableListOf<String>()
        parseXml(xmlBytes, object : DefaultHandler() {
            private var inSi = false
            private var inT = false
            private val current = StringBuilder()

            override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
                when (qName.substringAfter(':')) {
                    "si" -> {
                        inSi = true
                        current.setLength(0)
                    }
                    "t" -> if (inSi) inT = true
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (inSi && inT) current.appendRange(ch, start, start + length)
            }

            override fun endElement(uri: String?, localName: String?, qName: String) {
                when (qName.substringAfter(':')) {
                    "t" -> inT = false
                    "si" -> {
                        inSi = false
                        result.add(current.toString())
                    }
                }
            }
        })
        return result
    }

    private fun parseWorkbookSheetNames(xmlBytes: ByteArray): List<String> {
        val names = mutableListOf<String>()
        parseXml(xmlBytes, object : DefaultHandler() {
            override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
                if (qName.substringAfter(':') == "sheet") {
                    attributes.getValue("name")?.let(names::add)
                }
            }
        })
        return names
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
                    "f" -> inFormula = keepFormulas
                    "t" -> if (cellType == "inlineStr") inInlineT = true
                    "autoFilter" -> {
                        attributes.getValue("ref")?.let(::parseRange)?.let { r ->
                            tables.add(TableStyleRange(r, styleIndex = 0))
                        }
                    }
                    "mergeCell" -> {
                        attributes.getValue("ref")?.let(::parseRange)?.let(merged::add)
                    }
                    "conditionalFormatting", "dataValidations", "legacyDrawing", "sparklineGroups" -> {
                        lossless = false
                    }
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
                        val value = when {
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
internal fun parseUntrustedXml(bytes: ByteArray, handler: DefaultHandler) {
    val factory = SAXParserFactory.newInstance().apply { isNamespaceAware = false }
    for (feature in listOf(
        "http://xml.org/sax/features/external-general-entities",
        "http://xml.org/sax/features/external-parameter-entities",
    )) {
        runCatching { factory.setFeature(feature, false) }
    }
    factory.newSAXParser().parse(ByteArrayInputStream(bytes), handler)
}
