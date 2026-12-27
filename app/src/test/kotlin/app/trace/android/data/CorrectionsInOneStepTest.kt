package app.trace.android.data

import android.content.Context
import android.content.ContextWrapper
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import app.trace.android.correction.Checked
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * Decision 830: changed lines and the note's searchable text are saved together or not at all. Runs the database code
 * Room generates, on a real SQLite database on the PC. Each test breaks the change off after the line was written and
 * before the note's text was, as when Android closes the app there.
 */
class CorrectionsInOneStepTest {

    private val sqlite = TestDatabase()

    /** Gives Room the PC's SQLite, and tells it whether a transaction is open. */
    private val driver = object : SQLiteDriver {
        override fun open(fileName: String): SQLiteConnection = object : SQLiteConnection by sqlite.connection {
            private var open = false
            override fun inTransaction() = open
            override fun prepare(sql: String): SQLiteStatement {
                val statement = sqlite.connection.prepare(sql)
                // Read now: Room uses a statement again, and the PC's SQLite can't name its columns by then.
                val isQuery = sql.trim().substringBefore(' ').uppercase() in setOf("SELECT", "WITH")
                val columns = if (isQuery) List(statement.getColumnCount()) { statement.getColumnName(it) } else null
                return object : SQLiteStatement by statement {
                    override fun getColumnCount() = columns?.size ?: statement.getColumnCount()
                    override fun getColumnName(index: Int) = columns?.get(index) ?: statement.getColumnName(index)
                    override fun step() = statement.step().also {
                        when (sql.trim().substringBefore(' ').uppercase()) {
                            "BEGIN" -> open = true
                            "COMMIT", "END" -> open = false
                            "ROLLBACK" -> if (" TO " !in sql.uppercase()) open = false
                        }
                    }
                }
            }
        }
    }

    private val context = object : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
    }

    private val room = Room.inMemoryDatabaseBuilder(context, TraceDatabase::class.java)
        .setDriver(driver)
        .setQueryCoroutineContext(Dispatchers.IO)
        .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
        .allowMainThreadQueries()
        .build()
    private val dao = room.correctionDao()

    @After
    fun close() {
        room.close()
        sqlite.close()
    }

    private fun conversation(): ConversationSegment = runBlocking {
        val note = room.conversationDao().insert(Note(text = "old text", createdAt = 1, type = NoteType.CONVERSATION))
        val line = ConversationSegment(noteId = note, startMs = 0, endMs = 1_000, speaker = 1, text = "ek mobaail")
        line.copy(id = dao.insertLines(listOf(line)).single())
    }

    private fun noteText() = sqlite.query("SELECT text FROM notes").rows.single()["text"]

    private class Cut : Exception()

    @Test
    fun `a corrected line and the note's text are saved together`() = runBlocking {
        val line = conversation()
        dao.updateLines(line.noteId, listOf(Triple(line.id, "ek mobile", ConversationSegment.BY_YOU))) { lines -> lines.single().correctedText!! }
        assertEquals("ek mobile", dao.segment(line.id)?.correctedText)
        assertEquals("ek mobile", noteText())
    }

    @Test
    fun `the fix list doesn't overwrite a correction made while it was thinking`() = runBlocking {
        val line = conversation()
        dao.updateLines(line.noteId, listOf(Triple(line.id, "ek phone", ConversationSegment.BY_YOU))) { it.single().correctedText!! }
        // Worked out from the line as it was before that.
        dao.updateFixListLines(line.noteId, listOf(Triple(line.id, "ek mobile", ConversationSegment.BY_FIX_LIST)), { lines, events -> Checked.of(lines, events) { it.text } }) { it.single().correctedText!! }
        assertEquals("ek phone", dao.segment(line.id)?.correctedText)
        assertEquals("ek phone", noteText())
    }

    @Test
    fun `a correction cut off before the note's text leaves the line as it was`() {
        val line = conversation()
        assertThrows(Cut::class.java) {
            runBlocking { dao.updateLines(line.noteId, listOf(Triple(line.id, "ek mobile", ConversationSegment.BY_YOU))) { throw Cut() } }
        }
        assertEquals(line, runBlocking { dao.segment(line.id) })
        assertEquals("old text", noteText())
    }

    @Test
    fun `so do a new speaker and a split`() {
        val line = conversation()
        assertThrows(Cut::class.java) { runBlocking { dao.updateSpeaker(line.noteId, line.id, 2) { throw Cut() } } }
        assertThrows(Cut::class.java) { runBlocking { dao.replaceLines(line.noteId, listOf(line.id), listOf(line.copy(id = 0))) { throw Cut() } } }
        assertEquals(listOf(line), runBlocking { dao.segments(line.noteId) })
        assertEquals("old text", noteText())
    }
}
