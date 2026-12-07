package app.trace.android.ask

import android.util.Log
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
import app.trace.ai.ask.CheckedAnswer
import app.trace.ai.ask.Citations
import app.trace.ai.ask.NumberCheck
import app.trace.ai.ask.RetrievalNote
import app.trace.android.TraceApplication
import app.trace.android.ai.AiServices
import app.trace.android.data.Note
import app.trace.android.data.NoteType
import app.trace.speech.Romanizer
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

data class AskState(
    val llmInstalled: Boolean = false,
    val embeddingInstalled: Boolean = false,
    /** null = Gemma not loaded; otherwise where it runs. */
    val backend: LlmBackend? = null,
    val loadingModel: Boolean = false,
    /** Retrieving or answering right now. */
    val busy: Boolean = false,
    val question: String = "",
    /** The answer as it streams in (raw), then the checked version in [checked]. */
    val answer: String = "",
    val checked: CheckedAnswer? = null,
    /** Numbers in the answer that aren't in the notes (decision 159): shown with a warning. */
    val unverifiedNumbers: List<String> = emptyList(),
    val sources: List<AskSource> = emptyList(),
    /** The notes behind [sources], for the "open note" dialog. */
    val sourceNotes: Map<Long, Note> = emptyMap(),
    /** A one-line message instead of an answer (gate, model missing, error). */
    val message: String? = null,
    /** e.g. "Answered in 6.2 s on GPU". */
    val timing: String? = null,
    /** "Ask this note" (decision 236): the one note asked about; null = all notes. */
    val noteOnly: Long? = null,
    /** Which note that is, for the screen, e.g. "Conversation · 6 Dec 2026 · Kal mandi…". */
    val noteOnlyLabel: String? = null,
)

/**
 * "Ask your notes" (ask.md, decisions 54, 106, 107): retrieve → gate → prompt →
 * streamed answer → checked citations.
 */
class AskViewModel(private val ai: AiServices, private val appScope: CoroutineScope) : ViewModel() {

    private val _state = MutableStateFlow(AskState())
    val state: StateFlow<AskState> = _state.asStateFlow()

    private var answerJob: Job? = null
    private var holdingGemma = false
    private val promptDate = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

    init {
        viewModelScope.launch {
            ai.availability.collect { (embedding, llm) ->
                _state.update { it.copy(embeddingInstalled = embedding, llmInstalled = llm) }
            }
        }
        viewModelScope.launch { ai.llm.backend.collect { b -> _state.update { it.copy(backend = b) } } }
    }

    fun setQuestion(text: String) = _state.update { it.copy(question = text) }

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
     * passes while you type (ask.md §5).
     */
    fun preload() {
        if (!ai.llmInstalled.value) return
        // Hold Gemma while this screen is open (a background summary may hold it too).
        if (!holdingGemma) {
            holdingGemma = true
            ai.acquireGemma()
        }
        if (ai.llm.isLoaded) return
        _state.update { it.copy(loadingModel = true) }
        appScope.launch {
            try {
                ai.llm.load()
            } catch (t: Throwable) {
                Log.e(TAG, "Gemma failed to load", t)
                _state.update { it.copy(message = "The Ask model couldn't start: ${t.message ?: t.javaClass.simpleName}") }
            } finally {
                _state.update { it.copy(loadingModel = false) }
            }
        }
    }

    /** The screen went away (not a rotation): stop answering and free Gemma's memory (decision 102). */
    fun release() {
        answerJob?.cancel()
        if (holdingGemma) {
            holdingGemma = false
            appScope.launch { ai.releaseGemma() } // closes Gemma unless a summary is being written
        }
    }

    fun stop() {
        answerJob?.cancel()
    }

    fun ask() {
        val question = _state.value.question.trim()
        if (question.isEmpty() || _state.value.busy) return
        if (!ai.llmInstalled.value) {
            _state.update { it.copy(message = "Import the Ask model (Gemma 4 E2B) first: ⋮ → Models.") }
            return
        }
        _state.update {
            AskState(
                llmInstalled = it.llmInstalled, embeddingInstalled = it.embeddingInstalled, backend = it.backend,
                question = it.question, busy = true, noteOnly = it.noteOnly, noteOnlyLabel = it.noteOnlyLabel,
            )
        }
        val noteOnly = _state.value.noteOnly
        answerJob = viewModelScope.launch {
            val started = System.currentTimeMillis()
            try {
                // Language, script and length of the answer follow the question (decisions 140-142).
                val style = AnswerStyle.of(question)
                val (sources, byId) = if (noteOnly != null) retrieveInNote(noteOnly, question) else retrieve(question, style)
                if (sources.isEmpty() && noteOnly != null) {
                    // No gate for one note (you chose it): this only happens when it has no text (yet).
                    _state.update { it.copy(message = if (byId.isEmpty()) "This note was deleted." else "This note has no text to ask about yet.") }
                    return@launch
                }
                if (sources.isEmpty()) {
                    // The gate (ask.md §3): no model call when nothing relevant was found.
                    _state.update { it.copy(message = "I couldn't find anything about that in your notes.") }
                    return@launch
                }
                _state.update { it.copy(sources = sources, sourceNotes = byId) }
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
                try {
                    ai.llm.generate(system, user, maxOutputTokens = style.maxAnswerTokens).collect { piece ->
                        answer.append(piece)
                        // An answer written in Devanagari anyway is shown romanized (decision 141).
                        val shown = AnswerStyle.displayText(answer.toString(), Romanizer::romanize)
                        _state.update { it.copy(answer = shown) }
                    }
                } finally {
                    ai.answering.value = false
                }
                // Numbers are locked to the notes each sentence cites (decisions 159, 180): "111" for note [1]'s
                // "11" is repaired, any other number not in those notes gets a warning.
                val shownBySource = sources.zip(forModel).associate { (s, m) -> s.number to listOf(s.text, m.text, s.date) }
                val numbers = NumberCheck.check(AnswerStyle.displayText(answer.toString(), Romanizer::romanize), shownBySource, listOf(today, question))
                if (numbers.repaired.isNotEmpty() || numbers.unverified.isNotEmpty()) {
                    Log.w(TAG, "Answer numbers: repaired ${numbers.repaired}, not in the notes ${numbers.unverified}")
                }
                val checked = Citations.check(numbers.text, sources.size)
                val seconds = (System.currentTimeMillis() - started) / 1000.0
                _state.update {
                    it.copy(checked = checked, unverifiedNumbers = numbers.unverified, timing = "Answered in ${"%.1f".format(seconds)} s on ${ai.llm.backend.value ?: "?"}")
                }
            } catch (e: CancellationException) {
                _state.update { it.copy(timing = "Stopped") }
                throw e
            } catch (t: Throwable) {
                Log.e(TAG, "Ask failed", t)
                _state.update { it.copy(message = "Something went wrong: ${t.message ?: t.javaClass.simpleName}") }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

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
                AskViewModel(app.ai, app.appScope)
            }
        }
    }
}
