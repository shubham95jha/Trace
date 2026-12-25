package app.trace.android.chat

import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.trace.ai.ask.AnswerStream
import app.trace.ai.ask.AnswerStyle
import app.trace.ai.chat.ChatTurn
import app.trace.ai.chat.GeneralChat
import app.trace.ai.chat.NotesHint
import app.trace.android.TraceApplication
import app.trace.android.ai.AiServices
import app.trace.android.ai.GemmaLoader
import app.trace.android.ai.GemmaWork
import app.trace.android.ask.AskImageReader
import app.trace.android.ask.AskTurns
import app.trace.android.ask.AttachedImage
import app.trace.android.ask.ImageAttacher
import app.trace.android.ask.TurnImage
import app.trace.android.ask.plainError
import app.trace.android.errors.ErrorLog
import app.trace.android.feedback.AnswerFeedback
import app.trace.android.feedback.FeedbackLog
import app.trace.android.feedback.FeedbackScreen
import app.trace.android.feedback.Rating
import app.trace.speech.Romanizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

enum class ChatPhase { ANSWERING, DONE, STOPPED, FAILED }

/** One question and answer on the chat screen. [notesHint]: show "Ask your notes instead" (decision 573). */
data class ChatUiTurn(
    val id: Int,
    val question: String,
    val answer: String = "",
    val phase: ChatPhase = ChatPhase.ANSWERING,
    /** The picture sent with this question (decision 930): its bubble shows it, and its text stays in the chat. */
    val image: TurnImage? = null,
    /** Gemma had a picture's text for this answer, sent now or earlier: the line above the answer says so. */
    val withImage: Boolean = false,
    /** As in Ask (decision 894): Gemma has started on this question. */
    val reading: Boolean = false,
    val notice: String? = null,
    val error: String? = null,
    val notesHint: Boolean = false,
    /** Your 👍 / 👎 (decision 582), what you typed under 👎, and the entry id from the first rating. */
    val rating: Rating = Rating.NONE,
    val rightAnswer: String? = null,
    val feedbackId: String? = null,
) {
    /** The feedback entry for this turn once rated (decision 580); null until it has an answer. */
    fun feedback(id: String, now: Long, app: String): AnswerFeedback? = if (phase != ChatPhase.DONE || answer.isBlank()) null else AnswerFeedback(
        id = id,
        time = now,
        screen = FeedbackScreen.CHAT,
        question = question,
        answer = answer,
        path = AnswerFeedback.Path.CHAT,
        rating = rating,
        rightAnswer = rightAnswer?.takeIf { rating == Rating.DOWN },
        app = app,
    )
}

/**
 * The chat as a list of texts, for the time the photo picker is open: draft, then question, answer and picture text of
 * each finished turn. The newest ones, as much as Android lets an app keep. Pure Kotlin: SavedChatTest.
 */
internal object SavedChat {
    private const val MAX_CHARS = 60_000

    fun of(state: ChatState): ArrayList<String> {
        var room = MAX_CHARS - state.draft.length
        val turns = state.turns.filter { it.phase == ChatPhase.DONE }.takeLastWhile { t ->
            room -= t.question.length + t.answer.length + (t.image?.text?.length ?: 0)
            room >= 0
        }
        return ArrayList(listOf(state.draft) + turns.flatMap { listOf(it.question, it.answer, it.image?.text.orEmpty()) })
    }

    fun restore(saved: List<String>?): Pair<String, List<ChatUiTurn>> {
        if (saved.isNullOrEmpty()) return "" to emptyList()
        var image = false
        return saved.first() to saved.drop(1).chunked(3).filter { it.size == 3 }.mapIndexed { i, (question, answer, text) ->
            if (text.isNotEmpty()) image = true
            ChatUiTurn(i + 1, question, answer, ChatPhase.DONE, image = text.takeIf { it.isNotEmpty() }?.let { TurnImage(it, thumbnail = null) }, withImage = image)
        }
    }
}

/** The line while an answer has no words yet. */
internal fun chatWaitingLine(turn: ChatUiTurn, gemmaLoading: Boolean, gemmaBusy: String?): String = when {
    turn.reading -> "Thinking…"
    gemmaLoading -> "Loading Gemma…"
    gemmaBusy != null -> GemmaWork.waitingLine(gemmaBusy)
    else -> "Thinking…"
}

data class ChatState(
    val llmInstalled: Boolean = false,
    val loadingSince: Long? = null,
    /** What Gemma is writing in the background, or null (decision 894). */
    val gemmaBusy: String? = null,
    val loadError: String? = null,
    val draft: String = "",
    val turns: List<ChatUiTurn> = emptyList(),
    /** The picture above the box, for the next message only. */
    val image: AttachedImage? = null,
    /** Why the last tap on Send did nothing. */
    val inputNote: String? = null,
) {
    val busy: Boolean get() = turns.any { it.phase == ChatPhase.ANSWERING }

    /** As in Ask (decision 892). */
    val keepsScreenOn: Boolean get() = loadingSince != null || busy
}

/**
 * The general chat (decisions 570–575): Gemma's own knowledge, beside Ask. The chat lives in memory only and is
 * gone after "New chat" or when the screen closes. Gemma is held and loaded like Ask does; LiteRtLlm takes the
 * one-heavy-model lock itself, and AnswerStream streams off the main thread and stops runaway answers (550–556).
 */
class ChatViewModel(
    private val ai: AiServices,
    private val appScope: CoroutineScope,
    private val people: suspend () -> List<String> = { emptyList() },
    /** Where 👍 / 👎 go (decision 581); null in tests. */
    private val feedback: FeedbackLog? = null,
    private val appVersion: String = "",
    private val gemmaBusy: Flow<String?> = flowOf(null),
    images: AskImageReader,
    /** Holds the chat only while the photo picker is open, in case Android closes Trace behind it (decision 932). */
    private val saved: SavedStateHandle,
) : ViewModel() {
    private val _state = MutableStateFlow(
        SavedChat.restore(saved.get<ArrayList<String>>(PICKING)).let { (draft, turns) -> ChatState(llmInstalled = ai.llmInstalled.value, draft = draft, turns = turns) },
    )
    val state: StateFlow<ChatState> = _state.asStateFlow()

    private val attacher = ImageAttacher(viewModelScope, appScope, images) { f -> _state.update { it.copy(image = f(it.image)) } }

    private var holdingGemma = false
    private var screenOn = false
    private val loader = GemmaLoader(appScope, { ai.llm.isLoaded }, { ai.loadGemma() }, SystemClock::elapsedRealtime) { ErrorLog.caught(ErrorLog.Feature.GEMMA_LOAD, it) }
    private var answerJob: Job? = null
    private var nextId = (_state.value.turns.maxOfOrNull { it.id } ?: 0) + 1
    private var peopleNames: List<String>? = null

    init {
        viewModelScope.launch {
            ai.llmInstalled.collect { installed ->
                _state.update { it.copy(llmInstalled = installed) }
                if (installed && screenOn) preload()
            }
        }
        viewModelScope.launch {
            // Gone while you're here: you came back while it was being closed. Loaded early after all, as in Ask.
            ai.llm.backend.collect { if (it != null) loader.clearError() else if (screenOn && holdingGemma) loader.start() }
        }
        viewModelScope.launch { gemmaBusy.collect { b -> _state.update { it.copy(gemmaBusy = b) } } }
        viewModelScope.launch {
            loader.state.collect { l -> _state.update { it.copy(loadingSince = l.since, loadError = l.error?.let { t -> plainError(t, whileLoading = true) }) } }
        }
    }

    fun setDraft(text: String) = _state.update { it.copy(draft = text.take(GeneralChat.MAX_QUESTION_CHARS)) }

    // ---- A picture (decision 930) ----

    /** The photo picker is about to cover the chat. */
    fun pickingImage() {
        saved[PICKING] = SavedChat.of(_state.value)
    }

    /** The picker closed; null = nothing picked. */
    fun picked(uri: Uri?) {
        saved.remove<ArrayList<String>>(PICKING)
        if (uri == null) return
        _state.update { it.copy(inputNote = null) }
        attacher.attach(uri)
    }

    fun removeImage() {
        attacher.remove()
        _state.update { it.copy(inputNote = null) }
    }

    fun saveImage() = attacher.save(_state.value.image)

    /** Tapping your question puts it back in the box with its picture, to change and send again. */
    fun editQuestion(turnId: Int) {
        val turn = _state.value.turns.firstOrNull { it.id == turnId } ?: return
        setDraft(turn.question)
        attacher.putBack(turn.image)
    }

    /** Screen visible: hold Gemma and load it, so the first answer doesn't wait for the load. */
    fun preload() {
        screenOn = true
        if (!ai.llmInstalled.value) return
        if (!holdingGemma) {
            holdingGemma = true
            ai.acquireGemma()
        }
        loader.start()
    }

    /** Screen gone: stop any answer and let Gemma go (a minute later, like Ask: decision 891). */
    fun release() {
        screenOn = false
        answerJob?.cancel()
        if (holdingGemma) {
            holdingGemma = false
            appScope.launch { ai.releaseGemma(keep = true) }
        }
    }

    override fun onCleared() = release()

    fun send() = send(notesHint = true)

    /**
     * A question that Ask couldn't answer from the notes (decision 890). Without the "Ask your notes instead" hint:
     * that's where it came from. Without Gemma it stays in the box. An image it was asked with comes along (decision 931).
     */
    fun askCarried(question: String, image: TurnImage?) {
        setDraft(question)
        attacher.putBack(image)
        send(notesHint = false)
    }

    private fun send(notesHint: Boolean) {
        val s = _state.value
        val question = s.draft.trim()
        if (question.isEmpty() || s.busy || !s.llmInstalled) return
        AskTurns.imageNotReady(s.image != null, s.image?.reading == true, s.image?.usable == true, without = "to send this without it")?.let { note ->
            _state.update { it.copy(inputNote = note) }
            return
        }
        val image = s.image?.let { TurnImage(it.text, it.thumbnail, it.uri, cut = imageCut(it.text)) }
        // Follow-ups (decision 571): the finished turns, oldest first; GeneralChat drops the oldest that don't fit.
        val history = s.turns.filter { it.phase == ChatPhase.DONE && it.answer.isNotBlank() }.map { ChatTurn(it.question, it.answer, it.image?.text?.let(::forGemma)) }
        val withImage = image != null || history.any { it.image != null }
        val id = nextId++
        _state.update { it.copy(draft = "", image = null, inputNote = null, turns = it.turns + ChatUiTurn(id, question, image = image, withImage = withImage)) }
        // "My" in a question about a bill is the bill, not your notes.
        answerJob = viewModelScope.launch { answer(id, question, history, notesHint && !withImage, image?.text?.let(::forGemma)) }
    }

    fun stop() {
        answerJob?.cancel()
    }

    /** 👍 / 👎 (decisions 580–582): shown at once, saved off the main thread; NONE takes it back. */
    fun rate(turnId: Int, rating: Rating, rightAnswer: String?) {
        val turn = _state.value.turns.firstOrNull { it.id == turnId } ?: return
        val id = turn.feedbackId ?: "chat-${System.currentTimeMillis()}-$turnId"
        val rated = turn.copy(rating = rating, rightAnswer = if (rating == Rating.DOWN) rightAnswer else null, feedbackId = id)
        updateTurn(turnId) { rated }
        val log = feedback ?: return
        val entry = rated.feedback(id, System.currentTimeMillis(), appVersion) ?: return
        appScope.launch(Dispatchers.IO) {
            try {
                log.record(entry)
            } catch (t: Throwable) {
                Log.w(TAG, "Saving a rating failed", t)
            }
        }
    }

    fun newChat() {
        answerJob?.cancel()
        attacher.remove()
        _state.update { it.copy(turns = emptyList(), draft = "", inputNote = null) }
    }

    private suspend fun answer(id: Int, question: String, history: List<ChatTurn>, notesHint: Boolean, image: String?) {
        try {
            if (notesHint && NotesHint.looksLikeNotes(question, peopleNames())) updateTurn(id) { it.copy(notesHint = true) }
            if (!holdingGemma) {
                holdingGemma = true
                ai.acquireGemma()
            }
            loader.start().await()?.let { loader.clearError(); throw it }
            val prompt = withContext(Dispatchers.Default) { GeneralChat.prompt(question, history, LocalDate.now(), image) }
            ai.answering.value = true
            val streamed = try {
                withContext(Dispatchers.Default) {
                    AnswerStream.collect(
                        ai.llm.generate(prompt.system, prompt.user, maxOutputTokens = prompt.maxAnswerTokens, onTurn = { updateTurn(id) { it.copy(reading = true) } }),
                        SystemClock::elapsedRealtime,
                    ) { raw -> updateTurn(id) { it.copy(answer = shown(raw)) } }
                }
            } finally {
                ai.answering.value = false
            }
            if (streamed.stop != AnswerStream.Stop.NONE) Log.w(TAG, "Chat answer stopped: ${streamed.stop}")
            val text = shown(streamed.text)
            updateTurn(id) {
                if (text.isBlank()) it.copy(phase = ChatPhase.FAILED, error = "Gemma gave no answer. Try asking in other words.")
                else it.copy(answer = text, phase = ChatPhase.DONE, notice = AnswerStream.notice(streamed.stop))
            }
        } catch (c: CancellationException) {
            updateTurn(id) { it.copy(phase = ChatPhase.STOPPED) }
            throw c
        } catch (t: Throwable) {
            ErrorLog.caught(ErrorLog.Feature.ASK, t)
            updateTurn(id) { it.copy(phase = ChatPhase.FAILED, error = plainError(t, whileLoading = !ai.llm.isLoaded)) }
        }
    }

    private suspend fun peopleNames(): List<String> = peopleNames ?: try {
        people()
    } catch (c: CancellationException) {
        throw c
    } catch (t: Throwable) {
        emptyList()
    }.also { peopleNames = it }

    private fun shown(raw: String): String = AnswerStyle.displayText(raw, Romanizer::romanize)

    private fun updateTurn(id: Int, change: (ChatUiTurn) -> ChatUiTurn) =
        _state.update { s -> s.copy(turns = s.turns.map { if (it.id == id) change(it) else it }) }

    companion object {
        private const val TAG = "TraceChat"
        private const val PICKING = "chat-while-picking"

        /** A picture's text in a-z letters, as Ask gives it to Gemma (decision 156). */
        private fun forGemma(text: String): String = if (text.any { it in 'ऀ'..'ॿ' }) Romanizer.romanize(text) else text

        /** Whether Gemma gets only the first part of a picture's text. */
        fun imageCut(text: String): Boolean = GeneralChat.imageText(forGemma(text)).cut

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as TraceApplication
                ChatViewModel(app.ai, app.appScope, people = { app.database.peopleDao().people().map { it.name } }, feedback = app.feedback, appVersion = app.versionText, gemmaBusy = GemmaWork.follow(app), images = AskImageReader(app, app.screenshots), saved = createSavedStateHandle())
            }
        }
    }
}
