package app.trace.android.ask

import android.Manifest
import android.os.SystemClock
import android.util.Log
import androidx.annotation.RequiresPermission
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.trace.ai.EmbedKind
import app.trace.ai.ChunkHit
import app.trace.ai.LlmBackend
import app.trace.ai.SearchTuning
import app.trace.ai.Vectors
import app.trace.ai.ask.AnswerStyle
import app.trace.ai.ask.AskPrompt
import app.trace.ai.ask.AskRetrieval
import app.trace.ai.ask.AskSource
import app.trace.ai.ask.Citations
import app.trace.ai.ask.NumberCheck
import app.trace.ai.ask.RetrievalNote
import app.trace.android.TraceApplication
import app.trace.android.ai.AiServices
import app.trace.android.data.Note
import app.trace.android.data.NoteType
import app.trace.speech.Romanizer
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The mic in the input box. */
sealed interface ListenState {
    data object Idle : ListenState
    data class Listening(val elapsedMs: Long, val level: Float) : ListenState
    /** Recording ended; the speech model is writing the words down. */
    data object Transcribing : ListenState
}

data class AskState(
    val llmInstalled: Boolean = false,
    val embeddingInstalled: Boolean = false,
    /** null = Gemma not loaded; otherwise where it runs. */
    val backend: LlmBackend? = null,
    /** When Gemma started loading (SystemClock.elapsedRealtime), or null when it isn't loading. */
    val loadingSince: Long? = null,
    /** Gemma failed to load, in plain words; the screen offers "Try again". */
    val loadError: String? = null,
    /** What's typed in the box at the bottom. */
    val draft: String = "",
    /** This visit's questions and answers, oldest first (decision 291). */
    val turns: List<AskTurn> = emptyList(),
    /** "Ask this note" (decision 236): the one note asked about; null = all notes. */
    val noteOnly: Long? = null,
    /** Which note that is, for the screen, e.g. "Conversation · 6 Dec 2026 · Kal mandi…". */
    val noteOnlyLabel: String? = null,
    /** The speech model voice notes use is imported: the mic shows (decision 293). */
    val micAvailable: Boolean = false,
    val listen: ListenState = ListenState.Idle,
    /** A one-off line under the input (a mic problem); cleared by the next action. */
    val inputNote: String? = null,
) {
    val loadingModel: Boolean get() = loadingSince != null

    /** The newest question is still being answered: Send turns into Stop. */
    val busy: Boolean get() = AskTurns.busy(turns)
}

/**
 * "Ask your notes" (ask.md, decisions 54, 106, 107): retrieve → gate → prompt →
 * streamed answer → checked citations. Since decision 291 the screen keeps a list of
 * this visit's questions; each one is still answered on its own (Gemma never sees the
 * earlier ones), exactly as before.
 */
class AskViewModel(
    private val ai: AiServices,
    private val appScope: CoroutineScope,
    private val listener: QuestionListener,
) : ViewModel() {

    private val _state = MutableStateFlow(
        // Start from what's already known, so "not imported" never flashes on a phone that has it.
        AskState(embeddingInstalled = ai.availability.value.first, llmInstalled = ai.availability.value.second),
    )
    val state: StateFlow<AskState> = _state.asStateFlow()

    private var answerJob: Job? = null
    private var loadJob: Job? = null
    private var listenJob: Job? = null
    private var holdingGemma = false
    /** Between preload() (screen visible) and release() (screen left). */
    private var screenOn = false
    private var nextTurnId = 1
    private val promptDate = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

    init {
        viewModelScope.launch {
            ai.availability.collect { (embedding, llm) ->
                val wasInstalled = _state.value.llmInstalled
                _state.update { it.copy(embeddingInstalled = embedding, llmInstalled = llm) }
                // Gemma was just imported (back from the Models screen): start loading it.
                if (llm && !wasInstalled && screenOn) preload()
            }
        }
        viewModelScope.launch { ai.llm.backend.collect { b -> _state.update { it.copy(backend = b) } } }
    }

    fun setDraft(text: String) = _state.update { it.copy(draft = text, inputNote = null) }

    /** Tapping an earlier question puts it back in the box, to change it and ask again. */
    fun editQuestion(turnId: Int) {
        val question = _state.value.turns.firstOrNull { it.id == turnId }?.question ?: return
        _state.update { it.copy(draft = question, inputNote = null) }
    }

    /**
     * "Ask this note" (decision 236): every question on this screen is answered from note [noteId]
     * alone. Called by the screen when it was opened from a note; calling it again does nothing.
     */
    fun limitTo(noteId: Long) {
        if (_state.value.noteOnly == noteId) return
        _state.update { it.copy(noteOnly = noteId) }
        viewModelScope.launch {
            val note = ai.allNotes.filterNotNull().first().firstOrNull { it.id == noteId }
            _state.update { it.copy(noteOnlyLabel = note?.let(::labelOf) ?: "This note was deleted.") }
        }
    }

    /**
     * The screen came on: start loading Gemma now, so most of its load time
     * passes while you type (ask.md §5). Also checks whether the mic can be offered.
     */
    fun preload() {
        screenOn = true
        viewModelScope.launch {
            val mic = withContext(Dispatchers.IO) { listener.available() }
            _state.update { it.copy(micAvailable = mic) }
        }
        if (!ai.llmInstalled.value) return
        // Hold Gemma while this screen is open (a background summary may hold it too).
        if (!holdingGemma) {
            holdingGemma = true
            ai.acquireGemma()
        }
        if (ai.llm.isLoaded || loadJob?.isActive == true) return
        _state.update { it.copy(loadingSince = SystemClock.elapsedRealtime(), loadError = null) }
        loadJob = appScope.launch {
            try {
                ai.llm.load()
            } catch (t: Throwable) {
                Log.e(TAG, "Gemma failed to load", t)
                _state.update { it.copy(loadError = plainError(t, whileLoading = true)) }
            } finally {
                _state.update { it.copy(loadingSince = null) }
            }
        }
    }

    /** "Try again" after Gemma failed to load. */
    fun retryLoad() = preload()

    /** The screen went away (not a rotation): stop answering and listening, free Gemma's memory (decision 102). */
    fun release() {
        screenOn = false
        answerJob?.cancel()
        listener.cancel()
        if (holdingGemma) {
            holdingGemma = false
            appScope.launch { ai.releaseGemma() } // closes Gemma unless a summary is being written
        }
    }

    override fun onCleared() {
        listener.cancel() // a recording still going ends; its file is deleted
    }

    fun stop() {
        answerJob?.cancel()
    }

    /** Asks what's in the box; the box empties as the question moves into the chat. */
    fun ask() {
        val question = _state.value.draft.trim()
        if (startTurn(question)) _state.update { it.copy(draft = "") }
    }

    /** "Ask again" under a stopped or failed answer. */
    fun askAgain(turnId: Int) {
        _state.value.turns.firstOrNull { it.id == turnId }?.let { startTurn(it.question) }
    }

    /** Adds [question] to the chat and answers it. False if it can't be asked now. */
    private fun startTurn(question: String): Boolean {
        val current = _state.value
        if (question.isEmpty() || current.busy || !current.llmInstalled) return false
        val id = nextTurnId++
        _state.update { it.copy(turns = AskTurns.start(it.turns, id, question), inputNote = null) }
        val noteOnly = current.noteOnly
        answerJob = viewModelScope.launch { answer(id, question, noteOnly) }
        return true
    }

    private fun updateTurn(id: Int, change: (AskTurn) -> AskTurn) =
        _state.update { it.copy(turns = AskTurns.update(it.turns, id, change)) }

    private suspend fun answer(id: Int, question: String, noteOnly: Long?) {
        val started = System.currentTimeMillis()
        try {
            // Language, script and length of the answer follow the question (decisions 140-142).
            val style = AnswerStyle.of(question)
            val (sources, byId) = if (noteOnly != null) retrieveInNote(noteOnly, question) else retrieve(question, style)
            if (sources.isEmpty() && noteOnly != null) {
                // No gate for one note (you chose it): this only happens when it has no text (yet).
                val message = if (byId.isEmpty()) "This note was deleted." else "This note has no text to ask about yet."
                updateTurn(id) { it.copy(phase = TurnPhase.DONE, message = message) }
                return
            }
            if (sources.isEmpty()) {
                // The gate (ask.md §3): no model call when nothing relevant was found.
                updateTurn(id) { it.copy(phase = TurnPhase.DONE, message = "I couldn't find anything about that in your notes.") }
                return
            }
            updateTurn(id) { it.copy(phase = TurnPhase.ANSWERING, sources = sources, sourceNotes = byId) }
            val today = LocalDate.now().format(promptDate)
            val system = AskPrompt.systemInstruction(today, style)
            // Gemma reads every note in a-z letters (decision 156): a Devanagari note ("किताबें वापस
            // करनी हैं") next to a Roman question ("kitaabon…") and a "never Devanagari" rule was
            // answered "couldn't find". The screen still shows the notes as written.
            val forModel = sources.map { s -> if (s.text.any { it in 'ऀ'..'ॿ' }) s.copy(text = Romanizer.romanize(s.text)) else s }
            val user = AskPrompt.userMessage(forModel, question, style.language)
            if (!holdingGemma) {
                // Normally taken in preload(); here too, so release() always frees what this screen used.
                holdingGemma = true
                ai.acquireGemma()
            }
            ai.answering.value = true
            val answer = StringBuilder()
            // An answer written in Devanagari anyway is shown romanized (decision 141). In "Ask this note",
            // "couldn't find that in your notes" is shown as "…in this note" (only one note was read).
            fun shown(raw: String): String = AnswerStyle.displayText(raw, Romanizer::romanize)
                .let { if (noteOnly != null) AskPrompt.inOneNote(it) else it }
            try {
                ai.llm.generate(system, user, maxOutputTokens = style.maxAnswerTokens).collect { piece ->
                    answer.append(piece)
                    val text = shown(answer.toString())
                    updateTurn(id) { it.copy(answer = text) }
                }
            } finally {
                ai.answering.value = false
            }
            // Numbers are locked to the notes each sentence cites (decisions 159, 180): "111" for note [1]'s
            // "11" is repaired, any other number not in those notes gets a warning.
            val shownBySource = sources.zip(forModel).associate { (s, m) -> s.number to listOf(s.text, m.text, s.date) }
            val numbers = NumberCheck.check(shown(answer.toString()), shownBySource, listOf(today, question))
            if (numbers.repaired.isNotEmpty() || numbers.unverified.isNotEmpty()) {
                Log.w(TAG, "Answer numbers: repaired ${numbers.repaired}, not in the notes ${numbers.unverified}")
            }
            val checked = Citations.check(numbers.text, sources.size)
            val seconds = (System.currentTimeMillis() - started) / 1000.0
            updateTurn(id) {
                it.copy(
                    phase = TurnPhase.DONE,
                    checked = checked,
                    unverifiedNumbers = numbers.unverified,
                    timing = "${"%.1f".format(Locale.ENGLISH, seconds)} s on ${ai.llm.backend.value ?: "?"}",
                )
            }
        } catch (e: CancellationException) {
            updateTurn(id, AskTurns::stop)
            throw e
        } catch (t: Throwable) {
            Log.e(TAG, "Ask failed", t)
            updateTurn(id) { it.copy(phase = TurnPhase.FAILED, message = plainError(t, whileLoading = !ai.llm.isLoaded)) }
        }
    }

    // ---- The mic (decision 293) ----

    /** Starts recording a spoken question. The screen checks the microphone permission first. */
    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    fun listen() {
        if (_state.value.listen != ListenState.Idle || listenJob?.isActive == true) return
        _state.update { it.copy(listen = ListenState.Listening(0, 0f), inputNote = null) }
        listenJob = viewModelScope.launch {
            try {
                val heard = listener.listen(
                    onProgress = { ms, level -> _state.update { it.copy(listen = ListenState.Listening(ms, level)) } },
                    onTranscribing = { _state.update { it.copy(listen = ListenState.Transcribing) } },
                )
                when {
                    heard == null -> Unit // cancelled
                    heard.isBlank() -> _state.update {
                        it.copy(inputNote = "Didn't catch any words. Tap the mic and try again, a little closer to the phone.")
                    }
                    else -> _state.update { it.copy(draft = AskTurns.appendSpoken(it.draft, heard)) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SecurityException) {
                Log.w(TAG, "Recording refused", e)
                micPermissionDenied()
            } catch (t: Throwable) {
                Log.e(TAG, "Listening failed", t)
                _state.update {
                    it.copy(inputNote = "The microphone or the speech model didn't work (${t.message ?: t.javaClass.simpleName}). You can type the question instead.")
                }
            } finally {
                _state.update { it.copy(listen = ListenState.Idle) }
            }
        }
    }

    /** "Done speaking": the words are written down and put in the box (not sent: you check them first). */
    fun stopListening() = listener.stop()

    fun cancelListening() = listener.cancel()

    fun micPermissionDenied() = _state.update {
        it.copy(inputNote = "To ask by voice, allow Trace to use the microphone: Android settings → Apps → Trace → Permissions.")
    }

    // ---- Finding the notes Gemma reads (unchanged) ----

    /** Hybrid retrieval over every note (AskRetrieval); the embedding model is optional. */
    private suspend fun retrieve(question: String, style: AnswerStyle): Pair<List<AskSource>, Map<Long, Note>> = withContext(Dispatchers.Default) {
        // Off the main thread: scanning every note's text for the keywords takes a moment with thousands of notes.
        val notes = (ai.allNotes.value ?: emptyList()).filter { !it.transcriptPending && it.text.isNotBlank() }
        val byId = notes.associateBy { it.id }
        // The summary goes separately: retrieval shows it whole and drops vector chunks that fall inside it.
        val retrievalNotes = notes.map { RetrievalNote(it.id, it.text, it.createdAt, kindOf(it), it.summary) }
        val queryVector = ai.embedder.value?.embed(question, EmbedKind.QUERY)
        val hits = queryVector?.let {
            ai.index.search(it, SearchTuning.VECTOR_DEPTH, SearchTuning.SIMILARITY_FLOOR, SearchTuning.RELATIVE_WINDOW)
        }.orEmpty()
        // Every chunk of a chosen note scored against the question: a long conversation's useful
        // pieces are rarely all among the 30 best chunks overall (decision 143).
        val chunkScores: (Long) -> List<ChunkHit> = { id ->
            if (queryVector == null) emptyList()
            else ai.index.chunksOf(id).map { c -> ChunkHit(id, c.ordinal, c.start, c.end, Vectors.dot(queryVector, c.vector)) }
        }
        val words = AskRetrieval.keywords(question)
        val sources = AskRetrieval.select(
            notes = retrievalNotes.associateBy { it.id },
            vectorHits = hits,
            keywordRanking = AskRetrieval.keywordRanking(retrievalNotes, words),
            keywords = words,
            formatDate = { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(promptDate) },
            tokenBudget = style.noteBudget,
            chunkScores = chunkScores,
        )
        sources to sources.mapNotNull { s -> byId[s.noteId]?.let { s.noteId to it } }.toMap()
    }

    /**
     * "Ask this note": what Gemma reads of one note (AskRetrieval.selectInNote). Empty sources with
     * the note in the map = the note has no text yet; an empty map = the note is gone.
     */
    private suspend fun retrieveInNote(noteId: Long, question: String): Pair<List<AskSource>, Map<Long, Note>> = withContext(Dispatchers.Default) {
        val note = ai.allNotes.value?.firstOrNull { it.id == noteId } ?: return@withContext emptyList<AskSource>() to emptyMap()
        if (note.transcriptPending) return@withContext emptyList<AskSource>() to mapOf(note.id to note)
        val queryVector = ai.embedder.value?.embed(question, EmbedKind.QUERY)
        // Every chunk of the note scored against the question (empty without the search model).
        val scored = queryVector?.let { q ->
            ai.index.chunksOf(noteId).map { c -> ChunkHit(noteId, c.ordinal, c.start, c.end, Vectors.dot(q, c.vector)) }
        }.orEmpty()
        val source = AskRetrieval.selectInNote(
            note = RetrievalNote(note.id, note.text, note.createdAt, kindOf(note), note.summary),
            scored = scored,
            keywords = AskRetrieval.keywords(question),
            formatDate = { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(promptDate) },
        )
        listOfNotNull(source) to mapOf(note.id to note)
    }

    /** e.g. "Voice note · 4 Dec 2026 · Kapoor ji bole invoice Friday…" */
    private fun labelOf(note: Note): String {
        val kind = kindOf(note).replaceFirstChar { it.uppercase() }
        val date = Instant.ofEpochMilli(note.createdAt).atZone(ZoneId.systemDefault()).format(promptDate)
        val start = note.text.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        val preview = if (start.length > 60) start.take(60).trimEnd() + "…" else start
        return listOf(kind, date, preview).filter { it.isNotEmpty() }.joinToString(" · ")
    }

    private fun kindOf(note: Note) = when (note.type) {
        NoteType.TEXT -> "text"
        NoteType.VOICE -> "voice note"
        NoteType.CONVERSATION -> "conversation"
        // Other note kinds added later (e.g. screenshots) are described by their name.
        else -> note.type.name.lowercase()
    }

    companion object {
        private const val TAG = "TraceAi"

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as TraceApplication
                AskViewModel(app.ai, app.appScope, QuestionListener(app.speechModels, File(app.cacheDir, "ask"), app.appScope))
            }
        }
    }
}
