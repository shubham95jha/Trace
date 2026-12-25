package app.trace.ai.ask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class TaskListsTest {
    @Test
    fun `an item's place is its own words, not the box or number before them`() {
        val text = "tasks\n[x] x-ray report\n[ ] 1 kg atta"
        val list = TaskLists.parse(RetrievalNote(1, text, 0, NoteKind.TEXT.kind), ZoneId.of("Asia/Kolkata"))!!
        assertEquals(listOf("x-ray report", "1 kg atta"), list.items.map { text.substring(it.range) })
    }


    private val zone = ZoneId.of("Asia/Kolkata")
    private fun at(day: Int, hour: Int, minute: Int = 0, month: Int = 12) =
        LocalDate.of(2026, month, day).atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
    private val date: (Long) -> String = { "day $it" }

    // Shapes of the user's own lists (made up words): a "tomorrow" list typed after midnight, a checklist.
    private val tomorrowList = RetrievalNote(
        1,
        "task for tomorrow\n* buy a pen drive\n* give the pen drive to Ravi\n* take down the lights\n\nnote for claude:- please make these a checklist",
        at(16, 0, 21), "text",
    )
    private val checklist = RetrievalNote(
        2,
        "todo list\n\n[x] sort the laundry\n[x] start the machine\n[x] trim nails\n[ ] hang the clothes\n[ ] draft a message\n[ ]",
        at(21, 13, 37), "text",
    )
    private val oldPlan = RetrievalNote(
        3,
        "### 11 December – Final Task Plan\n\n### 1. Ravi\n\n* bring flowers\n* call the band\n\nMorning calls\n\n* photographer at 9",
        at(11, 1, 36), "text",
    )
    private val claudeTask = RetrievalNote(4, "#task Back up the key\n⏱ 10 min\nDone? Write: done", at(20, 1, 6), "text")
    private val remark = RetrievalNote(5, "notes for claude\n* the tasks should have a checklist\n* pin notes", at(8, 9), "text")
    private val chat = RetrievalNote(6, "[0:01] Speaker 1: kal ke kaam karna hai", at(15, 12), "conversation")
    private val notes = listOf(tomorrowList, checklist, oldPlan, claudeTask, remark, chat)

    private fun ask(question: String, today: LocalDate, notes: List<RetrievalNote> = this.notes) =
        CodeAnswers.answer(question, QuestionFilters.parse(question, today), notes, zone, date, AnswerStyle.of(question).language, today = today)

    @Test fun `finds task lists and their items`() {
        val t = TaskLists.parse(tomorrowList, zone)!!
        assertEquals("task for tomorrow", t.title)
        assertEquals(listOf("buy a pen drive", "give the pen drive to Ravi", "take down the lights"), t.items.map { it.text })
        assertFalse(t.checklist)
        // Each item's range points at its text in the note.
        t.items.forEach { assertEquals(it.text, tomorrowList.text.substring(it.range.first, it.range.last + 1)) }

        val c = TaskLists.parse(checklist, zone)!!
        assertTrue(c.checklist)
        assertEquals(listOf("hang the clothes", "draft a message"), c.open.map { it.text })
        assertEquals(3, c.doneCount)

        assertEquals("11 December – Final Task Plan", TaskLists.parse(oldPlan, zone)!!.title)
        assertNull("a #task note is one task by Claude", TaskLists.parse(claudeTask, zone))
        assertNull("no task title, no tick boxes", TaskLists.parse(remark, zone))
        assertNull("only typed notes", TaskLists.parse(chat, zone))
        assertNull(TaskLists.parse(RetrievalNote(9, "Shopping\n* milk\n* bread", at(20, 10), "text"), zone))
        // Plain lines under a task title, and other tick marks.
        assertEquals(listOf("call the bank", "pay rent"), TaskLists.parse(RetrievalNote(10, "Aaj ke kaam\ncall the bank\npay rent\n\nrandom thought", at(20, 9), "text"), zone)!!.items.map { it.text })
        val glyphs = TaskLists.parse(RetrievalNote(11, "groceries\n☐ milk\n✅ eggs\n- [X] bread", at(20, 9), "text"), zone)!!
        assertEquals(listOf(false, true, true), glyphs.items.map { it.done })
    }

    @Test fun `a tomorrow list written after midnight is for that day, one written in the evening for the next`() {
        assertEquals(LocalDate.of(2026, 12, 16), TaskLists.parse(tomorrowList, zone)!!.day)
        val evening = tomorrowList.copy(createdAt = at(15, 22, 30))
        assertEquals(LocalDate.of(2026, 12, 16), TaskLists.parse(evening, zone)!!.day)
        assertEquals(LocalDate.of(2026, 12, 21), TaskLists.parse(checklist, zone)!!.day)
        assertEquals(LocalDate.of(2026, 12, 11), TaskLists.parse(oldPlan, zone)!!.day)
    }

    @Test fun `today's tasks come from today's list only`() {
        val a = ask("what are my tasks for today", LocalDate.of(2026, 12, 16))!!
        assertEquals(CodeAnswer.Kind.TASKS, a.kind)
        assertEquals(listOf(1L), a.sources.map { it.noteId })
        assertTrue(a.text, a.text.startsWith("Your task list for today, “task for tomorrow” (16 Dec) [1]:"))
        assertTrue(a.text.contains("• take down the lights"))
        assertFalse("not the old plan", a.text.contains("flowers"))
        assertFalse("not the remark to Claude", a.text.contains("checklist"))
        assertEquals("[1] covers the items", "buy a pen drive", a.sources[0].text.substringBefore(" … "))
    }

    @Test fun `with no list for today the newest one's open items, ticked ones left out`() {
        for (q in listOf("what are my tasks for today", "aaj kya karna hai", "आज क्या करना है?", "Mene aaj kya kya task banaye?", "what do I have to do today?")) {
            val a = ask(q, LocalDate.of(2026, 12, 22))
            assertNotNull(q, a)
            assertEquals(q, listOf(2L), a!!.sources.map { it.noteId })
            assertTrue(q, a.text.contains("• hang the clothes\n• draft a message"))
            assertFalse(q, a.text.contains("trim nails"))
            assertFalse(q, a.text.contains("pen drive"))
        }
        val en = ask("what are my tasks for today", LocalDate.of(2026, 12, 22))!!.text
        assertTrue(en, en.startsWith("No task list for today (22 Dec) yet. Your newest one, “todo list” (21 Dec) [1]:"))
        assertTrue(en, en.endsWith("(3 ticked off as done.)"))
        val hi = ask("aaj kya karna hai", LocalDate.of(2026, 12, 22))!!.text
        assertTrue(hi, hi.startsWith("Aaj (22 Dec) ki koi task list nahi hai. Sabse nayi list, “todo list” (21 Dec) [1]:"))
    }

    @Test fun `pending, left, tomorrow, all and this week`() {
        val day = LocalDate.of(2026, 12, 22)
        for (q in listOf("pending tasks", "what's left?", "my to-do list", "What is still pending?")) {
            assertEquals(q, listOf(2L), ask(q, day)?.sources?.map { it.noteId })
        }
        // Tomorrow: the list written last night isn't for "tomorrow" on the 15th's evening... it is.
        val evening = LocalDate.of(2026, 12, 15)
        val t = ask("kal kya karna hai", evening, listOf(tomorrowList.copy(createdAt = at(15, 22, 30)), checklist.copy(createdAt = at(10, 9))))!!
        assertEquals(listOf(1L), t.sources.map { it.noteId })
        assertTrue(t.text, t.text.startsWith("Kal ki task list"))
        val all = ask("all pending tasks", day)!!
        assertEquals(listOf(2L, 1L, 3L), all.sources.map { it.noteId })
        assertTrue(all.text, all.text.startsWith("All your task lists, newest first:"))
        val week = ask("tasks this week", LocalDate.of(2026, 12, 17))!!
        assertEquals(listOf(1L), week.sources.map { it.noteId })
    }

    @Test fun `questions about something else stay with Gemma`() {
        val day = LocalDate.of(2026, 12, 16)
        for (q in listOf(
            "What are Preeti Bhabhi's tasks?",
            "Shubham ko 8 se 11 baje ke beech kya karna hai?",
            "What does Vivek Bhaiya have to do on the morning of 11 Dec?",
            "What tasks do I have for the wedding?",
            "Who do I have to call at 10 in the morning?",
            "mujhe market se kya kya laana hai",
            "How many notes did I make today?",
            "How much did I spend today?",
        )) {
            assertTrue(q, ask(q, day)?.kind != CodeAnswer.Kind.TASKS)
        }
        assertNull("no task list at all: Gemma", ask("pending tasks", day, listOf(remark, chat)))
    }

    /** Decision 670: tasks from Tasks first (today's and overdue), then the list's lines no task was made from. */
    @Test fun `tasks from Tasks come first and their note lines aren't listed twice`() {
        val day = LocalDate.of(2026, 12, 21)
        val planned = listOf(
            PlannedTask("Pay rent", LocalDate.of(2026, 12, 19), done = false),
            PlannedTask("hang the clothes", day, done = false, noteId = 2, lineText = "[ ] hang the clothes"),
            PlannedTask("Call bank", day.plusDays(1), done = false),
            PlannedTask("Done one", day, done = true),
        )
        val q = "what are my tasks for today"
        val a = CodeAnswers.answer(q, QuestionFilters.parse(q, day), notes, zone, date, AnswerStyle.of(q).language, today = day, planned = planned)!!
        assertTrue(a.text, a.text.startsWith("From Tasks [2]:\n• Pay rent (overdue, Sat 19 Dec)\n• hang the clothes\n\n"))
        assertFalse(a.text, a.text.contains("Call bank") || a.text.contains("Done one"))
        assertEquals("the list's line isn't listed again", 1, Regex("hang the clothes").findAll(a.text).count())
        assertTrue(a.text, a.text.contains("• draft a message"))
        // Only tasks, no list for that question: still answered.
        val k = "kal kya karna hai"
        val t = CodeAnswers.answer(k, QuestionFilters.parse(k, day), emptyList(), zone, date, AnswerStyle.of(k).language, today = day, planned = planned)!!
        assertEquals("Tasks se [1]:\n• Call bank", t.text)
        // A tap on the number opens Tasks (decision 745); the list's note keeps its own number.
        assertEquals(listOf(2L, TaskSources.SOURCE_ID), a.sources.map { it.noteId })
        assertEquals(listOf(TaskSources.SOURCE_ID), t.sources.map { it.noteId })
    }

    // ---- ticks and lists by name (decisions 733-734) ----

    private val packing = RetrievalNote(20, "[x] sunscreen\n[ ] swimsuit\n[ ] charger\n\nTitle: Goa packing", at(15, 21), "text")
    private val books = RetrievalNote(21, "Books to read 2027\n[ ] Sapiens\n[x] Atomic Habits", at(1, 22), "text")
    private val named = notes + packing + books

    @Test fun `Gemma reads ticks as words`() {
        val left = "Did I pack the sunscreen?"
        assertEquals("sunscreen (done);\nswimsuit (not done);\ncharger (not done);\n\nTitle: Goa packing", TaskLists.ticksForModel(packing.text, left))
        assertEquals("a … milk (done);\neggs (not done);", TaskLists.ticksForModel("a … - [x] milk\n* [] eggs", left))
        // Not ticks: transcript times, citations, an empty box.
        for (t in listOf("[0:12] Papa: haan", "see [x] later", "[ ]", "no boxes")) assertEquals(t, TaskLists.ticksForModel(t, left))
        // A question about something else leaves the lists in its prompt as they are.
        assertEquals(packing.text, TaskLists.ticksForModel(packing.text, "Where is the hotel?"))
    }

    @Test fun `what is left on a named list is answered from its boxes`() {
        val day = LocalDate.of(2026, 12, 23)
        val a = ask("Goa packing mein kya baaki hai?", day, named)!!
        assertEquals("Abhi baaki, “Goa packing” (15 Dec) [1]:\n• swimsuit\n• charger\n(1 ho gaye, tick lage hain.)", a.text)
        assertEquals(listOf(20L), a.sources.map { it.noteId })
        assertEquals("Still open, “Books to read 2027” (1 Dec) [1]:\n• Sapiens\n(1 ticked off as done.)", ask("Which books do I still want to read?", day, named)!!.text)
    }

    @Test fun `other questions about left are not a named list`() {
        val day = LocalDate.of(2026, 12, 23)
        assertNull(ask("Goa packing ke liye kitne din baaki hain?", day, named))
        assertNull(ask("How many days are left until Goa?", day, named))
        assertNull(ask("What's left for the wedding?", day, named)) // no checklist with that title
        assertNull(ask("Did I pack the sunscreen?", day, named))
    }
}
