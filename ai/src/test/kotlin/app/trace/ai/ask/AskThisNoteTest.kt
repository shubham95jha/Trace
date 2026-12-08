package app.trace.ai.ask

import app.trace.ai.ChunkHit
import app.trace.ai.Chunker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Ask this note" (decision 236): AskRetrieval.selectInNote. */
class AskThisNoteTest {

    private val date: (Long) -> String = { "day $it" }

    @Test fun `a short note is given whole, as source 1, even when nothing matches the question`() {
        val note = RetrievalNote(7, "Meeting with Vivek sir on Monday at 11 - bring the Q4 report", 300, "text")
        val s = AskRetrieval.selectInNote(note, scored = emptyList(), keywords = listOf("capital", "australia"), formatDate = date)!!
        assertEquals(1, s.number)
        assertEquals(7L, s.noteId)
        assertEquals(note.text, s.text)
        assertEquals(listOf(note.text.indices), s.ranges)
        assertEquals("day 300", s.date)
    }

    @Test fun `a short conversation is given whole with its summary`() {
        val note = RetrievalNote(8, "(00:01) Me: kal mandi jaana hai", 1, "conversation", summary = "They plan a market trip tomorrow.")
        val s = AskRetrieval.selectInNote(note, emptyList(), emptyList(), date)!!
        assertEquals("${AskRetrieval.OVERVIEW} They plan a market trip tomorrow. — ${AskRetrieval.TRANSCRIPT} ${note.text}", s.text)
    }

    @Test fun `a note with no text and no summary gives nothing`() {
        assertNull(AskRetrieval.selectInNote(RetrievalNote(9, "  ", 1, "screenshot"), emptyList(), emptyList(), date))
    }

    /** ~10,000 words, like the 42-minute conversation. */
    private val longText = (1..1400).joinToString(" ") { "Sentence $it of the long family conversation." }
    private val long = RetrievalNote(12, longText, 500, "conversation", summary = "They talked about the wedding and the shop.")

    @Test fun `a long note gets its summary and fills the budget with its best pieces, in text order`() {
        val chunks = Chunker.chunk(longText)
        // The question is about the END of the conversation: the last chunks score highest.
        val scored = chunks.map { ChunkHit(12, it.ordinal, it.start, it.end, 0.5f + 0.004f * it.ordinal) }
        val s = AskRetrieval.selectInNote(long, scored, emptyList(), date)!!
        val tokens = Chunker.estimateTokens(s.text)
        assertTrue("used $tokens", tokens in 2000..AskRetrieval.NOTE_ONLY_BUDGET)
        assertTrue(s.text.startsWith("${AskRetrieval.OVERVIEW} They talked about the wedding and the shop. — ${AskRetrieval.TRANSCRIPT} "))
        assertTrue("the last chunk is in", s.ranges.any { chunks.last().start in it })
        assertTrue("the first chunk is not", s.ranges.none { 0 in it })
        assertEquals(s.ranges.sortedBy { it.first }, s.ranges)
    }

    @Test fun `without the search model, pieces with the question's words come first, then the start`() {
        val text = (1..1400).joinToString(" ") { if (it == 1000) "Payment to Sharma ji is due." else "Nothing much happened today $it." }
        val note = RetrievalNote(20, text, 1, "voice note")
        val s = AskRetrieval.selectInNote(note, emptyList(), listOf("sharma"), date)!!
        assertTrue(s.text.contains("Payment to Sharma ji is due."))
        assertTrue("the rest of the budget comes from the start", s.ranges.first().first == 0)
        assertTrue(Chunker.estimateTokens(s.text) <= AskRetrieval.NOTE_ONLY_BUDGET)
    }

    /**
     * What Gemma reads for one short conversation, shaped like the 2:49 English friend chat that QA asked
     * "Where should the tent go?" (it never mentions a tent, so "couldn't find" was right; the tent is in
     * another conversation). Everything reaches the model: the whole summary, every line, then the English line.
     */
    @Test fun `Gemma gets a short conversation's whole summary and transcript, then the English line`() {
        val question = "Where should the tent go?"
        val transcript = (0 until 12).joinToString("\n") { i ->
            "[%d:%02d] %s: line %d about the Goa trip and the recording app.".format(i * 14 / 60, i * 14 % 60, if (i % 2 == 0) "Me" else "Speaker 1", i)
        }
        val summary = "- The conversation was about a recording feature.\n- A trip to Goa came up."
        val s = AskRetrieval.selectInNote(RetrievalNote(80, transcript, 1, "conversation", summary), emptyList(), AskRetrieval.keywords(question), date)!!
        val m = AskPrompt.userMessage(listOf(s), question, AnswerStyle.of(question).language)
        assertTrue(m, m.contains("[1] (day 1, conversation) ${AskRetrieval.OVERVIEW} - The conversation was about a recording feature. - A trip to Goa came up. — ${AskRetrieval.TRANSCRIPT} (0:00) Me: line 0 about"))
        for (i in 0 until 12) assertTrue("line $i", m.contains("line $i about"))
        assertTrue(m.endsWith("Question: $question\n\n${QuestionLanguage.ENGLISH.instruction}"))
    }

    @Test fun `the budget fits Gemma's context with a short or a detailed answer`() {
        for (detailed in listOf(false, true)) {
            val answer = AnswerStyle(QuestionLanguage.ENGLISH, detailed).maxAnswerTokens
            val total = SystemPromptSize.SYSTEM_TOKENS_MAX + AskRetrieval.NOTE_ONLY_BUDGET * 5 / 4 + 60 + answer
            assertTrue("detailed=$detailed uses $total", total <= AnswerStyle.CONTEXT_TOKENS)
        }
    }
}
