package app.trace.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import app.trace.android.R
import app.trace.android.data.Note

/**
 * One note, full screen, editable in place.
 *
 * - ← or the back gesture: save and return to the list.
 * - Bin icon: delete; the list then shows "Note deleted · Undo".
 * - Emptying the text and going back also deletes (with the same Undo).
 *
 * The keyboard doesn't open by itself: tapping a note is often just to read
 * it. Tap the text to start typing.
 */
@Composable
fun NoteEditorScreen(note: Note, onClose: (String) -> Unit, onDelete: () -> Unit) {
    // The text being edited. Survives rotation; keyed on note.id so a
    // different note never inherits another one's draft.
    var draft by rememberSaveable(note.id) { mutableStateOf(note.text) }

    // While this screen is shown, the system back gesture saves and closes
    // (instead of leaving the app).
    BackHandler { onClose(draft) }

    Scaffold(
        topBar = { EditorTopBar(onBack = { onClose(draft) }, onDelete = onDelete) },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                // The gesture-bar space is already in innerPadding; tell imePadding
                // so it doesn't count it twice when the keyboard opens.
                .consumeWindowInsets(innerPadding)
                .imePadding() // shrink above the keyboard, so the cursor stays visible
                .padding(horizontal = 16.dp),
        ) {
            Text(
                text = describeDates(note),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 12.dp),
            )
            // BasicTextField: a text field with no box or underline, so the
            // note reads like a page. It scrolls by itself when the text is long.
            BasicTextField(
                value = draft,
                onValueChange = { draft = it },
                // weight(1f): fill all the height left, so tapping anywhere below
                // the text still puts the cursor in the note.
                modifier = Modifier.fillMaxWidth().weight(1f),
                // copy() on a style = same style with one value changed.
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            )
        }
    }
}

private fun describeDates(note: Note): String {
    val created = "Created ${formatDateTime(note.createdAt)}"
    return if (note.editedAt != null) "$created · Edited ${formatDateTime(note.editedAt)}" else created
}

@Composable
private fun EditorTopBar(onBack: () -> Unit, onDelete: () -> Unit) {
    Surface {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = 4.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // contentDescription is what TalkBack (the screen reader) says.
            IconButton(onClick = onBack) {
                Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Save and go back")
            }
            Spacer(modifier = Modifier.weight(1f))
            IconButton(onClick = onDelete) {
                Icon(painterResource(R.drawable.ic_delete), contentDescription = "Delete note")
            }
        }
    }
}
