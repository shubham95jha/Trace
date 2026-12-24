package app.trace.android.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Decision 824: a recording starts only if it fits, and stops by itself before the phone is full. */
class RecordingSpaceTest {
    private val mb = 1024L * 1024
    private val tenMinutes = 10 * 60_000L

    @Test
    fun `plenty of room gives the usual limit`() {
        assertEquals(tenMinutes, RecordingSpace.longestMs(5_000 * mb, tenMinutes))
    }

    @Test
    fun `little room gives a shorter recording that leaves the reserve`() {
        val free = 60 * mb
        val ms = RecordingSpace.longestMs(free, tenMinutes)!!
        assertEquals(327_680L, ms) // 10 MB at 32 bytes per ms: about 5.5 minutes
        assertEquals(RecordingSpace.RESERVE_BYTES, free - ms * 32)
    }

    @Test
    fun `less than a minute refuses`() {
        assertNull(RecordingSpace.longestMs(51 * mb, tenMinutes))
        assertNull(RecordingSpace.longestMs(0, tenMinutes))
    }
}
