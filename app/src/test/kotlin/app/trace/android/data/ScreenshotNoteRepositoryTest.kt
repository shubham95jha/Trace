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
        override fun observeNewest(limit: Int): Flow<List<Note>> = flowOf(notes.values.toList().take(limit))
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
        override suspend fun hasImageHash(hash: String) = notes.values.any { it.imageHash == hash && it.type == NoteType.SCREENSHOT }
        override suspend fun attachImage(id: Long, imageFile: String, imageHash: String, imageText: String?) {
            notes[id]?.takeIf { it.type != NoteType.SCREENSHOT }?.let { notes[id] = it.copy(imageFile = imageFile, imageHash = imageHash, imageText = imageText) }
        }
        // AI screenshot titles (decision 376): not used by these tests.
        override suspend fun newestUntitledScreenshot(skip: List<Long>): Note? = null
        override suspend fun setScreenshotSummary(id: Long, summary: String, fromText: String) = Unit
        override suspend fun removeImage(id: Long) {
            notes[id]?.takeIf { it.type != NoteType.SCREENSHOT }?.let { notes[id] = it.copy(imageFile = null, imageHash = null, imageText = null) }
        }
        override suspend fun allImageFiles() = notes.values.mapNotNull { it.imageFile }
        override suspend fun allAudioFiles() = notes.values.mapNotNull { it.audioFile }
        // Bulk delete and pins (decisions 335-336): not used by these tests.
        override suspend fun notesByIds(ids: List<Long>) = ids.mapNotNull { notes[it] }
        override suspend fun segmentsOf(ids: List<Long>) = emptyList<ConversationSegment>()
        override suspend fun correctionEventsOf(ids: List<Long>) = emptyList<CorrectionEvent>()
        override suspend fun deleteByIds(ids: List<Long>) { ids.forEach { notes.remove(it) } }
        override suspend fun insertOrIgnore(note: Note): Long = if (note.id in notes) -1 else insert(note)
        override suspend fun insertSegments(segments: List<ConversationSegment>) = Unit
        override suspend fun insertCorrectionEvents(events: List<CorrectionEvent>) = Unit
        override suspend fun speakersOf(ids: List<Long>) = emptyList<ConversationSpeaker>()
        override suspend fun bookmarksOf(ids: List<Long>) = emptyList<Bookmark>()
        override suspend fun personExists(id: Long) = false
        override suspend fun insertSpeakers(rows: List<ConversationSpeaker>) = Unit
        override suspend fun insertBookmarks(rows: List<Bookmark>) = Unit
        override suspend fun pin(ids: List<Long>, at: Long) { ids.forEach { id -> notes[id]?.let { if (it.pinnedAt == null) notes[id] = it.copy(pinnedAt = at) } } }
        override suspend fun unpin(ids: List<Long>) { ids.forEach { id -> notes[id]?.let { notes[id] = it.copy(pinnedAt = null) } } }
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

    /** Decision 370: an image on a text note keeps its text apart, never counts as an imported screenshot, and comes off. */
    @Test
    fun attachedImage_staysApartFromTheTypedText_andCanBeRemoved() = runBlocking {
        val id = dao.insert(Note(text = "Parking today", createdAt = 1, type = NoteType.TEXT))
        repo.attachImage(id, "note-1.webp", "ab12", "  Level B2 bay 41 \n")
        val withImage = dao.notes.getValue(id)
        assertEquals("Parking today", withImage.text)
        assertEquals("Level B2 bay 41", withImage.imageText)
        assertTrue(withImage.hasAttachedImage)
        assertEquals("Parking today\n\nText in the attached image: Level B2 bay 41", withImage.searchableText)
        // The same picture can still be imported as a screenshot note of its own.
        assertFalse(repo.hasImageHash("ab12"))
        assertEquals(setOf("note-1.webp"), repo.allImageFiles())
        // Emptying the typed text keeps the note: the image is still there.
        assertEquals(NoteRepository.EditResult.SAVED, repo.saveEdit(withImage, ""))
        assertEquals("note-1.webp", dao.notes.getValue(id).imageFile)

        repo.removeImage(id)
        val removed = dao.notes.getValue(id)
        assertEquals(null, removed.imageFile)
        assertEquals(null, removed.imageHash)
        assertEquals(null, removed.imageText)
        assertFalse(removed.hasAttachedImage)
        assertEquals(emptySet<String>(), repo.allImageFiles()) // the file goes at the next start
    }

    @Test
    fun attachingBlankText_storesNull_andScreenshotsCantTakeAnAttachedImage() = runBlocking {
        val id = dao.insert(Note(text = "Sky", createdAt = 1, type = NoteType.TEXT))
        repo.attachImage(id, "note-2.webp", "cd34", "   ")
        assertEquals(null, dao.notes.getValue(id).imageText)
        assertEquals("Sky", dao.notes.getValue(id).searchableText)
        val shot = repo.addScreenshot("shot-1.webp", "ef56", "OTP 4821", createdAt = 5, sourceApp = null)
        repo.attachImage(shot.id, "note-3.webp", "aa", "other")
        assertEquals("shot-1.webp", dao.notes.getValue(shot.id).imageFile)
        assertFalse(dao.notes.getValue(shot.id).hasAttachedImage)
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
