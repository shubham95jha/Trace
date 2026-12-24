package app.trace.speech

/**
 * How far a transcription is, 0..1 of the whole recording (decision 862). It used to move once per 10-minute window,
 * so anything shorter showed 0 % until it was done.
 *
 * A window has two slow steps. Who speaks when takes about 70 % of the time: a first look at the audio that reports
 * nothing (sherpa-onnx is silent there), then a voiceprint per second of it, which does. Writing the words takes the
 * rest and moves with every piece. The shares are estimates; only how evenly the number climbs depends on them.
 */
internal class TranscriptionProgress(
    private val totalSamples: Long,
    private val windowSamples: Int,
    private val report: (Float) -> Unit,
) {
    private var highest = -1f

    /** Window [w] begins; after an interruption this shows at once what was kept. */
    fun begin(w: Int) = at(w, 0f)

    /** Voiceprint [done] of [total] while finding out who speaks when. */
    fun voices(w: Int, done: Int, total: Int) = at(w, FIRST_LOOK + (WHO - FIRST_LOOK) * done / total.coerceAtLeast(1))

    /** Who speaks when is known; the words are written up to sample [upTo] of the window's [count]. */
    fun words(w: Int, upTo: Int, count: Int) = at(w, WHO + (1 - WHO) * upTo / count.coerceAtLeast(1))

    fun end(w: Int) = at(w, 1f)

    private fun at(w: Int, part: Float) {
        val before = w.toLong() * windowSamples
        val here = minOf(windowSamples.toLong(), totalSamples - before) // the last window is shorter
        val p = ((before + here * part.coerceIn(0f, 1f).toDouble()) / totalSamples.coerceAtLeast(1)).toFloat().coerceIn(0f, 1f)
        if (p <= highest) return // never backwards
        highest = p
        report(p)
    }

    private companion object {
        const val FIRST_LOOK = 0.1f
        const val WHO = 0.7f
    }
}

/**
 * sherpa-onnx calls this from its native code while it works out who speaks when. It looks for a method with exactly
 * this shape, `Integer invoke(int, int, long)`, and would crash Trace without it. A Kotlin lambda doesn't promise to
 * have one, a class like this does, and consumer-rules.pro keeps the release build's shrinker from renaming it.
 * [available] checks it once more on the phone itself.
 */
internal class VoicesCallback(private val onStep: (done: Int, total: Int) -> Unit) : (Int, Int, Long) -> Int {
    override fun invoke(numProcessedChunks: Int, numTotalChunks: Int, arg: Long): Int {
        // An exception must not reach the native code.
        runCatching { onStep(numProcessedChunks, numTotalChunks) }
        return 0
    }

    companion object {
        /** False: diarization runs without progress, as before. */
        val available: Boolean by lazy {
            VoicesCallback::class.java.methods.any { m ->
                m.name == "invoke" && m.returnType == Integer::class.java &&
                    m.parameterTypes.contentEquals(arrayOf(Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Long::class.javaPrimitiveType))
            }
        }
    }
}
