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
        assertEquals(at(19), ReminderTimes.at(ReminderChoice.THIS_EVENING, at(8)))
        assertEquals(at(19), ReminderTimes.at(ReminderChoice.THIS_EVENING, at(18, 59)))
        assertEquals(tomorrow(19), ReminderTimes.at(ReminderChoice.THIS_EVENING, at(19)))
        assertEquals(tomorrow(19), ReminderTimes.at(ReminderChoice.THIS_EVENING, at(21, 30)))
    }

    @Test
    fun tomorrowMorning_isNineAmTomorrow_butTodayBeforeFourAm() {
        assertEquals(tomorrow(9), ReminderTimes.at(ReminderChoice.TOMORROW_MORNING, at(10)))
        assertEquals(tomorrow(9), ReminderTimes.at(ReminderChoice.TOMORROW_MORNING, at(23, 50)))
        assertEquals(tomorrow(9), ReminderTimes.at(ReminderChoice.TOMORROW_MORNING, at(4)))
        // 1 am, not slept yet: "tomorrow morning" is the morning coming in 8 hours.
        assertEquals(at(9), ReminderTimes.at(ReminderChoice.TOMORROW_MORNING, at(1)))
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
