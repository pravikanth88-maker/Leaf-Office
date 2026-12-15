package org.leafoffice.feature.workspace.doc

import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.leafoffice.core.data.SafeZip

/** A piece of a document, in reading order. */
internal sealed interface DocBlock

internal data class DocParagraph(
    val text: String,
    val isHeading: Boolean = false,
) : DocBlock

/** A table as rows of cell texts (cells may differ in number per row). */
internal data class DocTable(val rows: List<List<String>>) : DocBlock

/** A picture, by its file name in [ParsedDoc.images]; size in points when the document gives it. */
internal data class DocImage(val name: String, val widthPt: Float = 0f, val heightPt: Float = 0f) : DocBlock

internal data class ParsedDoc(
    val blocks: List<DocBlock>,
    /** Picture bytes by file name (e.g. "image1.png"). */
    val images: Map<String, ByteArray>,
    /**
     * True when the file holds nothing beyond what [DocxCodec.toDocxBytes] writes (a document Leaf
     * Office created), so writing it back loses nothing and Save may overwrite it in place.
     */
    val lossless: Boolean,
) {
    val paragraphs: List<DocParagraph> get() = blocks.filterIsInstance<DocParagraph>()
}

/**
 * Pure-JVM reader/writer for Word (.docx) and OpenDocument Text (.odt) files.
 *
 * Kept: paragraph text, headings, tables (cell text) and pictures. Saving therefore never
 * overwrites a document that had more than that (formatting, styles, headers); see
 * [ParsedDoc.lossless].
 */
internal object DocxCodec {

    /** The parts [toDocxBytes] writes, besides pictures under word/media/. */
    private val LEAF_DOCX_PARTS = setOf(
        "[Content_Types].xml", "_rels/.rels", "word/document.xml", "word/_rels/document.xml.rels",
    )

    private const val EMU_PER_PT = 12700f

    fun parse(bytes: ByteArray): List<DocParagraph> = parseDocument(bytes).paragraphs

    fun parseDocument(bytes: ByteArray): ParsedDoc {
        val names = SafeZip.entryNames(bytes)
        val entries = SafeZip.readEntries(bytes) { name ->
            name == "word/document.xml" || name == "content.xml" || name == "word/_rels/document.xml.rels" ||
                name.startsWith("word/media/") || name.startsWith("Pictures/")
        }
        val (blocks, images) = when {
            entries.containsKey("word/document.xml") -> {
                val rels = entries["word/_rels/document.xml.rels"]?.let(::parseRels).orEmpty()
                parseDocxXml(entries["word/document.xml"]!!, rels, entries)
            }
            entries.containsKey("content.xml") -> parseOdtXml(entries["content.xml"]!!, entries)
            else -> emptyList<DocBlock>() to emptyMap()
        }
        val shownMedia = blocks.filterIsInstance<DocImage>().map { "word/media/${it.name}" }.toSet()
        val lossless = entries.containsKey("word/document.xml") &&
            names.all { it in LEAF_DOCX_PARTS || it in shownMedia }
        return ParsedDoc(blocks, images, lossless)
    }

    // -----------------------------------------------------------------------------------------
    // Writing
    // -----------------------------------------------------------------------------------------

    fun toDocxBytes(blocks: List<DocBlock>, images: Map<String, ByteArray> = emptyMap()): ByteArray {
        val pictures = blocks.filterIsInstance<DocImage>().map { it.name }.distinct().filter { it in images }
        val relId = pictures.withIndex().associate { (i, name) -> name to "rIdImg${i + 1}" }
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            fun put(name: String, data: ByteArray) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(data)
                zos.closeEntry()
            }
            fun put(name: String, xml: String) = put(name, xml.toByteArray(Charsets.UTF_8))

            val extensions = pictures.map { it.substringAfterLast('.', "bin").lowercase() }.distinct()
            put(
                "[Content_Types].xml",
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                |<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                |<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                |<Default Extension="xml" ContentType="application/xml"/>
                |${extensions.joinToString("") { """<Default Extension="$it" ContentType="${imageMime(it)}"/>""" }}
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
            if (pictures.isNotEmpty()) {
                put(
                    "word/_rels/document.xml.rels",
                    """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                    |<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                    |${pictures.joinToString("") { """<Relationship Id="${relId[it]}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="media/${escapeXml(it)}"/>""" }}
                    |</Relationships>""".trimMargin(),
                )
                pictures.forEach { put("word/media/$it", images.getValue(it)) }
            }
            var drawingId = 0
            val body = StringBuilder()
            for (block in blocks) {
                when (block) {
                    is DocParagraph -> {
                        val style = if (block.isHeading) """<w:pPr><w:pStyle w:val="Heading1"/></w:pPr>""" else ""
                        body.append("""<w:p>$style<w:r><w:t xml:space="preserve">${escapeXml(block.text)}</w:t></w:r></w:p>""")
                    }
                    is DocTable -> body.append(tableXml(block))
                    is DocImage -> {
                        val id = relId[block.name] ?: continue
                        val (w, h) = pictureSizePt(block, images[block.name])
                        body.append(drawingXml(++drawingId, id, block.name, w, h))
                    }
                }
            }
            // Word expects a paragraph, not a table, just before the section properties.
            if (blocks.lastOrNull() is DocTable) body.append("<w:p/>")
            put(
                "word/document.xml",
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                |<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:pic="http://schemas.openxmlformats.org/drawingml/2006/picture">
                |<w:body>$body<w:sectPr/></w:body>
                |</w:document>""".trimMargin(),
            )
        }
        return baos.toByteArray()
    }

    private fun tableXml(table: DocTable): String {
        val cols = table.rows.maxOfOrNull { it.size }?.coerceAtLeast(1) ?: 1
        val colTwips = 9000 / cols
        val border = """w:val="single" w:sz="4" w:space="0" w:color="808080""""
        return buildString {
            append("<w:tbl><w:tblPr><w:tblW w:w=\"0\" w:type=\"auto\"/><w:tblBorders>")
            for (side in listOf("top", "left", "bottom", "right", "insideH", "insideV")) append("<w:$side $border/>")
            append("</w:tblBorders></w:tblPr><w:tblGrid>")
            repeat(cols) { append("<w:gridCol w:w=\"$colTwips\"/>") }
            append("</w:tblGrid>")
            for (row in table.rows) {
                append("<w:tr>")
                for (c in 0 until cols) {
                    val text = row.getOrElse(c) { "" }
                    append("<w:tc><w:tcPr><w:tcW w:w=\"$colTwips\" w:type=\"dxa\"/></w:tcPr>")
                    append("<w:p><w:r><w:t xml:space=\"preserve\">${escapeXml(text)}</w:t></w:r></w:p></w:tc>")
                }
                append("</w:tr>")
            }
            append("</w:tbl>")
        }
    }

    private fun drawingXml(id: Int, relId: String, name: String, wPt: Float, hPt: Float): String {
        val cx = (wPt * EMU_PER_PT).toLong()
        val cy = (hPt * EMU_PER_PT).toLong()
        val n = escapeXml(name)
        return """<w:p><w:r><w:drawing><wp:inline distT="0" distB="0" distL="0" distR="0">""" +
            """<wp:extent cx="$cx" cy="$cy"/><wp:docPr id="$id" name="Picture $id"/>""" +
            """<a:graphic><a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/picture">""" +
            """<pic:pic><pic:nvPicPr><pic:cNvPr id="$id" name="$n"/><pic:cNvPicPr/></pic:nvPicPr>""" +
            """<pic:blipFill><a:blip r:embed="$relId"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>""" +
            """<pic:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="$cx" cy="$cy"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></pic:spPr>""" +
            """</pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>"""
    }

    private fun imageMime(ext: String): String = when (ext) {
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "gif" -> "image/gif"
        "bmp" -> "image/bmp"
        "tif", "tiff" -> "image/tiff"
        "webp" -> "image/webp"
        "emf" -> "image/x-emf"
        "wmf" -> "image/x-wmf"
        else -> "application/octet-stream"
    }

    // -----------------------------------------------------------------------------------------
    // Reading
    // -----------------------------------------------------------------------------------------

    /** Relationship id → part path inside the package (e.g. "word/media/image1.png"). */
    private fun parseRels(xml: ByteArray): Map<String, String> {
        val out = mutableMapOf<String, String>()
        parseXml(xml, object : DefaultHandler() {
            override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
                if (qName.substringAfter(':') != "Relationship") return
                if (attributes.getValue("TargetMode") == "External") return
                val id = attributes.getValue("Id") ?: return
                val target = attributes.getValue("Target") ?: return
                out[id] = if (target.startsWith("/")) target.removePrefix("/") else "word/" + target.removePrefix("./")
            }
        })
        return out
    }

    private fun attr(attributes: Attributes, local: String): String? {
        for (i in 0 until attributes.length) {
            val q = attributes.getQName(i)
            if (q == local || q.endsWith(":$local")) return attributes.getValue(i)
        }
        return null
    }

    private fun parseDocxXml(
        xmlBytes: ByteArray,
        rels: Map<String, String>,
        entries: Map<String, ByteArray>,
    ): Pair<List<DocBlock>, Map<String, ByteArray>> {
        val blocks = mutableListOf<DocBlock>()
        val images = linkedMapOf<String, ByteArray>()
        parseXml(xmlBytes, object : DefaultHandler() {
            private var inT = false
            private var isHeading = false
            private val buf = StringBuilder()
            private var tableDepth = 0
            private var rows = mutableListOf<List<String>>()
            private var row = mutableListOf<String>()
            private val cell = StringBuilder()
            private var extent: Pair<Float, Float>? = null
            private val pendingImages = mutableListOf<DocImage>()

            private fun addImage(relId: String) {
                val part = rels[relId] ?: return
                val data = entries[part] ?: return
                val name = part.substringAfterLast('/')
                images[name] = data
                val (w, h) = extent ?: (0f to 0f)
                pendingImages += DocImage(name, w, h)
                extent = null
            }

            override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
                when (qName.substringAfter(':')) {
                    "tbl" -> {
                        tableDepth++
                        if (tableDepth == 1) rows = mutableListOf()
                    }
                    "tr" -> if (tableDepth == 1) row = mutableListOf()
                    "tc" -> if (tableDepth == 1) cell.setLength(0)
                    "p" -> {
                        isHeading = false
                        buf.setLength(0)
                    }
                    "pStyle" -> {
                        val v = attr(attributes, "val") ?: ""
                        if (v.contains("Heading", ignoreCase = true) || v.contains("Title", ignoreCase = true)) {
                            isHeading = true
                        }
                    }
                    "t" -> inT = true
                    "tab" -> buf.append('\t')
                    "br" -> buf.append('\n')
                    "extent" -> {
                        val cx = attr(attributes, "cx")?.toFloatOrNull()
                        val cy = attr(attributes, "cy")?.toFloatOrNull()
                        if (cx != null && cy != null) extent = cx / EMU_PER_PT to cy / EMU_PER_PT
                    }
                    "blip" -> if (tableDepth == 0) attr(attributes, "embed")?.let(::addImage)
                    "imagedata" -> if (tableDepth == 0) attr(attributes, "id")?.let(::addImage)
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (inT) buf.appendRange(ch, start, start + length)
            }

            override fun endElement(uri: String?, localName: String?, qName: String) {
                when (qName.substringAfter(':')) {
                    "t" -> inT = false
                    "p" -> if (tableDepth > 0) {
                        val text = buf.toString().replace('\n', ' ').trim()
                        if (text.isNotEmpty()) {
                            if (cell.isNotEmpty()) cell.append(' ')
                            cell.append(text)
                        }
                    } else {
                        val text = buf.toString()
                        if (text.isNotBlank() || pendingImages.isEmpty()) blocks.add(DocParagraph(text, isHeading))
                        blocks.addAll(pendingImages)
                        pendingImages.clear()
                    }
                    "tc" -> if (tableDepth == 1) row.add(cell.toString())
                    "tr" -> if (tableDepth == 1) rows.add(row)
                    "tbl" -> {
                        if (tableDepth == 1 && rows.isNotEmpty()) blocks.add(DocTable(rows))
                        tableDepth--
                    }
                }
            }
        })
        return blocks to images
    }

    /** "16.5cm", "2in", "120pt", "300px" → points. */
    private fun lengthPt(value: String?): Float {
        val m = value?.let { Regex("""([\d.]+)\s*([a-z]*)""").find(it.trim()) } ?: return 0f
        val n = m.groupValues[1].toFloatOrNull() ?: return 0f
        return when (m.groupValues[2]) {
            "cm" -> n * 72f / 2.54f
            "mm" -> n * 72f / 25.4f
            "in" -> n * 72f
            "pc" -> n * 12f
            "px" -> n * 0.75f
            else -> n
        }
    }

    private fun parseOdtXml(xmlBytes: ByteArray, entries: Map<String, ByteArray>): Pair<List<DocBlock>, Map<String, ByteArray>> {
        val blocks = mutableListOf<DocBlock>()
        val images = linkedMapOf<String, ByteArray>()
        parseXml(xmlBytes, object : DefaultHandler() {
            private var inPara = false
            private var isHeading = false
            private val buf = StringBuilder()
            private var tableDepth = 0
            private var rows = mutableListOf<List<String>>()
            private var row = mutableListOf<String>()
            private val cell = StringBuilder()
            private var frame: Pair<Float, Float>? = null
            private val pendingImages = mutableListOf<DocImage>()

            override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
                when (qName.substringAfter(':')) {
                    "table" -> {
                        tableDepth++
                        if (tableDepth == 1) rows = mutableListOf()
                    }
                    "table-row" -> if (tableDepth == 1) row = mutableListOf()
                    "table-cell" -> if (tableDepth == 1) cell.setLength(0)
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
                    "frame" -> frame = lengthPt(attr(attributes, "width")) to lengthPt(attr(attributes, "height"))
                    "image" -> if (tableDepth == 0) {
                        val href = attr(attributes, "href") ?: return
                        val data = entries[href] ?: return
                        val name = href.substringAfterLast('/')
                        images[name] = data
                        val (w, h) = frame ?: (0f to 0f)
                        pendingImages += DocImage(name, w, h)
                    }
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (inPara) buf.appendRange(ch, start, start + length)
            }

            override fun endElement(uri: String?, localName: String?, qName: String) {
                when (qName.substringAfter(':')) {
                    "h", "p" -> if (inPara) {
                        inPara = false
                        if (tableDepth > 0) {
                            val text = buf.toString().replace('\n', ' ').trim()
                            if (text.isNotEmpty()) {
                                if (cell.isNotEmpty()) cell.append(' ')
                                cell.append(text)
                            }
                        } else {
                            val text = buf.toString()
                            if (text.isNotBlank() || pendingImages.isEmpty()) blocks.add(DocParagraph(text, isHeading))
                            blocks.addAll(pendingImages)
                            pendingImages.clear()
                        }
                    }
                    "frame" -> frame = null
                    "table-cell" -> if (tableDepth == 1) row.add(cell.toString())
                    "table-row" -> if (tableDepth == 1) rows.add(row)
                    "table" -> {
                        if (tableDepth == 1 && rows.isNotEmpty()) blocks.add(DocTable(rows))
                        tableDepth--
                    }
                }
            }
        })
        // Pictures anchored outside any paragraph.
        return blocks to images
    }

    private fun parseXml(bytes: ByteArray, handler: DefaultHandler) =
        org.leafoffice.feature.workspace.sheet.parseUntrustedXml(bytes, handler)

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

/** Pixel size from a PNG, GIF or JPEG header, or null. */
internal fun imagePixelSize(bytes: ByteArray?): Pair<Int, Int>? {
    if (bytes == null || bytes.size < 24) return null
    fun u16be(i: Int) = (bytes[i].toInt() and 0xFF shl 8) or (bytes[i + 1].toInt() and 0xFF)
    fun u32be(i: Int) = (u16be(i) shl 16) or u16be(i + 2)
    fun u16le(i: Int) = (bytes[i].toInt() and 0xFF) or (bytes[i + 1].toInt() and 0xFF shl 8)
    return when {
        bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() -> u32be(16) to u32be(20)
        bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() -> u16le(6) to u16le(8)
        bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() -> {
            var i = 2
            while (i + 9 < bytes.size) {
                if (bytes[i] != 0xFF.toByte()) return null
                val marker = bytes[i + 1].toInt() and 0xFF
                val len = u16be(i + 2)
                if (marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                    return u16be(i + 7) to u16be(i + 5)
                }
                i += 2 + len
            }
            null
        }
        else -> null
    }
}

/** A picture's size on the page in points: as the document says, else 96 dpi, capped to 6.5 in wide. */
internal fun pictureSizePt(image: DocImage, bytes: ByteArray?): Pair<Float, Float> {
    var (w, h) = if (image.widthPt > 0f && image.heightPt > 0f) image.widthPt to image.heightPt
    else imagePixelSize(bytes)?.let { (pw, ph) -> pw * 0.75f to ph * 0.75f } ?: (300f to 200f)
    val max = 468f
    if (w > max) {
        h *= max / w
        w = max
    }
    return w to h
}
