package app.trace.speech

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI
import kotlin.math.ln
import kotlin.math.sin

class IndicCtcTest {
    /** Same signal as the reference values below, computed by scripts/transcript-eval/ctc.py (numpy). */
    private val signal = FloatArray(4000) {
        (0.3 * sin(2 * PI * 440 * it / 16000) + 0.1 * sin(2 * PI * 1234 * it / 16000) +
            0.05 * sin(2 * PI * 3000 * it / 16000 + 0.5)).toFloat()
    }

    private fun assertBands(expected: DoubleArray, row: FloatArray) {
        intArrayOf(0, 10, 40, 79).forEachIndexed { i, b -> assertEquals("band $b", expected[i], row[b].toDouble(), 2e-3) }
    }

    @Test fun featuresMatchThePcLab() {
        val f = IndicCtc.fbank(signal)
        assertEquals(25, f.size)
        assertBands(doubleArrayOf(-8.9108, -1.0511, -6.4155, -13.2419), f[0])
        assertBands(doubleArrayOf(-15.9424, -0.8453, -15.9424, -15.9424), f[12])
        assertBands(doubleArrayOf(-8.2069, -0.9896, -7.4667, -14.8363), f[24])
        assertBands(doubleArrayOf(-0.2922, 0.2843, -0.2884, -0.2648), IndicCtc.normalize(f)[12])
    }

    @Test fun greedyMergesRepeatsDropsBlanksAndKeepsBestProbability() {
        // vocab: 0 "▁ab", 1 "c", 2 "▁d", 3 blank; frames: 0 0 3 1 1 3 2
        val best = intArrayOf(0, 0, 3, 1, 1, 3, 2)
        val probs = floatArrayOf(0.9f, 0.6f, 0.99f, 0.2f, 0.4f, 0.8f, 0.7f)
        val lp = FloatArray(best.size * 4) { ln(0.001f) }
        best.forEachIndexed { t, v -> lp[t * 4 + v] = ln(probs[t]) }
        val tokens = IndicCtc.greedy(lp, best.size, 4, 3)
        assertEquals(listOf(0, 1, 2), tokens.map { it.id })
        assertEquals(listOf(0, 3, 6), tokens.map { it.frame })
        val words = IndicCtc.words(tokens, listOf("\u2581ab", "c", "\u2581d", "<blk>"))
        assertEquals(listOf("abc", "d"), words.map { it.text })
        assertEquals(0.4f, words[0].score, 1e-4f) // the least sure token ("c", best frame 0.4) decides
        assertEquals(0.7f, words[1].score, 1e-4f)
        assertEquals(0.24, words[1].start, 1e-9)
    }

    @Test fun tooShortGivesNoFeatures() {
        assertEquals(0, IndicCtc.fbank(FloatArray(0)).size)
        assertEquals(1, IndicCtc.fbank(FloatArray(100)).size)
    }
}
