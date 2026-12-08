package app.trace.android.correction

import app.trace.android.data.ConversationSegment
import app.trace.android.data.Fix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decisions 162–164: what a correction teaches, and how the fix list is applied. */
class LineCorrectionTest {

    private fun fix(from: String, to: String, mode: String = Fix.AUTO) =
        Fix(fromKey = WordAlign.words(from).joinToString(" ") { WordAlign.key(it) }, fromText = from, toText = to, mode = mode, createdAt = 0)

    @Test fun `a misheard name is learned, uncommon`() {
        val l = LineCorrection.learned("pending ka divaali ka pemat baaki", "pending ka mehndi ka payment baaki")
        assertEquals(listOf("divaali" to "mehndi", "pemat" to "payment"), l.map { it.fromText to it.toText })
        assertFalse(l[0].common)
    }

    @Test fun `loose spelling differences teach nothing`() {
        assertEquals(emptyList<LineCorrection.Learned>(), LineCorrection.learned("tamaatar le aao", "tamatar le aao"))
    }

    @Test fun `common words are learned as common`() {
        val l = LineCorrection.learned("vo baaki ho na", "vo baaki hai na")
        assertEquals(1, l.size)
        assertTrue(l[0].common)
    }

    // ---- Decision 326: fixes keyed from their words; automatic fixes on everyday words wait for "Always" ----

    @Test fun `a fix saved with an older key matches again`() {
        // "jaiga" was stored as "jaiga" before "ai" = "e"; today the model's "jaiga" keys as "jega".
        val old = Fix(fromKey = "jaiga", fromText = "jaiga", toText = "jaisa", mode = Fix.ALWAYS, createdAt = 0)
        assertEquals("ek jaisa kapda", LineCorrection.applyFixes("ek jaiga kapda", listOf(old)))
        assertEquals("tem peak", LineCorrection.keyOf(old.copy(fromText = "taaim peak")))
    }

    @Test fun `an automatic fix on an everyday word is paused, a confirmed one applies`() {
        val auto = fix("subah", "subash")
        assertTrue(LineCorrection.paused(auto))
        assertNull(LineCorrection.applyFixes("kal subah aana", listOf(auto)))
        val confirmed = auto.copy(mode = Fix.ALWAYS)
        assertFalse(LineCorrection.paused(confirmed))
        assertEquals("kal subash aana", LineCorrection.applyFixes("kal subah aana", listOf(confirmed)))
        // An automatic fix on an uncommon word still applies by itself.
        assertEquals("ek mobile", LineCorrection.applyFixes("ek mobaail", listOf(fix("mobaail", "mobile"))))
        // A stale everyday fix stays paused when keyed again ("taaim" -> "time peak").
        assertNull(LineCorrection.applyFixes("aaj taaim nahi", listOf(Fix(fromKey = "taim", fromText = "taaim", toText = "time peak", mode = Fix.AUTO, createdAt = 0))))
    }

    @Test fun `re-keyed and confirmed fixes never touch lines you corrected yourself`() {
        val fixes = listOf(Fix(fromKey = "jaiga", fromText = "jaiga", toText = "jaisa", mode = Fix.ALWAYS, createdAt = 0), fix("subah", "subash").copy(mode = Fix.ALWAYS))
        val yours = ConversationSegment(id = 1, noteId = 1, startMs = 0, endMs = 1, speaker = 1, text = "jaiga subah", correctedText = "jagah subah", correctedBy = ConversationSegment.BY_YOU)
        val model = ConversationSegment(id = 2, noteId = 1, startMs = 1, endMs = 2, speaker = 1, text = "jaiga subah")
        val changes = LineCorrection.fixListChanges(listOf(yours, model), fixes) { it.text }
        assertEquals(listOf(Triple(2L, "jaisa subash", ConversationSegment.BY_FIX_LIST)), changes)
        // A paused fix that was applying before is taken off (the line goes back to the model's words).
        val before = model.copy(correctedText = "jaiga subash", correctedBy = ConversationSegment.BY_FIX_LIST)
        assertEquals(listOf(Triple(2L, null, null)), LineCorrection.fixListChanges(listOf(before), listOf(fix("subah", "subash"))) { it.text })
    }

    /** Decision 325: spellings the model writes for everyday words count as everyday too, and old fixes' keys don't matter. */
    @Test fun `everyday words are found through the loose-spelling folding`() {
        for (w in listOf("taaim", "taim", "time", "subaah", "subah", "gharr", "ghar", "kaaam", "baaje", "shaaam")) {
            assertTrue(w, LineCorrection.isEveryday(w))
        }
        assertTrue(LineCorrection.isEveryday("taaim"))   // the fix from the phone: "taaim -> time peak"
        assertTrue(LineCorrection.isCommon("taim"))      // a key stored by an older build (before "ai" = "e")
        assertTrue(LineCorrection.isEveryday("subah subah"))
        assertFalse(LineCorrection.isEveryday("subhash"))
        assertFalse(LineCorrection.isEveryday("mobaail"))
        assertFalse(LineCorrection.isEveryday("taaim mobaail")) // one uncommon word: not an everyday fix
        assertFalse(LineCorrection.isEveryday(""))
    }

    @Test fun `time words and other everyday words are common, so never fixed automatically`() {
        // "subah" (morning) corrected once to a name had become an automatic fix and changed every morning (decision 246).
        val l = LineCorrection.learned("sabse pehle subah kya hoga", "sabse pehle subash kya hoga")
        assertEquals(listOf("subah" to "subash"), l.map { it.fromText to it.toText })
        assertTrue(l[0].common)
        for (w in listOf("subah", "taim", "time", "baje", "kal", "ghar", "kaam")) assertTrue(w, LineCorrection.isCommon(WordAlign.key(w)))
        assertFalse(LineCorrection.isCommon(WordAlign.key("subhash")))
    }

    @Test fun `deletions, additions, digits, unclear and long rewrites teach nothing`() {
        assertEquals(0, LineCorrection.learned("ek do teen", "ek teen").size)
        assertEquals(0, LineCorrection.learned("ek teen", "ek do teen").size)
        assertEquals(0, LineCorrection.learned("saade 11 baje", "saade 12 baje").size)
        assertEquals(0, LineCorrection.learned("ek eksapes gesles ka", "ek [unclear] ka").size)
        assertEquals(0, LineCorrection.learned("x eksapes gesles phand subhaash y", "x expenses gas less fund Subhash kisme y").size)
    }

    /** Decision 172: "taim" -> "time peak" taught "taim -> time peak", and every "taim" got a "peak". */
    @Test fun `a spot where you added a word teaches nothing`() {
        assertEquals(0, LineCorrection.learned("aaj taim nahi hai", "aaj time peak nahi hai").size)
        // The same word alone, elsewhere, is still learned.
        assertEquals(listOf("taim" to "time"), LineCorrection.learned("aaj taim nahi hai", "aaj time nahi hai").map { it.fromText to it.toText })
    }

    /** Decision 172: you type "he" for "hai" and "nhi" for "nahi": the same word, so nothing to learn or score. */
    @Test fun `casual spellings are the same word`() {
        assertEquals(0, LineCorrection.learned("vo yahan hai, nahi aaya", "vo yahan he, nhi aaya").size)
        assertEquals(0, LineCorrection.learned("कैसे हो", "kese ho").size)
    }

    @Test fun `a two-word mishearing is one entry`() {
        val l = LineCorrection.learned("vo la sande ko", "vo Sunday ko")
        assertEquals(listOf("la sande" to "Sunday"), l.map { it.fromText to it.toText })
    }

    @Test fun `fixes apply by loose key, keep the rest of the line, and skip suggestions`() {
        val fixes = listOf(fix("divaali", "mehndi"), fix("la sande", "Sunday"), fix("ho", "hai", Fix.SUGGEST))
        assertEquals("aaj Sunday ko mehndi ka payment, ho na?", LineCorrection.applyFixes("aaj la sande ko दिवाली ka payment, ho na?", fixes))
        assertNull(LineCorrection.applyFixes("kuch nahi ho na", fixes))
        assertEquals("ho hai", LineCorrection.applyFixes("ho ho", listOf(fix("ho", "hai", Fix.SUGGEST), fix("ho ho", "ho hai", Fix.ALWAYS))))
    }

    @Test fun `numbers are never changed by the fix list`() {
        assertNull(LineCorrection.applyFixes("11 baje", listOf(fix("11", "12", Fix.ALWAYS))))
    }

    @Test fun `changed words are found for marking`() {
        val corrected = "pending ka mehndi ka payment"
        val ranges = LineCorrection.changedRanges("pending ka divaali ka pement", corrected)
        assertEquals(listOf("mehndi"), ranges.map { corrected.substring(it) })
    }
    // ---- Decision 169: long turns in several boxes ----

    @Test
    fun shortLineIsOnePiece() {
        assertEquals(listOf("haan theek hai."), LineCorrection.pieces("haan theek hai."))
    }

    @Test
    fun longLineIsCutAtSentenceEndsAndJoinsBack() {
        val s1 = (1..15).joinToString(" ") { "a$it" } + "."
        val s2 = (1..15).joinToString(" ") { "b$it" } + "?"
        val s3 = "theek hai."
        val line = "$s1 $s2  $s3"
        val pieces = LineCorrection.pieces(line, maxWords = 25)
        assertEquals(listOf(s1, "$s2 $s3"), pieces)
        assertEquals(line.replace(Regex("""\s+"""), " "), pieces.joinToString(" "))
    }

    @Test
    fun oneVeryLongSentenceIsCutByWordCount() {
        val line = (1..60).joinToString(" ") { "w$it" }
        val pieces = LineCorrection.pieces(line, maxWords = 25)
        assertEquals(listOf(25, 25, 10), pieces.map { it.split(" ").size })
        assertEquals(line, pieces.joinToString(" "))
    }

    @Test
    fun pieceTimesShareTheLineAndStayInsideIt() {
        val times = LineCorrection.pieceTimes(listOf("aaaa", "bbbb"), 10_000, 20_000, padMs = 1_000)
        assertEquals(10_000L..16_000L, times[0])
        assertEquals(14_000L..20_000L, times[1])
    }

    // ---- Decision 168: corrections survive "Transcribe again" ----

    private fun line(id: Long, start: Long, end: Long, text: String = "x", corrected: String? = null, by: Int? = null, speaker: Int = 1) =
        ConversationSegment(id = id, noteId = 1, startMs = start, endMs = end, speaker = speaker, text = text, correctedText = corrected, correctedBy = by)

    @Test
    fun sameLinesNewSpeakersKeepYourCorrections() {
        val old = listOf(line(1, 0, 4_000, corrected = "mehndi ka payment", by = ConversationSegment.BY_YOU), line(2, 4_000, 8_000))
        val new = listOf(line(0, 0, 4_000, speaker = 0), line(0, 4_000, 8_000, speaker = 2))
        val (rows, lost) = LineCorrection.carryOver(old, new)
        assertEquals(0, lost)
        assertEquals("mehndi ka payment", rows[0].correctedText)
        assertEquals(ConversationSegment.BY_YOU, rows[0].correctedBy)
        assertEquals(0, rows[0].speaker) // the new speaker label wins
        assertNull(rows[1].correctedText)
    }

    @Test
    fun slightlyShiftedLineStillMatches_mergedLinesAreJoined() {
        val old = listOf(
            line(1, 10_000, 15_000, corrected = "a", by = ConversationSegment.BY_YOU),
            line(2, 20_000, 24_000, corrected = "b", by = ConversationSegment.BY_YOU),
            line(3, 24_000, 28_000, corrected = "c", by = ConversationSegment.BY_YOU),
        )
        // The first line moved by 0.3 s; lines 2 and 3 became one line this time (decision 247: joined).
        val new = listOf(line(0, 10_300, 15_200), line(0, 20_000, 28_000))
        val (rows, lost) = LineCorrection.carryOver(old, new)
        assertEquals("a", rows[0].correctedText)
        assertEquals("b c", rows[1].correctedText)
        assertEquals(ConversationSegment.BY_YOU, rows[1].correctedBy)
        assertEquals(0, lost)
    }

    /** Decision 247, the phone case: a 0–29 s line came back as 1–18 s (Me) and 19–29 s (another speaker). */
    @Test
    fun splitLineSharesYourWordsAcrossThePieces() {
        val old = listOf(line(1, 0, 29_000, text = "ham kal market gaye the subhash ne bola chalo", corrected = "hum kal market gaye the Subhash ne bola chalo", by = ConversationSegment.BY_YOU))
        val new = listOf(line(0, 1_000, 18_000, text = "ham kal market gaye the", speaker = 0), line(0, 19_000, 29_000, text = "subhash ne bola chalo", speaker = 2))
        val (rows, lost) = LineCorrection.carryOver(old, new)
        assertEquals(0, lost)
        assertEquals("hum kal market gaye the", rows[0].correctedText)
        assertEquals("Subhash ne bola chalo", rows[1].correctedText)
        assertEquals(ConversationSegment.BY_YOU, rows[1].correctedBy)
        assertEquals(0, rows[0].speaker) // the new speaker labels stay
    }

    @Test
    fun aMergeWithAnUncorrectedLineKeepsThatLineAsItWas() {
        val old = listOf(line(1, 0, 4_000, text = "pemat baaki", corrected = "payment baaki", by = ConversationSegment.BY_YOU), line(2, 4_000, 8_000, text = "kal dena"))
        val (rows, lost) = LineCorrection.carryOver(old, listOf(line(0, 0, 8_000)))
        assertEquals(0, lost)
        assertEquals("payment baaki kal dena", rows[0].correctedText)
    }

    @Test
    fun aLineCutAcrossTheOldOneIsNotGuessed_itIsCountedAsNotPlaced() {
        // New lines straddle the old one's ends (0-8 s and 8-20 s for an old 4-12 s line): neither lies inside it.
        val old = listOf(line(1, 4_000, 12_000, corrected = "your words", by = ConversationSegment.BY_YOU))
        val (rows, lost) = LineCorrection.carryOver(old, listOf(line(0, 0, 8_000), line(0, 8_000, 20_000)))
        assertEquals(1, lost)
        assertTrue(rows.all { it.correctedText == null })
    }

    @Test
    fun splitAcrossGivesExtraWordsToThePieceBefore() {
        assertEquals(listOf("a b x", "c d"), LineCorrection.splitAcross("a b x c d", listOf("a b", "c d")))
        assertEquals(listOf("a b", null), LineCorrection.splitAcross("a b", listOf("a b", "c d")))
    }

    /** Decision 174: "Who said this?" moves too. "Me" always; another number only if the model kept the same label. */
    @Test
    fun yourSpeakerMovesWhenItStillMeansTheSameVoice() {
        val old = listOf(
            line(1, 0, 4_000, speaker = 2).copy(correctedSpeaker = 0),   // you said it
            line(2, 4_000, 8_000, speaker = 1).copy(correctedSpeaker = 2), // a voice number
            line(3, 8_000, 12_000, speaker = 1).copy(correctedSpeaker = 3),
        )
        // The new run labels voices differently for the last line (1 -> 2).
        val new = listOf(line(0, 0, 4_000, speaker = 1), line(0, 4_000, 8_000, speaker = 1), line(0, 8_000, 12_000, speaker = 2))
        val (rows, lost) = LineCorrection.carryOver(old, new)
        assertEquals(0, lost)
        assertEquals(0, rows[0].correctedSpeaker)
        assertEquals(2, rows[1].correctedSpeaker)
        assertNull(rows[2].correctedSpeaker) // "Speaker 3" may be a different voice now: not moved
        assertNull(rows[0].correctedText)
    }

    @Test
    fun fixListLinesAreNotCarried_theNewRunHasItsOwn() {
        val old = listOf(line(1, 0, 4_000, corrected = "mehndi", by = ConversationSegment.BY_FIX_LIST))
        val new = listOf(line(0, 0, 4_000))
        assertEquals(new to 0, LineCorrection.carryOver(old, new))
    }
}
