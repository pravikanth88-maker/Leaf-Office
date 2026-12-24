package org.leafoffice.feature.home

import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.leafoffice.core.engine.ffi.DocumentKind

class IncomingFileHelperTest {

    @Test
    fun extractsViewAndSendUris() {
        assertEquals(
            listOf("content://a/1"),
            extractIncomingUriStrings(Intent.ACTION_VIEW, "content://a/1", null, emptyList(), emptyList()),
        )
        assertEquals(
            listOf("content://a/2"),
            extractIncomingUriStrings(Intent.ACTION_SEND, null, "content://a/2", emptyList(), listOf("content://clip")),
        )
        assertEquals(
            listOf("content://clip"),
            extractIncomingUriStrings(Intent.ACTION_SEND, null, null, emptyList(), listOf("content://clip", "content://clip2")),
        )
        assertEquals(
            listOf("content://m1", "content://m2"),
            extractIncomingUriStrings(
                Intent.ACTION_SEND_MULTIPLE,
                null,
                null,
                listOf("content://m1", "content://m2", "content://m1"),
                emptyList(),
            ),
        )
        assertEquals(
            emptyList<String>(),
            extractIncomingUriStrings(Intent.ACTION_MAIN, "content://ignored", null, emptyList(), emptyList()),
        )
    }

    @Test
    fun classifiesSupportedAndUnsupportedIncomingDocuments() {
        val epub = classifyIncomingDocument(DocumentKind.UNKNOWN, "Zip archive", "book.epub")
        assertTrue(epub is IncomingFormatVerdict.Supported && epub.isEpub)

        val pdf = classifyIncomingDocument(DocumentKind.PDF, "PDF document", "x.pdf")
        assertTrue(pdf is IncomingFormatVerdict.Supported && !pdf.isEpub)

        val oldDoc = classifyIncomingDocument(DocumentKind.LEGACY_DOC, "Word 97-2003", "old.doc")
        assertTrue(oldDoc is IncomingFormatVerdict.Unsupported && oldDoc.message.contains(".docx"))

        val oldXls = classifyIncomingDocument(DocumentKind.LEGACY_XLS, "Excel 97-2003", "old.xls")
        assertTrue(oldXls is IncomingFormatVerdict.Unsupported && oldXls.message.contains(".xlsx"))

        for (name in listOf("One Piece 001.cbr", "manga.CBZ")) {
            val comic = classifyIncomingDocument(DocumentKind.UNKNOWN, "Zip archive", name)
            assertTrue(comic is IncomingFormatVerdict.Supported && !comic.isEpub)
        }
        assertTrue(classifyIncomingDocument(DocumentKind.UNKNOWN, "Zip archive", "photos.rar") is IncomingFormatVerdict.Unsupported)

        val unknown = classifyIncomingDocument(DocumentKind.UNKNOWN, "Unknown", "mystery.bin")
        assertTrue(unknown is IncomingFormatVerdict.Unsupported)
    }

    @Test
    fun classifiesDefaultHandlerResolution() {
        val pkg = "org.leafoffice.app"
        assertEquals(
            DefaultHandlerState.NoDefault to null,
            classifyResolveResult(pkg, "android", "com.android.internal.app.ResolverActivity", "System"),
        )
        assertEquals(
            DefaultHandlerState.NoDefault to null,
            classifyResolveResult(pkg, null, null, null),
        )
        assertEquals(
            DefaultHandlerState.WeAreDefault to null,
            classifyResolveResult(pkg, pkg, "org.leafoffice.app.MainActivity", "Leaf Office"),
        )
        assertEquals(
            DefaultHandlerState.OtherApp to "Adobe Acrobat",
            classifyResolveResult(pkg, "com.adobe.reader", "com.adobe.reader.Reader", "Adobe Acrobat"),
        )
    }

    @Test
    fun sanitizesIncomingFileName() {
        assertEquals("report_2024.pdf", sanitizeIncomingFileName("folder/report 2024.pdf"))
        assertEquals("document", sanitizeIncomingFileName("   "))
    }
}
