package app.trace.android.correction

import app.trace.android.correction.WordAlign.Op
import app.trace.android.data.Fix

/**
 * The rules behind correcting a transcript line (decisions 162–164).
 * Pure Kotlin, no Android: LineCorrectionTest.
 *
 * - [learned]: after you save a corrected line, what to remember. The old
 *   and new line are lined up word by word ([WordAlign]); each small run of
 *   changed words (1–3 words on each side) becomes a candidate "X → Y".
 * - [applyFixes]: puts your fix list into a line the model wrote.
 * - [changedRanges]: which words of a corrected line differ from what the
 *   model wrote, so the screen can mark them.
 */
object LineCorrection {

    /** One thing learned from a correction: the model's words, yours, and whether they're everyday words. */
    data class Learned(val fromText: String, val toText: String, val fromKey: String, val common: Boolean)

    /** Runs longer than this aren't learned: that's a rewrite, not a mishearing to remember. */
    const val MAX_RUN_WORDS = 3

    /**
     * What to learn from changing [before] (the line as shown, Roman) into
     * [after] (your correction). Left out on purpose:
     * - words you only deleted or only added (nothing was misheard as something);
     * - anything with a digit (numbers, times and amounts are never auto-changed: decision 164);
     * - "[unclear]";
     * - runs longer than [MAX_RUN_WORDS] words on either side.
     * The same "X → Y" appears once even if you fixed it several times in the line.
     */
    fun learned(before: String, after: String): List<Learned> {
        val from = WordAlign.words(before)
        val to = WordAlign.words(after)
        val steps = WordAlign.align(from, to)
        val out = LinkedHashMap<String, Learned>()
        var i = 0
        while (i < steps.size) {
            if (steps[i].op == Op.SAME || steps[i].op == Op.UNCLEAR) { i++; continue }
            val run = ArrayList<WordAlign.Step>()
            while (i < steps.size && steps[i].op != Op.SAME && steps[i].op != Op.UNCLEAR) run += steps[i++]
            val fromWords = run.filter { it.from >= 0 }.map { from[it.from] }
            val toWords = run.filter { it.to >= 0 }.map { to[it.to] }
            if (fromWords.isEmpty() || toWords.isEmpty()) continue
            if (fromWords.size > MAX_RUN_WORDS || toWords.size > MAX_RUN_WORDS) continue
            if ((fromWords + toWords).any { w -> w.any(Char::isDigit) }) continue
            val fromKey = fromWords.joinToString(" ") { WordAlign.key(it) }
            if (fromKey.isBlank()) continue
            out.putIfAbsent(fromKey, Learned(fromWords.joinToString(" "), toWords.joinToString(" "), fromKey, fromWords.all { isCommon(WordAlign.key(it)) }))
        }
        return out.values.toList()
    }

    /**
     * Everyday words that the fix list never changes on its own, only after
     * "Always fix this" (decision 164): "hai" misheard as "ho" in one line
     * doesn't mean every "ho" is wrong. Short words (1–2 letters) count too.
     */
    fun isCommon(key: String): Boolean = key.length <= 2 || key in COMMON

    private val COMMON: Set<String> = """
        hai hain ho hoon tha thi the ka ki ke ko se mein main mai ne par pe toh bhi hi na nahi nahin mat
        kya kyun kyon kaise kab kahan kaha kaun koi kuch sab sabhi bahut aur ya ek do teen char paanch
        yeh ye vo woh wo is us iske uske iska uska iski uski isko usko isme usme inhe unhe un in
        mera meri mere tera teri tere apna apni apne tum tu aap hum mujhe tumhe humein unko
        abhi ab phir fir bas haan han ji accha acha theek thik kar karo karna kiya kiye karte karta karti
        wala wali wale vaala vaali vaale raha rahi rahe gaya gayi gaye jaa ja aa aaya aayi de le lo diya liya
        hua hui hue hoga hogi honge sakta sakti sakte chahiye matlab yaar jo jab tab agar lekin magar bhai
        dekh dekho bol bolo bata batao chal chalo
    """.trim().split(Regex("\\s+")).map { WordAlign.key(it) }.toSet()

    /**
     * [line] with your fix list applied: wherever 1–3 words in a row have the
     * loose key of a fix that [Fix.applies], they're replaced by its words.
     * Longer fixes win over shorter ones at the same place. Returns null when
     * nothing changed. Words with digits are never touched.
     */
    fun applyFixes(line: String, fixes: List<Fix>): String? {
        val active = fixes.filter { it.applies }.associateBy { it.fromKey }
        if (active.isEmpty()) return null
        val longest = active.keys.maxOf { it.count { c -> c == ' ' } + 1 }.coerceAtMost(MAX_RUN_WORDS)
        val matches = WORD.findAll(line).toList()
        val keys = matches.map { WordAlign.key(it.value) }
        val out = StringBuilder()
        var copiedTo = 0
        var i = 0
        var changed = false
        while (i < matches.size) {
            var hit: Fix? = null
            var len = 0
            for (n in minOf(longest, matches.size - i) downTo 1) {
                val span = matches.subList(i, i + n)
                if (span.any { m -> m.value.any(Char::isDigit) }) continue
                val fix = active[keys.subList(i, i + n).joinToString(" ")] ?: continue
                hit = fix; len = n; break
            }
            if (hit == null) { i++; continue }
            val start = matches[i].range.first
            val end = matches[i + len - 1].range.last + 1
            out.append(line, copiedTo, start).append(hit.toText)
            copiedTo = end
            changed = changed || line.substring(start, end) != hit.toText
            i += len
        }
        if (!changed) return null
        out.append(line, copiedTo, line.length)
        return out.toString()
    }

    /**
     * Character ranges of the words in [corrected] that aren't the same as in
     * [modelLine] (the model's words, Roman or Devanagari), for marking them on screen.
     */
    fun changedRanges(modelLine: String, corrected: String): List<IntRange> {
        val toMatches = WORD.findAll(corrected).toList()
        val steps = WordAlign.align(WordAlign.words(modelLine), toMatches.map { it.value })
        return steps.filter { it.to >= 0 && it.op != Op.SAME }.map { toMatches[it.to].range }
    }

    // The same word pattern as WordAlign.words, with positions.
    private val WORD = Regex("""\[unclear]|[\p{L}\p{M}\p{N}']+""", RegexOption.IGNORE_CASE)
}
