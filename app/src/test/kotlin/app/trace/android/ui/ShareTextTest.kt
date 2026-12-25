package app.trace.android.ui

import app.trace.android.conversation.ConversationSummaryText
import app.trace.android.data.ConversationSegment
import app.trace.android.data.NoteType
import app.trace.speech.ConversationLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What Share sends: a short context block, the content, an empty "Ask:" line (decisions 210–214). */
class ShareTextTest {

    private fun seg(id: Long, start: Long, speaker: Int, text: String) =
        ConversationSegment(id = id, noteId = 1, startMs = start, endMs = start + 3_000, speaker = speaker, text = text)

    private val twoPeople = listOf(seg(1, 5_000, 0, "कल मीटिंग है"), seg(2, 65_000, 1, "हाँ ठीक"))

    private fun share(
        segments: List<ConversationSegment>,
        summary: String? = null,
        language: ConversationLanguage = ConversationLanguage.HINDI,
        roman: Boolean = true,
    ) = ShareText.conversation(segments, summary, language, "5 Dec 2026, 10:15", "1:10", roman, fallbackText = "(No speech)")

    @Test
    fun hindiConversationWithSummaryInFull() {
        assertEquals(
            "Context: a recording of a real conversation, made on my phone (Hindi/Hinglish, maybe with some English) " +
                "and transcribed on the phone by offline speech recognition (my notes app, Trace). " +
                "Recorded 5 Dec 2026, 10:15, 1:10 long. Speakers: Me and 1 other.\n" +
                "\"Me\" is me, the person sharing this. \"Speaker 1\", \"Speaker 2\"… are the other people (their names aren't known to the app).\n" +
                "The transcript has speech-recognition mistakes (wrong or missing words, sometimes the wrong speaker). " +
                "Hindi is written in Roman letters.\n" +
                "The summary was written on my phone by a small AI model (Gemma 4 E2B) and can be wrong; the transcript is the source.\n" +
                "\n" +
                "Summary:\nThey planned a meeting.\n\n" +
                "Transcript:\n[0:05] Me: kal meeting hai.\n[1:05] Speaker 1: haan theek.\n\n" +
                "Ask: ",
            share(twoPeople, summary = "They planned a meeting."),
        )
    }

    @Test
    fun noSummaryNoSummaryLinesAndDevanagariExplained() {
        val text = share(twoPeople, summary = null, roman = false)
        assertFalse(text.contains("Summary:"))
        assertFalse(text.contains("Gemma"))
        assertFalse(text.contains("Transcript:"))
        assertTrue(text.contains("Hindi is in Devanagari; corrected lines are in Roman letters."))
        assertTrue(text.contains("\n\n[0:05] Me: कल मीटिंग है।\n[1:05] Speaker 1: हाँ ठीक।\n\nAsk: "))
        // A blank summary counts as none.
        assertFalse(share(twoPeople, summary = "  ").contains("Summary:"))
    }

    @Test
    fun englishMeetingSaysSoAndSkipsTheScriptLine() {
        val text = share(listOf(seg(1, 0, 0, "Let's ship on Friday")), language = ConversationLanguage.ENGLISH)
        assertTrue(text.startsWith("Context: a recording of a real conversation, made on my phone (an English meeting) and"))
        assertFalse(text.contains("Hindi"))
        assertTrue(text.contains("Speakers: Only me."))
        // Only "Me": no line about other speakers.
        assertFalse(text.contains("Speaker 1"))
    }

    @Test
    fun correctionsAndCorrectedSpeakersAreAlwaysUsed() {
        val fixed = seg(1, 5_000, 2, "दिवाली का पेमेंट").copy(
            correctedText = "mehndi ka payment",
            correctedBy = ConversationSegment.BY_YOU,
            correctedSpeaker = 0,
        )
        val text = share(listOf(fixed, seg(2, 9_000, 1, "हाँ")), roman = false)
        assertTrue(text.contains("[0:05] Me: mehndi ka payment\n"))
        assertFalse(text.contains("दिवाली"))
        assertTrue(text.contains("; I corrected 1 line by hand."))
        val two = share(listOf(fixed, fixed.copy(id = 2)))
        assertTrue(two.contains("; I corrected 2 lines by hand."))
    }

    @Test
    fun unsureSpeakerLineOnlyWhenThereIsOne() {
        assertFalse(share(twoPeople).contains("\"?\""))
        val text = share(twoPeople + seg(3, 70_000, -1, "अच्छा"))
        assertTrue(text.contains("\"?\" means the app wasn't sure who spoke."))
        assertTrue(text.contains("[1:10] ?: "))
    }

    @Test
    fun noSegmentsSharesTheNoteText() {
        val text = share(emptyList())
        assertTrue(text.contains("Speakers: No speakers."))
        assertTrue(text.endsWith("\n\n(No speech)\n\nAsk: "))
    }

    @Test
    fun noteContextByType() {
        assertEquals(
            "Context: a note from my personal notes app (Trace), written 1 Dec 2026, 09:00.\n\nBuy milk\n\nAsk: ",
            ShareText.note("  Buy milk\n", NoteType.TEXT, "1 Dec 2026, 09:00", editedAt = null, sourceApp = null),
        )
        val voice = ShareText.note("call mom", NoteType.VOICE, "1 Dec", editedAt = "2 Dec", sourceApp = null)
        assertTrue(voice.startsWith("Context: a note from my personal notes app (Trace), written 1 Dec, edited 2 Dec. I dictated it;"))
        val shot = ShareText.note("Order #123", NoteType.SCREENSHOT, "1 Dec", editedAt = null, sourceApp = "WhatsApp")
        assertTrue(shot.contains("It's the text read (OCR) from a screenshot taken in WhatsApp, so the layout is lost"))
        val shotNoApp = ShareText.note("Order #123", NoteType.SCREENSHOT, "1 Dec", editedAt = null, sourceApp = null)
        assertTrue(shotNoApp.contains("from a screenshot, so the layout"))
    }

    @Test
    fun veryLongTextIsCutButKeepsTheAskLine() {
        val long = (1..20_000).map { seg(it.toLong(), it * 1_000L, 0, "बहुत लंबी बात है") }
        val text = share(long)
        assertTrue(text.length <= ConversationSummaryText.MAX_SHARE_CHARS)
        assertTrue(text.startsWith("Context: "))
        assertTrue(text.endsWith("(Cut here: too long to share at once.)\n\nAsk: "))
        // Share.kt cuts again as a safety net; it must not cut this.
        assertEquals(text, ConversationSummaryText.cutForSharing(text))
    }

    /** Decision 642: several ticked notes, each as its own Share writes it, one "Ask:" line at the end. */
    @Test
    fun many_joinsEachNotesOwnShare_withOneAskLine() {
        val a = ShareText.noteBody("buy milk", NoteType.TEXT, "1 Dec 2026, 10:00", null, null)
        val b = ShareText.noteBody("OTP 4821", NoteType.SCREENSHOT, "2 Dec 2026, 11:00", null, "Chrome")
        val text = ShareText.many(listOf(a, b))
        assertTrue(text.startsWith("Context: 2 notes from my personal notes app (Trace), shared together."))
        assertTrue(text.contains(a + ShareText.SEPARATOR + b))
        assertTrue(text.endsWith("\n\n${ShareText.ASK_LINE} "))
        assertEquals(1, Regex("(?m)^Ask: $").findAll(text).count())
        // One ticked note is shared exactly as its own Share would.
        assertEquals(ShareText.note("buy milk", NoteType.TEXT, "1 Dec 2026, 10:00", null, null), ShareText.many(listOf(a)))
    }

    /** Decision 621: a title of its own goes above the text. */
    @Test
    fun tickedNoteWithATitle_saysItOnce() {
        val note = app.trace.android.data.Note(id = 1, type = NoteType.TEXT, title = "Shopping", text = "milk", createdAt = 1)
        assertEquals(1, Regex("Title:").findAll(noteShareBody(note)).count())
    }

    @Test
    fun noteWithATitle_sharesIt() {
        val shared = ShareText.note("milk\neggs", NoteType.TEXT, "1 Dec", editedAt = null, sourceApp = null, title = "Shopping")
        assertTrue(shared, shared.contains("\n\nTitle: Shopping\n\nmilk\neggs"))
        assertFalse(ShareText.note("milk", NoteType.TEXT, "1 Dec", editedAt = null, sourceApp = null, title = " ").contains("Title:"))
    }
}
