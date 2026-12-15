package org.leafoffice.feature.workspace.doc

/**
 * The Word editor works on plain lines. Tables and pictures get a line form so they survive
 * editing and come back as real tables and pictures on save and export:
 *
 * - a table row is `| cell | cell | cell`
 * - a picture is `🖼 image1.png` (its file name in the document)
 */
internal const val TABLE_PREFIX = "| "
internal const val CELL_SEPARATOR = " | "
internal const val IMAGE_PREFIX = "🖼 "

/** Cell text on one line, without the separator character. */
private fun cellText(text: String): String = text.replace('\n', ' ').replace('|', '¦')

internal fun blocksToLines(blocks: List<DocBlock>): String = blocks.flatMap { b ->
    when (b) {
        is DocParagraph -> listOf(if (b.isHeading) HEADING_PREFIX + b.text else b.text)
        is DocTable -> b.rows.map { row -> TABLE_PREFIX + row.joinToString(CELL_SEPARATOR, transform = ::cellText) }
        is DocImage -> listOf(IMAGE_PREFIX + b.name)
    }
}.joinToString("\n")

internal fun tableCells(line: String): List<String> = line.removePrefix(TABLE_PREFIX).split(CELL_SEPARATOR)

/** A picture line's file name when [pictures] has it, else null (then it's ordinary text). */
internal fun pictureName(line: String, pictures: Map<String, DocImage>): String? =
    line.takeIf { it.startsWith(IMAGE_PREFIX) }?.removePrefix(IMAGE_PREFIX)?.trim()?.takeIf { it in pictures }

/** Lines back to blocks: runs of table lines become one table; known picture lines, pictures. */
internal fun linesToBlocks(text: String, pictures: Map<String, DocImage>): List<DocBlock> {
    val out = mutableListOf<DocBlock>()
    var rows = mutableListOf<List<String>>()
    fun endTable() {
        if (rows.isNotEmpty()) out += DocTable(rows)
        rows = mutableListOf()
    }
    for (line in text.split('\n')) {
        val picture = pictureName(line, pictures)
        when {
            line.startsWith(TABLE_PREFIX) -> rows += tableCells(line)
            picture != null -> {
                endTable()
                out += pictures.getValue(picture)
            }
            else -> {
                endTable()
                out += if (line.startsWith(HEADING_PREFIX)) DocParagraph(line.removePrefix(HEADING_PREFIX), isHeading = true)
                else DocParagraph(line)
            }
        }
    }
    endTable()
    return out
}
