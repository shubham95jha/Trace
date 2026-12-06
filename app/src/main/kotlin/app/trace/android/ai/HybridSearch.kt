package app.trace.android.ai

import android.util.Log
import app.trace.ai.EmbedKind
import app.trace.ai.Rrf
import app.trace.ai.SearchTuning
import app.trace.ai.VectorIndex
import app.trace.ai.ask.AskRetrieval
import app.trace.ai.ask.RetrievalNote
import app.trace.android.data.Note
import app.trace.android.data.searchableText
import kotlinx.coroutines.CancellationException

/**
 * The notes screen's search when the embedding model is imported (decision 52/104):
 * keyword matches and notes similar in meaning, merged by Reciprocal Rank Fusion.
 *
 * - Every keyword match stays in the results (they contain all your words, so
 *   hiding one would be a surprise); RRF only decides the order and adds up to
 *   [SearchTuning.VECTOR_DEPTH] notes found by meaning.
 * - Without the model, or if it fails, the keyword results come back unchanged.
 */
class HybridSearch(private val ai: AiServices) {

    // The last query's vector: the notes list re-emits after every database change,
    // and re-embedding the same query each time would waste ~50 ms.
    private var lastQuery: String? = null
    private var lastVector: FloatArray? = null

    suspend fun search(query: String, words: List<String>, keywordHits: List<Note>): List<Note> {
        val embedder = ai.embedder.value ?: return keywordHits
        if (query.isBlank()) return keywordHits
        val all = ai.allNotes.value ?: return keywordHits
        return try {
            val vector = if (query == lastQuery) lastVector!! else embedder.embed(query, EmbedKind.QUERY).also {
                lastQuery = query
                lastVector = it
            }
            val vectorNotes = VectorIndex.notesOf(ai.index.search(vector, SearchTuning.VECTOR_DEPTH, SearchTuning.SIMILARITY_FLOOR, SearchTuning.RELATIVE_WINDOW))
            val keywordRanked = AskRetrieval.keywordRanking(
                keywordHits.map { RetrievalNote(it.id, it.searchableText, it.createdAt, "") },
                words.map { it.lowercase() },
            )
            // Keyword hits that keywordRanking couldn't score (it is a little stricter
            // about case than SQLite) keep their database order at the end.
            val keywordIds = keywordRanked + keywordHits.map { it.id }.filter { it !in keywordRanked }
            val byId = all.associateBy { it.id }
            Rrf.fuse(listOf(keywordIds, vectorNotes)).mapNotNull { byId[it.id] }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.e("TraceAi", "Semantic search failed; keyword results only", t)
            keywordHits
        }
    }
}
