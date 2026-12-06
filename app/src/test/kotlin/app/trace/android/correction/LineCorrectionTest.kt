package app.trace.android.correction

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

    @Test fun `deletions, additions, digits, unclear and long rewrites teach nothing`() {
        assertEquals(0, LineCorrection.learned("ek do teen", "ek teen").size)
        assertEquals(0, LineCorrection.learned("ek teen", "ek do teen").size)
        assertEquals(0, LineCorrection.learned("saade 11 baje", "saade 12 baje").size)
        assertEquals(0, LineCorrection.learned("ek eksapes gesles ka", "ek [unclear] ka").size)
        assertEquals(0, LineCorrection.learned("x eksapes gesles phand subhaash y", "x expenses gas less fund Subhash kisme y").size)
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
}
