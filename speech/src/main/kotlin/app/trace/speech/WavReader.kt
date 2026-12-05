package app.trace.speech

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Reads WAV files in the one format the speech engine takes: 16 kHz, mono,
 * 16-bit PCM. Anything else is refused with a message that says how to convert it.
 *
 * Written in plain Kotlin rather than using sherpa-onnx's native WAV reader, so
 * format errors come back as readable messages, and so it can be unit-tested on
 * the PC without a phone (see WavReaderTest).
 *
 * `object` = a class with exactly one instance, created on first use. Kotlin's
 * replacement for a Java class that only has static methods.
 */
object WavReader {

    /** Reads [file] and returns its samples as floats between -1 and 1. */
    fun read(file: File): FloatArray = decode(file.readBytes())

    /** Same as [read], for WAV bytes already in memory. */
    fun decode(bytes: ByteArray): FloatArray {
        // WAV numbers are little-endian; Java's ByteBuffer defaults to big-endian.
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        require(bytes.size >= 12 && tag(buffer, 0) == "RIFF" && tag(buffer, 8) == "WAVE") {
            "Not a WAV file"
        }

        // After the 12-byte header, a WAV file is a list of chunks: a 4-letter id,
        // a 4-byte length, then the chunk's bytes. We need "fmt " (the format) and
        // "data" (the samples); others, like "LIST" (metadata), are skipped.
        // Positions are Long: a chunk length can be up to 4 GB, more than an Int holds.
        var format: Format? = null
        var position = 12L
        while (position + 8 <= bytes.size) {
            val id = tag(buffer, position.toInt())
            // getInt reads a signed Int; `and 0xFFFFFFFFL` reinterprets it as unsigned
            // (`and` is Kotlin's bitwise &).
            val length = buffer.getInt(position.toInt() + 4).toLong() and 0xFFFFFFFFL
            val start = position + 8
            when (id) {
                "fmt " -> format = readFormat(buffer, start.toInt())
                "data" -> {
                    val dataFormat = checkNotNull(format) { "WAV file has its samples before its format" }
                    dataFormat.requireSpeechFormat()
                    // Recorders that stream sometimes leave a placeholder length;
                    // never read past the end of the file.
                    val end = minOf(start + length, bytes.size.toLong())
                    return toFloats(buffer, start.toInt(), end.toInt())
                }
            }
            position = start + length + (length % 2) // chunks are padded to an even length
        }
        throw IllegalArgumentException("WAV file has no samples ('data' chunk)")
    }

    // `private class` = only visible inside WavReader. A data class gets a readable
    // toString() for free, which shows up in error messages.
    private data class Format(val encoding: Int, val channels: Int, val sampleRate: Int, val bitsPerSample: Int) {
        fun requireSpeechFormat() = require(
            encoding == PCM && channels == 1 && sampleRate == Transcriber.SAMPLE_RATE && bitsPerSample == 16,
        ) {
            // "$x" and "${...}" inside a string insert a value: Kotlin's string templates.
            "Need a 16 kHz mono 16-bit PCM WAV; this one is $sampleRate Hz, $channels channel(s), " +
                "$bitsPerSample-bit, encoding $encoding. " +
                "Convert it with: ffmpeg -i <input> -ar 16000 -ac 1 -c:a pcm_s16le <output>.wav"
        }
    }

    /** Where a WAV file's samples are: byte position of the first one, and how many there are. */
    data class Samples(val offset: Long, val count: Long) {
        val seconds: Double get() = count.toDouble() / Transcriber.SAMPLE_RATE
    }

    /**
     * Finds the samples of a (possibly hour-long) WAV file without reading them:
     * only the chunk headers are read. Pair it with [readRange] to work through
     * a long recording piece by piece, in constant memory. A 2-hour conversation
     * is 230 MB on disk and would be 460 MB as floats: too much to hold at once.
     */
    fun locate(file: File): Samples = RandomAccessFile(file, "r").use { raf ->
        val head = ByteArray(12)
        raf.readFully(head)
        val buffer = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
        require(tag(buffer, 0) == "RIFF" && tag(buffer, 8) == "WAVE") { "Not a WAV file" }
        var format: Format? = null
        var position = 12L
        val chunkHeader = ByteArray(8)
        while (position + 8 <= raf.length()) {
            raf.seek(position)
            raf.readFully(chunkHeader)
            val header = ByteBuffer.wrap(chunkHeader).order(ByteOrder.LITTLE_ENDIAN)
            val id = tag(header, 0)
            val length = header.getInt(4).toLong() and 0xFFFFFFFFL
            val start = position + 8
            when (id) {
                "fmt " -> {
                    val fmt = ByteArray(16)
                    raf.readFully(fmt)
                    format = readFormat(ByteBuffer.wrap(fmt).order(ByteOrder.LITTLE_ENDIAN), 0)
                }
                "data" -> {
                    checkNotNull(format) { "WAV file has its samples before its format" }.requireSpeechFormat()
                    val end = minOf(start + length, raf.length())
                    return Samples(start, (end - start) / 2)
                }
            }
            position = start + length + (length % 2)
        }
        throw IllegalArgumentException("WAV file has no samples ('data' chunk)")
    }

    /** Reads [count] samples starting at sample number [from] (fewer at the end of the file). */
    fun readRange(file: File, samples: Samples, from: Long, count: Int): FloatArray {
        val available = (samples.count - from).coerceIn(0, count.toLong()).toInt()
        if (available == 0) return FloatArray(0)
        val bytes = ByteArray(available * 2)
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(samples.offset + from * 2)
            raf.readFully(bytes)
        }
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return toFloats(buffer, 0, bytes.size)
    }

    private const val PCM = 1 // WAV encoding code for plain integer samples

    private fun readFormat(buffer: ByteBuffer, at: Int) = Format(
        encoding = buffer.getShort(at).toInt() and 0xFFFF,
        channels = buffer.getShort(at + 2).toInt() and 0xFFFF,
        sampleRate = buffer.getInt(at + 4),
        bitsPerSample = buffer.getShort(at + 14).toInt() and 0xFFFF,
    )

    // 16-bit samples run from -32768 to 32767; dividing by 32768 gives -1.0 to just under 1.0.
    // FloatArray(n) { i -> ... } creates the array and fills slot i with the lambda's result.
    private fun toFloats(buffer: ByteBuffer, from: Int, to: Int): FloatArray =
        FloatArray((to - from) / 2) { i -> buffer.getShort(from + 2 * i) / 32768f }

    private fun tag(buffer: ByteBuffer, at: Int): String =
        String(CharArray(4) { i -> buffer.get(at + i).toInt().toChar() })
}
