package app.trace.android.voice

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Decision 802: a recording whose note can't be saved is kept and recovered later. */
class RecordingFileTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun files(): Pair<File, File> =
        File(tmp.root, "voice-1.wav.part").apply { writeText("audio") } to File(tmp.root, "voice-1.wav")

    @Test
    fun savedNote_keepsTheFinishedFile() = runBlocking {
        val (part, done) = files()
        assertEquals("note", RecordingFile.keep(part, done) { "note" })
        assertTrue(done.exists())
        assertFalse(part.exists())
    }

    @Test
    fun failedSave_givesThePartFileBack() = runBlocking {
        val (part, done) = files()
        assertNull(RecordingFile.keep<String>(part, done, log = { _, _ -> }) { throw IllegalStateException("disk full") })
        assertFalse(done.exists())
        assertEquals("audio", part.readText())
    }
}
