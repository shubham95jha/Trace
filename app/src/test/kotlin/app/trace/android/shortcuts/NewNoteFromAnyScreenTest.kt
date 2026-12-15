package app.trace.android.shortcuts

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Decision 418: the widget's Note and Voice buttons (and the tile) work while a note is open. The open note's
 * screen closes itself when [NewNoteShortcut.anyPending] is true, so it must be true for either request and
 * false once the list has taken it (otherwise every note opened later would close at once).
 */
class NewNoteFromAnyScreenTest {

    @After
    fun reset() {
        NewNoteShortcut.pending.value = false
        NewNoteShortcut.voicePending.value = false
    }

    private fun anyPending() = runBlocking { NewNoteShortcut.anyPending.first() }

    @Test
    fun nothingAskedLeavesAnOpenNoteAlone() {
        assertFalse(anyPending())
    }

    @Test
    fun theNoteButtonClosesAnOpenNote() {
        NewNoteShortcut.pending.value = true
        assertTrue(anyPending())
    }

    @Test
    fun theVoiceButtonClosesAnOpenNote() {
        NewNoteShortcut.voicePending.value = true
        assertTrue(anyPending())
    }

    @Test
    fun onceTheListTakesTheRequestNotesStayOpen() {
        NewNoteShortcut.pending.value = true
        NewNoteShortcut.voicePending.value = true
        NewNoteShortcut.pending.value = false // the capture box took it
        NewNoteShortcut.voicePending.value = false // the mic button took it
        assertFalse(anyPending())
    }
}
