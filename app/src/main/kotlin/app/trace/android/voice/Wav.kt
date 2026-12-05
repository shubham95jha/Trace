package app.trace.android.voice

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Voice notes are stored as plain WAV files: 16 kHz, mono, 16-bit. That's the
 * exact format the speech engine reads (app.trace.speech.WavReader), so a
 * recording goes to the transcriber as is, with no conversion step.
 *
 * Pure Kotlin, no Android: tested on the PC (WavTest).
 */
object Wav {
    const val SAMPLE_RATE = 16_000
    const val HEADER_BYTES = 44
    private const val BYTES_PER_SECOND = SAMPLE_RATE * 2 // 2 bytes per 16-bit sample, one channel

    /** Length of [dataBytes] bytes of audio, in milliseconds. */
    fun durationMs(dataBytes: Long): Long = dataBytes * 1000 / BYTES_PER_SECOND

    /**
     * The 44-byte header at the start of every WAV file. It says the format and
     * how many bytes of audio follow. Laid out field by field, little-endian.
     */
    fun header(dataBytes: Long): ByteArray {
        // A WAV file's lengths are 32-bit; ours never come close (10 min = 19 MB).
        val data = dataBytes.coerceAtMost(0xFFFF_FFFFL - 36)
        return ByteBuffer.allocate(HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt((36 + data).toInt())       // bytes after this field
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)                        // size of the format block below
            putShort(1)                       // 1 = plain PCM samples
            putShort(1)                       // channels: mono
            putInt(SAMPLE_RATE)
            putInt(BYTES_PER_SECOND)          // byte rate
            putShort(2)                       // bytes per sample frame
            putShort(16)                      // bits per sample
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(data.toInt())
        }.array()
    }

    /**
     * Fixes the header of a recording that was cut off (the app was killed while
     * recording, so the lengths were never filled in). Every byte after the
     * header is audio, so the file's own length tells us the true value.
     * An odd trailing byte (half a sample) is dropped. Returns the duration in ms.
     */
    fun repair(file: File): Long {
        RandomAccessFile(file, "rw").use { raf ->
            if (raf.length() < HEADER_BYTES) {
                raf.setLength(0)
                raf.write(header(0))
                return 0
            }
            val dataBytes = (raf.length() - HEADER_BYTES) and 1L.inv() // `inv()` = bitwise NOT: clears the last bit
            raf.setLength(HEADER_BYTES + dataBytes)
            raf.seek(0)
            raf.write(header(dataBytes))
            return durationMs(dataBytes)
        }
    }
}

/**
 * Writes a WAV file while recording: a placeholder header first, then audio as
 * it arrives, then the real lengths in the header when closed.
 *
 * Writing straight to the file (rather than collecting audio in memory) means
 * a long recording uses no extra memory, and if the app dies mid-recording the
 * audio up to that moment is on disk ([Wav.repair] makes it readable).
 */
class WavFileWriter(file: File) : Closeable {
    // RandomAccessFile: can jump back to the start to rewrite the header.
    private val raf = RandomAccessFile(file, "rw")
    private var buffer = ByteArray(0)

    /** Bytes of audio written so far (header not included). */
    var dataBytes = 0L
        private set // readable from outside, changeable only in here

    val durationMs: Long get() = Wav.durationMs(dataBytes)

    init {
        raf.setLength(0)
        raf.write(Wav.header(0))
    }

    /** Appends the first [count] samples of [samples]. */
    fun write(samples: ShortArray, count: Int = samples.size) {
        if (buffer.size < count * 2) buffer = ByteArray(count * 2)
        for (i in 0 until count) {
            val s = samples[i].toInt()
            buffer[2 * i] = s.toByte()                 // low byte first (little-endian)
            buffer[2 * i + 1] = (s shr 8).toByte()     // `shr` = Java's >>
        }
        raf.write(buffer, 0, count * 2)
        dataBytes += count * 2
    }

    override fun close() {
        raf.seek(0)
        raf.write(Wav.header(dataBytes))
        raf.fd.sync() // make sure it's really on the flash storage before we call it saved
        raf.close()
    }
}

/**
 * How loud [count] samples are, from 0 (silence) to 1 (very loud), for the
 * level bar while recording. Uses decibels over a 60 dB range, which matches
 * how loud things sound better than the raw average does.
 */
fun soundLevel(samples: ShortArray, count: Int = samples.size): Float {
    if (count <= 0) return 0f
    var sum = 0.0
    for (i in 0 until count) {
        val v = samples[i] / 32768.0
        sum += v * v
    }
    val rms = sqrt(sum / count)
    if (rms <= 0.0) return 0f
    val db = 20 * log10(rms) // 0 dB = loudest possible, -60 dB ≈ a quiet room
    return ((db + 60) / 60).toFloat().coerceIn(0f, 1f)
}

/** 42_000 ms -> "0:42", 3_725_000 ms -> "1:02:05". */
fun formatDuration(ms: Long): String {
    val totalSeconds = ms / 1000
    val hours = totalSeconds / 3600
    val minutes = totalSeconds % 3600 / 60
    val seconds = totalSeconds % 60
    // "%02d" = at least two digits, padded with 0 (as in Java's String.format).
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds) else "%d:%02d".format(minutes, seconds)
}
