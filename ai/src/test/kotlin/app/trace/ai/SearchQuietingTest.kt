package app.trace.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Decisions 135 and 136: exact matches above "Related", and a stricter
 * similarity bar for very short chunks (the "hub" notes phone QA found).
 */
class SearchQuietingTest {

    // Vectors in 2-D: a query along x; a chunk at angle θ scores cos θ.
    private fun at(cos: Float): FloatArray = floatArrayOf(cos, kotlin.math.sqrt(1 - cos * cos))
    private val query = floatArrayOf(1f, 0f)

    /** A chunk covering characters [0, length) of its note. */
    private fun chunk(noteId: Long, length: Int, score: Float) = IndexedChunk(noteId, 0, 0, length, at(score))

    private val bar = ShortChunkBar(maxChars = 24, floor = 0.75f)

    // ---- the short-chunk bar ----

    @Test fun `a short chunk under its own floor is dropped, a long one with the same score stays`() {
        val index = VectorIndex()
        index.put(1, listOf(chunk(1, length = 13, score = 0.72f))) // "documentation"
        index.put(2, listOf(chunk(2, length = 300, score = 0.72f))) // a real note, same score
        val ids = VectorIndex.notesOf(index.search(query, 10, floor = 0.60f, shortChunk = bar))
        assertEquals(listOf(2L), ids)
    }

    @Test fun `a short chunk that really matches still gets in`() {
        val index = VectorIndex()
        index.put(1, listOf(chunk(1, length = 16, score = 0.85f))) // "मम्मी का जन्मदिन" for "mom's birthday"
        assertEquals(listOf(1L), VectorIndex.notesOf(index.search(query, 10, floor = 0.60f, shortChunk = bar)))
    }

    @Test fun `the limit is inclusive and the normal floor still applies to long chunks`() {
        val index = VectorIndex()
        index.put(1, listOf(chunk(1, length = 24, score = 0.74f))) // exactly 24 chars: short
        index.put(2, listOf(chunk(2, length = 25, score = 0.74f))) // 25: normal bar
        index.put(3, listOf(chunk(3, length = 400, score = 0.59f))) // under the normal floor
        assertEquals(listOf(2L), VectorIndex.notesOf(index.search(query, 10, floor = 0.60f, shortChunk = bar)))
    }

    @Test fun `without the bar, behaviour is unchanged (Ask and the bench rely on that)`() {
        val index = VectorIndex()
        index.put(1, listOf(chunk(1, length = 13, score = 0.72f)))
        assertEquals(listOf(1L), VectorIndex.notesOf(index.search(query, 10, floor = 0.60f)))
    }

    @Test fun `a dropped short hub no longer anchors the relative window`() {
        // Phone QA: "documentation" ranked first for "bank", and the Hindi note with बैंक came 9th.
        val index = VectorIndex()
        index.put(1, listOf(chunk(1, length = 13, score = 0.74f))) // short hub, best raw score
        index.put(2, listOf(chunk(2, length = 200, score = 0.70f))) // the real match
        index.put(3, listOf(chunk(3, length = 200, score = 0.62f))) // unrelated
        // Old behaviour: the hub is best and the window (0.10) is measured from 0.74.
        assertEquals(listOf(1L, 2L), VectorIndex.notesOf(index.search(query, 10, 0.60f, window = 0.10f)))
        // New: the hub is out first, so the window is measured from the real match (0.70 → keeps ≥ 0.60).
        assertEquals(listOf(2L, 3L), VectorIndex.notesOf(index.search(query, 10, 0.60f, window = 0.10f, shortChunk = bar)))
    }

    @Test fun `the bar is judged per chunk, so a short last chunk of a long note is held to it`() {
        val index = VectorIndex()
        index.put(1, listOf(
            IndexedChunk(1, 0, 0, 800, at(0.65f)),
            IndexedChunk(1, 1, 800, 810, at(0.73f)), // a trailing "Thanks." piece
        ))
        val hits = index.search(query, 10, floor = 0.60f, shortChunk = bar)
        assertEquals(listOf(0), hits.map { it.ordinal })
    }

    @Test fun `the app's tuning keeps the short floor above the highest unrelated score measured`() {
        assertTrue(SearchTuning.SHORT_CHUNK_FLOOR > 0.73f)
        assertTrue(SearchTuning.SHORT_CHUNK_FLOOR > SearchTuning.SIMILARITY_FLOOR)
        assertEquals(SearchTuning.SHORT_CHUNK_MAX_CHARS, SearchTuning.SHORT_CHUNK_BAR.maxChars)
    }

    // ---- tiers ----

    @Test fun `exact matches come first in fused order, meaning-only ones after`() {
        // RRF put the meaning-only note 9 first; it must still come after the exact matches.
        val tiers = SearchTiers.split(fused = listOf(9, 3, 7, 1), keywordHits = listOf(1, 3))
        assertEquals(listOf(3L, 1L), tiers.exact)
        assertEquals(listOf(9L, 7L), tiers.related)
    }

    @Test fun `no keyword hits means everything is related`() {
        val tiers = SearchTiers.split(fused = listOf(5, 4), keywordHits = emptyList())
        assertEquals(emptyList<Long>(), tiers.exact)
        assertEquals(listOf(5L, 4L), tiers.related)
    }

    @Test fun `a keyword hit missing from the fused list is kept, at the end of the exact tier`() {
        val tiers = SearchTiers.split(fused = listOf(2, 8), keywordHits = listOf(2, 6))
        assertEquals(listOf(2L, 6L), tiers.exact)
        assertEquals(listOf(8L), tiers.related)
    }

    @Test fun `duplicates never show a note twice`() {
        val tiers = SearchTiers.split(fused = listOf(1, 1, 2, 2), keywordHits = listOf(1, 1))
        assertEquals(listOf(1L), tiers.exact)
        assertEquals(listOf(2L), tiers.related)
    }

    @Test fun `tiers work on the real RRF output`() {
        val fused = Rrf.fuse(listOf(listOf(4L, 5L), listOf(9L, 5L))).map { it.id }
        val tiers = SearchTiers.split(fused, keywordHits = listOf(4L, 5L))
        assertEquals(listOf(5L, 4L), tiers.exact) // 5 is in both lists, so RRF ranks it first
        assertEquals(listOf(9L), tiers.related)
    }
}
