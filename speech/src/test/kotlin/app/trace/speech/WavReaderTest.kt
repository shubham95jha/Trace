package app.trace.speech

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Runs on the PC's Java VM, no phone needed:
 *   ./gradlew :speech:testDebugUnitTest
 * Each test builds a small WAV file in memory and feeds it to WavReader.
 */
class WavReaderTest {

    @Test
    fun readsSixteenKhzMonoPcm() {
        val samples = WavReader.decode(wav(shortArrayOf(0, 16384, -32768, 32767)))
        assertArrayEquals(floatArrayOf(0f, 0.5f, -1f, 32767f / 32768f), samples, 1e-6f)
    }

    @Test
    fun skipsMetadataChunksIncludingOddLengthPadding() {
        // A 3-byte "LIST" chunk is followed by one padding byte before "data".
        val bytes = wav(shortArrayOf(100, -100), extraChunk = "LIST" to byteArrayOf(1, 2, 3))
        assertArrayEquals(floatArrayOf(100 / 32768f, -100 / 32768f), WavReader.decode(bytes), 1e-6f)
    }

    @Test
    fun readsToEndOfFileWhenDataLengthIsAPlaceholder() {
        val bytes = wav(shortArrayOf(1, 2, 3), dataLengthField = -1) // 0xFFFFFFFF, as streaming recorders write
        assertArrayEquals(floatArrayOf(1 / 32768f, 2 / 32768f, 3 / 32768f), WavReader.decode(bytes), 1e-6f)
    }

    @Test
    fun refusesOtherSampleRates() {
        // assertThrows takes the code to run as a lambda and returns the exception it threw.
        val error = assertThrows(IllegalArgumentException::class.java) {
            WavReader.decode(wav(shortArrayOf(0), sampleRate = 44_100))
        }
        assertTrue(error.message!!.contains("44100 Hz"))
    }

    @Test
    fun refusesStereo() {
        assertThrows(IllegalArgumentException::class.java) {
            WavReader.decode(wav(shortArrayOf(0, 0), channels = 2))
        }
    }

    @Test
    fun refusesFilesThatAreNotWav() {
        assertThrows(IllegalArgumentException::class.java) {
            WavReader.decode("ID3 this is an mp3".toByteArray())
        }
    }

    /** Builds a WAV file: header, optional extra chunk, "fmt ", then "data". */
    @Test
    fun readsALongFileInPieces() {
        // With a metadata chunk before the format, as some recorders write.
        val file = java.io.File.createTempFile("range", ".wav")
        try {
            file.writeBytes(wav(ShortArray(10) { (it * 100).toShort() }, extraChunk = "LIST" to byteArrayOf(1, 2, 3)))
            val samples = WavReader.locate(file)
            org.junit.Assert.assertEquals(10L, samples.count)
            assertArrayEquals(floatArrayOf(300 / 32768f, 400 / 32768f), WavReader.readRange(file, samples, 3, 2), 1e-6f)
            org.junit.Assert.assertEquals(2, WavReader.readRange(file, samples, 8, 5).size) // only 2 left
            org.junit.Assert.assertEquals(0, WavReader.readRange(file, samples, 10, 5).size)
        } finally {
            file.delete()
        }
    }

    private fun wav(
        samples: ShortArray,
        sampleRate: Int = 16_000,
        channels: Int = 1,
        extraChunk: Pair<String, ByteArray>? = null, // `"LIST" to bytes` makes a Pair
        dataLengthField: Int? = null,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        fun int32(value: Int) = out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array())
        fun int16(value: Int) = out.write(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(value.toShort()).array())
        fun chunk(id: String, body: ByteArray, lengthField: Int = body.size) {
            out.write(id.toByteArray(Charsets.US_ASCII))
            int32(lengthField)
            out.write(body)
            if (body.size % 2 == 1) out.write(0)
        }

        out.write("RIFF".toByteArray(Charsets.US_ASCII))
        int32(0) // total length: WavReader doesn't rely on it
        out.write("WAVE".toByteArray(Charsets.US_ASCII))
        extraChunk?.let { (id, body) -> chunk(id, body) } // `(id, body)` unpacks the Pair
        val format = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(1)                           // encoding: PCM
            .putShort(channels.toShort())
            .putInt(sampleRate)
            .putInt(sampleRate * channels * 2)     // bytes per second
            .putShort((channels * 2).toShort())    // bytes per frame
            .putShort(16)                          // bits per sample
            .array()
        chunk("fmt ", format)
        val data = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        samples.forEach { data.putShort(it) }
        chunk("data", data.array(), dataLengthField ?: (samples.size * 2))
        return out.toByteArray()
    }
}
