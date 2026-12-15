package app.trace.android.data

import androidx.room.RoomRawQuery
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * NoteRepository.saveDraft (decision 320): what an open note saves when Trace leaves the screen. It keeps
 * the typing, but never deletes an emptied note (only going back does that, with Undo).
 */
class NoteDraftSaveTest {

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
}
