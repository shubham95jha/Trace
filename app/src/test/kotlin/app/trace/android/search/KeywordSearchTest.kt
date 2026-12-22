package app.trace.android.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM unit tests for the search rules: run on the PC with `./gradlew test`,
 * no phone needed. Each test name says the rule it checks; Kotlin allows
 * names with spaces between backticks, which reads better in test reports.
 */
class KeywordSearchTest {

    // ---- words() ----

    @Test
    fun `blank query means no words`() {
        assertEquals(emptyList<String>(), KeywordSearch.words(""))
        assertEquals(emptyList<String>(), KeywordSearch.words("   \n\t "))
    }

    @Test
    fun `splits at any whitespace and trims`() {
        assertEquals(listOf("doodh", "lana"), KeywordSearch.words("  doodh   lana "))
        assertEquals(listOf("a", "b", "c"), KeywordSearch.words("a\tb\nc"))
        // U+00A0 no-break space and U+3000 ideographic space also separate words.
        assertEquals(listOf("a", "b", "c"), KeywordSearch.words("a\u00A0b\u3000c"))
    }

    @Test
    fun `duplicate words are dropped ignoring case, first spelling kept`() {
        assertEquals(listOf("Doodh", "lana"), KeywordSearch.words("Doodh lana doodh DOODH"))
    }

    @Test
    fun `Devanagari words stay whole`() {
        assertEquals(listOf("दूध", "लाना"), KeywordSearch.words("दूध लाना"))
    }

    @Test
    fun `zero-width joiners inside a Devanagari word do not split it`() {
        val withZwj = "क्\u200Dष" // ZWJ (U+200D) between halant and the next letter
        val withZwnj = "क्\u200Cष" // ZWNJ (U+200C)
        assertEquals(listOf(withZwj), KeywordSearch.words(withZwj))
        assertEquals(listOf(withZwnj), KeywordSearch.words(withZwnj))
    }

    @Test
    fun `query is normalised to NFC`() {
        // U+0958 "क़" (precomposed) has the NFC form क + nukta (U+0915 U+093C).
        val precomposed = "\u0958"
        assertEquals(listOf("\u0915\u093C"), KeywordSearch.words(precomposed))
        // Latin: e + combining acute (U+0065 U+0301) becomes é (U+00E9).
        assertEquals(listOf("caf\u00E9"), KeywordSearch.words("cafe\u0301"))
    }

    @Test
    fun `at most MAX_WORDS words are kept`() {
        val many = (1..50).joinToString(" ") { "w$it" }
        val words = KeywordSearch.words(many)
        assertEquals(KeywordSearch.MAX_WORDS, words.size)
        assertEquals("w1", words.first())
    }

    // ---- escapeLike() / containsPattern() ----

    @Test
    fun `ordinary text is not changed by escaping`() {
        assertEquals("doodh", KeywordSearch.escapeLike("doodh"))
        assertEquals("दूध", KeywordSearch.escapeLike("दूध"))
    }

    @Test
    fun `percent, underscore and backslash are escaped`() {
        assertEquals("50\\%", KeywordSearch.escapeLike("50%"))
        assertEquals("file\\_name", KeywordSearch.escapeLike("file_name"))
        assertEquals("C:\\\\Users", KeywordSearch.escapeLike("C:\\Users")) // one \ becomes two
        assertEquals("\\%\\_\\\\", KeywordSearch.escapeLike("%_\\"))
    }

    @Test
    fun `contains pattern wraps the escaped word in percent signs`() {
        assertEquals("%doodh%", KeywordSearch.containsPattern("doodh"))
        assertEquals("%100\\%%", KeywordSearch.containsPattern("100%"))
    }

    // ---- sql() ----

    @Test
    fun `one LIKE per word, joined with AND, newest first`() {
        val sql = KeywordSearch.sql(listOf("doodh", "50%"))
        assertEquals(
            "SELECT * FROM notes WHERE (text || ' ' || IFNULL(title, '') || ' ' || IFNULL(imageText, '') || ' ' || IFNULL(summary, '')) LIKE ? ESCAPE '\\' " +
                "AND (text || ' ' || IFNULL(title, '') || ' ' || IFNULL(imageText, '') || ' ' || IFNULL(summary, '')) LIKE ? ESCAPE '\\' " +
                "ORDER BY createdAt DESC, id DESC",
            sql.sql,
        )
        assertEquals(listOf("%doodh%", "%50\\%%"), sql.args)
    }

    @Test
    fun `user text never ends up inside the SQL string`() {
        val evil = "'; DROP TABLE notes; --"
        val sql = KeywordSearch.sql(listOf(evil))
        assertTrue(evil !in sql.sql)
        assertEquals(listOf("%$evil%"), sql.args)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `no words is a programming error`() {
        KeywordSearch.sql(emptyList())
    }

    // ---- matchRanges() ----

    @Test
    fun `finds every occurrence ignoring case`() {
        // "Doodh aur doodh": the second "doodh" starts at index 10.
        assertEquals(listOf(0..4, 10..14), KeywordSearch.matchRanges("Doodh aur doodh", listOf("doodh")))
    }

    @Test
    fun `overlapping and touching matches are merged`() {
        assertEquals(listOf(0..4), KeywordSearch.matchRanges("doodh", listOf("doodh", "dh")))
        assertEquals(listOf(0..3), KeywordSearch.matchRanges("abcd", listOf("ab", "cd")))
        assertEquals(listOf(0..2), KeywordSearch.matchRanges("aaa", listOf("aa")))
    }

    @Test
    fun `ranges are sorted by position`() {
        assertEquals(listOf(0..2, 4..6), KeywordSearch.matchRanges("one two", listOf("two", "one")))
    }

    @Test
    fun `Devanagari matches inside longer words`() {
        val text = "किताबें लानी हैं"
        assertEquals(listOf(0..4), KeywordSearch.matchRanges(text, listOf("किताब")))
    }

    @Test
    fun `no match gives no ranges`() {
        assertEquals(emptyList<IntRange>(), KeywordSearch.matchRanges("doodh", listOf("chai")))
        assertEquals(emptyList<IntRange>(), KeywordSearch.matchRanges("doodh", emptyList()))
    }
}
