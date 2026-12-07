package app.trace.android.backup

import org.junit.Assert.assertEquals
import org.junit.Test

class RestorePlannerTest {

    private fun note(id: Long, text: String, createdAt: Long, editedAt: Long? = null): Row =
        mapOf("id" to id, "text" to text, "createdAt" to createdAt, "type" to "TEXT", "editedAt" to editedAt)

    private val columns = setOf("id", "text", "createdAt", "type", "editedAt")

    @Test
    fun addsOnlyMissingNotes_withoutTheirOldIds() {
        val backup = listOf(note(1, "a", 100), note(2, "b", 200), note(3, "c", 300))
        // The phone already has "b" (under another id, as on a new phone).
        val existing = setOf(RestorePlanner.identityKey(note(7, "b", 200)))
        val plan = RestorePlanner.plan(backup, existing, columns, primaryKey = "id")
        assertEquals(1, plan.alreadyPresent)
        assertEquals(listOf("a", "c"), plan.toInsert.map { it["text"] })
        assertEquals(setOf("text", "createdAt", "type", "editedAt"), plan.toInsert.first().keys)
    }

    @Test
    fun conversationSegmentsFollowTheirNotesNewIds() {
        val backup = listOf(note(1, "a", 100), note(2, "b", 200), note(3, "c", 300))
        val existing = setOf(RestorePlanner.identityKey(note(9, "b", 200))) // "b" is already on the phone
        val plan = RestorePlanner.plan(backup, existing, columns, "id")
        assertEquals(listOf(1L, 3L), plan.oldIds)

        // Pretend the database gave the restored notes ids 41 and 42.
        val newIdOf = plan.oldIds.filterNotNull().zip(listOf(41L, 42L)).toMap()
        val segments = listOf(
            mapOf("id" to 10L, "noteId" to 1L, "startMs" to 0L, "endMs" to 900L, "speaker" to 0L, "text" to "x"),
            mapOf("id" to 11L, "noteId" to 2L, "startMs" to 0L, "endMs" to 900L, "speaker" to 1L, "text" to "y"), // note "b": skipped
            mapOf("id" to 12L, "noteId" to 3L, "startMs" to 5L, "endMs" to 9L, "speaker" to 1L, "text" to "z", "future" to "?"),
        )
        val rows = RestorePlanner.planChildren(
            segments, newIdOf, parentColumn = "noteId",
            tableColumns = setOf("id", "noteId", "startMs", "endMs", "speaker", "text"), primaryKey = "id",
        )
        assertEquals(listOf(41L, 42L), rows.map { it["noteId"] })
        assertEquals(listOf("x", "z"), rows.map { it["text"] })
        assertEquals(false, rows.any { "id" in it || "future" in it })
    }

    @Test
    fun restoringTwice_addsNothing() {
        val backup = listOf(note(1, "a", 100), note(2, "b", 200))
        val first = RestorePlanner.plan(backup, emptySet(), columns, "id")
        val afterFirst = first.toInsert.map(RestorePlanner::identityKey).toSet()
        val second = RestorePlanner.plan(backup, afterFirst, columns, "id")
        assertEquals(0, second.toInsert.size)
        assertEquals(2, second.alreadyPresent)
    }

    @Test
    fun editedSinceBackup_keepsBothVersions() {
        val backup = listOf(note(1, "old text", 100))
        val existing = setOf(RestorePlanner.identityKey(note(1, "new text", 100, editedAt = 150)))
        val plan = RestorePlanner.plan(backup, existing, columns, "id")
        assertEquals(1, plan.toInsert.size) // nothing is overwritten; the old version comes back beside it
    }

    @Test
    fun olderBackup_missingColumnsAreLeftToDefaults_unknownColumnsReported() {
        val oldRow = mapOf("id" to 1L, "text" to "v1 note", "createdAt" to 1L, "type" to "TEXT") // no editedAt
        val newerRow = oldRow + mapOf("createdAt" to 2L, "mystery" to "x")
        val plan = RestorePlanner.plan(listOf(oldRow, newerRow), emptySet(), columns, "id")
        assertEquals(setOf("text", "createdAt", "type"), plan.toInsert[0].keys)
        assertEquals(setOf("mystery"), plan.droppedColumns)
    }

    private fun recording(id: Long, text: String, createdAt: Long, file: String, pending: Boolean, type: String = "VOICE"): Row =
        mapOf("id" to id, "text" to text, "createdAt" to createdAt, "type" to type, "audioFile" to file, "transcriptPending" to if (pending) 1L else 0L)

    private val recordingColumns = setOf("id", "text", "createdAt", "type", "audioFile", "transcriptPending")

    /**
     * #190: a backup made while a recording waited for its transcript, restored,
     * transcribed by the phone, then restored again (or the next night's backup
     * restored too): the waiting copy is the same recording, not a new note.
     */
    @Test
    fun waitingRecording_isPresentOnceThePhoneTranscribedIt() {
        val backup = listOf(
            recording(1, "", 100, "voice-100", pending = true),
            recording(2, "", 200, "conv-200.wav", pending = true, type = "CONVERSATION"),
        )
        val first = RestorePlanner.plan(backup, emptySet(), recordingColumns, "id")
        assertEquals(2, first.toInsert.size)

        // The phone transcribed both: their text changed, so the text keys no longer match.
        val onPhone = listOf(recording(41, "pay the bill", 100, "voice-100", false), recording(42, "[0:01] Me: haan", 200, "conv-200.wav", false, "CONVERSATION"))
        val second = RestorePlanner.plan(
            backup,
            existingKeys = onPhone.map(RestorePlanner::identityKey).toSet(),
            tableColumns = recordingColumns,
            primaryKey = "id",
            existingRecordings = onPhone.mapNotNull(RestorePlanner::recordingKey).toSet(),
        )
        assertEquals(0, second.toInsert.size)
        assertEquals(2, second.alreadyPresent)
    }

    /** The match by recording is only for waiting notes: a finished transcript edited since the backup still comes back beside it (#41). */
    @Test
    fun finishedRecording_editedSinceBackup_stillKeepsBothVersions() {
        val backup = listOf(recording(1, "pay the bill", 100, "voice-100", pending = false))
        val onPhone = listOf(recording(41, "pay the electricity bill", 100, "voice-100", pending = false))
        val plan = RestorePlanner.plan(
            backup, onPhone.map(RestorePlanner::identityKey).toSet(), recordingColumns, "id",
            existingRecordings = onPhone.mapNotNull(RestorePlanner::recordingKey).toSet(),
        )
        assertEquals(1, plan.toInsert.size)
    }

    /** Same creation time and type but another recording: a different note. */
    @Test
    fun waitingRecording_withAnotherFile_isAdded() {
        val plan = RestorePlanner.plan(
            listOf(recording(1, "", 100, "voice-100", pending = true)), emptySet(), recordingColumns, "id",
            existingRecordings = setOf(listOf(100L, "VOICE", "voice-100-restored-1")),
        )
        assertEquals(1, plan.toInsert.size)
    }

    @Test
    fun duplicateInsideTheBackup_isAddedOnce() {
        val plan = RestorePlanner.plan(listOf(note(1, "a", 100), note(2, "a", 100)), emptySet(), columns, "id")
        assertEquals(1, plan.toInsert.size)
        assertEquals(1, plan.alreadyPresent)
    }

    private fun voice(createdAt: Long, file: String?): Row =
        mapOf("text" to "", "createdAt" to createdAt, "type" to "VOICE", "audioFile" to file, "transcriptPending" to 1L)

    @Test
    fun audio_freeNamesAreKept_takenNamesRenamed_identicalReused_missingLeftAlone() {
        val rows = listOf(
            voice(1, "voice-1.wav"), // name free → moved as is
            voice(2, "voice-2.wav"), // a different file has this name → renamed
            voice(3, "voice-3.wav"), // identical file already there → reused, nothing moved
            voice(4, "voice-4.wav"), // not in the backup → row unchanged, nothing moved
            note(5, "text note", 5),
        )
        val onPhone = setOf("voice-2.wav", "voice-2-restored-1.wav", "voice-3.wav")
        val plan = RestorePlanner.placeAudio(
            rows = rows,
            staged = setOf("voice-1.wav", "voice-2.wav", "voice-3.wav"),
            nameTaken = { it in onPhone },
            sameFile = { it == "voice-3.wav" },
        )
        assertEquals(
            listOf(
                RestorePlanner.FileMove("voice-1.wav", "voice-1.wav"),
                RestorePlanner.FileMove("voice-2.wav", "voice-2-restored-2.wav"),
            ),
            plan.moves,
        )
        assertEquals(
            listOf("voice-1.wav", "voice-2-restored-2.wav", "voice-3.wav", "voice-4.wav", null),
            plan.rows.map { it["audioFile"] },
        )
        assertEquals(rows[4], plan.rows[4])
    }

    @Test
    fun screenshotImages_followTheSameRules_inTheirOwnColumn() {
        val shot = { createdAt: Long, file: String? ->
            mapOf("text" to "OTP", "createdAt" to createdAt, "type" to "SCREENSHOT", "imageFile" to file, "audioFile" to null)
        }
        val rows = listOf(shot(1, "shot-a.webp"), shot(2, "shot-b.webp"), voice(3, "voice-1.wav"))
        val plan = RestorePlanner.placeFiles(
            rows = rows,
            column = Backups.IMAGE_FILE,
            staged = setOf("shot-a.webp", "shot-b.webp"),
            nameTaken = { it == "shot-b.webp" },
            sameFile = { false },
        )
        assertEquals(
            listOf(
                RestorePlanner.FileMove("shot-a.webp", "shot-a.webp"),
                RestorePlanner.FileMove("shot-b.webp", "shot-b-restored-1.webp"),
            ),
            plan.moves,
        )
        assertEquals(listOf("shot-a.webp", "shot-b-restored-1.webp", null), plan.rows.map { it["imageFile"] })
        assertEquals(rows[2], plan.rows[2]) // a voice note's audioFile is not touched by the image pass
    }
}
