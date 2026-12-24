package app.trace.android.watcher

import app.trace.android.tasks.TaskRules
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RequestTaskTest {
    private val zone = ZoneId.of("Asia/Kolkata")

    /** Wednesday 23 December 2026, 18:30. */
    private val sent = LocalDateTime.of(2026, 12, 23, 18, 30)
    private val today = sent.toLocalDate()

    private fun day(text: String, at: LocalDateTime = sent, today: LocalDate = this.today) =
        RequestTask.day(text, at.atZone(zone).toInstant().toEpochMilli(), today, zone)

    private fun item(text: String, sender: String = "Rohit Sharma", todo: String? = null) =
        RequestItem(id = 1, dedupeKey = "k", packageName = "com.whatsapp", conversation = sender, sender = sender, text = text, kind = "CALL", receivedAt = 1, aiTodo = todo)

    @Test fun `today, tomorrow and the day after, in three ways of writing`() {
        for (t in listOf("aaj call kar lena", "can you call me tonight?", "आज फोन करना")) assertEquals(t, today, day(t))
        for (t in listOf("kal call karna", "Please send it by tomorrow", "कल दूध ले आना")) assertEquals(t, today.plusDays(1), day(t))
        for (t in listOf("parso aa jana", "the day after tomorrow works, bring the file", "परसों आ जाना")) assertEquals(t, today.plusDays(2), day(t))
    }

    @Test fun `weekdays are the next one`() {
        assertEquals(LocalDate.of(2026, 12, 25), day("send the report by Friday"))
        assertEquals(LocalDate.of(2026, 12, 27), day("itwar ko ghar aana"))
        assertEquals(LocalDate.of(2026, 12, 28), day("सोमवार को आना"))
        assertEquals(today, day("Wednesday is the final day"))
        assertEquals(today.plusDays(7), day("next Wednesday call me"))
    }

    @Test fun `written dates`() {
        assertEquals(LocalDate.of(2026, 12, 28), day("bring it on 28th December"))
        assertEquals(LocalDate.of(2027, 1, 5), day("Jan 5 tak fees bhar dena"))
        assertEquals(LocalDate.of(2027, 1, 5), day("5 tarikh ko rent dena"))
        assertNull(day("12 Dec ka bill bhejo")) // just passed: what it's about, not when
        assertNull(day("31 Feb"))
    }

    @Test fun `no day, two days or the past give no date`() {
        for (t in listOf("can you send me the photos", "aaj ya kal bhej dena", "kal bheja tha kya?", "did you call him last Monday?", "sun, call karna", "kalpana ko call karna", "")) {
            assertNull(t, day(t))
        }
    }

    @Test fun `counted from when it was sent, never in the past`() {
        assertEquals(today, day("kal call karna", at = sent.minusDays(1))) // yesterday's "kal" is today
        assertEquals(today, day("kal call karna", at = sent.minusDays(3)))
        // Half past midnight: "kal" means the day that has just begun (decision 561).
        assertEquals(today, day("kal call karna", at = LocalDateTime.of(2026, 12, 23, 0, 30)))
    }

    @Test fun `the title is Gemma's to-do or the message, with who asked`() {
        assertEquals("Buy sweets (Mummy)", RequestTask.title(item("mithai le aana", "Mummy", "Buy sweets.")))
        assertEquals("kal call karna (Mummy)", RequestTask.title(item("kal  call\nkarna", "Mummy")))
        assertEquals("Call Rohit", RequestTask.title(item("call me", todo = "Call Rohit")))
        assertEquals("Buy milk", RequestTask.title(item("milk", sender = "", todo = "Buy milk")))
        // A name inside another word isn't the name.
        assertEquals("Send the panels (Pan)", RequestTask.title(item("x", "Pan", "Send the panels")))
        val long = RequestTask.title(item("a".repeat(500), "Mummy"))
        assertEquals(TaskRules.MAX_TITLE, long.length)
        assertEquals(" (Mummy)", long.takeLast(8))
    }
}
