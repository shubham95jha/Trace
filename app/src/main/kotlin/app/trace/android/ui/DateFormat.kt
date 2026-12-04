package app.trace.android.ui

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

// Date + time in the phone's language and region style, e.g. "4 Dec 2026, 10:15 am".
// A top-level `val` (outside any class) is created once, like a Java static field.
private val dateTimeFormatter = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)

/**
 * Turns a stored timestamp (milliseconds since 1970, UTC) into text for the
 * screen, in the phone's current time zone. Used by the list and the editor.
 */
fun formatDateTime(epochMillis: Long): String =
    Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()).format(dateTimeFormatter)
