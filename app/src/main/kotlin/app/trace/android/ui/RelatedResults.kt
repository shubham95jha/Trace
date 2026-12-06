package app.trace.android.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.trace.android.data.Note

/**
 * The second tier of search results (decision 135): notes found only by
 * meaning, under a "Related" heading, after every exact match.
 *
 * `LazyListScope.relatedResults(...)` is an extension function on the list's
 * builder: inside LazyColumn { } you call it like item { } or items(...), and
 * it adds the heading row plus one row per note. Nothing is added when
 * [related] is empty, so a plain keyword search looks exactly as before.
 *
 * [card] draws one note; NotesScreen passes its own NoteCard, so related notes
 * look like every other note.
 */
fun LazyListScope.relatedResults(related: List<Note>, card: @Composable (Note) -> Unit) {
    if (related.isEmpty()) return
    // A String key can't clash with the notes' Long keys.
    item(key = "related-heading") { RelatedHeading() }
    items(related, key = { it.id }) { note -> card(note) }
}

@Composable
private fun RelatedHeading() {
    Column(modifier = Modifier.padding(top = 8.dp)) {
        HorizontalDivider()
        Text(
            text = "Related",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = 12.dp),
        )
        Text(
            text = "Similar in meaning; they don't contain your words",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** "No notes contain all of: …", shown alone or above the Related notes. */
@Composable
fun NoExactMatches(words: List<String>) {
    Text(
        text = "No notes contain all of: ${words.joinToString(" ")}",
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
