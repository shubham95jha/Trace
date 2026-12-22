package app.trace.android.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridScope
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.trace.android.data.Note
import app.trace.android.ui.components.SectionLabel

/**
 * The second tier of search results (decision 135): notes found only by
 * meaning, under a "Related" heading, after every exact match.
 *
 * `LazyStaggeredGridScope.relatedResults(...)` is an extension function on the list's
 * builder: inside the home grid { } you call it like item { } or items(...), and
 * it adds the heading row plus one row per note. Nothing is added when
 * [related] is empty, so a plain keyword search looks exactly as before.
 *
 * [card] draws one note (with its place in the group); NotesScreen passes its own NoteRow, so related notes
 * look like every other note.
 */
fun LazyStaggeredGridScope.relatedResults(related: List<Note>, card: @Composable (Note, Int, Int) -> Unit) {
    if (related.isEmpty()) return
    // A String key can't clash with the notes' Long keys.
    item(key = "related-heading", span = StaggeredGridItemSpan.FullLine) { RelatedHeading() }
    // [card] also gets each note's place in the group, so the group draws as one card (decision 616).
    itemsIndexed(related, key = { _, note -> note.id }) { i, note -> card(note, i, related.size) }
}

@Composable
private fun RelatedHeading() {
    // The same small muted label as "Recent" (decision 273), with the reason under it.
    Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 8.dp)) {
        SectionLabel("Related")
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
