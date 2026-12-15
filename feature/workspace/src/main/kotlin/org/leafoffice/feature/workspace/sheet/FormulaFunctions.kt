package org.leafoffice.feature.workspace.sheet

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sign
import kotlin.math.sqrt
import kotlin.random.Random

internal class FormulaException(val code: String) : RuntimeException(code)

internal sealed interface Value {
    data object Empty : Value
    data class Num(val d: Double) : Value
    data class Str(val s: String) : Value
    data class Bool(val b: Boolean) : Value
    data class Err(val code: String) : Value
    data class Range(
        val values: List<Value>,
        val rowCount: Int = values.size,
        val colCount: Int = 1,
    ) : Value

    fun asDouble(): Double = when (this) {
        Empty -> 0.0
        is Num -> d
        is Bool -> if (b) 1.0 else 0.0
        is Str -> s.trim().toDoubleOrNull() ?: throw FormulaException("#VALUE!")
        is Err -> throw FormulaException(code)
        is Range -> values.firstOrNull()?.asDouble() ?: 0.0
    }

    fun asString(): String = when (this) {
        Empty -> ""
        is Str -> s
        is Bool -> if (b) "TRUE" else "FALSE"
        is Num -> formatNumber(d)
        is Err -> code
        is Range -> values.firstOrNull()?.asString().orEmpty()
    }

    fun asBool(): Boolean = when (this) {
        Empty -> false
        is Bool -> b
        is Num -> d != 0.0
        is Str -> s.equals("TRUE", ignoreCase = true)
        is Err -> throw FormulaException(code)
        is Range -> values.firstOrNull()?.asBool() ?: false
    }
}

internal fun formatNumber(d: Double): String {
    if (d.isNaN() || d.isInfinite()) return "#NUM!"
    if (d % 1.0 == 0.0 && abs(d) < 1e15) return d.toLong().toString()
    return String.format(Locale.ROOT, "%.4f", d).trimEnd('0').trimEnd('.')
}

internal fun formatValue(v: Value): String = when (v) {
    Value.Empty -> "0"
    is Value.Bool -> if (v.b) "TRUE" else "FALSE"
    is Value.Str -> v.s
    is Value.Err -> v.code
    is Value.Num -> formatNumber(v.d)
    is Value.Range -> v.values.firstOrNull()?.let(::formatValue) ?: "0"
}

private val EXCEL_EPOCH = LocalDate.of(1899, 12, 31)
private val EXCEL_1900_LEAP_CUTOFF = LocalDate.of(1900, 3, 1)

internal fun dateToSerial(date: LocalDate): Double {
    val days = ChronoUnit.DAYS.between(EXCEL_EPOCH, date).toDouble()
    return if (!date.isBefore(EXCEL_1900_LEAP_CUTOFF)) days + 1.0 else days
}

internal fun serialToDate(serial: Double): LocalDate {
    val whole = floor(serial).toLong()
    val adjusted = if (whole >= 60L) whole - 1L else whole
    return EXCEL_EPOCH.plusDays(adjusted)
}

internal object FormulaFunctions {

    fun call(
        name: String,
        args: List<Value>,
        currentCell: CellRef = CellRef(0, 0),
    ): Value {
        if (name != "IFERROR" && name != "IFNA" && name != "ISERROR" && name != "ISNA") {
            args.firstOrNull { it is Value.Err }?.let { return it }
        }
        return when (name) {
            // Math
            "SUM" -> Value.Num(flattenNumbers(args).sum())
            "SUMPRODUCT" -> evalSumProduct(args)
            "PRODUCT" -> {
                val nums = flattenNumbers(args)
                Value.Num(if (nums.isEmpty()) 0.0 else nums.fold(1.0) { acc, d -> acc * d })
            }
            "ABS" -> Value.Num(abs(reqNum(args, 0)))
            "SQRT" -> {
                val v = reqNum(args, 0)
                if (v < 0) throw FormulaException("#NUM!")
                Value.Num(sqrt(v))
            }
            "POWER", "POW" -> Value.Num(reqNum(args, 0).pow(reqNum(args, 1)))
            "MOD" -> {
                val a = reqNum(args, 0)
                val b = reqNum(args, 1)
                if (b == 0.0) throw FormulaException("#DIV/0!")
                Value.Num(a - b * floor(a / b))
            }
            "INT" -> Value.Num(floor(optNum(args, 0, 0.0)))
            "ROUND" -> roundDigits(optNum(args, 0, 0.0), optNum(args, 1, 0.0).toInt(), ::round)
            "ROUNDUP" -> roundDigits(optNum(args, 0, 0.0), optNum(args, 1, 0.0).toInt()) { x ->
                if (x >= 0) ceil(x) else floor(x)
            }
            "ROUNDDOWN", "TRUNC" -> roundDigits(optNum(args, 0, 0.0), optNum(args, 1, 0.0).toInt()) { x ->
                if (x >= 0) floor(x) else ceil(x)
            }
            "CEILING" -> {
                val x = reqNum(args, 0)
                val sig = optNum(args, 1, 1.0)
                if (sig == 0.0) Value.Num(0.0) else Value.Num(ceil(x / sig) * sig)
            }
            "FLOOR" -> {
                val x = reqNum(args, 0)
                val sig = optNum(args, 1, 1.0)
                if (sig == 0.0) throw FormulaException("#DIV/0!")
                Value.Num(floor(x / sig) * sig)
            }
            "SIGN" -> Value.Num(sign(reqNum(args, 0)))
            "EXP" -> Value.Num(exp(reqNum(args, 0)))
            "LN" -> {
                val v = reqNum(args, 0)
                if (v <= 0) throw FormulaException("#NUM!")
                Value.Num(ln(v))
            }
            "LOG" -> {
                val v = reqNum(args, 0)
                val base = optNum(args, 1, 10.0)
                if (v <= 0 || base <= 0 || base == 1.0) throw FormulaException("#NUM!")
                Value.Num(ln(v) / ln(base))
            }
            "LOG10" -> {
                val v = reqNum(args, 0)
                if (v <= 0) throw FormulaException("#NUM!")
                Value.Num(log10(v))
            }
            "RAND" -> Value.Num(Random.nextDouble())
            "RANDBETWEEN" -> {
                val lo = ceil(reqNum(args, 0)).toInt()
                val hi = floor(reqNum(args, 1)).toInt()
                if (lo > hi) throw FormulaException("#NUM!")
                Value.Num(Random.nextInt(lo, hi + 1).toDouble())
            }
            "PI" -> Value.Num(Math.PI)

            // Statistics
            "AVERAGE", "AVG" -> {
                val nums = flattenNumbers(args)
                if (nums.isEmpty()) throw FormulaException("#DIV/0!")
                Value.Num(nums.average())
            }
            "AVERAGEA" -> {
                val nums = flattenNumbersA(args)
                if (nums.isEmpty()) throw FormulaException("#DIV/0!")
                Value.Num(nums.average())
            }
            "MIN" -> Value.Num(flattenNumbers(args).minOrNull() ?: 0.0)
            "MINA" -> Value.Num(flattenNumbersA(args).minOrNull() ?: 0.0)
            "MAX" -> Value.Num(flattenNumbers(args).maxOrNull() ?: 0.0)
            "MAXA" -> Value.Num(flattenNumbersA(args).maxOrNull() ?: 0.0)
            "COUNT" -> Value.Num(flattenNumbers(args).size.toDouble())
            "COUNTA" -> Value.Num(flattenAll(args).count { it != Value.Empty && it.asString().isNotEmpty() }.toDouble())
            "COUNTBLANK" -> Value.Num(flattenAll(args).count { it == Value.Empty || it.asString().isEmpty() }.toDouble())
            "MEDIAN" -> {
                val nums = flattenNumbers(args).sorted()
                if (nums.isEmpty()) throw FormulaException("#NUM!")
                val mid = nums.size / 2
                Value.Num(if (nums.size % 2 == 1) nums[mid] else (nums[mid - 1] + nums[mid]) / 2.0)
            }
            "MODE" -> {
                val nums = flattenNumbers(args)
                val counts = nums.groupingBy { it }.eachCount()
                val best = counts.maxByOrNull { it.value } ?: throw FormulaException("#N/A")
                if (best.value <= 1 && nums.size > 1) throw FormulaException("#N/A")
                Value.Num(best.key)
            }
            "STDEV", "STDEV.S" -> Value.Num(sqrt(variance(flattenNumbers(args), sample = true)))
            "STDEV.P" -> Value.Num(sqrt(variance(flattenNumbers(args), sample = false)))
            "VAR", "VAR.S" -> Value.Num(variance(flattenNumbers(args), sample = true))
            "VAR.P" -> Value.Num(variance(flattenNumbers(args), sample = false))
            "LARGE" -> {
                val nums = flattenNumbers(listOfNotNull(args.getOrNull(0))).sortedDescending()
                val k = reqNum(args, 1).toInt()
                if (k !in 1..nums.size) throw FormulaException("#NUM!")
                Value.Num(nums[k - 1])
            }
            "SMALL" -> {
                val nums = flattenNumbers(listOfNotNull(args.getOrNull(0))).sorted()
                val k = reqNum(args, 1).toInt()
                if (k !in 1..nums.size) throw FormulaException("#NUM!")
                Value.Num(nums[k - 1])
            }
            "RANK", "RANK.EQ" -> {
                val target = reqNum(args, 0)
                val nums = flattenNumbers(listOfNotNull(args.getOrNull(1)))
                val asc = optNum(args, 2, 0.0) != 0.0
                val sorted = if (asc) nums.sorted() else nums.sortedDescending()
                val idx = sorted.indexOf(target)
                if (idx < 0) throw FormulaException("#N/A")
                Value.Num((idx + 1).toDouble())
            }
            "PERCENTILE", "PERCENTILE.INC" -> {
                val nums = flattenNumbers(listOfNotNull(args.getOrNull(0))).sorted()
                val k = reqNum(args, 1)
                Value.Num(percentileInc(nums, k))
            }
            "QUARTILE", "QUARTILE.INC" -> {
                val nums = flattenNumbers(listOfNotNull(args.getOrNull(0))).sorted()
                val q = reqNum(args, 1).toInt()
                if (q !in 0..4) throw FormulaException("#NUM!")
                Value.Num(percentileInc(nums, q / 4.0))
            }

            // Logic & Conditional
            "IF" -> {
                val cond = args.getOrNull(0)?.asBool() ?: false
                if (cond) args.getOrNull(1) ?: Value.Empty else args.getOrNull(2) ?: Value.Empty
            }
            "IFS" -> evalIfs(args)
            "IFERROR" -> {
                val v = args.getOrNull(0) ?: Value.Empty
                if (v is Value.Err) args.getOrNull(1) ?: Value.Empty else v
            }
            "IFNA" -> {
                val v = args.getOrNull(0) ?: Value.Empty
                if (v is Value.Err && v.code == "#N/A") args.getOrNull(1) ?: Value.Empty else v
            }
            "SWITCH" -> evalSwitch(args)
            "AND" -> Value.Bool(flattenAll(args).all { it.asBool() })
            "OR" -> Value.Bool(flattenAll(args).any { it.asBool() })
            "NOT" -> Value.Bool(!(args.firstOrNull()?.asBool() ?: false))
            "XOR" -> Value.Bool(flattenAll(args).count { it.asBool() } % 2 == 1)
            "SUMIF" -> evalSumIf(args)
            "SUMIFS" -> evalSumIfs(args)
            "COUNTIF" -> {
                val range = asList(args.getOrNull(0))
                val criteria = args.getOrNull(1)?.asString().orEmpty()
                Value.Num(range.count { matchesCriteria(it, criteria) }.toDouble())
            }
            "COUNTIFS" -> evalCountIfs(args)
            "AVERAGEIF" -> evalAverageIf(args)
            "AVERAGEIFS" -> evalAggIfs(args, mode = "AVG")
            "MAXIFS" -> evalAggIfs(args, mode = "MAX")
            "MINIFS" -> evalAggIfs(args, mode = "MIN")

            // Lookup
            "VLOOKUP" -> evalVLookup(args)
            "HLOOKUP" -> evalHLookup(args)
            "XLOOKUP" -> evalXLookup(args)
            "INDEX" -> evalIndex(args)
            "MATCH" -> evalMatch(args)
            "CHOOSE" -> {
                val idx = reqNum(args, 0).toInt()
                if (idx < 1 || idx >= args.size) throw FormulaException("#VALUE!")
                args[idx]
            }
            "ROWS" -> {
                val r = args.getOrNull(0) as? Value.Range
                Value.Num((r?.rowCount ?: 1).toDouble())
            }
            "COLUMNS" -> {
                val r = args.getOrNull(0) as? Value.Range
                Value.Num((r?.colCount ?: 1).toDouble())
            }
            "ROW" -> Value.Num((currentCell.row + 1).toDouble())
            "COLUMN" -> Value.Num((currentCell.col + 1).toDouble())

            // Text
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
            "MID" -> {
                val s = args.getOrNull(0)?.asString().orEmpty()
                val start = reqNum(args, 1).toInt()
                val len = reqNum(args, 2).toInt()
                if (start < 1 || len < 0) throw FormulaException("#VALUE!")
                val idx = (start - 1).coerceAtMost(s.length)
                Value.Str(s.substring(idx, (idx + len).coerceAtMost(s.length)))
            }
            "FIND" -> evalFind(args, ignoreCase = false)
            "SEARCH" -> evalFind(args, ignoreCase = true)
            "SUBSTITUTE" -> evalSubstitute(args)
            "REPLACE" -> {
                val old = args.getOrNull(0)?.asString().orEmpty()
                val start = reqNum(args, 1).toInt()
                val numChars = reqNum(args, 2).toInt()
                val replacement = args.getOrNull(3)?.asString().orEmpty()
                if (start < 1 || numChars < 0) throw FormulaException("#VALUE!")
                val idx = (start - 1).coerceAtMost(old.length)
                val end = (idx + numChars).coerceAtMost(old.length)
                Value.Str(old.substring(0, idx) + replacement + old.substring(end))
            }
            "REPT" -> {
                val s = args.getOrNull(0)?.asString().orEmpty()
                val times = reqNum(args, 1).toInt()
                if (times < 0) throw FormulaException("#VALUE!")
                Value.Str(s.repeat(times.coerceAtMost(10_000)))
            }
            "TEXT" -> evalTextFormat(args.getOrNull(0) ?: Value.Empty, args.getOrNull(1)?.asString().orEmpty())
            "TEXTJOIN" -> {
                val delim = args.getOrNull(0)?.asString().orEmpty()
                val ignoreEmpty = args.getOrNull(1)?.asBool() ?: true
                val items = flattenAll(args.drop(2)).map { it.asString() }
                val filtered = if (ignoreEmpty) items.filter { it.isNotEmpty() } else items
                Value.Str(filtered.joinToString(delim))
            }
            "VALUE" -> {
                val s = args.getOrNull(0)?.asString()?.trim()?.replace(",", "").orEmpty()
                Value.Num(s.toDoubleOrNull() ?: throw FormulaException("#VALUE!"))
            }
            "PROPER" -> {
                val s = args.getOrNull(0)?.asString().orEmpty()
                val out = Regex("\\b\\w").replace(s.lowercase()) { it.value.uppercase() }
                Value.Str(out)
            }
            "EXACT" -> Value.Bool(args.getOrNull(0)?.asString().orEmpty() == args.getOrNull(1)?.asString().orEmpty())
            "CHAR" -> {
                val code = reqNum(args, 0).toInt()
                if (code !in 1..65535) throw FormulaException("#VALUE!")
                Value.Str(code.toChar().toString())
            }
            "CODE" -> {
                val s = args.getOrNull(0)?.asString().orEmpty()
                if (s.isEmpty()) throw FormulaException("#VALUE!")
                Value.Num(s.first().code.toDouble())
            }

            // Date & Time
            "DATE" -> {
                val y = reqNum(args, 0).toInt().let { if (it in 0..1899) it + 1900 else it }
                val m = reqNum(args, 1).toInt()
                val d = reqNum(args, 2).toInt()
                val date = LocalDate.of(y, 1, 1).plusMonths((m - 1).toLong()).plusDays((d - 1).toLong())
                Value.Num(dateToSerial(date))
            }
            "TIME" -> {
                val h = reqNum(args, 0)
                val m = reqNum(args, 1)
                val s = reqNum(args, 2)
                val totalSec = ((h * 3600.0 + m * 60.0 + s) % 86400.0 + 86400.0) % 86400.0
                Value.Num(totalSec / 86400.0)
            }
            "TODAY" -> Value.Num(dateToSerial(LocalDate.now()))
            "NOW" -> {
                val now = LocalDateTime.now()
                val frac = (now.hour * 3600 + now.minute * 60 + now.second) / 86400.0
                Value.Num(dateToSerial(now.toLocalDate()) + frac)
            }
            "YEAR" -> Value.Num(serialToDate(reqNum(args, 0)).year.toDouble())
            "MONTH" -> Value.Num(serialToDate(reqNum(args, 0)).monthValue.toDouble())
            "DAY" -> Value.Num(serialToDate(reqNum(args, 0)).dayOfMonth.toDouble())
            "HOUR" -> {
                val frac = reqNum(args, 0).let { it - floor(it) }
                Value.Num(floor(frac * 24.0 + 1e-9) % 24.0)
            }
            "MINUTE" -> {
                val frac = reqNum(args, 0).let { it - floor(it) }
                Value.Num(floor((frac * 1440.0 + 1e-9) % 60.0))
            }
            "WEEKDAY" -> {
                val dow = serialToDate(reqNum(args, 0)).dayOfWeek.value // 1=Mon..7=Sun
                val type = optNum(args, 1, 1.0).toInt()
                val res = when (type) {
                    1 -> if (dow == 7) 1 else dow + 1
                    2 -> dow
                    3 -> dow - 1
                    else -> if (dow == 7) 1 else dow + 1
                }
                Value.Num(res.toDouble())
            }
            "WEEKNUM" -> {
                val date = serialToDate(reqNum(args, 0))
                val type = optNum(args, 1, 1.0).toInt()
                val wf = if (type == 2) WeekFields.ISO else WeekFields.SUNDAY_START
                Value.Num(date.get(wf.weekOfYear()).toDouble())
            }
            "EDATE" -> {
                val d = serialToDate(reqNum(args, 0))
                val m = reqNum(args, 1).toLong()
                Value.Num(dateToSerial(d.plusMonths(m)))
            }
            "EOMONTH" -> {
                val d = serialToDate(reqNum(args, 0)).plusMonths(reqNum(args, 1).toLong())
                Value.Num(dateToSerial(d.withDayOfMonth(d.lengthOfMonth())))
            }
            "DATEDIF" -> evalDateDif(serialToDate(reqNum(args, 0)), serialToDate(reqNum(args, 1)), args.getOrNull(2)?.asString().orEmpty())
            "NETWORKDAYS" -> evalNetworkDays(args)
            "DAYS" -> {
                val end = serialToDate(reqNum(args, 0))
                val start = serialToDate(reqNum(args, 1))
                Value.Num(ChronoUnit.DAYS.between(start, end).toDouble())
            }

            // Finance
            "PMT" -> Value.Num(calcPmt(reqNum(args, 0), reqNum(args, 1), reqNum(args, 2), optNum(args, 3, 0.0), optNum(args, 4, 0.0).toInt()))
            "IPMT" -> Value.Num(calcIpmt(reqNum(args, 0), reqNum(args, 1), reqNum(args, 2), reqNum(args, 3), optNum(args, 4, 0.0), optNum(args, 5, 0.0).toInt()))
            "PPMT" -> {
                val rate = reqNum(args, 0)
                val per = reqNum(args, 1)
                val nper = reqNum(args, 2)
                val pv = reqNum(args, 3)
                val fv = optNum(args, 4, 0.0)
                val type = optNum(args, 5, 0.0).toInt()
                Value.Num(calcPmt(rate, nper, pv, fv, type) - calcIpmt(rate, per, nper, pv, fv, type))
            }
            "FV" -> Value.Num(calcFv(reqNum(args, 0), reqNum(args, 1), reqNum(args, 2), optNum(args, 3, 0.0), optNum(args, 4, 0.0).toInt()))
            "PV" -> Value.Num(calcPv(reqNum(args, 0), reqNum(args, 1), reqNum(args, 2), optNum(args, 3, 0.0), optNum(args, 4, 0.0).toInt()))
            "NPER" -> Value.Num(calcNper(reqNum(args, 0), reqNum(args, 1), reqNum(args, 2), optNum(args, 3, 0.0), optNum(args, 4, 0.0).toInt()))
            "RATE" -> Value.Num(calcRate(reqNum(args, 0), reqNum(args, 1), reqNum(args, 2), optNum(args, 3, 0.0), optNum(args, 4, 0.0).toInt(), optNum(args, 5, 0.1)))
            "NPV" -> {
                val rate = reqNum(args, 0)
                val flows = flattenNumbers(args.drop(1))
                var npv = 0.0
                for ((i, cf) in flows.withIndex()) {
                    npv += cf / (1.0 + rate).pow(i + 1)
                }
                Value.Num(npv)
            }
            "IRR" -> Value.Num(calcIrr(flattenNumbers(listOfNotNull(args.getOrNull(0))), optNum(args, 1, 0.1)))

            // Information
            "ISBLANK" -> {
                val v = args.firstOrNull()
                Value.Bool(v == null || v == Value.Empty)
            }
            "ISNUMBER" -> Value.Bool(args.firstOrNull() is Value.Num)
            "ISTEXT" -> Value.Bool(args.firstOrNull() is Value.Str)
            "ISERROR" -> Value.Bool(args.firstOrNull() is Value.Err)
            "ISNA" -> {
                val v = args.firstOrNull()
                Value.Bool(v is Value.Err && v.code == "#N/A")
            }

            else -> throw FormulaException("#NAME?")
        }
    }

    private fun reqNum(args: List<Value>, idx: Int): Double =
        args.getOrNull(idx)?.asDouble() ?: throw FormulaException("#VALUE!")

    private fun optNum(args: List<Value>, idx: Int, default: Double): Double =
        args.getOrNull(idx)?.takeIf { it != Value.Empty }?.asDouble() ?: default

    private fun asList(v: Value?): List<Value> = when (v) {
        null -> emptyList()
        is Value.Range -> v.values
        else -> listOf(v)
    }

    private fun flattenNumbers(vs: List<Value>): List<Double> = buildList {
        for (v in vs) {
            when (v) {
                is Value.Range -> addAll(flattenNumbers(v.values))
                is Value.Num -> add(v.d)
                is Value.Bool -> add(if (v.b) 1.0 else 0.0)
                is Value.Err -> throw FormulaException(v.code)
                Value.Empty, is Value.Str -> Unit
            }
        }
    }

    private fun flattenNumbersA(vs: List<Value>): List<Double> = buildList {
        for (v in vs) {
            when (v) {
                is Value.Range -> addAll(flattenNumbersA(v.values))
                is Value.Num -> add(v.d)
                is Value.Bool -> add(if (v.b) 1.0 else 0.0)
                is Value.Str -> add(0.0)
                is Value.Err -> throw FormulaException(v.code)
                Value.Empty -> Unit
            }
        }
    }

    private fun flattenAll(vs: List<Value>): List<Value> = buildList {
        for (v in vs) {
            if (v is Value.Range) addAll(flattenAll(v.values)) else add(v)
        }
    }

    private fun roundDigits(v: Double, digits: Int, fn: (Double) -> Double): Value {
        val factor = 10.0.pow(digits)
        return Value.Num(fn(v * factor) / factor)
    }

    private fun variance(nums: List<Double>, sample: Boolean): Double {
        if (nums.isEmpty() || (sample && nums.size < 2)) throw FormulaException("#DIV/0!")
        val mean = nums.average()
        val sumSq = nums.sumOf { (it - mean) * (it - mean) }
        return sumSq / (if (sample) nums.size - 1 else nums.size)
    }

    private fun percentileInc(sorted: List<Double>, k: Double): Double {
        if (sorted.isEmpty() || k < 0.0 || k > 1.0) throw FormulaException("#NUM!")
        if (sorted.size == 1) return sorted[0]
        val pos = k * (sorted.size - 1)
        val lo = floor(pos).toInt()
        val hi = ceil(pos).toInt()
        val frac = pos - lo
        return sorted[lo] + frac * (sorted[hi] - sorted[lo])
    }

    private fun evalSumProduct(args: List<Value>): Value {
        if (args.isEmpty()) throw FormulaException("#VALUE!")
        val arrays = args.map { arg ->
            asList(arg).map { v -> (v as? Value.Num)?.d ?: v.asString().toDoubleOrNull() ?: 0.0 }
        }
        val len = arrays.first().size
        if (arrays.any { it.size != len }) throw FormulaException("#VALUE!")
        var sum = 0.0
        for (i in 0 until len) {
            var prod = 1.0
            for (arr in arrays) prod *= arr[i]
            sum += prod
        }
        return Value.Num(sum)
    }

    private fun evalIfs(args: List<Value>): Value {
        var i = 0
        while (i + 1 < args.size) {
            if (args[i].asBool()) return args[i + 1]
            i += 2
        }
        throw FormulaException("#N/A")
    }

    private fun evalSwitch(args: List<Value>): Value {
        if (args.size < 3) throw FormulaException("#VALUE!")
        val target = args[0]
        var i = 1
        while (i + 1 < args.size) {
            if (compareValues(target, args[i]) == 0) return args[i + 1]
            i += 2
        }
        return if (args.size % 2 == 0) args.last() else throw FormulaException("#N/A")
    }

    private fun evalSumIf(args: List<Value>): Value {
        val range = asList(args.getOrNull(0))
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
        return Value.Num(total)
    }

    private fun evalAverageIf(args: List<Value>): Value {
        val range = asList(args.getOrNull(0))
        val criteria = args.getOrNull(1)?.asString().orEmpty()
        val avgRange = (args.getOrNull(2) as? Value.Range)?.values ?: range
        var sum = 0.0
        var count = 0
        range.forEachIndexed { idx, v ->
            if (matchesCriteria(v, criteria)) {
                val n = (avgRange.getOrNull(idx) as? Value.Num)?.d ?: avgRange.getOrNull(idx)?.asString()?.toDoubleOrNull()
                if (n != null) {
                    sum += n
                    count++
                }
            }
        }
        if (count == 0) throw FormulaException("#DIV/0!")
        return Value.Num(sum / count)
    }

    private fun matchingIndicesIfs(pairs: List<Pair<List<Value>, String>>, size: Int): List<Int> =
        (0 until size).filter { idx ->
            pairs.all { (r, crit) -> matchesCriteria(r.getOrNull(idx) ?: Value.Empty, crit) }
        }

    private fun evalSumIfs(args: List<Value>): Value {
        if (args.size < 3 || args.size % 2 == 0) throw FormulaException("#VALUE!")
        val sumRange = asList(args[0])
        val pairs = (1 until args.size step 2).map { i -> asList(args[i]) to args[i + 1].asString() }
        var total = 0.0
        for (idx in matchingIndicesIfs(pairs, sumRange.size)) {
            total += (sumRange[idx] as? Value.Num)?.d ?: sumRange[idx].asString().toDoubleOrNull() ?: 0.0
        }
        return Value.Num(total)
    }

    private fun evalCountIfs(args: List<Value>): Value {
        if (args.size < 2 || args.size % 2 != 0) throw FormulaException("#VALUE!")
        val pairs = (0 until args.size step 2).map { i -> asList(args[i]) to args[i + 1].asString() }
        val size = pairs.firstOrNull()?.first?.size ?: 0
        return Value.Num(matchingIndicesIfs(pairs, size).size.toDouble())
    }

    private fun evalAggIfs(args: List<Value>, mode: String): Value {
        if (args.size < 3 || args.size % 2 == 0) throw FormulaException("#VALUE!")
        val targetRange = asList(args[0])
        val pairs = (1 until args.size step 2).map { i -> asList(args[i]) to args[i + 1].asString() }
        val nums = matchingIndicesIfs(pairs, targetRange.size).mapNotNull { idx ->
            (targetRange[idx] as? Value.Num)?.d ?: targetRange[idx].asString().toDoubleOrNull()
        }
        if (nums.isEmpty()) {
            if (mode == "AVG") throw FormulaException("#DIV/0!")
            return Value.Num(0.0)
        }
        return Value.Num(
            when (mode) {
                "AVG" -> nums.average()
                "MAX" -> nums.max()
                else -> nums.min()
            },
        )
    }

    private fun evalVLookup(args: List<Value>): Value {
        val lookup = args.getOrNull(0) ?: throw FormulaException("#VALUE!")
        val table = args.getOrNull(1) as? Value.Range ?: throw FormulaException("#VALUE!")
        val colIdx = reqNum(args, 2).toInt()
        val approx = args.getOrNull(3)?.let { it.asBool() } ?: true
        if (colIdx < 1 || colIdx > table.colCount) throw FormulaException("#REF!")
        var approxRow = -1
        for (r in 0 until table.rowCount) {
            val cell = table.values[r * table.colCount]
            val cmp = compareValues(cell, lookup)
            if (cmp == 0) return table.values[r * table.colCount + (colIdx - 1)]
            if (approx && cmp < 0) approxRow = r
        }
        if (approx && approxRow >= 0) return table.values[approxRow * table.colCount + (colIdx - 1)]
        throw FormulaException("#N/A")
    }

    private fun evalHLookup(args: List<Value>): Value {
        val lookup = args.getOrNull(0) ?: throw FormulaException("#VALUE!")
        val table = args.getOrNull(1) as? Value.Range ?: throw FormulaException("#VALUE!")
        val rowIdx = reqNum(args, 2).toInt()
        val approx = args.getOrNull(3)?.let { it.asBool() } ?: true
        if (rowIdx < 1 || rowIdx > table.rowCount) throw FormulaException("#REF!")
        var approxCol = -1
        for (c in 0 until table.colCount) {
            val cell = table.values[c]
            val cmp = compareValues(cell, lookup)
            if (cmp == 0) return table.values[(rowIdx - 1) * table.colCount + c]
            if (approx && cmp < 0) approxCol = c
        }
        if (approx && approxCol >= 0) return table.values[(rowIdx - 1) * table.colCount + approxCol]
        throw FormulaException("#N/A")
    }

    private fun evalXLookup(args: List<Value>): Value {
        val lookup = args.getOrNull(0) ?: throw FormulaException("#VALUE!")
        val keys = asList(args.getOrNull(1))
        val ret = asList(args.getOrNull(2))
        val ifNotFound = args.getOrNull(3)
        val matchMode = optNum(args, 4, 0.0).toInt() // 0=exact, -1=exact or next smaller, 1=exact or next larger
        var bestIdx = -1
        for (i in keys.indices) {
            val cmp = compareValues(keys[i], lookup)
            if (cmp == 0) return ret.getOrNull(i) ?: Value.Empty
            if (matchMode == -1 && cmp < 0) {
                if (bestIdx < 0 || compareValues(keys[i], keys[bestIdx]) > 0) bestIdx = i
            } else if (matchMode == 1 && cmp > 0) {
                if (bestIdx < 0 || compareValues(keys[i], keys[bestIdx]) < 0) bestIdx = i
            }
        }
        if (bestIdx >= 0) return ret.getOrNull(bestIdx) ?: Value.Empty
        return ifNotFound ?: throw FormulaException("#N/A")
    }

    private fun evalIndex(args: List<Value>): Value {
        val arr = args.getOrNull(0) as? Value.Range ?: return args.getOrNull(0) ?: throw FormulaException("#VALUE!")
        val rowNum = reqNum(args, 1).toInt()
        val colNum = optNum(args, 2, 1.0).toInt()
        if (arr.rowCount == 1 && args.size == 2) {
            if (rowNum !in 1..arr.colCount) throw FormulaException("#REF!")
            return arr.values[rowNum - 1]
        }
        if (rowNum !in 1..arr.rowCount || colNum !in 1..arr.colCount) throw FormulaException("#REF!")
        return arr.values[(rowNum - 1) * arr.colCount + (colNum - 1)]
    }

    private fun evalMatch(args: List<Value>): Value {
        val lookup = args.getOrNull(0) ?: throw FormulaException("#VALUE!")
        val arr = asList(args.getOrNull(1))
        val matchType = optNum(args, 2, 1.0).toInt()
        if (matchType == 0) {
            val idx = arr.indexOfFirst { compareValues(it, lookup) == 0 }
            if (idx < 0) throw FormulaException("#N/A")
            return Value.Num((idx + 1).toDouble())
        }
        var best = -1
        for (i in arr.indices) {
            val cmp = compareValues(arr[i], lookup)
            if (cmp == 0) return Value.Num((i + 1).toDouble())
            if (matchType > 0 && cmp < 0) best = i
            if (matchType < 0 && cmp > 0) best = i
        }
        if (best < 0) throw FormulaException("#N/A")
        return Value.Num((best + 1).toDouble())
    }

    private fun evalFind(args: List<Value>, ignoreCase: Boolean): Value {
        val needle = args.getOrNull(0)?.asString().orEmpty()
        val haystack = args.getOrNull(1)?.asString().orEmpty()
        val start = optNum(args, 2, 1.0).toInt()
        if (start < 1 || start > haystack.length + 1) throw FormulaException("#VALUE!")
        val idx = haystack.indexOf(needle, startIndex = start - 1, ignoreCase = ignoreCase)
        if (idx < 0) throw FormulaException("#VALUE!")
        return Value.Num((idx + 1).toDouble())
    }

    private fun evalSubstitute(args: List<Value>): Value {
        val text = args.getOrNull(0)?.asString().orEmpty()
        val old = args.getOrNull(1)?.asString().orEmpty()
        val newText = args.getOrNull(2)?.asString().orEmpty()
        val instance = args.getOrNull(3)?.takeIf { it != Value.Empty }?.asDouble()?.toInt()
        if (old.isEmpty()) return Value.Str(text)
        if (instance == null) return Value.Str(text.replace(old, newText))
        if (instance < 1) throw FormulaException("#VALUE!")
        var count = 0
        var idx = 0
        while (true) {
            val found = text.indexOf(old, idx)
            if (found < 0) break
            count++
            if (count == instance) {
                return Value.Str(text.substring(0, found) + newText + text.substring(found + old.length))
            }
            idx = found + old.length
        }
        return Value.Str(text)
    }

    private fun evalTextFormat(value: Value, fmt: String): Value {
        val num = (value as? Value.Num)?.d ?: value.asString().toDoubleOrNull()
        if (num == null) return Value.Str(value.asString())
        val lower = fmt.lowercase()
        return Value.Str(
            when {
                lower == "0" -> String.format(Locale.ROOT, "%.0f", num)
                lower == "0.00" -> String.format(Locale.ROOT, "%.2f", num)
                lower == "#,##0" -> String.format(Locale.ROOT, "%,.0f", num)
                lower == "#,##0.00" -> String.format(Locale.ROOT, "%,.2f", num)
                lower == "0%" -> String.format(Locale.ROOT, "%.0f%%", num * 100.0)
                lower == "0.00%" -> String.format(Locale.ROOT, "%.2f%%", num * 100.0)
                lower == "yyyy-mm-dd" -> serialToDate(num).toString()
                lower == "dd/mm/yyyy" -> {
                    val d = serialToDate(num)
                    String.format(Locale.ROOT, "%02d/%02d/%04d", d.dayOfMonth, d.monthValue, d.year)
                }
                else -> formatNumber(num)
            },
        )
    }

    private fun evalDateDif(start: LocalDate, end: LocalDate, unit: String): Value {
        if (end.isBefore(start)) throw FormulaException("#NUM!")
        val res = when (unit.uppercase()) {
            "D" -> ChronoUnit.DAYS.between(start, end)
            "M" -> ChronoUnit.MONTHS.between(start, end)
            "Y" -> ChronoUnit.YEARS.between(start, end)
            else -> throw FormulaException("#NUM!")
        }
        return Value.Num(res.toDouble())
    }

    private fun evalNetworkDays(args: List<Value>): Value {
        val start = serialToDate(reqNum(args, 0))
        val end = serialToDate(reqNum(args, 1))
        val holidays = flattenNumbers(args.drop(2)).map { serialToDate(it) }.toSet()
        val step = if (end.isBefore(start)) -1L else 1L
        var cur = start
        var count = 0
        while (true) {
            val dow = cur.dayOfWeek
            if (dow != DayOfWeek.SATURDAY && dow != DayOfWeek.SUNDAY && cur !in holidays) {
                count += step.toInt()
            }
            if (cur == end) break
            cur = cur.plusDays(step)
        }
        return Value.Num(count.toDouble())
    }

    // Finance formulas (Excel conventions)
    private fun calcPmt(rate: Double, nper: Double, pv: Double, fv: Double, type: Int): Double {
        if (nper == 0.0) throw FormulaException("#NUM!")
        if (rate == 0.0) return -(pv + fv) / nper
        val pvif = (1.0 + rate).pow(nper)
        val pmt = rate / (pvif - 1.0) * -(pv * pvif + fv)
        return if (type == 1) pmt / (1.0 + rate) else pmt
    }

    private fun calcFv(rate: Double, nper: Double, pmt: Double, pv: Double, type: Int): Double {
        if (rate == 0.0) return -(pv + pmt * nper)
        val pvif = (1.0 + rate).pow(nper)
        val factor = (pvif - 1.0) / rate * (if (type == 1) 1.0 + rate else 1.0)
        return -(pv * pvif + pmt * factor)
    }

    private fun calcPv(rate: Double, nper: Double, pmt: Double, fv: Double, type: Int): Double {
        if (rate == 0.0) return -(fv + pmt * nper)
        val pvif = (1.0 + rate).pow(nper)
        val factor = (pvif - 1.0) / rate * (if (type == 1) 1.0 + rate else 1.0)
        return -(fv + pmt * factor) / pvif
    }

    private fun calcIpmt(rate: Double, per: Double, nper: Double, pv: Double, fv: Double, type: Int): Double {
        if (per < 1.0 || per > nper) throw FormulaException("#NUM!")
        if (type == 1 && per == 1.0) return 0.0
        val pmt = calcPmt(rate, nper, pv, fv, type)
        val fvBefore = calcFv(rate, if (type == 1) per - 2.0 else per - 1.0, pmt, pv, type)
        return fvBefore * rate
    }

    private fun calcNper(rate: Double, pmt: Double, pv: Double, fv: Double, type: Int): Double {
        if (rate == 0.0) {
            if (pmt == 0.0) throw FormulaException("#DIV/0!")
            return -(pv + fv) / pmt
        }
        val adjPmt = pmt * (if (type == 1) 1.0 + rate else 1.0)
        val num = adjPmt - fv * rate
        val den = adjPmt + pv * rate
        if (num <= 0.0 || den <= 0.0 || num / den <= 0.0) throw FormulaException("#NUM!")
        return ln(num / den) / ln(1.0 + rate)
    }

    private fun calcRate(nper: Double, pmt: Double, pv: Double, fv: Double, type: Int, guess: Double): Double {
        var r = guess
        for (iter in 0 until 60) {
            if (r <= -1.0) r = -0.99
            val f = calcFv(r, nper, pmt, pv, type) - fv * 0.0 // calcFv already includes fv
            if (abs(f) < 1e-7) return r
            val eps = 1e-6
            val f1 = calcFv(r + eps, nper, pmt, pv, type)
            val deriv = (f1 - f) / eps
            if (abs(deriv) < 1e-12) break
            r -= f / deriv
        }
        return r
    }

    private fun calcIrr(flows: List<Double>, guess: Double): Double {
        if (flows.size < 2) throw FormulaException("#NUM!")
        fun npvAt(r: Double): Double = flows.indices.sumOf { t -> flows[t] / (1.0 + r).pow(t) }
        fun dNpvAt(r: Double): Double = flows.indices.sumOf { t -> if (t == 0) 0.0 else -t * flows[t] / (1.0 + r).pow(t + 1) }

        var r = guess
        for (i in 0 until 60) {
            if (r <= -0.999) break
            val y = npvAt(r)
            if (abs(y) < 1e-7) return r
            val dy = dNpvAt(r)
            if (abs(dy) < 1e-12) break
            val next = r - y / dy
            if (abs(next - r) < 1e-9) return next
            r = next
        }
        // Bisection fallback on [-0.99, 10.0]
        var lo = -0.99
        var hi = 10.0
        var fLo = npvAt(lo)
        val fHi = npvAt(hi)
        if (fLo * fHi > 0) throw FormulaException("#NUM!")
        repeat(80) {
            val mid = (lo + hi) * 0.5
            val fMid = npvAt(mid)
            if (abs(fMid) < 1e-8) return mid
            if (fLo * fMid <= 0) hi = mid else {
                lo = mid
                fLo = fMid
            }
        }
        return (lo + hi) * 0.5
    }

    internal fun matchesCriteria(value: Value, criteria: String): Boolean {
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
            val matches = wildcardMatch(value.asString(), targetStr)
            return when (op) {
                "=" -> matches
                "<>", "!=" -> !matches
                else -> false
            }
        }
        return wildcardMatch(value.asString(), c)
    }

    private fun wildcardMatch(text: String, pattern: String): Boolean {
        if ('*' !in pattern && '?' !in pattern) return text.equals(pattern, ignoreCase = true)
        val regex = buildString {
            append('^')
            for (ch in pattern) {
                when (ch) {
                    '*' -> append(".*")
                    '?' -> append('.')
                    else -> append(Regex.escape(ch.toString()))
                }
            }
            append('$')
        }
        return Regex(regex, RegexOption.IGNORE_CASE).matches(text)
    }

    internal fun compareValues(a: Value, b: Value): Int {
        val an = (a as? Value.Num)?.d ?: a.asString().toDoubleOrNull()
        val bn = (b as? Value.Num)?.d ?: b.asString().toDoubleOrNull()
        return if (an != null && bn != null) an.compareTo(bn) else a.asString().compareTo(b.asString(), ignoreCase = true)
    }
}
