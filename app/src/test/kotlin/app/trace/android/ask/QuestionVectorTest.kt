package app.trace.android.ask

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ask goes on with words when the search model fails (decision 893). */
class QuestionVectorTest {
    private var calls = 0
    private val errors = mutableListOf<Throwable>()

    @Test
    fun `the question is embedded once, however often the notes are chosen again`() = runBlocking {
        val v = QuestionVector({ calls++; floatArrayOf(1f) }, errors::add)
        repeat(3) { assertArrayEquals(floatArrayOf(1f), v.get(), 0f) }
        assertEquals(1, calls)
        assertFalse(v.failed)
    }

    @Test
    fun `a broken model means no vector, said once`() = runBlocking {
        val v = QuestionVector({ calls++; throw UnsatisfiedLinkError("broken") }, errors::add)
        repeat(3) { assertNull(v.get()) }
        assertTrue(v.failed)
        assertEquals(1, calls)
        assertEquals(1, errors.size)
    }

    @Test
    fun `no model isn't a failure, and Stop is still Stop`() = runBlocking {
        val none = QuestionVector(null, errors::add)
        assertNull(none.get())
        assertFalse(none.failed)
        val stopped = QuestionVector({ throw CancellationException("Stop") }, errors::add)
        assertThrows(CancellationException::class.java) { runBlocking { stopped.get() } }
        assertTrue(errors.isEmpty())
    }
}
