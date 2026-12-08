package app.trace.android.ui

import app.trace.android.data.Note
import app.trace.android.data.NoteType
import org.junit.Assert.assertEquals
import org.junit.Test

/** The home list's Pinned / Recent split (decision 335). */
class HomeSectionsTest {

    private fun note(id: Long, pinnedAt: Long? = null) = Note(id = id, text = "note $id", createdAt = id, type = NoteType.TEXT, pinnedAt = pinnedAt)

    @Test
    fun pinnedNotesComeFirst_newestPinOnTop_restKeepTheirOrder() {
        // As the database sends them: newest note first.
        val notes = listOf(note(5), note(4, pinnedAt = 100), note(3), note(2, pinnedAt = 300), note(1))
        val sections = homeSections(notes)
        assertEquals(listOf(2L, 4L), sections.pinned.map { it.id })
        assertEquals(listOf(5L, 3L, 1L), sections.recent.map { it.id })
    }

    @Test
    fun notesPinnedInOneTap_keepNewestFirst() {
        val notes = listOf(note(3, pinnedAt = 50), note(2, pinnedAt = 50), note(1, pinnedAt = 50))
        assertEquals(listOf(3L, 2L, 1L), homeSections(notes).pinned.map { it.id })
    }

    @Test
    fun noPins_everyNoteIsRecent() {
        val notes = listOf(note(2), note(1))
        assertEquals(HomeSections(emptyList(), notes), homeSections(notes))
    }
}
