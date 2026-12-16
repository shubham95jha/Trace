package app.trace.ai.ask

import app.trace.ai.ChunkHit
import app.trace.ai.Chunker
import app.trace.ai.Rrf
import app.trace.ai.VectorIndex
import java.text.Normalizer
import kotlin.math.ln

/**
 * A note as retrieval sees it. [text] is the note itself; [summary] is a conversation's English
 * summary (DB v6, decision 110), or null.
 */
data class RetrievalNote(
    val id: Long,
    val text: String,
    val createdAt: Long,
    val kind: String,
    val summary: String? = null,
) {
    /**
     * What search vectors were made from: the text, then the summary (the app's Note.searchableText;
     * the two must stay the same). A vector chunk that starts at or after text.length lies in the summary.
     */
    val searchable: String get() = if (summary.isNullOrBlank()) text else "$text\n\nSummary: $summary"
}

/**
 * Picks the notes (and the pieces of them) that Gemma gets to read (decisions 101, 143):
 * hybrid retrieval as in ask.md §3, at most [MAX_SOURCES] notes and about
 * `tokenBudget` tokens of note text. Pure Kotlin: AskRetrievalTest.
 *
 * How the budget is filled, in three rounds:
 * 1. Breadth: every chosen note gets its best piece (the chunk closest to the question).
 * 2. Overview: the top [SUMMARY_NOTES] notes that have a summary get it (cut to [SUMMARY_MAX_TOKENS]).
 *    For a 40-minute conversation this is the only way Gemma sees the whole of it.
 * 3. Depth: the rest of the budget goes to more pieces of the same notes, best note first, each
 *    piece close to the question (within [EXTRA_WINDOW] of the note's best) or containing a keyword.
 *    Before decision 143 a note gave at most 2 pieces (~400 words of a 10,000-word conversation).
 */
object AskRetrieval {

    const val MAX_SOURCES = 6
    const val TOKEN_BUDGET = AnswerStyle.SHORT_NOTE_BUDGET
    /** How many keyword-ranked notes take part in the fusion. */
    const val KEYWORD_DEPTH = 30
    /** A summary may take at most this many tokens of the budget (a summary is ≤ 3,000 characters ≈ 750). */
    const val SUMMARY_MAX_TOKENS = 500
    /** How many of the top notes get their summary in round 2. */
    const val SUMMARY_NOTES = 2
    /** Round 3 takes a piece if its similarity is within this of the note's best piece (or it has a keyword). */
    const val EXTRA_WINDOW = 0.10f
    /** A round-1 piece is cut to fit the budget, but not to less than this. */
    private const val MIN_PIECE_TOKENS = 30

    /**
     * Labels for a conversation's summary and its transcript parts in the prompt. Not "Summary:":
     * Gemma copied that word to the start of its answers (phone QA on main 19b2b4f).
     */
    const val OVERVIEW = "Overview written by the app:"
    const val TRANSCRIPT = "Transcript parts:"

    /**
     * Words of the question worth looking for literally: lower-cased, NFC, without
     * punctuation and without common English / Hinglish / Hindi filler words
     * ("what", "kya", "hai", "का"). Questions are full sentences, so the notes
     * screen's rule (every word must appear) would find nothing; here a note
     * counts if it contains ANY of these words, ranked by how many.
     *
     * [romanize] (decision 524): the app's Romanizer. A Devanagari word then also comes in a-z letters
     * ("मम्मी" and "mammi"), because transcripts and typed notes are in Roman letters and the Devanagari
     * word alone never matched them.
     */
    fun keywords(question: String, romanize: ((String) -> String)? = null): List<String> =
        keywordGroups(question, romanize).flatten().distinct()

    /** [keywords] one group per word of the question: the word, and its a-z form if it is in Devanagari. */
    fun keywordGroups(question: String, romanize: ((String) -> String)? = null): List<List<String>> =
        Normalizer.normalize(question, Normalizer.Form.NFC)
            .lowercase()
            .split(Regex("[^\\p{L}\\p{M}\\p{N}]+")) // letters, combining marks (Devanagari vowel signs), digits
            .filter { it.isNotEmpty() && it !in STOP_WORDS && (it.length >= 3 || it.any { c -> c.code >= 0x900 }) }
            .distinct()
            .map { w ->
                val roman = if (romanize != null && w.any { c -> c in 'ऀ'..'ॿ' }) {
                    Normalizer.normalize(romanize(w), Normalizer.Form.NFC).lowercase().trim()
                } else null
                if (roman != null && roman != w && roman.length >= 3 && roman !in STOP_WORDS && roman.none { it in 'ऀ'..'ॿ' }) listOf(w, roman) else listOf(w)
            }

    /** Notes containing any of [words] (in text or summary), most distinct words first, then most hits, then newest. */
    fun keywordRanking(notes: List<RetrievalNote>, words: List<String>): List<Long> {
        if (words.isEmpty()) return emptyList()
        data class Scored(val id: Long, val distinct: Int, val hits: Int, val createdAt: Long)
        return notes.mapNotNull { note ->
            val text = Normalizer.normalize(note.searchable, Normalizer.Form.NFC)
            var distinct = 0
            var hits = 0
            for (w in words) {
                val n = countOccurrences(text, w)
                if (n > 0) distinct++
                hits += n
            }
            if (distinct == 0) null else Scored(note.id, distinct, hits, note.createdAt)
        }
            .sortedWith(compareByDescending<Scored> { it.distinct }.thenByDescending { it.hits }.thenByDescending { it.createdAt })
            .map { it.id }
    }

    /**
     * Builds the numbered sources. Empty result = nothing relevant: the app then
     * answers "I couldn't find anything about that" without running the model (the gate).
     *
     * [vectorHits]: chunk hits above the similarity floor, best first (they choose the notes).
     * [keywordRanking]: from [keywordRanking].
     * [chunkScores]: every chunk of one note scored against the question (VectorIndex.chunksOf +
     *   a dot product), so a long note's pieces beyond the top 30 global hits can be picked too.
     *   Empty when the embedding model is missing; then [vectorHits] or keywords choose the pieces.
     */
    fun select(
        notes: Map<Long, RetrievalNote>,
        vectorHits: List<ChunkHit>,
        keywordRanking: List<Long>,
        keywords: List<String>,
        formatDate: (Long) -> String,
        maxSources: Int = MAX_SOURCES,
        tokenBudget: Int = TOKEN_BUDGET,
        chunkScores: (Long) -> List<ChunkHit> = { emptyList() },
        rarityBonus: Float = 0f,
        maxWindows: Int = 0,
        windowsFirst: Boolean = false,
        windowsInConversations: Boolean = true,
    ): List<AskSource> {
        val fused = Rrf.fuse(listOf(keywordRanking.take(KEYWORD_DEPTH), VectorIndex.notesOf(vectorHits)))
        val weights = if (rarityBonus > 0f || maxWindows > 0) keywordWeights(notes.values, keywords) else null
        val picks = mutableListOf<Pick>()
        var left = tokenBudget

        // Round 1: breadth.
        for (f in fused) {
            if (picks.size >= maxSources || left < MIN_PIECE_TOKENS) break
            val note = notes[f.id] ?: continue
            val scored = chunkScores(note.id).ifEmpty { vectorHits.filter { it.noteId == note.id } }
            val pieces = pieces(note, scored, keywords, weights.takeIf { rarityBonus > 0f }, rarityBonus)
            val pick = Pick(note, pieces)
            val best = pieces.firstOrNull()
            if (best != null) {
                val end = cutToFit(note.text, best.range.first, best.range.last + 1, left)
                if (end <= best.range.first) continue
                pick.ranges += best.range.first until end
                pick.taken += best
            } else if (!note.summary.isNullOrBlank() && summaryMatches(note, scored, keywords)) {
                // Only the summary matched (e.g. an English question about a Hindi conversation).
                pick.summary = cutSummary(note.summary, minOf(SUMMARY_MAX_TOKENS, left)) ?: continue
            } else {
                continue
            }
            left -= pick.cost()
            picks += pick
        }

        // Round 2a: small windows around the question's rarer words, in every chosen note.
        fun addWindows() {
            if (maxWindows <= 0 || weights == null) return
            val all = picks.filter { windowsInConversations || !it.note.kind.equals("conversation", ignoreCase = true) }
                .flatMap { pick -> windows(pick.note.text, keywords, weights).map { pick to it } }
                .sortedByDescending { it.second.weight }
            var added = 0
            for ((pick, win) in all) {
                if (added >= maxWindows || left < MIN_PIECE_TOKENS) break
                if (pick.ranges.any { it.first <= win.range.first && win.range.last <= it.last }) continue
                val before = pick.cost()
                pick.ranges += win.range
                val cost = pick.cost() - before
                if (cost > left) pick.ranges.removeAt(pick.ranges.lastIndex) else { left -= cost; added++ }
            }
        }
        if (windowsFirst) addWindows()

        // Round 2: overview.
        for (pick in picks.filter { !it.note.summary.isNullOrBlank() }.take(SUMMARY_NOTES)) {
            if (pick.summary != null || left < MIN_PIECE_TOKENS) continue
            val before = pick.cost()
            pick.summary = cutSummary(pick.note.summary!!, minOf(SUMMARY_MAX_TOKENS, left)) ?: continue
            left -= pick.cost() - before
        }

        if (!windowsFirst) addWindows()

        // Round 3: depth, best note first.
        for (pick in picks) {
            val bestScore = pick.pieces.firstOrNull()?.score ?: continue
            for (piece in pick.pieces) {
                if (left <= 0) break
                if (piece in pick.taken) continue
                if (piece.score < bestScore - EXTRA_WINDOW && piece.keywordHits == 0) continue
                val before = pick.cost()
                pick.ranges += piece.range
                val added = pick.cost() - before
                if (added > left) {
                    pick.ranges.removeAt(pick.ranges.lastIndex) // doesn't fit; a shorter piece might
                } else {
                    pick.taken += piece
                    left -= added
                }
            }
        }

        return picks.mapIndexed { i, p ->
            val ranges = mergeRanges(p.ranges, p.note.text.length)
            AskSource(i + 1, p.note.id, formatDate(p.note.createdAt), p.note.kind, MoneyLines.forModel(p.text(ranges), p.note.text, p.note.kind), ranges)
        }
    }

    /**
     * How much of one note "Ask this note" may show Gemma: as much as a detailed question gets in
     * "Ask your notes" (decision 236). With only one note there are no other notes adding noise, so
     * short questions get it too: system ~250 + 2,400×1.25 + question ~60 + answer 350 = 3,660 ≤ 4,096.
     */
    const val NOTE_ONLY_BUDGET = AnswerStyle.DETAILED_NOTE_BUDGET

    /**
     * "Ask this note" (decision 236): what Gemma reads of ONE note. There is no gate and there are no
     * other notes: you chose the note, so it is always given, and Gemma itself says when the answer
     * isn't in it. Null only for a note with no text and no summary.
     *
     * - The whole note, with its summary, if both fit [tokenBudget]; the whole text and as much of the
     *   summary as fits, if the text alone fits.
     * - A longer note (a 40-minute conversation): its summary (cut to [SUMMARY_MAX_TOKENS]), then its
     *   pieces best first until the budget is full. "Best" is the similarity to the question when
     *   [scored] has the note's chunk scores; without the search model, the pieces with the question's
     *   keywords come first, then the rest from the start. Shown in text order.
     */
    fun selectInNote(
        note: RetrievalNote,
        scored: List<ChunkHit>,
        keywords: List<String>,
        formatDate: (Long) -> String,
        tokenBudget: Int = NOTE_ONLY_BUDGET,
    ): AskSource? {
        val summary = note.summary?.trim()?.replace('\n', ' ')?.takeIf { it.isNotEmpty() }
        if (note.text.isBlank() && summary == null) return null
        val pick = Pick(note, emptyList())
        fun source(): AskSource {
            val ranges = mergeRanges(pick.ranges, note.text.length)
            return AskSource(1, note.id, formatDate(note.createdAt), note.kind, MoneyLines.forModel(pick.text(ranges), note.text, note.kind), ranges)
        }

        // The whole note, if it fits.
        if (note.text.isNotBlank()) pick.ranges += note.text.indices
        pick.summary = summary
        if (pick.cost() <= tokenBudget) return source()
        pick.summary = null
        val textCost = pick.cost()
        if (textCost <= tokenBudget) {
            pick.summary = summary?.let { cutSummary(it, tokenBudget - textCost - OVERHEAD_TOKENS) }
            return source()
        }

        // A long note: the summary, then the best pieces.
        pick.ranges.clear()
        if (summary != null) pick.summary = cutSummary(summary, minOf(SUMMARY_MAX_TOKENS, tokenBudget))
        val ranked = pieces(note, scored, keywords).map { it.range }
        val rest = Chunker.chunk(note.text).map { it.start until it.end }.filter { it !in ranked }
        for (range in ranked + rest) {
            pick.ranges += range
            // Too big: drop it again; a shorter piece further down may still fit.
            if (pick.cost() > tokenBudget) pick.ranges.removeAt(pick.ranges.lastIndex)
        }
        return source()
    }

    /** The labels around a summary ("Overview written by the app: … — Transcript parts: …"). */
    private const val OVERHEAD_TOKENS = 12

    /** A candidate piece of a note's text, with its similarity to the question and its keyword count. */
    internal data class Piece(val range: IntRange, val score: Float, val keywordHits: Int, val rank: Float = score)

    /**
     * How much each question word tells apart the notes: ln(notes / notes with the word), scaled so the rarest word
     * that occurs at all is 1. A word in no note gets 0. "photographer" (in 2 notes) then counts far more than
     * "baje" (in 40) when a long note's pieces are ranked.
     */
    fun keywordWeights(notes: Collection<RetrievalNote>, words: List<String>): Map<String, Float> {
        if (words.isEmpty() || notes.isEmpty()) return emptyMap()
        val texts = notes.map { Normalizer.normalize(it.searchable, Normalizer.Form.NFC) }
        val idf = words.distinct().associateWith { w ->
            val df = texts.count { countOccurrences(it, w) > 0 }
            if (df == 0) 0.0 else ln(texts.size.toDouble() / df)
        }
        val max = idf.values.maxOrNull()?.takeIf { it > 0 } ?: return words.associateWith { 0f }
        return idf.mapValues { (it.value / max).toFloat() }
    }

    private class Pick(val note: RetrievalNote, val pieces: List<Piece>) {
        val ranges = mutableListOf<IntRange>()
        val taken = mutableSetOf<Piece>()
        var summary: String? = null

        fun text(merged: List<IntRange> = mergeRanges(ranges, note.text.length)): String {
            val excerpts = merged.joinToString(" … ") { note.text.substring(it.first, it.last + 1).trim() }
            return when {
                summary == null -> excerpts
                excerpts.isEmpty() -> "$OVERVIEW $summary"
                else -> "$OVERVIEW $summary — $TRANSCRIPT $excerpts"
            }
        }

        /** Estimated tokens of what this note shows the model (overlapping pieces counted once). */
        fun cost(): Int = Chunker.estimateTokens(text())
    }

    /**
     * The pieces of a note's own text, best first. With vectors: every scored chunk inside the text
     * (chunks in the summary part are dropped; the summary is shown whole instead), by similarity plus
     * a small bonus for keywords. Without: the chunks that contain a keyword, most keywords first.
     */
    internal fun pieces(
        note: RetrievalNote, scored: List<ChunkHit>, keywords: List<String>,
        weights: Map<String, Float>? = null, rarityBonus: Float = 0f,
    ): List<Piece> {
        val textLength = note.text.length
        fun present(range: IntRange): List<String> {
            val piece = note.text.substring(range.first, range.last + 1)
            return keywords.filter { w -> countOccurrences(piece, w) > 0 }
        }
        return if (scored.isNotEmpty()) {
            scored.filter { it.start < textLength && it.end > it.start }
                .map {
                    val r = it.start until minOf(it.end, textLength)
                    val words = present(r)
                    val bonus = if (weights != null) rarityBonus * words.sumOf { w -> (weights[w] ?: 0f).toDouble() }.toFloat()
                    else KEYWORD_BONUS * minOf(words.size, 3)
                    Piece(r, it.score, words.size, it.score + bonus)
                }
                .sortedByDescending { it.rank }
        } else {
            Chunker.chunk(note.text).map { val r = it.start until it.end; Piece(r, 0f, present(r).size) }
                .filter { it.keywordHits > 0 }
                .sortedByDescending { it.keywordHits }
        }
    }

    private const val KEYWORD_BONUS = 0.02f

    /** A window of text around question words, and the rarity weight of the distinct words in it. */
    internal data class Window(val range: IntRange, val weight: Float)

    /** At most this many characters per window: the hit's line, with the lines before and after if they fit. */
    private const val WINDOW_CHARS = 600

    /** A window needs words worth at least this much (the rarest question word is 1), so "baje" alone isn't enough. */
    private const val MIN_WINDOW_WEIGHT = 0.5f

    internal fun windows(text: String, keywords: List<String>, weights: Map<String, Float>): List<Window> {
        val words = keywords.distinct().filter { (weights[it] ?: 0f) > 0f }
        val starts = words.flatMap { w ->
            generateSequence(text.indexOf(w, ignoreCase = true).takeIf { it >= 0 }) { at ->
                text.indexOf(w, at + w.length, ignoreCase = true).takeIf { it >= 0 }
            }.toList()
        }
        return starts.map { lineWindow(text, it) }.distinct().map { r ->
            val piece = text.substring(r.first, r.last + 1)
            Window(r, words.filter { countOccurrences(piece, it) > 0 }.sumOf { (weights[it] ?: 0f).toDouble() }.toFloat())
        }.filter { it.weight >= MIN_WINDOW_WEIGHT }
    }

    private fun lineWindow(text: String, at: Int): IntRange {
        fun lineStart(i: Int) = text.lastIndexOf('\n', i - 1).let { if (it < 0) 0 else it + 1 }
        fun lineEnd(i: Int) = text.indexOf('\n', i).let { if (it < 0) text.length else it }
        var start = lineStart(at)
        var end = lineEnd(at)
        if (end - start > WINDOW_CHARS) {
            start = maxOf(start, at - WINDOW_CHARS * 2 / 5).let { s -> text.indexOf(' ', s).takeIf { it in s until at }?.plus(1) ?: s }
            end = minOf(end, at + WINDOW_CHARS * 3 / 5).let { e -> text.lastIndexOf(' ', e).takeIf { it > at } ?: e }
            return start until end
        }
        if (start > 0) lineStart(start - 1).let { if (end - it <= WINDOW_CHARS) start = it }
        if (end < text.length) lineEnd(end + 1).let { if (it - start <= WINDOW_CHARS) end = it }
        return start until end
    }

    private fun summaryMatches(note: RetrievalNote, scored: List<ChunkHit>, keywords: List<String>): Boolean =
        scored.any { it.end > note.text.length } || keywords.any { countOccurrences(note.summary.orEmpty(), it) > 0 }

    /** Merges overlapping or touching ranges (neighbouring chunks overlap by a sentence), in text order. */
    internal fun mergeRanges(ranges: List<IntRange>, textLength: Int): List<IntRange> {
        val merged = mutableListOf<IntRange>()
        for (r in ranges.filter { !it.isEmpty() && it.last < textLength }.sortedBy { it.first }) {
            val last = merged.lastOrNull()
            if (last != null && r.first <= last.last + 1) merged[merged.lastIndex] = last.first..maxOf(last.last, r.last)
            else merged += r
        }
        return merged
    }

    /** The largest end ≤ [end] (at a word boundary) so that text[start, end) fits [budget] tokens; ≤ start if nothing useful fits. */
    private fun cutToFit(text: String, start: Int, end: Int, budget: Int): Int {
        var e = end
        while (e > start && Chunker.estimateTokens(text, start, e) > budget) {
            e = text.lastIndexOf(' ', e - 1).takeIf { it > start } ?: start
        }
        return if (e > start && Chunker.estimateTokens(text, start, e) >= minOf(MIN_PIECE_TOKENS, Chunker.estimateTokens(text, start, end))) e else start
    }

    private fun cutSummary(summary: String, budget: Int): String? {
        val s = summary.trim().replace('\n', ' ')
        val end = cutToFit(s, 0, s.length, budget)
        return if (end <= 0) null else s.substring(0, end).trim() + if (end < s.length) " …" else ""
    }

    private fun countOccurrences(text: String, word: String): Int {
        var count = 0
        var from = 0
        while (true) {
            val at = text.indexOf(word, from, ignoreCase = true)
            if (at < 0) return count
            count++
            from = at + word.length
        }
    }

    /** Filler words that would match almost every note. Kept short on purpose. */
    private val STOP_WORDS = setOf(
        // English
        "the", "and", "for", "are", "was", "were", "what", "when", "where", "which", "who", "whom", "why", "how",
        "did", "does", "about", "with", "that", "this", "these", "those", "from", "have", "has", "had", "my", "mine",
        "you", "your", "can", "could", "should", "would", "will", "tell", "say", "said", "any", "all", "there", "their",
        "into", "than", "then", "them", "they", "her", "his", "him", "she", "our", "out", "not", "but", "its",
        "notes", "note", "please", "know", "give", "list",
        // Hinglish (Roman Hindi)
        "kya", "kab", "kaun", "kahan", "kaise", "kyun", "kyon", "hai", "hain", "tha", "thi", "the", "mein", "main",
        "mujhe", "maine", "mera", "meri", "mere", "aur", "bhi", "nahi", "nahin", "baare", "bare", "liye", "wala",
        "wali", "kuch", "koi", "kis", "kisne", "bola", "boli", "kaha", "tak", "par", "pe", "se", "ko", "ka", "ki", "ke",
        "bataao", "batao", "bata", "raha", "rahi", "rahe",
        // Hindi (Devanagari)
        "क्या", "कब", "कौन", "कहाँ", "कहां", "कैसे", "क्यों", "है", "हैं", "था", "थी", "थे", "में", "मैं", "मुझे",
        "मेरा", "मेरी", "मेरे", "और", "भी", "नहीं", "बारे", "लिए", "का", "की", "के", "को", "से", "पर", "तक", "ने",
    )
}
