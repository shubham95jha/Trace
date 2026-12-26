package app.trace.android.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GemmaRoomTest {
    private fun gb(n: Double) = (n * 1024 * 1024 * 1024).toLong()

    @Test
    fun `in the background Gemma is loaded only with room to spare`() {
        assertTrue(GemmaRoom.enough(gb(4.0), low = false, visible = false, loaded = false))
        assertFalse(GemmaRoom.enough(gb(2.0), low = false, visible = false, loaded = false))
    }

    @Test
    fun `the Pixel 9 lying idle or a little busy has room, or summaries and digests would never come`() {
        assertTrue(GemmaRoom.enough(2_630_000L * 1024, low = false, visible = false, loaded = false))
        assertTrue(GemmaRoom.enough(3_199_728L * 1024, low = false, visible = false, loaded = false))
    }

    @Test
    fun `the summary job may load with less on a phone at rest, but never against Android's alarm`() {
        fun atRest(mb: Int, low: Boolean = false) =
            GemmaRoom.enough(mb * 1024L * 1024, low, visible = false, loaded = false, needed = GemmaRoom.NEEDED_AT_REST_BYTES)
        assertTrue("27 Dec, 02:39", atRest(2_224))
        assertTrue("27 Dec, 02:55", atRest(2_030))
        assertFalse("27 Dec, 03:25", atRest(1_608))
        assertFalse(atRest(2_224, low = true))
    }

    @Test
    fun `with Trace on screen only Android's own alarm counts`() {
        assertTrue(GemmaRoom.enough(gb(2.0), low = false, visible = true, loaded = false))
        assertFalse(GemmaRoom.enough(gb(2.5), low = true, visible = true, loaded = false))
    }

    @Test
    fun `a Gemma that is loaded already costs nothing more`() {
        assertTrue(GemmaRoom.enough(gb(0.5), low = true, visible = false, loaded = true))
    }
}
