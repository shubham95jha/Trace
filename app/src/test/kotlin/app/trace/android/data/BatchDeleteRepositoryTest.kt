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
 * Deleting and pinning several ticked notes at once (decisions 335-336, 640), on the PC: NoteRepository and
 * NoteDao's own snapshotAndDelete / restoreDeleted run against a stand-in for the database that keeps a
 * conversation's lines, history, speakers and ★ moments the way Room's CASCADE does. The real-database
 * version of this is BulkDeleteTest (androidTest, needs the phone).
 */
class BatchDeleteRepositoryTest {

    private class FakeDao : NoteDao {
        val notes = linkedMapOf<Long, Note>()
        val segments = mutableListOf<ConversationSegment>()
        val events = mutableListOf<CorrectionEvent>()
        val speakers = mutableListOf<ConversationSpeaker>()
        val bookmarks = mutableListOf<Bookmark>()
        val images = linkedMapOf<Long, NoteImage>()
        private var nextRow = 1000L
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
            images.values.removeAll { it.noteId == id }
        }
        override suspend fun updateTitle(id: Long, title: String?, editedAt: Long) {
            notes[id]?.let { notes[id] = it.copy(title = title, editedAt = editedAt) }
        }
        override suspend fun oldestPendingTranscript(): Note? = null
        override suspend fun setTranscript(id: Long, text: String) = Unit
        override fun observePendingTranscripts(): Flow<Int> = flowOf(0)
        override suspend fun hasImageHash(hash: String) = notes.values.any { it.imageHash == hash && it.type == NoteType.SCREENSHOT }
        // AI screenshot titles (decision 376): not used by these tests.
        override suspend fun newestUntitledScreenshot(skip: List<Long>): Note? = null
        override suspend fun setScreenshotSummary(id: Long, summary: String, fromText: String) = Unit
        override suspend fun allImageFiles() = (notes.values.mapNotNull { it.imageFile } + images.values.map { it.file }).distinct()
        override suspend fun allAudioFiles() = notes.values.mapNotNull { it.audioFile }
        // Bulk delete and pins (decisions 335-336, 640): rows kept like the database's CASCADE would.
        override suspend fun notesByIds(ids: List<Long>) = ids.mapNotNull { notes[it] }
        override suspend fun segmentsOf(ids: List<Long>) = segments.filter { it.noteId in ids }
        override suspend fun correctionEventsOf(ids: List<Long>) = events.filter { it.noteId in ids }
        override suspend fun deleteByIds(ids: List<Long>) {
            ids.forEach { notes.remove(it) }
            segments.removeAll { it.noteId in ids }
            events.removeAll { it.noteId in ids }
            speakers.removeAll { it.noteId in ids }
            bookmarks.removeAll { it.noteId in ids }
            images.values.removeAll { it.noteId in ids }
        }
        override suspend fun insertOrIgnore(note: Note): Long = if (note.id in notes) -1 else insert(note)
        override suspend fun insertSegments(segments: List<ConversationSegment>) { this.segments += segments.map { it.copy(id = if (it.id == 0L) nextRow++ else it.id) } }
        override suspend fun insertCorrectionEvents(events: List<CorrectionEvent>) { this.events += events.map { it.copy(id = if (it.id == 0L) nextRow++ else it.id) } }
        override suspend fun speakersOf(ids: List<Long>) = speakers.filter { it.noteId in ids }
        override suspend fun bookmarksOf(ids: List<Long>) = bookmarks.filter { it.noteId in ids }
        override suspend fun personExists(id: Long) = false
        override suspend fun insertSpeakers(rows: List<ConversationSpeaker>) { speakers += rows.map { it.copy(id = if (it.id == 0L) nextRow++ else it.id) } }
        override suspend fun insertBookmarks(rows: List<Bookmark>) { bookmarks += rows.map { it.copy(id = if (it.id == 0L) nextRow++ else it.id) } }
        override suspend fun pin(ids: List<Long>, at: Long) { ids.forEach { id -> notes[id]?.let { if (it.pinnedAt == null) notes[id] = it.copy(pinnedAt = at) } } }
        override suspend fun unpin(ids: List<Long>) { ids.forEach { id -> notes[id]?.let { notes[id] = it.copy(pinnedAt = null) } } }
        // Attached images (version 14, decision 624), kept like the database's CASCADE would.
        private fun ordered(noteId: Long) = images.values.filter { it.noteId == noteId }.sortedWith(compareBy({ it.position }, { it.id }))
        override fun observeImages(noteId: Long): Flow<List<NoteImage>> = flowOf(ordered(noteId))
        override suspend fun imagesOfNote(noteId: Long) = ordered(noteId)
        override suspend fun imagesOf(ids: List<Long>) = ids.flatMap { ordered(it) }
        override suspend fun allImages() = notes.keys.flatMap { ordered(it) }
        override suspend fun insertImage(image: NoteImage): Long {
            val id = if (image.id != 0L) image.id else nextRow++
            images[id] = image.copy(id = id)
            return id
        }
        override suspend fun insertImages(images: List<NoteImage>) { images.forEach { insertImage(it) } }
        override suspend fun deleteImageRow(noteId: Long, imageId: Long) { if (images[imageId]?.noteId == noteId) images.remove(imageId) }
        override suspend fun setImagePosition(imageId: Long, position: Int) { images[imageId]?.let { images[imageId] = it.copy(position = position) } }
        override suspend fun typeOf(id: Long): NoteType? = notes[id]?.type
        override suspend fun setImageColumns(id: Long, file: String?, hash: String?, text: String?) {
            notes[id]?.takeIf { it.type != NoteType.SCREENSHOT }?.let { notes[id] = it.copy(imageFile = file, imageHash = hash, imageText = text) }
        }
    }

    private val dao = FakeDao()
    private val deletedIds = mutableListOf<Long>()
    private val restoredIds = mutableListOf<Long>()
    private val repo = NoteRepository(dao, CoroutineScope(Dispatchers.Unconfined), onDeleted = { deletedIds += it }, onRestored = { restoredIds += it })

    private fun conversation(createdAt: Long): Long = runBlocking {
        val id = dao.insert(Note(text = "[0:00] Me: namaste", createdAt = createdAt, type = NoteType.CONVERSATION, audioFile = "conv-$createdAt.wav"))
        dao.insertSegments(
            listOf(
                ConversationSegment(noteId = id, startMs = 0, endMs = 2_000, speaker = 0, text = "नमस्ते", correctedText = "namaste ji", correctedBy = 1),
                ConversationSegment(noteId = id, startMs = 2_000, endMs = 4_000, speaker = 1, text = "हाँ"),
            ),
        )
        dao.insertCorrectionEvents(
            listOf(CorrectionEvent(noteId = id, startMs = 0, endMs = 2_000, modelText = "नमस्ते", beforeText = "namaste", afterText = "namaste ji", createdAt = createdAt + 1)),
        )
        dao.insertBookmarks(listOf(Bookmark(noteId = id, atMs = 1_500, createdAt = createdAt + 2)))
        id
    }

    @Test
    fun deleteMany_thenUndo_bringsEverythingBack_includingFilesAndPins() = runBlocking {
        val pinned = dao.insert(Note(text = "buy milk", createdAt = 1, type = NoteType.TEXT, pinnedAt = 50))
        val talk = conversation(2)
        val shot = dao.insert(Note(text = "OTP 4821", createdAt = 3, type = NoteType.SCREENSHOT, imageFile = "shot-3.webp", imageHash = "ab"))
        val kept = dao.insert(Note(text = "stays", createdAt = 4, type = NoteType.TEXT))
        val notesBefore = dao.notes.values.toList()
        val linesBefore = dao.segments.map { it.text to it.correctedText }
        val bookmarksBefore = dao.bookmarks.map { it.atMs }

        val deleted = repo.deleteMany(listOf(pinned, talk, shot, talk)) // a repeated id counts once
        assertEquals(3, deleted.count)
        assertEquals(listOf(kept), dao.notes.keys.toList())
        assertTrue(dao.segments.isEmpty() && dao.events.isEmpty() && dao.bookmarks.isEmpty())
        assertEquals(setOf(pinned, talk, shot), deletedIds.toSet()) // each note's reminder is cancelled
        // The files are no longer referenced, but stay on disk until the next start's clean-up, so Undo
        // only has to put the rows back (decision 644).
        assertEquals(emptySet<String>(), repo.allAudioFiles())
        assertEquals(emptySet<String>(), repo.allImageFiles())

        repo.restoreMany(deleted)
        assertEquals(notesBefore.sortedBy { it.id }, dao.notes.values.sortedBy { it.id }) // ids, dates, pin, files
        assertEquals(linesBefore, dao.segments.map { it.text to it.correctedText })
        assertEquals(1, dao.events.size)
        assertEquals(bookmarksBefore, dao.bookmarks.map { it.atMs })
        assertTrue(dao.segments.all { it.noteId == talk })
        assertEquals(setOf(pinned, talk, shot), restoredIds.toSet())
        assertEquals(setOf("conv-2.wav"), repo.allAudioFiles())
        assertEquals(setOf("shot-3.webp"), repo.allImageFiles())
    }

    @Test
    fun deleteMany_ofNothing_doesNothing() = runBlocking {
        dao.insert(Note(text = "stays", createdAt = 1, type = NoteType.TEXT))
        val deleted = repo.deleteMany(emptyList())
        assertEquals(0, deleted.count)
        repo.restoreMany(deleted)
        assertEquals(1, dao.notes.size)
        assertTrue(restoredIds.isEmpty())
    }

    @Test
    fun setPinned_pinsKeepTheirTime_andUnpinClearsAll() = runBlocking {
        val old = dao.insert(Note(text = "a", createdAt = 1, type = NoteType.TEXT, pinnedAt = 7))
        val fresh = dao.insert(Note(text = "b", createdAt = 2, type = NoteType.TEXT))
        repo.setPinned(listOf(old, fresh), pinned = true)
        assertEquals(7L, dao.notes.getValue(old).pinnedAt) // an earlier pin keeps its place
        assertTrue((dao.notes.getValue(fresh).pinnedAt ?: 0) > 7)
        repo.setPinned(listOf(old, fresh), pinned = false)
        assertTrue(dao.notes.values.all { it.pinnedAt == null })
    }
}
