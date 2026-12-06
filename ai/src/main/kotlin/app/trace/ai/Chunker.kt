package app.trace.ai

/**
 * One piece of a note: characters [start, end) of the note's text.
 * The chunk's text is never stored separately: it is always
 * `note.text.substring(start, end)`, so it can't drift from the note.
 */
data class TextChunk(val ordinal: Int, val start: Int, val end: Int) {
    fun textOf(noteText: String): String = noteText.substring(start, end)
}

/**
 * Splits a note into pieces of at most ~[DEFAULT_MAX_TOKENS] tokens for the
 * embedding model (decision 51, adjusted in decision 103):
 *
 * - Most notes are short: one note = one chunk.
 * - Longer ones are cut at line breaks and sentence ends (`.` `?` `!` `।` `॥`),
 *   and the sentences are packed into chunks up to the limit.
 * - Each new chunk repeats the last sentence of the previous one (overlap), so
 *   an idea that spans the cut is still found as a whole.
 * - A single "sentence" longer than the limit (a transcript without full stops)
 *   is cut between words.
 *
 * Pure Kotlin with no Android types: tested on the PC (ChunkerTest).
 */
object Chunker {

    const val DEFAULT_MAX_TOKENS = 200

    /**
     * A rough token count. EmbeddingGemma's tokenizer needs about one token per
     * 4 Latin characters (English, Roman Hinglish), but Devanagari splits into
     * far more tokens per character, so non-ASCII text counts one token per 2
     * characters. Exactness doesn't matter: the model accepts up to 8,192
     * tokens; the limit only keeps chunks focused and fast to embed.
     */
    fun estimateTokens(text: CharSequence, start: Int = 0, end: Int = text.length): Int {
        var ascii = 0
        var other = 0
        for (i in start until end) {
            val c = text[i]
            if (c.isWhitespace()) continue
            if (c.code < 128) ascii++ else other++
        }
        val tokens = (ascii + 3) / 4 + (other + 1) / 2
        return if (ascii + other > 0) maxOf(tokens, 1) else 0
    }

    fun chunk(text: String, maxTokens: Int = DEFAULT_MAX_TOKENS): List<TextChunk> {
        val spans = sentences(text).flatMap { splitLong(text, it, maxTokens) }
        if (spans.isEmpty()) return emptyList()
        if (estimateTokens(text, spans.first().first, spans.last().last) <= maxTokens) {
            return listOf(TextChunk(0, spans.first().first, spans.last().last))
        }

        val chunks = mutableListOf<TextChunk>()
        var first = 0 // index of the first span in the current chunk
        var last = 0 // index of the last span in the current chunk
        while (true) {
            // Grow the chunk while the next sentence still fits.
            while (last + 1 < spans.size && estimateTokens(text, spans[first].first, spans[last + 1].last) <= maxTokens) {
                last++
            }
            chunks += TextChunk(chunks.size, spans[first].first, spans[last].last)
            if (last + 1 >= spans.size) break
            // Next chunk: start with the previous chunk's last sentence (overlap), if
            // that chunk had more than one sentence and the overlap leaves room for
            // the next sentence; otherwise start fresh with the next sentence.
            val overlapFits = last > first && estimateTokens(text, spans[last].first, spans[last + 1].last) <= maxTokens
            first = if (overlapFits) last else last + 1
            last = first
        }
        return chunks
    }

    /**
     * Sentence spans as `start..end` pairs (`Pair.first` = start, `.last` = end,
     * exclusive), trimmed of surrounding whitespace, empty ones dropped. A
     * sentence ends after `.` `?` `!` `।` `॥` followed by whitespace, or at a line break.
     */
    internal fun sentences(text: String): List<Span> {
        val spans = mutableListOf<Span>()
        var start = 0
        var i = 0
        fun close(endExclusive: Int) {
            var s = start
            var e = endExclusive
            while (s < e && text[s].isWhitespace()) s++
            while (e > s && text[e - 1].isWhitespace()) e--
            if (e > s) spans += Span(s, e)
        }
        while (i < text.length) {
            val c = text[i]
            if (c == '\n') {
                close(i)
                start = i + 1
            } else if (c in SENTENCE_ENDS && (i + 1 == text.length || text[i + 1].isWhitespace())) {
                close(i + 1)
                start = i + 1
            }
            i++
        }
        close(text.length)
        return spans
    }

    /** A sentence longer than [maxTokens], cut at spaces into pieces that fit. */
    private fun splitLong(text: String, span: Span, maxTokens: Int): List<Span> {
        if (estimateTokens(text, span.first, span.last) <= maxTokens) return listOf(span)
        val pieces = mutableListOf<Span>()
        var pieceStart = span.first
        var lastSpace = -1
        var i = span.first
        while (i < span.last) {
            if (text[i].isWhitespace()) lastSpace = i
            if (estimateTokens(text, pieceStart, i + 1) > maxTokens) {
                // Cut at the last space inside this piece, or right here if there is none (one huge "word").
                val cut = if (lastSpace > pieceStart) lastSpace else i
                pieces += Span(pieceStart, cut)
                pieceStart = cut
                while (pieceStart < span.last && text[pieceStart].isWhitespace()) pieceStart++
                lastSpace = -1
                i = pieceStart
                continue
            }
            i++
        }
        if (pieceStart < span.last) pieces += Span(pieceStart, span.last)
        return pieces.filter { it.last > it.first }
    }

    private val SENTENCE_ENDS = setOf('.', '?', '!', '।', '॥')

    /** `first` = start index, `last` = end index (exclusive). */
    internal data class Span(val first: Int, val last: Int)
}
