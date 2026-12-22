package app.trace.android.feedback

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ToggleButton
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.trace.android.TraceApplication
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 👍 / 👎 under a finished answer (decision 582). A tap rates it at once and says so quietly ("Saved: thanks");
 * the same thumb again takes the rating back, the other one changes it. 👎 also asks "What was the right answer?",
 * which you can skip; "Add the right answer" / "Edit" opens that box again later.
 */
@Composable
fun RatingRow(rating: Rating, rightAnswer: String?, onRate: (Rating, String?) -> Unit, modifier: Modifier = Modifier) {
    var asking by rememberSaveable { mutableStateOf(false) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
            Thumb("👍", "Good answer", rating == Rating.UP, first = true) { onRate(if (rating == Rating.UP) Rating.NONE else Rating.UP, null) }
            Thumb("👎", "Wrong answer", rating == Rating.DOWN, first = false) {
                if (rating == Rating.DOWN) onRate(Rating.NONE, null) else {
                    onRate(Rating.DOWN, rightAnswer)
                    asking = true
                }
            }
            Spacer(Modifier.width(8.dp))
            when (rating) {
                Rating.UP -> Text("Saved: thanks", style = MaterialTheme.typography.labelSmall, color = muted)
                Rating.DOWN -> TextButton(onClick = { asking = true }) {
                    Text(if (rightAnswer.isNullOrBlank()) "Add the right answer" else "Edit your answer", style = MaterialTheme.typography.labelSmall)
                }
                Rating.NONE -> Unit
            }
        }
        if (rating == Rating.DOWN && !rightAnswer.isNullOrBlank()) {
            Text(
                "Right answer: $rightAnswer",
                style = MaterialTheme.typography.labelSmall,
                color = muted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    if (asking) {
        RightAnswerDialog(
            start = rightAnswer.orEmpty(),
            onSave = { text -> asking = false; onRate(Rating.DOWN, text.trim().ifEmpty { null }) },
            onSkip = { asking = false },
        )
    }
}

/**
 * One half of the connected 👍 | 👎 pair (new look): the chosen one fills with the main colour and turns
 * into a pill. TalkBack hears "Good answer, checked" / "Wrong answer, not checked".
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Thumb(emoji: String, label: String, selected: Boolean, first: Boolean, onClick: () -> Unit) {
    ToggleButton(
        checked = selected,
        onCheckedChange = { onClick() },
        shapes = if (first) ButtonGroupDefaults.connectedLeadingButtonShapes() else ButtonGroupDefaults.connectedTrailingButtonShapes(),
        contentPadding = PaddingValues(horizontal = 16.dp),
        modifier = Modifier.heightIn(min = 40.dp).semantics { contentDescription = label },
    ) {
        Text(emoji, fontSize = 16.sp, modifier = Modifier.clearAndSetSemantics { })
    }
}

@Composable
private fun RightAnswerDialog(start: String, onSave: (String) -> Unit, onSkip: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(start) }
    AlertDialog(
        onDismissRequest = onSkip,
        title = { Text("What was the right answer?") },
        text = {
            Column {
                Text(
                    "Optional. It becomes a test question, so Trace is checked against it from now on. Stays on this phone.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                OutlinedTextField(value = text, onValueChange = { text = it.take(MAX_RIGHT_ANSWER) }, modifier = Modifier.fillMaxWidth(), minLines = 2)
            }
        },
        confirmButton = { TextButton(onClick = { onSave(text) }, enabled = text.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(onClick = onSkip) { Text("Skip") } },
    )
}

private const val MAX_RIGHT_ANSWER = 1000

/** ⋮ → "Answer ratings" (decision 584). */
@Composable
fun FeedbackMenuItem(onOpen: () -> Unit, closeMenu: () -> Unit) {
    DropdownMenuItem(text = { Text("Answer ratings") }, onClick = { closeMenu(); onOpen() })
}

/** How many ratings are kept, and "Clear all" (decision 584). */
@Composable
fun FeedbackDialog(open: Boolean, onClose: () -> Unit) {
    if (!open) return
    val log = (LocalContext.current.applicationContext as TraceApplication).feedback
    val scope = rememberCoroutineScope()
    var counts by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var confirming by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        counts = withContext(Dispatchers.IO) { log.entries().let { e -> e.count { it.rating == Rating.UP } to e.count { it.rating == Rating.DOWN } } }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Answer ratings") },
        text = {
            val c = counts
            Text(
                when {
                    c == null -> "Counting…"
                    confirming -> "Delete all ${c.first + c.second} ratings and the right answers you typed? This can't be undone."
                    c.first + c.second == 0 -> "No ratings yet. Tap 👍 or 👎 under an answer in Ask or Chat."
                    else -> "${c.first} 👍 and ${c.second} 👎 saved on this phone only, with each question and answer. " +
                        "They are used to test Ask's answers on the PC and are not in backups."
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = {
            val total = counts?.let { it.first + it.second } ?: 0
            if (confirming) {
                TextButton(onClick = {
                    scope.launch { withContext(Dispatchers.IO) { log.clear() }; counts = 0 to 0; confirming = false }
                }) { Text("Delete all") }
            } else {
                TextButton(onClick = onClose) { Text("Close") }
            }
            if (!confirming && total > 0) TextButton(onClick = { confirming = true }) { Text("Clear feedback") }
        },
        dismissButton = { if (confirming) TextButton(onClick = { confirming = false }) { Text("Cancel") } },
    )
}
