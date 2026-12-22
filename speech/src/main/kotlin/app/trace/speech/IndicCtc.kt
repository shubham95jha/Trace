package app.trace.speech

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * IndicConformer decoded by Trace itself, so each word gets a confidence (decisions 540-549, "unsure words").
 *
 * sherpa-onnx runs this model but returns only the text. This is the same work in Kotlin, ported line by line from
 * the PC lab (scripts/transcript-eval/ctc.py, which writes the same words as sherpa-onnx within noise, decision 504):
 * - [fbank]: 80 log-mel features every 10 ms, as sherpa-onnx's kaldi-native-fbank computes them for NeMo models
 *   (25 ms symmetric Hann frames, pre-emphasis 0.97, 512-point FFT power, librosa/Slaney mel bands 0-8 kHz,
 *   frames centred with the audio mirrored at the ends, no dither);
 * - [normalize]: each band minus its mean over the piece, over its standard deviation (the model's per_feature);
 * - [greedy]: the model's best token per output frame (one per 40 ms), repeats merged, blanks dropped;
 * - [words]: tokens joined into words; a word's [ScoredWord.score] is its least sure token's probability.
 * The model itself runs in [OwnIndicConformer] (ONNX Runtime).
 */
object IndicCtc {
    const val SAMPLE_RATE = 16000
    private const val FRAME = 400
    private const val SHIFT = 160
    private const val NFFT = 512
    const val BANDS = 80
    /** One model output frame per 4 feature frames: 40 ms. */
    const val FRAME_SECONDS = SHIFT * 4.0 / SAMPLE_RATE

    /** Words scored below this are underlined (decision 506: 16 % of words marked, 60 % of those really wrong). */
    const val UNSURE_BELOW = 0.3f

    private const val FLOAT_EPS = 1.1920929e-7f

    private val window = FloatArray(FRAME) { (0.5 - 0.5 * cos(2 * PI * it / (FRAME - 1))).toFloat() }
    private val mel: Array<FloatArray> = melBanks()

    /** Log-mel features, [frames][[BANDS]], for 16 kHz audio in -1..1. */
    fun fbank(x: FloatArray): Array<FloatArray> {
        val n = x.size
        val frames = (n + SHIFT / 2) / SHIFT
        if (n == 0 || frames == 0) return emptyArray()
        val re = DoubleArray(NFFT)
        val im = DoubleArray(NFFT)
        val f = FloatArray(FRAME)
        return Array(frames) { i ->
            val start = i * SHIFT + SHIFT / 2 - FRAME / 2
            for (j in 0 until FRAME) {
                var k = start + j
                if (k < 0) k = -k - 1
                if (k >= n) k = 2 * n - 1 - k
                f[j] = x[k.coerceIn(0, n - 1)]
            }
            for (j in 0 until NFFT) {
                re[j] = if (j < FRAME) {
                    val pre = if (j == 0) f[0] - 0.97f * f[0] else f[j] - 0.97f * f[j - 1]
                    (pre * window[j]).toDouble()
                } else 0.0
                im[j] = 0.0
            }
            fft(re, im)
            val out = FloatArray(BANDS)
            for (b in 0 until BANDS) {
                val w = mel[b]
                var s = 0.0
                for (k in w.indices) if (w[k] != 0f) s += w[k] * (re[k] * re[k] + im[k] * im[k])
                out[b] = ln(max(s.toFloat(), FLOAT_EPS))
            }
            out
        }
    }

    /** NeMo per_feature normalisation: (x - mean) / (std with n - 1, + 1e-5), band by band over the piece. */
    fun normalize(feats: Array<FloatArray>): Array<FloatArray> {
        val t = feats.size
        if (t == 0) return feats
        val out = Array(t) { FloatArray(BANDS) }
        for (b in 0 until BANDS) {
            var mean = 0.0
            for (i in 0 until t) mean += feats[i][b]
            mean /= t
            var sq = 0.0
            for (i in 0 until t) sq += (feats[i][b] - mean) * (feats[i][b] - mean)
            val std = if (t < 2) 1.0 else sqrt(sq / (t - 1)) + 1e-5
            for (i in 0 until t) out[i][b] = ((feats[i][b] - mean) / std).toFloat()
        }
        return out
    }

    /** A token of the greedy path: its id, the output frame it starts at, and its best frame's probability. */
    data class Token(val id: Int, val frame: Int, val prob: Float)

    /** Best token per frame over [logprobs] ([frames] x [vocab], row by row), repeats merged, [blank] dropped. */
    fun greedy(logprobs: FloatArray, frames: Int, vocab: Int, blank: Int): List<Token> {
        val out = mutableListOf<Token>()
        var prev = -1
        for (t in 0 until frames) {
            var best = 0
            var bestLp = Float.NEGATIVE_INFINITY
            val row = t * vocab
            for (v in 0 until vocab) if (logprobs[row + v] > bestLp) { bestLp = logprobs[row + v]; best = v }
            if (best != blank) {
                val p = exp(bestLp)
                if (best != prev) out += Token(best, t, p)
                else out[out.lastIndex] = out.last().copy(prob = max(out.last().prob, p))
            }
            prev = best
        }
        return out
    }

    /** A word as the model wrote it, its start (seconds into the piece) and its least sure token's probability. */
    data class ScoredWord(val text: String, val start: Double, val score: Float)

    /** Tokens into words: a token starting with "▁" starts a new word ([vocab] = tokens.txt by id). */
    fun words(tokens: List<Token>, vocab: List<String>): List<ScoredWord> {
        val out = mutableListOf<ScoredWord>()
        for (tok in tokens) {
            val piece = vocab.getOrElse(tok.id) { "" }
            if (piece.startsWith("\u2581") || out.isEmpty()) out += ScoredWord("", tok.frame * FRAME_SECONDS, 1f)
            val w = out.last()
            out[out.lastIndex] = w.copy(text = w.text + piece.replace("\u2581", ""), score = min(w.score, tok.prob))
        }
        return out.filter { it.text.isNotEmpty() }
    }

    /** In-place radix-2 FFT of size [NFFT]. */
    private fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            for (i in 0 until n step len) {
                for (k in 0 until len / 2) {
                    val c = cos(ang * k)
                    val s = sin(ang * k)
                    val a = i + k
                    val b = a + len / 2
                    val tr = re[b] * c - im[b] * s
                    val ti = re[b] * s + im[b] * c
                    re[b] = re[a] - tr; im[b] = im[a] - ti
                    re[a] += tr; im[a] += ti
                }
            }
            len = len shl 1
        }
    }

    /** librosa.filters.mel(sr=16000, n_fft=512, n_mels=80, fmin=0, fmax=8000, htk=False, norm="slaney"). */
    private fun melBanks(): Array<FloatArray> {
        val logStep = ln(6.4) / 27.0
        fun hzToMel(f: Double) = if (f >= 1000.0) 15.0 + ln(f / 1000.0) / logStep else f / (200.0 / 3)
        fun melToHz(m: Double) = if (m >= 15.0) 1000.0 * exp(logStep * (m - 15.0)) else (200.0 / 3) * m
        val bins = NFFT / 2 + 1
        val top = hzToMel(SAMPLE_RATE / 2.0)
        val melF = DoubleArray(BANDS + 2) { melToHz(top * it / (BANDS + 1)) }
        return Array(BANDS) { i ->
            val enorm = 2.0 / (melF[i + 2] - melF[i])
            FloatArray(bins) { k ->
                val hz = k * (SAMPLE_RATE / 2.0) / (bins - 1)
                val lower = (hz - melF[i]) / (melF[i + 1] - melF[i])
                val upper = (melF[i + 2] - hz) / (melF[i + 2] - melF[i + 1])
                (max(0.0, min(lower, upper)) * enorm).toFloat()
            }
        }
    }
}
