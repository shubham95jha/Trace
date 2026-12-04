package app.trace.android.speechlab

import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.trace.speech.SpeechModels
import app.trace.speech.Transcriber
import app.trace.speech.Transcript
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Everything the Speech lab screen shows. One immutable value; every change
 * makes a new copy (`state.copy(busy = null)` = same values except `busy`).
 */
data class LabState(
    val engine: String = "",
    val threads: Int = 4,
    val missingModelFiles: List<String> = emptyList(),
    val clips: List<String> = emptyList(),
    val loadMillis: Long? = null,
    val busy: String? = null,   // what's running right now; null = idle
    val error: String? = null,
    val results: List<ClipResult> = emptyList(), // newest first
)

data class ClipResult(val clip: String, val pass: Int, val transcript: Transcript)

/**
 * Drives the Speech lab: finds the models and test clips in the dev app's
 * private storage, loads the Transcriber once, and transcribes clips.
 *
 * Every result also goes to the phone's log (tag "SpeechLab"), so the PC can
 * read the timings: adb logcat -s SpeechLab
 *
 * Started from the PC with extras, it runs by itself ("autorun"):
 *   adb shell am start -S -n app.trace.android.debug/app.trace.android.speechlab.SpeechLabActivity \
 *       --ez autorun true --ei threads 4 --ei passes 2 --es clip English.wav
 * (-S restarts the app first, so model loading is timed from a cold start.)
 */
class SpeechLabViewModel(filesDir: File, args: SavedStateHandle) : ViewModel() {

    private val models = SpeechModels(File(filesDir, "models"))
    private val clipsDir = File(filesDir, "speech-lab")

    // Intent extras arrive in the SavedStateHandle. `args["threads"]` returns
    // Int? (null if the extra wasn't given); `?:` ("Elvis") supplies the fallback.
    private val threads: Int = args["threads"] ?: 4

    // The usual pattern: a private MutableStateFlow only this class changes,
    // exposed to the screen as a read-only StateFlow.
    private val _state = MutableStateFlow(LabState(threads = threads))
    val state: StateFlow<LabState> = _state.asStateFlow()

    private var transcriber: Transcriber? = null

    init {
        refresh()
        if (args.get<Boolean>("autorun") == true) {
            transcribeAll(passes = args["passes"] ?: 1, onlyClip = args["clip"])
        }
    }

    /** Looks again for model files and clips (e.g. after pushing new ones). */
    fun refresh() {
        viewModelScope.launch {
            // Reading the disk and loading the native library: off the main thread.
            val (engine, missing, clips) = withContext(Dispatchers.IO) {
                Triple(
                    Transcriber.engineVersion,
                    models.missingForNoteMode().map { it.relativeTo(models.root).path },
                    clipFiles().map { it.name },
                )
            }
            _state.update { it.copy(engine = engine, missingModelFiles = missing, clips = clips) }
            log("Engine: $engine; threads: $threads; missing model files: ${missing.ifEmpty { "none" }}")
        }
    }

    fun transcribe(clip: String) = runJob {
        transcribeOne(File(clipsDir, clip), pass = 1)
    }

    /** Every clip (or just [onlyClip]), [passes] times. Pass 1 includes warm-up; pass 2 doesn't. */
    fun transcribeAll(passes: Int = 1, onlyClip: String? = null) = runJob {
        val clips = clipFiles().filter { onlyClip == null || it.name == onlyClip }
        if (clips.isEmpty()) error("No clips to transcribe in $clipsDir")
        for (pass in 1..passes) {
            for (clip in clips) transcribeOne(clip, pass)
        }
        log("DONE")
    }

    private suspend fun transcribeOne(clip: File, pass: Int) {
        _state.update { it.copy(busy = "Transcribing ${clip.name} (pass $pass)…") }
        val transcript = loadedTranscriber().transcribeWav(clip)
        _state.update { it.copy(results = listOf(ClipResult(clip.name, pass, transcript)) + it.results) }

        // One line per clip that's easy to read and to compare, then the text.
        log(
            String.format(
                Locale.US,
                "RESULT clip=%s pass=%d threads=%d audio=%.1fs time=%dms speed=%.2fx rtf=%.3f pieces=%d",
                clip.name, pass, threads, transcript.audioSeconds, transcript.processingMillis,
                transcript.speedFactor, 1 / transcript.speedFactor, transcript.segments.size,
            ),
        )
        for (segment in transcript.segments) {
            log(String.format(Locale.US, "  [%5.1f-%5.1f] %s", segment.startSeconds, segment.endSeconds, segment.text))
        }
    }

    /** Loads the model on first use and keeps it for later clips. */
    private suspend fun loadedTranscriber(): Transcriber {
        // `?.let { return it }`: if transcriber isn't null, return it right away.
        transcriber?.let { return it }
        _state.update { it.copy(busy = "Loading Hinglish Swift ($threads threads)…") }
        val start = SystemClock.elapsedRealtime()
        val loaded = Transcriber.load(models.hinglishSwift, models.sileroVad, threads)
        val millis = SystemClock.elapsedRealtime() - start
        transcriber = loaded
        _state.update { it.copy(loadMillis = millis) }
        log("LOAD threads=$threads time=${millis}ms")
        return loaded
    }

    /** Runs [block] in the background unless something is already running; shows errors. */
    private fun runJob(block: suspend () -> Unit) {
        if (_state.value.busy != null) return
        _state.update { it.copy(busy = "Working…", error = null) }
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e // the screen went away: let the coroutine stop normally
            } catch (e: Exception) {
                Log.e(TAG, "Failed", e)
                _state.update { it.copy(error = e.message ?: e.toString()) }
            } finally {
                _state.update { it.copy(busy = null) }
            }
        }
    }

    private fun clipFiles(): List<File> =
        clipsDir.listFiles { file -> file.extension.equals("wav", ignoreCase = true) }
            ?.sortedBy { it.name }
            .orEmpty()

    private fun log(message: String) = Log.i(TAG, message)

    /** Called when the screen is gone for good: free the model's memory. */
    override fun onCleared() {
        transcriber?.close()
    }

    companion object {
        private const val TAG = "SpeechLab"

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                // createSavedStateHandle() also carries the Activity's intent extras.
                SpeechLabViewModel(this[APPLICATION_KEY]!!.filesDir, createSavedStateHandle())
            }
        }
    }
}
