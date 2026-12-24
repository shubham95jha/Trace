package app.trace.android.tasks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Decision 853: a task found by the search is scrolled to. The list: the add box, then each group under its label. */
class TaskRowsTest {
    private val rows = TaskRows(groups = listOf(listOf(1, 2), emptyList(), listOf(3)), noteLines = 2, done = listOf(8, 9))

    @Test
    fun `open tasks count the add box and the labels above them`() {
        assertEquals(2, rows.indexOf(1, doneShown = false)) // add box, "Today", task 1
        assertEquals(3, rows.indexOf(2, doneShown = false))
        assertEquals("an empty group has no label", 5, rows.indexOf(3, doneShown = false))
    }

    @Test
    fun `done tasks come after the lines from notes, once they are shown`() {
        assertEquals(10, rows.indexOf(8, doneShown = true)) // 6-8: "In your notes" and two lines, 9: "Done"
        assertEquals(8, rows.copy(noteLines = 0).indexOf(9, doneShown = true))
        assertNull(rows.indexOf(8, doneShown = false))
    }

    @Test
    fun `a task that is not in the list has no place`() = assertNull(rows.indexOf(77, doneShown = true))
}
