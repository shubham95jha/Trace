package app.trace.android.conversation

import app.trace.speech.Romanizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UnsureWordsTest {
    @Test fun scoresRoundTrip() {
        val stored = UnsureWords.encode(listOf(0.98f, 0.214f, 1f))
        assertEquals("[0.98,0.21,1.00]", stored)
        assertEquals(listOf(0.98f, 0.21f, 1f), UnsureWords.decode(stored))
        assertNull(UnsureWords.decode(null))
        assertNull(UnsureWords.decode("[0.5,x]"))
        assertNull(UnsureWords.decode("0.5"))
    }

    @Test fun marksOnlyWordsBelowTheThreshold_inTheShownText() {
        val r = UnsureWords.ranges("क्या इसका स्वाद?", "क्या इसका स्वाद", listOf(0.9f, 0.2f, 0.9f), roman = false)
        assertEquals(listOf(5..8), r)
    }

    @Test fun aWordInsideAnotherIsNotMarked_matrasContinueAWord() {
        // "क" must not match the start of "का" (the vowel sign continues the word).
        assertEquals(listOf(3..3), UnsureWords.ranges("का क", "क", listOf(0.1f), roman = false))
    }

    @Test fun romanLinesAreMarkedToo() {
        val shown = Romanizer.romanize("आज कल")
        val kal = Romanizer.romanize("कल")
        val r = UnsureWords.ranges(shown, "आज कल", listOf(0.9f, 0.1f), roman = true)
        val at = shown.lastIndexOf(kal)
        assertEquals(listOf(at until at + kal.length), r)
    }

    @Test fun mismatchedScoresOrMissingWordsMarkNothing() {
        assertTrue(UnsureWords.ranges("एक दो", "एक दो", listOf(0.1f), roman = false).isEmpty())
        assertTrue(UnsureWords.ranges("2 बजे", "दो बजे", listOf(0.1f, 0.9f), roman = false).isEmpty())
    }
}
