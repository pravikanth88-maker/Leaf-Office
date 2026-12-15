package org.leafoffice.feature.workspace.sheet

import org.leafoffice.feature.workspace.sheet.chart.ChartXml
import org.leafoffice.feature.workspace.sheet.chart.extractChartData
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

    /**
     * Writes the workbook. [passthrough] holds parts read from the original (document properties,
     * theme) that are written back unchanged, so Excel keeps its theme colours and metadata.
     */
    fun toXlsxBytes(sheets: List<SheetTable>, passthrough: Map<String, ByteArray> = emptyMap()): ByteArray {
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
            var chartCounter = 0
            val drawingOverrides = StringBuilder()
            val chartOverrides = StringBuilder()
            safeSheets.forEachIndexed { i, s ->
                if (s.charts.isNotEmpty()) {
                    drawingOverrides.append("""<Override PartName="/xl/drawings/drawing${i + 1}.xml" ContentType="application/vnd.openxmlformats-officedocument.drawing+xml"/>""")
                    s.charts.forEach { _ ->
                        chartCounter++
                        chartOverrides.append("""<Override PartName="/xl/charts/chart$chartCounter.xml" ContentType="application/vnd.openxmlformats-officedocument.drawingml.chart+xml"/>""")
                    }
                }
            }
            val builtStyles = XlsxStyles.buildStylesXml(safeSheets)
            val core = passthrough["docProps/core.xml"]
            val app = passthrough["docProps/app.xml"]
            val themes = passthrough.keys.filter { it.startsWith("xl/theme/") }.sorted()
            val passOverrides = buildString {
                if (core != null) append("""<Override PartName="/docProps/core.xml" ContentType="application/vnd.openxmlformats-package.core-properties+xml"/>""")
                if (app != null) append("""<Override PartName="/docProps/app.xml" ContentType="application/vnd.openxmlformats-officedocument.extended-properties+xml"/>""")
                themes.take(1).forEach { append("""<Override PartName="/$it" ContentType="application/vnd.openxmlformats-officedocument.theme+xml"/>""") }
            }
            put(
                "[Content_Types].xml",
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                |<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                |<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                |<Default Extension="xml" ContentType="application/xml"/>
                |<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
                |<Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
                |$sheetOverrides$drawingOverrides$chartOverrides$passOverrides
                |</Types>""".trimMargin(),
            )
            put(
                "_rels/.rels",
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                |<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                |<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
                |${if (core != null) """<Relationship Id="rId2" Type="http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties" Target="docProps/core.xml"/>""" else ""}
                |${if (app != null) """<Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/extended-properties" Target="docProps/app.xml"/>""" else ""}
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
            val styleRelId = "rId${safeSheets.size + 1}"
            val themeRel = themes.firstOrNull()?.let {
                """<Relationship Id="rId${safeSheets.size + 2}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme" Target="${it.removePrefix("xl/")}"/>"""
            }.orEmpty()
            put(
                "xl/_rels/workbook.xml.rels",
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                |<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                |$relTags<Relationship Id="$styleRelId" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>$themeRel
                |</Relationships>""".trimMargin(),
            )
            put("xl/styles.xml", builtStyles.xml)
            fun putBytes(name: String, bytes: ByteArray) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
            core?.let { putBytes("docProps/core.xml", it) }
            app?.let { putBytes("docProps/app.xml", it) }
            themes.take(1).forEach { putBytes(it, passthrough.getValue(it)) }
            var nextChartIdx = 1
            safeSheets.forEachIndexed { index, sheet ->
                val sNum = index + 1
                put("xl/worksheets/sheet$sNum.xml", buildWorksheetXml(sheet, builtStyles.indexOf))
                if (sheet.charts.isNotEmpty()) {
                    put(
                        "xl/worksheets/_rels/sheet$sNum.xml.rels",
                        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/drawing" Target="../drawings/drawing$sNum.xml"/></Relationships>""",
                    )
                    val relIds = mutableListOf<String>()
                    val drawRels = StringBuilder()
                    sheet.charts.forEachIndexed { cIdx, chart ->
                        val cNum = nextChartIdx++
                        val rId = "rId${cIdx + 1}"
                        relIds.add(rId)
                        drawRels.append("""<Relationship Id="$rId" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/chart" Target="../charts/chart$cNum.xml"/>""")
                        val data = extractChartData(chart, sheet)
                        put("xl/charts/chart$cNum.xml", ChartXml.buildChartXml(chart, data, sheet.name))
                    }
                    put("xl/drawings/drawing$sNum.xml", ChartXml.buildDrawingXml(sheet.charts, relIds))
                    put(
                        "xl/drawings/_rels/drawing$sNum.xml.rels",
                        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">$drawRels</Relationships>""",
                    )
                }
            }
        }
        return baos.toByteArray()
    }

    private fun buildWorksheetXml(sheet: SheetTable, styleIndices: Map<CellStyle, Int>): String {
        val sb = StringBuilder()
        sb.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        sb.append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""")
        if (sheet.frozenRows > 0 || sheet.frozenCols > 0) {
            val topLeft = "${columnLabel(sheet.frozenCols)}${sheet.frozenRows + 1}"
            sb.append("""<sheetViews><sheetView workbookViewId="0"><pane """)
            if (sheet.frozenCols > 0) sb.append("""xSplit="${sheet.frozenCols}" """)
            if (sheet.frozenRows > 0) sb.append("""ySplit="${sheet.frozenRows}" """)
            sb.append("""topLeftCell="$topLeft" activePane="bottomRight" state="frozen"/></sheetView></sheetViews>""")
        }
        if (sheet.colWidths.isNotEmpty()) {
            sb.append("<cols>")
            sheet.colWidths.toSortedMap().forEach { (col, widthDp) ->
                val cNum = col + 1
                val charWidth = String.format(java.util.Locale.ROOT, "%.2f", widthDp / 7.0)
                sb.append("""<col min="$cNum" max="$cNum" width="$charWidth" customWidth="1"/>""")
            }
            sb.append("</cols>")
        }
        sb.append("<sheetData>")
        val maxRow = maxOf(
            sheet.rows.size,
            (sheet.styles.keys.maxOfOrNull { it.row } ?: -1) + 1,
            (sheet.hiddenRows.maxOrNull() ?: -1) + 1,
        )
        for (rIdx in 0 until maxRow) {
            val rNum = rIdx + 1
            val row = sheet.rows.getOrNull(rIdx).orEmpty()
            val hiddenAttr = if (rIdx in sheet.hiddenRows) """ hidden="1"""" else ""
            sb.append("""<row r="$rNum"$hiddenAttr>""")
            val maxCol = maxOf(
                row.size,
                (sheet.styles.keys.filter { it.row == rIdx }.maxOfOrNull { it.col } ?: -1) + 1,
            )
            for (cIdx in 0 until maxCol) {
                val value = row.getOrNull(cIdx).orEmpty()
                val style = sheet.styles[CellRef(rIdx, cIdx)]
                val sIdx = if (style != null) styleIndices[style] ?: 0 else 0
                if (value.isNotEmpty() || sIdx != 0) {
                    val ref = "${columnLabel(cIdx)}$rNum"
                    val sAttr = if (sIdx != 0) """ s="$sIdx"""" else ""
                    if (value.length > 1 && value.startsWith("=")) {
                        val cached = runCatching { FormulaEngine.evaluate(value, sheet.rows) }.getOrDefault("")
                        val f = escapeXml(value.substring(1))
                        if (isPlainNumber(cached)) {
                            sb.append("""<c r="$ref"$sAttr><f>$f</f><v>$cached</v></c>""")
                        } else {
                            sb.append("""<c r="$ref"$sAttr t="str"><f>$f</f><v>${escapeXml(cached)}</v></c>""")
                        }
                    } else if (isPlainNumber(value)) {
                        sb.append("""<c r="$ref"$sAttr><v>$value</v></c>""")
                    } else if (value.isNotEmpty()) {
                        sb.append("""<c r="$ref"$sAttr t="inlineStr"><is><t>${escapeXml(value)}</t></is></c>""")
                    } else {
                        sb.append("""<c r="$ref"$sAttr/>""")
                    }
                }
            }
            sb.append("</row>")
        }
        sb.append("</sheetData>")
        sheet.tables.firstOrNull()?.let { tbl ->
            sb.append("""<autoFilter ref="${tbl.range.toA1()}"/>""")
        }
        if (sheet.merged.isNotEmpty()) {
            sb.append("""<mergeCells count="${sheet.merged.size}">""")
            sheet.merged.forEach { m ->
                sb.append("""<mergeCell ref="${m.toA1()}"/>""")
            }
            sb.append("</mergeCells>")
        }
        if (sheet.charts.isNotEmpty()) {
            sb.append("""<drawing xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" r:id="rId1"/>""")
        }
        sb.append("</worksheet>")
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
