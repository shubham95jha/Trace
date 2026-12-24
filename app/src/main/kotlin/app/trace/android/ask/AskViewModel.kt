package app.trace.android.ask

import app.trace.ai.ask.PlannedTask
import android.Manifest
import android.graphics.ImageDecoder
import android.net.Uri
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
import app.trace.ai.ask.AnswerStream
import app.trace.ai.ask.AnswerStyle
import app.trace.ai.ask.AskFilter
import app.trace.ai.ask.AskImage
import app.trace.ai.ask.AskPrompt
import app.trace.ai.ask.AskRetrieval
import app.trace.ai.ask.AskSource
import app.trace.ai.ask.Citations
import app.trace.ai.ask.CodeAnswers
import app.trace.ai.ask.FilterPart
import app.trace.ai.ask.FollowUp
import app.trace.ai.ask.FollowUps
import app.trace.ai.ask.MoneyLines
import app.trace.ai.ask.NoteReminder
import app.trace.ai.ask.NumberCheck
import app.trace.ai.ask.PersonName
import app.trace.ai.ask.PromptTokens
import app.trace.ai.ask.QuestionFilters
import app.trace.ai.ask.RetrievalNote
import app.trace.ai.ask.TaskLists
import app.trace.ai.ask.TaskSources
import app.trace.android.search.LooseRoman
import app.trace.android.TraceApplication
import app.trace.android.feedback.AnswerFeedback
import app.trace.android.feedback.FeedbackLog
import app.trace.android.feedback.Rating
import app.trace.android.ai.AiServices
import app.trace.android.ai.GemmaLoader
import app.trace.android.ai.GemmaWork
import app.trace.android.errors.ErrorLog
import app.trace.android.data.Note
import app.trace.android.data.NoteType
import app.trace.android.data.textWithImage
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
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
    /** What Gemma is writing in the background ("a conversation summary"), or null; a question waits for it. */
    val gemmaBusy: String? = null,
    /** Gemma failed to load, in plain words; the screen offers "Try again". */
    val loadError: String? = null,
    /** What's typed in the box at the bottom. */
    val draft: String = "",
    /** This visit's questions and answers, oldest first (decision 291). */
    val turns: List<AskTurn> = emptyList(),
    /** "Ask this note" (decision 236): the one note asked about; null = all notes. */
    val noteOnly: Long? = null,
    /** Which note that is, for the screen, e.g. "Conversation · 6 Dec 2026 · Kal mandi…"; also the scope's line. */
    val noteOnlyLabel: String? = null,
    /** "Ask about these" (decisions 465-467): only these notes or this tag; null = all notes. */
    val scope: AskScope? = null,
    /** The speech model voice notes use is imported: the mic shows (decision 293). */
    val micAvailable: Boolean = false,
    val listen: ListenState = ListenState.Idle,
    /** The image attached above the box, if any (decisions 430–434); questions use its text while it's there. */
    val image: AttachedImage? = null,
    /** A one-off line under the input (a mic problem); cleared by the next action. */
    val inputNote: String? = null,
) {
    val loadingModel: Boolean get() = loadingSince != null

    /** The phone's screen stays on while Gemma loads or writes, and only then: going dark cancelled the answer (decision 892). */
    val keepsScreenOn: Boolean get() = loadingModel || busy

    /** Every question here is about one note: opened from it, or from a search that found only it. */
    val oneNote: Boolean get() = noteOnly != null || scope?.ids?.size == 1

    /** Asking a tag's or a search's notes (decision 896): "this note only" would be wrong. */
    val severalNotes: Boolean get() = scope != null && !oneNote

    /** The newest question is still being answered: Send turns into Stop. */
    val busy: Boolean get() = AskTurns.busy(turns)
}

/**
 * "Ask your notes" (ask.md, decisions 54, 106, 107): retrieve → gate → prompt →
 * streamed answer → checked citations. Since decision 291 the screen keeps a list of
 * this visit's questions; each one is answered on its own (Gemma never sees the
 * earlier ones), except a short follow-up such as "and tomorrow?" (decision 898).
 */
class AskViewModel(
    private val ai: AiServices,
    private val appScope: CoroutineScope,
    private val listener: QuestionListener,
    private val images: AskImageReader,
    /** The People list (decision 390), for names in a question (decision 521). */
    private val people: suspend () -> List<PersonName> = { emptyList() },
    /** Where 👍 / 👎 go (decision 581); null in tests. */
    private val feedback: FeedbackLog? = null,
    /** "0.1.0-dev (1)", saved with each rating. */
    private val appVersion: String = "",
    /** Every task, for "tasks for today" answers (decision 670) and as a source (735); none in tests. */
    private val tasks: suspend () -> List<PlannedTask> = { emptyList() },
    /** The reminders set on notes, for "What reminders do I have?" (decision 897); none in tests. */
    private val noteReminders: (List<Note>) -> List<NoteReminder> = { emptyList() },
    /** What Gemma is writing in the background (GemmaWork). */
    private val gemmaBusy: Flow<String?> = flowOf(null),
) : ViewModel() {

    private val _state = MutableStateFlow(
        // Start from what's already known, so "not imported" never flashes on a phone that has it.
        AskState(embeddingInstalled = ai.availability.value.first, llmInstalled = ai.availability.value.second),
    )
    val state: StateFlow<AskState> = _state.asStateFlow()

    private var answerJob: Job? = null
    private val loader = GemmaLoader(appScope, { ai.llm.isLoaded }, { ai.loadGemma() }, SystemClock::elapsedRealtime) { t ->
        Log.e(TAG, "Gemma failed to load", t)
        ErrorLog.caught(ErrorLog.Feature.GEMMA_LOAD, t)
    }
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
        viewModelScope.launch {
            ai.llm.backend.collect { b ->
                _state.update { it.copy(backend = b) }
                if (b != null) loader.clearError() // loaded after all, whoever asked for it
            }
        }
        viewModelScope.launch { gemmaBusy.collect { b -> _state.update { it.copy(gemmaBusy = b) } } }
        viewModelScope.launch {
            loader.state.collect { l -> _state.update { it.copy(loadingSince = l.since, loadError = l.error?.let { t -> plainError(t, whileLoading = true) }) } }
        }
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

    /** "Ask about these": every question here is answered from [scope]'s notes only. Calling it again does nothing. */
    fun limitToScope(scope: AskScope) {
        if (_state.value.scope == scope) return
        _state.update { it.copy(scope = scope, noteOnlyLabel = scope.label) }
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
        loader.start()
    }

    /** "Try again" after Gemma failed to load. */
    fun retryLoad() = preload()

    /**
     * The screen went away (not a rotation): stop answering and listening, let go of Gemma (decision 102). It stays
     * loaded for a minute while you're still in Trace, so coming back doesn't wait (decision 891).
     */
    fun release() {
        screenOn = false
        answerJob?.cancel()
        listener.cancel()
        if (holdingGemma) {
            holdingGemma = false
            appScope.launch { ai.releaseGemma(keep = true) }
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
        // An attached image that isn't ready or has no text used to be left out without a word, so the
        // question went to the notes and came back "couldn't find anything" (decision 555).
        val image = _state.value.image
        AskTurns.imageNotReady(attached = image != null, reading = image?.reading == true, usable = image?.usable == true)?.let { note ->
            if (question.isNotEmpty()) _state.update { it.copy(inputNote = note) }
            return
        }
        if (startTurn(question)) _state.update { it.copy(draft = "") }
    }

    /** "Ask again" under a stopped or failed answer: the same question, with the image it had (and a filter chosen with ×). */
    fun askAgain(turnId: Int) {
        _state.value.turns.firstOrNull { it.id == turnId }?.let { startTurn(it.question, it.image, it.filter?.takeIf { _ -> it.filterChosen }, goesOnFrom(it)) }
    }

    /** "Ask it on its own" under a follow-up (decision 898): the same question, without the ones before it. */
    fun askAlone(turnId: Int) {
        _state.value.turns.firstOrNull { it.id == turnId }?.let { startTurn(it.question, it.image, before = emptyList()) }
    }

    /** Asked again, a follow-up goes on from the questions it had before it, and any other question from none. */
    private fun goesOnFrom(turn: AskTurn): List<AskTurn> = if (turn.followUp) _state.value.turns.takeWhile { it.id != turn.id } else emptyList()

    /** The × on a filter chip (decision 520): the same question again, as a new turn, without that part of the filter. */
    fun removeFilterPart(turnId: Int, part: FilterPart) {
        val turn = _state.value.turns.firstOrNull { it.id == turnId } ?: return
        val filter = turn.filter ?: return
        startTurn(turn.question, turn.image, filter.without(part), goesOnFrom(turn))
    }

    /**
     * Adds [question] to the chat and answers it. False if it can't be asked now. The image above the box
     * goes with it while one is attached and read (decision 431); [image] is for "Ask again".
     */
    private fun startTurn(question: String, image: TurnImage? = currentTurnImage(), filter: AskFilter? = null, before: List<AskTurn> = _state.value.turns): Boolean {
        val current = _state.value
        if (question.isEmpty() || current.busy || !current.llmInstalled) return false
        val id = nextTurnId++
        _state.update { it.copy(turns = AskTurns.start(it.turns, id, question, image, filter), inputNote = null) }
        val noteOnly = current.noteOnly
        val scope = current.scope
        val follow = if (image == null) FollowUps.of(question, AskTurns.askedBefore(before)) else null
        answerJob = viewModelScope.launch { answer(id, question, noteOnly, image, scope, filter, follow) }
        return true
    }

    private fun currentTurnImage(): TurnImage? =
        _state.value.image?.takeIf { it.usable }?.let { TurnImage(it.text, it.thumbnail) }

    private fun updateTurn(id: Int, change: (AskTurn) -> AskTurn) =
        _state.update { it.copy(turns = AskTurns.update(it.turns, id, change)) }

    // ---- An attached image (decisions 430–434) ----

    private var nextImageId = 1
    private var imageJob: Job? = null

    /** An image came back from the photo picker: read its text in the background. Replaces any earlier one. */
    fun attach(uri: Uri) {
        imageJob?.cancel()
        val id = nextImageId++
        _state.update { it.copy(image = AttachedImage(id, uri), inputNote = null) }
        imageJob = viewModelScope.launch {
            val read = try {
                images.read(uri)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w(TAG, "Attached image not readable", t)
                updateImage(id) { it.copy(reading = false, error = imageError(t)) }
                return@launch
            }
            updateImage(id) { it.copy(reading = false, text = read.text, thumbnail = read.thumbnail) }
        }
    }

    /** The × on the image chip. Questions already asked keep what they read. */
    fun removeImage() {
        imageJob?.cancel()
        _state.update { it.copy(image = null) }
    }

    /**
     * 👍 / 👎 under an answer (decisions 580–582): shown at once, written to the private feedback file off the main
     * thread. NONE takes a rating back; the same answer keeps one id, so the newest rating is the one that counts.
     */
    fun rate(turnId: Int, rating: Rating, rightAnswer: String?) {
        val turn = _state.value.turns.firstOrNull { it.id == turnId } ?: return
        val id = turn.feedbackId ?: "ask-${System.currentTimeMillis()}-$turnId"
        val rated = turn.copy(rating = rating, rightAnswer = if (rating == Rating.DOWN) rightAnswer else null, feedbackId = id)
        updateTurn(turnId) { rated }
        val log = feedback ?: return
        val entry = AskTurns.feedback(rated, id, System.currentTimeMillis(), appVersion) ?: return
        appScope.launch(Dispatchers.IO) {
            try {
                log.record(entry)
            } catch (t: Throwable) {
                Log.w(TAG, "Saving a rating failed", t)
            }
        }
    }

    /** "Save to Trace" on the chip: a screenshot note, as "Import images" makes (decision 434). */
    fun saveImage() {
        val image = _state.value.image ?: return
        if (image.save == ImageSave.SAVING || image.save == ImageSave.SAVED || image.save == ImageSave.ALREADY) return
        updateImage(image.id) { it.copy(save = ImageSave.SAVING) }
        // On the app's scope: leaving the screen doesn't stop a save half-way.
        appScope.launch {
            val result = try {
                images.save(image.uri)
            } catch (t: Throwable) {
                Log.w(TAG, "Saving the attached image failed", t)
                ImageSave.FAILED
            }
            updateImage(image.id) { it.copy(save = result) }
        }
    }

    private fun updateImage(id: Int, change: (AttachedImage) -> AttachedImage) =
        _state.update { s -> if (s.image?.id == id) s.copy(image = change(s.image)) else s }

    private fun imageError(t: Throwable): String = when (t) {
        is OutOfMemoryError -> "This image is too big for the phone's memory right now. Try a smaller one."
        is java.io.IOException, is ImageDecoder.DecodeException, is SecurityException -> "Couldn't open this image. Try picking it again."
        else -> "Couldn't read the text in this image (${(t.message ?: t.javaClass.simpleName).take(80)})."
    }

    private suspend fun answer(id: Int, question: String, noteOnly: Long?, image: TurnImage?, scope: AskScope? = null, chosenFilter: AskFilter? = null, follow: FollowUp? = null) {
        val started = System.currentTimeMillis()
        try {
            // Language, script and length of the answer follow the question (decisions 140-142).
            val style = AnswerStyle.of(question)
            // A follow-up is searched, dated and counted as the whole question it stands for (decision 898).
            val full = follow?.full ?: question
            if (follow != null) updateTurn(id) { it.copy(full = full, followUp = true) }
            // The image's text as Gemma reads it (decision 432): cut to size, in a-z letters like the notes.
            val imageForModel = image?.let { AskImage.forModel(it.text).text }?.let(::romanizedIfDevanagari)
            // It shares the notes' budget, and its start helps find related notes (decision 433).
            val budget = AskImage.noteBudget(if (noteOnly != null) AskRetrieval.NOTE_ONLY_BUDGET else style.noteBudget, imageForModel)
            val searchText = AskImage.searchText(full, image?.text)
            val meaning = QuestionVector(ai.embedder.value?.let { e -> { e.embed(searchText, EmbedKind.QUERY) } }) { t ->
                Log.e(TAG, "The search model failed; words only", t)
                ErrorLog.caught(ErrorLog.Feature.EMBEDDING, t)
            }
            val today = LocalDate.now().format(promptDate)
            val system = AskPrompt.systemInstruction(today, style, image = imageForModel != null)
            // The whole prompt must fit Gemma's 4,096 tokens with the answer (decision 525): if the estimate says
            // it doesn't, the notes are chosen again with a smaller budget.
            // "Did I already pay it?" with a matching task: Gemma reads only the notes, code adds the task's state (decision 742).
            var stateTasks = emptyList<PlannedTask>()
            fun stateHint() = TaskSources.STATE_HINT.takeIf { stateTasks.isNotEmpty() }
            fun userMessage(sources: List<AskSource>) =
                AskPrompt.userMessage(TaskSources.forGemma(sources, stateTasks.isNotEmpty()).map { s -> s.copy(text = modelText(s.text, full)) }, question, style.language, imageForModel, stateHint(), follow?.earlier.orEmpty())
            val (sources, byId) = if (noteOnly != null) {
                PromptTokens.fit<Pair<List<AskSource>, Map<Long, Note>>>(budget, system, style.maxAnswerTokens, { userMessage(it.first) }) { b ->
                    retrieveInNote(noteOnly, full, meaning, b)
                }
            } else {
                // With a scope only its notes are read, so only they can be cited (decision 467).
                val askable = ai.allNotes.value.orEmpty().filter { !it.transcriptPending }
                val allowed = scope?.allowed(askable.filter { it.textWithImage.isNotBlank() })
                if (allowed != null && allowed.isEmpty()) {
                    updateTurn(id) { it.copy(phase = TurnPhase.DONE, message = scope.emptyMessage, path = AnswerFeedback.Path.MESSAGE) }
                    return
                }
                // What the question says about which notes (decisions 520–521): a date, kinds, people.
                val zone = ZoneId.systemDefault()
                val filter = chosenFilter ?: QuestionFilters.parse(full, LocalDate.now(zone), loadPeople(), Romanizer::romanize)
                val candidates = askable.filter { allowed == null || it.id in allowed }.map(::retrievalNote)
                updateTurn(id) { it.copy(filter = filter.takeIf { f -> f.active }) }
                // Counting notes and adding up amounts are done by code, not Gemma (decisions 522–523). Not with an
                // attached image: then the question is about the image.
                // Tasks aren't notes: only for questions about everything, never in a scope or with an image.
                val planned = if (scope == null && image == null) tasks() else emptyList()
                val reminders = if (scope == null && image == null) noteReminders(ai.allNotes.value.orEmpty()) else emptyList()
                val code = if (image == null) {
                    withContext(Dispatchers.Default) {
                        CodeAnswers.answer(full, filter, candidates, zone, ::formatDate, style.language, Romanizer::romanize, planned = planned, reminders = reminders)
                    }
                } else null
                if (code != null) {
                    val notesById = ai.allNotes.value.orEmpty().associateBy { it.id } // a reminder may be on a note without a transcript yet
                    val seconds = (System.currentTimeMillis() - started) / 1000.0
                    updateTurn(id) {
                        it.copy(
                            phase = TurnPhase.DONE,
                            answer = code.text,
                            checked = Citations.check(code.text, code.sources.size),
                            sources = code.sources,
                            sourceNotes = code.sources.mapNotNull { s -> notesById[s.noteId]?.let { n -> s.noteId to n } }.toMap(),
                            byCode = true,
                            path = code.kind.name.lowercase(),
                            timing = "${"%.1f".format(Locale.ENGLISH, seconds)} s",
                        )
                    }
                    return
                }
                // Off the main thread: a named day is looked for in every note's text.
                val matching = if (filter.active) {
                    withContext(Dispatchers.Default) { candidates.filter { filter.matches(it, zone) && it.text.isNotBlank() }.map { it.id }.toSet() }
                } else null
                // A filter that matches nothing is dropped, and the screen says so: better an answer from all
                // notes than "couldn't find" because of a misread date.
                val dropped = matching != null && matching.isEmpty()
                if (dropped) updateTurn(id) { it.copy(filterDropped = true) }
                val narrowed = if (matching == null || dropped) allowed else matching
                val words = AskRetrieval.keywords(full, Romanizer::romanize) - QuestionFilters.filterWords(full, filter)
                // Matching tasks are one more source after the notes (decision 735).
                val matchingTasks = withContext(Dispatchers.Default) { TaskSources.match(full, planned, Romanizer::romanize) { LooseRoman.key(it).key } }
                if (TaskSources.stateByCode(full, matchingTasks)) stateTasks = matchingTasks
                PromptTokens.fit<Pair<List<AskSource>, Map<Long, Note>>>(budget, system, style.maxAnswerTokens, { userMessage(it.first) }) { b ->
                    val (found, notesById) = retrieve(meaning, b, narrowed, words, follow?.noteIds.orEmpty())
                    (found + listOfNotNull(TaskSources.source(found.size + 1, matchingTasks))) to notesById
                }
            }
            if (meaning.failed) updateTurn(id) { it.copy(wordsOnly = true) }
            if (sources.isEmpty() && noteOnly != null) {
                // No gate for one note (you chose it): this only happens when it has no text (yet).
                val note = byId[noteOnly]
                val message = when {
                    note == null -> "This note was deleted."
                    note.transcriptPending -> "This recording isn't written down yet. Ask again when its transcript is ready."
                    else -> "This note has no text to ask about yet."
                }
                updateTurn(id) { it.copy(phase = TurnPhase.DONE, message = message, path = AnswerFeedback.Path.MESSAGE) }
                return
            }
            if (sources.isEmpty() && imageForModel == null) {
                // The gate (ask.md §3): no model call when nothing relevant was found. With an image's text
                // there is always something to read, so Gemma answers (decision 432).
                updateTurn(id) { it.copy(phase = TurnPhase.DONE, message = scope?.notFoundMessage ?: "I couldn't find anything about that in your notes.", path = AnswerFeedback.Path.NOT_FOUND) }
                return
            }
            updateTurn(id) { it.copy(phase = TurnPhase.ANSWERING, sources = sources, sourceNotes = byId) }
            // Gemma reads every note in a-z letters (decision 156): a Devanagari note ("किताबें वापस
            // करनी हैं") next to a Roman question ("kitaabon…") and a "never Devanagari" rule was
            // answered "couldn't find". The screen still shows the notes as written.
            val forModel = TaskSources.forGemma(sources, stateTasks.isNotEmpty()).map { s -> s.copy(text = modelText(s.text, full)) }
            val user = AskPrompt.userMessage(forModel, question, style.language, imageForModel, stateHint(), follow?.earlier.orEmpty())
            if (forModel.isEmpty() && stateTasks.isNotEmpty() && imageForModel == null) {
                // No note matched, only a task: its state is the whole answer, no Gemma needed.
                val text = TaskSources.withState("", stateTasks, sources.last().number, style.language)
                val seconds = (System.currentTimeMillis() - started) / 1000.0
                updateTurn(id) {
                    it.copy(
                        phase = TurnPhase.DONE, answer = text, checked = Citations.check(text, sources.size), byCode = true,
                        path = "tasks", timing = "${"%.1f".format(Locale.ENGLISH, seconds)} s",
                    )
                }
                return
            }
            if (!holdingGemma) {
                // Normally taken in preload(); here too, so release() always frees what this screen used.
                holdingGemma = true
                ai.acquireGemma()
            }
            // After a failed load, asking tries once more; if that fails too, this question says so.
            loader.start().await()?.let { loader.clearError(); throw it }
            ai.answering.value = true
            // An answer written in Devanagari anyway is shown romanized (decision 141). In "Ask this note",
            // "couldn't find that in your notes" is shown as "…in this note" (only one note was read).
            fun shown(raw: String): String = AnswerStyle.displayText(raw, Romanizer::romanize)
                .let { if (noteOnly != null) AskPrompt.inOneNote(it) else it }
            // Off the main thread, the screen updated ~8 times a second, a runaway answer stopped (decisions
            // 550-551): per-token updates of the whole answer on the main thread froze Ask on 20 Dec (ANR).
            val streamed = try {
                withContext(Dispatchers.Default) {
                    AnswerStream.collect(ai.llm.generate(system, user, maxOutputTokens = style.maxAnswerTokens, onTurn = { updateTurn(id) { it.copy(reading = true) } }), SystemClock::elapsedRealtime) { raw ->
                        val text = shown(raw)
                        updateTurn(id) { it.copy(answer = text) }
                    }
                }
            } finally {
                ai.answering.value = false
            }
            if (streamed.stop != AnswerStream.Stop.NONE) Log.w(TAG, "Answer stopped: ${streamed.stop}, ${streamed.text.length} chars kept")
            // Numbers are locked to the notes each sentence cites (decisions 159, 180): "111" for note [1]'s
            // "11" is repaired, any other number not in those notes gets a warning.
            val shownBySource = sources.zip(forModel).associate { (s, m) -> s.number to listOf(s.text, m.text, s.date) }
            // A number from the attached image's text is fine in any sentence ("Total Rs 490 (image)").
            val common = listOfNotNull(today, question, image?.text, imageForModel)
            val (numbers, checked) = withContext(Dispatchers.Default) {
                val numbers = NumberCheck.check(shown(streamed.text), shownBySource, common)
                val text = if (stateTasks.isEmpty()) numbers.text else TaskSources.withState(numbers.text, stateTasks, sources.last().number, style.language)
                numbers to Citations.check(text, sources.size)
            }
            if (numbers.repaired.isNotEmpty() || numbers.unverified.isNotEmpty()) {
                Log.w(TAG, "Answer numbers: repaired ${numbers.repaired}, not in the notes ${numbers.unverified}")
            }
            val seconds = (System.currentTimeMillis() - started) / 1000.0
            updateTurn(id) {
                it.copy(
                    phase = TurnPhase.DONE,
                    checked = checked,
                    unverifiedNumbers = numbers.unverified,
                    path = if (noteOnly != null) AnswerFeedback.Path.ONE_NOTE else AnswerFeedback.Path.GEMMA,
                    // An amount Trace read from a "7…" in a screenshot is never used silently (decision 523).
                    // ...and an answer Trace cut short says so (decision 551).
                    notice = listOfNotNull(MoneyLines.sevenNotice(checked.text, forModel), AnswerStream.notice(streamed.stop))
                        .joinToString("\n").ifEmpty { null },
                    timing = "${"%.1f".format(Locale.ENGLISH, seconds)} s on ${ai.llm.backend.value ?: "?"}",
                )
            }
        } catch (e: CancellationException) {
            updateTurn(id, AskTurns::stop)
            throw e
        } catch (t: Throwable) {
            Log.e(TAG, "Ask failed", t)
            ErrorLog.caught(ErrorLog.Feature.ASK, t)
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
                ErrorLog.caught(ErrorLog.Feature.ASK_MIC, t)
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

    /** The People list's names, for a question's person filter (decision 521); none if it can't be read. */
    private suspend fun loadPeople(): List<PersonName> = try {
        people()
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        Log.w(TAG, "People list not readable", t)
        emptyList()
    }

    private fun retrievalNote(note: Note) = RetrievalNote(note.id, note.textWithImage, note.createdAt, kindOf(note), summaryForAsk(note))

    private fun formatDate(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(promptDate)

    /**
     * Hybrid retrieval over every note (AskRetrieval); the embedding model is optional. [words]: the question's
     * keywords, romanized too and without the words a filter used (decision 524).
     */
    private suspend fun retrieve(meaning: QuestionVector, tokenBudget: Int, allowed: Set<Long>?, words: List<String>, first: List<Long>): Pair<List<AskSource>, Map<Long, Note>> = withContext(Dispatchers.Default) {
        // Off the main thread: scanning every note's text for the keywords takes a moment with thousands of notes.
        // [allowed]: "Ask about these" (decision 467): the other notes aren't even candidates.
        val notes = (ai.allNotes.value ?: emptyList()).filter { !it.transcriptPending && it.textWithImage.isNotBlank() && (allowed == null || it.id in allowed) }
        val byId = notes.associateBy { it.id }
        // textWithImage: a text note's attached image is read too (decision 370), after the typed text.
        // The summary goes separately: retrieval shows it whole and drops vector chunks that fall inside it.
        val retrievalNotes = notes.map(::retrievalNote)
        // By meaning: the question, plus the start of an attached image's text (decision 433).
        val queryVector = meaning.get()
        // In a scope, 4× as many chunks are fetched and the ones from other notes dropped.
        val hits = queryVector?.let {
            ai.index.search(it, SearchTuning.VECTOR_DEPTH * (if (allowed == null) 1 else 4), SearchTuning.SIMILARITY_FLOOR, SearchTuning.RELATIVE_WINDOW)
        }.orEmpty().let { all -> if (allowed == null) all else all.filter { it.noteId in allowed }.take(SearchTuning.VECTOR_DEPTH) }
        // Every chunk of a chosen note scored against the question: a long conversation's useful
        // pieces are rarely all among the 30 best chunks overall (decision 143).
        val chunkScores: (Long) -> List<ChunkHit> = { id ->
            if (queryVector == null) emptyList()
            else ai.index.chunksOf(id).map { c -> ChunkHit(id, c.ordinal, c.start, c.end, Vectors.dot(queryVector, c.vector)) }
        }
        val sources = AskRetrieval.select(
            notes = retrievalNotes.associateBy { it.id },
            vectorHits = hits,
            keywordRanking = FollowUps.first(first, AskRetrieval.keywordRanking(retrievalNotes, words), byId.keys),
            keywords = words,
            formatDate = ::formatDate,
            tokenBudget = tokenBudget,
            chunkScores = chunkScores,
        )
        sources to sources.mapNotNull { s -> byId[s.noteId]?.let { s.noteId to it } }.toMap()
    }

    /**
     * "Ask this note": what Gemma reads of one note (AskRetrieval.selectInNote). Empty sources with
     * the note in the map = the note has no text yet; an empty map = the note is gone.
     */
    private suspend fun retrieveInNote(noteId: Long, question: String, meaning: QuestionVector, tokenBudget: Int): Pair<List<AskSource>, Map<Long, Note>> = withContext(Dispatchers.Default) {
        val note = ai.allNotes.value?.firstOrNull { it.id == noteId } ?: return@withContext emptyList<AskSource>() to emptyMap()
        if (note.transcriptPending) return@withContext emptyList<AskSource>() to mapOf(note.id to note)
        val queryVector = meaning.get()
        // Every chunk of the note scored against the question (empty without the search model).
        val scored = queryVector?.let { q ->
            ai.index.chunksOf(noteId).map { c -> ChunkHit(noteId, c.ordinal, c.start, c.end, Vectors.dot(q, c.vector)) }
        }.orEmpty()
        val source = AskRetrieval.selectInNote(
            note = retrievalNote(note),
            scored = scored,
            keywords = AskRetrieval.keywords(question, Romanizer::romanize),
            formatDate = ::formatDate,
            tokenBudget = tokenBudget,
        )
        listOfNotNull(source) to mapOf(note.id to note)
    }

    /** Gemma reads Devanagari in a-z letters (decision 156): notes, and an attached image's text. */
    private fun romanizedIfDevanagari(text: String): String =
        if (text.any { it in 'ऀ'..'ॿ' }) Romanizer.romanize(text) else text

    /** A note as Gemma reads it: ticks in words (decision 733), then a-z letters. */
    private fun modelText(text: String, question: String): String = romanizedIfDevanagari(TaskLists.ticksForModel(text, question))

    /** e.g. "Voice note · 4 Dec 2026 · Kapoor ji bole invoice Friday…" */
    private fun labelOf(note: Note): String {
        val kind = kindOf(note).replaceFirstChar { it.uppercase() }
        val date = Instant.ofEpochMilli(note.createdAt).atZone(ZoneId.systemDefault()).format(promptDate)
        val start = note.text.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        val preview = if (start.length > 60) start.take(60).trimEnd() + "…" else start
        return listOf(kind, date, preview).filter { it.isNotEmpty() }.joinToString(" · ")
    }

    /**
     * Only a conversation's summary goes to Gemma as an overview (decisions 115, 143). A screenshot's AI title
     * (decision 376) was written by Gemma itself from the text Ask already reads, so it would add nothing.
     */
    private fun summaryForAsk(note: Note): String? = note.summary.takeIf { note.type == NoteType.CONVERSATION }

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
                AskViewModel(
                    app.ai,
                    app.appScope,
                    QuestionListener(app.speechModels, File(app.cacheDir, "ask"), app.appScope),
                    AskImageReader(app, app.screenshots),
                    people = { app.database.peopleDao().people().map { PersonName(it.id, it.name) } },
                    feedback = app.feedback,
                    appVersion = app.versionText,
                    gemmaBusy = GemmaWork.follow(app),
                    noteReminders = { notes -> AskReminders.of(app.reminders.state.value, notes, ZoneId.systemDefault()) },
                    tasks = {
                        app.tasks.all().map { t ->
                            PlannedTask(
                                t.title, t.dueDay?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }, t.done, t.noteId, t.lineText,
                                t.remindAt?.let { ms -> Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDateTime() },
                            )
                        }
                    },
                )
            }
        }
    }
}
