package app.trace.android.data

import androidx.room.RoomRawQuery
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** NoteRepository's rules for screenshot notes, against an in-memory stand-in for the database. */
class ScreenshotNoteRepositoryTest {

    private class FakeDao : NoteDao {
        val notes = linkedMapOf<Long, Note>()
        private var nextId = 1L
        override fun observeAll(): Flow<List<Note>> = flowOf(notes.values.toList())
        override fun search(query: RoomRawQuery): Flow<List<Note>> = flowOf(emptyList())
        override suspend fun getAllOldestFirst() = notes.values.sortedBy { it.createdAt }
        override suspend fun insert(note: Note): Long {
            val id = if (note.id != 0L) note.id else nextId++
            notes[id] = note.copy(id = id)
            return id
        }
        override suspend fun updateText(id: Long, text: String, editedAt: Long) {
            notes[id]?.let { notes[id] = it.copy(text = text, editedAt = editedAt) }
        }
        override suspend fun deleteById(id: Long) {
            notes.remove(id)
        }
        override suspend fun oldestPendingTranscript(): Note? = null
        override suspend fun setTranscript(id: Long, text: String) = Unit
        override fun observePendingTranscripts(): Flow<Int> = flowOf(0)
        override suspend fun hasImageHash(hash: String) = notes.values.any { it.imageHash == hash }
        override suspend fun allImageFiles() = notes.values.mapNotNull { it.imageFile }
        override suspend fun allAudioFiles() = notes.values.mapNotNull { it.audioFile }
    }

    private val dao = FakeDao()
    private val repo = NoteRepository(dao, CoroutineScope(Dispatchers.Unconfined))

    @Test
    fun addScreenshot_storesImageHashAppAndTrimmedText() = runBlocking {
        val note = repo.addScreenshot("shot-1.webp", "ab12", "  OTP 4821 \n", createdAt = 5, sourceApp = "Chrome")
        val saved = dao.notes.getValue(note.id)
        assertEquals(NoteType.SCREENSHOT, saved.type)
        assertEquals("OTP 4821", saved.text)
        assertEquals("shot-1.webp", saved.imageFile)
        assertEquals("Chrome", saved.sourceApp)
        assertTrue(repo.hasImageHash("ab12"))
        assertFalse(repo.hasImageHash("cd34"))
        assertEquals(setOf("shot-1.webp"), repo.allImageFiles())
    }

    @Test
    fun emptyingAScreenshotsText_keepsTheNote() = runBlocking {
        val note = repo.addScreenshot("shot-1.webp", "ab12", "some text", createdAt = 5, sourceApp = null)
        assertEquals(NoteRepository.EditResult.SAVED, repo.saveEdit(note, "   "))
        assertEquals("", dao.notes.getValue(note.id).text)
        assertEquals("shot-1.webp", dao.notes.getValue(note.id).imageFile)
    }

    @Test
    fun screenshotWithNoTextFound_openAndClose_changesNothing() = runBlocking {
        val note = repo.addScreenshot("shot-1.webp", "ab12", "", createdAt = 5, sourceApp = null)
        assertEquals(NoteRepository.EditResult.UNCHANGED, repo.saveEdit(note, ""))
        assertEquals(null, dao.notes.getValue(note.id).editedAt)
    }

    @Test
    fun emptyingATextNote_stillDeletesIt() = runBlocking {
        val note = repo.addText("milk")!!
        assertEquals(NoteRepository.EditResult.DELETED, repo.saveEdit(note, ""))
        assertTrue(dao.notes.isEmpty())
    }
}
