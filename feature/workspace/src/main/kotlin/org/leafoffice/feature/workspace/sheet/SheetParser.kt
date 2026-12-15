package org.leafoffice.feature.workspace.sheet

import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import javax.xml.parsers.SAXParserFactory
import org.leafoffice.core.data.SafeZip

internal data class ParsedWorkbook(val sheets: List<SheetTable>, val lossless: Boolean)

data class SheetTable(
    val name: String,
    val rows: List<List<String>>,
) {
    val columnCount: Int = rows.maxOfOrNull { it.size } ?: 0
}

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
        val entries = SafeZip.readEntries(bytes) { it.endsWith(".xml", ignoreCase = true) }
        val lossless = names.isNotEmpty() && names.all(::isLeafXlsxPart)
        val sheets = when {
            entries.containsKey("content.xml") -> parseOds(entries["content.xml"]!!)
            entries.keys.any { it.startsWith("xl/worksheets/") } -> parseXlsx(entries, keepFormulas = lossless)
            else -> emptyList()
        }
        return ParsedWorkbook(sheets, lossless && sheets.isNotEmpty())
    }

    private fun isLeafXlsxPart(name: String): Boolean =
        name == "[Content_Types].xml" || name == "_rels/.rels" || name == "xl/workbook.xml" ||
            name == "xl/_rels/workbook.xml.rels" || Regex("xl/worksheets/sheet\\d+\\.xml").matches(name)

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

    private fun parseXlsx(entries: Map<String, ByteArray>, keepFormulas: Boolean): List<SheetTable> {
        val sharedStrings = entries["xl/sharedStrings.xml"]?.let(::parseSharedStrings) ?: emptyList()
        val sheetNames = entries["xl/workbook.xml"]?.let(::parseWorkbookSheetNames) ?: emptyList()
        val sheetPaths = entries.keys
            .filter { it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }
            .sortedWith(compareBy({ it.removePrefix("xl/worksheets/sheet").removeSuffix(".xml").toIntOrNull() ?: Int.MAX_VALUE }, { it }))

        return sheetPaths.mapIndexed { index, path ->
            val name = sheetNames.getOrNull(index) ?: "Sheet ${index + 1}"
            val rows = parseXlsxWorksheet(entries[path]!!, sharedStrings, keepFormulas)
            SheetTable(name, rows)
        }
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

    private fun parseXlsxWorksheet(xmlBytes: ByteArray, sharedStrings: List<String>, keepFormulas: Boolean): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        parseXml(xmlBytes, object : DefaultHandler() {
            private var currentRow = mutableListOf<String>()
            private var cellType: String? = null
            private var cellColIndex = -1
            private var inValue = false
            private var inInlineT = false
            private var inFormula = false
            private val textBuf = StringBuilder()
            private val formulaBuf = StringBuilder()

            override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
                when (qName.substringAfter(':')) {
                    "row" -> currentRow = mutableListOf()
                    "c" -> {
                        cellType = attributes.getValue("t")
                        val ref = attributes.getValue("r")
                        cellColIndex = ref?.let(::columnIndexFromRef) ?: currentRow.size
                        textBuf.setLength(0)
                        formulaBuf.setLength(0)
                    }
                    "v" -> inValue = true
                    "f" -> inFormula = keepFormulas
                    "t" -> if (cellType == "inlineStr") inInlineT = true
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
                        }
                        cellType = null
                    }
                    "row" -> rows.add(currentRow.toList())
                }
            }
        })
        return rows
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
