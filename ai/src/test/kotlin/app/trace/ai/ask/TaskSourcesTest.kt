package app.trace.ai.ask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class TaskSourcesTest {

    private val day = LocalDate.of(2027, 1, 3)
    private val cake = PlannedTask("Buy cake for Asha", day, done = false)
    private val pickUp = PlannedTask("Pick Asha from music class", null, done = false)
    private val tickets = PlannedTask("Book train tickets", LocalDate.of(2026, 12, 13), done = true)
    private val call = PlannedTask("Call Ravi about the hall", LocalDate.of(2026, 12, 27), done = false, remindAt = LocalDate.of(2026, 12, 27).atTime(19, 0))
    private val drill = PlannedTask("Return Kabir's drill", null, done = false)
    private val all = listOf(cake, pickUp, tickets, call, drill)

    private fun match(question: String) = TaskSources.match(question, all)

    @Test fun `finds the task a question is about`() {
        assertEquals(listOf(cake), match("When do I need to buy the cake for Asha?"))
        assertEquals(listOf(tickets), match("Did I book the train tickets?"))
        assertEquals(listOf(drill), match("What do I need to return to Kabir?"))
        assertEquals(listOf(call), match("When will Trace remind me to call Ravi?"))
    }

    @Test fun `one shared word is not enough, unless the question asks for a reminder`() {
        assertEquals(emptyList<PlannedTask>(), match("When is Asha's birthday?"))
        assertEquals(emptyList<PlannedTask>(), match("What is on the carpet?")) // "car" or "cake" inside a word doesn't count
        assertEquals(listOf(call), match("Ravi wala reminder kab hai?"))
        assertEquals(emptyList<PlannedTask>(), match("What are my tasks?"))
    }

    @Test fun `a question about the event itself is left to the notes`() {
        val dentist = PlannedTask("Dentist appointment", null, done = false, remindAt = LocalDate.of(2026, 12, 26).atTime(15, 30))
        assertEquals(emptyList<PlannedTask>(), TaskSources.match("When is my dentist appointment?", listOf(dentist)))
        assertEquals(listOf(dentist), TaskSources.match("When is the reminder for the dentist appointment?", listOf(dentist)))
        assertEquals(listOf(cake), match("Asha ke liye cake kab lena hai?"))
    }

    @Test fun `loose spelling matches when the app gives a key`() {
        val book = PlannedTask("kitaab lautana", null, done = false)
        assertEquals(emptyList<PlannedTask>(), TaskSources.match("kitab kab lautani hai", listOf(book)))
        assertEquals(listOf(book), TaskSources.match("kitab kab lautana hai", listOf(book), loose = { it.replace("aa", "a") }))
    }

    @Test fun `writes tasks and reminders with their day and whether they are done`() {
        assertEquals("Task: Buy cake for Asha, due Sun 3 Jan 2027 (not done);", TaskSources.line(cake))
        assertEquals("Task: Book train tickets, due Sun 13 Dec 2026 (done);", TaskSources.line(tickets))
        assertEquals("Reminder: Call Ravi about the hall, set for Sun 27 Dec 2026 at 7:00 pm (not done);", TaskSources.line(call))
        assertNull(TaskSources.source(3, emptyList()))
        val s = TaskSources.source(3, listOf(cake, drill))!!
        assertEquals(3, s.number)
        assertEquals(TaskSources.SOURCE_ID, s.noteId)
        assertEquals("Task: Buy cake for Asha, due Sun 3 Jan 2027 (not done);\nTask: Return Kabir's drill (not done);", s.text)
    }

    @Test fun `asked whether it is done, the note's answer and the task's state are both shown`() {
        val pay = PlannedTask("Pay electricity bill", LocalDate.of(2026, 12, 23), done = false)
        assertTrue(TaskSources.stateByCode("Did I already pay the electricity bill?", listOf(pay)))
        assertFalse(TaskSources.stateByCode("Did I already pay the electricity bill?", emptyList()))
        assertFalse(TaskSources.stateByCode("When do I need to pay the electricity bill?", listOf(pay)))
        assertFalse(TaskSources.stateByCode("Which bills are still left to pay?", listOf(pay)))
        assertEquals(
            "Yes, it was paid by card [1].\nIn Tasks, “Pay electricity bill” is still open, not ticked (due Wed 23 Dec 2026) [3].",
            TaskSources.withState("Yes, it was paid by card [1]. ", listOf(pay), 3, QuestionLanguage.ENGLISH),
        )
    }

    @Test fun `the task's state alone when the notes have no answer`() {
        assertEquals("In Tasks, “Book train tickets” is ticked as done [2].", TaskSources.withState(AskPrompt.NOT_FOUND, listOf(tickets), 2, QuestionLanguage.ENGLISH))
        assertEquals("Tasks mein “Return Kabir's drill” par abhi tick nahi laga hai [1].", TaskSources.withState("", listOf(drill), 1, QuestionLanguage.HINGLISH))
    }

    @Test fun `Gemma doesn't read the tasks when code adds their state`() {
        val note = AskSource(1, 5, "1 Dec 2026", "text", "paid")
        val both = listOf(note, TaskSources.source(2, listOf(drill))!!)
        assertEquals(listOf(note), TaskSources.forGemma(both, stateByCode = true))
        assertEquals(both, TaskSources.forGemma(both, stateByCode = false))
    }
}
