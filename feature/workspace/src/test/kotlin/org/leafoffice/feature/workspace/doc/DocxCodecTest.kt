package org.leafoffice.feature.workspace.doc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DocxCodecTest {

    @Test
    fun roundTripsParagraphsAndHeadingsInDocx() {
        val input = listOf(
            DocParagraph("Quarterly Report", isHeading = true),
            DocParagraph("Revenue grew 18% year-over-year.", isHeading = false),
        )
        val bytes = DocxCodec.toDocxBytes(input)
        val parsed = DocxCodec.parse(bytes)
        assertEquals(2, parsed.size)
        assertEquals("Quarterly Report", parsed[0].text)
        assertTrue(parsed[0].isHeading)
        assertEquals("Revenue grew 18% year-over-year.", parsed[1].text)
    }
}
