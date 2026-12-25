package app.trace.android.voice

import android.util.Log
import app.trace.android.data.Note
import app.trace.android.data.NoteRepository
import java.io.File

/**
 * Voice notes' audio files, in the app's private `files/voice/` folder.
 *
 * File life cycle:
 *  1. Recording writes `voice-<start time>.wav.part`. The ".part" says "not
 *     finished": nothing else touches it.
 *  2. On stop, it is renamed to `voice-<start time>.wav`, and only then a VOICE
 *     note pointing to it is saved; then transcription starts.
 *  3. If the app is killed mid-recording, the next start repairs the ".part"
 *     file's header and saves it as a note anyway: a crash costs at most the
 *     last moment of audio, never the recording.
 *  4. Deleting a note leaves its file for now, so Undo can bring the note back
 *     with its audio. Files no note refers to are deleted on the next start.
 *  5. ✕ while recording renames the file to `voice-<start time>.wav.cancelled`, so Undo can still save it
 *     (decision 823). It is deleted when the Undo is gone, at the latest on the next start.
 */
class VoiceNotes(
    val voiceDir: File,
    private val repository: NoteRepository,
    private val transcription: TranscriptionQueue,
    /** True while the notes database is freshly damaged: recordings "without a note" stay (decision 825). */
    private val keepUnused: () -> Boolean = { false },
) {
    /**
     * Recordings begun since Trace started, by the name of their finished file. Trace opened by "Record" on a widget or
     * tile records while the clean-up at the start still runs: that one must not take it for a cut-off recording.
     */
    private val ofThisRun = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private fun cutOff(file: File, ending: String) =
        file.name.startsWith(PREFIX) && file.name.endsWith(ending) && file.name.removeSuffix(ending) !in ofThisRun

    /** A new file to record into. The name holds the start time, which becomes the note's date. */
    fun newRecordingFile(startedAt: Long): File {
        voiceDir.mkdirs()
        ofThisRun += recordingName(startedAt).removeSuffix(PART)
        return File(voiceDir, recordingName(startedAt))
    }

    fun audioFileOf(note: Note): File? = note.audioFile?.let { File(voiceDir, it) }

    /**
     * Turns a finished recording into a note and queues it for transcription.
     * Recordings shorter than [MIN_DURATION_MS] are dropped (a mis-tap), and
     * null is returned.
     */
    suspend fun finish(part: File, durationMs: Long): Note? {
        if (durationMs < MIN_DURATION_MS) {
            part.delete()
            return null
        }
        val done = File(voiceDir, part.name.removeSuffix(PART))
        val createdAt = startTimeOf(done.name) ?: part.lastModified()
        // null = no note was made; the .part file is still there and is recovered on the next start.
        val note = RecordingFile.keep(part, done) { repository.addVoice(done.name, durationMs, createdAt) } ?: return null
        transcription.kick()
        return note
    }

    fun discard(part: File) {
        part.delete()
    }

    /** ✕ on a recording: kept under another name for [bringBack]. Null when it couldn't be (then it's deleted). */
    fun setAside(part: File): File? {
        val aside = File(part.path.removeSuffix(PART) + CANCELLED)
        if (part.renameTo(aside)) return aside
        part.delete()
        return null
    }

    /** Undo for [setAside]: the recording becomes a note after all. Null as for [finish]; the recording is kept. */
    suspend fun bringBack(aside: File, durationMs: Long): Note? {
        val part = File(aside.path.removeSuffix(CANCELLED) + PART)
        return if (aside.renameTo(part)) finish(part, durationMs) else null
    }

    /**
     * Runs once at app start: saves recordings cut off by a crash, and deletes
     * audio files that no note refers to any more (deleted notes).
     */
    suspend fun recoverAndClean() {
        val files = voiceDir.listFiles()?.toList() ?: return
        for (part in files.filter { cutOff(it, PART) }) { // conversations recover their own (conv-*)
            Log.i(TAG, "Recovering cut-off recording ${part.name}")
            finish(part, Wav.repair(part))
        }
        // Cancelled recordings whose Undo ended with the last run of Trace.
        files.filter { cutOff(it, CANCELLED) }.forEach { it.delete() }
        val referenced = repository.allAudioFiles()
        if (keepUnused()) return // asked after reading the notes: that is what finds the damage
        val now = System.currentTimeMillis()
        for (file in unusedAudio(voiceDir.listFiles()?.toList().orEmpty(), referenced, now)) {
            Log.i(TAG, "Deleting unused audio ${file.name}")
            file.delete()
        }
    }

    companion object {
        private const val TAG = "Trace"
        const val PREFIX = "voice-"
        const val PART = ".part"
        const val CANCELLED = ".cancelled"
        const val MIN_DURATION_MS = 500L

        /** "voice-<ms>.wav.part". DECISIONS.md #81: builds before 6 Dec 2026 left out ".wav". */
        fun recordingName(startedAt: Long): String = "$PREFIX$startedAt.wav$PART"

        /**
         * A finished recording: any ".wav", or a voice note recorded by a build
         * before 6 Dec 2026, which named them "voice-<ms>" with no extension
         * (DECISIONS.md #81). Those keep their names: notes refer to them.
         */
        fun isFinishedAudio(name: String): Boolean = name.endsWith(".wav") || LEGACY_NAME.matches(name)

        private val LEGACY_NAME = Regex("""voice-\d+(-restored-\d+)?""")

        /** "voice-1733393712000.wav" -> 1733393712000; null if the name isn't ours. */
        fun startTimeOf(name: String): Long? =
            name.removePrefix(PREFIX).substringBefore('.').toLongOrNull()?.takeIf { name.startsWith(PREFIX) }

        /**
         * Finished audio files that no note refers to. Files changed in the last
         * 10 minutes are spared, in case a note for one is being saved right now.
         */
        fun unusedAudio(files: List<File>, referenced: Set<String>, nowMillis: Long): List<File> =
            files.filter {
                it.isFile && isFinishedAudio(it.name) && it.name !in referenced &&
                    nowMillis - it.lastModified() > 10 * 60 * 1000
            }
    }
}
