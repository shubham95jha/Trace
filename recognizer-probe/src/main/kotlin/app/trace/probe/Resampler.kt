package app.trace.probe

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * Converts audio from any sample rate to another (e.g. a 44.1 kHz phone
 * recording to the 16 kHz the speech models need), chunk by chunk, so an
 * hour-long file never has to be in memory at once. Pure Kotlin: ResamplerTest.
 *
 * How: when going down in rate, first a low-pass filter removes everything the
 * lower rate can't represent (above ~7.2 kHz for 16 kHz); skipping that would
 * fold high sounds back down as hiss ("aliasing"). Then each output sample is
 * read between the two nearest input samples (linear interpolation). For speech,
 * whose useful content is below 8 kHz, that's plenty, and it needs no library.
 *
 * Copied from Trace (app/.../conversation/Resampler.kt) so the probe shares no code with Trace.
 *
 * Over: Android's own resampler (not available to apps for files); a library
 * (libsamplerate/soxr are native code); ffmpeg (not on the phone).
 */
class Resampler(private val inRate: Int, private val outRate: Int) {
    init {
        require(inRate > 0 && outRate > 0) { "Bad sample rates $inRate -> $outRate" }
    }

    private val step = inRate.toDouble() / outRate
    private val taps: FloatArray = if (inRate > outRate) lowPass(0.45 * outRate / inRate, TAPS) else floatArrayOf(1f)
    private val history = FloatArray(taps.size - 1) // last raw input samples, for the filter
    private var previous = 0f                        // last filtered sample of the previous chunk
    private var position = 0.0                       // next output sample, in input samples from this chunk's start

    /** Resamples the next [input] chunk; returns as many output samples as it allows so far. */
    fun process(input: FloatArray): FloatArray {
        if (inRate == outRate) return input.copyOf()
        val n = input.size
        if (n == 0) return FloatArray(0)

        // Filter: each output = weighted sum of this input and the ones before it.
        val filtered = FloatArray(n)
        val h = history.size
        for (i in 0 until n) {
            var acc = 0f
            for (k in taps.indices) {
                val j = i - k // index into input; negative = from history
                val x = if (j >= 0) input[j] else history[h + j]
                acc += taps[k] * x
            }
            filtered[i] = acc
        }
        // Keep the newest raw samples for the next chunk's filter.
        if (h > 0) {
            if (n >= h) input.copyInto(history, 0, n - h, n)
            else {
                history.copyInto(history, 0, n, h)
                input.copyInto(history, h - n, 0, n)
            }
        }

        // Interpolate: position -1 is the previous chunk's last sample.
        // A plain FloatArray (not a List<Float>, which would box every sample).
        val out = FloatArray(((n - position) / step).toInt() + 2)
        var count = 0
        while (true) {
            val i = floor(position).toInt()
            if (i + 1 > n - 1) break
            val frac = (position - i).toFloat()
            val a = if (i < 0) previous else filtered[i]
            val b = filtered[i + 1]
            out[count++] = a + (b - a) * frac
            position += step
        }
        position -= n
        previous = filtered[n - 1]
        return out.copyOf(count)
    }

    companion object {
        private const val TAPS = 63

        /** Windowed-sinc low-pass FIR; [cutoff] in cycles per input sample (0..0.5). Taps sum to 1. */
        fun lowPass(cutoff: Double, count: Int): FloatArray {
            val m = (count - 1) / 2.0
            val raw = DoubleArray(count) { k ->
                val x = k - m
                val sinc = if (x == 0.0) 2 * cutoff else sin(2 * PI * cutoff * x) / (PI * x)
                val hamming = 0.54 - 0.46 * cos(2 * PI * k / (count - 1))
                sinc * hamming
            }
            val sum = raw.sum()
            return FloatArray(count) { (raw[it] / sum).toFloat() }
        }

        /** Interleaved multi-channel samples -> mono, by averaging the channels of each frame. */
        fun downmix(interleaved: FloatArray, channels: Int): FloatArray {
            if (channels <= 1) return interleaved
            val frames = interleaved.size / channels
            return FloatArray(frames) { f ->
                var sum = 0f
                for (c in 0 until channels) sum += interleaved[f * channels + c]
                sum / channels
            }
        }

        /** -1..1 floats -> 16-bit samples, clipped (a filter can overshoot slightly). */
        fun toShorts(samples: FloatArray): ShortArray =
            ShortArray(samples.size) { (samples[it] * 32767f).coerceIn(-32768f, 32767f).toInt().toShort() }
    }
}
