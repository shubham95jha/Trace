package app.trace.android.correction

import app.trace.android.data.ConversationSegment
import app.trace.android.data.CorrectionEvent
import app.trace.android.data.Fix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decisions 510–513: one-word fixes on real words only change them next to the words they were learned with. */
class FixContextTest {

    private fun fix(from: String, to: String, mode: String = Fix.AUTO, times: Int = 1, id: Long = 0) =
        Fix(id = id, fromKey = WordAlign.words(from).joinToString(" ") { WordAlign.key(it) }, fromText = from, toText = to, mode = mode, timesSeen = times, createdAt = 0)

    private var nextId = 1L

    /** A line the model wrote (Roman here: the tests' "romanizer" is the identity), maybe corrected by you. */
    private fun line(model: String, yours: String? = null, note: Long = 1) = (nextId++).let { id ->
        ConversationSegment(
            id = id, noteId = note, startMs = id * 10_000, endMs = id * 10_000 + 5_000, speaker = 1, text = model,
            correctedText = yours, correctedBy = yours?.let { ConversationSegment.BY_YOU },
        )
    }

    /** The correction that taught a fix, on [s]. */
    private fun taught(s: ConversationSegment) =
        CorrectionEvent(noteId = s.noteId, startMs = s.startMs, endMs = s.endMs, modelText = s.text, beforeText = s.text, afterText = s.correctedText!!, createdAt = 0)

    private fun context(segments: List<ConversationSegment>, fixes: List<Fix>, learnedOn: List<ConversationSegment>) =
        FixContext.from(learnedOn.map(::taught), segments, fixes) { it }

    @Test fun `pas to purse - you kept paas elsewhere, so it changes only next to the words it was learned with`() {
        val purse = fix("pas", "purse")
        val learnedHere = line("mein ek ek pas do laddu mil", "mein ek ek purse do laddu mil")
        val keptHere = line("aapko itne paas ka dikhta hai", "aapko itne paas ka dikhta he")
        val c = context(listOf(learnedHere, keptHere), listOf(purse), listOf(learnedHere))
        assertEquals(1, c.keptByYou(purse))
        assertTrue(c.onlyInContext(purse))
        assertEquals(setOf("ek", "do"), c.contextOf(purse))
        // Near: left alone. Next to "ek" or "do": fixed, as you taught it.
        assertNull(LineCorrection.applyFixes("vo mere paas hai", listOf(purse), c))
        assertEquals("ek purse do laddu", LineCorrection.applyFixes("ek pas do laddu", listOf(purse), c))
        // Without the history (FixContext.NONE) it's fixed everywhere, as before decision 510.
        assertEquals("vo mere purse hai", LineCorrection.applyFixes("vo mere paas hai", listOf(purse)))
    }

    @Test fun `a word the model writes in many other lines is a real word, until you've corrected it more often`() {
        val six = fix("chhah", "chaar")
        val learnedHere = line("lo chhah din mein", "lo chaar din mein")
        val others = listOf(line("subah chhah baje"), line("chhah baar bola"), line("chhah log hai"))
        val c = context(listOf(learnedHere) + others, listOf(six), listOf(learnedHere))
        assertEquals(3, c.otherLines(six))
        assertTrue(c.onlyInContext(six))
        assertNull(LineCorrection.applyFixes("subah chhah baje", listOf(six), c))
        assertEquals("ho chaar din", LineCorrection.applyFixes("ho chhah din", listOf(six), c))
        // Corrected 4 times, more often than the model wrote it elsewhere: everywhere again.
        val often = six.copy(timesSeen = 4)
        assertFalse(c.onlyInContext(often))
        assertEquals("subah chaar baje", LineCorrection.applyFixes("subah chhah baje", listOf(often), c))
    }

    @Test fun `a misheard word that isn't a real word is still fixed everywhere`() {
        val name = fix("dagandeep", "gagandeep")
        val learnedHere = line("dagandeep ke ghar", "gagandeep ke ghar")
        val c = context(listOf(learnedHere, line("kal dagandeep aayega")), listOf(name), listOf(learnedHere))
        assertFalse(c.onlyInContext(name))
        assertEquals("phir gagandeep bola", LineCorrection.applyFixes("phir dagandeep bola", listOf(name), c))
    }

    @Test fun `fixes of two or three words keep working everywhere`() {
        val phrase = fix("ku sub", "kyu subash bhaiya")
        val learnedHere = line("bol raha ku sub kahan", "bol raha kyu subash bhaiya kahan")
        val c = context(listOf(learnedHere, line("ku sub", "ku sub")), listOf(phrase), listOf(learnedHere))
        assertFalse(c.onlyInContext(phrase))
        assertEquals("haan kyu subash bhaiya", LineCorrection.applyFixes("haan ku sub", listOf(phrase), c))
    }

    @Test fun `an Always fix waits for its context only once you kept the word in two of your lines`() {
        val always = fix("jaiga", "jaisa", Fix.ALWAYS)
        val learnedHere = line("ek jaiga kapda", "ek jaisa kapda")
        val kept1 = line("ho jaayga kal", "ho jaayga kal")
        val one = context(listOf(learnedHere, kept1), listOf(always), listOf(learnedHere))
        assertFalse("one kept line is often just your own spelling", one.onlyInContext(always))
        val kept2 = line("aa jaayga phir", "aa jaayga phir")
        val two = context(listOf(learnedHere, kept1, kept2), listOf(always), listOf(learnedHere))
        assertTrue(two.onlyInContext(always))
        assertNull(LineCorrection.applyFixes("sab ho jaayga", listOf(always), two))
        assertEquals("ek jaisa saree", LineCorrection.applyFixes("ek jaiga saree", listOf(always), two))
        // "Fix everywhere" after seeing every line: everywhere.
        val everywhere = always.copy(mode = Fix.EVERYWHERE)
        assertFalse(two.onlyInContext(everywhere))
        assertEquals("sab ho jaisa", LineCorrection.applyFixes("sab ho jaayga", listOf(everywhere), two))
    }

    @Test fun `a real-word fix whose conversation is gone changes nothing, and stays in the list`() {
        val purse = fix("pas", "purse")
        val kept = line("mere paas hai", "mere paas hai")
        val c = context(listOf(kept), listOf(purse), emptyList())
        assertTrue(c.onlyInContext(purse))
        assertTrue(c.contextWords(purse).isEmpty())
        assertNull(LineCorrection.applyFixes("ek pas do", listOf(purse), c))
    }

    @Test fun `the line being judged is left out of the evidence about itself`() {
        val purse = fix("pas", "purse")
        val learnedHere = line("ek pas do", "ek purse do")
        val kept = line("mere paas hai", "mere paas hai")
        val c = context(listOf(learnedHere, kept), listOf(purse), listOf(learnedHere))
        assertTrue(c.onlyInContext(purse))
        assertFalse(c.onlyInContext(purse, exceptLine = kept.id))
    }

    @Test fun `suggestions and paused everyday fixes still change nothing`() {
        val suggest = fix("pas", "purse", Fix.SUGGEST)
        val everyday = fix("subah", "subash")
        val learnedHere = line("ek pas do subah", "ek purse do subash")
        val c = context(listOf(learnedHere), listOf(suggest, everyday), listOf(learnedHere))
        assertNull(LineCorrection.applyFixes("ek pas do subah", listOf(suggest, everyday), c))
    }

    @Test fun `putting back a word the fix list changed is an undo, not a new fix`() {
        val purse = fix("pas", "purse")
        val back = LineCorrection.learned("vo mere purse hai", "vo mere paas hai")
        assertEquals(1, back.size)
        assertTrue(LineCorrection.undoes(back.single(), listOf(purse)))
        // A real new correction of the same words isn't an undo.
        val other = LineCorrection.learned("vo mere purse hai", "vo mere bag hai")
        assertFalse(LineCorrection.undoes(other.single(), listOf(purse)))
        // Nor is it one when that fix doesn't apply (a suggestion changed nothing to undo).
        assertFalse(LineCorrection.undoes(back.single(), listOf(purse.copy(mode = Fix.SUGGEST))))
    }

    @Test fun `the fix list redone over a conversation uses the context, and never your own lines`() {
        val purse = fix("pas", "purse", id = 7)
        val learnedHere = line("ek pas do", "ek purse do")
        val kept = line("mere paas hai", "mere paas hai")
        val near = line("uske paas jao")
        val same = line("ek pas do aur")
        val all = listOf(learnedHere, kept, near, same)
        val c = context(all, listOf(purse), listOf(learnedHere))
        val changes = LineCorrection.fixListChanges(all, listOf(purse), c) { it.text }
        assertEquals(listOf(Triple(same.id, "ek purse do aur", ConversationSegment.BY_FIX_LIST)), changes)
    }
}
