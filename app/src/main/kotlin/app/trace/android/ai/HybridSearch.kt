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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.withTimeoutOrNull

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
    // and re-embedding the same query each time would waste ~50 ms. One value, because a search
    // that was cancelled may still be finishing on another thread (decision 893).
    @Volatile private var last: Pair<String, FloatArray>? = null

    /** The word matches alone, best first: what the list shows while the meaning model is still busy (decision 893). */
    fun wordsOnly(words: List<String>, keywordHits: List<Note>): NoteResults {
        val byId = keywordHits.associateBy { it.id }
        return NoteResults(keywordOrder(words, keywordHits).mapNotNull { byId[it] })
    }

    private fun keywordOrder(words: List<String>, keywordHits: List<Note>): List<Long> {
        val ranked = AskRetrieval.keywordRanking(
            keywordHits.map { RetrievalNote(it.id, it.searchableText, it.createdAt, "") },
            words.map { it.lowercase() },
        )
        // Keyword hits that keywordRanking couldn't score (it is a little stricter
        // about case than SQLite) keep their database order at the end.
        return ranked + keywordHits.map { it.id }.filter { it !in ranked }
    }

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
            val vector = last?.takeIf { it.first == query }?.second ?: embedder.embed(query, EmbedKind.QUERY).also { last = query to it }
            val hits = ai.index.search(
                vector,
                if (keep == null) SearchTuning.VECTOR_DEPTH else SearchTuning.VECTOR_DEPTH * FILTERED_DEPTH,
                SearchTuning.SIMILARITY_FLOOR,
                SearchTuning.RELATIVE_WINDOW,
                shortChunk = SearchTuning.SHORT_CHUNK_BAR,
            )
            val vectorNotes = VectorIndex.notesOf(hits)
            val keywordIds = keywordOrder(words, keywordHits)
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

/**
 * One search in two steps (decision 893). The first search after a pause waits about 1.8 s for the meaning model;
 * the word matches don't need it. Pure Kotlin: SearchStepsTest.
 */
object SearchSteps {
    /** With the model loaded, meaning takes about 50 ms: then the list comes once, in its best order. */
    const val PATIENCE_MS = 200L

    /**
     * For each list of word matches in [hits] (the notes changed, or it's the first): the complete results from [full].
     * If the first ones take longer than [patienceMs], [wordsOnly] is shown meanwhile, and from then on those notes keep
     * their order: "Related" comes in below them, and nothing moves under your finger.
     *
     * [full] runs in [scope], not inside this flow: a newer search doesn't wait for the model to finish with this one.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun results(
        hits: Flow<List<Note>>,
        scope: CoroutineScope,
        wordsOnly: (List<Note>) -> NoteResults,
        full: suspend (List<Note>) -> NoteResults,
        patienceMs: Long = PATIENCE_MS,
    ): Flow<NoteResults> = flow {
        var first = true
        var shown: List<Long>? = null
        emitAll(
            hits.transformLatest { list ->
                val complete = scope.async { full(list) }
                try {
                    if (first && withTimeoutOrNull(patienceMs) { complete.join() } == null) {
                        val early = wordsOnly(list)
                        shown = early.notes.map { it.id }
                        first = false
                        emit(early)
                    }
                    first = false
                    emit(keepOrder(complete.await(), shown))
                } finally {
                    complete.cancel()
                }
            },
        )
    }

    /** [results] with the word matches in the order they were [shown] in; new ones after them, then "Related". */
    internal fun keepOrder(results: NoteResults, shown: List<Long>?): NoteResults {
        if (shown == null) return results
        val place = shown.withIndex().associate { (i, id) -> id to i }
        // sortedBy is stable: notes that weren't shown yet keep their order among themselves.
        return results.copy(notes = results.exact.sortedBy { place[it.id] ?: Int.MAX_VALUE } + results.related)
    }
}

/** How many more meaning hits to fetch when a filter is on (decision 461). */
private const val FILTERED_DEPTH = 4
