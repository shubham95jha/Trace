package app.trace.android.tasks

import app.trace.android.checklist.Checklist
import app.trace.android.data.Task
import app.trace.android.data.TaskDao
import app.trace.android.data.TaskNoteRow
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * What screens, the widget and notifications use to read and change tasks (decisions 660–667).
 *
 * Writes run in the app's own scope ([appScope]), like NoteRepository's, so leaving a screen mid-save never cancels
 * one. [onChanged] runs after every change with the task as it is now (null after a delete): reminders are booked
 * or cancelled there, and the widget redrawn. [now] and [zone] are the clock (tests pass their own).
 */
class Tasks(
    private val dao: TaskDao,
    private val appScope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    var onChanged: (id: Long, task: Task?) -> Unit = { _, _ -> },
    /** A linked note line was ticked by a task: for the timeline's tick times (decision 604). */
    private val onNoteLineTicked: (noteId: Long, before: String, after: String, mark: Int) -> Unit = { _, _, _, _ -> },
) {
    fun observeOpen(): Flow<List<Task>> = dao.observeOpen()

    fun observeDoneSince(sinceMs: Long): Flow<List<Task>> = dao.observeDoneSince(sinceMs)

    fun observeForNote(noteId: Long): Flow<List<Task>> = dao.observeForNote(noteId)

    fun observeAll(): Flow<List<Task>> = dao.observeAll()

    fun observeRecentTextNotes(sinceMs: Long): Flow<List<TaskNoteRow>> = dao.observeTextNotesSince(sinceMs)

    /** Linked notes (id, text, creation time), for "Line changed in note" (decision 726). */
    fun observeLinkedNotes(): Flow<List<TaskNoteRow>> = dao.observeLinkedNotes()

    suspend fun get(id: Long): Task? = dao.get(id)

    suspend fun open(): List<Task> = dao.open()

    suspend fun all(): List<Task> = dao.all()

    /** A new task. A reminder with no day gives the task its day (decision 676). Returns it with its id. */
    suspend fun add(
        title: String,
        dueDay: LocalDate? = null,
        remindAt: Long? = null,
        noteId: Long? = null,
        noteCreatedAt: Long? = null,
        lineText: String? = null,
    ): Task? {
        val clean = title.trim().replace(Regex("\\s+"), " ").take(TaskRules.MAX_TITLE)
        if (clean.isEmpty()) return null
        return write {
            val at = now()
            val day = dueDay ?: remindAt?.let { java.time.Instant.ofEpochMilli(it).atZone(zone()).toLocalDate() }
            val task = Task(
                title = clean, dueDay = day?.toString(), remindAt = remindAt, noteId = noteId,
                noteCreatedAt = noteCreatedAt, lineText = lineText, createdAt = at, updatedAt = at,
                position = dao.maxPosition() + 1,
            )
            task.copy(id = dao.insert(task)).also { onChanged(it.id, it) }
        }
    }

    /**
     * Title, day or reminder changed. Only those are taken from [task]: it may be older than the saved one, e.g. ticked
     * from its notification while the dialog was open. A reminder set on a task without a day gives it that day. */
    suspend fun update(task: Task) {
        write {
            val current = dao.get(task.id) ?: return@write // deleted meanwhile
            val day = task.dueDay ?: task.remindAt?.let { java.time.Instant.ofEpochMilli(it).atZone(zone()).toLocalDate().toString() }
            val changed = current.copy(title = task.title, dueDay = day, remindAt = task.remindAt, updatedAt = now())
            dao.update(changed)
            onChanged(changed.id, changed)
        }
    }

    /**
     * Ticks or unticks [task]; its linked checklist line in the note follows (decision 663). A loose link (the line
     * was edited or deleted) ticks only the task.
     */
    suspend fun setDone(task: Task, done: Boolean) {
        write {
            val current = dao.get(task.id) ?: return@write
            if (current.done == done) return@write
            val at = now()
            val changed = current.copy(done = done, doneAt = if (done) at else null, updatedAt = at)
            dao.update(changed)
            syncLine(changed)
            onChanged(changed.id, changed)
        }
    }

    /** Held from reading a note's text to saving it with one more tick: of two ticks at the same moment, neither is lost. */
    val lineLock = Mutex()

    private suspend fun syncLine(task: Task): Unit = lineLock.withLock {
        val noteId = task.noteId ?: return
        val lineText = task.lineText ?: return
        val note = dao.note(noteId)?.takeIf { task.noteCreatedAt == null || it.createdAt == task.noteCreatedAt } ?: return
        val mark = TaskRules.boxToSet(note.text, lineText, task.done)?.mark ?: return
        val after = Checklist.toggle(note.text, mark)
        dao.setNoteText(noteId, after, now())
        onNoteLineTicked(noteId, note.text, after, mark)
    }

    /**
     * A box was ticked in note [noteId] (its text went from [before] to [after]): tasks linked to a line whose box
     * changed follow it (decision 663).
     */
    suspend fun noteTextChanged(noteId: Long, before: String, after: String) {
        if (before == after) return
        write {
            for (task in dao.forNote(noteId)) {
                val lineText = task.lineText ?: continue
                val wasBox = TaskRules.findLine(before, lineText)?.box ?: continue
                val box = TaskRules.findLine(after, lineText)?.box ?: continue
                if (box.checked == wasBox.checked || box.checked == task.done) continue
                val at = now()
                val changed = task.copy(done = box.checked, doneAt = if (box.checked) at else null, updatedAt = at)
                dao.update(changed)
                onChanged(changed.id, changed)
            }
        }
    }

    /** Deletes [task]; returns it for Undo ([restore] puts it back with the same id). */
    suspend fun delete(task: Task): Task {
        write {
            dao.delete(task.id)
            onChanged(task.id, null)
        }
        return task
    }

    suspend fun restore(task: Task) {
        write {
            dao.insert(task)
            onChanged(task.id, task)
        }
    }

    /**
     * "Make task" on a line of note [noteId] (decision 664): its words are the title, its day the note's task-list
     * day (if any). A line that already has its task gives that task back instead of a second one.
     */
    suspend fun makeFromLine(noteId: Long, noteText: String, noteCreatedAt: Long, line: String): Task? {
        val title = TaskRules.titleFromLine(line)
        if (title.isEmpty()) return null
        dao.forNote(noteId).firstOrNull { it.lineText != null && TaskRules.titleFromLine(it.lineText) == title }?.let { return it }
        val box = TaskRules.findLine(noteText, line)?.box
        val task = add(
            title,
            dueDay = TaskRules.dueDayFromNote(noteId, noteText, noteCreatedAt, zone()),
            noteId = noteId,
            noteCreatedAt = noteCreatedAt,
            lineText = title,
        ) ?: return null
        // A line ticked already makes a done task.
        if (box?.checked == true) setDone(task, true)
        return task
    }

    /** ⋮ → "Make tasks from this list" (decision 664): every open box not linked yet. Returns how many were made. */
    suspend fun makeFromList(noteId: Long, noteText: String, noteCreatedAt: Long): Int {
        val linked = dao.forNote(noteId).mapNotNull { it.lineText?.let(TaskRules::titleFromLine) }.toSet()
        val lines = Checklist.lines(noteText).filter { it.box?.checked == false }
            .map { noteText.substring(it.start, it.end) }
            .filter { TaskRules.titleFromLine(it).let { t -> t.isNotEmpty() && t !in linked } }
            .distinctBy(TaskRules::titleFromLine)
        for (line in lines) makeFromLine(noteId, noteText, noteCreatedAt, line)
        return lines.size
    }

    /** Open boxes in a checklist note that no task links to yet: what "Make tasks from this list" would make. */
    fun unlinkedOpenBoxes(noteText: String, tasks: List<Task>): Int {
        val linked = tasks.mapNotNull { it.lineText?.let(TaskRules::titleFromLine) }.toSet()
        return Checklist.lines(noteText).filter { it.box?.checked == false }
            .map { TaskRules.titleFromLine(noteText.substring(it.start, it.end)) }
            .filter { it.isNotEmpty() && it !in linked }.distinct().size
    }

    private suspend fun <T> write(block: suspend () -> T): T = appScope.async { block() }.await()
}
