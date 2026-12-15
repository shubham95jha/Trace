package app.trace.android.conversation

import app.trace.speech.SpeakerLabels

/**
 * "Sounds like Papa?" (decision 395): which named person, if any, to suggest for an unnamed speaker of a
 * conversation, from voiceprints alone. Only ever a suggestion: a person is named only by your "Yes".
 * Pure (PersonMatchTest).
 *
 * Measured on the PC (scripts/voiceprint-bakeoff/person_match.py, decision 395) with CAM++ and the phone's
 * rules on the brothers, friend, English, five-strangers and 42-min family recordings: 279 same-person and
 * 1130 different-person pairs. At 0.85 no different-person pair passed (highest 0.842, the user vs a family
 * member inside the same recording); across different recordings the highest was 0.725.
 */
object PersonMatch {

    /** A speaker must be at least this similar to a person's centroid. Brothers sound alike: precision first. */
    const val THRESHOLD = 0.85f

    /** ...and beat every other person, and your own voice, by at least this much. */
    const val MARGIN = 0.05f

    /**
     * A voiceprint made from less talk than this is too unsteady to use (decision 395: one family member's
     * 11 s print scored 0.63 against their own centroid; with 15 s or more the lowest was 0.85).
     */
    const val MIN_SECONDS = 15.0

    data class Match(val personId: Long, val score: Float)

    /** Seconds of a speaker's talk that make their voiceprint: lines of 1 s or more, at most 30 s (Voiceprints.ofLines). */
    fun usableSeconds(lines: List<ClosedFloatingPointRange<Double>>, maxSeconds: Double = 30.0, minLineSeconds: Double = 1.0): Double =
        lines.map { it.endInclusive - it.start }.filter { it >= minLineSeconds }.sum().coerceAtMost(maxSeconds)

    /** Each person's centroid: the average of their per-conversation voiceprints (SpeakerLabels.centroid). */
    fun centroids(prints: List<Pair<Long, FloatArray>>): Map<Long, FloatArray> =
        prints.groupBy({ it.first }, { it.second }).mapValues { (_, list) -> SpeakerLabels.centroid(list) }

    /**
     * The suggestion for each unnamed speaker ([speakers]: number -> voiceprint) against [people]
     * (person -> centroid), or none. [me] = your enrolled voiceprint: never suggested, but a speaker who
     * sounds about as much like you blocks the suggestion. A person who would be suggested for two speakers
     * of the same conversation is suggested for neither (one of them is wrong, and we can't tell which).
     * Voiceprints of different sizes (another model) are never compared.
     */
    fun suggest(speakers: Map<Int, FloatArray>, people: Map<Long, FloatArray>, me: FloatArray?): Map<Int, Match> {
        val found = HashMap<Int, Match>()
        for ((speaker, print) in speakers) {
            val scores = people.filterValues { it.size == print.size }.map { (id, c) -> id to SpeakerLabels.cosine(print, c) }.sortedByDescending { it.second }
            val best = scores.firstOrNull() ?: continue
            if (best.second < THRESHOLD) continue
            val rivals = scores.drop(1).map { it.second } + listOfNotNull(me?.takeIf { it.size == print.size }?.let { SpeakerLabels.cosine(print, it) })
            if (rivals.any { it > best.second - MARGIN }) continue
            found[speaker] = Match(best.first, best.second)
        }
        val twice = found.values.groupingBy { it.personId }.eachCount().filterValues { it > 1 }.keys
        return found.filterValues { it.personId !in twice }
    }
}
