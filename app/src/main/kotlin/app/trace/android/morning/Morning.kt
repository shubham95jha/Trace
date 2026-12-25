package app.trace.android.morning

import app.trace.ai.ask.NoteKind
import app.trace.ai.ask.RetrievalNote
import app.trace.ai.ask.TaskLists
import app.trace.android.data.Note
import app.trace.android.data.NoteType
import app.trace.android.data.Task
import app.trace.android.digest.Digests
import app.trace.android.reminders.Reminder
import app.trace.android.tasks.TaskRules
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

/**
 * What the morning card holds (decisions 700–709). Pure Kotlin, no model, no database: the screen and the morning
 * notification hand in what they already read, and this decides what goes on the card. MorningTest checks it.
 *
 * Top to bottom:
 * 1. **Tasks**: open tasks due today or earlier (overdue first), tickable. Done tasks are left out, except the ones
 *    ticked on the card just now ([Input.justTicked]): they stay, struck through, so a mis-tap can be undone.
 * 2. **Reminders**: note reminders that ring today (still to come, or rung already this morning), and task
 *    reminders today on a task that isn't in the Tasks part already (a task due later with a reminder today).
 * 3. **From your list**: the open boxes of the newest dated task-list note ("Task for tomorrow" written last night,
 *    "23 Dec plan"), minus lines that are tasks already (linked, or a task with the same words on the card).
 * 4. **Yesterday**: how many notes and conversations were saved yesterday, and yesterday's digest if it was written.
 */
object Morning {

    /** The card shows from this time … */
    val SHOW_FROM: LocalTime = LocalTime.of(5, 0)
    /** … until this time (or until you close it). */
    val SHOW_UNTIL: LocalTime = LocalTime.NOON

    /** A task list this many days old still counts as "the newest list" (a Monday list read on Wednesday). */
    const val LIST_DAYS = 3L
    /** At most this many list lines; the rest is "and N more". */
    const val MAX_LIST_LINES = 6
    /** At most this many tasks; the rest is "and N more" (Tasks has them all). */
    const val MAX_TASKS = 8

    data class Input(
        /** Every task, done or not (done ones are needed to know which list lines are taken). */
        val tasks: List<Task>,
        /** Note reminders still set. */
        val reminders: List<Reminder>,
        /** Note reminders that rang (ReminderStore.State.rung). */
        val rung: List<Reminder>,
        /** Every note, any order (titles for reminders, task lists, yesterday's count). */
        val notes: List<Note>,
        val now: ZonedDateTime,
        /** Tasks ticked on the card since it appeared: kept on it, struck through. */
        val justTicked: Set<Long> = emptySet(),
    )

    data class TaskLine(val task: Task, val overdue: Boolean)

    /** A reminder today: a note's ([noteId]) or a task's ([taskId]). [rang] = its time has passed. */
    data class ReminderLine(val title: String, val at: Long, val rang: Boolean, val noteId: Long? = null, val taskId: Long? = null)

    /** Open boxes of the newest task list: [lines] are the words of each box, as TaskRules.titleFromLine reads them. */
    data class ListPart(val noteId: Long, val noteCreatedAt: Long, val title: String, val day: LocalDate, val lines: List<String>, val more: Int)

    data class Yesterday(val notes: Int, val voice: Int, val conversations: Int, val screenshots: Int, val digestNoteId: Long?) {
        val total: Int get() = notes + voice + conversations + screenshots
    }

    data class Content(
        val tasks: List<TaskLine>,
        val moreTasks: Int,
        val reminders: List<ReminderLine>,
        val list: ListPart?,
        val yesterday: Yesterday?,
    ) {
        /** Nothing for today (the yesterday line alone doesn't count). */
        val nothingToday: Boolean get() = tasks.isEmpty() && reminders.isEmpty() && list == null
        val isEmpty: Boolean get() = nothingToday && yesterday == null
        val openTaskCount: Int get() = tasks.count { !it.task.done } + moreTasks
    }

    fun build(input: Input): Content {
        val zone = input.now.zone
        val today = input.now.toLocalDate()
        val todayText = today.toString()
        val dayStart = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val dayEnd = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val nowMs = input.now.toInstant().toEpochMilli()
        fun isToday(ms: Long) = ms in dayStart until dayEnd

        // 1. Tasks: due today or overdue; done ones only if ticked here just now.
        val due = input.tasks
            .filter { it.dueDay != null && it.dueDay <= todayText }
            .filter { !it.done || it.id in input.justTicked }
            .sortedWith(compareBy<Task>({ it.dueDay!! >= todayText }, { it.dueDay }, { it.position }, { it.createdAt }, { it.id }))
        val shown = due.take(MAX_TASKS)
        val taskLines = shown.map { TaskLine(it, overdue = it.dueDay!! < todayText) }
        val shownIds = shown.map { it.id }.toSet()

        // 2. Reminders today.
        val notesById = input.notes.associateBy { it.id }
        fun live(r: Reminder): Note? = notesById[r.noteId]?.takeIf { r.noteCreatedAt < 0 || it.createdAt == r.noteCreatedAt }
        val noteReminders = (input.reminders + input.rung)
            .filter { isToday(it.at) }
            .distinctBy { it.noteId to it.at }
            .mapNotNull { r -> live(r)?.let { ReminderLine(titleOf(it), r.at, rang = r.at <= nowMs, noteId = it.id) } }
        val taskReminders = input.tasks
            .filter { !it.done && it.id !in shownIds && it.remindAt != null && isToday(it.remindAt) }
            .map { ReminderLine(it.title, it.remindAt!!, rang = it.remindAt <= nowMs, taskId = it.id) }
        val reminders = (noteReminders + taskReminders).sortedBy { it.at }

        // 3. The newest dated task list's open boxes that aren't tasks yet.
        val list = newestList(input, today, shown)

        // 4. Yesterday.
        val yesterday = yesterday(input.notes, today, zone)

        return Content(taskLines, (due.size - shown.size).coerceAtLeast(0), reminders, list, yesterday)
    }

    private fun newestList(input: Input, today: LocalDate, shownTasks: List<Task>): ListPart? {
        val zone = input.now.zone
        val oldest = today.minusDays(LIST_DAYS)
        val list = input.notes.asSequence()
            .filter { it.type == NoteType.TEXT && !Digests.isDigestText(it.text) }
            .sortedWith(compareByDescending<Note> { it.createdAt }.thenByDescending { it.id })
            .mapNotNull { TaskLists.parse(RetrievalNote(it.id, it.text, it.createdAt, NoteKind.TEXT.kind), zone) }
            // Boxes only: a plain bullet list has no ticks, so "still open" would be a guess.
            .filter { it.checklist && !it.day.isAfter(today) && !it.day.isBefore(oldest) }
            .firstOrNull() ?: return null
        val noteId = list.note.id
        val linked = input.tasks.filter { it.noteId == noteId && it.lineText != null }
            .map { TaskRules.titleFromLine(it.lineText!!) }.toSet()
        val onCard = shownTasks.map { it.title.trim().lowercase() }.toSet()
        // Only boxes a tap can tick: TaskLists also reads "☐ milk" and "[ ]milk", which a note's own boxes don't.
        val open = list.open.map { TaskRules.titleFromLine(it.text) }.filter { TaskRules.boxToSet(list.note.text, it, true) != null }
            .filter { it.isNotEmpty() && it !in linked && it.lowercase() !in onCard }
            .distinct()
        if (open.isEmpty()) return null
        return ListPart(noteId, list.note.createdAt, list.title, list.day, open.take(MAX_LIST_LINES), (open.size - MAX_LIST_LINES).coerceAtLeast(0))
    }

    private fun yesterday(notes: List<Note>, today: LocalDate, zone: java.time.ZoneId): Yesterday? {
        val day = today.minusDays(1)
        val from = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val until = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val saved = notes.filter { it.createdAt in from until until && !(it.type == NoteType.TEXT && Digests.isDigestText(it.text)) }
        val digestTitle = Digests.dailyTitle(day)
        val digest = notes.filter { it.type == NoteType.TEXT && it.text.lineSequence().first().trim() == digestTitle }
            .maxByOrNull { it.createdAt }
        if (saved.isEmpty() && digest == null) return null
        return Yesterday(
            notes = saved.count { it.type == NoteType.TEXT },
            voice = saved.count { it.type == NoteType.VOICE },
            conversations = saved.count { it.type == NoteType.CONVERSATION },
            screenshots = saved.count { it.type == NoteType.SCREENSHOT },
            digestNoteId = digest?.id,
        )
    }

    /** Whether the card is up at [now]: between 5 am and noon, turned on, and not closed today. */
    fun visible(now: ZonedDateTime, enabled: Boolean, hiddenOn: String?): Boolean {
        if (!enabled) return false
        val time = now.toLocalTime()
        if (time.isBefore(SHOW_FROM) || !time.isBefore(SHOW_UNTIL)) return false
        return hiddenOn != now.toLocalDate().toString()
    }

    // ---- words ----

    /** "Yesterday: 3 notes, 1 voice note, 1 conversation". */
    fun yesterdayText(y: Yesterday): String {
        val parts = buildList {
            if (y.notes > 0) add(plural(y.notes, "note"))
            if (y.voice > 0) add(plural(y.voice, "voice note"))
            if (y.conversations > 0) add(plural(y.conversations, "conversation"))
            if (y.screenshots > 0) add(plural(y.screenshots, "screenshot"))
        }
        return if (parts.isEmpty()) "Yesterday: nothing saved" else "Yesterday: " + parts.joinToString(", ")
    }

    /** The notification's title: "Today: 3 tasks (1 overdue), 1 reminder". null = nothing for today. */
    fun notificationTitle(c: Content): String? {
        if (c.nothingToday) return null
        val overdue = c.tasks.count { it.overdue && !it.task.done }
        val parts = buildList {
            val open = c.openTaskCount
            if (open > 0) add(plural(open, "task") + if (overdue > 0) " ($overdue overdue)" else "")
            val reminders = c.reminders.count { !it.rang }
            if (reminders > 0) add(plural(reminders, "reminder"))
            c.list?.let { add(plural(it.lines.size + it.more, "open box", "open boxes")) }
        }
        if (parts.isEmpty()) return null
        return "Today: " + parts.joinToString(", ")
    }

    /** The notification's text (only when the app lock is off): the first few things, one per line. */
    fun notificationLines(c: Content, max: Int = 5): List<String> = buildList {
        c.tasks.filter { !it.task.done }.forEach { add("☐ " + it.task.title) }
        c.reminders.filter { !it.rang }.forEach { add("⏰ " + it.title) }
        c.list?.lines?.forEach { add("☐ $it") }
    }.take(max)

    private fun plural(n: Int, one: String, many: String = one + "s") = "$n " + if (n == 1) one else many

    /** A note's title as rows show it, for reminder lines. */
    private fun titleOf(note: Note): String =
        note.title?.trim()?.takeIf { it.isNotEmpty() }
            ?: note.summary?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim()?.trimStart('-', '•', '*', ' ')?.takeIf { note.type == NoteType.CONVERSATION }
            ?: note.text.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(80)
            ?: when (note.type) {
                NoteType.CONVERSATION -> "Conversation"
                NoteType.VOICE -> "Voice note"
                NoteType.SCREENSHOT -> "Screenshot"
                NoteType.TEXT -> "Note"
            }

}
