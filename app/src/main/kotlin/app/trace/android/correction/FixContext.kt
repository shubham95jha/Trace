package app.trace.android.correction

import app.trace.android.data.ConversationSegment
import app.trace.android.data.CorrectionEvent
import app.trace.android.data.Fix

/**
 * Where each fix was learned and whether its word is a real word, worked out from your correction history
 * (`correction_events`, decision 165) and your lines each time the fix list is applied (decisions 510–512). Nothing new
 * is stored, so there's no schema change.
 *
 * The problem (found by you): "pas → purse", learned from one line where the speaker said "purse", was automatic, so
 * every "paas" (near) became "purse". A one-word fix can't know which meaning a word has; its neighbours can.
 *
 * - A fix's **context** is the words right before and after it in the line(s) you corrected, by loose key.
 * - A one-word **automatic** fix on a **real word** changes it only where the word before or after matches that
 *   context. A real word is one you kept as it is in a line you corrected yourself, or one the model wrote in
 *   [REAL_WORD_LINES]+ other lines, more often than you made the correction (decision 173's count, now checked
 *   every time, not only when the fix was learned).
 * - A one-word **Always** fix waits for its context only when you kept the word in [KEPT_AGAINST_ALWAYS]+ of your own
 *   lines ("jaiga → jaisa" also caught "jaayga", will go, which you kept in 4 lines). One kept line isn't enough:
 *   that's often your own spelling of the same word ("redi" for ready). "Fix everywhere" ([Fix.EVERYWHERE]) overrides.
 * - Fixes of 2–3 words apply everywhere as before: the words themselves are the context. Everyday words stay paused
 *   until confirmed (decision 326).
 *
 * Pure Kotlin, no Android: FixContextTest.
 */
class FixContext private constructor(
    private val learnedOn: Map<String, List<CorrectionEvent>>,
    /** Fix key -> the neighbours' keys -> the neighbour as the model wrote it (for the screen). */
    private val contexts: Map<String, Map<String, String>>,
    private val keptIn: Map<String, Set<Long>>,
    private val modelIn: Map<String, Set<Long>>,
    private val learnedLines: Map<String, Set<Long>>,
) {

    /** The corrections that taught [fix] (where you changed its words into its new ones). */
    fun learnedOn(fix: Fix): List<CorrectionEvent> = learnedOn[LineCorrection.keyOf(fix)].orEmpty()

    /** The loose keys of the words next to [fix]'s words where you taught it. Empty when that conversation is gone. */
    fun contextOf(fix: Fix): Set<String> = contexts[LineCorrection.keyOf(fix)].orEmpty().keys

    /** The same words as the model wrote them, for the screen ("ek", "do"). */
    fun contextWords(fix: Fix): List<String> = contexts[LineCorrection.keyOf(fix)].orEmpty().values.distinct().sorted()

    /** In how many lines you corrected yourself (other than [exceptLine]) you kept [fix]'s word as the model wrote it. */
    fun keptByYou(fix: Fix, exceptLine: Long? = null): Int = keptIn[LineCorrection.keyOf(fix)].orEmpty().count { it != exceptLine }

    /** In how many lines the model wrote [fix]'s word, other than the lines it was learned on. */
    fun otherLines(fix: Fix): Int {
        val key = LineCorrection.keyOf(fix)
        val learned = learnedLines[key].orEmpty()
        return modelIn[key].orEmpty().count { it !in learned }
    }

    /**
     * Whether [fix]'s word is a real word, so one correction can't say it's always misheard: you kept it in a line of
     * yours, or the model writes it in many other lines, more often than you corrected it.
     */
    fun realWord(fix: Fix, exceptLine: Long? = null): Boolean {
        if (keptByYou(fix, exceptLine) > 0) return true
        val others = otherLines(fix)
        return others >= REAL_WORD_LINES && fix.timesSeen <= others
    }

    /** Whether [fix] changes its word only next to the words it was learned with (see the class comment). */
    fun onlyInContext(fix: Fix, exceptLine: Long? = null): Boolean {
        val key = LineCorrection.keyOf(fix)
        if (key.isEmpty() || ' ' in key) return false
        return when (fix.mode) {
            Fix.AUTO -> realWord(fix, exceptLine)
            Fix.ALWAYS -> keptByYou(fix, exceptLine) >= KEPT_AGAINST_ALWAYS
            else -> false
        }
    }

    /** Whether the word before or after [fix]'s words at [at] in [words] (the model's line) is one it was learned with. */
    fun inContext(fix: Fix, words: List<String>, at: Int): Boolean {
        val context = contextOf(fix)
        if (context.isEmpty()) return false
        val n = LineCorrection.keyOf(fix).split(' ').size
        return listOfNotNull(words.getOrNull(at - 1), words.getOrNull(at + n)).any { WordAlign.key(it) in context }
    }

    /** Whether [fix] changes the words at [at] in [words] (the model's line), the line with id [exceptLine]. */
    fun appliesAt(fix: Fix, words: List<String>, at: Int, exceptLine: Long? = null): Boolean =
        LineCorrection.applies(fix) && (!onlyInContext(fix, exceptLine) || inContext(fix, words, at))

    companion object {
        /** The model wrote the word in this many other lines: probably a real word (decision 173). */
        const val REAL_WORD_LINES = 3

        /** An Always fix waits for its context once you've kept its word in this many of your own lines (decision 512). */
        const val KEPT_AGAINST_ALWAYS = 2

        /** Nothing known: every fix applies as [LineCorrection.applies] says. */
        val NONE = FixContext(emptyMap(), emptyMap(), emptyMap(), emptyMap(), emptyMap())

        /**
         * Works it out from your correction history [events], all conversation lines [segments] and the fix list.
         * [roman] turns the model's Devanagari into Roman, as the fix list sees it.
         */
        fun from(events: List<CorrectionEvent>, segments: List<ConversationSegment>, fixes: List<Fix>, roman: (String) -> String): FixContext {
            val keys = fixes.map(LineCorrection::keyOf).filter { it.isNotBlank() }.toSet()
            if (keys.isEmpty()) return NONE
            val learnedOn = HashMap<String, MutableList<CorrectionEvent>>()
            val contexts = HashMap<String, MutableMap<String, String>>()
            for (e in events) {
                val taught = LineCorrection.learned(e.beforeText, e.afterText).map { it.fromKey }.filter { it in keys }
                if (taught.isEmpty()) continue
                val model = WordAlign.words(roman(e.modelText))
                val before = WordAlign.words(e.beforeText)
                for (key in taught) {
                    learnedOn.getOrPut(key) { ArrayList() } += e
                    // The neighbours as the model wrote them; as shown before your edit if the model's words differ there.
                    val around = neighbours(model, key).ifEmpty { neighbours(before, key) }
                    contexts.getOrPut(key) { LinkedHashMap() }.putAll(around)
                }
            }
            val oneWord = keys.filter { ' ' !in it }.toSet()
            val keptIn = HashMap<String, MutableSet<Long>>()
            val modelIn = HashMap<String, MutableSet<Long>>()
            val learnedLines = HashMap<String, MutableSet<Long>>()
            for (s in segments) {
                val modelWords = WordAlign.words(roman(s.text))
                val modelKeys = modelWords.map(WordAlign::key)
                for (k in modelKeys.toSet()) {
                    if (k !in oneWord) continue
                    modelIn.getOrPut(k) { HashSet() } += s.id
                    if (learnedOn[k].orEmpty().any { it.noteId == s.noteId && it.startMs < s.endMs && s.startMs < it.endMs }) {
                        learnedLines.getOrPut(k) { HashSet() } += s.id
                    }
                }
                // A word you kept: the model wrote it, and your corrected line has the same word at the same place.
                val yours = s.correctedText?.takeIf { s.correctedBy == ConversationSegment.BY_YOU } ?: continue
                if (modelKeys.none { it in oneWord }) continue
                for (step in WordAlign.align(modelWords, WordAlign.words(yours))) {
                    if (step.op != WordAlign.Op.SAME || step.from < 0 || step.to < 0) continue
                    val k = modelKeys[step.from]
                    if (k in oneWord) keptIn.getOrPut(k) { HashSet() } += s.id
                }
            }
            return FixContext(learnedOn, contexts, keptIn, modelIn, learnedLines)
        }

        /** The words right before and after each place [key]'s words are in [words]: key -> the word. */
        private fun neighbours(words: List<String>, key: String): Map<String, String> {
            val want = key.split(' ')
            val keys = words.map(WordAlign::key)
            val out = LinkedHashMap<String, String>()
            for (i in 0..keys.size - want.size) {
                if (keys.subList(i, i + want.size) != want) continue
                for (j in listOf(i - 1, i + want.size)) {
                    val k = keys.getOrNull(j)?.takeIf { it.isNotEmpty() && it != WordAlign.UNCLEAR } ?: continue
                    out.putIfAbsent(k, words[j])
                }
            }
            return out
        }
    }
}
