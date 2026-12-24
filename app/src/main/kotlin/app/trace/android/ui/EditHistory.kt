package app.trace.android.ui

/**
 * Undo and Redo for an open note (decision 806). Pure Kotlin, no Android: EditHistoryTest.
 *
 * It keeps small edits ("at 40, 'abc' replaced 'x'"), not copies of the whole text. So undoing takes back only what
 * you typed: a box ticked elsewhere meanwhile (decision 800) keeps its tick, and long notes stay cheap to keep.
 *
 * Immutable: every function returns a new history, so Compose sees the change.
 */
data class EditHistory(
    /** Oldest first; the last one is what Undo takes back next. */
    val undo: List<Edit> = emptyList(),
    /** The last one is what Redo puts back next. */
    val redo: List<Edit> = emptyList(),
    /** Whether the next letter may join the last step. */
    private val open: Boolean = false,
    private val lastAt: Long = 0,
) {
    enum class Field { TITLE, TEXT }

    /** In [field], at [at], [inserted] took the place of [removed]. Cursors are for the text field. */
    data class Edit(val field: Field, val at: Int, val removed: String, val inserted: String, val cursorBefore: Int, val cursorAfter: Int) {
        val size get() = removed.length + inserted.length
    }

    /** What the screen shows after Undo or Redo: [text] goes into [field], with the cursor at [cursor]. */
    data class Change(val history: EditHistory, val field: Field, val text: String, val cursor: Int)

    /**
     * [before] became [after]. Single letters typed (or deleted) one after the other join into one step, until a
     * pause, or a new word once the step is [LONG_STEP] letters long. Anything bigger is a step of its own: a paste,
     * a cut, an autocorrected or swiped word, "Checkbox line". A cursor move alone changes nothing.
     */
    fun record(field: Field, before: String, cursorBefore: Int, after: String, cursorAfter: Int, now: Long): EditHistory {
        if (before == after) return this
        val edit = diff(field, before, cursorBefore, after, cursorAfter)
        val single = edit.size == 1
        val joined = undo.lastOrNull()?.takeIf { single && open && now - lastAt in 0..PAUSE_MS }?.let { join(it, edit) }
        val steps = if (joined != null) undo.dropLast(1) + joined else undo + edit
        return EditHistory(trim(steps, MAX_CHARS), emptyList(), open = single, lastAt = now)
    }

    /** Takes the last step back in [title] or [text]; null when there's nothing to undo. */
    fun undo(title: String, text: String): Change? {
        val e = undo.lastOrNull() ?: return null
        val new = replace(if (e.field == Field.TITLE) title else text, e.at, e.inserted, e.removed) ?: return null
        return Change(EditHistory(undo.dropLast(1), redo + e), e.field, new, e.cursorBefore.coerceIn(0, new.length))
    }

    /** Puts the last undone step back; null when there's nothing to redo. */
    fun redo(title: String, text: String): Change? {
        val e = redo.lastOrNull() ?: return null
        val new = replace(if (e.field == Field.TITLE) title else text, e.at, e.removed, e.inserted) ?: return null
        return Change(EditHistory(undo + e, redo.dropLast(1)), e.field, new, e.cursorAfter.coerceIn(0, new.length))
    }

    /**
     * The text changed without you typing: a box was ticked. The positions still hold when the length is the same;
     * otherwise the steps no longer fit the text and are dropped.
     */
    fun changedUnderneath(before: String, after: String): EditHistory = when {
        before == after -> this
        before.length == after.length -> copy(open = false)
        else -> EditHistory()
    }

    /** As plain values for Android's saved state, the newest steps only: that has little room. */
    fun toSaved(): List<Any> {
        // The next Redo steps are the last ones, as with Undo.
        val u = trim(undo, SAVED_CHARS, keepNewest = false)
        val r = trim(redo, SAVED_CHARS - u.sumOf { it.size }, keepNewest = false)
        return listOf<Any>(u.size) + (u + r).flatMap { listOf(it.field.name, it.at, it.removed, it.inserted, it.cursorBefore, it.cursorAfter) }
    }

    companion object {
        const val PAUSE_MS = 1_500L
        const val LONG_STEP = 20
        const val MAX_STEPS = 200
        const val MAX_CHARS = 400_000
        const val SAVED_CHARS = 40_000

        fun fromSaved(saved: List<Any>): EditHistory {
            val undoSize = saved[0] as Int
            val all = saved.drop(1).chunked(6).map { (f, at, removed, inserted, before) -> Edit(Field.valueOf(f as String), at as Int, removed as String, inserted as String, before as Int, 0) }
                .mapIndexed { i, e -> e.copy(cursorAfter = saved[1 + i * 6 + 5] as Int) }
            return EditHistory(all.take(undoSize), all.drop(undoSize))
        }

        /** The one stretch that changed. The cursor tells which "a" of "aa" was typed or deleted. */
        private fun diff(field: Field, before: String, cursorBefore: Int, after: String, cursorAfter: Int): Edit {
            val most = minOf(before.length, after.length)
            val prefixMax = minOf(most, cursorBefore.coerceAtLeast(0), cursorAfter.coerceAtLeast(0))
            var from = 0
            while (from < prefixMax && before[from] == after[from]) from++
            var end = 0
            while (end < most - from && before[before.length - 1 - end] == after[after.length - 1 - end]) end++
            return Edit(field, from, before.substring(from, before.length - end), after.substring(from, after.length - end), cursorBefore, cursorAfter)
        }

        /** [next], a single letter, as part of [step]; null when it isn't a continuation of it. */
        private fun join(step: Edit, next: Edit): Edit? = when {
            step.field != next.field -> null
            // Typing on: right behind the step's last letter.
            next.removed.isEmpty() && step.removed.isEmpty() && next.at == step.at + step.inserted.length -> {
                val newWord = step.inserted.last().isWhitespace() && !next.inserted[0].isWhitespace()
                if (newWord && step.inserted.length >= LONG_STEP) null
                else step.copy(inserted = step.inserted + next.inserted, cursorAfter = next.cursorAfter)
            }
            // Backspace again and again.
            next.inserted.isEmpty() && step.inserted.isEmpty() && next.at + 1 == step.at ->
                step.copy(at = next.at, removed = next.removed + step.removed, cursorAfter = next.cursorAfter)
            else -> null
        }

        /** [text] with [new] instead of [old] at [at]; null when [old] isn't there. */
        private fun replace(text: String, at: Int, old: String, new: String): String? =
            if (text.startsWith(old, at)) text.substring(0, at) + new + text.substring(at + old.length) else null

        /** The newest steps that fit in [chars]; the very last always stays when [keepNewest]. */
        private fun trim(steps: List<Edit>, chars: Int, keepNewest: Boolean = true): List<Edit> {
            var left = chars
            val kept = steps.takeLast(MAX_STEPS).takeLastWhile { left -= it.size; left >= 0 }
            return if (kept.isEmpty() && keepNewest) steps.takeLast(1) else kept
        }
    }
}
