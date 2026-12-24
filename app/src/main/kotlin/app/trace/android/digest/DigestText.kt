package app.trace.android.digest

/**
 * Writing a digest again without losing what you added to it (decision 821). Trace remembers the text it wrote
 * last; every line of the note that isn't in it is yours.
 */
object DigestText {

    /**
     * The text to save in place of [old], or null when it can't be told which lines are yours (then [old] must stay).
     *
     * - [old]: the digest note's text now.
     * - [written]: the text Trace last wrote there; null when Trace no longer knows (written before decision 821, or
     *   restored from a backup).
     * - [edited]: whether the note changed at all since it was first saved.
     * - [new]: the digest just written, ending in its #digest line. Your lines go right above that line.
     */
    fun rewrite(old: String, written: String?, edited: Boolean, new: String): String? {
        if (!edited) return new
        if (written == null) return null
        val yours = yourLines(old, written, new)
        if (yours.isEmpty()) return new
        val tag = new.trimEnd().lastIndexOf('\n') + 1
        return new.take(tag).trimEnd() + "\n\n" + yours.joinToString("\n") + "\n\n" + new.substring(tag)
    }

    /** The lines of [old] that Trace didn't write, in order; an empty line between two of them stays. */
    private fun yourLines(old: String, written: String, new: String): List<String> {
        // How often Trace wrote each line: a line you repeated counts as yours the second time.
        val traces = written.lines().groupingBy { it.trim() }.eachCount().toMutableMap()
        val inNew = new.lines().map { it.trim() }.toSet()
        val yours = mutableListOf<String>()
        var gap = false
        for (line in old.lines()) {
            val key = line.trim()
            if (key.isEmpty()) {
                gap = true
                continue
            }
            val left = traces[key] ?: 0
            if (left > 0) {
                traces[key] = left - 1
            } else if (key !in inNew) {
                if (gap && yours.isNotEmpty()) yours += ""
                yours += line.trimEnd()
            }
            gap = false
        }
        return yours
    }
}
