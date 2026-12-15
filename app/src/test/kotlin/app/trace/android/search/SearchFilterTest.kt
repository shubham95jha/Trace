package app.trace.android.search

import app.trace.android.ask.AskScope
import app.trace.android.ask.askTag
import app.trace.android.data.Note
import app.trace.android.data.NoteType
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The search filters (decisions 460-463) and the "Ask about these" scope (465-467). */
class SearchFilterTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 12, 10) // a Thursday

    private var nextId = 1L
    private fun note(
        type: NoteType = NoteType.TEXT,
        day: LocalDate = today,
        text: String = "hello there",
        language: String? = null,
        image: String? = null,
    ) = Note(
        id = nextId++, text = text, type = type, language = language, imageFile = image,
        createdAt = day.atTime(10, 0).atZone(zone).toInstant().toEpochMilli(),
    )

    private fun SearchFilter.keeps(n: Note) = matches(n, today, zone)

    @Test
    fun noFilterKeepsEverything() {
        assertFalse(SearchFilter().active)
        assertTrue(SearchFilter().keeps(note(NoteType.SCREENSHOT, today.minusYears(3))))
    }

    @Test
    fun typesAreAnyOf() {
        val f = SearchFilter(kinds = setOf(KindFilter.VOICE, KindFilter.CONVERSATION))
        assertTrue(f.keeps(note(NoteType.VOICE)))
        assertTrue(f.keeps(note(NoteType.CONVERSATION)))
        assertFalse(f.keeps(note(NoteType.TEXT)))
        assertFalse(f.keeps(note(NoteType.SCREENSHOT)))
    }

    @Test
    fun withImageMeansAnAttachedImageNotAScreenshot() {
        val f = SearchFilter(kinds = setOf(KindFilter.IMAGE))
        assertTrue(f.keeps(note(NoteType.TEXT, image = "a.jpg")))
        assertFalse(f.keeps(note(NoteType.TEXT)))
        assertFalse(f.keeps(note(NoteType.SCREENSHOT, image = "s.png")))
    }

    @Test
    fun dates() {
        val todayOnly = SearchFilter(date = DateFilter.TODAY)
        assertTrue(todayOnly.keeps(note(day = today)))
        assertFalse(todayOnly.keeps(note(day = today.minusDays(1))))
        // The week starts on Monday 7 Dec.
        val week = SearchFilter(date = DateFilter.WEEK)
        assertTrue(week.keeps(note(day = LocalDate.of(2026, 12, 7))))
        assertFalse(week.keeps(note(day = LocalDate.of(2026, 12, 6))))
        val month = SearchFilter(date = DateFilter.MONTH)
        assertTrue(month.keeps(note(day = LocalDate.of(2026, 12, 1))))
        assertFalse(month.keeps(note(day = LocalDate.of(2026, 11, 30))))
        // A picked range includes both ends, in either order.
        val range = SearchFilter(date = DateFilter.RANGE, from = LocalDate.of(2026, 12, 5), to = LocalDate.of(2026, 12, 3))
        assertTrue(range.keeps(note(day = LocalDate.of(2026, 12, 3))))
        assertTrue(range.keeps(note(day = LocalDate.of(2026, 12, 5))))
        assertFalse(range.keeps(note(day = LocalDate.of(2026, 12, 6))))
        assertEquals("3–5 Dec", range.dateLabel())
        assertEquals("28 Nov – 2 Dec", SearchFilter.rangeLabel(LocalDate.of(2026, 11, 28), LocalDate.of(2026, 12, 2)))
    }

    @Test
    fun languageFromRecordingTypeOrScript() {
        val hindi = SearchFilter(language = LanguageFilter.HINDI)
        val english = SearchFilter(language = LanguageFilter.ENGLISH)
        assertTrue(hindi.keeps(note(NoteType.CONVERSATION, language = null)))
        assertTrue(hindi.keeps(note(NoteType.CONVERSATION, language = "hi")))
        assertTrue(english.keeps(note(NoteType.CONVERSATION, language = "en")))
        assertTrue(hindi.keeps(note(text = "किताबें वापस करनी हैं kal")))
        assertTrue(english.keeps(note(text = "Call the plumber tomorrow")))
        // Hinglish in Roman letters counts as English (decision 462).
        assertTrue(english.keeps(note(text = "doodh le aana")))
    }

    @Test
    fun filtersCombineWithAnd() {
        val f = SearchFilter(kinds = setOf(KindFilter.VOICE), date = DateFilter.TODAY)
        assertTrue(f.keeps(note(NoteType.VOICE)))
        assertFalse(f.keeps(note(NoteType.VOICE, day = today.minusDays(2))))
        assertFalse(f.keeps(note(NoteType.TEXT)))
    }

    @Test
    fun askScopeByIdsOrTag() {
        val a = note(text = "Interview prep #career")
        val b = note(text = "Groceries")
        val c = note(text = "Salary talk #Career #money")
        val all = listOf(a, b, c)
        assertEquals(setOf(a.id, c.id), AskScope(tag = "career").allowed(all))
        assertEquals(setOf(b.id), AskScope(ids = setOf(b.id, 999L)).allowed(all)) // a deleted note just drops out
        assertEquals(emptySet<Long>(), AskScope(tag = "travel").allowed(all))
        assertEquals("Asking only notes tagged #career", AskScope(tag = "career").label)
        assertEquals("Asking only the 2 notes from your search", AskScope(ids = setOf(1L, 2L)).label)
    }

    @Test
    fun askTagOnlyForExactlyOneTag() {
        assertEquals("career", askTag(" #career "))
        assertNull(askTag("#career plan"))
        assertNull(askTag("career"))
        assertNull(askTag(null))
    }

    @Test
    fun voicePlusThisWeekWithNoWordsFindsTodaysVoiceNotes() {
        // The user's "Type: Voice + Date: This week, no result" (15 Dec): the filter itself keeps today's voice
        // notes, the empty-transcript ones too, so an empty list means none were recorded that week.
        val filter = SearchFilter(kinds = setOf(KindFilter.VOICE), date = DateFilter.WEEK)
        val notes = listOf(
            note(NoteType.VOICE, text = "buy milk on the way"),
            note(NoteType.VOICE, text = "(No speech heard in this recording)"),
            note(NoteType.VOICE, day = today.minusDays(3)), // Monday of this week
            note(NoteType.VOICE, day = today.minusDays(4)), // last Sunday
            note(NoteType.TEXT),
        )
        assertEquals(listOf(1, 1, 1, 0, 0).map { it == 1 }, notes.map { filter.keeps(it) })
    }
}
