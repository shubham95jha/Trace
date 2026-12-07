package app.trace.android.ui.detail

import app.trace.android.data.Note
import app.trace.android.data.NoteType
import app.trace.android.ui.conversationName
import app.trace.android.voice.formatDuration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * The words at the top of a note's screen and in its "Related" rows (UI refresh, decisions 280-283):
 * a title, one meta line ("Voice note · 0:42 · 5 Dec 2026, 10:15 am") and the #tags typed in the text.
 *
 * Plain functions on plain values, so JVM tests check them (DetailTextTest). Dates come in as a
 * function, because the real one depends on the phone's language and time zone.
 */
object DetailText {

    /** A first line longer than this isn't a title: the note is one long paragraph. */
    const val TITLE_MAX_CHARS = 80

    /** How much of the text a title made from a preview keeps (cut at a space, then "…"). */
    const val PREVIEW_CHARS = 60

    /**
     * Where a note's title is in its text, and where the rest (the body under the title) starts.
     *
     * [isPreview] = the title is only a shortened copy of the start (a voice transcript, one long
     * paragraph): the body is then the whole text, so nothing is hidden.
     * [titleStart]/[bodyStart] are positions in the note's text, so a tap on the title or body can be
     * turned into a cursor position for editing.
     */
    data class TitleSplit(val title: String, val titleStart: Int, val isPreview: Boolean, val bodyStart: Int) {
        fun body(text: String): String = if (bodyStart >= text.length) "" else text.substring(bodyStart)
    }

    /**
     * A text note's title is its first line (as in Keep or Apple Notes), and the body is the lines after it.
     * Blank lines at the top are skipped. A first line over [TITLE_MAX_CHARS] gives a preview title instead.
     */
    fun splitTitle(text: String): TitleSplit {
        val start = text.indexOfFirst { !it.isWhitespace() }
        if (start < 0) return TitleSplit("", 0, isPreview = false, bodyStart = text.length)
        val lineEnd = text.indexOf('\n', start).let { if (it < 0) text.length else it }
        val line = text.substring(start, lineEnd).trimEnd()
        if (line.length > TITLE_MAX_CHARS) return TitleSplit(preview(line), start, isPreview = true, bodyStart = 0)
        // The body starts at the next line with something on it (blank lines between are skipped).
        var bodyStart = lineEnd
        while (bodyStart < text.length && text[bodyStart].isWhitespace()) bodyStart++
        return TitleSplit(line, start, isPreview = false, bodyStart = bodyStart)
    }

    /** The start of [text] in at most [max] characters, cut at a space where possible, with "…" if cut. */
    fun preview(text: String, max: Int = PREVIEW_CHARS): String {
        val flat = text.trim().replace(Regex("\\s+"), " ")
        if (flat.length <= max) return flat
        val cut = flat.lastIndexOf(' ', max).takeIf { it >= max / 2 } ?: max
        return flat.substring(0, cut).trimEnd(' ', ',', ';', ':', '-') + "…"
    }

    /**
     * The big title at the top of the screen and in "Related" rows.
     * - Text note: its first line (or a preview of a long first line).
     * - Voice note: the start of the transcript; "Voice note" while the transcript isn't there.
     * - Screenshot: "Screenshot from Chrome" (the first line of text read from an image is usually the
     *   status bar's clock, so it makes a poor title).
     * - Conversation: "Conversation" or "English meeting", as in the list.
     */
    fun title(note: Note): String = when (note.type) {
        NoteType.CONVERSATION -> conversationName(note)
        NoteType.SCREENSHOT -> note.sourceApp?.let { "Screenshot from $it" } ?: "Screenshot"
        NoteType.VOICE ->
            if (note.transcriptPending || note.text.isBlank()) "Voice note" else preview(note.text)
        NoteType.TEXT -> splitTitle(note.text).title.ifEmpty { "Empty note" }
    }

    /** What kind of note, in the meta line: "Text note", "Voice note", "Screenshot", "Conversation". */
    fun kindName(note: Note): String = when (note.type) {
        NoteType.TEXT -> "Text note"
        NoteType.VOICE -> "Voice note"
        NoteType.SCREENSHOT -> "Screenshot"
        NoteType.CONVERSATION -> conversationName(note)
    }

    /**
     * The line under a note's title: kind · length · date · edited.
     * "Voice note · 0:42 · 5 Dec 2026, 10:15 am · edited 6 Dec 2026, 9:02 am"
     * "Screenshot · Chrome · 5 Dec 2026, 10:15 am"
     */
    fun meta(note: Note, date: (Long) -> String): String = buildList {
        add(kindName(note))
        if (note.type == NoteType.VOICE || note.type == NoteType.CONVERSATION) add(formatDuration(note.audioDurationMs ?: 0))
        if (note.type == NoteType.SCREENSHOT) note.sourceApp?.let(::add)
        add(date(note.createdAt))
        note.editedAt?.let { add("edited ${date(it)}") }
    }.joinToString(" · ")

    /**
     * A conversation's line under its title: date · length · speakers (the title already says what it is).
     * "5 Dec 2026, 10:15 am · 42:13 · Me and 2 others"
     */
    fun conversationMeta(note: Note, speakers: String, date: (Long) -> String): String =
        listOf(date(note.createdAt), formatDuration(note.audioDurationMs ?: 0), speakers)
            .filter { it.isNotBlank() }
            .joinToString(" · ")

    /** The short line in a "Related" row: "Voice · 0:42 · 5 Dec 2026". */
    fun relatedMeta(note: Note, date: (Long) -> String): String = buildList {
        add(
            when (note.type) {
                NoteType.TEXT -> "Note"
                NoteType.VOICE -> "Voice"
                NoteType.SCREENSHOT -> "Screenshot"
                NoteType.CONVERSATION -> conversationName(note)
            },
        )
        if (note.type == NoteType.VOICE || note.type == NoteType.CONVERSATION) add(formatDuration(note.audioDurationMs ?: 0))
        add(date(note.createdAt))
    }.joinToString(" · ")

    // A tag: "#" then letters (any script, with Devanagari's vowel signs), digits, "_" or "-".
    // Not right after a letter, digit, "#", "&" or "/", so "C#", "page#top", "&#39;" and "##" aren't tags.
    private val hashtag = Regex("(?<![\\p{L}\\p{M}\\p{N}_#&/])#([\\p{L}\\p{M}\\p{N}_-]+)")

    /** The most chips shown; more would push the note itself down the screen. */
    const val MAX_TAGS = 8

    /**
     * The #tags typed in a note, in order, each once (case ignored), without the "#".
     * A tag needs at least one letter: "#230" (a decision number) or "#1" isn't one.
     * Trailing "-" and "_" are dropped ("#idea-" → "idea").
     */
    fun hashtags(text: String): List<String> {
        val seen = HashSet<String>()
        return hashtag.findAll(text)
            .map { it.groupValues[1].trimEnd('-', '_') }
            .filter { tag -> tag.any { it.isLetter() } }
            .filter { seen.add(it.lowercase()) }
            .take(MAX_TAGS)
            .toList()
    }
}

// The date alone, in the phone's language and region style, e.g. "5 Dec 2026" (for "Related" rows).
private val shortDateFormatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)

/** A stored timestamp as a date only, in the phone's time zone: "5 Dec 2026". */
fun formatShortDate(epochMillis: Long): String =
    Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()).format(shortDateFormatter)
