package app.trace.android.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Deleting several notes at once and its single Undo (decision 336), and pinning (decision 335), on
 * Room's real generated code. In memory: the app's own notes are never touched.
 */
@RunWith(AndroidJUnit4::class)
class BulkDeleteTest {

    private lateinit var db: TraceDatabase
    private lateinit var repository: NoteRepository
    private val deletedIds = mutableListOf<Long>()
    private val restoredIds = mutableListOf<Long>()

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), TraceDatabase::class.java).build()
        repository = NoteRepository(db.noteDao(), CoroutineScope(Dispatchers.IO), onDeleted = { deletedIds += it }, onRestored = { restoredIds += it })
    }

    @After
    fun tearDown() = db.close()

    private fun conversationWithHistory(createdAt: Long): Long = runBlocking {
        val id = db.noteDao().insert(Note(text = "[0:00] Me: namaste", createdAt = createdAt, type = NoteType.CONVERSATION, audioFile = "conv-$createdAt.wav"))
        db.noteDao().insertSegments(
            listOf(
                ConversationSegment(noteId = id, startMs = 0, endMs = 2_000, speaker = 0, text = "नमस्ते", correctedText = "namaste ji", correctedBy = 1),
                ConversationSegment(noteId = id, startMs = 2_000, endMs = 4_000, speaker = 1, text = "हाँ", correctedSpeaker = 0),
            ),
        )
        db.correctionDao().insertEvent(
            CorrectionEvent(noteId = id, startMs = 0, endMs = 2_000, modelText = "नमस्ते", beforeText = "namaste", afterText = "namaste ji", createdAt = createdAt + 1),
        )
        id
    }

    @Test
    fun deleteMany_thenUndo_bringsBackNotesLinesHistoryAndPins() = runBlocking {
        val text = db.noteDao().insert(Note(text = "buy milk", createdAt = 1, type = NoteType.TEXT, pinnedAt = 50))
        val conversation = conversationWithHistory(2)
        val kept = db.noteDao().insert(Note(text = "stays", createdAt = 3, type = NoteType.TEXT))
        val notesBefore = db.noteDao().getAllOldestFirst()
        val linesBefore = db.correctionDao().segments(conversation)
        val historyBefore = db.correctionDao().events(conversation)

        val deleted = repository.deleteMany(listOf(text, conversation))
        assertEquals(2, deleted.count)
        assertEquals(listOf("stays"), db.noteDao().getAllOldestFirst().map { it.text })
        assertEquals(0, db.correctionDao().segments(conversation).size) // CASCADE
        assertEquals(setOf(text, conversation), deletedIds.toSet())

        repository.restoreMany(deleted)
        assertEquals(notesBefore, db.noteDao().getAllOldestFirst()) // same ids, dates, pin
        fun List<ConversationSegment>.content() = map { it.copy(id = 0) }
        assertEquals(linesBefore.content(), db.correctionDao().segments(conversation).content())
        assertEquals(historyBefore.map { it.copy(id = 0) }, db.correctionDao().events(conversation).map { it.copy(id = 0) })
        assertEquals(setOf(text, conversation), restoredIds.toSet())
        assertEquals(kept, db.noteDao().getAllOldestFirst().last().id)
    }

    @Test
    fun undo_whenANewNoteTookTheId_comesBackWithANewId_linesFollow() = runBlocking {
        val conversation = conversationWithHistory(1)
        val deleted = repository.deleteMany(listOf(conversation))
        // SQLite hands out the highest free id again: the new note gets the deleted one's id.
        val newcomer = db.noteDao().insert(Note(text = "new note", createdAt = 5, type = NoteType.TEXT))
        assertEquals(conversation, newcomer)

        repository.restoreMany(deleted)
        val notes = db.noteDao().getAllOldestFirst()
        assertEquals(listOf("[0:00] Me: namaste", "new note"), notes.map { it.text })
        val restored = notes.first().id
        assertEquals(2, db.correctionDao().segments(restored).size)
        assertEquals(1, db.correctionDao().events(restored).size)
        assertEquals(0, db.correctionDao().segments(newcomer).size)
    }

    @Test
    fun pin_keepsAnEarlierPinsTime_unpinClearsIt() = runBlocking {
        val a = db.noteDao().insert(Note(text = "a", createdAt = 1, type = NoteType.TEXT, pinnedAt = 10))
        val b = db.noteDao().insert(Note(text = "b", createdAt = 2, type = NoteType.TEXT))
        repository.setPinned(listOf(a, b), pinned = true)
        val pins = repository.observeAll().first().associate { it.id to it.pinnedAt }
        assertEquals(10L, pins[a])
        assertEquals(true, pins.getValue(b)!! > 10L)

        repository.setPinned(listOf(a, b), pinned = false)
        repository.observeAll().first().forEach { assertNull(it.pinnedAt) }
    }
}
