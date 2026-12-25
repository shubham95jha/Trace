package app.trace.android.tasks

import app.trace.android.data.Task
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskRulesTest {

    @Test
    fun wordsOfALine_areTheSameWhenReadAgain() {
        for (line in listOf("[ ] 10.30 am dentist", "[ ] 1.5 kg aloo", "[ ] 1. Buy milk", "- 2) - call bank...", "१०.३० दवाई", "[ ] ", "x".repeat(199) + ". y")) {
            val once = TaskRules.titleFromLine(line)
            assertEquals(line, once, TaskRules.titleFromLine(once))
            if (once.isNotEmpty()) assertNotNull(line, TaskRules.findLine(line, once))
        }
        assertEquals("10.30 am dentist", TaskRules.titleFromLine("10.30 am dentist"))
        assertEquals("1.5 kg aloo", TaskRules.titleFromLine("[ ] 1.5 kg aloo"))
        assertEquals("Buy milk", TaskRules.titleFromLine("[ ] 1. Buy milk"))
    }

    @Test
    fun setLineDone_twoLinesTheSame_ticksTheOpenOne() {
        assertEquals("[x] doodh\n[x] doodh", TaskRules.setLineDone("[x] doodh\n[ ] doodh", "doodh", true))
        assertEquals("Doodh list\ndoodh\n[x] doodh", TaskRules.setLineDone("Doodh list\ndoodh\n[ ] doodh", "doodh", true))
    }
    private val zone = ZoneId.of("Asia/Kolkata")

    @Test
    fun titleFromLine_dropsMarks() {
        assertEquals("get external drive", TaskRules.titleFromLine("[ ] get external drive"))
        assertEquals("call bank", TaskRules.titleFromLine("  - [x] call bank."))
        assertEquals("pay rent", TaskRules.titleFromLine("• pay rent"))
        assertEquals("book tickets", TaskRules.titleFromLine("2) book tickets"))
        assertEquals("Plain line", TaskRules.titleFromLine("Plain line"))
    }

    @Test
    fun setLineDone_ticksTheLinkedLine_byItsWords() {
        val text = "Task for tomorrow\n[ ] milk\n[ ] get drive\n"
        assertEquals("Task for tomorrow\n[ ] milk\n[x] get drive\n", TaskRules.setLineDone(text, "[ ] get drive", true))
        assertNull(TaskRules.setLineDone(text, "get drive", false)) // already like that
        assertNull(TaskRules.setLineDone(text, "get the drive", true)) // the line was edited: loose link
        assertNull(TaskRules.setLineDone("milk\nget drive", "get drive", true)) // no box to tick
        assertEquals("[ ] a\n[ ] b", TaskRules.setLineDone("[x] a\n[ ] b", "a", false))
    }

    @Test
    fun sections_todayIncludesOverdue() {
        val today = LocalDate.of(2026, 12, 23)
        fun t(id: Long, day: String?) = Task(id = id, title = "t$id", dueDay = day, createdAt = 0, updatedAt = 0)
        val s = TaskRules.sections(listOf(t(1, "2026-12-20"), t(2, "2026-12-23"), t(3, "2026-12-24"), t(4, null)), today)
        assertEquals(listOf(1L, 2L), s.today.map { it.id })
        assertEquals(listOf(3L), s.upcoming.map { it.id })
        assertEquals(listOf(4L), s.noDate.map { it.id })
        assertTrue(TaskRules.isOverdue(t(1, "2026-12-20"), today))
    }

    @Test
    fun dueDayFromNote_followsTheListsDay() {
        val written = ZonedDateTime.of(2026, 12, 22, 21, 0, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals(LocalDate.of(2026, 12, 23), TaskRules.dueDayFromNote(1, "task for tomorrow\n[ ] drive", written, zone))
        assertNull(TaskRules.dueDayFromNote(1, "Trip ideas\nGoa", written, zone))
    }

    @Test
    fun openNoteLines_skipsLinkedAndTicked() {
        val at = ZonedDateTime.of(2026, 12, 22, 9, 0, 0, 0, zone).toInstant().toEpochMilli()
        val notes = listOf(Triple(5L, "Aaj ke kaam\n[ ] milk\n[x] bank\n[ ] drive", at), Triple(6L, "Trip ideas\n- Goa", at))
        val linked = Task(title = "drive", noteId = 5, lineText = "[ ] drive", createdAt = 0, updatedAt = 0)
        val lines = TaskRules.openNoteLines(notes, listOf(linked), zone)
        assertEquals(listOf("milk"), lines.map { it.line })
        assertEquals("Aaj ke kaam", lines.single().noteTitle)
    }

    /** Decision 726: "Line changed in note" when the linked line no longer reads the same. */
    @Test
    fun changedLines_onlyEditedOrDeletedLinesOfNotesStillThere() {
        fun t(id: Long, note: Long?, line: String?, created: Long? = 100) =
            Task(id = id, title = "t$id", noteId = note, noteCreatedAt = created, lineText = line, createdAt = 0, updatedAt = 0)
        val notes = mapOf(
            1L to ("Task for kal\n[ ] milk\n[x] get the drive" to 100L),
            2L to ("Restored copy\n[ ] gas" to 999L),
        )
        val tasks = listOf(
            t(10, 1, "milk"), // same line: fine
            t(11, 1, "get drive"), // edited to "get the drive"
            t(12, 1, "call bank"), // deleted
            t(13, 2, "pay gas", created = 100), // a different note now has id 2: not this task's note
            t(14, 3, "anything"), // note gone: the task's dialog says so, not this
            t(15, 1, null), // no line (made from a suggested reminder)
            t(16, null, "milk"),
        )
        assertEquals(setOf(11L, 12L), TaskRules.changedLines(tasks, notes))
    }
}
