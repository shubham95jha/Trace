package app.trace.android.ui

import android.content.Intent
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import app.trace.android.ai.NoteResults
import app.trace.android.checklist.Checklist
import app.trace.android.conversation.ConversationText
import app.trace.android.data.ConversationSegment
import app.trace.android.search.KeywordSearch
import app.trace.android.search.LooseRoman
import kotlin.math.ln

/**
 * Where a note or conversation opens, instead of at the top (decision 851): whoever opens it says what was found.
 *
 * - [words]: a search's words. They are marked everywhere, and the page opens at the line with most of them.
 * - [passages]: pieces of the note's text (what Ask gave Gemma, a meaning match, a ticked line). The page opens at the
 *   line inside them that has most in common with [about] (the question and the answer, say).
 * - [atMs]: a moment in a recording.
 */
data class OpenAt(
    val words: List<String> = emptyList(),
    val passages: List<String> = emptyList(),
    val about: String? = null,
    val atMs: Long? = null,
) {
    fun putInto(intent: Intent): Intent = intent
        .putExtra(WORDS, words.toTypedArray())
        // Everything in an Intent shares a small buffer; the start of a piece is enough to find it.
        .putExtra(PASSAGES, passages.take(MAX_PASSAGES).map { it.take(MAX_CHARS) }.toTypedArray())
        .putExtra(ABOUT, about?.take(MAX_CHARS))
        .putExtra(AT_MS, atMs ?: -1L)

    companion object {
        private const val WORDS = "openAt.words"
        private const val PASSAGES = "openAt.passages"
        private const val ABOUT = "openAt.about"
        private const val AT_MS = "openAt.atMs"
        private const val MAX_PASSAGES = 12
        private const val MAX_CHARS = 8_000

        /** What [putInto] wrote, or null when the page should just open at the top. */
        fun from(intent: Intent): OpenAt? = OpenAt(
            words = intent.getStringArrayExtra(WORDS).orEmpty().toList(),
            passages = intent.getStringArrayExtra(PASSAGES).orEmpty().toList(),
            about = intent.getStringExtra(ABOUT),
            atMs = intent.getLongExtra(AT_MS, -1L).takeIf { it >= 0 },
        ).takeIf { it != OpenAt() }

        /** For rememberSaveable: kept through rotation and the lock screen. */
        val Saver: Saver<OpenAt?, Any> = listSaver(
            save = { at -> if (at == null) emptyList() else listOf(ArrayList(at.words), ArrayList(at.passages), at.about, at.atMs) },
            restore = { saved ->
                @Suppress("UNCHECKED_CAST")
                if (saved.isEmpty()) null else OpenAt(saved[0] as List<String>, saved[1] as List<String>, saved[2] as String?, saved[3] as Long?)
            },
        )
    }
}

/** Where a search result opens: at the words found, or for a "Related" one at the piece closest in meaning to [query]. */
fun NoteResults.openAt(noteId: Long, query: String?): OpenAt? = when {
    words.isEmpty() -> null
    noteId in relatedIds -> pieces[noteId]?.let { OpenAt(passages = listOf(it), about = query) }
    else -> OpenAt(words = words)
}

/** Which line to open at. Pure Kotlin: LandingTest. */
object Landing {

    /** Where [words] are in [text], as search finds them: exact, or loose ("tamatar" in टमाटर). */
    fun marks(text: String, words: List<String>): List<IntRange> =
        if (words.isEmpty()) emptyList()
        else KeywordSearch.mergeRanges(KeywordSearch.matchRanges(text, words) + LooseRoman.matchRanges(text, words))

    /** The first of [lines] with the most of [words] in it; null = none has any. */
    fun byWords(lines: List<String>, words: List<String>): Int? {
        val keys = words.associateWith { LooseRoman.queryKeys(listOf(it)).firstOrNull() }
        return best(lines) { line ->
            val key = LooseRoman.key(line)
            words.count { w -> line.contains(w, ignoreCase = true) || keys[w]?.let { LooseRoman.contains(key, it) } == true }.toDouble()
        }
    }

    /** A line and the words in it that made it the one. */
    data class Found(val line: Int, val words: List<String>)

    /**
     * The first of [lines] that says most of what [about] says. A word few lines have counts for more than one that
     * is everywhere; common little words don't count at all. null = nothing in common.
     */
    fun byMeaningfulWords(lines: List<String>, about: String): Found? {
        val wanted = tokens(about).map { it.second }.distinct()
        if (wanted.isEmpty()) return null
        val inLine = lines.map { tokens(it) }
        fun List<Pair<String, String>>.has(key: String) = any { same(it.second, key) }
        val weight = wanted.associateWith { w -> ln(1.0 + lines.size.toDouble() / inLine.count { it.has(w) }.coerceAtLeast(1)) }
        val at = best(inLine) { line -> wanted.filter { line.has(it) }.sumOf { weight.getValue(it) } } ?: return null
        return Found(at, inLine[at].filter { (_, key) -> wanted.any { same(key, it) } }.map { it.first }.distinct())
    }

    private fun <T> best(items: List<T>, score: (T) -> Double): Int? {
        var at: Int? = null
        var top = 0.0
        items.forEachIndexed { i, item ->
            val s = score(item)
            if (s > top) { top = s; at = i }
        }
        return at
    }

    private val WORD = Regex("[\\p{L}\\p{M}\\p{N}]+")

    /** Each word worth comparing, as written and as its loose key. */
    private fun tokens(text: String): List<Pair<String, String>> = WORD.findAll(text).map { it.value }
        .filter { w -> (w.length >= 3 || w.any(Char::isDigit)) && w.lowercase() !in COMMON }
        .map { it to LooseRoman.key(it).key }
        .toList()

    // "meeting" and "meetings" are the same here; short words must match whole.
    private fun same(a: String, b: String) = a == b || (minOf(a.length, b.length) >= 5 && (a.startsWith(b) || b.startsWith(a)))

    private val COMMON = setOf(
        "the", "and", "you", "your", "was", "were", "are", "for", "with", "that", "this", "what", "when", "where", "who", "how",
        "did", "does", "has", "have", "had", "about", "from", "she", "they", "him", "her", "his", "not", "but", "any", "all",
        "hai", "hain", "tha", "thi", "the", "kya", "kab", "kaun", "kahan", "kaise", "aur", "nahi", "nahin", "mein", "main",
        "toh", "bhi", "yeh", "woh", "kar", "karo", "karna", "raha", "rahi", "rahe", "gaya", "gayi", "liye", "wala", "wali",
        "है", "हैं", "था", "थी", "थे", "और", "नहीं", "में", "क्या", "यह", "वह", "भी", "तो", "को", "का", "की", "के",
    )
}

/** The line of a conversation to open at, and the words that made it the one. */
data class ConversationLanding(val segmentId: Long, val words: List<String>) {
    companion object {
        private val CLOCK = Regex("(?m)^\\[(\\d+(?::\\d\\d){1,2})]")

        /** null = open at the top: the words are only in the summary or the title, or nowhere any more. */
        fun find(at: OpenAt, segments: List<ConversationSegment>): ConversationLanding? {
            if (segments.isEmpty()) return null
            if (at.atMs != null) {
                return ConversationLanding((segments.lastOrNull { it.startMs <= at.atMs } ?: segments.first()).id, emptyList())
            }
            if (at.words.isNotEmpty()) {
                val line = Landing.byWords(segments.map(ConversationText::romanLine), at.words) ?: return null
                return ConversationLanding(segments[line].id, at.words)
            }
            val inPassage = inPassages(at.passages, segments)
            if (inPassage.isEmpty()) return null
            val found = at.about?.let { Landing.byMeaningfulWords(inPassage.map(ConversationText::romanLine), it) }
            return ConversationLanding(inPassage[found?.line ?: 0].id, found?.words.orEmpty())
        }

        /**
         * The lines the [passages] cover. A conversation's text has "[0:05] Me: …" per line, so the times say which;
         * a piece that starts in the middle of a line, or lies inside one, is found by that line's words.
         */
        private fun inPassages(passages: List<String>, segments: List<ConversationSegment>): List<ConversationSegment> {
            val picked = sortedSetOf<Int>()
            for (passage in passages) {
                val clocks = CLOCK.findAll(passage).toList()
                val times = clocks.map { it.groupValues[1] }.toSet()
                val hit = segments.indices.filter { ConversationText.clock(segments[it].startMs) in times }
                picked += hit
                val before = (if (clocks.isEmpty()) passage else passage.substring(0, clocks.first().range.first)).trim()
                if (before.isEmpty()) continue
                if (hit.isNotEmpty()) {
                    if (hit.first() > 0) picked += hit.first() - 1
                } else {
                    segments.indices.firstOrNull { before in ConversationText.romanLine(segments[it]) }?.let { picked += it }
                }
            }
            return picked.map { segments[it] }
        }
    }
}

/**
 * What to mark in a note's text and where to scroll, as positions in the text: [marks] the words, [line] the sentence
 * found (tinted), [scrollTo] where to open (null = already shown).
 */
data class NoteLanding(val marks: List<IntRange>, val line: IntRange?, val scrollTo: Int?) {

    /** The same for the part of the text from [start] until [end], which is drawn by itself. */
    fun within(start: Int, end: Int): NoteLanding = NoteLanding(
        marks.mapNotNull { it.cutTo(start, end) },
        line?.cutTo(start, end),
        scrollTo?.takeIf { it in start until end }?.minus(start),
    )

    private fun IntRange.cutTo(start: Int, end: Int): IntRange? =
        (maxOf(first, start) - start..minOf(last, end - 1) - start).takeIf { !it.isEmpty() }

    companion object {
        /** null = nothing of it is in [text]: open at the top. */
        fun find(at: OpenAt, text: String): NoteLanding? {
            val lines = sentences(text)
            fun written(r: IntRange) = text.substring(r.first, r.last + 1)
            if (at.words.isNotEmpty()) {
                val line = lines[Landing.byWords(lines.map(::written), at.words) ?: return null]
                val marks = Landing.marks(text, at.words)
                return NoteLanding(marks, null, marks.firstOrNull { it.last >= line.first }?.first ?: line.first)
            }
            fun place(piece: String) = text.indexOf(piece).takeIf { it >= 0 && piece.isNotEmpty() }?.let { it until it + piece.length }
            // A piece can run on into the title and the images' text (Note.textWithImage): then line by line.
            val covered = at.passages.flatMap { p ->
                place(p.trim())?.let(::listOf) ?: p.lines().mapNotNull { place(it.trim().removePrefix(IMAGE_TEXT)) }
            }
            val inside = lines.filter { l -> covered.any { it.first <= l.last && l.first <= it.last } }
            if (inside.isEmpty()) return null
            val found = at.about?.let { Landing.byMeaningfulWords(inside.map(::written), it) }
            val line = inside[found?.line ?: 0]
            val marks = Landing.marks(written(line), found?.words.orEmpty()).map { it.first + line.first..it.last + line.first }
            return NoteLanding(marks, line, line.first)
        }

        /** The lines of [text], long ones (a voice note is one long line) cut into sentences; box marks left out. */
        internal fun sentences(text: String): List<IntRange> = Checklist.lines(text).flatMap { line ->
            val start = line.box?.itemStart ?: line.start
            if (line.end - start <= LONG_LINE) return@flatMap listOf(start until line.end)
            val cuts = SENTENCE_END.findAll(text.substring(start, line.end)).map { start + it.range.last + 1 }.toList()
            (listOf(start) + cuts + line.end).zipWithNext { a, b -> a until b }
        }.filter { r -> !r.isEmpty() && text.substring(r.first, r.last + 1).isNotBlank() }

        private const val LONG_LINE = 200
        private const val IMAGE_TEXT = "Text in the attached image: " // as Note.textWithImage writes it
        private val SENTENCE_END = Regex("[.!?।]\\s+")
    }
}
