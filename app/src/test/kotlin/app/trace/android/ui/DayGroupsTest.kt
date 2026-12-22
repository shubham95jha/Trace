package app.trace.android.ui

import app.trace.android.data.Note
import app.trace.android.data.NoteType
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** The home list's day groups (decision 616). */
class DayGroupsTest {

    private val zone = ZoneId.of("Asia/Kolkata")
    // Tuesday 22 December 2026, 9 pm.
    private val now = ZonedDateTime.of(2026, 12, 22, 21, 0, 0, 0, zone)
    private val today = now.toLocalDate()

    private fun note(id: Long, day: LocalDate) =
        Note(id = id, text = "note $id", createdAt = day.atTime(10, 0).atZone(zone).toInstant().toEpochMilli(), type = NoteType.TEXT)

    @Test
    fun labels() {
        assertEquals("Today", dayLabel(today, today))
        assertEquals("Today", dayLabel(today.plusDays(1), today)) // clock changed: never "in the future"
        assertEquals("Yesterday", dayLabel(today.minusDays(1), today))
        assertEquals("This week", dayLabel(today.minusDays(6), today))
        assertEquals("Earlier this month", dayLabel(today.minusDays(7), today))
        assertEquals("November", dayLabel(LocalDate.of(2026, 11, 30), today))
        assertEquals("December 2025", dayLabel(LocalDate.of(2025, 12, 22), today))
    }

    @Test
    fun runsOfTheSameLabel_makeOneGroup_inTheListsOrder() {
        val notes = listOf(
            note(6, today), note(5, today),
            note(4, today.minusDays(1)),
            note(3, LocalDate.of(2026, 11, 2)), note(2, LocalDate.of(2026, 11, 1)),
            note(1, LocalDate.of(2025, 3, 1)),
        )
        val groups = dayGroups(notes, now)
        assertEquals(listOf("Today", "Yesterday", "November", "March 2025"), groups.map { it.label })
        assertEquals(listOf(listOf(6L, 5L), listOf(4L), listOf(3L, 2L), listOf(1L)), groups.map { g -> g.notes.map { it.id } })
    }

    @Test
    fun aNoteOutOfOrder_startsItsOwnGroup_nothingMoves() {
        val notes = listOf(note(3, today), note(2, today.minusDays(1)), note(1, today))
        assertEquals(listOf("Today", "Yesterday", "Today"), dayGroups(notes, now).map { it.label })
    }

    @Test
    fun noNotes_noGroups() {
        assertEquals(emptyList<DayGroup>(), dayGroups(emptyList(), now))
    }
}
