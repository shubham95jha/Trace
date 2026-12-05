package app.trace.android.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Where a note came from. Room stores it as its name ("TEXT"), not its
 * position, so new kinds (VOICE, SCREENSHOT, CONVERSATION) can be added
 * later without a database migration.
 */
enum class NoteType {
    TEXT,
    /** Recorded in the app (Note mode); text = transcript, audio in [Note.audioFile]. */
    VOICE,
    /**
     * A recorded or imported conversation (Conversation mode, database version 4).
     * Audio in [Note.audioFile]; who said what in the `conversation_segments` table;
     * text = the whole transcript in Roman letters with speaker names, so keyword
     * search and the Markdown export work on it like on any note.
     */
    CONVERSATION,
}

/**
 * One note = one row in the "notes" table.
 *
 * `data class` makes Kotlin generate equals(), hashCode(), toString() and
 * copy() from the constructor parameters: the Java POJO boilerplate, for free.
 * `val` = read-only property (like a final field with a getter).
 *
 * The index on createdAt keeps "newest first" fast as the table grows.
 */
@Entity(tableName = "notes", indices = [Index("createdAt")])
data class Note(
    // 0 means "not saved yet"; SQLite assigns the real id on insert.
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val text: String,
    // Milliseconds since 1 Jan 1970 UTC. A plain number sorts correctly and
    // is turned into "4 Dec 2026, 10:15" only when shown on screen.
    val createdAt: Long,
    val type: NoteType,
    // When the text was last changed; null = never edited.
    // Added in database version 2 (see TraceDatabase). The default value
    // means existing code that builds a Note without it still compiles.
    val editedAt: Long? = null,
    // ---- Added in database version 3, for voice notes (all empty for text notes) ----
    // Name of the recording inside the app's private `files/voice/` folder, e.g.
    // "20261205-101512-3f2a.wav". Only the name, never a full path: the app's
    // folder path can differ between phones, and a backup restored elsewhere
    // must still find its audio.
    val audioFile: String? = null,
    // Length of the recording in milliseconds (shown as "0:42" on the card).
    val audioDurationMs: Long? = null,
    // true = the audio is saved but has no transcript yet: it's waiting for the
    // speech model (not imported yet, or busy with an earlier note). The text is
    // then empty. Kept in the database, so a transcription cut short by the app
    // closing simply runs again on the next start.
    // @ColumnInfo(defaultValue) = the SQL default, which the migration needs:
    // existing rows get 0 (false) when the column is added.
    @ColumnInfo(defaultValue = "0") val transcriptPending: Boolean = false,
)
