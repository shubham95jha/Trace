package app.trace.android.conversation

import app.trace.android.data.ConversationSegment
import app.trace.speech.LabelledSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConversationTextTest {

    private fun seg(id: Long, start: Long, end: Long, speaker: Int, text: String) =
        ConversationSegment(id = id, noteId = 1, startMs = start, endMs = end, speaker = speaker, text = text)

    @Test
    fun noteTextIsRomanWithSpeakersAndTimes() {
        val text = ConversationText.noteText(
            listOf(seg(1, 5_000, 8_000, 0, "कल मीटिंग है"), seg(2, 65_000, 70_000, 2, "हाँ ठीक")),
        )
        assertEquals("[0:05] Me: kal meeting hai.\n[1:05] Speaker 2: haan theek.", text)
    }

    @Test
    fun noteTextIsTidied() {
        // Pauses become sentence breaks, the time becomes digits, a question gets "?".
        val text = ConversationText.noteText(listOf(seg(1, 0, 9_000, 1, "कल दस बजे आना\nतुम कब आओगे")))
        assertEquals("[0:00] Speaker 1: kal 10 baje aana. tum kab aaoge?", text)
    }

    @Test
    fun displayTextTidiedOrExact() {
        val stored = "पाँच रुपये का\nठीक है"
        assertEquals("₹5 का। ठीक है।", ConversationText.displayText(stored, roman = false, exact = false))
        assertEquals(stored, ConversationText.displayText(stored, roman = false, exact = true))
        assertEquals("₹5 ka. theek hai.", ConversationText.displayText(stored, roman = true, exact = false))
    }

    @Test
    fun emptyConversationSaysSo() {
        assertEquals(ConversationText.NO_SPEECH, ConversationText.noteText(emptyList()))
    }

    @Test
    fun clockFormats() {
        assertEquals("0:00", ConversationText.clock(0))
        assertEquals("0:59", ConversationText.clock(59_999))
        assertEquals("10:00", ConversationText.clock(600_000))
        assertEquals("1:02:05", ConversationText.clock(3_725_000))
        assertEquals("0:00", ConversationText.clock(-5)) // never negative
    }

    @Test
    fun rowsRoundSecondsToMilliseconds() {
        val rows = ConversationText.toRows(listOf(LabelledSegment(1.2345, 2.0006, 1, "x")))
        assertEquals(1_235L, rows[0].startMs)
        assertEquals(2_001L, rows[0].endMs)
        assertEquals(1, rows[0].speaker)
    }

    @Test
    fun segmentAtFindsTheTurnPlayingNow() {
        val segments = listOf(seg(1, 0, 4_000, 1, "a"), seg(2, 5_000, 9_000, 0, "b"), seg(3, 30_000, 31_000, 1, "c"))
        assertEquals(1L, ConversationText.segmentAt(segments, 2_000)?.id)
        assertEquals(1L, ConversationText.segmentAt(segments, 4_500)?.id) // in the short pause after it
        assertEquals(2L, ConversationText.segmentAt(segments, 5_000)?.id)
        assertNull(ConversationText.segmentAt(segments, 20_000))           // long silence: nothing highlighted
    }

    @Test
    fun speakersLine() {
        assertEquals("Me and 1 other", ConversationText.speakersLine(listOf(seg(1, 0, 1, 0, "a"), seg(2, 1, 2, 1, "b"))))
        assertEquals("2 speakers", ConversationText.speakersLine(listOf(seg(1, 0, 1, 1, "a"), seg(2, 1, 2, 2, "b"), seg(3, 2, 3, -1, "?"))))
        assertEquals("No speakers", ConversationText.speakersLine(emptyList()))
    }

    @Test
    fun recordingFileNames() {
        assertEquals(1733393712000L, Conversations.startTimeOf("conv-1733393712000.wav.part"))
        assertEquals(1733393712000L, Conversations.startTimeOf("conv-1733393712000.wav"))
        assertNull(Conversations.startTimeOf("voice-1733393712000.wav"))
    }

    @Test
    fun summaryHookReturnsNothingUntilAnLlmExists() = kotlinx.coroutines.runBlocking {
        assertNull(NoSummary.summarize(listOf(seg(1, 0, 1, 0, "a"))))
    }
}
