package app.trace.android.checklist

import app.trace.android.checklist.Checklist.Edit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChecklistTest {
    @Test
    fun boxLinesAreFound() {
        assertTrue(Checklist.isBox("[ ] milk"))
        assertTrue(Checklist.isBox("[x] eggs"))
        assertTrue(Checklist.isBox("[X] eggs"))
        assertTrue(Checklist.isBox("  - [ ] pasted from Markdown"))
        assertTrue(Checklist.isBox("[ ]"))
        assertFalse(Checklist.isBox("[ ]milk"))
        assertFalse(Checklist.isBox("buy [ ] milk"))
        assertFalse(Checklist.isBox("[y] no"))
        assertEquals(listOf(false to "milk", true to "eggs", false to ""), Checklist.items("Shopping\n[ ] milk\n[x] eggs\n[ ]"))
    }

    @Test
    fun tickingFlipsOnlyThatBox() {
        val text = "Shopping\n[ ] milk\n[x] eggs"
        val milk = text.indexOf("[ ] milk") + 1
        val eggs = text.indexOf("[x] eggs") + 1
        assertEquals("Shopping\n[x] milk\n[x] eggs", Checklist.toggle(text, milk))
        assertEquals("Shopping\n[ ] milk\n[ ] eggs", Checklist.toggle(text, eggs))
        assertEquals(text, Checklist.toggle(text, 0)) // not a mark: unchanged
    }

    @Test
    fun theButtonAddsABoxWhereTheCursorIs() {
        // Cursor in "milk": a box goes in front, the cursor moves with the word.
        assertEquals(Edit("Shopping\n[ ] milk", 15, 15), Checklist.toggleBoxes("Shopping\nmilk", 11, 11))
        // An empty line: a box to type after.
        assertEquals(Edit("[ ] ", 4, 4), Checklist.toggleBoxes("", 0, 0))
        // Indented lines keep their indent.
        assertEquals(Edit("  [ ] milk", 6, 6), Checklist.toggleBoxes("  milk", 2, 2))
    }

    @Test
    fun theButtonRemovesABoxThatIsThere() {
        assertEquals(Edit("Shopping\nmilk", 11, 11), Checklist.toggleBoxes("Shopping\n[x] milk", 15, 15))
        // Cursor inside the box itself: it lands where the box was.
        assertEquals(Edit("milk", 0, 0), Checklist.toggleBoxes("[ ] milk", 1, 1))
    }

    @Test
    fun aSelectionTurnsEveryLineIntoABoxSkippingBlankOnes() {
        val text = "milk\n\neggs\nbread"
        // Selects "milk" through "eggs" (ends inside "eggs", so bread is untouched).
        assertEquals(Edit("[ ] milk\n\n[ ] eggs\nbread", 0, 16), Checklist.toggleBoxes(text, 0, 8))
        // A selection ending right at a line's start leaves that line alone.
        assertEquals(Edit("[ ] milk\n\neggs", 0, 10), Checklist.toggleBoxes("milk\n\neggs", 0, 6))
        // All boxes already: they all go.
        assertEquals(Edit("milk\neggs", 0, 9), Checklist.toggleBoxes("[ ] milk\n[x] eggs", 0, 17))
    }

    @Test
    fun enterAfterABoxStartsTheNextOne() {
        val old = "[ ] milk"
        assertEquals(Edit("[ ] milk\n[ ] ", 13, 13), Checklist.afterEnter(old, 8, 8, "[ ] milk\n", 9, 9))
        // The keyboard finishing a word and Enter in one change ("mil" -> "milk\n").
        assertEquals(Edit("[ ] milk\n[ ] ", 13, 13), Checklist.afterEnter("[ ] mil", 7, 7, "[ ] milk\n", 9, 9))
        // Indent and Markdown bullet are kept; a ticked line starts an unticked one.
        assertEquals(Edit("  - [x] a\n  - [ ] ", 18, 18), Checklist.afterEnter("  - [x] a", 9, 9, "  - [x] a\n", 10, 10))
        // Enter in the middle of an item splits it; the words after go into the new box.
        assertEquals(Edit("[ ] mi\n[ ] lk", 11, 11), Checklist.afterEnter("[ ] milk", 6, 6, "[ ] mi\nlk", 7, 7))
    }

    @Test
    fun enterOnAnEmptyBoxEndsTheList() {
        assertEquals(Edit("[ ] milk\n", 9, 9), Checklist.afterEnter("[ ] milk\n[ ] ", 13, 13, "[ ] milk\n[ ] \n", 14, 14))
    }

    @Test
    fun otherChangesAreLeftAlone() {
        assertNull(Checklist.afterEnter("milk", 4, 4, "milk\n", 5, 5)) // not a box line
        assertNull(Checklist.afterEnter("[ ] milk", 8, 8, "[ ] milks", 9, 9)) // no Enter
        assertNull(Checklist.afterEnter("[ ] milk", 0, 0, "\n[ ] milk", 1, 1)) // Enter before the box
        assertNull(Checklist.afterEnter("[ ] milk", 8, 8, "[ ] milk\n\n", 10, 10)) // a paste with two lines
        assertNull(Checklist.afterEnter("[ ] milk", 4, 8, "[ ] \n", 5, 5)) // replaced a selection
    }

    @Test
    fun markdownGetsTaskListItems() {
        assertEquals("Shopping\n- [ ] milk\n- [x] eggs\n  - [ ] kept", Checklist.toMarkdown("Shopping\n[ ] milk\n[X] eggs\n  - [ ] kept"))
        assertTrue(Checklist.isMarkdownItem("- [x] eggs"))
        assertFalse(Checklist.isMarkdownItem("eggs"))
    }

    @Test
    fun theListShowsBoxesAndKnowsWhatsTicked() {
        val shown = Checklist.forDisplay("[ ] milk · [x] eggs · bread")
        assertEquals("☐ milk · ☑ eggs · bread", shown)
        assertEquals(listOf(shown.indexOf("eggs") until shown.indexOf(" · bread")), Checklist.tickedRanges(shown))
        assertEquals("☑ done", Checklist.forDisplay("[x] done"))
        assertEquals(listOf(2 until 6), Checklist.tickedRanges("☑ done"))
        assertEquals("not [x] a box", Checklist.forDisplay("not [x] a box"))
    }
}
