package app.trace.ai.ask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class AskFilterTest {

    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 12, 16)
    private fun at(day: Int, month: Int = 12) = LocalDate.of(2026, month, day).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
    private val papa = PersonName(1, "Papa")
    private val vivek = PersonName(2, "Vivek")
    private val vivekBhaiya = PersonName(3, "Vivek Bhaiya")
    private val people = listOf(papa, vivek, vivekBhaiya)

    @Test fun `kinds, dates and made-only are read from the question`() {
        val f = QuestionFilters.parse("How many voice notes did I record last week?", today)
        assertEquals(setOf(NoteKind.VOICE), f.kinds)
        assertEquals(DayRange(LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 13)), f.date?.days)
        assertTrue(f.madeOnly)
        assertEquals(setOf(NoteKind.CONVERSATION), QuestionFilters.parse("kal ki baatcheet mein kya hua tha", today).kinds)
        assertEquals(setOf(NoteKind.SCREENSHOT), QuestionFilters.parse("स्क्रीनशॉट में क्या है", today).kinds)
        assertEquals(setOf(NoteKind.CONVERSATION), QuestionFilters.parse("conversations from December", today).kinds)
        assertFalse(QuestionFilters.parse("When is my meeting with Vivek sir?", today).active)
        assertFalse(QuestionFilters.parse("How much did I spend on 5 Dec?", today).madeOnly)
        assertTrue(QuestionFilters.parse("What notes did I make on 11 December?", today).madeOnly)
    }

    @Test fun `people from the People list, whole words, the longer name wins`() {
        assertEquals(listOf(papa), QuestionFilters.parse("Papa ne kal kya kaha tha?", today, people).people)
        assertEquals(listOf(vivekBhaiya), QuestionFilters.parse("What does Vivek Bhaiya have to do?", today, people).people)
        assertEquals(listOf(vivek), QuestionFilters.parse("vivek's number", today, people).people)
        assertEquals(emptyList<PersonName>(), QuestionFilters.parse("papad lena hai", today, people).people)
        val hindi = QuestionFilters.parse("पापा ने क्या कहा", today, people, romanize = { "papa ne kya kaha" })
        assertEquals(listOf(papa), hindi.people)
    }

    @Test fun `a note passes on kind, the day it was made, and for a named day the day it mentions`() {
        val voice = RetrievalNote(1, "doodh lana", createdAt = at(10), kind = "voice note")
        val list = RetrievalNote(2, "Cab\n25 7\n05 Dec\nTea\n20 7\n05 Dec", createdAt = at(6), kind = "screenshot")
        val lastWeek = QuestionFilters.parse("voice notes from last week", today)
        assertTrue(lastWeek.matches(voice, zone))
        assertFalse(lastWeek.matches(voice.copy(createdAt = at(15)), zone))
        assertFalse(lastWeek.matches(voice.copy(kind = "text"), zone))

        val fifth = QuestionFilters.parse("How much did I spend on 5 Dec?", today)
        assertTrue("made on the 6th, mentions the 5th", fifth.matches(list, zone))
        val madeFifth = QuestionFilters.parse("What notes did I make on 5 Dec?", today)
        assertFalse(madeFifth.matches(list, zone))
    }

    @Test fun `a person filter keeps their conversations, notes naming them, and conversations with unnamed speakers`() {
        val f = AskFilter(people = listOf(papa))
        val named = RetrievalNote(1, "[0:01] Papa: mandap 9 baje\n[0:05] Me: theek hai", createdAt = 0, kind = "conversation")
        val others = named.copy(text = "[0:01] Vivek: mandap 9 baje\n[0:05] Me: theek hai")
        val unnamed = named.copy(text = "[0:01] Vivek: mandap 9 baje\n[0:05] Speaker 2: theek hai")
        val text = RetrievalNote(2, "Papa ko call karna", createdAt = 0, kind = "text")
        val unrelated = RetrievalNote(3, "doodh lana", createdAt = 0, kind = "text")
        val summary = RetrievalNote(4, "[0:01] Me: lunch kab hai", createdAt = 0, kind = "conversation", summary = "Papa asks about lunch")
        assertTrue(f.matches(named, zone))
        assertFalse(f.matches(others, zone))
        assertTrue(f.matches(unnamed, zone))
        assertTrue(f.matches(text, zone))
        assertFalse(f.matches(unrelated, zone))
        assertTrue(f.matches(summary, zone))
    }

    @Test fun `chips name each part and the x removes it`() {
        val f = QuestionFilters.parse("Papa ki voice notes last week", today, people)
        assertEquals(
            listOf(FilterPart.DATE to "Made last week (7 Dec–13 Dec)", FilterPart.KIND to "Voice notes", FilterPart.PERSON to "Papa"),
            f.chips(),
        )
        assertNull(f.without(FilterPart.DATE).date)
        assertEquals(emptySet<NoteKind>(), f.without(FilterPart.KIND).kinds)
        assertEquals(emptyList<PersonName>(), f.without(FilterPart.PERSON).people)
        assertEquals("5 Dec (made or mentioned)", QuestionFilters.parse("spent on 5 Dec", today).chips().single().second)
        assertEquals("Made 11 Dec", QuestionFilters.parse("notes I made on 11 Dec", today).chips().single().second)
    }

    @Test fun `filter words are not keywords too`() {
        val q = "How many conversations did I record in December?"
        val words = QuestionFilters.filterWords(q, QuestionFilters.parse(q, today))
        assertTrue("december" in words)
        assertTrue("conversations" in words)
    }
}
