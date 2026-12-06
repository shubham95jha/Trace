package app.trace.android.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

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
 *   5 = + imageFile, imageHash, sourceApp (nullable TEXT) and an index on imageHash,
 *       and NoteType.SCREENSHOT: screenshot notes. A hand-written migration
 *       (MIGRATION_4_5 below), not an AutoMigration: see there. DECISIONS.md #88.
 *   6 = + summary (nullable TEXT): a conversation's English summary. Hand-written
 *       too (MIGRATION_5_6), one ADD COLUMN. DECISIONS.md #110.
 *
 *   7 = + language (nullable TEXT): a conversation's recording type ("en" = English
 *       meeting, null = Hindi). Hand-written (MIGRATION_6_7), one ADD COLUMN. DECISIONS.md #146.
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
    version = 7,
    // A phone on version 1 runs 1->2->3->4; Room chains them by itself.
    // 3->4 (Conversation mode) only CREATEs the conversation_segments table and
    // its index; the notes table is untouched (DECISIONS.md #58, checked by
    // SchemaHistoryTest). CONVERSATION is a new value in the existing `type`
    // TEXT column, so it needs no SQL at all.
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4),
        // 4->5, 5->6 and 6->7 are MIGRATION_4_5, MIGRATION_5_6 and MIGRATION_6_7, added in create() below.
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
            Room.databaseBuilder(context, TraceDatabase::class.java, "trace.db")
                .addMigrations(MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)
                .build()

        /**
         * Version 4 -> 5 (screenshot notes), written by hand: three new nullable
         * columns (every existing note gets NULL = "not a screenshot") and an index.
         * No existing row is copied or rewritten.
         *
         * Why not an AutoMigration like 1->4: for this change Room generated
         * "copy notes into a new table, DROP TABLE notes, rename". Dropping `notes`
         * while foreign keys are on deletes every row first, and
         * conversation_segments is ON DELETE CASCADE: every conversation's
         * transcript lines could vanish. These four statements can't do that.
         * Room still checks the result against schemas/5.json after running them.
         * Tested on real SQLite in MigrationTest.
         */
        val MIGRATION_4_5_SQL = listOf(
            "ALTER TABLE `notes` ADD COLUMN `imageFile` TEXT",
            "ALTER TABLE `notes` ADD COLUMN `imageHash` TEXT",
            "ALTER TABLE `notes` ADD COLUMN `sourceApp` TEXT",
            "CREATE INDEX IF NOT EXISTS `index_notes_imageHash` ON `notes` (`imageHash`)",
        )

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_4_5_SQL.forEach(db::execSQL)
            }
        }

        /**
         * Version 5 -> 6 (conversation summaries): one new nullable column; every
         * existing note gets NULL ("no summary yet"), and summaries are written
         * afterwards in the background. Written by hand for the same reason as
         * 4->5: one ALTER TABLE can't rebuild `notes`, so it can't trigger the
         * CASCADE that would delete conversation segments. Tested in MigrationTest.
         */
        val MIGRATION_5_6_SQL = listOf(
            "ALTER TABLE `notes` ADD COLUMN `summary` TEXT",
        )

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_5_6_SQL.forEach(db::execSQL)
            }
        }

        /**
         * Version 6 -> 7 (recording type of a conversation): one new nullable
         * column; every existing note gets NULL, which for a conversation means
         * "Hindi conversation", exactly what it was transcribed as. Hand-written
         * for the same reason as 4->5 (no table rebuild, so no CASCADE on the
         * segments). Tested in MigrationTest. DECISIONS.md #146.
         */
        val MIGRATION_6_7_SQL = listOf(
            "ALTER TABLE `notes` ADD COLUMN `language` TEXT",
        )

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_6_7_SQL.forEach(db::execSQL)
            }
        }
    }
}
