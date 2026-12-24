package org.leafoffice.feature.workspace.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptTextTest {

    /** Four characters a token, like English in the real estimate. */
    private val count: TokenCounter = { (it.length + 3) / 4 }

    private val longText = (1..200).joinToString("\n") { n ->
        "Paragraph $n talks about ordinary matters of the agreement between both parties, at some length." +
            if (n == 150) " The security deposit is 50000." else ""
    }

    @Test
    fun removesThinkingHoweverItIsMarked() {
        assertEquals("Rent is due monthly.", cleanModelOutput("<think>\nLet me see {\"a\":1}\n</think>\nRent is due monthly."))
        assertEquals("Answer", cleanModelOutput("I should check.</think>Answer"))
        assertEquals("", cleanModelOutput("<think>still going"))
        assertEquals("Plain answer", cleanModelOutput(" Plain answer "))
    }

    @Test
    fun fitsTextWithoutOverflowOrSplitCharacters() {
        assertEquals("short", fitText("short", 10, count))
        assertEquals("", fitText("anything", 0, count))
        val cut = fitText(longText, 100, count)
        assertTrue(count(cut) <= 100 && count(cut) > 80)
        assertTrue(longText.startsWith(cut))
        assertFalse(fitText("😀".repeat(50), 7, count).last().isHighSurrogate())
    }

    @Test
    fun promptAndAnswerStayInsideTheContext() {
        val fixed = "x".repeat(400)
        assertEquals(2048 - 512 - 48 - 100, documentTokens(2048, fixed, count))
        assertEquals(0, documentTokens(512, fixed, count))
    }

    @Test
    fun longDocumentsKeepWhatTheRequestNeeds() {
        val whole = fitDocument("small", 100, "anything", count)
        assertEquals(FittedText("small", true), whole)

        val question = fitDocument(longText, 1000, "How much is the security deposit?", count)
        assertFalse(question.complete)
        assertTrue(count(question.text) <= 1000)
        assertTrue("security deposit is 50000" in question.text)

        val summary = fitDocument(longText, 1000, "Summarise this document briefly.", count)
        assertTrue(count(summary.text) <= 1000)
        assertTrue("Paragraph 1 " in summary.text)
        assertTrue("Paragraph 200 " in summary.text)
        assertTrue((90..110).any { "Paragraph $it " in summary.text })

        val edit = fitDocument(longText, 1000, "xyzzy", count)
        assertTrue(edit.text.startsWith("Paragraph 1 "))
    }

    @Test
    fun oneEndlessLineIsStillSplit() {
        val line = "word ".repeat(20_000)
        val fitted = fitDocument(line, 1000, "Summarise", count)
        assertTrue(count(fitted.text) in 500..1000)
    }

    @Test
    fun tellsSummariesFromQuestions() {
        for (q in listOf(
            "Give a concise summary of the whole document.", "List the key points and numbers from this document.",
            "Summarise this document briefly.", "What is this about?", "tldr",
        )) assertTrue(q, isWholeDocumentRequest(q))
        for (q in listOf("Summarise the payment terms", "What is the total?", "List the numbers", "Who signs this document?")) {
            assertFalse(q, isWholeDocumentRequest(q))
        }
    }

    @Test
    fun findsTheRequestedPage() {
        assertEquals(4, wholePageRequest("Summarise page 5.", 0, 10))
        assertEquals(2, wholePageRequest("Explain this page", 2, 10))
        assertNull(wholePageRequest("Summarise page 50.", 0, 10))
        assertNull(wholePageRequest("What is the total on page 5?", 0, 10))
        assertNull(wholePageRequest("Summarise this document", 0, 10))
    }
}
