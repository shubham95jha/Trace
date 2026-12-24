package app.trace.android.conversation

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Decision 860: the kept parts of a transcription go with their conversation. */
class KeptTranscriptionsTest {
    @get:Rule val folder = TemporaryFolder()

    private val dir get() = File(folder.root, KeptTranscriptions.DIR)
    private val kept get() = KeptTranscriptions(dir)

    private fun keep(noteId: Long) = kept.fileFor(noteId).apply { parentFile!!.mkdirs(); writeText("parts") }

    @Test
    fun `each conversation has its own file, deleted on its own`() {
        val seven = keep(7)
        val eight = keep(8)
        kept.delete(7)
        assertFalse(seven.exists())
        assertTrue(eight.exists())
        kept.delete(99) // nothing there: fine
    }

    @Test
    fun `cleaning leaves only conversations that are still there`() = runBlocking {
        listOf(7L, 8L, 9L).forEach(::keep)
        File(dir, "something else").writeText("?")
        kept.clean { it == 8L }
        assertEquals(listOf("8.windows"), dir.list()!!.toList())
    }

    @Test
    fun `nothing kept yet`() = runBlocking { kept.clean { false } }
}
