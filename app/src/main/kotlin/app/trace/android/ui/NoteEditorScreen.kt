package app.trace.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FabPosition
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.FloatingToolbarExitDirection
import androidx.compose.material3.FloatingToolbarScrollBehavior
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.ui.input.nestedscroll.nestedScroll
import app.trace.android.ui.detail.DetailKindLine
import app.trace.android.ui.detail.detailTitleStyle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.trace.android.R
import app.trace.android.checklist.Checklist
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import app.trace.android.checklist.MakeChecklistBanner
import app.trace.android.data.Note
import app.trace.android.data.NoteRepository
import app.trace.android.data.NoteType
import app.trace.android.reminders.ReminderChip
import app.trace.android.reminders.ReminderMenuButton
import app.trace.android.reminders.TaskFoundBanner
import app.trace.android.data.NoteTitle
import app.trace.android.data.hasAttachedImage
import app.trace.android.data.ownTitle
import app.trace.android.screenshots.AttachedImages
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import app.trace.android.screenshots.AttachingImageLine
import app.trace.android.screenshots.ImageAttacher
import app.trace.android.screenshots.ScreenshotImage
import app.trace.android.screenshots.rememberImageAttacher
import app.trace.android.ui.detail.DetailHeader
import app.trace.android.ui.detail.DetailText
import app.trace.android.ui.detail.RelatedSection
import app.trace.android.ui.detail.openRelatedNote
import app.trace.android.ui.detail.rememberRelatedNotes
import app.trace.android.ui.components.SectionLabel
import app.trace.android.ui.components.sectionLabelGap
import app.trace.android.voice.VoicePlayer
import java.io.File

/**
 * One note, full screen: first to read, then to edit in place (UI refresh, decisions 280-282).
 *
 * Reading (how it opens): the title (the first line, or the start of a voice transcript), a meta line
 * "Voice note · 0:42 · 5 Dec 2026, 10:15 am", the #tags typed in the note as chips, the ▶ player or the
 * image, then the text under a small label.
 *
 * Editing: tap anywhere on the text (the cursor goes where you tapped) or the ✎ pencil. The screen then
 * becomes the plain editor it always was, with the keyboard open. So editing still takes one tap, as
 * before the refresh: tapping the text was already how you started typing.
 *
 * - ← or the back gesture: save and return to the list (in both views).
 * - Share icon: send the text to another app through Android's share sheet.
 * - Ask: questions about this note only, answered by Gemma (decision 236). Saves first.
 * - Bin icon: delete; the list then shows "Note deleted · Undo".
 * - Emptying the text and going back also deletes (with the same Undo).
 * - "Related" at the bottom (decision 283): up to 3 notes close in meaning; tapping one opens it.
 */
@Composable
fun NoteEditorScreen(
    note: Note,
    onClose: (NoteEdit) -> Unit,
    onDelete: (NoteEdit) -> Unit,
    onAsk: ((NoteEdit) -> Unit)? = null,
    // You paused typing, or Trace left the screen (home, another app, an app shortcut): save the text, keep the
    // note open (decisions 320, 850).
    onSave: (NoteEdit) -> Unit = {},
    // Text and title that couldn't be saved a moment ago: the editor starts with them (decision 822).
    unsaved: Pair<String, String?>? = null,
    // Opened from something that was found: the page opens there, marked (decision 851).
    openAt: OpenAt? = null,
) {
    // The text being edited, with the cursor (TextFieldValue = text + selection). Survives rotation and
    // Trace's lock screen; keyed on note.id so a different note never inherits another one's draft. Also
    // keyed on transcriptPending: when a voice note's transcript arrives while it's open, the draft starts
    // over from the transcript. (Otherwise the empty draft from before would be saved over it on back,
    // deleting the note.)
    var draft by rememberSaveable(note.id, note.transcriptPending, stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(unsaved?.first ?: note.text))
    }
    // Undo and Redo (decision 806): kept while the note is open, through rotation and the lock screen like the
    // draft, and started over with it when a transcript arrives.
    var history by rememberSaveable(note.id, note.transcriptPending, stateSaver = EditHistorySaver) { mutableStateOf(EditHistory()) }
    // The saved text the draft started from. When the note changes underneath (a task ticked on the widget or the
    // Tasks screen ticks its line here) and nothing was typed, the draft follows it; otherwise going back would
    // save the old text over that tick (decision 800).
    var savedText by rememberSaveable(note.id, note.transcriptPending) { mutableStateOf(note.text) }
    // This screen's own saves on their way through the database: not a change underneath (decision 850).
    var ownSaves by rememberSaveable(note.id, note.transcriptPending, stateSaver = OwnSavesSaver) { mutableStateOf(OwnSaves()) }
    // The text and title when editing started, for the Undo of a note you emptied; null = not edited yet.
    var textBefore by rememberSaveable(note.id, note.transcriptPending) { mutableStateOf<String?>(null) }
    var titleBefore by rememberSaveable(note.id, note.transcriptPending) { mutableStateOf<String?>(null) }
    LaunchedEffect(note.id, note.transcriptPending, note.text, note.title) {
        val arrived = ownSaves.arrived(note.text, note.title)
        if (arrived != null) {
            ownSaves = arrived
            return@LaunchedEffect
        }
        ownSaves = OwnSaves()
        OpenNoteText.follow(base = savedText, draft = draft.text, saved = note.text)?.let { new ->
            if (textBefore == draft.text) textBefore = new
            history = history.changedUnderneath(draft.text, new)
            draft = TextFieldValue(new, TextRange(draft.selection.start.coerceAtMost(new.length)))
        }
        savedText = note.text
    }
    val unsavedTitle = unsaved != null && unsaved.second != note.title
    // The Title line (decision 620), like Google Keep's. A screenshot without a title of yours starts with
    // Gemma's (decision 622), so you can change it; left as it is, nothing is saved.
    var titleDraft by rememberSaveable(note.id) {
        mutableStateOf(if (unsavedTitle) unsaved?.second.orEmpty() else DetailText.editableTitle(note))
    }
    var titleTouched by rememberSaveable(note.id) { mutableStateOf(unsavedTitle) }
    // Reading or editing. Every note opens for reading; kept through the lock screen like the draft.
    var editing by rememberSaveable(note.id, note.transcriptPending) { mutableStateOf(false) }
    // Where the cursor goes when editing starts: the title (tapped the title) or the text.
    var focusTitle by rememberSaveable(note.id) { mutableStateOf(false) }
    // Nothing to edit while a voice note's transcript is still coming (typing would race with it).
    val canEdit = !note.transcriptPending
    // ⋮ → Make tasks (decision 664); null for notes other than typed ones.
    val noteTasks = app.trace.android.tasks.rememberNoteTasks(note, draft.text)
    val text = draft.text
    val title = DetailText.titleToSave(note, titleDraft, titleTouched)

    // Every change you make while editing goes through these two, so Undo knows it.
    fun changeDraft(new: TextFieldValue) {
        history = history.record(EditHistory.Field.TEXT, draft.text, draft.selection.min, new.text, new.selection.min, System.currentTimeMillis())
        draft = new
    }
    fun changeTitle(new: String) {
        history = history.record(EditHistory.Field.TITLE, titleDraft, titleDraft.length, new, new.length, System.currentTimeMillis())
        titleDraft = new
        titleTouched = true
    }
    fun show(change: EditHistory.Change?) {
        if (change == null) {
            history = EditHistory() // the steps don't fit the text any more: better no Undo than a wrong one
            return
        }
        history = change.history
        when (change.field) {
            EditHistory.Field.TEXT -> draft = TextFieldValue(change.text, TextRange(change.cursor))
            EditHistory.Field.TITLE -> { titleDraft = change.text; titleTouched = true }
        }
    }

    // What this screen hands over to be saved, closed or deleted.
    fun edit(newText: String = text) = NoteEdit(
        newText, title,
        before = textBefore?.let { note.copy(text = it, title = titleBefore) } ?: note,
        force = ownSaves.waiting.isNotEmpty(),
    )

    // Saves and stays open. What's typed is now the saved text, so a tick made elsewhere meanwhile counts as a
    // change underneath and the draft follows it (decision 800). An emptied note isn't saved: only going back
    // decides that.
    fun save(newText: String = text) {
        if (!canEdit || !NoteRepository.keepsDraft(note, newText, title) || !ownSaves.needed(newText, title, note)) return
        onSave(edit(newText))
        ownSaves = ownSaves.plus(newText, title)
        savedText = newText
    }

    // Kept a second after you stop typing: if Android or a crash ends Trace while the note is open, the text is
    // safe (decision 850). Each letter starts the wait again.
    LaunchedEffect(text, title, editing) {
        if (!editing) return@LaunchedEffect
        delay(TYPING_PAUSE_MS)
        save()
    }

    fun beforeEditing() {
        if (editing) return
        textBefore = draft.text
        titleBefore = title
    }

    fun startEditing(at: Int) {
        if (!canEdit) return
        beforeEditing()
        draft = draft.copy(selection = TextRange(at.coerceIn(0, draft.text.length)))
        focusTitle = false
        editing = true
    }

    fun startEditingTitle() {
        if (!canEdit) return
        beforeEditing()
        focusTitle = true
        editing = true
    }

    // A box ticked while reading (decision 332): "[ ]" <-> "[x]" in the text, saved at once without
    // closing the note, the same save as leaving Trace with the note open (decision 320).
    val traceApp = LocalContext.current.applicationContext as app.trace.android.TraceApplication
    val tickLog = traceApp.tickLog
    fun toggleBox(mark: Int) {
        if (!canEdit) return
        val toggled = Checklist.toggle(draft.text, mark)
        if (toggled == draft.text) return
        // When it was ticked, for the timeline (decision 604): a note's text keeps only the "x".
        tickLog.boxTapped(note.id, draft.text, toggled, mark, System.currentTimeMillis())
        // A task made from this line is ticked with it (decision 663).
        val before = draft.text
        traceApp.appScope.launch { traceApp.tasks.noteTextChanged(note.id, before, toggled) }
        history = history.changedUnderneath(before, toggled) // Undo is for typing: it keeps the tick
        draft = draft.copy(text = toggled) // same length, so the cursor position stays valid
        save(toggled)
    }

    // "Make checklist" and its Undo (decision 665): the whole text changes while reading, saved at once like a tick.
    fun replaceText(new: String) {
        if (!canEdit || new == draft.text) return
        changeDraft(TextFieldValue(new, TextRange(new.length)))
        save(new)
    }

    // While this screen is shown, the system back gesture saves and closes
    // (instead of leaving the app).
    BackHandler { onClose(edit()) }
    // A tapped reminder for another note: save this one first, as back does (ui/OpenNoteRequests.kt).
    SaveBeforeOpeningAnother(note.id) { onClose(edit()) }
    // The widget's Note or Voice button (or the tile) while this note is open: save it and go to the list (decision 418).
    SaveBeforeNewCapture { onClose(edit()) }
    // Leaving Trace with an edit not yet saved: an app shortcut (which restarts Trace's screens) or swiping
    // Trace away from Recents would otherwise lose it (decision 320). ON_STOP = no longer on screen.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        save()
    }

    val context = LocalContext.current
    // Voice notes: one player for both views. movableContentOf lets the same player (and what it's
    // doing) move between the reading and editing layouts, so tapping the transcript to fix a word
    // while listening doesn't stop the recording. Plain VoicePlayer(...) calls in each view would be
    // two different players to Compose, and switching would close one and start the other from scratch.
    val voicePlayer = remember(note.id, note.audioFile) {
        note.audioFile?.let { name ->
            val file = File(File(context.filesDir, "voice"), name)
            movableContentOf { modifier: Modifier -> VoicePlayer(file, note.audioDurationMs ?: 0, modifier) }
        }
    }
    // Up to 3 notes close in meaning, found in the background (decision 283); empty = no section.
    val related = rememberRelatedNotes(note)
    // Text notes can carry several images (decisions 370, 624): the picker, and "Reading the image…" meanwhile.
    val attacher = rememberImageAttacher(note.id)

    // What's on screen now, unsaved edits included (DECISIONS.md #116), after a short context (#212).
    val onShare = {
        val shared = ShareText.note(
            text = text,
            // Your title, or a screenshot's Gemma title (decision 621); none = as before.
            title = NoteTitle.clean(title) ?: DetailText.screenshotTitle(note.copy(title = title)),
            type = note.type,
            createdAt = formatDateTime(note.createdAt),
            editedAt = note.editedAt?.let(::formatDateTime),
            sourceApp = note.sourceApp,
        )
        shareText(context, shared, "Note")
    }.takeIf { text.isNotBlank() }
    // Hidden while there's nothing to ask about (empty, or the transcript is still coming).
    val onAskNote = onAsk?.let { ask -> { ask(edit()) } }?.takeIf { text.isNotBlank() && !note.transcriptPending }
    // Add images to a text note, as many as you like (decisions 370, 624); "Remove image" sits under each.
    val onAttachImage = attacher.pick.takeIf { note.type == NoteType.TEXT && !attacher.busy }
    // The top bar takes a tint once the page scrolls under it; the bottom toolbar slides away while you
    // scroll down to read and comes back when you scroll up (decision 618).
    val topBarScroll = TopAppBarDefaults.pinnedScrollBehavior()
    val toolbarScroll = FloatingToolbarDefaults.exitAlwaysScrollBehavior(exitDirection = FloatingToolbarExitDirection.Bottom)

    Scaffold(
        modifier = Modifier.nestedScroll(topBarScroll.nestedScrollConnection).nestedScroll(toolbarScroll),
        topBar = {
            EditorTopBar(
                editing = editing,
                onBack = { onClose(edit()) },
                // While editing, Share and Delete move into ⋮ to make room for Undo and Redo (decision 806).
                onDelete = { onDelete(edit()) }.takeIf { !editing },
                onShare = onShare.takeIf { !editing },
                onUndo = { show(history.undo(titleDraft, draft.text)) }.takeIf { editing },
                onRedo = { show(history.redo(titleDraft, draft.text)) }.takeIf { editing },
                canUndo = history.undo.isNotEmpty(),
                canRedo = history.redo.isNotEmpty(),
                // While reading, Ask and the image button live in the bottom toolbar; while editing (keyboard up), here.
                // Greyed out, not hidden, while there's no text: hiding it moved Undo away just after you deleted
                // everything (decision 807).
                onAsk = onAsk?.let { ask -> { ask(edit()) } }.takeIf { editing },
                canAsk = onAskNote != null,
                // While editing: make the cursor's line a checkbox line, or back (decision 333).
                onChecklist = { changeDraft(toggleChecklist(draft)) }.takeIf { editing },
                onAttachImage = onAttachImage.takeIf { editing },
                // ⋮ > Remind me (reminders/ReminderUi.kt), Make tasks (tasks/NoteTasksUi.kt, decision 664)
                menu = { ReminderMenuButton(note) { close ->
                    noteTasks?.MenuItems(close)
                    if (editing) {
                        if (onShare != null) DropdownMenuItem(text = { Text("Share note") }, onClick = { close(); onShare() })
                        DropdownMenuItem(text = { Text("Delete note") }, onClick = { close(); onDelete(edit()) })
                    }
                } },
                scrollBehavior = topBarScroll,
            )
        },
        floatingActionButton = {
            if (!editing) {
                ReadingToolbar(
                    onAsk = onAskNote,
                    onAttachImage = onAttachImage,
                    // The pencil: start editing with the cursor at the end. None while a transcript is coming.
                    onEdit = { startEditing(text.length) }.takeIf { canEdit },
                    scrollBehavior = toolbarScroll,
                )
            }
        },
        floatingActionButtonPosition = FabPosition.Center,
    ) { innerPadding ->
        if (editing) {
            // continueChecklist: Enter on a box line starts the next box (decision 333).
            EditView(
                note, draft, onChange = { changeDraft(continueChecklist(draft, it)) }, innerPadding, voicePlayer, attacher,
                title = titleDraft, onTitleChange = ::changeTitle, focusTitle = focusTitle,
            )
        } else {
            ReadView(
                note.copy(title = title), text, innerPadding, related, voicePlayer, attacher,
                onEditAt = ::startEditing,
                onEditTitle = ::startEditingTitle,
                onToggleBox = ::toggleBox,
                onReplaceText = ::replaceText,
                openAt = openAt,
                onOpenRelated = { other ->
                    // Another text, voice or screenshot note replaces this one: save this one first, as back does.
                    // A conversation opens on top instead, and back returns here.
                    if (other.type != NoteType.CONVERSATION) onClose(edit())
                    openRelatedNote(context, other, fromOutsideMain = false)
                },
            )
        }
    }
}

/** How often the page scrolls to the words it opened for, 150 ms apart. */
private const val LANDING_TRIES = 8

/** [text] with the found words marked as in the search list, on a light tint over the whole sentence. */
@Composable
private fun rememberLandingMarks(text: String, landing: NoteLanding?): AnnotatedString {
    val tint = MaterialTheme.colorScheme.surfaceContainerHighest
    val background = MaterialTheme.colorScheme.tertiaryContainer
    val foreground = MaterialTheme.colorScheme.onTertiaryContainer
    return remember(text, landing?.marks, landing?.line, tint, background, foreground) {
        buildAnnotatedString {
            append(text)
            landing?.line?.let { addStyle(SpanStyle(background = tint), it.first, it.last + 1) }
            for (r in landing?.marks.orEmpty()) addStyle(SpanStyle(background = background, color = foreground), r.first, r.last + 1)
        }
    }
}

/** How long typing must pause before the open note is saved. */
private const val TYPING_PAUSE_MS = 1_000L

private val OwnSavesSaver = listSaver<OwnSaves, List<String?>>(
    save = { saves -> saves.waiting.map { listOf(it.text, it.title) } },
    restore = { rows -> OwnSaves(rows.map { (text, title) -> OwnSaves.Saved(text.orEmpty(), title) }) },
)

/**
 * Reading: one scrolling page with the header, the player or image, and the text.
 * [onEditAt] gets the position in the note's text that was tapped.
 */
@Composable
private fun ReadView(
    note: Note,
    text: String,
    innerPadding: PaddingValues,
    related: List<Note>,
    voicePlayer: (@Composable (Modifier) -> Unit)?,
    attacher: ImageAttacher,
    onEditAt: (Int) -> Unit,
    onEditTitle: () -> Unit,
    onToggleBox: (Int) -> Unit,
    onReplaceText: (String) -> Unit,
    onOpenRelated: (Note) -> Unit,
    openAt: OpenAt? = null,
) {
    // Where to scroll to, once: not again after a rotation, or when you come back from editing.
    var landed by rememberSaveable(note.id, openAt) { mutableStateOf(false) }
    val landing = remember(text, openAt) { openAt?.let { NoteLanding.find(it, text) } }?.let { if (landed) it.copy(scrollTo = null) else it }
    val words = openAt?.words.orEmpty()
    val scroll = rememberScrollState()
    // Your own scrolling wins at once.
    LaunchedEffect(scroll) { scroll.interactionSource.interactions.collect { if (it is DragInteraction.Start) landed = true } }
    // [note].title is the title being edited (unsaved too). With one, the whole text is the body (decision 620).
    val ownTitle = note.ownTitle
    val split = remember(text) { DetailText.splitTitle(text) }
    // A text note that starts with a box ("[ ] milk") has no title line: every line is a list item.
    val titleIsBox = ownTitle == null && note.type == NoteType.TEXT && Checklist.isBox(split.title)
    // The title follows the text as you edit it (the saved note's title would lag until you go back).
    val shown = note.copy(text = text)
    val tags = remember(text) { if (note.type == NoteType.CONVERSATION) emptyList() else hashtags(text, DetailText.MAX_TAGS) }
    val bodyStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)
            .verticalScroll(scroll)
            // bottom 112 dp: the last lines can scroll up above the floating toolbar.
            .padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 112.dp),
    ) {
        val textNoteTitle = ownTitle == null && note.type == NoteType.TEXT && !split.isPreview && split.title.isNotEmpty() && !titleIsBox
        val meta = DetailText.meta(note, ::formatDateTime)
        if (ownTitle != null && !note.transcriptPending) {
            // Your own title (decision 620): tapping it edits it.
            DetailKindLine(meta, note.type, Modifier.padding(bottom = 8.dp))
            TappableText(
                ownTitle,
                detailTitleStyle().copy(color = MaterialTheme.colorScheme.onSurface),
                onTapAt = { onEditTitle() },
                landing = NoteLanding(Landing.marks(ownTitle, words), null, null),
            )
            DetailHeader(title = null, meta = meta, tags = tags, showMeta = false)
        } else if (titleIsBox) {
            DetailHeader(title = null, meta = meta, tags = tags, type = note.type)
        } else if (textNoteTitle) {
            // A text note's title IS its first line: tapping it edits it, cursor where you tapped. So it stays
            // here in the page (big and bold) instead of moving into a large top bar.
            DetailKindLine(meta, note.type, Modifier.padding(bottom = 8.dp))
            TappableText(
                split.title,
                // The same look as DetailHeader's title.
                detailTitleStyle().copy(color = MaterialTheme.colorScheme.onSurface),
                onTapAt = { onEditAt(split.titleStart + it) },
                landing = landing?.within(split.titleStart, split.titleStart + split.title.length),
                onLanded = { landed = true },
            )
            DetailHeader(title = null, meta = meta, tags = tags, showMeta = false)
        } else {
            DetailHeader(title = DetailText.title(shown), meta = meta, tags = tags, type = note.type)
        }
        // "⏰ Tomorrow 9:00 am ×" and "Task found … Add reminder?" (reminders/ReminderUi.kt); nothing when not needed.
        ReminderChip(note.id, Modifier.padding(top = 8.dp))
        app.trace.android.tasks.LinkedTasksChip(note, Modifier.padding(top = 4.dp)) // decision 664
        // A typed task list without boxes: "Make checklist" (decision 665). One banner at a time, so "Task found" waits.
        val listBanner = MakeChecklistBanner(note, text, onReplaceText, Modifier.padding(top = 8.dp))
        TaskFoundBanner(note, text, Modifier.padding(top = 8.dp), hidden = listBanner)

        // Voice notes: the recording, playable, above its transcript.
        voicePlayer?.invoke(Modifier.padding(top = 8.dp))
        // Screenshot notes: the image (tap to zoom) above the text read from it. A text note's attached images
        // (decisions 370, 624) show the same way, each with its own text folded under it, apart from what you typed.
        if (note.type == NoteType.SCREENSHOT) note.imageFile?.let { ScreenshotImage(it, Modifier.padding(top = 12.dp)) }
        if (note.type == NoteType.TEXT) AttachedImages(note)
        if (attacher.busy) AttachingImageLine(Modifier.padding(top = 12.dp))
        // A screenshot's key details written by Gemma (decision 376), above the text they came from.
        val details = remember(note.type, note.summary) { DetailText.screenshotDetails(note) }
        if (details.isNotEmpty()) {
            SectionLabel("Key details (by Gemma)", Modifier.sectionLabelGap())
            for (detail in details) {
                Text(highlightMatches("• $detail", words), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            }
        }

        when {
            note.transcriptPending -> {
                SectionLabel("Transcript", Modifier.sectionLabelGap())
                Text(
                    "The transcript appears here when it's ready.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            note.type == NoteType.SCREENSHOT && text.isBlank() -> {
                SectionLabel("Text in the image", Modifier.sectionLabelGap())
                Text(
                    "No text was found in this image. Tap here to add your own.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().pointerInput(Unit) { detectTapGestures { onEditAt(0) } },
                )
            }
            note.type == NoteType.TEXT && text.isBlank() -> Text(
                if (note.hasAttachedImage) "Tap here to write about this image." else "This note is empty. Tap here to write, or go back to delete it.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp).fillMaxWidth().pointerInput(Unit) { detectTapGestures { onEditAt(0) } },
            )
            else -> {
                when (note.type) {
                    NoteType.VOICE -> SectionLabel("Transcript", Modifier.sectionLabelGap())
                    NoteType.SCREENSHOT -> SectionLabel("Text in the image", Modifier.sectionLabelGap())
                    else -> Spacer(Modifier.height(12.dp))
                }
                // A text note: the lines under its title. A voice or screenshot note's title is only a
                // preview, so its text is shown whole. [start]: where the shown part begins in the text.
                val (start, body) = if (note.type == NoteType.TEXT && !titleIsBox && ownTitle == null) split.bodyStart to split.body(text) else 0 to text
                // "[ ] " lines become tappable boxes; other text is as before (decision 332).
                if (body.isNotEmpty()) {
                    ChecklistBody(body, bodyStyle, onTapAt = { onEditAt(start + it) }, onToggle = { onToggleBox(start + it) },
                        landing = landing?.within(start, text.length), onLanded = { landed = true })
                }
            }
        }
        RelatedSection(related, onOpen = onOpenRelated, Modifier.padding(top = 16.dp))
    }
}

/**
 * Editing: the editor as it was before the refresh. The meta line on top, the player or image,
 * then the whole text in a box-less field that fills the screen, cursor where you tapped and the
 * keyboard open.
 */
@Composable
private fun EditView(
    note: Note,
    draft: TextFieldValue,
    onChange: (TextFieldValue) -> Unit,
    innerPadding: PaddingValues,
    voicePlayer: (@Composable (Modifier) -> Unit)?,
    attacher: ImageAttacher,
    title: String,
    onTitleChange: (String) -> Unit,
    focusTitle: Boolean,
) {
    val focus = remember { FocusRequester() }
    val titleFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    // Straight into typing: you asked to edit by tapping the text, the title or the pencil.
    LaunchedEffect(Unit) {
        if (focusTitle && !note.transcriptPending) titleFocus.requestFocus() else focus.requestFocus()
        keyboard?.show()
    }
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
            text = DetailText.meta(note, ::formatDateTime),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 12.dp),
        )
        // Voice notes: the recording, playable, above its transcript (the same player as while reading).
        voicePlayer?.invoke(Modifier.padding(bottom = 12.dp))
        // The Title line (decision 620): one line, above the text; Enter jumps to the text.
        if (!note.transcriptPending) {
            TitleField(title, onTitleChange, onNext = { focus.requestFocus() }, Modifier.focusRequester(titleFocus))
        }
        // The text field fills the rest; the images scroll with the page above it.
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            // Screenshot notes: the image (tap to zoom) above the text read from it; a text note's images.
            if (note.type == NoteType.SCREENSHOT) note.imageFile?.let { ScreenshotImage(it, Modifier.padding(bottom = 12.dp)) }
            if (note.type == NoteType.TEXT) AttachedImages(note, Modifier.padding(bottom = 12.dp))
            if (attacher.busy) AttachingImageLine(Modifier.padding(bottom = 12.dp))
        }
        // BasicTextField: a text field with no box or underline, so the
        // note reads like a page. It scrolls by itself when the text is long.
        BasicTextField(
            value = draft,
            onValueChange = onChange,
            // weight(1f): fill all the height left, so tapping anywhere below
            // the text still puts the cursor in the note.
            modifier = Modifier.fillMaxWidth().weight(1f).focusRequester(focus),
            // copy() on a style = same style with one value changed.
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            // Never reached while a transcript is pending (no pencil then); kept as a safety net.
            readOnly = note.transcriptPending,
        )
    }
}

/** The editor's Title line (decision 620): no box, a "Title" hint while empty, one line. */
@Composable
private fun TitleField(title: String, onChange: (String) -> Unit, onNext: () -> Unit, modifier: Modifier = Modifier) {
    val style = MaterialTheme.typography.titleLarge
    BasicTextField(
        value = title,
        // A pasted line break becomes a space: a title is one line.
        onValueChange = { onChange(it.replace('\n', ' ').take(NoteTitle.MAX)) },
        singleLine = true,
        textStyle = style.copy(color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
        keyboardActions = KeyboardActions(onNext = { onNext() }),
        decorationBox = { inner ->
            Box {
                if (title.isEmpty()) Text("Title", style = style, color = MaterialTheme.colorScheme.onSurfaceVariant)
                inner()
            }
        },
        modifier = modifier.fillMaxWidth().padding(bottom = 12.dp).semantics { contentDescription = "Title" },
    )
}

/**
 * Text that turns a tap (or a long press) into the position of the character under the finger,
 * so editing can start with the cursor exactly there. TalkBack gets an "Edit" action instead.
 */
@Composable
internal fun TappableText(
    text: String,
    style: TextStyle,
    onTapAt: (Int) -> Unit,
    modifier: Modifier = Modifier,
    // What was found here (decision 851): marked, and scrolled to until [onLanded].
    landing: NoteLanding? = null,
    onLanded: () -> Unit = {},
) {
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val requester = remember { BringIntoViewRequester() }
    val scrollTo = landing?.scrollTo?.coerceAtMost(text.length)
    val done by rememberUpdatedState(onLanded)
    if (scrollTo != null) {
        val above = with(LocalDensity.current) { 96.dp.toPx() }
        val below = with(LocalDensity.current) { 200.dp.toPx() } // clear of the floating toolbar
        LaunchedEffect(scrollTo, layout != null) {
            if (layout == null) return@LaunchedEffect
            // For a moment, not once: an image above loads after the text and pushes it down again.
            repeat(LANDING_TRIES) {
                layout?.let { l ->
                    if (scrollTo <= l.layoutInput.text.length) {
                        val at = l.getCursorRect(scrollTo)
                        requester.bringIntoView(Rect(0f, at.top - above, 1f, at.bottom + below))
                    }
                }
                delay(150)
            }
            done()
        }
    }
    val marked = rememberLandingMarks(text, landing)
    fun at(position: Offset) = layout?.getOffsetForPosition(position) ?: text.length
    Text(
        marked,
        style = style,
        onTextLayout = { layout = it },
        modifier = modifier
            .fillMaxWidth()
            .bringIntoViewRequester(requester)
            .pointerInput(text) { detectTapGestures(onTap = { onTapAt(at(it)) }, onLongPress = { onTapAt(at(it)) }) }
            .semantics { onClick(label = "Edit") { onTapAt(text.length); true } },
    )
}

/** Lets rememberSaveable keep the undo history: Android can store lists of texts and numbers, not our class. */
private val EditHistorySaver = listSaver<EditHistory, Any>(save = { it.toSaved() }, restore = { EditHistory.fromSaved(it) })

/**
 * What TalkBack (and a uiautomator dump) calls the top bar's back arrow (decision 328). While reading there's
 * nothing to save, so it's just "Back"; while editing, back saves the text first.
 */
internal fun backButtonLabel(editing: Boolean): String = if (editing) "Save and go back" else "Back"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditorTopBar(
    editing: Boolean,
    onBack: () -> Unit,
    onDelete: (() -> Unit)?,
    onShare: (() -> Unit)?,
    onAsk: (() -> Unit)?,
    canAsk: Boolean = true,
    onUndo: (() -> Unit)? = null,
    onRedo: (() -> Unit)? = null,
    canUndo: Boolean = false,
    canRedo: Boolean = false,
    onChecklist: (() -> Unit)? = null,
    onAttachImage: (() -> Unit)? = null,
    menu: @Composable () -> Unit = {},
    scrollBehavior: TopAppBarScrollBehavior? = null,
) {
    TopAppBar(
        title = {},
        navigationIcon = {
            // contentDescription is what TalkBack (the screen reader) says.
            IconButton(onClick = onBack, shapes = IconButtonDefaults.shapes()) {
                Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = backButtonLabel(editing))
            }
        },
        actions = {
            // While editing: take the last step back, or put it back again (decision 806).
            if (onUndo != null) {
                IconButton(onClick = onUndo, enabled = canUndo, shapes = IconButtonDefaults.shapes()) {
                    Icon(painterResource(R.drawable.ic_undo), contentDescription = "Undo")
                }
            }
            if (onRedo != null) {
                IconButton(onClick = onRedo, enabled = canRedo, shapes = IconButtonDefaults.shapes()) {
                    Icon(painterResource(R.drawable.ic_redo), contentDescription = "Redo")
                }
            }
            // While editing: the cursor's line becomes a checkbox line ("[ ] "), or stops being one.
            if (onChecklist != null) {
                IconButton(onClick = onChecklist, shapes = IconButtonDefaults.shapes()) {
                    Icon(painterResource(R.drawable.ic_checkbox_line), contentDescription = "Checkbox line")
                }
            }
            // Attach an image (decision 370): only on a text note without one.
            if (onAttachImage != null) {
                IconButton(onClick = onAttachImage, shapes = IconButtonDefaults.shapes()) {
                    Icon(painterResource(R.drawable.ic_image), contentDescription = "Attach image")
                }
            }
            // Ask Gemma about this note only (decision 236). A word, not an icon: clearer than any symbol.
            if (onAsk != null) {
                TextButton(onClick = onAsk, enabled = canAsk, shapes = ButtonDefaults.shapes()) { Text("Ask") }
            }
            // Share the text with another app (Claude, ChatGPT, mail…). Hidden while there's no text.
            if (onShare != null) {
                IconButton(onClick = onShare, shapes = IconButtonDefaults.shapes()) {
                    Icon(painterResource(R.drawable.ic_share), contentDescription = "Share note")
                }
            }
            if (onDelete != null) {
                IconButton(onClick = onDelete, shapes = IconButtonDefaults.shapes()) {
                    Icon(painterResource(R.drawable.ic_delete), contentDescription = "Delete note")
                }
            }
            menu()
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
            scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
        scrollBehavior = scrollBehavior,
    )
}

/**
 * While reading: a floating toolbar at the bottom (decision 618) with "Ask this note" and, on a text note
 * without an image, "Attach image"; the Edit button (✎) rides on its right. Nothing at all when none of
 * them applies (a voice note whose transcript is still coming).
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ReadingToolbar(
    onAsk: (() -> Unit)?,
    onAttachImage: (() -> Unit)?,
    onEdit: (() -> Unit)?,
    scrollBehavior: FloatingToolbarScrollBehavior,
) {
    if (onAsk == null && onAttachImage == null && onEdit == null) return
    val items: @Composable RowScope.() -> Unit = {
        if (onAsk != null) {
            FilledTonalButton(onClick = onAsk, shapes = ButtonDefaults.shapes()) {
                Icon(painterResource(R.drawable.ic_home_ask), contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Ask this note", maxLines = 1)
            }
        }
        if (onAttachImage != null) {
            IconButton(onClick = onAttachImage, shapes = IconButtonDefaults.shapes()) {
                Icon(painterResource(R.drawable.ic_image), contentDescription = "Attach image")
            }
        }
    }
    if (onEdit != null) {
        HorizontalFloatingToolbar(
            expanded = true,
            floatingActionButton = {
                FloatingToolbarDefaults.VibrantFloatingActionButton(onClick = onEdit) {
                    Icon(painterResource(R.drawable.ic_detail_edit), contentDescription = "Edit note")
                }
            },
            scrollBehavior = scrollBehavior,
            content = items,
        )
    } else {
        HorizontalFloatingToolbar(expanded = true, scrollBehavior = scrollBehavior, content = items)
    }
}
