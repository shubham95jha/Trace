package app.trace.ai.ask

/** The answer after its numbers were checked against the notes (decisions 159, 180). */
data class NumberCheckResult(
    /** The answer, with stray-digit numbers repaired ("111" → "11"). */
    val text: String,
    /** Repairs made, e.g. "111" to "11". */
    val repaired: List<Pair<String, String>>,
    /** Numbers in the answer that aren't in the notes they cite and couldn't be repaired: shown with a warning. */
    val unverified: List<String>,
)

/**
 * Keeps the numbers in an answer locked to the notes (decisions 159, 180). Phone QA saw Gemma write
 * "Monday at 111 [1]" where note [1] says "Monday at 11". "111" does occur once, in the summary of
 * a long conversation that was another source, so checking against ALL sources (decision 159) let
 * it through. Each number is therefore checked against the sources ITS OWN SENTENCE cites:
 *
 * - The sentence's [n] markers name its sources. A sentence without one uses every source the answer
 *   cites; an answer without any citation uses all sources.
 * - Allowed numbers: those in the cited sources' text and dates, today's date and the question.
 * - A number not allowed that is an allowed number of 2+ digits plus ONE extra digit is repaired
 *   ("111" → "11", "109" → "10"). Anything else not allowed is flagged for the reader to check.
 *
 * Pure Kotlin: NumberCheckTest.
 */
object NumberCheck {

    /** A run of digits, allowing 1,00,000 / 48,000 style separators. */
    private val NUMBER = Regex("""\d+(?:,\d+)*""")
    private val CITATION = Regex("""\[(\d{1,2}(?:\s*,\s*\d{1,2})*)]""")
    /** A sentence ends at . ! ? । or a line break; a citation right after the full stop still belongs to it. */
    private val SENTENCE_END = Regex("""(?<=[.!?।])\s+(?!\[)|\n+""")

    /**
     * [sources]: for each source number, the texts the model saw for it (excerpt, its romanized form,
     * its date). [common]: text every sentence may use (today's date, the question).
     */
    fun check(answer: String, sources: Map<Int, List<String>>, common: List<String>): NumberCheckResult {
        val numbersBySource = sources.mapValues { (_, texts) -> numbersIn(texts) }
        val commonNumbers = numbersIn(common)
        val citedInAnswer = citedIn(answer, sources.keys)

        val repaired = mutableListOf<Pair<String, String>>()
        val unverified = mutableListOf<String>()
        val out = StringBuilder()
        var at = 0
        for (sentence in sentences(answer)) {
            out.append(answer, at, sentence.first)
            val text = answer.substring(sentence)
            val cited = citedIn(text, sources.keys).ifEmpty { citedInAnswer }.ifEmpty { sources.keys }
            val allowed = commonNumbers + cited.flatMap { numbersBySource[it].orEmpty() }
            val citations = CITATION.findAll(text).map { it.range }.toList()
            out.append(
                NUMBER.replace(text) { m ->
                    val value = plain(m.value)
                    val shown = value.dropLast(1)
                    when {
                        citations.any { m.range.first in it } || value in allowed -> m.value
                        // The shown number with one stray digit after it. Only for shown numbers of 2+ digits:
                        // "12" next to a note's "1" may be a real total, so it is flagged instead.
                        shown.length >= 2 && shown in allowed -> {
                            repaired += m.value to shown
                            shown
                        }
                        else -> {
                            unverified += m.value
                            m.value
                        }
                    }
                },
            )
            at = sentence.last + 1
        }
        out.append(answer, at, answer.length)
        return NumberCheckResult(out.toString(), repaired, unverified.distinct())
    }

    /** The answer's sentences as ranges, in order (the separators between them are left out). */
    internal fun sentences(answer: String): List<IntRange> {
        val ranges = mutableListOf<IntRange>()
        var start = 0
        for (m in SENTENCE_END.findAll(answer)) {
            if (m.range.first > start) ranges += start until m.range.first
            start = m.range.last + 1
        }
        if (start < answer.length) ranges += start until answer.length
        return ranges
    }

    private fun citedIn(text: String, valid: Set<Int>): Set<Int> =
        CITATION.findAll(text).flatMap { m -> m.groupValues[1].split(',').map { it.trim().toInt() } }.filter { it in valid }.toSet()

    private fun numbersIn(texts: List<String>): Set<String> = texts.flatMap { t -> NUMBER.findAll(t).map { plain(it.value) } }.toSet()

    /** "48,000" and "48000" are the same number; "07" and "7" too. */
    private fun plain(n: String): String = n.replace(",", "").trimStart('0').ifEmpty { "0" }
}
