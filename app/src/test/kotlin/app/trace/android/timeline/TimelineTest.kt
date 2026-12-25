package app.trace.android.timeline

import app.trace.android.data.NoteType
import app.trace.android.reminders.Reminder
import app.trace.android.search.DateFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class TimelineTest {

    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 12, 22) // a Tuesday
    private fun at(day: Int, hour: Int, minute: Int = 0, month: Int = 12, year: Int = 2026) =
        LocalDate.of(year, month, day).atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun note(id: Long, at: Long, type: NoteType = NoteType.TEXT) =
        TimelineItem(noteKey(id), at, TimelineKind.of(type), id, type, "note $id")

    private fun row(id: Long, at: Long, type: NoteType = NoteType.TEXT, head: String = "note $id", summary: String? = null) =
        TimelineNoteRow(id, at, type, head, summary, null, false)

    @Test fun `day labels`() {
        assertEquals("Today", TimelineDays.label(today, today))
        assertEquals("Yesterday", TimelineDays.label(today.minusDays(1), today))
        assertEquals("Tomorrow", TimelineDays.label(today.plusDays(1), today))
        assertEquals("Sat 19 Dec", TimelineDays.label(LocalDate.of(2026, 12, 19), today))
        assertEquals("Sun 20 Dec", TimelineDays.label(LocalDate.of(2026, 12, 20), today))
        assertEquals("Mon 22 Dec 2025", TimelineDays.label(LocalDate.of(2025, 12, 22), today))
    }

    @Test fun `grouped by the local day, midnight splits`() {
        val items = listOf(note(4, at(22, 0, 10)), note(3, at(21, 23, 50)), note(2, at(21, 0, 0)), note(1, at(20, 23, 59)))
        val days = TimelineDays.group(items, zone)
        assertEquals(listOf(LocalDate.of(2026, 12, 22), LocalDate.of(2026, 12, 21), LocalDate.of(2026, 12, 20)), days.map { it.first })
        assertEquals(listOf(listOf(4L), listOf(3L, 2L), listOf(1L)), days.map { d -> d.second.map { it.noteId } })
        assertEquals(emptyList<Any>(), TimelineDays.group(emptyList(), zone))
    }

    @Test fun `date filter uses search's days, whole local days`() {
        assertEquals(0L until Long.MAX_VALUE, TimelineFilter().millis(today, zone))
        assertEquals(at(22, 0) until at(23, 0), TimelineFilter(date = DateFilter.TODAY).millis(today, zone))
        assertEquals(at(21, 0) until at(23, 0), TimelineFilter(date = DateFilter.WEEK).millis(today, zone)) // Monday 21st
        assertEquals(at(1, 0) until at(23, 0), TimelineFilter(date = DateFilter.MONTH).millis(today, zone))
        val range = TimelineFilter(date = DateFilter.RANGE, from = LocalDate.of(2026, 12, 18), to = LocalDate.of(2026, 12, 16))
        assertEquals(at(16, 0) until at(19, 0), range.millis(today, zone))
        assertEquals("16–18 Dec", range.dateLabel())
        assertEquals("Date", TimelineFilter().dateLabel())
    }

    @Test fun `type filter`() {
        assertEquals(NoteType.entries.toList(), TimelineFilter().noteTypes())
        val f = TimelineFilter(kinds = setOf(TimelineKind.VOICE, TimelineKind.REMINDER))
        assertEquals(listOf(NoteType.VOICE), f.noteTypes())
        assertTrue(f.allows(TimelineKind.REMINDER))
        assertFalse(f.allows(TimelineKind.TICK))
        assertEquals(emptyList<NoteType>(), TimelineFilter(kinds = setOf(TimelineKind.TICK)).noteTypes())
        assertFalse(TimelineFilter().active)
        assertTrue(TimelineFilter(personId = 3).active)
    }

    @Test fun `pages merge notes and other rows without repeats or gaps`() {
        // Notes 1..7 at 7 times; extras between, one at the same millisecond as note 4.
        val notes = (1L..7L).map { note(it, at(20, it.toInt())) }.sortedWith(TIMELINE_ORDER)
        val extras = listOf(
            TimelineItem("r:set:9", at(23, 9), TimelineKind.REMINDER, 9, NoteType.TEXT, "future reminder"),
            TimelineItem("c:2:x", at(20, 4), TimelineKind.CORRECTIONS, 2, NoteType.CONVERSATION, "same ms as note 4"),
            TimelineItem("t:1", at(20, 1, 30), TimelineKind.TICK, 1, NoteType.TEXT, "tick"),
            TimelineItem("t:0", at(19, 9), TimelineKind.TICK, 1, NoteType.TEXT, "oldest"),
        )
        val shown = ArrayList<TimelineItem>()
        var cursor: TimelinePages.Cursor? = null
        var pages = 0
        do {
            val after = cursor
            val rest = notes.filter { after == null || TIMELINE_ORDER.compare(it, TimelineItem(after.key, after.at, TimelineKind.NOTE, 0, NoteType.TEXT, "")) > 0 }
            val pageNotes = rest.take(3)
            val page = TimelinePages.page(pageNotes, notesDone = pageNotes.size < 3, extras, after)
            shown += page.items
            cursor = page.next
            pages++
        } while (cursor != null && pages < 10)
        assertEquals((notes + extras).sortedWith(TIMELINE_ORDER), shown)
        assertEquals(shown.distinctBy { it.key }.size, shown.size)
        assertTrue(pages in 3..4)
    }

    @Test
    fun aFirstPageAfterAFailedReload_replacesTheRows_soNoneIsThereTwice() {
        val rows = (1L..3L).map { TimelineItem("n:$it", it, TimelineKind.NOTE, it, NoteType.TEXT, "note $it") }
        assertEquals(rows, TimelinePages.shown(rows, rows, first = true))
        assertEquals(rows, TimelinePages.shown(rows.take(1), rows.drop(1), first = false))
    }

    @Test fun `row words come from stored text`() {
        assertEquals("Groceries", TimelineText.firstLine("\n### Groceries\n- milk"))
        assertEquals("hang clothes", TimelineText.firstLine("[ ] hang clothes"))
        assertEquals("tent kal aayega", TimelineText.firstLine("[0:01] tent kal aayega"))
        assertNull(TimelineText.firstLine("  \n "))
        assertEquals("Mandap timing.", TimelineText.conversationTitle("Mandap timing. Lunch at 1.", "x"))
        assertEquals("Conversation (transcribing…)", TimelineText.noteTitle(NoteType.CONVERSATION, "", null, pending = true))
        assertEquals("Screenshot", TimelineText.noteTitle(NoteType.SCREENSHOT, null, null, false))
        assertEquals("1:05", TimelineText.duration(65_000))
        assertEquals("1:02:03", TimelineText.duration(3_723_000))
        val long = "x".repeat(200)
        assertEquals(81, TimelineText.firstLine(long)!!.length)
        assertEquals("Voice note · 0:42", TimelineRows.note(TimelineNoteRow(5, 1, NoteType.VOICE, "hi", null, 42_000, false)).detail)
    }

    @Test fun `corrections are one row per conversation per day`() {
        val notes = mapOf(7L to row(7, at(10, 9), NoteType.CONVERSATION, summary = "Wedding plan. Haldi at 11."), 8L to row(8, at(11, 9), NoteType.CONVERSATION))
        val times = listOf(
            CorrectionTime(7, at(21, 10), startMs = 90_000), CorrectionTime(7, at(21, 23, 59), startMs = 5_000), CorrectionTime(7, at(22, 0, 5)),
            CorrectionTime(8, at(21, 12)), CorrectionTime(99, at(21, 12)), // 99: note deleted
        )
        val rows = TimelineRows.corrections(times, notes, zone).sortedWith(TIMELINE_ORDER)
        assertEquals(listOf("Corrected 1 line", "Corrected 2 lines", "Corrected 1 line"), rows.map { it.detail })
        assertEquals(listOf(7L, 7L, 8L), rows.map { it.noteId })
        assertEquals(at(21, 23, 59), rows[1].at)
        assertEquals("Wedding plan.", rows[0].title)
        assertEquals("opens at the line corrected last", 5_000L, rows[1].openAt?.atMs)
    }

    @Test fun `reminders set, due and rung, and ticks`() {
        val notes = mapOf(1L to row(1, at(20, 9)), 2L to row(2, at(20, 10)))
        val now = at(22, 12)
        val rows = TimelineRows.reminders(
            pending = listOf(Reminder(1, at(23, 9), at(20, 9)), Reminder(2, at(22, 9), at(20, 10)), Reminder(3, at(23, 9), -1)),
            rung = listOf(Reminder(1, at(21, 18), at(20, 9)), Reminder(2, at(21, 18), at(1, 1))), // 2: another note now has that id
            notes = notes, now = now,
        )
        assertEquals(listOf("Reminder set", "Reminder due", "Reminder rang"), rows.map { it.detail })
        val ticks = TimelineRows.ticks(listOf(Tick(1, "hang clothes", at(21, 13)), Tick(5, "gone", at(21, 13))), notes)
        assertEquals(listOf("hang clothes"), ticks.map { it.title })
        assertEquals("Ticked in “note 1”", ticks.single().detail)
        assertEquals("opens at that line", listOf("hang clothes"), ticks.single().openAt?.passages)
    }

    /** Decision 620: a note's own title leads its timeline row; blank counts as none. */
    @Test
    fun ownTitle_isTheRowTitle() {
        assertEquals("Goa trip", TimelineText.noteTitle(NoteType.TEXT, "hotel bills", null, false, title = "Goa trip"))
        assertEquals("hotel bills", TimelineText.noteTitle(NoteType.TEXT, "hotel bills", null, false, title = " "))
        assertEquals("hotel bills", TimelineText.noteTitle(NoteType.TEXT, "hotel bills", null, false))
    }
}
