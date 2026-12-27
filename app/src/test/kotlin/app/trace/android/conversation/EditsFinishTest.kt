package app.trace.android.conversation

import android.content.ContextWrapper
import app.trace.android.correction.WordAlign
import app.trace.android.data.ConversationDao
import app.trace.android.data.ConversationSegment
import app.trace.android.data.CorrectionDao
import app.trace.android.data.CorrectionEvent
import app.trace.android.data.Fix
import app.trace.speech.SpeechModels
import java.io.File
import java.lang.reflect.Proxy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Decision 830: an edit of a conversation finishes even when you leave the screen in the middle of it.
 * Each test closes the "screen" (cancels its scope) while the edit's first database step is running, then lets that
 * step finish and looks at what was saved.
 */
class EditsFinishTest {

    /** The corrections' tables, in memory. The call named [stopAt] stores its row, then waits until [goOn]. */
    private class Tables(vararg lines: ConversationSegment) : CorrectionDao by unused<CorrectionDao>() {
        val lines = lines.associateByTo(LinkedHashMap()) { it.id }
        val events = ArrayList<CorrectionEvent>()
        val fixes = LinkedHashMap<Long, Fix>()
        val noteText = HashMap<Long, String>()

        var stopAt: String? = null
        val reached = CompletableDeferred<Unit>()
        val goOn = CompletableDeferred<Unit>()

        private suspend fun step(name: String) {
            if (name != stopAt) return
            stopAt = null
            reached.complete(Unit)
            goOn.await() // like a real database call, this ends with a CancellationException when its caller is cancelled
        }

        override suspend fun fixes() = fixes.values.toList()
        override suspend fun fixByKey(fromKey: String) = fixes.values.firstOrNull { it.fromKey == fromKey }
        override suspend fun insertFix(fix: Fix): Long {
            val id = fixes.size + 1L
            fixes[id] = fix.copy(id = id)
            return id
        }
        override suspend fun setFixMode(id: Long, mode: String) {
            fixes[id] = fixes.getValue(id).copy(mode = mode)
            step("setFixMode")
        }
        override suspend fun deleteFix(id: Long) {
            fixes.remove(id)
            step("deleteFix")
        }
        override suspend fun insertEvent(event: CorrectionEvent): Long {
            events += event.copy(id = events.size + 1L)
            step("insertEvent")
            return events.size.toLong()
        }
        override suspend fun allEvents() = events.toList()
        override suspend fun events(noteId: Long) = events.filter { it.noteId == noteId }
        override suspend fun allSegments() = lines.values.toList()
        override suspend fun conversationIds() = lines.values.map { it.noteId }.distinct()
        override suspend fun segments(noteId: Long) = lines.values.filter { it.noteId == noteId }
        override suspend fun setCorrectedSpeaker(id: Long, speaker: Int?) {
            lines[id] = lines.getValue(id).copy(correctedSpeaker = speaker)
        }
        override suspend fun updateSpeaker(noteId: Long, id: Long, speaker: Int?, noteText: (List<ConversationSegment>) -> String) {
            setCorrectedSpeaker(id, speaker)
            this.noteText[noteId] = noteText(segments(noteId))
            step("updateSpeaker")
        }
        override suspend fun segment(id: Long) = lines[id]
        override suspend fun setCorrected(id: Long, text: String?, by: Int?) {
            lines[id] = lines.getValue(id).copy(correctedText = text, correctedBy = by)
        }
        override suspend fun setNoteText(id: Long, text: String) { noteText[id] = text }
        // The real one, which looks at the lines again.
        override suspend fun updateFixListLines(noteId: Long, changes: List<Triple<Long, String?, Int?>>, yours: (List<ConversationSegment>, List<CorrectionEvent>) -> Set<Long>, noteText: (List<ConversationSegment>) -> String) {
            step("updateFixListLines")
            super<CorrectionDao>.updateFixListLines(noteId, changes, yours, noteText)
            step("updateLines")
        }
        override suspend fun updateLines(noteId: Long, changes: List<Triple<Long, String?, Int?>>, noteText: (List<ConversationSegment>) -> String) {
            for ((id, text, by) in changes) lines[id] = lines.getValue(id).copy(correctedText = text, correctedBy = by)
            step("updateLines")
            this.noteText[noteId] = noteText(segments(noteId))
        }
    }

    private val app: Job = SupervisorJob()
    private val screen = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private fun conversations(tables: Tables) = Conversations(
        context = ContextWrapper(null),
        audioDir = File("unused"),
        dao = unused<ConversationDao>(),
        models = SpeechModels(File("unused")),
        voiceprint = VoiceprintStore(File("unused")),
        corrections = tables,
        scope = CoroutineScope(app + Dispatchers.Default),
    )

    /** Starts [edit] from the screen, closes the screen while the step [during] runs, and waits for what's left. */
    private fun leaveDuring(during: String, tables: Tables, edit: suspend Conversations.() -> Unit) = runBlocking {
        withTimeout(10_000) {
            tables.stopAt = during
            val conversations = conversations(tables)
            val tap = screen.launch { conversations.edit() }
            tables.reached.await()
            screen.coroutineContext.job.cancel()
            tap.join()
            tables.goOn.complete(Unit)
            app.children.toList().joinAll()
        }
    }

    /** A line as the model wrote it. Trace adds the full stop when it shows one, so a line fixed by the fix list has it too. */
    private fun line(id: Long, text: String, note: Long = 1, yours: String? = null) = ConversationSegment(
        id = id, noteId = note, startMs = id * 10_000, endMs = id * 10_000 + 5_000, speaker = 1, text = text,
        correctedText = yours, correctedBy = yours?.let { ConversationSegment.BY_YOU },
    )

    private fun fix(from: String, to: String, mode: String) =
        Fix(id = 1, fromKey = WordAlign.words(from).joinToString(" ") { WordAlign.key(it) }, fromText = from, toText = to, mode = mode, createdAt = 0)

    @Test
    fun `a correction is saved whole - history, line, note text, fix list and the other lines`() {
        val tables = Tables(line(1, "ek mobaail"), line(2, "naya mobaail"))
        leaveDuring("insertEvent", tables) { correctLine(tables.lines.getValue(1), "ek mobile") }
        assertEquals(listOf("ek mobile"), tables.events.map { it.afterText })
        assertEquals("ek mobile", tables.lines.getValue(1).correctedText)
        assertEquals(ConversationSegment.BY_YOU, tables.lines.getValue(1).correctedBy)
        assertEquals(listOf("mobaail" to "mobile"), tables.fixes.values.map { it.fromText to it.toText })
        assertEquals("naya mobile.", tables.lines.getValue(2).correctedText)
        assertTrue(tables.noteText.getValue(1), "ek mobile" in tables.noteText.getValue(1))
    }

    @Test
    fun `a new speaker and new words in one save are both kept`() {
        val tables = Tables(line(1, "ek mobaail"))
        leaveDuring("updateSpeaker", tables) { correctLine(tables.lines.getValue(1), "ek mobile", newSpeaker = 2) }
        assertEquals(2, tables.lines.getValue(1).correctedSpeaker)
        assertEquals("ek mobile", tables.lines.getValue(1).correctedText)
        assertEquals(1, tables.events.size)
    }

    @Test
    fun `an undone correction leaves the history and the line`() {
        val tables = Tables(line(1, "ek mobaail", yours = "ek mobile"))
        leaveDuring("insertEvent", tables) { undoCorrection(tables.lines.getValue(1)) }
        assertEquals(1, tables.events.size)
        assertNull(tables.lines.getValue(1).correctedText)
        assertNull(tables.lines.getValue(1).correctedBy)
    }

    @Test
    fun `always fix this reaches every conversation`() {
        val tables = Tables(line(1, "ek mobaail"), line(2, "naya mobaail", note = 2))
        tables.fixes[1] = fix("mobaail", "mobile", Fix.SUGGEST)
        leaveDuring("setFixMode", tables) { setFixMode(1, Fix.ALWAYS, noteId = 1) }
        assertEquals(listOf("ek mobile.", "naya mobile."), tables.lines.values.map { it.correctedText })
    }

    @Test
    fun `a deleted fix is taken back in every conversation`() {
        val fixed = { id: Long, note: Long -> line(id, "ek mobaail", note).copy(correctedText = "ek mobile", correctedBy = ConversationSegment.BY_FIX_LIST) }
        val tables = Tables(fixed(1, 1), fixed(2, 2))
        tables.fixes[1] = fix("mobaail", "mobile", Fix.ALWAYS)
        leaveDuring("deleteFix", tables) { deleteFix(1, noteId = 1) }
        assertEquals(listOf(null, null), tables.lines.values.map { it.correctedText })
    }

    @Test
    fun `fixes applied when a conversation opens reach the searchable text too`() {
        val tables = Tables(line(1, "ek mobaail"))
        tables.fixes[1] = fix("mobaail", "mobile", Fix.ALWAYS)
        leaveDuring("updateLines", tables) { refreshFixes(1) }
        assertEquals("ek mobile.", tables.lines.getValue(1).correctedText)
        assertTrue("ek mobile" in tables.noteText[1].orEmpty())
    }

    /** The "Learned" card needs it: the edit runs elsewhere now, but its result still comes back to the screen. */
    @Test
    fun `undo of a split after transcribing again leaves the new lines alone`() = runBlocking {
        val tables = Tables(line(11, "naya ek"), line(12, "naya do"))
        val undo = Conversations.SplitUndo(1, "", originals = listOf(line(1, "purana")), pieceIds = listOf(2, 3), speakers = emptyMap(), marked = emptyMap())
        conversations(tables).undoSplit(undo)
        assertEquals(listOf(11L, 12L), tables.lines.keys.toList())
    }

    @Test
    fun `an open screen still gets what the correction taught`() = runBlocking {
        val tables = Tables(line(1, "ek mobaail"))
        val learned = conversations(tables).correctLine(tables.lines.getValue(1), "ek mobile")
        assertEquals(listOf("mobaail" to "mobile"), learned.map { it.fromText to it.toText })
        assertEquals(Fix.AUTO, learned.single().mode)
    }

    /** Decisions 910-912: "This line is right" is kept in the history and teaches nothing. */
    @Test
    fun `a line saved as it was is checked, once, and later fixes leave it alone`() = runBlocking {
        val tables = Tables(line(1, "ek mobaail"), line(2, "naya mobaail"), line(3, "purana mobaail"))
        val c = conversations(tables)
        val shown = ConversationText.romanLine(tables.lines.getValue(2))
        repeat(2) { assertEquals(emptyList<Conversations.Learned>(), c.correctLine(tables.lines.getValue(2), shown)) }
        assertEquals(1, tables.events.size)
        assertTrue(tables.fixes.isEmpty())
        assertNull(tables.lines.getValue(2).correctedText)
        assertEquals("not a correction without a line", emptyList<Conversations.Unplaced>(), c.unplacedCorrections(1))
        c.correctLine(tables.lines.getValue(1), "ek mobile")
        assertNull("you said it's right", tables.lines.getValue(2).correctedText)
        assertEquals("purana mobile.", tables.lines.getValue(3).correctedText)
        assertEquals(setOf(1L, 2L), c.checkedLines(1, tables.segments(1)))
    }

    /** Correcting line by line, the next line is on screen while the last one is still teaching the fix list. */
    @Test
    fun `a line said to be right while a fix is being worked out keeps its words`() = runBlocking {
        val tables = Tables(line(1, "ek mobaail"), line(2, "naya mobaail"))
        tables.stopAt = "updateFixListLines"
        val c = conversations(tables)
        val teaching = launch(Dispatchers.Default) { c.correctLine(tables.lines.getValue(1), "ek mobile") }
        tables.reached.await()
        val two = tables.lines.getValue(2)
        c.correctLine(two, ConversationText.romanLine(two))
        tables.goOn.complete(Unit)
        teaching.join()
        assertEquals("naya mobaail.", ConversationText.romanLine(tables.lines.getValue(2)))
        assertEquals(setOf(1L, 2L), c.checkedLines(1, tables.segments(1)))
    }

    @Test
    fun `a line said to be right gets the words you saw, if a fix changed it a moment before`() = runBlocking {
        val tables = Tables(line(1, "ek mobaail"), line(2, "naya mobaail"))
        val c = conversations(tables)
        val onScreen = tables.lines.getValue(2)
        c.correctLine(tables.lines.getValue(1), "ek mobile")
        assertEquals("naya mobile.", tables.lines.getValue(2).correctedText)
        c.correctLine(onScreen, ConversationText.romanLine(onScreen))
        assertEquals("naya mobaail.", ConversationText.romanLine(tables.lines.getValue(2)))
        assertEquals(setOf(1L, 2L), c.checkedLines(1, tables.segments(1)))
        assertTrue(tables.noteText.getValue(1), "naya mobaail" in tables.noteText.getValue(1))
    }

    @Test
    fun `putting back the model's words leaves the line checked, undo doesn't`() = runBlocking {
        val tables = Tables(line(1, "ek mobaail", yours = "ek mobile"), line(2, "do kitaab", yours = "do kitab"))
        val c = conversations(tables)
        c.correctLine(tables.lines.getValue(1), ConversationText.romanLine(tables.lines.getValue(1).copy(correctedText = null)))
        c.undoCorrection(tables.lines.getValue(2))
        assertEquals(listOf(null, null), tables.lines.values.map { it.correctedText })
        assertEquals(setOf(1L), c.checkedLines(1, tables.segments(1)))
    }

    @Test
    fun `the page moves on once the line is stored, before it has learned`() = runBlocking {
        val tables = Tables(line(1, "ek mobaail"))
        var fixesThen = -1
        conversations(tables).correctLine(tables.lines.getValue(1), "ek mobile") {
            assertEquals("ek mobile", tables.lines.getValue(1).correctedText)
            fixesThen = tables.fixes.size
        }
        assertEquals(0, fixesThen)
        assertEquals(1, tables.fixes.size)
    }

    /** Decision 865: voice notes get the same fix list. */
    @Test
    fun `my fixes go into a voice note's text too`() = runBlocking {
        val tables = Tables(line(1, "ek mobaail"))
        assertEquals("naya mobaail, kal", conversations(tables).withMyFixes("naya mobaail, kal"))
        tables.fixes[1] = fix("mobaail", "mobile", Fix.ALWAYS)
        assertEquals("naya mobile, kal", conversations(tables).withMyFixes("naya mobaail, kal"))
        assertEquals("nothing to fix", conversations(tables).withMyFixes("nothing to fix"))
        tables.fixes[1] = fix("mobaail", "mobile", Fix.SUGGEST)
        assertEquals("only a suggestion: left alone", "naya mobaail", conversations(tables).withMyFixes("naya mobaail"))
    }

    private companion object {
        /** A [T] whose every call fails the test: only what a test expects is implemented. */
        inline fun <reified T> unused(): T = Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, m, _ ->
            error("unexpected call: ${m.name}")
        } as T
    }
}
