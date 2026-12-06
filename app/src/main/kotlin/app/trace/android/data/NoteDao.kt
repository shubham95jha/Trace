package app.trace.android.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.RoomRawQuery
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
    @Query("UPDATE notes SET text = :text, editedAt = :editedAt WHERE id = :id")
    suspend fun updateText(id: Long, text: String, editedAt: Long)

    @Query("DELETE FROM notes WHERE id = :id")
    suspend fun deleteById(id: Long)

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
    @Query("SELECT EXISTS(SELECT 1 FROM notes WHERE imageHash = :hash)")
    suspend fun hasImageHash(hash: String): Boolean

    /** Every image file name that a note refers to (for cleaning up unused files). */
    @Query("SELECT imageFile FROM notes WHERE imageFile IS NOT NULL")
    suspend fun allImageFiles(): List<String>

    /** Every audio file name that a note refers to (for cleaning up unused files). */
    @Query("SELECT audioFile FROM notes WHERE audioFile IS NOT NULL")
    suspend fun allAudioFiles(): List<String>
}
