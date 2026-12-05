package app.trace.android.data

import androidx.room.RoomRawQuery
import app.trace.android.search.KeywordSearch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow

/**
 * The one place that reads and writes notes. Both the notes screen and the
 * "Save to Trace" popup go through it, so the rules live here once:
 * text is trimmed, empty text never becomes a note, edits get a timestamp.
 *
 * `appScope` belongs to the whole app (see TraceApplication). Every write runs
 * there, so it finishes even if the screen that asked for it closes a moment
 * later. That matters for the popup, which closes right after you tap Undo.
 */
class NoteRepository(
    private val dao: NoteDao,
    private val appScope: CoroutineScope,
) {

    /** What happened to an edit. `enum class` = a Java enum. */
    enum class EditResult { UNCHANGED, SAVED, DELETED }

    /** Every note, newest first; emits again after every change. */
    fun observeAll(): Flow<List<Note>> = dao.observeAll()

    /**
     * Notes containing every one of [words] (from KeywordSearch.words),
     * newest first; emits again after every change. No words = every note.
     */
    fun search(words: List<String>): Flow<List<Note>> {
        if (words.isEmpty()) return observeAll()
        val (sql, args) = KeywordSearch.sql(words) // "destructuring": a data class split into its parts
        // The lambda binds each `?` in the SQL to its value; positions start at 1, as in JDBC.
        return dao.search(RoomRawQuery(sql) { statement ->
            args.forEachIndexed { index, arg -> statement.bindText(index + 1, arg) }
        })
    }

    suspend fun allOldestFirst(): List<Note> = dao.getAllOldestFirst()

    /**
     * Saves [text] as a new text note and returns it (with its new id),
     * or returns null if the text is empty after trimming.
     */
    suspend fun addText(text: String): Note? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null

        val note = Note(text = trimmed, createdAt = System.currentTimeMillis(), type = NoteType.TEXT)
        val id = write { dao.insert(note) }
        // copy() = a new Note with the same values except the ones named.
        return note.copy(id = id)
    }

    /**
     * Saves an edit of [note]. Emptying a note's text deletes the note
     * (the caller offers Undo, which puts the original back).
     */
    suspend fun saveEdit(note: Note, newText: String): EditResult {
        val trimmed = newText.trim()
        // `when` without a subject = an if / else-if chain that returns a value.
        return when {
            trimmed == note.text -> EditResult.UNCHANGED
            trimmed.isEmpty() -> {
                delete(note)
                EditResult.DELETED
            }
            else -> {
                write { dao.updateText(note.id, trimmed, editedAt = System.currentTimeMillis()) }
                EditResult.SAVED
            }
        }
    }

    suspend fun delete(note: Note) {
        write { dao.deleteById(note.id) }
    }

    /** Undo for delete: puts the note back with its original id and dates. */
    suspend fun restore(note: Note) {
        write { dao.insert(note) }
    }

    /**
     * Runs [block] in the app-wide scope and waits for its result.
     *
     * `<T>` = a generic type, as in Java: whatever [block] returns.
     * `async` starts the work in appScope; `await()` waits for it. If the
     * caller is cancelled (its screen closed), only the waiting stops; the
     * write itself carries on to the end.
     */
    private suspend fun <T> write(block: suspend () -> T): T = appScope.async { block() }.await()
}
