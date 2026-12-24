package app.trace.android.watcher

import android.app.DatePickerDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.trace.android.data.Task
import app.trace.android.tasks.TaskRules
import app.trace.android.tasks.TaskText
import java.time.LocalDate

/**
 * A request you just handled, kept in its place on the list with Undo until the list closes (decision 843). Only in
 * the screen's memory: in the database its words are gone already (decision 200).
 */
data class HandledRequest(
    val item: RequestItem,
    val what: What,
    /** Being saved: its buttons wait. */
    val working: Boolean = true,
    /** For [What.TASK]: the task made. */
    val task: Task? = null,
    /** For [What.NOT_FOR_ME]: the test example kept for it. */
    val exampleId: Long? = null,
) {
    enum class What(val label: String) { TASK("Task made"), DONE("Done"), NOT_FOR_ME("Not for you") }
}

/** One row of "For you": a request still waiting, or the one line left of a handled one. */
sealed interface ReviewRow {
    val item: RequestItem

    data class Waiting(override val item: RequestItem) : ReviewRow
    data class Handled(val handled: HandledRequest) : ReviewRow { override val item get() = handled.item }

    companion object {
        /** Oldest first, like the list itself, so a handled request stays where it was. */
        fun rows(forYou: List<RequestItem>, handled: Map<Long, HandledRequest>): List<ReviewRow> =
            (forYou.filter { it.id !in handled }.map(::Waiting) + handled.values.map(::Handled))
                .sortedWith(compareBy({ it.item.receivedAt }, { it.item.id }))
    }
}

/** "Task made: Buy sweets (Mummy)", "Done: …" or "Not for you: …" with Undo; a task also has its day to change. */
@Composable
internal fun HandledCard(handled: HandledRequest, onDay: (LocalDate?) -> Unit, onUndo: () -> Unit) {
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${handled.what.label}: ${handled.task?.title ?: handled.item.aiTodo ?: handled.item.text}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onUndo, enabled = !handled.working) { Text("Undo") }
            }
            handled.task?.let { TaskDayChips(TaskRules.dueDate(it), enabled = !handled.working, onDay) }
        }
    }
}

/** The task's day, one tap each. Tapping the chosen one takes the day off again. */
@Composable
private fun TaskDayChips(day: LocalDate?, enabled: Boolean, onDay: (LocalDate?) -> Unit) {
    val context = LocalContext.current
    val today = LocalDate.now()
    val tomorrow = today.plusDays(1)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = day == today, enabled = enabled, onClick = { onDay(today.takeIf { day != it }) }, label = { Text("Today") })
        FilterChip(selected = day == tomorrow, enabled = enabled, onClick = { onDay(tomorrow.takeIf { day != it }) }, label = { Text("Tomorrow") })
        val other = day?.takeIf { it != today && it != tomorrow }
        FilterChip(
            selected = other != null,
            enabled = enabled,
            onClick = {
                val start = day ?: today
                DatePickerDialog(context, { _, y, m, d -> onDay(LocalDate.of(y, m + 1, d)) }, start.year, start.monthValue - 1, start.dayOfMonth).show()
            },
            label = { Text(other?.let { TaskText.day(it, today) } ?: "Pick day") },
        )
    }
}
