package app.trace.android.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One turn of a conversation: who spoke, from when to when, and what they said.
 * Table `conversation_segments`, added in database version 4 (DECISIONS.md #58).
 *
 * `foreignKeys`: [noteId] must be the id of an existing note, and deleting that
 * note deletes its segments with it (CASCADE). SQLite enforces this itself, so
 * there can never be segments of a note that's gone.
 * `Index("noteId")`: finding one conversation's segments stays fast however many
 * conversations there are (and SQLite wants an index on a foreign key).
 */
@Entity(
    tableName = "conversation_segments",
    foreignKeys = [
        ForeignKey(entity = Note::class, parentColumns = ["id"], childColumns = ["noteId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("noteId")],
)
data class ConversationSegment(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val noteId: Long,
    /** Milliseconds from the start of the recording. Whole ms: exact, and enough for "tap to play from here". */
    val startMs: Long,
    val endMs: Long,
    /** 0 = you ("Me"), 1, 2, ... = other speakers in the order they first spoke, -1 = unknown. */
    val speaker: Int,
    /** What was said, exactly as the Hindi model wrote it (Devanagari). Never changed by corrections (#84). */
    val text: String,
    /**
     * The line as corrected, in Roman letters, or null if it isn't corrected
     * (database version 8, decision 161). When set, this is what the screen,
     * search, Ask and the summary use; [text] still holds what the model heard.
     */
    val correctedText: String? = null,
    /** Who corrected it: [BY_YOU] or [BY_FIX_LIST]; null when [correctedText] is null. */
    val correctedBy: Int? = null,
    /**
     * "Who said this?": the speaker you chose, or null if you didn't change it
     * (database version 9, decision 174). [speaker] still holds the model's label.
     */
    val correctedSpeaker: Int? = null,
    /**
     * How sure the Hindi model was of each word of [text] (database version 13, decisions 540-549): a JSON array of
     * 0..1 scores, one per whitespace-separated word, or null (sherpa-onnx wrote the words, or an older line). Words
     * under 0.3 get a faint underline until the line is corrected (UnsureWords).
     */
    val wordScores: String? = null,
) {
    companion object {
        /** You edited the line yourself ("Correct"). */
        const val BY_YOU = 1
        /** Your fix list changed words in it automatically (decision 164). */
        const val BY_FIX_LIST = 2
    }
}
