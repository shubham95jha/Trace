package app.trace.android.conversation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trace.android.TraceApplication
import app.trace.android.voice.formatDuration

/*
 * The only Conversation-mode pieces that appear on the notes screen: a ⋮ menu
 * item and a one-line status bar. Kept here so ui/NotesScreen.kt changes by a
 * few lines only.
 */

/** "Conversation mode" in the notes screen's ⋮ menu. */
@Composable
fun ConversationMenuItem(closeMenu: () -> Unit) {
    val context = LocalContext.current
    DropdownMenuItem(
        text = { Text("Conversation mode") },
        onClick = {
            closeMenu()
            openConversationMode(context)
        },
    )
}

/**
 * Above the note input: "Recording conversation 12:34" while recording, or
 * what the transcription is doing. Tap to open Conversation mode. Nothing
 * when there's nothing to say.
 */
@Composable
fun ConversationStatusLine() {
    val context = LocalContext.current
    val conversations = (context.applicationContext as TraceApplication).conversations
    val recording by conversations.recording.collectAsStateWithLifecycle()
    val work by conversations.work.collectAsStateWithLifecycle()
    val pending by remember { conversations.observePending() }.collectAsStateWithLifecycle(initialValue = 0)

    val text = when {
        recording is ConversationRecording.Active ->
            "● Recording conversation ${formatDuration((recording as ConversationRecording.Active).elapsedMs)} · tap to stop"
        work.phase == ConversationWork.Phase.IMPORTING -> "Importing audio…"
        work.phase == ConversationWork.Phase.TRANSCRIBING ->
            "Transcribing conversation… ${work.progress?.let { "${(it * 100).toInt()}%" } ?: ""}"
        work.phase == ConversationWork.Phase.LOADING_MODELS -> "Loading the speech models…"
        work.phase == ConversationWork.Phase.SUMMARIZING ->
            "Writing an English summary… ${work.progress?.let { "${(it * 100).toInt()}%" } ?: ""}"
        pending > 0 && work.phase == ConversationWork.Phase.MODELS_MISSING -> "${conversationsWord(pending)} waiting for the speech models"
        else -> null
    } ?: return

    Surface(color = MaterialTheme.colorScheme.tertiaryContainer) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable { openConversationMode(context) }.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
