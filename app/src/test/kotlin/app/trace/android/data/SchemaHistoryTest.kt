package app.trace.android.data

import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the database upgrade without a phone, by reading the schema files
 * Room exports at every build (app/schemas/, committed). DECISIONS.md #58.
 *
 * Room's AutoMigration 3 -> 4 is generated from the difference between 3.json
 * and 4.json; these checks pin down that the difference is only "a new table",
 * so existing notes can't be touched by it.
 */
class SchemaHistoryTest {

    private val dir = File("schemas/app.trace.android.data.TraceDatabase")

    private fun entities(version: Int) =
        JSONObject(File(dir, "$version.json").readText()).getJSONObject("database").getJSONArray("entities")
            .let { array -> (0 until array.length()).associate { array.getJSONObject(it).let { e -> e.getString("tableName") to e } } }

    @Test
    fun version4LeavesTheNotesTableExactlyAsInVersion3() {
        assertEquals(entities(3).getValue("notes").toString(), entities(4).getValue("notes").toString())
    }

    @Test
    fun version4AddsTheSegmentsTableWithCascadeAndIndex() {
        val v4 = entities(4)
        assertEquals(setOf("notes", "conversation_segments"), v4.keys)
        val sql = v4.getValue("conversation_segments").getString("createSql")
        assertTrue(sql, "FOREIGN KEY(`noteId`) REFERENCES `notes`(`id`)" in sql && "ON DELETE CASCADE" in sql)
        assertTrue(v4.getValue("conversation_segments").getJSONArray("indices").toString().contains("noteId"))
    }

    @Test
    fun noteTypeNamesNeverChange() {
        // Room stores the enum's NAME. Renaming one would make old rows unreadable;
        // only adding new names at the end is safe.
        assertEquals(listOf("TEXT", "VOICE", "CONVERSATION", "SCREENSHOT"), NoteType.entries.map { it.name })
    }

    @Test
    fun oldStyleNoteConstructionStillHasSafeDefaults() {
        // Code (and backups) from before voice notes build a Note from 3 values; the rest must default to "plain note".
        val note = Note(text = "x", createdAt = 1, type = NoteType.TEXT)
        assertEquals(null, note.audioFile)
        assertEquals(false, note.transcriptPending)
        assertEquals(null, note.imageFile)
        assertEquals(null, note.imageHash)
        assertEquals(null, note.sourceApp)
    }

    @Test
    fun version5OnlyAddsThreeNullableTextColumnsAndAnIndexToNotes() {
        val v4 = entities(4).getValue("notes")
        val v5 = entities(5).getValue("notes")
        val f4 = v4.getJSONArray("fields").let { a -> (0 until a.length()).map { a.getJSONObject(it).toString() } }
        val f5 = v5.getJSONArray("fields").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        // The old columns are exactly as before, in the same order...
        assertEquals(f4, f5.take(f4.size).map { it.toString() })
        // ...and the new ones are TEXT, nullable (no "notNull"), with no default.
        val added = f5.drop(f4.size)
        assertEquals(listOf("imageFile", "imageHash", "sourceApp"), added.map { it.getString("columnName") })
        added.forEach {
            assertEquals("TEXT", it.getString("affinity"))
            assertTrue(it.toString(), !it.optBoolean("notNull", false) && !it.has("defaultValue"))
        }
        assertTrue(v5.getJSONArray("indices").toString().contains("index_notes_imageHash"))
        assertTrue(!v5.getJSONArray("indices").toString().contains("\"unique\":true"))
    }

    @Test
    fun version5LeavesTheSegmentsTableAlone() {
        assertEquals(entities(4).getValue("conversation_segments").toString(), entities(5).getValue("conversation_segments").toString())
    }

    @Test
    fun theHandWrittenMigrationAddsExactlyWhatSchema5Expects() {
        val sql = TraceDatabase.MIGRATION_4_5_SQL
        assertEquals(3, sql.count { it.startsWith("ALTER TABLE `notes` ADD COLUMN") })
        assertTrue(sql.none { "DROP" in it.uppercase() || "INSERT" in it.uppercase() })
    }

    @Test
    fun version6OnlyAddsANullableSummaryColumnToNotes() {
        val f5 = entities(5).getValue("notes").getJSONArray("fields").let { a -> (0 until a.length()).map { a.getJSONObject(it).toString() } }
        val v6 = entities(6).getValue("notes")
        val f6 = v6.getJSONArray("fields").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        assertEquals(f5, f6.take(f5.size).map { it.toString() })
        val added = f6.drop(f5.size).single()
        assertEquals("summary", added.getString("columnName"))
        assertEquals("TEXT", added.getString("affinity"))
        assertTrue(!added.optBoolean("notNull", false) && !added.has("defaultValue"))
        assertEquals(entities(5).getValue("notes").getJSONArray("indices").toString(), v6.getJSONArray("indices").toString())
        assertEquals(entities(5).getValue("conversation_segments").toString(), entities(6).getValue("conversation_segments").toString())
        assertEquals(null, Note(text = "x", createdAt = 1, type = NoteType.TEXT).summary)
    }

    @Test
    fun version7OnlyAddsANullableLanguageColumnToNotes() {
        val f6 = entities(6).getValue("notes").getJSONArray("fields").let { a -> (0 until a.length()).map { a.getJSONObject(it).toString() } }
        val v7 = entities(7).getValue("notes")
        val f7 = v7.getJSONArray("fields").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        assertEquals(f6, f7.take(f6.size).map { it.toString() })
        val added = f7.drop(f6.size).single()
        assertEquals("language", added.getString("columnName"))
        assertEquals("TEXT", added.getString("affinity"))
        assertTrue(!added.optBoolean("notNull", false) && !added.has("defaultValue"))
        assertEquals(entities(6).getValue("notes").getJSONArray("indices").toString(), v7.getJSONArray("indices").toString())
        assertEquals(entities(6).getValue("conversation_segments").toString(), entities(7).getValue("conversation_segments").toString())
        assertEquals(null, Note(text = "x", createdAt = 1, type = NoteType.TEXT).language)
    }

    @Test
    fun theHandWrittenMigrationToVersion7IsOneAddColumn() {
        assertEquals(listOf("ALTER TABLE `notes` ADD COLUMN `language` TEXT"), TraceDatabase.MIGRATION_6_7_SQL)
    }

    @Test
    fun theHandWrittenMigrationToVersion6IsOneAddColumn() {
        assertEquals(listOf("ALTER TABLE `notes` ADD COLUMN `summary` TEXT"), TraceDatabase.MIGRATION_5_6_SQL)
    }
}
