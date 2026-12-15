package org.leafoffice.core.data

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import java.util.concurrent.ConcurrentHashMap
import javax.xml.XMLConstants
import javax.xml.parsers.SAXParserFactory

data class SheetPreviewData(val rows: List<List<String>>)

data class DocPreviewData(val heading: String?, val lines: List<String>)

/**
 * Pure, bounded mini-preview extractors for spreadsheets and Word/ODT documents so `feature:home`
 * can render real content previews without depending on `feature:workspace`.
 */
object MiniPreviewExtractor {
    private val sheetCache = ConcurrentHashMap<String, SheetPreviewData>()
    private val docCache = ConcurrentHashMap<String, DocPreviewData>()

    fun getCachedSheet(key: String): SheetPreviewData? = sheetCache[key]
    fun putCachedSheet(key: String, data: SheetPreviewData) {
        if (sheetCache.size > 200) sheetCache.clear()
        sheetCache[key] = data
    }

    fun getCachedDoc(key: String): DocPreviewData? = docCache[key]
    fun putCachedDoc(key: String, data: DocPreviewData) {
        if (docCache.size > 200) docCache.clear()
        docCache[key] = data
    }

    fun extractSheetMiniPreview(
        bytes: ByteArray,
        fileName: String,
        maxRows: Int = 8,
        maxCols: Int = 5,
    ): SheetPreviewData {
        val lower = fileName.lowercase()
        if (lower.endsWith(".csv") || lower.endsWith(".tsv")) {
            val text = bytes.toString(Charsets.UTF_8)
            val delim = if (lower.endsWith(".tsv")) '\t' else ','
            val rows = text.lineSequence()
                .filter { it.isNotBlank() }
                .take(maxRows)
                .map { line -> line.split(delim).take(maxCols).map { it.trim().trim('"') } }
                .toList()
            return SheetPreviewData(rows)
        }

        val entries = SafeZip.readEntries(bytes) { name ->
            name == "xl/sharedStrings.xml" ||
                name == "xl/worksheets/sheet1.xml" ||
                name == "content.xml"
        }

        val sheet1 = entries["xl/worksheets/sheet1.xml"]
        if (sheet1 != null) {
            val shared = entries["xl/sharedStrings.xml"]?.let(::parseSharedStrings).orEmpty()
            return SheetPreviewData(parseXlsxFirstRows(sheet1, shared, maxRows, maxCols))
        }

        val odsContent = entries["content.xml"]
        if (odsContent != null) {
            return SheetPreviewData(parseOdsFirstRows(odsContent, maxRows, maxCols))
        }

        return SheetPreviewData(emptyList())
    }

    fun extractDocMiniPreview(
        bytes: ByteArray,
        fileName: String,
        maxLines: Int = 6,
    ): DocPreviewData {
        val lower = fileName.lowercase()
        val entries = SafeZip.readEntries(bytes) { name ->
            name == "word/document.xml" || name == "content.xml"
        }
        val xmlBytes = if (lower.endsWith(".odt")) entries["content.xml"] else entries["word/document.xml"]
        if (xmlBytes == null) return DocPreviewData(null, emptyList())

        val paragraphs = mutableListOf<Pair<Boolean, String>>()
        parseUntrustedXml(
            xmlBytes,
            object : DefaultHandler() {
                private val current = StringBuilder()
                private var inParagraph = false
                private var isHeading = false

                override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
                    val tag = localName?.takeIf { it.isNotEmpty() } ?: qName.substringAfter(':')
                    when (tag) {
                        "p", "h" -> {
                            inParagraph = true
                            current.clear()
                            isHeading = tag == "h"
                        }
                        "pStyle" -> {
                            val valAttr = attributes.getValue("w:val") ?: attributes.getValue("val") ?: ""
                            if (valAttr.contains("Heading", ignoreCase = true) ||
                                valAttr.contains("Title", ignoreCase = true)
                            ) {
                                isHeading = true
                            }
                        }
                    }
                }

                override fun characters(ch: CharArray, start: Int, length: Int) {
                    if (inParagraph) current.append(ch, start, length)
                }

                override fun endElement(uri: String?, localName: String?, qName: String) {
                    val tag = localName?.takeIf { it.isNotEmpty() } ?: qName.substringAfter(':')
                    if ((tag == "p" || tag == "h") && inParagraph) {
                        val text = current.toString().trim()
                        if (text.isNotEmpty() && paragraphs.size <= maxLines + 2) {
                            paragraphs.add(isHeading to text)
                        }
                        inParagraph = false
                        isHeading = false
                    }
                }
            },
        )

        if (paragraphs.isEmpty()) return DocPreviewData(null, emptyList())
        val first = paragraphs.first()
        val heading = if (first.first) first.second else null
        val body = (if (heading != null) paragraphs.drop(1) else paragraphs)
            .map { it.second }
            .take(maxLines)
        return DocPreviewData(heading, body)
    }

    private fun parseSharedStrings(xmlBytes: ByteArray): List<String> {
        val list = mutableListOf<String>()
        parseUntrustedXml(
            xmlBytes,
            object : DefaultHandler() {
                private val sb = StringBuilder()
                private var inSi = false
                private var inT = false

                override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
                    val tag = localName?.takeIf { it.isNotEmpty() } ?: qName.substringAfter(':')
                    if (tag == "si") {
                        inSi = true
                        sb.clear()
                    } else if (tag == "t" && inSi) {
                        inT = true
                    }
                }

                override fun characters(ch: CharArray, start: Int, length: Int) {
                    if (inT) sb.append(ch, start, length)
                }

                override fun endElement(uri: String?, localName: String?, qName: String) {
                    val tag = localName?.takeIf { it.isNotEmpty() } ?: qName.substringAfter(':')
                    if (tag == "t") inT = false
                    if (tag == "si" && inSi) {
                        list.add(sb.toString())
                        inSi = false
                    }
                }
            },
        )
        return list
    }

    private fun parseXlsxFirstRows(
        xmlBytes: ByteArray,
        shared: List<String>,
        maxRows: Int,
        maxCols: Int,
    ): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        parseUntrustedXml(
            xmlBytes,
            object : DefaultHandler() {
                private var currentRow = mutableListOf<String>()
                private var inRow = false
                private var cellType = ""
                private val cellVal = StringBuilder()
                private var inV = false
                private var inT = false

                override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
                    if (rows.size >= maxRows) return
                    val tag = localName?.takeIf { it.isNotEmpty() } ?: qName.substringAfter(':')
                    when (tag) {
                        "row" -> {
                            inRow = true
                            currentRow = mutableListOf()
                        }
                        "c" -> {
                            cellType = attributes.getValue("t") ?: ""
                            cellVal.clear()
                        }
                        "v" -> inV = true
                        "t" -> inT = true
                    }
                }

                override fun characters(ch: CharArray, start: Int, length: Int) {
                    if (inV || inT) cellVal.append(ch, start, length)
                }

                override fun endElement(uri: String?, localName: String?, qName: String) {
                    val tag = localName?.takeIf { it.isNotEmpty() } ?: qName.substringAfter(':')
                    when (tag) {
                        "v" -> inV = false
                        "t" -> inT = false
                        "c" -> if (inRow && currentRow.size < maxCols) {
                            val raw = cellVal.toString()
                            val value = if (cellType == "s") {
                                raw.toIntOrNull()?.let { shared.getOrNull(it) } ?: ""
                            } else {
                                raw
                            }
                            currentRow.add(value)
                        }
                        "row" -> if (inRow) {
                            if (currentRow.any { it.isNotBlank() } && rows.size < maxRows) {
                                rows.add(currentRow)
                            }
                            inRow = false
                        }
                    }
                }
            },
        )
        return rows
    }

    private fun parseOdsFirstRows(
        xmlBytes: ByteArray,
        maxRows: Int,
        maxCols: Int,
    ): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        parseUntrustedXml(
            xmlBytes,
            object : DefaultHandler() {
                private var currentRow = mutableListOf<String>()
                private var inRow = false
                private var inCell = false
                private var inP = false
                private val cellText = StringBuilder()

                override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
                    if (rows.size >= maxRows) return
                    val tag = localName?.takeIf { it.isNotEmpty() } ?: qName.substringAfter(':')
                    when (tag) {
                        "table-row" -> {
                            inRow = true
                            currentRow = mutableListOf()
                        }
                        "table-cell" -> if (inRow) {
                            inCell = true
                            cellText.clear()
                        }
                        "p" -> if (inCell) inP = true
                    }
                }

                override fun characters(ch: CharArray, start: Int, length: Int) {
                    if (inP) cellText.append(ch, start, length)
                }

                override fun endElement(uri: String?, localName: String?, qName: String) {
                    val tag = localName?.takeIf { it.isNotEmpty() } ?: qName.substringAfter(':')
                    when (tag) {
                        "p" -> inP = false
                        "table-cell" -> if (inCell) {
                            if (currentRow.size < maxCols) currentRow.add(cellText.toString().trim())
                            inCell = false
                        }
                        "table-row" -> if (inRow) {
                            if (currentRow.any { it.isNotBlank() } && rows.size < maxRows) {
                                rows.add(currentRow)
                            }
                            inRow = false
                        }
                    }
                }
            },
        )
        return rows
    }

    private fun parseUntrustedXml(xmlBytes: ByteArray, handler: DefaultHandler) {
        // Office XML has no DOCTYPE; refusing one blocks entity expansion on parsers (Android's)
        // that can't switch DOCTYPEs off.
        if (String(xmlBytes, Charsets.ISO_8859_1).contains("<!DOCTYPE", ignoreCase = true)) {
            throw org.xml.sax.SAXException("XML with a DOCTYPE is not accepted")
        }
        val factory = SAXParserFactory.newInstance().apply {
            isNamespaceAware = true
            try { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) } catch (_: Exception) {}
            try { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) } catch (_: Exception) {}
            try { setFeature("http://xml.org/sax/features/external-general-entities", false) } catch (_: Exception) {}
            try { setFeature("http://xml.org/sax/features/external-parameter-entities", false) } catch (_: Exception) {}
        }
        factory.newSAXParser().parse(InputSource(ByteArrayInputStream(xmlBytes)), handler)
    }
}
