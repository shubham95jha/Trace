package app.trace.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decision 862: the percentage moves inside a 10-minute window too. */
class TranscriptionProgressTest {
    private val seen = ArrayList<Float>()

    private fun window(p: TranscriptionProgress, w: Int, samples: Int) {
        p.begin(w)
        for (i in 1..100) p.voices(w, i, 100)
        for (i in 0 until samples step samples / 50) p.words(w, i, samples)
        p.end(w)
    }

    @Test
    fun `a recording shorter than one window moves all the way`() {
        val p = TranscriptionProgress(3_000, 10_000) { seen += it }
        window(p, 0, 3_000)
        assertEquals(0f, seen.first(), 0f)
        assertEquals(1f, seen.last(), 0f)
        assertTrue("no jumps over 11 %", seen.zipWithNext().all { (a, b) -> b > a && b - a < 0.11f })
    }

    @Test
    fun `several windows, the last one short - it never goes back, and 100 % only at the end`() {
        val p = TranscriptionProgress(25_000, 10_000) { seen += it }
        window(p, 0, 10_000)
        assertEquals(0.4f, seen.last(), 1e-6f)
        window(p, 1, 10_000)
        assertEquals(0.8f, seen.last(), 1e-6f)
        window(p, 2, 5_000)
        assertEquals(1f, seen.last(), 0f)
        assertTrue(seen.zipWithNext().all { (a, b) -> b > a })
        assertEquals(1, seen.count { it == 1f })
    }

    @Test
    fun `after an interruption it starts at what was kept`() {
        TranscriptionProgress(25_000, 10_000) { seen += it }.begin(2)
        assertEquals(listOf(0.8f), seen)
    }

    @Test
    fun `the native code finds the method it calls`() {
        assertTrue(VoicesCallback.available)
        var got = 0 to 0
        assertEquals(0, VoicesCallback { done, total -> got = done to total }.invoke(3, 9, 0L))
        assertEquals(3 to 9, got)
        assertEquals("an error stays out of the native code", 0, VoicesCallback { _, _ -> error("x") }.invoke(1, 2, 0L))
    }
}
