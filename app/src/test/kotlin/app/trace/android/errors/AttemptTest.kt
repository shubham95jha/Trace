package app.trace.android.errors

import app.trace.android.data.FakeNoteDao
import app.trace.android.data.Note
import app.trace.android.data.NoteDao
import app.trace.android.data.NoteRepository
import app.trace.android.ui.Drafts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decision 822: a save that fails neither closes Trace nor loses what you typed. */
class AttemptTest {

    private class MapStore : Drafts.Store {
        val map = HashMap<String, String>()
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String?) { if (value == null) map.remove(key) else map[key] = value }
    }

    private val real = FakeNoteDao()
    private var full = true
    private val dao = object : NoteDao by real {
        override suspend fun insert(note: Note): Long = if (full) throw IllegalStateException("disk full") else real.insert(note)
    }
    private val repo = NoteRepository(dao, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
    private val drafts = Drafts(MapStore())

    /** What the home screen's Save does. */
    private suspend fun save(text: String) = attempt(ErrorLog.Feature.SAVE, onFailed = { drafts.captureFailed(text) }) {
        repo.addText(text)
        drafts.captureSaved(text)
    }

    @Test
    fun `the text is kept while the save fails, and goes once it works`() = runBlocking {
        drafts.capture = "Buy milk"
        assertFalse(save("Buy milk"))
        assertEquals("Buy milk", drafts.capture)
        full = false
        assertTrue(save("Buy milk"))
        assertEquals("", drafts.capture)
        assertEquals(listOf("Buy milk"), real.notes.values.map { it.text })
    }

    @Test
    fun `text typed while the save ran is kept too`() = runBlocking {
        drafts.capture = "and eggs"
        save("Buy milk")
        assertEquals("Buy milk\nand eggs", drafts.capture)
        drafts.captureSaved("Buy milk") // a save of other text leaves this draft alone
        assertEquals("Buy milk\nand eggs", drafts.capture)
    }

    @Test
    fun `putting back twice adds the text once`() {
        val once = Drafts.putBack("Buy milk", "and eggs")
        assertEquals(once, Drafts.putBack("Buy milk", once))
    }
}
