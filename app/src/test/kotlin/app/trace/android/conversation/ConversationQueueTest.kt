package app.trace.android.conversation

import android.content.ContextWrapper
import app.trace.android.data.ConversationDao
import app.trace.android.data.ConversationSegment
import app.trace.android.data.Note
import app.trace.android.data.NoteType
import app.trace.android.reminders.ReminderStore
import app.trace.speech.ConversationEngine
import app.trace.speech.ConversationLanguage
import app.trace.speech.ConversationTranscript
import app.trace.speech.LabelledSegment
import app.trace.speech.SpeechModels
import java.io.File
import java.lang.reflect.Proxy
import java.util.Collections
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The queue of [Conversations] with a made-up engine and summariser and the notes in memory: a new recording pauses
 * the work instead of throwing it away (decision 861).
 */
class ConversationQueueTest {
    @get:Rule val folder = TemporaryFolder()

    /** Everything that happened, in order. */
    private val log: MutableList<String> = Collections.synchronizedList(ArrayList())

    private inner class Notes : ConversationDao by unused<ConversationDao>() {
        val notes = MutableStateFlow<Map<Long, Note>>(emptyMap())
        val lines = HashMap<Long, List<ConversationSegment>>()

        fun waiting(id: Long) {
            File(folder.root, "conv-$id.wav").writeBytes(ByteArray(44))
            notes.value += id to Note(id = id, text = "", createdAt = id, type = NoteType.CONVERSATION, audioFile = "conv-$id.wav", transcriptPending = true)
        }

        fun change(id: Long, new: (Note) -> Note) {
            notes.value[id]?.let { notes.value += id to new(it) }
        }

        private fun pending() = notes.value.values.filter { it.transcriptPending }.sortedBy { it.createdAt }
        override suspend fun pendingCount() = pending().size
        override suspend fun oldestPendingIn(languages: List<String>) = pending().firstOrNull()
        override suspend fun pendingLanguages() = listOf("hi")
        override suspend fun segments(noteId: Long) = lines[noteId].orEmpty()
        override fun observeNote(id: Long) = notes.map { it[id] }
        override suspend fun stopWaiting(noteId: Long) = change(noteId) { it.copy(transcriptPending = false) }
        override suspend fun failed(noteId: Long, message: String) {
            log += "failed $noteId"
            if (lines[noteId].isNullOrEmpty()) finish(noteId, message, emptyList()) else stopWaiting(noteId)
        }
        override suspend fun finish(noteId: Long, text: String, segments: List<ConversationSegment>) {
            log += "saved $noteId"
            lines[noteId] = segments
            change(noteId) { it.copy(text = text, transcriptPending = false, summary = null) }
        }
        override suspend fun newestUnsummarized(skip: List<Long>) =
            notes.value.values.filter { !it.transcriptPending && it.summary == null && it.id !in skip }.maxByOrNull { it.createdAt }
        override suspend fun unsummarizedCount(skip: List<Long>) = notes.value.values.count { !it.transcriptPending && it.summary == null && it.id !in skip }
        override suspend fun setSummary(id: Long, summary: String) {
            log += "summary $id"
            change(id) { it.copy(summary = summary) }
        }
    }

    /** Goes through 4 pieces per recording; [atPiece] runs inside each. */
    private var atPiece: suspend (note: String, piece: Int) -> Unit = { _, _ -> }
    private var hears: (note: String) -> Boolean = { true }

    private inner class Engine(override val language: ConversationLanguage) : ConversationEngine {
        override suspend fun transcribe(wav: File, me: FloatArray?, keep: File?, pause: suspend () -> Unit, onProgress: (Float) -> Unit) =
            withContext(Dispatchers.Default) {
                val note = wav.name.removePrefix("conv-").removeSuffix(".wav")
                assertEquals("$note.windows", keep!!.name)
                keep.parentFile!!.mkdirs()
                for (piece in 1..4) {
                    pause()
                    keep.writeText("$piece")
                    log += "piece $note.$piece"
                    atPiece(note, piece)
                }
                val words = (1..40).joinToString(" ") { "word" }
                ConversationTranscript(if (hears(note)) listOf(LabelledSegment(0.0, 5.0, 1, words)) else emptyList(), 1, 5.0, 1)
            }

        override suspend fun speakerPrints(wav: File, lines: List<Triple<Double, Double, Int>>) = emptyMap<Int, FloatArray>()
        override fun close() {
            log += "models closed"
        }
    }

    private var atSummary: suspend (nr: Int) -> Unit = {}
    private var summaryText = "They talked."
    private val people = FakePeople()

    @Volatile private var room = true
    @Volatile private var roomAtRest = false
    private val cutOffFile = Kept()

    private inner class Summaries(private val available: Boolean) : ConversationSummarizer {
        private var nr = 0
        override fun isAvailable() = available
        override fun hasRoom() = room
        override fun hasRoomAtRest() = roomAtRest
        override suspend fun summarize(segments: List<ConversationSegment>, onProgress: (Float) -> Unit, names: Map<Int, String>): String? {
            log += "summarising"
            atSummary(++nr)
            return summaryText
        }
    }

    private class Kept : ReminderStore.Storage {
        var text: String? = null
        override fun read() = text
        override fun write(text: String) { this.text = text }
    }

    private val redoFile = Kept()

    private val notes = Notes()
    private val models by lazy { SpeechModels(File(folder.root, "models")) }

    @Before
    fun modelsAreImported() = models.missingForConversationMode().forEach { it.parentFile!!.mkdirs(); it.writeText("x") }

    private fun conversations(hold: Long = 60_000, summaries: Boolean = false, load: (ConversationLanguage) -> ConversationEngine = { Engine(it) }) = Conversations(
        context = object : ContextWrapper(null) {
            override fun getNoBackupFilesDir() = File(folder.root, "no_backup")
        },
        audioDir = folder.root,
        dao = notes,
        models = models,
        voiceprint = VoiceprintStore(File(folder.root, "speaker")),
        summarizer = Summaries(summaries),
        people = people,
        loadEngine = { log += "models loaded"; load(it) },
        holdModelsMs = hold,
        redoStorage = redoFile,
        roomWaitMs = 300,
        roomCheckMs = 10,
        bookSummaryJob = { log += "job booked" },
        cutOffStorage = cutOffFile,
    )

    private suspend fun Conversations.work() =
        transcribePending(onModelsFailed = { log += "notice: models" }) { note, outcome -> log += "notice ${note.id}: $outcome" }

    private val kept get() = File(folder.root, "no_backup/transcribing").list().orEmpty().toList()

    private fun Conversations.record(on: Boolean) = setRecording(if (on) ConversationRecording.Active(1, 0, 0f, 10_000) else ConversationRecording.Idle)

    private fun test(block: suspend () -> Unit) = runBlocking { withTimeout(10_000) { block() } }

    @Test
    fun `the recovery at the start leaves a recording or import that has just begun alone`() = test {
        val conversations = conversations()
        val part = conversations.newRecordingFile(5_000).apply { writeText("audio") }
        conversations.recover()
        assertTrue(part.exists())
    }

    @Test
    fun `a short recording pauses the transcription, which goes on at the next piece`() = test {
        notes.waiting(1)
        val conversations = conversations()
        val paused = CompletableDeferred<Unit>()
        atPiece = { note, piece -> if (note == "1" && piece == 2) { conversations.record(true); paused.complete(Unit) } }
        withContext(Dispatchers.Default) {
            val work = launch { conversations.transcribePending() }
            paused.await()
            delay(100)
            assertEquals("piece 1.2", log.last()) // it waits
            assertTrue(work.isActive)
            notes.waiting(2) // the new recording, saved
            conversations.record(false)
        }
        assertEquals(
            listOf("models loaded") + (1..4).map { "piece 1.$it" } + "saved 1" + (1..4).map { "piece 2.$it" } + "saved 2" + "models closed",
            log,
        )
        assertEquals("nothing kept once saved", emptyList<String>(), kept)
    }

    @Test
    fun `during a long recording the models leave memory, and the finished parts are kept`() = test {
        notes.waiting(1)
        val conversations = conversations(hold = 50)
        var stopped = false
        atPiece = { _, piece -> if (piece == 2 && !stopped) { stopped = true; conversations.record(true) } }
        withContext(Dispatchers.Default) {
            val work = launch { conversations.transcribePending() }
            while ("models closed" !in log) delay(10)
            delay(50)
            assertEquals("nothing is loaded again while you record", "models closed", log.last())
            assertEquals(listOf("1.windows"), kept)
            assertTrue(work.isActive)
            conversations.record(false)
        }
        assertEquals(2, log.count { it == "models loaded" })
        assertEquals(1, log.count { it == "saved 1" })
        assertFalse(log.any { it.startsWith("failed") })
    }

    @Test
    fun `a stopped transcription keeps its finished parts and still waits`() = test {
        notes.waiting(1)
        val conversations = conversations()
        val reached = CompletableDeferred<Unit>()
        atPiece = { _, piece -> if (piece == 3) { reached.complete(Unit); delay(60_000) } }
        withContext(Dispatchers.Default) {
            val work = launch { conversations.transcribePending() }
            reached.await()
            work.cancelAndJoin()
        }
        assertEquals(listOf("1.windows"), kept)
        assertEquals(1, notes.pendingCount())
    }

    @Test
    fun `a recording stops a summary, is transcribed first, and then both get theirs`() = test {
        notes.waiting(1)
        val conversations = conversations(summaries = true)
        val writing = CompletableDeferred<Unit>()
        atSummary = { nr -> if (nr == 1) { writing.complete(Unit); delay(60_000) } }
        withContext(Dispatchers.Default) {
            launch { conversations.transcribePending() }
            writing.await()
            conversations.record(true)
            delay(100)
            assertEquals("the model isn't used while you record", "summarising", log.last())
            notes.waiting(2)
            conversations.record(false)
        }
        assertEquals(listOf("saved 1", "summarising", "saved 2", "summarising", "summary 2", "summarising", "summary 1"), log.filter { it.startsWith("s") })
        assertEquals(ConversationWork.Phase.IDLE, conversations.work.value.phase)
    }

    @Test
    fun `too little memory - the summary waits, and is written when there is room`() = test {
        notes.waiting(1)
        room = false
        val conversations = conversations(summaries = true)
        conversations.work()
        assertFalse("Gemma isn't loaded into a full memory", "summarising" in log)
        assertEquals(ConversationWork.Phase.IDLE, conversations.work.value.phase)
        room = true
        conversations.work() // Trace is opened again
        assertEquals("summary 1", log.last())
    }

    @Test
    fun `memory that comes free after a moment is enough`() = test {
        notes.waiting(1)
        room = false
        withContext(Dispatchers.Default) {
            launch { conversations(summaries = true).work() }
            while ("saved 1" !in log) delay(5)
            delay(50)
            room = true
        }
        assertEquals("summary 1", log.last())
    }

    @Test
    fun `the background job writes what the service had no memory for`() = test {
        notes.waiting(1)
        room = false
        val conversations = conversations(summaries = true)
        conversations.work()
        assertTrue("job booked" in log)
        assertFalse("still too little: try again later", conversations.summarizeInBackground())
        assertFalse("summarising" in log)
        room = true
        assertTrue(conversations.summarizeInBackground())
        assertEquals("summary 1", log.last())
        assertEquals(ConversationWork.Phase.IDLE, conversations.work.value.phase)
    }

    @Test
    fun `on a phone at rest the job does with less memory, the service doesn't`() = test {
        notes.waiting(1)
        room = false
        roomAtRest = true
        val conversations = conversations(summaries = true)
        conversations.work()
        assertFalse("summarising" in log)
        assertTrue(conversations.summarizeInBackground())
        assertEquals("summary 1", log.last())
    }

    @Test
    fun `closed by Android in the middle - the summary still waits, and the next job needs the usual memory`() = test {
        notes.waiting(1)
        room = false
        roomAtRest = true
        val conversations = conversations(summaries = true)
        conversations.work()
        var onDisk: String? = null
        atSummary = { onDisk = cutOffFile.text; error("ends here") }
        conversations.summarizeInBackground()
        cutOffFile.text = onDisk // a closed app cleans nothing up
        atSummary = {}
        log.clear()

        val next = conversations(summaries = true)
        assertFalse(next.summarizeInBackground())
        assertFalse("summarising" in log)
        room = true
        assertTrue("with the usual memory it is written", next.summarizeInBackground())
        assertTrue("summary 1" in log)

        notes.change(1) { it.copy(summary = null) }
        room = false
        assertFalse("one that went well doesn't make it forget", next.summarizeInBackground())
    }

    @Test
    fun `a summary that fails or stops for a recording is not a cut-off`() = test {
        summarised(1)
        notes.change(1) { it.copy(summary = null) }
        room = false
        roomAtRest = true
        val conversations = conversations(summaries = true)
        atSummary = { conversations.record(true); delay(60_000) }
        assertFalse(conversations.summarizeInBackground())
        conversations.record(false)
        atSummary = { error("Gemma failed") }
        conversations.summarizeInBackground()
        atSummary = {}
        assertTrue(conversations(summaries = true).summarizeInBackground())
        assertTrue("summary 1" in log)
    }

    @Test
    fun `no job is booked when nothing is left to summarise`() = test {
        conversations(summaries = true).work()
        assertFalse("job booked" in log)
    }

    @Test
    fun `the background job makes room for the service - Gemma and the speech models are never loaded together`() = test {
        summarised(1)
        notes.change(1) { it.copy(summary = null) }
        val conversations = conversations(summaries = true)
        val writing = CompletableDeferred<Unit>()
        atSummary = { nr -> if (nr == 1) { writing.complete(Unit); try { delay(60_000) } finally { log += "Gemma stopped" } } }
        withContext(Dispatchers.Default) {
            val job = async { conversations.summarizeInBackground() }
            writing.await()
            notes.waiting(2)
            conversations.work()
            job.await()
        }
        assertTrue(log.indexOf("Gemma stopped") in 0 until log.indexOf("models loaded"))
        assertTrue("summary 1" in log && "summary 2" in log)
    }

    /** Before the summary has done anything: the screen said "Writing a summary" for ever, and Trace started no more work. */
    @Test
    fun `a summary stopped before its first step leaves no work on the screen`() = test {
        summarised(1)
        notes.change(1) { it.copy(summary = null) }
        val conversations = conversations(summaries = true)
        atSummary = { delay(1) } // a stopped summary ends here, as Gemma's does
        coroutineScope {
            var service: Job? = null
            // The service comes at the very moment the job says it is writing.
            val screen = launch(Dispatchers.Unconfined) {
                conversations.work.collect {
                    if (it.phase == ConversationWork.Phase.SUMMARIZING && service == null) {
                        room = false
                        service = launch(Dispatchers.Unconfined) { conversations.work() }
                    }
                }
            }
            assertFalse(conversations.summarizeInBackground())
            service!!.join()
            assertEquals(ConversationWork.Phase.IDLE, conversations.work.value.phase)
            screen.cancel()
        }
    }

    @Test
    fun `the background job leaves the service alone and stops for a recording`() = test {
        notes.waiting(1)
        val conversations = conversations(summaries = true)
        val writing = CompletableDeferred<Unit>()
        atSummary = { nr -> if (nr == 1) { writing.complete(Unit); delay(100) } }
        withContext(Dispatchers.Default) {
            launch { conversations.work() }
            writing.await()
            assertFalse("the service has the queue", conversations.summarizeInBackground())
        }
        assertEquals(1, log.count { it == "summarising" })

        notes.change(1) { it.copy(summary = null) }
        val again = CompletableDeferred<Unit>()
        atSummary = { again.complete(Unit); delay(60_000) }
        withContext(Dispatchers.Default) {
            val job = async { conversations.summarizeInBackground() }
            again.await()
            conversations.record(true)
            assertFalse("some are left", job.await())
        }
    }

    private val told get() = log.filter { it.startsWith("notice") }

    @Test
    fun `you are told how each transcription ended`() = test {
        (1L..5L).forEach(notes::waiting)
        val earlier = ConversationSegment(id = 1, noteId = 4, startMs = 0, endMs = 5, speaker = 1, text = "the earlier line")
        notes.lines[4] = listOf(earlier)
        notes.lines[5] = listOf(earlier.copy(noteId = 5))
        hears = { it != "2" && it != "5" }
        atPiece = { note, _ -> if (note == "3" || note == "4") error("broken audio") }
        conversations().work()
        assertEquals(
            listOf("notice 1: READY", "notice 2: NOTHING_HEARD", "notice 3: FAILED", "notice 4: KEPT_EARLIER", "notice 5: KEPT_EARLIER"),
            told,
        )
        assertEquals(listOf(earlier), notes.lines[4])
        assertEquals("what worked of the failed ones stays", listOf("3.windows", "4.windows"), kept.sorted())
    }

    @Test
    fun `no notice for a conversation deleted meanwhile`() = test {
        notes.waiting(1)
        atPiece = { _, piece -> if (piece == 4) notes.notes.value = emptyMap() }
        conversations().work()
        assertEquals(emptyList<String>(), told)
    }

    @Test
    fun `models that don't load are told once, and the conversation waits`() = test {
        notes.waiting(1)
        notes.waiting(2)
        conversations(load = { error("broken model") }).work()
        assertEquals(listOf("notice: models"), told)
        assertEquals(2, notes.pendingCount())
    }

    /** A transcribed conversation with a summary, and the request "Redo summary" waiting (what redoSummary writes). */
    private fun summarised(id: Long) {
        notes.waiting(id)
        notes.change(id) { it.copy(transcriptPending = false, summary = "The old summary.") }
        notes.lines[id] = listOf(ConversationSegment(noteId = id, startMs = 0, endMs = 5, speaker = 1, text = (1..40).joinToString(" ") { "word" }))
        SummaryRedos(redoFile).ask(id)
    }

    private fun summaryOf(id: Long) = notes.notes.value[id]?.summary

    @Test
    fun `redo summary - the old one stays until the new one is there`() = test {
        summarised(1)
        var during: String? = null
        atSummary = { during = summaryOf(1) }
        conversations(summaries = true).work()
        assertEquals("The old summary.", during)
        assertEquals("They talked.", summaryOf(1))
        assertEquals("done once", 1, log.count { it == "summarising" })
        assertEquals("", redoFile.text)
    }

    @Test
    fun `a speaker named while the summary is being written has the new name in it`() = test {
        summarised(1)
        notes.lines[1] = notes.lines[1]!!.map { it.copy(id = 5, speaker = 2) }
        summaryText = "Speaker 2 talked."
        atSummary = { people.setPerson(1, 2, people.personNamed("Papa", 1).id) }
        conversations(summaries = true).work()
        assertEquals("Papa talked.", summaryOf(1))
    }

    @Test
    fun `redo summary that fails keeps the old one and is tried at the next start`() = test {
        summarised(1)
        atSummary = { error("the model failed") }
        conversations(summaries = true).work()
        assertEquals("The old summary.", summaryOf(1))
        atSummary = {}
        conversations(summaries = true).work() // the next start
        assertEquals("They talked.", summaryOf(1))
    }

    @Test
    fun `asked again while it was being written - written once more`() = test {
        summarised(1)
        atSummary = { nr -> if (nr == 1) SummaryRedos(redoFile).ask(1) }
        conversations(summaries = true).work()
        assertEquals(2, log.count { it == "summarising" })
    }

    @Test
    fun `a request for a deleted conversation is forgotten`() = test {
        SummaryRedos(redoFile).ask(9)
        conversations(summaries = true).work()
        assertEquals("", redoFile.text)
        assertFalse("summarising" in log)
    }

    private companion object {
        /** A [T] whose every call fails the test: only what a test expects is implemented. */
        inline fun <reified T> unused(): T = Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, m, _ ->
            error("unexpected call: ${m.name}")
        } as T
    }
}
