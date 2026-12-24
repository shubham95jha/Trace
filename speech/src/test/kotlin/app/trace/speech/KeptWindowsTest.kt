package app.trace.speech

import java.io.File
import java.util.Random
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Decision 860: a transcription interrupted after any 10-minute window and continued gives exactly the lines and
 * speakers of one run without interruption. The models are replaced by a made-up window function.
 */
class KeptWindowsTest {
    @get:Rule val folder = TemporaryFolder()

    private val file get() = File(folder.root, "keep/7.windows")
    private fun kept(key: String = "recording A") = KeptWindows(file, key) { throw AssertionError("problem with the file", it) }

    private val people = Random(1).let { r -> List(4) { FloatArray(512) { r.nextGaussian().toFloat() } } }
    private val me = near(people[0], 99)

    /** The voice, a little different every time, as real voiceprints are. */
    private fun near(voice: FloatArray, seed: Int): FloatArray =
        Random(seed.toLong()).let { r -> FloatArray(voice.size) { voice[it] + 0.4f * r.nextGaussian().toFloat() } }

    /** What the models would give for window [w]: always the same for the same window, numbering speakers in its own way. */
    private fun window(w: Int): WindowResult {
        val r = Random(w * 31L)
        val order = people.indices.shuffled(r)
        val pieces = ArrayList<Piece>()
        var at = w * 600.0
        repeat(30) { i ->
            val length = 1 + r.nextDouble() * 19
            val who = when (i) {
                7 -> null // nobody known
                11 -> WindowSpeaker(w, 100_000 + i) // missed by diarization, with a voiceprint of its own
                else -> WindowSpeaker(w, r.nextInt(people.size))
            }
            pieces += Piece(at, at + length, who, "टुकड़ा $w-$i word", if (i % 3 == 0) listOf(r.nextFloat(), r.nextFloat(), 0.1f) else null)
            at += length + r.nextDouble()
        }
        val prints = linkedMapOf<WindowSpeaker, FloatArray>()
        for (id in people.indices) if (id != 3 || w % 2 == 0) prints[WindowSpeaker(w, id)] = near(people[order[id]], w * 10 + id)
        prints[WindowSpeaker(w, 100_011)] = near(people[1], w * 10 + 9)
        val heard = pieces.filter { it.speaker != null }.groupBy { it.speaker!! }.mapValues { (_, p) -> p.minOf { it.start } }
        return WindowResult(pieces, prints, heard)
    }

    private val uninterrupted = runBlocking { transcribeWindows(WINDOWS, null, me) { window(it) } }

    @Test
    fun `the made-up conversation has me and other speakers in it`() {
        val speakers = uninterrupted.map { it.speaker }.toSet()
        assertTrue("$speakers", SpeakerLabels.ME in speakers && speakers.count { it > 0 } >= 2)
        assertTrue(uninterrupted.any { it.scores != null })
    }

    @Test
    fun `interrupted after any window and continued gives the same lines and speakers`() = runBlocking {
        for (stop in 0..WINDOWS) {
            file.delete()
            try {
                transcribeWindows(WINDOWS, kept(), me) { w -> if (w == stop) throw CancellationException("a new recording") else window(w) }
                assertEquals("only a run that isn't stopped gets to the end", WINDOWS, stop)
            } catch (e: CancellationException) {
                // as when the service stops
            }
            val done = ArrayList<Int>()
            val continued = transcribeWindows(WINDOWS, kept(), me) { w -> done += w; window(w) }
            assertEquals("stopped in window $stop", uninterrupted, continued)
            assertEquals("no finished window is done twice", (stop until WINDOWS).toList(), done)
        }
    }

    @Test
    fun `interrupted in every window, again and again`() = runBlocking {
        var runs = 0
        var result: List<LabelledSegment>? = null
        while (result == null) {
            runs++
            var first = true
            result = try {
                transcribeWindows(WINDOWS, kept(), me) { w -> if (first) window(w).also { first = false } else throw CancellationException("closed") }
            } catch (e: CancellationException) {
                null
            }
        }
        assertEquals(uninterrupted, result)
        assertEquals(WINDOWS, runs)
    }

    @Test
    fun `closed in the middle of writing - only the last window is done again`() = runBlocking {
        for (w in 0 until 2) kept().add(w, window(w))
        val afterTwo = file.length()
        kept().add(2, window(2))
        val whole = file.readBytes()
        for (cut in afterTwo.toInt() until whole.size step 997) {
            file.writeBytes(whole.copyOf(cut))
            assertEquals(2, kept().load().size)
            assertEquals("the damaged end is cut off", afterTwo, file.length())
        }
        // The new end is written where the damaged one was.
        assertEquals(uninterrupted, transcribeWindows(WINDOWS, kept(), me) { window(it) })
        assertEquals(WINDOWS, kept().load().size)
    }

    @Test
    fun `a file cut anywhere or with a wrong byte never gives wrong windows`() {
        for (w in 0 until 2) kept().add(w, window(w))
        val whole = file.readBytes()
        val r = Random(5)
        repeat(300) {
            val bad = whole.copyOf()
            val at = r.nextInt(bad.size)
            if (it % 2 == 0) file.writeBytes(whole.copyOf(at)) else { bad[at] = (bad[at] + 1).toByte(); file.writeBytes(bad) }
            val loaded = kept().load()
            assertTrue(loaded.size < 2)
            loaded.forEachIndexed { w, result -> assertEquals(window(w).pieces, result.pieces) }
        }
    }

    @Test
    fun `windows of something else are thrown away`() = runBlocking {
        kept("recording A").add(0, window(0))
        assertEquals(emptyList<WindowResult>(), kept("recording B").load())
        assertFalse(file.exists())
    }

    @Test
    fun `another recording, language, model or word scores - another key`() {
        val wav = folder.newFile("conv-1.wav").apply { writeBytes(ByteArray(100)) }
        val model = folder.newFile("model.onnx").apply { writeBytes(ByteArray(10)) }
        fun key(w: File = wav, samples: Long = 28, language: ConversationLanguage = ConversationLanguage.HINDI, scores: Boolean = false) =
            ConversationTranscriber.windowsKey(w, samples, language, scores, listOf(model))
        val before = key()
        assertEquals("the same again after a restart", before, key())
        assertNotEquals(before, key(w = folder.newFile("conv-2.wav").apply { writeBytes(ByteArray(100)) }))
        assertNotEquals(before, key(samples = 29))
        assertNotEquals(before, key(language = ConversationLanguage.ENGLISH))
        assertNotEquals(before, key(scores = true))
        model.writeBytes(ByteArray(11))
        assertNotEquals(before, key())
    }

    @Test
    fun `a full phone doesn't stop the transcription`() = runBlocking {
        val blocked = File(folder.newFile("not-a-folder"), "7.windows") // can't be written
        var problems = 0
        val result = transcribeWindows(WINDOWS, KeptWindows(blocked, "k") { problems++ }, me) { window(it) }
        assertEquals(uninterrupted, result)
        assertEquals("said once", 1, problems)
    }

    private companion object {
        const val WINDOWS = 5
    }
}
