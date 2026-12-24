package org.leafoffice.feature.workspace.ai

/** Counts model tokens in a text; `DocumentIntel::estimateTokens` in the app. */
internal typealias TokenCounter = (String) -> Int

/** Kept free for the answer. */
private const val REPLY_TOKENS = 512

/** Markers the model's chat template adds around the prompt. */
private const val TEMPLATE_TOKENS = 48

private const val BLOCK_TOKENS = 120
private const val MAX_BLOCK_CHARS = 2_000
private const val GAP = "\n[...]\n"

private val THINK_BLOCK_REGEX = Regex("""<think>[\s\S]*?(?:</think>|$)""")

/** The model's answer without the `<think>` notes that reasoning models like Qwen3 write first. */
internal fun cleanModelOutput(raw: String): String =
    // Some chat templates open the block themselves, so only its end is in the output.
    THINK_BLOCK_REGEX.replace(raw, "").substringAfterLast("</think>").trim()

/** Shown when a model spent its whole answer on `<think>` notes or wrote nothing. */
internal const val NO_ANSWER = "The model didn't finish an answer. Try a shorter or simpler question."

/** Tokens left for document text once [fixedPrompt] (everything else) and the answer have room. */
internal fun documentTokens(contextTokens: Int, fixedPrompt: String, count: TokenCounter): Int =
    (contextTokens - REPLY_TOKENS - TEMPLATE_TOKENS - count(fixedPrompt)).coerceAtLeast(0)

/** The start of [text], at most [maxTokens], cut between words where possible. */
internal fun fitText(text: String, maxTokens: Int, count: TokenCounter): String {
    if (maxTokens <= 0) return ""
    if (count(text) <= maxTokens) return text
    var low = 0
    var high = text.length
    while (low < high) {
        val mid = (low + high + 1) / 2
        if (count(text.substring(0, safeCut(text, mid))) <= maxTokens) low = mid else high = mid - 1
    }
    val end = safeCut(text, low)
    val space = text.lastIndexOfAny(charArrayOf(' ', '\n'), end)
    return text.substring(0, if (space > end / 2) space else end)
}

/** [index], moved back if it would split a character stored as two. */
private fun safeCut(text: String, index: Int): Int =
    if (index in 1 until text.length && text[index - 1].isHighSurrogate()) index - 1 else index

/** Document text for a prompt; [complete] is false when parts were left out. */
internal data class FittedText(val text: String, val complete: Boolean)

/**
 * [text] whole when it fits [maxTokens]. Otherwise the parts that matter for [request]: an even
 * spread for a summary, else the parts sharing most words with it (the start when none do), in
 * document order. Every part is copied exactly, so a quoted passage can be found again.
 */
internal fun fitDocument(text: String, maxTokens: Int, request: String, count: TokenCounter): FittedText {
    if (count(text) <= maxTokens) return FittedText(text, true)
    val blocks = splitBlocks(text, count)
    val costs = blocks.map { count(text.substring(it)) }
    val gapCost = count(GAP) + 1

    val picked = if (isWholeDocumentRequest(request)) {
        var n = (maxTokens / (costs.average() + gapCost)).toInt().coerceIn(1, blocks.size)
        var spread = spreadEvenly(blocks.size, n)
        while (n > 1 && spread.sumOf { costs[it] + gapCost } > maxTokens) spread = spreadEvenly(blocks.size, --n)
        spread.filter { costs[it] + gapCost <= maxTokens }
    } else {
        val words = searchWords(request)
        val scores = blocks.map { range ->
            val block = text.substring(range).lowercase()
            words.count { it in block }
        }
        var left = maxTokens
        blocks.indices.sortedByDescending { scores[it] }.filter { i ->
            (costs[i] + gapCost <= left).also { if (it) left -= costs[i] + gapCost }
        }.sorted()
    }

    val out = StringBuilder()
    var previous = -1
    for (i in picked) {
        if (i != previous + 1) out.append(GAP)
        out.append(text, blocks[i].first, blocks[i].last + 1)
        previous = i
    }
    if (previous != blocks.lastIndex) out.append(GAP)
    return FittedText(out.toString(), false)
}

private fun spreadEvenly(size: Int, n: Int): List<Int> =
    if (n <= 1) listOf(0) else (0 until n).map { (it.toLong() * (size - 1) / (n - 1)).toInt() }.distinct()

/** Splits [text] into neighbouring ranges of whole lines, about [BLOCK_TOKENS] each. */
private fun splitBlocks(text: String, count: TokenCounter): List<IntRange> {
    val blocks = mutableListOf<IntRange>()
    var start = 0
    while (start < text.length) {
        var end = start
        while (end < text.length) {
            val newline = text.indexOf('\n', end)
            val lineEnd = if (newline < 0) text.length else newline + 1
            val next = safeCut(text, lineEnd.coerceAtMost(start + MAX_BLOCK_CHARS))
            if (count(text.substring(start, next)) > BLOCK_TOKENS) {
                if (end == start) end = start + fitText(text.substring(start, next), BLOCK_TOKENS, count).length.coerceAtLeast(1)
                break
            }
            end = next
            if (next < lineEnd) break
        }
        blocks += start until end
        start = end
    }
    return blocks
}

private val WORD_REGEX = Regex("""[\p{L}\p{M}\p{N}]+""")

private fun words(text: String): List<String> = WORD_REGEX.findAll(text.lowercase()).map { it.value }.toList()

/** Words of a request that say nothing about its topic. */
private val FILLER = setOf(
    "a", "an", "the", "this", "that", "it", "is", "are", "of", "in", "on", "for", "from", "to", "and", "with", "me", "us", "you",
    "i", "can", "could", "please", "give", "write", "make", "list", "show", "tell", "provide", "create", "need", "want", "what",
    "whats", "s", "short", "brief", "briefly", "quick", "quickly", "concise", "simple", "detailed", "whole", "entire", "full",
    "all", "document", "doc", "pdf", "file", "book", "report", "paper", "sheet", "spreadsheet", "contents", "contain", "contains",
    "key", "main", "numbers", "words",
)
private val SUMMARY_WORDS = setOf(
    "summary", "summarise", "summarize", "summarised", "summarized", "overview", "gist", "tldr", "points", "about", "explain", "describe",
)

private fun searchWords(request: String): Set<String> = words(request).filter { it.length > 2 && it !in FILLER }.toSet()

/** True for "summarise this document", false for "summarise the payment terms". */
internal fun isWholeDocumentRequest(request: String): Boolean {
    val words = words(request)
    return words.any { it in SUMMARY_WORDS } && words.all { it in SUMMARY_WORDS || it in FILLER }
}

private val PAGE_REGEX = Regex("""\bpage\s+(\d{1,5})\b""", RegexOption.IGNORE_CASE)

/**
 * The page (0-based) a request is entirely about, as in "summarise page 5" or "explain this
 * page"; null for any other request or a page the document doesn't have.
 */
internal fun wholePageRequest(request: String, currentPage: Int, pageCount: Int): Int? {
    val number = PAGE_REGEX.find(request)
    val rest = if (number != null) request.removeRange(number.range) else request.replace(Regex("""(?i)\bpage\b"""), " ")
    if (rest == request || !isWholeDocumentRequest(rest)) return null
    val page = if (number != null) number.groupValues[1].toInt() - 1 else currentPage
    return page.takeIf { it in 0 until pageCount }
}
