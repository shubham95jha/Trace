package app.trace.android.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/**
 * One entry of your personal fix list: "when the model writes [fromText],
 * write [toText] instead" (database version 8, decision 163).
 *
 * [fromKey] is the loose key of the model's word(s) (WordAlign.key, words
 * joined by one space), so the entry matches the model's Devanagari and any
 * Roman spelling of it alike. One entry per key (unique index).
 */
@Entity(tableName = "fixes", indices = [Index(value = ["fromKey"], unique = true)])
data class Fix(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val fromKey: String,
    /** The model's word(s) as you saw them (Roman), for the fix list screen. */
    val fromText: String,
    /** What you corrected them to. */
    val toText: String,
    /** [ALWAYS], [EVERYWHERE], [AUTO] or [SUGGEST]: see there. */
    val mode: String,
    /** How many times you've made this same correction. */
    val timesSeen: Int = 1,
    val createdAt: Long,
) {
    /** Whether the fix list changes this word by itself. */
    val applies: Boolean get() = mode == ALWAYS || mode == EVERYWHERE || mode == AUTO

    /** You chose it ("Always fix this" or "Fix everywhere"), so it isn't only a guess from one correction. */
    val confirmed: Boolean get() = mode == ALWAYS || mode == EVERYWHERE

    companion object {
        /** You tapped "Always fix this". */
        const val ALWAYS = "ALWAYS"
        /**
         * You confirmed "Fix everywhere" after Trace showed that you kept the word as it is in your own lines
         * (decision 512): applied everywhere, even where a one-word fix would otherwise wait for its context.
         * A new mode in the same text column, so no schema change.
         */
        const val EVERYWHERE = "EVERYWHERE"
        /** An uncommon word you corrected and didn't say "Only here" to: fixed automatically. */
        const val AUTO = "AUTO"
        /** A common word ("hai", "ki"): remembered, but only fixed once you say "Always fix this". */
        const val SUGGEST = "SUGGEST"
    }
}

/**
 * One correction you made, kept as a history with the line's times in the
 * recording (decision 165), so a speech model could one day be fine-tuned on
 * the PC from your own corrections. Deleted with its conversation (CASCADE).
 */
@Entity(
    tableName = "correction_events",
    foreignKeys = [ForeignKey(entity = Note::class, parentColumns = ["id"], childColumns = ["noteId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("noteId")],
)
data class CorrectionEvent(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val noteId: Long,
    val startMs: Long,
    val endMs: Long,
    /** What the model wrote (Devanagari, exact). */
    val modelText: String,
    /** The line as it was shown before this correction (Roman). */
    val beforeText: String,
    /** The line as you corrected it. */
    val afterText: String,
    val createdAt: Long,
)

/** Database operations for corrections and the fix list. */
@Dao
interface CorrectionDao {

    @Query("SELECT * FROM fixes ORDER BY createdAt DESC, id DESC")
    fun observeFixes(): Flow<List<Fix>>

    @Query("SELECT * FROM fixes")
    suspend fun fixes(): List<Fix>

    @Query("SELECT * FROM fixes WHERE id = :id")
    suspend fun fix(id: Long): Fix?

    @Query("SELECT * FROM fixes WHERE fromKey = :fromKey")
    suspend fun fixByKey(fromKey: String): Fix?

    @Insert
    suspend fun insertFix(fix: Fix): Long

    @Update
    suspend fun updateFix(fix: Fix)

    @Query("UPDATE fixes SET mode = :mode WHERE id = :id")
    suspend fun setFixMode(id: Long, mode: String)

    @Query("DELETE FROM fixes WHERE id = :id")
    suspend fun deleteFix(id: Long)

    @Insert
    suspend fun insertEvent(event: CorrectionEvent): Long

    /** One conversation's correction history, oldest first. */
    @Query("SELECT * FROM correction_events WHERE noteId = :noteId ORDER BY createdAt, id")
    suspend fun events(noteId: Long): List<CorrectionEvent>

    /** Every correction you made, oldest first: where each fix was learned, and next to which words (decision 510). */
    @Query("SELECT * FROM correction_events ORDER BY createdAt, id")
    suspend fun allEvents(): List<CorrectionEvent>

    /** Every conversation line: which words the model writes, and which you kept (decision 510). */
    @Query("SELECT * FROM conversation_segments")
    suspend fun allSegments(): List<ConversationSegment>

    @Query("SELECT * FROM conversation_segments WHERE id = :id")
    suspend fun segment(id: Long): ConversationSegment?

    @Query("UPDATE conversation_segments SET correctedText = :text, correctedBy = :by WHERE id = :id")
    suspend fun setCorrected(id: Long, text: String?, by: Int?)

    @Query("UPDATE notes SET text = :text WHERE id = :id")
    suspend fun setNoteText(id: Long, text: String)

    /** Every conversation that has lines: where a changed fix list has to be redone. */
    @Query("SELECT DISTINCT noteId FROM conversation_segments")
    suspend fun conversationIds(): List<Long>

    @Query("SELECT * FROM conversation_segments WHERE noteId = :noteId ORDER BY startMs, id")
    suspend fun segments(noteId: Long): List<ConversationSegment>

    @Query("UPDATE conversation_segments SET correctedSpeaker = :speaker WHERE id = :id")
    suspend fun setCorrectedSpeaker(id: Long, speaker: Int?)

    /** "Who said this?": one line's speaker, and the note's searchable text rewritten (it names speakers). */
    @Transaction
    suspend fun updateSpeaker(noteId: Long, id: Long, speaker: Int?, noteText: (List<ConversationSegment>) -> String) {
        setCorrectedSpeaker(id, speaker)
        setNoteText(noteId, noteText(segments(noteId)))
    }

    @Insert
    suspend fun insertLines(lines: List<ConversationSegment>): List<Long>

    @Query("DELETE FROM conversation_segments WHERE id IN (:ids)")
    suspend fun deleteLines(ids: List<Long>)

    /**
     * Lines split at "name:-" (decision 630), or put back by Undo: the lines [remove] go, [add] come in (with their
     * own ids when they have one: Undo puts a line back under its old id), and the note's searchable text is
     * rewritten, in one transaction. Returns the ids of [add].
     */
    @Transaction
    suspend fun replaceLines(noteId: Long, remove: List<Long>, add: List<ConversationSegment>, noteText: (List<ConversationSegment>) -> String): List<Long> {
        if (remove.isNotEmpty()) deleteLines(remove)
        val ids = if (add.isEmpty()) emptyList() else insertLines(add.map { it.copy(noteId = noteId) })
        setNoteText(noteId, noteText(segments(noteId)))
        return ids
    }

    /**
     * Changes some lines of one conversation and rewrites the note's searchable
     * text from all its lines, in one transaction. [noteText] builds it.
     */
    @Transaction
    suspend fun updateLines(noteId: Long, changes: List<Triple<Long, String?, Int?>>, noteText: (List<ConversationSegment>) -> String) {
        for ((id, text, by) in changes) setCorrected(id, text, by)
        setNoteText(noteId, noteText(segments(noteId)))
    }

    /**
     * [updateLines] for the fix list. It read the lines a while ago (working out the fixes takes seconds in a long
     * conversation), so the lines and the history are looked at again here: [yours] gives the lines you corrected or
     * said are right meanwhile, and those are left alone.
     */
    @Transaction
    suspend fun updateFixListLines(noteId: Long, changes: List<Triple<Long, String?, Int?>>, yours: (List<ConversationSegment>, List<CorrectionEvent>) -> Set<Long>, noteText: (List<ConversationSegment>) -> String) {
        val changed = changes.map { it.first }.toSet()
        val leave = yours(segments(noteId).filter { it.id in changed }, events(noteId))
        for ((id, text, by) in changes) if (id !in leave) setCorrected(id, text, by)
        setNoteText(noteId, noteText(segments(noteId)))
    }
}
