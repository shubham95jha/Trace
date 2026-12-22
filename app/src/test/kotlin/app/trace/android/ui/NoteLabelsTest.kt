package app.trace.android.ui

import app.trace.android.conversation.ConversationWork
import app.trace.android.data.Note
import app.trace.android.data.NoteType
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteLabelsTest {

    private val zone = ZoneId.of("Asia/Kolkata")

    // "Now" for every date test: 8 Dec 2026, 01:50 in India.
    private val now = ZonedDateTime.of(2026, 12, 8, 1, 50, 0, 0, zone)

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int) =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    private fun text(text: String) = Note(text = text, createdAt = at(2026, 12, 4, 10, 15), type = NoteType.TEXT)

    private fun conversation(language: String?) =
        Note(text = "x", createdAt = 0, type = NoteType.CONVERSATION, audioDurationMs = 49_000, language = language)

    @Test
    fun englishRecordingsAreCalledEnglishMeeting() {
        // Found on the Pixel (#107): the title said "English meeting", the list card "Conversation 0:49".
        assertEquals("English meeting", conversationName(conversation("en")))
        assertEquals("Conversation", conversationName(conversation("hi")))
        assertEquals("Conversation", conversationName(conversation(null))) // from before the choice existed
    }

    // ---- Titles and previews (decision 273) ----

    @Test
    fun aShortNoteIsAllTitle() {
        assertEquals(RowText("Buy milk", ""), rowText(text("Buy milk")))
    }

    @Test
    fun theFirstLineIsTheTitleAndTheRestIsJoinedWithDots() {
        assertEquals(RowText("Shopping", "milk · eggs · bread"), rowText(text("Shopping\nmilk\n\n  eggs\nbread ")))
    }

    @Test
    fun aLongFirstLineIsCutAtItsFirstSentence() {
        val note = text("Called the plumber today. He will come on Monday at ten to fix the kitchen tap and the bathroom.")
        assertEquals(RowText("Called the plumber today.", "He will come on Monday at ten to fix the kitchen tap and the bathroom."), rowText(note))
    }

    @Test
    fun hindiSentencesEndAtTheDanda() {
        val line = "आज बाज़ार गए और सब्ज़ी ली। फिर घर आकर खाना बनाया और शाम को पार्क में टहलने गए, बहुत अच्छा लगा"
        assertTrue(line.length > TITLE_MAX)
        assertEquals("आज बाज़ार गए और सब्ज़ी ली।", rowText(text(line)).title)
    }

    @Test
    fun aLongLineWithoutAnEarlySentenceEndIsCutAtAWord() {
        val line = "remember to call the bank about the card and then the insurance people about the car and also the school"
        val row = rowText(text(line))
        assertTrue(row.title, row.title.endsWith("…"))
        assertTrue(row.title.length <= TITLE_MAX + 1)
        // Nothing lost: the title (without "…") and the preview together are the whole line.
        assertEquals(line, row.title.removeSuffix("…") + " " + row.preview)
    }

    @Test
    fun aConversationIsTitledByItsSummary() {
        val note = Note(
            text = "[00:00] Me: gaadi ka kya hua\n[00:04] Speaker 2: kal le jaayenge",
            createdAt = 0,
            type = NoteType.CONVERSATION,
            summary = "The family talked about the car repair.\n\n- Brakes need fixing\n- Garage on Monday",
        )
        val row = rowText(note)
        assertEquals("The family talked about the car repair.", row.title)
        assertTrue(row.preview, row.preview.startsWith("Brakes need fixing · Garage on Monday"))
    }

    @Test
    fun aConversationWithoutSummaryShowsItsTranscriptWithoutTimes() {
        val note = Note(text = "[00:00] Me: kya haal hai\n[1:02:03] ?: theek hai", createdAt = 0, type = NoteType.CONVERSATION)
        assertEquals(RowText("Me: kya haal hai", "?: theek hai"), rowText(note))
    }

    @Test
    fun notesWithoutTextSayWhy() {
        assertEquals("Transcript pending…", rowText(Note(text = "", createdAt = 0, type = NoteType.VOICE, transcriptPending = true)).title)
        assertEquals("No text found in this image", rowText(Note(text = " ", createdAt = 0, type = NoteType.SCREENSHOT)).title)
        assertEquals("English meeting", rowText(Note(text = "", createdAt = 0, type = NoteType.CONVERSATION, language = "en")).title)
    }

    // ---- Search previews ----

    @Test
    fun aMatchFurtherDownMovesThePreviewToIt() {
        val note = text("Monday\n" + "lots of other things to do this week before the trip, ".repeat(4) + "and buy tamatar for the sabzi")
        val row = rowText(note)
        val preview = searchPreview(note, row, listOf("tamatar"))
        assertTrue(preview, preview.startsWith("…"))
        assertTrue(preview, preview.contains("tamatar"))
    }

    @Test
    fun aMatchInTheTitleOrWithoutSearchKeepsTheNormalPreview() {
        val note = text("Buy milk\n" + "and other things ".repeat(20))
        val row = rowText(note)
        assertEquals(row.preview, searchPreview(note, row, listOf("milk")))
        assertEquals(row.preview, searchPreview(note, row, emptyList()))
        // A note found only by meaning has no matching words: normal preview too.
        assertEquals(row.preview, searchPreview(note, row, listOf("doodh")))
    }

    @Test
    fun aSnippetStartsAtAWord() {
        val text = "one two three four five six seven eight nine ten eleven twelve"
        val snippet = snippetAround(text, text.indexOf("twelve"))
        assertTrue(snippet, snippet.startsWith("…"))
        assertTrue(snippet, snippet.removePrefix("…").let { text.contains(" $it") })
    }

    // ---- Meta line ----

    @Test
    fun theMetaLineIsKindLengthDate() {
        val voice = Note(text = "x", createdAt = at(2026, 12, 4, 10, 15), type = NoteType.VOICE, audioDurationMs = 42_000)
        assertEquals("Voice · 0:42 · 4 Dec", rowMeta(voice, now, Locale.UK).text)
        val shot = Note(text = "x", createdAt = at(2026, 12, 7, 9, 0), type = NoteType.SCREENSHOT, sourceApp = "Chrome", editedAt = 1)
        assertEquals("Screenshot · Chrome · Yesterday · edited", rowMeta(shot, now, Locale.UK).text)
        assertEquals("Note · 30 Nov 2025", rowMeta(Note(text = "x", createdAt = at(2025, 11, 30, 8, 0), type = NoteType.TEXT), now, Locale.UK).text)
    }

    @Test
    fun aConversationBeingWorkedOnSaysWhat() {
        val meeting = Note(text = "", createdAt = at(2026, 12, 7, 18, 0), type = NoteType.CONVERSATION, audioDurationMs = 2_530_000, language = "en")
        val label = workLabel(ConversationWork(ConversationWork.Phase.TRANSCRIBING, progress = 0.45f, noteId = 5))
        assertEquals("English meeting · 42:10 · Yesterday · transcribing 45%", rowMeta(meeting, now, Locale.UK, working = label).text)
    }

    @Test
    fun onlyRealWorkIsShown() {
        assertEquals("writing summary 10%", workLabel(ConversationWork(ConversationWork.Phase.SUMMARIZING, progress = 0.1f)))
        assertEquals("loading models", workLabel(ConversationWork(ConversationWork.Phase.LOADING_MODELS)))
        assertNull(workLabel(ConversationWork(ConversationWork.Phase.IDLE)))
        assertNull(workLabel(ConversationWork(ConversationWork.Phase.MODELS_MISSING)))
    }

    @Test
    fun tagsAreWordsStartingWithHash() {
        val note = "#idea for #Android, and #IDEA again. Issue #230, C#, see x.com/#frag and #घर"
        assertEquals(listOf("idea", "Android", "घर"), hashtags(note))
        // The row's meta line shows them with their "#".
        assertEquals(listOf("#idea", "#Android", "#घर"), rowMeta(text(note), now, Locale.UK).tags)
        assertEquals(MAX_TAGS, hashtags("#a #b #c #d #e").size)
        assertEquals(emptyList<String>(), hashtags("no tags here, just #1 and a#b"))
    }

    // One #tag rule for the list and a note's page (decision 303); these came from the note screens' tests.
    @Test
    fun hashtagsAreFoundOnceInOrder() {
        assertEquals(listOf("idea", "android-dev"), hashtags("#idea for the weekend #android-dev #Idea"))
        assertEquals(listOf("side_project"), hashtags("this is a #side_project."))
        assertEquals(listOf("घर", "मम्मी"), hashtags("#घर aur #मम्मी ka kaam"))
        assertEquals(listOf("idea"), hashtags("(#idea-)"))
    }

    @Test
    fun thingsThatAreNotTags() {
        // Decision numbers, C#, links with #anchors, HTML entities, "##", a lone "#" and "#-".
        assertEquals(emptyList<String>(), hashtags("see decision #230 and #1"))
        assertEquals(emptyList<String>(), hashtags("learning C# today"))
        assertEquals(emptyList<String>(), hashtags("example.com/page#top and it&#39;s"))
        assertEquals(emptyList<String>(), hashtags("## heading # alone #-"))
    }

    @Test
    fun aNotesPageShowsUpToEightTags() {
        val text = (1..12).joinToString(" ") { "#tag$it" }
        assertEquals(8, hashtags(text, max = 8).size)
    }

    // ---- Short dates ----

    @Test
    fun shortDatesGetShorterTheCloserTheyAre() {
        assertTrue(formatShortDate(at(2026, 12, 8, 1, 10), now, Locale.UK).contains("1:10")) // today: the time
        assertEquals("Yesterday", formatShortDate(at(2026, 12, 7, 23, 59), now, Locale.UK))
        assertEquals("1 Jan", formatShortDate(at(2026, 1, 1, 0, 0), now, Locale.UK))
        assertEquals("31 Dec 2025", formatShortDate(at(2025, 12, 31, 23, 0), now, Locale.UK))
    }

    // ---- Titles of your own (decision 620) ----

    @Test
    fun ownTitle_leadsTheRow_andEveryLineIsThePreview() {
        val note = Note(text = "milk\neggs", createdAt = 1, type = NoteType.TEXT, title = "Shopping")
        assertEquals(RowText("Shopping", "milk · eggs"), rowText(note))
        // No title: the first line, as before.
        assertEquals(RowText("milk", "eggs"), rowText(note.copy(title = null)))
    }

    @Test
    fun aScreenshotWithItsOwnTitle_keepsGemmasDetailsButNotGemmasTitle() {
        val shot = Note(text = "UPI 450", createdAt = 1, type = NoteType.SCREENSHOT, summary = "Payment\n- ₹450 to chai stall", title = "Chai")
        assertEquals(RowText("Chai", "₹450 to chai stall · UPI 450"), rowText(shot))
        // Gemma's title cleared (""): its details and text lead, as with no title at all minus Gemma's line.
        assertEquals("₹450 to chai stall", rowText(shot.copy(title = "")).title)
        assertEquals("Payment", rowText(shot.copy(title = null)).title)
    }
}
