package org.leafoffice.feature.workspace.sheet

import kotlin.math.pow

/**
 * Spreadsheet formula evaluator supporting arithmetic, comparisons, A:A / 1:1 / cross-sheet
 * references, array literals `{...}`, `#CIRC!` cycle detection, and ~100 functions.
 */
internal object FormulaEngine {

    fun evaluate(
        raw: String,
        rows: List<List<String>>,
        allSheets: List<SheetTable> = emptyList(),
        currentSheetIndex: Int = 0,
        currentCell: CellRef = CellRef(0, 0),
    ): String {
        if (!raw.startsWith("=")) return raw
        val expr = raw.drop(1).trim()
        if (expr.isEmpty()) return ""
        val sheets = if (allSheets.isNotEmpty()) allSheets else listOf(SheetTable("Sheet1", rows))
        return try {
            val result = Parser(expr, sheets, currentSheetIndex, currentCell, mutableSetOf()).parseExpression()
            formatValue(result)
        } catch (e: FormulaException) {
            e.code
        } catch (_: Exception) {
            "#ERR!"
        }
    }

    fun recalculateSheet(allSheets: List<SheetTable>, sheetIndex: Int): Map<CellRef, String> {
        val table = allSheets.getOrNull(sheetIndex) ?: return emptyMap()
        return buildMap {
            table.rows.forEachIndexed { r, row ->
                row.forEachIndexed { c, raw ->
                    if (raw.startsWith("=")) {
                        put(CellRef(r, c), evaluate(raw, table.rows, allSheets, sheetIndex, CellRef(r, c)))
                    }
                }
            }
        }
    }

    private fun evaluateCell(
        sheetIndex: Int,
        row: Int,
        col: Int,
        sheets: List<SheetTable>,
        visited: MutableSet<Pair<Int, CellRef>>,
    ): Value {
        if (sheetIndex !in sheets.indices || row < 0 || col < 0) return Value.Err("#REF!")
        val cell = CellRef(row, col)
        val key = sheetIndex to cell
        if (!visited.add(key)) throw FormulaException("#CIRC!")
        return try {
            val raw = sheets[sheetIndex].rows.getOrNull(row)?.getOrNull(col).orEmpty()
            if (raw.startsWith("=")) {
                val expr = raw.drop(1).trim()
                if (expr.isEmpty()) Value.Empty
                else try {
                    Parser(expr, sheets, sheetIndex, cell, visited).parseExpression()
                } catch (e: FormulaException) {
                    if (e.code == "#CIRC!") throw e
                    Value.Err(e.code)
                }
            } else if (raw.isEmpty()) {
                Value.Empty
            } else {
                raw.toDoubleOrNull()?.let(Value::Num) ?: when (raw.uppercase()) {
                    "TRUE" -> Value.Bool(true)
                    "FALSE" -> Value.Bool(false)
                    else -> Value.Str(raw)
                }
            }
        } finally {
            visited.remove(key)
        }
    }

    private class Parser(
        private val input: String,
        private val sheets: List<SheetTable>,
        private val currentSheetIndex: Int,
        private val currentCell: CellRef,
        private val visited: MutableSet<Pair<Int, CellRef>>,
    ) {
        private var pos = 0

        fun parseExpression(): Value = parseComparison()

        private fun parseComparison(): Value {
            var left = parseConcat()
            while (true) {
                skipWs()
                val op = when {
                    match(">=") -> ">="
                    match("<=") -> "<="
                    match("<>") -> "<>"
                    match("=") -> "="
                    match(">") -> ">"
                    match("<") -> "<"
                    else -> break
                }
                val right = parseConcat()
                val cmp = FormulaFunctions.compareValues(left, right)
                left = Value.Bool(
                    when (op) {
                        "=" -> cmp == 0
                        "<>" -> cmp != 0
                        ">" -> cmp > 0
                        "<" -> cmp < 0
                        ">=" -> cmp >= 0
                        "<=" -> cmp <= 0
                        else -> false
                    },
                )
            }
            return left
        }

        private fun parseConcat(): Value {
            var left = parseAddSub()
            while (match("&")) {
                val right = parseAddSub()
                left = Value.Str(left.asString() + right.asString())
            }
            return left
        }

        private fun parseAddSub(): Value {
            var left = parseMulDiv()
            while (true) {
                skipWs()
                left = when {
                    match("+") -> Value.Num(left.asDouble() + parseMulDiv().asDouble())
                    match("-") -> Value.Num(left.asDouble() - parseMulDiv().asDouble())
                    else -> break
                }
            }
            return left
        }

        private fun parseMulDiv(): Value {
            var left = parsePower()
            while (true) {
                skipWs()
                left = when {
                    match("*") -> Value.Num(left.asDouble() * parsePower().asDouble())
                    match("/") -> {
                        val d = parsePower().asDouble()
                        if (d == 0.0) throw FormulaException("#DIV/0!")
                        Value.Num(left.asDouble() / d)
                    }
                    else -> break
                }
            }
            return left
        }

        private fun parsePower(): Value {
            // Left to right, like Excel: 2^3^2 = (2^3)^2 = 64.
            var result = parseUnary()
            skipWs()
            while (match("^")) {
                result = Value.Num(result.asDouble().pow(parseUnary().asDouble()))
                skipWs()
            }
            return result
        }

        private fun parseUnary(): Value {
            skipWs()
            if (match("-")) return Value.Num(-parseUnary().asDouble())
            if (match("+")) return Value.Num(parseUnary().asDouble())
            return parsePrimary()
        }

        private fun parsePrimary(): Value {
            skipWs()
            if (pos >= input.length) throw FormulaException("#ERR!")

            if (match("(")) {
                val inner = parseExpression()
                if (!match(")")) throw FormulaException("#ERR!")
                return inner
            }

            if (match("{")) {
                val vals = mutableListOf<Value>()
                if (!match("}")) {
                    while (true) {
                        vals.add(parseExpression())
                        skipWs()
                        if (match(",") || match(";")) continue
                        break
                    }
                    if (!match("}")) throw FormulaException("#ERR!")
                }
                return Value.Range(vals, rowCount = 1, colCount = vals.size)
            }

            if (input[pos] == '"') {
                pos++
                val sb = StringBuilder()
                while (pos < input.length) {
                    val ch = input[pos++]
                    if (ch == '"') {
                        if (pos < input.length && input[pos] == '"') sb.append('"').also { pos++ } else break
                    } else sb.append(ch)
                }
                return Value.Str(sb.toString())
            }

            if (input[pos].isDigit() || input[pos] == '.') {
                val start = pos
                while (pos < input.length && (input[pos].isDigit() || input[pos] == '.')) pos++
                // Check for row range e.g. 1:5
                if (pos < input.length && input[pos] == ':' && !input.substring(start, pos).contains('.')) {
                    pos++
                    val endStart = pos
                    while (pos < input.length && input[pos].isDigit()) pos++
                    val rA = input.substring(start, endStart - 1).toIntOrNull()?.minus(1) ?: throw FormulaException("#REF!")
                    val rB = input.substring(endStart, pos).toIntOrNull()?.minus(1) ?: throw FormulaException("#REF!")
                    return buildRowRange(currentSheetIndex, minOf(rA, rB), maxOf(rA, rB))
                }
                val num = input.substring(start, pos).toDoubleOrNull() ?: throw FormulaException("#VALUE!")
                if (match("%")) return Value.Num(num / 100.0)
                return Value.Num(num)
            }

            // Quoted sheet name: 'My sheet'!B3:C9
            if (input[pos] == '\'') {
                val start = pos
                pos++
                while (pos < input.length && input[pos] != '\'') pos++
                if (pos >= input.length) throw FormulaException("#REF!")
                val sheetName = input.substring(start + 1, pos)
                pos++ // consume closing quote
                if (!match("!")) throw FormulaException("#REF!")
                val targetSheet = sheets.indexOfFirst { it.name.equals(sheetName, ignoreCase = true) }
                if (targetSheet < 0) throw FormulaException("#REF!")
                return parseRefAfterSheet(targetSheet)
            }

            // Identifier: function call, Sheet!Ref, A:A, A1:B5, TRUE/FALSE, or single cell
            val start = pos
            while (pos < input.length && (input[pos].isLetterOrDigit() || input[pos] == '$' || input[pos] == '.' || input[pos] == '_')) {
                pos++
            }
            if (pos == start) throw FormulaException("#ERR!")
            val ident = input.substring(start, pos)

            if (match("!")) {
                val targetSheet = sheets.indexOfFirst { it.name.equals(ident, ignoreCase = true) }
                if (targetSheet < 0) throw FormulaException("#REF!")
                return parseRefAfterSheet(targetSheet)
            }

            if (match("(")) {
                val args = mutableListOf<Value>()
                skipWs()
                if (pos < input.length && input[pos] != ')') {
                    while (true) {
                        args.add(parseSafeArg())
                        skipWs()
                        if (match(",")) continue
                        break
                    }
                }
                if (!match(")")) throw FormulaException("#ERR!")
                return FormulaFunctions.call(ident.uppercase(), args, currentCell)
            }

            if (match(":")) {
                skipWs()
                val endStart = pos
                while (pos < input.length && (input[pos].isLetterOrDigit() || input[pos] == '$')) pos++
                val endToken = input.substring(endStart, pos)
                return resolveRangePair(currentSheetIndex, ident, endToken)
            }

            return when (ident.uppercase()) {
                "TRUE" -> Value.Bool(true)
                "FALSE" -> Value.Bool(false)
                else -> {
                    val ref = parseA1(ident) ?: throw FormulaException("#NAME?")
                    evaluateCell(currentSheetIndex, ref.row, ref.col, sheets, visited)
                }
            }
        }

        private fun parseSafeArg(): Value = try {
            parseComparison()
        } catch (e: FormulaException) {
            if (e.code == "#CIRC!") throw e
            Value.Err(e.code)
        }

        private fun parseRefAfterSheet(sheetIdx: Int): Value {
            skipWs()
            val start = pos
            while (pos < input.length && (input[pos].isLetterOrDigit() || input[pos] == '$')) pos++
            val first = input.substring(start, pos)
            if (match(":")) {
                skipWs()
                val endStart = pos
                while (pos < input.length && (input[pos].isLetterOrDigit() || input[pos] == '$')) pos++
                val second = input.substring(endStart, pos)
                return resolveRangePair(sheetIdx, first, second)
            }
            val ref = parseA1(first) ?: throw FormulaException("#REF!")
            return evaluateCell(sheetIdx, ref.row, ref.col, sheets, visited)
        }

        private fun resolveRangePair(sheetIdx: Int, first: String, second: String): Value {
            val colA = parseColLetters(first)
            val colB = parseColLetters(second)
            if (colA != null && colB != null) {
                return buildColRange(sheetIdx, minOf(colA, colB), maxOf(colA, colB))
            }
            val rowA = first.removePrefix("$").toIntOrNull()
            val rowB = second.removePrefix("$").toIntOrNull()
            if (rowA != null && rowB != null && rowA > 0 && rowB > 0) {
                return buildRowRange(sheetIdx, minOf(rowA, rowB) - 1, maxOf(rowA, rowB) - 1)
            }
            val a = parseA1(first) ?: throw FormulaException("#REF!")
            val b = parseA1(second) ?: throw FormulaException("#REF!")
            val r0 = minOf(a.row, b.row)
            val r1 = maxOf(a.row, b.row)
            val c0 = minOf(a.col, b.col)
            val c1 = maxOf(a.col, b.col)
            val values = buildList((r1 - r0 + 1) * (c1 - c0 + 1)) {
                for (r in r0..r1) {
                    for (c in c0..c1) {
                        add(evaluateCell(sheetIdx, r, c, sheets, visited))
                    }
                }
            }
            return Value.Range(values, rowCount = r1 - r0 + 1, colCount = c1 - c0 + 1)
        }

        private fun buildColRange(sheetIdx: Int, c0: Int, c1: Int): Value.Range {
            val rows = sheets.getOrNull(sheetIdx)?.rows.orEmpty()
            val rCount = rows.size.coerceAtLeast(1)
            val values = buildList(rCount * (c1 - c0 + 1)) {
                for (r in 0 until rCount) {
                    for (c in c0..c1) {
                        add(evaluateCell(sheetIdx, r, c, sheets, visited))
                    }
                }
            }
            return Value.Range(values, rowCount = rCount, colCount = c1 - c0 + 1)
        }

        private fun buildRowRange(sheetIdx: Int, r0: Int, r1: Int): Value.Range {
            val cCount = (sheets.getOrNull(sheetIdx)?.columnCount ?: 0).coerceAtLeast(1)
            val values = buildList((r1 - r0 + 1) * cCount) {
                for (r in r0..r1) {
                    for (c in 0 until cCount) {
                        add(evaluateCell(sheetIdx, r, c, sheets, visited))
                    }
                }
            }
            return Value.Range(values, rowCount = r1 - r0 + 1, colCount = cCount)
        }

        private fun skipWs() {
            while (pos < input.length && input[pos].isWhitespace()) pos++
        }

        private fun match(token: String): Boolean {
            skipWs()
            if (input.startsWith(token, pos)) {
                pos += token.length
                return true
            }
            return false
        }
    }
}
