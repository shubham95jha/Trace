package app.trace.android.tasks

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.trace.android.R
import app.trace.android.TraceApplication
import app.trace.android.data.Note
import app.trace.android.data.NoteType
import app.trace.android.errors.ErrorLog
import app.trace.android.errors.attempt
import kotlinx.coroutines.launch

/**
 * Making tasks from a note (decision 664), for its ⋮ menu: "Make tasks…" opens a list of the note's lines to pick
 * from; "Make tasks from this list (N)" makes one for every open box not linked yet. Text notes only.
 * Call [NoteTasksHost] always (its dialog lives there) and put [NoteTasksHost.MenuItems] in the menu.
 */
class NoteTasksHost internal constructor(private val open: () -> Unit, private val fromList: (() -> Unit)?, private val count: Int) {
    @Composable
    fun MenuItems(closeMenu: () -> Unit) {
        DropdownMenuItem(text = { Text("Make tasks…") }, onClick = { closeMenu(); open() })
        if (fromList != null) {
            DropdownMenuItem(text = { Text("Make tasks from this list ($count)") }, onClick = { closeMenu(); fromList.invoke() })
        }
    }
}

@Composable
fun rememberNoteTasks(note: Note, text: String): NoteTasksHost? {
    if (note.type != NoteType.TEXT) return null
    val context = LocalContext.current
    val tasks = (context.applicationContext as TraceApplication).tasks
    val scope = rememberCoroutineScope()
    val linked by remember(note.id) { tasks.observeForNote(note.id) }.collectAsState(initial = emptyList())
    var picking by rememberSaveable(note.id) { mutableStateOf(false) } // kept when the phone is turned, with the ticks below
    val unlinked = remember(text, linked) { tasks.unlinkedOpenBoxes(text, linked) }

    fun made(count: Int) {
        val words = if (count == 1) "1 task" else "$count tasks"
        Toast.makeText(context, if (count == 0) "Those lines already have tasks." else "Made $words. They're in Tasks.", Toast.LENGTH_SHORT).show()
    }

    // A full phone must not close Trace here (decision 822).
    fun save(block: suspend () -> Unit) {
        val failed = { Toast.makeText(context, "Couldn't save the tasks. Try again.", Toast.LENGTH_SHORT).show() }
        scope.launch { attempt(ErrorLog.Feature.SAVE_TASK, onFailed = failed, block = block) }
    }

    if (picking) {
        MakeTasksDialog(text, onClose = { picking = false }) { lines ->
            picking = false
            save {
                var count = 0
                for (line in lines) {
                    val alreadyLinked = linked.any { it.lineText != null && TaskRules.titleFromLine(it.lineText) == TaskRules.titleFromLine(line) }
                    if (tasks.makeFromLine(note.id, text, note.createdAt, line) != null && !alreadyLinked) count++
                }
                made(count)
            }
        }
    }
    return NoteTasksHost(
        open = { picking = true },
        fromList = if (unlinked > 0) ({ save { made(tasks.makeFromList(note.id, text, note.createdAt)) } }) else null,
        count = unlinked,
    )
}

/** The note's non-blank lines, each with a tick: the ticked ones become tasks. Box lines that are open start ticked. */
@Composable
private fun MakeTasksDialog(text: String, onClose: () -> Unit, onMake: (List<String>) -> Unit) {
    val lines = remember(text) {
        text.lines().filter { TaskRules.titleFromLine(it).isNotEmpty() }.distinctBy(TaskRules::titleFromLine).take(MAX_LINES)
    }
    val picked = rememberSaveable(text, saver = listSaver(save = { it.toList() }, restore = { it.toMutableStateList() })) {
        mutableStateListOf<Boolean>().apply { lines.forEach { add(it.trimStart().let { l -> l.startsWith("[ ]") || l.startsWith("- [ ]") }) } }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Make tasks") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                lines.forEachIndexed { i, line ->
                    Row(
                        Modifier.fillMaxWidth().clickable { picked[i] = !picked[i] }.padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = picked[i], onCheckedChange = { picked[i] = it })
                        Text(TaskRules.titleFromLine(line), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        },
        confirmButton = {
            val count = picked.count { it }
            TextButton(enabled = count > 0, onClick = { onMake(lines.filterIndexed { i, _ -> picked[i] }) }) {
                Text(if (count == 1) "Make 1 task" else "Make $count tasks")
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

private const val MAX_LINES = 60

/** Under a note's title: "☑ 3 tasks from this note · 1 done"; a tap opens Tasks. Nothing when there are none. */
@Composable
fun LinkedTasksChip(note: Note, modifier: Modifier = Modifier) {
    if (note.type != NoteType.TEXT) return
    val context = LocalContext.current
    val tasks = (context.applicationContext as TraceApplication).tasks
    val linked by remember(note.id) { tasks.observeForNote(note.id) }.collectAsState(initial = emptyList())
    if (linked.isEmpty()) return
    val done = linked.count { it.done }
    val words = (if (linked.size == 1) "1 task" else "${linked.size} tasks") + " from this note" + (if (done > 0) " · $done done" else "")
    AssistChip(
        onClick = { openTasks(context) },
        label = { Text(words, style = MaterialTheme.typography.labelLarge) },
        leadingIcon = { Icon(painterResource(R.drawable.ic_check_circle), contentDescription = null) },
        modifier = modifier,
    )
}
