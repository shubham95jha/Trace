package app.trace.android.ui.components

import app.trace.android.data.Note
import app.trace.android.data.NoteType
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TodayBannerTest {

    private val zone = ZoneId.of("Asia/Kolkata")
    private val now = ZonedDateTime.of(2026, 12, 8, 18, 0, 0, 0, zone)

    private fun note(id: Long, day: Int, text: String = "Plan the Goa trip with the family in January", pending: Boolean = false) =
        Note(
            id = id,
            text = text,
            createdAt = ZonedDateTime.of(2026, 12, day, 9, 0, 0, 0, zone).toInstant().toEpochMilli(),
            type = NoteType.TEXT,
            transcriptPending = pending,
        )

    // Newest first, as the notes list and AiServices.allNotes give them.
    private val notes = listOf(note(9, 8), note(8, 8), note(5, 3), note(4, 1), note(3, 1), note(2, 1))

    @Test
    fun countsOlderRelatedNotesOnly() {
        // 8 is from today too, so it's left out; 9 itself is left out; at most 3.
        val banner = todayBanner(notes, now) { listOf(9L, 8L, 5L, 4L, 3L, 2L) }!!
        assertEquals(listOf(5L, 4L, 3L), banner.related.map { it.id })
        assertEquals("Today: 3 older notes related to “Plan the Goa trip with the family in…”", banner.text)
    }

    @Test
    fun oneRelatedNoteIsSingular() {
        assertEquals("Today: 1 older note related to “Plan the Goa trip with the family in…”", todayBanner(notes, now) { listOf(5L) }!!.text)
    }

    @Test
    fun nothingRelatedOrNotIndexedMeansNoBanner() {
        assertNull(todayBanner(notes, now) { emptyList() })
        assertNull(todayBanner(notes, now) { listOf(9L, 8L) }) // only itself and another note from today
        assertNull(todayBanner(notes, now) { listOf(42L) }) // an id that's no longer a note (just deleted)
    }

    @Test
    fun noNoteTodayMeansNoBanner() {
        assertNull(todayBanner(notes.drop(2), now) { listOf(4L) })
    }

    @Test
    fun aNoteStillWaitingForItsTranscriptIsSkipped() {
        val withPending = listOf(note(10, 8, text = "", pending = true)) + notes
        assertEquals(9L, todayBanner(withPending, now) { listOf(5L) }!!.latest.id)
    }

    @Test
    fun aVeryShortNoteGetsNoBanner() {
        assertNull(todayBanner(listOf(note(9, 8, text = "milk")) + notes.drop(1), now) { listOf(5L) })
    }
}
