package app.trace.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.trace.android.data.Note
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * Connects the screen to its ViewModel. Kept separate from NotesScreen so
 * the screen itself only takes plain data and callbacks.
 *
 * A @Composable function describes UI. It returns nothing; Compose calls it
 * again ("recomposes") whenever state it reads changes.
 */
@Composable
fun NotesRoute(viewModel: NotesViewModel = viewModel(factory = NotesViewModel.Factory)) {
    // `by` = property delegation: `notes` reads the StateFlow's current value,
    // and Compose redraws this screen whenever that value changes.
    // "WithLifecycle" = stops collecting while the app is in the background.
    val notes by viewModel.notes.collectAsStateWithLifecycle()

    // viewModel::addNote is a function reference (like Java's this::method).
    NotesScreen(notes = notes, onAddNote = viewModel::addNote)
}

/**
 * The screen: list of notes on top, text box + Save button pinned to the
 * bottom (it rides up above the keyboard).
 *
 * `onAddNote: (String) -> Unit` is a function type: "a function that takes
 * a String and returns nothing" (Unit = Java's void).
 */
@Composable
fun NotesScreen(notes: List<Note>?, onAddNote: (String) -> Unit) {
    // What's typed in the box. `remember` keeps it across redraws;
    // `Saveable` also keeps it across rotation. `var` = reassignable.
    var draft by rememberSaveable { mutableStateOf("") }

    Scaffold(
        bottomBar = {
            // A lambda as the last argument can go outside the parentheses
            // ("trailing lambda"). That's why Compose code nests like HTML.
            NoteInput(
                text = draft,
                onTextChange = { draft = it }, // `it` = the lambda's single parameter
                onSave = {
                    onAddNote(draft)
                    draft = ""
                },
            )
        },
    ) { innerPadding ->
        // LazyColumn only builds the rows that are on screen, like a
        // RecyclerView, so thousands of notes stay smooth.
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = innerPadding, // keeps rows clear of the status bar and the input bar
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Text(
                    text = "Trace",
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.padding(vertical = 16.dp),
                )
            }
            // `when` = a more powerful switch. After the `notes == null` branch,
            // the compiler knows notes is not null in the later branches
            // ("smart cast"), so notes.isEmpty() needs no extra check.
            when {
                notes == null -> Unit // still loading (a few ms): show nothing rather than "No notes"
                notes.isEmpty() -> item {
                    Text(
                        text = "No notes yet. Type one below.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // key = id lets Compose track each row, so a new note slides in
                // at the top without rebuilding every other row.
                else -> items(notes, key = { it.id }) { note -> NoteCard(note) }
            }
        }
    }
}

@Composable
private fun NoteCard(note: Note) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(text = note.text, style = MaterialTheme.typography.bodyLarge)
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = formatCreatedAt(note.createdAt),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun NoteInput(text: String, onTextChange: (String) -> Unit, onSave: () -> Unit) {
    Surface(tonalElevation = 3.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                // Stay above the gesture bar, and above the keyboard when it's open.
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = text,
                onValueChange = onTextChange,
                modifier = Modifier.weight(1f), // take all width the button doesn't need
                placeholder = { Text("Write a note") },
                maxLines = 5,
            )
            Button(onClick = onSave, enabled = text.isNotBlank()) {
                Text("Save")
            }
        }
    }
}

// Date + time in the phone's language and region style, e.g. "4 Dec 2026, 10:15 am".
private val createdAtFormatter = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)

private fun formatCreatedAt(epochMillis: Long): String =
    Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()).format(createdAtFormatter)
