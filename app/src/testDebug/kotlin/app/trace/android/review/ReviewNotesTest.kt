package app.trace.android.review

import app.trace.android.data.Note
import app.trace.android.data.NoteType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// In src/testDebug, not src/test: ReviewNotes exists only in debug builds, so
// the release unit tests must not see this file.
class ReviewNotesTest {
    private fun text(id: Long, text: String, editedAt: Long? = null) =
        Note(id = id, text = text, createdAt = 1_000 * id, type = NoteType.TEXT, editedAt = editedAt)

    @Test
    fun tagsCountOnlyAsWholeWords() {
        assertTrue(ReviewNotes.isTagged("#review Keep 7 nightly backups?"))
        assertTrue(ReviewNotes.isTagged("Fix this\n#correct 01:20–01:45"))
        assertTrue(ReviewNotes.isTagged("#Task ⏱ 10 min, phone"))
        assertTrue(ReviewNotes.isTagged("(#result) backup ran"))
        assertFalse(ReviewNotes.isTagged("#reviewed already"))
        assertFalse(ReviewNotes.isTagged("abc#task"))
        assertFalse(ReviewNotes.isTagged("##task"))
        assertFalse(ReviewNotes.isTagged("#taskकल"))
        assertFalse(ReviewNotes.isTagged("review this"))
    }

    @Test
    fun addRefusesUntaggedEmptyOrHugeText() {
        assertTrue(ReviewNotes.prepare("Buy milk", tag = null) is ReviewNotes.Prepared.Refused)
        assertTrue(ReviewNotes.prepare("   ", tag = "review") is ReviewNotes.Prepared.Refused)
        assertTrue(ReviewNotes.prepare("x", tag = "todo") is ReviewNotes.Prepared.Refused)
        assertTrue(ReviewNotes.prepare("#task " + "a".repeat(ReviewNotes.MAX_CHARS), tag = null) is ReviewNotes.Prepared.Refused)
    }

    @Test
    fun addPutsAMissingTagInFrontAndKeepsAPresentOne() {
        assertEquals(ReviewNotes.Prepared.Ok("#review Keep 7 backups?"), ReviewNotes.prepare("  Keep 7 backups?\n", tag = "review"))
        assertEquals(ReviewNotes.Prepared.Ok("#task Call Ravi"), ReviewNotes.prepare("Call Ravi", tag = "#Task"))
        assertEquals(ReviewNotes.Prepared.Ok("Answer below #review"), ReviewNotes.prepare("Answer below #review", tag = "review"))
        assertEquals(ReviewNotes.Prepared.Ok("#result done"), ReviewNotes.prepare("#result done", tag = null))
    }

    @Test
    fun onlyTaggedTextNotesBelongToTheInbox() {
        assertTrue(ReviewNotes.inInbox(text(1, "#review ok?")))
        assertFalse(ReviewNotes.inInbox(text(2, "my own note")))
        val voice = Note(id = 3, text = "#task said aloud", createdAt = 0, type = NoteType.VOICE, audioFile = "v.wav")
        assertFalse(ReviewNotes.inInbox(voice))
    }

    @Test
    fun theSameTextIsFoundSoAPushTwiceAddsOnce() {
        val notes = listOf(text(1, "my own note"), text(2, "#review ok?"))
        assertEquals(2L, ReviewNotes.findSame(notes, "#review ok?")?.id)
        assertNull(ReviewNotes.findSame(notes, "my own note"))
    }

    @Test
    fun jsonListsOnlyInboxNotesWithTheirTimes() {
        val json = ReviewNotes.toJson(listOf(text(1, "private"), text(2, "#review ok?\nAnswer: yes", editedAt = 5_000)))
        assertEquals(1, json.length())
        val note = json.getJSONObject(0)
        assertEquals(2L, note.getLong("id"))
        assertEquals(2_000L, note.getLong("createdAt"))
        assertEquals(5_000L, note.getLong("editedAt"))
        assertEquals("#review ok?\nAnswer: yes", note.getString("text"))
        assertTrue(ReviewNotes.toJson(listOf(text(3, "#task x"))).getJSONObject(0).isNull("editedAt"))
    }
}
