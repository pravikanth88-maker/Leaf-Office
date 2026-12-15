package org.leafoffice.feature.workspace.sheet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler

class XmlSafetyTest {

    @Test
    fun doctypeIsFoundInAnyCase() {
        assertTrue(containsDoctype("""<?xml version="1.0"?><!DOCTYPE x [<!ENTITY a "b">]><x/>""".toByteArray()))
        assertTrue(containsDoctype("<!doctype x><x/>".toByteArray()))
        assertFalse(containsDoctype("""<x a="DOCTYPE"/>""".toByteArray()))
        assertFalse(containsDoctype(ByteArray(0)))
    }

    @Test
    fun entityExpansionIsRefused() {
        val laughs = """<?xml version="1.0"?>
            <!DOCTYPE lolz [<!ENTITY lol "lol"><!ENTITY lol2 "&lol;&lol;&lol;&lol;&lol;">]>
            <styleSheet>&lol2;</styleSheet>""".trimIndent()
        val refused = try {
            parseUntrustedXml(laughs.toByteArray(), DefaultHandler())
            false
        } catch (_: SAXException) {
            true
        }
        assertTrue(refused)
    }

    @Test
    fun ordinaryXmlStillParses() {
        var count = 0
        parseUntrustedXml(
            "<a><b/><b/></a>".toByteArray(),
            object : DefaultHandler() {
                override fun startElement(uri: String?, localName: String?, qName: String, attributes: org.xml.sax.Attributes) {
                    if (qName == "b") count++
                }
            },
        )
        assertEquals(2, count)
    }
}
