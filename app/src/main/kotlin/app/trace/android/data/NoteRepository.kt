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
 *
 * [onDeleted] / [onRestored]: told the note's id after a delete or its Undo (the app cancels and
 * restores the note's reminder there).
 */
class NoteRepository(
    private val dao: NoteDao,
    private val appScope: CoroutineScope,
    private val onDeleted: (Long) -> Unit = {},
    private val onRestored: (Long) -> Unit = {},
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
     * Saves a new voice note whose audio is already in `files/voice/[audioFile]`.
     * Its text stays empty until [setTranscript] fills it in. Returns the note.
     */
    suspend fun addVoice(audioFile: String, durationMs: Long, createdAt: Long): Note {
        val note = Note(
            text = "",
            createdAt = createdAt,
            type = NoteType.VOICE,
            audioFile = audioFile,
            audioDurationMs = durationMs,
            transcriptPending = true,
        )
        val id = write { dao.insert(note) }
        return note.copy(id = id)
    }

    /** The next voice note to transcribe (oldest first), or null. */
    suspend fun nextPendingTranscript(): Note? = dao.oldestPendingTranscript()

    fun observePendingTranscripts(): Flow<Int> = dao.observePendingTranscripts()

    suspend fun setTranscript(id: Long, text: String) {
        write { dao.setTranscript(id, text.trim()) }
    }

    suspend fun allAudioFiles(): Set<String> = dao.allAudioFiles().toSet()

    /**
     * Saves a new screenshot note whose image is already in `files/screenshots/[imageFile]`.
     * [text] is what OCR read (may be empty: a photo without words is still a note).
     */
    suspend fun addScreenshot(imageFile: String, imageHash: String, text: String, createdAt: Long, sourceApp: String?): Note {
        val note = Note(
            text = text.trim(),
            createdAt = createdAt,
            type = NoteType.SCREENSHOT,
            imageFile = imageFile,
            imageHash = imageHash,
            sourceApp = sourceApp,
        )
        val id = write { dao.insert(note) }
        return note.copy(id = id)
    }

    suspend fun hasImageHash(hash: String): Boolean = dao.hasImageHash(hash)

    /**
     * Adds the image already stored as `files/screenshots/[imageFile]` to the text note [id], after its other
     * images (decisions 370, 624). [imageText] is what OCR read in it, kept apart from the typed text; blank
     * becomes null. False when the note is gone or is a screenshot.
     */
    suspend fun attachImage(id: Long, imageFile: String, imageHash: String, imageText: String): Boolean =
        write { dao.addImage(id, imageFile, imageHash, imageText.trim().ifEmpty { null }, System.currentTimeMillis()) } != null

    /** Takes one image off the text note [noteId]; the typed text and the other images stay. */
    suspend fun removeImage(noteId: Long, imageId: Long) {
        write { dao.removeImage(noteId, imageId) }
    }

    /** Moves one image of [noteId] one place earlier (by = -1) or later (by = +1), decision 626. */
    suspend fun moveImage(noteId: Long, imageId: Long, by: Int) {
        write { dao.moveImage(noteId, imageId, by) }
    }

    /** A note's attached images in order; emits again after every change. */
    fun observeImages(noteId: Long): Flow<List<NoteImage>> = dao.observeImages(noteId)

    /** Every note's attached images, grouped by note id, each list in order (for the Markdown export). */
    suspend fun allImagesByNote(): Map<Long, List<NoteImage>> = dao.allImages().groupBy { it.noteId }

    suspend fun allImageFiles(): Set<String> = dao.allImageFiles().toSet()

    /**
     * Saves an edit of [note]: its text and, when given, its title ([newTitle], cleaned by NoteTitle.clean;
     * the default keeps the title it has). Emptying a note's text deletes the note, unless it still has a
     * title, an image or a recording (the caller offers Undo, which puts the original back).
     */
    suspend fun saveEdit(note: Note, newText: String, newTitle: String? = note.title, force: Boolean = false): EditResult {
        val trimmed = newText.trim()
        // "" stays "" (a screenshot whose Gemma title you cleared, decision 622); anything else is cleaned.
        val title = if (newTitle == "") "" else NoteTitle.clean(newTitle)
        val textChanged = force || trimmed != note.text
        val titleChanged = force || title != note.title
        // `when` without a subject = an if / else-if chain that returns a value.
        return when {
            // A voice note without its transcript yet can't be edited (the editor
            // is read-only then); this is a second safety net.
            note.transcriptPending -> EditResult.UNCHANGED
            !textChanged && !titleChanged -> EditResult.UNCHANGED
            // Emptying a screenshot's text keeps the note: the image is its content. So does a title, and a
            // recording: emptying its transcript used to delete the audio too (decision 803).
            trimmed.isEmpty() && note.imageFile == null && note.audioFile == null && title.isNullOrBlank() -> {
                delete(note)
                EditResult.DELETED
            }
            else -> {
                write {
                    dao.saveEdit(
                        note.id,
                        text = trimmed.takeIf { textChanged },
                        title = title,
                        setTitle = titleChanged,
                        editedAt = System.currentTimeMillis(),
                    )
                }
                EditResult.SAVED
            }
        }
    }

    /**
     * Saves what's typed in a note that stays open: Trace left the screen (decision 320). Like [saveEdit],
     * except an emptied note is left as it was instead of deleted; only going back decides that. [force]: write it
     * even if [note] already says the same (an earlier save may not be visible in it yet, decision 850).
     */
    suspend fun saveDraft(note: Note, newText: String, newTitle: String? = note.title, force: Boolean = false): EditResult =
        if (!keepsDraft(note, newText, newTitle)) EditResult.UNCHANGED
        else saveEdit(note, newText, newTitle, force)

    /**
     * A deleted note's images, kept for its Undo (decision 624): deleting the note deletes their rows
     * (CASCADE), and [restore] gets only the Note back. In memory only, like the snackbar's Undo itself.
     */
    private val deletedImages = java.util.concurrent.ConcurrentHashMap<Long, List<NoteImage>>()

    suspend fun delete(note: Note) {
        write {
            val images = dao.imagesOfNote(note.id)
            if (images.isNotEmpty()) deletedImages[note.id] = images
            dao.deleteById(note.id)
        }
        onDeleted(note.id)
    }

    /**
     * The bin on an open note: what you had typed is saved first, so Undo brings that back too (decision 804).
     * Returns the note as it was deleted, for [restore].
     */
    suspend fun deleteOpen(note: Note, text: String, title: String?, before: Note = note, force: Boolean = false): Note {
        saveDraft(note, text, title, force)
        val latest = dao.notesByIds(listOf(note.id)).firstOrNull() ?: note
        delete(latest)
        // Emptied first: what's saved may be a half-deleted text from a pause, so Undo gives the text from before.
        return if (keepsDraft(note, text, title)) latest else latest.copy(text = before.text, title = before.title)
    }

    /** Undo for delete: puts the note back with its original id and dates. */
    suspend fun restore(note: Note) {
        write {
            dao.insertWithImages(note, deletedImages[note.id].orEmpty())
            deletedImages.remove(note.id) // only now: if that failed, a second Undo still has the images
        }
        onRestored(note.id)
    }

    /**
     * Deletes [ids] in one go (decision 336) and returns what Undo needs to put them all back,
     * including a conversation's lines and correction history (the database deletes those with
     * the note). Each note's reminder is cancelled, as with [delete].
     */
    suspend fun deleteMany(ids: Collection<Long>): DeletedNotes {
        val deleted = write { dao.snapshotAndDelete(ids.distinct()) }
        deleted.notes.forEach { onDeleted(it.id) }
        return deleted
    }

    /** Undo for [deleteMany]: every note back with its id, dates, pin, lines and history. */
    suspend fun restoreMany(deleted: DeletedNotes) {
        if (deleted.notes.isEmpty()) return
        val ids = write { dao.restoreDeleted(deleted) }
        ids.forEach(onRestored)
    }

    /** Pins [ids] to the top of the home list (decision 335), or unpins them. Pinning keeps an earlier pin's time. */
    suspend fun setPinned(ids: Collection<Long>, pinned: Boolean) {
        val list = ids.distinct()
        if (list.isEmpty()) return
        write { if (pinned) dao.pin(list, System.currentTimeMillis()) else dao.unpin(list) }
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

    companion object {
        /** Does [saveDraft] write this? Not when nothing would be left of the note. */
        fun keepsDraft(note: Note, text: String, title: String?): Boolean =
            text.isNotBlank() || note.imageFile != null || !title.isNullOrBlank()
    }
}
