package app.trace.ai.ask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneId

class MoneyLinesTest {

    private val zone = ZoneId.of("Asia/Kolkata")
    private fun at(day: Int, month: Int = 12) = LocalDate.of(2026, month, day).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

    /**
     * A payment app's list as screenshot OCR gives it (made-up names): the ₹ read as 7, T, F or dropped, an arrow
     * icon read as one more character, stray marks, and a date line closing each payment.
     */
    private val list = listOf(
        "3:11", "All spends", "Dec v", "Merchants", "का",
        "Ravi Kumar", "726 7", "cab", "8", "05 Dec",
        "tा", "Mohan Lal", "25 7", "३ cab", "05 Dec",
        "Shop Mart", "T4,872 7", "#Online", "05 Dec",
        "Food Corner", "F400 1", "३ dinner split by 2", "04 DeC",
        "717 1", "०", "Neha Shah", "04 Dec",
        "Rail Tickets", "7599 a", "train to Pune", "04 Dec",
        "#Online", "Milk Basket", "766 1", "ব०", "milk", "04 DeC", "#Online",
    ).joinToString("\n\n")
    private val screenshot = RetrievalNote(98, list, createdAt = at(6), kind = "screenshot")

    @Test fun `a payment list gives one line per payment, with the ₹-read-as-7 guess marked`() {
        val lines = MoneyLines.find(screenshot, zone)
        assertEquals(listOf("26", "25", "4872", "400", "17", "599", "66"), lines.map { MoneyLines.plain(it.amount) })
        assertEquals(listOf(true, false, false, false, true, true, true), lines.map { it.rupeeAsSeven })
        assertEquals(listOf("726", "25", "4,872", "400", "717", "7599", "766"), lines.map { it.shown })
        assertEquals("Ravi Kumar · cab", lines[0].label)
        assertEquals("Mohan Lal · cab", lines[1].label)
        assertEquals("Shop Mart · Online", lines[2].label)
        assertEquals("Neha Shah", lines[4].label)
        assertEquals("Milk Basket · milk", lines[6].label)
        assertEquals(listOf(5, 5, 5, 4, 4, 4, 4), lines.map { it.day!!.dayOfMonth })
        assertEquals(BigDecimal("726"), lines[0].asWritten)
        assertEquals(BigDecimal("25"), lines[1].asWritten)
    }

    @Test fun `not a payment list without two dates and two amounts, and never outside screenshots`() {
        assertEquals(emptyList<MoneyLine>(), MoneyLines.find(RetrievalNote(1, "Cab\n\n726 7\n\n05 Dec", at(6), "screenshot"), zone))
        assertEquals(emptyList<MoneyLine>(), MoneyLines.find(screenshot.copy(kind = "text"), zone))
    }

    @Test fun `elsewhere only amounts with a currency count`() {
        val note = RetrievalNote(5, "Paid ₹500 for cab, Rs. 1,200 for dinner\nSabzi 450 rupaye\nDhobi 300/-\nRoom 302, 2 kg aloo\nTip ₹ 99.50", at(3), "text")
        val lines = MoneyLines.find(note, zone)
        assertEquals(listOf("500", "1200", "450", "300", "99.5"), lines.map { MoneyLines.plain(it.amount) })
        assertTrue(lines.none { it.rupeeAsSeven })
        assertEquals("Paid ₹500 for cab, Rs. 1,200 for dinner", lines[0].label)
        assertNull(lines[0].day)
        val hindi = RetrievalNote(6, "दूध 60 रुपये\nबिल रु. 1,500", at(3), "voice note")
        assertEquals(listOf("60", "1500"), MoneyLines.find(hindi, zone).map { MoneyLines.plain(it.amount) })
        val dated = RetrievalNote(7, "5 Dec auto ₹80", at(9), "text")
        assertEquals(LocalDate.of(2026, 12, 5), MoneyLines.find(dated, zone).single().day)
    }

    @Test fun `what Gemma reads of a payment list says ₹ and shows the 7 it took for ₹`() {
        val forModel = MoneyLines.forModel(list, list, "screenshot")
        assertTrue(forModel.contains("\n₹26 (screenshot text: 726)\n"))
        assertTrue(forModel.contains("\n₹25\n"))
        assertTrue(forModel.contains("\n₹4,872\n"))
        assertTrue(forModel.contains("\n₹599 (screenshot text: 7599)\n"))
        assertFalse(forModel.contains("7599 a"))
        assertTrue("other lines unchanged", forModel.contains("\nRavi Kumar\n"))
        val excerpt = "Rail Tickets\n\n7599 a\n\ntrain to Pune"
        assertEquals("Rail Tickets\n\n₹599 (screenshot text: 7599)\n\ntrain to Pune", MoneyLines.forModel(excerpt, list, "screenshot"))
        assertEquals(list, MoneyLines.forModel(list, list, "text"))
    }

    @Test fun `a Gemma answer using a 7-guess gets a notice`() {
        val source = AskSource(1, 98, "6 Dec 2026", "screenshot", "Rail Tickets\n₹599 (screenshot text: 7599)")
        assertEquals(
            "Trace read “7599” as ₹599 in a screenshot: the ₹ sign often comes out as a 7 there. Check the screenshot if it matters.",
            MoneyLines.sevenNotice("The train ticket cost ₹599 [1].", listOf(source)),
        )
        assertNull(MoneyLines.sevenNotice("The ticket was to Pune [1].", listOf(source)))
    }

    @Test fun `rupees are grouped the Indian way`() {
        assertEquals("₹1,217", MoneyLines.rupees(BigDecimal("1217")))
        assertEquals("₹12,34,567", MoneyLines.rupees(BigDecimal("1234567")))
        assertEquals("₹99.50", MoneyLines.rupees(BigDecimal("99.5")))
        assertEquals("₹151", MoneyLines.rupees(BigDecimal("151.00")))
    }
}
