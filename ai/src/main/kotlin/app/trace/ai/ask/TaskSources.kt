package app.trace.ai.ask

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The app's Tasks as one more source for Ask (decision 735): "When do I need to buy the cake for Riya?",
 * "When will Trace remind me to call Karan?". Tasks live in their own table, so note retrieval never sees them.
 *
 * All matching tasks go into ONE numbered source after the notes, so no note loses its place; when none matches,
 * the prompt is exactly what it was. Questions such as "my tasks for today" are still answered by [TaskLists].
 * Pure Kotlin: TaskSourcesTest.
 */
object TaskSources {

    /** [AskSource.noteId] of the tasks source. Room's note ids start at 1, so no note has it. */
    const val SOURCE_ID = 0L
    /** At most this many tasks are shown to Gemma. */
    const val MAX_TASKS = 4

    /** Words that ask about tasks in general, not about which one. */
    private val TASK_WORDS = setOf("task", "tasks", "todo", "todos", "reminder", "reminders", "remind", "reminded", "yaad", "टास्क", "रिमाइंडर", "याद")
    private val FILLER = setOf(
        "trace", "need", "needs", "want", "must", "have", "supposed", "set", "due", "dilana", "dilaana", "dilaoge", "dilayega", "karna", "karni", "karne",
        "get", "got", "done", "already", "yet", "kiya", "kiye", "दिलाना", "करना", "करनी", "do",
    )

    /**
     * "Do I need to", "did I", "kab lena hai": about doing something. Only then are tasks read. "When is my dentist
     * appointment?" is about the event, which a note has: given the reminder too, Gemma answered with the time the
     * phone rings (3:30) instead of the appointment's (4:30), however the reminder was worded.
     */
    private val DOING = Regex(
        "(?<![\\p{L}\\p{M}\\p{N}])(?:(?:need|have|has|had|supposed|remember|forget|got)\\s+to|(?:should|must|did|have)\\s+(?:i|we)|" +
            "\\p{L}+n[aei]\\s+(?:hai|hain|he|tha|thi)|[\\p{L}\\p{M}]+(?:ना|नी|ने)\\s+(?:है|हैं|था|थी))(?![\\p{L}\\p{M}\\p{N}])",
    )

    /**
     * The tasks [question] is about, best first; none unless it asks about doing something or being reminded. A task matches when its title has at least two of the question's
     * topic words and at least half of them, or all of them; one word is enough when the question says "reminder" or
     * "task". So "When is Riya's birthday?" doesn't bring in every task with Riya in it.
     *
     * [loose]: the app's loose spelling key ("kitaab" = "kitab"), or null.
     */
    fun match(question: String, planned: List<PlannedTask>, romanize: ((String) -> String)? = null, loose: ((String) -> String)? = null): List<PlannedTask> {
        if (planned.isEmpty()) return emptyList()
        val groups = AskRetrieval.keywordGroups(question, romanize)
        val asksForTask = groups.any { g -> g.any { it in TASK_WORDS } }
        if (!asksForTask && !DOING.containsMatchIn(AskDates.normalize(question))) return emptyList()
        val topics = groups.filter { g -> g.none { it in TASK_WORDS || it in FILLER } }
        if (topics.isEmpty()) return emptyList()
        return planned.map { t -> t to words(t.title, romanize).let { title -> topics.count { g -> g.any { w -> title.any { same(it, w, loose) } } } } }
            .filter { (_, n) -> n == topics.size || (n >= 2 && n * 2 >= topics.size) || (asksForTask && n >= 1) }
            .sortedWith(compareByDescending<Pair<PlannedTask, Int>> { it.second }.thenBy { it.first.done }.thenBy { it.first.day ?: LocalDate.MAX })
            .map { it.first }
            .take(MAX_TASKS)
    }

    private fun words(title: String, romanize: ((String) -> String)?): List<String> =
        AskDates.normalize(title).split(Regex("[^\\p{L}\\p{M}\\p{N}]+")).filter { it.isNotEmpty() }
            .flatMap { w -> if (romanize != null && w.any { it in 'ऀ'..'ॿ' }) listOf(w, romanize(w).lowercase()) else listOf(w) }

    /** The same word, a plural of it, or the same by loose spelling. Whole words: "car" isn't in "card". */
    private fun same(a: String, b: String, loose: ((String) -> String)?): Boolean {
        val x = stem(a)
        val y = stem(b)
        return x == y || (loose != null && loose(x).let { it.isNotBlank() && it == loose(y) })
    }

    private fun stem(w: String) = if (w.length > 3 && w.endsWith("s") && !w.endsWith("ss")) w.dropLast(1) else w

    private val DAY = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)
    private val TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)

    /** The numbered source for [tasks], or null when there are none. */
    fun source(number: Int, tasks: List<PlannedTask>): AskSource? =
        if (tasks.isEmpty()) null else AskSource(number, SOURCE_ID, "from the Tasks screen", "tasks", tasks.joinToString("\n") { line(it) })

    /** "Task: Buy cake for Riya, due Sun 3 Jan 2027 (not done);", "Reminder: Call Karan, set for Sun 27 Dec 2026 at 7:00 pm (not done);" */
    internal fun line(t: PlannedTask): String = buildString {
        append(if (t.remindAt != null) "Reminder: " else "Task: ").append(t.title.trim())
        if (t.remindAt != null) append(", set for ${t.remindAt.format(DAY)} at ${t.remindAt.format(TIME).lowercase(Locale.ENGLISH)}")
        if (t.day != null && t.day != t.remindAt?.toLocalDate()) append(", due ${t.day.format(DAY)}")
        append(if (t.done) " (done);" else " (not done);")
    }

    /**
     * "Did I already pay the electricity bill?" when a task matches (decision 742): a note may say it is paid while the
     * task was never ticked. Given both, Gemma answered from one and left the other out, or said "No". So Gemma
     * answers from the notes alone and [withState] adds what the task says; both facts are then always shown.
     */
    fun stateByCode(question: String, tasks: List<PlannedTask>): Boolean = tasks.isNotEmpty() && TaskLists.asksIfDone(question)

    /**
     * Said to Gemma for [stateByCode] questions. Asked "did I already…", it opened with a yes or no it couldn't support
     * ("No, you have not paid… it was paid by card"); what the notes say was done is all that's wanted of it.
     */
    const val STATE_HINT = "Don't start with yes or no. Say only what the notes say was done, with the date or how."

    /** What Gemma reads: everything, or for [stateByCode] questions everything but the tasks. */
    fun forGemma(sources: List<AskSource>, stateByCode: Boolean): List<AskSource> =
        if (stateByCode) sources.filter { it.noteId != SOURCE_ID } else sources

    /** Gemma's [answer] from the notes, then the tasks' state, citing the tasks source [number]. Only the state when the notes had no answer. */
    fun withState(answer: String, tasks: List<PlannedTask>, number: Int, language: QuestionLanguage): String {
        val state = tasks.joinToString("\n") { state(it, number, language) }
        return if (answer.isBlank() || Citations.check(answer, number).notFound) state else "${answer.trim()}\n$state"
    }

    private fun state(t: PlannedTask, number: Int, language: QuestionLanguage): String {
        val title = "“${t.title.trim()}”"
        val due = t.day?.let { it.format(DAY) }
        return if (language == QuestionLanguage.HINGLISH) {
            if (t.done) "Tasks mein $title par tick laga hai [$number]." else "Tasks mein $title par abhi tick nahi laga hai${due?.let { " (due $it)" } ?: ""} [$number]."
        } else {
            if (t.done) "In Tasks, $title is ticked as done [$number]." else "In Tasks, $title is still open, not ticked${due?.let { " (due $it)" } ?: ""} [$number]."
        }
    }
}
