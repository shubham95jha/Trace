package app.trace.android.ask

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import app.trace.android.tasks.openTasks
import app.trace.ai.ask.TaskSources
import app.trace.android.ui.theme.RunsOnThisPhone
import app.trace.android.ui.theme.TraceTopBar
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import app.trace.ai.ask.FilterPart
import app.trace.android.feedback.Rating
import app.trace.android.R
import app.trace.android.TraceApplication
import app.trace.android.chat.openChatWith
import app.trace.android.lock.setLockedContent
import app.trace.android.models.openSpeechModels
import app.trace.android.ui.AfterOpenNote
import app.trace.android.ui.LongTexts
import app.trace.android.ui.followAnswer
import app.trace.android.ui.openNote
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Opens "Ask your notes" (from the ⋮ menu). */
fun openAsk(context: Context) {
    context.startActivity(Intent(context, AskActivity::class.java))
}

/** Opens "Ask this note": questions answered from note [noteId] alone (decision 236). */
fun openAskAbout(context: Context, noteId: Long) {
    context.startActivity(Intent(context, AskActivity::class.java).putExtra(EXTRA_NOTE_ID, noteId))
}

private const val EXTRA_NOTE_ID = "noteId"

/** Opens "Ask your notes" and asks [question] at once (the chat's "Ask your notes instead", decision 573). */
fun openAskWith(context: Context, question: String) {
    context.startActivity(Intent(context, AskActivity::class.java).putExtra(EXTRA_QUESTION, question))
}

private const val EXTRA_QUESTION = "question"

/** What was in the box, kept with the screen. */
private const val STATE_DRAFT = "draft"

/**
 * "Ask your notes": its own Activity (like the Models screen) so the notes
 * screen stays almost untouched, and so Gemma's lifetime is simply this
 * screen's: loaded when it opens, let go when you leave (decisions 102, 891).
 *
 * Since decision 290 it looks like a chat (mockup screen 2): your questions in bubbles on
 * the right, each answer below its question with its source cards, the input pinned at the
 * bottom with a mic, and "Runs on this phone" under it.
 */
class AskActivity : ComponentActivity() {

    private val viewModel: AskViewModel by viewModels { AskViewModel.Factory }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Opened from a note: answer from that note only. -1 = no extra = all notes.
        intent.getLongExtra(EXTRA_NOTE_ID, -1L).takeIf { it >= 0 }?.let(viewModel::limitTo)
        // Opened from a search's "Ask about these" (decision 465): those notes, or one #tag.
        scopeFrom(intent)?.let(viewModel::limitToScope)
        // From the chat's "Ask your notes instead" (decision 573): ask it once, not again after a rotation.
        if (savedInstanceState == null) {
            intent.getStringExtra(EXTRA_QUESTION)?.takeIf { it.isNotBlank() }?.let {
                viewModel.setDraft(it)
                viewModel.ask()
            }
        }
        // Android closed Trace meanwhile, e.g. behind the photo picker: the question is back in the box.
        if (savedInstanceState != null && viewModel.isNew) {
            val typed = savedInstanceState.getString(STATE_DRAFT)?.let(LongTexts::restore).orEmpty()
            viewModel.setDraft(typed.ifBlank { intent.getStringExtra(EXTRA_QUESTION).orEmpty() })
        }
        setLockedContent {
            val ai = (application as TraceApplication).ai
            val state by viewModel.state.collectAsStateWithLifecycle()
            val progress by ai.progress.collectAsStateWithLifecycle()
            val indexing = if (progress.running && state.noteOnly == null && state.scope == null) "Indexing notes for search: ${progress.done} of ${progress.total}. Answers may miss the newest notes until it finishes." else null
            val context = LocalContext.current
            KeepScreenOn(state.keepsScreenOn)

            // The microphone permission: voice notes usually asked for it already.
            // Attach an image (decision 430): Android's photo picker, so no permission; Trace sees only the image you pick.
            val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
                if (uri != null) viewModel.attach(uri)
            }
            val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                if (granted) {
                    @Suppress("MissingPermission") // just granted
                    viewModel.listen()
                } else {
                    viewModel.micPermissionDenied()
                }
            }

            AfterOpenNote {
                AskScreen(
                    state = state,
                    indexingLine = indexing,
                    actions = AskActions(
                        onBack = ::finish,
                        onDraftChange = viewModel::setDraft,
                        onAsk = viewModel::ask,
                        onStop = viewModel::stop,
                        onAskAgain = viewModel::askAgain,
                        onRemoveFilter = viewModel::removeFilterPart,
                        onEditQuestion = viewModel::editQuestion,
                        onRetryLoad = viewModel::retryLoad,
                        onOpenModels = { openSpeechModels(context) },
                        onMic = {
                            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                                viewModel.listen()
                            } else {
                                micPermission.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        },
                        onDoneSpeaking = viewModel::stopListening,
                        onCancelSpeaking = viewModel::cancelListening,
                        onAttach = { pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                        onRemoveImage = viewModel::removeImage,
                        onSaveImage = viewModel::saveImage,
                        onRate = viewModel::rate,
                        onOpenSource = ::openSource,
                        onAskAlone = viewModel::askAlone,
                        onAskWithoutNotes = { question, image -> openChatWith(context, question, image) },
                    ),
                )
            }
        }
    }

    /** A source is being opened on top of this screen. */
    private var sourceOpened = false

    /** Gemma's memory is freed when the running answer is done, not yet. */
    private var releaseLater: Job? = null

    /**
     * Every source opens on its own screen, at the line the answer comes from (decisions 851, 855); Back returns here.
     * The tasks source has no note to show: it opens the Tasks screen (decision 735).
     */
    private fun openSource(turn: AskTurn, number: Int) {
        val source = turn.sources.firstOrNull { it.number == number } ?: return
        if (source.noteId == TaskSources.SOURCE_ID) {
            sourceOpened = true
            openTasks(this)
        } else {
            val note = turn.sourceNotes[source.noteId] ?: return
            sourceOpened = true
            openNote(this, note, AskTurns.openAt(turn, source))
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_DRAFT, LongTexts.save(viewModel.state.value.draft))
    }

    override fun onStart() {
        super.onStart()
        sourceOpened = false
        releaseLater?.cancel()
        releaseLater = null
        viewModel.preload()
    }

    override fun onStop() {
        super.onStop()
        // A rotation recreates the screen within a moment: keep the model loaded then.
        if (isChangingConfigurations) return
        viewModel.cancelListening() // also when the answer goes on behind a source: the microphone never does
        if (sourceOpened && viewModel.state.value.busy) {
            // Looking at a source must not cut off the answer that is still being written (decision 855).
            releaseLater = lifecycleScope.launch {
                viewModel.state.first { !it.busy }
                releaseLater = null
                viewModel.release()
            }
        } else {
            viewModel.release()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        // Closed for good while the answer was still running: nothing waits for it any more.
        if (releaseLater != null && !isChangingConfigurations) viewModel.release()
    }
}

/** Everything the screen can ask the ViewModel (or Android) to do. */
class AskActions(
    val onBack: () -> Unit,
    val onDraftChange: (String) -> Unit,
    val onAsk: () -> Unit,
    val onStop: () -> Unit,
    val onAskAgain: (turnId: Int) -> Unit,
    /** The × on a filter chip (decision 520). */
    val onRemoveFilter: (turnId: Int, part: FilterPart) -> Unit,
    val onEditQuestion: (turnId: Int) -> Unit,
    val onRetryLoad: () -> Unit,
    val onOpenModels: () -> Unit,
    val onMic: () -> Unit,
    val onDoneSpeaking: () -> Unit,
    val onCancelSpeaking: () -> Unit,
    val onAttach: () -> Unit,
    val onRemoveImage: () -> Unit,
    val onSaveImage: () -> Unit,
    /** 👍 / 👎 under an answer (decision 582). */
    val onRate: (turnId: Int, rating: Rating, rightAnswer: String?) -> Unit = { _, _, _ -> },
    val onOpenSource: (turn: AskTurn, number: Int) -> Unit,
    /** "Ask it on its own" under a follow-up (decision 898). */
    val onAskAlone: (turnId: Int) -> Unit = {},
    /** "Ask Gemma without your notes" (decision 890): the question goes on in the chat. */
    val onAskWithoutNotes: (question: String, image: TurnImage?) -> Unit = { _, _ -> },
)

@Composable
private fun AskScreen(state: AskState, indexingLine: String?, actions: AskActions) {
    val listState = rememberLazyListState()
    val rows = askRows(state, indexingLine)

    // A new question scrolls to its bubble, so the answer streams in right below it. Only once
    // per question: rememberSaveable stops a rotation from jumping back there.
    val newestTurn = state.turns.lastOrNull()?.id ?: -1
    var scrolledTo by rememberSaveable { mutableIntStateOf(-1) }
    val newestRows by rememberUpdatedState(rows)
    val answering by rememberUpdatedState(state.busy)
    LaunchedEffect(newestTurn) {
        if (newestTurn != scrolledTo) {
            scrolledTo = newestTurn
            listState.followAnswer({ newestRows.indexOfFirst { it is AskRow.Question && it.turn.id == newestTurn } }, { answering })
        }
    }

    // Surface, not Column + background (decision 321): a Surface also sets the colour of everything
    // inside it that names none (LocalContentColor = onSurface). With only a background, the answer,
    // the title and the back arrow fell back to Compose's default black: unreadable in dark mode.
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier
                .fillMaxSize()
                // Status bar, navigation bar, camera cut-out and keyboard: the input rides above the keyboard.
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            // The new look's small top bar (decision 618); this Column already pads for the status bar.
            TraceTopBar(
                title = if (state.noteOnly != null) "Ask this note" else "Ask your notes",
                onBack = actions.onBack,
                subtitle = { RunsOnThisPhone() },
                windowInsets = WindowInsets(0, 0, 0, 0),
            )

            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
            ) {
                items(rows, key = { it.key }) { row ->
                    when (row) {
                        is AskRow.AboutNote -> AboutNoteCard(row.label, row.several)
                        AskRow.NoModel -> NoModelCard(actions.onOpenModels)
                        is AskRow.Info -> InfoLine(row.text)
                        is AskRow.Hint -> EmptyHint(oneNote = row.oneNote, several = row.several)
                        is AskRow.Question -> QuestionBubble(row.turn.question, row.turn.image, onTap = { actions.onEditQuestion(row.turn.id) })
                        is AskRow.Answer -> AnswerBlock(
                            turn = row.turn,
                            gemmaLoading = state.loadingModel,
                            gemmaBusy = state.gemmaBusy,
                            oneNote = state.oneNote,
                            onOpenSource = { number -> actions.onOpenSource(row.turn, number) },
                            onAskAgain = { actions.onAskAgain(row.turn.id) },
                            canAskAgain = !state.busy && state.llmInstalled,
                            onRemoveFilter = { part -> actions.onRemoveFilter(row.turn.id, part) },
                            onAskAlone = { actions.onAskAlone(row.turn.id) },
                            onAskWithoutNotes = { actions.onAskWithoutNotes(row.turn.full ?: row.turn.question, row.turn.image) },
                            onRate = { rating, right -> actions.onRate(row.turn.id, rating, right) },
                        )
                        is AskRow.Sources -> SourceList(
                            turn = row.turn,
                            oneNote = state.noteOnly != null,
                            onOpen = { number -> actions.onOpenSource(row.turn, number) },
                        )
                    }
                }
            }

            InputArea(state, actions)
        }
    }
}
