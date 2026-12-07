package app.trace.android.ask

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trace.ai.ask.AskSource
import app.trace.ai.ask.CheckedAnswer
import app.trace.android.R
import app.trace.android.TraceApplication
import app.trace.android.conversation.openConversation
import app.trace.android.data.Note
import app.trace.android.data.NoteType
import app.trace.android.lock.setLockedContent
import app.trace.android.models.openSpeechModels
import app.trace.android.ui.formatDateTime

/** Opens "Ask your notes" (from the ⋮ menu). */
fun openAsk(context: Context) {
    context.startActivity(Intent(context, AskActivity::class.java))
}

/** Opens "Ask this note": questions answered from note [noteId] alone (decision 236). */
fun openAskAbout(context: Context, noteId: Long) {
    context.startActivity(Intent(context, AskActivity::class.java).putExtra(EXTRA_NOTE_ID, noteId))
}

private const val EXTRA_NOTE_ID = "noteId"

/**
 * "Ask your notes": its own Activity (like the Models screen) so the notes
 * screen stays almost untouched, and so Gemma's lifetime is simply this
 * screen's: loaded when it opens, freed when you leave (decision 102).
 */
class AskActivity : ComponentActivity() {

    private val viewModel: AskViewModel by viewModels { AskViewModel.Factory }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Opened from a note: answer from that note only. -1 = no extra = all notes.
        intent.getLongExtra(EXTRA_NOTE_ID, -1L).takeIf { it >= 0 }?.let(viewModel::limitTo)
        setLockedContent {
            val ai = (application as TraceApplication).ai
            val state by viewModel.state.collectAsStateWithLifecycle()
            val progress by ai.progress.collectAsStateWithLifecycle()
            val indexing = if (progress.running && state.noteOnly == null) "Indexing notes for search: ${progress.done} of ${progress.total}. Answers may miss the newest notes until it finishes." else null
            AskScreen(
                state = state,
                indexingLine = indexing,
                onBack = ::finish,
                onQuestionChange = viewModel::setQuestion,
                onAsk = viewModel::ask,
                onStop = viewModel::stop,
            )
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.preload()
    }

    override fun onStop() {
        super.onStop()
        // A rotation recreates the screen within a moment: keep the model loaded then.
        if (!isChangingConfigurations) viewModel.release()
    }
}

@Composable
private fun AskScreen(
    state: AskState,
    indexingLine: String?,
    onBack: () -> Unit,
    onQuestionChange: (String) -> Unit,
    onAsk: () -> Unit,
    onStop: () -> Unit,
) {
    val context = LocalContext.current
    // Which source's note is open in the dialog (by its number in the answer).
    var openSource by rememberSaveable { mutableStateOf<Int?>(null) }

    Scaffold(
        topBar = {
            Surface {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .padding(horizontal = 4.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back")
                    }
                    Text(if (state.noteOnly != null) "Ask this note" else "Ask your notes", style = MaterialTheme.typography.titleLarge)
                }
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            state.noteOnlyLabel?.let { Text(it, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            Text(modelLine(state), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!state.llmInstalled) {
                OutlinedButton(onClick = { openSpeechModels(context) }) { Text("Import models") }
            }
            indexingLine?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }

            OutlinedTextField(
                value = state.question,
                onValueChange = onQuestionChange,
                label = { Text(if (state.noteOnly != null) "Your question about this note" else "Your question (English, Hindi or Hinglish)") },
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { onAsk() }),
                enabled = !state.busy,
            )
            if (state.busy) {
                OutlinedButton(onClick = onStop, modifier = Modifier.fillMaxWidth()) { Text("Stop") }
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            } else {
                Button(onClick = onAsk, enabled = state.question.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text("Ask") }
            }

            state.message?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }

            if (state.answer.isNotEmpty()) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val checked = state.checked
                        if (checked == null) {
                            Text(state.answer, style = MaterialTheme.typography.bodyLarge) // still streaming
                        } else {
                            Text(answerWithLinks(checked) { openSource = it }, style = MaterialTheme.typography.bodyLarge)
                            if (checked.uncited) {
                                Text("(No note cited: double-check.)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                            }
                            if (state.unverifiedNumbers.isNotEmpty()) {
                                val list = state.unverifiedNumbers.joinToString(", ")
                                Text("($list isn't in the notes: double-check.)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                            }
                        }
                        state.timing?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
                Text(
                    if (state.noteOnly != null) {
                        "Written by a small model on this phone from the parts of this note below. It can be wrong: tap a number to check."
                    } else {
                        "Written by a small model on this phone from the notes below. It can be wrong: tap a number to check."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (state.sources.isNotEmpty()) {
                Text(if (state.noteOnly != null) "What the model read of this note" else "Notes given to the model", style = MaterialTheme.typography.titleSmall)
                for (source in state.sources) {
                    val cited = state.checked?.cited?.contains(source.number) == true
                    Card(modifier = Modifier.fillMaxWidth().clickable { openSource = source.number }) {
                        Column(Modifier.padding(12.dp)) {
                            Text(
                                "[${source.number}] ${source.date} · ${source.kind}" + if (cited) " · cited" else "",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (cited) FontWeight.Bold else FontWeight.Normal,
                            )
                            Text(source.text, style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }

    val source = openSource?.let { n -> state.sources.firstOrNull { it.number == n } }
    val note = source?.let { state.sourceNotes[it.noteId] }
    if (source != null && note != null) {
        SourceDialog(source, note, onClose = { openSource = null }, onOpenConversation = {
            openSource = null
            openConversation(context, note.id)
        })
    }
}

private fun modelLine(state: AskState): String = when {
    !state.llmInstalled -> "The Ask model (Gemma 4 E2B, 2.6 GB) isn't imported yet. Everything runs on this phone; nothing is sent anywhere."
    state.loadingModel -> "Loading the Ask model… (about 5 s; the very first time up to a minute while it prepares for this phone. You can type meanwhile.)"
    state.backend != null -> "Ask model ready (${state.backend})." + if (!state.embeddingInstalled) " Search model not imported: finding notes by keywords only." else ""
    else -> "Ask model imported."
}

/** The answer with each [n] as a tappable link that opens note n. */
private fun answerWithLinks(checked: CheckedAnswer, onOpen: (Int) -> Unit): AnnotatedString = buildAnnotatedString {
    var at = 0
    for (mark in checked.marks) {
        append(checked.text.substring(at, mark.range.first))
        withLink(
            LinkAnnotation.Clickable(
                tag = "source-${mark.number}",
                styles = TextLinkStyles(style = SpanStyle(fontWeight = FontWeight.Bold)),
                linkInteractionListener = { onOpen(mark.number) },
            ),
        ) { append("[${mark.number}]") }
        at = mark.range.last + 1
    }
    append(checked.text.substring(at))
}

/** The whole note, with the parts the model read highlighted. */
@Composable
private fun SourceDialog(source: AskSource, note: Note, onClose: () -> Unit, onOpenConversation: () -> Unit) {
    val highlight = MaterialTheme.colorScheme.tertiaryContainer
    val text = remember(note.text, source.ranges) {
        buildAnnotatedString {
            var at = 0
            for (r in source.ranges.filter { it.last < note.text.length }.sortedBy { it.first }) {
                if (r.first < at) continue
                append(note.text.substring(at, r.first))
                withStyle(SpanStyle(background = highlight)) { append(note.text.substring(r.first, r.last + 1)) }
                at = r.last + 1
            }
            append(note.text.substring(at))
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("[${source.number}] ${formatDateTime(note.createdAt)}") },
        text = { Text(text, modifier = Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
        dismissButton = if (note.type == NoteType.CONVERSATION) {
            { TextButton(onClick = onOpenConversation) { Text("Open conversation") } }
        } else {
            null
        },
    )
}
