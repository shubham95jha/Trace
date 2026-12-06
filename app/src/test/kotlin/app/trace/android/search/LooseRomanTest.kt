package app.trace.android.search

import app.trace.android.data.Note
import app.trace.android.data.NoteType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decision 150: Roman queries find Devanagari text and other Roman spellings. */
class LooseRomanTest {

    private fun key(text: String) = LooseRoman.key(text).key

    // ---- keys ----

    @Test fun `long vowels and doubled letters fold`() {
        assertEquals("tamatar", key("tamaatar"))
        assertEquals("tamatar", key("Tamatar"))
        assertEquals("thik", key("theek"))
        assertEquals("dudh", key("doodh"))
        assertEquals("acha", key("accha"))
    }

    @Test fun `Devanagari becomes the same key as the Roman spelling`() {
        assertEquals(key("tamatar"), key("टमाटर"))
        assertEquals(key("doodh"), key("दूध"))
        assertEquals(key("theek"), key("ठीक"))
        assertEquals(key("kitab"), key("किताब"))
    }

    @Test fun `w and v, z and j, ph and f, q and k, chh and ch are the same`() {
        assertEquals(key("vala"), key("wala"))
        assertEquals(key("jarur"), key("zaroor"))
        assertEquals(key("fir"), key("phir"))
        assertEquals(key("kila"), key("qila"))
        assertEquals(key("kuch"), key("kuchh"))
        assertEquals(key("chai"), key("chai")) // "ch" itself is untouched
    }

    @Test fun `English loanwords written in Devanagari`() {
        assertEquals(key("bank"), key("बैंक")) // ै + nasal before a consonant → "a"
        assertEquals(key("meeting"), key("मीटिंग"))
        assertEquals(key("doctor").length, 6) // c → k ...
        assertEquals("doktor", key("doctor")) // ... but डॉक्टर gives "doktar": not equal (known limit, decision 152)
    }

    @Test fun `digits are kept as they are, Devanagari digits become ASCII`() {
        assertEquals("100", key("100"))
        assertEquals("100", key("१००"))
    }

    @Test fun `nukta in either Unicode form`() {
        assertEquals(key("क़िला"), key("क़िला")) // क़िला both ways
    }

    // ---- highlights ----

    @Test fun `a loose match highlights the whole Devanagari word in the original text`() {
        val text = "आज टमाटर लाने हैं"
        val ranges = LooseRoman.matchRanges(text, listOf("tamatar"))
        assertEquals(listOf(3..7), ranges)
        assertEquals("टमाटर", text.substring(3, 8))
    }

    @Test fun `a loose Roman match highlights exactly the matched letters`() {
        val text = "kal tamaatar lena"
        val ranges = LooseRoman.matchRanges(text, listOf("tamatar"))
        assertEquals(listOf(4..11), ranges)
        assertEquals("tamaatar", text.substring(4, 12))
    }

    @Test fun `no loose match means no ranges`() {
        assertEquals(emptyList<IntRange>(), LooseRoman.matchRanges("आज आलू लाने हैं", listOf("tamatar")))
    }

    // ---- NoteMatcher ----

    private fun note(id: Long, text: String, summary: String? = null) =
        Note(id = id, text = text, createdAt = id, type = NoteType.TEXT, summary = summary)

    private val notes = listOf(
        note(5, "टमाटर 2 kg, प्याज़ 1 kg"),                   // screenshot OCR style
        note(4, "[00:12] Me: kal tamaatar aur aaloo lena hai"), // romanized conversation
        note(3, "Buy tomatoes"),
        note(2, "Meeting at 10", summary = "Talked about the bank loan"),
        note(1, "100% done"),
    )

    private fun ids(vararg words: String) = NoteMatcher().search(notes, words.toList()).map { it.id }

    @Test fun `tamatar finds the Devanagari note and the other spelling, not the English word`() {
        assertEquals(listOf(5L, 4L), ids("tamatar"))
    }

    @Test fun `every word must match, each exactly or loosely`() {
        assertEquals(listOf(5L), ids("tamatar", "kg"))
        assertEquals(listOf(4L), ids("tamatar", "aalu"))
        assertEquals(emptyList<Long>(), ids("tamatar", "tomatoes"))
    }

    @Test fun `exact matching still works as before, including the summary`() {
        assertEquals(listOf(3L), ids("TOMATO"))
        assertEquals(listOf(2L), ids("loan"))
        assertEquals(listOf(1L), ids("100%"))
    }

    @Test fun `no words means every note, in the same order`() {
        assertEquals(listOf(5L, 4L, 3L, 2L, 1L), ids())
    }

    @Test fun `an edited note is matched by its new text, not a cached key`() {
        val matcher = NoteMatcher()
        assertEquals(listOf(5L, 4L), matcher.search(notes, listOf("tamatar")).map { it.id })
        val edited = notes.map { if (it.id == 5L) it.copy(text = "आलू 2 kg") else it }
        assertEquals(listOf(4L), matcher.search(edited, listOf("tamatar")).map { it.id })
        assertTrue(matcher.search(edited, listOf("alu")).any { it.id == 5L })
        assertFalse(matcher.search(edited, listOf("pyaj")).any { it.id == 5L })
    }
}
