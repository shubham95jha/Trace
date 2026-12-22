package app.trace.android.ui.detail

import app.trace.android.data.Note
import app.trace.android.data.NoteTitle
import app.trace.android.data.NoteType
import app.trace.android.data.ownTitle
import app.trace.android.ui.conversationName
import app.trace.android.ui.conversationTitle
import app.trace.android.ui.kindName
import app.trace.android.voice.formatDuration

/**
 * The words at the top of a note's screen and in its "Related" rows (UI refresh, decisions 280-283):
 * a title and one meta line ("Voice note · 0:42 · 5 Dec 2026, 10:15 am"). The #tags come from the
 * notes list's rule, `hashtags` in ui/NoteLabels.kt (decision 303).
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
     * - Any note with a title of your own (decision 620): that title.
     * - Text note: its first line (or a preview of a long first line).
     * - Voice note: the start of the transcript; "Voice note" while the transcript isn't there.
     * - Screenshot: "Screenshot from Chrome" (the first line of text read from an image is usually the
     *   status bar's clock, so it makes a poor title).
     * - Conversation: the same title as its row in the notes list (decision 304).
     */
    fun title(note: Note): String = note.ownTitle ?: when (note.type) {
        NoteType.CONVERSATION -> conversationTitle(note)
        // Gemma's title when there is one (decision 376); the app it came from shows in the meta line anyway.
        NoteType.SCREENSHOT -> screenshotTitle(note) ?: note.sourceApp?.let { "Screenshot from $it" } ?: "Screenshot"
        NoteType.VOICE ->
            if (note.transcriptPending || note.text.isBlank()) "Voice note" else preview(note.text)
        NoteType.TEXT -> splitTitle(note.text).title.ifEmpty { if (note.imageFile != null) "Image note" else "Empty note" }
    }

    /**
     * What kind of note, in the meta line under a note's title: "Text note", "Voice note", "Screenshot",
     * "Conversation". Longer than the list's `kindName` ("Note", "Voice"): here there's room.
     */
    private fun fullKindName(note: Note): String = when (note.type) {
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
        add(fullKindName(note))
        if (note.type == NoteType.VOICE || note.type == NoteType.CONVERSATION) add(formatDuration(note.audioDurationMs ?: 0))
        if (note.type == NoteType.SCREENSHOT) note.sourceApp?.let(::add)
        add(date(note.createdAt))
        note.editedAt?.let { add("edited ${date(it)}") }
    }.joinToString(" · ")

    /**
     * A conversation's line under its title: kind · date · length · speakers. The kind comes first because
     * the title is now the summary's first sentence, which doesn't say what it is (decision 304).
     * "Conversation · 5 Dec 2026, 10:15 am · 42:13 · Me and 2 others"
     */
    fun conversationMeta(note: Note, speakers: String, date: (Long) -> String): String =
        listOf(conversationName(note), date(note.createdAt), formatDuration(note.audioDurationMs ?: 0), speakers)
            .filter { it.isNotBlank() }
            .joinToString(" · ")

    /** The short line in a "Related" row, with the list's short kind names: "Voice · 0:42 · 5 Dec". */
    fun relatedMeta(note: Note, date: (Long) -> String): String = buildList {
        add(kindName(note))
        if (note.type == NoteType.VOICE || note.type == NoteType.CONVERSATION) add(formatDuration(note.audioDurationMs ?: 0))
        add(date(note.createdAt))
    }.joinToString(" · ")

    /** The most #tag chips shown under a note's title; more would push the note itself down the screen. */
    const val MAX_TAGS = 8

    /**
     * A screenshot's AI title (decision 376): the first line of its summary; null when there's none, or when
     * the note has a title field of its own (decision 622: yours wins; "" = you cleared Gemma's).
     */
    fun screenshotTitle(note: Note): String? =
        note.summary?.lineSequence()?.firstOrNull()?.trim()
            ?.takeIf { note.type == NoteType.SCREENSHOT && note.title == null && it.isNotEmpty() }

    /**
     * What the editor's Title line starts with (decision 622): your title, or on a screenshot Gemma's, so
     * you can change it; else empty (the "Title" hint shows).
     */
    fun editableTitle(note: Note): String = note.ownTitle ?: screenshotTitle(note).orEmpty()

    /**
     * The title to save from the editor's Title line [field] (decisions 620, 622). [touched] = you typed in
     * it; if not, the note keeps the title it has (Gemma may write one while the note is open).
     * - Left as Gemma's title: null, so Gemma's stays Gemma's (a new one after you edit the text).
     * - Gemma's title cleared: "" = no title, and Gemma's isn't shown either.
     * - Anything else: the typed title, one line, trimmed; empty = no title.
     */
    fun titleToSave(note: Note, field: String, touched: Boolean = true): String? {
        if (!touched) return note.title
        val typed = NoteTitle.clean(field)
        val gemma = screenshotTitle(note)
        return when {
            typed == null -> if (gemma != null || note.title == "") "" else null
            note.title == null && typed == gemma -> null
            else -> typed
        }
    }

    /** A screenshot's AI key details (decision 376): the summary's "- " lines, without the dash. */
    fun screenshotDetails(note: Note): List<String> =
        if (note.type != NoteType.SCREENSHOT) emptyList()
        else note.summary.orEmpty().lines().drop(1).map { it.trim().removePrefix("- ").trim() }.filter { it.isNotEmpty() }
}
