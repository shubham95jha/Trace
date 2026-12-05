package app.trace.android.conversation

import android.Manifest
import android.net.Uri
import android.util.Log
import androidx.annotation.RequiresPermission
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.trace.android.TraceApplication
import app.trace.android.voice.VoiceRecorder
import app.trace.speech.SpeechModels
import app.trace.speech.Voiceprints
import app.trace.speech.WavReader
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The voice-enrollment step's state. */
sealed interface Enrollment {
    data object Idle : Enrollment
    data class Recording(val elapsedMs: Long, val level: Float) : Enrollment
    data object Working : Enrollment
    data class Done(val message: String, val success: Boolean) : Enrollment
}

/**
 * Logic of the Conversation mode screen. Recording and import go through
 * [Conversations] to the foreground service; enrollment happens right here
 * (12 seconds, on screen, so no service is needed).
 */
class ConversationModeViewModel(
    private val conversations: Conversations,
    private val models: SpeechModels,
    private val cacheDir: File,
) : ViewModel() {

    val recording = conversations.recording
    val work = conversations.work
    val pending: StateFlow<Int> =
        conversations.observePending().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    private val _enrolled = MutableStateFlow(conversations.voiceprint.exists())
    val enrolled: StateFlow<Boolean> = _enrolled.asStateFlow()

    private val _enrollment = MutableStateFlow<Enrollment>(Enrollment.Idle)
    val enrollment: StateFlow<Enrollment> = _enrollment.asStateFlow()

    private var enrollRecorder: VoiceRecorder? = null

    fun modelsMissing() = conversations.modelsMissing()
    fun enrollmentModelMissing() = conversations.enrollmentModelMissing()

    fun startRecording() = conversations.startRecording()
    fun stopRecording() = conversations.stopRecording()
    fun importAudio(uri: Uri) = conversations.importAudio(uri)

    /**
     * Records [ENROLL_MS] of your voice, makes its voiceprint (silences cut out),
     * saves it, and deletes the recording. DECISIONS.md #65.
     */
    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    fun enroll() {
        if (_enrollment.value is Enrollment.Recording || _enrollment.value is Enrollment.Working) return
        val file = File(cacheDir, "enroll.wav")
        val recorder = VoiceRecorder(file, ENROLL_MS)
        enrollRecorder = recorder
        _enrollment.value = Enrollment.Recording(0, 0f)
        viewModelScope.launch {
            try {
                recorder.run { elapsed, level -> _enrollment.value = Enrollment.Recording(elapsed, level) }
                if (enrollRecorder == null) return@launch // cancelled
                _enrollment.value = Enrollment.Working
                val samples = withContext(Dispatchers.IO) { WavReader.read(file) }
                val engine = Voiceprints.load(models.speakerEmbedding, models.sileroVad)
                val (print, speechSeconds) = try {
                    engine.ofSpeech(samples)
                } finally {
                    engine.close()
                }
                _enrollment.value = if (print == null || speechSeconds < MIN_SPEECH_SECONDS) {
                    Enrollment.Done(
                        "Only ${"%.0f".format(speechSeconds)} s of speech heard. Try again and keep talking the whole time.",
                        success = false,
                    )
                } else {
                    withContext(Dispatchers.IO) { conversations.voiceprint.save(print) }
                    _enrolled.value = true
                    Enrollment.Done(
                        "Saved. New conversations label you as \"Me\". Use \"Transcribe again\" on older ones.",
                        success = true,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("Trace", "Voice enrollment failed", e)
                _enrollment.value = Enrollment.Done("That didn't work: ${e.message ?: e.javaClass.simpleName}", success = false)
            } finally {
                enrollRecorder = null
                file.delete() // the enrollment audio itself is never kept
            }
        }
    }

    fun cancelEnrollment() {
        val recorder = enrollRecorder ?: return
        enrollRecorder = null
        recorder.stop()
        _enrollment.value = Enrollment.Idle
    }

    fun forgetVoice() {
        conversations.voiceprint.delete()
        _enrolled.value = false
        _enrollment.value = Enrollment.Idle
    }

    fun dismissEnrollmentMessage() {
        if (_enrollment.value is Enrollment.Done) _enrollment.value = Enrollment.Idle
    }

    override fun onCleared() {
        cancelEnrollment()
    }

    companion object {
        /** Enrollment length: 12 s, of which at least [MIN_SPEECH_SECONDS] must be speech. */
        const val ENROLL_MS = 12_000L
        const val MIN_SPEECH_SECONDS = 6.0

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as TraceApplication
                ConversationModeViewModel(app.conversations, app.speechModels, app.cacheDir)
            }
        }
    }
}
