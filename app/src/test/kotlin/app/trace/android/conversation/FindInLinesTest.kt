package app.trace.android.conversation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Decision 852: find inside a conversation. */
class FindInLinesTest {
    private val find = FindInLines(listOf("kal bank jaana hai", "theek hai", "Bank ka loan 6850", "टमाटर भी लाना", "loan ho gaya"))

    @Test
    fun `lines with every word, in any order and any spelling`() {
        assertEquals(listOf(0, 2), find.matches("bank"))
        assertEquals(listOf(2), find.matches("loan bank"))
        assertEquals(listOf(3), find.matches("tamaatar"))
        assertEquals(emptyList<Int>(), find.matches("passport"))
    }

    @Test
    fun `an empty box finds nothing`() {
        assertEquals(emptyList<Int>(), find.matches(""))
        assertEquals(emptyList<Int>(), find.matches("  "))
    }

    @Test
    fun `a search starts at the first match from where you are, else at the top`() {
        assertEquals(2, FindInLines.start(listOf(0, 2, 4), from = 1))
        assertEquals(0, FindInLines.start(listOf(0, 2), from = 3))
        assertNull(FindInLines.start(emptyList(), from = 0))
    }

    @Test
    fun `next and previous go round`() {
        val matches = listOf(0, 2, 4)
        assertEquals(4, FindInLines.step(matches, at = 2, forward = true))
        assertEquals(0, FindInLines.step(matches, at = 4, forward = true))
        assertEquals(4, FindInLines.step(matches, at = 0, forward = false))
        assertEquals("a line that stopped matching", 2, FindInLines.step(matches, at = 1, forward = true))
        assertNull(FindInLines.step(emptyList(), at = 1, forward = true))
    }

    @Test
    fun `the count says which one you are on`() {
        assertEquals("2 of 3", FindInLines.label("bank", listOf(0, 2, 4), 2))
        assertEquals("No matches", FindInLines.label("passport", emptyList(), null))
        assertEquals("", FindInLines.label(" ", emptyList(), null))
    }
}
