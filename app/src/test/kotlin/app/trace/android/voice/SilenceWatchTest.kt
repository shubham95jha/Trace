package app.trace.android.voice

import org.junit.Assert.assertEquals
import org.junit.Test

/** When a recording counts as "the microphone gives nothing" (decision 875). */
class SilenceWatchTest {
    private val told = ArrayList<Long?>()
    private val watch = SilenceWatch({ told += it })

    /** [ms] of audio, in the 100 ms pieces VoiceRecorder reads. */
    private fun play(ms: Int, sample: (Int) -> Int) = repeat(ms / 100) {
        watch.heard(ShortArray(1600) { i -> sample(i).toShort() })
    }

    @Test
    fun `a phone call in the middle is told once, with where it began, and once when it's over`() {
        play(10_000) { it % 7 - 3 }
        play(60_000) { 0 }
        assertEquals(listOf<Long?>(9_999), told) // the last sample of the sound happens to be the first zero
        play(1_000) { it % 7 - 3 }
        assertEquals(listOf(9_999L, null), told)
    }

    @Test
    fun `silent from the very start`() {
        play(2_900) { 0 }
        assertEquals(emptyList<Long?>(), told)
        play(100) { 0 }
        assertEquals(listOf<Long?>(0), told)
    }

    @Test
    fun `a quiet room is not silence`() {
        play(60_000) { if (it == 800) 1 else 0 } // one sample in 1,600 moves by the smallest step
        assertEquals(emptyList<Long?>(), told)
    }

    @Test
    fun `a short dropout is not told, and two of them don't add up`() {
        repeat(3) {
            play(2_500) { 0 }
            play(100) { 5 }
        }
        assertEquals(emptyList<Long?>(), told)
    }

    @Test
    fun `a second call is told again`() {
        repeat(2) {
            play(1_000) { 5 }
            play(4_000) { 0 }
        }
        assertEquals(listOf(1_000L, null, 6_000L), told)
    }

    @Test
    fun `only the samples that were read count, not the rest of the buffer`() {
        repeat(40) { watch.heard(ShortArray(1600) { i -> if (i < 1000) 0 else 9 }, count = 1000) }
        assertEquals(emptyList<Long?>(), told) // 40 x 1000 samples = 2.5 s
        repeat(8) { watch.heard(ShortArray(1600) { i -> if (i < 1000) 0 else 9 }, count = 1000) }
        assertEquals(listOf<Long?>(0), told)
    }
}
