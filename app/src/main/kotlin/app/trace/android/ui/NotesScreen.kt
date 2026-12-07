package app.trace.android.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.trace.android.R
import app.trace.android.ask.openAsk
import app.trace.android.ask.openAskAbout
import app.trace.android.backup.ui.BackupHost
import app.trace.android.backup.ui.BackupMenuItems
import app.trace.android.backup.ui.backupViewModel
import app.trace.android.conversation.ConversationMenuItem
import app.trace.android.conversation.ConversationStatusLine
import app.trace.android.conversation.openConversation
import app.trace.android.data.Note
import app.trace.android.data.NoteType
import app.trace.android.lock.LockMenuItem
import app.trace.android.watcher.WatcherMenuItem
import app.trace.android.models.openSpeechModels
import app.trace.android.screenshots.ScreenshotHost
import app.trace.android.screenshots.ScreenshotMenuItems
import app.trace.android.screenshots.ScreenshotStatusLine
import app.trace.android.screenshots.ScreenshotThumbnail
import app.trace.android.screenshots.rememberScreenshotController
import app.trace.android.voice.VoiceCapture
import java.time.LocalDate

/**
 * Connects the notes screens to their ViewModel and decides which one shows:
 * the list, or the editor for one note. Kept separate from the screens so
 * they only take plain data and callbacks.
 *
 * A @Composable function describes UI. It returns nothing; Compose calls it
 * again ("recomposes") whenever state it reads changes.
 */
@Composable
fun NotesRoute(viewModel: NotesViewModel = viewModel(factory = NotesViewModel.Factory)) {
    // `by` = property delegation: `notes` reads the StateFlow's current value,
    // and Compose redraws whenever that value changes.
    val results by viewModel.notes.collectAsStateWithLifecycle()
    val notes = results?.notes
    val message by viewModel.message.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val searchWords by viewModel.searchWords.collectAsStateWithLifecycle()

    // Which note is open in the editor; null = show the list. This is the
    // whole "navigation": two screens don't need a navigation library.
    // rememberSaveable keeps it through rotation, and even if Android kills
    // the app in the background and restores it later.
    var openNoteId by rememberSaveable { mutableStateOf<Long?>(null) }
    val openNote = openNoteId?.let { id -> notes?.find { it.id == id } }

    // Where the list is scrolled to (decision 234). Created here, not inside NotesScreen: while a note is
    // open, NotesScreen isn't drawn at all, and everything it remembered was thrown away, so closing a
    // note always landed on the top note. Here it lives on, and keeps its place by note (key), not by row.
    val listState = rememberLazyListState()
    // The list's other remembered things (the note you were typing in the box) are kept the same way
    // while a note is open: a "state holder" stores them under "list" and hands them back.
    val listHolder = rememberSaveableStateHolder()

    // Android's "Save to…" file picker (Storage Access Framework). The user
    // chooses a folder and name; we get back a link (Uri) that lets us write
    // that one file. No storage permission needed, and we can't see anything else.
    val appName = stringResource(R.string.app_name)
    val context = LocalContext.current
    // Conversations with your corrections, or as the model heard them (decision 175): asked before the picker.
    var exportCorrected by rememberSaveable { mutableStateOf(true) }
    var askExport by rememberSaveable { mutableStateOf(false) }
    val exportPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/markdown"),
    ) { uri ->
        if (uri != null) viewModel.exportMarkdown(uri, exportCorrected) // null = the user backed out
    }
    if (askExport) {
        AlertDialog(
            onDismissRequest = { askExport = false },
            title = { Text("Conversations in the export") },
            // The last sentence (decision 204): unlike a backup, the export is plain text.
            text = {
                Text(
                    "Use the lines you corrected, or what the speech model heard? Notes other than conversations are the same either way.\n\n" +
                        "The file isn't encrypted: anyone who can open it can read every note.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    askExport = false
                    exportCorrected = true
                    exportPicker.launch("$appName notes ${LocalDate.now()}.md")
                }) { Text("My corrections") }
            },
            dismissButton = {
                TextButton(onClick = {
                    askExport = false
                    exportCorrected = false
                    exportPicker.launch("$appName notes ${LocalDate.now()} (model text).md")
                }) { Text("What the model heard") }
            },
        )
    }

    // Encrypted backup and restore: its own ViewModel, pickers and dialogs
    // (backup/ui/BackupUi.kt). Only its three menu entries live on this screen.
    val backup = backupViewModel()
    BackupHost(backup)
    // Screenshot notes: photo picker, auto-import dialog, messages (screenshots/ScreenshotUi.kt).
    val screenshots = rememberScreenshotController()
    ScreenshotHost(screenshots)

    if (openNote != null) {
        NoteEditorScreen(
            note = openNote,
            onClose = { text ->
                viewModel.saveEdit(openNote, text)
                openNoteId = null
            },
            onDelete = {
                viewModel.delete(openNote)
                openNoteId = null
            },
            // Ask about this note only (decision 236). Saves the edit first, so Gemma reads what you see;
            // the note stays open, and back from the Ask screen returns here.
            onAsk = { text ->
                viewModel.saveEdit(openNote, text)
                openAskAbout(context, openNote.id)
            },
        )
    } else listHolder.SaveableStateProvider("list") {
        NotesScreen(
            title = appName,
            notes = notes,
            relatedIds = results?.relatedIds.orEmpty(),
            listWords = results?.words.orEmpty(),
            listState = listState,
            message = message,
            searchQuery = searchQuery,
            searchWords = searchWords,
            onSearchQueryChange = viewModel::setSearchQuery,
            onAddNote = viewModel::addNote, // function reference, like Java's this::method
            // Conversations open their own screen (speakers, times, tap to play).
            onOpenNote = { note ->
                if (note.type == NoteType.CONVERSATION) openConversation(context, note.id) else openNoteId = note.id
            },
            // Suggested file name, e.g. "Trace notes 2026-12-04.md"; the user can change it.
            onExport = { askExport = true },
            onUndoDelete = viewModel::undoDelete,
            onMessageShown = viewModel::messageShown,
            extraMenuItems = { closeMenu ->
                ConversationMenuItem(closeMenu)
                ScreenshotMenuItems(screenshots, closeMenu)
                BackupMenuItems(backup, closeMenu)
                LockMenuItem(closeMenu)
                WatcherMenuItem(closeMenu)
            },
        )
    }
}

/**
 * The list: title bar with a ⋮ menu on top, notes in the middle, text box +
 * Save button pinned to the bottom (it rides up above the keyboard).
 * While searching ([searchQuery] not null), the search box replaces the title
 * bar and the text box is hidden (see SearchBar.kt).
 *
 * `onAddNote: (String) -> Unit` is a function type: "a function that takes
 * a String and returns nothing" (Unit = Java's void).
 */
@Composable
fun NotesScreen(
    title: String,
    notes: List<Note>?,
    // Notes in [notes] found only by meaning: listed under "Related" (RelatedResults.kt).
    relatedIds: Set<Long>,
    // The search words [notes] were found with (empty = every note); see shouldScrollToTop.
    listWords: List<String>,
    message: UserMessage?,
    searchQuery: String?,
    searchWords: List<String>,
    onSearchQueryChange: (String?) -> Unit,
    onAddNote: (String) -> Unit,
    onOpenNote: (Note) -> Unit,
    onExport: () -> Unit,
    onUndoDelete: (Note) -> Unit,
    onMessageShown: (UserMessage) -> Unit,
    // More ⋮ menu entries from other features (a "slot": a piece of UI passed
    // in as a parameter). It gets a function that closes the menu.
    extraMenuItems: @Composable (closeMenu: () -> Unit) -> Unit = {},
    // Where the list is scrolled to; NotesRoute keeps it while a note is open.
    listState: LazyListState = rememberLazyListState(),
) {
    // What's typed in the box. `remember` keeps it across redraws;
    // `Saveable` also keeps it across rotation. `var` = reassignable.
    var draft by rememberSaveable { mutableStateOf("") }
    val snackbarHostState = remember { SnackbarHostState() }

    // Show each message once, as a snackbar. LaunchedEffect runs its block in
    // a coroutine whenever `message` changes; a newer message cancels the
    // older one's snackbar. showSnackbar suspends until the snackbar is gone.
    LaunchedEffect(message) {
        if (message != null) {
            snackbarHostState.show(message, onUndoDelete)
            onMessageShown(message)
        }
    }

    Scaffold(
        topBar = {
            if (searchQuery != null) {
                SearchBar(
                    query = searchQuery,
                    onQueryChange = onSearchQueryChange,
                    onClose = { onSearchQueryChange(null) },
                )
            } else {
                NotesTopBar(
                    title = title,
                    canExport = !notes.isNullOrEmpty(),
                    onSearch = { onSearchQueryChange("") },
                    onExport = onExport,
                    extraMenuItems = extraMenuItems,
                )
            }
        },
        bottomBar = {
            if (searchQuery != null) {
                SearchBottomSpacer() // while searching there's no note input (see SearchBar.kt)
                return@Scaffold // leave this lambda early (a labelled return; plain `return` would leave NotesScreen)
            }
            // A lambda as the last argument can go outside the parentheses
            // ("trailing lambda"). That's why Compose code nests like HTML.
            // VoiceCapture swaps the input for the recording bar while recording.
            // Above it, Conversation mode's status ("Recording conversation 12:34"), if any.
            Column {
                ConversationStatusLine()
                ScreenshotStatusLine() // "Reading text from 2 images…"
                VoiceCapture(snackbarHostState) { micButton ->
                    NoteInput(
                        text = draft,
                        onTextChange = { draft = it }, // `it` = the lambda's single parameter
                        onSave = {
                            onAddNote(draft)
                            draft = ""
                        },
                        micButton = micButton,
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        // LazyColumn keeps the row you were looking at in place (by its key),
        // so rows that appear above it land off screen, unseen: a new note
        // (DECISIONS.md #82), or the best results of a new search (#105).
        // See shouldScrollToTop for when we jump back up.
        val ids = remember(notes) { notes?.map { it.id } }
        var lastIds by remember { mutableStateOf(ids) }
        var lastWords by remember { mutableStateOf(listWords) }
        // Runs when the notes shown or their search words change (a new search can bring the same notes).
        LaunchedEffect(ids, listWords) {
            val before = lastIds
            if (ids != null && before != null) {
                if (shouldScrollToTop(lastWords, listWords, before, ids, listState.firstVisibleItemIndex)) {
                    // A new search jumps at once; a new note on top slides into view.
                    if (listWords != lastWords) listState.scrollToItem(0) else listState.animateScrollToItem(0)
                }
            }
            lastIds = ids
            lastWords = listWords
        }
        // LazyColumn only builds the rows that are on screen, like a
        // RecyclerView, so thousands of notes stay smooth.
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            // Keep rows clear of the title bar and the input bar, plus a little air.
            contentPadding = PaddingValues(
                top = innerPadding.calculateTopPadding() + 8.dp,
                bottom = innerPadding.calculateBottomPadding() + 8.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // `when` = a more powerful switch. After the `notes == null` branch,
            // the compiler knows notes is not null in the later branches
            // ("smart cast"), so notes.isEmpty() needs no extra check.
            when {
                notes == null -> Unit // still loading (a few ms): show nothing rather than "No notes"
                notes.isEmpty() && searchWords.isNotEmpty() -> item { NoExactMatches(searchWords) }
                notes.isEmpty() -> item {
                    Text(
                        text = "No notes yet. Type one below.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // key = id lets Compose track each row, so a new or restored note
                // slides into place without rebuilding every other row.
                else -> {
                    val exact = if (relatedIds.isEmpty()) notes else notes.filter { it.id !in relatedIds }
                    if (exact.isEmpty()) item { NoExactMatches(searchWords) }
                    items(exact, key = { it.id }) { note ->
                        NoteCard(note = note, highlightWords = searchWords, onClick = { onOpenNote(note) })
                    }
                    relatedResults(notes.filter { it.id in relatedIds }) { note ->
                        NoteCard(note = note, highlightWords = searchWords, onClick = { onOpenNote(note) })
                    }
                }
            }
        }
    }
}

/**
 * Shows one message and waits until it's gone.
 *
 * `SnackbarHostState.show(...)` is an extension function: it's written here,
 * outside the SnackbarHostState class, but called as if it were one of its
 * methods (snackbarHostState.show(...)). Inside, `this` is the
 * SnackbarHostState, so showSnackbar(...) means this.showSnackbar(...).
 */
private suspend fun SnackbarHostState.show(message: UserMessage, onUndoDelete: (Note) -> Unit) {
    // `is` = Java's instanceof, plus a smart cast: inside the branch,
    // `message` is known to be a Deleted, so message.note compiles.
    when (message) {
        is UserMessage.Deleted -> {
            // Long = 10 seconds; Undo needs time to notice and reach.
            val result = showSnackbar("Note deleted", actionLabel = "Undo", duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) onUndoDelete(message.note)
        }
        is UserMessage.Exported ->
            showSnackbar(if (message.count == 1) "Exported 1 note" else "Exported ${message.count} notes")
        UserMessage.ExportFailed ->
            showSnackbar("Export failed: the file couldn't be written")
    }
}

@Composable
private fun NotesTopBar(
    title: String,
    canExport: Boolean,
    onSearch: () -> Unit,
    onExport: () -> Unit,
    extraMenuItems: @Composable (closeMenu: () -> Unit) -> Unit,
) {
    // Surface gives the bar a background, so notes scrolling underneath don't
    // show through the title.
    Surface {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars) // stay below the clock and battery
                .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // "Trace", or "Trace dev" in development builds (from strings.xml).
            Text(title, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))

            IconButton(onClick = onSearch) {
                Icon(painterResource(R.drawable.ic_search), contentDescription = "Search notes")
            }

            // The ⋮ button and its drop-down menu. The Box anchors the menu
            // to the button's position.
            Box {
                var menuOpen by remember { mutableStateOf(false) }
                IconButton(onClick = { menuOpen = true }) {
                    Icon(painterResource(R.drawable.ic_more_vert), contentDescription = "More options")
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("Export as Markdown") },
                        onClick = {
                            menuOpen = false
                            onExport()
                        },
                        enabled = canExport, // greyed out when there's nothing to export
                    )
                    val context = LocalContext.current
                    DropdownMenuItem(
                        text = { Text("Ask your notes") },
                        onClick = {
                            menuOpen = false
                            openAsk(context)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Models") },
                        onClick = {
                            menuOpen = false
                            openSpeechModels(context)
                        },
                    )
                    extraMenuItems { menuOpen = false }
                }
            }
        }
    }
}

@Composable
private fun NoteCard(note: Note, highlightWords: List<String>, onClick: () -> Unit) {
    // Card(onClick = ...) makes the whole card tappable, with the ripple effect.
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        // Screenshot notes: a small picture on the left, the recognised text beside it.
        Row(modifier = Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            note.imageFile?.let { ScreenshotThumbnail(it) }
            Column(modifier = Modifier.weight(1f)) {
                // A conversation's English summary first, when it has one (DECISIONS.md #115).
                val summary = cardSummary(note)
                if (summary != null) {
                    Text(highlightMatches(summary, highlightWords), style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    Spacer(modifier = Modifier.height(8.dp))
                }
                // Long notes are cut after 8 lines with "…" (4 under a summary); tap to read them in full.
                Text(
                    // Transcript (or "Transcript pending…"), with search words marked.
                    text = highlightMatches(cardText(note), highlightWords),
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = if (summary != null) 4 else 8,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = cardDetails(note),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun NoteInput(text: String, onTextChange: (String) -> Unit, onSave: () -> Unit, micButton: @Composable () -> Unit) {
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
            micButton()
            Button(onClick = onSave, enabled = text.isNotBlank()) {
                Text("Save")
            }
        }
    }
}

/**
 * Whether the notes list should jump back to its first row after [before]
 * became [after] (note ids, in display order), found with the search words
 * [wordsBefore] and [wordsAfter] (empty = every note, no search).
 *
 * - A new search (other words, including closing a search) puts what matters
 *   first, so its first different list always goes to the top (DECISIONS.md #105). Typing "milk" passes
 *   through "m", "mi", "mil"; without this the list stayed anchored on a row
 *   from one of those and hid the real top results above the screen.
 * - The same search, or no search: only when a new note arrived on top and you
 *   were already at (or next to) the top (#82); if you scrolled down to read,
 *   stay there. So results that change while you read one of them (you corrected
 *   a conversation, its summary or meaning changed) don't throw you to the top
 *   when you come back (decision 235).
 */
internal fun shouldScrollToTop(
    wordsBefore: List<String>,
    wordsAfter: List<String>,
    before: List<Long>,
    after: List<Long>,
    firstVisibleIndex: Int,
): Boolean =
    if (wordsBefore != wordsAfter) before != after
    else after.firstOrNull() != null && after.firstOrNull() != before.firstOrNull() && firstVisibleIndex <= 1
