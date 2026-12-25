package app.trace.android.tasks

import app.trace.ai.ask.NoteKind
import app.trace.ai.ask.RetrievalNote
import app.trace.ai.ask.TaskLists
import app.trace.android.checklist.Checklist
import app.trace.android.data.Task
import java.time.LocalDate
import java.time.ZoneId

/**
 * The rules about tasks that need no database or screen (decisions 662–667, 676). Pure Kotlin: TaskRulesTest.
 */
object TaskRules {

    /** "Get external drive": a note line's words without its box, bullet or number, at most [MAX_TITLE] long. */
    fun titleFromLine(line: String): String {
        // Until nothing changes: a link keeps these words and reads them again with this same function, so "[ ] 1. milk"
        // must not become "1. milk" first and "milk" the next time.
        var words = line
        while (true) {
            val next = words.trim().replace(LINE_MARK, "").trim().trimEnd('.').take(MAX_TITLE).trim()
            if (next == words) return words
            words = next
        }
    }

    const val MAX_TITLE = 200

    /** A box line ("[ ] x", "- [x] x") or a list mark ("- ", "• ", "1. ") at a line's start; "10.30" and "1.5 kg" are words. */
    private val LINE_MARK = Regex("""^(?:(?:[-*•]\s*)?\[[ xX]?]|[-*•‣◦]|\d{1,2}[.)](?!\d))\s*""")

    /**
     * The line of [text] a task made from [lineText] belongs to (decision 663): the first line whose words, as
     * [titleFromLine] reads them, are the same. Character positions aren't kept: they move as soon as you type
     * above the line. null = the line was edited or deleted ("loose" link). A line with a box comes before a heading that
     * reads the same.
     */
    fun findLine(text: String, lineText: String): Checklist.Line? {
        val want = titleFromLine(lineText)
        if (want.isEmpty()) return null
        val same = linesReading(text, want)
        return same.firstOrNull { it.box != null } ?: same.firstOrNull()
    }

    private fun linesReading(text: String, words: String) =
        Checklist.lines(text).filter { titleFromLine(text.substring(it.start, it.end)) == words }

    /**
     * [text] with the box of the line linked by [lineText] set to [done]; null when there is no such line, it has
     * no box, or the box is already like that. Of two lines that read the same ("doodh" bought and wanted again), the
     * first that isn't like that yet.
     */
    fun setLineDone(text: String, lineText: String, done: Boolean): String? =
        boxToSet(text, lineText, done)?.let { Checklist.toggle(text, it.mark) }

    /** The box [setLineDone] changes. */
    fun boxToSet(text: String, lineText: String, done: Boolean): Checklist.Box? {
        val want = titleFromLine(lineText).ifEmpty { return null }
        return linesReading(text, want).firstNotNullOfOrNull { l -> l.box?.takeIf { it.checked != done } }
    }

    /**
     * The day a task made from a note is for: the note's task-list day when the note is a task list ("task for
     * tomorrow" written on the 22nd → the 23rd, decision 561), else none.
     */
    fun dueDayFromNote(noteId: Long, text: String, createdAt: Long, zone: ZoneId): LocalDate? =
        TaskLists.parse(RetrievalNote(noteId, text, createdAt, NoteKind.TEXT.kind), zone)?.day

    /** The Tasks screen's sections of open tasks (decision 666). */
    data class Sections(val today: List<Task>, val upcoming: List<Task>, val noDate: List<Task>)

    /** Today = due today or before (overdue); Upcoming = later days; No date. Order inside each as given. */
    fun sections(open: List<Task>, today: LocalDate): Sections {
        val todayText = today.toString()
        val (dated, noDate) = open.filterNot { it.done }.partition { it.dueDay != null }
        val (now, later) = dated.partition { it.dueDay!! <= todayText }
        return Sections(now, later, noDate)
    }

    /** Due before [today]: shown in red with its day. */
    fun isOverdue(task: Task, today: LocalDate): Boolean = !task.done && task.dueDay != null && task.dueDay < today.toString()

    /** The day of [task] as a LocalDate, or null. */
    fun dueDate(task: Task): LocalDate? = task.dueDay?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    /**
     * "In your notes" (decision 667): open boxes of task-list notes written in the last [days] days that no task
     * links to yet. [notes]: (id, text, createdAt) of recent text notes.
     */
    data class NoteLine(val noteId: Long, val noteCreatedAt: Long, val noteTitle: String, val line: String)

    fun openNoteLines(notes: List<Triple<Long, String, Long>>, tasks: List<Task>, zone: ZoneId): List<NoteLine> {
        val linked = tasks.filter { it.noteId != null && it.lineText != null }
            .groupBy({ it.noteId!! }, { titleFromLine(it.lineText!!) })
        return notes.sortedByDescending { it.third }.flatMap { (id, text, createdAt) ->
            val list = TaskLists.parse(RetrievalNote(id, text, createdAt, NoteKind.TEXT.kind), zone)
            if (list == null || !list.checklist) return@flatMap emptyList()
            val taken = linked[id].orEmpty().toSet()
            list.open.map { titleFromLine(it.text) }.filter { it.isNotEmpty() && it !in taken }.distinct()
                .map { NoteLine(id, createdAt, list.title, it) }
        }
    }

    /** "In your notes" looks this far back (decision 667). */
    const val NOTE_LINES_DAYS = 14L

    /**
     * Tasks whose note line was edited or deleted (decision 726): linked to a line ([Task.lineText]), the note is
     * still there (same creation time, so not a restored copy with a reused id), but no line of it reads the same
     * any more. The Tasks screen marks them "Line changed in note". [notes]: the linked notes, by id.
     */
    fun changedLines(tasks: List<Task>, notes: Map<Long, Pair<String, Long>>): Set<Long> =
        tasks.filter { t ->
            val lineText = t.lineText ?: return@filter false
            val (text, createdAt) = notes[t.noteId ?: return@filter false] ?: return@filter false
            (t.noteCreatedAt == null || t.noteCreatedAt == createdAt) && titleFromLine(lineText).isNotEmpty() &&
                findLine(text, lineText) == null
        }.map { it.id }.toSet()
}
