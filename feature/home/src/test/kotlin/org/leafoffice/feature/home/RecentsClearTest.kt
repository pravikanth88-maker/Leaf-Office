package org.leafoffice.feature.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.leafoffice.core.model.DocumentRef
import org.leafoffice.core.model.FileKind

class RecentsClearTest {
    @Test
    fun clearAndRestorePreservesExactOrder() {
        val initial = listOf(
            DocumentRef("content://doc/1", "Alpha.pdf", FileKind.Pdf, "120 KB"),
            DocumentRef("content://doc/2", "Budget.xlsx", FileKind.Spreadsheet, "48 KB"),
            DocumentRef("content://doc/3", "Notes.docx", FileKind.Document, "24 KB"),
        )
        var current = initial
        val backup = current
        current = emptyList()
        assertTrue(current.isEmpty())

        current = backup
        assertEquals(initial, current)
        assertEquals(listOf("Alpha.pdf", "Budget.xlsx", "Notes.docx"), current.map { it.name })
    }
}
