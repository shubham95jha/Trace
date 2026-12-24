package app.trace.android.voice

import android.Manifest
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.annotation.RequiresPermission
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Records one voice note from the microphone into a WAV file.
 *
 * Uses AudioRecord, Android's low-level recorder that hands us raw samples,
 * rather than MediaRecorder (which writes compressed files such as AAC). Raw
 * 16 kHz samples are exactly what the speech engine reads, so there's nothing
 * to decode before transcribing, and we can show a live level bar.
 *
 * Usage: `val recorder = VoiceRecorder(file)`, then `recorder.run { ... }` in a
 * coroutine (it returns when recording ends), and `recorder.stop()` from
 * anywhere to end it.
 *
 * [onSilence] hears about a microphone that delivers nothing, as Android does to Trace during a phone call: once with the
 * time in the recording where the silence began, and once with null when sound comes back (decision 875). Like the
 * progress, it's called on the recording thread.
 */
class VoiceRecorder(
    private val file: File,
    private val maxDurationMs: Long,
    private val onSilence: (sinceMs: Long?) -> Unit = {},
) {

    // @Volatile: stop() is called from the UI thread while run() loops on a
    // background thread; this makes the change visible there right away.
    @Volatile
    private var stopRequested = false

    fun stop() {
        stopRequested = true
    }

    /**
     * Records until [stop] is called or [maxDurationMs] is reached, calling
     * [onProgress] about 10 times a second with the time so far and the sound
     * level (0..1). Returns the recording's length in ms.
     *
     * @RequiresPermission: a lint check that callers have made sure the user
     * granted the microphone permission first.
     */
    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    suspend fun run(onProgress: (elapsedMs: Long, level: Float) -> Unit): Long = withContext(Dispatchers.IO) {
        val minBuffer = AudioRecord.getMinBufferSize(Wav.SAMPLE_RATE, CHANNEL, ENCODING)
        if (minBuffer <= 0) throw IOException("This phone can't record 16 kHz mono audio ($minBuffer)")

        val record = AudioRecord(
            // VOICE_RECOGNITION: the microphone setting Android offers for speech
            // recognition. Phones turn off processing meant for calls (automatic
            // gain, aggressive noise suppression) that can distort words.
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            Wav.SAMPLE_RATE,
            CHANNEL,
            ENCODING,
            maxOf(minBuffer, Wav.SAMPLE_RATE), // at least 0.5 s of room, so a busy moment loses nothing
        )
        try {
            if (record.state != AudioRecord.STATE_INITIALIZED) throw IOException("The microphone couldn't be opened")
            WavFileWriter(file).use { writer ->
                record.startRecording()
                if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    throw IOException("The microphone is in use by another app")
                }
                val chunk = ShortArray(Wav.SAMPLE_RATE / 10) // 100 ms of audio per read
                val silence = SilenceWatch(onSilence)
                while (!stopRequested && writer.durationMs < maxDurationMs) {
                    // read() waits until 100 ms of audio has arrived.
                    val count = record.read(chunk, 0, chunk.size)
                    if (count < 0) throw IOException("Reading the microphone failed (error $count)")
                    writer.write(chunk, count)
                    silence.heard(chunk, count)
                    onProgress(writer.durationMs, soundLevel(chunk, count))
                }
                record.stop()
                writer.durationMs
            }
        } finally {
            record.release() // frees the microphone for other apps
        }
    }

    private companion object {
        const val CHANNEL = AudioFormat.CHANNEL_IN_MONO
        const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
    }
}

/**
 * Notices a microphone that delivers only zeros. A real microphone never does, not even in a silent room: its own noise
 * always moves the last digits. Android hands out zeros when it keeps the sound from an app: during a phone call, when
 * another app has the microphone, or with "Microphone access" switched off in Quick Settings. Recording goes on as if
 * nothing were wrong, so without this nobody finds out until the transcript is empty.
 *
 * [tell] gets the time in the recording where the silence began, after [afterMs] of nothing but zeros, and null at the
 * first sample that isn't zero again. Pure Kotlin, no Android: tested on the PC (SilenceWatchTest).
 */
class SilenceWatch(private val tell: (sinceMs: Long?) -> Unit, private val afterMs: Long = 3_000) {
    private var samples = 0L     // all samples so far
    private var zerosFrom = 0L   // the position of the first zero of the current row of zeros
    private var told = false

    /** The next [count] samples of the recording. */
    fun heard(chunk: ShortArray, count: Int = chunk.size) {
        val last = (count - 1 downTo 0).firstOrNull { chunk[it] != 0.toShort() } // the last sample with sound in it
        if (last != null) {
            zerosFrom = samples + last + 1
            if (told) {
                told = false
                tell(null)
            }
        }
        samples += count
        if (!told && ms(samples - zerosFrom) >= afterMs) {
            told = true
            tell(ms(zerosFrom))
        }
    }

    private fun ms(samples: Long) = samples * 1000 / Wav.SAMPLE_RATE
}
