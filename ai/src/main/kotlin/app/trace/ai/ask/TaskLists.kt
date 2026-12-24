package app.trace.ai.ask

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One line of a task list: its text, whether it is ticked, and where it is in the note (inclusive). */
data class TaskItem(val text: String, val done: Boolean, val range: IntRange)

/**
 * A task from the app's Tasks (decision 670): its title, day, whether it's done, and the note line it was made from
 * (so that line isn't listed a second time).
 */
data class PlannedTask(
    val title: String, val day: LocalDate?, val done: Boolean, val noteId: Long? = null, val lineText: String? = null,
    /** When its reminder rings, or null (decision 735). */
    val remindAt: LocalDateTime? = null,
)

/**
 * A text note that is a task list (decision 560): a checklist ("[ ] hang clothes", "[x] cut nails"), or a note
 * whose first line says it holds tasks ("task for tomorrow", "todo list", "aaj ke kaam") with bullet or plain
 * lines under it. [day] is the day the tasks are for (decision 561).
 */
data class TaskList(
    val note: RetrievalNote,
    val title: String,
    val day: LocalDate,
    val items: List<TaskItem>,
    /** Some line has a tick box, so an unticked line really is still open. */
    val checklist: Boolean,
) {
    val open: List<TaskItem> get() = items.filter { !it.done }
    val doneCount: Int get() = items.count { it.done }
}

/**
 * "What are my tasks for today", "aaj kya karna hai", "pending tasks", "what's left": answered by code from the
 * newest task list(s), not by Gemma (decisions 560–563). On 15 Dec Gemma answered "aaj kya kya task banaye"
 * with tasks talked about in a 6 Dec conversation: it can't tell which list is the newest, nor what a tick means.
 * Pure Kotlin: TaskListsTest.
 */
object TaskLists {

    private const val B0 = "(?<![\\p{L}\\p{M}\\p{N}])"
    private const val B1 = "(?![\\p{L}\\p{M}\\p{N}])"
    /** At most this many open items are listed per list; the rest is "…and N more". */
    const val MAX_ITEMS = 12
    /** At most this many lists in an "all pending" or "this week" answer. */
    const val MAX_LISTS = 5

    // ---- which notes are task lists ----

    /** "[ ] x", "- [x] x", "☐ x", "✅ x". Group 1: the mark ("" or space = open), group 2: the task. */
    private val CHECK = Regex("^\\s*(?:[-*•]\\s*)?(?:\\[([ xX✓✔]?)]|([☐☑✅✔✓]️?))\\s*(.*)$")
    private val BULLET = Regex("^\\s*(?:[-*•‣◦]|\\d{1,2}[.)])\\s+(.+)$")
    /** A title that says the note holds tasks. "#task …" notes are one task each, written by Claude: not lists (562). */
    private val TASK_TITLE = Regex(
        "$B0(?:tasks?|to-?dos?|todo\\s*list|to\\s+do(?:\\s+list)?|checklist|kaam|karna\\s+hai|karne\\s+(?:hain|hai)|" +
            "काम|करना\\s+है|करने\\s+हैं|टास्क)$B1",
        RegexOption.IGNORE_CASE,
    )
    private val TOMORROW_TITLE = Regex("$B0(?:tomorrow|tmrw|tmr|kal|कल)$B1", RegexOption.IGNORE_CASE)
    /** Lines that are not tasks even under a task title: a remark to Claude, a heading. */
    private val NOT_A_TASK = Regex("^\\s*(?:notes?\\s+for\\s+claude|note\\s*:|#)", RegexOption.IGNORE_CASE)
    /** A list written this soon after midnight is "the night before" (decision 561). */
    private const val NIGHT_ENDS_HOUR = 5

    /** "[x] sunscreen" at the start of a line, or of an excerpt after " … ". */
    private val BOX_LINE = Regex("(^|\\n|… )[ \\t]*(?:[-*•][ \\t]*)?\\[([ xX✓✔]?)][ \\t]*([^\\n…]*[^\\s…])")

    /**
     * A checklist as Gemma reads it (decision 733): "[x] sunscreen" → "sunscreen (done);", "[ ] charger" →
     * "charger (not done);". Gemma took both boxes for the same kind of item. Only the prompt changes, never the
     * note; empty boxes and transcript times ("[0:12]") stay as they are.
     *
     * Only when [question] is about what is done or left: rewriting the lists in every prompt changed answers that had
     * nothing to do with them, and one right answer lost an item.
     */
    fun ticksForModel(text: String, question: String): String =
        if ('[' !in text || !asksAboutTicks(question)) text else BOX_LINE.replace(text) { m ->
            m.groupValues[1] + m.groupValues[3] + if (m.groupValues[2].isBlank()) " (not done);" else " (done);"
        }

    /**
     * True when a note's first line says the note holds tasks ("task for tomorrow", "todo list", "aaj ke kaam").
     * Also used by the app's "Make checklist" suggestion (decision 665), so both agree on what a task list is.
     */
    fun isTaskTitle(line: String): Boolean = !line.trim().startsWith("#task", ignoreCase = true) && TASK_TITLE.containsMatchIn(line)

    /** The task list in [note], or null when it isn't one. Only typed text notes are read. */
    fun parse(note: RetrievalNote, zone: ZoneId): TaskList? {
        if (note.kind != NoteKind.TEXT.kind) return null
        data class Line(val text: String, val start: Int)
        val lines = buildList {
            var start = 0
            for (l in note.text.split('\n')) { add(Line(l, start)); start += l.length + 1 }
        }
        val first = lines.indexOfFirst { it.text.isNotBlank() }.takeIf { it >= 0 } ?: return null
        val rawTitle = lines[first].text.trim()
        if (rawTitle.startsWith("#task", ignoreCase = true)) return null
        // A titled checklist (decision 734): its Title names it, not its first box ("Goa packing", not "[x] sunscreen").
        val ownTitle = CodeAnswers.titleLine(note.text)?.takeIf { lines.any { l -> CHECK.containsMatchIn(l.text) } }
        val title = ownTitle ?: rawTitle.replace(Regex("^[#*>\\-\\s]+"), "").replace(Regex("[*:\\-\\s]+$"), "").ifBlank { rawTitle }

        // [from]: where [text] starts in the line. Looking for its first letter found the "x" of "[x] x-ray".
        fun item(line: Line, text: String, from: Int, done: Boolean): TaskItem? {
            val t = text.trim().replace(Regex("^\\*\\*|\\*\\*$"), "").trim()
            if (t.isEmpty() || NOT_A_TASK.containsMatchIn(t)) return null
            val at = line.start + from + text.indexOfFirst { !it.isWhitespace() }
            return TaskItem(t, done, at..at + text.trim().length - 1)
        }

        val checks = lines.mapNotNull { l ->
            CHECK.find(l.text)?.let { m ->
                val boxMark = m.groups[1]?.value
                val glyph = m.groups[2]?.value
                val done = if (glyph != null) glyph.first() != '☐' else boxMark!!.isNotBlank()
                item(l, m.groupValues[3], m.groups[3]!!.range.first, done)
            }
        }
        val titled = TASK_TITLE.containsMatchIn(title)
        val items: List<TaskItem> = when {
            checks.isNotEmpty() -> checks
            !titled -> return null
            else -> {
                val below = lines.drop(first + 1)
                val bullets = below.mapNotNull { l -> BULLET.find(l.text)?.let { m -> item(l, m.groupValues[1], m.groups[1]!!.range.first, false) } }
                bullets.ifEmpty {
                    // Plain lines under the title, up to the first blank line after them.
                    below.dropWhile { it.text.isBlank() }.takeWhile { it.text.isNotBlank() }
                        .filterNot { it.text.trim().endsWith(":") }
                        .mapNotNull { l -> item(l, l.text, 0, false) }
                }
            }
        }
        if (items.isEmpty()) return null
        return TaskList(note, title, dayOf(note, title, zone), items, checklist = checks.isNotEmpty())
    }

    /**
     * The day a list is for (decision 561): a day named in its title ("11 December – Plan"); for a "tomorrow" list
     * the day after it was written, unless written after midnight (then it was "the night before" and means the
     * day that just started); otherwise the day it was written.
     */
    internal fun dayOf(note: RetrievalNote, title: String, zone: ZoneId): LocalDate {
        val written = Instant.ofEpochMilli(note.createdAt).atZone(zone)
        AskDates.find(title, written.toLocalDate())?.takeIf { it.specificDay }?.let { return it.days.from }
        if (TOMORROW_TITLE.containsMatchIn(title)) {
            return if (written.hour < NIGHT_ENDS_HOUR) written.toLocalDate() else written.toLocalDate().plusDays(1)
        }
        return written.toLocalDate()
    }

    // ---- which questions ask for tasks ----

    /** What a task question asks for. */
    sealed interface Ask {
        /** "My tasks for today", "aaj kya karna hai": today's lists, else the newest before today. */
        data object Today : Ask
        /** "Kal kya karna hai", "tasks for tomorrow". */
        data object Tomorrow : Ask
        /** "Pending tasks", "what's left", "my to-do list": the newest list(s). */
        data object Newest : Ask
        /** "All pending tasks", "sab pending kaam": every list, newest first. */
        data object All : Ask
        /** "Tasks this week", "11 Dec ke tasks": the lists for those days. */
        data class Days(val days: DayRange) : Ask
        /** "What's left on the grocery list", "Goa packing mein kya baaki hai": the checklists with these words in their title. */
        data class Named(val words: List<List<String>>) : Ask
    }

    private val TASK_WORDS = Regex(
        "$B0(?:tasks?|to-?dos?|todo\\s*list|to\\s+do\\s+list|checklist|pending|kaam|काम|टास्क|पेंडिंग)$B1",
    )
    private val TO_DO_PHRASES = Regex(
        "$B0(?:what(?:'s|’s|\\s+is)?\\s+(?:still\\s+)?(?:left|remaining|pending|open)|" +
            "what\\s+(?:do|should|must)\\s+i\\s+(?:still\\s+)?(?:have\\s+to\\s+|need\\s+to\\s+)?do|" +
            "what\\s+(?:have|do)\\s+i\\s+(?:got\\s+)?to\\s+do|" +
            "(?:kya|kya\\s+kya)\\s+(?:karna|karni|karne)\\s+(?:hai|hain|he)|" +
            "(?:kya|kya\\s+kya)\\s+(?:baaki|baki|bacha|bache)\\s+(?:hai|hain|he)|" +
            "क्या\\s+(?:क्या\\s+)?(?:करना|करने)\\s+(?:है|हैं)|क्या\\s+(?:बाकी|बचा)\\s+है)$B1",
    )
    private val ALL = Regex("$B0(?:all|every|saare|sare|sab|saari|sari|सारे|सब)$B1")
    private val TOMORROW = Regex("$B0(?:tomorrow|tmrw|kal|कल)$B1")
    private val PAST = Regex("$B0(?:tha|thi|the|kiya|kiye|hua|hui|did|was|were|had|था|थी|थे|किया)$B1")

    /** Whether [question] has a word for tasks at all (AskFilter keeps a month filter for those). */
    internal fun asksForTasks(question: String): Boolean =
        AskDates.normalize(question).replace('’', '\'').let { TASK_WORDS.containsMatchIn(it) || TO_DO_PHRASES.containsMatchIn(it) }

    /** Words a task question is made of; any other word ("Preeti", "wedding") makes it a question for Gemma. */
    private val QUESTION_WORDS = setOf(
        "task", "tasks", "todo", "todos", "do", "list", "lists", "checklist", "pending", "left", "remaining", "open",
        "still", "need", "needs", "have", "got", "must", "should", "today", "today's", "tomorrow", "tmrw", "week",
        "this", "for", "all", "every", "aaj", "aaj's", "kal", "karna", "karni", "karne", "kaam", "kya", "baaki", "baki",
        "bacha", "bache", "banaye", "banayi", "banaya", "mene", "maine", "mujhe", "hai", "hain", "saare", "sare", "sab",
        "saari", "sari", "hafte", "hafta", "kaun", "kon", "unfinished", "undone", "things", "what's", "whats", "mere",
        "abhi", "bhi", "din", "day", "the", "and", "are", "what", "left", "ke", "ki", "liye", "wale", "wali", "tick",
        "ticked", "not", "yet", "done", "finished", "complete", "completed", "aaj", "आज", "कल", "क्या", "करना", "करने",
        "काम", "बाकी", "बचा", "टास्क", "पेंडिंग", "सारे", "सब", "मेरे", "मुझे", "है", "हैं", "हफ्ते", "इस",
    )

    /**
     * What [question] asks for, or null when it isn't a question about the user's own task lists. A question
     * that names anything else ("Preeti Bhabhi's tasks", "Shubham ko 8 se 11 kya karna hai", "tasks for the
     * wedding") is left to Gemma: it's about what a note says, not about the newest list.
     */
    fun ask(question: String, filter: AskFilter, keywordGroups: List<List<String>>, today: LocalDate): Ask? {
        val q = AskDates.normalize(question).replace('’', '\'')
        if (!TASK_WORDS.containsMatchIn(q) && !TO_DO_PHRASES.containsMatchIn(q)) return null
        if (filter.people.isNotEmpty() || filter.kinds.isNotEmpty()) return null
        val other = keywordGroups.filter { g -> g.none { it in QUESTION_WORDS || it.trimEnd('\'', 's') in QUESTION_WORDS } }
        if (other.isNotEmpty()) return null
        val date = filter.date
        val all = ALL.containsMatchIn(q)
        return when {
            date != null && !(date.days.single && date.days.from == today) -> Ask.Days(date.days)
            date != null -> Ask.Today
            TOMORROW.containsMatchIn(q) && !PAST.containsMatchIn(q) -> Ask.Tomorrow
            all -> Ask.All
            Regex("$B0(?:today|aaj|आज)$B1").containsMatchIn(q) -> Ask.Today
            else -> Ask.Newest
        }
    }

    /** "What's (still) left / kya baaki hai": asks for the open lines of a list (decision 734). */
    private val LEFT = Regex(
        "$B0(?:left|remaining|pending|unfinished|undone|unticked|unchecked|not\\s+done|still\\s+(?:to|need|have|want|open|do)|" +
            "(?:do|must|should)\\s+(?:i|we)\\s+still|yet\\s+to|baaki|baki|bacha|bache|bachi|bacha|बाकी|बाक़ी|बचा|बचे|बची)$B1",
    )
    /** "Did I pack the sunscreen?", "doodh le liya kya?": whether something on a list is done. */
    private val DONE = Regex(
        "$B0(?:(?:did|have|has)\\s+(?:i|we)|done|finished|completed?|already|ticked|checked|packed|checklist|" +
            "ho\\s+(?:gaya|gayi|gaye|gya)|(?:kar|le|de|kha|bhej|mangwa)\\s+(?:liya|liye|li|diya|diye|di)|हो\\s+(?:गया|गई|गए)|(?:कर|ले)\\s+(?:लिया|दिया))$B1",
    )
    internal fun asksAboutTicks(question: String): Boolean =
        AskDates.normalize(question).let { LEFT.containsMatchIn(it) || DONE.containsMatchIn(it) || TASK_WORDS.containsMatchIn(it) }

    /** "Did I already pay it?", "ho gaya kya?": whether one thing is done, not what is left. */
    internal fun asksIfDone(question: String): Boolean = AskDates.normalize(question).let { DONE.containsMatchIn(it) && !LEFT.containsMatchIn(it) }

    /** "How many days are left", "kitne paise baaki hain": about time or money, not a list. */
    private val LEFT_OF_WHAT = Regex(
        "$B0(?:(?:how\\s+(?:many|much|long)|kitne|kitna|kitni|कितने|कितना|कितनी)\\s+(?:more\\s+|aur\\s+)?" +
            "(?:time|days?|weeks?|months?|hours?|minutes?|money|din|hafte|mahine|ghante|paise|paisa|rupaye|samay|दिन|पैसे|समय|महीने|हफ्ते)|who|kaun|kisne|कौन)$B1",
    )
    /** Words of such a question that don't name the list. */
    private val LIST_FILLER = setOf(
        "want", "wanted", "buy", "get", "bring", "pack", "packed", "kharidna", "lena", "laana", "lana", "kaunse", "kaunsa", "kaunsi", "konse", "kon", "kaun",
        "item", "items", "stuff", "cheez", "cheezein", "cheeze", "saaman", "saman", "unticked", "unchecked", "my", "on", "our", "se", "kitna", "kitne", "kitni", "kitne",
        "how", "many", "much", "कौनसे", "खरीदना", "लेना", "लाना", "सामान", "कितने", "कितना",
    )

    /** The list a "what's left on …" question names, or null (decision 734). [people]: names count as title words. */
    private fun named(question: String, filter: AskFilter, keywordGroups: List<List<String>>): Ask.Named? {
        val q = AskDates.normalize(question).replace('’', '\'')
        if (filter.date != null || filter.kinds.isNotEmpty() || !LEFT.containsMatchIn(q) || LEFT_OF_WHAT.containsMatchIn(q)) return null
        val words = keywordGroups.filter { g -> g.none { it in LIST_FILLER || it in QUESTION_WORDS } } + filter.people.flatMap { AskRetrieval.keywords(it.name) }.map(::listOf)
        return if (words.isEmpty()) null else Ask.Named(words)
    }

    // ---- the answer ----

    private val SHORT = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
    private val WRITTEN = DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.ENGLISH)

    /**
     * The code answer, or null when [question] isn't a task question or no task list was found (then Gemma
     * answers as before). [today]: the phone's date.
     */
    fun answer(
        question: String,
        filter: AskFilter,
        notes: List<RetrievalNote>,
        zone: ZoneId,
        today: LocalDate,
        formatDate: (Long) -> String,
        language: QuestionLanguage,
        keywordGroups: List<List<String>>,
        planned: List<PlannedTask> = emptyList(),
    ): CodeAnswer? {
        val en = language == QuestionLanguage.ENGLISH
        // A list named by its title; its lines that tasks were made from are listed too: this is about that list.
        named(question, filter, keywordGroups)?.let { n -> listAnswer(n, notes, zone, today, formatDate, en, emptySet())?.let { return it } }
        val ask = ask(question, filter, keywordGroups, today) ?: return null
        // Decision 670: tasks from Tasks first, then the lists' lines that no task was made from.
        val matching = plannedFor(ask, planned, today)
        val fromLists = listAnswer(ask, notes, zone, today, formatDate, en, linkedLines(planned))
        // Tasks are a source too, after the lists' notes, so a tap opens Tasks (decision 745).
        val sources = fromLists?.sources.orEmpty()
        val tasksSource = TaskSources.source(sources.size + 1, matching.take(MAX_ITEMS)) ?: return fromLists
        val block = plannedBlock(ask, matching, tasksSource.number, today, en)
        val text = if (fromLists == null) block.joinToString("\n") else block.joinToString("\n") + "\n\n" + fromLists.text
        return CodeAnswer(text, sources + tasksSource, CodeAnswer.Kind.TASKS)
    }

    /** [word] starts a word of [title]; "books" also finds "book", "groceries" doesn't find "grocery" (kept simple). */
    private fun titleHas(title: String, word: String): Boolean {
        val stem = if (word.length > 3 && word.endsWith("s")) word.dropLast(1) else word
        return Regex("$B0${Regex.escape(stem)}").containsMatchIn(AskDates.normalize(title))
    }

    private fun norm(text: String) = text.trim().trimStart('[', ' ', 'x', 'X', ']', '-', '*', '•').trim().lowercase()

    private fun linkedLines(planned: List<PlannedTask>): Set<Pair<Long, String>> =
        planned.mapNotNull { t -> t.noteId?.let { id -> t.lineText?.let { id to norm(it) } } }.toSet()

    private val DAY_NAME = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)

    /** The open tasks from Tasks for what [ask] asks, by day. */
    private fun plannedFor(ask: Ask, planned: List<PlannedTask>, today: LocalDate): List<PlannedTask> {
        val open = planned.filter { !it.done }
        val tomorrow = today.plusDays(1)
        return when (ask) {
            Ask.Today -> open.filter { it.day != null && !it.day.isAfter(today) }
            Ask.Tomorrow -> open.filter { it.day == tomorrow }
            Ask.Newest, Ask.All -> open
            is Ask.Days -> open.filter { it.day != null && it.day in ask.days }
            is Ask.Named -> emptyList()
        }.sortedWith(compareBy<PlannedTask> { it.day == null }.thenBy { it.day })
    }

    /** "From Tasks [2]:" and the [matching] tasks; [number] is their source. */
    private fun plannedBlock(ask: Ask, matching: List<PlannedTask>, number: Int, today: LocalDate, en: Boolean): List<String> {
        val tomorrow = today.plusDays(1)
        return buildList {
            add(if (en) "From Tasks [$number]:" else "Tasks se [$number]:")
            matching.take(MAX_ITEMS).forEach { t ->
                val day = when {
                    t.day == null || t.day == today && ask == Ask.Today || t.day == tomorrow && ask == Ask.Tomorrow -> ""
                    t.day.isBefore(today) -> if (en) " (overdue, ${t.day.format(DAY_NAME)})" else " (${t.day.format(DAY_NAME)} se baaki)"
                    else -> " (${t.day.format(DAY_NAME)})"
                }
                add("• ${t.title}$day")
            }
            val more = matching.size - MAX_ITEMS
            if (more > 0) add(if (en) "…and $more more in Tasks." else "…aur $more Tasks mein.")
        }
    }

    /** The answer from task-list notes (decisions 560–563), without the lines tasks were made from. */
    private fun listAnswer(
        ask: Ask,
        notes: List<RetrievalNote>,
        zone: ZoneId,
        today: LocalDate,
        formatDate: (Long) -> String,
        en: Boolean,
        linked: Set<Pair<Long, String>>,
    ): CodeAnswer? {
        val lists = notes.mapNotNull { parse(it, zone) }
            .map { l -> if (linked.isEmpty()) l else l.copy(items = l.items.filterNot { (l.note.id to norm(it.text)) in linked }) }
            .filter { it.items.isNotEmpty() }
            .sortedWith(compareByDescending<TaskList> { it.day }.thenByDescending { it.note.createdAt })
        if (lists.isEmpty()) return null

        fun newestUpTo(day: LocalDate): List<TaskList> {
            val newest = lists.firstOrNull { !it.day.isAfter(day) }?.day ?: return emptyList()
            return lists.filter { it.day == newest }
        }
        val tomorrow = today.plusDays(1)
        val (head, shown) = when (ask) {
            Ask.Today, Ask.Tomorrow -> {
                val day = if (ask == Ask.Today) today else tomorrow
                val forDay = lists.filter { it.day == day }
                val dayWord = if (ask == Ask.Today) (if (en) "today" else "aaj") else (if (en) "tomorrow" else "kal")
                if (forDay.isNotEmpty()) {
                    (if (en) "Your task list for $dayWord" else "${dayWord.replaceFirstChar { it.uppercase() }} ki task list") to forDay
                } else {
                    val older = newestUpTo(day)
                    if (older.isEmpty()) return null
                    (if (en) "No task list for $dayWord (${day.format(SHORT)}) yet. Your newest one" else
                        "${dayWord.replaceFirstChar { it.uppercase() }} (${day.format(SHORT)}) ki koi task list nahi hai. Sabse nayi list") to older
                }
            }
            Ask.Newest -> {
                val newest = lists.first().day
                (if (en) "Your newest task list" else "Aapki sabse nayi task list") to lists.filter { it.day == newest }
            }
            Ask.All -> (if (en) "All your task lists, newest first" else "Aapki saari task lists, nayi pehle") to lists
            is Ask.Days -> {
                val inRange = lists.filter { it.day in ask.days }
                if (inRange.isEmpty()) return null
                (if (en) "Your task lists for ${CodeAnswers.rangeText(ask.days)}" else "${CodeAnswers.rangeText(ask.days)} ki task lists") to inRange
            }
            is Ask.Named -> {
                // Only real checklists: without boxes nothing says what is done. Every word must be in the title.
                val matching = lists.filter { l -> l.checklist && ask.words.all { g -> g.any { w -> titleHas(l.title, w) } } }
                if (matching.isEmpty()) return null
                (if (en) "Still open" else "Abhi baaki") to matching
            }
        }
        // In "all" and "days" answers a list with nothing open is left out (it's done), unless all are done.
        val many = ask == Ask.All || ask is Ask.Days
        val withOpen = if (many) shown.filter { it.open.isNotEmpty() }.ifEmpty { shown } else shown
        val listed = withOpen.take(MAX_LISTS)
        val sources = listed.mapIndexed { i, l ->
            val ranges = l.open.ifEmpty { l.items }.take(MAX_ITEMS).map { it.range }
            AskSource(i + 1, l.note.id, formatDate(l.note.createdAt), l.note.kind, ranges.joinToString(" … ") { l.note.text.substring(it.first, it.last + 1) }, ranges)
        }
        val lines = buildList {
            if (listed.size > 1) add("$head:")
            listed.forEachIndexed { i, l ->
                val written = Instant.ofEpochMilli(l.note.createdAt).atZone(zone)
                val whenText = if (written.toLocalDate() == l.day) l.day.format(SHORT) else if (en) {
                    "for ${l.day.format(SHORT)}, written ${written.format(WRITTEN)}"
                } else {
                    "${l.day.format(SHORT)} ke liye, likhi ${written.format(WRITTEN)}"
                }
                val name = "“${l.title}” ($whenText) [${i + 1}]:"
                add(if (listed.size == 1) "$head, $name" else name)
                if (l.open.isEmpty()) {
                    add(if (en) "All ${l.items.size} ticked off as done." else "Saare ${l.items.size} ho gaye (tick lage hain).")
                } else {
                    l.open.take(MAX_ITEMS).forEach { add("• ${it.text}") }
                    val more = l.open.size - MAX_ITEMS
                    if (more > 0) add(if (en) "…and $more more." else "…aur $more.")
                    if (l.doneCount > 0) add(if (en) "(${l.doneCount} ticked off as done.)" else "(${l.doneCount} ho gaye, tick lage hain.)")
                }
            }
            val more = withOpen.size - listed.size
            if (more > 0) add(if (en) "…and $more older lists." else "…aur $more purani lists.")
        }
        return CodeAnswer(lines.joinToString("\n"), sources, CodeAnswer.Kind.TASKS)
    }
}
