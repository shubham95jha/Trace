package app.trace.ai.chat

import app.trace.ai.ask.PromptTokens
import app.trace.ai.ask.QuestionLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class GeneralChatTest {
    private val today = LocalDate.of(2026, 12, 22)

    @Test
    fun `every answer carries the same label`() {
        assertEquals("From Gemma's general knowledge: no internet, may be wrong or out of date.", GeneralChat.LABEL)
    }

    @Test
    fun `earlier turns go in, oldest first, with the new question last`() {
        val history = listOf(ChatTurn("Capital of France?", "Paris."), ChatTurn("And its population?", "About 2 million."))
        val p = GeneralChat.prompt("What river runs through it?", history, today)
        assertEquals(2, p.kept)
        val user = p.user
        assertTrue(user.indexOf("Capital of France?") < user.indexOf("And its population?"))
        assertTrue(user.indexOf("About 2 million.") < user.indexOf("What river runs through it?"))
        assertTrue(user.endsWith("Answer in English."))
        assertTrue(p.system.contains("Tuesday, 22 December 2026"))
    }

    @Test
    fun `a first question has no history block`() {
        val p = GeneralChat.prompt("Photosynthesis kya hai?", emptyList(), today)
        assertFalse(p.user.contains("Earlier in this chat"))
        assertTrue(p.user.endsWith(GeneralChat.languageLine(QuestionLanguage.HINGLISH)))
    }

    @Test
    fun `the oldest turns are dropped until the prompt fits 4096 tokens`() {
        val long = (1..60).joinToString(" ") { "Sentence number $it about the history of the Mughal empire and its rulers." }
        val history = (1..8).map { ChatTurn("Question $it about Mughals?", long) }
        val p = GeneralChat.prompt("Who built the Taj Mahal?", history, today)
        assertTrue(p.kept in 1 until 8)
        assertTrue(PromptTokens.fits(p.system, p.user, p.maxAnswerTokens))
        assertTrue("the newest turn stays", p.user.contains("Question 8 about Mughals?"))
        assertFalse("the oldest turn goes", p.user.contains("Question 1 about Mughals?"))
    }

    @Test
    fun `a long earlier answer is shortened, not dropped whole`() {
        val p = GeneralChat.prompt("Why?", listOf(ChatTurn("Tell me about rivers", "word ".repeat(1000))), today)
        assertEquals(1, p.kept)
        assertTrue(p.user.length < 2200)
    }

    @Test
    fun `questions about the user's own notes get the hint`() {
        val people = listOf("Papa", "Vivek Bhaiya")
        for (q in listOf(
            "What did I write about the tent?", "Where is my passport?", "Mera train ticket kab ka hai?",
            "maine kya likha tha kal", "मेरा फ़ोन कहाँ है?", "What did Papa say about the mandap?",
            "notes mein kya hai", "Did I pay the electricity bill?", "Find it in my notes",
        )) assertTrue(q, NotesHint.looksLikeNotes(q, people))
    }

    @Test
    fun `general questions get no hint`() {
        for (q in listOf(
            "What is the capital of France?", "Photosynthesis kya hai?", "How do I boil an egg?",
            "Explain how vaccines work", "Diwali kab manate hain?", "What are musical notes?", "Tell me about Mumbai",
        )) assertFalse(q, NotesHint.looksLikeNotes(q, listOf("Papa")))
    }
}
