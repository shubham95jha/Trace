@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.trace.android.morning

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.trace.android.R
import app.trace.android.TraceApplication
import app.trace.android.data.Note
import app.trace.android.checklist.Checklist
import app.trace.android.errors.ErrorLog
import app.trace.android.errors.attempt
import app.trace.android.tasks.TaskRules
import app.trace.android.tasks.TaskText
import app.trace.android.tasks.openTasks
import app.trace.android.timeline.openTimeline
import app.trace.android.ui.detail.OpenNoteRequest
import app.trace.android.ui.theme.ShapedLetter
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

/**
 * The morning card at the top of the home list (decisions 700–704): from 5 am until noon, or until its ✕. What goes
 * on it is decided by [Morning.build] (code, no Gemma). It sits inside the home screen, which only draws after the
 * app lock lets you in, so nothing shows before unlock.
 *
 * Tick a task or a list box right on the card; it stays struck through (tap again to undo) until the card goes.
 * Tap a task's words → Tasks; a reminder or list line → its note; "Yesterday" → Timeline; "Digest" → the digest note.
 * [notes]: every note, as the home list has them.
 */
@Composable
fun MorningCard(notes: List<Note>, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val app = context.applicationContext as TraceApplication
    val settings = remember { MorningSettings(context) }
    val revision by MorningCardState.revision.collectAsState()
    var now by remember { mutableStateOf(ZonedDateTime.now()) }
    // The clock: once a minute, so the card goes at noon and "rang" reminders move on while Trace stays open.
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000L - System.currentTimeMillis() % 60_000L)
            now = ZonedDateTime.now()
        }
    }
    var hiddenOn by remember(revision) { mutableStateOf(settings.hiddenOn) }
    val cardOn = remember(revision) { settings.cardOn }
    if (!Morning.visible(now, cardOn, hiddenOn)) return

    val tasks by remember { app.tasks.observeAll() }.collectAsState(initial = null)
    val reminderState by app.reminders.state.collectAsState()
    var justTicked by remember { mutableStateOf(setOf<Long>()) }
    // List boxes ticked on the card: (noteId, line) → shown struck through under the open ones, tap to undo.
    var tickedLines by remember { mutableStateOf(listOf<Pair<Long, String>>()) }
    val all = tasks ?: return
    val minute = now.withSecond(0).withNano(0)
    val content = remember(all, reminderState, notes, minute, justTicked) {
        Morning.build(Morning.Input(all, reminderState.reminders.values.toList(), reminderState.rung, notes, minute, justTicked))
    }
    if (content.isEmpty && tickedLines.isEmpty()) return

    val scope = app.appScope
    val c = MaterialTheme.colorScheme
    val today = now.toLocalDate()
    val zone = now.zone

    fun tickLine(noteId: Long, noteCreatedAt: Long?, line: String, done: Boolean) {
        scope.launch { attempt(ErrorLog.Feature.SAVE_TASK) { MorningCardState.setListLine(app, noteId, noteCreatedAt, line, done) } }
    }

    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(MaterialTheme.shapes.extraLarge)
            .background(c.surfaceContainerHigh)
            .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
    ) {
        // Header: a sunny badge with the date, "Good morning", ✕.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ShapedLetter(now.dayOfMonth.toString(), c.primaryContainer, c.onPrimaryContainer, size = 36.dp, polygon = MaterialShapes.Sunny)
            Column(Modifier.weight(1f)) {
                Text("Good morning", style = MaterialTheme.typography.titleMedium, color = c.onSurface)
                Text(now.format(DAY), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
            }
            IconButton(
                onClick = {
                    settings.hiddenOn = today.toString()
                    hiddenOn = today.toString()
                },
                shapes = IconButtonDefaults.shapes(),
            ) {
                Icon(painterResource(R.drawable.ic_close), contentDescription = "Hide until tomorrow", tint = c.onSurfaceVariant)
            }
        }

        if (content.nothingToday && tickedLines.isEmpty()) {
            Text("Nothing planned for today.", style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp, end = 12.dp))
        }

        // 1. Tasks: today and overdue.
        if (content.tasks.isNotEmpty()) {
            Label("Tasks")
            content.tasks.forEach { line ->
                val task = line.task
                CheckLine(
                    text = task.title,
                    meta = TaskText.meta(task, today, zone).replace(" · from a note", "").replace("from a note", "").takeIf { it.isNotBlank() },
                    metaIsWarning = line.overdue && !task.done,
                    checked = task.done,
                    onCheck = { done ->
                        justTicked = justTicked + task.id
                        scope.launch { attempt(ErrorLog.Feature.SAVE_TASK) { app.tasks.setDone(task, done) } }
                    },
                    onClick = { openTasks(context) },
                )
            }
            if (content.moreTasks > 0) MoreLine("and ${content.moreTasks} more in Tasks") { openTasks(context) }
        }

        // 2. Reminders today.
        if (content.reminders.isNotEmpty()) {
            Label("Reminders")
            content.reminders.forEach { r ->
                val time = Instant.ofEpochMilli(r.at).atZone(zone).format(CLOCK).lowercase(Locale.ENGLISH)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.medium)
                        .clickable {
                            if (r.noteId != null) OpenNoteRequest.pending.value = r.noteId else openTasks(context)
                        }
                        .heightIn(min = 40.dp)
                        .padding(end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(painterResource(R.drawable.ic_alarm), contentDescription = null, tint = if (r.rang) c.onSurfaceVariant else c.primary, modifier = Modifier.padding(start = 12.dp, end = 14.dp))
                    Text(time, style = MaterialTheme.typography.labelLarge, color = c.onSurfaceVariant, modifier = Modifier.width(64.dp))
                    Text(
                        r.title,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (r.rang) c.onSurfaceVariant else c.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        // 3. Open boxes of the newest dated list that aren't tasks yet.
        val list = content.list
        val struck = tickedLines.filter { (id, line) -> list == null || id != list.noteId || line !in list.lines }
        if (list != null || struck.isNotEmpty()) {
            Label(if (list != null) "From “${list.title.take(40)}”" else "From your list")
            list?.lines?.forEach { line ->
                CheckLine(
                    text = line, meta = null, metaIsWarning = false, checked = false,
                    onCheck = {
                        tickedLines = tickedLines + (list.noteId to line)
                        tickLine(list.noteId, list.noteCreatedAt, line, true)
                    },
                    onClick = { OpenNoteRequest.pending.value = list.noteId },
                )
            }
            struck.forEach { (id, line) ->
                CheckLine(
                    text = line, meta = null, metaIsWarning = false, checked = true,
                    onCheck = {
                        tickedLines = tickedLines - (id to line)
                        tickLine(id, null, line, false)
                    },
                    onClick = { OpenNoteRequest.pending.value = id },
                )
            }
            if (list != null && list.more > 0) MoreLine("and ${list.more} more in the note") { OpenNoteRequest.pending.value = list.noteId }
        }

        // 4. Yesterday, with its digest when the nightly digest wrote one (decision 704).
        content.yesterday?.let { y ->
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { openTimeline(context) }, modifier = Modifier.weight(1f, fill = false)) {
                    Text(Morning.yesterdayText(y) + " ›", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                y.digestNoteId?.let { id ->
                    TextButton(onClick = { OpenNoteRequest.pending.value = id }) { Text("Digest") }
                }
            }
        }
    }
}

@Composable
private fun Label(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 12.dp, top = 10.dp, bottom = 2.dp),
    )
}

@Composable
private fun CheckLine(text: String, meta: String?, metaIsWarning: Boolean, checked: Boolean, onCheck: (Boolean) -> Unit, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(onClick = onClick).padding(end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = onCheck)
        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = if (checked) c.onSurfaceVariant else c.onSurface,
                textDecoration = if (checked) TextDecoration.LineThrough else null,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (meta != null && !checked) {
                Text(meta, style = MaterialTheme.typography.bodySmall, color = if (metaIsWarning) c.error else c.onSurfaceVariant, maxLines = 1)
            }
        }
    }
}

@Composable
private fun MoreLine(text: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.padding(start = 4.dp)) { Text(text) }
}

private val DAY = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH)
private val CLOCK = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)

/** What the card shares with its settings, and ticking a list box from the card. */
object MorningCardState {
    /** Bumped when the settings change, so the card on screen follows at once. */
    val revision = MutableStateFlow(0)

    fun changed() {
        revision.value++
    }

    /**
     * Ticks (or unticks) the box of [line] in note [noteId], as a tap in the note would: the tick gets its time in the
     * timeline (decision 604), a task linked to the line follows (decision 663). [noteCreatedAt] guards against a
     * different note that got the same id after a restore.
     */
    suspend fun setListLine(app: TraceApplication, noteId: Long, noteCreatedAt: Long?, line: String, done: Boolean) {
        val (before, after) = app.tasks.lineLock.withLock {
            val note = app.database.noteDao().notesByIds(listOf(noteId)).firstOrNull()
                ?.takeIf { noteCreatedAt == null || it.createdAt == noteCreatedAt } ?: return
            val mark = TaskRules.boxToSet(note.text, line, done)?.mark ?: return
            val after = Checklist.toggle(note.text, mark)
            app.tickLog.boxTapped(noteId, note.text, after, mark, System.currentTimeMillis())
            app.notes.saveEdit(note, after)
            note.text to after
        }
        app.tasks.noteTextChanged(noteId, before, after)
    }
}
