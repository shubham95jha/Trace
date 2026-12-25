package app.trace.android.voice

import app.trace.android.data.FakeNoteDao
import app.trace.android.data.NoteRepository
import app.trace.speech.SpeechModels
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceNotesTest {

    @Test
    fun startTimeComesFromTheFileName() {
        assertEquals(1_733_393_712_000L, VoiceNotes.startTimeOf("voice-1733393712000.wav"))
        assertEquals(1_733_393_712_000L, VoiceNotes.startTimeOf("voice-1733393712000.wav.part"))
        assertNull(VoiceNotes.startTimeOf("other-1733393712000.wav"))
        assertNull(VoiceNotes.startTimeOf("voice-abc.wav"))
    }

    @Test
    fun onlyOldUnreferencedFinishedRecordingsAreUnused() {
        val dir = Files.createTempDirectory("voice-test").toFile()
        val now = System.currentTimeMillis()
        fun file(name: String, ageMinutes: Long) = File(dir, name).apply {
            writeText("x")
            setLastModified(now - ageMinutes * 60_000)
        }
        val kept = file("voice-1.wav", ageMinutes = 60)      // a note refers to it
        val orphan = file("voice-2.wav", ageMinutes = 60)    // its note was deleted
        val fresh = file("voice-3.wav", ageMinutes = 1)      // its note may be being saved right now
        val part = file("voice-4.wav.part", ageMinutes = 60) // recovered separately, never deleted here
        val unused = VoiceNotes.unusedAudio(listOf(kept, orphan, fresh, part), referenced = setOf("voice-1.wav"), nowMillis = now)
        assertEquals(listOf(orphan), unused)
    }

    @Test
    fun recordingsWithoutExtensionFromOlderBuildsAreCleanedToo() {
        val dir = Files.createTempDirectory("voice-test").toFile()
        val now = System.currentTimeMillis()
        fun file(name: String) = File(dir, name).apply { writeText("x"); setLastModified(now - 3_600_000) }
        val legacyKept = file("voice-10")
        val legacyOrphan = file("voice-11")
        val restoredOrphan = file("voice-12-restored-1")
        val part = file("voice-13.part")
        val other = file("notes.txt")
        val unused = VoiceNotes.unusedAudio(
            listOf(legacyKept, legacyOrphan, restoredOrphan, part, other), referenced = setOf("voice-10"), nowMillis = now,
        )
        assertEquals(listOf(legacyOrphan, restoredOrphan), unused)
    }

    @Test
    fun newRecordingsAreWavFiles() {
        assertEquals("voice-42.wav.part", VoiceNotes.recordingName(42))
        assertEquals(42L, VoiceNotes.startTimeOf(VoiceNotes.recordingName(42)))
    }

    /** Voice notes in [dir] on a fake database, with a transcription queue that is never started. */
    private fun voiceNotes(dir: File, dao: FakeNoteDao, keepUnused: Boolean = false): VoiceNotes {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val repository = NoteRepository(dao, scope)
        val models = SpeechModels(File(dir, "no-models"))
        return VoiceNotes(dir, repository, TranscriptionQueue(scope, repository, models, dir), keepUnused = { keepUnused })
    }

    /** Decision 823: ✕ on a recording can be undone. */
    @Test
    fun aCancelledRecordingComesBackWithUndo() = runBlocking {
        val dir = Files.createTempDirectory("voice-test").toFile()
        val dao = FakeNoteDao()
        val voice = voiceNotes(dir, dao)
        val part = File(dir, "voice-5000.wav.part").apply { writeText("audio") }
        val aside = voice.setAside(part)!!
        assertEquals(emptyList<File>(), dir.listFiles()!!.filter { it.name.endsWith(VoiceNotes.PART) })
        val note = voice.bringBack(aside, durationMs = 9_000)!!
        assertEquals("voice-5000.wav", note.audioFile)
        assertEquals(5_000L, note.createdAt)
        assertEquals("audio", File(dir, "voice-5000.wav").readText())
    }

    /** Trace opened by "Record" on the widget: it records while the clean-up at the start still runs. */
    @Test
    fun theCleanUpAtTheStartLeavesARecordingThatIsGoingOnAlone() = runBlocking {
        val dir = Files.createTempDirectory("voice-test").toFile()
        val dao = FakeNoteDao()
        val voice = voiceNotes(dir, dao)
        val part = voice.newRecordingFile(5_000).apply { writeText("audio") }
        val aside = voice.setAside(voice.newRecordingFile(6_000).apply { writeText("audio") })!!
        voice.recoverAndClean()
        assertEquals("still being written", true, part.exists())
        assertEquals("its Undo is still on offer", true, aside.exists())
        assertEquals("voice-5000.wav", voice.finish(part, durationMs = 9_000)!!.audioFile)
    }

    @Test
    fun aCancelledRecordingWithoutUndoGoesAtTheNextStart_andMakesNoNote() = runBlocking {
        val dir = Files.createTempDirectory("voice-test").toFile()
        val dao = FakeNoteDao()
        val aside = voiceNotes(dir, dao).setAside(File(dir, "voice-5000.wav.part").apply { writeText("audio") })!!
        voiceNotes(dir, dao).recoverAndClean()
        assertEquals(false, aside.exists())
        assertEquals(0, dao.notes.size)
    }

    /** Decision 825: after the database was damaged, a recording "without a note" may be all that's left of one. */
    @Test
    fun nothingIsCleanedUpWhileTheDatabaseIsDamaged() = runBlocking {
        val dir = Files.createTempDirectory("voice-test").toFile()
        val recording = File(dir, "voice-1.wav").apply { writeText("audio"); setLastModified(System.currentTimeMillis() - 3_600_000) }
        // Log doesn't exist in PC tests, so only the kept case can run here; the deleted one is unusedAudio's test above.
        voiceNotes(dir, FakeNoteDao(), keepUnused = true).recoverAndClean()
        assertEquals("audio", recording.readText())
    }
}
