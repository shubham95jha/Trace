package app.trace.android.checklist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ListToChecklistTest {

    @Test
    fun itemsOnTheTitleLine_becomeOneBoxEach() {
        // The user's 16 Dec example, all on one line.
        val s = ListToChecklist.suggest("task for tomorrow * get external drive * call bank")!!
        assertEquals(2, s.count)
        assertEquals("task for tomorrow\n[ ] get external drive\n[ ] call bank", s.text)
    }

    @Test
    fun bulletLinesUnderATaskTitle() {
        val s = ListToChecklist.suggest("Task for tomorrow\n* get external drive\n- call bank\n• pay rent\n2) book tickets")!!
        assertEquals(4, s.count)
        assertEquals("Task for tomorrow\n[ ] get external drive\n[ ] call bank\n[ ] pay rent\n[ ] book tickets", s.text)
    }

    @Test
    fun aBulletLineHoldingSeveralItems_isSplit() {
        val s = ListToChecklist.suggest("aaj ke kaam\n* doodh * sabzi\n")!!
        assertEquals("aaj ke kaam\n[ ] doodh\n[ ] sabzi\n", s.text)
    }

    @Test
    fun plainLinesUpToTheBlankLine() {
        val s = ListToChecklist.suggest("Todo:\nget drive\ncall bank\n\nRandom thought about the trip")!!
        assertEquals(2, s.count)
        assertEquals("Todo:\n[ ] get drive\n[ ] call bank\n\nRandom thought about the trip", s.text)
    }

    @Test
    fun indentIsKept_andHeadingsAndRemarksAreNot() {
        val s = ListToChecklist.suggest("Tasks\n  - one\nHome:\n  - two\n- note: for later")!!
        assertEquals(2, s.count)
        assertEquals("Tasks\n  [ ] one\nHome:\n  [ ] two\n- note: for later", s.text)
    }

    @Test
    fun noSuggestion() {
        assertNull(ListToChecklist.suggest(""))
        // Already a checklist.
        assertNull(ListToChecklist.suggest("Tasks\n[ ] one\n- two\n- three"))
        // Bullets, but no task title: ideas, minutes.
        assertNull(ListToChecklist.suggest("Trip ideas\n- Goa\n- Manali"))
        // A task title with only one item.
        assertNull(ListToChecklist.suggest("task for tomorrow\n- get drive"))
        // Claude's "#task" notes are one task each (decision 562).
        assertNull(ListToChecklist.suggest("#task Try tonight's things\n- one\n- two"))
        // A dash in a title is not a list separator.
        assertNull(ListToChecklist.suggest("Tasks - 11 Dec - plan"))
    }
}
