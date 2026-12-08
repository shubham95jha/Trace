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

    /** Only one note was read, so "your notes" would be wrong (QA, 9 Dec). The prompt itself is unchanged. */
    @Test fun `couldn't find is shown as "in this note"`() {
        assertEquals(AskPrompt.NOT_FOUND_IN_NOTE, AskPrompt.inOneNote(AskPrompt.NOT_FOUND))
        assertEquals(AskPrompt.NOT_FOUND_IN_NOTE, AskPrompt.inOneNote("I couldn’t find that in your notes.")) // curly apostrophe too
        assertEquals("i couldn't find that in this note", AskPrompt.inOneNote("i couldn't find that in your notes").lowercase())
        // Any other answer is left as it is, citations and all.
        val answer = "The tent goes in front of the house [1]. Your notes are fine."
        assertEquals(answer, AskPrompt.inOneNote(answer))
        assertTrue(AskPrompt.systemInstruction("9 Dec 2026").contains(AskPrompt.NOT_FOUND))
    }

    @Test fun `the budget fits Gemma's context with a short or a detailed answer`() {
        for (detailed in listOf(false, true)) {
            val answer = AnswerStyle(QuestionLanguage.ENGLISH, detailed).maxAnswerTokens
            val total = SystemPromptSize.SYSTEM_TOKENS_MAX + AskRetrieval.NOTE_ONLY_BUDGET * 5 / 4 + 60 + answer
            assertTrue("detailed=$detailed uses $total", total <= AnswerStyle.CONTEXT_TOKENS)
        }
    }
}
