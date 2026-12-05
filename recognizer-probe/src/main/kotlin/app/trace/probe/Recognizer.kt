package app.trace.probe

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.ModelDownloadListener
import android.speech.RecognitionListener
import android.speech.RecognitionPart
import android.speech.RecognitionService
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Everything that talks to Android's SpeechRecognizer. Android only lets you use
 * a SpeechRecognizer from the main thread, so every function here must be
 * called on it (the service and screen both use Dispatchers.Main).
 *
 * "Engine" is either "ondevice" (SpeechRecognizer.createOnDeviceSpeechRecognizer:
 * whatever the phone maker set as its on-device engine; on a Pixel, Android
 * System Intelligence) or the flattened name of one specific recognition
 * service, e.g. "com.google.android.tts/...GoogleTTSRecognitionService".
 */
object Recognizer {
    const val ON_DEVICE = "ondevice"

    /** Recognition services installed on the phone, as flattened component names. */
    fun services(context: Context): List<String> =
        context.packageManager.queryIntentServices(
            Intent(RecognitionService.SERVICE_INTERFACE), PackageManager.ResolveInfoFlags.of(0),
        ).map { ComponentName(it.serviceInfo.packageName, it.serviceInfo.name).flattenToShortString() }

    fun create(context: Context, engine: String): SpeechRecognizer =
        if (engine == ON_DEVICE) SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        else SpeechRecognizer.createSpeechRecognizer(context, ComponentName.unflattenFromString(engine))

    /** Which languages [engine] can do offline / online. One line per language of interest, then the full lists. */
    suspend fun support(context: Context, engine: String, languages: List<String>): String =
        suspendCancellableCoroutine { cont ->
            val recognizer = create(context, engine)
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, languages.first())
            // Google's speech-services engine was seen to report an error and THEN a
            // real result a moment later, so an error only counts if nothing follows.
            var earlyError: String? = null
            val handler = android.os.Handler(android.os.Looper.getMainLooper())
            recognizer.checkRecognitionSupport(intent, context.mainExecutor, object : RecognitionSupportCallback {
                override fun onSupportResult(s: RecognitionSupport) {
                    if (!cont.isActive) return
                    handler.removeCallbacksAndMessages(null)
                    recognizer.destroy()
                    val lines = languages.map { lang ->
                        val where = buildList {
                            if (lang in s.installedOnDeviceLanguages) add("installed on device")
                            if (lang in s.pendingOnDeviceLanguages) add("download pending")
                            if (lang in s.supportedOnDeviceLanguages && lang !in s.installedOnDeviceLanguages) add("on-device possible, not installed")
                            if (lang in s.onlineLanguages) add("online")
                        }.ifEmpty { listOf("not supported") }
                        "  $lang: ${where.joinToString(", ")}"
                    }
                    cont.resume(
                        (listOfNotNull(earlyError?.let { "  (first reported error: $it, then this result)" }) + lines + listOf(
                            "  all installed: ${s.installedOnDeviceLanguages}",
                            "  all pending: ${s.pendingOnDeviceLanguages}",
                            "  all supported on device: ${s.supportedOnDeviceLanguages}",
                            "  all online: ${s.onlineLanguages}",
                        )).joinToString("\n"),
                    )
                }

                override fun onError(error: Int) {
                    if (!cont.isActive || earlyError != null) return
                    earlyError = errorName(error)
                    handler.postDelayed({
                        recognizer.destroy()
                        if (cont.isActive) cont.resume("  checkRecognitionSupport failed: $earlyError")
                    }, 5_000)
                }
            })
        }

    /**
     * Asks [engine] to download its offline model for [language]. This makes the
     * Google app download a language pack (tens of MB) over the network, so the
     * probe only does it when you press the button / send the command.
     */
    fun download(context: Context, engine: String, language: String, report: (String) -> Unit) {
        val recognizer = create(context, engine)
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
        if (Build.VERSION.SDK_INT >= 34) {
            recognizer.triggerModelDownload(intent, context.mainExecutor, object : ModelDownloadListener {
                override fun onProgress(completedPercent: Int) = report("download $language: $completedPercent%")
                override fun onSuccess() { report("download $language: done"); recognizer.destroy() }
                override fun onScheduled() { report("download $language: scheduled (will happen later, e.g. on Wi-Fi)"); recognizer.destroy() }
                override fun onError(error: Int) { report("download $language failed: ${errorName(error)}"); recognizer.destroy() }
            })
        } else {
            recognizer.triggerModelDownload(intent)
            report("download $language requested (no progress on Android 13)")
        }
    }

    /** Options for one transcription run. */
    data class Options(
        val engine: String = ON_DEVICE,
        val language: String = "hi-IN",
        /** Seconds per recognition session; the file is cut at the quietest moment near each boundary. */
        val chunkSeconds: Int = 60,
        /** Ask for "segmented session" mode: results come in pieces as the engine finds pauses. */
        val segmented: Boolean = true,
        /** Let the engine switch between Hindi and English mid-stream (Android 14+ "language switch"). */
        val languageSwitch: Boolean = false,
        /**
         * How fast to feed the audio, as a multiple of real time. Measured: Google's
         * engine is built for a live microphone and fails with "audio buffer
         * overflow" if a whole minute arrives at once.
         */
        val speed: Float = 1f,
    )

    /** One recognized piece of text. [startMs] is from the start of the file; [exact] = from word timings. */
    data class Segment(val startMs: Long, val text: String, val exact: Boolean)

    /** Result of one recognition session over one chunk of audio. */
    data class SessionResult(val segments: List<Segment>, val error: String?, val events: List<String>)

    /**
     * Runs one recognition session over samples [from, to) of the raw 16 kHz PCM
     * file [pcm]: the audio goes in through a pipe (EXTRA_AUDIO_SOURCE) instead
     * of the microphone. Suspends until the engine says it's finished.
     */
    suspend fun session(
        context: Context,
        options: Options,
        pcm: File,
        from: Long,
        to: Long,
        onPartial: (String) -> Unit,
    ): SessionResult = suspendCancellableCoroutine { cont ->
        val recognizer = create(context, options.engine)
        val (readEnd, writeEnd) = ParcelFileDescriptor.createPipe()
        val segments = mutableListOf<Segment>()
        val events = mutableListOf<String>()
        val written = AtomicLong(0) // samples sent so far (read by the main thread, written by the writer thread)
        val done = AtomicBoolean(false)
        val ready = java.util.concurrent.CountDownLatch(1) // the engine said "ready for speech"
        var lastEndMs = from * 1000 / Decoder.RATE
        fun finish(error: String?) {
            if (!done.compareAndSet(false, true)) return
            ready.countDown()
            runCatching { recognizer.destroy() }
            runCatching { readEnd.close() }
            if (cont.isActive) cont.resume(SessionResult(segments, error, events))
        }

        fun addResult(bundle: Bundle) {
            val text = bundle.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
            if (text.isEmpty()) return
            val parts = if (Build.VERSION.SDK_INT >= 34)
                bundle.getParcelableArrayList(SpeechRecognizer.RECOGNITION_PARTS, RecognitionPart::class.java)
            else null
            val base = from * 1000 / Decoder.RATE
            if (parts != null && parts.isNotEmpty()) {
                // Word timings (ms from the session's start): start a new line at every
                // pause of 1 s or more, or after 25 words, so the transcript has times.
                var line = StringBuilder()
                var lineStart = parts[0].timestampMillis
                var previous = lineStart
                for (part in parts) {
                    val word = (part.formattedText ?: part.rawText).trim()
                    if (line.isNotEmpty() && (part.timestampMillis - previous >= 1_000 || line.count { it == ' ' } >= 24)) {
                        segments += Segment(base + lineStart, line.toString(), exact = true)
                        line = StringBuilder()
                        lineStart = part.timestampMillis
                    }
                    if (word.isNotEmpty()) line.append(if (line.isEmpty()) "" else " ").append(word)
                    previous = part.timestampMillis
                }
                if (line.isNotEmpty()) segments += Segment(base + lineStart, line.toString(), exact = true)
            } else {
                // No word timings: the segment started where the previous one ended (approximate).
                segments += Segment(lastEndMs, text, exact = false)
            }
            lastEndMs = (from + written.get()) * 1000 / Decoder.RATE
            if (parts != null && events.none { it.startsWith("parts") }) {
                events += "parts: ${parts.size}, timestamps ${parts.take(3).map { it.timestampMillis }}…${parts.lastOrNull()?.timestampMillis}"
            }
        }

        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = ready.countDown()
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) { events += "event $eventType" }
            override fun onPartialResults(partialResults: Bundle) {
                partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let(onPartial)
            }
            override fun onSegmentResults(segmentResults: Bundle) = addResult(segmentResults)
            override fun onEndOfSegmentedSession() = finish(null)
            override fun onResults(results: Bundle) { addResult(results); finish(null) }
            override fun onLanguageDetection(results: Bundle) {
                events += "language ${results.getString(SpeechRecognizer.DETECTED_LANGUAGE)} " +
                    "switch=${results.getInt(SpeechRecognizer.LANGUAGE_SWITCH_RESULT, -1)}"
            }
            override fun onError(error: Int) {
                // "No match" just means no speech in this chunk.
                finish(if (error == SpeechRecognizer.ERROR_NO_MATCH) null else errorName(error))
            }
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, options.language)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MASK_OFFENSIVE_WORDS, false)
            putExtra(RecognizerIntent.EXTRA_ENABLE_FORMATTING, RecognizerIntent.FORMATTING_OPTIMIZE_QUALITY)
            // The audio: our pipe, 16 kHz mono 16-bit, instead of the microphone.
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, readEnd)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, Decoder.RATE)
            if (options.segmented) putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
            if (Build.VERSION.SDK_INT >= 34) {
                putExtra(RecognizerIntent.EXTRA_REQUEST_WORD_TIMING, true)
                if (options.languageSwitch) {
                    putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES, arrayListOf("hi-IN", "en-IN"))
                    putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH, RecognizerIntent.LANGUAGE_SWITCH_BALANCED)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES, arrayListOf("hi-IN", "en-IN"))
                }
            }
        }
        recognizer.startListening(intent)

        // Feed the audio on a plain thread, paced to [Options.speed] × real time.
        val writer = Thread {
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(writeEnd).use { out ->
                    ready.await(30, java.util.concurrent.TimeUnit.SECONDS)
                    val started = android.os.SystemClock.elapsedRealtime()
                    RandomAccessFile(pcm, "r").use { raf ->
                        raf.seek(from * 2)
                        val buffer = ByteArray(3_200) // 100 ms
                        var remaining = (to - from) * 2
                        while (remaining > 0 && !done.get()) {
                            // Pace: never more than [speed] × real time ahead of the clock.
                            val allowedMs = (android.os.SystemClock.elapsedRealtime() - started) * options.speed
                            val sentMs = written.get() * 1000 / Decoder.RATE
                            if (sentMs > allowedMs + 200) { Thread.sleep(20); continue }
                            val n = raf.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                            if (n <= 0) break
                            out.write(buffer, 0, n)
                            remaining -= n
                            written.addAndGet(n / 2L)
                        }
                    }
                }
            } catch (_: IOException) {
                // The engine closed its end early (finished or failed): nothing more to send.
            }
        }
        writer.start()
        cont.invokeOnCancellation {
            done.set(true)
            runCatching { recognizer.cancel(); recognizer.destroy() }
            runCatching { readEnd.close() }
        }
    }

    /**
     * Where to cut the file into sessions of about [chunkSeconds]: at the quietest
     * 100 ms within ±5 s of each boundary, so we rarely cut through a word.
     */
    fun boundaries(pcm: File, totalSamples: Long, chunkSeconds: Int): List<Long> {
        val chunk = chunkSeconds.toLong() * Decoder.RATE
        val cuts = mutableListOf(0L)
        if (chunkSeconds <= 0) return cuts + totalSamples
        RandomAccessFile(pcm, "r").use { raf ->
            var pos = 0L
            while (totalSamples - pos > chunk * 13 / 10) {
                val target = pos + chunk
                val start = target - 5 * Decoder.RATE
                val bytes = ByteArray(10 * Decoder.RATE * 2)
                raf.seek(start * 2)
                raf.readFully(bytes)
                val frame = Decoder.RATE / 10
                var best = target
                var bestEnergy = Double.MAX_VALUE
                for (f in 0 until 100) {
                    var e = 0.0
                    for (i in 0 until frame) {
                        val k = (f * frame + i) * 2
                        val s = ((bytes[k].toInt() and 0xff) or (bytes[k + 1].toInt() shl 8)).toShort().toDouble()
                        e += s * s
                    }
                    if (e < bestEnergy) { bestEnergy = e; best = start + f * frame + frame / 2 }
                }
                cuts += best
                pos = best
            }
        }
        return cuts + totalSamples
    }

    fun errorName(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "network timeout"
        SpeechRecognizer.ERROR_NETWORK -> "network"
        SpeechRecognizer.ERROR_AUDIO -> "audio"
        SpeechRecognizer.ERROR_SERVER -> "server"
        SpeechRecognizer.ERROR_CLIENT -> "client"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "speech timeout"
        SpeechRecognizer.ERROR_NO_MATCH -> "no match"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "recognizer busy"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "insufficient permissions"
        SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> "too many requests"
        SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> "server disconnected"
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "language not supported"
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "language unavailable (not downloaded?)"
        SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT -> "cannot check support"
        SpeechRecognizer.ERROR_CANNOT_LISTEN_TO_DOWNLOAD_EVENTS -> "cannot listen to download events"
        else -> "error $error"
    }
}
