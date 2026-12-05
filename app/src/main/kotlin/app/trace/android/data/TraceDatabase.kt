package app.trace.android.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * The database: which tables exist (entities) and the schema version.
 *
 * `abstract class`: Room generates the concrete subclass (TraceDatabase_Impl).
 *
 * Version history (each version's full schema is in app/schemas/, committed):
 *   1 = notes(id, text, createdAt, type)
 *   2 = + editedAt (nullable): when the note was last edited
 *   3 = + audioFile, audioDurationMs (nullable), transcriptPending (0/1, default 0):
 *       voice notes. Also auto-migrated: three ADD COLUMNs, old notes untouched.
 *   4 = + conversation_segments(id, noteId -> notes.id ON DELETE CASCADE, startMs,
 *       endMs, speaker, text) and NoteType.CONVERSATION: Conversation mode.
 *
 * We will never use fallbackToDestructiveMigration(), which "fixes" a
 * version mismatch by deleting every note. Every version bump comes with a
 * migration instead.
 *
 * AutoMigration: Room compares schemas/1.json with the current entities at
 * build time and generates the upgrade SQL itself (here a single
 * "ALTER TABLE notes ADD COLUMN editedAt INTEGER"). On the phone, Room runs
 * it once when version 1 data is first opened by a version 2 app, then checks
 * the result matches the expected schema exactly.
 */
@Database(
    entities = [Note::class, ConversationSegment::class],
    version = 4,
    // A phone on version 1 runs 1->2->3->4; Room chains them by itself.
    // 3->4 (Conversation mode) only CREATEs the conversation_segments table and
    // its index; the notes table is untouched (DECISIONS.md #61, checked by
    // SchemaHistoryTest). CONVERSATION is a new value in the existing `type`
    // TEXT column, so it needs no SQL at all.
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4),
    ],
)
abstract class TraceDatabase : RoomDatabase() {

    abstract fun noteDao(): NoteDao

    abstract fun conversationDao(): ConversationDao

    /**
     * `companion object` = Kotlin's home for what Java would make `static`.
     * Called as TraceDatabase.create(context).
     */
    companion object {
        fun create(context: Context): TraceDatabase =
            // File: /data/data/<applicationId>/databases/trace.db
            // (app-private; other apps cannot read it)
            Room.databaseBuilder(context, TraceDatabase::class.java, "trace.db").build()
    }
}
