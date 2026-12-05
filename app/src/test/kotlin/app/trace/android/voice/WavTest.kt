package app.trace.android.voice

import app.trace.speech.WavReader
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WavTest {
    private val dir: File = Files.createTempDirectory("wav-test").toFile()

    @Test
    fun recordingReadsBackThroughTheSpeechModulesReader() {
        // What the recorder writes must be exactly what the transcriber accepts.
        val file = File(dir, "a.wav")
        val samples = ShortArray(16_000) { i -> ((i % 200) * 100 - 10_000).toShort() } // 1 s of a sawtooth
        WavFileWriter(file).use { writer ->
            writer.write(samples, 6_000) // written in uneven chunks, like the recorder does
            writer.write(samples.copyOfRange(6_000, 16_000))
            assertEquals(1_000, writer.durationMs)
        }
        assertEquals(44L + 32_000, file.length())
        val floats = WavReader.read(file)
        assertArrayEquals(FloatArray(16_000) { samples[it] / 32768f }, floats, 0f)
    }

    @Test
    fun repairFixesARecordingCutOffBeforeItsHeaderWasWritten() {
        val file = File(dir, "cut.wav.part")
        // A placeholder header (lengths 0), then 0.5 s of audio and half a sample: an app killed mid-write.
        file.writeBytes(Wav.header(0) + ByteArray(16_000) { 1 } + byteArrayOf(7))
        assertEquals(500, Wav.repair(file))
        assertEquals(44L + 16_000, file.length())
        assertEquals(8_000, WavReader.read(file).size)
    }

    @Test
    fun repairOfATinyFileGivesAnEmptyRecording() {
        val file = File(dir, "empty.wav.part").apply { writeBytes(ByteArray(10)) }
        assertEquals(0, Wav.repair(file))
        assertEquals(44L, file.length())
    }

    @Test
    fun soundLevelGoesFromSilentToLoud() {
        assertEquals(0f, soundLevel(ShortArray(1600)), 0f)
        // 100 of 32768 ≈ -50 dB: a quiet room. (30 would be under the -60 dB floor, i.e. 0.)
        val quiet = soundLevel(ShortArray(1600) { if (it % 2 == 0) 100 else -100 })
        val loud = soundLevel(ShortArray(1600) { if (it % 2 == 0) 20_000 else -20_000 })
        assertTrue("quiet=$quiet loud=$loud", quiet in 0.01f..0.3f && loud > 0.9f)
        assertEquals(0f, soundLevel(ShortArray(0)), 0f)
    }

    @Test
    fun durationsReadLikeAClock() {
        assertEquals("0:00", formatDuration(999))
        assertEquals("0:42", formatDuration(42_000))
        assertEquals("10:00", formatDuration(600_000))
        assertEquals("1:02:05", formatDuration(3_725_000))
    }
}
