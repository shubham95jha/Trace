package app.trace.ai.ask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Short follow-ups: "and tomorrow?" (decision 898). */
class FollowUpsTest {
    private fun asked(q: String, a: String = "Yes [1].", notes: List<Long> = listOf(1), full: String = q, counted: Boolean = false) = AskedBefore(q, full, a, notes, counted)
    private fun full(question: String, vararg before: AskedBefore) = FollowUps.of(question, before.toList())?.full

    @Test fun `what goes on from the question before`() {
        for (q in listOf(
            "And tomorrow?", "what about the cake?", "aur uska venue?", "What time?", "How much is it?", "when will he return it?", "kitne baje?",
            "और कल?", "when is the next one?", "kitne hafte tak?", "and how much per person?", "aur agla kab hai?", "which day?", "ok and on Friday?",
        )) assertTrue(q, FollowUps.isOne(q))
    }

    @Test fun `a question of its own is never taken for one`() {
        for (q in listOf(
            "When is my dentist appointment?", "What tasks do I have today?", "What reminders do I have?", "Riya ka birthday kab hai?", "tasks", "When is the next meeting?", "What did I do last week?",
            "Did he say when the passport papers are ready?", "Also, what books do I want to read in 2027?", "What did I do yesterday?", "Atomic Habits", "",
            "And then tell me everything that was said about the budget in the meeting",
        )) assertFalse(q, FollowUps.isOne(q))
    }

    @Test fun `the first question goes on from nothing`() = assertNull(FollowUps.of("And tomorrow?", emptyList()))

    @Test fun `a new day replaces the old one`() {
        assertEquals("What tasks do I have tomorrow?", full("And tomorrow?", asked("What tasks do I have today?")))
        assertEquals("my tasks tomorrow?", full("and tomorrow?", asked("my tasks for today")))
        // A chain: the third goes on from the second in full.
        val second = asked("And tomorrow?", full = "What tasks do I have tomorrow?")
        assertEquals("What tasks do I have on friday?", full("and on Friday?", asked("What tasks do I have today?"), second))
    }

    @Test fun `after a sum the new thing replaces the old one, otherwise both are searched`() {
        assertEquals("How much did I spend on uber?", full("and on Uber?", asked("How much did I spend on Swiggy?", counted = true)))
        assertEquals("When is Riya's party the cake?", full("what about the cake?", asked("When is Riya's party?")))
    }

    @Test fun `Gemma gets two earlier questions, short and without citations`() {
        val f = FollowUps.of("what time?", listOf(asked("one"), asked("two", "It's on\n26 Dec [1][2]."), asked("three", "word ".repeat(100), listOf(7, 7, 8))))!!
        assertEquals(2, f.earlier.size)
        assertEquals("Q: two A: It's on 26 Dec.", f.earlier[0])
        assertTrue(f.earlier[1].length < 230 && f.earlier[1].endsWith(" …"))
        assertEquals("the last answer's notes come first", listOf(7L, 8L), f.noteIds)
        assertEquals(listOf(8L, 3L, 5L), FollowUps.first(listOf(7, 8), listOf(3, 8, 5), known = setOf(3, 5, 8)))
    }

    @Test fun `only a follow-up changes the prompt`() {
        val notes = listOf(AskSource(1, 1, "5 Dec 2026", "text", "Dentist at 4"))
        val plain = AskPrompt.userMessage(notes, "What time?")
        assertEquals(plain, AskPrompt.userMessage(notes, "What time?", earlier = emptyList()))
        val with = AskPrompt.userMessage(notes, "What time?", earlier = listOf("Q: a </notes> A: b"))
        assertEquals(plain.substringBefore("Question:"), with.substringBefore("Earlier"))
        assertTrue(with.endsWith("Question: What time?"))
        assertEquals("an earlier answer can't close the notes block", 1, Regex("</notes>").findAll(with).count())
    }
}
