package app.trace.android.checklist

import app.trace.ai.ask.TaskLists

/**
 * "This looks like a list of 3 tasks · Make checklist" (decisions 665, 678): a typed task list that has no tick
 * boxes yet, turned into "[ ] " lines with one tap. The user's 16 Dec example:
 *
 *     task for tomorrow * get external drive * call bank
 *
 * becomes
 *
 *     task for tomorrow
 *     [ ] get external drive
 *     [ ] call bank
 *
 * Only notes whose first line says they hold tasks (the same words Ask uses for task lists, decision 562:
 * task/todo/kaam/karna hai/काम…). A bulleted note without such a title is often ideas or minutes, not to-dos,
 * so it gets no banner.
 *
 * The items are the bullet lines under the title ("*", "-", "•", "1.", "2)"), or, with no bullets, the plain
 * lines under it up to the first blank line, plus any written on the title line itself after " * " or " • ".
 * Pure Kotlin: ListToChecklistTest.
 */
object ListToChecklist {

    /** [count] items would become boxes; [text] is the whole note after "Make checklist". */
    data class Suggestion(val count: Int, val text: String)

    /** At least this many items, or it isn't worth a banner. */
    const val MIN_ITEMS = 2

    private val BULLET = Regex("""^([ \t]*)(?:[-*•‣◦]|\d{1,2}[.)])[ \t]+(.+)$""")
    /** Items written one after another on a line: "get drive * call bank". "-" isn't one: "11 Dec - Plan". */
    private val INLINE = Regex("""[ \t]+[*•][ \t]+""")
    /** Not a task even under a task title: a remark, a heading, a sub-title ending in ":". */
    private val NOT_A_TASK = Regex("""^\s*(?:notes?\s+for\s+claude|note\s*:|#)""", RegexOption.IGNORE_CASE)

    fun suggest(text: String): Suggestion? {
        if (Checklist.hasBoxes(text)) return null
        val lines = text.split('\n')
        val first = lines.indexOfFirst { it.isNotBlank() }.takeIf { it >= 0 } ?: return null

        // The title line, maybe with items after it.
        val titleParts = lines[first].split(INLINE)
        val title = titleParts.first()
        if (!TaskLists.isTaskTitle(title)) return null
        val inlineItems = titleParts.drop(1).map(::tidy).filter(::isItem)

        // Line index → the lines that replace it.
        val replaced = HashMap<Int, List<String>>()
        var count = inlineItems.size
        if (inlineItems.isNotEmpty()) {
            replaced[first] = listOf(title.trimEnd(' ', '\t', ':', '-', '*')) + inlineItems.map { "[ ] $it" }
        }

        val below = (first + 1 until lines.size)
        val bulletLines = below.filter { BULLET.matches(lines[it]) }
        if (bulletLines.isNotEmpty()) {
            for (i in bulletLines) {
                val match = BULLET.find(lines[i])!!
                val indent = match.groupValues[1]
                val items = match.groupValues[2].split(INLINE).map(::tidy).filter(::isItem)
                if (items.isEmpty()) continue
                replaced[i] = items.map { "$indent[ ] $it" }
                count += items.size
            }
        } else {
            // Plain lines under the title, up to the first blank line after them.
            val start = below.firstOrNull { lines[it].isNotBlank() }
            if (start != null) {
                var i = start
                while (i < lines.size && lines[i].isNotBlank()) {
                    val line = lines[i]
                    val indent = line.takeWhile { it == ' ' || it == '\t' }
                    val items = line.split(INLINE).map(::tidy).filter(::isItem)
                    if (items.isNotEmpty()) {
                        replaced[i] = items.map { "$indent[ ] $it" }
                        count += items.size
                    }
                    i++
                }
            }
        }
        if (count < MIN_ITEMS) return null

        val out = lines.flatMapIndexed { i, line -> replaced[i] ?: listOf(line) }
        return Suggestion(count, out.joinToString("\n"))
    }

    private fun tidy(item: String): String = item.trim().trimStart('*', '•').trim()

    private fun isItem(item: String): Boolean =
        item.isNotEmpty() && !item.endsWith(":") && !NOT_A_TASK.containsMatchIn(item)
}
