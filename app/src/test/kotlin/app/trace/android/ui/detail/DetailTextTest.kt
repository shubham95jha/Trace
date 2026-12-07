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
    fun conversationMetaIsDateLengthSpeakers() {
        val c = note(NoteType.CONVERSATION, "x", "audio" to 2_533_000L)
        assertEquals("D1 · 42:13 · Me and 2 others", DetailText.conversationMeta(c, "Me and 2 others", date))
        // No lines yet: no speakers part at all (never "No speakers" while it's still transcribing).
        assertEquals("D1 · 42:13", DetailText.conversationMeta(c, "", date))
        assertEquals("D1 · 1:02:03", DetailText.conversationMeta(note(NoteType.CONVERSATION, "x", "audio" to 3_723_000L), "", date))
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
        assertEquals("Conversation", DetailText.title(note(NoteType.CONVERSATION, "Me: haan")))
        assertEquals("English meeting", DetailText.title(note(NoteType.CONVERSATION, "Me: yes", "language" to "en")))
        assertEquals("Empty note", DetailText.title(note(NoteType.TEXT, "   \n ")))
    }

    @Test
    fun hashtagsAreFoundOnceInOrder() {
        assertEquals(listOf("idea", "android-dev"), DetailText.hashtags("#idea for the weekend #android-dev #Idea"))
        assertEquals(listOf("side_project"), DetailText.hashtags("this is a #side_project."))
        assertEquals(listOf("घर", "मम्मी"), DetailText.hashtags("#घर aur #मम्मी ka kaam"))
        assertEquals(listOf("idea"), DetailText.hashtags("(#idea-)"))
    }

    @Test
    fun thingsThatAreNotTags() {
        // Decision numbers, C#, links with #anchors, HTML entities, "##" and a lone "#".
        assertEquals(emptyList<String>(), DetailText.hashtags("see decision #230 and #1"))
        assertEquals(emptyList<String>(), DetailText.hashtags("learning C# today"))
        assertEquals(emptyList<String>(), DetailText.hashtags("example.com/page#top and it&#39;s"))
        assertEquals(emptyList<String>(), DetailText.hashtags("## heading # alone"))
    }

    @Test
    fun atMostEightTags() {
        val text = (1..12).joinToString(" ") { "#tag$it" }
        assertEquals(DetailText.MAX_TAGS, DetailText.hashtags(text).size)
    }
}
