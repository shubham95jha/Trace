package app.trace.probe

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.speech.SpeechRecognizer
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** What the screen shows; written by the service and the screen. */
object ProbeState {
    val status = MutableStateFlow("Idle")
    val progress = MutableStateFlow(0f)
    val log = MutableStateFlow<List<String>>(emptyList())

    fun log(line: String) {
        Log.i("TraceProbe", line)
        log.update { (it + line).takeLast(200) }
    }
}

/**
 * Does the slow work in a foreground service (with a notification), so a
 * 42-minute transcription keeps going while another app is on screen, and so
 * we learn whether Google's recognizer accepts a caller that isn't on screen.
 *
 * Driven from the screen, or from the PC without touching the phone:
 *   adb shell am start-foreground-service -n app.trace.probe/.ProbeService \
 *       -a support
 *   adb shell am start-foreground-service -n app.trace.probe/.ProbeService \
 *       -a transcribe --es file /sdcard/Android/data/app.trace.probe/files/input.m4a \
 *       --ei chunk 60 --ez segmented true --ez switch false --es engine ondevice
 * Results land in /sdcard/Android/data/app.trace.probe/files/ (adb pull).
 */
class ProbeService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startInForeground()
        val action = intent?.action
        if (action == ACTION_STOP) {
            job?.cancel()
            ProbeState.status.value = "Stopped"
            stopSelf()
            return START_NOT_STICKY
        }
        if (job?.isActive == true) {
            ProbeState.log("Busy; ignoring $action")
            return START_NOT_STICKY
        }
        val engine = intent?.getStringExtra("engine") ?: Recognizer.ON_DEVICE
        job = scope.launch {
            try {
                when (action) {
                    ACTION_SUPPORT -> support()
                    ACTION_DOWNLOAD -> Recognizer.download(this@ProbeService, engine, intent.getStringExtra("lang") ?: "hi-IN") {
                        ProbeState.log(it)
                        ProbeState.status.value = it
                    }
                    ACTION_TRANSCRIBE -> {
                        val source = intent.getStringExtra("uri")?.let(Uri::parse)
                            ?: Uri.fromFile(File(intent.getStringExtra("file") ?: error("no file/uri extra")))
                        transcribe(
                            source,
                            Recognizer.Options(
                                engine = engine,
                                language = intent.getStringExtra("lang") ?: "hi-IN",
                                chunkSeconds = intent.getIntExtra("chunk", 60),
                                segmented = intent.getBooleanExtra("segmented", true),
                                languageSwitch = intent.getBooleanExtra("switch", false),
                                speed = intent.getFloatExtra("speed", 1f),
                            ),
                            intent.getStringExtra("out"),
                            intent.getIntExtra("max", 0),
                        )
                    }
                    else -> ProbeState.log("Unknown action $action")
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                ProbeState.log("Failed: $e")
                ProbeState.status.value = "Failed: ${e.message}"
            } finally {
                if (action != ACTION_DOWNLOAD) stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun support() {
        val out = StringBuilder()
        out.appendLine("Trace probe: recognizer support, ${now()}")
        out.appendLine("isRecognitionAvailable=${SpeechRecognizer.isRecognitionAvailable(this)}")
        out.appendLine("isOnDeviceRecognitionAvailable=${SpeechRecognizer.isOnDeviceRecognitionAvailable(this)}")
        val engines = listOf(Recognizer.ON_DEVICE) + Recognizer.services(this)
        for (engine in engines) {
            out.appendLine("[$engine]")
            out.appendLine(Recognizer.support(this, engine, LANGUAGES))
        }
        val text = out.toString()
        File(getExternalFilesDir(null), "support.txt").writeText(text)
        text.lines().forEach { ProbeState.log(it) }
        ProbeState.status.value = "Support written to support.txt"
    }

    /** [maxSeconds] > 0: only the first that many seconds (for quick trials). */
    private suspend fun transcribe(source: Uri, options: Recognizer.Options, outName: String?, maxSeconds: Int) {
        val dir = getExternalFilesDir(null)!!
        val transcript = File(dir, outName ?: "transcript-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())}.txt")
        val pcm = File(cacheDir, "input-16k.pcm")
        val wallStart = SystemClock.elapsedRealtime()

        ProbeState.status.value = "Decoding…"
        // Decoding a 42-minute file takes minutes, so keep the result for the next run of the same file.
        val cacheKey = File(cacheDir, "input-16k.source")
        val decoded = if (pcm.isFile && cacheKey.isFile && cacheKey.readText() == source.toString()) {
            pcm.length() / 2
        } else withContext(Dispatchers.IO) {
            cacheKey.delete()
            Decoder.decode(this@ProbeService, source, pcm) { ProbeState.progress.value = it * 0.05f }
                .also { cacheKey.writeText(source.toString()) }
        }
        val samples = if (maxSeconds > 0) minOf(decoded, maxSeconds.toLong() * Decoder.RATE) else decoded
        val decodeMs = SystemClock.elapsedRealtime() - wallStart
        val audioMs = samples * 1000 / Decoder.RATE
        val cuts = withContext(Dispatchers.IO) { Recognizer.boundaries(pcm, samples, options.chunkSeconds) }
        ProbeState.log("Decoded ${fmt(audioMs)} in ${decodeMs / 1000} s; ${cuts.size - 1} sessions; $options")

        transcript.writeText(
            "# Trace probe transcript\n# source: ${source.lastPathSegment}\n# started: ${now()}\n" +
                "# options: $options\n# audio: ${fmt(audioMs)}; decode ${decodeMs / 1000} s\n" +
                "# times: [h:mm:ss] = from word timings; ~[h:mm:ss] = estimated (segment start not reported)\n\n",
        )
        var errors = 0
        var words = 0
        for (i in 0 until cuts.size - 1) {
            val from = cuts[i]
            val to = cuts[i + 1]
            val sessionStart = SystemClock.elapsedRealtime()
            ProbeState.status.value = "Session ${i + 1}/${cuts.size - 1} at ${fmt(from * 1000 / Decoder.RATE)}"
            val limitMs = ((to - from) * 1000 / Decoder.RATE / options.speed).toLong() * 3 + 60_000
            val result = withTimeoutOrNull(limitMs) {
                Recognizer.session(this@ProbeService, options, pcm, from, to) { partial ->
                    ProbeState.status.value = "Session ${i + 1}/${cuts.size - 1}: …${partial.takeLast(60)}"
                }
            } ?: Recognizer.SessionResult(emptyList(), "timed out after ${limitMs / 1000} s", emptyList())
            val tookMs = SystemClock.elapsedRealtime() - sessionStart
            val lines = StringBuilder()
            for (s in result.segments) {
                lines.append(if (s.exact) "[" else "~[").append(fmt(s.startMs)).append("] ").append(s.text).append('\n')
                words += s.text.split(Regex("\\s+")).count { it.isNotBlank() }
            }
            if (result.error != null) {
                errors++
                lines.append("!! session ${i + 1} (${fmt(from * 1000 / Decoder.RATE)}–${fmt(to * 1000 / Decoder.RATE)}): ${result.error}\n")
            }
            withContext(Dispatchers.IO) { transcript.appendText(lines.toString()) }
            ProbeState.log(
                "Session ${i + 1}: ${(to - from) / Decoder.RATE} s audio in ${tookMs / 1000} s, " +
                    "${result.segments.size} segments${result.error?.let { ", ERROR $it" } ?: ""}" +
                    (if (result.events.isNotEmpty()) "; ${result.events.distinct().take(4)}" else ""),
            )
            ProbeState.progress.value = 0.05f + 0.95f * (i + 1) / (cuts.size - 1)
        }
        val wallMs = SystemClock.elapsedRealtime() - wallStart
        val summary = "\n# finished: ${now()}; wall clock ${fmt(wallMs)} for ${fmt(audioMs)} of audio " +
            "(%.2f× real time); %d words; %d failed sessions\n".format(wallMs.toDouble() / audioMs, words, errors)
        withContext(Dispatchers.IO) { transcript.appendText(summary) }
        ProbeState.log(summary.trim())
        ProbeState.status.value = "Done: ${transcript.name}"
    }

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("probe", "Probe", NotificationManager.IMPORTANCE_LOW))
        val notification = Notification.Builder(this, "probe")
            .setContentTitle("Trace probe running")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .build()
        if (Build.VERSION.SDK_INT >= 35) {
            startForeground(
                1, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            )
        } else {
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        }
    }

    companion object {
        const val ACTION_SUPPORT = "support"
        const val ACTION_DOWNLOAD = "download"
        const val ACTION_TRANSCRIBE = "transcribe"
        const val ACTION_STOP = "stop"
        val LANGUAGES = listOf("hi-IN", "en-IN", "en-US")

        fun start(context: Context, action: String, extras: Intent.() -> Unit = {}) {
            context.startForegroundService(Intent(context, ProbeService::class.java).setAction(action).apply(extras))
        }

        private fun now() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())

        fun fmt(ms: Long): String {
            val s = ms / 1000
            return "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60)
        }
    }
}
