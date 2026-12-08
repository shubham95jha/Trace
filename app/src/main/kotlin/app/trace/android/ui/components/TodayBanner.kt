package app.trace.android.ui.components

import app.trace.android.data.Note
import app.trace.android.data.searchableText
import app.trace.android.ui.rowText
import java.time.Instant
import java.time.ZonedDateTime

/**
 * The "Today" banner at the top of the list (decision 275): "Today: 3 older notes related to “Car
 * repair”". [latest] is your newest note from today, [related] the older notes closest to it in
 * meaning, best first.
 */
data class TodayBanner(val latest: Note, val related: List<Note>) {
    /** The banner's words. */
    val text: String
        get() {
            val count = if (related.size == 1) "1 older note" else "${related.size} older notes"
            return "Today: $count related to “${shortTitle(rowText(latest).title)}”"
        }
}

/** At most this many related notes in the banner. */
internal const val TODAY_MAX_RELATED = 3

/**
 * A note shorter than this (in characters) gets no banner: its meaning vector says little ("ok", "milk"),
 * and very short notes match far too much (decision 136).
 */
internal const val TODAY_MIN_CHARS = 20

/** Titles longer than this are cut in the banner, so it stays one or two lines. */
private const val BANNER_TITLE_MAX = 40

private fun shortTitle(title: String): String =
    if (title.length <= BANNER_TITLE_MAX) title.removeSuffix("…")
    else title.take(BANNER_TITLE_MAX).substringBeforeLast(' ').trimEnd(',', '.', ';', ':') + "…"

/**
 * Works out the banner, or null when there's nothing to say. Plain inputs, so a JVM test can check it
 * (TodayBannerTest); NotesViewModel passes the real notes and the meaning index.
 *
 * - [notes]: every note, newest first.
 * - [similarTo]: the ids of notes close in meaning to a note id, best first (the note itself may be
 *   among them; it's left out here). Returns nothing when the note isn't indexed yet.
 *
 * The note used is the newest one that has text (not still waiting for its transcript), only if it was
 * written today; related notes must be from before today, so the banner always points at something
 * you might have forgotten, not at what you wrote this morning.
 */
fun todayBanner(notes: List<Note>, now: ZonedDateTime, similarTo: (Long) -> List<Long>): TodayBanner? {
    val latest = notes.firstOrNull { !it.transcriptPending } ?: return null
    val today = now.toLocalDate()
    if (dayOf(latest, now) != today) return null
    if (latest.searchableText.trim().length < TODAY_MIN_CHARS) return null
    val byId = notes.associateBy { it.id }
    val related = similarTo(latest.id)
        .asSequence()
        .filter { it != latest.id }
        .distinct()
        .mapNotNull { byId[it] }
        .filter { dayOf(it, now).isBefore(today) }
        .take(TODAY_MAX_RELATED)
        .toList()
    return if (related.isEmpty()) null else TodayBanner(latest, related)
}

private fun dayOf(note: Note, now: ZonedDateTime) = Instant.ofEpochMilli(note.createdAt).atZone(now.zone).toLocalDate()
