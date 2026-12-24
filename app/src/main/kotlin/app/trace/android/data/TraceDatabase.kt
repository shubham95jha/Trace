package app.trace.android.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import app.trace.android.errors.ErrorLog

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
 *   8 = + conversation_segments.correctedText, correctedBy (nullable) and two new tables,
 *       fixes (your fix list) and correction_events (history of corrections, CASCADE with
 *       the note): correcting transcripts. Hand-written (MIGRATION_7_8). Decision 161.
 *   9 = + conversation_segments.correctedSpeaker (nullable INTEGER): "Who said this?" in the
 *       Correct box. Hand-written (MIGRATION_8_9), one ADD COLUMN. Decision 174.
 *  10 = + notes.pinnedAt (nullable INTEGER): pinned notes sit on top of the home list.
 *       Hand-written (MIGRATION_9_10), one ADD COLUMN. Decision 335.
 *  11 = + notes.imageText (nullable TEXT): the text read in an image attached to a text note
 *       (the image reuses imageFile/imageHash). Hand-written (MIGRATION_10_11), one ADD COLUMN. Decision 370.
 *  12 = + three new tables: people, conversation_speakers (a speaker's name and voiceprint per
 *       conversation, CASCADE with the note) and bookmarks (★ moments, CASCADE with the note).
 *       Hand-written (MIGRATION_11_12): only CREATEs, no existing table is touched. Decision 390.
 *  13 = + conversation_segments.wordScores (nullable TEXT): how sure the Hindi model was of each word,
 *       for "unsure words". Hand-written (MIGRATION_12_13), one ADD COLUMN. Decisions 540-549.
 *  14 = + notes.title (nullable TEXT): a title you type, like Google Keep's (decision 620), and a new table
 *       note_images (several images per note, CASCADE with the note, decision 624). Hand-written
 *       (MIGRATION_13_14): one ADD COLUMN and two CREATEs. Old single images are moved into note_images when
 *       the database opens (ADOPT_ATTACHED_IMAGES_SQL), not by the migration: see there. Decision 625.
 *  15 = + a new table tasks (decision 660) and its two indexes. Hand-written (MIGRATION_14_15): only CREATEs,
 *       no existing row is touched. Checklist lines in notes stay as they are (decision 662). Decision 674.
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
    entities = [Note::class, ConversationSegment::class, Fix::class, CorrectionEvent::class, Person::class, ConversationSpeaker::class, Bookmark::class, NoteImage::class, Task::class],
    version = 15,
    // A phone on version 1 runs 1->2->3->4; Room chains them by itself.
    // 3->4 (Conversation mode) only CREATEs the conversation_segments table and
    // its index; the notes table is untouched (DECISIONS.md #58, checked by
    // SchemaHistoryTest). CONVERSATION is a new value in the existing `type`
    // TEXT column, so it needs no SQL at all.
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4),
        // 4->5 ... 7->8 are hand-written MIGRATION_x_y objects, added in create() below.,

    ],
)
abstract class TraceDatabase : RoomDatabase() {

    abstract fun noteDao(): NoteDao

    abstract fun conversationDao(): ConversationDao

    abstract fun correctionDao(): CorrectionDao

    abstract fun peopleDao(): PeopleDao

    abstract fun taskDao(): TaskDao

    /** The timeline's read-only queries (decision 605); no table of its own. */
    abstract fun timelineDao(): app.trace.android.timeline.TimelineDao

    /**
     * `companion object` = Kotlin's home for what Java would make `static`.
     * Called as TraceDatabase.create(context).
     */
    companion object {
        fun create(context: Context, damaged: DamagedDatabase = DamagedDatabase.of(context)): TraceDatabase =
            // File: /data/data/<applicationId>/databases/trace.db
            // (app-private; other apps cannot read it)
            Room.databaseBuilder(context, TraceDatabase::class.java, DamagedDatabase.NAME)
                // A damaged file is kept, not deleted (decision 825).
                .openHelperFactory(damaged.protect(FrameworkSQLiteOpenHelperFactory()) { ErrorLog.caught(ErrorLog.Feature.DATABASE, it) })
                .addMigrations(MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15)
                .addCallback(AdoptAttachedImages)
                .build()

        /**
         * Runs every time the database opens (after any upgrade): an image attached the old way, one per note
         * in notes.imageFile/imageText, gets its row in note_images (decision 625). Does nothing once done.
         */
        private object AdoptAttachedImages : RoomDatabase.Callback() {
            override fun onOpen(db: SupportSQLiteDatabase) {
                db.execSQL(ADOPT_ATTACHED_IMAGES_SQL)
            }
        }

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

        /**
         * Version 7 -> 8 (correcting transcripts, decision 161): two nullable
         * columns on the segments (every existing line gets NULL = "not
         * corrected") and two new, empty tables. No existing row is copied or
         * rewritten, and `notes` isn't touched, so nothing can CASCADE. The
         * CREATE statements are Room's own, from schemas/8.json. Tested in MigrationTest.
         */
        val MIGRATION_7_8_SQL = listOf(
            "ALTER TABLE `conversation_segments` ADD COLUMN `correctedText` TEXT",
            "ALTER TABLE `conversation_segments` ADD COLUMN `correctedBy` INTEGER",
            "CREATE TABLE IF NOT EXISTS `fixes` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `fromKey` TEXT NOT NULL, `fromText` TEXT NOT NULL, `toText` TEXT NOT NULL, `mode` TEXT NOT NULL, `timesSeen` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL)",
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_fixes_fromKey` ON `fixes` (`fromKey`)",
            "CREATE TABLE IF NOT EXISTS `correction_events` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `noteId` INTEGER NOT NULL, `startMs` INTEGER NOT NULL, `endMs` INTEGER NOT NULL, `modelText` TEXT NOT NULL, `beforeText` TEXT NOT NULL, `afterText` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, FOREIGN KEY(`noteId`) REFERENCES `notes`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            "CREATE INDEX IF NOT EXISTS `index_correction_events_noteId` ON `correction_events` (`noteId`)",
        )

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_7_8_SQL.forEach(db::execSQL)
            }
        }

        /** 8 -> 9: "Who said this?" (decision 174). One nullable column: every existing line reads "not changed". */
        const val MIGRATION_8_9_SQL = "ALTER TABLE `conversation_segments` ADD COLUMN `correctedSpeaker` INTEGER"

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(MIGRATION_8_9_SQL)
            }
        }

        /** 9 -> 10: pinned notes (decision 335). One nullable column: every existing note reads "not pinned". */
        const val MIGRATION_9_10_SQL = "ALTER TABLE `notes` ADD COLUMN `pinnedAt` INTEGER"

        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(MIGRATION_9_10_SQL)
            }
        }

        /** 10 -> 11: an image on a text note (decision 370). One nullable column: no existing note has one. */
        const val MIGRATION_10_11_SQL = "ALTER TABLE `notes` ADD COLUMN `imageText` TEXT"

        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(MIGRATION_10_11_SQL)
            }
        }

        /**
         * 11 -> 12: people pages (decision 390). Three new, empty tables; no existing row is copied or
         * rewritten and `notes` isn't touched, so nothing can CASCADE. The CREATE statements are Room's
         * own, from schemas/12.json. Tested in MigrationChainTest and on a copy of the real database.
         */
        val MIGRATION_11_12_SQL = listOf(
            "CREATE TABLE IF NOT EXISTS `people` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `nameKey` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)",
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_people_nameKey` ON `people` (`nameKey`)",
            "CREATE TABLE IF NOT EXISTS `conversation_speakers` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `noteId` INTEGER NOT NULL, `speaker` INTEGER NOT NULL, `personId` INTEGER, `voiceprint` BLOB, `voiceprintModel` TEXT, `suggestDismissed` INTEGER NOT NULL DEFAULT 0, FOREIGN KEY(`noteId`) REFERENCES `notes`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`personId`) REFERENCES `people`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )",
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_conversation_speakers_noteId_speaker` ON `conversation_speakers` (`noteId`, `speaker`)",
            "CREATE INDEX IF NOT EXISTS `index_conversation_speakers_personId` ON `conversation_speakers` (`personId`)",
            "CREATE TABLE IF NOT EXISTS `bookmarks` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `noteId` INTEGER NOT NULL, `atMs` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, FOREIGN KEY(`noteId`) REFERENCES `notes`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            "CREATE INDEX IF NOT EXISTS `index_bookmarks_noteId` ON `bookmarks` (`noteId`)",
        )

        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_11_12_SQL.forEach(db::execSQL)
            }
        }

        /**
         * 12 -> 13: "unsure words" (decisions 540-549). One nullable column on conversation_segments; every
         * existing line keeps everything and simply has no scores (no underlines). Tested in MigrationTest and
         * MigrationChainTest.
         */
        val MIGRATION_12_13_SQL = listOf("ALTER TABLE `conversation_segments` ADD COLUMN `wordScores` TEXT")

        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_12_13_SQL.forEach(db::execSQL)
            }
        }

        /**
         * 13 -> 14: note titles (decision 620) and several images per note (decision 624). One nullable column
         * (every note reads "no title", so the list looks as before) and one new, empty table with its index.
         * No existing row is copied or rewritten and `notes` isn't rebuilt, so nothing can CASCADE. The CREATE
         * statements are Room's own, from schemas/14.json. Tested in MigrationTest and MigrationChainTest.
         */
        val MIGRATION_13_14_SQL = listOf(
            "ALTER TABLE `notes` ADD COLUMN `title` TEXT",
            "CREATE TABLE IF NOT EXISTS `note_images` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `noteId` INTEGER NOT NULL, `position` INTEGER NOT NULL, `file` TEXT NOT NULL, `hash` TEXT, `text` TEXT, `addedAt` INTEGER NOT NULL, FOREIGN KEY(`noteId`) REFERENCES `notes`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            "CREATE INDEX IF NOT EXISTS `index_note_images_noteId` ON `note_images` (`noteId`)",
        )

        val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_13_14_SQL.forEach(db::execSQL)
            }
        }

        /**
         * 14 -> 15: tasks (decisions 660, 674). One new, empty table and two indexes; nothing else changes, so
         * nothing can be lost or CASCADE. The CREATE statements are Room's own, from schemas/15.json. Tested in
         * MigrationTest and MigrationChainTest.
         */
        val MIGRATION_14_15_SQL = listOf(
            "CREATE TABLE IF NOT EXISTS `tasks` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `done` INTEGER NOT NULL, `doneAt` INTEGER, `dueDay` TEXT, `remindAt` INTEGER, `noteId` INTEGER, `noteCreatedAt` INTEGER, `lineText` TEXT, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `position` INTEGER NOT NULL)",
            "CREATE INDEX IF NOT EXISTS `index_tasks_done_dueDay` ON `tasks` (`done`, `dueDay`)",
            "CREATE INDEX IF NOT EXISTS `index_tasks_noteId` ON `tasks` (`noteId`)",
        )

        val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_14_15_SQL.forEach(db::execSQL)
            }
        }

        /**
         * Gives every image attached the pre-14 way (one per text note, in notes.imageFile and imageText) its
         * row in note_images, as image 1 (decision 625). The note keeps those columns: since version 14 they
         * hold the first image's file and the text of all its images, which the list, search and Ask read.
         *
         * Idempotent (NOT EXISTS): a note that already has rows here is skipped, so it is safe to run at every
         * open and after every restore. Run at open rather than inside MIGRATION_13_14 so the migration stays
         * "additions only" (MigrationChainTest), and so the same line also fixes up notes restored later from
         * an old backup. Screenshot notes are never touched: their image is the note itself.
         */
        const val ADOPT_ATTACHED_IMAGES_SQL =
            "INSERT INTO `note_images` (`noteId`, `position`, `file`, `hash`, `text`, `addedAt`) " +
                "SELECT `id`, 0, `imageFile`, `imageHash`, `imageText`, `createdAt` FROM `notes` " +
                "WHERE `type` != 'SCREENSHOT' AND `imageFile` IS NOT NULL " +
                "AND NOT EXISTS (SELECT 1 FROM `note_images` WHERE `note_images`.`noteId` = `notes`.`id`)"
    }
}
