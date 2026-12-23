package app.trace.android.data

import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** Decision 801: a failed "Transcribe again" keeps the lines there were. */
class FailedTranscriptTest {
    private val unused = Proxy.newProxyInstance(ConversationDao::class.java.classLoader, arrayOf(ConversationDao::class.java)) { _, m, _ ->
        error("unexpected call: ${m.name}")
    } as ConversationDao

    private inner class Dao(private val lines: Int) : ConversationDao by unused {
        val calls = ArrayList<String>()
        override suspend fun segmentCount(noteId: Long) = lines
        override suspend fun stopWaiting(noteId: Long) { calls += "stopWaiting" }
        override suspend fun finish(noteId: Long, text: String, segments: List<ConversationSegment>) { calls += "finish $text ${segments.size}" }
        override suspend fun failed(noteId: Long, message: String) = super<ConversationDao>.failed(noteId, message)
    }

    @Test
    fun aSecondRunThatFails_touchesNoLines() = runBlocking {
        val dao = Dao(lines = 38)
        dao.failed(1, "(failed)")
        assertEquals(listOf("stopWaiting"), dao.calls)
    }

    @Test
    fun aFirstRunThatFails_saysSo() = runBlocking {
        val dao = Dao(lines = 0)
        dao.failed(1, "(failed)")
        assertEquals(listOf("finish (failed) 0"), dao.calls)
    }
}
