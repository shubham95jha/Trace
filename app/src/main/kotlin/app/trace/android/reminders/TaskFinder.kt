package app.trace.android.reminders

import app.trace.android.watcher.RequestDetector

/**
 * Finds a line in a note that reads like something to do ("check Pixel 9 RAM", "call plumber kal",
 * "doodh le aana"), for the "Task found" banner (decision 314). It reuses the message watcher's offline
 * rules ([RequestDetector]): no model, nothing leaves the phone. Line by line, because the watcher's
 * rules are made for one short message, and a note's first matching line is what the banner shows.
 */
object TaskFinder {
    private const val MAX_LINES = 30
    private const val MAX_LINE = 120
    private const val SHOWN = 60

    /** The first task-like line of [text], tidied and cut to [SHOWN] characters, or null. */
    fun find(text: String): String? =
        findLine(text)?.let(::tidy)?.let { if (it.length > SHOWN) it.take(SHOWN - 1).trimEnd() + "…" else it }

    /** The first task-like line of [text] as written (list mark and all), for "Make task" (decision 723); or null. */
    fun findLine(text: String): String? =
        text.lineSequence()
            .take(MAX_LINES)
            .firstOrNull { line -> tidy(line).let { it.length in 3..MAX_LINE && RequestDetector.detect(it) != null } }

    /** Without list marks ("- ", "• ", "1. ", "[ ] ") and a closing full stop. */
    internal fun tidy(line: String): String =
        line.trim()
            .replace(LIST_MARK, "")
            .trim()
            .trimEnd('.')

    private val LIST_MARK = Regex("^(?:[-*•]|\\d+[.)]|\\[ ?[xX ]?\\])\\s+")
}
