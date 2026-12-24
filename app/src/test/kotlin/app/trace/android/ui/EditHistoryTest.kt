package app.trace.android.ui

import app.trace.android.ui.EditHistory.Field
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Undo and Redo while editing a note (decision 806). */
class EditHistoryTest {

    /** A pretend editor: the title, the text with its cursor, and a clock. */
    private class Editor(var text: String = "", var title: String = "") {
        var h = EditHistory()
        var cursor = text.length
        var now = 1_000L

        fun set(new: String, newCursor: Int) {
            h = h.record(Field.TEXT, text, cursor, new, newCursor, now)
            text = new; cursor = newCursor
        }
        fun type(s: String) = s.forEach { insert(it.toString()); now += 100 }
        fun insert(s: String) = set(text.substring(0, cursor) + s + text.substring(cursor), cursor + s.length)
        fun backspace(times: Int = 1) = repeat(times) { set(text.removeRange(cursor - 1, cursor), cursor - 1); now += 50 }
        fun pause() { now += 5_000 }
        fun undo(): Boolean = apply(h.undo(title, text))
        fun redo(): Boolean = apply(h.redo(title, text))
        private fun apply(c: EditHistory.Change?): Boolean {
            c ?: return false
            h = c.history
            if (c.field == Field.TITLE) title = c.text else { text = c.text; cursor = c.cursor }
            return true
        }
    }

    @Test
    fun aBurstOfTyping_isOneStep_andAPauseStartsTheNext() {
        val e = Editor("Buy")
        e.type(" milk"); e.pause(); e.type(" and eggs")
        e.undo(); assertEquals("Buy milk", e.text); assertEquals(8, e.cursor)
        e.undo(); assertEquals("Buy", e.text)
        assertEquals(false, e.undo())
        e.redo(); e.redo(); assertEquals("Buy milk and eggs", e.text)
        assertEquals(false, e.redo())
    }

    @Test
    fun longTyping_isSplitAtAWord() {
        val e = Editor()
        e.type("one two three four five six")
        e.undo(); assertEquals("one two three four five ", e.text)
    }

    @Test
    fun selectAllAndDelete_comesBackWhole() {
        val e = Editor("a long note\nwith lines 😂🙏🏽")
        val was = e.text
        e.set("", 0)
        e.undo(); assertEquals(was, e.text)
    }

    @Test
    fun aPaste_isItsOwnStep() {
        val e = Editor()
        e.type("ab"); e.insert("PASTED"); e.type("cd")
        e.undo(); assertEquals("abPASTED", e.text)
        e.undo(); assertEquals("ab", e.text)
    }

    @Test
    fun backspaces_joinIntoOneStep_apartFromTyping() {
        val e = Editor("hello")
        e.type("aa"); e.backspace(4)
        assertEquals("hel", e.text)
        e.undo(); assertEquals("helloaa", e.text); assertEquals(7, e.cursor)
        e.undo(); assertEquals("hello", e.text)
    }

    @Test
    fun typingSomewhereElse_isANewStep() {
        val e = Editor("one two")
        e.type("!"); e.cursor = 0; e.type("x")
        e.undo(); assertEquals("one two!", e.text)
    }

    @Test
    fun typingAfterUndo_forgetsRedo() {
        val e = Editor()
        e.type("a"); e.undo(); e.type("b")
        assertTrue(e.h.redo.isEmpty())
        assertEquals("b", e.text)
    }

    @Test
    fun undo_keepsATickMadeElsewhereMeanwhile() {
        val e = Editor("[ ] milk\n[ ] eggs")
        e.type(" and bread")
        val ticked = e.text.replaceFirst("[ ]", "[x]")
        e.h = e.h.changedUnderneath(e.text, ticked); e.text = ticked
        e.undo(); assertEquals("[x] milk\n[ ] eggs", e.text)
        e.redo(); assertEquals("[x] milk\n[ ] eggs and bread", e.text)
    }

    @Test
    fun aDifferentTextUnderneath_dropsTheSteps() {
        val h = Editor("a").apply { type("b") }.h
        assertNull(h.changedUnderneath("ab", "something else").undo("", "something else"))
    }

    @Test
    fun aStepThatNoLongerFits_doesNothing() {
        val e = Editor("a").apply { type("b") }
        assertNull(e.h.undo("", "zz"))
    }

    @Test
    fun theTitle_isUndoneInOrderWithTheText() {
        val e = Editor("text", title = "Old")
        e.h = e.h.record(Field.TITLE, "Old", 3, "New title", 9, e.now); e.title = "New title"
        e.type("!")
        e.undo(); assertEquals("text", e.text); assertEquals("New title", e.title)
        e.undo(); assertEquals("Old", e.title)
    }

    @Test
    fun savedAndRestored_worksOn_inBothDirections() {
        val e = Editor("Buy")
        e.type(" milk"); e.pause(); e.type(" now"); e.undo()
        e.h = EditHistory.fromSaved(e.h.toSaved())
        e.redo(); assertEquals("Buy milk now", e.text)
        e.undo(); e.undo(); assertEquals("Buy", e.text)
    }

    @Test
    fun aHugeDelete_canBeUndone_butIsNotPutInSavedState() {
        val big = "x".repeat(500_000)
        val e = Editor(big)
        e.set("", 0)
        assertEquals(1, e.h.toSaved().size)
        e.undo(); assertEquals(big, e.text)
    }

    @Test
    fun oldSteps_areDropped_beyondTheLimit() {
        val e = Editor()
        repeat(EditHistory.MAX_STEPS + 50) { e.insert("ab") }
        assertEquals(EditHistory.MAX_STEPS, e.h.undo.size)
    }
}
