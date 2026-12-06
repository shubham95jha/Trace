package app.trace.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class RrfTest {

    @Test fun `an item ranked well in both lists beats one ranked first in only one`() {
        val keyword = listOf(1L, 2L, 3L)
        val vector = listOf(4L, 2L, 1L)
        val fused = Rrf.fuse(listOf(keyword, vector))
        // 1: 1/61 + 1/63; 2: 1/62 + 1/62; 4: 1/61 only; 3: 1/63 only.
        assertEquals(listOf(1L, 2L, 4L, 3L), fused.map { it.id })
        assertEquals(1.0 / 61 + 1.0 / 63, fused[0].score, 1e-12)
    }

    @Test fun `scores use positions only`() {
        val fused = Rrf.fuse(listOf(listOf(9L)), k = 60)
        assertEquals(1.0 / 61, fused.single().score, 1e-12)
    }

    @Test fun `ties go to the better single rank, then to the earlier list`() {
        // 10 and 20 both appear once at rank 1: same score; 10 is from the first list.
        assertEquals(listOf(10L, 20L), Rrf.fuse(listOf(listOf(10L), listOf(20L))).map { it.id })
    }

    @Test fun `empty lists and duplicates are harmless`() {
        assertEquals(emptyList<Rrf.Fused>(), Rrf.fuse(listOf(emptyList(), emptyList())))
        val fused = Rrf.fuse(listOf(listOf(1L, 1L, 2L)))
        assertEquals(listOf(1L, 2L), fused.map { it.id })
        assertEquals(1.0 / 62, fused[1].score, 1e-12) // the duplicate didn't push 2 down
    }
}
