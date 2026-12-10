package app.trace.android.search

import app.trace.android.data.Note
import app.trace.android.data.NoteType
import app.trace.android.data.hasAttachedImage
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/** The kinds a search can be limited to (decision 460). Several can be on at once: a note of any of them matches. */
enum class KindFilter(val label: String) {
    TEXT("Notes"),
    VOICE("Voice"),
    CONVERSATION("Conversations"),
    SCREENSHOT("Screenshots"),

    /** A text note with an image attached (decision 370). Screenshots have their own chip. */
    IMAGE("With image"),
}

enum class DateFilter(val label: String) { TODAY("Today"), WEEK("This week"), MONTH("This month"), RANGE("Pick dates") }

enum class LanguageFilter(val label: String) { HINDI("Hindi"), ENGLISH("English") }

/**
 * The filters under the search box (decisions 460-463). Pure Kotlin, so SearchFilterTest checks every rule.
 *
 * Search runs in memory, not in SQL: the notes list already holds every note (one shared database query,
 * decision 322) and the keyword matcher scans it (decision 150). So a filter is a plain check per note,
 * [matches], applied to the list **before** the keyword match and to the meaning hits **before** RRF
 * (HybridSearch), so both tiers ("exact" and "Related") only ever hold notes that pass. One pass over a few
 * thousand notes is well under a millisecond, far below the search's own pause.
 *
 * People pages (later): add `val person: Long? = null` here, one line in [matches] (the note's speakers or
 * tags contain that person), and a chip in SearchFilterChips. Nothing else changes.
 */
data class SearchFilter(
    val kinds: Set<KindFilter> = emptySet(),
    val date: DateFilter? = null,
    /** Only for [DateFilter.RANGE]: both days included. */
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    val language: LanguageFilter? = null,
) {
    val active: Boolean get() = kinds.isNotEmpty() || date != null || language != null

    /** Whether [note] passes every filter that is on ([today] and [zone] decide what "this week" means). */
    fun matches(note: Note, today: LocalDate, zone: ZoneId): Boolean {
        if (kinds.isNotEmpty() && kinds.none { it.matches(note) }) return false
        if (date != null) {
            val day = Instant.ofEpochMilli(note.createdAt).atZone(zone).toLocalDate()
            val (first, last) = dayRange(today) ?: return true
            if (day.isBefore(first) || day.isAfter(last)) return false
        }
        if (language != null && languageOf(note) != language) return false
        return true
    }

    /** [matches] as a function, for HybridSearch and the list ("today" taken once per search). */
    fun check(today: LocalDate, zone: ZoneId): (Note) -> Boolean = { note -> matches(note, today, zone) }

    /** The first and last day the date filter allows; null when none is set (or a range isn't picked yet). */
    fun dayRange(today: LocalDate): Pair<LocalDate, LocalDate>? = when (date) {
        null -> null
        DateFilter.TODAY -> today to today
        // Weeks start on Monday, as in India and the rest of Trace's dates.
        DateFilter.WEEK -> today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) to today
        DateFilter.MONTH -> today.withDayOfMonth(1) to today
        DateFilter.RANGE -> if (from == null || to == null) null else minOf(from, to) to maxOf(from, to)
    }

    /** The date chip's words: "Date", "This week", or "3–10 Dec" for a picked range. */
    fun dateLabel(): String = when {
        date == null -> "Date"
        date == DateFilter.RANGE && from != null && to != null -> rangeLabel(minOf(from, to), maxOf(from, to))
        else -> date.label
    }

    private fun KindFilter.matches(note: Note): Boolean = when (this) {
        KindFilter.TEXT -> note.type == NoteType.TEXT
        KindFilter.VOICE -> note.type == NoteType.VOICE
        KindFilter.CONVERSATION -> note.type == NoteType.CONVERSATION
        KindFilter.SCREENSHOT -> note.type == NoteType.SCREENSHOT
        KindFilter.IMAGE -> note.hasAttachedImage
    }

    companion object {
        private val DAY_MONTH = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

        internal fun rangeLabel(first: LocalDate, last: LocalDate): String = when {
            first == last -> first.format(DAY_MONTH)
            first.month == last.month && first.year == last.year -> "${first.dayOfMonth}–${last.format(DAY_MONTH)}"
            else -> "${first.format(DAY_MONTH)} – ${last.format(DAY_MONTH)}"
        }

        /** Characters looked at to tell the script of a long note: its start says enough. */
        private const val SCRIPT_SAMPLE = 2_000

        /**
         * A note's language for the filter (decision 462). Conversations: their recording type ("en" = English
         * meeting; null or "hi" = Hindi conversation). Other notes have no language stored, so their letters
         * decide: mostly Devanagari = Hindi, otherwise English. Hinglish typed or spoken in Roman letters counts
         * as English here: no offline check tells it apart reliably.
         */
        fun languageOf(note: Note): LanguageFilter {
            if (note.type == NoteType.CONVERSATION) return if (note.language == "en") LanguageFilter.ENGLISH else LanguageFilter.HINDI
            var letters = 0
            var devanagari = 0
            val text = note.text
            for (i in 0 until minOf(text.length, SCRIPT_SAMPLE)) {
                val c = text[i]
                if (!c.isLetter()) continue
                letters++
                if (c in 'ऀ'..'ॿ') devanagari++
            }
            return if (letters > 0 && devanagari * 10 >= letters * 3) LanguageFilter.HINDI else LanguageFilter.ENGLISH
        }
    }
}
