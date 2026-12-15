package org.leafoffice.feature.workspace.sheet.chart

import org.leafoffice.feature.workspace.sheet.CellRange
import org.leafoffice.feature.workspace.sheet.CellRef
import org.leafoffice.feature.workspace.sheet.ChartSpec
import org.leafoffice.feature.workspace.sheet.ChartType
import org.leafoffice.feature.workspace.sheet.SheetWriter
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import javax.xml.parsers.SAXParserFactory

internal object ChartXml {

    fun buildChartXml(spec: ChartSpec, data: ChartData, sheetName: String): String {
        val norm = spec.data.normalized()
        val safeSheet = if (' ' in sheetName) "'$sheetName'" else sheetName
        val tag = when (spec.type) {
            ChartType.Column -> """<c:barChart><c:barDir val="col"/><c:grouping val="clustered"/>"""
            ChartType.Bar -> """<c:barChart><c:barDir val="bar"/><c:grouping val="clustered"/>"""
            ChartType.Line -> """<c:lineChart><c:grouping val="standard"/>"""
            ChartType.Pie -> """<c:pieChart>"""
            ChartType.Area -> """<c:areaChart><c:grouping val="standard"/>"""
            ChartType.Scatter -> """<c:scatterChart><c:scatterStyle val="lineMarker"/>"""
        }
        val endTag = when (spec.type) {
            ChartType.Column, ChartType.Bar -> "</c:barChart>"
            ChartType.Line -> "</c:lineChart>"
            ChartType.Pie -> "</c:pieChart>"
            ChartType.Area -> "</c:areaChart>"
            ChartType.Scatter -> "</c:scatterChart>"
        }

        val catRef = "$safeSheet!\$${SheetWriter.columnLabel(norm.left)}\$${norm.top + 2}:\$${SheetWriter.columnLabel(norm.left)}\$${norm.bottom + 1}"
        val seriesXml = data.series.mapIndexed { idx, s ->
            val col = (norm.left + idx + 1).coerceAtMost(norm.right)
            val colLbl = SheetWriter.columnLabel(col)
            val valRef = "$safeSheet!\$$colLbl\$${norm.top + 2}:\$$colLbl\$${norm.bottom + 1}"
            val catTag = if (spec.type == ChartType.Scatter) "xVal" else "cat"
            val valTag = if (spec.type == ChartType.Scatter) "yVal" else "val"
            buildString {
                append("""<c:ser><c:idx val="$idx"/><c:order val="$idx"/>""")
                append("""<c:tx><c:v>${esc(s.name)}</c:v></c:tx>""")
                append("""<c:$catTag><c:strRef><c:f>$catRef</c:f><c:strCache><c:ptCount val="${data.categories.size}"/>""")
                data.categories.forEachIndexed { cIdx, cat ->
                    append("""<c:pt idx="$cIdx"><c:v>${esc(cat)}</c:v></c:pt>""")
                }
                append("</c:strCache></c:strRef></c:$catTag>")
                append("""<c:$valTag><c:numRef><c:f>$valRef</c:f><c:numCache><c:ptCount val="${s.values.size}"/>""")
                s.values.forEachIndexed { vIdx, v ->
                    append("""<c:pt idx="$vIdx"><c:v>$v</c:v></c:pt>""")
                }
                append("</c:numCache></c:numRef></c:$valTag></c:ser>")
            }
        }.joinToString("")

        val axesXml = if (spec.type == ChartType.Pie) "" else {
            """<c:axId val="1"/><c:axId val="2"/>"""
        }
        val axisDefs = if (spec.type == ChartType.Pie) "" else {
            """<c:catAx><c:axId val="1"/><c:scaling><c:orientation val="minMax"/></c:scaling><c:delete val="0"/><c:axPos val="b"/><c:crossAx val="2"/></c:catAx>""" +
                """<c:valAx><c:axId val="2"/><c:scaling><c:orientation val="minMax"/></c:scaling><c:delete val="0"/><c:axPos val="l"/><c:crossAx val="1"/></c:valAx>"""
        }

        return """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
            """<c:chartSpace xmlns:c="http://schemas.openxmlformats.org/drawingml/2006/chart" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">""" +
            """<c:chart><c:title><c:tx><c:rich><a:bodyPr/><a:lstStyle/><a:p><a:r><a:t>${esc(spec.title)}</a:t></a:r></a:p></c:rich></c:tx></c:title>""" +
            """<c:plotArea><c:layout/>$tag$seriesXml$axesXml$endTag$axisDefs</c:plotArea>""" +
            """<c:legend><c:legendPos val="b"/></c:legend></c:chart></c:chartSpace>"""
    }

    fun buildDrawingXml(charts: List<ChartSpec>, relIds: List<String>): String {
        val anchors = charts.mapIndexed { idx, c ->
            val a = c.anchor.normalized()
            val rId = relIds[idx]
            """<xdr:twoCellAnchor>""" +
                """<xdr:from><xdr:col>${a.left}</xdr:col><xdr:colOff>0</xdr:colOff><xdr:row>${a.top}</xdr:row><xdr:rowOff>0</xdr:rowOff></xdr:from>""" +
                """<xdr:to><xdr:col>${a.right}</xdr:col><xdr:colOff>0</xdr:colOff><xdr:row>${a.bottom}</xdr:row><xdr:rowOff>0</xdr:rowOff></xdr:to>""" +
                """<xdr:graphicFrame macro=""><xdr:nvGraphicFramePr><xdr:cNvPr id="${idx + 1}" name="${esc(c.title)}"/><xdr:cNvGraphicFramePr/></xdr:nvGraphicFramePr>""" +
                """<a:graphic><a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/chart">""" +
                """<c:chart xmlns:c="http://schemas.openxmlformats.org/drawingml/2006/chart" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" r:id="$rId"/>""" +
                """</a:graphicData></a:graphic></xdr:graphicFrame><xdr:clientData/></xdr:twoCellAnchor>"""
        }.joinToString("")
        return """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
            """<xdr:wsDr xmlns:xdr="http://schemas.openxmlformats.org/drawingml/2006/spreadsheetDrawing" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">$anchors</xdr:wsDr>"""
    }

    fun parseDrawingAnchors(xmlBytes: ByteArray): List<Pair<String, CellRange>> {
        val out = mutableListOf<Pair<String, CellRange>>()
        parseXml(xmlBytes, object : DefaultHandler() {
            var inFrom = false
            var inTo = false
            var tag = ""
            var fCol = 0; var fRow = 0; var tCol = 5; var tRow = 10
            var rId: String? = null
            val buf = StringBuilder()

            override fun startElement(uri: String?, localName: String?, qName: String, attrs: Attributes) {
                val n = qName.substringAfter(':')
                tag = n
                buf.setLength(0)
                when (n) {
                    "twoCellAnchor" -> { fCol = 0; fRow = 0; tCol = 5; tRow = 10; rId = null }
                    "from" -> inFrom = true
                    "to" -> inTo = true
                    "chart" -> rId = attrs.getValue("r:id") ?: attrs.getValue("id")
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                buf.appendRange(ch, start, start + length)
            }

            override fun endElement(uri: String?, localName: String?, qName: String) {
                val v = buf.toString().trim().toIntOrNull()
                when (qName.substringAfter(':')) {
                    "col" -> if (v != null) { if (inFrom) fCol = v else if (inTo) tCol = v }
                    "row" -> if (v != null) { if (inFrom) fRow = v else if (inTo) tRow = v }
                    "from" -> inFrom = false
                    "to" -> inTo = false
                    "twoCellAnchor" -> rId?.let { id ->
                        out.add(id to CellRange(fRow, fCol, maxOf(fRow, tRow), maxOf(fCol, tCol)))
                    }
                }
            }
        })
        return out
    }

    fun parseChartXml(xmlBytes: ByteArray, id: String, anchor: CellRange): ChartSpec? {
        var type: ChartType? = null
        var barDir = "col"
        var title = "Chart"
        val refs = mutableListOf<CellRange>()
        var inTitle = false
        var inF = false
        val buf = StringBuilder()

        parseXml(xmlBytes, object : DefaultHandler() {
            override fun startElement(uri: String?, localName: String?, qName: String, attrs: Attributes) {
                val n = qName.substringAfter(':')
                buf.setLength(0)
                when (n) {
                    "barChart" -> type = ChartType.Column
                    "barDir" -> barDir = attrs.getValue("val") ?: "col"
                    "lineChart" -> type = ChartType.Line
                    "pieChart" -> type = ChartType.Pie
                    "areaChart" -> type = ChartType.Area
                    "scatterChart" -> type = ChartType.Scatter
                    "title" -> inTitle = true
                    "f" -> inF = true
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (inTitle || inF) buf.appendRange(ch, start, start + length)
            }

            override fun endElement(uri: String?, localName: String?, qName: String) {
                when (qName.substringAfter(':')) {
                    "t" -> if (inTitle && buf.isNotBlank()) title = buf.toString().trim()
                    "title" -> inTitle = false
                    "f" -> {
                        inF = false
                        val raw = buf.toString().substringAfter('!').trim()
                        org.leafoffice.feature.workspace.sheet.parseRange(raw)?.let(refs::add)
                    }
                }
            }
        })
        val finalType = when (val t = type) {
            ChartType.Column -> if (barDir == "bar") ChartType.Bar else ChartType.Column
            null -> return null
            else -> t
        }
        val combined = if (refs.isEmpty()) CellRange(0, 0, 4, 2) else {
            val top = (refs.minOf { it.top } - 1).coerceAtLeast(0)
            val left = refs.minOf { it.left }
            val bottom = refs.maxOf { it.bottom }
            val right = refs.maxOf { it.right }
            CellRange(top, left, bottom, right)
        }
        return ChartSpec(id = id, type = finalType, data = combined, title = title, anchor = anchor)
    }

    private fun parseXml(bytes: ByteArray, handler: DefaultHandler) {
        SAXParserFactory.newInstance().apply {
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            setFeature("http://xml.org/sax/features/external-general-entities", false)
            setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        }.newSAXParser().parse(ByteArrayInputStream(bytes), handler)
    }

    private fun esc(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}
