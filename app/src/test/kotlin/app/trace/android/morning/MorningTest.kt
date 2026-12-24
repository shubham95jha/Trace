package app.trace.android.morning

import app.trace.android.data.Note
import app.trace.android.data.NoteType
import app.trace.android.data.Task
import app.trace.android.reminders.Reminder
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MorningTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 12, 23)
    private val morning = ZonedDateTime.of(2026, 12, 23, 8, 0, 0, 0, zone)

    private fun ms(day: LocalDate, hour: Int, minute: Int = 0) = day.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
    private fun task(id: Long, title: String, due: String?, done: Boolean = false, remindAt: Long? = null, noteId: Long? = null, lineText: String? = null) =
        Task(id = id, title = title, dueDay = due, done = done, doneAt = if (done) ms(today, 7) else null, remindAt = remindAt,
            noteId = noteId, lineText = lineText, createdAt = id, updatedAt = id, position = id)
    private fun note(id: Long, text: String, at: Long, type: NoteType = NoteType.TEXT) = Note(id = id, text = text, createdAt = at, type = type)
    private fun build(
        tasks: List<Task> = emptyList(),
        notes: List<Note> = emptyList(),
        reminders: List<Reminder> = emptyList(),
        rung: List<Reminder> = emptyList(),
        now: ZonedDateTime = morning,
        justTicked: Set<Long> = emptySet(),
    ) = Morning.build(Morning.Input(tasks, reminders, rung, notes, now, justTicked))

    @Test
    fun overdueAndToday_inThatOrder_laterAndUndatedLeftOut() {
        val c = build(
            listOf(
                task(1, "today one", "2026-12-23"),
                task(2, "overdue", "2026-12-20"),
                task(3, "tomorrow", "2026-12-24"),
                task(4, "no date", null),
                task(5, "yesterday", "2026-12-22"),
            ),
        )
        assertEquals(listOf("overdue", "yesterday", "today one"), c.tasks.map { it.task.title })
        assertEquals(listOf(true, true, false), c.tasks.map { it.overdue })
        assertEquals("Today: 3 tasks (2 overdue)", Morning.notificationTitle(c))
    }

    @Test
    fun doneTasksHidden_unlessTickedOnTheCardJustNow() {
        val tasks = listOf(task(1, "done earlier", "2026-12-23", done = true), task(2, "ticked here", "2026-12-23", done = true), task(3, "open", "2026-12-23"))
        assertEquals(listOf("open"), build(tasks).tasks.map { it.task.title })
        val kept = build(tasks, justTicked = setOf(2L))
        assertEquals(listOf("ticked here", "open"), kept.tasks.map { it.task.title })
        assertEquals(1, kept.openTaskCount) // a struck-through one isn't counted
    }

    @Test
    fun manyTasks_capped_withMoreCount() {
        val tasks = (1L..11L).map { task(it, "t$it", "2026-12-23") }
        val c = build(tasks)
        assertEquals(Morning.MAX_TASKS, c.tasks.size)
        assertEquals(3, c.moreTasks)
        assertEquals(11, c.openTaskCount)
    }

    @Test
    fun listLines_onlyThoseATapCanTick() {
        val note = Note(id = 9, text = "tasks\n[ ] 1.5 kg aloo\n☐ milk\n[ ]bread", createdAt = morning.minusHours(1).toInstant().toEpochMilli())
        assertEquals(listOf("1.5 kg aloo"), build(notes = listOf(note)).list!!.lines)
    }

    @Test
    fun listLines_alreadyTasks_notDoubled() {
        val list = note(10, "Task for tomorrow\n[ ] milk\n[ ] get drive\n[x] cut nails\n[ ] call bank", ms(today.minusDays(1), 22))
        val tasks = listOf(
            // made from the list's line ("Make task"): linked by its words
            task(1, "get drive", "2026-12-23", noteId = 10, lineText = "get drive"),
            // typed separately in Tasks with the same words
            task(2, "Call bank", "2026-12-23"),
        )
        val c = build(tasks, listOf(list))
        assertEquals(listOf("get drive", "Call bank"), c.tasks.map { it.task.title })
        assertEquals(listOf("milk"), c.list!!.lines) // ticked "cut nails" is gone too
        assertEquals(10L, c.list!!.noteId)
        assertEquals(today, c.list!!.day)
    }

    @Test
    fun listLines_linkedToADoneTask_stayHidden() {
        val list = note(10, "todo\n[ ] milk\n[ ] eggs", ms(today, 6))
        // ticked in Tasks a moment ago; the note's box follows a moment later, but either way it's not open work
        val c = build(listOf(task(1, "milk", "2026-12-23", done = true, noteId = 10, lineText = "milk")), listOf(list))
        assertEquals(listOf("eggs"), c.list!!.lines)
    }

    @Test
    fun newestList_isTheNewestDatedOne_notTomorrowsOrAnOldOne() {
        val old = note(1, "todo\n[ ] old thing", ms(today.minusDays(5), 9))
        val todays = note(2, "Aaj ke kaam\n[ ] sabzi\n[ ] bank", ms(today, 6))
        // written this morning for tomorrow: not today's work
        val forTomorrow = note(3, "Task for tomorrow\n[ ] pack bag", ms(today, 7))
        val c = build(notes = listOf(old, todays, forTomorrow))
        assertEquals(2L, c.list!!.noteId)
        assertEquals(listOf("sabzi", "bank"), c.list!!.lines)
        // only the 5-day-old one: too old
        assertNull(build(notes = listOf(old)).list)
        // a list without boxes: no ticks, so no "open" lines
        assertNull(build(notes = listOf(note(4, "todo\n- milk\n- eggs", ms(today, 6)))).list)
    }

    @Test
    fun listWrittenAfterMidnight_forTomorrow_isToday() {
        // "Task for tomorrow" at 00:40 means the day that just started (decision 561)
        val late = note(5, "Task for tomorrow\n[ ] dentist", ms(today, 0, 40))
        assertEquals(listOf("dentist"), build(notes = listOf(late)).list!!.lines)
    }

    @Test
    fun reminders_todayOnly_withNoteTitles_rungOnesMarked() {
        val n1 = note(1, "Call Ritu about the tent", ms(today.minusDays(2), 10))
        val n2 = note(2, "Pay electricity bill", ms(today.minusDays(3), 10))
        val n3 = note(3, "Old thing", ms(today.minusDays(3), 10))
        val c = build(
            notes = listOf(n1, n2, n3),
            reminders = listOf(
                Reminder(1, ms(today, 18), n1.createdAt),
                Reminder(3, ms(today.plusDays(1), 0, 0), n3.createdAt), // tomorrow 00:00: not today
                Reminder(99, ms(today, 19), 5), // its note is gone
            ),
            rung = listOf(
                Reminder(2, ms(today, 7), n2.createdAt),
                Reminder(3, ms(today.minusDays(1), 23, 59), n3.createdAt), // yesterday 23:59: not today
            ),
        )
        assertEquals(listOf("Pay electricity bill", "Call Ritu about the tent"), c.reminders.map { it.title })
        assertEquals(listOf(true, false), c.reminders.map { it.rang })
        assertEquals("Today: 1 reminder", Morning.notificationTitle(c))
    }

    @Test
    fun reminder_ofANoteWithANewIdOwner_isDropped() {
        val n = note(1, "Someone else", ms(today.minusDays(1), 10))
        assertTrue(build(notes = listOf(n), reminders = listOf(Reminder(1, ms(today, 18), 12345))).reminders.isEmpty())
    }

    @Test
    fun taskReminder_onlyListedWhenTheTaskIsntOnTheCardAlready() {
        val c = build(
            listOf(
                task(1, "due today with reminder", "2026-12-23", remindAt = ms(today, 17)),
                task(2, "due Friday, reminder today", "2026-12-25", remindAt = ms(today, 9)),
            ),
        )
        assertEquals(listOf("due today with reminder"), c.tasks.map { it.task.title })
        assertEquals(listOf("due Friday, reminder today"), c.reminders.map { it.title })
        assertEquals(2L, c.reminders.single().taskId)
    }

    @Test
    fun dayBoundary_justAfterMidnight_tasksMoveAndYesterdayIsTheDayBefore() {
        val tasks = listOf(task(1, "for the 23rd", "2026-12-23"), task(2, "for the 24th", "2026-12-24"))
        val nextMorning = ZonedDateTime.of(2026, 12, 24, 5, 0, 0, 0, zone)
        val c = build(tasks, now = nextMorning)
        assertEquals(listOf("for the 23rd", "for the 24th"), c.tasks.map { it.task.title })
        assertEquals(listOf(true, false), c.tasks.map { it.overdue })
        // a note at 23:59 on the 23rd is "yesterday" on the 24th; one at 00:00 on the 24th is not
        val y = build(notes = listOf(note(1, "late", ms(today, 23, 59)), note(2, "early", ms(today.plusDays(1), 0, 0))), now = nextMorning).yesterday!!
        assertEquals(1, y.notes)
    }

    @Test
    fun visible_from5amUntilNoon_unlessClosedTodayOrOff() {
        fun at(h: Int, m: Int) = ZonedDateTime.of(2026, 12, 23, h, m, 0, 0, zone)
        assertFalse(Morning.visible(at(4, 59), true, null))
        assertTrue(Morning.visible(at(5, 0), true, null))
        assertTrue(Morning.visible(at(11, 59), true, null))
        assertFalse(Morning.visible(at(12, 0), true, null))
        assertFalse(Morning.visible(at(8, 0), true, "2026-12-23"))
        assertTrue(Morning.visible(at(8, 0), true, "2026-12-22")) // closed yesterday: back today
        assertFalse(Morning.visible(at(8, 0), false, null))
    }

    @Test
    fun yesterday_countsByKind_skipsDigests_linksTheDigest() {
        val y = today.minusDays(1)
        val notes = listOf(
            note(1, "a", ms(y, 9)),
            note(2, "b", ms(y, 10)),
            note(3, "transcript", ms(y, 11), NoteType.CONVERSATION),
            note(4, "voice", ms(y, 12), NoteType.VOICE),
            note(5, "Daily digest · Tue 22 Dec 2026\n\n- stuff\n\n#digest", ms(y, 23)),
            note(6, "today's", ms(today, 7)),
        )
        val c = build(notes = notes)
        val yd = c.yesterday!!
        assertEquals(2, yd.notes)
        assertEquals(1, yd.conversations)
        assertEquals(1, yd.voice)
        assertEquals(5L, yd.digestNoteId)
        assertEquals("Yesterday: 2 notes, 1 voice note, 1 conversation", Morning.yesterdayText(yd))
        assertTrue(c.nothingToday)
        assertNull(Morning.notificationTitle(c)) // nothing for today: no notification
    }

    @Test
    fun nothingAtAll_isEmpty() {
        val c = build(notes = listOf(note(1, "old", ms(today.minusDays(9), 9))))
        assertTrue(c.isEmpty)
    }

    @Test
    fun notificationLines_openThingsOnly() {
        val list = note(10, "todo\n[ ] milk", ms(today, 6))
        val c = build(listOf(task(1, "pay rent", "2026-12-23"), task(2, "done", "2026-12-23", done = true)), listOf(list), justTicked = setOf(2L))
        assertEquals(listOf("☐ pay rent", "☐ milk"), Morning.notificationLines(c))
        assertEquals("Today: 1 task, 1 open box", Morning.notificationTitle(c))
    }
}
