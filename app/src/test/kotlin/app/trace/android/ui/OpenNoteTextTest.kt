package app.trace.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Decision 800: a tick made elsewhere must not be overwritten by a note that was open meanwhile. */
class OpenNoteTextTest {
    private val open = "todo list\n[ ] hang clothes\n[ ] call bank"
    private val ticked = "todo list\n[x] hang clothes\n[ ] call bank"

    @Test
    fun `a task ticked elsewhere shows in the open note`() = assertEquals(ticked, OpenNoteText.follow(base = open, draft = open, saved = ticked))

    @Test
    fun `nothing changed underneath leaves the draft alone`() = assertNull(OpenNoteText.follow(base = open, draft = "$open\n[ ] buy milk", saved = open))

    @Test
    fun `the note's own save doesn't touch the draft, not even its trailing spaces`() =
        assertNull(OpenNoteText.follow(base = open, draft = "$open\n[ ] buy milk \n", saved = "$open\n[ ] buy milk"))

    @Test
    fun `text you typed meanwhile wins`() = assertNull(OpenNoteText.follow(base = open, draft = "$open\n[ ] buy milk", saved = ticked))

    @Test
    fun `only spaces added at the end count as nothing typed`() = assertEquals(ticked, OpenNoteText.follow(base = open, draft = "$open\n ", saved = ticked))
}
