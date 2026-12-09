package app.trace.android.ui.components

import app.trace.android.data.Note
import app.trace.android.data.NoteType
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** "On this day" (decision 385): which notes, which labels, and the card's words. */
class OnThisDayTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val now = ZonedDateTime.of(2026, 12, 10, 21, 0, 0, 0, zone)

    private var nextId = 1L
    private fun note(daysAgo: ZonedDateTime, hour: Int = 10, pending: Boolean = false) =
        Note(id = nextId++, text = "n", createdAt = daysAgo.withHour(hour).toInstant().toEpochMilli(), type = NoteType.TEXT, transcriptPending = pending)

    @Test
    fun aWeekAMonthAndAYearAgo() {
        val week = note(now.minusDays(7))
        val month = note(now.minusMonths(1))
        val year = note(now.minusYears(1))
        val other = note(now.minusDays(8))
        val groups = onThisDay(listOf(other, year, week, month), now)
        assertEquals(listOf("A week ago", "A month ago", "A year ago"), groups.map { it.label })
        assertEquals(listOf(week, month, year), groups.map { it.notes.single() })
        assertEquals("On this day: 1 note from a week ago, 1 from a month ago, 1 from a year ago", onThisDayText(groups))
    }

    @Test
    fun nothingThenEmpty() {
        assertTrue(onThisDay(listOf(note(now), note(now.minusDays(6)), note(now.minusDays(8))), now).isEmpty())
    }

    @Test
    fun newestFirstAtMostThreeAndNoPendingTranscripts() {
        val day = now.minusWeeks(1)
        val notes = listOf(note(day, 8), note(day, 9), note(day, 11), note(day, 12), note(day, 13, pending = true))
        val group = onThisDay(notes, now).single()
        assertEquals(listOf(12, 11, 9), group.notes.map { ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(it.createdAt), zone).hour })
        assertEquals("On this day: 3 notes from a week ago", onThisDayText(listOf(group)))
    }

    @Test
    fun theDayIsTheLocalDay() {
        // 00:30 local time a week ago is still that day, though it's the day before in UTC.
        val lateNight = note(now.minusWeeks(1), hour = 0)
        assertEquals(1, onThisDay(listOf(lateNight), now).size)
    }
}
