package app.trace.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChunkerTest {

    @Test fun `blank text has no chunks`() {
        assertEquals(emptyList<TextChunk>(), Chunker.chunk(""))
        assertEquals(emptyList<TextChunk>(), Chunker.chunk("  \n\t "))
    }

    @Test fun `a short note is one chunk without surrounding spaces`() {
        val text = "  Kal Dr. Mehta ke paas jaana hai.  "
        val chunks = Chunker.chunk(text)
        assertEquals(1, chunks.size)
        assertEquals("Kal Dr. Mehta ke paas jaana hai.", chunks[0].textOf(text))
    }

    @Test fun `token estimate counts Devanagari heavier than Latin`() {
        assertEquals(2, Chunker.estimateTokens("abcdefgh")) // 8 Latin chars / 4
        assertEquals(4, Chunker.estimateTokens("मम्मीका")) // 7 chars / 2, rounded up
        assertEquals(0, Chunker.estimateTokens("   "))
    }

    @Test fun `sentences split at full stops, danda and line breaks`() {
        val text = "Pehla. Doosra?\nTeesra। चौथा॥ end"
        val parts = Chunker.sentences(text).map { text.substring(it.first, it.last) }
        assertEquals(listOf("Pehla.", "Doosra?", "Teesra।", "चौथा॥", "end"), parts)
    }

    @Test fun `a dot inside a number or name does not end a sentence`() {
        val text = "Paid 3.5 lakh to Dr.Mehta today."
        assertEquals(1, Chunker.sentences(text).size)
    }

    @Test fun `long text is packed into chunks within the limit, in order, covering everything`() {
        val sentence = "This sentence has exactly forty characters." // ~10 tokens
        val text = List(60) { sentence }.joinToString(" ")
        val chunks = Chunker.chunk(text, maxTokens = 50)
        assertTrue(chunks.size > 1)
        chunks.forEach { assertTrue(Chunker.estimateTokens(it.textOf(text)) <= 50) }
        assertEquals((0 until chunks.size).toList(), chunks.map { it.ordinal })
        assertEquals(0, chunks.first().start)
        assertEquals(text.length, chunks.last().end)
        // Each chunk starts after the previous one's start and no later than just after its end: nothing skipped.
        chunks.zipWithNext().forEach { (a, b) -> assertTrue(b.start <= a.end + 1 && b.start > a.start) }
    }

    @Test fun `consecutive chunks overlap by one sentence`() {
        val text = (1..12).joinToString(" ") { "Sentence number $it is here." }
        val chunks = Chunker.chunk(text, maxTokens = 20)
        assertTrue(chunks.size > 2)
        chunks.zipWithNext().forEach { (a, b) ->
            assertTrue("chunk ${b.ordinal} should begin inside chunk ${a.ordinal}", b.start < a.end)
            val lastSentenceOfA = a.textOf(text).substringAfterLast("here. ")
            assertTrue(b.textOf(text).startsWith(lastSentenceOfA))
        }
    }

    @Test fun `a transcript without punctuation is cut between words`() {
        val text = List(400) { "shabd" }.joinToString(" ")
        val chunks = Chunker.chunk(text, maxTokens = 40)
        assertTrue(chunks.size > 5)
        chunks.forEach { c ->
            val piece = c.textOf(text)
            assertTrue(Chunker.estimateTokens(piece) <= 40)
            assertTrue("cut inside a word: '$piece'", piece.split(' ').all { it == "shabd" })
        }
    }

    @Test fun `one enormous word still terminates and is cut`() {
        val text = "x".repeat(2000)
        val chunks = Chunker.chunk(text, maxTokens = 100)
        assertTrue(chunks.isNotEmpty())
        assertEquals(text.length, chunks.sumOf { it.end - it.start })
    }
}
