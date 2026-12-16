package app.trace.ai.ask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decision 532: rows of a typed plan, with the heading and time block they sit under. Made-up plan. */
class ListRowsTest {
    private val plan = """
        ### Plan for Saturday

        Event schedule:

        * 10 AM – Lunch

        ### 1\. Asha

        7 AM – 9 AM

        * Buy flowers.

        * Call the baker about the cake.

        Errands

        * Pick up the tablecloth.

        ### 2\. Ravi

        9 AM – 11 AM

        * Set up the chairs.

        * Charge the speaker.
    """.trimIndent()

    private fun shown(text: String, ranges: List<IntRange>?) =
        AskRetrieval.mergeRanges(ranges!!, text.length).joinToString(" … ") { text.substring(it.first, it.last + 1).trim() }

    @Test
    fun `a matching row comes with its heading and time block`() {
        val s = shown(plan, AskRetrieval.listRows(plan, listOf("baker"), mapOf("baker" to 1f), 200))
        assertTrue(s, s.contains("### 1\\. Asha") && s.contains("7 AM – 9 AM") && s.contains("Call the baker"))
        assertFalse(s, s.contains("chairs") || s.contains("Plan for Saturday"))
    }

    @Test
    fun `a matching heading brings the rows under it`() {
        val s = shown(plan, AskRetrieval.listRows(plan, listOf("ravi"), mapOf("ravi" to 1f), 200))
        assertTrue(s, s.contains("Set up the chairs") && s.contains("Charge the speaker") && s.contains("9 AM – 11 AM"))
        assertFalse(s, s.contains("baker"))
    }

    @Test
    fun `common words, plain text and no room give nothing`() {
        assertNull(AskRetrieval.listRows(plan, listOf("baker"), mapOf("baker" to 0.1f), 200))
        val prose = "We talked about the baker. Then the chairs. Then lunch at 10 AM, and flowers."
        assertNull(AskRetrieval.listRows(prose, listOf("baker"), mapOf("baker" to 1f), 200))
        assertNull(AskRetrieval.listRows(plan, listOf("baker"), mapOf("baker" to 1f), 3))
    }

    @Test
    fun `rare words weigh more than common ones`() {
        val notes = listOf(
            RetrievalNote(1, "baker at 9 baje", 0, "text"),
            RetrievalNote(2, "chairs at 10 baje", 0, "text"),
            RetrievalNote(3, "lunch at 1 baje", 0, "text"),
        )
        val w = AskRetrieval.keywordWeights(notes, listOf("baker", "baje", "photographer"))
        assertEquals(1f, w.getValue("baker"), 0.001f)
        assertEquals(0f, w.getValue("baje"), 0.001f)
        assertEquals(0f, w.getValue("photographer"), 0.001f)
    }

    @Test
    fun `a long typed plan shows its matching rows instead of a raw piece`() {
        val long = plan + "\n\n### 3\\. Others\n\nAll day\n\n" + (1..80).joinToString("\n\n") { "* Filler task $it." }
        val notes = mapOf(
            1L to RetrievalNote(1, long, 0, "text"),
            2L to RetrievalNote(2, "Lunch menu: dal, rice.", 0, "text"),
        )
        val source = AskRetrieval.select(notes, emptyList(), listOf(1L), listOf("baker"), { "1 Dec" }).single()
        assertTrue(source.text, source.text.contains("Call the baker") && source.text.contains("### 1\\. Asha"))
        assertFalse(source.text, source.text.contains("Filler task 30"))
        val old = AskRetrieval.select(notes, emptyList(), listOf(1L), listOf("baker"), { "1 Dec" }, listRows = false).single()
        assertTrue(source.ranges.size > 1) // headings and rows, not one block
        assertEquals(1, old.ranges.size) // before: one raw piece
    }
}
