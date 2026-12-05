package app.trace.android.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/** Database operations for conversations (Conversation mode). */
@Dao
interface ConversationDao {

    /** One conversation's segments in time order; emits again when they change. */
    @Query("SELECT * FROM conversation_segments WHERE noteId = :noteId ORDER BY startMs, id")
    fun observeSegments(noteId: Long): Flow<List<ConversationSegment>>

    /** One note, live (null once deleted). */
    @Query("SELECT * FROM notes WHERE id = :id")
    fun observeNote(id: Long): Flow<Note?>

    /** The oldest conversation still waiting for its transcript, or null. */
    @Query("SELECT * FROM notes WHERE type = 'CONVERSATION' AND transcriptPending = 1 ORDER BY createdAt ASC, id ASC LIMIT 1")
    suspend fun oldestPending(): Note?

    /** How many conversations are waiting for a transcript. */
    @Query("SELECT COUNT(*) FROM notes WHERE type = 'CONVERSATION' AND transcriptPending = 1")
    fun observePending(): Flow<Int>

    @Query("SELECT COUNT(*) FROM notes WHERE type = 'CONVERSATION' AND transcriptPending = 1")
    suspend fun pendingCount(): Int

    @Insert
    suspend fun insert(note: Note): Long

    @Insert
    suspend fun insertSegments(segments: List<ConversationSegment>)

    @Query("DELETE FROM conversation_segments WHERE noteId = :noteId")
    suspend fun deleteSegments(noteId: Long)

    /** Returns the number of rows changed: 0 if the note was deleted meanwhile or isn't waiting any more. */
    @Query("UPDATE notes SET text = :text, transcriptPending = 0 WHERE id = :id AND transcriptPending = 1")
    suspend fun setTranscript(id: Long, text: String): Int

    /**
     * Stores a finished transcript: the segments and the note's text together,
     * or neither (@Transaction = all in one database transaction). Segments from
     * an earlier, interrupted attempt are replaced.
     */
    @Transaction
    suspend fun finish(noteId: Long, text: String, segments: List<ConversationSegment>) {
        // 0 rows = deleted meanwhile (CASCADE removed its segments) or already done: touch nothing.
        if (setTranscript(noteId, text) == 0) return
        deleteSegments(noteId)
        insertSegments(segments.map { it.copy(id = 0, noteId = noteId) })
    }

    /** Queues a finished conversation to be transcribed again. */
    @Query("UPDATE notes SET transcriptPending = 1 WHERE id = :noteId AND type = 'CONVERSATION'")
    suspend fun markPending(noteId: Long)

    @Query("DELETE FROM notes WHERE id = :noteId")
    suspend fun deleteNote(noteId: Long)
}
