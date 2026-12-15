package org.leafoffice.feature.workspace.doc

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DocBlocksTest {

    /** 1x1 PNG. */
    private val png = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0x0D, 0x49, 0x48, 0x44, 0x52,
        0, 0, 0, 40, 0, 0, 0, 20, 8, 6, 0, 0, 0,
    )

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for ((name, data) in entries) {
                z.putNextEntry(ZipEntry(name))
                z.write(data)
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test
    fun tablesAndPicturesRoundTripThroughDocx() {
        val blocks = listOf(
            DocParagraph("Report", isHeading = true),
            DocTable(listOf(listOf("Item", "Qty"), listOf("Pens", "40"))),
            DocImage("chart.png", 200f, 100f),
            DocParagraph("End"),
        )
        val bytes = DocxCodec.toDocxBytes(blocks, mapOf("chart.png" to png))
        val parsed = DocxCodec.parseDocument(bytes)
        assertEquals(blocks, parsed.blocks)
        assertArrayEquals(png, parsed.images["chart.png"])
        assertTrue("own file with its picture is lossless", parsed.lossless)
    }

    @Test
    fun readsWordTablesAndPicturesViaRelationships() {
        val doc = """<w:document xmlns:w="w" xmlns:r="r" xmlns:wp="wp" xmlns:a="a"><w:body>
            |<w:p><w:r><w:t>Intro</w:t></w:r></w:p>
            |<w:tbl><w:tr><w:tc><w:p><w:r><w:t>A</w:t></w:r></w:p><w:p><w:r><w:t>wrapped</w:t></w:r></w:p></w:tc>
            |<w:tc><w:p><w:r><w:t>B</w:t></w:r></w:p></w:tc></w:tr></w:tbl>
            |<w:p><w:r><w:drawing><wp:inline><wp:extent cx="1270000" cy="635000"/><a:graphic><a:blip r:embed="rId5"/></a:graphic></wp:inline></w:drawing></w:r></w:p>
            |</w:body></w:document>""".trimMargin()
        val rels = """<Relationships><Relationship Id="rId5" Type="image" Target="media/image1.png"/></Relationships>"""
        val parsed = DocxCodec.parseDocument(
            zip(
                "word/document.xml" to doc.toByteArray(),
                "word/_rels/document.xml.rels" to rels.toByteArray(),
                "word/media/image1.png" to png,
                "word/styles.xml" to "<w:styles/>".toByteArray(),
            ),
        )
        assertEquals(
            listOf(
                DocParagraph("Intro"),
                DocTable(listOf(listOf("A wrapped", "B"))),
                DocImage("image1.png", 100f, 50f),
            ),
            parsed.blocks,
        )
        assertFalse("styles part means formatting we don't keep", parsed.lossless)
    }

    @Test
    fun draftLinesRoundTrip() {
        val pic = DocImage("p.png", 10f, 10f)
        val blocks = listOf(
            DocParagraph("Title", isHeading = true),
            DocTable(listOf(listOf("a|b", "c"), listOf("d", ""))),
            pic,
            DocParagraph("text"),
        )
        val lines = blocksToLines(blocks)
        assertEquals("# Title\n| a¦b | c\n| d | \n${IMAGE_PREFIX}p.png\ntext", lines)
        val back = linesToBlocks(lines, mapOf("p.png" to pic))
        assertEquals(DocTable(listOf(listOf("a¦b", "c"), listOf("d", ""))), back[1])
        assertEquals(pic, back[2])
        // A picture line naming no picture of the document stays text.
        assertEquals(DocParagraph("${IMAGE_PREFIX}nope.png"), linesToBlocks("${IMAGE_PREFIX}nope.png", emptyMap()).single())
    }

    @Test
    fun picturesSizedFromHeaderAndCappedToPage() {
        assertEquals(40 to 20, imagePixelSize(png))
        assertEquals(30f to 15f, pictureSizePt(DocImage("x.png"), png))
        assertEquals(468f to 234f, pictureSizePt(DocImage("x.png", 936f, 468f), null))
    }
}
