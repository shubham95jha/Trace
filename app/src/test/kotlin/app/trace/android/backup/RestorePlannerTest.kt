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

    @Test
    fun duplicateInsideTheBackup_isAddedOnce() {
        val plan = RestorePlanner.plan(listOf(note(1, "a", 100), note(2, "a", 100)), emptySet(), columns, "id")
        assertEquals(1, plan.toInsert.size)
        assertEquals(1, plan.alreadyPresent)
    }
}
