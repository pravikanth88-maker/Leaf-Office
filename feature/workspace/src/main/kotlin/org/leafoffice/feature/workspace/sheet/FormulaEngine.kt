package org.leafoffice.feature.workspace.sheet

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sqrt

/**
 * Lightweight, zero-dependency spreadsheet formula evaluator supporting Excel / OpenFormula
 * arithmetic, comparisons, cell/range references, cycle detection, and common Math, Logic,
 * Statistical, and Text functions.
 */
internal object FormulaEngine {

    fun evaluate(raw: String, rows: List<List<String>>): String {
        if (!raw.startsWith("=")) return raw
        val expr = raw.drop(1).trim()
        if (expr.isEmpty()) return ""
        return try {
            val result = Parser(expr, rows, mutableSetOf()).parseExpression()
            formatValue(result)
        } catch (e: FormulaException) {
            e.code
        } catch (_: Exception) {
            "#ERR!"
        }
    }

    private fun evaluateCell(row: Int, col: Int, rows: List<List<String>>, visited: MutableSet<Pair<Int, Int>>): Value {
        if (row < 0 || col < 0) throw FormulaException("#REF!")
        val key = row to col
        if (!visited.add(key)) throw FormulaException("#CYCLE!")
        return try {
            val raw = rows.getOrNull(row)?.getOrNull(col).orEmpty()
            if (raw.startsWith("=")) {
                val expr = raw.drop(1).trim()
                if (expr.isEmpty()) Value.Empty else Parser(expr, rows, visited).parseExpression()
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

    private fun formatValue(v: Value): String = when (v) {
        Value.Empty -> "0"
        is Value.Bool -> if (v.b) "TRUE" else "FALSE"
        is Value.Str -> v.s
        is Value.Num -> {
            if (v.d.isNaN() || v.d.isInfinite()) "#NUM!"
            else if (v.d % 1.0 == 0.0 && abs(v.d) < 1e15) v.d.toLong().toString()
            else String.format("%.4f", v.d).trimEnd('0').trimEnd('.')
        }
        is Value.Range -> v.values.firstOrNull()?.let(::formatValue) ?: "0"
    }

    private sealed interface Value {
        data object Empty : Value
        data class Num(val d: Double) : Value
        data class Str(val s: String) : Value
        data class Bool(val b: Boolean) : Value
        data class Range(val values: List<Value>) : Value

        fun asDouble(): Double = when (this) {
            Empty -> 0.0
            is Num -> d
            is Bool -> if (b) 1.0 else 0.0
            is Str -> s.toDoubleOrNull() ?: throw FormulaException("#VALUE!")
            is Range -> values.firstOrNull()?.asDouble() ?: 0.0
        }

        fun asString(): String = when (this) {
            Empty -> ""
            is Str -> s
            is Bool -> if (b) "TRUE" else "FALSE"
            is Num -> formatValue(this)
            is Range -> values.firstOrNull()?.asString().orEmpty()
        }

        fun asBool(): Boolean = when (this) {
            Empty -> false
            is Bool -> b
            is Num -> d != 0.0
            is Str -> s.equals("TRUE", ignoreCase = true)
            is Range -> values.firstOrNull()?.asBool() ?: false
        }
    }

    private class FormulaException(val code: String) : RuntimeException(code)

    private class Parser(
        private val input: String,
        private val rows: List<List<String>>,
        private val visited: MutableSet<Pair<Int, Int>>,
    ) {
        private var pos = 0

        fun parseExpression(): Value {
            val v = parseComparison()
            skipWs()
            return v
        }

        private fun parseComparison(): Value {
            var left = parseAddSub()
            while (true) {
                skipWs()
                val op = when {
                    match("<>") -> "<>"
                    match("!=") -> "<>"
                    match("<=") -> "<="
                    match(">=") -> ">="
                    match("=") -> "="
                    match("<") -> "<"
                    match(">") -> ">"
                    else -> break
                }
                val right = parseAddSub()
                val cmp = compareValues(left, right)
                left = Value.Bool(
                    when (op) {
                        "=" -> cmp == 0
                        "<>" -> cmp != 0
                        "<" -> cmp < 0
                        "<=" -> cmp <= 0
                        ">" -> cmp > 0
                        ">=" -> cmp >= 0
                        else -> false
                    },
                )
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
                    match("&") -> Value.Str(left.asString() + parseMulDiv().asString())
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
                        val denom = parsePower().asDouble()
                        if (denom == 0.0) throw FormulaException("#DIV/0!")
                        Value.Num(left.asDouble() / denom)
                    }
                    else -> break
                }
            }
            return left
        }

        private fun parsePower(): Value {
            val base = parseUnary()
            skipWs()
            return if (match("^")) {
                Value.Num(base.asDouble().pow(parsePower().asDouble()))
            } else {
                base
            }
        }

        private fun parseUnary(): Value {
            skipWs()
            return when {
                match("-") -> Value.Num(-parseUnary().asDouble())
                match("+") -> Value.Num(parseUnary().asDouble())
                else -> parsePostfix()
            }
        }

        private fun parsePostfix(): Value {
            val v = parsePrimary()
            skipWs()
            return if (match("%")) Value.Num(v.asDouble() / 100.0) else v
        }

        private fun parsePrimary(): Value {
            skipWs()
            if (pos >= input.length) throw FormulaException("#ERR!")
            val ch = input[pos]

            if (ch == '(') {
                pos++
                val v = parseComparison()
                skipWs()
                if (!match(")")) throw FormulaException("#ERR!")
                return v
            }

            if (ch == '"') {
                pos++
                val sb = StringBuilder()
                while (pos < input.length && input[pos] != '"') {
                    sb.append(input[pos++])
                }
                if (pos < input.length) pos++
                return Value.Str(sb.toString())
            }

            if (ch.isDigit() || ch == '.') {
                val start = pos
                while (pos < input.length && (input[pos].isDigit() || input[pos] == '.')) pos++
                return Value.Num(input.substring(start, pos).toDoubleOrNull() ?: throw FormulaException("#VALUE!"))
            }

            if (ch.isLetter() || ch == '$') {
                val start = pos
                while (pos < input.length && (input[pos].isLetterOrDigit() || input[pos] == '$' || input[pos] == '_')) {
                    pos++
                }
                val ident = input.substring(start, pos)
                skipWs()
                if (pos < input.length && input[pos] == '(') {
                    pos++ // consume '('
                    val args = mutableListOf<Value>()
                    skipWs()
                    if (pos < input.length && input[pos] != ')') {
                        while (true) {
                            args.add(parseComparison())
                            skipWs()
                            if (match(",")) continue
                            break
                        }
                    }
                    if (!match(")")) throw FormulaException("#ERR!")
                    return callFunction(ident.uppercase(), args)
                }

                // Check for range A1:B5
                if (match(":")) {
                    val startRef = parseCellRef(ident) ?: throw FormulaException("#REF!")
                    skipWs()
                    val endStart = pos
                    while (pos < input.length && (input[pos].isLetterOrDigit() || input[pos] == '$')) pos++
                    val endRef = parseCellRef(input.substring(endStart, pos)) ?: throw FormulaException("#REF!")
                    val values = mutableListOf<Value>()
                    for (r in minOf(startRef.first, endRef.first)..maxOf(startRef.first, endRef.first)) {
                        for (c in minOf(startRef.second, endRef.second)..maxOf(startRef.second, endRef.second)) {
                            values.add(evaluateCell(r, c, rows, visited))
                        }
                    }
                    return Value.Range(values)
                }

                // Boolean literal or single cell reference
                return when (ident.uppercase()) {
                    "TRUE" -> Value.Bool(true)
                    "FALSE" -> Value.Bool(false)
                    else -> {
                        val ref = parseCellRef(ident) ?: throw FormulaException("#NAME?")
                        evaluateCell(ref.first, ref.second, rows, visited)
                    }
                }
            }

            throw FormulaException("#ERR!")
        }

        private fun callFunction(name: String, args: List<Value>): Value {
            fun flattenNumbers(vs: List<Value>): List<Double> = buildList {
                for (v in vs) {
                    when (v) {
                        is Value.Range -> addAll(flattenNumbers(v.values))
                        is Value.Num -> add(v.d)
                        is Value.Bool -> add(if (v.b) 1.0 else 0.0)
                        Value.Empty, is Value.Str -> Unit
                    }
                }
            }

            fun flattenAll(vs: List<Value>): List<Value> = buildList {
                for (v in vs) {
                    if (v is Value.Range) addAll(flattenAll(v.values)) else add(v)
                }
            }

            return when (name) {
                "SUM" -> Value.Num(flattenNumbers(args).sum())
                "AVERAGE", "AVG" -> {
                    val nums = flattenNumbers(args)
                    if (nums.isEmpty()) throw FormulaException("#DIV/0!")
                    Value.Num(nums.average())
                }
                "MIN" -> Value.Num(flattenNumbers(args).minOrNull() ?: 0.0)
                "MAX" -> Value.Num(flattenNumbers(args).maxOrNull() ?: 0.0)
                "COUNT" -> Value.Num(flattenNumbers(args).size.toDouble())
                "COUNTA" -> Value.Num(flattenAll(args).count { it != Value.Empty && it.asString().isNotEmpty() }.toDouble())
                "PRODUCT" -> {
                    val nums = flattenNumbers(args)
                    Value.Num(if (nums.isEmpty()) 0.0 else nums.fold(1.0) { acc, d -> acc * d })
                }
                "MEDIAN" -> {
                    val nums = flattenNumbers(args).sorted()
                    if (nums.isEmpty()) throw FormulaException("#NUM!")
                    val mid = nums.size / 2
                    Value.Num(if (nums.size % 2 == 1) nums[mid] else (nums[mid - 1] + nums[mid]) / 2.0)
                }
                "ABS" -> Value.Num(abs(args.firstOrNull()?.asDouble() ?: throw FormulaException("#VALUE!")))
                "SQRT" -> {
                    val v = args.firstOrNull()?.asDouble() ?: throw FormulaException("#VALUE!")
                    if (v < 0) throw FormulaException("#NUM!")
                    Value.Num(sqrt(v))
                }
                "POWER", "POW" -> {
                    val a = args.getOrNull(0)?.asDouble() ?: throw FormulaException("#VALUE!")
                    val b = args.getOrNull(1)?.asDouble() ?: throw FormulaException("#VALUE!")
                    Value.Num(a.pow(b))
                }
                "MOD" -> {
                    val a = args.getOrNull(0)?.asDouble() ?: throw FormulaException("#VALUE!")
                    val b = args.getOrNull(1)?.asDouble() ?: throw FormulaException("#VALUE!")
                    if (b == 0.0) throw FormulaException("#DIV/0!")
                    Value.Num(a % b)
                }
                "INT" -> Value.Num(floor(args.firstOrNull()?.asDouble() ?: 0.0))
                "ROUND" -> {
                    val v = args.getOrNull(0)?.asDouble() ?: 0.0
                    val digits = args.getOrNull(1)?.asDouble()?.toInt() ?: 0
                    val factor = 10.0.pow(digits)
                    Value.Num(round(v * factor) / factor)
                }
                "ROUNDUP" -> {
                    val v = args.getOrNull(0)?.asDouble() ?: 0.0
                    val digits = args.getOrNull(1)?.asDouble()?.toInt() ?: 0
                    val factor = 10.0.pow(digits)
                    Value.Num(ceil(v * factor) / factor)
                }
                "ROUNDDOWN" -> {
                    val v = args.getOrNull(0)?.asDouble() ?: 0.0
                    val digits = args.getOrNull(1)?.asDouble()?.toInt() ?: 0
                    val factor = 10.0.pow(digits)
                    Value.Num(floor(v * factor) / factor)
                }
                "IF" -> {
                    val cond = args.getOrNull(0)?.asBool() ?: false
                    if (cond) args.getOrNull(1) ?: Value.Empty else args.getOrNull(2) ?: Value.Empty
                }
                "AND" -> Value.Bool(flattenAll(args).all { it.asBool() })
                "OR" -> Value.Bool(flattenAll(args).any { it.asBool() })
                "NOT" -> Value.Bool(!(args.firstOrNull()?.asBool() ?: false))
                "SUMIF" -> {
                    val range = (args.getOrNull(0) as? Value.Range)?.values ?: listOfNotNull(args.getOrNull(0))
                    val criteria = args.getOrNull(1)?.asString().orEmpty()
                    val sumRange = (args.getOrNull(2) as? Value.Range)?.values ?: range
                    var total = 0.0
                    range.forEachIndexed { idx, v ->
                        if (matchesCriteria(v, criteria)) {
                            total += (sumRange.getOrNull(idx) as? Value.Num)?.d
                                ?: sumRange.getOrNull(idx)?.asString()?.toDoubleOrNull()
                                ?: 0.0
                        }
                    }
                    Value.Num(total)
                }
                "COUNTIF" -> {
                    val range = (args.getOrNull(0) as? Value.Range)?.values ?: listOfNotNull(args.getOrNull(0))
                    val criteria = args.getOrNull(1)?.asString().orEmpty()
                    Value.Num(range.count { matchesCriteria(it, criteria) }.toDouble())
                }
                "CONCAT", "CONCATENATE" -> Value.Str(flattenAll(args).joinToString("") { it.asString() })
                "LEN" -> Value.Num(args.firstOrNull()?.asString()?.length?.toDouble() ?: 0.0)
                "UPPER" -> Value.Str(args.firstOrNull()?.asString()?.uppercase().orEmpty())
                "LOWER" -> Value.Str(args.firstOrNull()?.asString()?.lowercase().orEmpty())
                "TRIM" -> Value.Str(args.firstOrNull()?.asString()?.trim()?.replace(Regex("\\s+"), " ").orEmpty())
                "LEFT" -> {
                    val s = args.getOrNull(0)?.asString().orEmpty()
                    val n = (args.getOrNull(1)?.asDouble()?.toInt() ?: 1).coerceIn(0, s.length)
                    Value.Str(s.take(n))
                }
                "RIGHT" -> {
                    val s = args.getOrNull(0)?.asString().orEmpty()
                    val n = (args.getOrNull(1)?.asDouble()?.toInt() ?: 1).coerceIn(0, s.length)
                    Value.Str(s.takeLast(n))
                }
                "PI" -> Value.Num(Math.PI)
                "TODAY" -> Value.Str(java.time.LocalDate.now().toString())
                else -> throw FormulaException("#NAME?")
            }
        }

        private fun matchesCriteria(value: Value, criteria: String): Boolean {
            val c = criteria.trim()
            val ops = listOf(">=", "<=", "<>", "!=", ">", "<", "=")
            val op = ops.firstOrNull { c.startsWith(it) }
            if (op != null) {
                val targetStr = c.removePrefix(op).trim()
                val targetNum = targetStr.toDoubleOrNull()
                val valNum = (value as? Value.Num)?.d ?: value.asString().toDoubleOrNull()
                if (targetNum != null && valNum != null) {
                    return when (op) {
                        ">=" -> valNum >= targetNum
                        "<=" -> valNum <= targetNum
                        "<>", "!=" -> valNum != targetNum
                        ">" -> valNum > targetNum
                        "<" -> valNum < targetNum
                        "=" -> valNum == targetNum
                        else -> false
                    }
                }
                return when (op) {
                    "=" -> value.asString().equals(targetStr, ignoreCase = true)
                    "<>", "!=" -> !value.asString().equals(targetStr, ignoreCase = true)
                    else -> false
                }
            }
            return value.asString().equals(c, ignoreCase = true)
        }

        private fun compareValues(a: Value, b: Value): Int {
            val an = (a as? Value.Num)?.d ?: a.asString().toDoubleOrNull()
            val bn = (b as? Value.Num)?.d ?: b.asString().toDoubleOrNull()
            return if (an != null && bn != null) an.compareTo(bn) else a.asString().compareTo(b.asString(), ignoreCase = true)
        }

        private fun parseCellRef(raw: String): Pair<Int, Int>? {
            val clean = raw.replace("$", "").uppercase()
            val split = clean.indexOfFirst { it.isDigit() }
            if (split <= 0) return null
            val colStr = clean.substring(0, split)
            val rowNum = clean.substring(split).toIntOrNull() ?: return null
            if (!colStr.all { it in 'A'..'Z' } || rowNum <= 0) return null
            var col = 0
            for (ch in colStr) col = col * 26 + (ch - 'A' + 1)
            return (rowNum - 1) to (col - 1)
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
