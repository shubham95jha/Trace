package app.trace.android.reminders

import app.trace.android.errors.attempt
import app.trace.android.errors.ErrorLog
import app.trace.android.data.Task
import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.pm.PackageManager
import android.text.format.DateFormat
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.AssistChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trace.android.R
import app.trace.android.TraceApplication
import app.trace.android.data.Note
import app.trace.android.data.NoteType
import app.trace.android.tasks.TaskRules
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * "Remind me" on screen (decision 313): the ⋮ button with "Remind me" for the note screen, the dialog with
 * the choices, the "⏰ Tomorrow 9:00 am" chip, and the "Task found" banner (decision 314). The note and
 * conversation screens only place these; everything else is here.
 */

private fun reminders(context: Context) = (context.applicationContext as TraceApplication).reminders

private fun toMillis(time: LocalDateTime) = time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

private fun toLocal(millis: Long) = LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneId.systemDefault())

/** The note screen's ⋮ button: "Remind me", and "Pin to top" / "Unpin" (decision 335). */
@Composable
fun ReminderMenuButton(note: Note, extraItems: @Composable (closeMenu: () -> Unit) -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    Box {
        IconButton(onClick = { menu = true }) {
            Icon(painterResource(R.drawable.ic_more_vert), contentDescription = "More options")
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text("Remind me") }, onClick = { menu = false; choosing = true })
            // Pinned notes sit on top of the home list (decision 335). Saved in the app's scope
            // (NoteRepository), so it holds even if the note is closed right after.
            val pinned = note.pinnedAt != null
            DropdownMenuItem(
                text = { Text(if (pinned) "Unpin" else "Pin to top") },
                onClick = {
                    menu = false
                    scope.launch { (context.applicationContext as TraceApplication).notes.setPinned(listOf(note.id), !pinned) }
                },
            )
            extraItems { menu = false }
        }
    }
    ReminderDialogHost(note, open = choosing, onClose = { choosing = false })
}

/**
 * The "Remind me" dialog, shown while [open]. Call it always (not only while open): it also holds the
 * request for notification permission, whose answer comes back after the dialog has closed.
 * [note] null (still loading) = nothing to set.
 */
@Composable
fun ReminderDialogHost(note: Note?, open: Boolean, onClose: () -> Unit) {
    val context = LocalContext.current
    ReminderChoicesDialog(open = open && note != null, title = "Remind me", onClose = onClose) { due ->
        if (note != null) reminders(context).set(note, toMillis(due))
    }
}

/**
 * The choices themselves (in 3 h, 7 pm, 9 am, pick a time), for any use: a note's own reminder above, or a
 * suggested reminder from a conversation ([SuggestedReminders]). [onPicked] gets the time; afterwards
 * Android's notification permission is asked for if Trace doesn't have it yet. [onRemove]: adds "Remove reminder", for
 * one that is set.
 */
@Composable
fun ReminderChoicesDialog(
    open: Boolean,
    title: String,
    onClose: () -> Unit,
    onRemove: (() -> Unit)? = null,
    onPicked: (LocalDateTime) -> Unit,
) {
    val context = LocalContext.current
    // Android's "Allow Trace to send you notifications?" (asked by the first reminder if it wasn't yet).
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) {
            Toast.makeText(
                context,
                "Notifications are off for Trace, so the reminder can't show. Turn them on in Android's settings for Trace.",
                Toast.LENGTH_LONG,
            ).show()
        }
    }
    fun set(due: LocalDateTime) {
        onPicked(due)
        val allowed = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!allowed) askPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    if (!open) return
    val now = LocalDateTime.now()
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) { // with the phone sideways not all of them fit
                ReminderChoice.entries.forEach { choice ->
                    val due = ReminderTimes.at(choice, now)
                    ChoiceRow(ReminderTimes.title(choice, now), ReminderTimes.label(due, now)) { onClose(); set(due) }
                }
                ChoiceRow("Pick a time", "Any day and time") {
                    onClose()
                    pickTime(context, onPicked = ::set)
                }
            }
        },
        confirmButton = { onRemove?.let { remove -> TextButton(onClick = { onClose(); remove() }) { Text("Remove reminder") } } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

/** One choice: what you tap, and under it when that is ("Today 7:00 pm"), so "this evening" at 10 pm says "Tomorrow". */
@Composable
private fun ChoiceRow(label: String, detail: String, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Android's own date dialog, then its clock dialog (as the watcher's evening time uses). A past time is refused. */
private fun pickTime(context: Context, onPicked: (LocalDateTime) -> Unit) {
    val now = LocalDateTime.now()
    val today = now.toLocalDate()
    DatePickerDialog(context, { _, year, month, day ->
        val date = LocalDate.of(year, month + 1, day) // Android counts months from 0
        // Suggested: an hour from now today, otherwise 9 am.
        val suggest = if (date == today) now.toLocalTime().plusHours(1) else ReminderTimes.MORNING
        TimePickerDialog(context, { _, hour, minute ->
            val due = ReminderTimes.picked(date, LocalTime.of(hour, minute), LocalDateTime.now())
            if (due == null) Toast.makeText(context, "That time has already passed", Toast.LENGTH_SHORT).show()
            else onPicked(due)
        }, suggest.hour, suggest.minute, DateFormat.is24HourFormat(context)).show()
    }, today.year, today.monthValue - 1, today.dayOfMonth).apply {
        datePicker.minDate = System.currentTimeMillis() - 1_000 // no days in the past
    }.show()
}

/**
 * "⏰ Tomorrow 9:00 am" while note [noteId] has a reminder; tapping it offers another time or removing it (decision 904).
 * Nothing otherwise.
 */
@Composable
fun ReminderChip(noteId: Long, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val state by remember { reminders(context).state }.collectAsStateWithLifecycle()
    val reminder = state.reminders[noteId] ?: return
    val label = ReminderTimes.label(toLocal(reminder.at), LocalDateTime.now())
    var changing by rememberSaveable(noteId) { mutableStateOf(false) }
    ReminderChoicesDialog(
        open = changing,
        title = "Reminder: $label",
        onClose = { changing = false },
        onRemove = {
            reminders(context).cancel(noteId)
            Toast.makeText(context, "Reminder removed", Toast.LENGTH_SHORT).show()
        },
    ) { due -> reminders(context).move(noteId, toMillis(due)) }
    AssistChip(
        onClick = { changing = true },
        label = { Text("⏰ $label") },
        // TalkBack: "double-tap to change or remove the reminder".
        modifier = modifier.semantics { onClick(label = "Change or remove the reminder", action = null) },
    )
}

/**
 * The mockup's "Task found: check Pixel 9 RAM. Add reminder?" (decision 314), under a note's title: shown when
 * a line of the note reads like a task (the message watcher's own offline rules, [TaskFinder]), the note has no
 * reminder yet, and you haven't closed the banner for this note. Text and voice notes only.
 * "Make task" (decision 723) makes a task linked to that line; once one is linked, the banner goes.
 * Call it always: its dialog lives here.
 */
@Composable
fun TaskFoundBanner(note: Note, text: String, modifier: Modifier = Modifier, hidden: Boolean = false) {
    val context = LocalContext.current
    val state by remember { reminders(context).state }.collectAsStateWithLifecycle()
    var choosing by rememberSaveable(note.id) { mutableStateOf(false) }
    ReminderDialogHost(note, open = choosing, onClose = { choosing = false })
    if (hidden) return
    if (note.type != NoteType.TEXT && note.type != NoteType.VOICE) return
    if (note.id in state.reminders || note.id in state.dismissedTasks) return
    val line = remember(text) { TaskFinder.findLine(text) } ?: return
    val task = remember(text) { TaskFinder.find(text) } ?: return
    // A task already made from this line (here or with ⋮ → Make tasks): the banner has done its job.
    val app = context.applicationContext as TraceApplication
    val linked by remember(note.id) { app.tasks.observeForNote(note.id) }.collectAsStateWithLifecycle(initialValue = emptyList())
    val title = TaskRules.titleFromLine(line)
    if (linked.any { it.lineText != null && TaskRules.titleFromLine(it.lineText) == title }) return
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 2.dp)) {
            Text("Task found: $task", style = MaterialTheme.typography.bodyMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { reminders(context).dismissTask(note.id) }) { Text("No thanks") }
                // Decision 723: a task linked to this line, with the note's task-list day if it has one.
                TextButton(onClick = {
                    app.appScope.launch {
                        var made: Task? = null
                        attempt(ErrorLog.Feature.SAVE_TASK) { made = app.tasks.makeFromLine(note.id, text, note.createdAt, line) }
                        withContext(Dispatchers.Main) {
                            Toast.makeText(context, if (made != null) "Made a task. It's in Tasks." else "Couldn't make a task from that line", Toast.LENGTH_SHORT).show()
                        }
                    }
                }) { Text("Make task") }
                TextButton(onClick = { choosing = true }) { Text("Remind me") }
            }
        }
    }
}
