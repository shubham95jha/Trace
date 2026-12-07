package app.trace.android.ui

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

// Date + time in the phone's language and region style, e.g. "4 Dec 2026, 10:15 am".
// A top-level `val` (outside any class) is created once, like a Java static field.
private val dateTimeFormatter = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)

/**
 * Turns a stored timestamp (milliseconds since 1970, UTC) into text for the
 * screen, in the phone's current time zone. Used by the editor and other screens.
 */
fun formatDateTime(epochMillis: Long): String =
    Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()).format(dateTimeFormatter)

/**
 * The short date on a list row's meta line (decision 273), measured against [now] (in the phone's time zone):
 * - today: just the time, "10:15 am";
 * - yesterday: "Yesterday";
 * - earlier this year: "4 Dec";
 * - an earlier year: "4 Dec 2025".
 * The full date and time stay on the note's own screen.
 *
 * [now] and [locale] are parameters so a JVM test can fix them; the screen passes the real ones.
 */
fun formatShortDate(epochMillis: Long, now: ZonedDateTime, locale: Locale = Locale.getDefault()): String {
    val time = Instant.ofEpochMilli(epochMillis).atZone(now.zone)
    val day = time.toLocalDate()
    val today = now.toLocalDate()
    return when {
        day == today -> time.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale))
        day == today.minusDays(1) -> "Yesterday"
        day.year == today.year -> time.format(DateTimeFormatter.ofPattern("d MMM", locale))
        else -> time.format(DateTimeFormatter.ofPattern("d MMM yyyy", locale))
    }
}
