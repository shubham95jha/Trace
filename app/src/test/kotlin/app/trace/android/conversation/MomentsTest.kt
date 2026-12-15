package app.trace.android.conversation

import app.trace.android.voice.Wav
import app.trace.speech.WavReader
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** ★ moments and "Share clip" (decision 396). */
class MomentsTest {

    @Test
    fun clipRange_isAbout20s_aroundTheMoment_slidInwardAtTheEdges() {
        assertEquals(45_000L..65_000L, Moments.clipRange(60_000, 600_000))
        assertEquals(0L..20_000L, Moments.clipRange(3_000, 600_000)) // near the start
        assertEquals(580_000L..600_000L, Moments.clipRange(599_000, 600_000)) // near the end
        assertEquals(0L..12_000L, Moments.clipRange(5_000, 12_000)) // a recording shorter than a clip
    }

    @Test
    fun clipName_saysOnlyWhere() {
        assertEquals("trace-clip-1-05.wav", Moments.clipName(65_000))
        assertEquals("trace-clip-1-02-05.wav", Moments.clipName(3_725_000))
    }

    @Test
    fun writeClip_cutsTheRightSamples_andKeepsOnlyTheNewestClip() {
        val dir = Files.createTempDirectory("moments").toFile()
        try {
            // 60 s of 16 kHz samples whose value is the second they're in.
            val seconds = 60
            val samples = ByteArray(seconds * Wav.SAMPLE_RATE * 2)
            for (i in 0 until seconds * Wav.SAMPLE_RATE) {
                val v = i / Wav.SAMPLE_RATE
                samples[2 * i] = v.toByte()
                samples[2 * i + 1] = 0
            }
            val recording = File(dir, "conv-1.wav").apply { writeBytes(Wav.header(samples.size.toLong()) + samples) }
            val clips = File(dir, "clips")
            Moments.writeClip(recording, atMs = 30_000, dir = clips)
            val clip = Moments.writeClip(recording, atMs = 40_000, dir = clips)
            assertEquals(listOf(clip.name), clips.list()!!.toList())
            val data = WavReader.locate(clip)
            assertEquals(20L * Wav.SAMPLE_RATE, data.count)
            val first = WavReader.readRange(clip, data, 0, 1).single()
            val last = WavReader.readRange(clip, data, data.count - 1, 1).single()
            assertEquals(25 / 32768f, first, 1e-7f) // starts at 0:25
            assertEquals(44 / 32768f, last, 1e-7f) // ends just before 0:45
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun fileProvider_servesOnlyTheClipsFolder() {
        val paths = listOf(File("src/main/res/xml/clip_paths.xml"), File("app/src/main/res/xml/clip_paths.xml")).first { it.isFile }.readText()
        val entries = Regex("<([a-z-]+-path)\\s+name=\"([^\"]*)\"\\s+path=\"([^\"]*)\"").findAll(paths).map { it.groupValues.drop(1) }.toList()
        assertEquals(listOf(listOf("cache-path", "clips", "clips/")), entries)
        assertTrue(Moments.CLIPS_DIR == "clips")
    }
}
