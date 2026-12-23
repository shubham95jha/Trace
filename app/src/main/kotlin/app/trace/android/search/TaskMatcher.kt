package app.trace.android.search

/**
 * Which tasks the notes screen's search shows in its "Tasks" group (decision 736). The same rule as for notes
 * (NoteMatcher): every search word must be in the title, as typed or by loose spelling. The words "task" and
 * "reminder" themselves don't have to be: "passport reminder" means the reminder about the passport.
 * Works on any type through [title], so the PC bench runs the same code. Pure Kotlin: TaskMatcherTest.
 */
object TaskMatcher {

    /** At most this many are shown above the notes; the Tasks screen has them all. */
    const val MAX_SHOWN = 5

    private val TASK_WORDS = setOf("task", "tasks", "todo", "todos", "reminder", "reminders", "remind")

    /** Matching [tasks], open ones first, in the order given otherwise. */
    fun <T> search(tasks: List<T>, words: List<String>, title: (T) -> String, done: (T) -> Boolean): List<T> {
        val wanted = words.filter { it.lowercase() !in TASK_WORDS }
        if (wanted.isEmpty()) return emptyList()
        val loose = wanted.map { LooseRoman.key(it).key }
        return tasks.filter { t ->
            val text = title(t)
            val key by lazy(LazyThreadSafetyMode.NONE) { LooseRoman.key(text).key }
            wanted.indices.all { i -> text.contains(wanted[i], ignoreCase = true) || (loose[i].isNotBlank() && key.contains(loose[i])) }
        }.sortedBy { done(it) } // stable: false (open) before true
    }
}
