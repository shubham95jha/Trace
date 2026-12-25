package app.trace.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LongTextsTest {
    private val long = "ek lambi baat ".repeat(6_000) // 84,000 letters

    @Test
    fun `a long note takes almost no room in Android's saved state, and is all there after turning the phone`() {
        val versions = listOf(long, "$long.", "$long!", long)
        val saved = versions.map(LongTexts::save)
        assertTrue("${saved.sumOf { it.length }} letters", saved.sumOf { it.length } < 200)
        assertEquals(versions, saved.map(LongTexts::restore))
    }

    @Test
    fun `a usual note is saved as it is`() {
        for (text in listOf("", "Buy milk", "#work t", "t")) assertEquals(text, LongTexts.restore(LongTexts.save(text)))
        assertTrue(LongTexts.save("Buy milk").endsWith("Buy milk"))
    }

    @Test
    fun `after Android ended Trace a long text is gone, and the page starts from the saved note`() {
        assertNull(LongTexts.restore("#1"))
    }
}
