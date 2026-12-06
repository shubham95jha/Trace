package app.trace.android.conversation

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.content.ContextCompat
import app.trace.android.data.ConversationDao
import app.trace.android.data.ConversationSegment
import app.trace.android.data.Note
import app.trace.android.data.NoteType
import app.trace.android.voice.Wav
import app.trace.speech.ConversationTranscriber
import app.trace.speech.SpeechModels
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the conversation recorder is doing (shown on the screens and in the notification). */
sealed interface ConversationRecording {
    data object Idle : ConversationRecording
    data class Active(val startedAt: Long, val elapsedMs: Long, val level: Float) : ConversationRecording
}

/**
 * What the background work (import, transcription) is doing.
 * [message]: why it failed, for IMPORT_FAILED (shown on the screen, because the
 * notification may be hidden when notifications aren't allowed).
 */
data class ConversationWork(
    val phase: Phase = Phase.IDLE,
    val progress: Float? = null,
    val noteId: Long? = null,
    val message: String? = null,
) {
    enum class Phase { IDLE, IMPORTING, IMPORT_FAILED, LOADING_MODELS, TRANSCRIBING, MODELS_MISSING, MODEL_FAILED }
}

/**
 * Progress rounded down to whole percent (0.4567 → 0.45). The decoder reports
 * after every packet, hundreds of times a second; StateFlow skips a value equal
 * to the last one, so rounding means the screens and the notification update at
 * most 100 times per job. Unrounded, Android dropped most notification updates
 * ("rate limit exceeded") and the screen redrew constantly.
 */
internal fun wholePercent(p: Float): Float = (p.coerceIn(0f, 1f) * 100).toInt() / 100f

/**
 * Conversation mode's app-wide hub: recording files, the transcription queue,
 * your voiceprint, and the state the screens show. One per app process
 * (TraceApplication.conversations). The long-running parts happen inside
 * [ConversationService], a foreground service, so they carry on with the
 * screen off (DECISIONS.md #57, #59).
 *
 * Files: `files/voice/conv-<start ms>.wav` (same folder as voice notes, so the
 * existing backup and unused-file clean-up cover them), `.part` while recording.
 * The queue is the database: CONVERSATION notes with transcriptPending = 1.
 */
class Conversations(
    private val context: Context,
    val audioDir: File,
    private val dao: ConversationDao,
    private val models: SpeechModels,
    val voiceprint: VoiceprintStore,
    private val summarizer: ConversationSummarizer = NoSummary,
) {
    private val _recording = MutableStateFlow<ConversationRecording>(ConversationRecording.Idle)
    val recording: StateFlow<ConversationRecording> = _recording.asStateFlow()

    private val _work = MutableStateFlow(ConversationWork())
    val work: StateFlow<ConversationWork> = _work.asStateFlow()

    fun observePending(): Flow<Int> = dao.observePending()

    fun observeSegments(noteId: Long): Flow<List<ConversationSegment>> = dao.observeSegments(noteId)

    fun observeNote(noteId: Long): Flow<Note?> = dao.observeNote(noteId)

    fun modelsMissing(): Boolean = models.missingForConversationMode().isNotEmpty()

    fun enrollmentModelMissing(): Boolean = models.missingForEnrollment().isNotEmpty()

    // ---- Commands from the screens: each starts the service, which does the work ----

    fun startRecording() = send(ConversationService.ACTION_RECORD)

    fun stopRecording() = send(ConversationService.ACTION_STOP)

    fun importAudio(uri: Uri) {
        // Shown at once, so the screen answers the pick even before the service starts.
        _work.value = ConversationWork(ConversationWork.Phase.IMPORTING)
        val started = send(ConversationService.ACTION_IMPORT) {
            data = uri
            // Hands our temporary read access to the picked file on to the service.
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        if (!started) importFailed("Android didn't let Trace start the import. Try again with Trace open.")
    }

    /** Shows why an import failed on the Conversation mode screen, until dismissed or the next work starts. */
    internal fun importFailed(message: String) {
        _work.value = ConversationWork(ConversationWork.Phase.IMPORT_FAILED, message = message)
    }

    /** The screen's OK on a failure message. */
    fun dismissWorkMessage() {
        if (_work.value.phase == ConversationWork.Phase.IMPORT_FAILED) _work.value = ConversationWork()
    }

    /** Transcribes waiting conversations. Starts the service (and its notification) even if none wait. */
    fun kick() = send(ConversationService.ACTION_PROCESS)

    /**
     * Called whenever Trace comes on screen: starts the service only if a
     * conversation is waiting (and the models are there), so opening Trace
     * doesn't flash a notification for nothing.
     */
    suspend fun kickIfPending() {
        if (_recording.value is ConversationRecording.Active) return
        if (_work.value.phase in setOf(ConversationWork.Phase.TRANSCRIBING, ConversationWork.Phase.LOADING_MODELS, ConversationWork.Phase.IMPORTING)) return
        if (dao.pendingCount() == 0) return
        if (modelsMissing()) {
            _work.value = ConversationWork(ConversationWork.Phase.MODELS_MISSING)
            return
        }
        kick()
    }

    private fun send(action: String, configure: Intent.() -> Unit = {}): Boolean = try {
        Log.i(TAG, "Starting the conversation service: $action")
        // startForegroundService: the service promises to show its notification
        // within a few seconds. Allowed while Trace is on screen, or from the
        // notification's own Stop button.
        ContextCompat.startForegroundService(context, Intent(context, ConversationService::class.java).setAction(action).apply(configure))
        true
    } catch (e: IllegalStateException) {
        // Android refuses to start foreground services for apps in the background
        // (ForegroundServiceStartNotAllowedException). Waiting work starts next
        // time Trace is opened.
        Log.w(TAG, "Couldn't start the conversation service ($action)", e)
        false
    }

    // ---- Used by the service ----

    internal fun setRecording(state: ConversationRecording) {
        _recording.value = state
    }

    internal fun setWork(work: ConversationWork) {
        _work.value = work
    }

    fun newRecordingFile(startedAt: Long): File {
        audioDir.mkdirs()
        return File(audioDir, "$PREFIX$startedAt.wav$PART")
    }

    /** Turns a finished recording (or decoded import) into a waiting CONVERSATION note. Null if too short. */
    suspend fun finish(part: File, durationMs: Long, createdAt: Long): Note? {
        if (durationMs < MIN_DURATION_MS) {
            part.delete()
            return null
        }
        val done = File(audioDir, part.name.removeSuffix(PART))
        if (!part.renameTo(done)) {
            Log.e(TAG, "Couldn't rename $part")
            return null // recovered at the next start
        }
        val note = Note(
            text = "",
            createdAt = createdAt,
            type = NoteType.CONVERSATION,
            audioFile = done.name,
            audioDurationMs = durationMs,
            transcriptPending = true,
        )
        return note.copy(id = dao.insert(note))
    }

    /** At app start: conversations cut off by a crash become notes (like voice notes, DECISIONS.md #33). */
    suspend fun recover() {
        val parts = audioDir.listFiles()?.filter { it.name.startsWith(PREFIX) && it.name.endsWith(PART) }.orEmpty()
        for (part in parts) {
            if (_recording.value is ConversationRecording.Active) return // that .part is being written right now
            Log.i(TAG, "Recovering cut-off conversation ${part.name}")
            val startedAt = startTimeOf(part.name) ?: part.lastModified()
            finish(part, Wav.repair(part), startedAt)
        }
    }

    /**
     * Transcribes every waiting conversation, oldest first. Runs inside the
     * service. The models are loaded once for all of them and closed at the end
     * (they hold several hundred MB).
     */
    suspend fun transcribePending() {
        if (dao.pendingCount() == 0) return
        if (modelsMissing()) {
            _work.value = ConversationWork(ConversationWork.Phase.MODELS_MISSING)
            return
        }
        _work.value = ConversationWork(ConversationWork.Phase.LOADING_MODELS)
        val engine = try {
            ConversationTranscriber.load(models)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Loading the conversation models failed", e)
            _work.value = ConversationWork(ConversationWork.Phase.MODEL_FAILED)
            return
        }
        try {
            val me = voiceprint.load()
            while (true) {
                val note = dao.oldestPending() ?: break
                _work.value = ConversationWork(ConversationWork.Phase.TRANSCRIBING, 0f, note.id)
                try {
                    val file = File(audioDir, checkNotNull(note.audioFile) { "Conversation without audio" })
                    val result = engine.transcribe(file, me) { p ->
                        _work.value = ConversationWork(ConversationWork.Phase.TRANSCRIBING, wholePercent(p), note.id)
                    }
                    val rows = ConversationText.toRows(result.segments)
                    Log.i(TAG, "Conversation ${note.id}: ${result.audioSeconds.toInt()} s in ${result.processingMillis} ms, ${result.speakers} speakers")
                    dao.finish(note.id, ConversationText.noteText(rows), rows)
                    summarizer.summarize(rows) // DECISIONS.md #65: null until an LLM exists; nowhere to store it yet
                } catch (e: CancellationException) {
                    throw e // service stopped (time limit, a new recording): stays pending, done again later
                } catch (e: Exception) {
                    Log.e(TAG, "Transcribing conversation ${note.id} failed", e)
                    dao.finish(note.id, "${ConversationText.FAILED_PREFIX} ${e.message ?: e.javaClass.simpleName})", emptyList())
                }
            }
            _work.value = ConversationWork()
        } finally {
            engine.close()
            if (_work.value.phase == ConversationWork.Phase.TRANSCRIBING || _work.value.phase == ConversationWork.Phase.LOADING_MODELS) {
                _work.value = ConversationWork()
            }
        }
    }

    /** Runs the transcription again (e.g. after enrolling your voice). The old text stays until the new one is ready. */
    suspend fun retranscribe(noteId: Long) {
        dao.markPending(noteId)
        kick()
    }

    /** Deletes the conversation and (CASCADE) its segments. Its audio file goes at the next start's clean-up. */
    suspend fun delete(noteId: Long) = dao.deleteNote(noteId)

    companion object {
        private const val TAG = "Trace"
        const val PREFIX = "conv-"
        const val PART = ".part"
        const val MIN_DURATION_MS = 1_000L

        /** Conversation mode records at most 3 hours (~345 MB), then stops and saves by itself. */
        const val MAX_DURATION_MS = 3 * 60 * 60 * 1000L

        /** "conv-1733393712000.wav.part" -> 1733393712000. */
        fun startTimeOf(name: String): Long? =
            if (!name.startsWith(PREFIX)) null else name.removePrefix(PREFIX).substringBefore('.').toLongOrNull()
    }
}
