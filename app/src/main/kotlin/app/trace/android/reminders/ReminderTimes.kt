package app.trace.android.reminders

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * The quick choices under "Remind me" (decision 313). "Pick a time" is separate: it opens Android's date and clock
 * dialogs. What each is called depends on the time now (decisions 327, 329): ReminderTimes.title.
 */
enum class ReminderChoice {
    LATER_TODAY,
    EVENING,
    MORNING,
}

/**
 * When each choice rings, and how a reminder's time is written on its chip. Pure Kotlin with "now" passed in,
 * so ReminderTimesTest can check every rule on the PC (decision 313).
 */
object ReminderTimes {
    val EVENING: LocalTime = LocalTime.of(19, 0)
    val MORNING: LocalTime = LocalTime.of(9, 0)

    fun at(choice: ReminderChoice, now: LocalDateTime): LocalDateTime {
        val today = now.toLocalDate()
        val time = now.toLocalTime()
        return when (choice) {
            // To the minute: "4:15 pm" on the chip, not "4:15:37".
            ReminderChoice.LATER_TODAY -> now.plusHours(3).truncatedTo(ChronoUnit.MINUTES)
            // After 7 pm, this evening has gone: tomorrow's.
            ReminderChoice.EVENING -> if (time.isBefore(EVENING)) today.atTime(EVENING) else today.plusDays(1).atTime(EVENING)
            // Before 9 am (after midnight too) it's this morning, today's date; from 9 am on, tomorrow's (decision 327).
            ReminderChoice.MORNING -> if (time.isBefore(MORNING)) today.atTime(MORNING) else today.plusDays(1).atTime(MORNING)
        }
    }

    /**
     * What a choice is called right now, so its name always agrees with the time shown under it
     * (decisions 327, 329). At 00:20 the morning choice is "This morning (9 am)", above "Today 9:00 am".
     */
    fun title(choice: ReminderChoice, now: LocalDateTime): String {
        val today = at(choice, now).toLocalDate() == now.toLocalDate()
        return when (choice) {
            ReminderChoice.LATER_TODAY -> if (today) "Later today (in 3 hours)" else "Later (in 3 hours)"
            ReminderChoice.EVENING -> if (today) "This evening (7 pm)" else "Tomorrow evening (7 pm)"
            ReminderChoice.MORNING -> if (today) "This morning (9 am)" else "Tomorrow morning (9 am)"
        }
    }

    /** A time picked by hand, or null when it isn't in the future (the screen then says so). */
    fun picked(date: LocalDate, time: LocalTime, now: LocalDateTime): LocalDateTime? =
        date.atTime(time).truncatedTo(ChronoUnit.MINUTES).takeIf { it.isAfter(now) }

    /**
     * "Today 7:00 pm", "Tomorrow 9:00 am", "Wed 10 Dec, 9:00 am", or "10 Jan 2027, 9:00 am" in another year.
     * English words, like the rest of Trace; the time always as "9:00 am".
     */
    fun label(due: LocalDateTime, now: LocalDateTime): String {
        val day = due.toLocalDate()
        val today = now.toLocalDate()
        val time = due.format(TIME).lowercase(Locale.ENGLISH)
        return when {
            day == today -> "Today $time"
            day == today.plusDays(1) -> "Tomorrow $time"
            day.year == today.year -> "${due.format(DAY)}, $time"
            else -> "${due.format(DAY_YEAR)}, $time"
        }
    }

    private val TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
    private val DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
    private val DAY_YEAR = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
}
