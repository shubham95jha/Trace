@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.trace.android.chat

import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.TextField
import app.trace.android.ask.pillFieldColors
import app.trace.android.ui.theme.AnswerByline
import app.trace.android.ui.theme.RunsOnThisPhone
import app.trace.android.ui.theme.TraceContainedLoading
import app.trace.android.ui.theme.TraceTopBar
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trace.ai.chat.GeneralChat
import app.trace.android.feedback.Rating
import app.trace.android.feedback.RatingRow
import app.trace.android.R
import app.trace.android.ask.KeepScreenOn
import app.trace.android.ask.NoModelCard
import app.trace.android.ask.QuestionBubble
import app.trace.android.ask.openAskWith
import app.trace.android.lock.setLockedContent
import app.trace.android.models.openSpeechModels
import androidx.activity.ComponentActivity

/** Opens the general chat (decision 574: from the home ⋮ menu, next to "Ask your notes"). */
fun openChat(context: Context) {
    context.startActivity(Intent(context, ChatActivity::class.java))
}

/** Opens the chat and asks [question] at once: Ask's "Ask Gemma without your notes" (decision 890). */
fun openChatWith(context: Context, question: String) {
    context.startActivity(Intent(context, ChatActivity::class.java).putExtra(EXTRA_QUESTION, question))
}

private const val EXTRA_QUESTION = "question"

/**
 * The general chat (decisions 570–575): ask Gemma about anything, offline, with follow-ups. Not about notes:
 * that's Ask, one tap away when a question looks like it's about them.
 */
class ChatActivity : ComponentActivity() {
    private val viewModel: ChatViewModel by viewModels { ChatViewModel.Factory }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // From Ask's "Ask Gemma without your notes": ask it once, not again after a rotation.
        if (savedInstanceState == null) {
            intent.getStringExtra(EXTRA_QUESTION)?.takeIf { it.isNotBlank() }?.let(viewModel::askCarried)
        }
        setLockedContent {
            val state by viewModel.state.collectAsStateWithLifecycle()
            val context = LocalContext.current
            KeepScreenOn(state.keepsScreenOn)
            ChatScreen(
                state,
                ChatActions(
                    onBack = ::finish,
                    onDraftChange = viewModel::setDraft,
                    onSend = viewModel::send,
                    onStop = viewModel::stop,
                    onNewChat = viewModel::newChat,
                    onAskNotes = { question -> openAskWith(context, question) },
                    onOpenModels = { openSpeechModels(context) },
                    onRate = viewModel::rate,
                ),
            )
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.preload()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) viewModel.release()
    }
}

class ChatActions(
    val onBack: () -> Unit,
    val onDraftChange: (String) -> Unit,
    val onSend: () -> Unit,
    val onStop: () -> Unit,
    val onNewChat: () -> Unit,
    val onAskNotes: (String) -> Unit,
    val onOpenModels: () -> Unit,
    /** 👍 / 👎 under an answer (decision 582). */
    val onRate: (turnId: Int, rating: Rating, rightAnswer: String?) -> Unit = { _, _, _ -> },
)

@Composable
fun ChatScreen(state: ChatState, actions: ChatActions) {
    val listState = rememberLazyListState()
    LaunchedEffect(state.turns.size) {
        val n = listState.layoutInfo.totalItemsCount
        if (state.turns.isNotEmpty() && n > 0) listState.animateScrollToItem(n - 1)
    }
    // A Surface, so text has the right colours in dark mode (decision 321).
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            // The new look's small top bar (decision 618); this Column already pads for the status bar.
            TraceTopBar(
                title = "Chat",
                onBack = actions.onBack,
                subtitle = { RunsOnThisPhone() },
                actions = {
                    FilledTonalButton(
                        onClick = actions.onNewChat,
                        enabled = state.turns.isNotEmpty(),
                        shapes = ButtonDefaults.shapes(),
                        modifier = Modifier.padding(end = 8.dp),
                    ) { Text("New chat") }
                },
                windowInsets = WindowInsets(0, 0, 0, 0),
            )
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                state = listState,
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (!state.llmInstalled) {
                    item(key = "no-model") { NoModelCard(actions.onOpenModels) }
                } else if (state.turns.isEmpty()) {
                    item(key = "empty") {
                        Text(
                            "Ask about anything. Gemma answers from what it learned, on this phone, with no internet. " +
                                "It can't see your notes: for those, use Ask.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                state.loadError?.let { error ->
                    item(key = "load-error") { Text(error, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
                }
                items(state.turns, key = { it.id }) { turn -> TurnBlock(turn, gemmaLoading = state.loadingSince != null, state.gemmaBusy, actions) }
            }
            ChatInput(state, actions)
        }
    }
}

@Composable
private fun TurnBlock(turn: ChatUiTurn, gemmaLoading: Boolean, gemmaBusy: String?, actions: ChatActions) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // Tapping your question puts it back in the box, to change and send again.
        QuestionBubble(turn.question, image = null, onTap = { actions.onDraftChange(turn.question) })
        if (turn.notesHint) {
            TextButton(onClick = { actions.onAskNotes(turn.question) }) { Text("Looks like it's about your notes: Ask your notes instead") }
        }
        // Every answer is labelled (decision 572), next to Trace's burst shape (new look).
        AnswerByline(GeneralChat.LABEL)
        if (turn.answer.isNotEmpty()) {
            SelectionContainer {
                Text(turn.answer, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            }
        } else if (turn.phase == ChatPhase.ANSWERING) {
            // Waiting for the first words: the morphing shape in its circle (decision 617).
            Row(verticalAlignment = Alignment.CenterVertically) {
                TraceContainedLoading(size = 48.dp)
                Text(
                    chatWaitingLine(turn, gemmaLoading, gemmaBusy),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 12.dp),
                )
            }
        }
        turn.notice?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        if (turn.phase == ChatPhase.STOPPED) {
            Text("Stopped.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        turn.error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
        if (turn.phase == ChatPhase.DONE) RatingRow(turn.rating, turn.rightAnswer, { rating, right -> actions.onRate(turn.id, rating, right) })
    }
}

@Composable
private fun ChatInput(state: ChatState, actions: ChatActions) {
    val keyboard = LocalSoftwareKeyboardController.current
    fun send() {
        keyboard?.hide()
        actions.onSend()
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // A filled pill, like Ask's (new look).
            TextField(
                value = state.draft,
                onValueChange = actions.onDraftChange,
                modifier = Modifier.weight(1f),
                enabled = state.llmInstalled,
                placeholder = { Text(if (state.llmInstalled) "Ask Gemma anything" else "Import Gemma to chat") },
                shape = RoundedCornerShape(28.dp),
                colors = pillFieldColors(),
                maxLines = 4,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send() }),
            )
            Spacer(Modifier.width(8.dp))
            if (state.busy) {
                FilledTonalIconButton(onClick = actions.onStop, shapes = IconButtonDefaults.shapes(), modifier = Modifier.size(56.dp)) {
                    Icon(painterResource(R.drawable.ic_stop), contentDescription = "Stop")
                }
            } else {
                FilledIconButton(
                    onClick = { send() },
                    enabled = state.llmInstalled && state.draft.isNotBlank(),
                    shapes = IconButtonDefaults.shapes(),
                    modifier = Modifier.size(56.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_ask_send), contentDescription = "Send")
                }
            }
        }
        Text(
            "No internet: Gemma can be wrong or out of date.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 12.dp, top = 4.dp),
        )
    }
}
