package app.trace.android.voice

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

/** Decision 865: "My fixes" on a voice note must never cost its transcript. */
class VoiceNoteFixesTest {
    @Test
    fun `fixed, or as the model wrote it when fixing fails`() = runBlocking {
        assertEquals("ek mobile", TranscriptionQueue.fixed("ek mobaail") { it.replace("mobaail", "mobile") })
        assertEquals("ek mobaail", TranscriptionQueue.fixed("ek mobaail") { error("database") })
    }

    @Test
    fun `being cancelled isn't a failure - the note keeps waiting`() = runBlocking {
        try {
            TranscriptionQueue.fixed("x") { throw CancellationException("closed") }
            fail("should pass the cancellation on")
        } catch (e: CancellationException) {
            // expected
        }
    }
}
