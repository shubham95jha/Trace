package app.trace.android.timeline

import app.trace.android.data.NoteType
import app.trace.android.reminders.Reminder
import app.trace.android.reminders.ReminderStore
import app.trace.android.ui.OpenAt
import java.time.LocalDate
import java.time.ZoneId

/**
 * Reads the timeline's rows (decisions 600–606) from what Trace stores: the notes table, reminders (set and
 * rung), ticks and correction_events. Nothing is guessed or written by a model; a row whose note is gone is left
 * out. The DAO is an interface, so TimelineSourceTest runs all of this with a fake one.
 */
class TimelineSource(
    private val dao: TimelineDao,
    private val reminders: () -> ReminderStore.State,
    private val ticks: () -> List<Tick>,
    private val zone: ZoneId,
    /** Every task (decision 671); none in tests that don't need them. */
    private val tasks: suspend () -> List<app.trace.android.data.Task> = { emptyList() },
) {

    /** One page of note rows after [after] (null = from the top) and whether it was the last. */
    suspend fun notes(filter: TimelineFilter, range: LongRange, after: TimelinePages.Cursor?, limit: Int): Pair<List<TimelineItem>, Boolean> {
        val types = filter.noteTypes()
        if (types.isEmpty()) return emptyList<TimelineItem>() to true
        val upTo = minOf(range.last, after?.at ?: Long.MAX_VALUE)
        val rows = dao.notesPage(
            fromMs = range.first,
            upToMs = upTo,
            beforeAt = after?.at ?: Long.MAX_VALUE,
            beforeId = after?.let { TimelinePages.noteIdOf(it) } ?: Long.MAX_VALUE,
            types = types.map { it.name },
            personId = filter.personId,
            limit = limit,
        )
        return rows.map(::noteItem) to (rows.size < limit)
    }

    /** Every reminder, tick and correction row the filter allows, in any order. */
    suspend fun extras(filter: TimelineFilter, range: LongRange, now: Long): List<TimelineItem> {
        val person = filter.personId?.let { dao.notesWithPerson(it).toSet() }
        fun inScope(noteId: Long, at: Long) = at in range && (person == null || noteId in person)
        val state = if (filter.allows(TimelineKind.REMINDER)) reminders() else ReminderStore.State()
        val pending = state.reminders.values.filter { inScope(it.noteId, it.at) }
        val rung = state.rung.filter { inScope(it.noteId, it.at) }
        // Tasks aren't about a person, so a person filter leaves them out.
        val taskList = if (filter.allows(TimelineKind.TASK) && filter.personId == null) tasks() else emptyList()
        // A box ticked together with its task shows once, as the task's "Done" (decision 671).
        val doneLines = taskList.filter { it.done && it.noteId != null && it.lineText != null }
            .map { it.noteId to app.trace.android.tasks.TaskRules.titleFromLine(it.lineText!!) }.toSet()
        val tickList = if (filter.allows(TimelineKind.TICK)) {
            ticks().filter { inScope(it.noteId, it.at) && (it.noteId to app.trace.android.tasks.TaskRules.titleFromLine(it.item)) !in doneLines }
        } else emptyList()
        val corrected = if (filter.allows(TimelineKind.CORRECTIONS)) {
            dao.corrections(range.first, range.last + 1, filter.personId)
        } else emptyList()
        val ids = (pending.map { it.noteId } + rung.map { it.noteId } + tickList.map { it.noteId } + corrected.map { it.noteId }).distinct()
        val notes = ids.chunked(MAX_IDS).flatMap { dao.notesByIds(it) }.associateBy { it.id }
        return TimelineRows.reminders(pending, rung, notes, now) + TimelineRows.ticks(tickList, notes) +
            TimelineRows.corrections(corrected, notes, zone) + TimelineRows.tasks(taskList, range, now)
    }

    companion object {
        /** SQLite's limit is 999 values in one query. */
        const val MAX_IDS = 900

        fun noteItem(row: TimelineNoteRow): TimelineItem = TimelineRows.note(row)
    }
}

/** Rows from stored values. Pure Kotlin: TimelineTest. */
object TimelineRows {

    fun note(row: TimelineNoteRow): TimelineItem {
        val detail = when (row.type) {
            NoteType.VOICE -> listOfNotNull("Voice note", row.audioDurationMs?.let(TimelineText::duration)).joinToString(" · ")
            NoteType.CONVERSATION -> listOfNotNull("Conversation", row.audioDurationMs?.let(TimelineText::duration)).joinToString(" · ")
            NoteType.SCREENSHOT -> "Screenshot"
            NoteType.TEXT -> null
        }
        return TimelineItem(
            key = noteKey(row.id),
            at = row.createdAt,
            kind = TimelineKind.of(row.type),
            noteId = row.id,
            noteType = row.type,
            title = TimelineText.noteTitle(row.type, row.head, row.summaryHead, row.transcriptPending, row.title),
            detail = detail,
        )
    }

    private fun titleOf(n: TimelineNoteRow) = TimelineText.noteTitle(n.type, n.head, n.summaryHead, n.transcriptPending, n.title)

    /** A reminder still set shows at its time ("Reminder for 18:00", or "due" once passed); one that rang, when it rang. */
    fun reminders(pending: Collection<Reminder>, rung: List<Reminder>, notes: Map<Long, TimelineNoteRow>, now: Long): List<TimelineItem> {
        // A reminder kept for a note id that now belongs to another note (a restored backup) is left out.
        fun note(r: Reminder) = notes[r.noteId]?.takeIf { r.noteCreatedAt < 0 || it.createdAt == r.noteCreatedAt }
        val set = pending.mapNotNull { r ->
            val n = note(r) ?: return@mapNotNull null
            TimelineItem("r:set:${r.noteId}", r.at, TimelineKind.REMINDER, r.noteId, n.type, titleOf(n), if (r.at > now) "Reminder set" else "Reminder due")
        }
        val rang = rung.mapNotNull { r ->
            val n = note(r) ?: return@mapNotNull null
            TimelineItem("r:rang:${r.noteId}:${r.at}", r.at, TimelineKind.REMINDER, r.noteId, n.type, titleOf(n), "Reminder rang")
        }
        return set + rang
    }

    /**
     * Task rows (decision 671): "Done" when ticked, "Task added" for one made in Tasks (not from a note, which shows
     * with its note), "Task reminder" once its reminder time has passed. A tap opens Tasks at the task.
     */
    fun tasks(tasks: List<app.trace.android.data.Task>, range: LongRange, now: Long): List<TimelineItem> = tasks.flatMap { t ->
        fun row(kind: String, at: Long, detail: String) =
            TimelineItem("k:${t.id}:$kind", at, TimelineKind.TASK, t.noteId ?: -1, NoteType.TEXT, t.title, detail, taskId = t.id)
        buildList {
            t.doneAt?.takeIf { t.done && it in range }?.let { add(row("done", it, "Task done")) }
            if (t.noteId == null && t.noteCreatedAt == null && t.createdAt in range) add(row("new", t.createdAt, "Task added"))
            t.remindAt?.takeIf { it <= now && it in range }?.let { add(row("rem", it, "Task reminder")) }
        }
    }

    fun ticks(ticks: List<Tick>, notes: Map<Long, TimelineNoteRow>): List<TimelineItem> = ticks.mapNotNull { t ->
        val n = notes[t.noteId] ?: return@mapNotNull null
        TimelineItem("t:${t.noteId}:${t.at}:${t.item.hashCode()}", t.at, TimelineKind.TICK, t.noteId, n.type, t.item, "Ticked in “${titleOf(n)}”", OpenAt(passages = listOf(t.item)))
    }

    /** One row per conversation per day: "Corrected 5 lines", at the last correction that day (decision 606); opens there. */
    fun corrections(times: List<CorrectionTime>, notes: Map<Long, TimelineNoteRow>, zone: ZoneId): List<TimelineItem> =
        times.groupBy { it.noteId to TimelineDays.dayOf(it.createdAt, zone) }.mapNotNull { (key, lines) ->
            val (noteId, day: LocalDate) = key
            val n = notes[noteId] ?: return@mapNotNull null
            val count = lines.size
            TimelineItem(
                "c:$noteId:$day", lines.maxOf { it.createdAt }, TimelineKind.CORRECTIONS, noteId, n.type,
                titleOf(n), if (count == 1) "Corrected 1 line" else "Corrected $count lines",
                OpenAt(atMs = lines.maxBy { it.createdAt }.startMs), // the last line you corrected
            )
        }
}
