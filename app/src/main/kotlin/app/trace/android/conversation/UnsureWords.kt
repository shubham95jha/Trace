package app.trace.android.conversation

import app.trace.speech.IndicCtc
import app.trace.speech.Romanizer
import java.util.Locale

/**
 * "Unsure words" (decisions 540-549): words the Hindi model wasn't sure of get a faint underline in lines you
 * haven't corrected, so you know where to look; tapping one opens Correct. Scores come from Trace's own
 * IndicConformer decoder (app.trace.speech.OwnIndicConformer) and are stored per line as a JSON array
 * (ConversationSegment.wordScores, database version 13).
 */
object UnsureWords {
    /**
     * The switch. True: Hindi conversations are decoded by Trace itself (word scores, underlines), after a self-check
     * at load; false: sherpa-onnx as before, no scores. Off until the PC numbers and the phone checks approve it.
     */
    const val ENABLED = false

    /** Scores as stored: "[0.98,0.21,...]", two decimals. */
    fun encode(scores: List<Float>): String = scores.joinToString(",", "[", "]") { String.format(Locale.ROOT, "%.2f", it) }

    /** Null for no scores or anything unreadable (then simply no underlines). */
    fun decode(stored: String?): List<Float>? {
        val body = stored?.trim()?.takeIf { it.startsWith("[") && it.endsWith("]") }?.drop(1)?.dropLast(1) ?: return null
        if (body.isBlank()) return emptyList()
        return body.split(',').map { it.trim().toFloatOrNull() ?: return null }
    }

    /**
     * Where the unsure words are in [shown] (the line as displayed: formatted, maybe in Roman letters), from the
     * model's [raw] words and their [scores]. Each word is looked for as a whole word, in order after the previous
     * one; a word the display changed (a number written as digits, say) is skipped, so a mark never lands on the
     * wrong word.
     */
    fun ranges(shown: String, raw: String, scores: List<Float>, roman: Boolean): List<IntRange> {
        val words = raw.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.size != scores.size) return emptyList()
        val out = mutableListOf<IntRange>()
        var cursor = 0
        for ((i, w) in words.withIndex()) {
            val form = if (roman) Romanizer.romanize(w) else w
            if (form.isBlank()) continue
            val at = findWord(shown, form, cursor) ?: continue
            if (scores[i] < IndicCtc.UNSURE_BELOW) out += at until at + form.length
            cursor = at + form.length
        }
        return out
    }

    private fun findWord(text: String, word: String, from: Int): Int? {
        var i = text.indexOf(word, from, ignoreCase = true)
        while (i >= 0) {
            val end = i + word.length
            if ((i == 0 || !isWordChar(text[i - 1])) && (end >= text.length || !isWordChar(text[end]))) return i
            i = text.indexOf(word, i + 1, ignoreCase = true)
        }
        return null
    }

    /** Letters, digits and Devanagari vowel signs (a matra continues the word it follows). */
    private fun isWordChar(c: Char) = c.isLetterOrDigit() || Character.getType(c).toByte().let {
        it == Character.NON_SPACING_MARK || it == Character.COMBINING_SPACING_MARK || it == Character.ENCLOSING_MARK
    }
}
