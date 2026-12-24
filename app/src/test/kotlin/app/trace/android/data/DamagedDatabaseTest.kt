package app.trace.android.data

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import java.io.File
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Decision 825: a damaged notes database is kept, and nothing is cleaned up until you say so. */
class DamagedDatabaseTest {
    @get:Rule val tmp = TemporaryFolder()

    private val db by lazy { File(tmp.root, "trace.db") }
    private val keep by lazy { File(tmp.root, "kept") }
    private fun damaged() = DamagedDatabase(db, keep)

    private fun write(text: String) {
        db.writeText(text)
        File(db.path + "-wal").writeText("$text wal")
    }

    @Test
    fun `the damaged files are moved, not deleted`() {
        write("old notes")
        val kept = damaged().setAside(1_000)!!
        assertEquals("old notes", kept.readText())
        assertEquals("old notes wal", File(kept.path + "-wal").readText())
        assertFalse(db.exists())
        assertFalse(File(db.path + "-wal").exists())
    }

    @Test
    fun `clean-ups stay off after a restart, until you are done`() {
        write("old notes")
        assertFalse(damaged().keepEverything)
        damaged().setAside(1_000)
        val afterRestart = damaged()
        assertTrue(afterRestart.keepEverything)
        assertEquals(1_000L, afterRestart.since.value)
        afterRestart.settled()
        assertFalse(afterRestart.keepEverything)
        assertFalse(damaged().keepEverything)
        assertEquals("old notes", File(keep, "trace-1000.db").readText()) // the damaged file stays
    }

    @Test
    fun `a second thread meeting the same damage leaves the new database alone`() {
        write("old notes")
        val damaged = damaged()
        damaged.setAside(1_000)
        write("new and empty")
        assertNull(damaged.setAside(1_200))
        assertEquals("new and empty", db.readText())
        assertNotNull(damaged.setAside(60_000)) // damaged again a minute later: kept as well
        assertEquals(setOf("trace-1000.db", "trace-60000.db"), keep.list()!!.filter { it.endsWith(".db") }.toSet())
    }

    @Test
    fun `Room's own answer to damage, deleting the file, never runs`() {
        write("old notes")
        val room = object : SupportSQLiteOpenHelper.Callback(15) {
            override fun onCreate(db: SupportSQLiteDatabase) = Unit
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            override fun onCorruption(db: SupportSQLiteDatabase) = throw AssertionError("would delete the notes")
        }
        var closed = false
        // A stand-in for the open database: only isOpen and close are used.
        val open = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SupportSQLiteDatabase::class.java)) { _, method, _ ->
            when (method.name) {
                "isOpen" -> !closed
                "close" -> { closed = true; null }
                else -> throw AssertionError(method.name)
            }
        } as SupportSQLiteDatabase
        val reports = mutableListOf<Exception>()
        val callback = damaged().Callback(room) { reports += it }
        assertEquals(15, callback.version)
        callback.onCorruption(open)
        assertTrue(closed)
        assertEquals(1, reports.size)
        assertEquals("old notes", keep.listFiles()!!.single { it.extension == "db" }.readText())
    }
}
