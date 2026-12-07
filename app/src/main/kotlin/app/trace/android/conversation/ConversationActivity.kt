package app.trace.android.conversation

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import app.trace.android.lock.setLockedContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.toMutableStateList
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trace.android.R
import app.trace.android.correction.LineCorrection
import app.trace.android.data.Fix
import app.trace.android.TraceApplication
import app.trace.android.data.ConversationSegment
import app.trace.android.data.Note
import app.trace.android.models.openSpeechModels
import app.trace.android.ui.conversationName
import app.trace.android.ui.formatDateTime
import app.trace.android.ui.ShareText
import app.trace.android.ui.shareText
import app.trace.android.voice.formatDuration
import app.trace.speech.ConversationLanguage
import app.trace.speech.HindiText
import app.trace.speech.Romanizer
import app.trace.speech.SpeakerLabels
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Opens one conversation (from the notes list). */
fun openConversation(context: Context, noteId: Long) {
    context.startActivity(Intent(context, ConversationActivity::class.java).putExtra(EXTRA_NOTE_ID, noteId))
}

private const val EXTRA_NOTE_ID = "noteId"

/**
 * One conversation: a player on top, then the turns with speaker and time.
 * Tap a turn to play from there; while playing, the current turn is
 * highlighted. "Roman" switches the text between the model's Devanagari and
 * Roman letters. DECISIONS.md #64.
 */
class ConversationActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val noteId = intent.getLongExtra(EXTRA_NOTE_ID, -1)
        val conversations = (application as TraceApplication).conversations
        setLockedContent { ConversationRoute(conversations, noteId, onBack = ::finish) }
    }
}

@Composable
private fun ConversationRoute(conversations: Conversations, noteId: Long, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // `remember(noteId)`: the same Flow object across redraws (a new one would restart the query).
    val note by remember(noteId) { conversations.observeNote(noteId) }.collectAsStateWithLifecycle(initialValue = null)
    val segments by remember(noteId) { conversations.observeSegments(noteId) }.collectAsStateWithLifecycle(initialValue = emptyList())
    val work by conversations.work.collectAsStateWithLifecycle()
    val pending by remember { conversations.observePending() }.collectAsStateWithLifecycle(initialValue = 0)
    var roman by rememberSaveable { mutableStateOf(false) }
    // The model's exact words instead of the tidied text (DECISIONS.md #84).
    var exact by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    // Correcting a line (decisions 161-164): the line being edited, and what the last save taught.
    var editing by remember { mutableStateOf<ConversationSegment?>(null) }
    var learned by remember { mutableStateOf<List<Conversations.Learned>>(emptyList()) }
    var alwaysPreview by remember { mutableStateOf<Conversations.FixPreview?>(null) }
    var confirmRetranscribe by remember { mutableStateOf<ConversationLanguage?>(null) }
    var retranscribeAsSame by remember { mutableStateOf(false) }
    val correctedByYou = segments.count { it.correctedBy == ConversationSegment.BY_YOU }
    // Fixes deleted elsewhere (My fixes, an older build) are taken out of this conversation's lines (decision 171).
    LaunchedEffect(noteId) { conversations.refreshFixes(noteId) }

    val current = note
    // Recording type (DECISIONS.md #145): an English meeting's text is already in Roman letters.
    val language = ConversationLanguage.fromCode(current?.language)
    val file = current?.audioFile?.let { File(conversations.audioDir, it) }
    // Always a player object (a missing file just shows "missing"), so the screen's structure never changes.
    val player = remember(file) { SeekablePlayer(file) }
    DisposableEffect(player) { onDispose { player.release() } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { player.pause() }
    var seen by remember { mutableStateOf(false) }
    if (current != null) seen = true

    Scaffold(
        topBar = {
            Surface {
                Row(
                    modifier = Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).padding(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back") }
                    Column(Modifier.weight(1f)) {
                        Text(if (language == ConversationLanguage.ENGLISH) language.label else "Conversation", style = MaterialTheme.typography.titleLarge)
                        if (current != null) {
                            Text(
                                listOf(formatDateTime(current.createdAt), formatDuration(current.audioDurationMs ?: 0), ConversationText.speakersLine(segments))
                                    .joinToString(" · "),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (language == ConversationLanguage.HINDI) {
                        TextButton(onClick = { roman = !roman }) { Text(if (roman) "देवनागरी" else "Roman") }
                    }
                    Box {
                        var menu by remember { mutableStateOf(false) }
                        IconButton(onClick = { menu = true }) { Icon(painterResource(R.drawable.ic_more_vert), contentDescription = "More options") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text("Transcribe again") },
                                enabled = current?.transcriptPending == false,
                                onClick = {
                                    menu = false
                                    if (correctedByYou > 0) retranscribeAsSame = true else scope.launch { conversations.retranscribe(noteId) }
                                },
                            )
                            // Picked the wrong type when recording? Run it again as the other one (DECISIONS.md #148).
                            val other = if (language == ConversationLanguage.HINDI) ConversationLanguage.ENGLISH else ConversationLanguage.HINDI
                            DropdownMenuItem(
                                text = { Text("Transcribe again as ${other.label}") },
                                enabled = current?.transcriptPending == false && !conversations.modelsMissing(other),
                                onClick = {
                                    menu = false
                                    if (correctedByYou > 0) confirmRetranscribe = other else scope.launch { conversations.retranscribe(noteId, other) }
                                },
                            )
                            // After correcting: the summary written again from your text (decision 174).
                            if (conversations.summariesAvailable()) {
                                DropdownMenuItem(
                                    text = { Text("Redo summary") },
                                    enabled = current != null && !current.transcriptPending && work.noteId != noteId,
                                    onClick = { menu = false; scope.launch { conversations.redoSummary(noteId) } },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(if (exact) "Show tidied text" else "Show exact model text") },
                                onClick = { menu = false; exact = !exact },
                            )
                            DropdownMenuItem(
                                // Context + summary + transcript (with your corrections) to another app,
                                // e.g. Claude or ChatGPT (DECISIONS.md #116, #117, #210, #211).
                                text = { Text("Share") },
                                enabled = current != null && !current.transcriptPending,
                                onClick = {
                                    menu = false
                                    if (current != null) {
                                        val text = ShareText.conversation(
                                            segments = segments,
                                            summary = current.summary,
                                            language = ConversationLanguage.fromCode(current.language),
                                            recordedAt = formatDateTime(current.createdAt),
                                            length = formatDuration(current.audioDurationMs ?: 0),
                                            roman = roman,
                                            fallbackText = current.text,
                                        )
                                        shareText(context, text, conversationName(current))
                                    }
                                },
                            )
                            // Your fix list: view it, switch entries between automatic and suggestion, delete them (decision 163).
                            DropdownMenuItem(text = { Text("My fixes") }, onClick = { menu = false; openFixList(context) })
                            DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; confirmDelete = true })
                        }
                    }
                }
            }
        },
        bottomBar = {
            if (current != null) {
                Surface(tonalElevation = 3.dp) {
                    Column(Modifier.windowInsetsPadding(WindowInsets.navigationBars)) {
                        if (learned.isNotEmpty()) {
                            LearnedCard(
                                learned,
                                onAlways = { l ->
                                    scope.launch { alwaysPreview = conversations.previewAlways(l.fixId) }
                                },
                                onOnlyHere = { l ->
                                    scope.launch { conversations.deleteFix(l.fixId, noteId) }
                                    learned = learned - l
                                },
                                onClose = { learned = emptyList() },
                            )
                        }
                        PlayerBar(player, current.audioDurationMs ?: 0, Modifier.padding(8.dp))
                    }
                }
            }
        },
    ) { padding ->
        when {
            current == null -> Unit // loading, or deleted (then the screen closes)
            current.transcriptPending -> Column(Modifier.padding(padding).padding(16.dp)) {
                WorkStatus(
                    work.takeIf { it.noteId == null || it.noteId == noteId } ?: ConversationWork(),
                    pending.coerceAtLeast(1),
                    onImportModels = { openSpeechModels(context) },
                )
                if (segments.isNotEmpty()) Text("The previous transcript stays below until the new one is ready.", Modifier.padding(top = 8.dp))
                SegmentList(segments, roman, exact, player, PaddingValues(top = 8.dp), onCorrect = null, onUndo = null)
            }
            segments.isEmpty() -> Text(current.text, modifier = Modifier.padding(padding).padding(16.dp))
            else -> SegmentList(
                segments, roman, exact, player, padding,
                onCorrect = { editing = it },
                onUndo = { s -> scope.launch { conversations.undoCorrection(s) } },
            ) {
                SummaryCard(current, work.takeIf { it.noteId == noteId }, conversations.summariesAvailable(), onImportModels = { openSpeechModels(context) })
            }
        }
    }

    // A deleted conversation closes its screen (null before it was ever seen = still loading).
    LaunchedEffect(current) { if (current == null && seen) onBack() }

    editing?.let { s ->
        CorrectDialog(
            segment = s,
            speakers = speakerChoices(segments),
            player = player,
            onDismiss = { player.pause(); editing = null },
            onSave = { text, speaker ->
                player.pause()
                editing = null
                scope.launch { learned = conversations.correctLine(s, text, speaker) }
            },
        )
    }

    alwaysPreview?.let { p ->
        AlwaysFixDialog(
            p,
            onConfirm = {
                alwaysPreview = null
                learned = learned.filterNot { it.fixId == p.fixId }
                scope.launch { conversations.setFixMode(p.fixId, Fix.ALWAYS, noteId) }
            },
            onDismiss = { alwaysPreview = null },
        )
    }

    if (retranscribeAsSame || confirmRetranscribe != null) {
        val other = confirmRetranscribe
        AlertDialog(
            onDismissRequest = { retranscribeAsSame = false; confirmRetranscribe = null },
            title = { Text("Transcribe again?") },
            text = {
                Text(
                    "You corrected $correctedByYou line${if (correctedByYou == 1) "" else "s"} here. Your corrections move to the new lines " +
                        "that cover the same part of the recording. A line that is cut differently this time loses its correction " +
                        "on screen, but it stays in your correction history. Your fix list is applied to the new transcript.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    retranscribeAsSame = false
                    confirmRetranscribe = null
                    scope.launch { conversations.retranscribe(noteId, other) }
                }) { Text("Transcribe again") }
            },
            dismissButton = { TextButton(onClick = { retranscribeAsSame = false; confirmRetranscribe = null }) { Text("Cancel") } },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this conversation?") },
            text = { Text("Its transcript and recording are removed. This can't be undone (backups made before keep a copy).") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    player.release()
                    scope.launch {
                        conversations.delete(noteId)
                        onBack()
                    }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun SegmentList(
    segments: List<ConversationSegment>,
    roman: Boolean,
    exact: Boolean,
    player: SeekablePlayer,
    padding: PaddingValues,
    onCorrect: ((ConversationSegment) -> Unit)?,
    onUndo: ((ConversationSegment) -> Unit)?,
    header: @Composable () -> Unit = {},
) {
    val position by player.position.collectAsStateWithLifecycle(initialValue = 0L)
    val playing = player.isPlaying
    val active = if (playing) ConversationText.segmentAt(segments, position) else null
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        item(key = "header") { header() }
        items(segments, key = { it.id }) { s ->
            SegmentRow(s, s.id == active?.id, roman, exact, player, onCorrect, onUndo)
        }
    }
}

/**
 * One turn. Tap: play from here. Long-press: "Correct", "What the model heard",
 * "Undo correction" (decisions 161, 162). A corrected line is marked
 * "✎ corrected" (by you) or "✎ fixed" (by your fix list), with the changed
 * words underlined.
 */
@Composable
private fun SegmentRow(
    s: ConversationSegment,
    highlight: Boolean,
    roman: Boolean,
    exact: Boolean,
    player: SeekablePlayer,
    onCorrect: ((ConversationSegment) -> Unit)?,
    onUndo: ((ConversationSegment) -> Unit)?,
) {
    var menu by remember { mutableStateOf(false) }
    var showModel by remember(s.id) { mutableStateOf(false) }
    val corrected = s.correctedText != null && !exact
    val speaker = if (exact) s.speaker else ConversationText.speakerOf(s)
    Box {
        Surface(
            color = if (highlight) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth().combinedClickable(
                enabled = !player.failed || onCorrect != null,
                onClick = { if (!player.failed) player.playFrom(s.startMs) },
                onLongClick = if (onCorrect != null) ({ menu = true }) else null,
            ),
        ) {
            Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        SpeakerLabels.name(speaker),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = speakerColor(speaker),
                    )
                    Text(ConversationText.clock(s.startMs), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (corrected || (s.correctedSpeaker != null && !exact)) {
                        Text(
                            if (s.correctedBy == ConversationSegment.BY_YOU || !corrected) "✎ corrected" else "✎ fixed",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                if (corrected) {
                    val text = s.correctedText.orEmpty()
                    val marked = remember(s.text, text) {
                        val ranges = LineCorrection.changedRanges(Romanizer.romanize(HindiText.format(s.text)), text)
                        buildAnnotatedString {
                            append(text)
                            ranges.forEach { addStyle(SpanStyle(textDecoration = TextDecoration.Underline), it.first, it.last + 1) }
                        }
                    }
                    Text(marked, style = MaterialTheme.typography.bodyLarge)
                    if (showModel && s.correctedSpeaker != null) ModelSpeakerLine(s.speaker)
                    if (showModel) {
                        Text(
                            buildAnnotatedString {
                                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("Model heard: ") }
                                append(ConversationText.displayText(s.text, roman = roman, exact = false))
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                } else {
                    Text(ConversationText.lineText(s, roman = roman, exact = exact), style = MaterialTheme.typography.bodyLarge)
                    if (showModel && s.correctedSpeaker != null && !exact) ModelSpeakerLine(s.speaker)
                }
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text("Correct") }, onClick = { menu = false; onCorrect?.invoke(s) })
            if (s.correctedText != null || s.correctedSpeaker != null) {
                DropdownMenuItem(
                    text = { Text(if (showModel) "Hide what the model heard" else "What the model heard") },
                    onClick = { menu = false; showModel = !showModel },
                )
            }
            if (s.correctedBy == ConversationSegment.BY_YOU || s.correctedSpeaker != null) {
                DropdownMenuItem(text = { Text("Undo correction") }, onClick = { menu = false; onUndo?.invoke(s) })
            }
        }
    }
}

/**
 * The "Correct" box for one line: the line in Roman letters to edit, and ▶ to
 * hear just that line (it stops at the line's end). You never pick words:
 * Trace compares the old and new line itself (decision 162).
 */
@Composable
private fun CorrectDialog(segment: ConversationSegment, speakers: List<Int>, player: SeekablePlayer, onDismiss: () -> Unit, onSave: (String, Int) -> Unit) {
    var speaker by rememberSaveable(segment.id) { mutableStateOf(ConversationText.speakerOf(segment)) }
    // A long turn is shown as several short boxes, cut at sentence ends (decision 169); saved as one line.
    val start = remember(segment.id) { LineCorrection.pieces(ConversationText.romanLine(segment)) }
    val pieces = rememberSaveable(segment.id, saver = listSaver<SnapshotStateList<String>, String>(save = { it.toList() }, restore = { it.toMutableStateList() })) { start.toMutableStateList() }
    val times = remember(segment.id) { LineCorrection.pieceTimes(start, segment.startMs, segment.endMs) }
    var playing by remember { mutableStateOf(-1) } // which ▶ started the player: -1 = the whole line
    fun play(index: Int, range: LongRange) {
        if (player.isPlaying && playing == index) player.pause() else { playing = index; player.playRange(range.first, range.last) }
    }
    val joined = pieces.joinToString(" ") { it.trim() }.trim()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Correct ${SpeakerLabels.name(ConversationText.speakerOf(segment))} · ${ConversationText.clock(segment.startMs)}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                // "Who said this?" (decision 174): the voices of this conversation, and one more.
                Text("Who said this?", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    (speakers + listOf(speaker)).distinct().sorted().forEach { choice ->
                        val chosen = choice == speaker
                        TextButton(onClick = { speaker = choice }) {
                            Text(
                                (if (chosen) "✓ " else "") + SpeakerLabels.name(choice),
                                fontWeight = if (chosen) FontWeight.Bold else FontWeight.Normal,
                                color = speakerColor(choice),
                            )
                        }
                    }
                    val next = (speakers.maxOrNull() ?: 0) + 1
                    if (speaker != next) TextButton(onClick = { speaker = next }) { Text("+ New speaker") }
                }
                if (!player.failed) {
                    val on = player.isPlaying && playing == -1
                    TextButton(onClick = { play(-1, segment.startMs..segment.endMs) }) {
                        Icon(painterResource(if (on) R.drawable.ic_pause else R.drawable.ic_play), contentDescription = null)
                        Text(if (on) "Pause" else "Play this line", Modifier.padding(start = 4.dp))
                    }
                }
                pieces.forEachIndexed { index, piece ->
                    if (pieces.size > 1 && !player.failed) {
                        val on = player.isPlaying && playing == index
                        TextButton(onClick = { play(index, times[index]) }) {
                            Icon(painterResource(if (on) R.drawable.ic_pause else R.drawable.ic_play), contentDescription = null)
                            Text("Part ${index + 1} of ${pieces.size} (about ${ConversationText.clock(times[index].first)})", Modifier.padding(start = 4.dp))
                        }
                    }
                    OutlinedTextField(value = piece, onValueChange = { pieces[index] = it }, modifier = Modifier.fillMaxWidth())
                }
                Text(
                    "Write what was said, in Roman letters. English words in English; [unclear] where you can't tell." +
                        if (pieces.size > 1) " A part's ▶ is a guess at where it is: it plays a little extra on each side." else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(joined, speaker) }, enabled = joined.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * After a save: what Trace learned, with a choice for each (decision 163).
 * "Always fix this" makes it apply everywhere, even for common words;
 * "Only here" removes it from the fix list (this line keeps your correction).
 * Not answering keeps the default: uncommon words are fixed automatically,
 * common ones are only remembered.
 */
@Composable
private fun LearnedCard(
    learned: List<Conversations.Learned>,
    onAlways: (Conversations.Learned) -> Unit,
    onOnlyHere: (Conversations.Learned) -> Unit,
    onClose: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Learned from your correction", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                TextButton(onClick = onClose) { Text("Done") }
            }
            learned.take(3).forEach { l ->
                Text("${l.fromText} → ${l.toText}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                Text(
                    when {
                        l.mode != Fix.SUGGEST -> "Fixed by itself in new transcripts."
                        l.seenElsewhere >= Conversations.REAL_WORD_LINES ->
                            "\"${l.fromText}\" is in ${l.seenElsewhere} other lines, so it's probably a real word: only remembered."
                        else -> "Common word: only remembered, not fixed by itself."
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row {
                    if (l.mode != Fix.ALWAYS) TextButton(onClick = { onAlways(l) }) { Text("Always fix this") }
                    TextButton(onClick = { onOnlyHere(l) }) { Text("Only here") }
                }
            }
            if (learned.size > 3) Text("…and ${learned.size - 3} more in My fixes.", style = MaterialTheme.typography.labelSmall)
        }
    }
}

/**
 * The English summary above the transcript (DECISIONS.md #111, #115), or what's
 * happening with it: being written now, waiting, or Gemma not imported.
 * Nothing for a conversation with nothing to summarise (summary = "").
 */
@Composable
private fun SummaryCard(note: Note, work: ConversationWork?, available: Boolean, onImportModels: () -> Unit) {
    val summary = note.summary
    if (summary == "") return
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Column(Modifier.padding(12.dp)) {
            Text("Summary", style = MaterialTheme.typography.titleSmall)
            when {
                summary != null -> {
                    Text(summary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
                    Text(
                        "Written on this phone by Gemma from the transcript; it can contain mistakes.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                work?.phase == ConversationWork.Phase.SUMMARIZING -> {
                    Text("Writing an English summary…", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
                    work.progress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) }
                }
                available -> Text(
                    "An English summary will be written in the background.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
                else -> {
                    Text(
                        "Import the Ask model (Gemma 4 E2B) to get an English summary of each conversation.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    TextButton(onClick = onImportModels) { Text("Import models") }
                }
            }
        }
    }
}

/** The speakers to choose from in "Who said this?": you, and every voice heard in this conversation. */
private fun speakerChoices(segments: List<ConversationSegment>): List<Int> =
    (listOf(0) + segments.flatMap { listOf(it.speaker, ConversationText.speakerOf(it)) })
        .filter { it != SpeakerLabels.UNKNOWN }.distinct().sorted()

/** Under a line whose speaker you changed, with "What the model heard" open. */
@Composable
private fun ModelSpeakerLine(modelSpeaker: Int) {
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("Model's speaker: ") }
            append(SpeakerLabels.name(modelSpeaker))
        },
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 2.dp),
    )
}

/** "Me" in the theme's main colour; others cycle through a few distinct colours. */
@Composable
private fun speakerColor(speaker: Int): Color = when (speaker) {
    SpeakerLabels.ME -> MaterialTheme.colorScheme.primary
    SpeakerLabels.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant
    else -> listOf(Color(0xFFB4541F), Color(0xFF2E7D32), Color(0xFF6A1B9A), Color(0xFF00838F), Color(0xFFAD1457))[(speaker - 1) % 5]
}

@Composable
private fun PlayerBar(player: SeekablePlayer, durationMs: Long, modifier: Modifier) {
    val position by player.position.collectAsStateWithLifecycle(initialValue = 0L)
    if (player.failed) {
        Text("The recording is missing or unreadable.", color = MaterialTheme.colorScheme.error, modifier = modifier)
        return
    }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = player::toggle) {
            Icon(
                painterResource(if (player.isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                contentDescription = if (player.isPlaying) "Pause" else "Play",
            )
        }
        Slider(
            value = if (durationMs > 0) (position.toFloat() / durationMs).coerceIn(0f, 1f) else 0f,
            onValueChange = { player.seekTo((it * durationMs).toLong()) },
            modifier = Modifier.weight(1f),
        )
        Text("${formatDuration(position)} / ${formatDuration(durationMs)}", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(start = 8.dp))
    }
}

/**
 * MediaPlayer on the conversation's private WAV file, with "play from here".
 * Created on first use, released when the screen closes. Like voice notes'
 * player (DECISIONS.md #36), other apps can't capture what it plays.
 */
private class SeekablePlayer(private val file: File?) {
    private var player: MediaPlayer? = null
    var isPlaying by mutableStateOf(false)
        private set
    var failed by mutableStateOf(file?.isFile != true)
        private set
    private val positionMs = mutableLongStateOf(0L)
    /** Where [playRange] stops; -1 = play on. */
    private var stopAtMs = -1L

    /** Current position, about 5 times a second while playing. */
    val position = kotlinx.coroutines.flow.flow {
        while (true) {
            player?.takeIf { isPlaying }?.let { positionMs.longValue = it.currentPosition.toLong() }
            if (stopAtMs >= 0 && isPlaying && positionMs.longValue >= stopAtMs) pause()
            emit(positionMs.longValue)
            delay(200)
        }
    }

    private fun ensure(): MediaPlayer? = player ?: try {
        MediaPlayer().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            setDataSource(checkNotNull(file).path)
            prepare()
            // this@SeekablePlayer: inside apply{}, plain `isPlaying` would mean MediaPlayer's own.
            setOnCompletionListener { this@SeekablePlayer.isPlaying = false }
        }.also { player = it }
    } catch (e: Exception) {
        Log.e("Trace", "Can't play $file", e)
        failed = true
        null
    }

    fun toggle() {
        stopAtMs = -1
        val p = ensure() ?: return
        if (isPlaying) p.pause() else p.start()
        isPlaying = !isPlaying
    }

    fun playFrom(ms: Long) {
        stopAtMs = -1
        val p = ensure() ?: return
        // SEEK_CLOSEST: exactly there (WAV seeks are cheap), not the nearest "sync point".
        p.seekTo(ms, MediaPlayer.SEEK_CLOSEST)
        positionMs.longValue = ms
        if (!isPlaying) {
            p.start()
            isPlaying = true
        }
    }

    /** Plays one line: from [fromMs], pausing by itself at [toMs]. */
    fun playRange(fromMs: Long, toMs: Long) {
        playFrom(fromMs)
        stopAtMs = toMs
    }

    fun seekTo(ms: Long) {
        ensure()?.seekTo(ms, MediaPlayer.SEEK_CLOSEST)
        positionMs.longValue = ms
    }

    fun pause() {
        player?.pause()
        isPlaying = false
        stopAtMs = -1
    }

    fun release() {
        player?.release()
        player = null
        isPlaying = false
    }
}
