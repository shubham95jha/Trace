package app.trace.android.data

import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the database upgrade without a phone, by reading the schema files
 * Room exports at every build (app/schemas/, committed). DECISIONS.md #61.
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
        assertEquals(listOf("TEXT", "VOICE", "CONVERSATION"), NoteType.entries.map { it.name })
    }

    @Test
    fun oldStyleNoteConstructionStillHasSafeDefaults() {
        // Code (and backups) from before voice notes build a Note from 3 values; the rest must default to "plain note".
        val note = Note(text = "x", createdAt = 1, type = NoteType.TEXT)
        assertEquals(null, note.audioFile)
        assertEquals(false, note.transcriptPending)
    }
}
