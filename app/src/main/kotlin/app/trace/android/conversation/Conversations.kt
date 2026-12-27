package app.trace.android.conversation

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import app.trace.android.TraceApplication
import androidx.core.content.ContextCompat
import app.trace.ai.summary.ConversationSummaryWriter
import app.trace.android.correction.Checked
import app.trace.android.correction.FixContext
import app.trace.android.correction.LineCorrection
import app.trace.android.correction.LineDiff
import app.trace.android.data.ConversationDao
import app.trace.android.data.CorrectionDao
import app.trace.android.data.CorrectionEvent
import app.trace.android.data.DeletedNotes
import app.trace.android.data.Fix
import app.trace.android.data.ConversationSpeaker
import app.trace.android.data.PeopleDao
import app.trace.android.data.Person
import app.trace.android.data.Bookmark
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import app.trace.android.reminders.ReminderStore
import app.trace.android.voice.RecordingFile
import app.trace.speech.SpeakerLabels
import app.trace.speech.Voiceprints
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Job
import app.trace.android.data.ConversationSegment
import app.trace.android.data.Note
import app.trace.android.data.NoteType
import app.trace.android.errors.ErrorLog
import app.trace.android.voice.Wav
import app.trace.speech.ConversationEngine
import app.trace.speech.ConversationLanguage
import app.trace.speech.ConversationTranscriber
import app.trace.speech.HindiText
import app.trace.speech.Romanizer
import app.trace.speech.SpeechModels
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

/** What the conversation recorder is doing (shown on the screens and in the notification). */
sealed interface ConversationRecording {
    data object Idle : ConversationRecording
    /** [maxMs]: when it stops by itself (3 hours, or less when the phone is nearly full, decision 824). */
    data class Active(val startedAt: Long, val elapsedMs: Long, val level: Float, val maxMs: Long) : ConversationRecording
}

/**
 * What the background work (import, transcription) is doing.
 * [message]: why it failed, for IMPORT_FAILED (shown on the screen, because the
 * notification may be hidden when notifications aren't allowed).
 */
data class ConversationWork(
    val phase: Phase = Phase.IDLE,
    val progress: Float? = null,
    val noteId: Long? = null,
    val message: String? = null,
) {
    enum class Phase { IDLE, IMPORTING, IMPORT_FAILED, LOADING_MODELS, TRANSCRIBING, MODELS_MISSING, MODEL_FAILED, SUMMARIZING }
}

/**
 * Progress rounded down to whole percent (0.4567 → 0.45). The decoder reports
 * after every packet, hundreds of times a second; StateFlow skips a value equal
 * to the last one, so rounding means the screens and the notification update at
 * most 100 times per job. Unrounded, Android dropped most notification updates
 * ("rate limit exceeded") and the screen redrew constantly.
 */
internal fun wholePercent(p: Float): Float = (p.coerceIn(0f, 1f) * 100).toInt() / 100f

/**
 * Conversation mode's app-wide hub: recording files, the transcription queue,
 * your voiceprint, and the state the screens show. One per app process
 * (TraceApplication.conversations). The long-running parts happen inside
 * [ConversationService], a foreground service, so they carry on with the
 * screen off (DECISIONS.md #57, #59).
 *
 * Files: `files/voice/conv-<start ms>.wav` (same folder as voice notes, so the
 * existing backup and unused-file clean-up cover them), `.part` while recording.
 * The queue is the database: CONVERSATION notes with transcriptPending = 1.
 */
class Conversations(
    private val context: Context,
    val audioDir: File,
    private val dao: ConversationDao,
    private val models: SpeechModels,
    val voiceprint: VoiceprintStore,
    private val summarizer: ConversationSummarizer = NoSummary,
    private val corrections: CorrectionDao? = null,
    /** Where "Suggested reminders" found after each summary go (decision 380); null in tests. */
    private val todos: app.trace.android.reminders.SuggestedTodoStore? = null,
    /** Speakers' names, people and ★ moments (database version 12, decision 390); null in tests. */
    private val people: PeopleDao? = null,
    /** Where edits run ([write]), so leaving the screen never stops one halfway; null = the caller's own. */
    private val scope: CoroutineScope? = null,
    /** Loads the speech models of a recording type; replaced in tests. */
    private val loadEngine: suspend (ConversationLanguage) -> ConversationEngine = { ConversationTranscriber.load(models, it, ownDecoder = true) },
    /** How long a paused transcription keeps its models in memory while you record ([HOLD_MODELS_MS]); shorter in tests. */
    private val holdModelsMs: Long = HOLD_MODELS_MS,
    /** How long, and how often, a summary looks for enough free memory ([ROOM_WAIT_MS]); shorter in tests. */
    private val roomWaitMs: Long = ROOM_WAIT_MS,
    private val roomCheckMs: Long = ROOM_CHECK_MS,
    /** Where "Redo summary" requests wait; null = this class's own settings file. */
    redoStorage: ReminderStore.Storage? = null,
    /** Books the job that writes summaries while Trace isn't open ([SummaryJob], decision 964). */
    private val bookSummaryJob: () -> Unit = {},
    /** Where that job marks the summary it is writing ([CutOffs]); null = this class's own settings file. */
    cutOffStorage: ReminderStore.Storage? = null,
) {
    private val _recording = MutableStateFlow<ConversationRecording>(ConversationRecording.Idle)
    val recording: StateFlow<ConversationRecording> = _recording.asStateFlow()

    private val _work = MutableStateFlow(ConversationWork())
    val work: StateFlow<ConversationWork> = _work.asStateFlow()

    fun observePending(): Flow<Int> = dao.observePending()

    /** Finished parts of transcriptions that aren't done yet (decision 860). */
    private val kept by lazy { KeptTranscriptions(File(context.noBackupFilesDir, KeptTranscriptions.DIR)) }

    private suspend fun cleanKept() = kept.clean { id ->
        dao.observeNote(id).first()?.audioFile?.let { File(audioDir, it).isFile } == true
    }

    private val prefs by lazy { context.getSharedPreferences("conversations", Context.MODE_PRIVATE) }

    private val redos by lazy {
        SummaryRedos(
            redoStorage ?: object : ReminderStore.Storage {
                override fun read(): String? = prefs.getString("redo_summary", null)
                override fun write(text: String) = prefs.edit().putString("redo_summary", text).apply()
            },
        )
    }

    /** The recording type chosen last on the Conversation mode screen (Hindi until changed). */
    var lastLanguage: ConversationLanguage
        get() = ConversationLanguage.fromCode(prefs.getString("language", null))
        set(value) = prefs.edit().putString("language", value.code).apply()

    fun observeSegments(noteId: Long): Flow<List<ConversationSegment>> = dao.observeSegments(noteId)

    fun observeNote(noteId: Long): Flow<Note?> = dao.observeNote(noteId)

    /** True if a speech model needed for this recording type isn't imported yet. */
    fun modelsMissing(language: ConversationLanguage = ConversationLanguage.HINDI): Boolean =
        models.missingForConversationMode(language).isNotEmpty()

    /** True if conversations wait for a transcript but the models of none of their types are there. */
    private suspend fun nothingTranscribable(): Boolean =
        dao.pendingLanguages().none { !modelsMissing(ConversationLanguage.fromCode(it)) }

    fun enrollmentModelMissing(): Boolean = models.missingForEnrollment().isNotEmpty()

    /** Whether English summaries can be written (the Gemma model is imported). */
    fun summariesAvailable(): Boolean = summarizer.isAvailable()

    /**
     * Conversations whose summary failed in this run of the app: not tried again
     * until the next start, so a model that keeps failing doesn't loop.
     */
    private val _summaryFailed = MutableStateFlow<Set<Long>>(emptySet())
    private val summaryFailed: Set<Long> get() = _summaryFailed.value

    /** The same for the screen: it says so instead of "will be written" (decision 915). */
    val failedSummaries: StateFlow<Set<Long>> = _summaryFailed.asStateFlow()

    /** Transcribed conversations still waiting for a summary (a first or a new one) that can be written now. */
    private suspend fun summariesWaiting(): Int =
        if (!summarizer.isAvailable()) 0 else dao.unsummarizedCount(summaryFailed.toList()) + redos.all().keys.count { it !in summaryFailed }

    /** The next conversation whose summary you want written again, or null. */
    private suspend fun nextRedo(): Note? {
        for ((id, askedAt) in redos.all().entries.sortedBy { it.value }) {
            if (id in summaryFailed) continue
            val note = dao.observeNote(id).first()
            // Without a summary (transcribed again meanwhile), it's in the normal queue already.
            if (note?.summary != null && !note.transcriptPending) return note
            redos.done(id, askedAt)
        }
        return null
    }

    // ---- Commands from the screens: each starts the service, which does the work ----

    fun startRecording(language: ConversationLanguage = ConversationLanguage.HINDI) =
        send(ConversationService.ACTION_RECORD) { putExtra(ConversationService.EXTRA_LANGUAGE, language.code) }

    fun stopRecording() = send(ConversationService.ACTION_STOP)

    fun importAudio(uri: Uri, language: ConversationLanguage = ConversationLanguage.HINDI) {
        // Shown at once, so the screen answers the pick even before the service starts.
        _work.value = ConversationWork(ConversationWork.Phase.IMPORTING)
        val started = send(ConversationService.ACTION_IMPORT) {
            data = uri
            putExtra(ConversationService.EXTRA_LANGUAGE, language.code)
            // Hands our temporary read access to the picked file on to the service.
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        if (!started) importFailed("Android didn't let Trace start the import. Try again with Trace open.")
    }

    /** Shows why an import failed on the Conversation mode screen, until dismissed or the next work starts. */
    internal fun importFailed(message: String) {
        _work.value = ConversationWork(ConversationWork.Phase.IMPORT_FAILED, message = message)
    }

    /** The screen's OK on a failure message. */
    fun dismissWorkMessage() {
        if (_work.value.phase == ConversationWork.Phase.IMPORT_FAILED) _work.value = ConversationWork()
    }

    private val cutOffs by lazy {
        CutOffs(
            cutOffStorage ?: object : ReminderStore.Storage {
                override fun read(): String? = prefs.getString("summary_job_cut_off", null)
                // commit, not apply: it must be on disk before Gemma loads.
                override fun write(text: String) { prefs.edit().putString("summary_job_cut_off", text).commit() }
            },
        )
    }

    /** Transcribes waiting conversations. Starts the service (and its notification) even if none wait. */
    fun kick() = send(ConversationService.ACTION_PROCESS)

    /**
     * Called whenever Trace comes on screen: starts the service only if a
     * conversation is waiting (and the models are there), so opening Trace
     * doesn't flash a notification for nothing.
     */
    suspend fun kickIfPending() {
        if (_recording.value is ConversationRecording.Active) return
        // The background job is writing summaries: it goes on, unless something wants its transcript.
        if (inBackground && (dao.pendingCount() == 0 || nothingTranscribable())) return
        if (!inBackground && _work.value.phase in setOf(ConversationWork.Phase.TRANSCRIBING, ConversationWork.Phase.LOADING_MODELS, ConversationWork.Phase.IMPORTING, ConversationWork.Phase.SUMMARIZING)) return
        cleanKept()
        if (dao.pendingCount() == 0) {
            // Nothing to transcribe; maybe summaries to write (e.g. Gemma was just imported).
            if (summariesWaiting() > 0) kick()
            return
        }
        if (nothingTranscribable()) {
            _work.value = ConversationWork(ConversationWork.Phase.MODELS_MISSING)
            if (summariesWaiting() > 0) kick() // summaries don't need the speech models
            return
        }
        kick()
    }

    private fun send(action: String, configure: Intent.() -> Unit = {}): Boolean = try {
        Log.i(TAG, "Starting the conversation service: $action")
        // startForegroundService: the service promises to show its notification
        // within a few seconds. Allowed while Trace is on screen, or from the
        // notification's own Stop button.
        ContextCompat.startForegroundService(context, Intent(context, ConversationService::class.java).setAction(action).apply(configure))
        true
    } catch (e: IllegalStateException) {
        // Android refuses to start foreground services for apps in the background
        // (ForegroundServiceStartNotAllowedException). Waiting work starts next
        // time Trace is opened.
        Log.w(TAG, "Couldn't start the conversation service ($action)", e)
        false
    }

    // ---- Used by the service ----

    internal fun setRecording(state: ConversationRecording) {
        _recording.value = state
        // Gemma holds 3 GB: a summary makes room and is written again afterwards. A transcription only pauses.
        if (state is ConversationRecording.Active) summarizing?.cancel()
    }

    /** The summary being written now, so a new recording can stop it. */
    @Volatile
    private var summarizing: Job? = null

    // ---- The service and the background job never work at the same time (decision 964) ----

    private val queue = Mutex()

    /** Calls of [transcribePending] waiting for [queue]: the background job makes room for them. */
    private val serviceWaits = AtomicInteger()

    /** [queue] is held by [summarizeInBackground]. */
    @Volatile
    private var inBackground = false

    // ---- A recording comes first: the background work waits for it (decision 861) ----

    /** A pause became so long that the speech models left memory; the finished windows are kept. */
    private class SetAside : Exception()

    /** Waits until no recording runs. True if it had to wait. */
    private suspend fun waitWhileRecording(): Boolean {
        if (_recording.value !is ConversationRecording.Active) return false
        _recording.first { it !is ConversationRecording.Active }
        return true
    }

    /** Between two pieces of a transcription: waits for a recording, with the models ready at first. */
    private suspend fun pauseForRecording() {
        if (_recording.value !is ConversationRecording.Active) return
        Log.i(TAG, "Transcription paused for a recording")
        withTimeoutOrNull(holdModelsMs) { waitWhileRecording() } ?: throw SetAside()
        Log.i(TAG, "Transcription goes on")
    }

    internal fun setWork(work: ConversationWork) {
        _work.value = work
    }

    /** Files being recorded or imported since Trace started: not cut off, whatever [recover] thinks. */
    private val ofThisRun = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** The type travels in the file name (see [recordingName]), so [finish] and crash recovery know it. */
    fun newRecordingFile(startedAt: Long, language: ConversationLanguage = ConversationLanguage.HINDI): File {
        audioDir.mkdirs()
        val name = recordingName(startedAt, language) + PART
        ofThisRun += name
        return File(audioDir, name)
    }

    /** Turns a finished recording (or decoded import) into a waiting CONVERSATION note. Null if too short. */
    suspend fun finish(part: File, durationMs: Long, createdAt: Long): Note? {
        if (durationMs < MIN_DURATION_MS) {
            part.delete()
            return null
        }
        val done = File(audioDir, part.name.removeSuffix(PART))
        val note = Note(
            text = "",
            createdAt = createdAt,
            type = NoteType.CONVERSATION,
            audioFile = done.name,
            audioDurationMs = durationMs,
            transcriptPending = true,
            // null for Hindi, as every conversation before database version 7.
            language = languageOf(done.name).takeIf { it != ConversationLanguage.HINDI }?.code,
        )
        // null = no note was made; the .part file is still there and is recovered at the next start.
        return RecordingFile.keep(part, done) { note.copy(id = dao.insert(note)) }
    }

    /** At app start: conversations cut off by a crash become notes (like voice notes, DECISIONS.md #33). */
    suspend fun recover() {
        val parts = audioDir.listFiles()?.filter { it.name.startsWith(PREFIX) && it.name.endsWith(PART) }.orEmpty()
        for (part in parts) {
            if (part.name in ofThisRun) continue // being recorded or imported right now: Trace was opened for it
            Log.i(TAG, "Recovering cut-off conversation ${part.name}")
            val startedAt = startTimeOf(part.name) ?: part.lastModified()
            finish(part, Wav.repair(part), startedAt)
        }
        cleanKept()
    }

    /**
     * The service's job: transcribe every waiting conversation, then write the
     * English summaries still missing, one conversation at a time. Between two
     * summaries, a conversation that started waiting meanwhile (a new recording,
     * "Transcribe again") is transcribed first. Speech models and Gemma are never
     * loaded at the same time by this (DECISIONS.md #111).
     *
     * [onTranscript] and [onModelsFailed] hear how it went, for the notices (decision 863).
     */
    suspend fun transcribePending(onModelsFailed: () -> Unit = {}, onTranscript: (Note, TranscriptOutcome) -> Unit = { _, _ -> }) {
        serviceWaits.incrementAndGet()
        try {
            if (inBackground) summarizing?.cancel() // written again below
            queue.lock()
        } finally {
            serviceWaits.decrementAndGet()
        }
        try {
            workThroughQueue(onModelsFailed, onTranscript)
        } finally {
            queue.unlock()
        }
    }

    /**
     * The background job's part: writes the summaries still missing, never a transcript (the speech models need the
     * service). Stops for a recording and for the service. False = something is left, try again later.
     */
    suspend fun summarizeInBackground(): Boolean {
        if (!queue.tryLock()) return false // the service is at work; the job looks again in case Android ends it
        try {
            inBackground = true
            while (serviceWaits.get() == 0 && _recording.value !is ConversationRecording.Active) {
                if (!summarizeNext(roomWaitMs = 0)) break
            }
            return !summarizer.isAvailable() || summariesWaiting() == 0
        } finally {
            inBackground = false
            queue.unlock()
        }
    }

    private suspend fun workThroughQueue(onModelsFailed: () -> Unit, onTranscript: (Note, TranscriptOutcome) -> Unit) {
        transcribeWaiting(onModelsFailed, onTranscript)
        // Booked before the first summary, not after a failure: Android may close Trace while Gemma loads.
        if (summarizer.isAvailable() && summariesWaiting() > 0) bookSummaryJob()
        var waiting = dao.pendingCount() // left after transcribing = models missing or failed
        while (summarizeNext()) {
            val now = dao.pendingCount()
            if (now > waiting) transcribeWaiting(onModelsFailed, onTranscript)
            waiting = dao.pendingCount()
        }
    }

    /**
     * Transcribes every waiting conversation whose models are imported, oldest
     * first. One engine is kept loaded and reused while the recording type stays
     * the same, and swapped (old one closed first: each holds several hundred MB)
     * when the next conversation is of the other type. Conversations of a type
     * whose model is missing are skipped and keep waiting (DECISIONS.md #148).
     */
    private suspend fun transcribeWaiting(onModelsFailed: () -> Unit, onTranscript: (Note, TranscriptOutcome) -> Unit) {
        if (dao.pendingCount() == 0) return
        // Not for a conversation deleted meanwhile.
        suspend fun tell(note: Note, outcome: TranscriptOutcome) {
            if (dao.observeNote(note.id).first() != null) onTranscript(note, outcome)
        }
        val usable = ConversationLanguage.entries.filterNot { modelsMissing(it) }.map { it.code }
        if (usable.isEmpty() || dao.oldestPendingIn(usable) == null) {
            _work.value = ConversationWork(ConversationWork.Phase.MODELS_MISSING)
            return
        }
        var engine: ConversationEngine? = null
        try {
            val me = voiceprint.load()
            while (true) {
                if (_recording.value is ConversationRecording.Active) {
                    engine?.close()
                    engine = null
                    waitWhileRecording()
                }
                val note = dao.oldestPendingIn(usable) ?: break
                val language = ConversationLanguage.fromCode(note.language)
                if (engine?.language != language) {
                    engine?.close()
                    engine = null
                    _work.value = ConversationWork(ConversationWork.Phase.LOADING_MODELS)
                    engine = try {
                        loadEngine(language)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e(TAG, "Loading the conversation models ($language) failed", e)
                        ErrorLog.caught(ErrorLog.Feature.CONVERSATION_MODEL_LOAD, e)
                        _work.value = ConversationWork(ConversationWork.Phase.MODEL_FAILED)
                        onModelsFailed()
                        return
                    }
                }
                val current = checkNotNull(engine)
                _work.value = ConversationWork(ConversationWork.Phase.TRANSCRIBING, 0f, note.id)
                var saved = false
                try {
                    val file = File(audioDir, checkNotNull(note.audioFile) { "Conversation without audio" })
                    val result = current.transcribe(file, me, keep = kept.fileFor(note.id), pause = ::pauseForRecording) { p ->
                        _work.value = ConversationWork(ConversationWork.Phase.TRANSCRIBING, wholePercent(p), note.id)
                    }
                    // Your fix list goes into the new transcript right away (decision 164).
                    // A second run ("Transcribe again", new speaker labels) keeps your corrections (decision 168).
                    // A line cut differently this time gets its correction shared out or joined (decision 247).
                    val old = dao.segments(note.id)
                    if (result.segments.isEmpty() && old.isNotEmpty()) {
                        // Heard nothing this time: the earlier lines are better than none (decision 801).
                        Log.w(TAG, "Conversation ${note.id}: the new run heard no speech; keeping the ${old.size} old lines")
                        dao.stopWaiting(note.id)
                        kept.delete(note.id)
                        tell(note, TranscriptOutcome.KEPT_EARLIER)
                        continue
                    }
                    // Named speakers' new numbers, so a line you gave to someone ("Who said this?", a "name:-" split)
                    // stays theirs when the new run numbers them differently (decision 635).
                    val fresh = withFixes(ConversationText.toRows(result.segments))
                    val named = people?.speakers(note.id).orEmpty().filter { it.personId != null }.map { it.speaker }.toSet()
                    val speakerMap = if (named.isEmpty()) emptyMap() else SpeakerNames.numbers(old, fresh, named)
                    val (placed, notPlaced) = LineCorrection.carryOver(old, fresh, ConversationText::romanLine, speakerMap)
                    // Lines you said are right keep the words you confirmed (decision 912).
                    val rows = Checked.carryOver(old, checkedLines(note.id, old), placed, ConversationText::romanLine)
                    if (notPlaced > 0) Log.i(TAG, "Conversation ${note.id}: $notPlaced corrections didn't match a new line (shown as not placed)")
                    Log.i(TAG, "Conversation ${note.id}: ${result.audioSeconds.toInt()} s in ${result.processingMillis} ms, ${result.speakers} speakers")
                    // Names you gave follow their voices to the new speaker numbers (decision 392).
                    val speakers = carriedSpeakers(note.id, old, rows)
                    val names = speakers.mapNotNull { r -> r.personId?.let { id -> people?.person(id)?.let { r.speaker to it.name } } }.toMap()
                    dao.finish(note.id, ConversationText.noteText(rows, names), rows) // the summary comes after all transcripts
                    saved = true
                    kept.delete(note.id)
                    tell(note, if (rows.isEmpty()) TranscriptOutcome.NOTHING_HEARD else TranscriptOutcome.READY)
                    people?.replaceSpeakers(note.id, speakers)
                    storeSpeakerPrints(note.id, rows) { lines -> current.speakerPrints(file, lines) }
                } catch (e: CancellationException) {
                    throw e // service stopped (e.g. the time limit): stays pending, goes on after the last kept part
                } catch (e: SetAside) {
                    // A long recording: the top of the loop frees the models and waits, then goes on after the last kept part.
                    Log.i(TAG, "Conversation ${note.id}: set aside until the recording ends")
                    _work.value = ConversationWork()
                } catch (e: Exception) {
                    Log.e(TAG, "Transcribing conversation ${note.id} failed", e)
                    ErrorLog.caught(ErrorLog.Feature.CONVERSATION_TRANSCRIPTION, e)
                    // The lines of an earlier transcript stay (decision 801). So do the parts that worked: "Transcribe
                    // again" goes on after them (decision 860).
                    val hadLines = dao.segments(note.id).isNotEmpty()
                    dao.failed(note.id, "${ConversationText.FAILED_PREFIX} ${e.message ?: e.javaClass.simpleName})")
                    if (!saved) tell(note, if (hadLines) TranscriptOutcome.KEPT_EARLIER else TranscriptOutcome.FAILED)
                }
            }
            // Some may still wait for a model that isn't imported (the other recording type).
            _work.value = ConversationWork(if (dao.pendingCount() > 0) ConversationWork.Phase.MODELS_MISSING else ConversationWork.Phase.IDLE)
        } finally {
            engine?.close()
            if (_work.value.phase == ConversationWork.Phase.TRANSCRIBING || _work.value.phase == ConversationWork.Phase.LOADING_MODELS) {
                _work.value = ConversationWork()
            }
        }
    }

    /**
     * Writes the summary of the newest conversation that lacks one. Returns false
     * when there's nothing (more) to do, or no Gemma.
     *
     * "" is stored for conversations with nothing to summarise (no speech, a
     * failed transcript, under 30 words), so they aren't picked again.
     */
    private suspend fun summarizeNext(roomWaitMs: Long = this.roomWaitMs): Boolean {
        if (!summarizer.isAvailable()) return false
        if (waitWhileRecording()) return true // first see if the new recording wants its transcript
        val note = nextRedo() ?: dao.newestUnsummarized(summaryFailed.toList()) ?: return false // you're waiting for a redo
        val askedAt = redos.all()[note.id]
        val segments = dao.segments(note.id)
        val names = namesOf(note.id)
        if (!ConversationSummaryWriter.worthSummarizing(ConversationSummaryText.turns(segments, names))) {
            dao.setSummary(note.id, "")
            redos.done(note.id, askedAt)
            return true
        }
        if (!waitForRoom(roomWaitMs)) return false // written by the background job, or when Trace is next opened ([kickIfPending])
        // Keep a failure message (speech models missing) on screen once the summary is done.
        val before = _work.value.takeIf { it.phase == ConversationWork.Phase.MODELS_MISSING || it.phase == ConversationWork.Phase.MODEL_FAILED }
        if (_recording.value is ConversationRecording.Active) return true // started meanwhile
        // A job of its own: a new recording stops this summary, not the whole queue.
        coroutineScope {
            summarizing = launch { writeSummary(note, segments, names, before, askedAt) }
            if (inBackground && serviceWaits.get() > 0) summarizing?.cancel() // the service came at this very moment
        }
        summarizing = null
        return true
    }

    /**
     * Gemma needs about 3 GB. Too little free (often only for a moment, right after the speech models left): waits a few
     * minutes for it. False = still too little. A recording that starts meanwhile ends the wait; the caller sees it.
     */
    private suspend fun waitForRoom(waitMs: Long): Boolean = hasRoom() || withTimeoutOrNull(waitMs) {
        while (!hasRoom() && _recording.value !is ConversationRecording.Active) delay(roomCheckMs)
        true
    } ?: false

    /** The background job may do with less while nobody uses the phone, unless it was cut off lately (decision 958). */
    private fun hasRoom(): Boolean = summarizer.hasRoom() ||
        (inBackground && !cutOffs.recently().also { if (it) Log.i(TAG, "Summary job: cut off lately, so it needs the usual memory") } && summarizer.hasRoomAtRest())

    private suspend fun writeSummary(note: Note, segments: List<ConversationSegment>, names: Map<Int, String>, before: ConversationWork?, askedAt: Long?) {
        val job = inBackground
        try {
            // Here, not before the launch: a job stopped before its first step never gets to the finally below.
            _work.value = ConversationWork(ConversationWork.Phase.SUMMARIZING, 0f, note.id)
            if (job) cutOffs.begin()
            // holding: Gemma stays loaded from the summary through the to-do pass (one load, not two).
            summarizer.holding {
                val started = System.currentTimeMillis()
                val written = summarizer.summarize(segments, { p ->
                    _work.value = ConversationWork(ConversationWork.Phase.SUMMARIZING, wholePercent(p), note.id)
                }, names)
                // It takes minutes: speakers you named or merged meanwhile get their new names in it.
                val summary = written?.let { SpeakerNames.relabel(it, SpeakerNames.newLabels(segments, names, dao.segments(note.id), namesOf(note.id))) }
                if (summary.isNullOrBlank()) {
                    _summaryFailed.update { it + note.id }
                } else {
                    dao.setSummary(note.id, summary)
                    redos.done(note.id, askedAt)
                    todos?.clearFound(note.id) // the old summary's suggestions; the ones you closed stay closed
                    Log.i(TAG, "Conversation ${note.id}: summary of ${summary.length} chars in ${System.currentTimeMillis() - started} ms")
                    findTodos(note.id, note.createdAt, summary)
                }
            }
        } catch (e: CancellationException) {
            throw e // a new recording, or the service stopped: it's written later
        } catch (e: Throwable) {
            // Throwable: a native model failure can surface as an Error; it must not crash Trace.
            Log.e(TAG, "Summarizing conversation ${note.id} failed", e)
            ErrorLog.caught(ErrorLog.Feature.SUMMARY, e)
            _summaryFailed.update { it + note.id }
        } finally {
            if (job) cutOffs.end()
            _work.value = before ?: ConversationWork()
        }
    }

    /**
     * Runs the transcription again (e.g. after enrolling your voice). The old text
     * stays until the new one is ready. With [language], as that recording type
     * instead ("Transcribe again as English meeting", DECISIONS.md #148).
     */
    suspend fun retranscribe(noteId: Long, language: ConversationLanguage? = null) = write {
        if (language == null) dao.markPending(noteId) else dao.markPendingAs(noteId, language.code)
        kick()
    }

    /**
     * A conversation's text as the model heard it, without your corrections
     * or the fix list (the Markdown export's "What the model heard", decision
     * 175). Null when nothing in it was changed: its note text is that already.
     */
    suspend fun modelNoteText(noteId: Long): String? {
        val segments = dao.segments(noteId)
        if (segments.none { it.correctedText != null || it.correctedSpeaker != null }) return null
        return ConversationText.noteText(segments.map { it.copy(correctedText = null, correctedBy = null, correctedSpeaker = null) }, namesOf(noteId))
    }

    /**
     * Writes the summary again from the lines as they are now, with your
     * corrections (decision 174), in the background by the same queue as new
     * summaries. The old one and its suggestions stay until it's there (decision 864).
     */
    suspend fun redoSummary(noteId: Long) = write {
        _summaryFailed.update { it - noteId }
        redos.ask(noteId)
        kick()
    }

    /**
     * "Suggested reminders" for one summary (decisions 380-381). A failure only means no suggestions: the
     * summary is already saved. Not a CancellationException, which must pass (service stopping).
     */
    private suspend fun findTodos(noteId: Long, createdAt: Long, summary: String) {
        val store = todos ?: return
        try {
            val started = System.currentTimeMillis()
            val items = summarizer.findTodos(summary)
            store.found(noteId, createdAt, items)
            Log.i(TAG, "Conversation $noteId: ${items.size} suggested reminders in ${System.currentTimeMillis() - started} ms")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.e(TAG, "Finding tasks in conversation $noteId failed", e)
        }
    }

    /**
     * "Look for reminders" on a conversation summarised before this feature (decision 382): on demand only,
     * because Gemma takes ~30 s to load and ~3 GB while it runs.
     */
    suspend fun findTodosNow(noteId: Long) {
        val note = dao.observeNote(noteId).first() ?: return
        val summary = note.summary?.takeIf { it.isNotBlank() } ?: return
        summarizer.holding { findTodos(note.id, note.createdAt, summary) }
    }

    // ---- Correcting transcripts (database version 8, decisions 161–165) ----

    /** Your fix list, newest first. */
    fun observeFixes(): Flow<List<Fix>> = corrections?.observeFixes() ?: kotlinx.coroutines.flow.flowOf(emptyList())

    /**
     * One thing a correction taught: shown on the "Learned" card, where you can change [mode] or remove it.
     * [onlyNear]: the fix changes its word only next to these words (decision 510), because [kept] lines of yours
     * keep the word as it is, or the model writes it in [seenElsewhere] other lines. Null: it applies everywhere.
     */
    data class Learned(
        val fixId: Long,
        val fromText: String,
        val toText: String,
        val mode: String,
        val seenElsewhere: Int = 0,
        val onlyNear: List<String>? = null,
        val kept: Int = 0,
    )

    /**
     * What "Always fix this" would do, shown before it does it (decision 173):
     * how many lines in how many conversations it changes, and some of them
     * as they would read. Lines you corrected yourself are never changed.
     */
    data class FixPreview(
        val fixId: Long,
        val fromText: String,
        val toText: String,
        /** Lines as they would read, word by word: the changed words marked old and new (decision 565). */
        val samples: List<List<LineDiff.Piece>>,
        val lines: Int,
        val conversations: Int,
        val everyday: Boolean = false,
        /** What confirming sets: [Fix.ALWAYS], or [Fix.EVERYWHERE] when you kept the word in your own lines (decision 512). */
        val mode: String = Fix.ALWAYS,
        /** In how many lines you corrected yourself you kept the word as the model wrote it. */
        val kept: Int = 0,
    )

    /**
     * Works out [FixPreview] for [fixId], or null when the fix is gone. All of it runs off the main thread: it reads
     * every line of every conversation, which took a few seconds on the phone. The dialog opens before this
     * finishes and shows "Finding the lines…" meanwhile (decision 564).
     */
    suspend fun previewAlways(fixId: Long): FixPreview? = withContext(Dispatchers.Default) {
        val dao = corrections ?: return@withContext null
        val fix = dao.fix(fixId) ?: return@withContext null
        val others = dao.fixes().filter { it.id != fixId }
        val all = dao.conversationIds().associateWith { dao.segments(it) }
        val checked = all.flatMap { (id, segments) -> checkedLines(id, segments) }.toSet()
        // An everyday word (common, or written by the model in several lines) shows EVERY line it would change, not a
        // sample: one wrong "Always" on such a word damages every conversation and every search for it (decision 246).
        val commonWords = LineCorrection.isEveryday(fix.fromText)
        val context = fixContext()
        // Confirming a word you kept in your own lines fixes it everywhere anyway, so it needs its own mode (decision 512).
        val kept = context.keptByYou(fix)
        val target = if (kept >= FixContext.KEPT_AGAINST_ALWAYS) Fix.EVERYWHERE else Fix.ALWAYS
        val samples = ArrayList<Pair<String, String>>()
        var lines = 0
        val conversations = HashSet<Long>()
        for ((id, segments) in all) for (s in segments) {
            if (s.correctedBy == ConversationSegment.BY_YOU || s.id in checked) continue
            val model = modelRoman(s)
            val without = LineCorrection.applyFixes(model, others, context, s.id) ?: model
            val with = LineCorrection.applyFixes(model, others + fix.copy(mode = target), context, s.id) ?: model
            if (with != without) {
                lines++
                conversations += id
                samples += without to with
            }
        }
        // A word you kept yourself is a real word too: every line is listed (decision 512).
        val everyday = commonWords || lines >= REAL_WORD_LINES || kept > 0
        val shown = if (everyday) samples else samples.take(PREVIEW_SAMPLES)
        FixPreview(fixId, fix.fromText, fix.toText, shown.map { (before, after) -> LineDiff.pieces(before, after) }, lines, conversations.size, everyday, target, kept)
    }

    /**
     * In how many lines of all your conversations (other than [except]) the
     * model wrote [l]'s words. Many means it's probably a real word that was
     * only misheard here ("subah", morning, corrected once to "Subhash").
     */
    private suspend fun linesWith(l: LineCorrection.Learned, except: Long): Int {
        val dao = corrections ?: return 0
        val probe = listOf(Fix(fromKey = l.fromKey, fromText = l.fromText, toText = l.toText, mode = Fix.ALWAYS, createdAt = 0))
        val all = dao.conversationIds().flatMap { dao.segments(it) }.filter { it.id != except }
        return withContext(Dispatchers.Default) { all.count { LineCorrection.applyFixes(modelRoman(it), probe) != null } }
    }

    /**
     * Saves your correction of one line ([newText], Roman) and learns from it.
     * - The model's words stay in the segment's `text` (#84); the correction goes
     *   to `correctedText`, and the note's searchable text is rewritten, so
     *   search, meaning search (re-indexed by its text fingerprint) and Ask use it.
     * - The change is kept in the history with the line's times (decision 165).
     * - Each "X → Y" found by [LineCorrection.learned] goes into the fix list:
     *   uncommon words as [Fix.AUTO] (fixed by themselves from now on), common
     *   ones as [Fix.SUGGEST]. The rest of this conversation gets the fixes too.
     * Saving exactly what the model wrote removes the correction.
     * Saving the line as it was says it's right (decision 910): remembered as checked, and nothing is learned.
     * [onSaved] is called as soon as the line itself is stored, before the learning, which takes longer.
     */
    suspend fun correctLine(segment: ConversationSegment, newText: String, newSpeaker: Int? = null, onSaved: () -> Unit = {}): List<Learned> = write {
        val dao = corrections ?: return@write emptyList()
        // "Who said this?" (decision 174): stored apart from the model's label; choosing the model's label clears it.
        if (newSpeaker != null && newSpeaker != ConversationText.speakerOf(segment)) {
            dao.updateSpeaker(segment.noteId, segment.id, newSpeaker.takeIf { it != segment.speaker }, textOf(segment.noteId))
        }
        val before = ConversationText.romanLine(segment)
        val after = newText.trim().replace(WHITESPACE, " ")
        if (after.isEmpty()) return@write emptyList()
        val change = if (after == modelRoman(segment)) Triple(segment.id, null, null) else Triple(segment.id, after, ConversationSegment.BY_YOU)
        if (after == before) {
            if (segment.id !in checkedLines(segment.noteId, listOf(segment))) dao.insertEvent(checkOf(segment, before))
            // What the line before taught may have changed this one just before you tapped: the words you saw are right.
            val stored = dao.segment(segment.id)
            if (stored != null && ConversationText.romanLine(stored) != before) dao.updateLines(segment.noteId, listOf(change), textOf(segment.noteId))
            onSaved()
            return@write emptyList()
        }
        val now = System.currentTimeMillis()
        dao.insertEvent(CorrectionEvent(noteId = segment.noteId, startMs = segment.startMs, endMs = segment.endMs, modelText = segment.text, beforeText = before, afterText = after, createdAt = now))
        // Back to the model's words: no correction is left on the line, but you did say it's right.
        if (change.second == null) dao.insertEvent(checkOf(segment, after))
        dao.updateLines(segment.noteId, listOf(change), textOf(segment.noteId))
        onSaved()
        learnFrom(segment, before, after)
    }

    /** "This line is right", for the history: the same text before and after ([Checked]). */
    private fun checkOf(s: ConversationSegment, text: String) =
        CorrectionEvent(noteId = s.noteId, startMs = s.startMs, endMs = s.endMs, modelText = s.text, beforeText = text, afterText = text, createdAt = System.currentTimeMillis())

    /** Which of [segments], lines of [noteId], you corrected or said are right (decision 910). */
    suspend fun checkedLines(noteId: Long, segments: List<ConversationSegment>): Set<Long> {
        val dao = corrections ?: return emptySet()
        val events = dao.events(noteId)
        return withContext(Dispatchers.Default) { Checked.of(segments, events, ConversationText::romanLine) }
    }

    /** One correction teaches at a time: saved quickly one after the other, two could add the same fix twice. */
    private val learning = Mutex()

    /** What a correction of [segment] from [before] to [after] teaches the fix list (decisions 162-173, 513). */
    private suspend fun learnFrom(segment: ConversationSegment, before: String, after: String): List<Learned> =
        learning.withLock { learnNow(segment, before, after) }

    private suspend fun learnNow(segment: ConversationSegment, before: String, after: String): List<Learned> {
        val dao = corrections ?: return emptyList()
        val now = System.currentTimeMillis()
        val fixesNow = dao.fixes()
        // Putting back a word the fix list changed ("purse" back to "paas") is an undo, not a new mishearing: it
        // doesn't teach "purse → paas". Your line now keeps the word, which is what stops that fix from changing it
        // elsewhere (decision 513), and the fix list never touches a line you corrected.
        val taught = LineCorrection.learned(before, after)
        val undone = taught.filter { LineCorrection.undoes(it, fixesNow) }
        val learned = (taught - undone.toSet()).map { l ->
            // Found by the key of its words, so a fix saved by an older build is found too (decision 326).
            val old = dao.fixByKey(l.fromKey) ?: dao.fixes().firstOrNull { LineCorrection.keyOf(it) == l.fromKey }
            // Written by the model in many other lines: probably a real word, so only remembered (decision 173).
            val seen = if (l.common) 0 else linesWith(l, except = segment.id)
            val realWord = l.common || seen >= REAL_WORD_LINES
            if (old != null) {
                // Seen again: your newest words win. A suggestion becomes automatic once you've
                // corrected it more often than the model wrote it elsewhere (never for common words).
                val times = old.timesSeen + 1
                val mode = if (old.mode == Fix.SUGGEST && !l.common && (!realWord || times > seen)) Fix.AUTO else old.mode
                dao.updateFix(old.copy(toText = l.toText, timesSeen = times, mode = mode))
                Learned(old.id, l.fromText, l.toText, mode, seen)
            } else {
                val mode = if (realWord) Fix.SUGGEST else Fix.AUTO
                Learned(dao.insertFix(Fix(fromKey = l.fromKey, fromText = l.fromText, toText = l.toText, mode = mode, createdAt = now)), l.fromText, l.toText, mode, seen)
            }
        }
        if (learned.isEmpty() && undone.isEmpty()) return emptyList()
        val context = fixContext()
        // An undo can stop that fix in other conversations too, so they're redone at once (decision 513).
        if (undone.isNotEmpty()) applyFixesEverywhere(segment.noteId, context) else applyFixes(segment.noteId, context)
        val fixes = dao.fixes().associateBy { it.id }
        return learned.map { l ->
            val fix = fixes[l.fixId] ?: return@map l
            if (!context.onlyInContext(fix)) l else l.copy(onlyNear = context.contextWords(fix), kept = context.keptByYou(fix), seenElsewhere = maxOf(l.seenElsewhere, context.otherLines(fix)))
        }
    }

    /**
     * One correction that isn't on any line now (decision 247), usually after
     * "Transcribe again" cut its line in a way [LineCorrection.carryOver]
     * couldn't follow. [lines] are today's lines in its stretch, each with the
     * part of your words that probably belongs to it (null: none), to start
     * the Correct box with.
     */
    data class Unplaced(val event: CorrectionEvent, val lines: List<Pair<ConversationSegment, String?>>)

    /**
     * Your corrections that no line shows any more: for each stretch you
     * corrected, the newest change, unless it took the correction off (undo,
     * "Forget it") or a line you corrected covers at least half the stretch
     * now. Worked out from the correction history, so nothing new is stored.
     */
    suspend fun unplacedCorrections(noteId: Long): List<Unplaced> {
        val dao = corrections ?: return emptyList()
        val segments = dao.segments(noteId)
        // A line you only said is right isn't a correction to put back.
        val newest = dao.events(noteId).filterNot(Checked::isCheck).groupBy { it.startMs to it.endMs }.values.map { it.last() }
        return withContext(Dispatchers.Default) {
            newest.filter { e ->
                val span = (e.endMs - e.startMs).coerceAtLeast(1)
                val covered = segments.filter { it.correctedBy == ConversationSegment.BY_YOU }
                    .sumOf { (minOf(it.endMs, e.endMs) - maxOf(it.startMs, e.startMs)).coerceAtLeast(0) }
                e.afterText != modelRoman(e.modelText) && covered * 2 < span
            }.sortedBy { it.startMs }.map { e ->
                val here = segments.filter { minOf(it.endMs, e.endMs) > maxOf(it.startMs, e.startMs) }
                Unplaced(e, here.zip(LineCorrection.splitAcross(e.afterText, here.map(ConversationText::romanLine))))
            }
        }
    }

    /** "Forget it" on a correction that isn't placed: recorded in the history as taken off, so it stops showing. */
    suspend fun forgetUnplaced(event: CorrectionEvent): Unit = write {
        val dao = corrections ?: return@write
        dao.insertEvent(event.copy(id = 0, beforeText = event.afterText, afterText = modelRoman(event.modelText), createdAt = System.currentTimeMillis()))
    }

    /** Takes your correction off a line: it shows what the model heard again (plus any automatic fixes), and the model's speaker. */
    suspend fun undoCorrection(segment: ConversationSegment) = write {
        val dao = corrections ?: return@write
        if (segment.correctedSpeaker != null) dao.updateSpeaker(segment.noteId, segment.id, null, textOf(segment.noteId))
        val yours = segment.correctedText?.takeIf { segment.correctedBy == ConversationSegment.BY_YOU } ?: return@write
        dao.insertEvent(CorrectionEvent(noteId = segment.noteId, startMs = segment.startMs, endMs = segment.endMs, modelText = segment.text, beforeText = yours, afterText = modelRoman(segment), createdAt = System.currentTimeMillis()))
        dao.updateLines(segment.noteId, listOf(Triple(segment.id, null, null)), textOf(segment.noteId))
        applyFixes(segment.noteId)
    }

    // ---- Splitting a line at "name:-" (decisions 630-639) ----

    /** What Undo puts back after lines were split at "name:-" (decision 633): the old lines, and every speaker's person. */
    data class SplitUndo(
        val noteId: Long,
        val message: String,
        val originals: List<ConversationSegment>,
        val pieceIds: List<Long>,
        val speakers: Map<Int, Long?>,
        /** The marked text of each line split from the Correct box, by old line id: the history records the undo. */
        val marked: Map<Long, String>,
    )

    /** A split done from the Correct box: what Undo puts back, and what the correction taught the fix list. */
    data class SplitDone(val undo: SplitUndo, val learned: List<Learned>)

    /** Who a name in a marker can mean here: a speaker of this conversation, or a person (people pages). */
    private data class Who(val speaker: Int?, val personId: Long?)

    /** Every name a marker can use in [noteId]: "Me", this conversation's names and "Speaker N" labels, then people. */
    private suspend fun markerNames(noteId: Long, segments: List<ConversationSegment>): List<Pair<String, Who>> {
        val out = ArrayList<Pair<String, Who>>()
        out += SpeakerLabels.name(SpeakerLabels.ME) to Who(SpeakerLabels.ME, null)
        val named = people?.names(noteId).orEmpty()
        named.forEach { out += it.name to Who(it.speaker, it.personId) }
        val numbers = segments.flatMap { listOfNotNull(it.speaker, it.correctedSpeaker) }.filter { it > SpeakerLabels.ME }.toSet()
        numbers.forEach { out += SpeakerLabels.name(it) to Who(it, null) }
        people?.people().orEmpty().forEach { p -> if (named.none { it.personId == p.id }) out += p.name to Who(null, p.id) }
        return out
    }

    /**
     * How a corrected [text] would be split into pieces, or null when it has no speaker marker.
     */
    private fun planSplit(text: String, candidates: List<Pair<String, Who>>): List<SpeakerSplit.Piece>? {
        val pieces = SpeakerSplit.parse(text, candidates.map { it.first })
        return pieces.takeIf { p -> p.any { it.name != null } }
    }

    /**
     * The speaker number for each piece (as shown). A name that is a speaker here gets that speaker; "Me" gets you;
     * a person from the people pages, or a name nobody has yet, becomes a new speaker of this conversation named so
     * (decision 632: made at once, the way Rename makes a person; Undo takes it back). Several pieces with the same
     * name get the same speaker.
     */
    private suspend fun speakersFor(noteId: Long, segments: List<ConversationSegment>, pieces: List<SpeakerSplit.Piece>, firstSpeaker: Int, candidates: List<Pair<String, Who>>): List<Int> {
        val made = HashMap<String, Int>()
        // Above every number in use, including the Correct box's "+ New speaker" for the first piece.
        var next = (segments.flatMap { listOfNotNull(it.speaker, it.correctedSpeaker) } + people?.speakers(noteId).orEmpty().map { it.speaker } + firstSpeaker)
            .max().coerceAtLeast(0) + 1
        return pieces.map { p ->
            val name = p.name ?: return@map firstSpeaker
            val who = SpeakerSplit.resolve(name, candidates)
            if (who?.speaker != null) return@map who.speaker
            val key = SpeakerSplit.nameKey(name)
            made[key]?.let { return@map it }
            val dao = people ?: return@map firstSpeaker
            val person = who?.personId?.let { dao.person(it) } ?: dao.personNamed(titleCase(name).take(Person.MAX_NAME), System.currentTimeMillis())
            // The person may be named here already under another spelling's key.
            dao.names(noteId).firstOrNull { it.personId == person.id }?.let { made[key] = it.speaker; return@map it.speaker }
            val speaker = next++
            dao.setPerson(noteId, speaker, person.id)
            made[key] = speaker
            speaker
        }
    }

    /**
     * Saving a corrected line that has speaker markers ("me:- kya ye sab? preeti bhabhi:- haa…", decision 630):
     * the line becomes one line per speaker, each counted as corrected by you, with its share of the model's words
     * and time (SpeakerSplit). The history keeps the whole marked text against the old line's stretch, so the
     * original stays recoverable. Null when [newText] has no marker: an ordinary correction ([correctLine]).
     */
    suspend fun splitIfMarked(segment: ConversationSegment, newText: String, newSpeaker: Int? = null): SplitDone? = write {
        val dao = corrections ?: return@write null
        val after = newText.trim().replace(WHITESPACE, " ")
        val segments = dao.segments(segment.noteId)
        val candidates = markerNames(segment.noteId, segments)
        val pieces = planSplit(after, candidates) ?: return@write null
        val before = ConversationText.romanLine(segment)
        val snapshot = people?.speakers(segment.noteId).orEmpty().associate { it.speaker to it.personId }
        val speakers = speakersFor(segment.noteId, segments, pieces, newSpeaker ?: ConversationText.speakerOf(segment), candidates)
        dao.insertEvent(CorrectionEvent(noteId = segment.noteId, startMs = segment.startMs, endMs = segment.endMs, modelText = segment.text, beforeText = before, afterText = after, createdAt = System.currentTimeMillis()))
        val rows = SpeakerSplit.split(segment, pieces.map { it.text }, speakers, UnsureWords.decode(segment.wordScores))
        val ids = dao.replaceLines(segment.noteId, listOf(segment.id), rows, textOf(segment.noteId))
        later { refreshPrints(segment.noteId, speakers.toSet()) }
        val learned = learnFrom(segment, before, SpeakerSplit.withoutMarkers(pieces))
        val names = namesOf(segment.noteId)
        val message = if (rows.size == 1) "Now said by ${ConversationText.speakerName(speakers[0], names)}"
        else "Split into ${rows.size} lines: " + speakers.distinct().joinToString(", ") { ConversationText.speakerName(it, names) }
        SplitDone(SplitUndo(segment.noteId, message, listOf(segment), ids, snapshot, mapOf(segment.id to after)), learned)
    }

    /**
     * Lines of [noteId] you already corrected with "name:-" markers in them (from before splitting existed), for
     * "Split N lines you marked" (decision 636).
     */
    suspend fun markedLines(noteId: Long): List<ConversationSegment> {
        val dao = corrections ?: return emptyList()
        val segments = dao.segments(noteId)
        val yours = segments.filter { it.correctedBy == ConversationSegment.BY_YOU && it.correctedText?.contains(':') == true }
        if (yours.isEmpty()) return emptyList()
        val candidates = markerNames(noteId, segments)
        return yours.filter { s -> planSplit(s.correctedText!!, candidates) != null }
    }

    /** Splits every line [markedLines] finds, after you confirmed (decision 636). Null if there were none. */
    suspend fun splitMarked(noteId: Long): SplitUndo? = write {
        val dao = corrections ?: return@write null
        val lines = markedLines(noteId)
        if (lines.isEmpty()) return@write null
        val snapshot = people?.speakers(noteId).orEmpty().associate { it.speaker to it.personId }
        val allIds = ArrayList<Long>()
        val touched = HashSet<Int>()
        for (line in lines) {
            val segments = dao.segments(noteId)
            val candidates = markerNames(noteId, segments)
            val pieces = planSplit(line.correctedText!!, candidates) ?: continue
            val speakers = speakersFor(noteId, segments, pieces, ConversationText.speakerOf(line), candidates)
            val rows = SpeakerSplit.split(line, pieces.map { it.text }, speakers, UnsureWords.decode(line.wordScores))
            allIds += dao.replaceLines(noteId, listOf(line.id), rows, textOf(noteId))
            touched += speakers
        }
        later { refreshPrints(noteId, touched) }
        SplitUndo(noteId, "${lines.size} marked line${if (lines.size == 1) "" else "s"} split into ${allIds.size}", lines, allIds, snapshot, emptyMap())
    }

    /**
     * Undo after a split: the new lines go, the old ones come back under their own ids, speakers made for new names
     * are unnamed again. A split from the Correct box is recorded in the history as taken back, so it isn't shown
     * as "not placed".
     */
    suspend fun undoSplit(undo: SplitUndo) = write {
        val dao = corrections ?: return@write
        // Transcribed again meanwhile: these pieces are gone, and the old lines would come beside the new ones.
        if (!dao.segments(undo.noteId).map { it.id }.containsAll(undo.pieceIds)) return@write
        val now = System.currentTimeMillis()
        for (o in undo.originals) {
            val marked = undo.marked[o.id] ?: continue
            val shown = o.correctedText?.takeIf { o.correctedBy == ConversationSegment.BY_YOU } ?: modelRoman(o)
            dao.insertEvent(CorrectionEvent(noteId = o.noteId, startMs = o.startMs, endMs = o.endMs, modelText = o.text, beforeText = marked, afterText = shown, createdAt = now))
        }
        people?.let { p ->
            for (row in p.speakers(undo.noteId)) if (row.speaker !in undo.speakers && row.personId != null) p.updatePerson(undo.noteId, row.speaker, null)
            for ((speaker, person) in undo.speakers) p.setPerson(undo.noteId, speaker, person)
        }
        dao.replaceLines(undo.noteId, undo.pieceIds, undo.originals, textOf(undo.noteId))
        applyFixes(undo.noteId)
    }

    private fun titleCase(name: String): String =
        name.trim().split(WHITESPACE).joinToString(" ") { w -> w.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() } }

    /**
     * "Always fix this" ([Fix.ALWAYS]) and the like. Every conversation follows
     * at once ([noteId], the one on screen, first), so a fix you take back is
     * undone everywhere, not only where you are.
     */
    suspend fun setFixMode(fixId: Long, mode: String, noteId: Long? = null) = write {
        val dao = corrections ?: return@write
        dao.setFixMode(fixId, mode)
        applyFixesEverywhere(noteId)
    }

    /** "Only here" on the card, or Delete in My fixes: every conversation's automatic fixes are redone without it. */
    suspend fun deleteFix(fixId: Long, noteId: Long? = null) = write {
        val dao = corrections ?: return@write
        dao.deleteFix(fixId)
        applyFixesEverywhere(noteId)
    }

    /**
     * Brings one conversation's automatic fixes up to date with the fix list,
     * when it's opened: lines changed by a fix that was deleted before this
     * build (which only redid the conversation on screen) are put back.
     */
    suspend fun refreshFixes(noteId: Long) = write { applyFixes(noteId) }

    /**
     * Once, at the first start after an update that changes how fixes apply (decision 510: one-word fixes on real
     * words wait for their context): every conversation is redone, so search and Ask stop seeing lines the old rule
     * changed ("purse" for "paas") even in conversations you don't open. Lines you corrected are never touched.
     */
    suspend fun applyFixRulesOnce() {
        if (corrections == null || prefs.getInt(KEY_FIX_RULES, 0) >= FIX_RULES) return
        applyFixesEverywhere(null)
        prefs.edit().putInt(KEY_FIX_RULES, FIX_RULES).apply()
    }

    private suspend fun applyFixesEverywhere(first: Long?, known: FixContext? = null) {
        val dao = corrections ?: return
        val context = known ?: fixContext()
        first?.let { applyFixes(it, context) }
        dao.conversationIds().filter { it != first }.forEach { applyFixes(it, context) }
    }

    /**
     * Where each fix was learned and which of their words are real words (decision 510), from your correction history
     * and all lines. Worked out each time the fix list is applied: nothing extra is stored.
     */
    suspend fun fixContext(): FixContext {
        val dao = corrections ?: return FixContext.NONE
        val events = dao.allEvents()
        val segments = dao.allSegments()
        val fixes = dao.fixes()
        return withContext(Dispatchers.Default) { FixContext.from(events, segments, fixes, ::modelRoman) }
    }

    /**
     * Redoes the fix list's changes in one conversation from the model's words:
     * lines you corrected yourself or said are right are left alone; other lines get exactly the
     * fixes that apply now (so a removed fix is undone too).
     */
    private suspend fun applyFixes(noteId: Long, context: FixContext? = null) {
        val dao = corrections ?: return
        val fixes = dao.fixes()
        val segments = dao.segments(noteId)
        val known = context ?: fixContext()
        val checked = checkedLines(noteId, segments)
        // Off the main thread: a long conversation made its page stutter on opening and after each correction.
        val changes = withContext(Dispatchers.Default) { LineCorrection.fixListChanges(segments, fixes, known, checked, ::modelRoman) }
        if (changes.isNotEmpty()) dao.updateFixListLines(noteId, changes, { lines, events -> Checked.of(lines, events, ConversationText::romanLine) }, textOf(noteId))
    }

    /** A new transcript's lines with the fix list applied. */
    private suspend fun withFixes(rows: List<ConversationSegment>): List<ConversationSegment> {
        val fixes = corrections?.fixes().orEmpty()
        if (fixes.none(LineCorrection::applies)) return rows
        val context = fixContext()
        return withContext(Dispatchers.Default) {
            rows.map { r -> LineCorrection.applyFixes(modelRoman(r), fixes, context)?.let { r.copy(correctedText = it, correctedBy = ConversationSegment.BY_FIX_LIST) } ?: r }
        }
    }

    /** A voice note's new transcript with your fix list applied, by the same rules as a conversation's lines (decision 865). */
    suspend fun withMyFixes(text: String): String {
        val fixes = corrections?.fixes().orEmpty()
        if (fixes.none(LineCorrection::applies)) return text
        val context = fixContext()
        return withContext(Dispatchers.Default) { LineCorrection.applyFixes(text, fixes, context) ?: text }
    }

    private fun modelRoman(s: ConversationSegment) = modelRoman(s.text)
    private fun modelRoman(modelText: String) = Romanizer.romanize(HindiText.format(modelText))


    // ---- Speakers' names, merges and people (database version 12, decisions 390-395) ----

    /** The names given to this conversation's speakers: speaker number -> name. */
    fun observeNames(noteId: Long): Flow<Map<Int, String>> =
        people?.observeNames(noteId)?.map { list -> list.associate { it.speaker to it.name } } ?: flowOf(emptyMap())

    suspend fun namesOf(noteId: Long): Map<Int, String> = people?.names(noteId)?.associate { it.speaker to it.name }.orEmpty()

    /** How the note's searchable text is written from its lines, with this conversation's names. */
    private suspend fun textOf(noteId: Long): (List<ConversationSegment>) -> String {
        val names = namesOf(noteId)
        return { ConversationText.noteText(it, names) }
    }

    /** Everyone named in any conversation (for "pick from existing names"), A to Z. */
    suspend fun knownPeople(): List<app.trace.android.data.PersonSummary> = people?.people().orEmpty()

    /**
     * What Undo puts back after a rename, a merge or a removed name (decision 391): the lines'
     * "Who said this?" choices, every speaker's person, and the summary as they were.
     */
    data class SpeakerUndo(
        val noteId: Long,
        val message: String,
        val lines: List<Pair<Long, Int?>>,
        val speakers: Map<Int, Long?>,
        val summary: String?,
        /** The summary as this edit left it. Another one there by now (written again meanwhile) is kept, with the names put back. */
        val summaryAfter: String? = null,
        /** The conversation's lines at the time: "Transcribe again" makes new ones, with other speaker numbers. */
        val allLines: Set<Long> = emptySet(),
    )

    /**
     * "Rename" on a speaker (decision 391): names [speaker] of this conversation [name]. The same
     * name in another conversation is the same person. A name another speaker here already has
     * merges the two; "Me" merges into you. Every line, the searchable text (so search, Ask and
     * the Markdown export) and the summary follow. Null if nothing changed.
     */
    suspend fun renameSpeaker(noteId: Long, speaker: Int, name: String): SpeakerUndo? = write {
        val dao = people ?: return@write null
        val clean = name.trim().replace(WHITESPACE, " ").take(Person.MAX_NAME)
        if (clean.isEmpty() || speaker == SpeakerLabels.ME || speaker == SpeakerLabels.UNKNOWN) return@write null
        if (Person.keyOf(clean) == Person.keyOf(SpeakerLabels.name(SpeakerLabels.ME))) return@write merge(noteId, speaker, SpeakerLabels.ME)
        val names = dao.names(noteId)
        val person = dao.personNamed(clean, System.currentTimeMillis())
        names.firstOrNull { it.personId == person.id && it.speaker != speaker }?.let { return@write merge(noteId, speaker, it.speaker) }
        if (names.any { it.speaker == speaker && it.personId == person.id }) return@write null
        val before = snapshot(noteId, emptyList())
        val oldLabel = ConversationText.speakerName(speaker, names.associate { it.speaker to it.name })
        dao.setPerson(noteId, speaker, person.id)
        rewrite(noteId, oldLabel, person.name)
        later { refreshPrint(noteId, speaker) }
        before.done("$oldLabel is now ${person.name}")
    }

    /** "Remove name": the speaker is "Speaker N" again here; the person stays for other conversations. */
    suspend fun removeName(noteId: Long, speaker: Int): SpeakerUndo? = write {
        val dao = people ?: return@write null
        val name = dao.names(noteId).firstOrNull { it.speaker == speaker }?.name ?: return@write null
        val before = snapshot(noteId, emptyList())
        dao.setPerson(noteId, speaker, null)
        rewrite(noteId, name, SpeakerLabels.name(speaker))
        before.done("$name is ${SpeakerLabels.name(speaker)} again")
    }

    /**
     * "Merge into…" (decision 391): every line said by [from] is now said by [into], e.g. the
     * family recording's Speaker 3 into Me. It is "Who said this?" for all those lines at once, so
     * it survives "Transcribe again" the way those choices do (decision 168: always into Me; into
     * another number when the new run gives the lines the same label). If [from] had a name and
     * [into] has none, the name goes with the lines.
     */
    suspend fun mergeSpeaker(noteId: Long, from: Int, into: Int): SpeakerUndo? = write { merge(noteId, from, into) }

    private suspend fun merge(noteId: Long, from: Int, into: Int): SpeakerUndo? {
        val c = corrections ?: return null
        if (from == into || from == SpeakerLabels.ME || into == SpeakerLabels.UNKNOWN) return null
        val changes = SpeakerNames.mergeChanges(c.segments(noteId), from, into)
        val named = people?.names(noteId).orEmpty()
        val names = named.associate { it.speaker to it.name }
        val before = snapshot(noteId, changes.map { (line, _) -> line.id to line.correctedSpeaker })
        val fromLabel = ConversationText.speakerName(from, names)
        for ((line, speaker) in changes) c.setCorrectedSpeaker(line.id, speaker)
        val fromPerson = named.firstOrNull { it.speaker == from }?.personId
        if (fromPerson != null && people != null) {
            people.setPerson(noteId, from, null)
            if (into != SpeakerLabels.ME && into !in names) people.setPerson(noteId, into, fromPerson)
        }
        val intoLabel = ConversationText.speakerName(into, namesOf(noteId))
        rewrite(noteId, fromLabel, intoLabel)
        if (into != SpeakerLabels.ME) later { refreshPrint(noteId, into) }
        return before.done("${changes.size} line${if (changes.size == 1) "" else "s"} of $fromLabel moved to $intoLabel")
    }

    /** Undo for [renameSpeaker], [mergeSpeaker] and [removeName]. */
    suspend fun undoSpeakerEdit(undo: SpeakerUndo) = write {
        val c = corrections ?: return@write
        val lines = c.segments(undo.noteId)
        // Transcribed again meanwhile: the old numbers may be other voices now.
        if (lines.none { it.id in undo.allLines }) return@write
        val names = namesOf(undo.noteId)
        val summary = dao.observeNote(undo.noteId).first()?.summary
        for ((id, speaker) in undo.lines) c.setCorrectedSpeaker(id, speaker)
        people?.let { dao ->
            for (row in dao.speakers(undo.noteId)) if (row.speaker !in undo.speakers && row.personId != null) dao.updatePerson(undo.noteId, row.speaker, null)
            for ((speaker, person) in undo.speakers) dao.setPerson(undo.noteId, speaker, person)
        }
        val linesNow = c.segments(undo.noteId)
        val namesNow = namesOf(undo.noteId)
        val restored = if (summary == undo.summaryAfter) undo.summary else summary?.let { SpeakerNames.relabel(it, SpeakerNames.newLabels(lines, names, linesNow, namesNow)) }
        if (restored != null && restored != summary) dao.setSummary(undo.noteId, restored)
        c.setNoteText(undo.noteId, ConversationText.noteText(linesNow, namesNow))
    }

    private suspend fun SpeakerUndo.done(message: String) = copy(message = message, summaryAfter = dao.observeNote(noteId).first()?.summary)

    private suspend fun snapshot(noteId: Long, lines: List<Pair<Long, Int?>>): SpeakerUndo = SpeakerUndo(
        noteId = noteId,
        message = "",
        lines = lines,
        speakers = people?.speakers(noteId).orEmpty().associate { it.speaker to it.personId },
        summary = dao.observeNote(noteId).first()?.summary,
        allLines = corrections?.segments(noteId).orEmpty().map { it.id }.toSet(),
    )

    /** The note's text written again with the names, and [oldLabel] renamed in its summary (decision 393). */
    private suspend fun rewrite(noteId: Long, oldLabel: String, newLabel: String) {
        val c = corrections ?: return
        c.setNoteText(noteId, ConversationText.noteText(c.segments(noteId), namesOf(noteId)))
        val summary = dao.observeNote(noteId).first()?.summary
        val renamed = ConversationText.renameInSummary(summary, oldLabel, newLabel)
        if (renamed != null && renamed != summary) dao.setSummary(noteId, renamed)
    }

    /**
     * Renames a person everywhere (their page's "Rename"): every conversation they're named in
     * gets the new name in its text and summary. A name someone else already has is refused (false).
     */
    suspend fun renamePerson(personId: Long, name: String): Boolean = write {
        val dao = people ?: return@write false
        val clean = name.trim().replace(WHITESPACE, " ").take(Person.MAX_NAME)
        val person = dao.person(personId) ?: return@write false
        val key = Person.keyOf(clean)
        if (clean.isEmpty() || key == Person.keyOf(SpeakerLabels.name(SpeakerLabels.ME))) return@write false
        dao.personByKey(key)?.let { if (it.id != personId) return@write false }
        dao.renamePerson(personId, clean, key)
        for (noteId in dao.conversationIdsOf(personId)) rewrite(noteId, person.name, clean)
        true
    }

    /** Which speakers keep their name and "No" after "Transcribe again", under their new numbers (decision 392). */
    private suspend fun carriedSpeakers(noteId: Long, old: List<ConversationSegment>, new: List<ConversationSegment>): List<ConversationSpeaker> {
        val rows = people?.speakers(noteId).orEmpty().filter { it.personId != null || it.suggestDismissed }
        if (rows.isEmpty()) return emptyList()
        val moved = SpeakerNames.carryOver(old, new, rows.map { it.speaker }.toSet())
        return rows.mapNotNull { r ->
            moved[r.speaker]?.let { ConversationSpeaker(noteId = noteId, speaker = it, personId = r.personId, suggestDismissed = r.suggestDismissed) }
        }
    }

    // ---- Voiceprints of named speakers, for "Sounds like …?" (decision 395) ----

    /** Which voiceprint model made a speaker's voiceprint: only prints of the same model are compared (decision 363). */
    private val printModel: String get() = models.speakerEmbedding.name

    private val printLock = Mutex()

    /**
     * Stores the voiceprint of every speaker in [lines] (as shown), made by [make]. A speaker with under
     * [PersonMatch.MIN_SECONDS] of usable talk gets none, stored as "tried" (null print, this model) so it isn't
     * tried at every opening. A failure only means no suggestions.
     */
    private suspend fun storeSpeakerPrints(noteId: Long, lines: List<ConversationSegment>, make: suspend (List<Triple<Double, Double, Int>>) -> Map<Int, FloatArray>) {
        val dao = people ?: return
        try {
            val bySpeaker = lines.map { Triple(it.startMs / 1000.0, it.endMs / 1000.0, ConversationText.speakerOf(it)) }
                .groupBy { it.third }.filterKeys { it != SpeakerLabels.ME && it != SpeakerLabels.UNKNOWN }
            val enough = bySpeaker.filterValues { theirs -> PersonMatch.usableSeconds(theirs.map { it.first..it.second }) >= PersonMatch.MIN_SECONDS }
            val prints = if (enough.isEmpty()) emptyMap() else make(enough.values.flatten())
            for (speaker in bySpeaker.keys) dao.setVoiceprint(noteId, speaker, prints[speaker]?.let(VoiceprintStore::encode), printModel)
            Log.i(TAG, "Conversation $noteId: voiceprints of ${prints.size} of ${bySpeaker.size} speakers")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Speaker voiceprints of conversation $noteId failed", e)
            ErrorLog.caught(ErrorLog.Feature.CONVERSATION_TRANSCRIPTION, e)
        }
    }

    /**
     * Makes the voiceprint of [speakers] (default: every speaker but you) of a conversation from its
     * recording now, with the lines as they are after your corrections: after naming or merging, and
     * for conversations transcribed before people pages. Loads the small voiceprint model for it.
     */
    suspend fun refreshPrints(noteId: Long, speakers: Set<Int>? = null) {
        if (people == null || models.missingForEnrollment().isNotEmpty()) return
        val note = dao.observeNote(noteId).first() ?: return
        if (note.transcriptPending) return
        val file = note.audioFile?.let { File(audioDir, it) }?.takeIf { it.isFile } ?: return
        val lines = dao.segments(noteId).filter { speakers == null || ConversationText.speakerOf(it) in speakers }
        if (lines.isEmpty()) return
        printLock.withLock {
            val engine = try {
                Voiceprints.load(models.speakerEmbedding, vadModel = null, threads = 2)
            } catch (e: Exception) {
                Log.e(TAG, "Loading the voiceprint model failed", e)
                return
            }
            try {
                storeSpeakerPrints(noteId, lines) { all ->
                    all.filter { it.third != SpeakerLabels.ME && it.third != SpeakerLabels.UNKNOWN }
                        .groupBy({ it.third }, { it.first..it.second })
                        .mapNotNull { (speaker, theirs) -> engine.ofLines(file, theirs)?.let { speaker to it } }
                        .toMap()
                }
            } finally {
                engine.close()
            }
        }
    }

    private suspend fun refreshPrint(noteId: Long, speaker: Int) = refreshPrints(noteId, setOf(speaker))

    /** "Sounds like Papa?" for one unnamed speaker (decision 395). */
    data class NameSuggestion(val speaker: Int, val personId: Long, val name: String, val score: Float)

    /**
     * The suggestions for this conversation's unnamed speakers, from their voiceprints and the centroids of
     * everyone named elsewhere. A conversation from before people pages first gets its speakers' voiceprints
     * made (once; it takes a few seconds). Never names anyone: the screen asks, and only "Yes" names.
     */
    suspend fun suggestions(noteId: Long): List<NameSuggestion> {
        val dao = people ?: return emptyList()
        val model = printModel
        val named = withContext(Dispatchers.IO) { dao.namedPrints(model) }.filter { it.noteId != noteId }
        if (named.isEmpty()) return emptyList()
        val present = SpeakerNames.lineCounts(dao.segmentsOf(noteId)).keys
        val waiting = present.filter { s -> s != SpeakerLabels.ME && s != SpeakerLabels.UNKNOWN && dao.speaker(noteId, s).let { it == null || (it.personId == null && it.voiceprintModel != model) } }
        if (waiting.isNotEmpty()) refreshPrints(noteId, waiting.toSet())
        val rows = dao.speakers(noteId)
        val taken = rows.mapNotNull { it.personId }.toSet()
        val open = rows.filter { it.personId == null && !it.suggestDismissed && it.speaker in present && it.voiceprintModel == model && it.voiceprint != null }
        if (open.isEmpty()) return emptyList()
        return withContext(Dispatchers.Default) {
            val centroids = PersonMatch.centroids(named.filter { it.personId !in taken }.map { it.personId to VoiceprintStore.decode(it.voiceprint) })
            val me = voiceprint.load()
            PersonMatch.suggest(open.associate { it.speaker to VoiceprintStore.decode(it.voiceprint!!) }, centroids, me).mapNotNull { (speaker, m) ->
                dao.person(m.personId)?.let { NameSuggestion(speaker, m.personId, it.name, m.score) }
            }.sortedBy { it.speaker }
        }
    }

    /** "No" to a suggestion: no more suggestions for that speaker of this conversation. */
    suspend fun dismissSuggestion(noteId: Long, speaker: Int) = write {
        people?.let { if (it.speaker(noteId, speaker) == null) it.setPerson(noteId, speaker, null); it.setDismissed(noteId, speaker, true) }
    }

    // ---- People (decision 394) ----

    /** The person [speaker] of [noteId] is named as, if any. */
    suspend fun personOf(noteId: Long, speaker: Int): Long? = people?.names(noteId)?.firstOrNull { it.speaker == speaker }?.personId

    fun observePeople(): Flow<List<app.trace.android.data.PersonSummary>> = people?.observePeople() ?: flowOf(emptyList())

    fun observePerson(personId: Long): Flow<Person?> = people?.observePerson(personId) ?: flowOf(null)

    fun observeConversationsOf(personId: Long): Flow<List<Note>> = people?.observeConversationsOf(personId) ?: flowOf(emptyList())

    fun observeLinesOf(personId: Long): Flow<Map<Long, Int>> =
        people?.observeLinesOf(personId)?.map { list -> list.associate { it.noteId to it.lines } } ?: flowOf(emptyMap())

    /**
     * Notes that mention [name] as a whole word (decision 394): typed, voice and screenshot notes, attached
     * images' text, summaries, and other conversations, newest first. Not the person's own conversations:
     * those are listed above it, and their text names them on every line.
     */
    suspend fun notesMentioning(personId: Long, name: String): List<Note> {
        val dao = people ?: return emptyList()
        val words = name.trim()
        if (words.isEmpty()) return emptyList()
        val like = "%" + words.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        return withContext(Dispatchers.IO) {
            dao.notesLike(like, personId).filter { n -> PeopleText.mentions(listOfNotNull(n.text, n.summary, n.imageText).joinToString("\n"), words) }
        }
    }

    // ---- Moments (★ while listening, decision 396) ----

    fun observeBookmarks(noteId: Long): Flow<List<Bookmark>> = people?.observeBookmarks(noteId) ?: flowOf(emptyList())

    suspend fun addBookmark(noteId: Long, atMs: Long) = write { people?.insertBookmark(Bookmark(noteId = noteId, atMs = atMs.coerceAtLeast(0), createdAt = System.currentTimeMillis())) }

    suspend fun deleteBookmark(id: Long) = write { people?.deleteBookmark(id) }

    /**
     * Runs [block] in the app-wide scope and waits for it: leaving the screen never stops an edit halfway.
     * Every edit a screen can start goes through here (decision 830).
     */
    private suspend fun <T> write(block: suspend () -> T): T = if (scope == null) block() else scope.async { block() }.await()

    /** Starts [block] in the app-wide scope without waiting (a voiceprint takes a second or two). */
    private fun later(block: suspend () -> Unit) {
        scope?.launch { block() }
    }

    // The conversation just deleted from its own page, for Undo. Here, so a rotation keeps it.
    @Volatile private var deleted: DeletedNotes? = null

    /**
     * Deletes the conversation with its lines, history, names and reminder, the way the home list does; [undoDelete]
     * brings all of it back (decision 916). Its audio file goes at the next start's clean-up.
     */
    suspend fun delete(noteId: Long) = write {
        deleted = (context.applicationContext as TraceApplication).notes.deleteMany(listOf(noteId))
        kept.delete(noteId)
        TranscriptNotices.cancel(context, noteId)
    }

    /** Undo for [delete]. If it fails, the copy stays, so Undo can be tapped again. */
    suspend fun undoDelete() = write {
        val copy = checkNotNull(deleted) { "Nothing to bring back" } // Trace was closed meanwhile
        (context.applicationContext as TraceApplication).notes.restoreMany(copy)
        deleted = null
        if (copy.notes.any { it.transcriptPending }) kick()
    }

    /** The time for Undo is over. */
    fun forgetDeleted() {
        deleted = null
    }

    companion object {
        private val WHITESPACE = Regex("\\s+")

        /** How fixes apply changed (decision 510): every conversation is redone once ([applyFixRulesOnce]). */
        private const val FIX_RULES = 510
        private const val KEY_FIX_RULES = "fix_rules"

        /**
         * A pause shorter than this goes on at the same piece. After it the models (about 1 GB) leave memory, so a
         * long recording isn't the one Android closes when memory runs short; at most one 10-minute window is redone.
         */
        const val HOLD_MODELS_MS = 5 * 60 * 1000L

        /** See [waitForRoom]. */
        const val ROOM_WAIT_MS = 5 * 60 * 1000L
        const val ROOM_CHECK_MS = 10_000L

        /** A word the model wrote in this many other lines is treated as a real word (decision 173). */
        const val REAL_WORD_LINES = 3

        /** Lines shown in the "Always fix this" preview of an uncommon word (an everyday word shows all of them). */
        const val PREVIEW_SAMPLES = 8
        private const val TAG = "Trace"
        const val PREFIX = "conv-"
        const val PART = ".part"
        const val MIN_DURATION_MS = 1_000L

        /** Conversation mode records at most 3 hours (~345 MB), then stops and saves by itself. */
        const val MAX_DURATION_MS = 3 * 60 * 60 * 1000L

        /** "conv-1733393712000.wav.part" -> 1733393712000 (also "conv-1733393712000.en.wav"). */
        fun startTimeOf(name: String): Long? =
            if (!name.startsWith(PREFIX)) null else name.removePrefix(PREFIX).substringBefore('.').toLongOrNull()

        /**
         * A recording's file name, without [PART]: "conv-<ms>.wav" for a Hindi
         * conversation (as before version 7), "conv-<ms>.en.wav" for an English
         * meeting (DECISIONS.md #146).
         */
        fun recordingName(startedAt: Long, language: ConversationLanguage): String =
            if (language == ConversationLanguage.HINDI) "$PREFIX$startedAt.wav" else "$PREFIX$startedAt.${language.code}.wav"

        /** The recording type a file name says: the tag between the time and ".wav"; none = Hindi. */
        fun languageOf(name: String): ConversationLanguage {
            val parts = name.removePrefix(PREFIX).removeSuffix(PART).split('.')
            return if (parts.size >= 3) ConversationLanguage.fromCode(parts[1]) else ConversationLanguage.HINDI
        }
    }
}
