package app.trace.ai.ask

/** The answer after its numbers were checked against the notes (decision 159). */
data class NumberCheckResult(
    /** The answer, with stray-digit numbers repaired ("111" → "11"). */
    val text: String,
    /** Repairs made, e.g. "111" to "11". */
    val repaired: List<Pair<String, String>>,
    /** Numbers in the answer that aren't in the notes and couldn't be repaired: shown with a warning. */
    val unverified: List<String>,
)

/**
 * Keeps the numbers in an answer locked to the notes (decision 159). Phone QA saw Gemma write
 * "Monday at 111" for a note saying "Monday at 11", and "109" for "10 AM on the 9th": the right
 * number plus one stray digit. The same prompt gave "11" every time on the PC (CPU), so the slip
 * seems to come from the phone's GPU run, not from the prompt; whatever the cause, the app checks.
 *
 * Every number in the answer (outside the [n] citations) must appear as a whole number in the text
 * the model was shown (the notes, their dates, today's date, the question). If it doesn't:
 * - it is a shown number of 2+ digits with ONE extra digit at the end → it is replaced by that number;
 * - otherwise it is listed as unverified, and the screen asks you to double-check.
 *
 * Pure Kotlin: NumberCheckTest.
 */
object NumberCheck {

    /** A run of digits, allowing 1,00,000 / 48,000 style separators. */
    private val NUMBER = Regex("""\d+(?:,\d+)*""")
    private val CITATION = Regex("""\[\d{1,2}(?:\s*,\s*\d{1,2})*]""")

    fun check(answer: String, shownTexts: List<String>): NumberCheckResult {
        val known = shownTexts.flatMap { t -> NUMBER.findAll(t).map { plain(it.value) } }.toSet()
        val citations = CITATION.findAll(answer).map { it.range }.toList()
        val repaired = mutableListOf<Pair<String, String>>()
        val unverified = mutableListOf<String>()
        val text = NUMBER.replace(answer) { m ->
            val value = plain(m.value)
            when {
                citations.any { m.range.first in it } -> m.value
                value in known -> m.value
                else -> {
                    // The shown number with one stray digit after it. Only for shown numbers of 2+ digits:
                    // "12" next to a note's "1" may be a real total, so it is flagged instead.
                    val shown = value.dropLast(1)
                    if (shown.length >= 2 && shown in known) {
                        repaired += m.value to shown
                        shown
                    } else {
                        unverified += m.value
                        m.value
                    }
                }
            }
        }
        return NumberCheckResult(text, repaired, unverified.distinct())
    }

    /** "48,000" and "48000" are the same number; "07" and "7" too. */
    private fun plain(n: String): String = n.replace(",", "").trimStart('0').ifEmpty { "0" }
}
