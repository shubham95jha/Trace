package app.trace.android.tasks

import app.trace.android.data.Task
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TasksWidgetTest {
    private val today = LocalDate.of(2026, 12, 23)
    private fun t(id: Long, day: String?) = Task(id = id, title = "task $id", dueDay = day, createdAt = 0, updatedAt = 0)

    @Test
    fun todayAndOverdue_upToSixRows_thenMore() {
        val open = (1L..8L).map { t(it, "2026-12-2${if (it % 2 == 0L) 2 else 3}") } + t(9, "2026-12-24") + t(10, null)
        val c = TasksWidget.content(open, today, appLockOn = false)
        assertEquals("Today · 8 open", c.header)
        assertEquals(6, c.rows.size)
        assertEquals(2, c.more)
        assertEquals(1L to "task 1", c.rows.first())
    }

    /** Decision 669: with the app lock on, a count only. */
    @Test
    fun lockOn_countOnly() {
        val c = TasksWidget.content(listOf(t(1, "2026-12-23"), t(2, "2026-12-20")), today, appLockOn = true)
        assertEquals("2 tasks today", c.header)
        assertTrue(c.rows.isEmpty() && c.locked)
        assertEquals("No tasks today", TasksWidget.content(emptyList(), today, appLockOn = true).header)
        assertEquals("Today · nothing open", TasksWidget.content(listOf(t(3, null)), today, appLockOn = false).header)
    }

    /** Decision 725: the midnight redraw is booked for 00:01 the next day, in local time. */
    @Test
    fun midnightRedraw_oneMinuteAfterNextMidnight() {
        val kolkata = java.time.ZoneId.of("Asia/Kolkata")
        val at = java.time.ZonedDateTime.of(2026, 12, 23, 22, 30, 0, 0, kolkata)
        assertEquals(java.time.ZonedDateTime.of(2026, 12, 24, 0, 1, 0, 0, kolkata).toInstant().toEpochMilli(), TasksWidget.nextRedrawAt(at))
        // Just after midnight: the next one, not the one that just passed.
        val early = java.time.ZonedDateTime.of(2026, 12, 24, 0, 1, 30, 0, kolkata)
        assertEquals(java.time.ZonedDateTime.of(2026, 12, 25, 0, 1, 0, 0, kolkata).toInstant().toEpochMilli(), TasksWidget.nextRedrawAt(early))
        // A clock change at midnight (Santiago, 2026-09-06 00:00 → 01:00): still the start of that day + 1 min.
        val santiago = java.time.ZoneId.of("America/Santiago")
        val before = java.time.ZonedDateTime.of(2026, 9, 5, 20, 0, 0, 0, santiago)
        assertTrue(TasksWidget.nextRedrawAt(before) > before.toInstant().toEpochMilli())
    }
}
