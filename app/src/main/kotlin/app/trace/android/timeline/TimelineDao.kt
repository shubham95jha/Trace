package app.trace.android.timeline

import androidx.room.Dao
import androidx.room.Query
import app.trace.android.data.NoteType

/** A note as a timeline row needs it: no full text (a long conversation is 60 KB), only its start. */
data class TimelineNoteRow(
    val id: Long,
    val createdAt: Long,
    val type: NoteType,
    val head: String?,
    val summaryHead: String?,
    val audioDurationMs: Long?,
    val transcriptPending: Boolean,
    /** The note's own title (database version 14, decision 620), or null. */
    val title: String? = null,
)

/** One corrected line: which conversation, when (decision 606), and where it is in the recording. */
data class CorrectionTime(val noteId: Long, val createdAt: Long, val startMs: Long = 0)

/**
 * The timeline's queries (decisions 605–606). Read-only, on tables that exist: no schema change. Each one is
 * checked against the real v13 schema by TimelineQueryPlanTest (EXPLAIN QUERY PLAN), so the notes page walks
 * index_notes_createdAt and the person filter uses index_conversation_speakers_personId.
 */
@Dao
interface TimelineDao {

    /**
     * One page of notes, newest first: made in [fromMs, upToMs], minus those at [beforeAt] with id ≥ [beforeId]
     * (the rows already shown at that same millisecond). [personId]: only conversations that person speaks in.
     */
    @Query(NOTES_PAGE)
    suspend fun notesPage(
        fromMs: Long, upToMs: Long, beforeAt: Long, beforeId: Long, types: List<String>, personId: Long?, limit: Int,
    ): List<TimelineNoteRow>

    /** Notes by id (primary key), for the rows of reminders, ticks and corrections. At most 900 ids a call. */
    @Query(NOTES_BY_IDS)
    suspend fun notesByIds(ids: List<Long>): List<TimelineNoteRow>

    /**
     * Every corrected line in [fromMs, toMs). correction_events has no index on createdAt and adding one would change
     * the schema, so this reads the table once: one short row per line you corrected (hundreds), per filter change.
     * The same text before and after means "this line is right" (decision 910), not a correction.
     */
    @Query(CORRECTIONS)
    suspend fun corrections(fromMs: Long, toMs: Long, personId: Long?): List<CorrectionTime>

    /** The conversations [personId] speaks in (index_conversation_speakers_personId). */
    @Query("SELECT DISTINCT noteId FROM conversation_speakers WHERE personId = :personId")
    suspend fun notesWithPerson(personId: Long): List<Long>

    companion object {
        /** Characters of text and summary read per row: enough for a title. */
        const val HEAD = 200

        const val NOTES_PAGE = """
        SELECT id, createdAt, type, substr(text, 1, $HEAD) AS head, substr(summary, 1, $HEAD) AS summaryHead,
               audioDurationMs, transcriptPending, title
        FROM notes
        WHERE createdAt >= :fromMs AND createdAt <= :upToMs
          AND NOT (createdAt = :beforeAt AND id >= :beforeId)
          AND type IN (:types)
          AND (:personId IS NULL OR id IN (SELECT noteId FROM conversation_speakers WHERE personId = :personId))
        ORDER BY createdAt DESC, id DESC
        LIMIT :limit
        """

        const val NOTES_BY_IDS = """
        SELECT id, createdAt, type, substr(text, 1, $HEAD) AS head, substr(summary, 1, $HEAD) AS summaryHead,
               audioDurationMs, transcriptPending, title
        FROM notes WHERE id IN (:ids)
        """

        const val CORRECTIONS = """
        SELECT noteId, createdAt, startMs FROM correction_events
        WHERE createdAt >= :fromMs AND createdAt < :toMs AND beforeText <> afterText
          AND (:personId IS NULL OR noteId IN (SELECT noteId FROM conversation_speakers WHERE personId = :personId))
        """
    }
}
