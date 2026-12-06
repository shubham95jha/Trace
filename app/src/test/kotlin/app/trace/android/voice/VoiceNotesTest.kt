package app.trace.android.voice

import java.io.File
import java.nio.file.Files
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
}
