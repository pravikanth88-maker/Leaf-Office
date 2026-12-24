package org.leafoffice.feature.workspace.ai

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.leafoffice.core.ai.ToolChat
import org.leafoffice.core.ai.ToolReply
import org.leafoffice.core.ai.ToolRequest
import org.leafoffice.core.ai.ToolResult

class ToolLoopTest {

    private val count: TokenCounter = { (it.length + 3) / 4 }

    /** Plays back [replies]; the last one repeats. */
    private class Script(private vararg val replies: ToolReply) : ToolChat {
        val received = mutableListOf<List<ToolResult>>()
        private var turn = 0
        override var usedTokens = 0

        private fun next(onText: (String) -> Unit): ToolReply =
            replies[turn.coerceAtMost(replies.lastIndex)].also {
                turn++
                if (it.text.isNotEmpty()) onText(it.text)
            }

        override suspend fun ask(message: String, onText: (String) -> Unit) = next(onText)

        override suspend fun respond(results: List<ToolResult>, onText: (String) -> Unit): ToolReply {
            received += results
            return next(onText)
        }
    }

    private class Tools(private val result: String = "[S1] Page 2\nRent is 500.") : DocumentTools {
        val ran = mutableListOf<Pair<ToolRequest, Int>>()
        override val specs = emptyList<org.leafoffice.core.ai.ToolSpec>()
        override suspend fun run(request: ToolRequest, maxTokens: Int): String {
            ran += request to maxTokens
            return result
        }
        override fun describe(request: ToolRequest) = "Running ${request.name}"
    }

    private fun search(q: String) = ToolRequest("search", mapOf("query" to q))
    private fun wants(vararg requests: ToolRequest, text: String = "") = ToolReply(text, requests.toList())
    private fun answers(text: String) = ToolReply(text, emptyList())

    private fun run(
        chat: ToolChat,
        tools: DocumentTools,
        steps: MutableList<String> = mutableListOf(),
        texts: MutableList<String> = mutableListOf(),
        now: () -> Long = { 0 },
    ) = runBlocking {
        answerWithTools(chat, tools, "instructions", "question", 8192, count, { steps += it }, { texts += it }, now)
    }

    @Test
    fun looksThingsUpThenAnswers() {
        val chat = Script(wants(search("rent"), text = "Let me look."), answers("<think>ok</think>Rent is 500 [S1]."))
        val steps = mutableListOf<String>()
        val texts = mutableListOf<String>()
        val tools = Tools()
        assertEquals("Rent is 500 [S1].", run(chat, tools, steps, texts))
        assertEquals(listOf(ToolResult("search", "[S1] Page 2\nRent is 500.")), chat.received.single())
        assertEquals(listOf("Running search", "Thinking…"), steps)
        // The remark before the lookup disappears again.
        assertEquals(listOf("Let me look.", "", "Rent is 500 [S1]."), texts)
    }

    @Test
    fun anAnswerWithoutLookingIsNotUsed() {
        assertNull(run(Script(answers("Rent is probably 700.")), Tools()))
    }

    @Test
    fun brokenOrEmptyAnswersAreNotUsed() {
        assertNull(run(Script(wants(search("a")), answers("<|tool_call>call:search")), Tools()))
        assertNull(run(Script(wants(search("a")), answers("<think>hm")), Tools()))
    }

    @Test
    fun repeatsAreNotRunAgainAndTheLoopEnds() {
        val chat = Script(wants(search("rent")))
        val tools = Tools()
        assertNull(run(chat, tools))
        assertEquals(1, tools.ran.size)
        assertEquals(5, chat.received.size)
        assertTrue("already ran" in chat.received[1].single().text)
        assertTrue("Answer now" in chat.received.last().single().text)
    }

    @Test
    fun everyRequestGetsAReplyButOnlyThreeRun() {
        val chat = Script(wants(search("a"), search("b"), search("c"), search("d")), answers("Done"))
        val tools = Tools()
        assertEquals("Done", run(chat, tools))
        assertEquals(3, tools.ran.size)
        assertEquals(4, chat.received.single().size)
    }

    @Test
    fun stopsLookingWhenTimeIsUp() {
        var clock = 0L
        val chat = Script(wants(search("a")), wants(search("b")), answers("Partly known"))
        val tools = Tools()
        assertEquals("Partly known", run(chat, tools, now = { clock.also { clock += 40_000 } }))
        assertEquals(1, tools.ran.size)
    }

    @Test
    fun resultsNeverOverfillTheContext() {
        val chat = Script(wants(search("a")), wants(search("b")), wants(search("c")), wants(search("d")), answers("Done"))
        val tools = Tools("word ".repeat(20_000))
        assertEquals("Done", run(chat, tools))
        val total = chat.received.flatten().sumOf { count(it.text) }
        assertTrue("$total", total <= 8192 - 512)
        for ((_, room) in tools.ran) assertTrue(room >= 100)
    }

    @Test
    fun trustsTheModelsOwnCountWhenHigher() {
        val chat = Script(wants(search("a")), answers("Done")).apply { usedTokens = 7_600 }
        val tools = Tools()
        assertEquals("Done", run(chat, tools))
        assertTrue(tools.ran.isEmpty())
    }
}
