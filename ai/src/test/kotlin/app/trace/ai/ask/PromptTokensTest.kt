package app.trace.ai.ask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptTokensTest {

    @Test fun `digits and spaces cost most, as in Gemma's tokenizer`() {
        assertEquals(0, PromptTokens.estimate(""))
        // "[0:08]": 3 digits (4.8) + 3 punctuation (0.39) = 5.19 -> 6
        assertEquals(6, PromptTokens.estimate("[0:08]"))
        // A transcript line is well above Chunker's characters / 4.
        val line = "[0:08] Speaker 1: kaajal ke suitcase lene hai"
        assertTrue(PromptTokens.estimate(line) > app.trace.ai.Chunker.estimateTokens(line) * 1.3)
        assertEquals(2, PromptTokens.estimate("₹"))
    }

    @Test fun `a prompt fits only with room for the answer`() {
        val small = "word ".repeat(100)
        assertTrue(PromptTokens.fits("system", small, 350))
        val big = "word ".repeat(3000) // 3,000 spaces alone are 3,600 tokens
        assertFalse(PromptTokens.fits("system", big, 350))
    }

    @Test fun `only a question that fills Gemma's whole memory is too long`() {
        val system = AskPrompt.systemInstruction("25 Dec 2026")
        assertFalse(PromptTokens.tooLong(system, "kab dena hai ".repeat(300))) // 3,900 letters
        assertTrue(PromptTokens.tooLong(system, "kab dena hai ".repeat(900))) // 11,700 letters
    }

    @Test fun `fit chooses again with a smaller budget until the prompt fits`() {
        val budgets = mutableListOf<Int>()
        // Each budget unit becomes one "word " (about 1.4 tokens).
        val chosen = PromptTokens.fit(2400, "system", 700, user = { n: Int -> "word ".repeat(n) }) { b -> budgets += b; b }
        assertTrue(budgets.size > 1)
        assertTrue(budgets.zipWithNext().all { (a, b) -> b < a })
        assertTrue(PromptTokens.fits("system", "word ".repeat(chosen), 700))
    }

    @Test fun `fit keeps the first choice when it fits, and never goes under the minimum`() {
        val budgets = mutableListOf<Int>()
        PromptTokens.fit(1500, "system", 350, user = { _: Int -> "short" }) { b -> budgets += b; b }
        assertEquals(listOf(1500), budgets)
        val low = mutableListOf<Int>()
        PromptTokens.fit(1500, "system", 350, user = { _: Int -> "word ".repeat(5000) }) { b -> low += b; b }
        assertEquals(PromptTokens.MIN_BUDGET, low.last())
    }
}
