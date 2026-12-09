package app.trace.android.correction

import app.trace.android.search.LooseRoman

/**
 * Lines up two versions of the same words, e.g. what the model wrote and what
 * you corrected it to, and says which words match, which changed and which
 * were added or left out. Used for two things:
 * - in the app, to find what you changed when you correct a transcript line
 *   (you never pick words yourself; decision 162);
 * - on the PC, by `tools/transcript-score`, to count a transcript's mistakes
 *   against your hand-corrected excerpt (decision 160).
 *
 * Words are compared by their **loose key** ([LooseRoman.key], the same one
 * keyword search uses): Devanagari is romanized, and spellings Hinglish writers
 * mix up are folded together (aa/a, ee/i, oo/u, w/v, z/j, ph/f...). So the
 * model's "कल" and your "kal", or "tamaatar" and "tamatar", count as the
 * same word. On top, `ay` is read as `e` (you type "payment", the Romanizer
 * writes "pement") and a final `h` is ignored ("toh"/"to", "yeh"/"ye").
 *
 * Two words that aren't the same but are one small spelling step apart
 * ("seet"/"sheet", "mobaail"/"mobile") are a [Op.NEAR]: a near-miss. Those are
 * the mistakes a clean-up step could plausibly fix, so they're counted apart.
 *
 * The alignment itself is the classic edit distance (Levenshtein) over words,
 * with a cheaper cost for near-misses so that similar words pair up.
 * `[unclear]` on your side matches any number of model words for free:
 * you couldn't tell what was said, so nothing there is counted.
 *
 * Pure Kotlin, no Android: WordAlignTest.
 */
object WordAlign {

    enum class Op { SAME, NEAR, CHANGED, ADDED, LEFT_OUT, UNCLEAR }

    /**
     * One step of the alignment. [from]/[to] are indexes into the two word
     * lists (-1 when that side has no word: ADDED has only [to], LEFT_OUT
     * only [from]). UNCLEAR covers to-index [to] and from-indexes [from]..[fromEnd].
     */
    data class Step(val op: Op, val from: Int, val to: Int, val fromEnd: Int = from)

    const val UNCLEAR = "[unclear]"

    private val WORD = Regex("""\[unclear]|[\p{L}\p{M}\p{N}']+""", RegexOption.IGNORE_CASE)

    /** The words of [text]: letters/marks/digits runs, plus "[unclear]" as one word. Punctuation is dropped. */
    fun words(text: String): List<String> = WORD.findAll(text).map { it.value }.toList()

    /** A word's comparison key (see the class comment). "" for something with no letters or digits. */
    fun key(word: String): String {
        if (word.equals(UNCLEAR, ignoreCase = true)) return UNCLEAR
        var k = LooseRoman.key(word).key.filter { it.isLetterOrDigit() }
        // "ai" is often typed "e" (hai/he, kaise/kese, hain/hen) and "nahi" as "nhi" (decision 172).
        k = k.replace("ay", "e").replace("ey", "e").replace("ai", "e")
        CHAT_SPELLINGS[k]?.let { k = it }
        if (k.length > 2 && k.endsWith("h") && k[k.length - 2] in VOWELS) k = k.dropLast(1)
        // Folding can create new doubles ("aye" -> "ae", "paay" -> "pae"); collapse again.
        val out = StringBuilder()
        for (c in k) if (out.isEmpty() || out.last() != c || c.isDigit()) out.append(c)
        return out.toString()
    }

    private const val VOWELS = "aeiou"

    /** Short forms people type for whole words, after the folds above. */
    private val CHAT_SPELLINGS = mapOf("nhi" to "nahi", "nahin" to "nahi", "nhin" to "nahi")

    /**
     * Whether two different keys are one small spelling step apart: at most one
     * letter added, removed or swapped per 4 letters of the longer one, with
     * the same first and last letter (so "set"/"shet", "fainal"/"final" and
     * "mobail"/"mobil" are near; "ki"/"ka", "char"/"chah" and "hai"/"ha" are
     * not: those are genuinely different words).
     */
    fun near(a: String, b: String): Boolean {
        if (a == b) return true
        // A word with no letters left after folding ("अः" = "ah", whose "h" is dropped) has an empty key:
        // it's never near anything. Without this, first() below threw on it (found with a new speech model, #351).
        if (a.isEmpty() || b.isEmpty()) return false
        val longer = maxOf(a.length, b.length)
        if (longer < 3 || a.first() != b.first() || a.last() != b.last()) return false
        val allowed = maxOf(1, longer / 4)
        return letterDistance(a, b, allowed) <= allowed
    }

    /** Levenshtein distance between two strings, stopping early once it's above [cap]. */
    fun letterDistance(a: String, b: String, cap: Int = Int.MAX_VALUE): Int {
        if (kotlin.math.abs(a.length - b.length) > cap) return cap + 1
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            var rowMin = cur[0]
            for (j in 1..b.length) {
                val sub = prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(sub, prev[j] + 1, cur[j - 1] + 1)
                rowMin = minOf(rowMin, cur[j])
            }
            if (rowMin > cap) return cap + 1
            val t = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }

    // Costs, in tenths so the arithmetic stays in integers. A changed word (10) is cheaper than
    // leaving one out and adding another (20), and a near-miss (6) cheaper still, so similar words pair up.
    private const val COST_NEAR = 6
    private const val COST_CHANGED = 10
    private const val COST_GAP = 10

    /**
     * Aligns [from] (e.g. the model's words) with [to] (e.g. your words).
     * Steps come in order. Every index of both lists appears exactly once.
     */
    fun align(from: List<String>, to: List<String>): List<Step> {
        val fk = from.map(::key)
        val tk = to.map(::key)
        val n = fk.size
        val m = tk.size
        // cost[i][j] = cheapest way to turn from[0 until i] into to[0 until j].
        val cost = Array(n + 1) { IntArray(m + 1) }
        val move = Array(n + 1) { ByteArray(m + 1) } // 1 diag, 2 up (left out), 3 left (added), 4 unclear absorbs a from-word
        for (i in 1..n) { cost[i][0] = i * COST_GAP; move[i][0] = 2 }
        for (j in 1..m) {
            val unclear = tk[j - 1] == UNCLEAR
            cost[0][j] = cost[0][j - 1] + if (unclear) 0 else COST_GAP
            move[0][j] = 3
        }
        for (i in 1..n) for (j in 1..m) {
            if (tk[j - 1] == UNCLEAR) {
                // "[unclear]" takes the model word into itself (stay on j) or ends (move on from j-1) at no cost.
                val absorb = cost[i - 1][j]
                val skip = cost[i][j - 1]
                if (absorb <= skip) { cost[i][j] = absorb; move[i][j] = 4 } else { cost[i][j] = skip; move[i][j] = 3 }
                continue
            }
            val a = fk[i - 1]
            val b = tk[j - 1]
            val subCost = when {
                a == b && a.isNotEmpty() -> 0
                near(a, b) -> COST_NEAR
                else -> COST_CHANGED
            }
            val diag = cost[i - 1][j - 1] + subCost
            val up = cost[i - 1][j] + COST_GAP
            val left = cost[i][j - 1] + COST_GAP
            when {
                diag <= up && diag <= left -> { cost[i][j] = diag; move[i][j] = 1 }
                up <= left -> { cost[i][j] = up; move[i][j] = 2 }
                else -> { cost[i][j] = left; move[i][j] = 3 }
            }
        }
        // Walk back from the end.
        val steps = ArrayList<Step>()
        var i = n
        var j = m
        var unclearFromEnd = -1
        while (i > 0 || j > 0) {
            when (move[i][j].toInt()) {
                1 -> {
                    val a = fk[i - 1]
                    val b = tk[j - 1]
                    val op = when {
                        a == b && a.isNotEmpty() -> Op.SAME
                        near(a, b) -> Op.NEAR
                        else -> Op.CHANGED
                    }
                    steps += Step(op, i - 1, j - 1); i--; j--
                }
                2 -> { steps += Step(Op.LEFT_OUT, i - 1, -1); i-- }
                4 -> { if (unclearFromEnd < 0) unclearFromEnd = i - 1; i-- }
                else -> {
                    if (tk[j - 1] == UNCLEAR) {
                        // The "[unclear]" closes here: it covered from-words i..unclearFromEnd (maybe none).
                        steps += if (unclearFromEnd >= 0) Step(Op.UNCLEAR, i, j - 1, unclearFromEnd) else Step(Op.UNCLEAR, -1, j - 1)
                        unclearFromEnd = -1
                    } else {
                        steps += Step(Op.ADDED, -1, j - 1)
                    }
                    j--
                }
            }
        }
        steps.reverse()
        return steps
    }
}
