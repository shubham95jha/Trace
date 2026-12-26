package app.trace.android.ui

import app.trace.android.data.Note
import app.trace.android.data.NoteType
import app.trace.android.reminders.Reminder
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The ⏰ on Home's cards (decision 904) and the one way to write a time (903). */
class ReminderMarkTest {
    private val now = ZonedDateTime.of(2026, 12, 27, 14, 0, 0, 0, ZoneId.of("Asia/Kolkata"))
    private val note = Note(id = 4, text = "call the bank", createdAt = 1_000, type = NoteType.TEXT)

    @Test
    fun saysWhen() {
        val at = now.plusDays(1).withHour(9).toInstant().toEpochMilli()
        assertEquals("Reminder Tomorrow 9:00 am", reminderMark(Reminder(4, at, noteCreatedAt = 1_000), note, now))
    }

    @Test
    fun noMarkWithoutAReminderOrForAnotherNoteWithThisId() {
        assertNull(reminderMark(null, note, now))
        assertNull(reminderMark(Reminder(4, now.plusHours(1).toInstant().toEpochMilli(), noteCreatedAt = 999), note, now))
    }

    @Test
    fun timesReadTheSameEverywhere() {
        assertEquals("9:05 pm", clockTime(LocalTime.of(21, 5)))
        assertEquals("12:00 am", clockTime(LocalTime.MIDNIGHT))
        assertEquals("2:00 pm", formatShortDate(now.toInstant().toEpochMilli(), now))
    }
}
