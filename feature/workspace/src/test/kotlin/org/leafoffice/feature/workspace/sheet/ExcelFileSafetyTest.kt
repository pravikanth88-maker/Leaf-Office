package org.leafoffice.feature.workspace.sheet

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Files shaped like the ones Excel writes: document properties, a theme, a calc chain, shared
 * formulas, and sheets whose file numbers don't match their tab order.
 */
class ExcelFileSafetyTest {

    private val ns = """xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships""""
    private val themeBytes = """<?xml version="1.0"?><a:theme xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" name="Office Theme"><a:themeElements/></a:theme>""".toByteArray()
    private val coreBytes = """<?xml version="1.0"?><cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties" xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:creator>Someone</dc:creator></cp:coreProperties>""".toByteArray()

    private fun excelFile(
        sheet1Extra: String = "",
        workbookExtra: String = "",
        sharedStrings: String = """<si><t>Item</t></si><si><t>Qty</t></si>""",
    ): ByteArray {
        val parts = linkedMapOf(
            "[Content_Types].xml" to """<?xml version="1.0"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"/>""",
            "_rels/.rels" to """<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="officeDocument" Target="xl/workbook.xml"/></Relationships>""",
            // Tab order: "Summary" (sheet2.xml) first, then "Data" (sheet1.xml).
            "xl/workbook.xml" to """<?xml version="1.0"?><workbook $ns><sheets><sheet name="Summary" sheetId="2" r:id="rId2"/><sheet name="Data" sheetId="1" r:id="rId1"/></sheets>$workbookExtra<calcPr calcId="191029"/></workbook>""",
            "xl/_rels/workbook.xml.rels" to """<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="worksheet" Target="worksheets/sheet1.xml"/><Relationship Id="rId2" Type="worksheet" Target="worksheets/sheet2.xml"/><Relationship Id="rId3" Type="theme" Target="theme/theme1.xml"/><Relationship Id="rId4" Type="styles" Target="styles.xml"/><Relationship Id="rId5" Type="sharedStrings" Target="sharedStrings.xml"/><Relationship Id="rId6" Type="calcChain" Target="calcChain.xml"/></Relationships>""",
            "xl/sharedStrings.xml" to """<?xml version="1.0"?><sst $ns>$sharedStrings</sst>""",
            "xl/styles.xml" to """<?xml version="1.0"?><styleSheet $ns><fonts count="1"><font><sz val="11"/></font></fonts><fills count="1"><fill><patternFill patternType="none"/></fill></fills><borders count="1"><border/></borders><cellXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellXfs></styleSheet>""",
            // Data: B2 = A2*2 (master), B3:B4 share it.
            "xl/worksheets/sheet1.xml" to """<?xml version="1.0"?><worksheet $ns><sheetData>
                <row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>1</v></c></row>
                <row r="2"><c r="A2"><v>1</v></c><c r="B2"><f t="shared" ref="B2:B4" si="0">A2*2</f><v>2</v></c></row>
                <row r="3"><c r="A3"><v>2</v></c><c r="B3"><f t="shared" si="0"/><v>4</v></c></row>
                <row r="4"><c r="A4"><v>3</v></c><c r="B4"><f t="shared" si="0"/><v>6</v></c></row>
                </sheetData>$sheet1Extra</worksheet>""",
            "xl/worksheets/sheet2.xml" to """<?xml version="1.0"?><worksheet $ns><sheetData><row r="1"><c r="A1"><f>SUM(Data!B2:B4)</f><v>12</v></c></row></sheetData></worksheet>""",
            "xl/calcChain.xml" to """<?xml version="1.0"?><calcChain $ns><c r="B2" i="1"/></calcChain>""",
            "docProps/app.xml" to """<?xml version="1.0"?><Properties xmlns="http://schemas.openxmlformats.org/officeDocument/2006/extended-properties"><Application>Microsoft Excel</Application></Properties>""",
        )
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            parts.forEach { (name, xml) ->
                zip.putNextEntry(ZipEntry(name)); zip.write(xml.toByteArray()); zip.closeEntry()
            }
            zip.putNextEntry(ZipEntry("xl/theme/theme1.xml")); zip.write(themeBytes); zip.closeEntry()
            zip.putNextEntry(ZipEntry("docProps/core.xml")); zip.write(coreBytes); zip.closeEntry()
        }
        return out.toByteArray()
    }

    private fun unzip(bytes: ByteArray): Map<String, ByteArray> = buildMap {
        ZipInputStream(bytes.inputStream()).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                put(e.name, zip.readBytes())
            }
        }
    }

    @Test fun plainExcelFileIsSafeToSaveInPlace() {
        val wb = SheetParser.parseWorkbook(excelFile())
        assertTrue("A plain Excel workbook should be editable in place", wb.lossless)
    }

    @Test fun sheetsFollowTabOrderNotFileNumbers() {
        val wb = SheetParser.parseWorkbook(excelFile())
        assertEquals(listOf("Summary", "Data"), wb.sheets.map { it.name })
        assertEquals("=SUM(Data!B2:B4)", wb.sheets[0].rows[0][0])
    }

    @Test fun sharedFormulasExpandToRealFormulas() {
        val data = SheetParser.parseWorkbook(excelFile()).sheets.first { it.name == "Data" }
        assertEquals("=A2*2", data.rows[1][1])
        assertEquals("=A3*2", data.rows[2][1])
        assertEquals("=A4*2", data.rows[3][1])
    }

    @Test fun saveKeepsThemeAndPropertiesAndStaysLossless() {
        val wb = SheetParser.parseWorkbook(excelFile())
        val saved = SheetWriter.toXlsxBytes(wb.sheets, wb.passthrough)
        val parts = unzip(saved)
        assertArrayEquals(themeBytes, parts["xl/theme/theme1.xml"])
        assertArrayEquals(coreBytes, parts["docProps/core.xml"])
        assertTrue(String(parts.getValue("xl/_rels/workbook.xml.rels")).contains("theme/theme1.xml"))
        assertTrue(String(parts.getValue("[Content_Types].xml")).contains("/docProps/core.xml"))
        assertFalse("calcChain is dropped; Excel rebuilds it", parts.containsKey("xl/calcChain.xml"))

        val again = SheetParser.parseWorkbook(saved)
        assertTrue(again.lossless)
        assertEquals(wb.sheets.map { it.name }, again.sheets.map { it.name })
        assertEquals(wb.sheets.map { it.rows }, again.sheets.map { it.rows })
    }

    @Test fun unmodelledContentKeepsSaveACopy() {
        val cases = mapOf(
            "hyperlink" to excelFile(sheet1Extra = """<hyperlinks><hyperlink ref="A1" r:id="rId1"/></hyperlinks>"""),
            "conditional format" to excelFile(sheet1Extra = """<conditionalFormatting sqref="B2:B4"><cfRule type="cellIs" priority="1"/></conditionalFormatting>"""),
            "data validation" to excelFile(sheet1Extra = """<dataValidations count="1"><dataValidation sqref="A2"/></dataValidations>"""),
            "named range" to excelFile(workbookExtra = """<definedNames><definedName name="Rate">Data!${'$'}B${'$'}2</definedName></definedNames>"""),
            "hidden sheet" to excelFileWithHiddenSheet(),
            "rich text" to excelFile(sharedStrings = """<si><r><rPr><b/></rPr><t>Item</t></r></si><si><t>Qty</t></si>"""),
        )
        cases.forEach { (what, bytes) ->
            assertFalse("A workbook with a $what must not be overwritten", SheetParser.parseWorkbook(bytes).lossless)
        }
        // Print areas are fine to drop.
        val printArea = excelFile(workbookExtra = """<definedNames><definedName name="_xlnm.Print_Area" localSheetId="0">Data!${'$'}A${'$'}1:${'$'}B${'$'}4</definedName></definedNames>""")
        assertTrue(SheetParser.parseWorkbook(printArea).lossless)
    }

    private fun excelFileWithHiddenSheet(): ByteArray {
        val parts = unzip(excelFile()).toMutableMap()
        parts["xl/workbook.xml"] = String(parts.getValue("xl/workbook.xml"))
            .replace("""name="Data" sheetId="1"""", """name="Data" sheetId="1" state="hidden"""").toByteArray()
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip -> parts.forEach { (n, b) -> zip.putNextEntry(ZipEntry(n)); zip.write(b); zip.closeEntry() } }
        return out.toByteArray()
    }
}
