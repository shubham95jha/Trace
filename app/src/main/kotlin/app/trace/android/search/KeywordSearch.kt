package app.trace.android.search

import java.text.Normalizer

/**
 * Keyword search: the pure logic, with no Android or database types, so the
 * PC's JVM unit tests can check every rule (see KeywordSearchTest).
 *
 * The rules (docs/DECISIONS.md #44):
 * - the query is split into words at spaces; every word must appear in the
 *   note, in any order, anywhere (also inside a longer word: "kitab" finds
 *   "kitaben");
 * - case doesn't matter for A–Z (SQLite's LIKE only folds ASCII letters;
 *   Devanagari has no upper/lower case, so it needs no folding);
 * - `%`, `_` and `\` typed by the user are searched for literally.
 *
 * `object` = a singleton: one instance, created on first use. Kotlin's
 * replacement for a Java class with only static methods.
 */
object KeywordSearch {

    /**
     * More words than this are ignored. Each word is one `LIKE` in the SQL;
     * 32 is far beyond what anyone types and far below SQLite's limit on
     * query parameters. Words past the limit are dropped, which can only
     * show MORE notes than intended, never hide one.
     */
    const val MAX_WORDS = 32

    /** The escape character in our LIKE patterns: `\%` means a literal `%`. */
    const val ESCAPE = '\\'

    /**
     * Splits what the user typed into search words.
     *
     * - Unicode normalisation (NFC) first: the same Hindi letter can be typed
     *   as one code point or as two (e.g. "क़" = क + ◌़ nukta). NFC picks one
     *   standard spelling, the one Android keyboards produce.
     * - Split at any whitespace. Zero-width joiners (used inside Devanagari
     *   words) are not whitespace, so they stay inside the word.
     * - Duplicates removed, ignoring case: "Doodh doodh" = "doodh".
     *
     * Returns an empty list for a blank query, meaning "no search: show all".
     */
    fun words(query: String): List<String> =
        splitAtWhitespace(Normalizer.normalize(query, Normalizer.Form.NFC))
            .distinctBy { it.lowercase() }
            .take(MAX_WORDS)

    /**
     * The non-empty runs of non-whitespace characters in [text].
     * A loop instead of a regex: Java's `\s` only knows ASCII spaces, while
     * isWhitespace() also knows e.g. the no-break space phones sometimes insert.
     */
    private fun splitAtWhitespace(text: String): List<String> {
        val words = mutableListOf<String>()
        val current = StringBuilder()
        for (c in text) {
            if (c.isWhitespace()) {
                if (current.isNotEmpty()) words += current.toString()
                current.clear()
            } else {
                current.append(c)
            }
        }
        if (current.isNotEmpty()) words += current.toString()
        return words
    }

    /**
     * A LIKE pattern that matches [word] anywhere in the text:
     * `%` + the word with LIKE's special characters escaped + `%`.
     * "50%" becomes `%50\%%`: a literal "50%" anywhere.
     */
    fun containsPattern(word: String): String = "%" + escapeLike(word) + "%"

    /**
     * Puts the escape character in front of `%` (any run of characters),
     * `_` (any one character) and the escape character itself, so the
     * database treats them as ordinary characters.
     */
    fun escapeLike(text: String): String = buildString {
        for (c in text) {
            if (c == '%' || c == '_' || c == ESCAPE) append(ESCAPE)
            append(c)
        }
    }

    /**
     * The SQL for a search and the values for its `?` placeholders.
     * `data class` gives equals() for free, which the tests use.
     */
    data class Sql(val sql: String, val args: List<String>)

    /**
     * What each search word is looked for in: the note's text and a
     * conversation's English summary (database version 6, DECISIONS.md #115),
     * searched as one text. The space between them means no word can match
     * across the seam; IFNULL because most notes have no summary (NULL, and
     * NULL || anything is NULL in SQL). Since database version 11 (decision 370) also the
     * text read in an image attached to a text note, between the two; since version 14 (decision 621)
     * the note's own title too.
     */
    const val SEARCHED = "(text || ' ' || IFNULL(title, '') || ' ' || IFNULL(imageText, '') || ' ' || IFNULL(summary, ''))"

    /**
     * Builds the query for [words] (from [words]; must not be empty):
     *
     *     SELECT * FROM notes
     *     WHERE (text || ' ' || IFNULL(title, '') || ' ' || IFNULL(imageText, '') || ' ' || IFNULL(summary, '')) LIKE ? ESCAPE '\' AND ... (one per word)
     *     ORDER BY createdAt DESC, id DESC
     *
     * The words travel as parameters (`?`), never pasted into the SQL text,
     * so nothing typed can change the query itself (no "SQL injection").
     * The order is the same as the full list: newest first.
     */
    fun sql(words: List<String>): Sql {
        require(words.isNotEmpty()) { "No words: show all notes instead of searching" }
        val where = words.joinToString(" AND ") { "$SEARCHED LIKE ? ESCAPE '$ESCAPE'" }
        return Sql(
            sql = "SELECT * FROM notes WHERE $where ORDER BY createdAt DESC, id DESC",
            args = words.map(::containsPattern),
        )
    }

    /**
     * Where [words] occur in [text], for highlighting: sorted, overlapping or
     * touching ranges merged, so "doodh" and "dh" in "doodh" give one range.
     *
     * Matching ignores case for every alphabet (Kotlin's ignoreCase), which
     * is a little wider than the database's A–Z-only folding. That can only
     * highlight an extra letter group in a note that already matched; it
     * never changes which notes are shown.
     *
     * `IntRange` = start..endInclusive, like a Java pair of ints.
     */
    fun matchRanges(text: String, words: List<String>): List<IntRange> {
        val found = mutableListOf<IntRange>()
        for (word in words) {
            if (word.isEmpty()) continue
            var from = 0
            while (true) {
                val at = text.indexOf(word, startIndex = from, ignoreCase = true)
                if (at < 0) break
                found += at until at + word.length // `until` excludes the end: at..(at+len-1)
                from = at + 1 // +1, not +len: "aa" in "aaa" also matches at 1 (merged below)
            }
        }
        return mergeRanges(found)
    }

    /** Sorts [ranges] and merges overlapping or touching ones (also used by LooseRoman). */
    fun mergeRanges(ranges: List<IntRange>): List<IntRange> {
        val found = ranges.filter { !it.isEmpty() }.sortedBy { it.first }
        val merged = mutableListOf<IntRange>()
        for (range in found) {
            val last = merged.lastOrNull()
            if (last != null && range.first <= last.last + 1) {
                merged[merged.lastIndex] = last.first..maxOf(last.last, range.last)
            } else {
                merged += range
            }
        }
        return merged
    }
}
