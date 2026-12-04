package app.trace.android.data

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
)
