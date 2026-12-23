package app.trace.android.data

import androidx.room.RoomRawQuery
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * An in-memory stand-in for the database, for NoteRepository tests on the PC. Implements only NoteDao's
 * single queries; its multi-step methods (addImage, removeImage, moveImage, saveEdit, snapshotAndDelete…)
 * are the real ones from the interface, so the tests run the app's own logic on top of these.
 * Deleting a note deletes its images, like the CASCADE in the database.
 */
class FakeNoteDao : NoteDao {
    val notes = linkedMapOf<Long, Note>()
    val images = linkedMapOf<Long, NoteImage>()
    private var nextId = 1L
    private var nextImageId = 1L

    override fun observeAll(): Flow<List<Note>> = flowOf(notes.values.toList())
    override fun observeNewest(limit: Int): Flow<List<Note>> = flowOf(notes.values.toList().take(limit))
    override fun search(query: RoomRawQuery): Flow<List<Note>> = flowOf(emptyList())
    override suspend fun getAllOldestFirst() = notes.values.sortedBy { it.createdAt }
    override suspend fun insert(note: Note): Long {
        val id = if (note.id != 0L) note.id else nextId++
        if (id >= nextId) nextId = id + 1
        notes[id] = note.copy(id = id)
        return id
    }
    override suspend fun updateText(id: Long, text: String, editedAt: Long) {
        notes[id]?.let {
            notes[id] = it.copy(text = text, editedAt = editedAt, summary = if (it.type == NoteType.SCREENSHOT) null else it.summary)
        }
    }
    override suspend fun updateTitle(id: Long, title: String?, editedAt: Long) {
        notes[id]?.let { notes[id] = it.copy(title = title, editedAt = editedAt) }
    }
    override suspend fun deleteById(id: Long) {
        notes.remove(id)
        images.values.removeAll { it.noteId == id }
    }
    override suspend fun oldestPendingTranscript(): Note? = null
    override suspend fun setTranscript(id: Long, text: String) {
        notes[id]?.takeIf { it.transcriptPending }?.let { notes[id] = it.copy(text = text, transcriptPending = false) }
    }
    override fun observePendingTranscripts(): Flow<Int> = flowOf(0)
    override suspend fun hasImageHash(hash: String) = notes.values.any { it.imageHash == hash && it.type == NoteType.SCREENSHOT }
    // AI screenshot titles (decision 376): not used by these tests.
    override suspend fun newestUntitledScreenshot(skip: List<Long>): Note? = null
    override suspend fun setScreenshotSummary(id: Long, summary: String, fromText: String) = Unit
    override suspend fun allImageFiles() = (notes.values.mapNotNull { it.imageFile } + images.values.map { it.file }).distinct()
    override suspend fun allAudioFiles() = notes.values.mapNotNull { it.audioFile }

    // Bulk delete and pins (decisions 335-336).
    override suspend fun notesByIds(ids: List<Long>) = ids.mapNotNull { notes[it] }
    override suspend fun segmentsOf(ids: List<Long>) = emptyList<ConversationSegment>()
    override suspend fun correctionEventsOf(ids: List<Long>) = emptyList<CorrectionEvent>()
    override suspend fun deleteByIds(ids: List<Long>) { ids.forEach { deleteById(it) } }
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

    // Attached images (version 14, decision 624).
    private fun ordered(noteId: Long) = images.values.filter { it.noteId == noteId }.sortedWith(compareBy({ it.position }, { it.id }))
    override fun observeImages(noteId: Long): Flow<List<NoteImage>> = flowOf(ordered(noteId))
    override suspend fun imagesOfNote(noteId: Long) = ordered(noteId)
    override suspend fun imagesOf(ids: List<Long>) = ids.flatMap { ordered(it) }
    override suspend fun allImages() = notes.keys.flatMap { ordered(it) }
    override suspend fun insertImage(image: NoteImage): Long {
        check(image.noteId in notes) { "FOREIGN KEY: note ${image.noteId} doesn't exist" }
        val id = nextImageId++
        images[id] = image.copy(id = id)
        return id
    }
    override suspend fun insertImages(images: List<NoteImage>) { images.forEach { insertImage(it) } }
    override suspend fun deleteImageRow(noteId: Long, imageId: Long) {
        if (images[imageId]?.noteId == noteId) images.remove(imageId)
    }
    override suspend fun setImagePosition(imageId: Long, position: Int) {
        images[imageId]?.let { images[imageId] = it.copy(position = position) }
    }
    override suspend fun typeOf(id: Long): NoteType? = notes[id]?.type
    override suspend fun setImageColumns(id: Long, file: String?, hash: String?, text: String?) {
        notes[id]?.takeIf { it.type != NoteType.SCREENSHOT }?.let { notes[id] = it.copy(imageFile = file, imageHash = hash, imageText = text) }
    }
}
