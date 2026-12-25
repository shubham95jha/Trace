package app.trace.ai.ask

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.transformWhile

/**
 * Gemma's answer on its way to the screen, made safe (decisions 550–551).
 *
 * On 20 Dec Android closed Trace ("not responding") while Gemma was answering: the main thread was busy
 * laying out and drawing text. Before this, every token (a few letters) rebuilt the whole answer on the
 * main thread (Hindi romanized, the label stripped), replaced the screen's state, and Compose measured and
 * drew the whole growing answer again: work that grows with the answer, 20–30 times a second. A runaway
 * answer (Gemma repeating a line, seen in decision 516's bench) makes every one of those steps longer.
 *
 * So this collector:
 * - shows the answer at most every [UPDATE_EVERY_MS] (plus once at the end), not per token;
 * - stops a runaway answer: more than [MAX_CHARS] letters, or the same text over and over. Stopping
 *   cancels the flow, which makes LiteRT-LM stop generating (LiteRtLlm's cancelProcess()).
 *
 * The caller runs it off the main thread; [publish] may update a StateFlow from any thread.
 */
object AnswerStream {
    /** Screen updates at most this often while streaming: ~8 a second still reads as live. */
    const val UPDATE_EVERY_MS = 120L

    /**
     * Hard cap on the answer's length. The detailed answer cap is 700 tokens (decision 142), about 2,800
     * letters of English or romanized Hindi; twice that only happens when something has gone wrong.
     */
    const val MAX_CHARS = 6_000

    /** A unit repeated this many times in a row at the end is a loop. */
    private const val REPEATS = 3

    /** Shorter units ("ha ha ha", "...") repeat in real text; a loop repeats a phrase or a line. */
    private const val MIN_UNIT = 12
    private const val MAX_UNIT = 400

    /** The same line this many times anywhere in the answer is a loop, even with lines in between. */
    private const val SAME_LINE = 4
    private const val MIN_LINE = 12

    enum class Stop { NONE, TOO_LONG, REPEATING }

    /** [text] is the whole answer, a runaway's repeats already cut off. */
    data class Result(val text: String, val stop: Stop)

    /** The note shown under an answer that Trace stopped. */
    fun notice(stop: Stop): String? = when (stop) {
        Stop.NONE -> null
        Stop.TOO_LONG -> "This answer got very long, so Trace stopped it here."
        Stop.REPEATING -> "Gemma started repeating itself, so Trace stopped the answer here."
    }

    /**
     * Collects [pieces] (each one new text to append), calls [publish] with the whole answer so far at most
     * every [UPDATE_EVERY_MS] by [now], and once more at the end with the final text. Returns the answer.
     */
    suspend fun collect(pieces: Flow<String>, now: () -> Long, publish: suspend (String) -> Unit): Result {
        val answer = StringBuilder()
        var stop = Stop.NONE
        var cutAt = -1
        var lastPublish = Long.MIN_VALUE
        var published = ""
        pieces.transformWhile { piece ->
            answer.append(piece)
            val check = check(answer, lineEnded = '\n' in piece)
            if (check != null) {
                stop = check.first
                cutAt = check.second
            }
            emit(Unit)
            stop == Stop.NONE // false ends the flow: LiteRT-LM is told to stop
        }.collect {
            val t = now()
            if (stop == Stop.NONE && (lastPublish == Long.MIN_VALUE || t - lastPublish >= UPDATE_EVERY_MS)) {
                lastPublish = t
                published = answer.toString()
                publish(published)
            }
        }
        val text = (if (cutAt >= 0) answer.substring(0, cutAt) else answer.toString()).trimEnd()
        if (text != published) publish(text)
        return Result(text, stop)
    }

    /** A runaway answer: why it is one and where to cut it, or null when it looks fine. */
    fun check(answer: CharSequence, lineEnded: Boolean = true): Pair<Stop, Int>? {
        repeatedTail(answer)?.let { return Stop.REPEATING to it }
        if (lineEnded) repeatedLine(answer)?.let { return Stop.REPEATING to it }
        if (answer.length > MAX_CHARS) return Stop.TOO_LONG to cleanCut(answer, MAX_CHARS)
        return null
    }

    /**
     * The answer ends in the same unit [REPEATS] times in a row ("Paid on Monday [1]. Paid on Monday [1].
     * Paid on Monday [1]."): where to cut so one copy stays.
     */
    internal fun repeatedTail(s: CharSequence): Int? {
        val n = s.length
        val longest = minOf(MAX_UNIT, n / REPEATS)
        for (p in MIN_UNIT..longest) {
            if (endsInRepeats(s, p) && s.subSequence(n - p, n).isNotBlank()) return oneCopy(s, p)
        }
        return null
    }

    /** The last [p] letters equal each of the [REPEATS] - 1 runs of [p] letters before them. */
    private fun endsInRepeats(s: CharSequence, p: Int): Boolean {
        val last = s.length - p
        for (k in 1 until REPEATS) {
            val other = last - k * p
            for (j in 0 until p) if (s[last + j] != s[other + j]) return false
        }
        return true
    }

    /**
     * Where to cut a text that ends in copies of a [p]-letter unit: after the first copy (found by following
     * the repeats back to where they began), finished at its sentence end or line break.
     */
    private fun oneCopy(s: CharSequence, p: Int): Int {
        var begin = s.length - REPEATS * p
        while (begin > 0 && s[begin - 1] == s[begin - 1 + p]) begin--
        val end = begin + p
        for (i in end - 1 until minOf(s.length, end + p)) if (isEnd(s[i])) return i + 1
        return end
    }

    /**
     * The same line (list number, [n] marks and spacing aside) [SAME_LINE] times, even with other lines between the
     * copies: where the line's second copy starts. Only whole lines count (up to the last line break).
     */
    internal fun repeatedLine(s: CharSequence): Int? {
        val complete = s.lastIndexOf('\n')
        if (complete < 0) return null
        val seen = HashMap<String, Int>()
        val secondAt = HashMap<String, Int>()
        var start = 0
        while (start < complete) {
            var end = start
            while (end < complete && s[end] != '\n') end++
            val key = normalLine(s.subSequence(start, end))
            if (key.length >= MIN_LINE) {
                val count = (seen[key] ?: 0) + 1
                seen[key] = count
                if (count == 2) secondAt[key] = start
                if (count >= SAME_LINE) return secondAt[key]
            }
            start = end + 1
        }
        return null
    }

    /** Numbers count: "Rapido ride: Rs 45 on 5 Dec" and "Rs 60 on 7 Dec" are two rows of a list, not a loop. */
    private fun normalLine(line: CharSequence): String =
        line.toString().lowercase().replace(LIST_NUMBER, "").replace(CITATION, " ").replace(MARKS, " ").replace(SPACES, " ").trim()

    /** Cuts at [limit], moved back to the last sentence end or line break within 300 letters. */
    private fun cleanCut(s: CharSequence, limit: Int): Int {
        for (i in limit - 1 downTo (limit - 300).coerceAtLeast(0)) if (isEnd(s[i])) return i + 1
        return limit
    }

    private fun isEnd(c: Char) = c == '\n' || c == '.' || c == '!' || c == '?' || c == '\u0964' // । Hindi full stop

    private val LIST_NUMBER = Regex("""^\s*\d{1,3}[.)]\s""")
    private val CITATION = Regex("""\[[\d,\s]*]""")
    private val MARKS = Regex("""[\p{P}\p{S}]+""")
    private val SPACES = Regex("""\s+""")
}
