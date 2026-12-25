package app.trace.android.ai

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
    fun `back while the close still waits for its turn, Gemma stays`() = runBlocking {
        val loading = kotlinx.coroutines.CompletableDeferred<Unit>()
        val waits = kotlinx.coroutines.CompletableDeferred<Unit>()
        val gemma = GemmaUsers(scope, NEVER) { stillWanted ->
            waits.complete(Unit)
            loading.await() // the model's lock, held by a load
            if (!stillWanted()) closed.incrementAndGet()
        }
        gemma.acquire()
        val left = async(Dispatchers.Default) { gemma.release() }
        waits.await()
        gemma.acquire()
        loading.complete(Unit)
        left.await()
        assertEquals(0, closed.get())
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

    // ---- The phone is short of memory (decision 899) ----

    @Test
    fun `low memory ends the minute at once, but not an answer`() = runBlocking {
        val gemma = users(NEVER)
        gemma.acquire()
        gemma.release(keep = true)
        gemma.onLowMemory()
        untilClosed()
        gemma.acquire()
        gemma.onLowMemory()
        delay(50)
        assertEquals("still answering", 1, closed.get())
    }

    @Test
    fun `no minute while memory is low, and it ends when memory gets low`() = runBlocking {
        val low = AtomicBoolean(true)
        val gemma = GemmaUsers(scope, NEVER, checkMs = 10, isLow = low::get) { closed.incrementAndGet() }.also { it.setMayKeep(true) }
        gemma.acquire()
        gemma.release(keep = true)
        assertEquals("low already: closed at once", 1, closed.get())
        low.set(false)
        gemma.acquire()
        gemma.release(keep = true)
        delay(60)
        assertEquals("room enough: stays", 1, closed.get())
        low.set(true)
        withTimeout(5_000) { while (closed.get() == 1) delay(5) }
    }

    @Test
    fun `a load whose turn comes after you left is not wanted`() = runBlocking {
        val gemma = users(NEVER)
        gemma.acquire()
        assertTrue(gemma.inUse())
        gemma.release(keep = true)
        assertFalse(gemma.inUse())
    }

    private companion object {
        const val SHORT = 150L
        const val NEVER = 3_600_000L
    }
}
