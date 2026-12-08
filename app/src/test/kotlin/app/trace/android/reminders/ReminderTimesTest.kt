package app.trace.android.reminders

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReminderTimesTest {
    private fun at(h: Int, m: Int = 0, s: Int = 0) = LocalDateTime.of(2026, 12, 8, h, m, s)
    private fun tomorrow(h: Int, m: Int = 0) = LocalDateTime.of(2026, 12, 9, h, m)

    @Test
    fun laterToday_isThreeHoursLater_toTheMinute() {
        assertEquals(at(16, 15), ReminderTimes.at(ReminderChoice.LATER_TODAY, at(13, 15, 42)))
        // Late at night, three hours later is after midnight: the chip then says "Tomorrow".
        assertEquals(tomorrow(1, 30), ReminderTimes.at(ReminderChoice.LATER_TODAY, at(22, 30)))
    }

    @Test
    fun thisEvening_isSevenPm_orTomorrowsOnceSevenHasPassed() {
        assertEquals(at(19), ReminderTimes.at(ReminderChoice.EVENING, at(8)))
        assertEquals(at(19), ReminderTimes.at(ReminderChoice.EVENING, at(18, 59)))
        assertEquals(tomorrow(19), ReminderTimes.at(ReminderChoice.EVENING, at(19)))
        assertEquals(tomorrow(19), ReminderTimes.at(ReminderChoice.EVENING, at(21, 30)))
    }

    @Test
    fun morning_isNineAmToday_untilNine_thenTomorrows() {
        assertEquals(tomorrow(9), ReminderTimes.at(ReminderChoice.MORNING, at(10)))
        assertEquals(tomorrow(9), ReminderTimes.at(ReminderChoice.MORNING, at(23, 50)))
        // After midnight and before 9 am: the morning that's coming, today's date (decision 327).
        assertEquals(at(9), ReminderTimes.at(ReminderChoice.MORNING, at(1)))
        assertEquals(at(9), ReminderTimes.at(ReminderChoice.MORNING, at(4)))
    }

    /** QA at 00:20 saw "Tomorrow morning (9 am)" above "Today 9:00 am" (decision 327): name and time now agree. */
    @Test
    fun morningChoice_nameAndTimeAgree_aroundTheClock() {
        fun shown(h: Int, m: Int): Pair<String, String> {
            val now = at(h, m)
            return ReminderTimes.title(ReminderChoice.MORNING, now) to ReminderTimes.label(ReminderTimes.at(ReminderChoice.MORNING, now), now)
        }
        assertEquals("This morning (9 am)" to "Today 9:00 am", shown(0, 20))
        assertEquals("This morning (9 am)" to "Today 9:00 am", shown(8, 59))
        assertEquals("Tomorrow morning (9 am)" to "Tomorrow 9:00 am", shown(9, 0))
        assertEquals("Tomorrow morning (9 am)" to "Tomorrow 9:00 am", shown(23, 0))
        assertEquals(at(9), ReminderTimes.at(ReminderChoice.MORNING, at(0, 20)))
        assertEquals(at(9), ReminderTimes.at(ReminderChoice.MORNING, at(8, 59)))
        assertEquals(tomorrow(9), ReminderTimes.at(ReminderChoice.MORNING, at(9, 0)))
        assertEquals(tomorrow(9), ReminderTimes.at(ReminderChoice.MORNING, at(23, 0)))
    }

    /** The same for the other two (decision 329): a choice never says "today" for a time that's tomorrow. */
    @Test
    fun eveningAndLater_namesFollowTheDay() {
        assertEquals("This evening (7 pm)", ReminderTimes.title(ReminderChoice.EVENING, at(18, 59)))
        assertEquals("Tomorrow evening (7 pm)", ReminderTimes.title(ReminderChoice.EVENING, at(19)))
        // After midnight, 7 pm is still to come today.
        assertEquals("This evening (7 pm)", ReminderTimes.title(ReminderChoice.EVENING, at(0, 20)))
        assertEquals("Later today (in 3 hours)", ReminderTimes.title(ReminderChoice.LATER_TODAY, at(20, 59)))
        assertEquals("Later (in 3 hours)", ReminderTimes.title(ReminderChoice.LATER_TODAY, at(21, 0)))
        assertEquals("Later (in 3 hours)", ReminderTimes.title(ReminderChoice.LATER_TODAY, at(23, 0)))
    }

    @Test
    fun pickedTime_mustBeInTheFuture() {
        val now = at(12, 0, 30)
        assertNull(ReminderTimes.picked(LocalDate.of(2026, 12, 8), LocalTime.of(11, 0), now))
        assertNull(ReminderTimes.picked(LocalDate.of(2026, 12, 8), LocalTime.of(12, 0), now))
        assertEquals(at(12, 1), ReminderTimes.picked(LocalDate.of(2026, 12, 8), LocalTime.of(12, 1), now))
        assertEquals(LocalDateTime.of(2027, 1, 2, 8, 5), ReminderTimes.picked(LocalDate.of(2027, 1, 2), LocalTime.of(8, 5), now))
    }

    @Test
    fun labels() {
        val now = at(10)
        assertEquals("Today 7:00 pm", ReminderTimes.label(at(19), now))
        assertEquals("Tomorrow 9:00 am", ReminderTimes.label(tomorrow(9), now))
        assertEquals("Thu 10 Dec, 12:30 pm", ReminderTimes.label(LocalDateTime.of(2026, 12, 10, 12, 30), now))
        assertEquals("2 Jan 2027, 8:05 am", ReminderTimes.label(LocalDateTime.of(2027, 1, 2, 8, 5), now))
    }
}
