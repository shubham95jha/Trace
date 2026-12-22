package app.trace.android.watcher

import androidx.room.RoomDatabase
import androidx.room.RoomOpenDelegate
import app.trace.android.data.TestDatabase
import java.io.File
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * inbox.db v1 → v2 (decision 684), run on a real SQLite database on the PC: a v1 database built from the
 * committed schema, with a one-to-one request, a group request and a handled row, upgraded with the app's
 * own MIGRATION_1_2, then checked by Room's own schema check (what the phone runs after the upgrade).
 */
class InboxMigrationTest {

    private val db = TestDatabase()

    @After
    fun close() = db.close()

    private fun createV1() {
        val schema = JSONObject(File("schemas/app.trace.android.watcher.InboxDatabase/1.json").readText()).getJSONObject("database")
        val entities = schema.getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val e = entities.getJSONObject(i)
            val table = e.getString("tableName")
            db.exec(e.getString("createSql").replace("\${TABLE_NAME}", table))
            val indices = e.optJSONArray("indices") ?: continue
            for (j in 0 until indices.length()) db.exec(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
        }
    }

    @Test
    fun upgradeKeepsEveryItemAndPassesRoomsCheck() {
        createV1()
        db.exec("INSERT INTO requests (dedupeKey, packageName, conversation, sender, text, kind, receivedAt, status, resolvedAt) VALUES ('a', 'com.whatsapp', 'Rohit', 'Rohit', 'kal call karna', 'CALL', 1, 'PENDING', NULL)")
        db.exec("INSERT INTO requests (dedupeKey, packageName, conversation, sender, text, kind, receivedAt, status, resolvedAt) VALUES ('b', 'com.whatsapp', 'Family', 'Mummy', 'mithai le aana', 'TASK', 2, 'PENDING', NULL)")
        db.exec("INSERT INTO requests (dedupeKey, packageName, conversation, sender, text, kind, receivedAt, status, resolvedAt) VALUES ('c', 'com.whatsapp', '', '', '', 'SEND', 3, 'DONE', 4)")

        db.jdbc.autoCommit = false
        InboxDatabase.MIGRATION_1_2.migrate(db.support)
        val room = RoomDatabase::class.java.getDeclaredMethod("createOpenDelegate").apply { isAccessible = true }
            .invoke(InboxDatabase_Impl()) as RoomOpenDelegate
        val check = room.onValidateSchema(db.connection)
        assertTrue("Room's schema check refused the upgraded inbox:\n${check.expectedFoundMsg}", check.isValid)
        db.jdbc.commit()
        db.jdbc.autoCommit = true

        val rows = db.rows("requests")
        assertEquals(3, rows.size)
        assertEquals(listOf("kal call karna", "mithai le aana", ""), rows.map { it["text"] })
        // Every old item was caught by the rules; "group" guessed from chat ≠ sender; nothing sorted yet.
        assertEquals(listOf(1L, 1L, 1L), rows.map { (it["ruleCaught"] as Number).toLong() })
        assertEquals(listOf(0L, 1L, 0L), rows.map { (it["isGroup"] as Number).toLong() })
        assertTrue(rows.all { it["aiLabel"] == null && it["userLabel"] == null })
        assertEquals(0, db.count("triage_examples"))
    }

    @Test
    fun schemaFileForV2IsCommitted() {
        val v2 = File("schemas/app.trace.android.watcher.InboxDatabase/2.json")
        assertTrue("Build once so Room writes schemas/…InboxDatabase/2.json, and commit it", v2.exists())
        val tables = JSONObject(v2.readText()).getJSONObject("database").getJSONArray("entities").let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("tableName") } }
        assertEquals(setOf("requests", "triage_examples"), tables.toSet())
    }
}
