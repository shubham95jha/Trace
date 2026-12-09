package app.trace.ai.summary

import app.trace.ai.Chunker
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The digest's packing and calls (decisions 386-387), with a fake model. */
class DigestWriterTest {

    private fun words(n: Int, word: String = "word") = List(n) { word }.joinToString(" ")

    @Test
    fun everythingFitsTheBudget() {
        val writer = DigestWriter({ _, _ -> "" }, budgetTokens = 600)
        val items = listOf(
            DigestItem("09:00", "Text note", "Buy milk"),
            DigestItem("14:00", "Conversation, 42:00 (its summary)", words(2_000)),
            DigestItem("18:00", "Voice note", words(500)),
        )
        val packed = writer.pack(items)
        assertEquals("Buy milk", packed[0].text) // a short item stays whole
        assertTrue(packed.sumOf { Chunker.estimateTokens(it.text) } <= 600 + 10)
        assertTrue(packed[1].text.endsWith("…"))
        // The two long ones share what's left about equally.
        val a = Chunker.estimateTokens(packed[1].text)
        val b = Chunker.estimateTokens(packed[2].text)
        assertTrue("$a vs $b", kotlin.math.abs(a - b) <= 10)
    }

    @Test
    fun onlyTheNewestItemsWhenThereAreMany() {
        val writer = DigestWriter({ _, _ -> "" })
        val items = (1..60).map { DigestItem("10:$it", "Text note", "note $it") }
        val packed = writer.pack(items)
        assertEquals(DigestWriter.MAX_ITEMS, packed.size)
        assertEquals("note 60", packed.last().text)
    }

    @Test
    fun oneCallWithTheDayAndItemsAndATidyAnswer() = runBlocking {
        var seen = ""
        val writer = DigestWriter({ system, user -> seen = system + "\n" + user; "**Summary:**\nA quiet day.\n* Pay for Diwali" })
        val digest = writer.daily("Thursday 10 December 2026", listOf(DigestItem("09:00", "Text note", "Diwali payment <pending>")))
        assertEquals("A quiet day.\n\n- Pay for Diwali", digest)
        assertTrue(seen.contains("<date>Thursday 10 December 2026</date>"))
        assertTrue(seen.contains("[09:00, Text note]"))
        assertTrue(seen.contains("‹pending›")) // tags in the data can't close the block
    }

    @Test
    fun nothingToWriteIsNull() = runBlocking {
        val writer = DigestWriter({ _, _ -> error("not called") })
        assertNull(writer.daily("today", listOf(DigestItem("09:00", "Text note", "  "))))
        assertNull(writer.weekly("week", emptyList()))
    }

    @Test
    fun aHindiAnswerIsAskedForAgain() = runBlocking {
        var calls = 0
        val writer = DigestWriter({ _, _ -> calls++; if (calls == 1) "आज का दिन अच्छा था" else "A good day." })
        assertEquals("A good day.", writer.daily("today", listOf(DigestItem("09:00", "Voice note", "aaj ka din"))))
        assertEquals(2, calls)
    }
}
