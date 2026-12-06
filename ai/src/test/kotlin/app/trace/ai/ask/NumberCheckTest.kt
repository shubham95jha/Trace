package app.trace.ai.ask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NumberCheckTest {

    private val vivek = "Meeting with Vivek sir on Monday at 11 - bring the Q4 report"
    /** Like QA's sources on main 9990511: a conversation summary that happens to contain "111". */
    private val sources = mapOf(
        1 to listOf(vivek, "4 Dec 2026"),
        2 to listOf("QA test: Kal meeting at 10, laptop le jaana", "6 Dec 2026"),
        3 to listOf("Overview written by the app: They counted 111 boxes for the shop.", "6 Dec 2026"),
    )
    private val common = listOf("7 Dec 2026", "When is my meeting with Vivek and what should I bring")

    @Test fun `QA's Vivek answer - 111 becomes 11 even though another source contains 111`() {
        val r = NumberCheck.check("You have a meeting with Vivek sir on Monday at 111 and should bring the Q4 report [1].", sources, common)
        assertEquals("You have a meeting with Vivek sir on Monday at 11 and should bring the Q4 report [1].", r.text)
        assertEquals(listOf("111" to "11"), r.repaired)
        assertTrue(r.unverified.isEmpty())
    }

    @Test fun `a number is checked against the sources of its own sentence`() {
        val r = NumberCheck.check("The shop had 111 boxes [3]. Vivek's meeting is at 11 [1].", sources, common)
        assertTrue(r.repaired.isEmpty() && r.unverified.isEmpty())
        val wrong = NumberCheck.check("Vivek's meeting is at 10 [1]. The shop had 111 boxes [3].", sources, common)
        assertEquals(listOf("10"), wrong.unverified) // 10 is in note [2], not in the cited [1]
    }

    @Test fun `a citation after the full stop still belongs to its sentence`() {
        val r = NumberCheck.check("The meeting is on Monday at 111. [1]", sources, common)
        assertEquals("The meeting is on Monday at 11. [1]", r.text)
    }

    @Test fun `a sentence without a citation uses every source the answer cites`() {
        val ok = NumberCheck.check("The meeting is Monday at 11 [1]. Bring the Q4 report too.", sources, common)
        assertTrue(ok.unverified.isEmpty()) // "4" is in [1], the answer's only cited source
        // "10" is only in [2], which the answer never cites.
        assertEquals(listOf("10"), NumberCheck.check("Monday at 11 [1]. Laptop for 10.", sources, common).unverified)
    }

    @Test fun `an answer without citations is checked against all sources`() {
        val r = NumberCheck.check("Kal 10 baje meeting hai.", sources, common)
        assertTrue(r.unverified.isEmpty())
    }

    @Test fun `QA's mehndi answer - 109 becomes 10`() {
        val summary = mapOf(1 to listOf("The ladies' breakfast for the mehndi is at 10 AM on the 9th.", "6 Dec 2026"))
        val r = NumberCheck.check("The ladies' breakfast was scheduled for 109 on the 9th [1].", summary, common)
        assertEquals("The ladies' breakfast was scheduled for 10 on the 9th [1].", r.text)
    }

    @Test fun `correct answers are left exactly as they are`() {
        val a = "Your meeting with Vivek sir is on Monday at 11 AM; bring the Q4 report [1]. Kal 10 baje bhi meeting hai [2]."
        val r = NumberCheck.check(a, sources, common)
        assertEquals(a, r.text)
        assertTrue(r.repaired.isEmpty() && r.unverified.isEmpty())
    }

    @Test fun `citation numbers are not checked`() {
        val r = NumberCheck.check("Monday at 11 [1, 2]. Also [1][2].", sources, common)
        assertTrue(r.unverified.isEmpty())
    }

    @Test fun `a number that isn't in the cited note is flagged, not changed`() {
        val r = NumberCheck.check("The meeting is on Monday at 3 [1].", sources, common)
        assertEquals("The meeting is on Monday at 3 [1].", r.text)
        assertEquals(listOf("3"), r.unverified)
    }

    @Test fun `a two-digit number next to a one-digit note number is flagged, not repaired`() {
        val r = NumberCheck.check("You need 12 items [1].", mapOf(1 to listOf("1 kg aloo")), emptyList())
        assertEquals("You need 12 items [1].", r.text)
        assertEquals(listOf("12"), r.unverified)
    }

    @Test fun `separators, leading zeros, decimals, dates and today's date are fine`() {
        val notes = mapOf(1 to listOf("Invoice #2231 for ₹48,000 sent at 07:05, rate 10.5", "4 Dec 2026"))
        val r = NumberCheck.check("Invoice 2231 for 48000 at 7:05, rate 10.5, written 4 Dec 2026 [1]. Today is 7 Dec.", notes, common)
        assertTrue(r.unverified.toString(), r.unverified.isEmpty() && r.repaired.isEmpty())
    }
}
