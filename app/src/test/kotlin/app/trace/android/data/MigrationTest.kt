package app.trace.android.data

import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Runs the hand-written 4 -> 5 migration (TraceDatabase.MIGRATION_4_5_SQL) on a
 * real SQLite database on the PC: a version 4 database built from the committed
 * schemas/4.json, with a note and a conversation segment in it, foreign keys ON
 * (as on the phone). Afterwards the tables must match schemas/5.json, and
 * nothing may be lost. DECISIONS.md #88.
 */
class MigrationTest {

    private val dir = File("schemas/app.trace.android.data.TraceDatabase")
    private val db: Connection = DriverManager.getConnection("jdbc:sqlite::memory:")

    @After
    fun close() = db.close()

    private fun schema(version: Int) = JSONObject(File(dir, "$version.json").readText()).getJSONObject("database")

    private fun exec(sql: String) = db.createStatement().use { it.execute(sql) }

    /** Creates every table and index of [version] exactly as Room would. */
    private fun createVersion(version: Int) {
        val entities = schema(version).getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val e = entities.getJSONObject(i)
            val table = e.getString("tableName")
            exec(e.getString("createSql").replace("\${TABLE_NAME}", table))
            val indices = e.optJSONArray("indices") ?: continue
            for (j in 0 until indices.length()) exec(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
        }
    }

    private fun columns(table: String): List<String> =
        db.createStatement().use { s -> s.executeQuery("PRAGMA table_info(`$table`)").use { r -> buildList { while (r.next()) add(r.getString("name")) } } }

    private fun indices(table: String): Set<String> =
        db.createStatement().use { s -> s.executeQuery("PRAGMA index_list(`$table`)").use { r -> buildSet { while (r.next()) add(r.getString("name")) } } }

    private fun expected(version: Int, table: String, key: String): List<String> {
        val entities = schema(version).getJSONArray("entities")
        val e = (0 until entities.length()).map { entities.getJSONObject(it) }.single { it.getString("tableName") == table }
        val array = e.getJSONArray(key)
        return (0 until array.length()).map { array.getJSONObject(it).getString(if (key == "fields") "columnName" else "name") }
    }

    @Test
    fun version4To5_keepsEveryNoteAndSegment_andMatchesSchema5() {
        createVersion(4)
        exec("PRAGMA foreign_keys = ON")
        exec(
            "INSERT INTO notes (id, text, createdAt, type, editedAt, audioFile, audioDurationMs, transcriptPending) " +
                "VALUES (7, 'family talk', 1733450130000, 'CONVERSATION', NULL, 'conv-1.wav', 60000, 0)",
        )
        exec("INSERT INTO notes (id, text, createdAt, type) VALUES (8, 'milk', 1733450131000, 'TEXT')")
        exec("INSERT INTO conversation_segments (noteId, startMs, endMs, speaker, text) VALUES (7, 0, 5000, 'Me', 'namaste')")

        db.autoCommit = false // Room runs migrations inside one transaction
        TraceDatabase.MIGRATION_4_5_SQL.forEach(::exec)
        db.commit()

        assertEquals(expected(5, "notes", "fields"), columns("notes"))
        assertEquals(expected(5, "notes", "indices").toSet(), indices("notes"))
        assertEquals(expected(5, "conversation_segments", "fields"), columns("conversation_segments"))

        db.createStatement().use { s ->
            s.executeQuery("SELECT * FROM notes WHERE id = 7").use { r ->
                r.next()
                assertEquals("family talk", r.getString("text"))
                assertEquals("conv-1.wav", r.getString("audioFile"))
                assertNull(r.getString("imageFile")) // old notes: "not a screenshot"
                assertNull(r.getString("imageHash"))
                assertNull(r.getString("sourceApp"))
            }
            s.executeQuery("SELECT COUNT(*) FROM notes").use { r -> r.next(); assertEquals(2, r.getInt(1)) }
            // The reason this migration is hand-written: the segments must survive.
            s.executeQuery("SELECT text FROM conversation_segments WHERE noteId = 7").use { r -> r.next(); assertEquals("namaste", r.getString(1)) }
        }
    }

    @Test
    fun version5_acceptsAScreenshotNote() {
        createVersion(4)
        TraceDatabase.MIGRATION_4_5_SQL.forEach(::exec)
        exec(
            "INSERT INTO notes (text, createdAt, type, imageFile, imageHash, sourceApp) " +
                "VALUES ('OTP 4821', 1, 'SCREENSHOT', 'shot-1.webp', 'ab', 'Chrome')",
        )
        db.createStatement().use { s ->
            s.executeQuery("SELECT transcriptPending, imageFile FROM notes").use { r ->
                r.next()
                assertEquals(0, r.getInt(1)) // default from version 3 still applies
                assertEquals("shot-1.webp", r.getString(2))
            }
        }
    }

    @Test
    fun version5To6_keepsEveryNoteAndSegment_addsAnEmptySummary_andMatchesSchema6() {
        createVersion(5)
        exec("PRAGMA foreign_keys = ON")
        exec("INSERT INTO notes (id, text, createdAt, type, audioFile, transcriptPending) VALUES (7, 'family talk', 1, 'CONVERSATION', 'conv-1.wav', 0)")
        exec("INSERT INTO notes (id, text, createdAt, type, imageFile, imageHash) VALUES (8, 'OTP 4821', 2, 'SCREENSHOT', 'shot-1.webp', 'ab')")
        exec("INSERT INTO conversation_segments (noteId, startMs, endMs, speaker, text) VALUES (7, 0, 5000, 0, 'namaste')")

        db.autoCommit = false
        TraceDatabase.MIGRATION_5_6_SQL.forEach(::exec)
        db.commit()

        assertEquals(expected(6, "notes", "fields"), columns("notes"))
        assertEquals(expected(6, "notes", "indices").toSet(), indices("notes"))
        assertEquals(expected(6, "conversation_segments", "fields"), columns("conversation_segments"))
        db.createStatement().use { s ->
            s.executeQuery("SELECT text, imageHash, summary FROM notes ORDER BY id").use { r ->
                r.next()
                assertEquals("family talk", r.getString(1))
                assertNull(r.getString(3)) // "no summary yet": written later in the background
                r.next()
                assertEquals("ab", r.getString(2))
                assertNull(r.getString(3))
            }
            s.executeQuery("SELECT COUNT(*) FROM conversation_segments WHERE noteId = 7").use { r -> r.next(); assertEquals(1, r.getInt(1)) }
        }
    }

    @Test
    fun version6To7_keepsEveryNoteAndSegment_oldConversationsStayHindi_andMatchesSchema7() {
        createVersion(6)
        exec("PRAGMA foreign_keys = ON")
        exec("INSERT INTO notes (id, text, createdAt, type, audioFile, transcriptPending, summary) VALUES (7, 'family talk', 1, 'CONVERSATION', 'conv-1.wav', 0, 'They talked.')")
        exec("INSERT INTO notes (id, text, createdAt, type) VALUES (8, 'buy milk', 2, 'TEXT')")
        exec("INSERT INTO conversation_segments (noteId, startMs, endMs, speaker, text) VALUES (7, 0, 5000, 0, 'namaste')")

        db.autoCommit = false
        TraceDatabase.MIGRATION_6_7_SQL.forEach(::exec)
        db.commit()

        assertEquals(expected(7, "notes", "fields"), columns("notes"))
        assertEquals(expected(7, "notes", "indices").toSet(), indices("notes"))
        assertEquals(expected(7, "conversation_segments", "fields"), columns("conversation_segments"))
        db.createStatement().use { s ->
            s.executeQuery("SELECT text, summary, language FROM notes ORDER BY id").use { r ->
                r.next()
                assertEquals("family talk", r.getString(1))
                assertEquals("They talked.", r.getString(2))
                assertNull(r.getString(3)) // NULL = Hindi conversation, as it was transcribed
                r.next()
                assertNull(r.getString(3))
            }
            s.executeQuery("SELECT COUNT(*) FROM conversation_segments WHERE noteId = 7").use { r -> r.next(); assertEquals(1, r.getInt(1)) }
        }
    }

    /** Decision 161: 7 -> 8 keeps every line, marks none corrected, adds the two empty tables exactly as Room makes them. */
    @Test
    fun version7To8_keepsEveryNoteAndSegment_nothingCorrected_andMatchesSchema8() {
        createVersion(7)
        exec("PRAGMA foreign_keys = ON")
        exec("INSERT INTO notes (id, text, createdAt, type, audioFile, transcriptPending, summary) VALUES (7, 'family talk', 1, 'CONVERSATION', 'conv-1.wav', 0, 'They talked.')")
        exec("INSERT INTO conversation_segments (noteId, startMs, endMs, speaker, text) VALUES (7, 0, 5000, 0, 'namaste')")

        db.autoCommit = false
        TraceDatabase.MIGRATION_7_8_SQL.forEach(::exec)
        db.commit()

        for (table in listOf("notes", "conversation_segments", "fixes", "correction_events")) {
            assertEquals(table, expected(8, table, "fields"), columns(table))
        }
        assertEquals(expected(8, "fixes", "indices").toSet(), indices("fixes").filterNot { it.startsWith("sqlite_") }.toSet())
        assertEquals(expected(8, "correction_events", "indices").toSet(), indices("correction_events"))
        db.createStatement().use { s ->
            s.executeQuery("SELECT text, correctedText, correctedBy FROM conversation_segments").use { r ->
                r.next()
                assertEquals("namaste", r.getString(1))
                assertNull(r.getString(2))
                assertNull(r.getObject(3))
            }
            // The history goes with its conversation.
            exec("INSERT INTO correction_events (noteId, startMs, endMs, modelText, beforeText, afterText, createdAt) VALUES (7, 0, 5000, 'नमस्ते', 'namaste', 'namaste ji', 2)")
            exec("DELETE FROM notes WHERE id = 7")
            s.executeQuery("SELECT COUNT(*) FROM correction_events").use { r -> r.next(); assertEquals(0, r.getInt(1)) }
        }
    }

    /** Decision 174: 8 -> 9 keeps every line and its correction, with no speaker changed, exactly as Room makes it. */
    @Test
    fun version8To9_keepsCorrections_noSpeakerChanged_andMatchesSchema9() {
        createVersion(8)
        exec("INSERT INTO notes (id, text, createdAt, type, audioFile, transcriptPending) VALUES (7, 'family talk', 1, 'CONVERSATION', 'conv-1.wav', 0)")
        exec("INSERT INTO conversation_segments (noteId, startMs, endMs, speaker, text, correctedText, correctedBy) VALUES (7, 0, 5000, 2, 'नमस्ते', 'namaste ji', 1)")

        db.autoCommit = false
        exec(TraceDatabase.MIGRATION_8_9_SQL)
        db.commit()

        for (table in listOf("notes", "conversation_segments", "fixes", "correction_events")) {
            assertEquals(table, expected(9, table, "fields"), columns(table))
        }
        db.createStatement().use { s ->
            s.executeQuery("SELECT speaker, correctedText, correctedBy, correctedSpeaker FROM conversation_segments").use { r ->
                r.next()
                assertEquals(2, r.getInt(1))
                assertEquals("namaste ji", r.getString(2))
                assertEquals(1, r.getInt(3))
                assertNull(r.getObject(4))
            }
        }
    }

    /** 9 -> 10 (decision 335): every existing note reads "not pinned"; nothing else changes. */
    @Test
    fun version9To10_noNoteIsPinned_andMatchesSchema10() {
        createVersion(9)
        exec("INSERT INTO notes (id, text, createdAt, type, transcriptPending) VALUES (7, 'buy milk', 1, 'TEXT', 0)")
        exec("INSERT INTO notes (id, text, createdAt, type, audioFile, transcriptPending) VALUES (8, 'family talk', 2, 'CONVERSATION', 'conv-1.wav', 0)")

        db.autoCommit = false
        exec(TraceDatabase.MIGRATION_9_10_SQL)
        db.commit()

        for (table in listOf("notes", "conversation_segments", "fixes", "correction_events")) {
            assertEquals(table, expected(10, table, "fields"), columns(table))
        }
        db.createStatement().use { s ->
            s.executeQuery("SELECT id, text, pinnedAt FROM notes ORDER BY id").use { r ->
                r.next()
                assertEquals(7, r.getInt(1))
                assertEquals("buy milk", r.getString(2))
                assertNull(r.getObject(3))
                r.next()
                assertEquals(8, r.getInt(1))
                assertNull(r.getObject(3))
            }
        }
    }

    /** 10 -> 11 (decision 370): no existing note has an attached image's text; nothing else changes. */
    @Test
    fun version10To11_noNoteHasImageText_andMatchesSchema11() {
        createVersion(10)
        exec("INSERT INTO notes (id, text, createdAt, type, transcriptPending, pinnedAt) VALUES (7, 'buy milk', 1, 'TEXT', 0, 5)")
        exec("INSERT INTO notes (id, text, createdAt, type, imageFile, imageHash, transcriptPending) VALUES (8, 'bill total 450', 2, 'SCREENSHOT', 'shot-1.webp', 'abc', 0)")

        db.autoCommit = false
        exec(TraceDatabase.MIGRATION_10_11_SQL)
        db.commit()

        for (table in listOf("notes", "conversation_segments", "fixes", "correction_events")) {
            assertEquals(table, expected(11, table, "fields"), columns(table))
        }
        db.createStatement().use { s ->
            s.executeQuery("SELECT id, text, pinnedAt, imageFile, imageText FROM notes ORDER BY id").use { r ->
                r.next()
                assertEquals(7, r.getInt(1))
                assertEquals("buy milk", r.getString(2))
                assertEquals(5L, r.getLong(3))
                assertNull(r.getObject(5))
                r.next()
                assertEquals(8, r.getInt(1))
                assertEquals("shot-1.webp", r.getString(4))
                assertNull(r.getObject(5))
            }
        }
    }

    /** 11 -> 12 (decision 390): three new empty tables that accept rows; no existing table changes. */
    @Test
    fun version11To12_addsPeopleSpeakersAndBookmarks_andMatchesSchema12() {
        createVersion(11)
        exec("INSERT INTO notes (id, text, createdAt, type, transcriptPending) VALUES (7, '[0:01] Speaker 1: haan', 1, 'CONVERSATION', 0)")

        db.autoCommit = false
        TraceDatabase.MIGRATION_11_12_SQL.forEach(::exec)
        db.commit()

        for (table in listOf("notes", "conversation_segments", "fixes", "correction_events", "people", "conversation_speakers", "bookmarks")) {
            assertEquals(table, expected(12, table, "fields"), columns(table))
        }
        exec("INSERT INTO people (id, name, nameKey, createdAt) VALUES (1, 'Papa', 'papa', 2)")
        exec("INSERT INTO conversation_speakers (noteId, speaker, personId) VALUES (7, 1, 1)")
        exec("INSERT INTO bookmarks (noteId, atMs, createdAt) VALUES (7, 61000, 3)")
        db.createStatement().use { s ->
            s.executeQuery("SELECT suggestDismissed, voiceprint FROM conversation_speakers").use { r ->
                r.next()
                assertEquals(0, r.getInt(1))
                assertNull(r.getObject(2))
            }
            s.executeQuery("SELECT text FROM notes WHERE id = 7").use { r ->
                r.next()
                assertEquals("[0:01] Speaker 1: haan", r.getString(1))
            }
        }
    }

    /**
     * Keyword search's real SQL on the newest database: words in the summary and in an attached image's
     * text (decision 370) count, NULL summaries and image texts don't break it.
     */
    @Test
    fun keywordSearchFindsWordsInTheSummary() {
        createVersion(14)
        exec("INSERT INTO notes (id, text, createdAt, type, title) VALUES (4, 'hotel and taxi', 4, 'TEXT', 'Goa trip')")
        exec("INSERT INTO notes (id, text, createdAt, type, imageFile, imageText) VALUES (3, 'parking slip', 3, 'TEXT', 'note-1.webp', 'Level B2 bay 41')")
        exec("INSERT INTO notes (id, text, createdAt, type, summary) VALUES (1, '[0:01] Me: shaadi ki taiyari', 1, 'CONVERSATION', 'They planned the wedding hall booking.')")
        exec("INSERT INTO notes (id, text, createdAt, type) VALUES (2, 'buy milk for the wedding', 2, 'TEXT')")
        fun search(vararg words: String): List<Long> {
            val q = app.trace.android.search.KeywordSearch.sql(words.toList())
            return db.prepareStatement(q.sql).use { st ->
                q.args.forEachIndexed { i, a -> st.setString(i + 1, a) }
                st.executeQuery().use { r -> buildList { while (r.next()) add(r.getLong("id")) } }
            }
        }
        assertEquals(listOf(1L), search("hall")) // only in the summary
        assertEquals(listOf(2L, 1L), search("wedding")) // text of one, summary of the other; newest first
        assertEquals(listOf(1L), search("shaadi", "BOOKING")) // one word in each part, any case
        assertEquals(listOf(2L), search("milk")) // a note without summary (NULL) still matches
        assertEquals(emptyList<Long>(), search("taiyariThey")) // no match across the seam
        assertEquals(listOf(3L), search("bay", "parking")) // the attached image's text and the typed text
        assertEquals(emptyList<Long>(), search("slipLevel")) // no match across that seam either
        assertEquals(listOf(4L), search("goa", "taxi")) // a word of the title (decision 621) and one of the text
        assertEquals(emptyList<Long>(), search("taxiGoa"))
    }

    /**
     * Why MIGRATION_4_5 is hand-written: the AutoMigration Room generated for
     * this change (copied here from build/generated) rebuilds `notes`, and with
     * foreign keys on, its DROP TABLE cascades into conversation_segments.
     */
    @Test
    fun roomsGeneratedRebuild_wouldHaveDeletedConversationSegments() {
        createVersion(4)
        exec("PRAGMA foreign_keys = ON")
        exec("INSERT INTO notes (id, text, createdAt, type) VALUES (7, 'talk', 1, 'CONVERSATION')")
        exec("INSERT INTO conversation_segments (noteId, startMs, endMs, speaker, text) VALUES (7, 0, 5000, 'Me', 'namaste')")
        listOf(
            "CREATE TABLE IF NOT EXISTS `_new_notes` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `text` TEXT NOT NULL, " +
                "`createdAt` INTEGER NOT NULL, `type` TEXT NOT NULL, `editedAt` INTEGER, `audioFile` TEXT, `audioDurationMs` INTEGER, " +
                "`transcriptPending` INTEGER NOT NULL DEFAULT 0, `imageFile` TEXT, `imageHash` TEXT, `sourceApp` TEXT)",
            "INSERT INTO `_new_notes` (`id`,`text`,`createdAt`,`type`,`editedAt`,`audioFile`,`audioDurationMs`,`transcriptPending`) " +
                "SELECT `id`,`text`,`createdAt`,`type`,`editedAt`,`audioFile`,`audioDurationMs`,`transcriptPending` FROM `notes`",
            "DROP TABLE `notes`",
            "ALTER TABLE `_new_notes` RENAME TO `notes`",
        ).forEach(::exec)
        db.createStatement().use { s ->
            s.executeQuery("SELECT COUNT(*) FROM notes").use { r -> r.next(); assertEquals(1, r.getInt(1)) }
            s.executeQuery("SELECT COUNT(*) FROM conversation_segments").use { r -> r.next(); assertEquals(0, r.getInt(1)) } // gone
        }
    }

    @Test
    fun version12To13_addsWordScores_keepsEveryLine() {
        createVersion(12)
        exec("INSERT INTO conversation_segments (noteId, startMs, endMs, speaker, text, correctedText) VALUES (1, 0, 1500, 2, 'क्या इसका स्वाद', 'kya iska swaad')")
        TraceDatabase.MIGRATION_12_13_SQL.forEach(::exec)
        assertEquals(expected(13, "conversation_segments", "fields"), columns("conversation_segments"))
        db.createStatement().use { st ->
            st.executeQuery("SELECT text, correctedText, wordScores FROM conversation_segments").use { r ->
                r.next()
                assertEquals("क्या इसका स्वाद", r.getString(1))
                assertEquals("kya iska swaad", r.getString(2))
                assertNull(r.getString(3))
            }
        }
    }

    /**
     * 13 -> 14 (decisions 620, 624, 625): notes get a title column (no note has one yet), and the new
     * note_images table. The migration copies nothing; ADOPT_ATTACHED_IMAGES_SQL, run when the database
     * opens, gives an old attached image its row, once, and leaves screenshots alone.
     */
    @Test
    fun version13To14_addsTitleAndNoteImages_thenAdoptsTheOldImageOnce() {
        createVersion(13)
        exec("PRAGMA foreign_keys = ON")
        exec("INSERT INTO notes (id, text, createdAt, type, transcriptPending, imageFile, imageHash, imageText) VALUES (7, 'Parking', 1, 'TEXT', 0, 'note-1.webp', 'ab', 'Bay 41')")
        exec("INSERT INTO notes (id, text, createdAt, type, transcriptPending, imageFile, imageHash) VALUES (8, 'OTP 4821', 2, 'SCREENSHOT', 0, 'shot-1.webp', 'cd')")
        exec("INSERT INTO notes (id, text, createdAt, type, transcriptPending) VALUES (9, 'milk', 3, 'TEXT', 0)")

        db.autoCommit = false
        TraceDatabase.MIGRATION_13_14_SQL.forEach(::exec)
        db.commit()
        db.autoCommit = true
        for (table in listOf("notes", "note_images")) assertEquals(table, expected(14, table, "fields"), columns(table))
        assertEquals(setOf("index_note_images_noteId"), indices("note_images"))
        fun count(sql: String) = db.createStatement().use { s -> s.executeQuery(sql).use { r -> r.next(); r.getInt(1) } }
        assertEquals(0, count("SELECT COUNT(*) FROM note_images"))
        assertEquals(0, count("SELECT COUNT(*) FROM notes WHERE title IS NOT NULL"))

        exec(TraceDatabase.ADOPT_ATTACHED_IMAGES_SQL)
        exec(TraceDatabase.ADOPT_ATTACHED_IMAGES_SQL) // the next open: nothing more
        db.createStatement().use { s ->
            s.executeQuery("SELECT noteId, position, file, hash, text, addedAt FROM note_images").use { r ->
                r.next()
                assertEquals(7, r.getInt(1))
                assertEquals(0, r.getInt(2))
                assertEquals("note-1.webp", r.getString(3))
                assertEquals("ab", r.getString(4))
                assertEquals("Bay 41", r.getString(5))
                assertEquals(1L, r.getLong(6))
                assertEquals(false, r.next()) // one row: not the screenshot, not the note without an image
            }
        }
        // The note keeps its columns (first image, image text), which the list and search read.
        assertEquals(1, count("SELECT COUNT(*) FROM notes WHERE id = 7 AND imageFile = 'note-1.webp' AND imageText = 'Bay 41'"))
        // CASCADE: deleting the note deletes its image row.
        exec("DELETE FROM notes WHERE id = 7")
        assertEquals(0, count("SELECT COUNT(*) FROM note_images"))
    }

    /** 14 -> 15 (decisions 660, 674): the new, empty tasks table and its indexes; every note stays as it was. */
    @Test
    fun version14To15_addsTasks_keepsEveryNote() {
        createVersion(14)
        exec("INSERT INTO notes (id, text, createdAt, type, transcriptPending, title) VALUES (5, 'Task for tomorrow\n[ ] get drive', 1, 'TEXT', 0, 'Kal')")
        TraceDatabase.MIGRATION_14_15_SQL.forEach(::exec)
        assertEquals(expected(15, "tasks", "fields"), columns("tasks"))
        assertEquals(setOf("index_tasks_done_dueDay", "index_tasks_noteId"), indices("tasks"))
        assertEquals(expected(15, "notes", "fields"), columns("notes"))
        db.createStatement().use { s ->
            s.executeQuery("SELECT text, title FROM notes WHERE id = 5").use { r ->
                r.next()
                assertEquals("Task for tomorrow\n[ ] get drive", r.getString(1))
                assertEquals("Kal", r.getString(2))
            }
            s.executeQuery("SELECT COUNT(*) FROM tasks").use { r -> r.next(); assertEquals(0, r.getInt(1)) }
        }
    }
}
