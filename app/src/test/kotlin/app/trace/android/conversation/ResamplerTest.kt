package app.trace.android.conversation

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ResamplerTest {

    private fun sine(freq: Double, rate: Int, seconds: Double) =
        FloatArray((rate * seconds).toInt()) { (0.5 * sin(2 * PI * freq * it / rate)).toFloat() }

    private fun rms(x: FloatArray, skip: Int = 200): Double {
        val part = x.copyOfRange(skip, x.size - skip)
        return sqrt(part.sumOf { it.toDouble() * it } / part.size)
    }

    @Test
    fun lengthFollowsTheRateRatio() {
        val out = Resampler(48_000, 16_000).process(sine(440.0, 48_000, 1.0))
        assertTrue("got ${out.size}", abs(out.size - 16_000) <= 2)
        val up = Resampler(8_000, 16_000).process(sine(440.0, 8_000, 1.0))
        assertTrue("got ${up.size}", abs(up.size - 16_000) <= 2)
    }

    @Test
    fun speechFrequenciesPassHighOnesAreRemoved() {
        // 1 kHz (speech) keeps its level; 12 kHz (can't exist at 16 kHz) must not fold back in as hiss.
        val kept = rms(Resampler(48_000, 16_000).process(sine(1_000.0, 48_000, 1.0)))
        val folded = rms(Resampler(48_000, 16_000).process(sine(12_000.0, 48_000, 1.0)))
        assertEquals(0.5 / sqrt(2.0), kept, 0.02)
        assertTrue("12 kHz leaked through at rms $folded", folded < 0.01)
    }

    @Test
    fun chunkedEqualsWhole() {
        val input = sine(700.0, 44_100, 0.5)
        val whole = Resampler(44_100, 16_000).process(input)
        val r = Resampler(44_100, 16_000)
        val pieces = listOf(0..999, 1000..1000, 1001..4999, 5000 until input.size)
            .map { r.process(input.sliceArray(it)) }
        val joined = pieces.fold(FloatArray(0)) { acc, p -> acc + p }
        assertArrayEquals(whole, joined, 1e-5f)
    }

    @Test
    fun sameRateIsUnchanged() {
        val x = floatArrayOf(0.1f, -0.2f, 0.3f)
        assertArrayEquals(x, Resampler(16_000, 16_000).process(x), 0f)
    }

    @Test
    fun downmixAveragesChannels() {
        assertArrayEquals(floatArrayOf(0.5f, 0f), Resampler.downmix(floatArrayOf(1f, 0f, 0.5f, -0.5f), 2), 1e-6f)
    }

    @Test
    fun toShortsClips() {
        assertArrayEquals(shortArrayOf(32767, -32768, 0), Resampler.toShorts(floatArrayOf(1.2f, -1.5f, 0f)))
    }
}
