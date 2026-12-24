package app.trace.android.ai

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/** When Gemma's memory is given back (decisions 111, 891). A "minute" is [SHORT] here, or one that never ends. */
class GemmaUsersTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val closed = AtomicInteger()

    @After fun end() = scope.cancel()

    private fun users(keepMs: Long, mayKeep: Boolean = true) = GemmaUsers(scope, keepMs) { closed.incrementAndGet() }.also { it.setMayKeep(mayKeep) }

    private suspend fun untilClosed() = withTimeout(5_000) { while (closed.get() == 0) delay(5) }

    @Test
    fun `leaving Ask keeps Gemma for a minute, then closes it`() = runBlocking {
        val gemma = users(SHORT)
        gemma.acquire()
        gemma.release(keep = true)
        assertEquals("still there right after leaving", 0, closed.get())
        untilClosed()
    }

    @Test
    fun `back within the minute, Gemma is never closed`() = runBlocking {
        val gemma = users(SHORT)
        gemma.acquire()
        gemma.release(keep = true)
        gemma.acquire()
        delay(SHORT * 3)
        assertEquals(0, closed.get())
    }

    @Test
    fun `leaving Trace or starting a recording closes it at once`() = runBlocking {
        val gemma = users(NEVER)
        gemma.acquire()
        gemma.release(keep = true)
        gemma.setMayKeep(false)
        untilClosed()
        // Leaving Ask by leaving Trace: no minute at all.
        gemma.acquire()
        gemma.release(keep = true)
        assertEquals(2, closed.get())
    }

    @Test
    fun `an answer or a summary being written is never cut off`() = runBlocking {
        val gemma = users(NEVER)
        gemma.acquire() // Ask
        gemma.acquire() // a summary
        gemma.release(keep = true)
        gemma.setMayKeep(false)
        delay(50)
        assertEquals("the summary still needs it", 0, closed.get())
        gemma.release()
        assertEquals(1, closed.get())
    }

    @Test
    fun `background work closes it when done, but not during the minute`() = runBlocking {
        val gemma = users(NEVER)
        gemma.acquire()
        gemma.release()
        assertEquals("no screen was left: closed at once", 1, closed.get())
        gemma.acquire()
        gemma.release(keep = true)
        gemma.acquire() // a screenshot's title, a moment later
        gemma.release()
        assertEquals("you may still come back to Ask", 1, closed.get())
    }

    private companion object {
        const val SHORT = 150L
        const val NEVER = 3_600_000L
    }
}
