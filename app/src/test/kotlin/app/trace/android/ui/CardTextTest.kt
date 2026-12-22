package app.trace.android.ui

import app.trace.android.data.Note
import app.trace.android.data.NoteType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The words a home card shows (decision 691). */
class CardTextTest {

    private fun text(text: String, type: NoteType = NoteType.TEXT) = Note(text = text, createdAt = 0, type = type)

    @Test
    fun leadingTagsLeaveTheTitle() {
        assertEquals("Back up the release key", stripLeadingTags("#task Back up the release key"))
        assertEquals("Back up", stripLeadingTags("#task #pc Back up"))
        assertEquals("", stripLeadingTags("#task"))
        // A tag later in the line stays: only the start is cleaned.
        assertEquals("Call Vikas #family", stripLeadingTags("Call Vikas #family"))
        // Not tags: a number, C#.
        assertEquals("#230 is the decision", stripLeadingTags("#230 is the decision"))
    }

    @Test
    fun aShortFirstLineIsTheTitleAndTheRestKeepsItsLines() {
        val card = cardText(text("#task Back up the release key\n⏱ 10 min\nWhere: at PC"))
        assertEquals("Back up the release key", card.title)
        assertEquals("⏱ 10 min\nWhere: at PC", card.body)
    }

    @Test
    fun aLongFirstLineIsNoTitle() {
        val spoken = "Aaj mujhe market jaana hai aur tamatar, pyaaz aur doodh lana hai, phir shaam ko Vikas bhaiya ko call karna hai"
        val card = cardText(text(spoken, NoteType.VOICE))
        assertNull(card.title)
        assertEquals(spoken, card.body)
    }

    @Test
    fun aChecklistStaysAChecklist() {
        val card = cardText(text("todo list\n[ ] find clothes\n[x] wash them\n- buy soap"))
        assertEquals("todo list", card.title)
        assertEquals("[ ] find clothes\n[x] wash them\n• buy soap", card.body)
        // A note that starts with a box has no title: the boxes are the note.
        assertNull(cardText(text("[ ] milk\n[ ] eggs")).title)
    }

    @Test
    fun blankLinesShrinkToOne() {
        val card = cardText(text("Plan\n\n\n\nstep one\n\nstep two\n\n"))
        assertEquals("step one\n\nstep two", card.body)
    }

    @Test
    fun aTagOnlyFirstLineIsSkipped() {
        val card = cardText(text("#idea\nShare sheet for screenshots"))
        assertEquals("Share sheet for screenshots", card.title)
        assertEquals("", card.body)
        assertEquals("#idea", cardText(text("#idea")).title)
    }

    @Test
    fun bodyIsCutAfterTwelveLines() {
        val card = cardText(text("List\n" + (1..30).joinToString("\n") { "item $it" }))
        assertEquals(CARD_BODY_LINES, card.body.lines().size)
    }

    @Test
    fun conversationsKeepTheirOneTitle() {
        val note = Note(
            text = "[00:01] namaste",
            createdAt = 0,
            type = NoteType.CONVERSATION,
            summary = "The family planned the wedding food. Then more.\n- Caterer booked\n- Sweets on Friday",
        )
        val card = cardText(note)
        assertEquals(conversationTitle(note), card.title)
        assertEquals("The family planned the wedding food. Then more.", card.title)
        assertEquals("Caterer booked\nSweets on Friday\nnamaste", card.body)
    }

    @Test
    fun yourOwnTitleLeadsAndTheWholeTextFollows() {
        val note = Note(text = "#task Back up the key\n- at PC", createdAt = 0, type = NoteType.TEXT, title = "Release key")
        val card = cardText(note)
        assertEquals("Release key", card.title)
        assertEquals("#task Back up the key\n• at PC", card.body)
    }

    @Test
    fun pendingAndEmptyNotes() {
        assertEquals("Transcript pending…", cardText(Note(text = "", createdAt = 0, type = NoteType.VOICE, transcriptPending = true)).title)
        assertEquals("Empty note", cardText(text("")).title)
    }
}
