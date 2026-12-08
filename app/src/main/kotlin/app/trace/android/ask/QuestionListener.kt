package app.trace.android.ask

import android.Manifest
import androidx.annotation.RequiresPermission
import app.trace.android.voice.VoiceRecorder
import app.trace.speech.SpeechModels
import app.trace.speech.Transcriber
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The mic button on the Ask screen (decision 293): records a spoken question and turns it
 * into text with the same on-phone speech model voice notes use (Hinglish Swift, which
 * writes English and Hinglish in Roman letters). Nothing leaves the phone.
 *
 * The speech model (~540 MB in memory) is loaded when you tap the mic, while you're still
 * speaking, so its ~2 s load time is hidden; it's freed again right after your words are
 * written down. The recording is a temporary file in the app's private cache, deleted at once.
 *
 * Reuses [VoiceRecorder] (the voice-note recorder) and [Transcriber] unchanged.
 */
class QuestionListener(
    private val models: SpeechModels,
    private val dir: File,
    /** Lives longer than the screen: frees the speech model even if the screen is gone. */
    private val cleanupScope: CoroutineScope,
) {
    private val mutex = Mutex()
    private var transcriber: Transcriber? = null

    @Volatile private var recorder: VoiceRecorder? = null
    @Volatile private var cancelled = false

    /** The speech model voice notes use is imported (reads a few files: call off the main thread). */
    fun available(): Boolean = models.missingForNoteMode().isEmpty()

    /**
     * Records until [stop] (or [MAX_LISTEN_MS]), then returns the words heard: "" if none,
     * null if [cancel] was pressed. [onProgress] gets the time so far and the sound level
     * (0..1) about 10 times a second; [onTranscribing] is called when recording ends.
     */
    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    suspend fun listen(onProgress: (elapsedMs: Long, level: Float) -> Unit, onTranscribing: () -> Unit): String? {
        cancelled = false
        // Start loading the model now, in parallel with the recording.
        val warmUp = cleanupScope.launch(Dispatchers.IO) {
            try {
                engine()
            } catch (e: Exception) {
                // Not reported here: engine() after the recording tries again and reports a failure.
            }
        }
        dir.mkdirs()
        val file = File(dir, "question.wav")
        val rec = VoiceRecorder(file, MAX_LISTEN_MS)
        recorder = rec
        if (cancelled) rec.stop() // cancel() came between the start and here: don't record for a minute
        try {
            rec.run(onProgress)
            if (cancelled) return null
            onTranscribing()
            return engine().transcribeWav(file).text.trim()
        } finally {
            recorder = null
            rec.stop() // harmless if already stopped; the screen calls cancel() when it goes away
            file.delete()
            // Free the model once any load still running has finished (it holds the lock).
            cleanupScope.launch {
                warmUp.join()
                mutex.withLock {
                    transcriber?.close()
                    transcriber = null
                }
            }
        }
    }

    /** Ends the recording; the words are written down and returned by [listen]. */
    fun stop() {
        recorder?.stop()
    }

    /** Ends the recording and throws it away. */
    fun cancel() {
        cancelled = true
        recorder?.stop()
    }

    /**
     * The loaded model, loading it first if needed. The load runs to the end even if the
     * caller is cancelled, and is stored inside the lock, so the clean-up in [listen]
     * always finds it and frees it (a load thrown away half-way would leak ~540 MB).
     */
    private suspend fun engine(): Transcriber = mutex.withLock {
        transcriber ?: withContext(NonCancellable) {
            Transcriber.load(models.hinglishSwift, models.sileroVad).also { transcriber = it }
        }
    }

    companion object {
        /** A spoken question longer than this stops by itself. */
        const val MAX_LISTEN_MS = 60_000L
    }
}
