package org.leafoffice.feature.workspace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.leafoffice.feature.workspace.doc.DocParagraph
import org.leafoffice.feature.workspace.doc.DocxCodec
import org.leafoffice.feature.workspace.epub.EpubLoadState
import org.leafoffice.feature.workspace.epub.parseEpub
import org.leafoffice.feature.workspace.epub.stripHtml
import org.leafoffice.feature.workspace.sheet.SheetParser
import org.leafoffice.feature.workspace.sheet.SheetTable
import org.leafoffice.feature.workspace.sheet.SheetWriter
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SavingSafetyTest {

    private fun zip(vararg entries: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            entries.forEach { (name, body) ->
                z.putNextEntry(ZipEntry(name))
                z.write(body.toByteArray())
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test
    fun ownDocxIsLossless_foreignDocxIsNot() {
        val own = DocxCodec.toDocxBytes(listOf(DocParagraph("Hello", isHeading = false)))
        assertTrue(DocxCodec.parseDocument(own).lossless)

        val withImage = zip(
            "[Content_Types].xml" to "<Types/>",
            "word/document.xml" to "<w:document><w:body><w:p><w:r><w:t>Hi</w:t></w:r></w:p></w:body></w:document>",
            "word/media/image1.png" to "png",
        )
        val parsed = DocxCodec.parseDocument(withImage)
        assertFalse(parsed.lossless)
        assertEquals("Hi", parsed.paragraphs.single().text)
    }

    @Test
    fun formulasAndNumbersSurviveXlsxRoundTrip() {
        val table = SheetTable("Data", listOf(listOf("Qty", "Price"), listOf("2", "0.5"), listOf("007", "=A2*B2")))
        val wb = SheetParser.parseWorkbook(SheetWriter.toXlsxBytes(listOf(table)))
        assertTrue(wb.lossless)
        val rows = wb.sheets.single().rows
        assertEquals("0.5", rows[1][1])
        assertEquals("007", rows[2][0]) // stays text: leading zero kept
        assertEquals("=A2*B2", rows[2][1])
    }

    @Test
    fun plainNumberRule() {
        listOf("0", "12", "-3.25", "0.5", "1e5").forEach { assertTrue(it, SheetWriter.isPlainNumber(it)) }
        listOf("007", "1,000", "1.", "abc", "").forEach { assertFalse(it, SheetWriter.isPlainNumber(it)) }
    }

    @Test
    fun csvKeepsItsDelimiter() {
        val table = SheetTable("x", listOf(listOf("a;b", "c")))
        assertEquals("\"a;b\";c", SheetWriter.toCsvBytes(table, ';').toString(Charsets.UTF_8))
    }

    @Test
    fun epubChaptersFollowSpine() {
        val book = zip(
            "META-INF/container.xml" to """<container><rootfiles><rootfile full-path="OEBPS/book.opf"/></rootfiles></container>""",
            "OEBPS/book.opf" to """<package><metadata><dc:title>My Book</dc:title></metadata>
                <manifest><item id="b" href="Text/b.xhtml"/><item id="a" href="Text/a.xhtml"/></manifest>
                <spine><itemref idref="b"/><itemref idref="a"/></spine></package>""",
            "OEBPS/Text/a.xhtml" to "<html><body><h1>Second</h1><p>Two</p></body></html>",
            "OEBPS/Text/b.xhtml" to "<html><body><h1>First</h1><p>One &amp; &#8217;</p></body></html>",
        )
        val loaded = parseEpub(book, "fallback") as EpubLoadState.Loaded
        assertEquals("My Book", loaded.title)
        assertEquals(listOf("First", "Second"), loaded.chapters.map { it.title })
        // The heading becomes the title and is not repeated as the first paragraph.
        assertEquals("One & ’", loaded.chapters[0].paragraphs[0])
    }

    @Test
    fun entitiesDecodeOnce() {
        assertEquals("&lt;", stripHtml("&amp;lt;"))
    }
}
