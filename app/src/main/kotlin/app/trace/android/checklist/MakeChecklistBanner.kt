package app.trace.android.checklist

import android.content.Context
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
import app.trace.android.data.Note
import app.trace.android.data.NoteType

/**
 * Under a typed task list's title (decision 665): "This looks like a list of 3 tasks · Not now · Make checklist".
 * Make checklist rewrites the items as "[ ] " lines through [onReplaceText] (saved at once, like a tick); the
 * banner then says "Made a checklist of 3 · Undo" until you leave the note. "Not now" hides it for that note
 * for good. Returns true while it shows something, so the "Task found" banner can wait (one banner at a time).
 */
@Composable
fun MakeChecklistBanner(note: Note, text: String, onReplaceText: (String) -> Unit, modifier: Modifier = Modifier): Boolean {
    val context = LocalContext.current
    var dismissed by remember(note.id) { mutableStateOf(DismissedLists.has(context, note.id)) }
    // The text before "Make checklist" and how many boxes it made, for Undo. Kept through rotation.
    var undoText by rememberSaveable(note.id) { mutableStateOf<String?>(null) }
    var made by rememberSaveable(note.id) { mutableStateOf(0) }

    val before = undoText
    if (before != null) {
        Banner(modifier, "Made a checklist of $made", null) {
            TextButton(onClick = {
                undoText = null
                onReplaceText(before)
            }) { Text("Undo") }
        }
        return true
    }
    if (dismissed || note.type != NoteType.TEXT) return false
    val suggestion = remember(text) { ListToChecklist.suggest(text) } ?: return false
    Banner(modifier, "This looks like a list of ${suggestion.count} tasks", "Tick them off one by one?") {
        TextButton(onClick = {
            DismissedLists.add(context, note.id)
            dismissed = true
        }) { Text("Not now") }
        Spacer(Modifier.width(4.dp))
        TextButton(onClick = {
            undoText = text
            made = suggestion.count
            onReplaceText(suggestion.text)
        }) { Text("Make checklist") }
    }
    return true
}

@Composable
private fun Banner(modifier: Modifier, title: String, subtitle: String?, buttons: @Composable () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (subtitle != null) {
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.weight(1f))
                buttons()
            }
        }
    }
}

/**
 * Notes whose "Make checklist" banner you closed with "Not now": the newest [MAX] note ids, as one
 * comma-separated text in SharedPreferences. Not backed up (like the "Task found" banner's list, decision 311).
 */
internal object DismissedLists {
    private const val MAX = 200
    private const val KEY = "dismissed"

    private fun prefs(context: Context) = context.getSharedPreferences("list-to-checklist", Context.MODE_PRIVATE)

    private fun read(context: Context): List<Long> =
        prefs(context).getString(KEY, null).orEmpty().split(',').mapNotNull { it.toLongOrNull() }

    fun has(context: Context, noteId: Long): Boolean = noteId in read(context)

    fun add(context: Context, noteId: Long) {
        val ids = read(context).filterNot { it == noteId } + noteId
        prefs(context).edit().putString(KEY, ids.takeLast(MAX).joinToString(",")).apply()
    }
}
