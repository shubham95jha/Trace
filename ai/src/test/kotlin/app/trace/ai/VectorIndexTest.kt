package app.trace.ai

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VectorIndexTest {

    private fun v(vararg x: Float) = Vectors.normalize(floatArrayOf(*x))
    private fun chunk(noteId: Long, vector: FloatArray, ordinal: Int = 0) = IndexedChunk(noteId, ordinal, 0, 1, vector)

    @Test fun `normalised vectors have length one, so the dot product is the cosine`() {
        val a = v(3f, 4f)
        assertEquals(0.6f, a[0], 1e-6f)
        assertEquals(1f, Vectors.dot(a, a), 1e-6f)
        assertEquals(0f, Vectors.dot(v(1f, 0f), v(0f, 5f)), 1e-6f)
        assertArrayEquals(floatArrayOf(0f, 0f), Vectors.normalize(floatArrayOf(0f, 0f)), 0f) // no division by zero
    }

    @Test fun `bytes round trip is exact and little endian`() {
        val x = floatArrayOf(1f, -2.5f, 3.25e-7f, Float.MAX_VALUE)
        val bytes = Vectors.toBytes(x)
        assertEquals(16, bytes.size)
        assertEquals(0x3f.toByte(), bytes[3]) // 1.0f = 0x3F800000, highest byte last
        assertArrayEquals(x, Vectors.fromBytes(bytes), 0f)
    }

    @Test fun `search returns the closest chunks first and respects the floor and limit`() {
        val index = VectorIndex()
        index.put(1, listOf(chunk(1, v(1f, 0f))))
        index.put(2, listOf(chunk(2, v(1f, 1f))))
        index.put(3, listOf(chunk(3, v(0f, 1f))))
        index.put(4, listOf(chunk(4, v(-1f, 0f))))
        val hits = index.search(v(1f, 0.2f), limit = 10, floor = 0f)
        assertEquals(listOf(1L, 2L, 3L), hits.map { it.noteId }) // note 4 points the other way: below the floor
        assertTrue(hits.zipWithNext().all { (a, b) -> a.score >= b.score })
        assertEquals(1, index.search(v(1f, 0.2f), limit = 1, floor = -1f).size)
    }

    @Test fun `the relative window keeps only hits close to the best one`() {
        val index = VectorIndex()
        index.put(1, listOf(chunk(1, v(1f, 0f))))
        index.put(2, listOf(chunk(2, v(1f, 0.1f)))) // cos ≈ 0.995 to the query
        index.put(3, listOf(chunk(3, v(1f, 1f)))) // cos ≈ 0.71
        val hits = index.search(v(1f, 0f), limit = 10, floor = 0f, window = 0.1f)
        assertEquals(listOf(1L, 2L), hits.map { it.noteId })
    }

    @Test fun `a note's chunks are replaced and removed as a whole`() {
        val index = VectorIndex()
        index.put(7, listOf(chunk(7, v(1f, 0f), 0), chunk(7, v(0f, 1f), 1)))
        assertEquals(2, index.chunkCount())
        index.put(7, listOf(chunk(7, v(1f, 1f))))
        assertEquals(1, index.chunkCount())
        index.remove(7)
        assertEquals(0, index.noteCount())
    }

    @Test fun `notesOf lists each note once in the order of its best chunk`() {
        val hits = listOf(ChunkHit(5, 1, 0, 1, 0.9f), ChunkHit(2, 0, 0, 1, 0.8f), ChunkHit(5, 0, 0, 1, 0.7f))
        assertEquals(listOf(5L, 2L), VectorIndex.notesOf(hits))
    }

    @Test fun `vectors of a different size are skipped, not crashed on`() {
        val index = VectorIndex()
        index.put(1, listOf(chunk(1, v(1f, 0f, 0f))))
        assertEquals(0, index.search(v(1f, 0f), 10, -1f).size)
    }

    @Test fun `fingerprint changes with any character and is stable`() {
        val a = NoteIndexer.fingerprint("Doodh lena hai")
        assertEquals(a, NoteIndexer.fingerprint("Doodh lena hai"))
        assertTrue(a != NoteIndexer.fingerprint("Doodh lena hai."))
        assertTrue(NoteIndexer.fingerprint("") != NoteIndexer.fingerprint(" "))
    }
}
