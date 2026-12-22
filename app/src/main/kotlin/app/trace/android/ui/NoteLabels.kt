package app.trace.android.ui

import app.trace.android.checklist.Checklist
import app.trace.android.conversation.ConversationWork
import app.trace.android.data.Note
import app.trace.android.data.NoteType
import app.trace.android.data.ownTitle
import app.trace.android.search.KeywordSearch
import app.trace.android.search.LooseRoman
import app.trace.android.voice.formatDuration
import app.trace.speech.ConversationLanguage
import java.time.ZonedDateTime
import java.util.Locale

/*
 * The words a row of the notes list shows (decision 273): a title, up to two lines of preview under
 * it, and one meta line ("Voice · 0:42 · 5 Dec · #idea"). Plain functions of a Note, with no
 * Android or Compose in them, so JVM tests (NoteLabelsTest) can check every case.
 */

/** A title longer than this is cut: at the end of its first sentence if that comes early enough, else at a word. */
internal const val TITLE_MAX = 80

/** At most this many #tags on the meta line; more would push the date off the end. */
internal const val MAX_TAGS = 3

/** A row's title and the text under it (empty = no second part). */
data class RowText(val title: String, val preview: String)

/**
 * Title and preview of a note's row.
 *
 * - Text, voice and screenshot notes: the first line is the title, the rest is the preview, lines
 *   joined with " · " so a shopping list stays readable on two lines ("milk · eggs · bread").
 * - Conversations: the first sentence of the English summary (Gemma writes "what it was about"
 *   first, then bullets), the rest of the summary as preview. Without a summary yet: the transcript,
 *   without its [00:12] times.
 * - Not transcribed yet: "Transcript pending…", as the list said before.
 * - A title of your own (decision 620) replaces all of these; the note's lines are then the preview.
 */
fun rowText(note: Note): RowText {
    if (note.transcriptPending) return RowText(note.ownTitle ?: "Transcript pending…", "")
    val lines = displayLines(note)
    // A title of your own (decision 620) leads; every line of the note is then the preview.
    note.ownTitle?.let { own -> return RowText(own, lines.joinToString(" · ")) }
    if (lines.isEmpty()) return RowText(emptyTitle(note), "")
    val (title, rest) = splitTitle(lines.first())
    return RowText(title, (listOf(rest) + lines.drop(1)).filter { it.isNotBlank() }.joinToString(" · "))
}

/**
 * The preview to show while searching for [words]: the normal one, unless the words appear neither in
 * the title nor near the start of it; then a piece of the note around the first match, starting with
 * "…". The old cards showed up to 8 lines; a row shows 2, so without this a match further down would
 * be out of sight and you couldn't tell why the note was found. Notes found only by meaning
 * ("Related") have no matching words and keep their normal preview.
 */
fun searchPreview(note: Note, rowText: RowText, words: List<String>): String {
    if (words.isEmpty() || note.transcriptPending) return rowText.preview
    if (matches(rowText.title, words).isNotEmpty()) return rowText.preview
    val inPreview = matches(rowText.preview, words).firstOrNull()
    if (inPreview != null && inPreview.first < VISIBLE_PREVIEW) return rowText.preview
    val all = displayLines(note).joinToString(" · ")
    val first = matches(all, words).firstOrNull() ?: return rowText.preview
    return snippetAround(all, first.first)
}

/** Roughly what two preview lines show on a phone; a match before this is already visible. */
private const val VISIBLE_PREVIEW = 70

/** How much text to keep in front of a match, so it has some context. */
private const val SNIPPET_LEAD = 30

/**
 * At most this much of the text after the snippet's start (decision 323). The row shows two lines
 * (~70–100 characters) and ends them with "…", so the rest of a long conversation was never seen, yet
 * it was all searched for highlights on the main thread, for every row, at every new search.
 */
private const val SNIPPET_MAX = 400

/** [text] from a word start a little before [index], with "…" in front when something was cut. */
internal fun snippetAround(text: String, index: Int): String {
    if (index <= SNIPPET_LEAD) return text.take(SNIPPET_MAX)
    var start = index - SNIPPET_LEAD
    // Move forward to the start of a word, so the snippet doesn't begin mid-word.
    while (start < index && !text[start - 1].isWhitespace()) start++
    return "…" + text.substring(start, minOf(text.length, start + SNIPPET_MAX))
}

/** Exact and loose (टमाटर for "tamatar", decision 150) match positions, as the highlight uses them. */
private fun matches(text: String, words: List<String>): List<IntRange> =
    if (text.isEmpty()) emptyList()
    else KeywordSearch.mergeRanges(KeywordSearch.matchRanges(text, words) + LooseRoman.matchRanges(text, words))

/** The note's text as non-blank, trimmed lines: summary first for conversations, times taken off. */
private fun displayLines(note: Note): List<String> {
    val textLines = note.text.lines().map { line ->
        if (note.type == NoteType.CONVERSATION) line.replace(TIME_PREFIX, "") else line
    }
    // A screenshot's AI title and details (decision 376) lead its row the same way: title, then the details.
    val hasSummary = note.type == NoteType.CONVERSATION || note.type == NoteType.SCREENSHOT
    // A screenshot with a title field of its own (decision 622) drops Gemma's title line, keeps its details.
    val ownScreenshotTitle = note.type == NoteType.SCREENSHOT && note.title != null
    val summaryLines = if (hasSummary) note.summary.orEmpty().lines().drop(if (ownScreenshotTitle) 1 else 0).map { it.removePrefix("- ") } else emptyList()
    return (summaryLines + textLines).map { it.trim() }.filter { it.isNotEmpty() }
}

/** "[00:12] " or "[1:02:03] " at the start of a transcript line (ConversationText.noteText). */
private val TIME_PREFIX = Regex("""^\s*\[\d{1,2}(:\d{2}){1,2}]\s*""")

private fun emptyTitle(note: Note): String = when (note.type) {
    NoteType.SCREENSHOT -> "No text found in this image"
    NoteType.VOICE -> "No words recognised"
    NoteType.CONVERSATION -> conversationName(note)
    NoteType.TEXT -> if (note.imageFile != null) "Image note" else "Empty note" // an image with nothing typed (decision 370)
}

/**
 * Splits a long first line into a title and the rest. Up to [TITLE_MAX] characters it's all title.
 * Longer: up to the end of the first sentence (". ", "? ", "! " or Hindi's "। ") when that is at least
 * 15 characters in; otherwise at the last space before the limit, with "…" on the title.
 */
internal fun splitTitle(line: String): Pair<String, String> {
    if (line.length <= TITLE_MAX) return line to ""
    val sentenceEnd = SENTENCE_END.findAll(line).map { it.range.first }.firstOrNull { it in 15 until TITLE_MAX }
    if (sentenceEnd != null) return line.substring(0, sentenceEnd + 1) to line.substring(sentenceEnd + 1).trim()
    val space = line.lastIndexOf(' ', TITLE_MAX).takeIf { it >= TITLE_MAX / 2 } ?: TITLE_MAX
    return line.substring(0, space).trimEnd() + "…" to line.substring(space).trim()
}

private val SENTENCE_END = Regex("""[.?!।](?=\s)""")

/** The meta line's words, and the #tags shown after them (in the accent colour). */
data class RowMeta(val text: String, val tags: List<String>)

/**
 * One line under the title: kind · length · date, then "edited" or what Trace is doing with it, and
 * the note's #tags. "Voice · 0:42 · 5 Dec", "Screenshot · Chrome · Yesterday · #wifi",
 * "Conversation · 42:10 · 10:15 am · transcribing 45%".
 *
 * [working] = what's happening to this note right now (see [workLabel]), or null.
 */
fun rowMeta(note: Note, now: ZonedDateTime, locale: Locale = Locale.getDefault(), working: String? = null): RowMeta {
    val parts = buildList {
        add(kindName(note))
        if (note.type == NoteType.SCREENSHOT) note.sourceApp?.let { add(it) }
        if (note.type == NoteType.VOICE || note.type == NoteType.CONVERSATION) add(formatDuration(note.audioDurationMs ?: 0))
        add(formatShortDate(note.createdAt, now, locale))
        if (working != null) add(working) else if (note.editedAt != null) add("edited")
    }
    return RowMeta(parts.joinToString(" · "), hashtags(note.text).map { "#$it" })
}

/** The kind of note in one word or two: "Note", "Voice", "Screenshot", "Conversation" or "English meeting". */
fun kindName(note: Note): String = when (note.type) {
    NoteType.TEXT -> "Note"
    NoteType.VOICE -> "Voice"
    NoteType.SCREENSHOT -> "Screenshot"
    NoteType.CONVERSATION -> conversationName(note)
}

/**
 * The #tags written in a note ("idea", "ghar"), without the "#", in order, without repeats (ignoring
 * case), at most [max]. The one rule for every screen: the list's meta line shows [MAX_TAGS], a note's
 * page shows more as chips (decision 303).
 *
 * Trace has no separate tags; a word starting with # in the text is one. A # must start a word and be
 * followed by at least one letter, so "#230" (a number), "C#" and links with "#" in them aren't tags.
 * Letters of any script count, Devanagari included. A "-" or "_" at the end is dropped ("#idea-" → "idea").
 */
fun hashtags(text: String, max: Int = MAX_TAGS): List<String> =
    HASHTAG.findAll(text)
        .map { it.groupValues[1].trimEnd('-', '_') }
        .filter { tag -> tag.any { it.isLetter() } }
        .distinctBy { it.lowercase() }
        .take(max)
        .toList()

// (?<!…) = "not preceded by": a letter, digit, #, / or & right before the # means it's not a tag
// ("C#", "page#top", "&#39;", "##"). \p{L} letters, \p{M} the vowel signs Devanagari needs, \p{N} digits.
// The ( ) group is the tag without its "#".
private val HASHTAG = Regex("""(?<![\p{L}\p{M}\p{N}_#/&])#([\p{L}\p{M}\p{N}_][\p{L}\p{M}\p{N}_-]*)""")

/**
 * What Trace is doing with the conversation it's working on, for its row: "transcribing 45%",
 * "writing summary 10%", "loading models", "importing". null when it's doing nothing a row shows.
 * The row then reads "Processing…" instead of its title (decision 274).
 */
fun workLabel(work: ConversationWork): String? {
    val percent = work.progress?.let { " ${(it * 100).toInt()}%" }.orEmpty()
    return when (work.phase) {
        ConversationWork.Phase.IMPORTING -> "importing"
        ConversationWork.Phase.LOADING_MODELS -> "loading models"
        ConversationWork.Phase.TRANSCRIBING -> "transcribing$percent"
        ConversationWork.Phase.SUMMARIZING -> "writing summary$percent"
        else -> null
    }
}

/**
 * A conversation's title on its own screen and in "Related" rows: the same as its row in this list
 * (decision 304), so a conversation is called the same everywhere. While it is still being transcribed:
 * "Conversation" or "English meeting" (the list's "Transcript pending…" would be an odd title).
 */
fun conversationTitle(note: Note): String =
    if (note.transcriptPending) conversationName(note) else rowText(note).title

/**
 * What kind of conversation it is, in the list's meta line, its screen's meta line and its share heading:
 * "English meeting" for English recordings, plain "Conversation" for Hindi ones and
 * those from before the choice existed (#107).
 */
fun conversationName(note: Note): String =
    if (ConversationLanguage.fromCode(note.language) == ConversationLanguage.ENGLISH) ConversationLanguage.ENGLISH.label
    else "Conversation"

/**
 * What a card on the home grid shows (decision 691): a bold [title] when the note has a short first line
 * (null = no title, the text starts at once, as in Keep), then the note's own lines in [body], line breaks
 * kept, so lists and checklists read as lists ("[ ] " lines become boxes when drawn).
 */
data class CardText(val title: String?, val body: String)

/** A first line up to this long becomes the card's title; a longer one is a paragraph, not a title. */
internal const val CARD_TITLE_MAX = 60

/** At most this many lines go into a card's body; the card shows fewer and ends with "…". */
internal const val CARD_BODY_LINES = 12

/**
 * The card for [note].
 * - Text and voice notes: a short first line is the title, #tags at its start taken off (they show as chips
 *   under the card). A long first line (most voice notes) is no title: the card is just the text.
 * - Conversations and screenshots: the same title as everywhere else (decision 304), the rest of the summary
 *   (or the transcript or image text) under it.
 * - A title of your own (decision 620) is always the title, and the whole text is the body.
 */
fun cardText(note: Note): CardText {
    if (note.transcriptPending) return CardText(note.ownTitle ?: "Transcript pending…", "")
    // A title of your own (decision 620) leads; then every line of the note is the body.
    note.ownTitle?.let { own ->
        val lines = if (note.type == NoteType.TEXT || note.type == NoteType.VOICE) note.text.lines() else displayLines(note)
        return CardText(own, cardBody(lines))
    }
    if (note.type == NoteType.CONVERSATION || note.type == NoteType.SCREENSHOT) {
        val lines = displayLines(note)
        if (lines.isEmpty()) return CardText(emptyTitle(note), "")
        val (title, rest) = splitTitle(lines.first())
        val body = (listOf(rest) + lines.drop(1)).filter { it.isNotBlank() }.take(CARD_BODY_LINES)
        return CardText(title, body.joinToString("\n"))
    }
    return textCard(note.text, emptyTitle(note))
}

/** [cardText] for typed and spoken text. [empty] = the title when there is no text at all. */
internal fun textCard(text: String, empty: String): CardText {
    val lines = text.lines().map { it.trimEnd() }
    val firstIndex = lines.indexOfFirst { stripLeadingTags(it.trim()).isNotEmpty() }
    if (firstIndex < 0) return CardText(if (text.isBlank()) empty else text.trim(), "")
    val first = lines[firstIndex]
    val firstText = stripLeadingTags(first.trim())
    val isTitle = firstText.length <= CARD_TITLE_MAX && !Checklist.isBox(first) && !BULLET.containsMatchIn(first)
    val bodyLines = if (isTitle) lines.drop(firstIndex + 1) else listOf(firstText) + lines.drop(firstIndex + 1)
    return CardText(if (isTitle) firstText else null, cardBody(bodyLines))
}

/**
 * The body lines as a card shows them: blank lines at the ends dropped, runs of blank lines kept as one,
 * "- " and "* " bullets drawn as "• " (box lines stay as they are, for the boxes), at most [CARD_BODY_LINES].
 */
private fun cardBody(lines: List<String>): String {
    val out = ArrayList<String>()
    for (line in lines) {
        if (line.isBlank()) {
            if (out.isNotEmpty() && out.last().isNotEmpty()) out.add("")
            continue
        }
        out.add(if (Checklist.isBox(line)) line.trim() else line.trim().replace(BULLET_START, "• "))
        if (out.size >= CARD_BODY_LINES) break
    }
    while (out.isNotEmpty() && out.last().isEmpty()) out.removeAt(out.lastIndex)
    return out.joinToString("\n")
}

private val BULLET = Regex("""^\s*[-*•]\s+""")
private val BULLET_START = Regex("""^[-*]\s+""")

/**
 * [line] without the #tags at its start: "#task Back up the key" → "Back up the key". The tags still show as
 * chips (cards) or in the accent colour (rows), so nothing is lost; the title just starts with its words.
 * A line that is only tags gives "".
 */
fun stripLeadingTags(line: String): String = LEADING_TAGS.replace(line, "").trim()

// A tag needs a letter (as in [hashtags]): "#230" is a number and stays.
private val LEADING_TAGS = Regex("""^(?:#(?=[\p{N}_-]*\p{L})[\p{L}\p{M}\p{N}_][\p{L}\p{M}\p{N}_-]*(?:\s+|$))+""")
