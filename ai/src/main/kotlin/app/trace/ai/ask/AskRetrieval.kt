package app.trace.ai.ask

import app.trace.ai.ChunkHit
import app.trace.ai.Chunker
import app.trace.ai.Rrf
import app.trace.ai.VectorIndex
import java.text.Normalizer

/** A note as retrieval sees it. */
data class RetrievalNote(val id: Long, val text: String, val createdAt: Long, val kind: String)

/**
 * Picks the notes (and the pieces of them) that Gemma gets to read (decision 101):
 * hybrid retrieval as in ask.md §3, at most [MAX_SOURCES] notes and about
 * [TOKEN_BUDGET] tokens of note text, so the prompt is read in a few seconds.
 * Pure Kotlin: AskRetrievalTest.
 */
object AskRetrieval {

    const val MAX_SOURCES = 6
    const val TOKEN_BUDGET = 2000
    /** Vector hits per note shown to the model (its best pieces). */
    const val MAX_EXCERPTS_PER_NOTE = 2
    /** How many keyword-ranked notes take part in the fusion. */
    const val KEYWORD_DEPTH = 30

    /**
     * Words of the question worth looking for literally: lower-cased, NFC, without
     * punctuation and without common English / Hinglish / Hindi filler words
     * ("what", "kya", "hai", "का"). Questions are full sentences, so the notes
     * screen's rule (every word must appear) would find nothing; here a note
     * counts if it contains ANY of these words, ranked by how many.
     */
    fun keywords(question: String): List<String> =
        Normalizer.normalize(question, Normalizer.Form.NFC)
            .lowercase()
            .split(Regex("[^\\p{L}\\p{M}\\p{N}]+")) // letters, combining marks (Devanagari vowel signs), digits
            .filter { it.isNotEmpty() && it !in STOP_WORDS && (it.length >= 3 || it.any { c -> c.code >= 0x900 }) }
            .distinct()

    /** Notes containing any of [words], most distinct words first, then most hits, then newest. */
    fun keywordRanking(notes: List<RetrievalNote>, words: List<String>): List<Long> {
        if (words.isEmpty()) return emptyList()
        data class Scored(val id: Long, val distinct: Int, val hits: Int, val createdAt: Long)
        return notes.mapNotNull { note ->
            val text = Normalizer.normalize(note.text, Normalizer.Form.NFC)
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
     * [vectorHits]: chunk hits above the similarity floor, best first.
     * [keywordRanking]: from [keywordRanking].
     */
    fun select(
        notes: Map<Long, RetrievalNote>,
        vectorHits: List<ChunkHit>,
        keywordRanking: List<Long>,
        keywords: List<String>,
        formatDate: (Long) -> String,
        maxSources: Int = MAX_SOURCES,
        tokenBudget: Int = TOKEN_BUDGET,
    ): List<AskSource> {
        val fused = Rrf.fuse(listOf(keywordRanking.take(KEYWORD_DEPTH), VectorIndex.notesOf(vectorHits)))
        val sources = mutableListOf<AskSource>()
        var budget = tokenBudget
        for (f in fused) {
            if (sources.size >= maxSources || budget <= 0) break
            val note = notes[f.id] ?: continue
            val ranges = excerptRanges(note, vectorHits.filter { it.noteId == note.id }, keywords)
            if (ranges.isEmpty()) continue
            val (text, used) = excerptText(note.text, ranges, budget)
            if (text.isBlank()) continue
            budget -= Chunker.estimateTokens(text)
            sources += AskSource(sources.size + 1, note.id, formatDate(note.createdAt), note.kind, text, used)
        }
        return sources
    }

    /** Which parts of a note to show: its best vector chunks, or the chunk with the most keywords. */
    internal fun excerptRanges(note: RetrievalNote, hits: List<ChunkHit>, keywords: List<String>): List<IntRange> {
        val raw: List<IntRange> = if (hits.isNotEmpty()) {
            hits.sortedByDescending { it.score }.take(MAX_EXCERPTS_PER_NOTE).map { it.start until it.end }
        } else {
            val chunks = Chunker.chunk(note.text)
            val best = chunks.maxByOrNull { c -> keywords.sumOf { countOccurrences(c.textOf(note.text), it) } }
            listOfNotNull(best?.let { it.start until it.end })
        }
        // Merge overlapping or touching ranges (neighbouring chunks overlap by a sentence), in text order.
        val merged = mutableListOf<IntRange>()
        for (r in raw.filter { !it.isEmpty() && it.last < note.text.length }.sortedBy { it.first }) {
            val last = merged.lastOrNull()
            if (last != null && r.first <= last.last + 1) merged[merged.lastIndex] = last.first..maxOf(last.last, r.last)
            else merged += r
        }
        return merged
    }

    /** The excerpts joined with " … ", cut to fit [budget] tokens; returns the text and the ranges actually used. */
    private fun excerptText(noteText: String, ranges: List<IntRange>, budget: Int): Pair<String, List<IntRange>> {
        val parts = mutableListOf<String>()
        val used = mutableListOf<IntRange>()
        var left = budget
        for (r in ranges) {
            if (left <= 0) break
            var end = r.last + 1
            while (end > r.first && Chunker.estimateTokens(noteText, r.first, end) > left) {
                end = noteText.lastIndexOf(' ', end - 1).takeIf { it > r.first } ?: r.first
            }
            if (end <= r.first) break
            parts += noteText.substring(r.first, end).trim()
            used += r.first until end
            left -= Chunker.estimateTokens(noteText, r.first, end)
        }
        return parts.joinToString(" … ") to used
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
