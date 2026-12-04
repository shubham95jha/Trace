package app.trace.speech

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.SpeechSegment
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import com.k2fsa.sherpa.onnx.VersionInfo
import java.io.Closeable
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Turns 16 kHz mono speech into text, entirely on the phone.
 *
 * A clip goes through the same steps, with the same settings, as the PC test
 * (speech-test/run_test.py), so its results carry over:
 *  1. Silero VAD cuts the audio at pauses into pieces of at most 20 s and drops
 *     the silence. Whisper models can't take more than 30 s at once, and cutting
 *     at pauses never splits a word.
 *  2. Whisper (Hinglish Swift) transcribes each piece.
 *  3. The pieces' text is joined with spaces.
 *
 * Loading takes a moment and holds a few hundred MB of memory, so load once,
 * reuse for many clips, and close() when done:
 *
 *     val transcriber = Transcriber.load(models.hinglishSwift, models.sileroVad)
 *     val transcript = transcriber.transcribeWav(file)
 *     transcriber.close()
 *
 * `private constructor`: nobody outside can call `Transcriber(...)`. Loading is
 * slow and must happen off the main thread, and a constructor can't be a
 * suspend function, so the only way in is the suspend `load()` below.
 * `: Closeable` = Java's `implements Closeable`, so `use { }` works on it.
 */
class Transcriber private constructor(
    private val recognizer: OfflineRecognizer,
    private val vadConfig: VadModelConfig,
) : Closeable {

    // One transcription at a time: sherpa-onnx doesn't promise that one recognizer
    // can decode on several threads at once, and the CPU cores are busy anyway.
    // A Mutex is the coroutine version of `synchronized`: a second caller waits by
    // suspending instead of blocking a thread.
    private val mutex = Mutex()

    // @Volatile (Java's `volatile`): a write on one thread is seen at once by others.
    @Volatile
    private var closed = false

    /** Transcribes [samples]: 16 kHz mono, values between -1 and 1. */
    suspend fun transcribe(samples: FloatArray): Transcript = mutex.withLock {
        check(!closed) { "Transcriber is closed" }
        // Dispatchers.Default = background threads meant for CPU-heavy work, so the
        // screen stays responsive while the model runs.
        withContext(Dispatchers.Default) {
            val startNanos = System.nanoTime()
            val segments = splitAtPauses(samples).map { piece ->
                Segment(
                    startSeconds = piece.start.toDouble() / SAMPLE_RATE,
                    endSeconds = (piece.start + piece.samples.size).toDouble() / SAMPLE_RATE,
                    text = recognize(piece.samples),
                )
            }
            Transcript(
                text = segments.map { it.text }.filter { it.isNotEmpty() }.joinToString(" "),
                segments = segments,
                audioSeconds = samples.size.toDouble() / SAMPLE_RATE,
                processingMillis = (System.nanoTime() - startNanos) / 1_000_000,
            )
        }
    }

    /** Reads a 16 kHz mono 16-bit WAV file (see [WavReader]) and transcribes it. */
    suspend fun transcribeWav(file: File): Transcript {
        // Dispatchers.IO = threads meant for waiting on disk or network.
        val samples = withContext(Dispatchers.IO) { WavReader.read(file) }
        return transcribe(samples)
    }

    /**
     * Frees the model's memory. Never blocks: if a transcription is running, the
     * memory is freed right after it finishes. Freeing it in the middle would
     * crash the app, because the native code would read memory that's gone.
     */
    override fun close() {
        if (closed) return
        closed = true
        // A one-off background job: wait for the lock (any running transcription
        // to finish), then free the native memory.
        CoroutineScope(Dispatchers.Default).launch {
            mutex.withLock { recognizer.release() }
        }
    }

    /** Runs the voice-activity detector over the whole clip; returns the speech pieces. */
    private fun splitAtPauses(samples: FloatArray): List<SpeechSegment> {
        // A fresh detector per clip: it keeps state between calls, and creating one
        // takes a few milliseconds.
        val vad = Vad(assetManager = null, config = vadConfig)
        try {
            val pieces = mutableListOf<SpeechSegment>()

            // A function inside a function, visible only here.
            fun collectFinishedPieces() {
                while (!vad.empty()) {
                    pieces += vad.front() // `+=` on a list = add()
                    vad.pop()
                }
            }

            // Feed the audio in the small windows the detector works on (512 samples = 32 ms).
            val window = vadConfig.sileroVadModelConfig.windowSize
            for (start in samples.indices step window) {
                vad.acceptWaveform(samples.copyOfRange(start, minOf(start + window, samples.size)))
                collectFinishedPieces()
            }
            vad.flush() // the clip may end mid-speech: hand over that last piece too
            collectFinishedPieces()
            return pieces
        } finally {
            vad.release() // free native memory now, not whenever the garbage collector runs
        }
    }

    /** Transcribes one piece of speech (at most 20 s). */
    private fun recognize(piece: FloatArray): String {
        val stream = recognizer.createStream()
        try {
            // Whisper stops after 6 text tokens per second of audio by default.
            // Roman Hinglish splits into many small tokens, so in the PC test that
            // cut sentences short. 30 is what the PC test used.
            stream.setOption("max_tokens_per_second", "30")
            stream.acceptWaveform(piece, SAMPLE_RATE)
            recognizer.decode(stream)
            return recognizer.getResult(stream).text.trim()
        } finally {
            stream.release()
        }
    }

    // `companion object` = the Java statics of this class.
    companion object {
        /** Samples per second the models expect. */
        const val SAMPLE_RATE = 16_000

        /** Versions of the native engine, e.g. for a debug screen. Loads the native library. */
        val engineVersion: String
            get() = "sherpa-onnx ${VersionInfo.version} (${VersionInfo.gitSha1.take(7)}), " +
                "onnxruntime ${VersionInfo.onnxruntimeVersion}"

        /**
         * Loads [model] and the voice-activity detector [vadModel] into memory.
         * Takes a moment: call it once and reuse the Transcriber.
         *
         * [threads] = CPU threads Whisper uses. 4 is what the phone speed test in
         * DECISIONS.md #7 used. `threads: Int = 4` is a default value: callers
         * may leave it out.
         */
        suspend fun load(model: WhisperModel, vadModel: File, threads: Int = 4): Transcriber =
            withContext(Dispatchers.IO) {
                val missing = (model.files + vadModel).filterNot { it.isFile }
                require(missing.isEmpty()) { "Missing model files: ${missing.joinToString()}" }

                val config = OfflineRecognizerConfig(
                    featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                    modelConfig = OfflineModelConfig(
                        whisper = OfflineWhisperModelConfig(
                            encoder = model.encoder.path,
                            decoder = model.decoder.path,
                            language = model.language,
                            task = "transcribe", // write what was said ("translate" = into English)
                            // -1 = the engine's own default, as in the PC test.
                            // (The Kotlin API would otherwise send 1000.)
                            tailPaddings = -1,
                        ),
                        tokens = model.tokens.path,
                        numThreads = threads,
                    ),
                    decodingMethod = "greedy_search", // take the likeliest token each step
                )
                val vadConfig = VadModelConfig(
                    sileroVadModelConfig = SileroVadModelConfig(
                        model = vadModel.path,
                        threshold = 0.5f,          // how sure (0..1) it must be that a window is speech
                        minSilenceDuration = 0.3f, // a pause this long (seconds) ends a piece
                        minSpeechDuration = 0.25f, // shorter sounds are ignored
                        maxSpeechDuration = 20f,   // longer speech is cut here, under Whisper's 30 s limit
                    ),
                    sampleRate = SAMPLE_RATE,
                    numThreads = 1,
                )
                // assetManager = null: read the model from a file path, not from inside the APK.
                Transcriber(OfflineRecognizer(assetManager = null, config = config), vadConfig)
            }
    }
}

/** What [Transcriber.transcribe] returns. */
data class Transcript(
    /** All pieces' text joined with spaces. */
    val text: String,
    val segments: List<Segment>,
    /** Length of the whole clip, silence included. */
    val audioSeconds: Double,
    /** Time spent finding speech and transcribing it (not reading the file). */
    val processingMillis: Long,
) {
    /** Times faster than real time: 3.0 means a 60 s clip takes 20 s. */
    val speedFactor: Double
        get() = if (processingMillis == 0L) 0.0 else audioSeconds * 1000 / processingMillis
}

/** One piece of speech between pauses, and where it sits in the clip. */
data class Segment(val startSeconds: Double, val endSeconds: Double, val text: String)
