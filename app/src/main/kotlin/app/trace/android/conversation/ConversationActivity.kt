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
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trace.android.R
import app.trace.android.TraceApplication
import app.trace.android.data.ConversationSegment
import app.trace.android.data.Note
import app.trace.android.models.openSpeechModels
import app.trace.android.ui.conversationName
import app.trace.android.ui.formatDateTime
import app.trace.android.ui.shareText
import app.trace.android.voice.formatDuration
import app.trace.speech.ConversationLanguage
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
                                    scope.launch { conversations.retranscribe(noteId) }
                                },
                            )
                            // Picked the wrong type when recording? Run it again as the other one (DECISIONS.md #148).
                            val other = if (language == ConversationLanguage.HINDI) ConversationLanguage.ENGLISH else ConversationLanguage.HINDI
                            DropdownMenuItem(
                                text = { Text("Transcribe again as ${other.label}") },
                                enabled = current?.transcriptPending == false && !conversations.modelsMissing(other),
                                onClick = {
                                    menu = false
                                    scope.launch { conversations.retranscribe(noteId, other) }
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(if (exact) "Show tidied text" else "Show exact model text") },
                                onClick = { menu = false; exact = !exact },
                            )
                            DropdownMenuItem(
                                // Summary + transcript as text to another app, e.g. Claude or ChatGPT (DECISIONS.md #116, #117).
                                text = { Text("Share") },
                                enabled = current != null && !current.transcriptPending,
                                onClick = {
                                    menu = false
                                    if (current != null) {
                                        val heading = conversationName(current) + " · " + listOf(formatDateTime(current.createdAt), formatDuration(current.audioDurationMs ?: 0), ConversationText.speakersLine(segments)).joinToString(" · ")
                                        shareText(context, ConversationSummaryText.shareText(segments, current.summary, heading, current.text, roman, exact), "Conversation")
                                    }
                                },
                            )
                            DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; confirmDelete = true })
                        }
                    }
                }
            }
        },
        bottomBar = {
            if (current != null) {
                Surface(tonalElevation = 3.dp) {
                    PlayerBar(player, current.audioDurationMs ?: 0, Modifier.windowInsetsPadding(WindowInsets.navigationBars).padding(8.dp))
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
                SegmentList(segments, roman, exact, player, PaddingValues(top = 8.dp))
            }
            segments.isEmpty() -> Text(current.text, modifier = Modifier.padding(padding).padding(16.dp))
            else -> SegmentList(segments, roman, exact, player, padding) {
                SummaryCard(current, work.takeIf { it.noteId == noteId }, conversations.summariesAvailable(), onImportModels = { openSpeechModels(context) })
            }
        }
    }

    // A deleted conversation closes its screen (null before it was ever seen = still loading).
    LaunchedEffect(current) { if (current == null && seen) onBack() }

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
            val highlight = s.id == active?.id
            Surface(
                color = if (highlight) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth().clickable(enabled = !player.failed) { player.playFrom(s.startMs) },
            ) {
                Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            SpeakerLabels.name(s.speaker),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = speakerColor(s.speaker),
                        )
                        Text(ConversationText.clock(s.startMs), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(ConversationText.displayText(s.text, roman = roman, exact = exact), style = MaterialTheme.typography.bodyLarge)
                }
            }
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

    /** Current position, about 5 times a second while playing. */
    val position = kotlinx.coroutines.flow.flow {
        while (true) {
            player?.takeIf { isPlaying }?.let { positionMs.longValue = it.currentPosition.toLong() }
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
        val p = ensure() ?: return
        if (isPlaying) p.pause() else p.start()
        isPlaying = !isPlaying
    }

    fun playFrom(ms: Long) {
        val p = ensure() ?: return
        // SEEK_CLOSEST: exactly there (WAV seeks are cheap), not the nearest "sync point".
        p.seekTo(ms, MediaPlayer.SEEK_CLOSEST)
        positionMs.longValue = ms
        if (!isPlaying) {
            p.start()
            isPlaying = true
        }
    }

    fun seekTo(ms: Long) {
        ensure()?.seekTo(ms, MediaPlayer.SEEK_CLOSEST)
        positionMs.longValue = ms
    }

    fun pause() {
        player?.pause()
        isPlaying = false
    }

    fun release() {
        player?.release()
        player = null
        isPlaying = false
    }
}
