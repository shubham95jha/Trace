package app.trace.speech

import android.util.Log
import com.k2fsa.sherpa.onnx.FastClusteringConfig
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarization
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarizationConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationPyannoteModelConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Turns a recorded conversation (a 16 kHz mono WAV, up to hours long) into
 * Hindi text with speaker labels, entirely on the phone. DECISIONS.md #59-#60.
 *
 * The recording is handled in windows of [WINDOW_SECONDS], so memory stays the
 * same for a 5-minute chat and a 2-hour meeting (one window = 38 MB of
 * samples). In each window:
 *  1. Speaker diarization (pyannote segmentation + CAM++ voiceprints, sherpa-onnx)
 *     says who speaks when, with speaker numbers local to that window.
 *  2. The voice detector cuts the window at pauses into pieces of at most 20 s.
 *  3. IndicConformer Hindi writes each piece's text (Devanagari). With [own] loaded it hears the window twice, cut in
 *     two ways, and the surer words stay ([HeardTwice], decision 974).
 *  4. Each piece gets the window-speaker who talks most during it.
 *  5. Each window-speaker gets one voiceprint from up to 30 s of their speech.
 * Then [SpeakerLabels.link] joins window-speakers that are the same person,
 * marks you as "Me" (if enrolled), and numbers everyone else.
 *
 * Load once, use, close() (it holds several hundred MB while loaded).
 */
class ConversationTranscriber private constructor(
    private val recognizer: OfflineRecognizer,
    private val diarizer: OfflineSpeakerDiarization,
    private val voiceprints: Voiceprints,
    private val vadConfig: VadModelConfig,
    /** The more sensitive detector of the second pass ([HeardTwice]). */
    private val secondVadConfig: VadModelConfig,
    /** Which model writes the words (DECISIONS.md #145). */
    override val language: ConversationLanguage,
    /** Hindi only, when asked for and loaded: IndicConformer run by Trace, words with scores (decisions 540-549). */
    private val own: OwnIndicConformer? = null,
    /** The model files behind the words and speakers, so kept windows of other models are never used. */
    private val modelFiles: List<File> = emptyList(),
) : ConversationEngine {
    /** True when this transcriber gives word scores (the "unsure words" underlines). */
    val scoresWords: Boolean get() = own != null

    private val mutex = Mutex()

    @Volatile
    private var closed = false

    override suspend fun transcribe(
        wav: File,
        me: FloatArray?,
        keep: File?,
        pause: suspend () -> Unit,
        onProgress: (Float) -> Unit,
    ): ConversationTranscript = mutex.withLock {
        check(!closed) { "ConversationTranscriber is closed" }
        withContext(Dispatchers.Default) {
            val startNanos = System.nanoTime()
            val data = WavReader.locate(wav)
            val windowSamples = WINDOW_SECONDS * SR
            val windows = ((data.count + windowSamples - 1) / windowSamples).toInt()

            val kept = keep?.let {
                KeptWindows(it, windowsKey(wav, data.count, language, scoresWords, modelFiles)) { e -> Log.w("Trace", "Couldn't keep or read the finished part of a transcription", e) }
            }
            val progress = TranscriptionProgress(data.count, windowSamples, onProgress)
            val segments = transcribeWindows(windows, kept, me) { w ->
                progress.begin(w)
                pause()
                val pieces = mutableListOf<Piece>()
                val prints = linkedMapOf<WindowSpeaker, FloatArray>()
                val firstHeard = hashMapOf<WindowSpeaker, Double>()
                val samples = WavReader.readRange(wav, data, w.toLong() * windowSamples, windowSamples)
                val offset = w.toDouble() * WINDOW_SECONDS
                val turns = diarize(samples) { done, total -> progress.voices(w, done, total) }.map { Turn(offset + it.start, offset + it.end, WindowSpeaker(w, it.speaker)) }

                // Voiceprint per window-speaker, from their longest turns (up to 30 s).
                for ((speaker, theirs) in turns.groupBy { it.speaker }) {
                    val audio = concat(
                        takeUpTo(theirs.sortedByDescending { it.end - it.start }, VOICEPRINT_SECONDS)
                            .map { slice(samples, it.start - offset, it.end - offset) },
                    )
                    if (audio.size >= SR) voiceprints.compute(audio)?.let { prints[speaker] = it }
                    firstHeard[speaker] = theirs.minOf { it.start }
                }

                if (own != null) {
                    pieces += hearTwice(own, samples, offset, turns, pause, { progress.words(w, it, samples.size) }) { start, sound, index ->
                        val alone = WindowSpeaker(w, OWN_PIECE_BASE + index)
                        voiceprints.compute(sound)?.let {
                            prints[alone] = it
                            firstHeard[alone] = start
                            alone
                        }
                    }
                } else splitAtPauses(samples, vadConfig).forEachIndexed { index, segment ->
                    ensureActive()
                    pause()
                    progress.words(w, segment.start.toInt(), samples.size)
                    val start = offset + segment.start.toDouble() / SR
                    val end = start + segment.samples.size.toDouble() / SR
                    val runs = SpeakerLabels.splitAtSpeakerChanges(start, end, turns)
                    if (runs.size > 1) {
                        // Several speakers in this piece (DECISIONS.md #220, #222).
                        val words = if (language == ConversationLanguage.HINDI) recognizeWithTimes(segment.samples) else null
                        if (words != null) {
                            // IndicConformer: recognise the whole piece as before (the same
                            // words), then hand each word (and its score) to the stretch it starts in.
                            SpeakerLabels.itemsByRun(words.map { it.first to (it.second to it.third) }, start, runs)
                                .forEachIndexed { i, ws ->
                                    if (ws.isEmpty()) return@forEachIndexed
                                    val scores = ws.map { it.second }.takeIf { all -> all.all { it != null } }?.map { it!! }
                                    pieces += Piece(runs[i].start, runs[i].end, runs[i].speaker, ws.joinToString(" ") { it.first }, scores)
                                }
                        } else {
                            // Whisper gives no word times: each stretch is recognised on its own.
                            for (run in runs) {
                                ensureActive()
                                pause()
                                val (text, scores) = recognize(slice(segment.samples, run.start - start, run.end - start))
                                if (text.isNotEmpty()) pieces += Piece(run.start, run.end, run.speaker, text, scores)
                            }
                        }
                        return@forEachIndexed
                    }
                    val (text, scores) = recognize(segment.samples)
                    if (text.isEmpty()) return@forEachIndexed
                    var speaker = SpeakerLabels.mostOverlap(start, end, turns)
                    if (speaker == null && end - start >= 1.0) {
                        // Diarization missed it but it's long enough for a voiceprint
                        // of its own: let the linking step decide who it is.
                        val own = WindowSpeaker(w, OWN_PIECE_BASE + index)
                        voiceprints.compute(segment.samples)?.let {
                            prints[own] = it
                            firstHeard[own] = start
                            speaker = own
                        }
                    }
                    pieces += Piece(start, end, speaker ?: SpeakerLabels.nearest(start, end, turns), text, scores)
                }
                progress.end(w)
                WindowResult(pieces, prints, firstHeard)
            }
            ConversationTranscript(
                segments = segments,
                speakers = segments.map { it.speaker }.filter { it != SpeakerLabels.UNKNOWN }.distinct().size,
                audioSeconds = data.seconds,
                processingMillis = (System.nanoTime() - startNanos) / 1_000_000,
            )
        }
    }

    override suspend fun speakerPrints(wav: File, lines: List<Triple<Double, Double, Int>>): Map<Int, FloatArray> {
        check(!closed) { "ConversationTranscriber is closed" }
        return lines.filter { it.third != SpeakerLabels.ME && it.third != SpeakerLabels.UNKNOWN }
            .groupBy({ it.third }, { it.first..it.second })
            .mapNotNull { (speaker, theirs) -> voiceprints.ofLines(wav, theirs)?.let { speaker to it } }
            .toMap()
    }

    private fun diarize(samples: FloatArray, onStep: (done: Int, total: Int) -> Unit) = try {
        // Under a second there's nobody to tell apart (and the model needs some audio).
        if (samples.size < SR) emptyList()
        else if (VoicesCallback.available) diarizer.processWithCallback(samples, VoicesCallback(onStep)).toList()
        else diarizer.process(samples).toList()
    } catch (e: Exception) {
        Log.w("Trace", "Speaker diarization failed for a window; its pieces get voiceprints of their own", e)
        emptyList()
    }

    /**
     * One window's pieces, heard twice ([HeardTwice]). Both passes treat a piece alike: it's recognised whole, and each word goes to the
     * speaker's stretch it begins in; only the second one is cut at every change of speaker first. [newVoice] gives a speaker of
     * its own to a longer piece of the first pass in which diarization found nobody.
     */
    private suspend fun hearTwice(
        model: OwnIndicConformer,
        samples: FloatArray,
        offset: Double,
        turns: List<Turn<WindowSpeaker>>,
        pause: suspend () -> Unit,
        progress: (upTo: Int) -> Unit,
        newVoice: (start: Double, sound: FloatArray, index: Int) -> WindowSpeaker?,
    ): List<Piece> {
        fun seconds(config: VadModelConfig) = splitAtPauses(samples, config).map { (offset + it.start.toDouble() / SR).let { s -> s to s + it.samples.size.toDouble() / SR } }

        val stretches = List(2) { mutableListOf<HeardTwice.Stretch>() }
        val words = List(2) { mutableListOf<HeardTwice.Word>() }
        for (pass in 0..1) {
            val cuts = if (pass == 0) seconds(vadConfig) else seconds(secondVadConfig).flatMap { (s, e) ->
                SpeakerLabels.splitAtSpeakerChanges(s, e, turns).map { it.start to it.end }.ifEmpty { listOf(s to e) }
            }
            for ((index, cut) in cuts.withIndex()) {
                currentCoroutineContext().ensureActive()
                pause()
                val (start, end) = cut
                progress((samples.size * (pass + (start - offset) * SR / samples.size) / 2).toInt())
                val sound = slice(samples, start - offset, end - offset)
                val heard = model.recognize(sound)
                val runs = SpeakerLabels.splitAtSpeakerChanges(start, end, turns)
                if (runs.size > 1) {
                    val own = runs.map { HeardTwice.Stretch(it.start, it.end, it.speaker) }
                    stretches[pass] += own
                    SpeakerLabels.itemsByRun(heard.map { it.start to it }, start, runs).forEachIndexed { i, theirs ->
                        words[pass] += theirs.map { HeardTwice.Word(start + it.start, it.text, it.score, own[i]) }
                    }
                    continue
                }
                val speaker = SpeakerLabels.mostOverlap(start, end, turns)
                    ?: (if (pass == 0 && heard.isNotEmpty() && end - start >= 1.0) newVoice(start, sound, index) else null)
                    ?: SpeakerLabels.nearest(start, end, turns)
                    // Nobody known here: whoever the first pass found at this moment.
                    ?: stretches[0].firstOrNull { it.start < end && it.end > start }?.speaker
                val whole = HeardTwice.Stretch(start, end, speaker)
                stretches[pass] += whole
                words[pass] += heard.map { HeardTwice.Word(start + it.start, it.text, it.score, whole) }
            }
        }
        return HeardTwice.pieces(HeardTwice.join(words[0], words[1]), stretches[0], stretches[1])
    }

    /** The piece's text, and one score per word when [own] runs it (else null). */
    private fun recognize(piece: FloatArray): Pair<String, List<Float>?> {
        own?.let { o ->
            val words = o.recognize(piece)
            return words.joinToString(" ") { it.text } to words.map { it.score }
        }
        val stream = recognizer.createStream()
        try {
            // Whisper only: its default of 6 tokens per second cut Roman sentences short (see Transcriber).
            if (language == ConversationLanguage.ENGLISH) stream.setOption("max_tokens_per_second", "30")
            stream.acceptWaveform(piece, SR)
            recognizer.decode(stream)
            return recognizer.getResult(stream).text.trim() to null
        } finally {
            stream.release()
        }
    }

    /**
     * Recognises [piece] and returns its words with their start time (seconds into
     * the piece, from the first token of each word; a token starting with a space
     * starts a word). Null if the model gave no usable times.
     */
    private fun recognizeWithTimes(piece: FloatArray): List<Triple<Double, String, Float?>>? {
        own?.let { o -> return o.recognize(piece).map { Triple(it.start, it.text, it.score) } }
        val stream = recognizer.createStream()
        try {
            stream.acceptWaveform(piece, SR)
            recognizer.decode(stream)
            val result = recognizer.getResult(stream)
            if (result.tokens.isEmpty() || result.tokens.size != result.timestamps.size) return null
            return SpeakerLabels.wordsWithTimes(result.tokens.toList(), result.timestamps.map { it.toDouble() })
                .map { Triple(it.first, it.second, null) }
        } finally {
            stream.release()
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        CoroutineScope(Dispatchers.Default).launch {
            mutex.withLock {
                recognizer.release()
                diarizer.release()
                voiceprints.close()
                own?.close()
            }
        }
    }

    companion object {
        private const val SR = Transcriber.SAMPLE_RATE

        /**
         * Diarization's clustering distance (larger = fewer speakers). Replayed on the
         * PC: the 42-min car recording gives its 3 main speakers from 0.75 to 0.9; a
         * 3-min chat of two brothers gives 2 speakers from 0.7 to 0.8 and only "Me"
         * at 0.85 and above. 0.8 is inside both ranges. DECISIONS.md #215.
         */
        const val DIARIZATION_THRESHOLD = 0.8f

        /** Window length. 10 min: long enough for diarization to see each voice many times, 38 MB of samples. */
        const val WINDOW_SECONDS = 600

        /** Speech used for one window-speaker's voiceprint. More adds time, not accuracy. */
        const val VOICEPRINT_SECONDS = 30.0

        /**
         * Raise this when a change makes a window come out differently (cutting, recognising, speakers inside it):
         * an update of Trace then starts a half-done transcription again instead of mixing old and new (decision 860).
         */
        private const val WINDOWS_VERSION = 2

        /** What a kept window depends on. Your voiceprint isn't in it: "Me" is only decided at the end. */
        internal fun windowsKey(wav: File, samples: Long, language: ConversationLanguage, scoresWords: Boolean, modelFiles: List<File>): String =
            (
                listOf(WINDOWS_VERSION, WINDOW_SECONDS, DIARIZATION_THRESHOLD, VOICEPRINT_SECONDS, samples, language.code, scoresWords) +
                    (listOf(wav) + modelFiles).map { "${it.parentFile?.name}/${it.name} ${it.length()} ${it.lastModified()}" }
                ).joinToString("\n")

        /** Window-speaker ids from here on are single pieces diarization didn't cover. */
        private const val OWN_PIECE_BASE = 100_000

        /**
         * Two speakers diarization told apart inside the same window are different
         * people, even if their voiceprints look alike (it had more to go on: who
         * talks when, overlaps). Single pieces it missed may join anyone.
         */
        internal fun separatedByDiarization(a: WindowSpeaker, b: WindowSpeaker): Boolean =
            a.window == b.window && a.id < OWN_PIECE_BASE && b.id < OWN_PIECE_BASE

        /** Turns until about [seconds] of audio is collected. */
        internal fun <K> takeUpTo(turns: List<Turn<K>>, seconds: Double): List<Turn<K>> {
            var total = 0.0
            return turns.takeWhile { turn ->
                val keep = total < seconds
                total += turn.end - turn.start
                keep
            }
        }

        /** Samples between [start] and [end] seconds of [samples], clamped to its ends. */
        internal fun slice(samples: FloatArray, start: Double, end: Double): FloatArray {
            val from = (start * SR).toInt().coerceIn(0, samples.size)
            val to = (end * SR).toInt().coerceIn(from, samples.size)
            return samples.copyOfRange(from, to)
        }

        /** Loads every Conversation-mode model. Takes a few seconds; check [SpeechModels.missingForConversationMode] first. */
        suspend fun load(
            models: SpeechModels,
            language: ConversationLanguage = ConversationLanguage.HINDI,
            threads: Int = 4,
            /** Run IndicConformer through Trace's own decoder for word scores (decisions 540-549); then Hindi is heard twice (974). */
            ownDecoder: Boolean = false,
        ): ConversationTranscriber = withContext(Dispatchers.IO) {
            val missing = models.missingForConversationMode(language)
            require(missing.isEmpty()) { "Missing model files: ${missing.joinToString()}" }

            val modelConfig = when (language) {
                // Same loader as the PC test's from_nemo_ctc (run_test.py).
                ConversationLanguage.HINDI -> OfflineModelConfig(
                    nemo = OfflineNemoEncDecCtcModelConfig(model = models.indicConformer.model.path),
                    tokens = models.indicConformer.tokens.path,
                    numThreads = threads,
                )
                // Exactly Note mode's Whisper settings (Transcriber.load), so English
                // meetings read like voice notes.
                ConversationLanguage.ENGLISH -> OfflineModelConfig(
                    whisper = OfflineWhisperModelConfig(
                        encoder = models.hinglishSwift.encoder.path,
                        decoder = models.hinglishSwift.decoder.path,
                        language = models.hinglishSwift.language,
                        task = "transcribe",
                        tailPaddings = -1,
                    ),
                    tokens = models.hinglishSwift.tokens.path,
                    numThreads = threads,
                )
            }
            val recognizer = OfflineRecognizer(
                assetManager = null,
                config = OfflineRecognizerConfig(
                    featConfig = FeatureConfig(sampleRate = SR, featureDim = 80),
                    modelConfig = modelConfig,
                    decodingMethod = "greedy_search",
                ),
            )
            val diarizer = OfflineSpeakerDiarization(
                assetManager = null,
                config = OfflineSpeakerDiarizationConfig(
                    segmentation = OfflineSpeakerSegmentationModelConfig(
                        pyannote = OfflineSpeakerSegmentationPyannoteModelConfig(model = models.speakerSegmentation.path),
                        numThreads = threads,
                    ),
                    embedding = SpeakerEmbeddingExtractorConfig(model = models.speakerEmbedding.path, numThreads = threads),
                    // Unknown speaker count: the threshold decides (a distance: larger =
                    // fewer speakers). 0.5 was right for the clean public 5-voice clip but
                    // hugely over-split real family audio (room, far-field phone mic): on a
                    // 42-min recording with 4-5 people, the first 10 minutes gave 46
                    // speakers at 0.5, 17 at 0.7, 11 at 0.8, 6 at 0.9, 4 at 1.0
                    // (DECISIONS.md #60). 0.9 then merged two brothers in a 3-min chat into
                    // one speaker, labelled "Me". 0.8 keeps them apart, and the extra
                    // fragments it makes in long recordings are folded back by the
                    // long-recording bar in SpeakerLabels.mainSpeakerCutoff (DECISIONS.md #215-#217).
                    clustering = FastClusteringConfig(numClusters = -1, threshold = DIARIZATION_THRESHOLD),
                    minDurationOn = 0.3f,
                    minDurationOff = 0.5f,
                ),
            )
            val words = if (language == ConversationLanguage.HINDI) models.indicConformer.files else models.hinglishSwift.files
            val files = words + models.sileroVad + models.speakerSegmentation + models.speakerEmbedding
            val voiceprints = Voiceprints.load(models.speakerEmbedding, vadModel = null, threads = 2)
            val own = if (ownDecoder && language == ConversationLanguage.HINDI) {
                try {
                    OwnIndicConformer(models.indicConformer.model, models.indicConformer.tokens, threads).let { o ->
                        if (o.selfCheck()) o else {
                            Log.w("Trace", "Own IndicConformer decoder failed its self-check; sherpa-onnx writes the words")
                            o.close()
                            null
                        }
                    }
                } catch (e: Throwable) {
                    Log.w("Trace", "Own IndicConformer decoder didn't load; sherpa-onnx writes the words (no scores)", e)
                    null
                }
            } else null
            ConversationTranscriber(recognizer, diarizer, voiceprints, vadConfig(models.sileroVad, maxSpeechSeconds = 20f), vadConfig(models.sileroVad, maxSpeechSeconds = 20f, threshold = HeardTwice.SECOND_THRESHOLD), language, own, files)
        }
    }
}

/** What [ConversationTranscriber.transcribe] returns. */
data class ConversationTranscript(
    /** Merged turns, in time order, text as the model wrote it (Devanagari for Hindi, Roman letters for English). */
    val segments: List<LabelledSegment>,
    /** How many different speakers were labelled (Me included). */
    val speakers: Int,
    val audioSeconds: Double,
    val processingMillis: Long,
)
