package app.trace.android.ui.detail

import app.trace.ai.ChunkHit
import app.trace.ai.SearchTuning
import app.trace.android.data.Note
import app.trace.android.data.NoteType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RelatedNotesTest {

    private fun note(id: Long, text: String = "note $id", type: NoteType = NoteType.TEXT, pending: Boolean = false, summary: String? = null) =
        Note(id = id, text = text, createdAt = id, type = type, transcriptPending = pending, summary = summary)

    private fun hit(id: Long, score: Float, ordinal: Int = 0) = ChunkHit(id, ordinal, 0, 100, score)

    private val notes = (1L..9L).associateWith { note(it) }

    private fun ids(list: List<Note>) = list.map { it.id }

    @Test
    fun neverListsTheNoteItself() {
        // Its own pieces score highest (it's compared with its own text) and must not count at all.
        val hits = listOf(hit(5, 0.99f), hit(5, 0.97f, 1), hit(2, 0.80f), hit(3, 0.78f))
        assertEquals(listOf(2L, 3L), ids(RelatedNotes.pick(5, hits, notes)))
    }

    @Test
    fun windowIsMeasuredFromTheBestOtherNoteNotFromItself() {
        // If the window were anchored on the note itself (0.99), 0.80 would be cut (0.99 - 0.10 = 0.89).
        val hits = listOf(hit(5, 0.99f), hit(2, 0.80f), hit(3, 0.75f), hit(4, 0.73f))
        val window = SearchTuning.RELATIVE_WINDOW
        assertEquals(0.10f, window, 0.0001f) // the test below assumes search's 0.10
        assertEquals(listOf(2L, 3L, 4L), ids(RelatedNotes.pick(5, hits, notes)))
        // Far below the best other note: dropped, even above the floor.
        val spread = listOf(hit(2, 0.90f), hit(3, 0.85f), hit(4, 0.76f))
        assertEquals(listOf(2L, 3L), ids(RelatedNotes.pick(5, spread, notes)))
    }

    @Test
    fun belowTheFloorIsNotRelated() {
        val hits = listOf(hit(2, RelatedNotes.FLOOR - 0.01f), hit(3, 0.65f))
        assertEquals(emptyList<Long>(), ids(RelatedNotes.pick(5, hits, notes)))
        assertEquals(listOf(2L), ids(RelatedNotes.pick(5, listOf(hit(2, RelatedNotes.FLOOR)), notes)))
    }

    @Test
    fun skipsDeletedAndPendingNotes() {
        val withPending = notes + (7L to note(7, "", NoteType.VOICE, pending = true))
        val hits = listOf(hit(42, 0.90f), hit(7, 0.88f), hit(2, 0.85f))
        // 42 was deleted after it was indexed; 7's transcript isn't there yet.
        assertEquals(listOf(2L), ids(RelatedNotes.pick(5, hits, withPending)))
    }

    @Test
    fun aNoteWithManyPiecesIsListedOnceAtItsBest() {
        val hits = listOf(hit(2, 0.80f, 3), hit(3, 0.82f), hit(2, 0.84f, 1), hit(2, 0.79f, 2))
        assertEquals(listOf(2L, 3L), ids(RelatedNotes.pick(5, hits, notes)))
    }

    @Test
    fun atMostThreeBestFirst() {
        val hits = listOf(hit(1, 0.80f), hit(2, 0.84f), hit(3, 0.83f), hit(4, 0.82f), hit(6, 0.81f))
        assertEquals(listOf(2L, 3L, 4L), ids(RelatedNotes.pick(5, hits, notes)))
    }

    @Test
    fun equalScoresAlwaysComeInTheSameOrder() {
        val hits = listOf(hit(2, 0.80f), hit(4, 0.80f), hit(3, 0.80f))
        assertEquals(listOf(4L, 3L, 2L), ids(RelatedNotes.pick(5, hits, notes)))
        assertEquals(listOf(4L, 3L, 2L), ids(RelatedNotes.pick(5, hits.reversed(), notes)))
    }

    @Test
    fun nothingFoundMeansNoSection() {
        assertEquals(emptyList<Long>(), ids(RelatedNotes.pick(5, emptyList(), notes)))
        assertEquals(emptyList<Long>(), ids(RelatedNotes.pick(5, listOf(hit(5, 0.99f)), notes)))
    }

    @Test
    fun aConversationIsComparedByItsSummary() {
        val c = note(1, "Me: haan kal chalenge\nPerson 1: theek hai", NoteType.CONVERSATION, summary = "Planning a trip to Pune tomorrow.")
        assertEquals("Planning a trip to Pune tomorrow.", RelatedNotes.queryText(c))
        // No summary yet (or nothing to summarise): its transcript, like any note.
        assertEquals("Me: haan kal chalenge Person 1: theek hai", RelatedNotes.queryText(c.copy(summary = null)))
        assertEquals("Me: haan kal chalenge Person 1: theek hai", RelatedNotes.queryText(c.copy(summary = "")))
    }

    @Test
    fun noQueryWithoutText() {
        assertNull(RelatedNotes.queryText(note(1, "", NoteType.VOICE, pending = true)))
        assertNull(RelatedNotes.queryText(note(1, "  ok ")))
        assertNull(RelatedNotes.queryText(note(1, "\n\n")))
        assertEquals("milk", RelatedNotes.queryText(note(1, " milk ")))
    }

    @Test
    fun longNotesAreCutAtAWord() {
        val long = (1..400).joinToString(" ") { "word$it" }
        val query = RelatedNotes.queryText(note(1, long))!!
        assertTrue(query.length <= RelatedNotes.MAX_QUERY_CHARS)
        assertTrue(long.startsWith(query))
        assertTrue(long[query.length] == ' ') // cut between two words
    }
}
