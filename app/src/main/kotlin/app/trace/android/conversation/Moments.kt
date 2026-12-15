package app.trace.android.conversation

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.content.FileProvider
import app.trace.android.voice.Wav
import app.trace.speech.WavReader
import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * ★ moments in a conversation (decision 396) and "Share clip": about 20 s of the recording around a moment,
 * written as a WAV file in the app's private cache (`cache/clips/`) and handed to the share sheet through a
 * FileProvider that only serves that folder. No internet: where it goes is the app you pick.
 */
object Moments {

    /** A clip starts this long before the moment (you tap ★ just after hearing something)... */
    const val BEFORE_MS = 15_000L

    /** ...and ends a little after it: 20 s in all. */
    const val AFTER_MS = 5_000L

    /** Playing a moment starts this much before it, so you hear what led up to it. */
    const val PLAY_LEAD_MS = 5_000L

    /**
     * The stretch of a recording [durationMs] long to cut for a moment at [atMs]: [BEFORE_MS] before to
     * [AFTER_MS] after, slid inward at the start or end so it stays 20 s when the recording is long enough.
     */
    fun clipRange(atMs: Long, durationMs: Long, beforeMs: Long = BEFORE_MS, afterMs: Long = AFTER_MS): LongRange {
        val length = beforeMs + afterMs
        if (durationMs <= length) return 0L..durationMs.coerceAtLeast(0)
        val start = (atMs - beforeMs).coerceIn(0L, durationMs - length)
        return start..(start + length)
    }

    /** "trace-clip-1-02-05.wav" for a moment at 1:02:05: a name that says where it came from, and nothing else. */
    fun clipName(atMs: Long): String = "trace-clip-" + ConversationText.clock(atMs).replace(':', '-') + ".wav"

    /** Writes the clip from [recording] (16 kHz mono WAV) into [dir], replacing any earlier clip. */
    fun writeClip(recording: File, atMs: Long, dir: File): File {
        val data = WavReader.locate(recording)
        val durationMs = data.count * 1000 / Wav.SAMPLE_RATE
        val range = clipRange(atMs, durationMs)
        val from = range.first * Wav.SAMPLE_RATE / 1000
        val count = ((range.last - range.first) * Wav.SAMPLE_RATE / 1000).coerceAtMost(data.count - from)
        val bytes = ByteArray((count * 2).toInt())
        RandomAccessFile(recording, "r").use { raf ->
            raf.seek(data.offset + from * 2)
            raf.readFully(bytes)
        }
        dir.mkdirs()
        dir.listFiles()?.forEach { it.delete() } // one clip at a time: the last shared one is all that's kept
        val out = File(dir, clipName(atMs))
        out.outputStream().use {
            it.write(Wav.header(bytes.size.toLong()))
            it.write(bytes)
        }
        return out
    }

    /** "Share clip": cuts the clip, then opens the share sheet with it as an audio file. */
    suspend fun shareClip(context: Context, recording: File, atMs: Long) {
        val file = try {
            withContext(Dispatchers.IO) { writeClip(recording, atMs, File(context.cacheDir, CLIPS_DIR)) }
        } catch (e: Exception) {
            Toast.makeText(context, "Couldn't cut the clip from the recording", Toast.LENGTH_SHORT).show()
            return
        }
        val uri = FileProvider.getUriForFile(context, context.packageName + AUTHORITY_SUFFIX, file)
        val send = Intent(Intent.ACTION_SEND)
            .setType("audio/wav")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(file.name, uri) // lets the chosen app read it (only that file)
        try {
            context.startActivity(Intent.createChooser(send, "Share clip at ${ConversationText.clock(atMs)}"))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, "No app on this phone can receive audio", Toast.LENGTH_SHORT).show()
        }
    }

    const val CLIPS_DIR = "clips"

    /** The FileProvider's authority is the app id plus this, so Trace and Trace dev don't clash. */
    const val AUTHORITY_SUFFIX = ".clips"
}
