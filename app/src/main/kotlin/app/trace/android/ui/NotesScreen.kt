@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)

package app.trace.android.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.itemsIndexed
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import android.widget.Toast
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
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
import app.trace.android.data.Task
import app.trace.android.lock.LockMenuItem
import app.trace.android.models.openSpeechModels
import app.trace.android.screenshots.ScreenshotHost
import app.trace.android.screenshots.ScreenshotMenuItems
import app.trace.android.screenshots.ScreenshotStatusLine
import app.trace.android.screenshots.ScreenshotThumbnail
import app.trace.android.screenshots.SimilarScreenshots
import app.trace.android.screenshots.rememberScreenshotController
import app.trace.android.shortcuts.NewNoteShortcut
import app.trace.android.ui.components.KindIcon
import app.trace.android.search.SearchFilter
import app.trace.android.ask.openAskNotes
import app.trace.android.ask.openAskTag
import app.trace.android.ask.askTag
import app.trace.android.ui.components.OnThisDayCard
import app.trace.android.ui.components.SectionLabel
import app.trace.android.ui.components.TodayBanner
import app.trace.android.voice.VoiceCapture
import app.trace.android.watcher.WatcherMenuItem
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingActionButtonMenu
import androidx.compose.material3.FloatingActionButtonMenuItem
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.FloatingToolbarExitDirection
import androidx.compose.material3.FloatingToolbarScrollBehavior
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.TextField
import androidx.compose.material3.ToggleFloatingActionButton
import androidx.compose.material3.ToggleFloatingActionButtonDefaults
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardCapitalization
import app.trace.android.ask.pillFieldColors
import app.trace.android.ui.theme.AnswerPolygon
import app.trace.android.ui.theme.ColourSource
import app.trace.android.ui.theme.GroupedRow
import app.trace.android.ui.theme.HighlightCard
import app.trace.android.ui.theme.LookSettings
import app.trace.android.ui.theme.NoteLayout
import app.trace.android.ui.theme.ShapedIcon
import app.trace.android.ui.theme.TraceLoading
import app.trace.android.ui.theme.WavyProgress
import app.trace.android.ui.theme.rowColour
import java.time.Instant
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import java.time.format.DateTimeFormatter
import java.util.Locale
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
    val taskHits by viewModel.taskHits.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    // "Today: 3 older notes related to …" (decision 275), or null.
    val today by viewModel.today.collectAsStateWithLifecycle()

    // Which note is open in the editor; null = show the list. This is the
    // whole "navigation": two screens don't need a navigation library.
    // rememberSaveable keeps it through rotation, and even if Android kills
    // the app in the background and restores it later.
    var openNoteId by rememberSaveable { mutableStateOf<Long?>(null) }
    // The search the open note came from: it opens at those words (decision 851). null = at the top.
    var openedFrom by rememberSaveable(stateSaver = OpenAt.Saver) { mutableStateOf(null) }
    // The open note by its id, not from the list: while searching the list holds only matches, so an edit that took the
    // searched word out used to close the note under your fingers (decision 853). The list's copy is there at once.
    val conversations = (LocalContext.current.applicationContext as TraceApplication).conversations
    val liveNote by remember(openNoteId) { openNoteId?.let(conversations::observeNote) ?: flowOf(null) }.collectAsStateWithLifecycle(initialValue = null)
    val openNote = openNoteId?.let { id -> liveNote?.takeIf { it.id == id } ?: notes?.find { it.id == id } }

    // Where the list is scrolled to (decision 234). Created here, not inside NotesScreen: while a note is
    // open, NotesScreen isn't drawn at all, and everything it remembered was thrown away, so closing a
    // note always landed on the top note. Here it lives on, and keeps its place by note (key), not by row.
    val listState = rememberLazyStaggeredGridState()
    // The list's other remembered things (the note you were typing in the box) are kept the same way
    // while a note is open: a "state holder" stores them under "list" and hands them back.
    val listHolder = rememberSaveableStateHolder()

    // Android's "Save to…" file picker (Storage Access Framework). The user
    // chooses a folder and name; we get back a link (Uri) that lets us write
    // that one file. No storage permission needed, and we can't see anything else.
    val appName = stringResource(R.string.app_name)
    val context = LocalContext.current
    val shareScope = rememberCoroutineScope()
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
    val work by conversations.work.collectAsStateWithLifecycle()
    val working = work.noteId?.let { id -> workLabel(work)?.let { label -> NoteWork(id, label, work.progress) } }

    // A related note or a tapped reminder asks for a note: open it (ui/OpenNoteRequests.kt).
    HandleOpenNoteRequest(
        notes = notes,
        allNotesShown = results?.words?.isEmpty() == true,
        noteOpen = openNote != null,
        clearSearch = { viewModel.setSearchQuery(null) },
        open = { note ->
            openedFrom = null
            if (note.type == NoteType.CONVERSATION) openConversation(context, note.id) else openNoteId = note.id
        },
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

    // An edit that couldn't be saved: the note opens again with it (decision 822), once no other note is open.
    val unsaved = viewModel.unsavedEdit
    LaunchedEffect(unsaved, openNoteId == null) {
        if (unsaved != null && openNoteId == null) openNoteId = unsaved.note.id
    }
    LaunchedEffect(unsaved) {
        if (unsaved != null) Toast.makeText(context, "Couldn't save the note. Your text is still here.", Toast.LENGTH_LONG).show()
    }

    if (openNote != null) {
        NoteEditorScreen(
            note = openNote,
            openAt = openedFrom,
            unsaved = unsaved?.takeIf { it.note.id == openNote.id }?.let { it.text to it.title },
            onClose = { edit ->
                viewModel.saveEdit(openNote, edit)
                openNoteId = null
            },
            onDelete = { edit ->
                viewModel.deleteOpen(openNote, edit)
                openNoteId = null
            },
            // Ask about this note only (decision 236). Saves the edit first, so Gemma reads what you see;
            // the note stays open, and back from the Ask screen returns here.
            onAsk = { edit ->
                viewModel.saveDraft(openNote, edit)
                openAskAbout(context, openNote.id)
            },
            onSave = { edit -> viewModel.saveDraft(openNote, edit) },
        )
    } else listHolder.SaveableStateProvider("list") {
        NotesScreen(
            title = appName,
            notes = notes,
            relatedIds = results?.relatedIds.orEmpty(),
            taskHits = taskHits,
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
            warning = { DamagedDatabaseCard((context.applicationContext as TraceApplication).damagedDatabase, onRestore = { backup.restore() }) },
            onAddNote = viewModel::addNote, // function reference, like Java's this::method
            // Conversations open their own screen (speakers, times, tap to play).
            onOpenNote = { note ->
                val at = results?.openAt(note.id, viewModel.searchText)
                if (note.type == NoteType.CONVERSATION) {
                    openConversation(context, note.id, at)
                } else {
                    openedFrom = at
                    openNoteId = note.id
                }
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
                // Combined share and Ask about the ticked notes only (decisions 642-643). Selecting stops,
                // as after Pin and Delete: the action is done.
                onShare = { picked ->
                    viewModel.clearSelection()
                    shareScope.launch { shareText(context, selectionShareText(context, picked), if (picked.size == 1) "Note" else "${picked.size} notes") }
                },
                onAsk = { picked ->
                    viewModel.clearSelection()
                    openAskNotes(context, picked.map { it.id })
                },
            ),
            quickActions = QuickActions(
                onConversation = { openConversationMode(context) },
                onImportImages = screenshots.pickImages,
                onAsk = { openAsk(context) },
                onChat = { openChat(context) },
                onPeople = { openPeople(context) },
                onTasks = { app.trace.android.tasks.openTasks(context) },
                onNewTask = { app.trace.android.tasks.openTasks(context, add = true) },
            ),
            working = working,
            today = today,
            extraMenuItems = { closeMenu ->
                ConversationMenuItem(closeMenu)
                // Chat left the toolbar for Tasks (decision 666).
                DropdownMenuItem(text = { Text("Chat with Gemma (no notes)") }, onClick = { closeMenu(); openChat(context) })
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

/**
 * What the home screen's "+" menu and floating toolbar do, besides what the capture box and VoiceCapture
 * handle themselves (decision 616).
 */
class QuickActions(
    val onConversation: () -> Unit,
    val onImportImages: () -> Unit,
    val onAsk: () -> Unit,
    val onChat: () -> Unit = {},
    val onPeople: () -> Unit = {},
    val onTasks: () -> Unit = {},
    val onNewTask: () -> Unit = {},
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
    // The ticked notes, in the list's order (decision 642).
    val onShare: (List<Note>) -> Unit = {},
    val onAsk: (List<Note>) -> Unit = {},
)

/** Note [noteId] is being worked on; [label] says how far ("transcribing 45%"), [progress] 0..1 when known. */
data class NoteWork(val noteId: Long, val label: String, val progress: Float? = null)

/**
 * The home screen (decisions 271–274; new look, decision 616), top to bottom:
 * - a large "Trace" title with the cards/list switch, Search and ⋮ beside it and today's date under it
 *   (decision 697);
 * - status strips (recording, transcribing, reading images), then the capture pill "What's on your mind?"
 *   with a filled mic button in it;
 * - the notes: banners, then pinned notes, then notes grouped by day ("Today", "Yesterday", …), as cards in a
 *   two-column grid or as rows, each day one rounded card (decisions 690–692); search results are rows;
 * - floating at the bottom: a toolbar (Search, Ask, Tasks, People) that hides while you scroll down, and the
 *   "+" button whose menu holds Text note, Voice note, Conversation and Screenshot.
 * While notes are ticked ([selection]), the toolbar turns into the selection actions (decision 336).
 * While searching ([searchQuery] gives text, not null), the search box replaces the top part (SearchBar.kt)
 * and the toolbar and "+" step aside.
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
    // Tasks that match the search: the "Tasks" group above the notes (decision 736).
    taskHits: List<Task> = emptyList(),
    // The search words [notes] were found with (empty = every note): highlighted in the rows; see also
    // shouldScrollToTop.
    listWords: List<String>,
    message: UserMessage?,
    // What's in the search box (null = search closed). Read only inside the top bar (decision 322).
    searchQuery: () -> String?,
    onSearchQueryChange: (String?) -> Unit,
    // The text, and what to do once it's saved.
    onAddNote: (String, () -> Unit) -> Unit,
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
    // A warning above everything in the list (the damaged-database card, decision 825).
    warning: @Composable () -> Unit = {},
    // Where the list is scrolled to; NotesRoute keeps it while a note is open.
    listState: LazyStaggeredGridState = rememberLazyStaggeredGridState(),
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
            // Not saved: back in the box, before anything typed since (decision 822).
            if (message is UserMessage.NoteNotSaved) {
                draft = Drafts.putBack(message.text, draft)
                drafts?.capture = draft
            }
            snackbarHostState.show(message, onUndoDelete, onUndoDeleteMany)
            onMessageShown(message)
        }
    }

    // "Now", for the rows' short dates ("10:15 am", "Yesterday"). Taken again whenever the notes change
    // and whenever Trace comes back on screen, so a list left open overnight doesn't keep saying "today".
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumes++
        // The lock-screen note or the share popup may have left text here that it couldn't save (decision 822).
        drafts?.capture?.let { if (it.isNotBlank() && draft.isBlank()) draft = it }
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
    // The rest of the list, by day (decision 616): "Today", "Yesterday", "This week", then months.
    val days = remember(sections, folded, now) { sections?.let { s -> dayGroups(s.recent.filter { it.id !in folded }, now) }.orEmpty() }

    // Selecting (decision 336). Only notes still in the list count: one deleted elsewhere, or hidden by a
    // new search, drops out of the selection, so Delete never removes a note you can't see.
    // A folded screenshot counts as shown only while its group is open (so Select all never ticks a hidden one).
    val hiddenIds = remember(similar, openGroups) { similar.filterKeys { it !in openGroups }.values.flatten().map { it.id }.toSet() }
    val shownIds = remember(notes, hiddenIds) { notes?.map { it.id }?.toSet().orEmpty() - hiddenIds }
    val selected = selection?.selected.orEmpty()
    val selecting = selection != null && selected.isNotEmpty()
    // The notes in the order they're drawn: pinned then the rest, or exact matches then "Related". Share
    // and "Ask about these" take the ticked notes in this order (decision 642).
    val ordered = remember(notes, sections, relatedIds) {
        when {
            sections != null -> sections.pinned + sections.recent
            notes == null -> emptyList()
            else -> notes.filter { it.id !in relatedIds } + notes.filter { it.id in relatedIds }
        }
    }
    LaunchedEffect(shownIds, selected) {
        if (selection != null && notes != null && !shownIds.containsAll(selected)) selection.onSelectAll(selected intersect shownIds)
    }
    // Back stops selecting instead of leaving the screen (and, while searching, before it closes the search).
    BackHandler(enabled = selecting) { selection?.onClear() }
    // Ticking a search result puts the keyboard away, so the selection bar shows above the list (decision 640).
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    LaunchedEffect(selecting) {
        if (selecting) {
            focus.clearFocus()
            keyboard?.hide()
        }
    }

    // Cards or rows (decisions 690, 692): your choice from the top bar. Search results are always rows: a
    // match needs a wide line to show why the note was found.
    val look = LookSettings.get(LocalContext.current)
    val cards = look.noteLayout == NoteLayout.CARDS && !searching
    // The card grid's side padding; full-width items (labels, banners) reach past it (fullBleed).
    val gridPad = if (cards) GRID_SIDE else 0.dp

    // One note, the same everywhere in the list: a tap opens it, or ticks it while selecting. [card] = draw it
    // as a card of the grid; otherwise a row, whose [index] and [count] (its place in its group) give its
    // corners. [below] goes under its text ("3 similar").
    val oneRow: @Composable (Note, List<String>, Int, Int, Boolean, (@Composable () -> Unit)?) -> Unit = { note, words, index, count, card, below ->
        val onClick: () -> Unit = { if (selecting) selection?.onToggle(note.id) else onOpenNote(note) }
        val onLongClick = selection?.let { s -> { if (selecting) s.onToggle(note.id) else s.onStart(note.id) } }
        val work = working?.takeIf { it.noteId == note.id }
        if (card) {
            NoteCard(note, now, work, selecting, note.id in selected, onClick, onLongClick, below = below)
        } else {
            NoteListRow(note, words, now, work, index, count, selecting, note.id in selected, onClick, onLongClick, below)
        }
    }
    // A note, plus "N similar" under the newest screenshot of a run; opened, the older ones follow it (as
    // indented rows, or as cards under it in the same column).
    val row: @Composable (Note, List<String>, Int, Int, Boolean) -> Unit = { note, words, index, count, card ->
        val group = similar[note.id]
        if (group == null) {
            oneRow(note, words, index, count, card, null)
        } else {
            val open = note.id in openGroups
            val last = index == count - 1
            Column(verticalArrangement = Arrangement.spacedBy(if (card) GRID_GAP else 0.dp)) {
                // While open, the newest isn't the card's last row any more: the older ones follow it.
                oneRow(note, words, index, if (open && last) count + 1 else count, card) {
                    SimilarToggle(group.size, open) { openGroups = if (open) openGroups - note.id else openGroups + note.id }
                }
                if (open) {
                    group.forEachIndexed { i, older ->
                        if (card) {
                            oneRow(older, words, 0, 1, true, null)
                        } else {
                            // Inner corners, except the very end of the card.
                            val end = last && i == group.lastIndex
                            Box(Modifier.padding(start = 24.dp)) { oneRow(older, words, 1, if (end) 2 else 3, false, null) }
                        }
                    }
                }
            }
        }
    }

    // The floating toolbar slides away while you scroll down and comes back when you scroll up (decision 616).
    // The top part stays put (decision 697).
    val toolbarScroll = FloatingToolbarDefaults.exitAlwaysScrollBehavior(exitDirection = FloatingToolbarExitDirection.Bottom)
    // Read through derivedStateOf: this whole screen redraws when the search opens or closes, not for
    // every letter typed (decision 322).
    val searchOpen by remember { derivedStateOf { searchQuery() != null } }
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = menuOpen) { menuOpen = false }
    // The toolbar and "+" step aside while searching, and while the keyboard is up (typing a note). While
    // notes are ticked the toolbar holds their actions, so it shows on search results too (decision 640).
    val showFloating = selecting || (!searchOpen && !WindowInsets.isImeVisible)
    // Today's date and how many notes you wrote today, under the big title.
    val subtitle = remember(notes, now) { homeSubtitle(notes, now) }

    Scaffold(
        modifier = Modifier.nestedScroll(toolbarScroll),
        topBar = {
            // Read here, inside the top bar: a letter typed redraws the top bar, not the list.
            val query = searchQuery()
            if (query != null) {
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
                    subtitle = subtitle,
                    canExport = !notes.isNullOrEmpty(),
                    onSearch = { onSearchQueryChange("") },
                    onExport = onExport,
                    extraMenuItems = extraMenuItems,
                ) {
                    // VoiceCapture swaps the capture box for the recording bar while a voice note is being
                    // recorded, and hands us its mic button to place inside the box.
                    VoiceCapture(snackbarHostState) { micButton ->
                        CaptureArea(
                            text = draft,
                            onTextChange = { draft = it; drafts?.capture = it }, // `it` = the lambda's single parameter
                            onSave = {
                                // The box empties at once; the kept draft goes only when the note is really saved.
                                val typed = draft
                                draft = ""
                                onAddNote(typed) { drafts?.captureSaved(typed) }
                            },
                            micButton = micButton,
                        )
                    }
                }
            }
        },
        // Only room for the gesture bar, or the keyboard when it's open, so the list's last rows stay above it.
        bottomBar = { SearchBottomSpacer() },
        // Above the floating toolbar, not under it.
        snackbarHost = { SnackbarHost(snackbarHostState, Modifier.padding(bottom = if (showFloating) FLOATING_ROOM else 0.dp)) },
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
                // The position among the notes: the list's first row is the banners' row (LIST_TOP_ROWS).
                val firstNote = (listState.firstVisibleItemIndex - LIST_TOP_ROWS).coerceAtLeast(0)
                if (shouldScrollToTop(lastWords, listWords, before, ids, firstNote)) {
                    // A new search jumps at once; a new note on top slides into view.
                    if (listWords != lastWords) listState.scrollToItem(0) else listState.animateScrollToItem(0)
                }
            }
            lastIds = ids
            lastWords = listWords
        }
        Box(Modifier.fillMaxSize()) {
            // LazyColumn only builds the rows that are on screen, like a
            // RecyclerView, so thousands of notes stay smooth.
            // A staggered grid: two (or more, on a wide screen) columns of cards of their own heights, like
            // Keep; with rows, one column. Both keep their place by note (key), like a RecyclerView.
            LazyVerticalStaggeredGrid(
                columns = if (cards) StaggeredGridCells.Adaptive(CARD_MIN_WIDTH) else StaggeredGridCells.Fixed(1),
                state = listState,
                modifier = Modifier.fillMaxSize(),
                // Keep rows clear of the top part and the gesture bar, and the last row clear of the toolbar.
                contentPadding = PaddingValues(
                    start = gridPad,
                    end = gridPad,
                    top = innerPadding.calculateTopPadding(),
                    bottom = innerPadding.calculateBottomPadding() + if (showFloating) FLOATING_ROOM else 8.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(GRID_GAP),
                verticalItemSpacing = if (cards) GRID_GAP else 0.dp,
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
                // banner or message appearing in it later grows in place instead of landing above the screen.
                item(key = "list-top", span = StaggeredGridItemSpan.FullLine) {
                    Column(Modifier.fullBleed(gridPad)) { if (!searching) warning(); ListTop(
                        notes = notes,
                        searching = searching,
                        noExactMatches = notes != null && listWords.isNotEmpty() && exact.isEmpty(),
                        words = listWords,
                        today = today,
                        taskHits = taskHits,
                    ) { note, index, count -> row(note, emptyList(), index, count, false) } }
                }
                if (sections != null) {
                    // Pinned notes first, then the rest by day (decisions 335, 616). The keys stay the note ids,
                    // so pinning or unpinning a note slides its row to its new place.
                    if (sections.pinned.isNotEmpty()) {
                        item(key = "label-pinned", span = StaggeredGridItemSpan.FullLine) { GroupLabel("Pinned", Modifier.fullBleed(gridPad)) }
                        itemsIndexed(sections.pinned, key = { _, note -> note.id }) { i, note ->
                            Box(Modifier.animateItem()) { row(note, listWords, i, sections.pinned.size, cards) }
                        }
                    }
                    days.forEach { day ->
                        // The first note's id makes the key unique even if a label comes up twice.
                        item(key = "label-${day.label}-${day.notes.first().id}", span = StaggeredGridItemSpan.FullLine) {
                            GroupLabel(day.label, Modifier.fullBleed(gridPad))
                        }
                        itemsIndexed(day.notes, key = { _, note -> note.id }) { i, note ->
                            Box(Modifier.animateItem()) { row(note, listWords, i, day.notes.size, cards) }
                        }
                    }
                } else if (notes != null) {
                    // key = id lets Compose track each row, so a new or restored note
                    // slides into place without rebuilding every other row.
                    // listWords: the words these results were found with, so the rows redo their highlights and
                    // snippets once, together with the new results, not a moment earlier as well (decision 323).
                    val shown = exact.filter { it.id !in folded }
                    itemsIndexed(shown, key = { _, note -> note.id }) { i, note -> row(note, listWords, i, shown.size, cards) }
                    relatedResults(notes.filter { it.id in relatedIds }) { note, i, count -> row(note, listWords, i, count, false) }
                }
            }

            if (showFloating) {
                // A soft veil behind the open "+" menu; tapping it closes the menu.
                if (menuOpen) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f))
                            .clickable(onClickLabel = "Close menu") { menuOpen = false }
                            .clearAndSetSemantics { },
                    )
                }
                val bottom = innerPadding.calculateBottomPadding() + 16.dp
                HomeToolbar(
                    selection = selection.takeIf { selecting },
                    selected = selected,
                    shownNotes = { ordered.filter { it.id in shownIds } },
                    onSelectAll = { selection?.onSelectAll(shownIds) },
                    onSearch = { onSearchQueryChange("") },
                    actions = quickActions,
                    // While selecting, the toolbar stays put: it holds the only way out besides back.
                    scrollBehavior = toolbarScroll.takeIf { !selecting },
                    modifier = Modifier.align(Alignment.BottomStart).padding(start = 16.dp, bottom = bottom),
                )
                if (!selecting) {
                    CaptureMenu(
                        open = menuOpen,
                        onOpenChange = { menuOpen = it },
                        actions = quickActions,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = bottom + 4.dp),
                    )
                }
            }
        }
    }
}

/** A card is at least this wide: two columns on a phone, more on a tablet or in landscape. */
private val CARD_MIN_WIDTH = 168.dp

/** Room the floating toolbar takes at the bottom: the list and snackbars stay above it. */
private val FLOATING_ROOM = 88.dp

/** "Tuesday, 22 December · 3 new today" under the big title. */
internal fun homeSubtitle(notes: List<Note>?, now: ZonedDateTime): String {
    val date = now.format(DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.ENGLISH))
    val today = now.toLocalDate()
    val count = notes?.count { Instant.ofEpochMilli(it.createdAt).atZone(now.zone).toLocalDate() == today } ?: 0
    return when (count) {
        0 -> date
        1 -> "$date · 1 new today"
        else -> "$date · $count new today"
    }
}

/** Rows above the first note in the list: just the "list-top" row (see NotesScreen). */
internal const val LIST_TOP_ROWS = 1

/** A group's label in the list: "Pinned", "Today", "November"… */
@Composable
private fun GroupLabel(text: String, modifier: Modifier = Modifier) {
    SectionLabel(text, modifier.fillMaxWidth().padding(start = 28.dp, end = 16.dp, top = 20.dp, bottom = 8.dp))
}

/**
 * The row above the notes: the morning card, the "On this day" and "Today" cards, the empty-list hint, or "No notes contain
 * all of …" while searching. Tapping the Today card shows its related notes right under it ([row] draws
 * them), tapping again hides them.
 */
@Composable
private fun ListTop(
    notes: List<Note>?,
    searching: Boolean,
    noExactMatches: Boolean,
    words: List<String>,
    today: TodayBanner?,
    taskHits: List<Task>,
    row: @Composable (Note, Int, Int) -> Unit,
) {
    val modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)
    var showRelated by rememberSaveable { mutableStateOf(false) }
    // Inside the list's one top row, so the notes' places in the list don't move (LIST_TOP_ROWS).
    if (searching && notes != null && taskHits.isNotEmpty()) {
        Column {
            TaskResults(taskHits)
            if (noExactMatches) Box(modifier) { NoExactMatches(words) }
        }
        return
    }
    when {
        notes == null -> Unit // still loading (a few ms): show nothing rather than "No notes"
        noExactMatches -> Box(modifier) { NoExactMatches(words) }
        // Filters with no words and nothing left (decision 460).
        searching && notes.isEmpty() -> Text("No notes match these filters.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
        searching -> Unit // results need no label; "Related" ones get theirs further down
        notes.isEmpty() -> Text(
            "No notes yet. Write one above, or tap + to record or import.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier,
        )
        else -> Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
            // The morning card (decisions 700-709): 5 am to noon, today's tasks, reminders and list; hides itself otherwise.
            app.trace.android.morning.MorningCard(notes)
            // A week, a month, a year ago today (decision 385); hides itself when there's nothing.
            val now = remember(notes) { ZonedDateTime.now() }
            OnThisDayCard(notes, now, row = row)
            if (today != null) {
                val c = MaterialTheme.colorScheme
                // A calm tonal card; the colour is in its badge only (decision 694).
                HighlightCard(
                    text = today.text,
                    container = c.surfaceContainerHigh,
                    content = c.onSurface,
                    open = showRelated,
                    onClick = { showRelated = !showRelated },
                ) {
                    ShapedIcon(R.drawable.ic_home_ask, AnswerPolygon, c.tertiaryContainer, c.onTertiaryContainer, size = 36.dp)
                }
                if (showRelated) {
                    Column(Modifier.padding(top = 4.dp)) {
                        today.related.forEachIndexed { i, note -> row(note, i, today.related.size) }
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
private suspend fun SnackbarHostState.show(message: UserMessage, onUndoDelete: (Note) -> Unit, onUndoDeleteMany: (DeletedNotes) -> Unit) {
    // `is` = Java's instanceof, plus a smart cast: inside the branch,
    // `message` is known to be a Deleted, so message.note compiles.
    when (message) {
        is UserMessage.Deleted -> {
            // Long = 10 seconds; Undo needs time to notice and reach.
            val text = if (message.undoFailed) "Couldn't bring the note back" else "Note deleted"
            val result = showSnackbar(text, actionLabel = "Undo", duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) onUndoDelete(message.note)
        }
        // Several notes at once (decision 336): one Undo brings them all back.
        is UserMessage.DeletedMany -> {
            val count = message.deleted.count
            val text = when {
                message.undoFailed -> "Couldn't bring the notes back"
                count == 1 -> "Note deleted"
                else -> "$count notes deleted"
            }
            val result = showSnackbar(text, actionLabel = "Undo", duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) onUndoDeleteMany(message.deleted)
        }
        is UserMessage.Exported ->
            showSnackbar(if (message.count == 1) "Exported 1 note" else "Exported ${message.count} notes")
        is UserMessage.NoteNotSaved ->
            showSnackbar("Couldn't save your note. It's back in the box.", duration = SnackbarDuration.Long)
        is UserMessage.Failed -> showSnackbar(message.text)
        UserMessage.ExportFailed ->
            showSnackbar("Export failed: the file couldn't be written")
    }
}

/**
 * The top part: the large "Trace" title with the cards/list switch, Search and ⋮ on its right, [subtitle]
 * under it; then the status strips and [capture] (the capture pill, or the recording bar). It stays put
 * while the list scrolls (decision 697).
 */
@Composable
private fun NotesTop(
    title: String,
    subtitle: String,
    canExport: Boolean,
    onSearch: () -> Unit,
    onExport: () -> Unit,
    extraMenuItems: @Composable (closeMenu: () -> Unit) -> Unit,
    capture: @Composable () -> Unit,
) {
    var coloursOpen by rememberSaveable { mutableStateOf(false) }
    if (coloursOpen) ColoursDialog(onClose = { coloursOpen = false })
    Surface {
        Column(modifier = Modifier.fillMaxWidth()) {
            // The large title, moved up into the icons' row (decision 697): the same size and fonts as
            // Material's large top bar (displaySmall, 36 sp; date in titleMedium), but on the left of the icons
            // instead of in a band of its own under them. The date gets the whole width under it.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(start = 16.dp, end = 4.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // "Trace", or "Trace dev" in development builds (from strings.xml).
                Text(
                    title,
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                Row {
                    // Cards or rows (decision 690), Keep's place for it: next to Search.
                    val look = LookSettings.get(LocalContext.current)
                    val showingCards = look.noteLayout == NoteLayout.CARDS
                    IconButton(
                        onClick = { look.chooseNoteLayout(if (showingCards) NoteLayout.LIST else NoteLayout.CARDS) },
                        shapes = IconButtonDefaults.shapes(),
                    ) {
                        Icon(
                            painterResource(if (showingCards) R.drawable.ic_view_list else R.drawable.ic_view_grid),
                            contentDescription = if (showingCards) "Show notes as a list" else "Show notes as cards",
                        )
                    }
                    IconButton(onClick = onSearch, shapes = IconButtonDefaults.shapes()) {
                        Icon(painterResource(R.drawable.ic_search), contentDescription = "Search notes")
                    }
                    // The ⋮ button and its drop-down menu. The Box anchors the menu to the button's position.
                    // Ask, Chat and People moved to the floating toolbar (decision 616).
                    Box {
                        var menuOpen by remember { mutableStateOf(false) }
                        IconButton(onClick = { menuOpen = true }, shapes = IconButtonDefaults.shapes()) {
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
                            extraMenuItems { menuOpen = false }
                            // Wallpaper colours or Trace ink (decision 611).
                            DropdownMenuItem(
                                text = { Text("Colours") },
                                onClick = {
                                    menuOpen = false
                                    coloursOpen = true
                                },
                            )
                        }
                    }
                }
            }
            Text(
                subtitle,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            )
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
 * Wallpaper colours or Trace ink (decision 611). The choice takes effect at once, on every screen.
 */
@Composable
private fun ColoursDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    val look = remember { LookSettings.get(context) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Colours") },
        text = {
            Column(Modifier.selectableGroup()) {
                ColourChoice("From your wallpaper", "Follows Android's colours", look.colours == ColourSource.WALLPAPER) {
                    look.chooseColours(ColourSource.WALLPAPER)
                }
                ColourChoice("Trace ink", "Indigo and coral on warm paper", look.colours == ColourSource.INK) {
                    look.chooseColours(ColourSource.INK)
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Done") } },
    )
}

@Composable
private fun ColourChoice(label: String, hint: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .selectable(selected = selected, onClick = onSelect, role = Role.RadioButton)
            .heightIn(min = 56.dp)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.padding(start = 12.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * The capture pill (decisions 271, 616): typing and Save add a text note right here; the box grows up to
 * 5 lines. While it's empty, VoiceCapture's filled mic button sits at its end; once you type, Save does.
 */
@Composable
private fun CaptureArea(
    text: String,
    onTextChange: (String) -> Unit,
    onSave: () -> Unit,
    micButton: @Composable () -> Unit,
) {
    // The "New note" shortcut and the "+" menu's Text note (decisions 319, 616): once this box is on screen
    // (after the app lock) and the window has focus (the keyboard won't open before that), take the cursor
    // and open the keyboard. Once.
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
    TextField(
        value = text,
        onValueChange = onTextChange,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp)
            .heightIn(min = 60.dp)
            .focusRequester(focusRequester),
        placeholder = { Text("What's on your mind?") },
        maxLines = 5,
        shape = RoundedCornerShape(30.dp),
        colors = pillFieldColors(),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        trailingIcon = {
            if (text.isBlank()) {
                Box(Modifier.padding(end = 6.dp)) { micButton() }
            } else {
                TextButton(onClick = onSave, shapes = ButtonDefaults.shapes(), modifier = Modifier.padding(end = 4.dp)) { Text("Save") }
            }
        },
    )
}

/**
 * The floating toolbar at the bottom (decision 616): Search, Ask (a labelled pill: it's the main feature),
 * Tasks and People (decision 666). It slides away while you scroll down and comes back when you scroll up. While notes are
 * ticked ([selection] not null) it holds the selection actions instead.
 */
@Composable
private fun HomeToolbar(
    selection: NoteSelection?,
    selected: Set<Long>,
    shownNotes: () -> List<Note>,
    onSelectAll: () -> Unit,
    onSearch: () -> Unit,
    actions: QuickActions,
    scrollBehavior: FloatingToolbarScrollBehavior?,
    modifier: Modifier = Modifier,
) {
    HorizontalFloatingToolbar(
        expanded = true,
        modifier = modifier,
        scrollBehavior = scrollBehavior,
        // One step above the cards (decision 695): in dark mode the default fill was the cards' own colour, so
        // the toolbar vanished into the note under it.
        colors = FloatingToolbarDefaults.standardFloatingToolbarColors(toolbarContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
        if (selection != null) {
            val shown = shownNotes()
            val picked = selectedInOrder(shown, selected)
            SelectionActions(
                count = selected.size,
                allSelected = selected.size >= shown.size,
                pins = pinsSelection(picked),
                onClose = selection.onClear,
                onSelectAll = onSelectAll,
                onPin = selection.onPin,
                onDelete = selection.onDelete,
                onShare = { selection.onShare(selectedInOrder(shownNotes(), selected)) },
                onAsk = { selection.onAsk(selectedInOrder(shownNotes(), selected)) },
            )
        } else {
            IconButton(onClick = onSearch, shapes = IconButtonDefaults.shapes()) {
                Icon(painterResource(R.drawable.ic_search), contentDescription = "Search notes")
            }
            Button(
                onClick = actions.onAsk,
                shapes = ButtonDefaults.shapes(),
                contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Icon(painterResource(R.drawable.ic_home_ask), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                Text("Ask", maxLines = 1)
            }
            // Tasks in place of Chat (decision 666); Chat is in ⋮ now.
            IconButton(onClick = actions.onTasks, shapes = IconButtonDefaults.shapes()) {
                Icon(painterResource(R.drawable.ic_check_circle), contentDescription = "Tasks")
            }
            IconButton(onClick = actions.onPeople, shapes = IconButtonDefaults.shapes()) {
                Icon(painterResource(R.drawable.ic_person), contentDescription = "People")
            }
        }
    }
}

/**
 * The "+" button and its menu (decision 616): Text note, Voice note, Conversation, Screenshot. The items
 * spring out above it as 56 dp pills and "+" turns into ✕. Text note and Voice note go through the same
 * doors as the widget and shortcuts (NewNoteShortcut), so the capture pill and VoiceCapture do the rest.
 */
@Composable
private fun CaptureMenu(open: Boolean, onOpenChange: (Boolean) -> Unit, actions: QuickActions, modifier: Modifier = Modifier) {
    FloatingActionButtonMenu(
        expanded = open,
        modifier = modifier,
        button = {
            ToggleFloatingActionButton(
                checked = open,
                onCheckedChange = onOpenChange,
                modifier = Modifier.semantics {
                    contentDescription = if (open) "Close the new note menu" else "New note, recording or import"
                    stateDescription = if (open) "Open" else "Closed"
                },
            ) {
                val progress = checkedProgress
                Icon(
                    painterResource(if (progress > 0.5f) R.drawable.ic_close else R.drawable.ic_add),
                    contentDescription = null,
                    modifier = with(ToggleFloatingActionButtonDefaults) { Modifier.animateIcon({ progress }) },
                )
            }
        },
    ) {
        fun pick(action: () -> Unit) = { onOpenChange(false); action() }
        FloatingActionButtonMenuItem(
            onClick = pick { NewNoteShortcut.pending.value = true },
            text = { Text("Text note") },
            icon = { Icon(painterResource(R.drawable.ic_note), contentDescription = null) },
        )
        FloatingActionButtonMenuItem(
            onClick = pick { NewNoteShortcut.voicePending.value = true },
            text = { Text("Voice note") },
            icon = { Icon(painterResource(R.drawable.ic_mic), contentDescription = null) },
        )
        FloatingActionButtonMenuItem(
            onClick = pick(actions.onNewTask),
            text = { Text("Task") },
            icon = { Icon(painterResource(R.drawable.ic_check_circle), contentDescription = null) },
        )
        FloatingActionButtonMenuItem(
            onClick = pick(actions.onConversation),
            text = { Text("Conversation") },
            icon = { Icon(painterResource(R.drawable.ic_conversation), contentDescription = null) },
        )
        FloatingActionButtonMenuItem(
            onClick = pick(actions.onImportImages),
            text = { Text("Screenshot") },
            icon = { Icon(painterResource(R.drawable.ic_image), contentDescription = null) },
        )
    }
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
 * older ones. Inside the newest one's row, under its text.
 */
@Composable
private fun SimilarToggle(count: Int, open: Boolean, onToggle: () -> Unit) {
    TextButton(onClick = onToggle, shapes = ButtonDefaults.shapes()) {
        Text(if (open) "Hide $count similar ▴" else "$count similar ▾", style = MaterialTheme.typography.labelMedium)
    }
}
