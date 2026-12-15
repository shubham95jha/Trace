package app.trace.android.conversation

import app.trace.android.data.ConversationSegment
import app.trace.speech.SpeakerLabels

/**
 * Pure rules for speakers' names (decisions 390-392), no Android: SpeakerNamesTest.
 */
object SpeakerNames {

    /**
     * The share of a named speaker's talk that must land on one new speaker for the name to
     * follow it after "Transcribe again". Below it, the new run split their voice too
     * differently, and the speaker is left unnamed rather than named wrongly.
     */
    const val CARRY_SHARE = 0.5

    /**
     * After "Transcribe again" (decision 392): which new speaker number each named old
     * speaker became. Speaker numbers are only names for voices within one run, so the
     * name follows the new speaker whose lines cover most of the old speaker's lines in
     * the recording (at least [CARRY_SHARE] of them). Never onto "Me" or "?"; when two
     * names want the same new speaker, the one with more shared time wins.
     *
     * [old] and [new] are the lines as shown (with "Who said this?" and merges applied).
     * Returns old speaker -> new speaker.
     */
    fun carryOver(old: List<ConversationSegment>, new: List<ConversationSegment>, named: Set<Int>): Map<Int, Int> {
        val newBySpeaker = new.groupBy { ConversationText.speakerOf(it) }
            .filterKeys { it != SpeakerLabels.ME && it != SpeakerLabels.UNKNOWN }
        val wishes = ArrayList<Triple<Int, Int, Long>>() // old, new, shared ms
        for (s in named) {
            if (s == SpeakerLabels.ME || s == SpeakerLabels.UNKNOWN) continue
            val theirs = old.filter { ConversationText.speakerOf(it) == s }
            val total = theirs.sumOf { (it.endMs - it.startMs).coerceAtLeast(0) }
            if (total <= 0) continue
            val best = newBySpeaker.mapValues { (_, lines) -> theirs.sumOf { o -> lines.sumOf { overlap(o, it) } } }
                .maxByOrNull { it.value } ?: continue
            if (best.value >= CARRY_SHARE * total) wishes += Triple(s, best.key, best.value)
        }
        val out = LinkedHashMap<Int, Int>()
        val taken = HashSet<Int>()
        for ((s, t, _) in wishes.sortedByDescending { it.third }) {
            if (t in taken) continue
            out[s] = t
            taken += t
        }
        return out
    }

    /** The lines [merge] changes: every line shown as [from] now says [into] ("Who said this?" for all of them at once). */
    fun mergeChanges(segments: List<ConversationSegment>, from: Int, into: Int): List<Pair<ConversationSegment, Int?>> =
        segments.filter { ConversationText.speakerOf(it) == from }
            // Choosing the model's own label clears the choice, as in the Correct box (decision 174).
            .map { it to into.takeIf { n -> n != it.speaker } }

    /** How many lines each speaker says, as shown. */
    fun lineCounts(segments: List<ConversationSegment>): Map<Int, Int> =
        segments.groupingBy { ConversationText.speakerOf(it) }.eachCount()

    private fun overlap(a: ConversationSegment, b: ConversationSegment): Long =
        (minOf(a.endMs, b.endMs) - maxOf(a.startMs, b.startMs)).coerceAtLeast(0)
}
