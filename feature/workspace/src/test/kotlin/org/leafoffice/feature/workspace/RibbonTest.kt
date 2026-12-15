package org.leafoffice.feature.workspace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.leafoffice.core.model.DocumentRef
import org.leafoffice.core.model.FileKind

/** The ribbon is the app's menu: every command must be reachable, and no tab may be padded out. */
class RibbonTest {

    private fun doc(name: String, kind: FileKind, readingMode: Boolean = false) =
        DocumentRef("content://test/$name", name, kind, "", readingMode = readingMode)

    private val docs = listOf(
        doc("Report.pdf", FileKind.Pdf),
        doc("Report.pdf", FileKind.Pdf, readingMode = true),
        doc("Letter.docx", FileKind.Document),
        doc("Budget.xlsx", FileKind.Spreadsheet),
        doc("Budget.csv", FileKind.Spreadsheet),
        doc("Notes.txt", FileKind.Text),
    )

    private fun commands(d: DocumentRef, readerScroll: Boolean = false) =
        ribbonFor(d, readerScroll).flatMap { tab -> tab.groups.flatMap { it.commands } }

    @Test
    fun everyCommandIsOfferedSomewhere() {
        val offered = docs.flatMap { commands(it, readerScroll = true) }.toSet()
        val missing = Cmd.entries.filterNot { it in offered }
        assertTrue("Commands no ribbon offers: $missing", missing.isEmpty())
    }

    @Test
    fun noEmptyTabsGroupsOrRepeatsWithinATab() {
        for (d in docs) {
            for (tab in ribbonFor(d, readerScroll = true)) {
                assertTrue("${d.name}: empty tab ${tab.title}", tab.groups.isNotEmpty())
                val inTab = tab.groups.flatMap { g ->
                    assertTrue("${d.name}/${tab.title}: empty group ${g.title}", g.commands.isNotEmpty())
                    g.commands
                }
                assertEquals("${d.name}/${tab.title} repeats a command", inTab.size, inTab.toSet().size)
            }
        }
    }

    @Test
    fun everyCommandHasLabels() {
        for (cmd in Cmd.entries) {
            assertTrue("$cmd has no label", cmd.spec.label.isNotBlank() && cmd.spec.longLabel.isNotBlank())
        }
    }

    @Test
    fun csvHasNoSheetsAndNoCsvExport() {
        val csv = commands(doc("Budget.csv", FileKind.Spreadsheet))
        assertFalse(Cmd.AddSheet in csv)
        assertFalse(Cmd.ExportCsv in csv)
        val xlsx = commands(doc("Budget.xlsx", FileKind.Spreadsheet))
        assertTrue(Cmd.AddSheet in xlsx && Cmd.ExportCsv in xlsx)
    }

    @Test
    fun booksReadWithoutARibbon() {
        assertTrue(ribbonFor(doc("Novel.epub", FileKind.Other)).isEmpty())
        assertTrue(ribbonFor(doc("Report.pdf", FileKind.Pdf, readingMode = true)).isEmpty())
        // Scrolling a reading-mode PDF brings the office ribbon back, with Book mode to return.
        assertTrue(Cmd.BookMode in commands(doc("Report.pdf", FileKind.Pdf, readingMode = true), readerScroll = true))
    }

    @Test
    fun pdfOffersPageImageExport() {
        assertTrue(Cmd.ExportPages in commands(doc("Report.pdf", FileKind.Pdf)))
    }
}
