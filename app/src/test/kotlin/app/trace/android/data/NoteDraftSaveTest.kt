package app.trace.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * NoteRepository.saveDraft (decision 320): what an open note saves when Trace leaves the screen. It keeps
 * the typing, but never deletes an emptied note (only going back does that, with Undo).
 */
class NoteDraftSaveTest {

    private val dao = FakeNoteDao()
    private val deleted = mutableListOf<Long>()
    private val repo = NoteRepository(dao, CoroutineScope(Dispatchers.Unconfined), onDeleted = { deleted += it })

    @Test
    fun saveDraft_keepsTheTyping() = runBlocking {
        val note = repo.addText("Buy milk")!!
        assertEquals(NoteRepository.EditResult.SAVED, repo.saveDraft(note, "Buy milk and eggs"))
        assertEquals("Buy milk and eggs", dao.notes.getValue(note.id).text)
    }

    @Test
    fun saveDraft_ofAnEmptiedNote_neitherDeletesNorEmptiesIt() = runBlocking {
        val note = repo.addText("Buy milk")!!
        assertEquals(NoteRepository.EditResult.UNCHANGED, repo.saveDraft(note, "  \n"))
        assertEquals("Buy milk", dao.notes.getValue(note.id).text)
        assertTrue(deleted.isEmpty())
    }

    @Test
    fun saveDraft_unchangedText_writesNothing() = runBlocking {
        val note = repo.addText("Buy milk")!!
        assertEquals(NoteRepository.EditResult.UNCHANGED, repo.saveDraft(note, "Buy milk"))
        assertEquals(null, dao.notes.getValue(note.id).editedAt)
    }

    @Test
    fun saveEdit_ofAnEmptiedNote_stillDeletesIt() = runBlocking {
        val note = repo.addText("Buy milk")!!
        assertEquals(NoteRepository.EditResult.DELETED, repo.saveEdit(note, ""))
        assertEquals(listOf(note.id), deleted)
    }

    // ---- Nothing gets lost (decisions 803-804) ----

    @Test
    fun emptyingAVoiceNotesText_keepsTheNoteAndItsRecording() = runBlocking {
        val voice = repo.addVoice("voice-1.wav", 5_000, createdAt = 1)
        repo.setTranscript(voice.id, "kal doodh lana hai")
        assertEquals(NoteRepository.EditResult.SAVED, repo.saveEdit(dao.notes.getValue(voice.id), ""))
        assertEquals("voice-1.wav", dao.notes.getValue(voice.id).audioFile)
        assertTrue(deleted.isEmpty())
    }

    @Test
    fun binWhileEditing_thenUndo_bringsBackWhatYouTyped() = runBlocking {
        val note = repo.addText("Buy milk")!!
        val gone = repo.deleteOpen(note, "Buy milk and eggs", null)
        assertTrue(note.id !in dao.notes)
        repo.restore(gone)
        assertEquals("Buy milk and eggs", dao.notes.getValue(note.id).text)
    }

    @Test
    fun binAfterEmptyingTheText_thenUndo_bringsBackTheOldText() = runBlocking {
        val note = repo.addText("Buy milk")!!
        repo.restore(repo.deleteOpen(note, "", null))
        assertEquals("Buy milk", dao.notes.getValue(note.id).text)
    }

    // ---- Titles (decision 620) ----

    @Test
    fun title_isSavedApartFromTheText_cleanedToOneLine() = runBlocking {
        val note = repo.addText("milk\neggs")!!
        assertEquals(NoteRepository.EditResult.SAVED, repo.saveEdit(note, "milk\neggs", "  Shopping\n list  "))
        val saved = dao.notes.getValue(note.id)
        assertEquals("Shopping list", saved.title)
        assertEquals("milk\neggs", saved.text)
        assertTrue(saved.editedAt != null)
        // The same title again: nothing to save. Blank: the title goes.
        assertEquals(NoteRepository.EditResult.UNCHANGED, repo.saveEdit(saved, "milk\neggs", "Shopping list"))
        assertEquals(NoteRepository.EditResult.SAVED, repo.saveEdit(saved, "milk\neggs", "   "))
        assertEquals(null, dao.notes.getValue(note.id).title)
    }

    @Test
    fun aNoteWithOnlyATitle_isKept_whenItsTextIsEmptied() = runBlocking {
        val note = repo.addText("draft")!!
        assertEquals(NoteRepository.EditResult.SAVED, repo.saveEdit(note, "", "Ideas for Diwali"))
        assertEquals("Ideas for Diwali", dao.notes.getValue(note.id).title)
        assertEquals("", dao.notes.getValue(note.id).text)
        // Without the title as well, it goes (with Undo), as an emptied note always did.
        assertEquals(NoteRepository.EditResult.DELETED, repo.saveEdit(dao.notes.getValue(note.id), "", ""))
    }

    @Test
    fun saveDraft_ofATitleOnly_keepsIt() = runBlocking {
        val note = repo.addText("x")!!
        assertEquals(NoteRepository.EditResult.SAVED, repo.saveDraft(note, "", "Only a title"))
        assertEquals("Only a title", dao.notes.getValue(note.id).title)
    }

    @Test
    fun saveEdit_withoutATitle_keepsTheOneTheNoteHas() = runBlocking {
        val note = repo.addText("x")!!
        repo.saveEdit(note, "x", "Kept")
        val titled = dao.notes.getValue(note.id)
        // Callers that only change the text (digests, quick capture) pass no title.
        assertEquals(NoteRepository.EditResult.SAVED, repo.saveEdit(titled, "y"))
        assertEquals("Kept", dao.notes.getValue(note.id).title)
    }

    @Test
    fun aScreenshotsNewTitle_keepsGemmasDetails_butANewTextClearsThem() = runBlocking {
        val shot = repo.addScreenshot("shot.webp", "ab", "Paid 450", createdAt = 1, sourceApp = null)
        dao.notes[shot.id] = dao.notes.getValue(shot.id).copy(summary = "Payment\n- 450")
        repo.saveEdit(dao.notes.getValue(shot.id), "Paid 450", "Chai stall")
        assertEquals("Payment\n- 450", dao.notes.getValue(shot.id).summary)
        // A cleared Gemma title is stored as "" (decision 622) and stays "".
        repo.saveEdit(dao.notes.getValue(shot.id), "Paid 450", "")
        assertEquals("", dao.notes.getValue(shot.id).title)
        repo.saveEdit(dao.notes.getValue(shot.id), "Paid 450 cash")
        assertEquals(null, dao.notes.getValue(shot.id).summary)
    }

    // ---- Saving while you type (decision 850) ----

    @Test
    fun binAfterASaveInAPauseOfDeleting_thenUndo_bringsBackTheTextFromBefore() = runBlocking {
        val note = repo.addText("Buy milk")!!
        repo.saveDraft(note, "Bu") // the pause, halfway through deleting the text
        val halfway = dao.notes.getValue(note.id)
        repo.restore(repo.deleteOpen(halfway, "", null, before = note))
        assertEquals("Buy milk", dao.notes.getValue(note.id).text)
    }

    @Test
    fun aSaveTheScreenHasntSeenYet_doesntHideTheNextOne() = runBlocking {
        val note = repo.addText("Buy milk")!!
        repo.saveDraft(note, "Buy milk and eggs")
        // The screen still holds the old note, and the typing was undone: without force this looks unchanged.
        repo.saveEdit(note, "Buy milk", force = true)
        assertEquals("Buy milk", dao.notes.getValue(note.id).text)
    }
}
