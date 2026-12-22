package app.trace.android.ui

import app.trace.android.data.Note
import app.trace.android.data.NoteType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The selection bar's rules (decisions 335, 640, 642): what Pin does, and the order Share and Ask get. */
class SelectionRulesTest {

    private fun note(id: Long, pinnedAt: Long? = null) = Note(id = id, text = "note $id", createdAt = id, type = NoteType.TEXT, pinnedAt = pinnedAt)

    @Test
    fun pinButton_unpinsOnlyWhenEveryTickedNoteIsPinned() {
        assertFalse(pinsSelection(listOf(note(1, pinnedAt = 5), note(2, pinnedAt = 6)))) // all pinned: Unpin
        assertTrue(pinsSelection(listOf(note(1, pinnedAt = 5), note(2)))) // mixed: Pin the rest
        assertTrue(pinsSelection(listOf(note(1), note(2)))) // none pinned: Pin
        assertTrue(pinsSelection(emptyList()))
    }

    @Test
    fun tickedNotes_comeInTheListsOrder_notTheOrderTheyWereTicked() {
        val shown = listOf(note(9), note(4), note(7), note(1))
        assertEquals(listOf(9L, 7L, 1L), selectedInOrder(shown, linkedSetOf(1, 9, 7)).map { it.id })
        // A ticked id that isn't shown any more is left out.
        assertEquals(listOf(4L), selectedInOrder(shown, setOf(4, 42)).map { it.id })
    }
}
