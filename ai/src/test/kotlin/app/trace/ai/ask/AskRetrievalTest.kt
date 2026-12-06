package app.trace.ai.ask

import app.trace.ai.ChunkHit
import app.trace.ai.Chunker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AskRetrievalTest {

    private val notes = listOf(
        RetrievalNote(1, "Kapoor ji bole invoice Friday tak clear kar denge.", createdAt = 300, kind = "voice note"),
        RetrievalNote(2, "Invoice #2231 sent to Kapoor & Co. GST pending.", createdAt = 200, kind = "text"),
        RetrievalNote(3, "Doodh aur bread lena hai.", createdAt = 100, kind = "text"),
    )
    private val byId = notes.associateBy { it.id }
    private val date: (Long) -> String = { "day $it" }

    @Test fun `keywords drop filler words in English, Hinglish and Hindi, keep names and numbers`() {
        assertEquals(listOf("kapoor", "invoice"), AskRetrieval.keywords("What did Kapoor say about the invoice?"))
        assertEquals(listOf("amit", "paise", "lautane"), AskRetrieval.keywords("Amit ne paise kab lautane ka bola tha?"))
        assertEquals(listOf("मम्मी", "जन्मदिन", "ऑर्डर", "करना"), AskRetrieval.keywords("मम्मी के जन्मदिन के लिए क्या ऑर्डर करना है?"))
        assertTrue("2231" in AskRetrieval.keywords("invoice 2231?"))
    }

    @Test fun `keyword ranking prefers notes with more of the words`() {
        assertEquals(listOf(2L, 1L), AskRetrieval.keywordRanking(notes, listOf("kapoor", "invoice", "gst")))
        assertEquals(emptyList<Long>(), AskRetrieval.keywordRanking(notes, emptyList()))
    }

    @Test fun `nothing found means no sources (the gate)`() {
        assertTrue(AskRetrieval.select(byId, emptyList(), emptyList(), emptyList(), date).isEmpty())
    }

    @Test fun `sources are numbered from 1, fused from both lists, with date and kind`() {
        val hits = listOf(ChunkHit(1, 0, 0, notes[0].text.length, 0.8f))
        val sources = AskRetrieval.select(byId, hits, keywordRanking = listOf(2L, 1L), keywords = listOf("invoice"), formatDate = date)
        assertEquals(listOf(1, 2), sources.map { it.number })
        assertEquals(listOf(1L, 2L), sources.map { it.noteId }) // note 1 is in both lists
        assertEquals("day 300", sources[0].date)
        assertEquals("voice note", sources[0].kind)
        assertEquals(notes[0].text, sources[0].text)
    }

    @Test fun `the token budget and the source limit are respected`() {
        val long = RetrievalNote(9, List(300) { "word" }.joinToString(" "), 1, "text") // ~300 tokens
        val many = (10L..30L).map { RetrievalNote(it, "Invoice note number $it.", it, "text") }
        val all = (many + long).associateBy { it.id }
        val ranking = listOf(9L) + many.map { it.id }
        val sources = AskRetrieval.select(all, emptyList(), ranking, listOf("invoice", "word"), date, maxSources = 4, tokenBudget = 100)
        assertTrue(sources.isNotEmpty())
        assertTrue(sources.size <= 4)
        assertTrue(sources.sumOf { Chunker.estimateTokens(it.text) } <= 100)
    }

    @Test fun `neighbouring chunk hits of one note are merged into one excerpt`() {
        val text = "First part here. Second part here. Third part here."
        val note = RetrievalNote(5, text, 1, "text")
        val hits = listOf(ChunkHit(5, 0, 0, 17, 0.9f), ChunkHit(5, 1, 16, 34, 0.85f))
        assertEquals(listOf(0 until 34), AskRetrieval.excerptRanges(note, hits, emptyList()))
    }
}
