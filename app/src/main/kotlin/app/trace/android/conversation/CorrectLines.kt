@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package app.trace.android.conversation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import app.trace.android.R
import app.trace.android.correction.Checked
import app.trace.android.correction.LineCorrection
import app.trace.android.data.ConversationSegment
import app.trace.android.ui.Drafts
import app.trace.android.ui.theme.BackButton
import app.trace.android.ui.theme.speakerNameColour
import app.trace.android.voice.Playback

/** What you're editing in one line: its boxes of text and who said it. Kept through rotation and the lock screen. */
internal class LineEdit(
    val segment: ConversationSegment,
    val pieces: SnapshotStateList<String>,
    /** The boxes as the line reads now. */
    val start: List<String>,
    /** About where each of [start] is in the recording. */
    val times: List<LongRange>,
    private val chosen: androidx.compose.runtime.MutableState<Int>,
) {
    var speaker by chosen
    val text: String get() = pieces.joinToString(" ") { it.trim() }.trim()
    /** The line as it reads now again. */
    fun reset() {
        pieces.clear()
        pieces.addAll(start)
        speaker = ConversationText.speakerOf(segment)
    }

    val touched: Boolean get() = pieces.toList() != start || speaker != ConversationText.speakerOf(segment)
}

/**
 * The [LineEdit] of [segment]. [startText]: your words from a correction that wasn't placed (decision 247), instead of
 * the line as shown. [draft]: what you had typed before Trace left the screen (decision 331); it wins over both.
 * Every change is kept as a draft (only a draft: nothing is saved or learned until Save); back to how it started, the
 * draft goes ([onDraft] with null).
 */
@Composable
internal fun rememberLineEdit(
    segment: ConversationSegment,
    startText: String?,
    draft: Drafts.Correction?,
    onDraft: (pieces: List<String>?, speaker: Int) -> Unit,
): LineEdit {
    val shownSpeaker = ConversationText.speakerOf(segment)
    val speaker = rememberSaveable(segment.id) { mutableStateOf(draft?.speaker ?: shownSpeaker) }
    // A long turn is shown as several short boxes, cut at sentence ends (decision 169); saved as one line.
    val firstText = startText ?: ConversationText.romanLine(segment)
    val start = remember(segment.id, firstText) { LineCorrection.pieces(firstText) }
    val pieces = rememberSaveable(segment.id, firstText, saver = listSaver<SnapshotStateList<String>, String>(save = { it.toList() }, restore = { it.toMutableStateList() })) {
        (draft?.pieces ?: start).toMutableStateList()
    }
    LaunchedEffect(segment.id, firstText) {
        snapshotFlow { pieces.toList() to speaker.value }.collect { (now, who) ->
            onDraft(now.takeUnless { it == start && who == shownSpeaker }, who)
        }
    }
    return remember(segment, pieces, start, speaker) {
        LineEdit(segment, pieces, start, LineCorrection.pieceTimes(start, segment.startMs, segment.endMs), speaker)
    }
}

/**
 * The fields to correct one line: who said it, ▶ for just that line (it stops at the line's end), and its text in
 * Roman letters. You never pick words: Trace compares the old and new line itself (decision 162).
 */
@Composable
internal fun LineFields(edit: LineEdit, speakers: List<Int>, names: Map<Int, String>, player: Playback, hindi: Boolean) {
    val segment = edit.segment
    val whole = segment.startMs..segment.endMs
    // A ▶ that is playing shows ⏸. Paused (also by leaving the app or the lock screen), the same ▶
    // continues where it stopped; it starts the line over once it has played to the end (decision 230).
    fun playingNow(range: LongRange) = player.isPlayingRange(range.first, range.last)
    fun play(range: LongRange) {
        if (playingNow(range)) player.pause() else player.playRange(range.first, range.last)
    }
    // "Who said this?" (decision 174): the voices of this conversation, and one more.
    Text("Who said this?", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        (speakers + listOf(edit.speaker)).distinct().sorted().forEach { choice ->
            val chosen = choice == edit.speaker
            TextButton(onClick = { edit.speaker = choice }) {
                Text(
                    (if (chosen) "✓ " else "") + ConversationText.speakerName(choice, names),
                    fontWeight = if (chosen) FontWeight.Bold else FontWeight.Normal,
                    color = speakerNameColour(choice),
                )
            }
        }
        val next = (speakers.maxOrNull() ?: 0) + 1
        if (edit.speaker != next) TextButton(onClick = { edit.speaker = next }) { Text("+ New speaker") }
    }
    if (!player.failed) {
        val on = playingNow(whole)
        TextButton(onClick = { play(whole) }) {
            Icon(painterResource(if (on) R.drawable.ic_pause else R.drawable.ic_play), contentDescription = null)
            Text(if (on) "Pause" else "Play this line", Modifier.padding(start = 4.dp))
        }
    }
    edit.pieces.forEachIndexed { index, piece ->
        if (edit.pieces.size > 1 && !player.failed) {
            val range = edit.times.getOrElse(index) { whole } // a draft may have more boxes
            val on = playingNow(range)
            TextButton(onClick = { play(range) }) {
                Icon(painterResource(if (on) R.drawable.ic_pause else R.drawable.ic_play), contentDescription = null)
                Text("Part ${index + 1} of ${edit.pieces.size} (about ${ConversationText.clock(range.first)})", Modifier.padding(start = 4.dp))
            }
        }
        OutlinedTextField(
            value = piece,
            onValueChange = { edit.pieces[index] = it },
            modifier = Modifier.fillMaxWidth(),
            // Hindi in English letters: the keyboard would change it into English words (decision 913).
            keyboardOptions = if (hindi) KeyboardOptions(autoCorrectEnabled = false) else KeyboardOptions.Default,
        )
    }
    Text(
        "Write what was said, in Roman letters. English words in English; [unclear] where you can't tell. " +
            "Someone else said part of it? Put their name and :- before their words (preeti bhabhi:- haa…) " +
            "and Trace splits the line." +
            if (edit.pieces.size > 1) " A part's ▶ is a guess at where it is: it plays a little extra on each side." else "",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 6.dp),
    )
}

/** The "Correct" box for one line, from holding it in the transcript. */
@Composable
internal fun CorrectDialog(
    segment: ConversationSegment,
    speakers: List<Int>,
    names: Map<Int, String>,
    player: Playback,
    hindi: Boolean,
    startText: String? = null,
    draft: Drafts.Correction? = null,
    onDraft: (pieces: List<String>?, speaker: Int) -> Unit = { _, _ -> },
    onDismiss: () -> Unit,
    onSave: (String, Int) -> Unit,
) {
    val edit = rememberLineEdit(segment, startText, draft, onDraft)
    AlertDialog(
        onDismissRequest = onDismiss,
        // Shrinks above the keyboard: with a long line Save was under it (decision 993).
        properties = DialogProperties(decorFitsSystemWindows = false),
        modifier = Modifier.imePadding(),
        title = { Text("Correct ${ConversationText.speakerName(ConversationText.speakerOf(segment), names)} · ${ConversationText.clock(segment.startMs)}") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { LineFields(edit, speakers, names, player, hindi) } },
        confirmButton = { TextButton(onClick = { onSave(edit.text, edit.speaker) }, enabled = edit.text.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * Correcting line by line (decision 911): one line fills the page and plays by itself. "This line is right", or
 * "Save & next" once you changed something, goes to the next line not checked yet. "Skip" leaves a line for later.
 * Leave whenever you like: every line is saved as you go, and what's half typed stays as a draft.
 *
 * [current] null = the end was reached. [saving]: the line is being stored, so its buttons wait.
 */
@Composable
internal fun CorrectingPage(
    segments: List<ConversationSegment>,
    checked: Set<Long>,
    current: ConversationSegment?,
    names: Map<Int, String>,
    speakers: List<Int>,
    player: Playback,
    hindi: Boolean,
    saving: Boolean,
    learned: String?,
    draftOf: (ConversationSegment) -> Drafts.Correction?,
    onDraft: (ConversationSegment, pieces: List<String>?, speaker: Int) -> Unit,
    onSave: (ConversationSegment, String, Int) -> Unit,
    onGo: (ConversationSegment?) -> Unit,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)
    val done = segments.count { it.id in checked }
    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    navigationIcon = { BackButton(onClose) },
                    title = {
                        Column {
                            Text(CorrectingText.progress(Checked.stretchBefore(segments, checked, current)), style = MaterialTheme.typography.titleMedium)
                            Text("$done of ${segments.size} lines", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                )
                LinearProgressIndicator(progress = { if (segments.isEmpty()) 0f else done.toFloat() / segments.size }, modifier = Modifier.fillMaxWidth())
            }
        },
    ) { padding ->
        // consumed by hand: the buttons must sit right above the keyboard, not under it
        Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()).navigationBarsPadding().imePadding()) {
            if (current == null) {
                AtTheEnd(left = segments.size - done, onRest = { onGo(Checked.start(segments, checked)) }, onClose = onClose)
                return@Column
            }
            // The line plays once when you come to it, not again after a rotation or the lock screen.
            var played by rememberSaveable { mutableStateOf<Long?>(null) }
            LaunchedEffect(current.id) {
                if (played == current.id) return@LaunchedEffect
                played = current.id
                if (!player.failed) player.playRange(current.startMs, current.endMs)
            }
            val edit = rememberLineEdit(current, startText = null, draft = draftOf(current)) { pieces, who -> onDraft(current, pieces, who) }
            val before = Checked.previous(segments, current)
            val scroll = rememberScrollState()
            LaunchedEffect(current.id) { scroll.scrollTo(0) }
            Column(Modifier.weight(1f).verticalScroll(scroll).padding(horizontal = 16.dp, vertical = 12.dp)) {
                if (before != null) NearbyLine(before, names, player)
                Text(
                    "${ConversationText.speakerName(ConversationText.speakerOf(current), names)} · ${ConversationText.clock(current.startMs)}",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                )
                LineFields(edit, speakers, names, player, hindi)
            }
            if (learned != null) {
                Text(
                    learned,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Only one half-typed line is kept, so what you typed is saved or thrown away before you go elsewhere.
                TextButton(onClick = { onGo(before) }, enabled = before != null && !saving && !edit.touched) { Text("Previous") }
                if (edit.touched) TextButton(onClick = edit::reset, enabled = !saving) { Text("Discard") }
                else TextButton(onClick = { onGo(Checked.next(segments, checked, current)) }, enabled = !saving) { Text("Skip") }
                Button(
                    onClick = { onSave(current, edit.text, edit.speaker) },
                    enabled = !saving && edit.text.isNotBlank(),
                    modifier = Modifier.weight(1f),
                ) { Text(if (edit.touched) "Save & next" else "This line is right", maxLines = 1) }
            }
        }
    }
}

/** The line before the one you're on, small: what was said just before often tells you the word. A tap plays it. */
@Composable
private fun NearbyLine(line: ConversationSegment, names: Map<Int, String>, player: Playback) {
    Text(
        "${ConversationText.speakerName(ConversationText.speakerOf(line), names)}: ${ConversationText.romanLine(line)}",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth()
            .clickable(enabled = !player.failed, onClickLabel = "Play the line before") { player.playRange(line.startMs, line.endMs) }
            .padding(vertical = 8.dp),
    )
}

@Composable
private fun AtTheEnd(left: Int, onRest: () -> Unit, onClose: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(CorrectingText.end(left), style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onClose) { Text("Back to the transcript") }
            if (left > 0) TextButton(onClick = onRest) { Text("Go to the first of them") }
        }
    }
}

/** The words of the correcting page. Pure Kotlin: CheckedTest. */
internal object CorrectingText {

    /** "Checked to 4:10", or "Checked 3:00 to 4:10" when you began in the middle. */
    fun progress(stretch: LongRange?): String = when {
        stretch == null -> "Correct line by line"
        stretch.first == 0L -> "Checked to ${ConversationText.clock(stretch.last)}"
        else -> "Checked ${ConversationText.clock(stretch.first)} to ${ConversationText.clock(stretch.last)}"
    }

    /** The button on the conversation's page; [next] is the line it opens at, null when all are checked. */
    fun button(stretch: LongRange?, anyChecked: Boolean, next: ConversationSegment?): String = when {
        next == null -> "Every line is checked"
        stretch != null -> "Go on correcting · ${progress(stretch).replaceFirstChar { it.lowercase() }}"
        anyChecked -> "Go on correcting at ${ConversationText.clock(next.startMs)}"
        else -> "Correct line by line"
    }

    fun end(left: Int): String = when (left) {
        0 -> "Every line is checked."
        1 -> "That was the last line. 1 line isn't checked yet."
        else -> "That was the last line. $left lines aren't checked yet."
    }

    fun learned(pairs: List<Pair<String, String>>): String? =
        if (pairs.isEmpty()) null else "Learned: " + pairs.joinToString(", ") { (from, to) -> "$from → $to" }
}
