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
        val sources = AskRetrieval.select(mapOf(5L to note), hits, emptyList(), emptyList(), date)
        assertEquals(listOf(0 until 34), sources.single().ranges)
        assertEquals("First part here. Second part here.", sources.single().text)
    }

    // --- Long conversations (decision 143) ---

    /** A ~10,000-word "conversation": 1,400 sentences, chunked like the indexer does. */
    private val convoText = (1..1400).joinToString(" ") { "Sentence $it of the long family conversation." }
    private val convoChunks = Chunker.chunk(convoText)
    private val summary = "They talked about the wedding in March, the shop's GST and Dadi's health."
    private val convo = RetrievalNote(12, convoText, 500, "conversation", summary)

    /** Every chunk of the conversation scored: chunk k gets 0.80 − 0.002·k, so the first ~50 are within the window. */
    private fun convoScores(): List<ChunkHit> =
        convoChunks.map { ChunkHit(12, it.ordinal, it.start, it.end, 0.80f - 0.002f * it.ordinal) }

    @Test fun `a long conversation fills the budget, summary first, excerpts in text order`() {
        assertTrue("test needs many chunks", convoChunks.size > 40)
        val scores = convoScores()
        val sources = AskRetrieval.select(
            mapOf(12L to convo), vectorHits = scores.take(30), keywordRanking = emptyList(), keywords = emptyList(),
            formatDate = date, tokenBudget = 2000, chunkScores = { if (it == 12L) scores else emptyList() },
        )
        val s = sources.single()
        val tokens = Chunker.estimateTokens(s.text)
        assertTrue("used $tokens", tokens in 1700..2000) // before: 2 chunks ≈ 400 tokens
        assertTrue(s.text.startsWith("${AskRetrieval.OVERVIEW} $summary — ${AskRetrieval.TRANSCRIPT} "))
        assertTrue(s.ranges.size >= 1)
        assertEquals(s.ranges.sortedBy { it.first }, s.ranges)
        val shown = s.ranges.sumOf { it.last - it.first + 1 }
        assertTrue("shown $shown chars", shown > 5 * 770) // more than 5 typical chunks
    }

    @Test fun `a detailed question's bigger budget gives more of the conversation`() {
        val scores = convoScores()
        fun shown(budget: Int) = AskRetrieval.select(
            mapOf(12L to convo), scores.take(30), emptyList(), emptyList(), date, tokenBudget = budget,
            chunkScores = { scores },
        ).single().ranges.sumOf { it.last - it.first + 1 }
        assertTrue(shown(AnswerStyle.DETAILED_NOTE_BUDGET) > shown(AnswerStyle.SHORT_NOTE_BUDGET))
    }

    @Test fun `pieces far below the note's best are not added, unless they contain a keyword`() {
        val scores = convoChunks.map { ChunkHit(12, it.ordinal, it.start, it.end, if (it.ordinal < 3) 0.8f else 0.5f) }
        val keywordChunk = convoChunks[20]
        val word = convoText.substring(keywordChunk.start, keywordChunk.end).split(" ")[1] // e.g. "421"
        val plain = AskRetrieval.select(mapOf(12L to convo), scores.take(3), emptyList(), emptyList(), date, chunkScores = { scores }).single()
        assertTrue(plain.ranges.all { it.last < convoChunks[3].end })
        val withWord = AskRetrieval.select(mapOf(12L to convo), scores.take(3), emptyList(), listOf(word), date, chunkScores = { scores }).single()
        assertTrue(withWord.ranges.any { keywordChunk.start in it })
    }

    @Test fun `vector chunks inside the summary part are not shown as excerpts, the summary is shown instead`() {
        val searchable = convo.searchable
        val summaryStart = convoText.length + 2
        assertTrue(searchable.substring(summaryStart).startsWith("Summary: "))
        val hits = listOf(ChunkHit(12, 99, summaryStart, searchable.length, 0.9f))
        val s = AskRetrieval.select(mapOf(12L to convo), hits, emptyList(), emptyList(), date).single()
        assertEquals("${AskRetrieval.OVERVIEW} $summary", s.text)
        assertTrue(s.ranges.isEmpty())
    }

    @Test fun `a long top note doesn't crowd out the other notes`() {
        val scores = convoScores()
        val other = RetrievalNote(13, "Wedding hall booked for 14 March.", 400, "text")
        val hits = scores.take(29) + ChunkHit(13, 0, 0, other.text.length, 0.7f)
        val sources = AskRetrieval.select(
            mapOf(12L to convo, 13L to other), hits, emptyList(), emptyList(), date,
            chunkScores = { id -> if (id == 12L) scores else listOf(ChunkHit(13, 0, 0, other.text.length, 0.7f)) },
        )
        assertEquals(listOf(12L, 13L), sources.map { it.noteId })
        assertEquals(other.text, sources[1].text)
        assertTrue(sources.sumOf { Chunker.estimateTokens(it.text) } <= AskRetrieval.TOKEN_BUDGET)
    }

    @Test fun `without the embedding model a long note gives every chunk with a keyword`() {
        val text = (1..400).joinToString(" ") { if (it % 50 == 0) "Payment to Sharma ji is due." else "Nothing much happened today $it." }
        val note = RetrievalNote(20, text, 1, "voice note")
        val s = AskRetrieval.select(mapOf(20L to note), emptyList(), listOf(20L), listOf("sharma"), date).single()
        assertEquals(8, Regex("Sharma").findAll(s.text).count())
    }

    @Test fun `keyword ranking also finds words that are only in the summary`() {
        assertEquals(listOf(12L), AskRetrieval.keywordRanking(listOf(convo), listOf("dadi")))
    }
}
