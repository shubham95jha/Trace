package app.trace.android.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One turn of a conversation: who spoke, from when to when, and what they said.
 * Table `conversation_segments`, added in database version 4 (DECISIONS.md #61).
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
    /** What was said, exactly as the Hindi model wrote it (Devanagari). */
    val text: String,
)
