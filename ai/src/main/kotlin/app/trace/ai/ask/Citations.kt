package app.trace.ai.ask

/** A citation marker found in the answer, e.g. "[2]" at characters 40..42. */
data class CitationMark(val number: Int, val range: IntRange)

/** The answer after checking (decision 54). */
data class CheckedAnswer(
    /** The answer with invented markers ([9] when only 1–4 were given) removed. */
    val text: String,
    /** The valid markers, where they are in [text]. */
    val marks: List<CitationMark>,
    /** The source numbers actually cited, in order of first use. */
    val cited: List<Int>,
    /** The model said the fixed "couldn't find" sentence. */
    val notFound: Boolean,
    /** The answer cites an attached picture's text as "(image)" (decision 432). */
    val fromImage: Boolean = false,
) {
    /** An answer that states something but cites nothing (no note, no image): shown with a warning. */
    val uncited: Boolean get() = !notFound && !fromImage && cited.isEmpty() && text.isNotBlank()
}

/**
 * Finds and checks the `[n]` markers in a model's answer. Pure Kotlin (CitationsTest).
 * Also understands "[1, 3]" and "[1][3]", which small models write too.
 */
object Citations {

    private val MARKER = Regex("""\[(\d{1,2}(?:\s*,\s*\d{1,2})*)]""")

    /** AskPrompt.NOT_FOUND or NOT_FOUND_IN_NOTE, straight or curly apostrophe. */
    private val NOT_FOUND = Regex("""couldn['’]t find that in (your notes|this note)""", RegexOption.IGNORE_CASE)

    /** "(image)" or "[image]": a fact from an attached picture's text (decision 432). */
    private val IMAGE = Regex("""[(\[]image[)\]]""", RegexOption.IGNORE_CASE)

    fun check(answer: String, sourceCount: Int): CheckedAnswer {
        val valid = 1..sourceCount
        // 1. Rewrite each marker: keep its valid numbers, drop invented ones.
        val cleaned = MARKER.replace(answer) { match ->
            val numbers = match.groupValues[1].split(',').map { it.trim().toInt() }.filter { it in valid }.distinct()
            numbers.joinToString("") { "[$it]" }
        }
        // 2. Remove spaces left before punctuation by a dropped marker ("Friday [9]." → "Friday.").
        val text = cleaned.replace(Regex(""" +([.,;:!?])"""), "$1").replace(Regex(" {2,}"), " ").trim()
        // 3. Locate the remaining markers for the clickable chips.
        val marks = Regex("""\[(\d{1,2})]""").findAll(text).map { CitationMark(it.groupValues[1].toInt(), it.range) }.toList()
        // "…in your notes", or "…in this note" as "Ask this note" shows it (AskPrompt.inOneNote).
        val notFound = NOT_FOUND.containsMatchIn(text)
        return CheckedAnswer(text, marks, marks.map { it.number }.distinct(), notFound, fromImage = IMAGE.containsMatchIn(text))
    }
}
