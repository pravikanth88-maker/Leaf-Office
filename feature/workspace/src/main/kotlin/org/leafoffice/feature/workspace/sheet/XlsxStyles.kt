package org.leafoffice.feature.workspace.sheet

import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import java.text.NumberFormat
import java.util.Currency
import java.util.Locale
import javax.xml.parsers.SAXParserFactory

internal data class BuiltStyles(
    val xml: String,
    val indexOf: Map<CellStyle, Int>,
)

internal object XlsxStyles {

    private fun currencyCode(): String = try {
        NumberFormat.getCurrencyInstance(Locale.getDefault()).currency?.symbol ?: "$"
    } catch (_: Exception) {
        "$"
    }

    fun buildStylesXml(sheets: List<SheetTable>): BuiltStyles {
        val uniqueStyles = LinkedHashMap<CellStyle, Int>()
        uniqueStyles[CellStyle()] = 0
        for (sheet in sheets) {
            for (style in sheet.styles.values) {
                if (style !in uniqueStyles) {
                    uniqueStyles[style] = uniqueStyles.size
                }
            }
        }

        data class FontKey(val bold: Boolean, val italic: Boolean, val underline: Boolean, val color: Long?)
        val fonts = LinkedHashMap<FontKey, Int>()
        fonts[FontKey(false, false, false, null)] = 0

        val fills = LinkedHashMap<Long?, Int>()
        fills[null] = 0 // none
        // index 1 is reserved for gray125 per OOXML spec

        for (style in uniqueStyles.keys) {
            val fk = FontKey(style.bold, style.italic, style.underline, style.textColor)
            if (fk !in fonts) fonts[fk] = fonts.size
            if (style.fillColor != null && style.fillColor !in fills) {
                fills[style.fillColor] = fills.size + 1 // +1 because index 1 is gray125
            }
        }

        val sym = xmlEscape(currencyCode())
        val xml = buildString {
            append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
            append("""<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""")
            append("""<numFmts count="1">""")
            append("""<numFmt numFmtId="164" formatCode="&quot;$sym&quot;#,##0.00"/>""")
            append("</numFmts>")

            append("""<fonts count="${fonts.size}">""")
            for (fk in fonts.keys) {
                append("<font>")
                if (fk.bold) append("<b/>")
                if (fk.italic) append("<i/>")
                if (fk.underline) append("<u/>")
                append("""<sz val="11"/>""")
                fk.color?.let { argb ->
                    append("""<color rgb="${argbToHex(argb)}"/>""")
                }
                append("""<name val="Calibri"/></font>""")
            }
            append("</fonts>")

            val fillCount = fills.size + 1
            append("""<fills count="$fillCount">""")
            append("""<fill><patternFill patternType="none"/></fill>""")
            append("""<fill><patternFill patternType="gray125"/></fill>""")
            for ((argb, idx) in fills) {
                if (idx == 0) continue
                append("""<fill><patternFill patternType="solid"><fgColor rgb="${argbToHex(argb!!)}"/></patternFill></fill>""")
            }
            append("</fills>")

            append("""<borders count="2">""")
            append("""<border><left/><right/><top/><bottom/><diagonal/></border>""")
            append("""<border><left style="thin"/><right style="thin"/><top style="thin"/><bottom style="thin"/><diagonal/></border>""")
            append("</borders>")

            append("""<cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>""")

            append("""<cellXfs count="${uniqueStyles.size}">""")
            for (style in uniqueStyles.keys) {
                val fontId = fonts[FontKey(style.bold, style.italic, style.underline, style.textColor)] ?: 0
                val fillId = if (style.fillColor == null) 0 else (fills[style.fillColor] ?: 0)
                val borderId = if (style.border) 1 else 0
                val numFmtId = style.numFmt.xlsxId
                val applyFont = if (fontId != 0) "1" else "0"
                val applyFill = if (fillId != 0) "1" else "0"
                val applyBorder = if (borderId != 0) "1" else "0"
                val applyNumFmt = if (numFmtId != 0) "1" else "0"
                val hasAlign = style.hAlign != HAlign.Auto || style.wrap
                append(
                    """<xf numFmtId="$numFmtId" fontId="$fontId" fillId="$fillId" borderId="$borderId" xfId="0" applyNumberFormat="$applyNumFmt" applyFont="$applyFont" applyFill="$applyFill" applyBorder="$applyBorder"${if (hasAlign) """ applyAlignment="1"""" else ""}>""",
                )
                if (hasAlign) {
                    val hAttr = when (style.hAlign) {
                        HAlign.Left -> """ horizontal="left""""
                        HAlign.Center -> """ horizontal="center""""
                        HAlign.Right -> """ horizontal="right""""
                        HAlign.Auto -> ""
                    }
                    val wAttr = if (style.wrap) """ wrapText="1"""" else ""
                    append("<alignment$hAttr$wAttr/>")
                }
                append("</xf>")
            }
            append("</cellXfs>")
            append("</styleSheet>")
        }
        return BuiltStyles(xml, uniqueStyles)
    }

    fun parseStylesXml(bytes: ByteArray): List<CellStyle> {
        data class FontInfo(val bold: Boolean = false, val italic: Boolean = false, val underline: Boolean = false, val color: Long? = null)
        val fonts = mutableListOf<FontInfo>()
        val fills = mutableListOf<Long?>()
        val borders = mutableListOf<Boolean>()
        val xfs = mutableListOf<CellStyle>()
        val customFmts = mutableMapOf<Int, String>()

        val factory = SAXParserFactory.newInstance().apply {
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            setFeature("http://xml.org/sax/features/external-general-entities", false)
            setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        }

        factory.newSAXParser().parse(
            ByteArrayInputStream(bytes),
            object : DefaultHandler() {
                var section = ""
                var curFont: FontInfo? = null
                var curFillColor: Long? = null
                var curBorder = false
                var inCellXfs = false
                var xfNumFmt = 0
                var xfFont = 0
                var xfFill = 0
                var xfBorder = 0
                var xfAlign = HAlign.Auto
                var xfWrap = false

                override fun startElement(uri: String?, localName: String?, qName: String?, attrs: Attributes) {
                    val name = (localName?.takeIf { it.isNotEmpty() } ?: qName ?: "").substringAfter(':')
                    when (name) {
                        "fonts", "fills", "borders" -> section = name
                        "cellXfs" -> { section = "cellXfs"; inCellXfs = true }
                        "numFmt" -> {
                            val id = attrs.getValue("numFmtId")?.toIntOrNull()
                            val code = attrs.getValue("formatCode")
                            if (id != null && code != null) customFmts[id] = code
                        }
                        "font" -> if (section == "fonts") curFont = FontInfo()
                        "b" -> if (curFont != null && attrs.getValue("val") != "0") curFont = curFont?.copy(bold = true)
                        "i" -> if (curFont != null && attrs.getValue("val") != "0") curFont = curFont?.copy(italic = true)
                        "u" -> if (curFont != null && attrs.getValue("val") != "none") curFont = curFont?.copy(underline = true)
                        "color" -> if (curFont != null) {
                            attrs.getValue("rgb")?.let(::hexToArgb)?.let { curFont = curFont?.copy(color = it) }
                        }
                        "fill" -> if (section == "fills") curFillColor = null
                        "fgColor" -> if (section == "fills") {
                            attrs.getValue("rgb")?.let(::hexToArgb)?.let { curFillColor = it }
                        }
                        "border" -> if (section == "borders") curBorder = false
                        "left", "right", "top", "bottom" -> if (section == "borders" && !attrs.getValue("style").isNullOrBlank()) {
                            curBorder = true
                        }
                        "xf" -> if (inCellXfs) {
                            xfNumFmt = attrs.getValue("numFmtId")?.toIntOrNull() ?: 0
                            xfFont = attrs.getValue("fontId")?.toIntOrNull() ?: 0
                            xfFill = attrs.getValue("fillId")?.toIntOrNull() ?: 0
                            xfBorder = attrs.getValue("borderId")?.toIntOrNull() ?: 0
                            xfAlign = HAlign.Auto
                            xfWrap = false
                        }
                        "alignment" -> if (inCellXfs) {
                            xfAlign = when (attrs.getValue("horizontal")) {
                                "left" -> HAlign.Left
                                "center" -> HAlign.Center
                                "right" -> HAlign.Right
                                else -> HAlign.Auto
                            }
                            xfWrap = attrs.getValue("wrapText") == "1"
                        }
                    }
                }

                override fun endElement(uri: String?, localName: String?, qName: String?) {
                    val name = (localName?.takeIf { it.isNotEmpty() } ?: qName ?: "").substringAfter(':')
                    when (name) {
                        "font" -> curFont?.let { fonts.add(it); curFont = null }
                        "fill" -> if (section == "fills") fills.add(curFillColor)
                        "border" -> if (section == "borders") borders.add(curBorder)
                        "xf" -> if (inCellXfs) {
                            val font = fonts.getOrNull(xfFont) ?: FontInfo()
                            val fill = fills.getOrNull(xfFill)
                            val border = borders.getOrNull(xfBorder) ?: false
                            val fmt = mapNumFmt(xfNumFmt, customFmts[xfNumFmt])
                            xfs.add(
                                CellStyle(
                                    bold = font.bold,
                                    italic = font.italic,
                                    underline = font.underline,
                                    textColor = font.color,
                                    fillColor = fill,
                                    hAlign = xfAlign,
                                    wrap = xfWrap,
                                    border = border,
                                    numFmt = fmt,
                                ),
                            )
                        }
                        "cellXfs" -> inCellXfs = false
                    }
                }
            },
        )
        return xfs
    }

    private fun mapNumFmt(id: Int, code: String?): NumFmt = when (id) {
        0 -> NumFmt.General
        4, 2, 3 -> NumFmt.Number2
        9, 10 -> NumFmt.Percent
        14, 15, 16, 17, 22 -> NumFmt.Date
        49 -> NumFmt.Text
        164 -> NumFmt.Currency
        else -> {
            val c = code.orEmpty()
            when {
                "%" in c -> NumFmt.Percent
                "$" in c || "€" in c || "£" in c || "₹" in c || "¥" in c -> NumFmt.Currency
                "yy" in c.lowercase() || "dd" in c.lowercase() -> NumFmt.Date
                "0.00" in c -> NumFmt.Number2
                "@" in c -> NumFmt.Text
                else -> NumFmt.General
            }
        }
    }

    fun formatDisplay(display: String, style: CellStyle?): String {
        if (style == null || display.isEmpty()) return display
        val num = display.toDoubleOrNull() ?: return display
        val dec = style.decimals
        return when (style.numFmt) {
            NumFmt.General -> {
                if (dec != null) String.format(Locale.ROOT, "%.${dec.coerceIn(0, 6)}f", num)
                else display
            }
            NumFmt.Number2 -> {
                val d = dec ?: 2
                val nf = NumberFormat.getNumberInstance(Locale.getDefault())
                nf.minimumFractionDigits = d.coerceIn(0, 6)
                nf.maximumFractionDigits = d.coerceIn(0, 6)
                nf.format(num)
            }
            NumFmt.Currency -> {
                val nf = NumberFormat.getCurrencyInstance(Locale.getDefault())
                if (dec != null) {
                    nf.minimumFractionDigits = dec.coerceIn(0, 6)
                    nf.maximumFractionDigits = dec.coerceIn(0, 6)
                }
                nf.format(num)
            }
            NumFmt.Percent -> {
                val d = dec ?: 0
                String.format(Locale.ROOT, "%.${d.coerceIn(0, 4)}f%%", num * 100.0)
            }
            NumFmt.Date -> serialToDate(num).toString()
            NumFmt.Text -> display
        }
    }

    private fun argbToHex(argb: Long): String = String.format(Locale.ROOT, "%08X", argb and 0xFFFFFFFFL)

    private fun hexToArgb(hex: String): Long? {
        val clean = hex.trim().removePrefix("#")
        return when (clean.length) {
            8 -> clean.toLongOrNull(16)
            6 -> ("FF$clean").toLongOrNull(16)
            else -> null
        }
    }

    private fun xmlEscape(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}
