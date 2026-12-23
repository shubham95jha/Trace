package app.trace.android.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/**
 * A task (database version 15, decision 660): something to do, apart from notes. Design:
 * docs/design/tasks-and-reminders.md.
 *
 * - [dueDay]: the day it is for, "2026-12-23" (ISO, so text order = date order), or null for "no date".
 *   A day, not a time (decision 676); a time comes only from [remindAt].
 * - [remindAt]: its reminder, ms since 1970 (decision 661); null = none. Backed up with the task.
 * - [noteId] + [noteCreatedAt]: the note it was made from, if any. No foreign key (decision 675): deleting a
 *   note has an Undo that brings the same id back, and a foreign key would lose the link. [noteCreatedAt] tells
 *   a different note that later got the same id (after a restore) from the real one.
 * - [lineText]: the checklist line's words when it was linked (decision 663). The line is found again by them.
 * - [position]: order inside a day; for now the creation order.
 */
@Entity(tableName = "tasks", indices = [Index("done", "dueDay"), Index("noteId")])
data class Task(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val done: Boolean = false,
    val doneAt: Long? = null,
    val dueDay: String? = null,
    val remindAt: Long? = null,
    val noteId: Long? = null,
    val noteCreatedAt: Long? = null,
    val lineText: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val position: Long = 0,
)

@Dao
interface TaskDao {

    @Insert
    suspend fun insert(task: Task): Long

    @Update
    suspend fun update(task: Task)

    @Query("DELETE FROM tasks WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT * FROM tasks WHERE id = :id")
    suspend fun get(id: Long): Task?

    /** Open tasks: dated ones by day, then those without a date; inside a day, in [Task.position] order. */
    @Query("SELECT * FROM tasks WHERE done = 0 ORDER BY dueDay IS NULL, dueDay, position, createdAt, id")
    fun observeOpen(): Flow<List<Task>>

    @Query("SELECT * FROM tasks WHERE done = 0 ORDER BY dueDay IS NULL, dueDay, position, createdAt, id")
    suspend fun open(): List<Task>

    /** Done tasks ticked since [sinceMs], newest first (the Tasks screen's "Done"). */
    @Query("SELECT * FROM tasks WHERE done = 1 AND doneAt >= :sinceMs ORDER BY doneAt DESC, id DESC")
    fun observeDoneSince(sinceMs: Long): Flow<List<Task>>

    /** Tasks made from note [noteId] (its lines show a link mark; ticking a line ticks its task). */
    @Query("SELECT * FROM tasks WHERE noteId = :noteId ORDER BY id")
    fun observeForNote(noteId: Long): Flow<List<Task>>

    @Query("SELECT * FROM tasks WHERE noteId = :noteId ORDER BY id")
    suspend fun forNote(noteId: Long): List<Task>

    /** Every task with a reminder still to ring after [now], to book them again after a restore or an update. */
    @Query("SELECT * FROM tasks WHERE done = 0 AND remindAt > :now")
    suspend fun withRemindersAfter(now: Long): List<Task>

    /** Everything, oldest first (export, Ask, timeline). */
    @Query("SELECT * FROM tasks ORDER BY createdAt, id")
    suspend fun all(): List<Task>

    @Query("SELECT * FROM tasks ORDER BY createdAt, id")
    fun observeAll(): Flow<List<Task>>

    @Query("SELECT COALESCE(MAX(position), 0) FROM tasks")
    suspend fun maxPosition(): Long

    // ---- the notes side of a link (decision 663); here so NoteDao and its test fake stay as they are ----

    /** A linked note's text and creation time; null when the note is gone. */
    @Query("SELECT id, text, createdAt FROM notes WHERE id = :id")
    suspend fun note(id: Long): TaskNoteRow?

    /** Ticking a task ticks its note line: the note's new text, as an edit (decision 663). */
    @Query("UPDATE notes SET text = :text, editedAt = :editedAt WHERE id = :id")
    suspend fun setNoteText(id: Long, text: String, editedAt: Long)

    /** The notes that tasks link a line to, for "Line changed in note" on the Tasks screen (decision 726). */
    @Query("SELECT id, text, createdAt FROM notes WHERE id IN (SELECT noteId FROM tasks WHERE noteId IS NOT NULL AND lineText IS NOT NULL)")
    fun observeLinkedNotes(): Flow<List<TaskNoteRow>>

    /** Typed notes written since [sinceMs], for "In your notes" (decision 667). */
    @Query("SELECT id, text, createdAt FROM notes WHERE type = 'TEXT' AND createdAt >= :sinceMs ORDER BY createdAt DESC")
    fun observeTextNotesSince(sinceMs: Long): Flow<List<TaskNoteRow>>
}

/** The few columns of a note that a task link needs. */
data class TaskNoteRow(val id: Long, val text: String, val createdAt: Long)
