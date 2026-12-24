package app.trace.android.ai

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** Loading Gemma for a screen (decision 896): a failed load is said, tried again, and forgotten once it worked. */
class GemmaLoaderTest {
    private var loaded = false
    private var loads = 0

    @Test
    fun `try again loads again and the error goes away`() = runBlocking {
        val broken = IllegalStateException("GPU busy")
        var fail = true
        val loader = GemmaLoader(this, { loaded }, { loads++; if (fail) throw broken; loaded = true }, { 5L })
        assertSame(broken, loader.start().await())
        assertEquals(GemmaLoading(error = broken), loader.state.value)
        fail = false
        val again = loader.start()
        assertEquals("loading, without the old error", GemmaLoading(since = 5), loader.state.value)
        assertNull(again.await())
        assertEquals(GemmaLoading(), loader.state.value)
        assertEquals(2, loads)
    }

    @Test
    fun `an error goes away when something else loaded Gemma`() = runBlocking {
        val loader = GemmaLoader(this, { loaded }, { error("no") }, { 0L })
        loader.start().await()
        loaded = true // a question, or a summary, got it loaded
        assertNull(loader.start().await())
        assertEquals(GemmaLoading(), loader.state.value)
    }

    @Test
    fun `asking while it loads waits for the same load`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val loader = GemmaLoader(this, { loaded }, { loads++; gate.await(); loaded = true }, { 0L })
        val first = loader.start()
        val second = loader.start()
        assertSame(first, second)
        gate.complete(Unit)
        assertNull(second.await())
        assertEquals(1, loads)
    }
}
