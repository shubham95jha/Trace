package app.trace.ai.ask

import app.trace.ai.Chunker

/**
 * An image attached to a question on the Ask screen (decisions 430–434). Phase 1: Gemma never sees
 * the picture, only the text the phone read in it (ML Kit, as for screenshot notes). Pure Kotlin,
 * tested in AskImageTest.
 */
object AskImage {

    /**
     * At most this much of the image's text goes to Gemma (estimated tokens, about 450 English words).
     * A photographed page can hold far more; the rest is cut so the notes keep most of the context.
     */
    const val MAX_TOKENS = 600

    /** The lines around the image's text in the prompt ("<image>", what it is, how to cite it). */
    const val WRAPPER_TOKENS = 50

    /** How much of the image's text the search for related notes uses, with the question (decision 433). */
    const val SEARCH_CHARS = 400

    /** The image's text as Gemma gets it: trimmed and cut at [MAX_TOKENS], on a word boundary. */
    data class ForModel(val text: String, val cut: Boolean)

    fun forModel(text: String): ForModel {
        val trimmed = text.trim()
        if (Chunker.estimateTokens(trimmed) <= MAX_TOKENS) return ForModel(trimmed, cut = false)
        // The longest start that still fits, ending at a space or line break. Counted as Chunker does
        // (4 Latin characters or 2 others per token), in one pass: a photographed page is long.
        var end = 0
        var ascii = 0
        var other = 0
        for (i in trimmed.indices) {
            val c = trimmed[i]
            if (c.isWhitespace()) {
                end = i
                continue
            }
            if (c.code < 128) ascii++ else other++
            if ((ascii + 3) / 4 + (other + 1) / 2 > MAX_TOKENS) break
        }
        if (end == 0) end = trimmed.length.coerceAtMost(MAX_TOKENS * 2) // one huge "word": cut it anyway
        return ForModel(trimmed.substring(0, end).trimEnd(), cut = true)
    }

    /** [text] trimmed and cut on a word boundary to [tokens], counted as Gemma counts ([PromptTokens]). For the chat (decision 930). */
    fun cutTo(text: String, tokens: Int): ForModel {
        val trimmed = text.trim()
        if (PromptTokens.estimate(trimmed) <= tokens) return ForModel(trimmed, cut = false)
        val ends = trimmed.indices.filter { trimmed[it].isWhitespace() }
        // The estimate only grows with the text: search for the last end that fits.
        var low = -1
        var high = ends.size
        while (high - low > 1) {
            val mid = (low + high) / 2
            if (PromptTokens.estimate(trimmed.subSequence(0, ends[mid])) <= tokens) low = mid else high = mid
        }
        val end = if (low >= 0) ends[low] else tokens.coerceAtMost(trimmed.length) // one huge "word"
        return ForModel(trimmed.substring(0, end).trimEnd(), cut = true)
    }

    /**
     * What the notes may still use of [noteBudget] once the image's text is in the prompt: the two share
     * one budget, so a question with an image fits Gemma's 4,096-token context exactly as one without.
     */
    fun noteBudget(noteBudget: Int, imageText: String?): Int =
        if (imageText.isNullOrBlank()) noteBudget else noteBudget - Chunker.estimateTokens(imageText) - WRAPPER_TOKENS

    /**
     * The text the note search embeds (decision 433): the question, then the start of the image's text,
     * so "who is this?" with a visiting card finds notes about that person. Keywords still come from
     * the question alone: an image's many words would match half the notes.
     */
    fun searchText(question: String, imageText: String?): String =
        if (imageText.isNullOrBlank()) question else question.trim() + "\n" + imageText.trim().take(SEARCH_CHARS)
}
