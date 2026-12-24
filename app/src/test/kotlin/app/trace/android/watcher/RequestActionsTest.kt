package app.trace.android.watcher

import android.content.Context
import android.content.ContextWrapper
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import app.trace.android.data.TestDatabase
import app.trace.android.data.TraceDatabase
import app.trace.android.tasks.Tasks
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The review list's buttons and their Undo, on real SQLite databases on the PC (inbox.db and trace.db). */
class RequestActionsTest {
    private val inboxFile = TestDatabase()
    private val notesFile = TestDatabase()
    private val inbox = open(InboxDatabase::class.java, inboxFile)
    private val notes = open(TraceDatabase::class.java, notesFile)
    private val dao = inbox.requestDao()
    private val zone = ZoneId.of("Asia/Kolkata")
    private val now = LocalDateTime.of(2026, 12, 23, 21, 0).atZone(zone).toInstant().toEpochMilli()
    private val tasks = Tasks(notes.taskDao(), CoroutineScope(Dispatchers.IO), now = { now }, zone = { zone })
    private val actions = RequestActions(dao, tasks, now = { now }, zone = { zone })

    @After
    fun close() {
        inbox.close(); notes.close()
        inboxFile.close(); notesFile.close()
    }

    private fun waiting(): RequestItem = runBlocking {
        val item = RequestItem(
            dedupeKey = "k", packageName = "com.whatsapp", conversation = "Family", sender = "Mummy", text = "kal mithai le aana", kind = "TASK",
            receivedAt = now - 1000, isGroup = true, aiLabel = "FOR_YOU", aiReason = "Asks you to bring sweets", aiTodo = "Buy sweets",
        )
        dao.byId(dao.insert(item))!!
    }

    private fun stored(item: RequestItem) = runBlocking { dao.byId(item.id)!! }

    @Test
    fun `make task - on the message's day, and the words leave the inbox`() = runBlocking {
        val item = waiting()
        val task = actions.makeTask(item)!!
        assertEquals("Buy sweets (Mummy)", task.title)
        assertEquals("2026-12-24", task.dueDay)
        assertEquals(listOf(task), tasks.all())
        assertTrue(dao.pending().isEmpty())
        val row = stored(item)
        assertEquals(RequestStatus.SAVED, row.status)
        assertEquals(listOf("", "", "", null, null), listOf(row.text, row.sender, row.conversation, row.aiReason, row.aiTodo))
    }

    @Test
    fun `another day, or none, keeps what was changed on the Tasks screen`() = runBlocking {
        val task = actions.makeTask(waiting())!!
        tasks.update(task.copy(title = "Buy two boxes of sweets"))
        val moved = actions.setDay(task, LocalDate.of(2026, 12, 26))!!
        assertEquals("Buy two boxes of sweets" to "2026-12-26", moved.title to moved.dueDay)
        assertNull(actions.setDay(moved, null)!!.dueDay)
        tasks.delete(moved)
        assertNull(actions.setDay(moved, LocalDate.of(2026, 12, 26)))
    }

    @Test
    fun `undo of a task brings the request back whole and takes the task away`() = runBlocking {
        val item = waiting()
        assertTrue(actions.undoTask(item, actions.makeTask(item)!!))
        assertEquals(item, stored(item))
        assertTrue(tasks.all().isEmpty())
    }

    @Test
    fun `undo after the watcher was turned off brings nothing back`() = runBlocking {
        val item = waiting()
        val task = actions.makeTask(item)!!
        dao.deleteAll()
        assertFalse(actions.undoTask(item, task))
        assertNull(dao.byId(item.id))
        assertEquals(1, tasks.all().size)
    }

    @Test
    fun `done wipes the words, and undo brings them back`() = runBlocking {
        val item = waiting()
        actions.done(item)
        assertEquals(RequestStatus.DONE to "", stored(item).let { it.status to it.text })
        assertTrue(actions.undoDone(item))
        assertEquals(item, stored(item))
    }

    @Test
    fun `not for me with the filter on teaches it, and undo unteaches it`() = runBlocking {
        val item = waiting()
        val example = actions.notForMe(item, filterOn = true)
        assertEquals(item.copy(userLabel = "CONVERSATION"), stored(item))
        val kept = inboxFile.query("SELECT text, label, aiLabel FROM triage_examples").rows.single()
        assertEquals(listOf(item.text, "CONVERSATION", "FOR_YOU"), listOf(kept["text"], kept["label"], kept["aiLabel"]))
        assertTrue(actions.undoNotForMe(item, example))
        assertEquals(item, stored(item))
        assertEquals(0, inboxFile.count("triage_examples"))
    }

    @Test
    fun `not for me with the filter off keeps no words, and undo brings them back`() = runBlocking {
        val item = waiting()
        assertNull(actions.notForMe(item, filterOn = false))
        assertEquals(RequestStatus.DISMISSED to "", stored(item).let { it.status to it.text })
        assertEquals(0, inboxFile.count("triage_examples"))
        assertTrue(actions.undoNotForMe(item, null))
        assertEquals(item, stored(item))
    }

    @Test
    fun `what the taps leave behind is enough to count them`() = runBlocking {
        val item = waiting()
        actions.done(item)
        // The words are gone; what was decided about it stays until the row goes, two days later.
        assertEquals(Triple(RequestStatus.DONE, "FOR_YOU", now), stored(item).let { Triple(it.status, it.aiLabel, it.resolvedAt) })
        dao.deleteResolvedBefore(WatchRules.resolvedCutoff(now + 49 * 3_600_000L))
        assertNull(dao.byId(item.id))
    }

    @Test
    fun `a handled request keeps its place in the list`() {
        val a = waiting()
        val b = a.copy(id = a.id + 1, receivedAt = a.receivedAt + 1)
        val c = a.copy(id = a.id + 2, receivedAt = a.receivedAt + 2)
        val done = HandledRequest(b, HandledRequest.What.TASK)
        // The database may still list b for a moment, or not any more: one row either way.
        for (forYou in listOf(listOf(a, b, c), listOf(a, c))) {
            assertEquals(
                listOf(ReviewRow.Waiting(a), ReviewRow.Handled(done), ReviewRow.Waiting(c)),
                ReviewRow.rows(forYou, mapOf(b.id to done)),
            )
        }
    }

    /** Room's own code on the PC's SQLite, as in CorrectionsInOneStepTest. */
    private fun <T : RoomDatabase> open(type: Class<T>, file: TestDatabase): T {
        val context = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
        }
        return Room.inMemoryDatabaseBuilder(context, type)
            .setDriver(PcDriver(file))
            .setQueryCoroutineContext(Dispatchers.IO)
            .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
            .allowMainThreadQueries()
            .build()
    }

    /** Gives Room the PC's SQLite, and tells it whether a transaction is open. */
    private class PcDriver(private val file: TestDatabase) : SQLiteDriver {
        override fun open(fileName: String): SQLiteConnection = object : SQLiteConnection by file.connection {
            private var open = false
            override fun inTransaction() = open
            override fun prepare(sql: String): SQLiteStatement {
                val statement = file.connection.prepare(sql)
                val first = sql.trim().substringBefore(' ').uppercase()
                // Read now: Room uses a statement again, and the PC's SQLite can't name its columns by then.
                val columns = if (first in setOf("SELECT", "WITH")) List(statement.getColumnCount()) { statement.getColumnName(it) } else null
                return object : SQLiteStatement by statement {
                    override fun getColumnCount() = columns?.size ?: statement.getColumnCount()
                    override fun getColumnName(index: Int) = columns?.get(index) ?: statement.getColumnName(index)
                    override fun step() = statement.step().also {
                        when (first) {
                            "BEGIN" -> open = true
                            "COMMIT", "END" -> open = false
                            "ROLLBACK" -> if (" TO " !in sql.uppercase()) open = false
                        }
                    }
                }
            }
        }
    }
}
