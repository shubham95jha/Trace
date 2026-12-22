package app.trace.android.conversation

import app.trace.android.conversation.SpeakerSplit.Piece
import app.trace.android.correction.LineCorrection
import app.trace.android.data.ConversationSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decisions 630-639: splitting a corrected line at "name:-". */
class SpeakerSplitTest {

    private val known = listOf("Me", "Vikas Bhaiya", "Speaker 2")

    // ---- parse: the two real lines from the pinned 15 Dec conversation ----

    @Test fun `text before the first marker stays with the line's speaker`() {
        val p = SpeakerSplit.parse("jaana hai. vikas bhaiya:- are Shubham dekh le zara [unclear]", known)
        assertEquals(listOf(Piece(null, "jaana hai."), Piece("vikas bhaiya", "are Shubham dekh le zara [unclear]")), p)
    }

    @Test fun `me and an unknown name both split`() {
        val p = SpeakerSplit.parse("me:- kya ye sab? preeti bhabhi:- haa ye sab kuch ye ese hi pade rehne dena he, kya karna he", known)
        assertEquals(
            listOf(Piece("me", "kya ye sab?"), Piece("preeti bhabhi", "haa ye sab kuch ye ese hi pade rehne dena he, kya karna he")),
            p,
        )
    }

    @Test fun `ordinary colons never split`() {
        for (line in listOf("kal 10:30 baje aana", "usne kaha: chalo ghar", "list: aloo, pyaaz", "achha :-) theek hai")) {
            assertEquals(line, listOf(Piece(null, line)), SpeakerSplit.parse(line, known))
            assertFalse(SpeakerSplit.isMarked(line, known))
        }
    }

    @Test fun `a plain colon counts only after a known name that starts a sentence`() {
        assertEquals(listOf(Piece(null, "haan."), Piece("vikas bhaiya", "chalo")), SpeakerSplit.parse("haan. vikas bhaiya: chalo", known))
        // Not a known name: an ordinary colon.
        assertEquals(1, SpeakerSplit.parse("haan. rohit: chalo", known).size)
        // A known name in the middle of a sentence: also ordinary.
        assertEquals(1, SpeakerSplit.parse("maine bola vikas bhaiya: chalo", known).size)
    }

    @Test fun `unknown name without punctuation takes the last word, or two with a relation word`() {
        assertEquals(listOf(Piece(null, "theek hai"), Piece("Rohit", "haan")), SpeakerSplit.parse("theek hai Rohit:- haan", emptyList()))
        assertEquals(
            listOf(Piece(null, "theek hai chalo phir"), Piece("sunita didi", "haan")),
            SpeakerSplit.parse("theek hai chalo phir sunita didi:- haan", emptyList()),
        )
    }

    @Test fun `known names win over the punctuation rule and spaces and dashes vary`() {
        assertEquals(listOf(Piece(null, "acha to"), Piece("Speaker 2", "nahi")), SpeakerSplit.parse("acha to Speaker 2 :– nahi", known))
        assertEquals(listOf(Piece("Me", "haan")), SpeakerSplit.parse("Me:-haan", known))
    }

    @Test fun `Devanagari text splits too`() {
        val p = SpeakerSplit.parse("क्या ये सब? प्रीति भाभी:- हाँ ये सब कुछ", known)
        assertEquals(listOf(Piece(null, "क्या ये सब?"), Piece("प्रीति भाभी", "हाँ ये सब कुछ")), p)
    }

    @Test fun `a marker with nothing after it is dropped`() {
        assertEquals(listOf(Piece(null, "kya ye sab?")), SpeakerSplit.parse("kya ye sab? preeti:-", known).filter { it.text.isNotEmpty() })
    }

    // ---- resolve ----

    @Test fun `names match loosely`() {
        val candidates = listOf("Me" to 0, "Vikas Bhaiya" to 2, "Preeti Bhabhi" to 3)
        assertEquals(0, SpeakerSplit.resolve("me", candidates))
        assertEquals(2, SpeakerSplit.resolve("vikas bhaiyya", candidates))
        assertEquals(3, SpeakerSplit.resolve("PREETI BHABHI", candidates))
        assertEquals(3, SpeakerSplit.resolve("priti bhabhi", candidates))
        assertNull(SpeakerSplit.resolve("rohit", candidates))
        assertNull(SpeakerSplit.resolve("vikas", candidates)) // one word of two: not the same name
    }

    // ---- share and split ----

    private val modelLine = ConversationSegment(
        id = 7, noteId = 1, startMs = 10_000, endMs = 20_000, speaker = 0,
        text = "क्या ये सब हाँ ये सब कुछ ये ऐसे ही पड़े रहने देना है क्या करना है",
        wordScores = "[0.90,0.90,0.90,0.50,0.90,0.90,0.90,0.90,0.90,0.90,0.90,0.90,0.90,0.90,0.90,0.90,0.90]",
    )

    @Test fun `each piece gets its model words, scores and a share of the time`() {
        val pieces = listOf("kya ye sab?", "haa ye sab kuch ye ese hi pade rehne dena he, kya karna he")
        val shares = SpeakerSplit.share(modelLine.text, UnsureWords.decode(modelLine.wordScores), pieces, modelLine.startMs, modelLine.endMs)
        assertEquals("क्या ये सब", shares[0].modelText)
        assertTrue(shares[1].modelText.startsWith("हाँ ये सब"))
        assertEquals(3, shares[0].scores!!.size)
        assertEquals(0.5f, shares[1].scores!![0], 0.001f)
        assertEquals(10_000L, shares[0].startMs)
        assertEquals(shares[0].endMs, shares[1].startMs)
        assertEquals(20_000L, shares[1].endMs)
        // "kya ye sab" is a small part of the line: its stretch is short.
        assertTrue(shares[0].endMs in 11_000L..13_500L)
    }

    @Test fun `split lines count as corrected with their speakers`() {
        val rows = SpeakerSplit.split(modelLine, listOf("kya ye sab?", "haa ye sab kuch"), listOf(0, 3), UnsureWords.decode(modelLine.wordScores))
        assertEquals(2, rows.size)
        rows.forEach { assertEquals(ConversationSegment.BY_YOU, it.correctedBy); assertEquals(0L, it.id); assertEquals(0, it.speaker) }
        assertNull(rows[0].correctedSpeaker) // Me = the model's label: no choice stored
        assertEquals(3, rows[1].correctedSpeaker)
        assertEquals("haa ye sab kuch", rows[1].correctedText)
        assertEquals(3, ConversationText.speakerOf(rows[1]))
    }

    @Test fun `note text, search and the summary read the split lines with their speakers`() {
        val rows = SpeakerSplit.split(modelLine, listOf("kya ye sab?", "haa ye sab kuch"), listOf(0, 3), null).mapIndexed { i, r -> r.copy(id = i + 1L) }
        val text = ConversationText.noteText(rows, mapOf(3 to "Preeti Bhabhi"))
        assertTrue(text, text.contains("Me: kya ye sab?"))
        assertTrue(text, text.contains("Preeti Bhabhi: haa ye sab kuch"))
        val turns = ConversationSummaryText.turns(rows, mapOf(3 to "Preeti Bhabhi"))
        assertEquals(listOf("Me", "Preeti Bhabhi"), turns.map { it.speaker })
    }

    // ---- "Transcribe again" keeps the split (decisions 634, 635) ----

    private fun splitLines() = SpeakerSplit.split(modelLine, listOf("kya ye sab?", "haa ye sab kuch ye ese hi pade rehne dena he, kya karna he"), listOf(0, 3), null)
        .mapIndexed { i, r -> r.copy(id = i + 1L) }

    @Test fun `the same line again is cut where you split it`() {
        val fresh = listOf(modelLine.copy(id = 0, wordScores = null))
        val (rows, lost) = LineCorrection.carryOver(splitLines(), fresh, ConversationText::romanLine)
        assertEquals(0, lost)
        assertEquals(2, rows.size)
        assertEquals("kya ye sab?", rows[0].correctedText)
        assertEquals(0, ConversationText.speakerOf(rows[0]))
        assertEquals(3, ConversationText.speakerOf(rows[1]))
        assertEquals(ConversationSegment.BY_YOU, rows[1].correctedBy)
        assertEquals("क्या ये सब", rows[0].text)
        assertEquals(10_000L, rows[0].startMs)
        assertEquals(20_000L, rows[1].endMs)
        assertEquals(rows[0].endMs, rows[1].startMs)
    }

    @Test fun `a named speaker follows their new number`() {
        val fresh = listOf(modelLine.copy(id = 0, speaker = 0, wordScores = null))
        val (rows, _) = LineCorrection.carryOver(splitLines(), fresh, ConversationText::romanLine, speakerMap = mapOf(3 to 2))
        assertEquals(2, ConversationText.speakerOf(rows[1]))
    }

    @Test fun `lines around the split are untouched`() {
        val before = ConversationSegment(id = 20, noteId = 1, startMs = 0, endMs = 9_000, speaker = 1, text = "चलो")
        val fresh = listOf(before.copy(id = 0), modelLine.copy(id = 0, wordScores = null))
        val (rows, _) = LineCorrection.carryOver(listOf(before) + splitLines(), fresh, ConversationText::romanLine)
        assertEquals(3, rows.size)
        assertNull(rows[0].correctedText)
        assertEquals(listOf(1, 0, 3), rows.map(ConversationText::speakerOf))
    }

    @Test fun `the same speaker on all merged lines still joins them as before`() {
        val old = listOf(
            ConversationSegment(id = 1, noteId = 1, startMs = 0, endMs = 4_000, speaker = 1, text = "a", correctedText = "pehla", correctedBy = ConversationSegment.BY_YOU),
            ConversationSegment(id = 2, noteId = 1, startMs = 4_000, endMs = 8_000, speaker = 1, text = "b"),
        )
        val (rows, _) = LineCorrection.carryOver(old, listOf(ConversationSegment(noteId = 1, startMs = 0, endMs = 8_000, speaker = 1, text = "a b")))
        assertEquals(1, rows.size)
        assertEquals("pehla b", rows[0].correctedText)
    }

    @Test fun `without markers the text is the pieces joined`() {
        assertEquals("kya ye sab? haa", SpeakerSplit.withoutMarkers(SpeakerSplit.parse("me:- kya ye sab? preeti bhabhi:- haa", known)))
    }
}
