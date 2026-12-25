package app.trace.android.checklist

/**
 * Checkbox lines in a note's plain text (decisions 332-334). A line that starts with "[ ] " is a box to
 * tick, and "[x] " is a ticked one, Keep-style.
 *
 * Nothing else changes: the note stays plain text. So search, Ask, backup, Share and the Markdown export
 * see the same characters you'd see if you typed them.
 *
 * Also counted as boxes: leading spaces, a Markdown bullet in front ("- [ ] milk", as pasted from
 * elsewhere), "[X]", and a bare "[ ]" at the end of the line.
 *
 * Everything here is plain Kotlin (no Android), so JVM tests cover it (ChecklistTest).
 */
object Checklist {
    /** group 1 = what comes before the box (spaces, "- "); group 2 = the mark: ' ', 'x' or 'X'. */
    private val BOX = Regex("""^([ \t]*(?:[-*][ \t]+)?)\[([ xX])\](?=[ \t]|$)""")

    /**
     * The box on one line. All positions are in the whole text: [mark] is the ' ' or 'x' between the
     * brackets, [itemStart] is where the item's own words begin (after "] ").
     */
    data class Box(val mark: Int, val checked: Boolean, val itemStart: Int)

    /** One line of the text: [start] until [end] (the '\n' itself, or the text's end), and its box if any. */
    data class Line(val start: Int, val end: Int, val box: Box?)

    /** The result of an edit: the new text and where the cursor (or selection) goes. */
    data class Edit(val text: String, val selectionStart: Int, val selectionEnd: Int)

    fun isBox(line: String): Boolean = BOX.containsMatchIn(line)

    fun hasBoxes(text: String): Boolean = lines(text).any { it.box != null }

    fun lines(text: String): List<Line> {
        val result = ArrayList<Line>()
        var start = 0
        while (true) {
            val newline = text.indexOf('\n', start)
            val end = if (newline < 0) text.length else newline
            result.add(Line(start, end, boxOf(text, start, end)))
            if (newline < 0) return result
            start = newline + 1
        }
    }

    private fun boxOf(text: String, start: Int, end: Int): Box? {
        val match = BOX.find(text.substring(start, end)) ?: return null
        val mark = start + match.groups[2]!!.range.first
        val afterBracket = mark + 2
        // The item's words start after the one space that follows "]" (if there is one).
        val itemStart = if (afterBracket < end && text[afterBracket] == ' ') afterBracket + 1 else afterBracket
        return Box(mark, checked = text[mark] != ' ', itemStart = itemStart)
    }

    /** [text] with every box empty: two texts that differ only in their ticks become the same. */
    fun unticked(text: String): String {
        val out = StringBuilder(text)
        for (line in lines(text)) line.box?.let { out[it.mark] = ' ' }
        return out.toString()
    }

    /** Ticks or unticks the box whose mark is at [mark]. Same length, so a cursor elsewhere stays valid. */
    fun toggle(text: String, mark: Int): String {
        val box = lines(text).firstNotNullOfOrNull { line -> line.box?.takeIf { it.mark == mark } } ?: return text
        return text.substring(0, mark) + (if (box.checked) ' ' else 'x') + text.substring(mark + 1)
    }

    /** Each box's item words and whether it's ticked, in order (for the Markdown export and tests). */
    fun items(text: String): List<Pair<Boolean, String>> =
        lines(text).mapNotNull { line -> line.box?.let { it.checked to text.substring(it.itemStart, line.end).trim() } }

    /**
     * The editor's checkbox button: the line with the cursor (or every line the selection touches) becomes
     * a box line. If they're all boxes already, the boxes go instead, as with Keep's "Hide checkboxes".
     */
    fun toggleBoxes(text: String, selectionStart: Int, selectionEnd: Int): Edit {
        val from = minOf(selectionStart, selectionEnd)
        val to = maxOf(selectionStart, selectionEnd)
        val touched = lines(text).filter { line ->
            // A selection ending right at a line's start (after its '\n') doesn't include that line.
            line.start <= to && line.end >= from && !(to > from && line.start == to && line.start > from)
        }
        // Blank lines inside a selection stay as they are; a single blank line (just the cursor) gets a box.
        val targets = if (touched.size > 1) touched.filter { text.substring(it.start, it.end).isNotBlank() }.ifEmpty { touched } else touched
        val removing = targets.all { it.box != null }

        val out = StringBuilder()
        var copied = 0
        // Moves a position in the old text to the same place in the new one.
        val shifts = ArrayList<Triple<Int, Int, Int>>() // (at, removedLength, insertedLength)
        for (line in targets) {
            val box = line.box
            if (removing && box != null) {
                val boxStart = box.mark - 1 // the "["
                out.append(text, copied, boxStart)
                copied = box.itemStart
                shifts.add(Triple(boxStart, box.itemStart - boxStart, 0))
            } else if (!removing && box == null) {
                val indent = text.substring(line.start, line.end).takeWhile { it == ' ' || it == '\t' }.length
                val at = line.start + indent
                out.append(text, copied, at).append("[ ] ")
                copied = at
                shifts.add(Triple(at, 0, 4))
            }
        }
        out.append(text, copied, text.length)

        // [stayBefore]: a selection's start that sits exactly where a box goes in stays in front of the box,
        // so the selection still covers whole lines. A plain cursor moves after the box, ready to type.
        fun moved(position: Int, stayBefore: Boolean): Int {
            var result = position
            for ((at, removed, inserted) in shifts) {
                result += when {
                    position < at || (position == at && stayBefore && inserted > 0) -> 0
                    removed > 0 && position < at + removed -> at - position // inside the removed box: to its start
                    else -> inserted - removed
                }
            }
            return result
        }
        val selected = selectionStart != selectionEnd
        return Edit(
            out.toString(),
            moved(selectionStart, stayBefore = selected && selectionStart <= selectionEnd),
            moved(selectionEnd, stayBefore = selected && selectionEnd < selectionStart),
        )
    }

    /**
     * Enter on a box line, Keep-style: the new line starts with its own empty box ("[ ] ", same indent and
     * bullet). Enter on an empty box ends the list: that box goes, and no new line is added.
     *
     * Works by comparing the text before and after one change from the keyboard. Returns null when the
     * change wasn't "typing that ends with Enter, at the cursor, after a box's words began", and the
     * editor keeps the change as it came.
     */
    fun afterEnter(oldText: String, oldStart: Int, oldEnd: Int, newText: String, newStart: Int, newEnd: Int): Edit? {
        if (oldStart != oldEnd || newStart != newEnd) return null
        val cursor = oldStart
        val inserted = newText.length - oldText.length
        if (inserted <= 0 || newStart != cursor + inserted) return null
        if (!newText.startsWith(oldText.substring(0, cursor)) || !newText.endsWith(oldText.substring(cursor))) return null
        val typed = newText.substring(cursor, newStart)
        if (!typed.endsWith('\n') || typed.count { it == '\n' } != 1) return null

        // The line where Enter was pressed, in the new text: from its start up to the new '\n'.
        val enter = newStart - 1
        val lineStart = newText.lastIndexOf('\n', enter - 1) + 1
        val box = boxOf(newText, lineStart, enter) ?: return null
        if (enter < box.itemStart - 1) return null // Enter before the box's words: an ordinary new line
        val nextLineEnd = newText.indexOf('\n', newStart).let { if (it < 0) newText.length else it }
        val wordsBefore = newText.substring(minOf(box.itemStart, enter), enter)
        val wordsAfter = newText.substring(newStart, nextLineEnd)

        if (wordsBefore.isBlank() && wordsAfter.isBlank()) {
            // An empty box: remove it and the new line break, leaving an empty line to type on.
            val text = newText.substring(0, lineStart) + newText.substring(newStart)
            return Edit(text, lineStart, lineStart)
        }
        val prefix = newText.substring(lineStart, box.mark - 1) + "[ ] " // same indent / bullet, unticked
        val text = newText.substring(0, newStart) + prefix + newText.substring(newStart).trimStart(' ')
        val cursorAfter = newStart + prefix.length
        return Edit(text, cursorAfter, cursorAfter)
    }

    /** For the Markdown export: "[ ] milk" becomes "- [ ] milk", which Markdown apps show as a checklist. */
    fun toMarkdown(text: String): String = lines(text).joinToString("\n") { line ->
        val box = line.box
        val words = text.substring(line.start, line.end)
        if (box == null) return@joinToString words
        val before = text.substring(line.start, box.mark - 1)
        if (before.trimStart().startsWith("-") || before.trimStart().startsWith("*")) words
        else before + "- [" + (if (box.checked) "x" else " ") + "] " + text.substring(box.itemStart, line.end)
    }

    /** True for a Markdown task line ("- [ ] …"), which must not get the two-space line break. */
    fun isMarkdownItem(line: String): Boolean = Regex("""^[ \t]*[-*][ \t]+\[[ xX]\]""").containsMatchIn(line)

    /**
     * The notes list: boxes drawn as ☐ / ☑ at the start of the title and of each " · " piece of the
     * preview (the list joins a note's lines with " · ").
     */
    fun forDisplay(row: String): String = DISPLAY.replace(row) { match ->
        match.groupValues[1] + (if (match.groupValues[2] == " ") "☐ " else "☑ ")
    }

    /** Where ticked items are in a [forDisplay] string: from after "☑ " to the next " · " or the end. */
    fun tickedRanges(shown: String): List<IntRange> = TICKED.findAll(shown).map { match ->
        val start = match.range.last + 1
        val end = shown.indexOf(SEPARATOR, start).let { if (it < 0) shown.length else it }
        start until end
    }.toList()

    private const val SEPARATOR = " · "
    private val DISPLAY = Regex("""(^|$SEPARATOR)[ \t]*(?:[-*][ \t]+)?\[([ xX])\](?: |$)""")
    private val TICKED = Regex("""(?:^|$SEPARATOR)☑ """)
}
