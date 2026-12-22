package app.trace.android.timeline

import app.trace.android.data.Task
import org.junit.Assert.assertEquals
import org.junit.Test

/** Decision 671: task rows in the timeline. */
class TimelineTasksTest {
    @Test
    fun doneAddedAndRang() {
        val standalone = Task(id = 1, title = "Pay rent", done = true, doneAt = 500, remindAt = 300, createdAt = 100, updatedAt = 500)
        val fromNote = Task(id = 2, title = "milk", noteId = 9, noteCreatedAt = 50, lineText = "milk", remindAt = 2_000, createdAt = 200, updatedAt = 200)
        val rows = TimelineRows.tasks(listOf(standalone, fromNote), 0L..1_000L, now = 1_000)
        assertEquals(listOf("k:1:done" to "Task done", "k:1:new" to "Task added", "k:1:rem" to "Task reminder"), rows.map { it.key to it.detail })
        assertEquals(TimelineKind.TASK, rows.first().kind)
    }
}
