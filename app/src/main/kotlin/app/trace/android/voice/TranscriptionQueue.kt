package app.trace.android.voice

import android.util.Log
import app.trace.android.data.NoteRepository
import app.trace.android.errors.ErrorLog
import app.trace.android.errors.attempt
import app.trace.speech.SpeechModels
import app.trace.speech.Transcriber
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Transcribes voice notes one after another, oldest first, in the background.
 *
 * The queue itself is the database: every note with `transcriptPending = 1`.
 * Nothing is kept only in memory, so a transcription cut short (app closed,
 * phone restarted) simply happens again on the next [kick], which runs at
 * every app start, after every recording, and after a model import.
 *
 * The model (~540 MB in memory while loaded, DECISIONS.md #29) is loaded on
 * the first note and kept for a minute after the last, so several notes in a
 * row don't each pay the ~2 s load time; then it's closed to free the memory.
 */
class TranscriptionQueue(
    private val appScope: CoroutineScope,
    private val repository: NoteRepository,
    private val models: SpeechModels,
    private val voiceDir: File,
    /** Puts "My fixes" into a new transcript (Conversations.withMyFixes, decision 865). */
    private val myFixes: suspend (String) -> String = { it },
) {
    /** What the queue is doing, for the status line on the notes screen. */
    enum class Status { IDLE, WORKING, MODELS_MISSING, MODEL_FAILED }

    private val _status = MutableStateFlow(Status.IDLE)
    val status: StateFlow<Status> = _status.asStateFlow()

    // Only one run of the loop at a time; a second kick() waits, then finds
    // nothing left (or the note that arrived meanwhile).
    private val mutex = Mutex()
    private var transcriber: Transcriber? = null
    private var unloadJob: Job? = null

    /**
     * Called once at app start: from then on, whenever the number of waiting
     * notes changes and isn't 0 (a new recording, an Undo that brings back a
     * waiting note), the queue runs. Also runs once right away.
     */
    fun start() {
        appScope.launch {
            attempt(ErrorLog.Feature.VOICE_TRANSCRIPTION) {
                repository.observePendingTranscripts().distinctUntilChanged().collect { waiting ->
                    if (waiting > 0) kick()
                }
            }
        }
    }

    /** Transcribes every pending note. Returns at once; the work runs in the app scope. */
    fun kick() {
        appScope.launch {
            mutex.withLock {
                // E.g. the transcript couldn't be saved: the note keeps waiting, and Trace stays open (decision 822).
                attempt(ErrorLog.Feature.VOICE_TRANSCRIPTION, onFailed = { _status.value = Status.IDLE }) { transcribePending() }
            }
        }
    }

    /** New models were imported: drop the loaded one (it may be the old version) and try again. */
    fun modelsChanged() {
        appScope.launch {
            mutex.withLock { unload() }
            kick()
        }
    }

    private suspend fun transcribePending() {
        unloadJob?.cancel()
        if (models.missingForNoteMode().isNotEmpty()) {
            _status.value = Status.MODELS_MISSING // notes stay pending until models are imported
            return
        }
        try {
            while (true) {
                val note = repository.nextPendingTranscript() ?: break
                _status.value = Status.WORKING
                val engine = transcriber ?: try {
                    Transcriber.load(models.hinglishSwift, models.sileroVad).also { transcriber = it }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // A broken model is not the note's fault: leave every note pending.
                    Log.e(TAG, "Loading the speech model failed", e)
                    ErrorLog.caught(ErrorLog.Feature.SPEECH_MODEL_LOAD, e)
                    _status.value = Status.MODEL_FAILED
                    return
                }
                val text = try {
                    val file = File(voiceDir, checkNotNull(note.audioFile) { "Voice note without audio" })
                    engine.transcribeWav(file).text.let { if (it.isBlank()) NO_SPEECH else fixed(it, myFixes) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // A broken or missing audio file: say so in the note rather than
                    // retrying it forever. The text can be edited like any note.
                    Log.e(TAG, "Transcribing note ${note.id} failed", e)
                    ErrorLog.caught(ErrorLog.Feature.VOICE_TRANSCRIPTION, e)
                    "$FAILED_PREFIX ${e.message ?: e.javaClass.simpleName})"
                }
                repository.setTranscript(note.id, text)
            }
            _status.value = Status.IDLE
        } finally {
            // Free the model's memory a minute after the queue runs dry.
            unloadJob = appScope.launch {
                delay(UNLOAD_AFTER_MS)
                mutex.withLock { unload() }
            }
        }
    }

    private fun unload() {
        transcriber?.close()
        transcriber = null
    }

    companion object {
        private const val TAG = "Trace"
        private const val UNLOAD_AFTER_MS = 60_000L

        /** Note text when the recording held no speech the model could hear. */
        const val NO_SPEECH = "(No speech heard in this recording)"
        const val FAILED_PREFIX = "(Couldn't transcribe this recording:"

        /** [text] with [myFixes], or as the model wrote it if they fail: the transcript matters more. */
        internal suspend fun fixed(text: String, myFixes: suspend (String) -> String): String = try {
            myFixes(text)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "My fixes couldn't be applied to a voice note", e)
            ErrorLog.caught(ErrorLog.Feature.VOICE_TRANSCRIPTION, e)
            text
        }
    }
}
