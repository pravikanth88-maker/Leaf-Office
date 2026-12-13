package org.leafoffice.feature.workspace.doc

import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.xml.parsers.SAXParserFactory

internal data class DocParagraph(
    val text: String,
    val isHeading: Boolean = false,
)

/**
 * Pure-JVM reader/writer for Word (.docx) and OpenDocument Text (.odt) files.
 */
internal object DocxCodec {

    fun parse(bytes: ByteArray): List<DocParagraph> {
        val entries = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory && entry.name.endsWith(".xml", ignoreCase = true)) {
                    entries[entry.name] = zis.readBytes()
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return when {
            entries.containsKey("word/document.xml") -> parseDocxXml(entries["word/document.xml"]!!)
            entries.containsKey("content.xml") -> parseOdtXml(entries["content.xml"]!!)
            else -> emptyList()
        }
    }

    fun toDocxBytes(paragraphs: List<DocParagraph>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            fun put(name: String, xml: String) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(xml.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }

            put(
                "[Content_Types].xml",
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                |<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                |<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                |<Default Extension="xml" ContentType="application/xml"/>
                |<Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
                |</Types>""".trimMargin(),
            )
            put(
                "_rels/.rels",
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                |<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                |<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
                |</Relationships>""".trimMargin(),
            )
            val body = paragraphs.joinToString("") { p ->
                val style = if (p.isHeading) """<w:pPr><w:pStyle w:val="Heading1"/></w:pPr>""" else ""
                """<w:p>$style<w:r><w:t xml:space="preserve">${escapeXml(p.text)}</w:t></w:r></w:p>"""
            }
            put(
                "word/document.xml",
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                |<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                |<w:body>$body<w:sectPr/></w:body>
                |</w:document>""".trimMargin(),
            )
        }
        return baos.toByteArray()
    }

    private fun parseDocxXml(xmlBytes: ByteArray): List<DocParagraph> {
        val paragraphs = mutableListOf<DocParagraph>()
        parseXml(xmlBytes, object : DefaultHandler() {
            private var inP = false
            private var inT = false
            private var isHeading = false
            private val buf = StringBuilder()

            override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
                when (qName.substringAfter(':')) {
                    "p" -> {
                        inP = true
                        isHeading = false
                        buf.setLength(0)
                    }
                    "pStyle" -> {
                        val v = attributes.getValue("w:val") ?: attributes.getValue("val") ?: ""
                        if (v.contains("Heading", ignoreCase = true) || v.contains("Title", ignoreCase = true)) {
                            isHeading = true
                        }
                    }
                    "t" -> if (inP) inT = true
                    "tab" -> if (inP) buf.append('\t')
                    "br" -> if (inP) buf.append('\n')
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (inP && inT) buf.appendRange(ch, start, start + length)
            }

            override fun endElement(uri: String?, localName: String?, qName: String) {
                when (qName.substringAfter(':')) {
                    "t" -> inT = false
                    "p" -> {
                        inP = false
                        paragraphs.add(DocParagraph(buf.toString(), isHeading))
                    }
                }
            }
        })
        return paragraphs
    }

    private fun parseOdtXml(xmlBytes: ByteArray): List<DocParagraph> {
        val paragraphs = mutableListOf<DocParagraph>()
        parseXml(xmlBytes, object : DefaultHandler() {
            private var inPara = false
            private var isHeading = false
            private val buf = StringBuilder()

            override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
                when (qName.substringAfter(':')) {
                    "h" -> {
                        inPara = true
                        isHeading = true
                        buf.setLength(0)
                    }
                    "p" -> {
                        inPara = true
                        isHeading = false
                        buf.setLength(0)
                    }
                    "tab" -> if (inPara) buf.append('\t')
                    "line-break" -> if (inPara) buf.append('\n')
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (inPara) buf.appendRange(ch, start, start + length)
            }

            override fun endElement(uri: String?, localName: String?, qName: String) {
                when (qName.substringAfter(':')) {
                    "h", "p" -> if (inPara) {
                        inPara = false
                        paragraphs.add(DocParagraph(buf.toString(), isHeading))
                    }
                }
            }
        })
        return paragraphs
    }

    private fun parseXml(bytes: ByteArray, handler: DefaultHandler) {
        val factory = SAXParserFactory.newInstance().apply { isNamespaceAware = false }
        factory.newSAXParser().parse(ByteArrayInputStream(bytes), handler)
    }

    private fun escapeXml(s: String): String = buildString(s.length) {
        for (ch in s) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(ch)
            }
        }
    }
}
