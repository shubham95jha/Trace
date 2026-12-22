package app.trace.android.ui.detail

import app.trace.android.data.Note
import app.trace.android.data.NoteType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailTextTest {

    // A fixed date text, so the tests don't depend on the PC's language or time zone.
    private val date: (Long) -> String = { "D$it" }

    private fun note(type: NoteType, text: String = "x", vararg extra: Pair<String, Any?>): Note {
        val map = extra.toMap()
        return Note(
            text = text,
            createdAt = 1,
            type = type,
            editedAt = map["editedAt"] as Long?,
            audioDurationMs = map["audio"] as Long?,
            transcriptPending = (map["pending"] as Boolean?) ?: false,
            sourceApp = map["app"] as String?,
            language = map["language"] as String?,
            summary = map["summary"] as String?,
        )
    }

    @Test
    fun metaLineIsKindLengthDateEdited() {
        assertEquals("Text note · D1", DetailText.meta(note(NoteType.TEXT), date))
        assertEquals("Text note · D1 · edited D5", DetailText.meta(note(NoteType.TEXT, "x", "editedAt" to 5L), date))
        assertEquals("Voice note · 0:42 · D1", DetailText.meta(note(NoteType.VOICE, "x", "audio" to 42_000L), date))
        assertEquals("Screenshot · Chrome · D1", DetailText.meta(note(NoteType.SCREENSHOT, "x", "app" to "Chrome"), date))
        assertEquals("Screenshot · D1", DetailText.meta(note(NoteType.SCREENSHOT), date))
        // A voice note from before lengths were stored shows 0:00 rather than nothing (as the list does).
        assertEquals("Voice note · 0:00 · D1", DetailText.meta(note(NoteType.VOICE), date))
    }

    @Test
    fun conversationMetaIsKindDateLengthSpeakers() {
        val c = note(NoteType.CONVERSATION, "x", "audio" to 2_533_000L)
        assertEquals("Conversation · D1 · 42:13 · Me and 2 others", DetailText.conversationMeta(c, "Me and 2 others", date))
        // No lines yet: no speakers part at all (never "No speakers" while it's still transcribing).
        assertEquals("Conversation · D1 · 42:13", DetailText.conversationMeta(c, "", date))
        assertEquals("Conversation · D1 · 1:02:03", DetailText.conversationMeta(note(NoteType.CONVERSATION, "x", "audio" to 3_723_000L), "", date))
        assertEquals("English meeting · D1 · 0:00", DetailText.conversationMeta(note(NoteType.CONVERSATION, "x", "language" to "en"), "", date))
    }

    @Test
    fun relatedRowsUseShortKindNames() {
        assertEquals("Note · D1", DetailText.relatedMeta(note(NoteType.TEXT), date))
        assertEquals("Voice · 0:42 · D1", DetailText.relatedMeta(note(NoteType.VOICE, "x", "audio" to 42_000L), date))
        assertEquals("English meeting · 0:49 · D1", DetailText.relatedMeta(note(NoteType.CONVERSATION, "x", "audio" to 49_000L, "language" to "en"), date))
        assertEquals("Conversation · 0:49 · D1", DetailText.relatedMeta(note(NoteType.CONVERSATION, "x", "audio" to 49_000L), date))
    }

    @Test
    fun textNoteTitleIsTheFirstLine() {
        val text = "\n  Shopping list  \n\n milk\neggs"
        val split = DetailText.splitTitle(text)
        assertEquals("Shopping list", split.title)
        assertFalse(split.isPreview)
        assertEquals(3, split.titleStart) // after the blank line and the two spaces
        assertEquals("milk\neggs", split.body(text))
        assertEquals("Shopping list", DetailText.title(note(NoteType.TEXT, text)))
    }

    @Test
    fun oneLineNoteHasNoBody() {
        val split = DetailText.splitTitle("Wi-Fi password at office")
        assertEquals("Wi-Fi password at office", split.title)
        assertEquals("", split.body("Wi-Fi password at office"))
    }

    @Test
    fun longFirstLineGivesAPreviewTitleAndKeepsTheWholeText() {
        val text = "So I was thinking about what the phone could remember for me if every note stayed on it and nothing left"
        val split = DetailText.splitTitle(text)
        assertTrue(split.isPreview)
        assertTrue(split.title.endsWith("…"))
        assertTrue(split.title.length <= DetailText.PREVIEW_CHARS + 1)
        assertEquals(text, split.body(text)) // nothing is hidden: the body is the whole note
    }

    @Test
    fun previewCutsAtASpace() {
        assertEquals("one two…", DetailText.preview("one two three", max = 9))
        assertEquals("short", DetailText.preview("  short  "))
        assertEquals("a b c", DetailText.preview("a\n b\t\tc"))
    }

    @Test
    fun titlesForEachKind() {
        assertEquals("Voice note", DetailText.title(note(NoteType.VOICE, "", "pending" to true)))
        assertEquals("Kal subah doctor ke paas jaana hai", DetailText.title(note(NoteType.VOICE, "Kal subah doctor ke paas jaana hai")))
        assertEquals("Screenshot from Chrome", DetailText.title(note(NoteType.SCREENSHOT, "10:42\nWi-Fi", "app" to "Chrome")))
        assertEquals("Screenshot", DetailText.title(note(NoteType.SCREENSHOT, "")))
        assertEquals("Empty note", DetailText.title(note(NoteType.TEXT, "   \n ")))
    }

    @Test
    fun conversationTitleIsTheListsTitle() {
        // Decision 304: the summary's first line, as the conversation's row in the notes list shows it.
        val summary = "The family talked about the car repair.\n\n- Brakes need fixing"
        assertEquals("The family talked about the car repair.", DetailText.title(note(NoteType.CONVERSATION, "Me: haan", "summary" to summary)))
        // No summary yet: the first line of the transcript, without its time.
        assertEquals("Me: haan", DetailText.title(note(NoteType.CONVERSATION, "[00:12] Me: haan")))
        // Still being transcribed: what kind of conversation it is.
        assertEquals("Conversation", DetailText.title(note(NoteType.CONVERSATION, "", "pending" to true)))
        assertEquals("English meeting", DetailText.title(note(NoteType.CONVERSATION, "", "pending" to true, "language" to "en")))
    }

    // ---- Titles (decisions 620, 622) ----

    @Test
    fun ownTitle_isTheScreensTitle_forEveryKind() {
        assertEquals("Shopping", DetailText.title(Note(text = "milk", createdAt = 1, type = NoteType.TEXT, title = "Shopping")))
        assertEquals("Call", DetailText.title(Note(text = "kal call karna", createdAt = 1, type = NoteType.VOICE, title = "Call")))
        assertEquals("milk", DetailText.title(Note(text = "milk", createdAt = 1, type = NoteType.TEXT, title = "  ")))
    }

    @Test
    fun gemmasTitle_isWhatTheTitleLineStartsWith_andIsntSavedUntilChanged() {
        val shot = Note(text = "UPI 450", createdAt = 1, type = NoteType.SCREENSHOT, summary = "Payment\n- ₹450")
        assertEquals("Payment", DetailText.editableTitle(shot))
        assertEquals(null, DetailText.titleToSave(shot, "Payment")) // left as Gemma's
        assertEquals(null, DetailText.titleToSave(shot, "Payment ", touched = false))
        assertEquals("Chai stall", DetailText.titleToSave(shot, " Chai stall "))
        assertEquals("", DetailText.titleToSave(shot, "  ")) // cleared: no title, and no Gemma title either
        assertEquals(null, DetailText.screenshotTitle(shot.copy(title = "")))
        assertEquals("Screenshot", DetailText.title(shot.copy(title = "")))
    }

    @Test
    fun titleToSave_onATextNote() {
        val note = Note(text = "milk", createdAt = 1, type = NoteType.TEXT)
        assertEquals("", DetailText.editableTitle(note))
        assertEquals(null, DetailText.titleToSave(note, ""))
        assertEquals("Shopping list", DetailText.titleToSave(note, "Shopping\nlist"))
        val titled = note.copy(title = "Shopping")
        assertEquals("Shopping", DetailText.editableTitle(titled))
        assertEquals("Shopping", DetailText.titleToSave(titled, "anything", touched = false))
        assertEquals(null, DetailText.titleToSave(titled, ""))
    }
}
