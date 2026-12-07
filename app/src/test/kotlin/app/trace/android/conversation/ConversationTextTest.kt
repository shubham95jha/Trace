package app.trace.android.conversation

import app.trace.android.data.ConversationSegment
import app.trace.speech.LabelledSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import app.trace.ai.summary.SummaryTurn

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

    /** Decision 161: a corrected line is what you read, search and share; "exact" still shows what the model heard. */
    @Test
    fun correctedLinesWinExceptInExactView() {
        val fixed = seg(1, 5_000, 8_000, 0, "दिवाली का पेमेंट").copy(correctedText = "mehndi ka payment", correctedBy = ConversationSegment.BY_YOU)
        val plain = seg(2, 9_000, 10_000, 1, "हाँ")
        assertEquals("[0:05] Me: mehndi ka payment\n[0:09] Speaker 1: haan.", ConversationText.noteText(listOf(fixed, plain)))
        assertEquals("mehndi ka payment", ConversationText.lineText(fixed, roman = false, exact = false))
        assertEquals("दिवाली का पेमेंट", ConversationText.lineText(fixed, roman = false, exact = true))
        assertEquals("mehndi ka payment", ConversationSummaryText.turns(listOf(fixed)).single().text)
        assertTrue(ConversationSummaryText.shareText(listOf(fixed), null, "H", "", roman = false, exact = false).contains("Me: mehndi ka payment"))
    }

    /** Decision 174: the speaker you chose is the one shown, searched, summarised and shared. */
    @Test
    fun correctedSpeakerIsTheOneShown() {
        val s = seg(1, 5_000, 8_000, 2, "हाँ").copy(correctedSpeaker = 0)
        assertEquals("[0:05] Me: haan.", ConversationText.noteText(listOf(s)))
        assertEquals("Me", ConversationSummaryText.turns(listOf(s)).single().speaker)
        assertEquals("Only me", ConversationText.speakersLine(listOf(s)))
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
        // An English test file with one voice, enrolled as Me: not "Me and 0 others" (#107).
        assertEquals("Only me", ConversationText.speakersLine(listOf(seg(1, 0, 1, 0, "a"), seg(2, 1, 2, 0, "b"))))
    }

    @Test
    fun recordingFileNames() {
        assertEquals(1733393712000L, Conversations.startTimeOf("conv-1733393712000.wav.part"))
        assertEquals(1733393712000L, Conversations.startTimeOf("conv-1733393712000.wav"))
        assertNull(Conversations.startTimeOf("voice-1733393712000.wav"))
    }

    @Test
    fun recordingFileNamesCarryTheRecordingType() {
        val hi = app.trace.speech.ConversationLanguage.HINDI
        val en = app.trace.speech.ConversationLanguage.ENGLISH
        // Hindi keeps the old name, so files from before database version 7 read as Hindi.
        assertEquals("conv-1733393712000.wav", Conversations.recordingName(1733393712000L, hi))
        assertEquals("conv-1733393712000.en.wav", Conversations.recordingName(1733393712000L, en))
        assertEquals(1733393712000L, Conversations.startTimeOf("conv-1733393712000.en.wav.part"))
        assertEquals(en, Conversations.languageOf("conv-1733393712000.en.wav.part"))
        assertEquals(en, Conversations.languageOf("conv-1733393712000.en.wav"))
        assertEquals(hi, Conversations.languageOf("conv-1733393712000.wav.part"))
        assertEquals(hi, Conversations.languageOf("conv-1733393712000.wav"))
        assertEquals(hi, Conversations.languageOf("conv-1733393712000.xx.wav")) // unknown tag: the default
    }

    @Test
    fun noSummaryIsNeverAvailableAndReturnsNothing() = kotlinx.coroutines.runBlocking {
        assertEquals(false, NoSummary.isAvailable())
        assertNull(NoSummary.summarize(listOf(seg(1, 0, 1, 0, "a"))))
    }

    @Test
    fun summaryTurnsAreTidiedDevanagariWithSpeakerNames() {
        val turns = ConversationSummaryText.turns(listOf(seg(1, 0, 9_000, 0, "कल दस बजे आना"), seg(2, 9_000, 10_000, -1, "हाँ")))
        assertEquals(listOf(SummaryTurn("Me", "कल 10 बजे आना।"), SummaryTurn("Someone", "हाँ।")), turns)
    }

    @Test
    fun shareTextHasHeadingSummaryAndTranscriptInTheScreensScript() {
        val segments = listOf(seg(1, 5_000, 8_000, 0, "कल मीटिंग है"), seg(2, 65_000, 70_000, 1, "हाँ ठीक"))
        val roman = ConversationSummaryText.shareText(segments, "They planned a meeting.", "Conversation · 5 Dec", "fallback", roman = true, exact = false)
        assertEquals(
            "Conversation · 5 Dec\n\nSummary (English, written on my phone by Gemma):\nThey planned a meeting.\n\n" +
                "Transcript (speech recognition, may contain mistakes):\n[0:05] Me: kal meeting hai.\n[1:05] Speaker 1: haan theek.",
            roman,
        )
        val devanagari = ConversationSummaryText.shareText(segments, null, "Conversation", "fallback", roman = false, exact = false)
        assertEquals("Conversation\n\n[0:05] Me: कल मीटिंग है।\n[1:05] Speaker 1: हाँ ठीक।", devanagari)
        // No segments (no speech, failed transcript): the note's text instead.
        assertEquals("Conversation\n\n(No speech)", ConversationSummaryText.shareText(emptyList(), "", "Conversation", "(No speech)", roman = true, exact = false))
    }

    @Test
    fun veryLongShareTextIsCutAtALineEnd() {
        val long = (1..20_000).joinToString("\n") { "[0:00] Me: line number $it" }
        val cut = ConversationSummaryText.cutForSharing(long)
        assertTrue(cut.length <= ConversationSummaryText.MAX_SHARE_CHARS + 50)
        assertTrue(cut.endsWith("\n\n(Cut here: too long to share at once.)"))
        assertTrue(cut.lines().dropLast(2).all { it.startsWith("[0:00] Me: line number ") })
        assertEquals("short", ConversationSummaryText.cutForSharing("short"))
    }
}
