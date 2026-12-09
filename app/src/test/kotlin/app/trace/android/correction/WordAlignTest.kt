package app.trace.android.correction

import app.trace.android.correction.WordAlign.Op
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decisions 160 and 162: lining up the model's words with corrected ones. */
class WordAlignTest {

    private fun ops(from: String, to: String) = WordAlign.align(WordAlign.words(from), WordAlign.words(to)).map { it.op }

    @Test fun `loose spellings and Devanagari are the same word`() {
        assertEquals(WordAlign.key("kal"), WordAlign.key("कल"))
        assertEquals(WordAlign.key("tamaatar"), WordAlign.key("tamatar"))
        assertEquals(WordAlign.key("payment"), WordAlign.key("pement"))
        assertEquals(WordAlign.key("toh"), WordAlign.key("to"))
        assertEquals(WordAlign.key("hum"), WordAlign.key("हम"))
        assertEquals(WordAlign.key("hai"), WordAlign.key("he"))   // decision 172
        assertEquals(WordAlign.key("है"), WordAlign.key("he"))
        assertEquals(WordAlign.key("nahi"), WordAlign.key("nhi"))
        assertEquals(WordAlign.key("नहीं"), WordAlign.key("nhi"))
    }

    @Test fun `near misses are small spelling steps with the same ends`() {
        assertTrue(WordAlign.near(WordAlign.key("seet"), WordAlign.key("sheet")))
        assertTrue(WordAlign.near(WordAlign.key("phaainal"), WordAlign.key("final")))
        assertFalse(WordAlign.near(WordAlign.key("ki"), WordAlign.key("ka")))
        assertFalse(WordAlign.near(WordAlign.key("char"), WordAlign.key("chhah")))
        assertFalse(WordAlign.near(WordAlign.key("hai"), WordAlign.key("ha")))
    }

    @Test fun `a word whose key is empty is never near and doesn't crash`() {
        // "अः" (an "ah!") folds to an empty key; a new speech model wrote it and the alignment threw (#351).
        assertFalse(WordAlign.near("", "final"))
        assertFalse(WordAlign.near("final", ""))
        assertEquals(listOf(Op.SAME, Op.CHANGED, Op.SAME), ops("ek अः ka", "ek mehndi ka"))
    }

    @Test fun `identical text is all same`() {
        assertEquals(List(4) { Op.SAME }, ops("kal meeting hai na", "kal meeting hai na"))
    }

    @Test fun `a changed word, an added word and a dropped word`() {
        assertEquals(listOf(Op.SAME, Op.CHANGED, Op.SAME), ops("ek divaali ka", "ek mehndi ka"))
        assertEquals(listOf(Op.SAME, Op.ADDED, Op.SAME), ops("ek ka", "ek mehndi ka"))
        assertEquals(listOf(Op.SAME, Op.LEFT_OUT, Op.SAME), ops("ek bhi ka", "ek ka"))
        assertEquals(listOf(Op.SAME, Op.NEAR, Op.SAME), ops("vo seet mein", "vo sheet mein"))
    }

    @Test fun `unclear swallows any number of model words for free`() {
        val steps = WordAlign.align(WordAlign.words("ek eksapes gesles phand ka"), WordAlign.words("ek [unclear] ka"))
        assertEquals(listOf(Op.SAME, Op.UNCLEAR, Op.SAME), steps.map { it.op })
        assertEquals(1, steps[1].from)
        assertEquals(3, steps[1].fromEnd)
        assertEquals(listOf(Op.SAME, Op.UNCLEAR, Op.SAME), ops("ek ka", "ek [unclear] ka"))
    }

    @Test fun `every word appears exactly once`() {
        val from = WordAlign.words("ye sabse la sande ko vahi kaam karte hai vo seet mein")
        val to = WordAlign.words("ye sab Sunday ko wahi kaam karte hain wo sheet mein [unclear]")
        val steps = WordAlign.align(from, to)
        assertEquals(from.indices.toList(), steps.filter { it.from >= 0 }.flatMap { it.from..it.fromEnd })
        assertEquals(to.indices.toList(), steps.filter { it.to >= 0 }.map { it.to })
    }

    @Test fun `punctuation is not a word`() {
        assertEquals(listOf("kal", "meeting", "hai", "[unclear]"), WordAlign.words("kal, meeting hai? [unclear]."))
    }
}
