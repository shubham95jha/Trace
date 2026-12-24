package app.trace.android.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.trace.android.data.Task
import app.trace.android.search.TaskMatcher
import app.trace.android.tasks.TaskText
import app.trace.android.tasks.openTasks
import app.trace.android.ui.components.SectionLabel
import app.trace.android.ui.theme.GroupedRow
import java.time.LocalDate
import java.time.ZoneId

/**
 * The search's "Tasks" group (decision 736): the first [TaskMatcher.MAX_SHOWN] tasks with your words, above the
 * notes. A tap opens the Tasks screen at that task (decision 853), where it can be ticked and changed.
 */
@Composable
fun TaskResults(tasks: List<Task>) {
    val context = LocalContext.current
    val zone = remember { ZoneId.systemDefault() }
    val today = LocalDate.now(zone)
    val shown = tasks.take(TaskMatcher.MAX_SHOWN)
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        SectionLabel("Tasks", Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp))
        shown.forEachIndexed { i, task ->
            GroupedRow(i, shown.size, onClick = { openTasks(context, show = task.id) }, onClickLabel = "Show in Tasks", modifier = Modifier.padding(horizontal = 16.dp)) {
                Column(Modifier.weight(1f).padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Text(
                        task.title,
                        style = MaterialTheme.typography.bodyLarge,
                        textDecoration = if (task.done) TextDecoration.LineThrough else null,
                        color = if (task.done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val meta = TaskText.meta(task, today, zone)
                    if (meta.isNotEmpty()) {
                        Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                }
            }
        }
        val more = tasks.size - shown.size
        if (more > 0) {
            Text(
                "$more more in Tasks",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
    }
}
