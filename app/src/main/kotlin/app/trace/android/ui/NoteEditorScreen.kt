package app.trace.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import app.trace.android.R
import app.trace.android.data.Note
import app.trace.android.data.NoteType
import app.trace.android.screenshots.ScreenshotImage
import app.trace.android.voice.VoicePlayer
import java.io.File

/**
 * One note, full screen, editable in place.
 *
 * - ← or the back gesture: save and return to the list.
 * - Share icon: send the text to another app through Android's share sheet.
 * - Ask: questions about this note only, answered by Gemma (decision 236). Saves first.
 * - Bin icon: delete; the list then shows "Note deleted · Undo".
 * - Emptying the text and going back also deletes (with the same Undo).
 *
 * The keyboard doesn't open by itself: tapping a note is often just to read
 * it. Tap the text to start typing.
 */
@Composable
fun NoteEditorScreen(note: Note, onClose: (String) -> Unit, onDelete: () -> Unit, onAsk: ((String) -> Unit)? = null) {
    // The text being edited. Survives rotation; keyed on note.id so a
    // different note never inherits another one's draft. Also keyed on
    // transcriptPending: when a voice note's transcript arrives while it's
    // open, the draft starts over from the transcript. (Otherwise the empty
    // draft from before would be saved over it on back, deleting the note.)
    var draft by rememberSaveable(note.id, note.transcriptPending) { mutableStateOf(note.text) }

    // While this screen is shown, the system back gesture saves and closes
    // (instead of leaving the app).
    BackHandler { onClose(draft) }

    Scaffold(
        topBar = {
            val context = LocalContext.current
            EditorTopBar(
                onBack = { onClose(draft) },
                onDelete = onDelete,
                // What's on screen now, unsaved edits included (DECISIONS.md #116), after a short context (#212).
                onShare = {
                    val text = ShareText.note(
                        text = draft,
                        type = note.type,
                        createdAt = formatDateTime(note.createdAt),
                        editedAt = note.editedAt?.let(::formatDateTime),
                        sourceApp = note.sourceApp,
                    )
                    shareText(context, text, "Note")
                }.takeIf { draft.isNotBlank() },
                // Hidden while there's nothing to ask about (empty, or the transcript is still coming).
                onAsk = onAsk?.let { ask -> { ask(draft) } }?.takeIf { draft.isNotBlank() && !note.transcriptPending },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                // The gesture-bar space is already in innerPadding; tell imePadding
                // so it doesn't count it twice when the keyboard opens.
                .consumeWindowInsets(innerPadding)
                .imePadding() // shrink above the keyboard, so the cursor stays visible
                .padding(horizontal = 16.dp),
        ) {
            Text(
                text = describeDates(note),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 12.dp),
            )
            // Voice notes: the recording, playable, above its transcript.
            note.audioFile?.let { name ->
                val voiceDir = File(LocalContext.current.filesDir, "voice")
                VoicePlayer(File(voiceDir, name), note.audioDurationMs ?: 0, Modifier.padding(bottom = 12.dp))
            }
            // Screenshot notes: the image (tap to zoom) above the text read from it.
            note.imageFile?.let { ScreenshotImage(it, Modifier.padding(bottom = 12.dp)) }
            if (note.type == NoteType.SCREENSHOT && draft.isEmpty()) {
                Text(
                    "No text was found in this image. Tap below to add your own.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (note.transcriptPending) {
                Text(
                    "The transcript appears here when it's ready.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // BasicTextField: a text field with no box or underline, so the
            // note reads like a page. It scrolls by itself when the text is long.
            BasicTextField(
                value = draft,
                onValueChange = { draft = it },
                // weight(1f): fill all the height left, so tapping anywhere below
                // the text still puts the cursor in the note.
                modifier = Modifier.fillMaxWidth().weight(1f),
                // copy() on a style = same style with one value changed.
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                // While the transcript is pending there's nothing to edit yet, and
                // typing would race with the transcript arriving.
                readOnly = note.transcriptPending,
            )
        }
    }
}

private fun describeDates(note: Note): String {
    val created = "Created ${formatDateTime(note.createdAt)}"
    return if (note.editedAt != null) "$created · Edited ${formatDateTime(note.editedAt)}" else created
}

@Composable
private fun EditorTopBar(onBack: () -> Unit, onDelete: () -> Unit, onShare: (() -> Unit)?, onAsk: (() -> Unit)?) {
    Surface {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = 4.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // contentDescription is what TalkBack (the screen reader) says.
            IconButton(onClick = onBack) {
                Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Save and go back")
            }
            Spacer(modifier = Modifier.weight(1f))
            // Ask Gemma about this note only (decision 236). A word, not an icon: clearer than any symbol.
            if (onAsk != null) {
                TextButton(onClick = onAsk) { Text("Ask") }
            }
            // Share the text with another app (Claude, ChatGPT, mail…). Hidden while there's no text.
            if (onShare != null) {
                IconButton(onClick = onShare) {
                    Icon(painterResource(R.drawable.ic_share), contentDescription = "Share note")
                }
            }
            IconButton(onClick = onDelete) {
                Icon(painterResource(R.drawable.ic_delete), contentDescription = "Delete note")
            }
        }
    }
}
