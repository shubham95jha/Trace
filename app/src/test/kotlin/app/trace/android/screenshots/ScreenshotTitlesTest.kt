package app.trace.android.screenshots

import app.trace.android.conversation.ConversationSummarizer
import app.trace.android.data.ConversationSegment
import app.trace.android.data.FakeNoteDao
import app.trace.android.data.Note
import app.trace.android.data.NoteDao
import app.trace.android.data.NoteType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** When Gemma may write screenshot titles (decision 920). */
class ScreenshotTitlesTest {
    private val real = FakeNoteDao()
    private val dao = object : NoteDao by real {
        override suspend fun newestUntitledScreenshot(skip: List<Long>) =
            real.notes.values.filter { it.summary == null && it.id !in skip }.maxByOrNull { it.createdAt }
        override suspend fun setScreenshotSummary(id: Long, summary: String, fromText: String) {
            real.notes[id] = real.notes.getValue(id).copy(summary = summary)
        }
    }
    private var visible = true
    private var room = true
    private var loads = 0
    private var written = 0
    private var onWrite = {}

    private val gemma = object : ConversationSummarizer {
        private var held = 0
        override fun isAvailable() = true
        override fun hasRoom() = room
        override suspend fun summarize(segments: List<ConversationSegment>, onProgress: (Float) -> Unit, names: Map<Int, String>): String? = null
        override suspend fun <T> holding(block: suspend () -> T): T {
            if (held++ == 0) loads++
            return try { block() } finally { held-- }
        }
        override suspend fun write(system: String, user: String, maxOutputTokens: Int): String = holding {
            written++
            onWrite()
            "Title: Electricity bill\n- Due soon"
        }
    }

    /** Unconfined: [ScreenshotTitles.kick] has done everything it can when it returns. */
    private val titles = ScreenshotTitles(gemma, dao, CoroutineScope(Dispatchers.Unconfined), inUse = { visible })

    private fun screenshots(n: Int) = runBlocking {
        repeat(n) { dao.insert(Note(text = "Electricity bill, please pay before the due date", createdAt = it.toLong(), type = NoteType.SCREENSHOT)) }
    }

    @Test
    fun `leaving Trace ends it, coming back goes on`() {
        screenshots(3)
        onWrite = { visible = false }
        titles.kick()
        assertEquals(1, written)
        visible = true
        onWrite = {}
        titles.kick()
        assertEquals(3, written)
    }

    @Test
    fun `too little memory - later`() {
        screenshots(1)
        room = false
        titles.kick()
        assertEquals(0, written)
        assertEquals("not given up", null, real.notes.values.single().summary)
        room = true
        titles.kick()
        assertEquals("Electricity bill", real.notes.values.single().summary!!.lines().first())
    }

    @Test
    fun `Gemma is loaded once for all of them`() {
        screenshots(3)
        titles.kick()
        assertEquals(3, written)
        assertEquals(1, loads)
    }
}
