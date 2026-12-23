package app.trace.android.reminders

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TaskFinderTest {
    @Test
    fun findsTheFirstTaskLine() {
        // The mockup's example.
        assertEquals("check Pixel 9 RAM", TaskFinder.find("Phone stuff\n- check Pixel 9 RAM.\n- battery is fine"))
        assertEquals("call plumber kal", TaskFinder.find("Ghar\n• call plumber kal"))
        assertEquals("Buy milk", TaskFinder.find("Buy milk"))
    }

    @Test
    fun plainNotes_haveNoTask() {
        assertNull(TaskFinder.find(""))
        assertNull(TaskFinder.find("Had a nice walk in the park today.\nThe weather was cold."))
        assertNull(TaskFinder.find("Meeting notes\nRahul presented the Q3 numbers"))
    }

    @Test
    fun longLines_areCut() {
        val line = "Please send the signed rental agreement copies to the landlord and the broker before the end of the month"
        val found = TaskFinder.find(line)!!
        assertEquals(60, found.length)
        assertEquals('…', found.last())
    }

    @Test
    fun listMarksAreRemoved() {
        assertEquals("pay rent", TaskFinder.tidy("  [ ] pay rent. "))
        assertEquals("book tickets", TaskFinder.tidy("2) book tickets"))
    }

    /** Decision 723: "Make task" needs the line as written, so the task can find it again in the note. */
    @Test
    fun findLine_givesTheLineAsWritten() {
        val text = "Phone stuff\n- check Pixel 9 RAM.\n- battery is fine"
        assertEquals("- check Pixel 9 RAM.", TaskFinder.findLine(text))
        assertEquals("check Pixel 9 RAM", app.trace.android.tasks.TaskRules.titleFromLine(TaskFinder.findLine(text)!!))
        assertNull(TaskFinder.findLine("Had a nice walk in the park today."))
    }
}
