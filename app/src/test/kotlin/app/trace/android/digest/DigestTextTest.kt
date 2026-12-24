package app.trace.android.digest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Decision 821: writing a digest again keeps the lines you added to it. */
class DigestTextTest {
    private val title = "Daily digest · Wed 24 Dec 2026"
    private val first = "$title\n\nA quiet day.\n- Call the bank\n\n#digest"
    private val second = "$title\n\nA busy evening.\n- Call the bank\n- Buy milk\n\n#digest"

    @Test
    fun `an untouched digest is simply replaced`() {
        assertEquals(second, DigestText.rewrite(first, first, edited = false, second))
        assertEquals(second, DigestText.rewrite(first, written = null, edited = false, new = second))
        assertEquals(second, DigestText.rewrite(first, first, edited = true, second))
    }

    @Test
    fun `lines you added stay, above the tag`() {
        val yours = first.replace("- Call the bank", "- Call the bank\nAsk Neha about the tickets") + "\n\nSlept badly"
        assertEquals(
            "$title\n\nA busy evening.\n- Call the bank\n- Buy milk\n\nAsk Neha about the tickets\n\nSlept badly\n\n#digest",
            DigestText.rewrite(yours, first, edited = true, second),
        )
    }

    @Test
    fun `your lines survive a second rewrite too`() {
        val once = DigestText.rewrite("$first\nSlept badly", first, edited = true, second)!!
        val third = "$title\n\nDone.\n\n#digest"
        assertEquals("$title\n\nDone.\n\nSlept badly\n\n#digest", DigestText.rewrite(once, second, edited = true, third))
    }

    @Test
    fun `a line of Gemma's that you corrected counts as yours`() {
        val fixed = first.replace("Call the bank", "Call the HDFC bank")
        assertEquals(true, DigestText.rewrite(fixed, first, edited = true, second)!!.contains("- Call the HDFC bank"))
    }

    @Test
    fun `an edited digest of unknown origin is left alone`() {
        assertNull(DigestText.rewrite("$first\nSlept badly", written = null, edited = true, new = second))
    }
}
