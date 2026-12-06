package app.trace.ai.ask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NumberCheckTest {

    private val vivek = "Meeting with Vivek sir on Monday at 11 - bring the Q4 report"
    private val shown = listOf(vivek, "QA test: Kal meeting at 10, laptop le jaana", "4 Dec 2026", "7 Dec 2026")

    @Test fun `QA's Vivek answer - 111 becomes 11`() {
        val r = NumberCheck.check("You should bring the Q4 report to your meeting with Vivek sir on Monday at 111 [1].", shown)
        assertEquals("You should bring the Q4 report to your meeting with Vivek sir on Monday at 11 [1].", r.text)
        assertEquals(listOf("111" to "11"), r.repaired)
        assertTrue(r.unverified.isEmpty())
    }

    @Test fun `QA's mehndi answer - 109 becomes 10`() {
        val summary = "The ladies' breakfast for the mehndi is at 10 AM on the 9th."
        val r = NumberCheck.check("The ladies' breakfast was scheduled for 109 on the 9th [1].", listOf(summary))
        assertEquals("The ladies' breakfast was scheduled for 10 on the 9th [1].", r.text)
    }

    @Test fun `correct answers are left exactly as they are`() {
        val a = "Your meeting with Vivek sir is on Monday at 11 AM; bring the Q4 report [1]. Kal 10 baje bhi meeting hai [2]."
        val r = NumberCheck.check(a, shown)
        assertEquals(a, r.text)
        assertTrue(r.repaired.isEmpty() && r.unverified.isEmpty())
    }

    @Test fun `citation numbers are not checked`() {
        val r = NumberCheck.check("Monday at 11 [1], [2]. Also [3][4].", shown)
        assertTrue(r.unverified.isEmpty())
    }

    @Test fun `a number that isn't in the notes is flagged, not changed`() {
        val r = NumberCheck.check("The meeting is on Monday at 3 [1].", shown)
        assertEquals("The meeting is on Monday at 3 [1].", r.text)
        assertEquals(listOf("3"), r.unverified)
    }

    @Test fun `a two-digit number next to a one-digit note number is flagged, not repaired`() {
        // "12" could be a real total of things listed in the notes.
        val r = NumberCheck.check("You need 12 items [1].", listOf("1 kg aloo"))
        assertEquals("You need 12 items [1].", r.text)
        assertEquals(listOf("12"), r.unverified)
    }

    @Test fun `separators and leading zeros don't matter`() {
        val notes = listOf("Invoice #2231 for ₹48,000 sent at 07:05")
        val r = NumberCheck.check("Invoice 2231 for 48000 at 7:05 [1].", notes)
        assertTrue(r.unverified.isEmpty() && r.repaired.isEmpty())
    }

    @Test fun `dates from the source headers and today count as shown`() {
        val r = NumberCheck.check("You wrote it on 4 Dec 2026 [1].", shown)
        assertTrue(r.unverified.isEmpty())
    }
}
