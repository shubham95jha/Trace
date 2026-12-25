package app.trace.android.reminders

import app.trace.android.errors.attempt
import app.trace.android.errors.ErrorLog
import app.trace.android.data.Task
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trace.android.TraceApplication
import app.trace.android.data.Note
import app.trace.android.ui.detail.DetailText
import app.trace.android.ui.formatShortDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Suggested reminders" under a conversation's summary (big idea #5, decisions 380-384): the tasks Gemma
 * found in the summary, each with "No thanks" (remembered) and "Remind me" (the usual choices). Nothing
 * is ever set on its own.
 *
 * "Make task" (decision 724) puts it on the Tasks screen instead, linked to the conversation.
 *
 * "Remind me" saves the task as a small text note ("Pay for Diwali", the conversation's name and date, and
 * #todo) and sets the reminder on that note (decision 383). So the notification names the task, not just
 * the conversation; one conversation can have several; and the task is searchable like any note.
 *
 * Conversations summarised before this existed have no list yet: a "Look for things to do" button runs
 * the search on demand (decision 382). Call it always for a conversation; it shows nothing when there is
 * no summary or nothing to suggest.
 */
@Composable
fun SuggestedReminders(conversation: Note, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val app = context.applicationContext as TraceApplication
    val all by remember { app.suggestedTodos.state }.collectAsStateWithLifecycle()
    val entry = all[conversation.id]?.takeIf { it.noteCreatedAt == conversation.createdAt }
    var choosing by rememberSaveable(conversation.id) { mutableStateOf<String?>(null) }
    var looking by remember(conversation.id) { mutableStateOf(false) }

    // Read once here: the dialog clears `choosing` as it closes, before the chosen time arrives.
    val chosenTask = choosing
    ReminderChoicesDialog(
        open = chosenTask != null,
        title = "Remind me: ${chosenTask.orEmpty()}",
        onClose = { choosing = null },
    ) { due ->
        val task = chosenTask ?: return@ReminderChoicesDialog
        // The app's scope: the note and reminder are made even if the screen closes right after.
        app.appScope.launch {
            val note = app.notes.addText(todoNoteText(task, conversation)) ?: return@launch
            app.reminders.set(note, due.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
            app.suggestedTodos.added(conversation.id, task)
            withContext(Dispatchers.Main) {
                Toast.makeText(context, "Reminder set: ${ReminderTimes.label(due, LocalDateTime.now())}. Saved as a #todo note.", Toast.LENGTH_LONG).show()
            }
        }
    }

    val summary = conversation.summary
    if (summary.isNullOrBlank()) return
    if (entry == null) {
        // Summarised before this feature: only on demand (Gemma takes ~30 s to load and ~3 GB).
        if (!app.conversations.summariesAvailable()) return
        Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (looking) "Looking for things to do… (the model takes about half a minute to load)" else "Suggested reminders",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            if (!looking) {
                TextButton(onClick = {
                    looking = true
                    app.appScope.launch {
                        try {
                            app.conversations.findTodosNow(conversation.id)
                        } finally {
                            withContext(Dispatchers.Main) {
                                looking = false
                                val found = app.suggestedTodos.state.value[conversation.id]?.open.orEmpty()
                                if (found.isEmpty()) Toast.makeText(context, "No clear things to do found in this summary", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }) { Text("Look for things to do") }
            }
        }
        return
    }
    val open = entry.open
    if (open.isEmpty()) return
    Column(modifier.fillMaxWidth()) {
        Text(
            "Suggested reminders",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 4.dp),
        )
        open.forEach { task ->
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
            ) {
                Column(Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 2.dp)) {
                    Text(task, style = MaterialTheme.typography.bodyMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { app.suggestedTodos.dismiss(conversation.id, task) }) { Text("No thanks") }
                        // Decision 724: a task (no note made), linked to this conversation so Tasks can open it.
                        TextButton(onClick = {
                            app.appScope.launch {
                                var made: Task? = null
                                attempt(ErrorLog.Feature.SAVE_TASK) { made = app.tasks.add(task, noteId = conversation.id, noteCreatedAt = conversation.createdAt) }
                                if (made != null) app.suggestedTodos.added(conversation.id, task)
                                withContext(Dispatchers.Main) {
                                    Toast.makeText(context, if (made != null) "Made a task. It's in Tasks." else "Couldn't make that task", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }) { Text("Make task") }
                        TextButton(onClick = { choosing = task }) { Text("Remind me") }
                    }
                }
            }
        }
        Text(
            "Found by Gemma in the summary; check before relying on them.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** "Pay for Diwali", a blank line, then where it came from and #todo, so all such tasks are one search away. */
internal fun todoNoteText(task: String, conversation: Note): String =
    "$task\n\nFrom the conversation “${DetailText.title(conversation)}” (${formatShortDate(conversation.createdAt, ZonedDateTime.now())}). #todo"
