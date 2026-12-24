package app.trace.android.conversation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decision 863: what the notices say. They get only the time and the length, so no word of a talk can be in them. */
class TranscriptNoticesTest {
    private fun text(outcome: TranscriptOutcome, ms: Long? = 42 * 60_000L) = TranscriptNotices.text(outcome, "25 Dec 2026, 2:05 pm", ms)

    @Test
    fun `ready says which recording by its time and length`() {
        assertEquals(NoticeText("Transcript ready", "Recorded 25 Dec 2026, 2:05 pm, 42:00 long"), text(TranscriptOutcome.READY))
        assertEquals("Recorded 25 Dec 2026, 2:05 pm", text(TranscriptOutcome.READY, null).text)
    }

    @Test
    fun `every outcome has its own title and names the recording`() {
        val all = TranscriptOutcome.entries.map { text(it) }
        assertEquals(all.size, all.map { it.title }.toSet().size)
        assertTrue(all.all { "Recorded 25 Dec 2026" in it.text })
    }

    @Test
    fun `a failure says what to do, and that an earlier transcript is safe`() {
        assertTrue("Transcribe again" in text(TranscriptOutcome.FAILED).text)
        assertTrue("earlier transcript is still there" in text(TranscriptOutcome.KEPT_EARLIER).text)
    }

    @Test
    fun `a recording that broke off says what is left of it`() {
        assertTrue("is saved" in TranscriptNotices.recordingText(saved = true, kept = false).text)
        assertTrue("audio is kept" in TranscriptNotices.recordingText(saved = false, kept = true).text)
        assertTrue("Nothing" in TranscriptNotices.recordingText(saved = false, kept = false).text)
    }
}
