package app.trace.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * The upgrade on a copy of a REAL database (Trace dev's, copied off the phone), the
 * last check before a new schema goes on the phone. Skipped unless the environment
 * variable TRACE_DB_SNAPSHOT names a folder holding trace.db (and its -wal/-shm files):
 *
 *     TRACE_DB_SNAPSHOT=C:/Users/Shubham/Desktop/second/local-audio/trace-dev-snapshot-2026-12-07 \
 *       ./gradlew --offline :app:testDebugUnitTest --tests '*SnapshotUpgradeTest*'
 *
 * The snapshot itself is never opened: a copy in a temporary folder is upgraded.
 * Prints only counts, never note text (family speech).
 */
class SnapshotUpgradeTest {

    @Test
    fun realDatabase_upgradesToTheNewest_keepingEveryRowAndValue() {
        val folder = System.getenv("TRACE_DB_SNAPSHOT")
        assumeTrue("TRACE_DB_SNAPSHOT not set: nothing to check", !folder.isNullOrBlank())
        val source = File(folder!!)
        assertTrue("no trace.db in $source", File(source, "trace.db").isFile)
        val work = Files.createTempDirectory("trace-snapshot").toFile()
        try {
            for (name in listOf("trace.db", "trace.db-wal", "trace.db-shm")) {
                File(source, name).takeIf { it.isFile }?.copyTo(File(work, name))
            }
            TestDatabase("jdbc:sqlite:" + File(work, "trace.db").absolutePath.replace(File.separatorChar, '/')).use { db ->
                val from = (db.query("PRAGMA user_version").rows.single().values.single() as Long).toInt()
                val tables = Schemas.entities(Upgrade.latest).keys.filter { it in db.tables() }
                val before = tables.associateWith { db.rows(it) }
                println("Snapshot: version $from; " + tables.joinToString { "$it ${before.getValue(it).size}" })

                if (from < Upgrade.latest) Upgrade.upgrade(db, from)

                assertEquals(Upgrade.latest.toLong(), db.query("PRAGMA user_version").rows.single().values.single())
                assertEquals("integrity", "ok", db.query("PRAGMA integrity_check").rows.single().values.single())
                assertEquals("orphan rows", 0, db.query("PRAGMA foreign_key_check").rows.size)
                for ((table, oldRows) in before) {
                    val newRows = db.rows(table)
                    assertEquals("rows in $table", oldRows.size, newRows.size)
                    oldRows.zip(newRows).forEach { (old, new) ->
                        for ((column, value) in old) assertEquals("$table id ${old["id"]} column $column", value, new[column])
                        for (column in new.keys - old.keys) {
                            assertEquals("new column $table.$column", Schemas.defaultValue(Upgrade.latest, table, column), new[column])
                        }
                    }
                }
                // Every conversation opens: its note and its lines, in screen order, with every column the app reads.
                val conversations = db.query("SELECT id FROM notes WHERE type = 'CONVERSATION'").rows.map { it["id"] as Long }
                var lines = 0
                for (id in conversations) {
                    val segments = db.query(
                        "SELECT id, noteId, startMs, endMs, speaker, text, correctedText, correctedBy, correctedSpeaker " +
                            "FROM conversation_segments WHERE noteId = ? ORDER BY startMs, id",
                        listOf(id),
                    ).rows
                    lines += segments.size
                    assertTrue("conversation $id: lines in time order", segments.zipWithNext().all { (a, b) -> (a["startMs"] as Long) <= (b["startMs"] as Long) })
                }
                // People pages (version 12, decision 390): the new tables arrive empty, nothing named yet.
                for (table in listOf("people", "conversation_speakers", "bookmarks").filter { it in db.tables() && it !in before }) {
                    assertEquals("new table $table", 0, db.count(table))
                }
                val corrected = db.query("SELECT COUNT(*) FROM conversation_segments WHERE correctedText IS NOT NULL").rows.single().values.single()
                println("Upgraded to ${Upgrade.latest}: ${conversations.size} conversations, $lines lines, $corrected corrected; every row and value kept.")
            }
        } finally {
            work.deleteRecursively()
        }
    }
}
