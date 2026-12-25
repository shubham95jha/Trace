package app.trace.android.tasks

import app.trace.android.data.Task
import app.trace.android.data.TaskDao
import app.trace.android.data.TaskNoteRow
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The tasks repository with an in-memory DAO: making tasks from lines and keeping line and task ticked together. */
class TasksTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val written = ZonedDateTime.of(2026, 12, 22, 21, 0, 0, 0, zone).toInstant().toEpochMilli()

    private class FakeDao : TaskDao {
        val tasks = linkedMapOf<Long, Task>()
        val notes = linkedMapOf<Long, TaskNoteRow>()
        private var nextId = 1L
        override suspend fun insert(task: Task): Long {
            val id = if (task.id != 0L) task.id else nextId++
            tasks[id] = task.copy(id = id)
            return id
        }
        override suspend fun update(task: Task) { tasks[task.id] = task }
        override suspend fun delete(id: Long) { tasks.remove(id) }
        override suspend fun get(id: Long) = tasks[id]
        override fun observeOpen(): Flow<List<Task>> = flowOf(tasks.values.filter { !it.done })
        override suspend fun open() = tasks.values.filter { !it.done }
        override fun observeDoneSince(sinceMs: Long): Flow<List<Task>> = flowOf(emptyList())
        override fun observeForNote(noteId: Long): Flow<List<Task>> = flowOf(tasks.values.filter { it.noteId == noteId })
        override suspend fun forNote(noteId: Long) = tasks.values.filter { it.noteId == noteId }
        override suspend fun withRemindersAfter(now: Long) = tasks.values.filter { !it.done && (it.remindAt ?: 0) > now }
        override suspend fun all() = tasks.values.toList()
        override fun observeAll(): Flow<List<Task>> = flowOf(tasks.values.toList())
        override suspend fun maxPosition() = tasks.values.maxOfOrNull { it.position } ?: 0
        var readTakes = 0L
        override suspend fun note(id: Long) = notes[id].also { if (readTakes > 0) kotlinx.coroutines.delay(readTakes) }
        override suspend fun setNoteText(id: Long, text: String, editedAt: Long) { notes[id] = notes.getValue(id).copy(text = text) }
        override fun observeTextNotesSince(sinceMs: Long): Flow<List<TaskNoteRow>> = flowOf(notes.values.toList())
        override fun observeLinkedNotes(): Flow<List<TaskNoteRow>> = flowOf(notes.values.filter { n -> tasks.values.any { it.noteId == n.id && it.lineText != null } })
    }

    private val dao = FakeDao()
    private val changed = mutableListOf<Long>()
    private val tasks = Tasks(dao, CoroutineScope(Dispatchers.Unconfined), now = { written + 1000 }, zone = { zone }, onChanged = { id, _ -> changed += id })

    @Test
    fun twoTicksAtTheSameMoment_bothReachTheNote() = runBlocking {
        val text = "tasks\n[ ] milk\n[ ] eggs"
        dao.notes[7] = TaskNoteRow(7, text, written)
        tasks.makeFromList(7, text, written)
        dao.readTakes = 30
        val (milk, eggs) = dao.tasks.values.toList()
        listOf(async { tasks.setDone(milk, true) }, async { tasks.setDone(eggs, true) }).awaitAll()
        assertEquals("tasks\n[x] milk\n[x] eggs", dao.notes.getValue(7).text)
    }

    @Test
    fun makeFromList_twice_makesNoSecondTasks() = runBlocking {
        val text = "tasks\n[ ] 10.30 am dentist\n[ ] 1. Buy milk"
        dao.notes[7] = TaskNoteRow(7, text, written)
        assertEquals(2, tasks.makeFromList(7, text, written))
        assertEquals(0, tasks.makeFromList(7, text, written))
        assertEquals(2, dao.tasks.size)
        tasks.setDone(dao.tasks.values.first(), true)
        assertEquals("tasks\n[x] 10.30 am dentist\n[ ] 1. Buy milk", dao.notes.getValue(7).text)
    }

    @Test
    fun savingAnOlderCopy_keepsTheTickMadeMeanwhile() = runBlocking {
        val open = tasks.add("call bank")!!
        tasks.setDone(open, true) // "Done" on its notification, with the dialog open
        tasks.update(open.copy(title = "call the bank"))
        val now = dao.tasks.getValue(open.id)
        assertTrue(now.done)
        assertEquals("call the bank", now.title)
    }

    @Test
    fun makeFromLine_takesTheListsDay_andTickingTheTaskTicksTheLine() = runBlocking {
        val text = "task for tomorrow\n[ ] get external drive\n[ ] call bank"
        dao.notes[7] = TaskNoteRow(7, text, written)
        val task = tasks.makeFromLine(7, text, written, "[ ] get external drive")!!
        assertEquals("get external drive", task.title)
        assertEquals(LocalDate.of(2026, 12, 23).toString(), task.dueDay)
        // Making it again gives the same task back.
        assertEquals(task.id, tasks.makeFromLine(7, text, written, "[ ] get external drive")!!.id)
        assertEquals(1, dao.tasks.size)

        tasks.setDone(task, true)
        assertEquals("task for tomorrow\n[x] get external drive\n[ ] call bank", dao.notes[7]!!.text)
        assertTrue(changed.contains(task.id))
    }

    @Test
    fun tickingTheLine_ticksTheTask_andALooseLinkTicksOnlyTheTask() = runBlocking {
        val text = "Aaj ke kaam\n[ ] milk\n[ ] bank"
        dao.notes[3] = TaskNoteRow(3, text, written)
        assertEquals(2, tasks.makeFromList(3, text, written))
        assertEquals(0, tasks.makeFromList(3, text, written)) // nothing left unlinked

        val ticked = "Aaj ke kaam\n[x] milk\n[ ] bank"
        tasks.noteTextChanged(3, text, ticked)
        assertTrue(dao.tasks.values.single { it.title == "milk" }.done)
        assertFalse(dao.tasks.values.single { it.title == "bank" }.done)

        // The "bank" line was edited: ticking its task leaves the note alone.
        dao.notes[3] = TaskNoteRow(3, "Aaj ke kaam\n[x] milk\n[ ] bank (HDFC)", written)
        tasks.setDone(dao.tasks.values.single { it.title == "bank" }, true)
        assertEquals("Aaj ke kaam\n[x] milk\n[ ] bank (HDFC)", dao.notes[3]!!.text)
        assertTrue(dao.tasks.values.single { it.title == "bank" }.done)
    }

    @Test
    fun aReminderWithoutADay_givesTheTaskItsDay_andDeleteCanBeUndone() = runBlocking {
        val at = ZonedDateTime.of(2026, 12, 25, 18, 0, 0, 0, zone).toInstant().toEpochMilli()
        val task = tasks.add("  Wrap  gifts ", remindAt = at)!!
        assertEquals("Wrap gifts", task.title)
        assertEquals("2026-12-25", task.dueDay)
        tasks.delete(task)
        assertTrue(dao.tasks.isEmpty())
        tasks.restore(task)
        assertEquals(task, dao.tasks[task.id])
        assertEquals(null, tasks.add("   "))
    }
}
