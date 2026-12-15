package org.leafoffice.feature.workspace.sheet

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Serializes [SheetTable]s back to CSV or a valid Office Open XML (.xlsx) workbook. */
internal object SheetWriter {

    /** A plain number Excel should store as a number: "12", "-0.5", "3.2E5"; not "007" or "1,000". */
    private val NUMBER = Regex("-?(0|[1-9]\\d*)(\\.\\d+)?([eE][+-]?\\d+)?")

    internal fun isPlainNumber(value: String): Boolean = NUMBER.matches(value)

    fun toCsvBytes(table: SheetTable, delimiter: Char = ','): ByteArray {
        val sb = StringBuilder()
        table.rows.forEachIndexed { rIndex, row ->
            if (rIndex > 0) sb.append("\r\n")
            row.forEachIndexed { cIndex, cell ->
                if (cIndex > 0) sb.append(delimiter)
                val needsQuotes = cell.contains(delimiter) || cell.contains('"') || cell.contains('\n') || cell.contains('\r')
                if (needsQuotes) {
                    sb.append('"').append(cell.replace("\"", "\"\"")).append('"')
                } else {
                    sb.append(cell)
                }
            }
        }
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    fun toXlsxBytes(sheets: List<SheetTable>): ByteArray {
        val safeSheets = if (sheets.isEmpty()) listOf(SheetTable("Sheet1", emptyList())) else sheets
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            fun put(name: String, xml: String) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(xml.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }

            val sheetOverrides = safeSheets.indices.joinToString("") { i ->
                """<Override PartName="/xl/worksheets/sheet${i + 1}.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>"""
            }
            put(
                "[Content_Types].xml",
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                |<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                |<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                |<Default Extension="xml" ContentType="application/xml"/>
                |<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
                |$sheetOverrides
                |</Types>""".trimMargin(),
            )
            put(
                "_rels/.rels",
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                |<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                |<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
                |</Relationships>""".trimMargin(),
            )
            val usedNames = HashSet<String>()
            val sheetTags = safeSheets.mapIndexed { i, s ->
                // Excel refuses names over 31 characters, with []:*?/\ in them, or repeated.
                var name = s.name.replace(Regex("[\\[\\]:*?/\\\\]"), " ").trim().take(31).ifBlank { "Sheet${i + 1}" }
                if (!usedNames.add(name.lowercase())) {
                    name = "${name.take(27)} (${i + 1})"
                    usedNames.add(name.lowercase())
                }
                """<sheet name="${escapeXml(name)}" sheetId="${i + 1}" r:id="rId${i + 1}"/>"""
            }.joinToString("")
            put(
                "xl/workbook.xml",
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                |<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                |<sheets>$sheetTags</sheets>
                |<calcPr fullCalcOnLoad="1"/>
                |</workbook>""".trimMargin(),
            )
            val relTags = safeSheets.indices.joinToString("") { i ->
                """<Relationship Id="rId${i + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet${i + 1}.xml"/>"""
            }
            put(
                "xl/_rels/workbook.xml.rels",
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                |<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                |$relTags
                |</Relationships>""".trimMargin(),
            )
            safeSheets.forEachIndexed { index, sheet ->
                put("xl/worksheets/sheet${index + 1}.xml", buildWorksheetXml(sheet))
            }
        }
        return baos.toByteArray()
    }

    private fun buildWorksheetXml(sheet: SheetTable): String {
        val sb = StringBuilder()
        sb.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        sb.append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>""")
        sheet.rows.forEachIndexed { rIdx, row ->
            val rNum = rIdx + 1
            sb.append("""<row r="$rNum">""")
            row.forEachIndexed { cIdx, value ->
                if (value.isNotEmpty()) {
                    val ref = "${columnLabel(cIdx)}$rNum"
                    if (value.length > 1 && value.startsWith("=")) {
                        // A real formula, with the value we computed cached for readers that don't recalculate.
                        val cached = runCatching { FormulaEngine.evaluate(value, sheet.rows) }.getOrDefault("")
                        val f = escapeXml(value.substring(1))
                        if (isPlainNumber(cached)) {
                            sb.append("""<c r="$ref"><f>$f</f><v>$cached</v></c>""")
                        } else {
                            sb.append("""<c r="$ref" t="str"><f>$f</f><v>${escapeXml(cached)}</v></c>""")
                        }
                    } else if (isPlainNumber(value)) {
                        sb.append("""<c r="$ref"><v>$value</v></c>""")
                    } else {
                        sb.append("""<c r="$ref" t="inlineStr"><is><t>${escapeXml(value)}</t></is></c>""")
                    }
                }
            }
            sb.append("</row>")
        }
        sb.append("</sheetData></worksheet>")
        return sb.toString()
    }

    fun columnLabel(index: Int): String {
        var n = index
        val sb = StringBuilder()
        while (n >= 0) {
            sb.append(('A' + (n % 26)))
            n = n / 26 - 1
        }
        return sb.reverse().toString()
    }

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
