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
    @Query("UPDATE notes SET text = :text, transcriptPending = 0, summary = NULL WHERE id = :id AND transcriptPending = 1")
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

    @Query("SELECT COUNT(*) FROM conversation_segments WHERE noteId = :noteId")
    suspend fun segmentCount(noteId: Long): Int

    /** Takes a conversation out of the queue and leaves its text and lines as they are. */
    @Query("UPDATE notes SET transcriptPending = 0 WHERE id = :noteId AND transcriptPending = 1")
    suspend fun stopWaiting(noteId: Long)

    /**
     * A transcription failed. If the conversation already had lines ("Transcribe again"), they stay, with your
     * corrections; only a first transcription stores [message] as the note's text (decision 801).
     */
    @Transaction
    suspend fun failed(noteId: Long, message: String) {
        if (segmentCount(noteId) > 0) stopWaiting(noteId) else finish(noteId, message, emptyList())
    }

    /**
     * Queues a finished conversation to be transcribed again. Its summary goes
     * too: it would describe the old transcript (a new one is written after).
     */
    @Query("UPDATE notes SET transcriptPending = 1, summary = NULL WHERE id = :noteId AND type = 'CONVERSATION'")
    suspend fun markPending(noteId: Long)

    /**
     * The oldest waiting conversation whose recording type is one of [languages]
     * (codes; NULL counts as "hi", DECISIONS.md #146). Lets the queue skip
     * conversations whose speech model isn't imported instead of stopping at them.
     */
    @Query(
        "SELECT * FROM notes WHERE type = 'CONVERSATION' AND transcriptPending = 1 " +
            "AND COALESCE(language, 'hi') IN (:languages) ORDER BY createdAt ASC, id ASC LIMIT 1",
    )
    suspend fun oldestPendingIn(languages: List<String>): Note?

    /** Recording types (codes, NULL as "hi") of the conversations waiting to be transcribed. */
    @Query("SELECT DISTINCT COALESCE(language, 'hi') FROM notes WHERE type = 'CONVERSATION' AND transcriptPending = 1")
    suspend fun pendingLanguages(): List<String>

    /** "Transcribe again as…": changes the recording type and queues it, in one step. */
    @Query("UPDATE notes SET language = :language, transcriptPending = 1, summary = NULL WHERE id = :noteId AND type = 'CONVERSATION'")
    suspend fun markPendingAs(noteId: Long, language: String)

    // ---- English summaries (database version 6, DECISIONS.md #110–#112) ----

    /**
     * The newest transcribed conversation without a summary yet, skipping [skip]
     * (ones that failed in this run of the app). Newest first: after Gemma is
     * imported, the conversations you're most likely to look at come first.
     */
    @Query(
        "SELECT * FROM notes WHERE type = 'CONVERSATION' AND transcriptPending = 0 AND summary IS NULL " +
            "AND id NOT IN (:skip) ORDER BY createdAt DESC, id DESC LIMIT 1",
    )
    suspend fun newestUnsummarized(skip: List<Long>): Note?

    @Query("SELECT COUNT(*) FROM notes WHERE type = 'CONVERSATION' AND transcriptPending = 0 AND summary IS NULL AND id NOT IN (:skip)")
    suspend fun unsummarizedCount(skip: List<Long>): Int

    /** One conversation's segments, once (for the summary). */
    @Query("SELECT * FROM conversation_segments WHERE noteId = :noteId ORDER BY startMs, id")
    suspend fun segments(noteId: Long): List<ConversationSegment>

    /**
     * Stores a summary ("" = nothing to summarise). Only while the transcript it
     * was made from is still current: if the conversation was queued for a new
     * transcript meanwhile (or deleted), nothing changes.
     */
    @Query("UPDATE notes SET summary = :summary WHERE id = :id AND transcriptPending = 0")
    suspend fun setSummary(id: Long, summary: String)

    /** "Redo summary": the summary goes and is written again from the lines as they are now (decision 174). */
    @Query("UPDATE notes SET summary = NULL WHERE id = :id AND type = 'CONVERSATION' AND transcriptPending = 0")
    suspend fun clearSummary(id: Long)

    @Query("DELETE FROM notes WHERE id = :noteId")
    suspend fun deleteNote(noteId: Long)
}
