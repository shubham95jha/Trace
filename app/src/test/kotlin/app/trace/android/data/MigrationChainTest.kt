package app.trace.android.data

import androidx.room.migration.Migration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The whole upgrade path, on real SQLite on the PC: a database of every old
 * version (1, 2, 3 ... up to the newest schema file), filled with realistic
 * notes, upgraded step by step to the newest version exactly as Room does it
 * on the phone, then checked:
 *
 *  - Room's own schema check (the generated `onValidateSchema`, which the phone
 *    runs after every upgrade and which crashes the app if it fails) accepts it;
 *  - every table matches the newest schema file column by column, index by
 *    index, foreign key by foreign key;
 *  - every row is still there and no value changed: same text to the last
 *    byte, same ids, same numbers; new columns hold their defaults.
 *
 * The steps are the real ones: Room's generated AutoMigration classes (1->2,
 * 2->3, 3->4, from build/generated/ksp) and our hand-written Migration objects
 * (4->5, 5->6, 6->7) that TraceDatabase.create() registers.
 *
 * The user's real Trace is on version 3 and its database was created on
 * version 1 (4 Dec), so [realTraceHistory_v1ThenV3ThenUpgrade] replays that.
 */
class MigrationChainTest {

    private val steps get() = Upgrade.steps
    private val latest = Schemas.latest
    private val room get() = Upgrade.room
    private val fixtures get() = SampleNotes.all
    private val longText get() = SampleNotes.longText

    private fun upgrade(db: TestDatabase, from: Int, to: Int = latest) = Upgrade.upgrade(db, from, to)

    private fun run(step: Migration, db: TestDatabase) = Upgrade.run(step, db)

    private fun fill(db: TestDatabase, version: Int, since: IntRange = 1..version) = SampleNotes.fill(db, version, since)

    // -----------------------------------------------------------------------
    // Checks
    // -----------------------------------------------------------------------

    /** Every row of every table still there, every old value unchanged, every new column at its default. */
    private fun assertNothingLost(db: TestDatabase, before: Map<String, List<Map<String, Any?>>>) {
        for ((table, oldRows) in before) {
            val newRows = db.rows(table)
            assertEquals("rows in $table", oldRows.size, newRows.size)
            val newColumns = Schemas.columns(latest, table)
            oldRows.zip(newRows).forEach { (old, new) ->
                assertEquals("columns of $table", newColumns, new.keys.toList())
                for (column in newColumns) {
                    val expected = if (column in old) old[column] else Schemas.defaultValue(latest, table, column)
                    assertSame("$table id ${old["id"]} column $column", expected, new[column])
                }
            }
        }
        // Tables that didn't exist before the upgrade start empty.
        for (table in db.tables() - before.keys) assertEquals("new table $table", 0, db.count(table))
    }

    /** Equal value AND equal SQLite type (5 is not "5"), byte arrays by content. */
    private fun assertSame(message: String, expected: Any?, actual: Any?) {
        if (expected is ByteArray && actual is ByteArray) {
            assertTrue(message, expected.contentEquals(actual))
            return
        }
        assertEquals(message, expected, actual)
        assertEquals("$message (type)", expected?.javaClass, actual?.javaClass)
    }

    /**
     * The upgraded tables, compared with the newest schema file: columns
     * (order, type, NOT NULL, default, primary key), indices and foreign keys.
     * A column added by ALTER TABLE ... DEFAULT NULL reports its default as
     * "NULL", which SQLite treats exactly like no default; Room ignores it too.
     */
    private fun assertMatchesSchema(db: TestDatabase, version: Int = latest) {
        val entities = Schemas.entities(version)
        assertEquals("tables", entities.keys, db.tables())
        for ((table, e) in entities) {
            val pk = e.getJSONObject("primaryKey").getJSONArray("columnNames").strings()
            val expectedColumns = e.getJSONArray("fields").objects().map {
                val name = it.getString("columnName")
                listOf(name, it.getString("affinity"), it.optBoolean("notNull", false), it.optString("defaultValue", null), pk.indexOf(name) + 1)
            }
            val actualColumns = db.query("PRAGMA table_info(`$table`)").rows.map {
                val default = (it["dflt_value"] as String?)?.takeUnless { d -> d.equals("NULL", ignoreCase = true) }
                listOf(it["name"], it["type"], it["notnull"] == 1L, default, (it["pk"] as Long).toInt())
            }
            assertEquals("columns of $table", expectedColumns, actualColumns)

            val expectedIndices = e.optJSONArray("indices")?.objects().orEmpty()
                .map { listOf(it.getString("name"), it.getBoolean("unique"), it.getJSONArray("columnNames").strings()) }.toSet()
            val actualIndices = db.query("PRAGMA index_list(`$table`)").rows
                .filter { it["origin"] == "c" } // created by CREATE INDEX (not the primary key's own)
                .map { idx ->
                    val name = idx["name"] as String
                    val cols = db.query("PRAGMA index_info(`$name`)").rows.sortedBy { it["seqno"] as Long }.map { it["name"] as String }
                    listOf(name, idx["unique"] == 1L, cols)
                }.toSet()
            assertEquals("indices of $table", expectedIndices, actualIndices)

            val expectedKeys = e.optJSONArray("foreignKeys")?.objects().orEmpty().map {
                listOf(it.getString("table"), it.getJSONArray("columns").strings(), it.getJSONArray("referencedColumns").strings(), it.getString("onUpdate"), it.getString("onDelete"))
            }.toSet()
            val actualKeys = db.query("PRAGMA foreign_key_list(`$table`)").rows.groupBy { it["id"] }.values.map { parts ->
                val p = parts.sortedBy { it["seq"] as Long }
                listOf(p[0]["table"], p.map { it["from"] }, p.map { it["to"] }, p[0]["on_update"], p[0]["on_delete"])
            }.toSet()
            assertEquals("foreign keys of $table", expectedKeys, actualKeys)
        }
        assertEquals("integrity", "ok", db.query("PRAGMA integrity_check").rows.single().values.single())
        assertEquals("orphan rows", 0, db.query("PRAGMA foreign_key_check").rows.size)
    }

    // -----------------------------------------------------------------------
    // Tests
    // -----------------------------------------------------------------------

    @Test
    fun stepsCoverEveryVersion() {
        // One step per version, no gaps, ending at the newest schema file.
        steps.forEachIndexed { i, step ->
            assertEquals("step ${i + 1} starts at", i + 1, step.startVersion)
            assertEquals("step ${i + 1} ends at", i + 2, step.endVersion)
        }
        if (steps.last().endVersion != latest) {
            fail("schemas/$latest.json exists but the last step ends at ${steps.last().endVersion}: add MIGRATION_${latest - 1}_$latest to Upgrade.steps")
        }
        // The generated steps listed here are exactly the ones Room generated.
        val generated = TraceDatabase_Impl().createAutoMigrations(emptyMap()).map { it.startVersion to it.endVersion }
        val listedGenerated = steps.filter { it.javaClass.simpleName.startsWith("TraceDatabase_AutoMigration_") }
            .map { it.startVersion to it.endVersion }
        assertEquals(generated, listedGenerated)
        assertEquals("Room's open helper version", latest, room.version)
    }

    /**
     * Decision #88: Room once generated "copy notes, DROP TABLE notes, rename"
     * for an upgrade, which with foreign keys on deletes every conversation's
     * transcript lines. So every step may only add: new columns, new tables,
     * new indices. A step that needs anything else (dropping, renaming,
     * rewriting rows) must be looked at by a person and then allowed here.
     */
    @Test
    fun everyStepOnlyAddsColumnsTablesAndIndices() {
        val allowed = listOf(
            Regex("""ALTER TABLE `\w+` ADD COLUMN `\w+` .*"""),
            Regex("""CREATE TABLE IF NOT EXISTS `\w+` .*"""),
            Regex("""CREATE (UNIQUE )?INDEX IF NOT EXISTS `\w+` ON `\w+` .*"""),
        )
        for (step in steps) {
            TestDatabase().use { db ->
                db.createVersion(step.startVersion)
                db.log.clear()
                run(step, db)
                val other = db.log.filterNot { sql -> allowed.any { it.matches(sql.trim()) } }
                assertTrue("step ${step.startVersion}->${step.endVersion} runs more than additions: $other", other.isEmpty())
                assertTrue("step ${step.startVersion}->${step.endVersion} runs nothing", db.log.isNotEmpty())
            }
        }
    }

    /** The SQL Room generated for 1->2, 2->3 and 3->4, pinned: a Room update that changes it must be looked at. */
    @Test
    fun generatedStepsRunExactlyTheExpectedSql() {
        val expected = mapOf(
            1 to listOf("ALTER TABLE `notes` ADD COLUMN `editedAt` INTEGER DEFAULT NULL"),
            2 to listOf(
                "ALTER TABLE `notes` ADD COLUMN `audioFile` TEXT DEFAULT NULL",
                "ALTER TABLE `notes` ADD COLUMN `audioDurationMs` INTEGER DEFAULT NULL",
                "ALTER TABLE `notes` ADD COLUMN `transcriptPending` INTEGER NOT NULL DEFAULT 0",
            ),
            3 to listOf(
                "CREATE TABLE IF NOT EXISTS `conversation_segments` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`noteId` INTEGER NOT NULL, `startMs` INTEGER NOT NULL, `endMs` INTEGER NOT NULL, `speaker` INTEGER NOT NULL, " +
                    "`text` TEXT NOT NULL, FOREIGN KEY(`noteId`) REFERENCES `notes`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                "CREATE INDEX IF NOT EXISTS `index_conversation_segments_noteId` ON `conversation_segments` (`noteId`)",
            ),
            4 to TraceDatabase.MIGRATION_4_5_SQL,
            5 to TraceDatabase.MIGRATION_5_6_SQL,
            6 to TraceDatabase.MIGRATION_6_7_SQL,
            8 to listOf(TraceDatabase.MIGRATION_8_9_SQL),
            9 to listOf(TraceDatabase.MIGRATION_9_10_SQL),
            10 to listOf(TraceDatabase.MIGRATION_10_11_SQL),
            11 to TraceDatabase.MIGRATION_11_12_SQL,
            12 to TraceDatabase.MIGRATION_12_13_SQL,
            13 to TraceDatabase.MIGRATION_13_14_SQL,
            14 to TraceDatabase.MIGRATION_14_15_SQL,
        )
        for (step in steps.filter { it.startVersion in expected }) {
            TestDatabase().use { db ->
                db.createVersion(step.startVersion)
                db.log.clear()
                run(step, db)
                assertEquals("step ${step.startVersion}->${step.endVersion}", expected[step.startVersion], db.log)
            }
        }
    }

    /** From every older version to the newest: Room accepts it, the tables match the schema, nothing is lost. */
    @Test
    fun everyOldVersion_upgradesToTheNewest_keepingEveryValue() {
        for (from in 1 until latest) {
            TestDatabase().use { db ->
                db.createVersion(from)
                fill(db, from)
                val before = db.tables().associateWith { db.rows(it) }
                assertTrue("version $from has notes", before.getValue("notes").isNotEmpty())
                upgrade(db, from)
                assertMatchesSchema(db)
                assertNothingLost(db, before)
            }
        }
    }

    /**
     * The real Trace's history: created on version 1 (4 Dec), notes added,
     * upgraded to 2 and then 3 on the phone (5 Dec), more notes and voice notes
     * added, and now upgraded to the newest version. Its notes table was built
     * by ALTER TABLE (not created fresh at version 3), which this replays.
     */
    @Test
    fun realTraceHistory_v1ThenV3ThenUpgrade() {
        TestDatabase().use { db ->
            db.createVersion(1)
            fill(db, version = 1)
            upgrade(db, from = 1, to = 3)
            fill(db, version = 3, since = 2..3) // edited and voice notes, written after the phone's upgrade to 3
            val before = mapOf("notes" to db.rows("notes"))
            assertEquals(fixtures.count { it.table == "notes" && it.since <= 3 }, before.getValue("notes").size)

            upgrade(db, from = 3)
            assertMatchesSchema(db)
            assertNothingLost(db, before)

            // Spelled out for the notes that matter most.
            val notes = db.rows("notes").associateBy { it["id"] }
            val pending = notes.getValue(11L)
            assertEquals("", pending["text"])
            assertEquals(1L, pending["transcriptPending"]) // still waiting: the new app transcribes it
            assertEquals("voice-1733390500000", pending["audioFile"]) // the v3 name without ".wav" is kept (#81)
            assertEquals(1_500L, pending["audioDurationMs"])
            assertEquals(1_733_383_700_000L, notes.getValue(9L)["editedAt"])
            assertEquals(longText, notes.getValue(3L)["text"])
            assertEquals(fixtures[3].values["text"], notes.getValue(4L)["text"]) // emoji with joiners and flags, byte for byte
            for (note in notes.values) {
                for (column in listOf("imageFile", "imageHash", "sourceApp", "summary", "language", "pinnedAt", "imageText", "title")) {
                    assertNull("note ${note["id"]} $column", note[column])
                }
            }
            assertEquals(0, db.count("conversation_segments"))
        }
    }

    /**
     * Decision 625: after the upgrade, opening the database (TraceDatabase's callback) gives every image attached
     * the pre-14 way its row in note_images, from every old version that could have one, and only once.
     */
    @Test
    fun upgradedImages_areAdoptedIntoNoteImages_once() {
        for (from in 11..13) { // the versions with one image per note, before note_images
            TestDatabase().use { db ->
                db.createVersion(from)
                fill(db, from)
                upgrade(db, from)
                db.exec(TraceDatabase.ADOPT_ATTACHED_IMAGES_SQL)
                db.exec(TraceDatabase.ADOPT_ATTACHED_IMAGES_SQL)
                val images = db.rows("note_images")
                val expected = fixtures.single { it.table == "note_images" && it.values["noteId"] == 21L }.values
                assertEquals("from $from", 1, images.size)
                for (column in expected.keys - "id") assertSame("from $from: $column", expected[column], images.single()[column])
                assertMatchesSchema(db)
            }
        }
    }

    /** A version-3 database created fresh at version 3 (Trace dev, or the real Trace if it was reinstalled). */
    @Test
    fun freshV3_upgrade() {
        TestDatabase().use { db ->
            db.createVersion(3)
            fill(db, 3)
            val before = mapOf("notes" to db.rows("notes"))
            upgrade(db, from = 3)
            assertMatchesSchema(db)
            assertNothingLost(db, before)
        }
    }

    /**
     * The checks above must be able to fail, or a green test proves nothing:
     * a database one step short, one changed character or number, and a lost row are all caught.
     */
    @Test
    fun theChecksCatchMistakes() {
        TestDatabase().use { db ->
            db.createVersion(latest - 1) // as if the last migration had been forgotten
            val check = room.onValidateSchema(db.connection)
            assertTrue("Room's check accepted a database one version short", !check.isValid)
            assertThrows { assertMatchesSchema(db) }
        }
        TestDatabase().use { db ->
            db.createVersion(3)
            fill(db, 3)
            val before = mapOf("notes" to db.rows("notes"))
            upgrade(db, from = 3)
            db.exec("UPDATE notes SET text = text || ' ' WHERE id = 3") // one extra space in a 300 KB note
            assertThrows { assertNothingLost(db, before) }
            db.exec("UPDATE notes SET text = rtrim(text) WHERE id = 3")
            assertNothingLost(db, before)
            db.exec("UPDATE notes SET audioDurationMs = 4201 WHERE id = 10") // a recording 1 ms longer
            assertThrows { assertNothingLost(db, before) }
            db.exec("UPDATE notes SET audioDurationMs = 4200 WHERE id = 10")
            db.exec("DELETE FROM notes WHERE id = 11")
            assertThrows { assertNothingLost(db, before) }
        }
    }

    private fun assertThrows(block: () -> Unit) {
        try {
            block()
        } catch (expected: AssertionError) {
            return
        }
        fail("the check didn't catch the mistake")
    }

    /**
     * After the upgrade the app keeps working on the old notes: the new
     * columns accept values, the conversation cascade works, and deleting an
     * old note doesn't touch others.
     */
    @Test
    fun upgradedDatabase_takesNewKindsOfNotes() {
        TestDatabase().use { db ->
            db.createVersion(1)
            fill(db, 1)
            upgrade(db, from = 1)
            fill(db, latest, since = 2..latest) // every later kind of note, e.g. conversations with segments
            assertEquals(fixtures.count { it.table == "notes" }, db.count("notes"))
            db.exec("DELETE FROM notes WHERE id = 13") // a conversation: its segments go with it
            assertEquals(1, db.count("conversation_segments"))
            assertEquals(1L, db.query("SELECT COUNT(*) AS n FROM notes WHERE id = 1").rows.single()["n"])
            assertMatchesSchema(db)
        }
    }
}
