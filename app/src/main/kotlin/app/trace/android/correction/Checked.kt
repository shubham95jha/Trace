package app.trace.android.correction

import app.trace.android.data.ConversationSegment
import app.trace.android.data.CorrectionEvent

/**
 * Which lines of a conversation you have checked (decisions 910-912), so correcting can go on where you stopped.
 *
 * "This line is right" is an entry in the correction history whose text before and after is the same. Nothing changed,
 * so it teaches no fix and there's no database change. A line is checked when you corrected it, or when the newest
 * entry for its stretch of the recording says it was right as it reads now.
 *
 * Pure Kotlin, no Android: CheckedTest.
 */
object Checked {

    /** Whether [e] says "this line is right", not "this line was changed". */
    fun isCheck(e: CorrectionEvent): Boolean = e.beforeText == e.afterText

    /** The ids of the checked lines among [lines]. [shown]: a line as you read it, in Roman letters. */
    fun of(lines: List<ConversationSegment>, events: List<CorrectionEvent>, shown: (ConversationSegment) -> String): Set<Long> {
        val out = HashSet<Long>()
        for (line in lines) {
            if (LineCorrection.correctedByYou(line)) { out += line.id; continue }
            val newest = events.filter { it.noteId == line.noteId && LineCorrection.sameStretch(it.startMs, it.endMs, line.startMs, line.endMs) }
                .maxWithOrNull(NEWEST) ?: continue
            if (isCheck(newest) && sameWords(newest.afterText, shown(line))) out += line.id
        }
        return out
    }

    /**
     * "Transcribe again": a line of [old] you said was right, and the model now writes differently in the same
     * stretch ([new]), gets the words you confirmed, as your correction. Where it writes the same, nothing is needed:
     * [of] finds the line by its time. A line cut differently has to be checked again.
     */
    fun carryOver(old: List<ConversationSegment>, checked: Set<Long>, new: List<ConversationSegment>, shown: (ConversationSegment) -> String): List<ConversationSegment> {
        val right = old.filter { it.id in checked && !LineCorrection.correctedByYou(it) }
        if (right.isEmpty()) return new
        return new.map { line ->
            if (LineCorrection.correctedByYou(line)) return@map line
            val was = right.firstOrNull { LineCorrection.sameStretch(it.startMs, it.endMs, line.startMs, line.endMs) } ?: return@map line
            val text = shown(was)
            if (sameWords(text, shown(line))) line else line.copy(correctedText = text, correctedBy = ConversationSegment.BY_YOU)
        }
    }

    /**
     * The line correcting starts at: the first one not checked, at or after [fromMs] (where you chose to begin); with
     * none left there, the first one anywhere. Null when every line is checked.
     */
    fun start(lines: List<ConversationSegment>, checked: Set<Long>, fromMs: Long = 0): ConversationSegment? =
        lines.firstOrNull { it.startMs >= fromMs && it.id !in checked } ?: lines.firstOrNull { it.id !in checked }

    /** The next line not checked after [current]; null at the end, also when lines you skipped are left. */
    fun next(lines: List<ConversationSegment>, checked: Set<Long>, current: ConversationSegment): ConversationSegment? =
        lines.drop(lines.indexOfFirst { it.id == current.id } + 1).firstOrNull { it.id !in checked }

    /** The line right before [current], checked or not. */
    fun previous(lines: List<ConversationSegment>, current: ConversationSegment): ConversationSegment? =
        lines.getOrNull(lines.indexOfFirst { it.id == current.id } - 1)

    /**
     * How far you are at [current] (null = at the end): the checked lines right before it, as a stretch of the
     * recording. Starts at 0 when they go back to the first line. Null when the line before isn't checked.
     */
    fun stretchBefore(lines: List<ConversationSegment>, checked: Set<Long>, current: ConversationSegment?): LongRange? {
        val at = if (current == null) lines.size else lines.indexOfFirst { it.id == current.id }
        val run = lines.take(at.coerceAtLeast(0)).takeLastWhile { it.id in checked }
        if (run.isEmpty()) return null
        return (if (run.size == at) 0L else run.first().startMs)..run.maxOf { it.endMs }
    }

    private fun sameWords(a: String, b: String) = a == b || keys(a) == keys(b)

    private fun keys(text: String) = WordAlign.words(text).map(WordAlign::key)

    private val NEWEST = compareBy<CorrectionEvent>({ it.createdAt }, { it.id })
}
