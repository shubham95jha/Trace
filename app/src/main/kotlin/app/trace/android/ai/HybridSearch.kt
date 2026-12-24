package app.trace.android.ai

import android.util.Log
import app.trace.ai.EmbedKind
import app.trace.ai.Rrf
import app.trace.ai.SearchTiers
import app.trace.ai.SearchTuning
import app.trace.ai.VectorIndex
import app.trace.ai.ask.AskRetrieval
import app.trace.ai.ask.RetrievalNote
import app.trace.android.data.Note
import app.trace.android.data.searchableText
import app.trace.android.errors.ErrorLog
import kotlinx.coroutines.CancellationException

/**
 * What the notes list shows: [notes] in order, of which the ones in
 * [relatedIds] were found only by meaning and go under a "Related" heading
 * after all the exact matches (decision 135). A plain keyword search has none.
 */
data class NoteResults(
    val notes: List<Note>,
    val relatedIds: Set<Long> = emptySet(),
    // The search words these results were found with (empty = every note). The notes list compares them
    // to tell a new search (jump to the top, #105) from the same search updating (stay put, decision 235).
    val words: List<String> = emptyList(),
    // For each of [relatedIds], the piece of its text that is closest in meaning: the note opens there (decision 851).
    val pieces: Map<Long, String> = emptyMap(),
) {
    /** The exact matches (or every note when not searching). */
    val exact: List<Note> get() = if (relatedIds.isEmpty()) notes else notes.filter { it.id !in relatedIds }
    val related: List<Note> get() = if (relatedIds.isEmpty()) emptyList() else notes.filter { it.id in relatedIds }
}

/**
 * The notes screen's search when the embedding model is imported (decision 52/104):
 * keyword matches and notes similar in meaning, merged by Reciprocal Rank Fusion.
 *
 * - Every keyword match stays in the results (they contain all your words, so
 *   hiding one would be a surprise) and comes first; RRF only decides their order.
 * - Up to [SearchTuning.VECTOR_DEPTH] notes found only by meaning follow, as
 *   "Related" (decision 135). Very short notes need a higher similarity to get
 *   in (decision 136).
 * - Without the model, or if it fails, the keyword results come back unchanged.
 */
class HybridSearch(private val ai: AiServices) {

    // The last query's vector: the notes list re-emits after every database change,
    // and re-embedding the same query each time would waste ~50 ms.
    private var lastQuery: String? = null
    private var lastVector: FloatArray? = null

    /**
     * [keep]: the search filters (decision 461), or null. [keywordHits] have passed them already; the
     * meaning hits are checked here, before RRF, so "Related" only holds notes that pass too. With a filter
     * the index is asked for 4× as many hits first, so filtering doesn't leave "Related" nearly empty.
     */
    suspend fun search(query: String, words: List<String>, keywordHits: List<Note>, keep: ((Note) -> Boolean)? = null): NoteResults {
        val keywordOnly = NoteResults(keywordHits)
        val embedder = ai.embedder.value ?: return keywordOnly
        if (query.isBlank()) return keywordOnly
        val all = ai.allNotes.value ?: return keywordOnly
        return try {
            val vector = if (query == lastQuery) lastVector!! else embedder.embed(query, EmbedKind.QUERY).also {
                lastQuery = query
                lastVector = it
            }
            val hits = ai.index.search(
                vector,
                if (keep == null) SearchTuning.VECTOR_DEPTH else SearchTuning.VECTOR_DEPTH * FILTERED_DEPTH,
                SearchTuning.SIMILARITY_FLOOR,
                SearchTuning.RELATIVE_WINDOW,
                shortChunk = SearchTuning.SHORT_CHUNK_BAR,
            )
            val vectorNotes = VectorIndex.notesOf(hits)
            val keywordRanked = AskRetrieval.keywordRanking(
                keywordHits.map { RetrievalNote(it.id, it.searchableText, it.createdAt, "") },
                words.map { it.lowercase() },
            )
            // Keyword hits that keywordRanking couldn't score (it is a little stricter
            // about case than SQLite) keep their database order at the end.
            val keywordIds = keywordRanked + keywordHits.map { it.id }.filter { it !in keywordRanked }
            // The keyword hits come straight from the database, so they win over a
            // possibly older copy in allNotes (and a just-saved note is never lost).
            val byId = all.associateBy { it.id } + keywordHits.associateBy { it.id }
            val meaning = if (keep == null) vectorNotes else vectorNotes.filter { id -> byId[id]?.let(keep) == true }.take(SearchTuning.VECTOR_DEPTH)
            val tiers = SearchTiers.split(Rrf.fuse(listOf(keywordIds, meaning)).map { it.id }, keywordIds)
            val related = tiers.related.mapNotNull { byId[it] }
            val pieces = related.associate { note ->
                val best = hits.first { it.noteId == note.id } // hits are best first
                val text = note.searchableText // edited since it was indexed: the piece may be a little off, or gone
                note.id to text.substring(best.start.coerceIn(0, text.length), best.end.coerceIn(best.start.coerceIn(0, text.length), text.length))
            }
            NoteResults(tiers.exact.mapNotNull { byId[it] } + related, related.map { it.id }.toSet(), pieces = pieces)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.e("TraceAi", "Semantic search failed; keyword results only", t)
            ErrorLog.caught(ErrorLog.Feature.SEARCH, t)
            keywordOnly
        }
    }
}

/** How many more meaning hits to fetch when a filter is on (decision 461). */
private const val FILTERED_DEPTH = 4
