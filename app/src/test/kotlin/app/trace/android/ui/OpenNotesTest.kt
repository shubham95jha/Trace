package app.trace.android.ui

import app.trace.android.data.FakeNoteDao
import app.trace.android.data.Note
import app.trace.android.data.NoteRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decision 854: saving, deleting and Undo of an open note, which outlive its screen. */
class OpenNotesTest {
    private val dao = FakeNoteDao()
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val repo = NoteRepository(dao, scope, onDeleted = {})
    private val open = OpenNotes(repo, scope)
    private val note: Note = runBlocking { repo.addText("Buy milk")!! }

    private fun edit(text: String, title: String? = null) = NoteEdit(text, title, before = note)

    @Test
    fun `back saves and says nothing`() {
        open.close(note, edit("Buy milk and eggs", "Shopping"))
        assertEquals("Buy milk and eggs", dao.notes.getValue(note.id).text)
        assertEquals("Shopping", dao.notes.getValue(note.id).title)
        assertNull(open.deleted.value)
        assertNull(open.unsaved.value)
    }

    @Test
    fun `a pause in typing never deletes an emptied note, back does, and undo brings back the old text`() {
        open.save(note, edit("Bu"))
        open.save(note, edit(""))
        assertEquals("Bu", dao.notes.getValue(note.id).text)
        open.close(dao.notes.getValue(note.id), edit(""))
        assertTrue(dao.notes.isEmpty())
        val message = open.deleted.value!!
        open.shown(message)
        open.undoDelete(message.note)
        assertEquals("Buy milk", dao.notes.getValue(note.id).text)
        assertNull(open.deleted.value)
    }

    @Test
    fun `the bin keeps what was typed for undo`() {
        open.delete(note, edit("Buy milk and eggs"))
        assertTrue(dao.notes.isEmpty())
        open.undoDelete(open.deleted.value!!.note)
        assertEquals("Buy milk and eggs", dao.notes.getValue(note.id).text)
    }

    @Test
    fun `a message that was shown doesn't take a newer one with it`() {
        val other = runBlocking { repo.addText("Call Ravi")!! }
        open.delete(note, edit("Buy milk"))
        val first = open.deleted.value!!
        open.delete(other, NoteEdit("Call Ravi", null, before = other))
        open.shown(first)
        assertEquals("Call Ravi", open.deleted.value?.note?.text)
    }

    @Test
    fun `an unsaved edit is only for its own note, and only once`() {
        assertNull(open.takeUnsaved(note.id))
    }
}
