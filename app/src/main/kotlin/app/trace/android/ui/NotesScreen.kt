package app.trace.android.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.trace.android.R
import app.trace.android.TraceApplication
import app.trace.android.ask.openAsk
import app.trace.android.chat.openChat
import app.trace.android.ask.openAskAbout
import app.trace.android.backup.ui.BackupHost
import app.trace.android.digest.DigestDialog
import app.trace.android.digest.DigestMenuItem
import app.trace.android.backup.ui.BackupMenuItems
import app.trace.android.backup.ui.backupViewModel
import app.trace.android.conversation.ConversationMenuItem
import app.trace.android.conversation.ConversationStatusLine
import app.trace.android.conversation.openConversation
import app.trace.android.conversation.openConversationMode
import app.trace.android.conversation.openFixList
import app.trace.android.people.openPeople
import app.trace.android.data.DeletedNotes
import app.trace.android.data.Note
import app.trace.android.data.NoteType
import app.trace.android.lock.LockMenuItem
import app.trace.android.models.openSpeechModels
import app.trace.android.screenshots.ScreenshotHost
import app.trace.android.screenshots.ScreenshotMenuItems
import app.trace.android.screenshots.ScreenshotStatusLine
import app.trace.android.screenshots.ScreenshotThumbnail
import app.trace.android.screenshots.SimilarScreenshots
import app.trace.android.screenshots.rememberScreenshotController
import app.trace.android.shortcuts.NewNoteShortcut
import app.trace.android.ui.components.AccentBanner
import app.trace.android.ui.components.KindIcon
import app.trace.android.search.SearchFilter
import app.trace.android.ask.openAskNotes
import app.trace.android.ask.openAskTag
import app.trace.android.ask.askTag
import app.trace.android.ui.components.OnThisDayCard
import app.trace.android.ui.components.SectionLabel
import app.trace.android.ui.components.TodayBanner
import app.trace.android.ui.components.outlineBorder
import app.trace.android.voice.VoiceCapture
import app.trace.android.watcher.WatcherMenuItem
import java.time.LocalDate
import java.time.ZonedDateTime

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
    // "Today: 3 older notes related to …" (decision 275), or null.
    val today by viewModel.today.collectAsStateWithLifecycle()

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
    // Daily digest dialog (digest/DigestUi.kt, decision 386): opened from the ⋮ menu, which closes first.
    var digestOpen by rememberSaveable { mutableStateOf(false) }
    var feedbackOpen by rememberSaveable { mutableStateOf(false) }
    DigestDialog(digestOpen, onClose = { digestOpen = false })
    app.trace.android.feedback.FeedbackDialog(feedbackOpen, onClose = { feedbackOpen = false })

    // The conversation Trace is transcribing or summarising right now, if any: its row says
    // "Processing…" (decision 274). Conversations already publish this for their status line, so
    // reading it costs nothing extra.
    val conversations = (context.applicationContext as TraceApplication).conversations
    val work by conversations.work.collectAsStateWithLifecycle()
    val working = work.noteId?.let { id -> workLabel(work)?.let { label -> NoteWork(id, label) } }

    // A related note or a tapped reminder asks for a note: open it (ui/OpenNoteRequests.kt).
    HandleOpenNoteRequest(
        notes = notes,
        allNotesShown = results?.words?.isEmpty() == true,
        noteOpen = openNote != null,
        clearSearch = { viewModel.setSearchQuery(null) },
        open = { note -> if (note.type == NoteType.CONVERSATION) openConversation(context, note.id) else openNoteId = note.id },
    )

    // The widget, tile or shortcut asks for a new note or voice note while the search or the ticking bar
    // covers the capture box: close them, so the box and its mic button come back and take it (decision 418).
    val captureAsked by NewNoteShortcut.anyPending.collectAsStateWithLifecycle(initialValue = false)
    LaunchedEffect(captureAsked, openNote == null) {
        if (captureAsked && openNote == null) {
            if (viewModel.searchText != null) viewModel.setSearchQuery(null)
            if (viewModel.selected.isNotEmpty()) viewModel.clearSelection()
        }
    }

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
            onLeaveScreen = { text -> viewModel.saveDraft(openNote, text) },
        )
    } else listHolder.SaveableStateProvider("list") {
        NotesScreen(
            title = appName,
            notes = notes,
            relatedIds = results?.relatedIds.orEmpty(),
            listWords = results?.words.orEmpty(),
            listState = listState,
            message = message,
            // A function, not the text itself: only the search bar reads it, so only the search bar
            // redraws for each letter typed, not this whole screen (decision 322).
            searchQuery = { viewModel.searchText },
            onSearchQueryChange = viewModel::setSearchQuery,
            filter = viewModel.filter,
            onFilterChange = viewModel::changeFilter,
            // A search for exactly one #tag (and no filter) asks every note with that tag; otherwise the
            // notes on screen, both tiers (decision 465).
            onAskAbout = { shown ->
                val tag = askTag(viewModel.searchText).takeIf { !viewModel.filter.active }
                if (tag != null) openAskTag(context, tag) else openAskNotes(context, shown.map { it.id })
            },
            onAddNote = viewModel::addNote, // function reference, like Java's this::method
            // Conversations open their own screen (speakers, times, tap to play).
            onOpenNote = { note ->
                if (note.type == NoteType.CONVERSATION) openConversation(context, note.id) else openNoteId = note.id
            },
            // Suggested file name, e.g. "Trace notes 2026-12-04.md"; the user can change it.
            onExport = { askExport = true },
            onUndoDelete = viewModel::undoDelete,
            onUndoDeleteMany = viewModel::undoDeleteMany,
            onMessageShown = viewModel::messageShown,
            // Long-press a note to tick several, then delete or pin them together (decisions 335-336).
            selection = NoteSelection(
                selected = viewModel.selected,
                onStart = viewModel::startSelecting,
                onToggle = viewModel::toggleSelected,
                onSelectAll = viewModel::selectAll,
                onClear = viewModel::clearSelection,
                onDelete = viewModel::deleteSelected,
                onPin = viewModel::pinSelected,
            ),
            quickActions = QuickActions(
                onConversation = { openConversationMode(context) },
                onImportImages = screenshots.pickImages,
                onAsk = { openAsk(context) },
            ),
            working = working,
            today = today,
            extraMenuItems = { closeMenu ->
                ConversationMenuItem(closeMenu)
                app.trace.android.timeline.TimelineMenuItem(closeMenu) // decision 607
                ScreenshotMenuItems(screenshots, closeMenu)
                BackupMenuItems(backup, closeMenu)
                LockMenuItem(closeMenu)
                app.trace.android.errors.ErrorLogMenuItem(closeMenu) // decision 458
                WatcherMenuItem(closeMenu)
                DigestMenuItem(onOpen = { digestOpen = true }, closeMenu)
                app.trace.android.feedback.FeedbackMenuItem(onOpen = { feedbackOpen = true }, closeMenu) // decision 584
            },
        )
    }
}

/** What the quick buttons under the capture box do (the voice note button comes from VoiceCapture). */
class QuickActions(
    val onConversation: () -> Unit,
    val onImportImages: () -> Unit,
    val onAsk: () -> Unit,
)

/**
 * Ticking several notes on the home list (decision 336). [selected] empty = not selecting: a tap opens a
 * note, a long-press starts selecting. While selecting, a tap ticks or unticks a note.
 */
class NoteSelection(
    val selected: Set<Long>,
    val onStart: (Long) -> Unit,
    val onToggle: (Long) -> Unit,
    val onSelectAll: (Collection<Long>) -> Unit,
    val onClear: () -> Unit,
    val onDelete: () -> Unit,
    val onPin: (Boolean) -> Unit,
)

/** Note [noteId] is being worked on; [label] says how far ("transcribing 45%"). */
data class NoteWork(val noteId: Long, val label: String)

/**
 * The home screen (decisions 271–274), top to bottom:
 * - fixed at the top: the "Trace" title with search and the ⋮ menu; status strips (recording,
 *   transcribing, reading images); the capture box "What's on your mind?"; four quick buttons
 *   (voice note, conversation, screenshot, Ask);
 * - the list, which scrolls: pinned notes under a small "Pinned" label if there are any (decision 335),
 *   then a small "Recent" label and one row per note.
 * While notes are ticked ([selection]), the selection bar replaces the whole top part (decision 336).
 * While searching ([searchQuery] gives text, not null), the search box replaces the whole top part (see SearchBar.kt).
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
    // The search words [notes] were found with (empty = every note): highlighted in the rows; see also
    // shouldScrollToTop.
    listWords: List<String>,
    message: UserMessage?,
    // What's in the search box (null = search closed). Read only inside the top bar (decision 322).
    searchQuery: () -> String?,
    onSearchQueryChange: (String?) -> Unit,
    onAddNote: (String) -> Unit,
    // The chips under the search box (decision 460) and "Ask about these" (decision 465).
    filter: SearchFilter = SearchFilter(),
    onFilterChange: (SearchFilter) -> Unit = {},
    onAskAbout: (List<Note>) -> Unit = {},
    onOpenNote: (Note) -> Unit,
    onExport: () -> Unit,
    onUndoDelete: (Note) -> Unit,
    onMessageShown: (UserMessage) -> Unit,
    quickActions: QuickActions,
    onUndoDeleteMany: (DeletedNotes) -> Unit = {},
    // Ticking several notes; null = no selecting (long-press does nothing).
    selection: NoteSelection? = null,
    // The conversation being transcribed or summarised now, if any.
    working: NoteWork? = null,
    // The "Today" banner above the list, if there's one (decision 275).
    today: TodayBanner? = null,
    // More ⋮ menu entries from other features (a "slot": a piece of UI passed
    // in as a parameter). It gets a function that closes the menu.
    extraMenuItems: @Composable (closeMenu: () -> Unit) -> Unit = {},
    // Where the list is scrolled to; NotesRoute keeps it while a note is open.
    listState: LazyListState = rememberLazyListState(),
) {
    // What's typed in the box. `remember` keeps it across redraws;
    // `Saveable` also keeps it across rotation. `var` = reassignable.
    // Kept in Drafts too, so a half-typed note survives an app shortcut, a reminder tap or Recents (decision 330).
    val drafts = rememberDrafts()
    var draft by rememberSaveable { mutableStateOf(drafts?.capture.orEmpty()) }
    val snackbarHostState = remember { SnackbarHostState() }

    // Show each message once, as a snackbar. LaunchedEffect runs its block in
    // a coroutine whenever `message` changes; a newer message cancels the
    // older one's snackbar. showSnackbar suspends until the snackbar is gone.
    LaunchedEffect(message) {
        if (message != null) {
            snackbarHostState.show(message, onUndoDelete, onUndoDeleteMany)
            onMessageShown(message)
        }
    }

    // "Now", for the rows' short dates ("10:15 am", "Yesterday"). Taken again whenever the notes change
    // and whenever Trace comes back on screen, so a list left open overnight doesn't keep saying "today".
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumes++
        onPauseOrDispose { }
    }
    val now = remember(notes, resumes) { ZonedDateTime.now() }

    // Without a search, pinned notes go first under their own label (decision 335); a search keeps its order.
    // A filter alone (no words) also shows a plain result list: no pinned section, no banners (decision 460).
    val searching = listWords.isNotEmpty() || filter.active
    val sections = remember(notes, searching) { if (notes == null || searching) null else homeSections(notes) }
    // Near-duplicate screenshots (decision 377): without a search, the older ones of a run fold under the newest
    // as "N similar". Nothing is deleted. groupOf: newest's id -> the older ones; folded: every older one's id.
    val similar = remember(sections) { sections?.let { SimilarScreenshots.groups(it.recent) }.orEmpty() }
    val folded = remember(similar) { similar.values.flatten().map { it.id }.toSet() }
    var openGroups by remember { mutableStateOf(emptySet<Long>()) }

    // Selecting (decision 336). Only notes still in the list count: one deleted elsewhere, or hidden by a
    // new search, drops out of the selection, so Delete never removes a note you can't see.
    // A folded screenshot counts as shown only while its group is open (so Select all never ticks a hidden one).
    val hiddenIds = remember(similar, openGroups) { similar.filterKeys { it !in openGroups }.values.flatten().map { it.id }.toSet() }
    val shownIds = remember(notes, hiddenIds) { notes?.map { it.id }?.toSet().orEmpty() - hiddenIds }
    val selected = selection?.selected.orEmpty()
    val selecting = selection != null && selected.isNotEmpty()
    LaunchedEffect(shownIds, selected) {
        if (selection != null && notes != null && !shownIds.containsAll(selected)) selection.onSelectAll(selected intersect shownIds)
    }
    // Back stops selecting instead of leaving the screen.
    BackHandler(enabled = selecting) { selection?.onClear() }
    // One row, the same everywhere in the list: a tap opens the note, or ticks it while selecting.
    val oneRow: @Composable (Note, List<String>) -> Unit = { note, words ->
        NoteRow(
            note, words, now, working?.label?.takeIf { working.noteId == note.id },
            selected = note.id in selected,
            onClick = { if (selecting) selection?.onToggle(note.id) else onOpenNote(note) },
            onLongClick = selection?.let { s -> { if (selecting) s.onToggle(note.id) else s.onStart(note.id) } },
        )
    }
    // A row, plus "N similar" under the newest screenshot of a run; opened, the older ones show under it, indented.
    val row: @Composable (Note, List<String>) -> Unit = { note, words ->
        val group = similar[note.id]
        if (group == null) {
            oneRow(note, words)
        } else {
            Column {
                oneRow(note, words)
                val open = note.id in openGroups
                SimilarToggle(group.size, open) { openGroups = if (open) openGroups - note.id else openGroups + note.id }
                if (open) group.forEach { older -> Box(Modifier.padding(start = 24.dp)) { oneRow(older, words) } }
            }
        }
    }

    Scaffold(
        topBar = {
            // Read here, inside the top bar: a letter typed redraws the top bar, not the list.
            val query = searchQuery()
            if (selecting && selection != null) {
                val shownNotes = notes.orEmpty().filter { it.id in shownIds }
                SelectionBar(
                    count = selected.size,
                    allSelected = selected.size >= shownNotes.size,
                    allPinned = shownNotes.filter { it.id in selected }.all { it.pinnedAt != null },
                    onClose = selection.onClear,
                    onSelectAll = { selection.onSelectAll(shownIds) },
                    onPin = selection.onPin,
                    onDelete = selection.onDelete,
                )
            } else if (query != null) {
                SearchBar(
                    query = query,
                    onQueryChange = onSearchQueryChange,
                    onClose = { onSearchQueryChange(null) },
                ) {
                    // "Ask about these" only once there are results to ask about (a search or a filter).
                    val results = notes?.takeIf { listWords.isNotEmpty() || filter.active }
                    SearchFilterChips(filter, onFilterChange, askCount = results?.size, onAsk = { results?.let(onAskAbout) })
                }
            } else {
                NotesTop(
                    title = title,
                    canExport = !notes.isNullOrEmpty(),
                    onSearch = { onSearchQueryChange("") },
                    onExport = onExport,
                    extraMenuItems = extraMenuItems,
                ) {
                    // VoiceCapture swaps the capture box and buttons for the recording bar while a voice
                    // note is being recorded, and hands us its mic button to place among the quick buttons.
                    VoiceCapture(snackbarHostState) { micButton ->
                        CaptureArea(
                            text = draft,
                            onTextChange = { draft = it; drafts?.capture = it }, // `it` = the lambda's single parameter
                            onSave = {
                                onAddNote(draft)
                                draft = ""
                                drafts?.capture = ""
                            },
                            micButton = micButton,
                            actions = quickActions,
                        )
                    }
                }
            }
        },
        // Nothing at the bottom any more (the box moved to the top), only room for the gesture bar, or the
        // keyboard when it's open, so the list's last rows stay above it.
        bottomBar = { SearchBottomSpacer() },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        // LazyColumn keeps the row you were looking at in place (by its key),
        // so rows that appear above it land off screen, unseen: a new note
        // (DECISIONS.md #82), or the best results of a new search (#105).
        // See shouldScrollToTop for when we jump back up.
        // In display order: pinned notes first when they have their own section.
        val ids = remember(notes, sections) { sections?.let { it.pinned + it.recent }?.map { it.id } ?: notes?.map { it.id } }
        var lastIds by remember { mutableStateOf(ids) }
        var lastWords by remember { mutableStateOf(listWords) }
        // Runs when the notes shown or their search words change (a new search can bring the same notes).
        LaunchedEffect(ids, listWords) {
            val before = lastIds
            if (ids != null && before != null) {
                // The position among the notes: the list's first row is the "Recent" label (LIST_TOP_ROWS).
                val firstNote = (listState.firstVisibleItemIndex - LIST_TOP_ROWS).coerceAtLeast(0)
                if (shouldScrollToTop(lastWords, listWords, before, ids, firstNote)) {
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
            modifier = Modifier.fillMaxSize(),
            // Keep rows clear of the top part and the gesture bar, plus a little air at the end.
            contentPadding = PaddingValues(
                top = innerPadding.calculateTopPadding(),
                bottom = innerPadding.calculateBottomPadding() + 8.dp,
            ),
        ) {
            // `when` = a more powerful switch. After the `notes == null` branch,
            // the compiler knows notes is not null in the later branches
            // ("smart cast"), so notes.isEmpty() needs no extra check.
            val exact = when {
                notes == null -> emptyList()
                relatedIds.isEmpty() -> notes
                else -> notes.filter { it.id !in relatedIds }
            }
            // Always exactly one row above the notes (LIST_TOP_ROWS), even when it shows nothing: then a
            // label or message appearing in it later grows in place instead of landing above the screen.
            item(key = "list-top") {
                ListTop(
                    notes = notes,
                    searching = searching,
                    noExactMatches = notes != null && listWords.isNotEmpty() && exact.isEmpty(),
                    words = listWords,
                    today = today,
                    hasPinned = !sections?.pinned.isNullOrEmpty(),
                ) { note -> row(note, emptyList()) }
            }
            if (sections != null && sections.pinned.isNotEmpty()) {
                // Pinned notes first, then the rest under "Recent" (decision 335). The keys stay the note ids,
                // so pinning or unpinning a note slides its row to its new place.
                items(sections.pinned, key = { it.id }) { note -> row(note, listWords) }
                if (sections.recent.isNotEmpty()) {
                    item(key = "recent-label") {
                        SectionLabel("Recent", Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp))
                    }
                    items(sections.recent.filter { it.id !in folded }, key = { it.id }) { note -> row(note, listWords) }
                }
            } else if (notes != null) {
                // key = id lets Compose track each row, so a new or restored note
                // slides into place without rebuilding every other row.
                // listWords: the words these results were found with, so the rows redo their highlights and
                // snippets once, together with the new results, not a moment earlier as well (decision 323).
                items(exact.filter { it.id !in folded }, key = { it.id }) { note -> row(note, listWords) }
                relatedResults(notes.filter { it.id in relatedIds }) { note -> row(note, listWords) }
            }
        }
    }
}

/** Rows above the first note in the list: just the "list-top" row (see NotesScreen). */
internal const val LIST_TOP_ROWS = 1

/**
 * The row above the notes: the "Today" banner and "Recent", the empty-list hint, or "No notes contain all
 * of …" while searching. Tapping the banner shows its related notes right under it ([row] draws them),
 * tapping again hides them.
 */
@Composable
private fun ListTop(
    notes: List<Note>?,
    searching: Boolean,
    noExactMatches: Boolean,
    words: List<String>,
    today: TodayBanner?,
    // Pinned notes come first: the label says "Pinned", and "Recent" moves down to the rest (decision 335).
    hasPinned: Boolean,
    row: @Composable (Note) -> Unit,
) {
    val modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)
    var showRelated by rememberSaveable { mutableStateOf(false) }
    when {
        notes == null -> Unit // still loading (a few ms): show nothing rather than "No notes"
        noExactMatches -> Box(modifier) { NoExactMatches(words) }
        // Filters with no words and nothing left (decision 460).
        searching && notes.isEmpty() -> Text("No notes match these filters.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
        searching -> Unit // results need no label; "Related" ones get theirs further down
        notes.isEmpty() -> Text(
            "No notes yet. Write one above, or use the buttons to record or import.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier,
        )
        else -> Column {
            // A week, a month, a year ago today (decision 385); hides itself when there's nothing.
            val now = remember(notes) { ZonedDateTime.now() }
            OnThisDayCard(notes, now, Modifier.padding(top = 8.dp), row)
            if (today != null) {
                AccentBanner(
                    text = today.text,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
                    onClick = { showRelated = !showRelated },
                )
                if (showRelated) {
                    today.related.forEach { row(it) }
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
            SectionLabel(if (hasPinned) "Pinned" else "Recent", modifier)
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
private suspend fun SnackbarHostState.show(message: UserMessage, onUndoDelete: (Note) -> Unit, onUndoDeleteMany: (DeletedNotes) -> Unit) {
    // `is` = Java's instanceof, plus a smart cast: inside the branch,
    // `message` is known to be a Deleted, so message.note compiles.
    when (message) {
        is UserMessage.Deleted -> {
            // Long = 10 seconds; Undo needs time to notice and reach.
            val result = showSnackbar("Note deleted", actionLabel = "Undo", duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) onUndoDelete(message.note)
        }
        // Several notes at once (decision 336): one Undo brings them all back.
        is UserMessage.DeletedMany -> {
            val count = message.deleted.count
            val result = showSnackbar(if (count == 1) "Note deleted" else "$count notes deleted", actionLabel = "Undo", duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) onUndoDeleteMany(message.deleted)
        }
        is UserMessage.Exported ->
            showSnackbar(if (message.count == 1) "Exported 1 note" else "Exported ${message.count} notes")
        UserMessage.ExportFailed ->
            showSnackbar("Export failed: the file couldn't be written")
    }
}

/**
 * The fixed top part: title row, the status strips, then [capture] (the capture box and quick
 * buttons, or the recording bar). Surface gives it a background, so notes scrolling underneath
 * don't show through.
 */
@Composable
private fun NotesTop(
    title: String,
    canExport: Boolean,
    onSearch: () -> Unit,
    onExport: () -> Unit,
    extraMenuItems: @Composable (closeMenu: () -> Unit) -> Unit,
    capture: @Composable () -> Unit,
) {
    Surface {
        Column(modifier = Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars)) { // below the clock
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // "Trace", or "Trace dev" in development builds (from strings.xml).
                Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))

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
                            text = { Text("Chat with Gemma (no notes)") },
                            onClick = {
                                menuOpen = false
                                openChat(context)
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Models") },
                            onClick = {
                                menuOpen = false
                                openSpeechModels(context)
                            },
                        )
                        // Your fix list, also reachable from any conversation's ⋮ (decision 324).
                        DropdownMenuItem(
                            text = { Text("My fixes") },
                            onClick = {
                                menuOpen = false
                                openFixList(context)
                            },
                        )
                        // Everyone you named in a conversation, and a page per person (decision 394).
                        DropdownMenuItem(
                            text = { Text("People") },
                            onClick = {
                                menuOpen = false
                                openPeople(context)
                            },
                        )
                        extraMenuItems { menuOpen = false }
                    }
                }
            }
            // "● Recording conversation 12:34 · tap to stop", "Transcribing conversation… 40%", "Reading text
            // from 2 images…": shown only while there's something to say (conversation/, screenshots/).
            ConversationStatusLine()
            ScreenshotStatusLine()
            // The voice recording bar was made for the bottom of the screen and keeps clear of the gesture
            // bar. Up here there's no gesture bar to avoid, so tell it that space is already taken care of.
            Box(modifier = Modifier.consumeWindowInsets(WindowInsets.navigationBars)) { capture() }
        }
    }
}

/**
 * The capture box and the quick buttons under it (decision 271). Typing and Save add a text note right
 * here; the box grows up to 5 lines. Save appears once there's something to save.
 */
@Composable
private fun CaptureArea(
    text: String,
    onTextChange: (String) -> Unit,
    onSave: () -> Unit,
    micButton: @Composable () -> Unit,
    actions: QuickActions,
) {
    // The "New note" shortcut (decision 319): once this box is on screen (after the app lock) and the
    // window has focus (the keyboard won't open before that), take the cursor and open the keyboard. Once.
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val newNote by NewNoteShortcut.pending.collectAsStateWithLifecycle()
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(newNote, windowFocused) {
        if (newNote && windowFocused) {
            NewNoteShortcut.pending.value = false
            runCatching { focusRequester.requestFocus() } // throws only if the box left the screen meanwhile
            keyboard?.show()
        }
    }
    Column(modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = onTextChange,
            modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
            placeholder = { Text("What's on your mind?") },
            maxLines = 5,
            shape = MaterialTheme.shapes.medium,
            colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant),
            // A null slot = no trailing button at all while the box is empty.
            trailingIcon = if (text.isBlank()) null else {
                { TextButton(onClick = onSave) { Text("Save") } }
            },
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // VoiceCapture's own mic button (permission, recording, messages all stay in voice/).
            QuickButton("Voice note", Modifier.weight(1f)) { micButton() }
            QuickButton("Conversation", Modifier.weight(1f)) {
                QuickIcon(R.drawable.ic_conversation, "Record a conversation", actions.onConversation)
            }
            QuickButton("Screenshot", Modifier.weight(1f)) {
                QuickIcon(R.drawable.ic_image, "Import screenshots or images", actions.onImportImages)
            }
            QuickButton("Ask", Modifier.weight(1f)) {
                QuickIcon(R.drawable.ic_home_ask, "Ask your notes", actions.onAsk)
            }
        }
    }
}

/**
 * One quick button: an outlined 48 dp box with [button] filling it, and a small caption under it.
 *
 * `propagateMinConstraints = true` passes the box's size down as the button's minimum, so even
 * VoiceCapture's round mic button (which we can't change from here) becomes as wide as the box and the
 * whole box responds to a tap. The caption is only for the eyes: TalkBack already reads the button's own
 * description ("Record a voice note"), so the caption's semantics are cleared to avoid saying it twice.
 */
@Composable
private fun QuickButton(caption: String, modifier: Modifier = Modifier, button: @Composable () -> Unit) {
    val shape = MaterialTheme.shapes.medium
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier.fillMaxWidth().height(48.dp).clip(shape).border(outlineBorder(), shape),
            contentAlignment = Alignment.Center,
            propagateMinConstraints = true,
        ) { button() }
        Text(
            caption,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp).clearAndSetSemantics { },
        )
    }
}

/** The tappable icon inside one of our own quick buttons. */
@Composable
private fun QuickIcon(icon: Int, description: String, onClick: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize().clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), contentDescription = description)
    }
}

/**
 * One note in the list (decision 273): the kind icon, a title, up to two lines of preview, and the meta
 * line "Voice · 0:42 · 5 Dec · #idea". Screenshots keep a small picture on the right. Search words are
 * marked in the title and preview; the preview moves to the first match if it's further down.
 * A conversation Trace is working on says "Processing…" and what it's doing ([working]).
 */
@Composable
private fun NoteRow(
    note: Note,
    highlightWords: List<String>,
    now: ZonedDateTime,
    working: String?,
    onClick: () -> Unit,
    // Ticked while selecting (decision 336): a tick replaces the kind icon and the row is tinted.
    selected: Boolean = false,
    onLongClick: (() -> Unit)? = null,
) {
    // remember(…): recomputed only when one of these changes, not at every redraw.
    val text = remember(note) { rowText(note) }
    val preview = remember(note, text, highlightWords) { searchPreview(note, text, highlightWords) }
    val meta = remember(note, now, working) { rowMeta(note, now, working = working) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column {
        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (selected) Modifier.background(MaterialTheme.colorScheme.secondaryContainer) else Modifier)
                // combinedClickable = clickable plus a long-press (and its haptic buzz).
                .combinedClickable(onLongClick = onLongClick, onLongClickLabel = if (onLongClick != null) "Select" else null, onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (selected) SelectedMark() else KindIcon(note.type)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    // Checkbox lines show as ☐ / ☑, ticked ones struck through (decision 332).
                    text = if (working != null) AnnotatedString("Processing…") else checklistRowText(text.title, highlightWords, muted),
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                    color = if (working != null || note.transcriptPending) muted else MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (working == null && preview.isNotEmpty()) {
                    Text(
                        text = checklistRowText(preview, highlightWords, muted.copy(alpha = 0.6f)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = muted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                MetaLine(meta, modifier = Modifier.padding(top = 4.dp))
            }
            note.imageFile?.let { ScreenshotThumbnail(it, Modifier.size(48.dp, 64.dp)) }
        }
    }
}

/** The meta line, with the #tags in the accent colour. */
@Composable
private fun MetaLine(meta: RowMeta, modifier: Modifier = Modifier) {
    val accent = MaterialTheme.colorScheme.primary
    val line = remember(meta, accent) {
        buildAnnotatedString {
            append(meta.text)
            if (meta.tags.isNotEmpty()) {
                append(" · ")
                withStyle(SpanStyle(color = accent)) { append(meta.tags.joinToString(" ")) }
            }
        }
    }
    Text(
        line,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

/**
 * Whether the notes list should jump back to its first row after [before]
 * became [after] (note ids, in display order), found with the search words
 * [wordsBefore] and [wordsAfter] (empty = every note, no search).
 * [firstVisibleIndex] counts notes only (the list's own top row is left out, see LIST_TOP_ROWS).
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

/**
 * "3 similar ▾" under the newest of a run of near-identical screenshots (decision 377); tap to show or hide the
 * older ones. Lined up with the row's text, past the kind icon.
 */
@Composable
private fun SimilarToggle(count: Int, open: Boolean, onToggle: () -> Unit) {
    TextButton(onClick = onToggle, modifier = Modifier.padding(start = 56.dp)) {
        Text(if (open) "Hide $count similar ▴" else "$count similar ▾", style = MaterialTheme.typography.labelMedium)
    }
}
