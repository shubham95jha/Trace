package app.trace.ai.ask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class AskDatesTest {

    /** A Wednesday. This week = Mon 14 – Wed 16 Dec; last week = 7–13 Dec. */
    private val today = LocalDate.of(2026, 12, 16)
    private fun d(day: Int, month: Int = 12, year: Int = 2026) = LocalDate.of(year, month, day)
    private fun range(question: String) = AskDates.find(question, today)?.days

    @Test fun `relative weeks and months, in English, Hinglish and Hindi`() {
        assertEquals(DayRange(d(7), d(13)), range("What did I note last week about the tent?"))
        assertEquals(DayRange(d(7), d(13)), range("pichhle hafte kya likha tha"))
        assertEquals(DayRange(d(7), d(13)), range("पिछले हफ्ते क्या हुआ"))
        assertEquals(DayRange(d(14), d(16)), range("is hafte ke notes"))
        assertEquals(DayRange(d(14), d(16)), range("this week"))
        assertEquals(DayRange(d(1, 11), d(30, 11)), range("expenses last month"))
        assertEquals(DayRange(d(1, 11), d(30, 11)), range("pichhle mahine kitna kharcha hua"))
        assertEquals(DayRange(d(1), d(16)), range("इस महीने"))
        assertEquals(DayRange(d(14), d(16)), range("last 3 days"))
        assertEquals(DayRange(d(10), d(16)), range("pichhle 7 din"))
    }

    @Test fun `today, yesterday, kal only when it is the past`() {
        assertEquals(DayRange(d(16), d(16)), range("What did I save today?"))
        assertEquals(DayRange(d(16), d(16)), range("आज क्या करना है"))
        assertEquals(DayRange(d(15), d(15)), range("What did Papa say yesterday?"))
        assertEquals(DayRange(d(15), d(15)), range("kal kya bola tha"))
        assertEquals(DayRange(d(15), d(15)), range("कल क्या कहा था"))
        assertEquals(DayRange(d(14), d(14)), range("parso kya hua tha"))
        assertNull("kal = tomorrow here", range("kal kya karna hai?"))
        assertNull("English 'the' is not Hinglish 'the'", range("What is the plan for kal?"))
        assertNull("aaj kal = these days", range("aaj kal kya chal raha hai"))
    }

    @Test fun `named days are specific, with the nearest year`() {
        val q = AskDates.find("What notes did I make on 11 December?", today)!!
        assertEquals(DayRange(d(11), d(11)), q.days)
        assertTrue(q.specificDay)
        assertEquals(DayRange(d(5), d(5)), range("How much did I spend on Rapido rides on 5 Dec?"))
        assertEquals(DayRange(d(5), d(5)), range("5th December"))
        assertEquals(DayRange(d(5), d(5)), range("Dec 5"))
        assertEquals(DayRange(d(4), d(4)), range("4 dec ko kitna kharcha hua"))
        assertEquals(DayRange(d(11), d(11)), range("11 दिसंबर को क्या हुआ"))
        assertEquals(DayRange(d(5, 1, 2027), d(5, 1, 2027)), range("5 Jan ko kya hai"))
        assertEquals(DayRange(d(5, 12, 2025), d(5, 12, 2025)), range("5 December 2025"))
        assertEquals(DayRange(d(5), d(5)), range("5/12"))
        assertEquals(DayRange(d(5), d(5)), range("05-12-2026"))
    }

    @Test fun `tarikh and the 9th mean that day of the nearest month`() {
        assertEquals(DayRange(d(9), d(9)), range("9 tarikh ko kya hua tha"))
        assertEquals(DayRange(d(9), d(9)), range("९ तारीख"))
        assertEquals(DayRange(d(9), d(9)), range("what happened on the 9th"))
        assertEquals(DayRange(d(25), d(25)), range("25 tareekh ki party"))
        assertEquals("2 Dec is 14 days back, 2 Jan 17 ahead", DayRange(d(2), d(2)), range("2 tarikh"))
        assertEquals(DayRange(d(3, 1, 2027), d(3, 1, 2027)), AskDates.find("3 tarikh", LocalDate.of(2026, 12, 20))?.days)
    }

    @Test fun `weekdays only with last`() {
        assertEquals(DayRange(d(14), d(14)), range("What did I do last Monday?"))
        assertEquals(DayRange(d(11), d(11)), range("pichhle shukravar"))
        assertNull(range("Monday ko kya hai"))
    }

    @Test fun `a month alone is the latest such month, may and mai only in context`() {
        assertEquals(DayRange(d(1), d(31)), range("How many conversations did I record in December?"))
        assertEquals(DayRange(d(1), d(31)), range("December mein kitna kharcha hua"))
        assertEquals(DayRange(d(1), d(31)), range("दिसंबर में"))
        assertEquals(DayRange(d(1, 1), d(31, 1)), range("in January"))
        assertEquals(DayRange(d(1, 5), d(31, 5)), range("what did I buy in May"))
        assertNull(range("May I see my notes?"))
        assertEquals("mai = main", DayRange(d(15), d(15)), range("mai kal market gaya tha"))
        assertNull(range("Kab march karna hai?"))
    }

    @Test fun `no date in plain questions, times and numbers`() {
        assertNull(range("When is my meeting with Vivek sir?"))
        assertNull(range("Photographer ko 10.30 baje bulana hai"))
        assertNull(range("Shubham ko 8-11 baje kya karna hai"))
        assertNull(range("Room 302 ka number"))
        assertNull(range("How many kg of fruits do we need?"))
    }

    @Test fun `mentions finds a day in OCR and typed text, not a different month or year`() {
        assertTrue(AskDates.mentions("Irfan Khan\n100 7\nrapido\n05 Dec", d(5)))
        assertTrue(AskDates.mentions("Bigbasket\n766 1\n04 DeC", d(4)))
        assertTrue(AskDates.mentions("Party on 5th December 2026", d(5)))
        assertTrue(AskDates.mentions("due Dec 5", d(5)))
        assertTrue(AskDates.mentions("Bill 05/12/2026", d(5)))
        assertTrue(AskDates.mentions("5 tarikh ko aana", d(5)))
        assertTrue(AskDates.mentions("११ दिसंबर को हल्दी", d(11)))
        assertFalse(AskDates.mentions("15 Dec", d(5)))
        assertFalse(AskDates.mentions("Dec 15", d(5)))
        assertFalse(AskDates.mentions("5 November", d(5)))
        assertFalse(AskDates.mentions("5 December 2025", d(5)))
        assertFalse(AskDates.mentions("5/11", d(5)))
    }
}
