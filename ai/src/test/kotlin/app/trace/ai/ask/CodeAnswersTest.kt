package app.trace.ai.ask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class CodeAnswersTest {

    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 12, 16)
    private fun at(day: Int, month: Int = 12) = LocalDate.of(2026, month, day).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
    private val date: (Long) -> String = { "day $it" }

    private val list = listOf(
        "Ravi Kumar", "726 7", "cab", "05 Dec",
        "Mohan Lal", "25 7", "३ cab", "05 Dec",
        "Shop Mart", "T4,872 7", "05 Dec",
        "Food Corner", "F400 1", "04 Dec",
        "Rail Tickets", "7599 a", "train to Pune", "04 Dec",
    ).joinToString("\n\n")

    private val notes = listOf(
        RetrievalNote(1, "(No speech heard in this recording)", at(2), "voice note"),
        RetrievalNote(2, "Doodh aur bread lena hai", at(3), "voice note"),
        RetrievalNote(3, "(No speech heard in this recording)", at(9), "voice note"),
        RetrievalNote(4, "[0:01] Speaker 1: mandap 9 baje", at(7), "conversation", summary = "Mandap timing. Lunch at 1."),
        RetrievalNote(5, "[0:01] Speaker 1: tent kal aayega", at(11), "conversation"),
        RetrievalNote(6, "[0:02] Speaker 2: suitcase lena hai", at(3, 11), "conversation"),
        RetrievalNote(7, list, at(6), "screenshot"),
        RetrievalNote(8, "Paid ₹300 for cab on 5 Dec", at(5), "text"),
        RetrievalNote(9, "Plan for 11 Dec haldi", at(11), "text"),
    )

    private fun ask(question: String, language: QuestionLanguage = AnswerStyle.of(question).language) =
        CodeAnswers.answer(question, QuestionFilters.parse(question, today), notes, zone, date, language)

    @Test fun `counts notes by kind, date and empty, with a list to check`() {
        val a = ask("How many conversations did I record in December?")!!
        assertEquals(CodeAnswer.Kind.COUNT, a.kind)
        assertTrue(a.text, a.text.startsWith("2 conversations from 1 Dec – 31 Dec 2026:"))
        assertTrue(a.text, a.text.contains("• 7 Dec · Mandap timing. [1]"))
        assertTrue(a.text, a.text.contains("• 11 Dec · tent kal aayega [2]"))
        assertEquals(listOf(4L, 5L), a.sources.map { it.noteId })

        val empty = ask("How many of my voice notes are empty?")!!
        assertTrue(empty.text, empty.text.startsWith("2 voice notes are empty:"))
        assertEquals(listOf(1L, 3L), empty.sources.map { it.noteId })
    }

    @Test fun `counts in Hinglish and Hindi`() {
        val a = ask("December mein kitni baatcheet record ki?")!!
        assertTrue(a.text, a.text.startsWith("2 conversations 1 Dec – 31 Dec 2026 ke beech hain:"))
        val khaali = ask("kitne voice notes khaali hain?")!!
        assertTrue(khaali.text, khaali.text.startsWith("2 voice notes khaali hain:"))
        val hindi = ask("कितने वॉइस नोट्स खाली हैं?")!!
        assertEquals(listOf(1L, 3L), hindi.sources.map { it.noteId })
    }

    @Test fun `a count of nothing says so, a list of nothing goes to Gemma`() {
        assertTrue(ask("How many screenshots did I save last week?")!!.text.startsWith("No screenshots from 7 Dec – 13 Dec 2026."))
        assertEquals(listOf(5L, 9L), ask("What notes did I make on 11 December?")!!.sources.map { it.noteId })
        assertNull(ask("What notes did I make on 1 December?"))
    }

    @Test fun `not counting questions`() {
        assertNull(ask("How many kg of fruits do we need?"))
        assertNull(ask("Papa ne kitni maala order ki thi?"))
        assertNull(ask("How many envelopes for the tilak?"))
        assertNull(ask("What notes do I have about the tent?"))
    }

    @Test fun `sums payments of a day by name, says which 7 it took for ₹`() {
        val a = ask("How much did I spend on cab rides on 5 Dec?")!!
        assertEquals(CodeAnswer.Kind.SUM, a.kind)
        val lines = a.text.lines()
        assertEquals("Total: ₹351 — 3 payments for cab, rides on 5 Dec [1][2]:", lines[0])
        assertEquals("• ₹26 · Ravi Kumar · cab · 5 Dec [1]", lines[1])
        assertEquals("• ₹25 · Mohan Lal · cab · 5 Dec [1]", lines[2])
        assertEquals("• ₹300 · Paid ₹300 for cab on 5 Dec · 5 Dec [2]", lines[3])
        assertTrue(lines[4], lines[4].startsWith("The screenshot text has 726 here; Trace read its first 7 as the ₹ sign"))
        assertTrue(lines[4], lines[4].endsWith("If it really is 726, the total is ₹1,051."))
        assertEquals(listOf(7L, 8L), a.sources.map { it.noteId })
        assertTrue(a.sources[0].text.contains("726 7"))
    }

    @Test fun `sums a whole day, in Hinglish too`() {
        val a = ask("How much did I spend in total on 4 Dec?")!!
        assertTrue(a.text, a.text.startsWith("Total: ₹999 — 2 payments on 4 Dec [1]:"))
        val h = ask("4 dec ko kitna kharcha hua?")!!
        assertTrue(h.text, h.text.startsWith("Total: ₹999 — 4 Dec ko 2 payments [1]:"))
        assertTrue(h.text, h.text.contains("Screenshot ke text mein 7599 likha hai"))
    }

    @Test fun `no sum without amounts, and the same payment in two screenshots counts once`() {
        assertNull(ask("How much did I spend on the Goa trip?"))
        assertNull(ask("How much was the train ticket?"))
        val twice = notes + RetrievalNote(10, list, at(7), "screenshot")
        val q = "How much did I spend on 4 Dec?"
        val a = CodeAnswers.answer(q, QuestionFilters.parse(q, today), twice, zone, date, QuestionLanguage.ENGLISH)!!
        assertTrue(a.text, a.text.startsWith("Total: ₹999 — 2 payments"))
        assertTrue(a.text, a.text.endsWith("2 payments appear twice; each is counted once."))
    }

    @Test fun `a list title has no transcript start or Markdown heading`() {
        assertEquals("11 December – Plan", CodeAnswers.titleOf(RetrievalNote(1, "### 11 December – Plan\n- haldi", 0, "text")))
        assertEquals("tent kal aayega", CodeAnswers.titleOf(RetrievalNote(2, "[0:01] Speaker 1: tent kal aayega", 0, "conversation")))
        assertEquals("Mandap timing.", CodeAnswers.titleOf(RetrievalNote(3, "x", 0, "conversation", summary = "Mandap timing. Lunch at 1.")))
        assertEquals("Pending work.", CodeAnswers.titleOf(RetrievalNote(4, "x", 0, "conversation", summary = "- Pending work.\n- Call Papa.")))
    }

    // ---- routing (decisions 730-732) ----

    private val routing = listOf(
        RetrievalNote(1, "Offsite in Pune. Ravi books the hotel. Budget Rs 9,000.", at(14), "text"),
        RetrievalNote(2, "Units 300, amount Rs 3,200\n\nTitle: Electricity bill November", at(16), "text"),
        RetrievalNote(3, "Rs 600 paid by UPI\n\nTitle: Water bill", at(15), "text"),
        RetrievalNote(4, "Total ₹400\n\nTitle: Food Corner order Rs 400", at(13), "screenshot"),
        RetrievalNote(5, "Paid ₹1,000 to Shop Mart", at(12), "screenshot"),
        RetrievalNote(6, "Goa plan, hotel dekh liya, 18,000", at(11), "conversation"),
    )
    private fun route(question: String) =
        CodeAnswers.answer(question, QuestionFilters.parse(question, today), routing, zone, date, AnswerStyle.of(question).language)

    @Test fun `a sum needs every topic word in the amount's note`() {
        assertNull(route("Goa wale hotel ka kharcha kitna hai?")) // only the Pune hotel has an amount
        assertEquals(listOf(1L), route("Pune hotel ka kharcha kitna hai?")!!.sources.map { it.noteId })
    }

    @Test fun `and joins topics, and a topic without an amount leaves it to Gemma`() {
        val a = route("How much did I spend on Food Corner and Shop Mart together?")!!
        assertTrue(a.text, a.text.startsWith("Total: ₹1,400 — 2 payments for food, corner, shop, mart"))
        assertNull(route("How much did I spend on Shop Mart and petrol?"))
    }

    @Test fun `milake, jod ke, kul and together add up, also by a note's title`() {
        for (q in listOf(
            "Electricity aur water bill milake kitna hua?", "Electricity aur water bill jod ke kitna hua?",
            "electricity aur water bill total kitna hua", "Electricity aur water bill dono ka total kitna hai?", "How much are the electricity and water bills combined?",
        )) {
            val a = route(q)
            assertTrue("$q: ${a?.text}", a != null && a.text.startsWith("Total: ₹3,800"))
        }
        assertFalse(CodeAnswers.isSum("Who is going to Goa together?"))
        assertFalse(CodeAnswers.isSum("Riya ko milake kaun laya?"))
    }

    @Test fun `a month filters only when the question counts, adds up or asks what was made or said`() {
        fun month(q: String) = QuestionFilters.parse(q, today).date?.words
        assertNull(month("How many units of electricity did we use in November?"))
        assertNull(month("November ka bijli bill kitne units ka tha?"))
        assertEquals("november", month("How many notes did I make in November?"))
        assertEquals("november", month("How much did I spend in November?"))
        assertEquals("november", month("What did Papa say about the tent in November?"))
        assertEquals("november", month("What happened in November?"))
        // Days and relative dates still filter.
        assertEquals("last week", month("What did I note about the tent last week?"))
        assertEquals("11 dec", month("What does Ravi have to do on 11 Dec?"))
    }
}
