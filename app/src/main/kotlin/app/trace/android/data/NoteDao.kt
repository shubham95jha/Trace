package app.trace.android.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.RoomRawQuery
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/**
 * DAO = Data Access Object: the list of database operations the app may do.
 * We only write the interface; Room generates the implementation at build
 * time and checks the SQL against the Note table. A typo in a column name
 * fails the build, not the app.
 *
 * The app doesn't call this directly any more: NoteRepository does, and adds
 * the rules (trimming, timestamps, empty = delete).
 */
@Dao
interface NoteDao {

    /**
     * All notes, newest first (id breaks ties within the same millisecond).
     *
     * Returns a Flow: a stream that emits the full list now, and again every
     * time the table changes. The screen never has to "refresh"; saving a note
     * makes the list update by itself.
     */
    @Query("SELECT * FROM notes ORDER BY createdAt DESC, id DESC")
    fun observeAll(): Flow<List<Note>>

    /** The newest few notes, for the home-screen widget's titles (decision 413). */
    @Query("SELECT * FROM notes ORDER BY createdAt DESC, id DESC LIMIT :limit")
    fun observeNewest(limit: Int): Flow<List<Note>>

    /**
     * Notes matching a keyword search, as a live Flow like [observeAll].
     *
     * A "raw" query: the SQL is built at run time (one `LIKE` per search word,
     * see KeywordSearch.sql), because a fixed @Query can't have a varying
     * number of conditions. The price: Room can't check this SQL at build time,
     * so KeywordSearchTest checks the SQL text and NoteSearchTest (on the
     * phone) runs it. `observedEntities` tells Room which table to watch, so
     * the results update when a note is added, edited or deleted.
     *
     * Only NoteRepository.search calls this, with SQL from KeywordSearch.
     */
    @RawQuery(observedEntities = [Note::class])
    fun search(query: RoomRawQuery): Flow<List<Note>>

    /** One-off read of every note, oldest first (for the Markdown export). */
    @Query("SELECT * FROM notes ORDER BY createdAt ASC, id ASC")
    suspend fun getAllOldestFirst(): List<Note>

    /**
     * `suspend` marks a function that can pause without blocking the thread
     * it was called from. Room runs the insert on a background thread and
     * resumes the caller when it's done. Returns the new row's id.
     *
     * If the note already has an id (undo puts a deleted note back), that id
     * is reused, so the note returns exactly as it was.
     */
    @Insert
    suspend fun insert(note: Note): Long

    /**
     * Changes only the text and the edit time. `:text` etc. are filled from
     * the parameters with the same names (Room checks they match).
     *
     * Deliberately not Room's @Update, which writes back EVERY column from a
     * Note object: an editor holding an old copy of a note would then undo
     * anything else that changed meanwhile (e.g. a future search index column).
     */
    // A screenshot's AI title (decision 376) was written from its old text: editing clears it, so it's written again.
    @Query("UPDATE notes SET text = :text, editedAt = :editedAt, summary = CASE WHEN type = 'SCREENSHOT' THEN NULL ELSE summary END WHERE id = :id")
    suspend fun updateText(id: Long, text: String, editedAt: Long)

    /** Sets the note's own title (decision 620); null = no title. Doesn't touch the text or a screenshot's details. */
    @Query("UPDATE notes SET title = :title, editedAt = :editedAt WHERE id = :id")
    suspend fun updateTitle(id: Long, title: String?, editedAt: Long)

    /** An edit of the text, the title or both, in one transaction. [text] null = text unchanged. */
    @Transaction
    suspend fun saveEdit(id: Long, text: String?, title: String?, setTitle: Boolean, editedAt: Long) {
        if (text != null) updateText(id, text, editedAt)
        if (setTitle) updateTitle(id, title, editedAt)
    }

    /** The newest screenshot with text and no AI title yet (decision 376), skipping [skip]. */
    @Query("SELECT * FROM notes WHERE type = 'SCREENSHOT' AND summary IS NULL AND text != '' AND id NOT IN (:skip) ORDER BY createdAt DESC, id DESC LIMIT 1")
    suspend fun newestUntitledScreenshot(skip: List<Long>): Note?

    /** Stores a screenshot's AI title and details, unless its text changed since [fromText] was read. */
    @Query("UPDATE notes SET summary = :summary WHERE id = :id AND type = 'SCREENSHOT' AND summary IS NULL AND text = :fromText")
    suspend fun setScreenshotSummary(id: Long, summary: String, fromText: String)

    @Query("DELETE FROM notes WHERE id = :id")
    suspend fun deleteById(id: Long)

    // ---- Deleting several notes at once, and its Undo (decision 336) ----

    /**
     * Takes a copy of [ids] and everything the database deletes with them (CASCADE: a conversation's
     * lines and its correction history), then deletes them, all in one transaction. The copy is what
     * Undo puts back; nothing else is needed, because files (recordings, screenshots) stay on disk until
     * the next start's clean-up, as with a single delete.
     *
     * `IN (:ids)`: Room expands the list into `?, ?, ?`. SQLite allows 32,766 of them on Android 11+,
     * far more than anyone selects by hand.
     */
    @Transaction
    suspend fun snapshotAndDelete(ids: List<Long>): DeletedNotes {
        val snapshot = DeletedNotes(notesByIds(ids), segmentsOf(ids), correctionEventsOf(ids), speakersOf(ids), bookmarksOf(ids), imagesOf(ids))
        deleteByIds(ids)
        return snapshot
    }

    /**
     * Undo for [snapshotAndDelete]: puts every note back with its own id, then its lines and history,
     * all or nothing. If a new note took a deleted note's id meanwhile (SQLite can reuse the highest id
     * once it's free), the old note comes back with a fresh id and its lines follow it.
     * Returns the ids the notes have now.
     */
    @Transaction
    suspend fun restoreDeleted(deleted: DeletedNotes): List<Long> {
        val newIdOf = HashMap<Long, Long>()
        for (note in deleted.notes) {
            val kept = insertOrIgnore(note)
            newIdOf[note.id] = if (kept != -1L) kept else insert(note.copy(id = 0))
        }
        // The lines and history get fresh ids of their own (id = 0): nothing refers to those ids, and a
        // line written since the delete may have taken one. Inserted in their old order, so they read the same.
        insertSegments(deleted.segments.map { it.copy(id = 0, noteId = newIdOf.getValue(it.noteId)) })
        insertCorrectionEvents(deleted.correctionEvents.map { it.copy(id = 0, noteId = newIdOf.getValue(it.noteId)) })
        // A person deleted meanwhile can't be pointed at again: that speaker comes back unnamed.
        insertSpeakers(deleted.speakers.map { it.copy(id = 0, noteId = newIdOf.getValue(it.noteId), personId = it.personId?.takeIf { p -> personExists(p) }) })
        insertBookmarks(deleted.bookmarks.map { it.copy(id = 0, noteId = newIdOf.getValue(it.noteId)) })
        insertImages(deleted.images.map { it.copy(id = 0, noteId = newIdOf.getValue(it.noteId)) })
        return deleted.notes.map { newIdOf.getValue(it.id) }
    }

    @Query("SELECT * FROM notes WHERE id IN (:ids) ORDER BY createdAt DESC, id DESC")
    suspend fun notesByIds(ids: List<Long>): List<Note>

    @Query("SELECT * FROM conversation_segments WHERE noteId IN (:ids) ORDER BY noteId, id")
    suspend fun segmentsOf(ids: List<Long>): List<ConversationSegment>

    @Query("SELECT * FROM correction_events WHERE noteId IN (:ids) ORDER BY noteId, id")
    suspend fun correctionEventsOf(ids: List<Long>): List<CorrectionEvent>

    @Query("SELECT * FROM conversation_speakers WHERE noteId IN (:ids) ORDER BY noteId, id")
    suspend fun speakersOf(ids: List<Long>): List<ConversationSpeaker>

    @Query("SELECT * FROM bookmarks WHERE noteId IN (:ids) ORDER BY noteId, id")
    suspend fun bookmarksOf(ids: List<Long>): List<Bookmark>

    @Query("SELECT EXISTS(SELECT 1 FROM people WHERE id = :id)")
    suspend fun personExists(id: Long): Boolean

    @Insert
    suspend fun insertSpeakers(rows: List<ConversationSpeaker>)

    @Insert
    suspend fun insertBookmarks(rows: List<Bookmark>)

    @Query("DELETE FROM notes WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    /** Returns the row id, or -1 if a note with this id already exists. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertOrIgnore(note: Note): Long

    @Insert
    suspend fun insertSegments(segments: List<ConversationSegment>)

    @Insert
    suspend fun insertCorrectionEvents(events: List<CorrectionEvent>)

    // ---- Pinning (decision 335) ----

    /**
     * Pins [ids] at time [at]. Notes already pinned keep their own pin time, so pinning a selection
     * that holds some pinned notes doesn't reorder those.
     */
    @Query("UPDATE notes SET pinnedAt = :at WHERE id IN (:ids) AND pinnedAt IS NULL")
    suspend fun pin(ids: List<Long>, at: Long)

    @Query("UPDATE notes SET pinnedAt = NULL WHERE id IN (:ids)")
    suspend fun unpin(ids: List<Long>)

    /** The oldest voice note still waiting for its transcript, or null if none. Conversations have their own queue (ConversationDao). */
    @Query("SELECT * FROM notes WHERE type = 'VOICE' AND transcriptPending = 1 ORDER BY createdAt ASC, id ASC LIMIT 1")
    suspend fun oldestPendingTranscript(): Note?

    /**
     * Stores a finished transcript. `AND transcriptPending = 1`: only if the note
     * is still waiting (it may have been deleted meanwhile; then nothing happens).
     */
    @Query("UPDATE notes SET text = :text, transcriptPending = 0 WHERE id = :id AND transcriptPending = 1")
    suspend fun setTranscript(id: Long, text: String)

    /** How many voice notes are waiting for a transcript; emits again on every change. */
    @Query("SELECT COUNT(*) FROM notes WHERE type = 'VOICE' AND transcriptPending = 1")
    fun observePendingTranscripts(): Flow<Int>

    /** Whether a note already holds the image with this SHA-256 (screenshot duplicates). */
    // Only screenshot notes count (decision 370): an image attached to a text note may still be
    // imported as a screenshot of its own.
    @Query("SELECT EXISTS(SELECT 1 FROM notes WHERE imageHash = :hash AND type = 'SCREENSHOT')")
    suspend fun hasImageHash(hash: String): Boolean

    // ---- Images attached to text notes: several per note since version 14 (decisions 624-626) ----
    //
    // The rows live in note_images. notes.imageFile/imageHash keep the FIRST image and notes.imageText the
    // text of ALL of them (NoteImages.combinedText): the list's thumbnail, search, Ask and the export read
    // those, as they did when a note had one image. Every change below rewrites them in the same transaction.

    /** A note's images in their order; emits again on every change. */
    @Query("SELECT * FROM note_images WHERE noteId = :noteId ORDER BY position, id")
    fun observeImages(noteId: Long): Flow<List<NoteImage>>

    @Query("SELECT * FROM note_images WHERE noteId = :noteId ORDER BY position, id")
    suspend fun imagesOfNote(noteId: Long): List<NoteImage>

    @Query("SELECT * FROM note_images WHERE noteId IN (:ids) ORDER BY noteId, position, id")
    suspend fun imagesOf(ids: List<Long>): List<NoteImage>

    /** Every note's images, for the Markdown export. */
    @Query("SELECT * FROM note_images ORDER BY noteId, position, id")
    suspend fun allImages(): List<NoteImage>

    @Insert
    suspend fun insertImage(image: NoteImage): Long

    @Insert
    suspend fun insertImages(images: List<NoteImage>)

    @Query("DELETE FROM note_images WHERE id = :imageId AND noteId = :noteId")
    suspend fun deleteImageRow(noteId: Long, imageId: Long)

    @Query("UPDATE note_images SET position = :position WHERE id = :imageId")
    suspend fun setImagePosition(imageId: Long, position: Int)

    @Query("SELECT type FROM notes WHERE id = :id")
    suspend fun typeOf(id: Long): NoteType?

    @Query("UPDATE notes SET imageFile = :file, imageHash = :hash, imageText = :text WHERE id = :id AND type != 'SCREENSHOT'")
    suspend fun setImageColumns(id: Long, file: String?, hash: String?, text: String?)

    /** Rewrites the note's first-image and image-text columns from its rows in note_images. */
    suspend fun refreshImageColumns(noteId: Long) {
        val images = imagesOfNote(noteId)
        val first = images.firstOrNull()
        setImageColumns(noteId, first?.file, first?.hash, NoteImages.combinedText(images.map { it.text }))
    }

    /**
     * Adds an image after the note's others (decision 624). Nothing happens when the note is gone (deleted
     * while the image was being read) or is a screenshot. Returns the new row's id, or null.
     */
    @Transaction
    suspend fun addImage(noteId: Long, file: String, hash: String, text: String?, addedAt: Long): Long? {
        val type = typeOf(noteId) ?: return null
        if (type == NoteType.SCREENSHOT) return null
        val next = (imagesOfNote(noteId).maxOfOrNull { it.position } ?: -1) + 1
        val id = insertImage(NoteImage(noteId = noteId, position = next, file = file, hash = hash, text = text, addedAt = addedAt))
        refreshImageColumns(noteId)
        return id
    }

    /** Takes one image off a note; the others close up. The file goes at the next start (ImageStore.cleanUnused). */
    @Transaction
    suspend fun removeImage(noteId: Long, imageId: Long) {
        deleteImageRow(noteId, imageId)
        NoteImages.renumbered(imagesOfNote(noteId)).forEach { setImagePosition(it.id, it.position) }
        refreshImageColumns(noteId)
    }

    /** Moves one image [by] places in the note's order (decision 626). */
    @Transaction
    suspend fun moveImage(noteId: Long, imageId: Long, by: Int) {
        NoteImages.moved(imagesOfNote(noteId), imageId, by).forEach { setImagePosition(it.id, it.position) }
        refreshImageColumns(noteId)
    }

    /** Undo of a single delete: the note back with its own id, and its images with it. */
    @Transaction
    suspend fun insertWithImages(note: Note, images: List<NoteImage>) {
        insert(note)
        insertImages(images.map { it.copy(id = 0, noteId = note.id) })
    }

    /** Every image file name that a note refers to (for cleaning up unused files): screenshots and attached images. */
    @Query("SELECT imageFile FROM notes WHERE imageFile IS NOT NULL UNION SELECT file FROM note_images")
    suspend fun allImageFiles(): List<String>

    /** Every audio file name that a note refers to (for cleaning up unused files). */
    @Query("SELECT audioFile FROM notes WHERE audioFile IS NOT NULL")
    suspend fun allAudioFiles(): List<String>
}
