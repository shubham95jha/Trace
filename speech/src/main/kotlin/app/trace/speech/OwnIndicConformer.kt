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

    override fun close() = session.close()

    private companion object {
        /** The model's 4x subsampling needs at least this many feature frames. */
        const val MIN_FRAMES = 9
    }
}
