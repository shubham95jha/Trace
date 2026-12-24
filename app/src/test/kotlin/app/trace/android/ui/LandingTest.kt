package app.trace.android.ui

import app.trace.android.ai.NoteResults
import app.trace.android.data.ConversationSegment
import app.trace.android.data.Note
import app.trace.android.data.NoteType
import app.trace.android.data.textWithImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Decision 851: a result opens at the line that was found. */
class LandingTest {

    private fun line(id: Long, startMs: Long, text: String) =
        ConversationSegment(id = id, noteId = 1, startMs = startMs, endMs = startMs + 4_000, speaker = 1, text = text)

    private val talk = listOf(
        line(10, 0, "namaste kaise ho"),
        line(11, 5_000, "kal bank jaana hai"),
        line(12, 9_000, "bank ka loan 6850 rupaye ka hai"),
        line(13, 14_000, "theek hai phir milte hain"),
        line(14, 3_700_000, "टमाटर भी लाना"),
    )

    @Test
    fun `a search opens at the line with most of its words`() {
        assertEquals(12L, ConversationLanding.find(OpenAt(words = listOf("bank", "loan")), talk)?.segmentId)
        assertEquals("the first of equals", 11L, ConversationLanding.find(OpenAt(words = listOf("bank")), talk)?.segmentId)
    }

    @Test
    fun `a word typed in English letters finds the Hindi line`() =
        assertEquals(14L, ConversationLanding.find(OpenAt(words = listOf("tamatar")), talk)?.segmentId)

    @Test
    fun `words that are only in the summary leave the page at the top`() =
        assertNull(ConversationLanding.find(OpenAt(words = listOf("mortgage")), talk))

    @Test
    fun `an Ask source opens at the line that answers, not where the excerpt starts`() {
        val excerpt = "[0:00] Speaker 1: namaste kaise ho\n[0:05] Speaker 1: kal bank jaana hai\n[0:09] Speaker 1: bank ka loan 6850 rupaye ka hai"
        val hit = ConversationLanding.find(OpenAt(passages = listOf(excerpt), about = "how much is the loan? The loan is Rs 6850 [1]."), talk)
        assertEquals(12L, hit?.segmentId)
        assertEquals(listOf("loan", "6850"), hit?.words)
    }

    @Test
    fun `only the excerpt's own lines count`() {
        val hit = ConversationLanding.find(OpenAt(passages = listOf("[0:05] Speaker 1: kal bank jaana hai"), about = "loan 6850"), talk)
        assertEquals("nothing in common: the excerpt's first line", 11L, hit?.segmentId)
    }

    @Test
    fun `an excerpt that starts in the middle of a line includes that line`() {
        val hit = ConversationLanding.find(OpenAt(passages = listOf("loan 6850 rupaye ka hai\n[0:14] Speaker 1: theek hai"), about = "loan"), talk)
        assertEquals(12L, hit?.segmentId)
        assertEquals(12L, ConversationLanding.find(OpenAt(passages = listOf("loan 6850 rupaye")), talk)?.segmentId)
    }

    @Test
    fun `hours in the time are read too`() =
        assertEquals(14L, ConversationLanding.find(OpenAt(passages = listOf("[1:01:40] Speaker 1: tamatar bhi laana")), talk)?.segmentId)

    @Test
    fun `a moment opens at the line being said then`() {
        assertEquals(12L, ConversationLanding.find(OpenAt(atMs = 10_000), talk)?.segmentId)
        assertEquals(10L, ConversationLanding.find(OpenAt(atMs = 0), talk)?.segmentId)
    }

    // ---- Notes ----

    private val note = "Shopping\nmilk and eggs\n\nBank\nLoan papers for the bank\n[ ] call Ravi"

    @Test
    fun `a typed note opens at the line with most of the words, all of them marked`() {
        val hit = NoteLanding.find(OpenAt(words = listOf("bank", "loan")), note)!!
        assertEquals(note.indexOf("Loan"), hit.scrollTo)
        assertEquals(listOf("Bank", "Loan", "bank"), hit.marks.map { note.substring(it.first, it.last + 1) })
    }

    @Test
    fun `a ticked line is found by its words, without its box`() {
        val hit = NoteLanding.find(OpenAt(passages = listOf("call Ravi")), note)!!
        assertEquals(note.indexOf("call Ravi"), hit.scrollTo)
        assertEquals("call Ravi", hit.line?.let { note.substring(it.first, it.last + 1) })
    }

    @Test
    fun `a voice note is one long line, so its sentences count as lines`() {
        val text = "Talked about the garden for a while. ".repeat(8) + "The plumber comes on Friday at 4. " + "Then more about the garden. ".repeat(4)
        val hit = NoteLanding.find(OpenAt(passages = listOf(text), about = "when does the plumber come?"), text)!!
        assertEquals(text.indexOf("The plumber"), hit.scrollTo)
        assertEquals(listOf("plumber"), hit.marks.map { text.substring(it.first, it.last + 1) })
    }

    @Test
    fun `a piece that runs on into an image's text is found in both`() {
        val whole = Note(id = 1, type = NoteType.TEXT, createdAt = 1, text = note, imageText = "Total 450\nPaid by card", title = "Papers")
        val at = OpenAt(passages = listOf(whole.textWithImage), about = "how much was the total? 450")
        assertEquals("Total 450", NoteLanding.find(at, "Total 450\nPaid by card")?.line?.let { "Total 450\nPaid by card".substring(it.first, it.last + 1) })
        assertEquals("the loan line of the typed text", note.indexOf("Loan"), NoteLanding.find(at.copy(about = "loan papers"), note)?.scrollTo)
    }

    @Test
    fun `words that are not in the text leave the note at the top`() {
        assertNull(NoteLanding.find(OpenAt(words = listOf("passport")), note))
        assertNull(NoteLanding.find(OpenAt(passages = listOf("something edited away")), note))
        assertNull(NoteLanding.find(OpenAt(words = listOf("x")), ""))
    }

    @Test
    fun `each drawn part gets its own positions`() {
        val hit = NoteLanding(marks = listOf(2..4, 10..12), line = 8..14, scrollTo = 10)
        assertEquals(NoteLanding(listOf(1..3), 0..5, 1), hit.within(9, 15))
        assertEquals(NoteLanding(listOf(2..4), null, null), hit.within(0, 6))
    }

    // ---- From the search list ----

    @Test
    fun `a search result opens at its words, a related one at the piece that is close in meaning`() {
        val results = NoteResults(emptyList(), relatedIds = setOf(2), words = listOf("bank"), pieces = mapOf(2L to "loan papers"))
        assertEquals(OpenAt(words = listOf("bank")), results.openAt(1, "bank"))
        assertEquals(OpenAt(passages = listOf("loan papers"), about = "bank"), results.openAt(2, "bank"))
        assertNull("no search: at the top", NoteResults(emptyList()).openAt(1, null))
    }
}
