package org.leafoffice.feature.workspace.sheet

data class FnInfo(
    val name: String,
    val args: List<String>,
    val summary: String,
    val category: String,
)

internal val formulaCatalog: List<FnInfo> = listOf(
    // Math
    FnInfo("SUM", listOf("number1", "[number2]"), "Adds all numbers in a range", "Math"),
    FnInfo("SUMPRODUCT", listOf("array1", "[array2]"), "Multiplies corresponding elements and sums them", "Math"),
    FnInfo("PRODUCT", listOf("number1", "[number2]"), "Multiplies all numbers in a range", "Math"),
    FnInfo("ABS", listOf("number"), "Returns the absolute value of a number", "Math"),
    FnInfo("SQRT", listOf("number"), "Returns the positive square root", "Math"),
    FnInfo("POWER", listOf("number", "power"), "Raises a number to a power", "Math"),
    FnInfo("POW", listOf("number", "power"), "Raises a number to a power", "Math"),
    FnInfo("MOD", listOf("number", "divisor"), "Returns the remainder after division", "Math"),
    FnInfo("INT", listOf("number"), "Rounds a number down to the nearest integer", "Math"),
    FnInfo("ROUND", listOf("number", "[digits]"), "Rounds a number to a specified number of digits", "Math"),
    FnInfo("ROUNDUP", listOf("number", "[digits]"), "Rounds a number away from zero", "Math"),
    FnInfo("ROUNDDOWN", listOf("number", "[digits]"), "Rounds a number toward zero", "Math"),
    FnInfo("CEILING", listOf("number", "[significance]"), "Rounds a number up to the nearest multiple", "Math"),
    FnInfo("FLOOR", listOf("number", "[significance]"), "Rounds a number down to the nearest multiple", "Math"),
    FnInfo("TRUNC", listOf("number", "[digits]"), "Truncates a number to an integer or digits", "Math"),
    FnInfo("SIGN", listOf("number"), "Returns the sign of a number (-1, 0, or 1)", "Math"),
    FnInfo("EXP", listOf("number"), "Returns e raised to the power of number", "Math"),
    FnInfo("LN", listOf("number"), "Returns the natural logarithm of a number", "Math"),
    FnInfo("LOG", listOf("number", "[base]"), "Returns the logarithm of a number to a base", "Math"),
    FnInfo("LOG10", listOf("number"), "Returns the base-10 logarithm of a number", "Math"),
    FnInfo("RAND", emptyList(), "Returns a random number between 0 and 1", "Math"),
    FnInfo("RANDBETWEEN", listOf("bottom", "top"), "Returns a random integer between two bounds", "Math"),
    FnInfo("PI", emptyList(), "Returns the mathematical constant pi", "Math"),

    // Statistics
    FnInfo("AVERAGE", listOf("number1", "[number2]"), "Returns the arithmetic mean of numbers", "Statistics"),
    FnInfo("AVG", listOf("number1", "[number2]"), "Alias for AVERAGE", "Statistics"),
    FnInfo("AVERAGEA", listOf("value1", "[value2]"), "Average including booleans and text as 0", "Statistics"),
    FnInfo("MIN", listOf("number1", "[number2]"), "Returns the smallest number", "Statistics"),
    FnInfo("MINA", listOf("value1", "[value2]"), "Smallest value including booleans and text", "Statistics"),
    FnInfo("MAX", listOf("number1", "[number2]"), "Returns the largest number", "Statistics"),
    FnInfo("MAXA", listOf("value1", "[value2]"), "Largest value including booleans and text", "Statistics"),
    FnInfo("COUNT", listOf("value1", "[value2]"), "Counts cells containing numbers", "Statistics"),
    FnInfo("COUNTA", listOf("value1", "[value2]"), "Counts non-empty cells", "Statistics"),
    FnInfo("COUNTBLANK", listOf("range"), "Counts empty cells in a range", "Statistics"),
    FnInfo("MEDIAN", listOf("number1", "[number2]"), "Returns the median of numbers", "Statistics"),
    FnInfo("MODE", listOf("number1", "[number2]"), "Returns the most frequent number", "Statistics"),
    FnInfo("STDEV", listOf("number1", "[number2]"), "Sample standard deviation", "Statistics"),
    FnInfo("STDEV.S", listOf("number1", "[number2]"), "Sample standard deviation", "Statistics"),
    FnInfo("STDEV.P", listOf("number1", "[number2]"), "Population standard deviation", "Statistics"),
    FnInfo("VAR", listOf("number1", "[number2]"), "Sample variance", "Statistics"),
    FnInfo("VAR.S", listOf("number1", "[number2]"), "Sample variance", "Statistics"),
    FnInfo("VAR.P", listOf("number1", "[number2]"), "Population variance", "Statistics"),
    FnInfo("LARGE", listOf("array", "k"), "Returns the k-th largest value", "Statistics"),
    FnInfo("SMALL", listOf("array", "k"), "Returns the k-th smallest value", "Statistics"),
    FnInfo("RANK", listOf("number", "ref", "[order]"), "Returns the rank of a number in a list", "Statistics"),
    FnInfo("RANK.EQ", listOf("number", "ref", "[order]"), "Returns the rank of a number in a list", "Statistics"),
    FnInfo("PERCENTILE", listOf("array", "k"), "Returns the k-th percentile (0..1)", "Statistics"),
    FnInfo("PERCENTILE.INC", listOf("array", "k"), "Returns the k-th percentile inclusive", "Statistics"),
    FnInfo("QUARTILE", listOf("array", "quart"), "Returns the quartile (0..4) of a data set", "Statistics"),
    FnInfo("QUARTILE.INC", listOf("array", "quart"), "Returns the quartile inclusive", "Statistics"),

    // Logic & Conditional
    FnInfo("IF", listOf("condition", "if_true", "[if_false]"), "Returns one value if true and another if false", "Logic"),
    FnInfo("IFS", listOf("cond1", "val1", "..."), "Checks multiple conditions in order", "Logic"),
    FnInfo("IFERROR", listOf("value", "value_if_error"), "Returns fallback if expression errors", "Logic"),
    FnInfo("IFNA", listOf("value", "value_if_na"), "Returns fallback if expression is #N/A", "Logic"),
    FnInfo("SWITCH", listOf("expr", "val1", "res1", "..."), "Matches an expression against a list of values", "Logic"),
    FnInfo("AND", listOf("logical1", "[logical2]"), "TRUE if all arguments are true", "Logic"),
    FnInfo("OR", listOf("logical1", "[logical2]"), "TRUE if any argument is true", "Logic"),
    FnInfo("NOT", listOf("logical"), "Reverses the logic of its argument", "Logic"),
    FnInfo("XOR", listOf("logical1", "[logical2]"), "Exclusive OR of all arguments", "Logic"),
    FnInfo("SUMIF", listOf("range", "criteria", "[sum_range]"), "Sums cells that match a criterion", "Logic"),
    FnInfo("SUMIFS", listOf("sum_range", "range1", "crit1", "..."), "Sums cells matching multiple criteria", "Logic"),
    FnInfo("COUNTIF", listOf("range", "criteria"), "Counts cells that match a criterion", "Logic"),
    FnInfo("COUNTIFS", listOf("range1", "crit1", "..."), "Counts cells matching multiple criteria", "Logic"),
    FnInfo("AVERAGEIF", listOf("range", "criteria", "[avg_range]"), "Averages cells that match a criterion", "Logic"),
    FnInfo("AVERAGEIFS", listOf("avg_range", "range1", "crit1", "..."), "Averages cells matching multiple criteria", "Logic"),
    FnInfo("MAXIFS", listOf("max_range", "range1", "crit1", "..."), "Maximum of cells matching multiple criteria", "Logic"),
    FnInfo("MINIFS", listOf("min_range", "range1", "crit1", "..."), "Minimum of cells matching multiple criteria", "Logic"),

    // Lookup
    FnInfo("VLOOKUP", listOf("lookup_value", "table", "col_index", "[exact]"), "Finds a value in the first column and returns one from the same row", "Lookup"),
    FnInfo("HLOOKUP", listOf("lookup_value", "table", "row_index", "[exact]"), "Finds a value in the top row and returns one from the same column", "Lookup"),
    FnInfo("XLOOKUP", listOf("lookup", "lookup_array", "return_array", "[if_not_found]", "[match_mode]"), "Searches a range and returns the matching item", "Lookup"),
    FnInfo("INDEX", listOf("array", "row_num", "[col_num]"), "Returns the value at a row and column", "Lookup"),
    FnInfo("MATCH", listOf("lookup_value", "lookup_array", "[match_type]"), "Returns the relative position of an item", "Lookup"),
    FnInfo("CHOOSE", listOf("index", "val1", "[val2]"), "Picks a value from a list by 1-based index", "Lookup"),
    FnInfo("ROWS", listOf("array"), "Returns the number of rows in a reference", "Lookup"),
    FnInfo("COLUMNS", listOf("array"), "Returns the number of columns in a reference", "Lookup"),
    FnInfo("ROW", listOf("[reference]"), "Returns the 1-based row number", "Lookup"),
    FnInfo("COLUMN", listOf("[reference]"), "Returns the 1-based column number", "Lookup"),

    // Text
    FnInfo("CONCAT", listOf("text1", "[text2]"), "Joins multiple text strings", "Text"),
    FnInfo("CONCATENATE", listOf("text1", "[text2]"), "Joins multiple text strings", "Text"),
    FnInfo("LEN", listOf("text"), "Returns the number of characters", "Text"),
    FnInfo("UPPER", listOf("text"), "Converts text to uppercase", "Text"),
    FnInfo("LOWER", listOf("text"), "Converts text to lowercase", "Text"),
    FnInfo("TRIM", listOf("text"), "Removes extra spaces from text", "Text"),
    FnInfo("LEFT", listOf("text", "[num_chars]"), "Returns leftmost characters", "Text"),
    FnInfo("RIGHT", listOf("text", "[num_chars]"), "Returns rightmost characters", "Text"),
    FnInfo("MID", listOf("text", "start_num", "num_chars"), "Extracts characters from the middle of text", "Text"),
    FnInfo("FIND", listOf("find_text", "within_text", "[start_num]"), "Case-sensitive substring position (1-based)", "Text"),
    FnInfo("SEARCH", listOf("find_text", "within_text", "[start_num]"), "Case-insensitive substring position (1-based)", "Text"),
    FnInfo("SUBSTITUTE", listOf("text", "old_text", "new_text", "[instance]"), "Replaces occurrences of old text", "Text"),
    FnInfo("REPLACE", listOf("old_text", "start_num", "num_chars", "new_text"), "Replaces part of a text string by position", "Text"),
    FnInfo("REPT", listOf("text", "times"), "Repeats text a given number of times", "Text"),
    FnInfo("TEXT", listOf("value", "format_text"), "Formats a number or date as text", "Text"),
    FnInfo("TEXTJOIN", listOf("delimiter", "ignore_empty", "text1", "..."), "Joins text items with a delimiter", "Text"),
    FnInfo("VALUE", listOf("text"), "Converts a numeric text string to a number", "Text"),
    FnInfo("PROPER", listOf("text"), "Capitalizes the first letter of each word", "Text"),
    FnInfo("EXACT", listOf("text1", "text2"), "Checks if two text strings are identical", "Text"),
    FnInfo("CHAR", listOf("number"), "Returns the character specified by a code number", "Text"),
    FnInfo("CODE", listOf("text"), "Returns the numeric code for the first character", "Text"),

    // Date & Time
    FnInfo("DATE", listOf("year", "month", "day"), "Returns the Excel serial number for a date", "Date"),
    FnInfo("TIME", listOf("hour", "minute", "second"), "Returns the fractional day for a time", "Date"),
    FnInfo("NOW", emptyList(), "Returns the current date and time serial", "Date"),
    FnInfo("TODAY", emptyList(), "Returns today's date serial", "Date"),
    FnInfo("YEAR", listOf("serial_number"), "Returns the year of a date", "Date"),
    FnInfo("MONTH", listOf("serial_number"), "Returns the month (1..12) of a date", "Date"),
    FnInfo("DAY", listOf("serial_number"), "Returns the day of month (1..31)", "Date"),
    FnInfo("HOUR", listOf("serial_number"), "Returns the hour (0..23)", "Date"),
    FnInfo("MINUTE", listOf("serial_number"), "Returns the minute (0..59)", "Date"),
    FnInfo("WEEKDAY", listOf("serial_number", "[return_type]"), "Returns the day of the week", "Date"),
    FnInfo("WEEKNUM", listOf("serial_number", "[return_type]"), "Returns the week number in the year", "Date"),
    FnInfo("EDATE", listOf("start_date", "months"), "Adds months to a date", "Date"),
    FnInfo("EOMONTH", listOf("start_date", "months"), "Last day of the month N months away", "Date"),
    FnInfo("DATEDIF", listOf("start_date", "end_date", "unit"), "Difference between dates in Y, M, or D", "Date"),
    FnInfo("NETWORKDAYS", listOf("start_date", "end_date", "[holidays]"), "Counts whole workdays between two dates", "Date"),
    FnInfo("DAYS", listOf("end_date", "start_date"), "Number of days between two dates", "Date"),

    // Finance
    FnInfo("PMT", listOf("rate", "nper", "pv", "[fv]", "[type]"), "Calculates the payment for a loan", "Finance"),
    FnInfo("IPMT", listOf("rate", "per", "nper", "pv", "[fv]", "[type]"), "Interest payment for a given period", "Finance"),
    FnInfo("PPMT", listOf("rate", "per", "nper", "pv", "[fv]", "[type]"), "Principal payment for a given period", "Finance"),
    FnInfo("FV", listOf("rate", "nper", "pmt", "[pv]", "[type]"), "Future value of an investment", "Finance"),
    FnInfo("PV", listOf("rate", "nper", "pmt", "[fv]", "[type]"), "Present value of an investment", "Finance"),
    FnInfo("NPER", listOf("rate", "pmt", "pv", "[fv]", "[type]"), "Number of periods for an investment", "Finance"),
    FnInfo("RATE", listOf("nper", "pmt", "pv", "[fv]", "[type]", "[guess]"), "Interest rate per period of an annuity", "Finance"),
    FnInfo("NPV", listOf("rate", "value1", "[value2]"), "Net present value of cash flows", "Finance"),
    FnInfo("IRR", listOf("values", "[guess]"), "Internal rate of return for cash flows", "Finance"),

    // Information
    FnInfo("ISBLANK", listOf("value"), "TRUE if the cell is empty", "Information"),
    FnInfo("ISNUMBER", listOf("value"), "TRUE if the value is a number", "Information"),
    FnInfo("ISTEXT", listOf("value"), "TRUE if the value is text", "Information"),
    FnInfo("ISERROR", listOf("value"), "TRUE if the value is any error", "Information"),
    FnInfo("ISNA", listOf("value"), "TRUE if the value is #N/A", "Information"),
)

private val catalogByName: Map<String, FnInfo> = formulaCatalog.associateBy { it.name.uppercase() }

internal fun findFn(name: String): FnInfo? = catalogByName[name.uppercase()]

internal fun matchFunctions(prefix: String, limit: Int = 6): List<FnInfo> {
    val clean = prefix.trim().uppercase()
    if (clean.isEmpty()) return formulaCatalog.take(limit)
    val starts = formulaCatalog.filter { it.name.startsWith(clean) }
    val contains = formulaCatalog.filter { !it.name.startsWith(clean) && it.name.contains(clean) }
    return (starts + contains).take(limit)
}
