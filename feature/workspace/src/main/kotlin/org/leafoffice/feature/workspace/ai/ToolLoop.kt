package org.leafoffice.feature.workspace.ai

import org.leafoffice.core.ai.ToolChat
import org.leafoffice.core.ai.ToolRequest
import org.leafoffice.core.ai.ToolResult
import org.leafoffice.core.ai.ToolSpec

/** Tools that read the open document. They never change it. */
internal interface DocumentTools {
    val specs: List<ToolSpec>

    /** Runs [request]; the result takes at most about [maxTokens]. Bad arguments get a text saying so. */
    suspend fun run(request: ToolRequest, maxTokens: Int): String

    /** What [request] does, for the reader: "Reading page 5…". */
    fun describe(request: ToolRequest): String
}

/** Smaller contexts can't hold the tool descriptions and a few results. */
internal const val MIN_TOOL_CONTEXT = 4_096

private const val MAX_ROUNDS = 4
private const val MAX_REQUESTS_PER_ROUND = 3
private const val MAX_MILLIS = 60_000L
private const val MIN_RESULT_TOKENS = 100

private const val ANSWER_NOW = "No more lookups are possible. Answer now from the results above, or say what you could not find."
private const val REPEATED = "You already ran this. Its result is above."

/**
 * Lets the model look things up in the document until it answers: at most [MAX_ROUNDS] rounds and
 * about a minute, never overfilling [contextTokens]. Null when that gave no usable answer: the
 * model looked nothing up, kept asking for tools, or wrote a broken tool call.
 */
internal suspend fun answerWithTools(
    chat: ToolChat,
    tools: DocumentTools,
    instructions: String,
    message: String,
    contextTokens: Int,
    count: TokenCounter,
    onStep: (String) -> Unit,
    onText: (String) -> Unit,
    now: () -> Long = System::currentTimeMillis,
): String? {
    val show = { text: String -> onText(cleanModelOutput(text)) }
    val deadline = now() + MAX_MILLIS
    val seen = mutableSetOf<ToolRequest>()
    var used = count(instructions) + tools.specs.sumOf { count(it.toJson()) } + count(message)
    var rounds = 0
    var reply = chat.ask(message, show)

    while (reply.requests.isNotEmpty()) {
        // One round after the limit tells the model to answer; if it still asks, give up.
        if (rounds > MAX_ROUNDS) return null
        val outOfTurns = rounds == MAX_ROUNDS || now() > deadline
        used += count(reply.text) + reply.requests.sumOf { count(it.toString()) }
        used = maxOf(used, chat.usedTokens)
        onText("")

        val results = reply.requests.mapIndexed { i, request ->
            // Half of what is left, so a later round always has some room too.
            val room = documentTokens(contextTokens - used, "", count) / 2
            val text = when {
                outOfTurns || i >= MAX_REQUESTS_PER_ROUND || room < MIN_RESULT_TOKENS -> ANSWER_NOW
                !seen.add(request) -> REPEATED
                else -> {
                    onStep(tools.describe(request))
                    fitText(tools.run(request, room), room, count)
                }
            }
            used += count(text)
            ToolResult(request.name, text)
        }
        if (outOfTurns) rounds = MAX_ROUNDS
        rounds++
        onStep("Thinking…")
        reply = chat.respond(results, show)
    }

    if (rounds == 0) return null
    return cleanModelOutput(reply.text).takeIf { it.isNotEmpty() && "tool_call" !in it }
}
