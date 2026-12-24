package app.trace.android.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GemmaRoomTest {
    private fun gb(n: Double) = (n * 1024 * 1024 * 1024).toLong()

    @Test
    fun `in the background Gemma is loaded only with room to spare`() {
        assertTrue(GemmaRoom.enough(gb(4.0), low = false, visible = false, loaded = false))
        assertFalse(GemmaRoom.enough(gb(2.5), low = false, visible = false, loaded = false))
    }

    @Test
    fun `with Trace on screen only Android's own alarm counts`() {
        assertTrue(GemmaRoom.enough(gb(2.5), low = false, visible = true, loaded = false))
        assertFalse(GemmaRoom.enough(gb(2.5), low = true, visible = true, loaded = false))
    }

    @Test
    fun `a Gemma that is loaded already costs nothing more`() {
        assertTrue(GemmaRoom.enough(gb(0.5), low = true, visible = false, loaded = true))
    }
}
