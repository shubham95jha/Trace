package app.trace.android.voice

import android.Manifest
import android.util.Log
import androidx.annotation.RequiresPermission
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.trace.android.TraceApplication
import app.trace.android.data.NoteRepository
import app.trace.android.errors.ErrorLog
import app.trace.android.errors.attempt
import app.trace.speech.SpeechModels
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The recorder's state, as the screen shows it. */
sealed interface RecorderState {
    data object Idle : RecorderState
    /** [maxMs]: when it stops by itself (10 minutes, or less when the phone is nearly full). */
    data class Recording(val elapsedMs: Long, val level: Float, val maxMs: Long) : RecorderState
}

/** Status line above the input bar (null = nothing to say). */
sealed interface TranscriptStatus {
    data class Working(val waiting: Int) : TranscriptStatus
    data class WaitingForModel(val waiting: Int) : TranscriptStatus
    data class ModelFailed(val waiting: Int) : TranscriptStatus
}

/** One-off things to tell the user, shown as a snackbar. */
enum class VoiceMessage { CANCELLED, NO_SPACE, TOO_SHORT, NOT_SAVED_YET, MIC_FAILED, PERMISSION_NEEDED, PERMISSION_BLOCKED, SAVED_NEEDS_MODEL }

/** A message to show. [nr]: the same one twice is two messages, so a second "Recording deleted" gets its own 10 seconds. */
data class VoiceNotice(val what: VoiceMessage, val nr: Int)

/**
 * Drives recording on the notes screen: start, stop, cancel, and the status of
 * transcription.
 *
 * The recording itself runs in the app-wide scope, not in viewModelScope: if
 * this ViewModel is cleared mid-recording, the audio still gets saved as a
 * note instead of being cut off without one.
 */
class VoiceViewModel(
    private val voiceNotes: VoiceNotes,
    private val transcription: TranscriptionQueue,
    private val models: SpeechModels,
    repository: NoteRepository,
    private val appScope: CoroutineScope,
) : ViewModel() {

    private val _recorder = MutableStateFlow<RecorderState>(RecorderState.Idle)
    val recorder: StateFlow<RecorderState> = _recorder.asStateFlow()

    private val _message = MutableStateFlow<VoiceNotice?>(null)
    val message: StateFlow<VoiceNotice?> = _message.asStateFlow()
    private val notices = AtomicInteger()

    private fun say(what: VoiceMessage) {
        _message.value = VoiceNotice(what, notices.incrementAndGet())
    }

    /**
     * `combine` merges two Flows: whenever either the number of waiting notes
     * or the queue's status changes, the block runs again with both latest values.
     */
    val transcriptStatus: StateFlow<TranscriptStatus?> =
        combine(repository.observePendingTranscripts(), transcription.status) { waiting, status ->
            when {
                waiting == 0 -> null
                status == TranscriptionQueue.Status.MODELS_MISSING -> TranscriptStatus.WaitingForModel(waiting)
                status == TranscriptionQueue.Status.MODEL_FAILED -> TranscriptStatus.ModelFailed(waiting)
                else -> TranscriptStatus.Working(waiting)
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initialValue = null)

    @Volatile // also cleared on the recording thread when it ends
    private var active: VoiceRecorder? = null

    @Volatile // set on the UI thread, read on the recording's thread
    private var cancelled = false

    /** The recording ✕ stopped last and its length, while "Undo" is on offer (decision 823). */
    @Volatile
    private var cancelledFile: Pair<File, Long>? = null

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    fun start() {
        if (active != null) return
        val startedAt = System.currentTimeMillis()
        val file = voiceNotes.newRecordingFile(startedAt)
        val maxMs = RecordingSpace.longestMs(file, MAX_DURATION_MS)
        if (maxMs == null) {
            say(VoiceMessage.NO_SPACE)
            return
        }
        val recorder = VoiceRecorder(file, maxMs)
        active = recorder
        cancelled = false
        _recorder.value = RecorderState.Recording(0, 0f, maxMs)

        appScope.launch {
            try {
                val durationMs = recorder.run { elapsed, level ->
                    _recorder.value = RecorderState.Recording(elapsed, level, maxMs)
                }
                if (cancelled && durationMs < VoiceNotes.MIN_DURATION_MS) {
                    voiceNotes.discard(file)
                } else if (cancelled) {
                    dropCancelled() // an earlier one, if its Undo is still showing
                    cancelledFile = voiceNotes.setAside(file)?.let { it to durationMs }
                    if (cancelledFile != null) say(VoiceMessage.CANCELLED)
                } else {
                    val note = voiceNotes.finish(file, durationMs)
                    when {
                        // Long enough, but the note couldn't be saved: the recording is kept (decision 802).
                        note == null && durationMs >= VoiceNotes.MIN_DURATION_MS -> say(VoiceMessage.NOT_SAVED_YET)
                        note == null -> say(VoiceMessage.TOO_SHORT)
                        models.missingForNoteMode().isNotEmpty() ->
                            say(VoiceMessage.SAVED_NEEDS_MODEL)
                    }
                }
            } catch (e: SecurityException) {
                // The permission was taken away between the check and the start.
                Log.w(TAG, "Recording refused", e)
                voiceNotes.discard(file)
                say(VoiceMessage.PERMISSION_NEEDED)
            } catch (e: Exception) {
                Log.e(TAG, "Recording failed", e)
                ErrorLog.caught(ErrorLog.Feature.RECORDING, e)
                // Keep whatever audio got written, if it's long enough to matter.
                val saved = runCatching { voiceNotes.finish(file, Wav.repair(file)) }.getOrNull()
                if (saved == null) say(VoiceMessage.MIC_FAILED)
            } finally {
                active = null
                _recorder.value = RecorderState.Idle
            }
        }
    }

    /** Stops and saves. Safe to call when not recording. */
    fun stop() {
        active?.stop()
    }

    /** Stops and throws the recording away; the snackbar offers Undo (decision 823). */
    fun cancel() {
        cancelled = true
        active?.stop()
    }

    /** Undo after ✕: the recording is saved as a note after all. */
    fun undoCancel() {
        val (file, durationMs) = cancelledFile ?: return
        cancelledFile = null
        appScope.launch {
            var saved = false
            attempt(ErrorLog.Feature.RECORDING) { saved = voiceNotes.bringBack(file, durationMs) != null }
            if (!saved) say(VoiceMessage.NOT_SAVED_YET)
            else if (models.missingForNoteMode().isNotEmpty()) say(VoiceMessage.SAVED_NEEDS_MODEL)
        }
    }

    /** The Undo of [notice] is gone, and so is its recording. Not when another one was cancelled since. */
    fun undoGone(notice: VoiceNotice) {
        if (_message.value == notice) dropCancelled()
    }

    private fun dropCancelled() {
        cancelledFile?.first?.delete()
        cancelledFile = null
    }

    fun permissionDenied(canAskAgain: Boolean) {
        say(if (canAskAgain) VoiceMessage.PERMISSION_NEEDED else VoiceMessage.PERMISSION_BLOCKED)
    }

    fun messageShown(message: VoiceNotice) {
        _message.compareAndSet(message, null)
    }

    // Called when the ViewModel is destroyed for good (the screen was closed,
    // not rotated). A recording still going is stopped and saved.
    override fun onCleared() {
        stop()
        dropCancelled()
    }

    companion object {
        private const val TAG = "Trace"

        /**
         * Note mode records at most 10 minutes, then stops and saves by itself.
         * The transcriber reads a whole file into memory (10 min ≈ 60 MB while
         * transcribing); long conversations will get their own mode.
         */
        const val MAX_DURATION_MS = 10 * 60 * 1000L

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as TraceApplication
                VoiceViewModel(app.voiceNotes, app.transcription, app.speechModels, app.notes, app.appScope)
            }
        }
    }
}
