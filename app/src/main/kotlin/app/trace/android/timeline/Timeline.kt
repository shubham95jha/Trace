package app.trace.android.timeline

import app.trace.android.data.NoteType
import app.trace.android.search.DateFilter
import app.trace.android.search.SearchFilter
import app.trace.android.ui.OpenAt
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What a timeline row is (decision 600). The type filter has one chip per kind. */
enum class TimelineKind(val label: String) {
    NOTE("Notes"),
    VOICE("Voice"),
    CONVERSATION("Conversations"),
    SCREENSHOT("Screenshots"),
    REMINDER("Reminders"),
    /** Tasks done, standalone tasks added, task reminders that rang (decision 671). */
    TASK("Tasks"),
    TICK("Ticked"),
    CORRECTIONS("Corrections"),
    ;

    /** The note type a note row of this kind has; null for the kinds that aren't notes themselves. */
    val noteType: NoteType?
        get() = when (this) {
            NOTE -> NoteType.TEXT
            VOICE -> NoteType.VOICE
            CONVERSATION -> NoteType.CONVERSATION
            SCREENSHOT -> NoteType.SCREENSHOT
            else -> null
        }

    companion object {
        fun of(type: NoteType): TimelineKind = when (type) {
            NoteType.TEXT -> NOTE
            NoteType.VOICE -> VOICE
            NoteType.CONVERSATION -> CONVERSATION
            NoteType.SCREENSHOT -> SCREENSHOT
        }
    }
}

/**
 * One row (decision 601): only what is stored, nothing written by a model. [at] places it (newest first);
 * [key] makes the order total when two rows share a time ("n:…" notes, "r:…" reminders, "t:…" ticks,
 * "c:…" corrections). A tap opens note [noteId], whose type is [noteType].
 */
data class TimelineItem(
    val key: String,
    val at: Long,
    val kind: TimelineKind,
    val noteId: Long,
    val noteType: NoteType,
    val title: String,
    val detail: String? = null,
    /** Which part of the note this row is about (decision 851); null = the note as a whole. */
    val openAt: OpenAt? = null,
    /** The task of a task row. */
    val taskId: Long? = null,
)

/** Newest first; on the same millisecond, the larger key first. The order pages are cut and merged in. */
val TIMELINE_ORDER: Comparator<TimelineItem> = compareByDescending<TimelineItem> { it.at }.thenByDescending { it.key }

/** The note row key: ids padded so that, at one time, a newer id sorts first as in the SQL (createdAt, id). */
fun noteKey(id: Long): String = "n:" + id.toString().padStart(19, '0')

/**
 * The filters (decision 602): kinds, one person, and a date range using search's date choices (decision 460):
 * Today, This week, This month, Pick dates. Pure Kotlin: TimelineTest.
 */
data class TimelineFilter(
    val kinds: Set<TimelineKind> = emptySet(),
    val personId: Long? = null,
    val personName: String? = null,
    val date: DateFilter? = null,
    val from: LocalDate? = null,
    val to: LocalDate? = null,
) {
    val active: Boolean get() = kinds.isNotEmpty() || personId != null || date != null

    fun allows(kind: TimelineKind): Boolean = kinds.isEmpty() || kind in kinds

    /** The note types to read from the notes table; empty when the filter shows no note rows. */
    fun noteTypes(): List<NoteType> = TimelineKind.entries.filter { allows(it) }.mapNotNull { it.noteType }

    /** The search filter's date rule, so "This week" means the same in both places. */
    private val searchDate: SearchFilter get() = SearchFilter(date = date, from = from, to = to)

    fun dateLabel(): String = searchDate.dateLabel()

    /**
     * [from ms, to ms) for the date filter, whole days in [zone]; with no date, from the beginning of time to the
     * far future (reminders not yet due are on the timeline too).
     */
    fun millis(today: LocalDate, zone: ZoneId): LongRange {
        val (first, last) = searchDate.dayRange(today) ?: return 0L until Long.MAX_VALUE
        return first.atStartOfDay(zone).toInstant().toEpochMilli() until last.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    }
}

/** Day headers and grouping (decision 601). Pure Kotlin: TimelineTest. */
object TimelineDays {

    private val SAME_YEAR = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
    private val OTHER_YEAR = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)
    private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

    /** "Today", "Yesterday", "Tomorrow", "Mon 21 Dec", or "Wed 3 Dec 2025" in another year. */
    fun label(day: LocalDate, today: LocalDate): String = when (day) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        today.plusDays(1) -> "Tomorrow"
        else -> day.format(if (day.year == today.year) SAME_YEAR else OTHER_YEAR)
    }

    fun time(at: Long, zone: ZoneId): String = Instant.ofEpochMilli(at).atZone(zone).format(TIME)

    fun dayOf(at: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()

    /** [items] (already in [TIMELINE_ORDER]) cut into days, newest day first. */
    fun group(items: List<TimelineItem>, zone: ZoneId): List<Pair<LocalDate, List<TimelineItem>>> {
        val out = ArrayList<Pair<LocalDate, MutableList<TimelineItem>>>()
        for (item in items) {
            val day = dayOf(item.at, zone)
            if (out.lastOrNull()?.first == day) out.last().second += item else out += day to mutableListOf(item)
        }
        return out
    }
}

/**
 * Paging (decision 605). Notes can be thousands, so they come from the database a page at a time, newest first
 * (the createdAt index). Reminders, ticks and corrections are few, so they are read once per filter and merged in
 * memory. A page is: the next notes page, plus every other row that sorts before the last note of that page. When
 * the notes run out, all remaining rows. Rows never repeat or go missing across pages.
 */
object TimelinePages {

    /** Where the next page starts: after this row (exclusive). Null = from the top. */
    data class Cursor(val at: Long, val key: String)

    /** [next]: where the following page starts (always after a note); null when everything is shown. */
    data class Page(val items: List<TimelineItem>, val next: Cursor?)

    /**
     * [notes]: the notes page read after [after] (newest first); [notesDone]: it was the last one (fewer than asked
     * for). [extras]: every reminder, tick and correction row for the filter, in any order.
     */
    fun page(notes: List<TimelineItem>, notesDone: Boolean, extras: List<TimelineItem>, after: Cursor?): Page {
        fun afterCursor(i: TimelineItem) = after == null || i.at < after.at || (i.at == after.at && i.key < after.key)
        val boundary = notes.lastOrNull()?.takeIf { !notesDone }
        val extra = extras.filter { i -> afterCursor(i) && (boundary == null || TIMELINE_ORDER.compare(i, boundary) <= 0) }
        val items = (notes + extra).sortedWith(TIMELINE_ORDER)
        return Page(items, boundary?.let { Cursor(it.at, it.key) })
    }

    /**
     * The rows shown once a page is there. The [first] page replaces what's shown, also when it comes after a reload that
     * failed: added below the old rows, the same rows would be there twice, which closes the app.
     */
    fun shown(before: List<TimelineItem>, page: List<TimelineItem>, first: Boolean): List<TimelineItem> = if (first) page else before + page

    /** The note id of a cursor (it always sits on a note row), for the next SQL page. */
    fun noteIdOf(cursor: Cursor): Long = cursor.key.removePrefix("n:").toLong()
}

/** Row words from stored text (decision 601). Pure Kotlin: TimelineTest. */
object TimelineText {

    private const val MAX = 80

    /** The first line with words: a Markdown heading's "#" and a box's "[ ]" taken off; transcript times too. */
    fun firstLine(text: String?): String? = text?.lineSequence()
        ?.map { it.trim() }
        ?.map { it.replace(Regex("""^\[\d+:\d{2}(?::\d{2})?]\s*"""), "") }
        ?.map { it.replace(Regex("""^(?:[#>*\-•]+\s*|\[[ xX]]\s*)+"""), "").trim() }
        ?.firstOrNull { it.isNotEmpty() }
        ?.let { if (it.length > MAX) it.take(MAX).trimEnd() + "…" else it }

    /** A conversation's first summary sentence, else its first line. */
    fun conversationTitle(summaryHead: String?, textHead: String?): String? {
        val s = summaryHead?.trim()?.replace(Regex("""^[#*>\-\s]+"""), "")
        if (!s.isNullOrEmpty()) {
            val end = Regex("""[.!?](\s|$)""").find(s)?.range?.first
            val sentence = if (end != null) s.substring(0, end + 1) else s.lineSequence().first()
            return if (sentence.length > MAX) sentence.take(MAX).trimEnd() + "…" else sentence
        }
        return firstLine(textHead)
    }

    /** "1:05" or "1:02:03". */
    fun duration(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(Locale.ENGLISH, s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(Locale.ENGLISH, s / 60, s % 60)
    }

    /** The row title of a note: its own title (decision 620), else from its words, else what it is. */
    fun noteTitle(type: NoteType, textHead: String?, summaryHead: String?, pending: Boolean, title: String? = null): String =
        title?.trim()?.takeIf { it.isNotEmpty() } ?: when (type) {
        NoteType.CONVERSATION -> conversationTitle(summaryHead, textHead) ?: if (pending) "Conversation (transcribing…)" else "Conversation"
        NoteType.VOICE -> firstLine(textHead) ?: if (pending) "Voice note (transcribing…)" else "Voice note"
        NoteType.SCREENSHOT -> firstLine(textHead) ?: "Screenshot"
        NoteType.TEXT -> firstLine(textHead) ?: "(empty note)"
    }
}
