package org.leafoffice.feature.workspace.sheet

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SheetParserTest {

    @Test
    fun parsesQuotedCsvWithBom() {
        val csv = "\uFEFFName,Amount,Note\r\n\"Alice, B.\",42,\"He said \"\"hi\"\"\"\r\nBob,3.14,ok"
        val sheets = SheetParser.parseCsv(csv.toByteArray(Charsets.UTF_8), "Budget")
        assertEquals(1, sheets.size)
        assertEquals("Budget", sheets[0].name)
        assertEquals(
            listOf(
                listOf("Name", "Amount", "Note"),
                listOf("Alice, B.", "42", "He said \"hi\""),
                listOf("Bob", "3.14", "ok"),
            ),
            sheets[0].rows,
        )
    }

    @Test
    fun parsesMinimalXlsxWorkbook() {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            fun put(name: String, content: String) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            put(
                "xl/workbook.xml",
                """<workbook><sheets><sheet name="Sales" sheetId="1"/></sheets></workbook>""",
            )
            put(
                "xl/sharedStrings.xml",
                """<sst><si><t>Item</t></si><si><t>Qty</t></si><si><t>Apples</t></si></sst>""",
            )
            put(
                "xl/worksheets/sheet1.xml",
                """<worksheet><sheetData>
                    <row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>1</v></c></row>
                    <row r="2"><c r="A2" t="s"><v>2</v></c><c r="C2"><v>12</v></c></row>
                </sheetData></worksheet>""",
            )
        }
        val sheets = SheetParser.parseZipSpreadsheet(baos.toByteArray())
        assertEquals(1, sheets.size)
        assertEquals("Sales", sheets[0].name)
        assertEquals(listOf("Item", "Qty"), sheets[0].rows[0])
        assertEquals(listOf("Apples", "", "12"), sheets[0].rows[1])
    }
}
