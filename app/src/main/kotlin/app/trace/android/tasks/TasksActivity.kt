@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package app.trace.android.tasks

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.runtime.mutableIntStateOf
import android.app.DatePickerDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.trace.android.R
import app.trace.android.TraceApplication
import app.trace.android.data.Task
import app.trace.android.lock.setLockedContent
import app.trace.android.reminders.ReminderChoicesDialog
import app.trace.android.ui.AfterOpenNote
import app.trace.android.ui.OpenAt
import app.trace.android.ui.openNote
import app.trace.android.ui.components.SectionLabel
import app.trace.android.errors.ErrorLog
import app.trace.android.errors.attempt
import app.trace.android.ui.Drafts
import app.trace.android.ui.theme.GroupedRow
import app.trace.android.ui.theme.rowColour
import app.trace.android.ui.theme.TraceLargeTopBar
import app.trace.android.ui.clockTime
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Opens the Tasks screen (decision 666); [add] puts the cursor in "Add a task" (the "+" menu's Task). */
fun openTasks(context: Context, add: Boolean = false, show: Long? = null) {
    context.startActivity(
        Intent(context, TasksActivity::class.java).putExtra(EXTRA_ADD, add).putExtra(EXTRA_SHOW, show ?: -1L)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
    )
}

/** The task to scroll to and mark (decision 853). */
private const val EXTRA_SHOW = "app.trace.android.extra.SHOW_TASK"

internal const val EXTRA_ADD = "app.trace.android.extra.ADD_TASK"

/**
 * Tasks, apart from notes (decisions 660–667): Today (with overdue), Upcoming, No date, In your notes, Done.
 * Behind the app lock and FLAG_SECURE like every Trace screen (setLockedContent).
 */
class TasksActivity : ComponentActivity() {
    private var focusAdd by mutableStateOf(0)
    private var show by mutableStateOf<Long?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null && intent.getBooleanExtra(EXTRA_ADD, false)) focusAdd++
        show = shownTask(intent)
        setLockedContent { AfterOpenNote { TasksScreen(onBack = ::finish, focusAdd = focusAdd, show = show) } }
    }

    private fun shownTask(intent: Intent): Long? = intent.getLongExtra(EXTRA_SHOW, -1L).takeIf { it >= 0 }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent) // a rotation reads it again
        show = shownTask(intent)
        if (intent.getBooleanExtra(EXTRA_ADD, false)) focusAdd++
    }
}

/** Which day a new task is for. */
private enum class AddDay(val label: String) { TODAY("Today"), TOMORROW("Tomorrow"), NONE("No date") }

@Composable
fun TasksScreen(onBack: () -> Unit, focusAdd: Int, show: Long? = null) {
    val context = LocalContext.current
    val app = context.applicationContext as TraceApplication
    val tasks = app.tasks
    val scope = rememberCoroutineScope()
    val zone = remember { ZoneId.systemDefault() }
    // Read again each time the screen comes back: left open overnight, "Tomorrow" is today.
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumes++
        onPauseOrDispose { }
    }
    val today = remember(resumes) { LocalDate.now(zone) }
    val since = remember { System.currentTimeMillis() - DONE_DAYS * DAY_MS }
    val notesSince = remember { System.currentTimeMillis() - TaskRules.NOTE_LINES_DAYS * DAY_MS }
    val open by remember { tasks.observeOpen() }.collectAsState(initial = null)
    val loadedDone by remember { tasks.observeDoneSince(since) }.collectAsState(initial = null)
    val done = loadedDone.orEmpty()
    val loadedAll by remember { tasks.observeAll() }.collectAsState(initial = null)
    val all = loadedAll.orEmpty()
    val loadedNotes by remember { tasks.observeRecentTextNotes(notesSince) }.collectAsState(initial = null)
    val recentNotes = loadedNotes.orEmpty()
    val noteLines = remember(recentNotes, all) {
        TaskRules.openNoteLines(recentNotes.map { Triple(it.id, it.text, it.createdAt) }, all, zone)
    }
    val sections = remember(open, today) { TaskRules.sections(open.orEmpty(), today) }
    // Tasks whose note line was edited or deleted: "Line changed in note" under them (decision 726).
    val linkedNotes by remember { tasks.observeLinkedNotes() }.collectAsState(initial = emptyList())
    val changed = remember(all, linkedNotes) { TaskRules.changedLines(all, linkedNotes.associate { it.id to (it.text to it.createdAt) }) }
    // On top, at the task's line: back returns here (decisions 851, 854).
    val openItsNote = { task: Task -> task.noteId?.let { openNote(context, it, lineAt(task.lineText)) } ?: Unit }
    val snackbar = remember { SnackbarHostState() }
    // The id, kept through turning the phone and the app lock, with what you typed in the dialog.
    var editingId by rememberSaveable { mutableStateOf<Long?>(null) }
    val editing = all.firstOrNull { it.id == editingId }
    var showDone by rememberSaveable { mutableStateOf(false) }

    // Opened from a search result or the timeline: scroll to that task, once (decision 853).
    val listState = rememberLazyListState()
    var landed by rememberSaveable(show) { mutableStateOf(show == null) }
    val rows by rememberUpdatedState(TaskRows(listOf(sections.today, sections.upcoming, sections.noDate).map { l -> l.map { it.id } }, noteLines.size, done.map { it.id }))
    LaunchedEffect(show) {
        if (landed || show == null) return@LaunchedEffect
        // The lists arrive one after another; a task deleted meanwhile never does.
        val task = withTimeoutOrNull(LOAD_MS) { snapshotFlow { if (open == null || loadedDone == null || loadedNotes == null) null else loadedAll?.firstOrNull { it.id == show } }.filterNotNull().first() }
        landed = true
        when {
            task == null -> snackbar.showSnackbar("That task isn't there any more")
            // Done too long ago for this screen: its own box shows it.
            task.done && (task.doneAt ?: 0) < since -> editingId = task.id
            else -> {
                if (task.done) {
                    showDone = true
                    delay(SETTLE_MS) // the notes' lines above the done tasks
                }
                rows.indexOf(show, showDone)?.let { listState.scrollToItem((it - 1).coerceAtLeast(0)) } // with the row above it
            }
        }
    }

    /** Every change to an existing task: a failed save says so instead of closing Trace (decision 822). */
    fun change(block: suspend () -> Unit) {
        scope.launch { if (!attempt(ErrorLog.Feature.SAVE_TASK, block = block)) snackbar.showSnackbar("Couldn't save the change") }
    }

    fun delete(task: Task) {
        scope.launch {
            if (!attempt(ErrorLog.Feature.SAVE_TASK) { tasks.delete(task) }) {
                snackbar.showSnackbar("Couldn't delete the task")
                return@launch
            }
            val result = snackbar.showSnackbar("Task deleted", actionLabel = "Undo", withDismissAction = true)
            if (result == SnackbarResult.ActionPerformed) change { tasks.restore(task) }
        }
    }

    val topBarScroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(topBarScroll.nestedScrollConnection),
        topBar = { TraceLargeTopBar("Tasks", onBack = onBack, scrollBehavior = topBarScroll) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        // Drawn once its rows are there: an empty list first would lose your place after turning (decision 992).
        if (open == null || loadedDone == null || loadedAll == null || loadedNotes == null) return@Scaffold
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = 24.dp),
        ) {
            item(key = "add") { AddTask(focusAdd) { title, day, putBack ->
                scope.launch {
                    val saved = attempt(ErrorLog.Feature.SAVE_TASK, onFailed = putBack) { tasks.add(title, day) }
                    if (!saved) snackbar.showSnackbar("Couldn't save the task. It's back in the box.")
                }
            }  }
            val onTick = { task: Task, value: Boolean -> change { tasks.setDone(task, value) } }
            section("Today", sections.today, today, zone, changed, show, openItsNote, onTick) { editingId = it.id }
            section("Upcoming", sections.upcoming, today, zone, changed, show, openItsNote, onTick) { editingId = it.id }
            section("No date", sections.noDate, today, zone, changed, show, openItsNote, onTick) { editingId = it.id }
            if (noteLines.isNotEmpty()) {
                item(key = "notes-label") {
                    SectionLabel("In your notes", Modifier.padding(start = 12.dp, top = 20.dp, bottom = 8.dp), hint = "open boxes from the last 2 weeks")
                }
                itemsIndexed(noteLines, key = { _, l -> "line:${l.noteId}:${l.line}" }) { i, line ->
                    GroupedRow(i, noteLines.size, onClick = { openNote(context, line.noteId, lineAt(line.line)) }) {
                        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                            Text(line.line, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(line.noteTitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                        TextButton(onClick = {
                            scope.launch {
                                val note = recentNotes.firstOrNull { it.id == line.noteId } ?: return@launch
                                tasks.makeFromLine(note.id, note.text, note.createdAt, line.line)
                            }
                        }) { Text("Make task") }
                    }
                }
            }
            if (done.isNotEmpty()) {
                item(key = "done-label") {
                    Row(
                        Modifier.fillMaxWidth().clickable { showDone = !showDone }.padding(start = 12.dp, top = 20.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SectionLabel("Done (${done.size})", Modifier.weight(1f))
                        Text(if (showDone) "Hide" else "Show", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    }
                }
                if (showDone) {
                    itemsIndexed(done, key = { _, t -> "done:${t.id}" }) { i, task ->
                        TaskRow(task, i, done.size, today, zone, task.id in changed, task.id == show, openItsNote, onTick = { onTick(task, it) }, onOpen = { editingId = task.id })
                    }
                }
            }
            item(key = "end") {
                Spacer(Modifier.windowInsetsPadding(WindowInsets.navigationBars))
                if (open?.isEmpty() == true && done.isEmpty() && noteLines.isEmpty()) {
                    Text(
                        "No tasks yet. Add one above, or open a note and use ⋮ → Make tasks.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        }
    }
    editing?.let { task ->
        TaskDialog(
            task,
            onClose = { editingId = null },
            onSave = { change { tasks.update(it) }; editingId = null },
            onDelete = { editingId = null; delete(task) },
            onOpenNote = { editingId = null; openItsNote(it) },
        )
    }
}

/** Opens a note at the checklist line a task came from. */
private fun lineAt(line: String?): OpenAt? = line?.let { OpenAt(passages = listOf(TaskRules.titleFromLine(it))) }

/** The Tasks list's rows as numbers, to find one that isn't on screen. Pure: TaskRowsTest. */
internal data class TaskRows(val groups: List<List<Long>>, val noteLines: Int, val done: List<Long>) {
    /** The list position of task [id], or null when it isn't in the list. Each group with rows has a label above it. */
    fun indexOf(id: Long, doneShown: Boolean): Int? {
        var at = 1 // the "add a task" box
        for (group in groups) {
            if (group.isEmpty()) continue
            val i = group.indexOf(id)
            if (i >= 0) return at + 1 + i
            at += 1 + group.size
        }
        if (noteLines > 0) at += 1 + noteLines
        return done.indexOf(id).takeIf { it >= 0 && doneShown }?.let { at + 1 + it }
    }
}

/** How long to wait for the lists, and then for the notes' lines, before scrolling to a task. */
private const val LOAD_MS = 3_000L
private const val SETTLE_MS = 300L

private fun LazyListScope.section(
    label: String,
    list: List<Task>,
    today: LocalDate,
    zone: ZoneId,
    changed: Set<Long>,
    show: Long?,
    onOpenNote: (Task) -> Unit,
    onTick: (Task, Boolean) -> Unit,
    onOpen: (Task) -> Unit,
) {
    if (list.isEmpty()) return
    item(key = "label:$label") { SectionLabel(label, Modifier.padding(start = 12.dp, top = 20.dp, bottom = 8.dp)) }
    itemsIndexed(list, key = { _, t -> "task:${t.id}" }) { i, task ->
        TaskRow(task, i, list.size, today, zone, task.id in changed, task.id == show, onOpenNote, onTick = { onTick(task, it) }, onOpen = { onOpen(task) })
    }
}

@Composable
private fun AddTask(focus: Int, onAdd: (title: String, day: LocalDate?, putBack: () -> Unit) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    var day by rememberSaveable { mutableStateOf(AddDay.TODAY) }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(focus) { if (focus > 0) focusRequester.requestFocus() }
    fun add() {
        if (text.isBlank()) return
        val today = LocalDate.now()
        val typed = text
        text = ""
        // Not saved: back in the box (decision 822).
        onAdd(typed, when (day) { AddDay.TODAY -> today; AddDay.TOMORROW -> today.plusDays(1); AddDay.NONE -> null }) {
            text = Drafts.putBack(typed, text)
        }
    }
    Column(Modifier.padding(top = 8.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            placeholder = { Text("Add a task") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { add() }),
            trailingIcon = {
                IconButton(onClick = { add() }, enabled = text.isNotBlank()) {
                    Icon(painterResource(R.drawable.ic_add), contentDescription = "Add task")
                }
            },
            modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (choice in AddDay.entries) {
                FilterChip(selected = day == choice, onClick = { day = choice }, label = { Text(choice.label) })
            }
        }
    }
}

@Composable
private fun TaskRow(
    task: Task,
    index: Int,
    count: Int,
    today: LocalDate,
    zone: ZoneId,
    lineChanged: Boolean,
    found: Boolean, // the one you came for: marked
    onOpenNote: (Task) -> Unit,
    onTick: (Boolean) -> Unit,
    onOpen: () -> Unit,
) {
    GroupedRow(index, count, onClick = onOpen, onClickLabel = "Edit task", colour = if (found) MaterialTheme.colorScheme.tertiaryContainer else rowColour()) {
        Checkbox(checked = task.done, onCheckedChange = onTick)
        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
            Text(
                task.title,
                style = MaterialTheme.typography.bodyLarge,
                textDecoration = if (task.done) TextDecoration.LineThrough else null,
                color = if (task.done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = TaskText.meta(task, today, zone)
            if (meta.isNotEmpty()) {
                Text(
                    meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (TaskRules.isOverdue(task, today)) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            val noteId = task.noteId
            if (lineChanged && noteId != null) {
                // The line it was made from was edited or deleted: ticking no longer ticks it (decision 726).
                Text(
                    "Line changed in note · Open",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    modifier = Modifier.clickable(onClickLabel = "Open its note") { onOpenNote(task) }.padding(vertical = 4.dp),
                )
            }
        }
    }
}

/** Tap a task: its title, day, reminder, its note, Delete. */
@Composable
private fun TaskDialog(task: Task, onClose: () -> Unit, onSave: (Task) -> Unit, onDelete: () -> Unit, onOpenNote: (Task) -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as TraceApplication
    var title by rememberSaveable(task.id) { mutableStateOf(task.title) }
    var day by rememberSaveable(task.id) { mutableStateOf(task.dueDay) }
    var remindAt by rememberSaveable(task.id) { mutableStateOf(task.remindAt) }
    var choosingReminder by rememberSaveable(task.id) { mutableStateOf(false) }
    val zone = remember { ZoneId.systemDefault() }
    val today = LocalDate.now(zone)
    val noteExists by remember(task.noteId) {
        task.noteId?.let { id -> kotlinx.coroutines.flow.flow { emit(app.database.taskDao().note(id)?.takeIf { task.noteCreatedAt == null || it.createdAt == task.noteCreatedAt } != null) } }
            ?: flowOf(false)
    }.collectAsState(initial = false)

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (task.done) "Done task" else "Task") },
        text = {
            // Scrolls: with the phone sideways "Remind me" and "Open its note" don't fit.
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Task") }, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = day == today.toString(), onClick = { day = today.toString() }, label = { Text("Today") })
                    FilterChip(selected = day == today.plusDays(1).toString(), onClick = { day = today.plusDays(1).toString() }, label = { Text("Tomorrow") })
                    FilterChip(
                        selected = day != null && day != today.toString() && day != today.plusDays(1).toString(),
                        onClick = {
                            val start = day?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: today
                            DatePickerDialog(context, { _, y, m, d -> day = LocalDate.of(y, m + 1, d).toString() }, start.year, start.monthValue - 1, start.dayOfMonth).show()
                        },
                        label = { Text(day?.let { TaskText.day(LocalDate.parse(it), today) }?.takeIf { day != today.toString() && day != today.plusDays(1).toString() } ?: "Pick day") },
                    )
                }
                if (day != null) TextButton(onClick = { day = null; remindAt = null }) { Text("No date") }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        remindAt?.let { "⏰ " + TaskText.time(it, today, zone) } ?: "No reminder",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    if (remindAt != null) TextButton(onClick = { remindAt = null }) { Text("Remove") }
                    TextButton(onClick = { choosingReminder = true }) { Text(if (remindAt == null) "Remind me" else "Change") }
                }
                when {
                    task.noteId != null && noteExists -> TextButton(onClick = { onOpenNote(task) }) { Text("Open its note") }
                    task.noteCreatedAt != null -> Text("From a deleted note", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = title.isNotBlank(),
                onClick = { onSave(task.copy(title = title.trim(), dueDay = day, remindAt = remindAt)) },
            ) { Text("Save") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDelete) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = onClose) { Text("Cancel") }
            }
        },
    )
    // After the task's window: when both come back at once (the phone was turned), the later one lies on top (decision 904).
    ReminderChoicesDialog(open = choosingReminder, title = "Remind me", onClose = { choosingReminder = false }) { time ->
        remindAt = time.atZone(zone).toInstant().toEpochMilli()
        if (day == null) day = time.toLocalDate().toString()
    }
}

/** How a task's day and reminder read (pure Kotlin: TaskTextTest). */
object TaskText {
    private val SHORT = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)

    fun day(date: LocalDate, today: LocalDate): String = when (date) {
        today -> "Today"
        today.plusDays(1) -> "Tomorrow"
        today.minusDays(1) -> "Yesterday"
        else -> date.format(SHORT)
    }

    fun time(at: Long, today: LocalDate, zone: ZoneId): String {
        val t = Instant.ofEpochMilli(at).atZone(zone)
        return day(t.toLocalDate(), today) + " " + clockTime(t)
    }

    /** "Overdue · Mon 21 Dec · ⏰ Today 6:00 pm · from a note", or "Done Today" for a done task. */
    fun meta(task: Task, today: LocalDate, zone: ZoneId): String = buildList {
        if (task.done) {
            task.doneAt?.let { add("Done " + day(Instant.ofEpochMilli(it).atZone(zone).toLocalDate(), today)) }
        } else {
            val due = TaskRules.dueDate(task)
            if (due != null && due < today) add("Overdue · " + day(due, today))
            else if (due != null && due > today.plusDays(1)) add(day(due, today))
            else if (due == today.plusDays(1)) add("Tomorrow")
            task.remindAt?.let { add("⏰ " + time(it, today, zone)) }
        }
        if (task.noteCreatedAt != null) add("from a note")
    }.joinToString(" · ")
}

private const val DAY_MS = 24L * 60 * 60 * 1000
private const val DONE_DAYS = 30L
