package app.trace.android.ui

import app.trace.android.data.Note
import app.trace.android.data.NoteType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decision 850: a note saves itself while you type, and its own saves must not look like changes made elsewhere. */
class OwnSavesTest {
    private val note = Note(id = 1, type = NoteType.TEXT, text = "Buy milk", createdAt = 1)

    @Test
    fun `nothing typed means nothing to save`() {
        assertFalse(OwnSaves().needed("Buy milk", null, note))
        assertFalse("only spaces at the end", OwnSaves().needed("Buy milk \n", null, note))
    }

    @Test
    fun `typing and a new title both need a save`() {
        assertTrue(OwnSaves().needed("Buy milk and eggs", null, note))
        assertTrue(OwnSaves().needed("Buy milk", "Shopping", note))
    }

    @Test
    fun `a save that isn't back yet isn't written again`() {
        val saves = OwnSaves().plus("Buy milk and eggs ", null)
        assertFalse(saves.needed("Buy milk and eggs", null, note))
    }

    @Test
    fun `typing back to the old text while a save is on its way needs a save again`() {
        val saves = OwnSaves().plus("Buy milk and eggs", null)
        assertTrue(saves.needed("Buy milk", null, note))
    }

    @Test
    fun `an earlier save that comes back late is known as our own`() {
        val saves = OwnSaves().plus("Buy milk a", null).plus("Buy milk and eggs", null)
        assertEquals(OwnSaves().plus("Buy milk and eggs", null), saves.arrived("Buy milk a", null))
        assertEquals("the later one includes the earlier", OwnSaves(), saves.arrived("Buy milk and eggs", null))
    }

    @Test
    fun `a page drawn again while its save failed or is on its way keeps what you typed`() {
        val old = OwnSaves.Saved("Buy milk", null)
        val own = OwnSaves().plus("Buy milk and eggs", null)
        assertNull(OpenNoteText.arrived(old, old, own, base = "Buy milk and eggs", draft = "Buy milk and eggs"))
        // The save lands after all, then a tick made elsewhere.
        val saved = OwnSaves.Saved("Buy milk and eggs", null)
        assertEquals(OpenNoteText.Arrival(OwnSaves(), ours = true, draft = null), OpenNoteText.arrived(old, saved, own, saved.text, saved.text))
        val ticked = OwnSaves.Saved("[x] Buy milk and eggs", null)
        assertEquals(ticked.text, OpenNoteText.arrived(saved, ticked, OwnSaves(), saved.text, saved.text)!!.draft)
    }

    @Test
    fun `a tick made elsewhere after a failed save doesn't replace what you typed`() {
        val old = OwnSaves.Saved("[ ] milk", null)
        val typed = "[ ] milk\n[ ] eggs"
        val own = OwnSaves().plus(typed, null) // failed: it never comes back
        val tickedOld = OwnSaves.Saved("[x] milk", null)
        assertEquals(OpenNoteText.Arrival(OwnSaves(), ours = false, draft = null), OpenNoteText.arrived(old, tickedOld, own, base = typed, draft = typed))
        // The save did arrive, only its news came together with the tick's: the tick is shown.
        val tickedNew = OwnSaves.Saved("[x] milk\n[ ] eggs", null)
        assertEquals(tickedNew.text, OpenNoteText.arrived(old, tickedNew, own, base = typed, draft = typed)!!.draft)
    }

    @Test
    fun `a tick made elsewhere isn't our own`() {
        val saves = OwnSaves().plus("[ ] milk", null)
        assertNull(saves.arrived("[x] milk", null))
        assertNull("the same text with another title", saves.arrived("[ ] milk", "Shopping"))
    }
}
