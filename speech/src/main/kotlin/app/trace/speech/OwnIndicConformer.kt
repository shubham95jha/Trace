package app.trace.speech

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.Closeable
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer

/**
 * IndicConformer run by Trace through ONNX Runtime, so its words come with scores (decisions 540-549). Same model
 * file sherpa-onnx loads; the features and decoding are [IndicCtc]. Off unless [ConversationTranscriber.load] is
 * asked for it; if this fails to load, the transcriber keeps sherpa-onnx (no scores, no underlines).
 */
class OwnIndicConformer(model: File, tokens: File, threads: Int) : Closeable {
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession = env.createSession(
        model.path,
        OrtSession.SessionOptions().apply { setIntraOpNumThreads(threads) },
    )
    private val vocab: List<String> = tokens.readLines().filter { it.isNotBlank() }
        .map { it.substring(0, it.lastIndexOf(' ')) to it.substring(it.lastIndexOf(' ') + 1).trim().toInt() }
        .sortedBy { it.second }.map { it.first }
    /** NeMo puts the blank last (5632 for the Hindi model). */
    private val blank = vocab.lastIndex

    /** Words of one piece (16 kHz, -1..1) with their start times and scores; empty for under ~0.1 s. */
    fun recognize(samples: FloatArray): List<IndicCtc.ScoredWord> {
        val feats = IndicCtc.normalize(IndicCtc.fbank(samples))
        if (feats.size < MIN_FRAMES) return emptyList()
        val t = feats.size
        val buf = FloatBuffer.allocate(IndicCtc.BANDS * t)
        for (b in 0 until IndicCtc.BANDS) for (i in 0 until t) buf.put(feats[i][b])
        buf.rewind()
        OnnxTensor.createTensor(env, buf, longArrayOf(1, IndicCtc.BANDS.toLong(), t.toLong())).use { audio ->
            OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(t.toLong())), longArrayOf(1)).use { length ->
                session.run(mapOf("audio_signal" to audio, "length" to length)).use { result ->
                    val out = result.get("logprobs").get() as OnnxTensor
                    val shape = out.info.shape
                    val fb = out.floatBuffer
                    val lp = FloatArray(fb.remaining()).also { fb.get(it) }
                    return IndicCtc.words(IndicCtc.greedy(lp, shape[1].toInt(), shape[2].toInt(), blank), vocab)
                }
            }
        }
    }

    /**
     * Load-time check: a public-domain sentence (Common Voice Hindi, CC0, bundled as selfcheck-hi.pcm) must come
     * out as sherpa-onnx writes it, at most one word off. If not, something in this path is wrong on this phone and
     * the transcriber keeps sherpa-onnx. About 0.3 s.
     */
    fun selfCheck(): Boolean {
        val bytes = OwnIndicConformer::class.java.getResourceAsStream(SELF_CHECK_CLIP)?.use { it.readBytes() } ?: return false
        return selfCheckPasses(recognize(pcmToFloats(bytes)).map { it.text })
    }

    override fun close() = session.close()

    companion object {
        /** The model's 4x subsampling needs at least this many feature frames. */
        private const val MIN_FRAMES = 9

        /** From the root ("/"), not next to this class: release builds rename the class, and then the clip isn't found. */
        const val SELF_CHECK_CLIP = "/app/trace/speech/selfcheck-hi.pcm"

        /** What sherpa-onnx (and this decoder, on the PC) writes for the self-check clip. */
        const val SELF_CHECK_TEXT = "क्या इसका स्वाद अच्छा है"

        fun selfCheckPasses(words: List<String>): Boolean {
            val want = SELF_CHECK_TEXT.split(" ")
            // Longest run of the expected words found in order (one may be wrong or missing).
            val lcs = Array(want.size + 1) { IntArray(words.size + 1) }
            for (i in want.indices) for (j in words.indices) {
                lcs[i + 1][j + 1] = if (want[i] == words[j]) lcs[i][j] + 1 else maxOf(lcs[i][j + 1], lcs[i + 1][j])
            }
            return lcs[want.size][words.size] >= want.size - 1 && words.size <= want.size + 1
        }

        /** 16-bit little-endian mono samples to -1..1. */
        fun pcmToFloats(bytes: ByteArray) = FloatArray(bytes.size / 2) { i ->
            ((bytes[2 * i].toInt() and 0xff) or (bytes[2 * i + 1].toInt() shl 8)).toShort() / 32768f
        }
    }
}
