package app.trace.ai

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/** Small vector helpers. Vectors are stored normalised (length 1), so cosine similarity = dot product. */
object Vectors {

    fun normalize(v: FloatArray): FloatArray {
        var sum = 0.0
        for (x in v) sum += x.toDouble() * x
        val length = sqrt(sum)
        if (length == 0.0) return v.copyOf()
        return FloatArray(v.size) { (v[it] / length).toFloat() }
    }

    fun dot(a: FloatArray, b: FloatArray): Float {
        require(a.size == b.size) { "Vector sizes differ: ${a.size} vs ${b.size}" }
        var sum = 0f
        for (i in a.indices) sum += a[i] * b[i]
        return sum
    }

    /** 4 bytes per number, little-endian (the BLOB format in vectors.db, decision 102). */
    fun toBytes(v: FloatArray): ByteArray {
        val buffer = ByteBuffer.allocate(v.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        buffer.asFloatBuffer().put(v)
        return buffer.array()
    }

    fun fromBytes(bytes: ByteArray): FloatArray {
        require(bytes.size % 4 == 0) { "Not a float32 vector: ${bytes.size} bytes" }
        val floats = FloatArray(bytes.size / 4)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(floats)
        return floats
    }
}

/** One stored chunk with its vector, as kept in memory for searching. */
class IndexedChunk(val noteId: Long, val ordinal: Int, val start: Int, val end: Int, val vector: FloatArray)

/** A chunk that matched a query, with its cosine similarity (−1..1, higher = closer). */
data class ChunkHit(val noteId: Long, val ordinal: Int, val start: Int, val end: Int, val score: Float)

/**
 * Every chunk vector in memory, searched by brute force (decision 50): one dot
 * product per chunk. 10,000 chunks × 768 numbers ≈ 7.7 M multiply-adds, a few
 * milliseconds on the phone (measured: see semantic-search.md), so no index
 * structure is needed for a personal note collection.
 *
 * Thread-safe: every method is `@Synchronized` (one thread at a time), which
 * is plenty because each call is short.
 */
class VectorIndex {
    private val byNote = HashMap<Long, List<IndexedChunk>>()

    @Synchronized fun put(noteId: Long, chunks: List<IndexedChunk>) {
        if (chunks.isEmpty()) byNote.remove(noteId) else byNote[noteId] = chunks
    }

    @Synchronized fun remove(noteId: Long) {
        byNote.remove(noteId)
    }

    @Synchronized fun clear() = byNote.clear()

    @Synchronized fun noteCount(): Int = byNote.size

    @Synchronized fun chunkCount(): Int = byNote.values.sumOf { it.size }

    @Synchronized fun chunksOf(noteId: Long): List<IndexedChunk> = byNote[noteId].orEmpty()

    /**
     * The [limit] chunks most similar to [query] (normalised), best first,
     * leaving out anything below [floor]: a search for nonsense then returns
     * nothing instead of "the least bad" notes. With [window], hits more than
     * that far below the best hit are dropped too (SearchTuning.RELATIVE_WINDOW).
     */
    @Synchronized fun search(query: FloatArray, limit: Int, floor: Float, window: Float? = null): List<ChunkHit> {
        val hits = ArrayList<ChunkHit>()
        for (chunks in byNote.values) {
            for (c in chunks) {
                if (c.vector.size != query.size) continue // a vector from another model size; never mixed in practice
                val score = Vectors.dot(query, c.vector)
                if (score >= floor) hits += ChunkHit(c.noteId, c.ordinal, c.start, c.end, score)
            }
        }
        // Sort by score, then by note and chunk so equal scores always come out in the same order.
        hits.sortWith(compareByDescending<ChunkHit> { it.score }.thenByDescending { it.noteId }.thenBy { it.ordinal })
        if (window != null && hits.isNotEmpty()) {
            val cut = hits[0].score - window
            hits.removeAll { it.score < cut }
        }
        return if (hits.size > limit) hits.subList(0, limit).toList() else hits
    }

    companion object {
        /** Notes in the order of their best chunk (each note once). */
        fun notesOf(hits: List<ChunkHit>): List<Long> = hits.map { it.noteId }.distinct()
    }
}

/**
 * Reciprocal Rank Fusion (decision 52): merges several ranked lists (best first)
 * into one. Each item scores `1 / (k + rank)` in every list it appears in
 * (rank starts at 1) and the scores are added. Only positions count, so a
 * keyword list and a similarity list can be merged without comparing their scores.
 */
object Rrf {
    const val K = 60

    data class Fused(val id: Long, val score: Double)

    fun fuse(rankings: List<List<Long>>, k: Int = K): List<Fused> {
        val scores = LinkedHashMap<Long, Double>()
        val bestRank = HashMap<Long, Int>()
        for (ranking in rankings) {
            ranking.distinct().forEachIndexed { index, id ->
                scores[id] = (scores[id] ?: 0.0) + 1.0 / (k + index + 1)
                bestRank[id] = minOf(bestRank[id] ?: Int.MAX_VALUE, index)
            }
        }
        // Ties (same score) go to whichever was ranked higher somewhere, then to the earlier list.
        val order = scores.keys.withIndex().associate { (i, id) -> id to i }
        return scores.entries
            .sortedWith(
                compareByDescending<Map.Entry<Long, Double>> { it.value }
                    .thenBy { bestRank.getValue(it.key) }
                    .thenBy { order.getValue(it.key) },
            )
            .map { Fused(it.key, it.value) }
    }
}
