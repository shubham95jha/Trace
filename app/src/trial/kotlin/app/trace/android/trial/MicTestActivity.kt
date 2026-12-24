package app.trace.android.trial

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder.AudioSource
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import app.trace.android.voice.Wav
import app.trace.android.voice.WavFileWriter
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject

/**
 * Records with a chosen microphone setting, for `scripts/mic-test.py` (decisions 870-873). Only in "Trace test": this
 * folder (src/trial) isn't part of any other build.
 *
 * A screen and not a receiver, because Android gives an app that isn't on screen only silence from the microphone. It
 * asks for the microphone exactly as `VoiceRecorder` does (16 kHz, mono, the same buffer), only the setting differs.
 *
 * Started over adb with the extra "do": "probe" (which settings work here?), "record" (with "id", "source", "ms") or
 * "clear". It answers with one line of JSON per event in logcat, tag [TAG]; the sound goes to the voice folder, which
 * the PC may read (`PcFiles`).
 */
class MicTestActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor() // one job after the other, off the main thread
    private lateinit var label: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        label = TextView(this).apply { gravity = Gravity.CENTER; textSize = 22f }
        setContentView(label)
        show("Microphone test\nPlease leave the phone where it is.")
        if (savedInstanceState == null) handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }

    private fun show(text: String) = runOnUiThread { label.text = text }

    private fun handle(intent: Intent) {
        val id = intent.getStringExtra("id") ?: "none"
        worker.execute {
            try {
                when (val what = intent.getStringExtra("do")) {
                    "probe" -> probe(id)
                    "record" -> {
                        val name = intent.getStringExtra("source").orEmpty()
                        val source = SOURCES[name] ?: error("Unknown setting $name")
                        require(ID.matches(id)) { "Bad id" }
                        show("Microphone test\n$name\nPlease leave the phone where it is.")
                        val heard = record(source, intent.getIntExtra("ms", 0).coerceIn(100, MAX_MS), file(id)) { say(id, "started") }
                        say(id, "done", heard)
                    }
                    "clear" -> {
                        voiceDir().listFiles { f -> f.name.startsWith(PREFIX) }?.forEach { it.delete() }
                        say(id, "done")
                    }
                    else -> error("Unknown job $what")
                }
            } catch (e: Exception) {
                say(id, "failed", JSONObject().put("why", e.toString()))
            }
        }
    }

    /** Opens every setting for a moment. A phone that doesn't have one either refuses it or quietly gives another. */
    private fun probe(id: String) {
        val manager = getSystemService(AudioManager::class.java)
        val all = JSONObject()
        for ((name, source) in SOURCES) {
            val file = File(cacheDir, "$PREFIX-probe.wav")
            all.put(name, runCatching { record(source, 700, file) {} }.getOrElse { JSONObject().put("why", it.toString()) })
            file.delete()
        }
        say(id, "done", JSONObject()
            .put("unprocessed", manager.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) ?: "null")
            .put("sources", all))
    }

    @SuppressLint("MissingPermission") // the script grants it first; without it, AudioRecord fails and we say so
    private fun record(source: Int, ms: Int, file: File, started: () -> Unit): JSONObject {
        val minBuffer = AudioRecord.getMinBufferSize(Wav.SAMPLE_RATE, CHANNEL, ENCODING)
        check(minBuffer > 0) { "16 kHz mono not possible ($minBuffer)" }
        val record = AudioRecord(source, Wav.SAMPLE_RATE, CHANNEL, ENCODING, maxOf(minBuffer, Wav.SAMPLE_RATE))
        try {
            check(record.state == AudioRecord.STATE_INITIALIZED) { "couldn't be opened" }
            WavFileWriter(file).use { writer ->
                record.startRecording()
                check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "in use by another app" }
                val chunk = ShortArray(Wav.SAMPLE_RATE / 10)
                var peak = 0
                var silenced = false
                var really = JSONObject()
                while (writer.durationMs < ms) {
                    val count = record.read(chunk, 0, chunk.size)
                    check(count >= 0) { "reading failed ($count)" }
                    if (writer.dataBytes == 0L) started()
                    writer.write(chunk, count)
                    for (i in 0 until count) peak = maxOf(peak, abs(chunk[i].toInt()))
                    // What Android really gave us, which can differ from what was asked for.
                    record.activeRecordingConfiguration?.let { c ->
                        silenced = silenced || c.isClientSilenced
                        really = JSONObject().put("source", c.audioSource).put("rate", c.format.sampleRate)
                            .put("mic", c.audioDevice?.type ?: -1)
                            .put("effects", JSONArray(c.effects.map { it.name }))
                    }
                }
                record.stop()
                return JSONObject().put("peak", peak).put("silenced", silenced).put("asked", source).put("really", really)
            }
        } finally {
            record.release()
        }
    }

    private fun voiceDir() = filesDir.resolve("voice").apply { mkdirs() }

    private fun file(id: String) = File(voiceDir(), "$PREFIX-$id.wav")

    private fun say(id: String, event: String, more: JSONObject = JSONObject()) {
        Log.i(TAG, JSONObject().put("id", id).put("event", event).put("more", more).toString())
    }

    private companion object {
        const val TAG = "TraceMicTest"
        const val PREFIX = "mic-test"
        const val MAX_MS = 60_000
        const val CHANNEL = AudioFormat.CHANNEL_IN_MONO
        const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
        val ID = Regex("[A-Za-z0-9_-]{1,40}")
        val SOURCES = mapOf(
            "VOICE_RECOGNITION" to AudioSource.VOICE_RECOGNITION,
            "MIC" to AudioSource.MIC,
            "UNPROCESSED" to AudioSource.UNPROCESSED,
            "CAMCORDER" to AudioSource.CAMCORDER,
            "VOICE_COMMUNICATION" to AudioSource.VOICE_COMMUNICATION,
        )
    }
}
