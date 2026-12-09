package app.trace.android.ui.components

import app.trace.android.data.Note
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime

/**
 * "On this day" on the home screen (big idea #4, decision 385): your notes from exactly a week, a month and
 * a year ago. No model, no index: one pass over the notes already on screen.
 */
data class OnThisDayGroup(val label: String, val notes: List<Note>)

/** At most this many notes per day, newest first; a busy day doesn't push the list down. */
internal const val ON_THIS_DAY_MAX = 3

/**
 * The groups that have notes, in the order a week, a month, a year ago; empty when none (the card hides).
 * [notes]: every note (any order). Notes still waiting for their transcript are left out.
 */
fun onThisDay(notes: List<Note>, now: ZonedDateTime): List<OnThisDayGroup> {
    val today = now.toLocalDate()
    val days = listOf(
        "A week ago" to today.minusWeeks(1),
        "A month ago" to today.minusMonths(1),
        "A year ago" to today.minusYears(1),
    )
    val byDay: Map<LocalDate, List<Note>> = notes
        .filter { !it.transcriptPending }
        .groupBy { Instant.ofEpochMilli(it.createdAt).atZone(now.zone).toLocalDate() }
    return days.mapNotNull { (label, day) ->
        byDay[day]?.sortedByDescending { it.createdAt }?.take(ON_THIS_DAY_MAX)?.let { OnThisDayGroup(label, it) }
    }
}

/** "On this day: 2 notes from a week ago, 1 from a year ago". */
fun onThisDayText(groups: List<OnThisDayGroup>): String =
    "On this day: " + groups.mapIndexed { i, g ->
        val count = g.notes.size
        val what = if (i == 0) (if (count == 1) "1 note" else "$count notes") else "$count"
        "$what from ${g.label.lowercase()}"
    }.joinToString(", ")
