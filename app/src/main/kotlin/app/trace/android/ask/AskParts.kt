@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.trace.android.ask

import android.content.ClipData
import android.content.ClipboardManager
import android.os.SystemClock
import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.trace.ai.ask.AskImage
import app.trace.ai.ask.AskSource
import app.trace.ai.ask.CheckedAnswer
import app.trace.ai.ask.FilterPart
import app.trace.android.feedback.Rating
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.TextFieldDefaults
import app.trace.android.ui.theme.AnswerByline
import app.trace.android.ui.theme.KindShapeIcon
import app.trace.android.ui.theme.TraceContainedLoading
import app.trace.android.ui.theme.TraceLoading
import app.trace.android.ui.theme.VoiceLevelWave
import app.trace.android.feedback.RatingRow
import app.trace.android.R
import app.trace.android.data.Note
import app.trace.android.data.NoteType
import app.trace.android.ui.components.SectionLabel
import app.trace.android.ui.components.kindIcon
import app.trace.android.voice.formatDuration
import kotlinx.coroutines.delay

// The pieces of the Ask screen (AskActivity.AskScreen puts them together). Colours all come
// from the Material You theme; shapes and outlines follow docs/design/ui-refresh.md.

private val CardShape = RoundedCornerShape(20.dp)

/** Keeps the phone's screen on while [on] (decision 892), as while recording a voice note. */
@Composable
internal fun KeepScreenOn(on: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, on) {
        view.keepScreenOn = on
        onDispose { view.keepScreenOn = false }
    }
}

/** "Ask this note" and "Ask about these": what the questions are about. */
@Composable
internal fun AboutNoteCard(label: String, several: Boolean) {
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            SectionLabel(if (several) "Answers come from these notes only" else "Answers come from this note only")
            Text(label, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Gemma isn't imported: say what's needed and offer the way there (decision 294). */
@Composable
internal fun NoModelCard(onOpenModels: () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Ask needs the Gemma model", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
            Text(
                "Gemma 4 E2B (2.6 GB) writes the answers, on this phone. It isn't imported yet: copy the .litertlm file " +
                    "to the phone over USB, then pick it on the Models screen with \"Choose files\".",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Button(onClick = onOpenModels, shapes = ButtonDefaults.shapes()) { Text("Open Models") }
        }
    }
}

@Composable
internal fun InfoLine(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 4.dp),
    )
}

/** Before the first question: what Ask does, and the one habit that makes it work well. */
@Composable
internal fun EmptyHint(oneNote: Boolean, several: Boolean = false) {
    Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            when {
                oneNote -> "Ask anything about this note."
                several -> "Ask anything about these notes."
                else -> "Ask about anything you've saved: notes, voice notes, conversations, screenshots."
            },
            style = MaterialTheme.typography.bodyLarge,
        )
        Text(
            "English, Hindi or Hinglish. Say what it's about: \"What did I decide about the job offer?\". " +
                "After an answer you can go on briefly: \"and tomorrow?\", \"what time?\".",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            "The answer shows which notes it used; tap a number or a card to check.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Your question, in a bubble on the right. Tap it to put it back in the box and change it. Asked with an
 * image (decision 431): a small thumbnail and "With the image's text" above the words.
 */
@Composable
internal fun QuestionBubble(question: String, image: TurnImage?, onTap: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(start = 48.dp, top = 16.dp), contentAlignment = Alignment.CenterEnd) {
        Surface(
            // The corner nearest the screen edge is less round: reads as "said by you" (new look: 24/6 dp).
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomEnd = 6.dp, bottomStart = 24.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.clickable(onClickLabel = "Put this question back in the box", role = Role.Button, onClick = onTap),
        ) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                if (image != null) {
                    Row(Modifier.padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Thumbnail(image.thumbnail, 32.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (image.cut) "With the first part of the image's text" else "With the image's text",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
                Text(question, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        }
    }
}

/** The answer under its question: the question's filter, progress, streamed text, warnings, then a small footer. */
@Composable
internal fun AnswerBlock(
    turn: AskTurn,
    gemmaLoading: Boolean,
    gemmaBusy: String?,
    oneNote: Boolean,
    onOpenSource: (Int) -> Unit,
    onAskAgain: () -> Unit,
    canAskAgain: Boolean,
    onRemoveFilter: (FilterPart) -> Unit = {},
    onAskWithoutNotes: () -> Unit = {},
    onAskAlone: () -> Unit = {},
    onRate: (Rating, String?) -> Unit = { _, _ -> },
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val error = MaterialTheme.colorScheme.error
    Column(Modifier.fillMaxWidth().padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // No bubble around the answer (new look): Trace's burst and name, then the text like a page.
        AnswerByline()
        FilterChips(turn, onRemoveFilter, enabled = canAskAgain)
        if (turn.followUp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Goes on from your last question.", style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.weight(1f))
                TextButton(onClick = onAskAlone, enabled = canAskAgain, shapes = ButtonDefaults.shapes()) { Text("Ask it on its own") }
            }
        }
        AskTurns.progressLine(turn, gemmaLoading, gemmaBusy)?.let { line ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                // Before any words: the big morphing shape in its circle; while words stream: a small one.
                if (turn.answer.isEmpty()) TraceContainedLoading(size = 48.dp) else TraceLoading(size = 24.dp)
                Spacer(Modifier.width(12.dp))
                Text(line, style = MaterialTheme.typography.bodyMedium, color = muted)
            }
        }
        if (turn.answer.isNotEmpty()) {
            val checked = turn.checked
            if (checked == null) {
                // Still streaming (or stopped part-way). While words are still coming, a still caret in the main
                // colour marks the end (not blinking: a blink would redraw the whole answer every frame, decision 551).
                val streaming = turn.phase != TurnPhase.STOPPED && turn.phase != TurnPhase.FAILED && turn.phase != TurnPhase.DONE
                val caret = MaterialTheme.colorScheme.primary
                Text(
                    if (streaming) buildAnnotatedString { append(turn.answer); withStyle(SpanStyle(color = caret)) { append(" ▍") } } else AnnotatedString(turn.answer),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            } else {
                AnswerText(checked, MaterialTheme.colorScheme.primary, onOpenSource)
                if (checked.uncited && !turn.byCode) { // code that counted none has nothing to cite
                    Text("No note cited: double-check this answer.", style = MaterialTheme.typography.bodySmall, color = error)
                }
            }
            if (turn.unverifiedNumbers.isNotEmpty()) {
                val list = turn.unverifiedNumbers.joinToString(", ")
                Text("$list isn't in the notes: double-check.", style = MaterialTheme.typography.bodySmall, color = error)
            }
            turn.notice?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = error) }
        }
        turn.message?.let { message ->
            Text(
                message,
                style = MaterialTheme.typography.bodyLarge,
                color = if (turn.phase == TurnPhase.FAILED) error else MaterialTheme.colorScheme.onSurface,
            )
        }
        when (turn.phase) {
            TurnPhase.DONE -> if (turn.checked != null) {
                val footer = listOfNotNull(
                    if (oneNote) "From this note" else null,
                    // Decisions 522–523: counted or added up by code from the notes; Gemma wrote nothing.
                    if (turn.byCode) "Worked out by Trace, not Gemma: tap a number to check" else "Can be wrong: tap a number to check",
                    turn.timing,
                ).joinToString(" · ")
                val context = LocalContext.current
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(footer, style = MaterialTheme.typography.labelSmall, color = muted, modifier = Modifier.weight(1f))
                    // A button, not selectable text as in the chat: a tap on the answer opens its source, and a selection
                    // container would hide the answer from phone QA (decision 296). Android itself says "Copied".
                    AskTurns.copyText(turn)?.let { text ->
                        TextButton(
                            onClick = { context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Answer", text)) },
                            shapes = ButtonDefaults.shapes(),
                        ) { Text("Copy") }
                    }
                }
            }
            TurnPhase.STOPPED, TurnPhase.FAILED -> Row(verticalAlignment = Alignment.CenterVertically) {
                if (turn.phase == TurnPhase.STOPPED) Text("Stopped.", style = MaterialTheme.typography.bodyMedium, color = muted)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onAskAgain, enabled = canAskAgain, shapes = ButtonDefaults.shapes()) { Text("Ask again") }
            }
            else -> Unit
        }
        if (turn.wordsOnly) {
            Text("The search model didn't work, so Ask looked for your words only, not for what you meant.", style = MaterialTheme.typography.bodySmall, color = muted)
        }
        if (oneNote) AskTurns.readShare(turn)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = muted) }
        // A dead end gets a next step (decision 890).
        if (AskTurns.offersChat(turn)) {
            FilledTonalButton(onClick = onAskWithoutNotes, shapes = ButtonDefaults.shapes()) { Text("Ask Gemma without your notes") }
        }
        // 👍 / 👎 under every finished answer, "couldn't find" included (decision 582).
        if (turn.rateable) RatingRow(turn.rating, turn.rightAnswer, onRate)
    }
}

/**
 * What the question said about which notes to read (decisions 520–521), as chips: "Made last week (7 Dec–13 Dec)",
 * "Voice notes", "Papa". The × asks the same question again, as a new turn, without that part. When nothing
 * matched, one line says the filter was dropped and all notes were read.
 */
@Composable
private fun FilterChips(turn: AskTurn, onRemove: (FilterPart) -> Unit, enabled: Boolean) {
    val filter = turn.filter?.takeIf { it.active } ?: return
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val chips = filter.chips()
    if (turn.filterDropped) {
        Text(
            "No note matched ${chips.joinToString(", ") { "“${it.second}”" }}, so Ask read all your notes.",
            style = MaterialTheme.typography.bodySmall,
            color = muted,
        )
        return
    }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Only", style = MaterialTheme.typography.labelMedium, color = muted)
        for ((part, label) in chips) {
            InputChip(
                selected = true,
                onClick = { onRemove(part) },
                enabled = enabled,
                label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                trailingIcon = {
                    Icon(painterResource(R.drawable.ic_close), contentDescription = "Ask again without $label", modifier = Modifier.size(16.dp))
                },
            )
        }
    }
}

/**
 * The finished answer, each [n] in bold; tapping one opens note n.
 *
 * Deliberately ONE plain text node for accessibility (decision 296): phone QA reads answers with
 * `adb shell uiautomator dump`, since FLAG_SECURE turns screenshots black. With LinkAnnotation (used
 * before) Compose adds a child node per link, and the dump showed the "[1]"s but not the answer.
 * So the taps are found with pointerInput instead, and clearAndSetSemantics sets the node's text to
 * the plain answer, the same kind of node as the question bubble. TalkBack opens the notes through
 * "Open note n" actions. No SelectionContainer, no merging parent.
 */
@Composable
private fun AnswerText(checked: CheckedAnswer, linkColor: Color, onOpen: (Int) -> Unit) {
    val styled = remember(checked, linkColor) {
        buildAnnotatedString {
            append(checked.text)
            for (mark in checked.marks) {
                addStyle(SpanStyle(fontWeight = FontWeight.Bold, color = linkColor), mark.range.first, mark.range.last + 1)
            }
        }
    }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val open by rememberUpdatedState(onOpen)
    Text(
        styled,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurface, // named, not inherited: never black on dark (decision 321)
        onTextLayout = { layout = it },
        modifier = Modifier
            .pointerInput(checked) {
                detectTapGestures { position ->
                    val offset = layout?.getOffsetForPosition(position) ?: return@detectTapGestures
                    AskTurns.markAt(checked, offset)?.let(open)
                }
            }
            .clearAndSetSemantics {
                text = AnnotatedString(checked.text)
                customActions = checked.cited.map { n -> CustomAccessibilityAction("Open note $n") { open(n); true } }
            },
    )
}

/** "Sources": one small card per note Gemma read (kind icon, title, date), cited ones outlined. */
@Composable
internal fun SourceList(turn: AskTurn, oneNote: Boolean, onOpen: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SectionLabel(AskTurns.sourcesLabel(turn, oneNote), Modifier.padding(bottom = 2.dp))
        for (source in turn.sources) {
            val note = turn.sourceNotes[source.noteId]
            val cited = turn.checked?.cited?.contains(source.number) == true
            SourceCard(source, note, cited, onClick = { onOpen(source.number) })
        }
    }
}

@Composable
private fun SourceCard(source: AskSource, note: Note?, cited: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    // Tonal cards (new look); a cited note gets the main colour's outline and a filled number.
    Surface(
        onClick = onClick,
        shape = CardShape,
        color = colors.surfaceContainerLow,
        border = if (cited) BorderStroke(1.5.dp, colors.primary) else null,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            // The number the answer uses for this note: [2] in the text = the card marked 2.
            Surface(shape = MaterialTheme.shapes.extraSmall, color = if (cited) colors.primary else colors.surfaceContainerHighest, modifier = Modifier.size(24.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        "${source.number}",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (cited) colors.onPrimary else colors.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            KindShapeIcon(note?.type ?: NoteType.TEXT, size = 32.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    AskTurns.sourceTitle(note, source.text),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = if (cited) colors.onSurface else colors.onSurfaceVariant,
                )
                Text(
                    listOfNotNull(source.kind.replaceFirstChar { it.uppercase() }, source.date, if (cited) "cited" else null).joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

/** The bottom of the screen: status line, the box with mic and Send/Stop, "Runs on this phone". */
@Composable
internal fun InputArea(state: AskState, actions: AskActions) {
    val colors = MaterialTheme.colorScheme
    // Sending puts the keyboard away, so the answer has the whole screen to stream into.
    val keyboard = LocalSoftwareKeyboardController.current
    val send = {
        if (state.draft.isNotBlank()) keyboard?.hide()
        actions.onAsk()
    }
    Column(Modifier.fillMaxWidth().padding(start = 8.dp, end = 12.dp, top = 8.dp, bottom = 8.dp)) {
        StatusAboveInput(state, actions.onRetryLoad)
        state.image?.let { ImageChip(it, actions.onRemoveImage, actions.onSaveImage) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Attach an image (decision 430): the photo picker; Gemma gets the text the phone reads in it.
            // Not while answering: the picker covers the screen, and leaving the screen stops the answer.
            IconButton(
                onClick = actions.onAttach,
                enabled = state.llmInstalled && !state.busy && state.listen == ListenState.Idle,
                shapes = IconButtonDefaults.shapes(),
            ) {
                Icon(painterResource(R.drawable.ic_image), contentDescription = "Attach an image")
            }
            Box(Modifier.weight(1f)) {
                when (val listen = state.listen) {
                    is ListenState.Listening -> ListeningBox(listen, actions.onCancelSpeaking, actions.onDoneSpeaking)
                    ListenState.Transcribing -> TranscribingBox()
                    // A filled pill (new look) instead of an outlined box.
                    ListenState.Idle -> TextField(
                        value = state.draft,
                        onValueChange = actions.onDraftChange,
                        placeholder = {
                            Text(
                                when {
                                    !state.llmInstalled -> "Import Gemma to ask"
                                    state.image?.usable == true -> "Ask about the image…"
                                    state.noteOnly != null -> "Ask about this note…"
                                    else -> "Ask anything…"
                                },
                            )
                        },
                        enabled = state.llmInstalled,
                        shape = RoundedCornerShape(28.dp),
                        colors = pillFieldColors(),
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send, capitalization = KeyboardCapitalization.Sentences),
                        keyboardActions = KeyboardActions(onSend = { send() }),
                        trailingIcon = if (state.micAvailable && state.llmInstalled) {
                            {
                                IconButton(onClick = actions.onMic, shapes = IconButtonDefaults.shapes()) {
                                    Icon(painterResource(R.drawable.ic_mic), contentDescription = "Speak your question")
                                }
                            }
                        } else {
                            null
                        },
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            if (state.busy) {
                FilledTonalIconButton(onClick = actions.onStop, shapes = IconButtonDefaults.shapes(), modifier = Modifier.size(56.dp)) {
                    Icon(painterResource(R.drawable.ic_stop), contentDescription = "Stop answering")
                }
            } else {
                // Round at rest, squarer while pressed (new look, decision 612).
                FilledIconButton(
                    onClick = send,
                    enabled = state.llmInstalled && state.draft.isNotBlank() && state.listen == ListenState.Idle,
                    shapes = IconButtonDefaults.shapes(),
                    modifier = Modifier.size(56.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_ask_send), contentDescription = "Ask")
                }
            }
        }
        // "Runs on this phone" moved under the title (new look), where you look first.
    }
}

/** The filled pill text box of Ask and Chat: no underline, the high container colour. */
@Composable
internal fun pillFieldColors(): TextFieldColors {
    val c = MaterialTheme.colorScheme
    return TextFieldDefaults.colors(
        focusedContainerColor = c.surfaceContainerHigh,
        unfocusedContainerColor = c.surfaceContainerHigh,
        disabledContainerColor = c.surfaceContainerHigh,
        focusedIndicatorColor = Color.Transparent,
        unfocusedIndicatorColor = Color.Transparent,
        disabledIndicatorColor = Color.Transparent,
    )
}

/** Gemma loading (with seconds ticking), a failed load with "Try again", or a mic note. */
@Composable
private fun StatusAboveInput(state: AskState, onRetryLoad: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 6.dp)
    when {
        state.loadError != null -> Row(modifier, verticalAlignment = Alignment.CenterVertically) {
            Text(state.loadError, style = MaterialTheme.typography.bodySmall, color = colors.error, modifier = Modifier.weight(1f))
            TextButton(onClick = onRetryLoad) { Text("Try again") }
        }
        state.loadingSince != null -> {
            val since = state.loadingSince
            var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
            LaunchedEffect(since) {
                while (true) {
                    now = SystemClock.elapsedRealtime()
                    delay(1_000)
                }
            }
            Row(modifier, verticalAlignment = Alignment.CenterVertically) {
                TraceLoading(size = 24.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    AskTurns.loadingLine(((now - since) / 1000).coerceAtLeast(0)),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
    }
    // On a line of its own: Gemma loads for 10 seconds after each opening, and Send or the mic seemed to do nothing then.
    if (state.inputNote != null) Text(state.inputNote, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, modifier = modifier)
}

/** While you speak: cancel, time and level, and "done". */
@Composable
private fun ListeningBox(listen: ListenState.Listening, onCancel: () -> Unit, onDone: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(28.dp), color = colors.surfaceContainerHigh, border = BorderStroke(1.dp, colors.primary), modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
            IconButton(onClick = onCancel) {
                Icon(painterResource(R.drawable.ic_close), contentDescription = "Cancel: throw this recording away")
            }
            Column(Modifier.weight(1f)) {
                Text("Listening… ${formatDuration(listen.elapsedMs)}", style = MaterialTheme.typography.bodyMedium)
                VoiceLevelWave(level = { listen.level }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
            }
            IconButton(onClick = onDone) {
                Icon(painterResource(R.drawable.ic_stop), contentDescription = "Done speaking", tint = colors.primary)
            }
        }
    }
}

@Composable
private fun TranscribingBox() {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            TraceLoading(size = 28.dp)
            Spacer(Modifier.width(10.dp))
            Text("Writing down what you said…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * The attached image, above the box (decisions 430, 434): what the phone read in it (tap to show it all),
 * × to remove it, and "Save to Trace" to keep it as a screenshot note.
 */
@Composable
internal fun ImageChip(image: AttachedImage, onRemove: () -> Unit, onSave: () -> Unit, isCut: (String) -> Boolean = { AskImage.forModel(it).cut }) {
    val colors = MaterialTheme.colorScheme
    var expanded by rememberSaveable(image.id) { mutableStateOf(false) }
    val lines = AskTurns.imageChipLines(image.reading, image.error, image.text, expanded, remember(image.text) { isCut(image.text) })
    Surface(
        shape = CardShape,
        color = colors.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
    ) {
        Column(Modifier.padding(start = 8.dp, top = 8.dp, bottom = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (image.reading) {
                    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        TraceLoading(size = 32.dp)
                    }
                } else {
                    Thumbnail(image.thumbnail, 48.dp)
                }
                Spacer(Modifier.width(10.dp))
                Column(
                    Modifier
                        .weight(1f)
                        .clickable(enabled = image.usable, onClickLabel = if (expanded) "Hide the text" else "Show the text") {
                            expanded = !expanded
                        },
                ) {
                    Text(lines.first, style = MaterialTheme.typography.bodyMedium, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(lines.second, style = MaterialTheme.typography.labelSmall, color = if (image.error != null) colors.error else colors.onSurfaceVariant)
                }
                IconButton(onClick = onRemove) {
                    Icon(painterResource(R.drawable.ic_close), contentDescription = "Remove the image")
                }
            }
            if (expanded && image.usable) {
                Text(
                    image.text,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 160.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(top = 6.dp, end = 8.dp),
                )
            }
            if (!image.reading && image.uri != null) {
                val note = Modifier.padding(vertical = 12.dp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    when (image.save) {
                        ImageSave.NONE -> TextButton(onClick = onSave) { Text("Save to Trace") }
                        ImageSave.FAILED -> {
                            Text("Couldn't save it.", style = MaterialTheme.typography.labelSmall, color = colors.error)
                            TextButton(onClick = onSave) { Text("Try again") }
                        }
                        ImageSave.SAVING -> Text("Saving…", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, modifier = note)
                        ImageSave.SAVED -> Text("Saved to Trace as a screenshot note.", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, modifier = note)
                        ImageSave.ALREADY -> Text("Already in Trace.", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, modifier = note)
                    }
                }
            }
        }
    }
}

/** A small rounded picture, or the image icon when there's none. */
@Composable
private fun Thumbnail(bitmap: Bitmap?, size: Dp) {
    val shape = RoundedCornerShape(6.dp)
    val picture = remember(bitmap) { bitmap?.asImageBitmap() }
    if (picture != null) {
        Image(picture, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(size).clip(shape))
    } else {
        Box(Modifier.size(size).clip(shape).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
            Icon(
                painterResource(R.drawable.ic_image),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(size / 2),
            )
        }
    }
}
