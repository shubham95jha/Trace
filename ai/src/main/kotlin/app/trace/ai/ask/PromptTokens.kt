package app.trace.ai.ask

import kotlin.math.ceil
import kotlin.math.max

/**
 * How many Gemma tokens a prompt really takes, so no prompt goes over the 4,096-token context (decision 525).
 * Pure Kotlin: PromptTokensTest.
 *
 * LiteRT-LM 0.20.1 has no tokenizer call: the only real count is the prefill count after a message is sent.
 * So the weights below were fitted on real counts: every note of the test copy (124 pieces, romanized as Gemma
 * reads them) sent alone to Gemma 4 E2B on the PC (TokenBench). Gemma's tokenizer gives each digit its own
 * token, so a transcript's "[0:08]" costs ~6 tokens, and romanized Hindi words often take two: Chunker's
 * estimate (characters / 4) was 1.4× low on a typical note and 2.6× on the worst. Ask's budgets allowed 1.25×
 * (decision 142): in the baseline all 3 detailed questions' prompts (3,544–3,696 real tokens) left less than their
 * 700-token answer cap, and one answer was cut off at the 4,096 limit.
 *
 * Chunker.estimateTokens stays as it is: it also cuts notes into search chunks, and changing it would change
 * every chunk (and need the vectors rebuilt).
 */
object PromptTokens {

    // Tokens per character, fitted (non-negative least squares, weighted by 1/√tokens).
    const val PER_LETTER = 0.053
    const val PER_DIGIT = 1.6
    const val PER_PUNCT = 0.13
    const val PER_SPACE = 1.2
    /** Not fitted (too few in the notes): a character outside a-z/0-9 (₹, a Devanagari letter left over) is rarely under 1. */
    const val PER_OTHER = 1.5
    /**
     * Single note pieces over 200 tokens were up to 1.15× the fit, but whole prompts average out: on the 40 real Ask
     * prompts of the bench the fit alone was at least 5 % above the real count (real/fit at most 0.95). With 1.05 the
     * estimate is at least 10 % high on every one of them. (1.15 cut long answers' notes by ~700 tokens for nothing.)
     */
    const val SAFETY = 1.05
    /** Gemma's chat template around the system and user turns (14 tokens measured for a user turn). */
    const val TEMPLATE = 40
    /** Never choose notes with less than this budget: below it the answer would have nothing to read. */
    const val MIN_BUDGET = 400
    const val MAX_TRIES = 4

    fun estimate(text: CharSequence): Int {
        var letters = 0
        var digits = 0
        var punct = 0
        var spaces = 0
        var other = 0
        for (c in text) {
            when {
                c.isWhitespace() -> spaces++
                c in '0'..'9' -> digits++
                c.code < 128 && c.isLetter() -> letters++
                c.code < 128 -> punct++
                else -> other++
            }
        }
        return ceil(letters * PER_LETTER + digits * PER_DIGIT + punct * PER_PUNCT + spaces * PER_SPACE + other * PER_OTHER).toInt()
    }

    /** The whole prompt as Gemma will count it, rounded up: template, system instruction, user message, ×[SAFETY]. */
    fun prompt(system: String, user: String): Int = TEMPLATE + ceil(SAFETY * (estimate(system) + estimate(user))).toInt()

    fun fits(system: String, user: String, maxAnswerTokens: Int): Boolean =
        prompt(system, user) + maxAnswerTokens <= AnswerStyle.CONTEXT_TOKENS

    /**
     * Nearly nothing would be left for the answer, or not even the prompt fits: Gemma then fails without a useful word.
     * With the notes already cut to [MIN_BUDGET] that is only so for a very long question.
     */
    fun tooLong(system: String, user: String): Boolean = prompt(system, user) + SHORTEST_ANSWER > AnswerStyle.CONTEXT_TOKENS

    private const val SHORTEST_ANSWER = 100

    /**
     * Chooses notes with [budget]; if the prompt built from them ([user]) doesn't leave room for the answer,
     * chooses again with a budget cut by the overshoot, up to [MAX_TRIES] times. The last choice is returned
     * either way: LiteRT-LM then cuts the answer short, as it did before.
     */
    inline fun <T> fit(budget: Int, system: String, maxAnswerTokens: Int, user: (T) -> String, select: (Int) -> T): T {
        var b = budget
        var result = select(b)
        repeat(MAX_TRIES) {
            val room = AnswerStyle.CONTEXT_TOKENS - maxAnswerTokens
            val tokens = prompt(system, user(result))
            if (tokens <= room || b <= MIN_BUDGET) return result
            b = max(MIN_BUDGET, (b * room.toDouble() / tokens * 0.95).toInt())
            result = select(b)
        }
        return result
    }
}
