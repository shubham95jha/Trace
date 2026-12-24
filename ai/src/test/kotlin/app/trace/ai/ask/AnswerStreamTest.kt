package app.trace.ai.ask

import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decisions 550–551: the 20 Dec ANR's heavy case, a long or repeating answer streamed token by token. */
class AnswerStreamTest {

    /** A fake clock: every call moves time on by [stepMs]. */
    private class Clock(private val stepMs: Long) {
        var t = 0L
        fun now(): Long = (t).also { t += stepMs }
    }

    private fun tokens(text: String, size: Int = 4): List<String> = text.chunked(size)

    @Test
    fun `a normal answer comes through whole, unchanged`() = runBlocking {
        val answer = "Kapoor ji paid Rs 4,500 on Friday [1]. The rest is due next week [2]."
        val shown = ArrayList<String>()
        val result = AnswerStream.collect(flow { tokens(answer).forEach { emit(it) } }, Clock(30)::now) { shown += it }
        assertEquals(AnswerStream.Stop.NONE, result.stop)
        assertEquals(answer, result.text)
        assertEquals(answer, shown.last())
        assertNull(AnswerStream.notice(result.stop))
    }

    @Test
    fun `the screen is updated a few times a second, not on every token`() = runBlocking {
        // 5,000 letters as 1,250 tokens, 10 ms apart: 12.5 s of streaming.
        val answer = (1..250).joinToString(" ") { "w$it" }.take(5_000)
        var updates = 0
        val result = AnswerStream.collect(flow { tokens(answer).forEach { emit(it) } }, Clock(10)::now) { updates++ }
        assertEquals(AnswerStream.Stop.NONE, result.stop)
        val pieces = tokens(answer).size
        // One update per 120 ms of streaming, plus the first and the last.
        assertTrue("$updates updates for $pieces tokens", updates <= pieces * 10 / AnswerStream.UPDATE_EVERY_MS + 3)
    }

    @Test
    fun `a repeating answer is stopped early, keeps one copy, and stops the model`() = runBlocking {
        val start = "Ravi ne kaha ki invoice Friday tak bhejna hai [1]. "
        val loop = "Payment ki baat agle hafte hogi [2]. "
        var pulled = 0
        var stoppedEarly = false
        val endless = flow {
            tokens(start).forEach { emit(it) }
            repeat(10_000) { tokens(loop).forEach { pulled++; emit(it) } }
        }.onCompletion { cause -> stoppedEarly = cause != null }
        val shown = ArrayList<String>()
        val result = AnswerStream.collect(endless, Clock(30)::now) { shown += it }
        assertEquals(AnswerStream.Stop.REPEATING, result.stop)
        assertTrue("the model was told to stop", stoppedEarly)
        assertTrue("stopped after $pulled pieces", pulled < 100)
        assertEquals((start + loop).trim(), result.text)
        assertEquals(result.text, shown.last())
        assertNotNull(AnswerStream.notice(result.stop))
    }

    @Test
    fun `the same line again and again with lines between is a loop too`() = runBlocking {
        val lines = (1..20).joinToString("") { "- Doctor appointment on Monday at 5 [1]\n- Note $it\n" }
        val result = AnswerStream.collect(flow { tokens(lines).forEach { emit(it) } }, Clock(30)::now) {}
        assertEquals(AnswerStream.Stop.REPEATING, result.stop)
        assertEquals("- Doctor appointment on Monday at 5 [1]\n- Note 1", result.text)
    }

    @Test
    fun `a runaway answer without repeats is cut at the cap, at a sentence end`() = runBlocking {
        // Every sentence different, so only the length cap can stop it.
        val endless = flow { var i = 0; while (true) { emit("Sentence number ${i++} says something new. ") } }
        val result = AnswerStream.collect(endless, Clock(30)::now) {}
        assertEquals(AnswerStream.Stop.TOO_LONG, result.stop)
        assertTrue(result.text.length <= AnswerStream.MAX_CHARS)
        assertTrue(result.text.length > AnswerStream.MAX_CHARS - 300)
        assertTrue(result.text.endsWith("."))
    }

    @Test
    fun `rows that differ only in their numbers are a list, not a loop`() {
        assertNull(AnswerStream.check("- Rapido ride: Rs 45 on 5 Dec [1]\n- Rapido ride: Rs 60 on 7 Dec [2]\n- Rapido ride: Rs 52 on 9 Dec [3]\n- Rapido ride: Rs 48 on 11 Dec [4]\n"))
        assertEquals(AnswerStream.Stop.REPEATING, AnswerStream.check((1..4).joinToString("") { "$it. Doctor appointment on Monday at 5 [$it]\n" })?.first)
    }

    @Test
    fun `ordinary repeats in real answers are not loops`() {
        assertNull(AnswerStream.check("Haan haan haan, theek hai [1]."))
        assertNull(AnswerStream.check("| Item | Rs |\n|---|---|\n|---|---|\n|---|---|\n"))
        // A list whose lines start alike but say different things.
        assertNull(AnswerStream.check("- Paid Ravi Rs 500 [1]\n- Paid Amit Rs 700 [2]\n- Paid Neha Rs 900 [3]\n- Paid Sunil Rs 300 [4]\n"))
    }
}
