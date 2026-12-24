package app.trace.android.ask

import app.trace.ai.ask.NoteReminder
import app.trace.android.data.Note
import app.trace.android.data.NoteType
import app.trace.android.reminders.Reminder
import app.trace.android.reminders.ReminderStore
import java.time.LocalDateTime
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Test

class AskRemindersTest {
    private val at = LocalDateTime.of(2026, 12, 27, 19, 0)
    private fun ms(t: LocalDateTime) = t.toInstant(ZoneOffset.UTC).toEpochMilli()

    @Test
    fun `reminders come with their note's title, without those of a note that is gone`() {
        val notes = listOf(Note(id = 1, text = "Passport papers\nin the blue folder", createdAt = 10, type = NoteType.TEXT))
        val state = ReminderStore.State(
            reminders = mapOf(1L to Reminder(1, ms(at), 10), 2L to Reminder(2, ms(at), 20)),
            rung = listOf(Reminder(1, ms(at.minusDays(3)), 10), Reminder(1, ms(at.minusDays(9)), noteCreatedAt = 5)),
        )
        assertEquals(
            listOf(NoteReminder(1, at, "Passport papers"), NoteReminder(1, at.minusDays(3), "Passport papers")),
            AskReminders.of(state, notes, ZoneOffset.UTC),
        )
    }
}
