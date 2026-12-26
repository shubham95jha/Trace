package app.trace.speech

import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import com.k2fsa.sherpa.onnx.SpeechSegment
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.Closeable
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Makes voiceprints: a few seconds of someone's voice -> 512 numbers (CAM++).
 * Used for "enroll my voice" (DECISIONS.md #62) and inside
 * [ConversationTranscriber]. Small (~30 MB file), loads in well under a second.
 */
class Voiceprints private constructor(
    private val extractor: SpeakerEmbeddingExtractor,
    private val vadConfig: VadModelConfig?,
) : Closeable {

    private val mutex = Mutex()

    @Volatile
    private var closed = false

    /** The voiceprint of [samples] (16 kHz mono), or null if it's too short to say anything. */
    internal fun compute(samples: FloatArray): FloatArray? {
        check(!closed) { "Voiceprints is closed" }
        if (samples.size < Transcriber.SAMPLE_RATE / 2) return null // under 0.5 s: not a voice yet
        val stream = extractor.createStream()
        try {
            stream.acceptWaveform(samples, Transcriber.SAMPLE_RATE)
            stream.inputFinished()
            return if (extractor.isReady(stream)) extractor.compute(stream) else null
        } finally {
            stream.release()
        }
    }

    /**
     * The voiceprint of the speech in [samples], silences cut out first (if a
     * voice detector was loaded) so they don't blur it. Also returns how many
     * seconds of speech it was made from, so enrollment can ask for more.
     */
    suspend fun ofSpeech(samples: FloatArray): Pair<FloatArray?, Double> = mutex.withLock {
        withContext(Dispatchers.Default) {
            val speech = vadConfig?.let { config -> concat(splitAtPauses(samples, config).map { it.samples }) } ?: samples
            compute(speech) to speech.size.toDouble() / Transcriber.SAMPLE_RATE
        }
    }

    /**
     * One speaker's voiceprint in a finished recording (decision 395): the audio of their
     * longest [lines] (start..end, seconds), longest first, up to [maxSeconds] in all; lines
     * shorter than [minLineSeconds] are skipped (too short to say much about a voice). Read
     * from [wav] piece by piece, so an hour-long recording is never loaded whole. Null when
     * there is under 1 s to go on.
     */
    suspend fun ofLines(
        wav: File,
        lines: List<ClosedFloatingPointRange<Double>>,
        maxSeconds: Double = SPEAKER_SECONDS,
        minLineSeconds: Double = 1.0,
    ): FloatArray? = mutex.withLock {
        withContext(Dispatchers.IO) {
            val sr = Transcriber.SAMPLE_RATE
            val data = WavReader.locate(wav)
            var total = 0.0
            val parts = ArrayList<FloatArray>()
            for (line in lines.filter { it.endInclusive - it.start >= minLineSeconds }.sortedByDescending { it.endInclusive - it.start }) {
                if (total >= maxSeconds) break
                val seconds = minOf(line.endInclusive - line.start, maxSeconds - total)
                total += seconds
                parts += WavReader.readRange(wav, data, (line.start.coerceAtLeast(0.0) * sr).toLong(), (seconds * sr).toInt())
            }
            val audio = concat(parts)
            if (audio.size < sr) null else compute(audio)
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        CoroutineScope(Dispatchers.Default).launch { mutex.withLock { extractor.release() } }
    }

    companion object {
        /** How much of one speaker's talk makes their voiceprint in a conversation (as for each window-speaker). */
        const val SPEAKER_SECONDS = 30.0

        /** Loads the voiceprint model; [vadModel] (optional) lets [ofSpeech] cut out silences. */
        suspend fun load(model: File, vadModel: File?, threads: Int = 2): Voiceprints = withContext(Dispatchers.IO) {
            require(model.isFile) { "Missing model file: $model" }
            val extractor = SpeakerEmbeddingExtractor(
                assetManager = null,
                config = SpeakerEmbeddingExtractorConfig(model = model.path, numThreads = threads),
            )
            Voiceprints(extractor, vadModel?.takeIf { it.isFile }?.let { vadConfig(it, maxSpeechSeconds = 20f) })
        }
    }
}

/** Voice-detector settings shared by the conversation code: the same as Note mode's (Transcriber). */
internal fun vadConfig(model: File, maxSpeechSeconds: Float, threshold: Float = 0.5f) = VadModelConfig(
    sileroVadModelConfig = SileroVadModelConfig(
        model = model.path,
        threshold = threshold,
        minSilenceDuration = 0.3f,
        minSpeechDuration = 0.25f,
        maxSpeechDuration = maxSpeechSeconds,
    ),
    sampleRate = Transcriber.SAMPLE_RATE,
    numThreads = 1,
)

/** Runs the voice detector over [samples]; returns the speech pieces (start = sample index). */
internal fun splitAtPauses(samples: FloatArray, config: VadModelConfig): List<SpeechSegment> {
    val vad = Vad(assetManager = null, config = config)
    try {
        val pieces = mutableListOf<SpeechSegment>()
        fun collect() {
            while (!vad.empty()) {
                pieces += vad.front()
                vad.pop()
            }
        }
        val window = config.sileroVadModelConfig.windowSize
        for (start in samples.indices step window) {
            vad.acceptWaveform(samples.copyOfRange(start, minOf(start + window, samples.size)))
            collect()
        }
        vad.flush()
        collect()
        return pieces
    } finally {
        vad.release()
    }
}

internal fun concat(parts: List<FloatArray>): FloatArray {
    val out = FloatArray(parts.sumOf { it.size })
    var at = 0
    for (p in parts) {
        p.copyInto(out, at)
        at += p.size
    }
    return out
}
