package app.trace.ai.ask

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** "What reminders do I have?" (decision 897). Now is Friday 25 Dec 2026, 10:00. */
class ReminderAnswersTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val now = LocalDateTime.of(2026, 12, 25, 10, 0)
    private val today = now.toLocalDate()
    private fun t(day: Int, hour: Int) = LocalDateTime.of(2026, 12, day, hour, 0)

    private val passport = RetrievalNote(7, "Papers are in the blue folder", 0, "text")
    private val tasks = listOf(
        PlannedTask("Call Karan", null, false, remindAt = t(27, 19)),
        PlannedTask("Water the plants", null, false, remindAt = t(25, 8)),
        PlannedTask("Pay rent", null, true, remindAt = t(28, 9)),
        PlannedTask("Buy milk", today, false),
    )
    private val onNotes = listOf(NoteReminder(7, t(26, 9), "Passport"), NoteReminder(7, t(20, 9), "Passport"))

    private fun ask(q: String, tasks: List<PlannedTask> = this.tasks, reminders: List<NoteReminder> = onNotes, people: List<PersonName> = emptyList()) =
        CodeAnswers.answer(
            q, QuestionFilters.parse(q, today, people), listOf(passport), zone, { "day" }, AnswerStyle.of(q).language,
            today = today, planned = tasks, reminders = reminders, now = now,
        )

    @Test fun `all that is still to come, on notes and on tasks, soonest first`() {
        val expected = "You have 2 reminders coming up:\n• Sat 26 Dec, 9:00 am · Passport [1]\n• Sun 27 Dec, 7:00 pm · Call Karan [2]"
        for (q in listOf("What reminders do I have?", "Show my reminders", "Which reminders are set right now?", "What will Trace remind me about?", "What are my upcoming reminders")) {
            assertEquals(q, expected, ask(q)?.text)
        }
        val a = ask("What reminders do I have?")!!
        assertEquals(CodeAnswer.Kind.REMINDERS, a.kind)
        assertEquals(listOf(7L, TaskSources.SOURCE_ID), a.sources.map { it.noteId })
        assertEquals("Papers are in the blue folder", a.sources[0].text)
    }

    @Test fun `in Hinglish and Hindi`() {
        assertTrue(ask("mere kaun se reminders lage hain?")!!.text.startsWith("Aapke 2 reminders aane wale hain:"))
        assertEquals("26 Dec ke 1 reminder:\n• Sat 26 Dec, 9:00 am · Passport [1]", ask("kal ke reminders kya hain?")!!.text)
        assertTrue(ask("मेरे कौन से रिमाइंडर हैं?") != null)
    }

    @Test fun `a day shows what already rang too`() {
        assertEquals("1 reminder for 25 Dec:\n• Fri 25 Dec, 8:00 am · Water the plants (already rang) [1]", ask("What reminders do I have today?")!!.text)
        assertEquals("1 reminder for 28 Dec:\n• Mon 28 Dec, 9:00 am · Pay rent (done) [1]", ask("reminders on Monday?")!!.text)
        // Reminders lie ahead: this week is today to Sunday.
        assertEquals(DayRange(today, LocalDate.of(2026, 12, 27)), ReminderAnswers.daysOf("reminders this week", AskFilter(), today))
    }

    @Test fun `none is said, with the next one when a day is empty`() {
        assertEquals("You have no reminders coming up.", ask("What reminders do I have?", emptyList(), emptyList())!!.text)
        assertEquals("No reminders for 30 Dec.\nYour next one: Sat 26 Dec, 9:00 am · Passport [1]", ask("Any reminders on 30 December?")!!.text)
        assertEquals("Your next reminder:\n• Sat 26 Dec, 9:00 am · Passport [1]", ask("When is my next reminder?")!!.text)
    }

    @Test fun `about one thing, only when a note's reminder has it`() {
        assertEquals("1 reminder about that:\n• Sat 26 Dec, 9:00 am · Passport [1]", ask("When is the reminder for the passport?")!!.text)
        // A task's reminder, or none at all: Gemma answers, as measured (735).
        assertNull(ask("When will Trace remind me to call Karan?"))
        assertNull(ask("When is the reminder for the passport documents?", tasks, emptyList()))
        // Karan is on the People list, so the filter took the name out of the words.
        assertNull(ask("What reminders do I have for Karan?", people = listOf(PersonName(1, "Karan"))))
    }

    @Test fun `tasks and reminders together`() {
        val a = ask("What tasks and reminders do I have today?")!!
        assertEquals("From Tasks [1]:\n• Buy milk\n\n1 reminder for 25 Dec:\n• Fri 25 Dec, 8:00 am · Water the plants (already rang) [2]", a.text)
        assertEquals(listOf(1, 2), a.sources.map { it.number })
    }

    @Test fun `other questions are left alone`() {
        for (q in listOf("What are my tasks for today?", "What did Papa say about the trip?", "How many notes did I make today?")) {
            assertTrue(q, ask(q)?.kind != CodeAnswer.Kind.REMINDERS)
        }
        assertNull("in a scope there are none to read", ask("What did I say about the reminder app idea?", emptyList(), emptyList()))
    }
}
