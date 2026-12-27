@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package app.trace.android.conversation

import androidx.compose.runtime.snapshotFlow
import app.trace.android.ui.Drafts
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import app.trace.android.lock.setLockedContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import app.trace.android.data.NoteType
import app.trace.android.ui.theme.BackButton
import app.trace.android.ui.theme.ShapedLetter
import app.trace.android.ui.theme.WavyProgress
import app.trace.android.ui.theme.speakerColours
import app.trace.android.ui.theme.speakerNameColour
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.activity.compose.BackHandler
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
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
import androidx.compose.runtime.toMutableStateList
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.horizontalScroll
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.trace.android.ask.openAskAbout
import app.trace.android.R
import app.trace.android.correction.Checked
import app.trace.android.correction.LineCorrection
import app.trace.android.data.Fix
import app.trace.android.TraceApplication
import app.trace.android.data.ConversationSegment
import android.widget.Toast
import app.trace.android.data.Bookmark
import androidx.compose.ui.text.style.TextOverflow
import app.trace.android.data.Note
import app.trace.android.data.Person
import app.trace.android.people.openPeople
import app.trace.android.models.openSpeechModels
import app.trace.android.ui.components.SectionLabel
import app.trace.android.ui.components.sectionLabelGap
import app.trace.android.reminders.ReminderChip
import app.trace.android.reminders.SuggestedReminders
import app.trace.android.reminders.ReminderDialogHost
import app.trace.android.ui.conversationName
import app.trace.android.ui.conversationTitle
import app.trace.android.ui.detail.DetailHeader
import app.trace.android.ui.detail.DetailText
import app.trace.android.ui.detail.RelatedSection
import app.trace.android.ui.detail.rememberRelatedNotes
import app.trace.android.ui.formatDateTime
import app.trace.android.search.KeywordSearch
import app.trace.android.ui.ConversationLanding
import app.trace.android.ui.AfterOpenNote
import app.trace.android.ui.OpenAt
import app.trace.android.ui.openNote
import app.trace.android.ui.ShareText
import app.trace.android.ui.highlightMatches
import app.trace.android.ui.shareText
import app.trace.android.voice.Playback
import app.trace.android.voice.formatDuration
import app.trace.android.voice.rememberPlayback
import app.trace.speech.ConversationLanguage
import app.trace.speech.HindiText
import app.trace.speech.Romanizer
import app.trace.speech.SpeakerLabels
import java.io.File
import app.trace.android.errors.ErrorLog
import app.trace.android.errors.attempt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Opens one conversation, at the line [at] is about when given (decision 851). */
fun openConversation(context: Context, noteId: Long, at: OpenAt? = null) {
    val intent = Intent(context, ConversationActivity::class.java).putExtra(EXTRA_NOTE_ID, noteId)
    context.startActivity(at?.putInto(intent) ?: intent)
}

private const val EXTRA_NOTE_ID = "noteId"

/**
 * One conversation, as one scrolling page (UI refresh, decision 280): the title with
 * date · length · speakers, then "Summary", then "Transcript" with the turns (speaker and time).
 * The player sits at the bottom. Tap a turn to play from there; while playing, the current
 * turn is highlighted. "Roman" switches the text between the model's Devanagari and
 * Roman letters. DECISIONS.md #64. At the very end, "Related": up to 3 notes close in meaning (decision 283).
 */
class ConversationActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val noteId = intent.getLongExtra(EXTRA_NOTE_ID, -1)
        val conversations = (application as TraceApplication).conversations
        val openAt = OpenAt.from(intent)
        setLockedContent { AfterOpenNote { ConversationRoute(conversations, noteId, openAt, onBack = ::finish) } }
    }
}

/** The Undo bar's edits. In a ViewModel: turning the phone or the lock screen doesn't take the Undo away. */
private class PageUndo : ViewModel() {
    var speaker by mutableStateOf<Conversations.SpeakerUndo?>(null)
    var split by mutableStateOf<Conversations.SplitUndo?>(null)
}

@Composable
private fun ConversationRoute(conversations: Conversations, noteId: Long, openAt: OpenAt?, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // `remember(noteId)`: the same Flow object across redraws (a new one would restart the query).
    // A list of one or none, so that "not loaded yet" (null) and "there's no such conversation" (empty) stay apart.
    val loadedNote by remember(noteId) { conversations.observeNote(noteId).map(::listOfNotNull) }.collectAsStateWithLifecycle<List<Note>?>(initialValue = null)
    val note = loadedNote?.firstOrNull()
    val loadedLines by remember(noteId) { conversations.observeSegments(noteId) }.collectAsStateWithLifecycle<List<ConversationSegment>?>(initialValue = null)
    val segments = loadedLines.orEmpty()
    val work by conversations.work.collectAsStateWithLifecycle()
    val pending by remember { conversations.observePending() }.collectAsStateWithLifecycle(initialValue = 0)
    val choices = remember { PageChoices(context) }
    // Your last choice, for every conversation (decision 914).
    var roman by rememberSaveable { mutableStateOf(choices.roman) }
    // The model's exact words instead of the tidied text (DECISIONS.md #84).
    var exact by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var remind by rememberSaveable { mutableStateOf(false) } // the "Remind me" dialog (reminders/ReminderUi.kt)
    // Correcting a line (decisions 161-164): the line being edited, and what the last save taught.
    // Saved by id (rememberSaveable), so the Correct box, with what you typed, is still open after Trace's
    // lock screen (decision 230); the line itself comes from the database again.
    var editingId by rememberSaveable { mutableStateOf<Long?>(null) }
    // The Correct box can start with your words from a correction that wasn't placed (decision 247).
    var editingStart by rememberSaveable { mutableStateOf<String?>(null) }
    // An unsaved Correct box survives Trace leaving the screen (decision 331): opened again with what you typed.
    val drafts = remember { Drafts.of(context) }
    // Correcting line by line (decision 911): open or not, the line you're on (null = the end), and the lines checked.
    var correcting by rememberSaveable { mutableStateOf(false) }
    var correctingId by rememberSaveable { mutableStateOf<Long?>(null) }
    var correctingEnd by rememberSaveable { mutableStateOf(false) }
    // The line being stored: it stays on screen until it is, whatever happens to its row meanwhile (a split replaces it).
    var savingLine by remember { mutableStateOf<ConversationSegment?>(null) }
    // Null until worked out, and [checkedFor] the lines it was worked out for: new lines ("Transcribe again") look
    // unchecked until then, and starting would begin at the first one.
    var checked by remember { mutableStateOf<Set<Long>?>(null) }
    var checkedFor by remember { mutableStateOf<List<ConversationSegment>?>(null) }
    // Counts the checks: "This line is right" changes no line, so nothing else says the history grew.
    var checks by remember { mutableStateOf(0) }
    LaunchedEffect(noteId, segments, checks) {
        checked = conversations.checkedLines(noteId, segments)
        checkedFor = segments
    }
    val checkedFresh = checked != null && checkedFor === segments
    LaunchedEffect(noteId, segments.isNotEmpty()) {
        if (editingId == null && !correcting) drafts.correction(noteId)?.takeIf { d -> segments.any { it.id == d.segmentId } }?.let { editingId = it.segmentId }
    }
    val editing = editingId?.let { id -> segments.find { it.id == id } }
    var learned by remember { mutableStateOf<List<Conversations.Learned>>(emptyList()) }
    var alwaysAsk by remember { mutableStateOf<AlwaysFixAsk?>(null) }
    var confirmRetranscribe by remember { mutableStateOf<ConversationLanguage?>(null) }
    var retranscribeAsSame by remember { mutableStateOf(false) }
    val correctedByYou = segments.count { it.correctedBy == ConversationSegment.BY_YOU }
    // Fixes deleted elsewhere (My fixes, an older build) are taken out of this conversation's lines (decision 171).
    LaunchedEffect(noteId) { conversations.refreshFixes(noteId) }
    // Corrections no line shows any more, e.g. a line "Transcribe again" cut differently (decision 247).
    var unplaced by remember { mutableStateOf<List<Conversations.Unplaced>>(emptyList()) }
    LaunchedEffect(noteId, segments) { unplaced = conversations.unplacedCorrections(noteId) }
    var showUnplaced by rememberSaveable { mutableStateOf(false) }
    // Speakers' names (decision 390): shown instead of "Speaker 2" everywhere on this page.
    val names by remember(noteId) { conversations.observeNames(noteId) }.collectAsStateWithLifecycle(initialValue = emptyMap())
    // The speaker whose Rename / Merge box is open (decision 391).
    var speakerBox by rememberSaveable { mutableStateOf<Int?>(null) }
    // What Undo puts back after such an edit, or after lines were split at "name:-" (decision 630).
    val undos = viewModel { PageUndo() }
    // Only the newest of the two can be undone: each puts back every speaker as it was, so the older one took the newer edit along.
    fun undoable(speaker: Conversations.SpeakerUndo? = null, split: Conversations.SplitUndo? = null) {
        undos.speaker = speaker
        undos.split = split
    }
    // Lines corrected with markers before splitting existed, offered as "Split N lines you marked" (decision 636).
    var markedCount by remember { mutableStateOf(0) }
    LaunchedEffect(noteId, segments, names) { markedCount = conversations.markedLines(noteId).size }
    var hideMarked by rememberSaveable { mutableStateOf(false) }
    var confirmSplit by remember { mutableStateOf(false) }
    // "Sounds like Papa?" (decision 395): worked out again whenever the names here change.
    var suggestions by remember { mutableStateOf<List<Conversations.NameSuggestion>>(emptyList()) }
    val transcribed = note?.transcriptPending == false
    LaunchedEffect(note?.transcriptPending) { if (note?.transcriptPending == true) undoable() } // "Transcribe again": nothing left to undo
    LaunchedEffect(noteId, names, transcribed) { suggestions = if (transcribed) conversations.suggestions(noteId) else emptyList() }
    // ★ moments (decision 396).
    val moments by remember(noteId) { conversations.observeBookmarks(noteId) }.collectAsStateWithLifecycle(initialValue = emptyList())

    // Nothing is drawn before the lines are there: a list still without lines would lose the place you had scrolled to
    // before a rotation or the lock screen.
    val current = note.takeIf { loadedLines != null }
    // You deleted this conversation here: the page stays for a moment, with Undo (decision 916).
    var deleting by rememberSaveable { mutableStateOf(false) }
    var undone by remember { mutableStateOf(false) }
    LaunchedEffect(undone, current != null) {
        if (undone && current != null) { deleting = false; undone = false }
    }
    val failedSummaries by conversations.failedSummaries.collectAsStateWithLifecycle()
    // Recording type (DECISIONS.md #145): an English meeting's text is already in Roman letters.
    val language = ConversationLanguage.fromCode(current?.language)
    val file = current?.audioFile?.let { File(conversations.audioDir, it) }
    // Always a player object (a missing file just shows "missing"), so the screen's structure never changes.
    // It keeps where you paused through the lock screen, and the screen on while playing (Playback.kt, decisions 230, 231).
    // Keyed on the conversation, not its file: the file is only known once the note has loaded.
    val player = rememberPlayback(file, key = noteId)
    // The transcript's scroll position, here rather than inside SegmentList: one place for both of its uses below,
    // saved through the lock screen like everything rememberSaveable.
    val listState = rememberLazyListState()
    val lineLead = with(LocalDensity.current) { LINE_LEAD.roundToPx() }
    // Opened from a search result, an Ask source or the timeline: at that line, with its words marked (decision 851).
    // Only once: after a rotation or the lock screen the page stays where you left it.
    var landing by remember { mutableStateOf<ConversationLanding?>(null) }
    var landed by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(openAt, current != null, segments.isNotEmpty()) {
        if (openAt == null || current == null || segments.isEmpty()) return@LaunchedEffect
        val found = withContext(Dispatchers.Default) { ConversationLanding.find(openAt, segments) }
        landing = found
        if (landed) return@LaunchedEffect
        landed = true
        // Item 0 is the page's top part. A little space above, so you see what was said just before.
        found?.let { f -> listState.scrollToLine(segments.indexOfFirst { it.id == f.segmentId }, lineLead) }
    }
    // Up to 3 notes close in meaning to this conversation's summary, found in the background (decision 283).
    val related = rememberRelatedNotes(current)
    // The top bar takes a tint once the page scrolls under it (new look, decision 618).
    val topBarScroll = TopAppBarDefaults.pinnedScrollBehavior()
    // Tap a speaker chip: their lines stay bright, the others fade (new look); tap again for all.
    var pickedSpeaker by rememberSaveable { mutableStateOf<Int?>(null) }
    // Merged into someone, or gone after "Transcribe again": no one is picked, or every line would stay faded.
    val focusSpeaker = pickedSpeaker?.takeIf { p -> segments.any { ConversationText.speakerOf(it) == p } }
    // Find in this conversation (decision 852): what's typed (null = closed), the lines with it, and the one shown.
    var find by rememberSaveable { mutableStateOf<String?>(null) }
    var foundId by rememberSaveable { mutableStateOf<Long?>(null) }
    var matches by remember { mutableStateOf<List<Int>>(emptyList()) }
    // The words the page was opened for stay marked until you look for something else.
    var openedMarks by rememberSaveable { mutableStateOf(true) }
    // As shown, in Roman letters; the search itself matches both scripts.
    val finder = remember(segments, exact, find != null) {
        if (find == null) null else FindInLines(segments.map { ConversationText.lineText(it, roman = true, exact = exact) })
    }
    fun showMatch(line: Int?) {
        foundId = line?.let { segments.getOrNull(it)?.id }
        if (line != null) scope.launch { listState.scrollToLine(line, lineLead) }
    }
    LaunchedEffect(finder, find) {
        val query = find ?: return@LaunchedEffect
        if (segments.isEmpty()) return@LaunchedEffect // still loading after a rotation: the line shown isn't gone
        val lines = withContext(Dispatchers.Default) { finder?.matches(query).orEmpty() }
        matches = lines
        // Still on a line that matches (another letter typed, a rotation): stay there.
        val at = segments.indexOfFirst { it.id == foundId }
        if (at !in lines) showMatch(FindInLines.start(lines, from = (listState.firstVisibleItemIndex - 1).coerceAtLeast(0)))
    }
    val marked = when {
        find != null -> MarkedLines(KeywordSearch.words(find.orEmpty()), foundId)
        openedMarks -> MarkedLines(openAt?.words.orEmpty(), landing?.segmentId, landing?.words.orEmpty())
        else -> MarkedLines()
    }
    // To the line [to]; null = the end.
    fun goTo(to: ConversationSegment?) {
        correctingId = to?.id
        correctingEnd = to == null
    }
    fun startCorrecting(from: ConversationSegment? = null) {
        val known = checked?.takeIf { checkedFresh } ?: return
        if (from != null) choices.setCorrectFrom(noteId, from.startMs)
        // A line left half typed comes first: its words are still there.
        val half = drafts.correction(noteId)?.let { d -> segments.find { it.id == d.segmentId } }
        goTo(from ?: half ?: Checked.start(segments, known, choices.correctFrom(noteId)))
        player.pause()
        correcting = true
    }

    // The rest of the page keeps its place (scroll, player) while the correcting page is shown instead of it.
    val known = checked
    if (correcting && current != null && !current.transcriptPending && segments.isNotEmpty()) {
        val here = savingLine ?: segments.find { it.id == correctingId }
        if (known == null || (here == null && !checkedFresh)) {
            Surface(Modifier.fillMaxSize()) {} // for a moment, until it's clear where to go on
            return
        }
        // "Transcribe again" made new lines: go on at the first one not checked.
        val line = here ?: if (correctingEnd) null else Checked.start(segments, known, choices.correctFrom(noteId))
        LaunchedEffect(line?.id) { if (savingLine == null) goTo(line) }
        CorrectingPage(
            segments = segments,
            checked = known,
            current = line,
            names = names,
            speakers = speakerChoices(segments),
            player = player,
            hindi = language == ConversationLanguage.HINDI,
            saving = savingLine != null,
            learned = CorrectingText.learned(learned.takeLast(3).map { it.fromText to it.toText }),
            draftOf = { s -> drafts.correction(noteId)?.takeIf { it.segmentId == s.id } },
            onDraft = { s, pieces, speaker ->
                if (pieces == null) drafts.clearCorrection(s.id) else drafts.saveCorrection(Drafts.Correction(noteId, s.id, speaker, pieces))
            },
            onSave = { s, text, speaker ->
                player.pause()
                savingLine = s
                val next = Checked.next(segments, known, s)
                // Called once the line is stored; what it teaches is worked out while you're on the next line.
                fun stored() {
                    drafts.clearCorrection(s.id)
                    checks++
                    goTo(next)
                    savingLine = null
                }
                scope.launch {
                    var done = false
                    val ok = attempt(ErrorLog.Feature.SAVE) {
                        // "me:- kya ye sab? preeti bhabhi:- haa…" splits the line by speaker (decision 630).
                        val split = conversations.splitIfMarked(s, text, speaker)
                        val taught = if (split != null) {
                            undoable(split = split.undo)
                            done = true
                            stored()
                            split.learned
                        } else {
                            conversations.correctLine(s, text, speaker) { done = true; stored() }
                        }
                        // Shown in one card when you go back to the transcript.
                        learned = learned.filterNot { l -> taught.any { it.fixId == l.fixId } } + taught
                    }
                    if (!done) savingLine = null
                    if (!ok && !done) Toast.makeText(context, "Couldn't save the correction. It's still in the box.", Toast.LENGTH_LONG).show()
                }
            },
            onGo = { to -> player.pause(); goTo(to) },
            onClose = {
                player.pause()
                correcting = false
                // The transcript opens at the line you were on.
                scope.launch { listState.scrollToLine(segments.indexOfFirst { it.id == line?.id }, lineLead) }
            },
        )
        return
    }

    // Not while it's still loading: after an Undo and a turned phone, the page would say "deleted" for a moment.
    if (deleting && loadedNote?.isEmpty() == true) {
        // Undone is said first: the conversation is back on screen, and this page gone, before the call returns.
        DeletedPage(onUndo = { undone = true; conversations.undoDelete() }, onTimeUp = { conversations.forgetDeleted(); onBack() })
        return
    }

    // Summary | Transcript (new look): shown once there is both a summary and lines to jump between.
    val showSwitch = current != null && !current.transcriptPending && segments.isNotEmpty() && current.summary != ""

    Scaffold(
        modifier = Modifier.nestedScroll(topBarScroll.nestedScrollConnection),
        topBar = {
            Column {
            find?.let { query ->
                val at = segments.indexOfFirst { it.id == foundId }
                FindBar(
                    query,
                    label = FindInLines.label(query, matches, at),
                    canStep = matches.isNotEmpty(),
                    onChange = { find = it },
                    onStep = { forward -> showMatch(FindInLines.step(matches, at, forward)) },
                    onClose = { find = null; foundId = null; matches = emptyList() },
                )
            } ?: TopAppBar(
                title = {},
                // The title and its date · length · speakers line are in the page, at the top of the
                // transcript (ConversationHeader, UI refresh decision 280); the bar keeps only the buttons.
                navigationIcon = { BackButton(onBack) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
                scrollBehavior = topBarScroll,
                actions = {
                    if (segments.isNotEmpty()) {
                        IconButton(onClick = {
                            // Opened from a search: start with its words, so the arrows go through the other lines.
                            find = openAt?.words.orEmpty().takeIf { openedMarks }.orEmpty().joinToString(" ")
                            foundId = landing?.segmentId.takeIf { openedMarks }
                            openedMarks = false
                        }) { Icon(painterResource(R.drawable.ic_search), contentDescription = "Find in this conversation") }
                    }
                    if (language == ConversationLanguage.HINDI) {
                        TextButton(onClick = { roman = !roman; choices.roman = roman }, shapes = ButtonDefaults.shapes()) { Text(if (roman) "देवनागरी" else "Roman") }
                    }
                    Box {
                        var menu by remember { mutableStateOf(false) }
                        IconButton(onClick = { menu = true }) { Icon(painterResource(R.drawable.ic_more_vert), contentDescription = "More options") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text("Transcribe again") },
                                enabled = current?.transcriptPending == false,
                                onClick = {
                                    menu = false
                                    if (correctedByYou > 0) retranscribeAsSame = true else scope.launch { conversations.retranscribe(noteId) }
                                },
                            )
                            // Picked the wrong type when recording? Run it again as the other one (DECISIONS.md #148).
                            val other = if (language == ConversationLanguage.HINDI) ConversationLanguage.ENGLISH else ConversationLanguage.HINDI
                            DropdownMenuItem(
                                text = { Text("Transcribe again as ${other.label}") },
                                enabled = current?.transcriptPending == false && !conversations.modelsMissing(other),
                                onClick = {
                                    menu = false
                                    if (correctedByYou > 0) confirmRetranscribe = other else scope.launch { conversations.retranscribe(noteId, other) }
                                },
                            )
                            // After correcting: the summary written again from your text (decision 174).
                            if (conversations.summariesAvailable()) {
                                DropdownMenuItem(
                                    text = { Text("Redo summary") },
                                    enabled = current != null && !current.transcriptPending && work.noteId != noteId,
                                    onClick = { menu = false; scope.launch { conversations.redoSummary(noteId) } },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(if (exact) "Show tidied text" else "Show exact model text") },
                                onClick = { menu = false; exact = !exact },
                            )
                            DropdownMenuItem(
                                // Context + summary + transcript (with your corrections) to another app,
                                // e.g. Claude or ChatGPT (DECISIONS.md #116, #117, #210, #211).
                                text = { Text("Share") },
                                enabled = current != null && !current.transcriptPending,
                                onClick = {
                                    menu = false
                                    if (current != null) {
                                        val text = ShareText.conversation(
                                            segments = segments,
                                            summary = current.summary,
                                            language = ConversationLanguage.fromCode(current.language),
                                            recordedAt = formatDateTime(current.createdAt),
                                            length = formatDuration(current.audioDurationMs ?: 0),
                                            roman = roman,
                                            fallbackText = current.text,
                                            names = names,
                                        )
                                        shareText(context, text, conversationName(current))
                                    }
                                },
                            )
                            // Questions about this conversation only, answered by Gemma (decision 236).
                            DropdownMenuItem(
                                text = { Text("Ask about this conversation") },
                                enabled = current != null && !current.transcriptPending,
                                onClick = { menu = false; openAskAbout(context, noteId) },
                            )
                            // Your fix list: view it, switch entries between automatic and suggestion, delete them (decision 163).
                            DropdownMenuItem(text = { Text("My fixes") }, onClick = { menu = false; openFixList(context) })
                            DropdownMenuItem(text = { Text("Remind me") }, enabled = current != null, onClick = { menu = false; remind = true })
                            // Pinned notes sit on top of the home list (decision 335).
                            val pinned = current?.pinnedAt != null
                            DropdownMenuItem(
                                text = { Text(if (pinned) "Unpin" else "Pin to top") },
                                enabled = current != null,
                                onClick = {
                                    menu = false
                                    scope.launch { (context.applicationContext as TraceApplication).notes.setPinned(listOf(noteId), !pinned) }
                                },
                            )
                            DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; confirmDelete = true })
                        }
                    }
                },
            )
            if (showSwitch) {
                // In the transcript once its first line is at the top of the page.
                val inTranscript by remember { derivedStateOf { listState.firstVisibleItemIndex >= 1 } }
                SectionSwitch(
                    inTranscript = inTranscript,
                    onSummary = { scope.launch { listState.animateScrollToItem(0) } },
                    onTranscript = { scope.launch { listState.animateScrollToItem(1) } },
                )
            }
            }
        },
        bottomBar = {
            if (current != null) {
                Column(
                    Modifier.windowInsetsPadding(WindowInsets.navigationBars).padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val offerSplit = markedCount > 0 && !hideMarked && !current.transcriptPending
                    val banners = (unplaced.isNotEmpty() && !current.transcriptPending) || undos.speaker != null || learned.isNotEmpty() ||
                        undos.split != null || offerSplit
                    if (banners) Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.extraLarge) {
                    Column(Modifier.padding(vertical = 4.dp)) {
                        if (unplaced.isNotEmpty() && !current.transcriptPending) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "${unplaced.size} correction${if (unplaced.size == 1) "" else "s"} couldn't be placed on a line",
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = { showUnplaced = true }) { Text("See") }
                            }
                        }
                        if (offerSplit && undos.split == null) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "$markedCount line${if (markedCount == 1) " is" else "s are"} marked with name:-",
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = { confirmSplit = true }) { Text("Split") }
                                TextButton(onClick = { hideMarked = true }) { Text("Not now") }
                            }
                        }
                        undos.split?.let { u ->
                            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(u.message, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                                TextButton(onClick = { undos.split = null; scope.launch { conversations.undoSplit(u) } }) { Text("Undo") }
                                TextButton(onClick = { undos.split = null }) { Text("OK") }
                            }
                        }
                        undos.speaker?.let { u ->
                            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(u.message, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                                TextButton(onClick = { undos.speaker = null; scope.launch { conversations.undoSpeakerEdit(u) } }) { Text("Undo") }
                                TextButton(onClick = { undos.speaker = null }) { Text("OK") }
                            }
                        }
                        if (learned.isNotEmpty()) {
                            LearnedCard(
                                learned,
                                // The dialog opens at once; it finds the lines itself (decision 564).
                                onAlways = { l -> alwaysAsk = AlwaysFixAsk(l.fixId, l.fromText, l.toText) },
                                onOnlyHere = { l ->
                                    scope.launch { conversations.deleteFix(l.fixId, noteId) }
                                    learned = learned - l
                                },
                                onClose = { learned = emptyList() },
                            )
                        }
                    }
                    }
                    PlayerBar(
                            player, current.audioDurationMs ?: 0, Modifier,
                            onMark = {
                                val at = player.positionMs
                                scope.launch { conversations.addBookmark(noteId, at) }
                                Toast.makeText(context, "Moment marked at ${ConversationText.clock(at)}", Toast.LENGTH_SHORT).show()
                            },
                        )
                }
            }
        },
    ) { padding ->
        // One scrolling page in every state (UI refresh, decision 280): the title and meta line, then
        // "Summary", then "Transcript" with the lines. Only what's under the title changes with the state.
        when {
            current == null -> Unit // loading, or deleted (then the screen closes)
            current.transcriptPending -> SegmentList(
                segments, names, roman, exact, player, listState, padding, onCorrect = null, onUndo = null, onSpeaker = null,
                marked = marked,
                header = {
                    Column {
                        ConversationHeader(current, segments)
                        ReminderChip(noteId, Modifier.padding(top = 8.dp))
                        WorkStatus(
                            work.takeIf { it.noteId == null || it.noteId == noteId } ?: ConversationWork(),
                            pending.coerceAtLeast(1),
                            onImportModels = { openSpeechModels(context) },
                        )
                        if (segments.isNotEmpty()) {
                            Text("The previous transcript stays below until the new one is ready.", Modifier.padding(top = 8.dp))
                            SectionLabel("Transcript", Modifier.sectionLabelGap())
                        }
                    }
                },
            )
            else -> SegmentList(
                segments, names, roman, exact, player, listState, padding,
                focus = focusSpeaker,
                marked = marked,
                onCorrect = { editingId = it.id },
                onCorrectFrom = ::startCorrecting,
                onUndo = { s -> scope.launch { conversations.undoCorrection(s) } },
                onSpeaker = { speakerBox = it },
                header = {
                    Column {
                        ConversationHeader(current, segments)
                        ReminderChip(noteId, Modifier.padding(top = 8.dp))
                        suggestions.forEach { sg ->
                            NameSuggestionCard(
                                sg,
                                label = ConversationText.speakerName(sg.speaker, names),
                                onYes = {
                                    suggestions = suggestions - sg
                                    scope.launch { conversations.renameSpeaker(noteId, sg.speaker, sg.name)?.let { undoable(speaker = it) } }
                                },
                                onNo = {
                                    suggestions = suggestions - sg
                                    scope.launch { conversations.dismissSuggestion(noteId, sg.speaker) }
                                },
                            )
                        }
                        SummarySection(current, marked.words, work.takeIf { it.noteId == noteId }, conversations.summariesAvailable(), failed = noteId in failedSummaries,
                            onRetry = { scope.launch { conversations.redoSummary(noteId) } }, onImportModels = { openSpeechModels(context) })
                        SuggestedReminders(current, Modifier.padding(top = 12.dp))
                        MomentsSection(
                            moments, segments, names, player,
                            onShare = { m -> file?.let { f -> scope.launch { Moments.shareClip(context, f, m.atMs) } } },
                            onDelete = { m -> scope.launch { conversations.deleteBookmark(m.id) } },
                        )
                        if (segments.isNotEmpty()) {
                            SpeakerChips(
                                speakers = remember(segments) { segments.map { ConversationText.speakerOf(it) }.distinct().sortedWith(compareBy({ it == SpeakerLabels.UNKNOWN }, { it })) },
                                names = names,
                                focus = focusSpeaker,
                                onFocus = { pickedSpeaker = if (focusSpeaker == it) null else it },
                                modifier = Modifier.padding(top = 16.dp),
                            )
                        }
                        SectionLabel(
                            "Transcript",
                            Modifier.sectionLabelGap(),
                            hint = when {
                                segments.isEmpty() -> null
                                player.failed -> "Hold a line to correct it · tap a name to rename"
                                else -> "Tap a line to play it · hold to correct · tap a name to rename"
                            },
                        )
                        checked?.takeIf { segments.isNotEmpty() }?.let { lines ->
                            val next = remember(segments, lines) { Checked.start(segments, lines, choices.correctFrom(noteId)) }
                            FilledTonalButton(onClick = { startCorrecting() }, enabled = next != null, modifier = Modifier.padding(start = 8.dp, bottom = 8.dp)) {
                                Text(CorrectingText.button(Checked.stretchBefore(segments, lines, next), lines.isNotEmpty(), next))
                            }
                        }
                        // A conversation without lines (from before speaker labels, or nothing heard): its text.
                        if (segments.isEmpty()) Text(current.text, style = MaterialTheme.typography.bodyLarge)
                    }
                },
                footer = {
                    RelatedSection(related, onOpen = { openNote(context, it) }, Modifier.padding(top = 12.dp))
                },
            )
        }
    }

    ReminderDialogHost(current, open = remind, onClose = { remind = false })

    // A conversation deleted elsewhere closes its screen. Never while it's still loading: that is also so for a moment
    // after the phone was turned.
    val gone = loadedNote?.isEmpty() == true
    LaunchedEffect(gone) { if (gone && !deleting) onBack() }

    if (showUnplaced) {
        UnplacedDialog(
            unplaced,
            onPut = { segment, start -> showUnplaced = false; editingStart = start; editingId = segment.id },
            onForget = { u -> scope.launch { conversations.forgetUnplaced(u.event) } },
            onDismiss = { showUnplaced = false },
        )
    }

    speakerBox?.let { who ->
        var known by remember { mutableStateOf<List<String>>(emptyList()) }
        LaunchedEffect(who) { known = conversations.knownPeople().map { it.name } }
        SpeakerDialog(
            speaker = who,
            names = names,
            lines = SpeakerNames.lineCounts(segments)[who] ?: 0,
            others = speakerChoices(segments).filter { it != who },
            known = known,
            onRename = { name -> speakerBox = null; scope.launch { conversations.renameSpeaker(noteId, who, name)?.let { undoable(speaker = it) } } },
            onMerge = { into -> speakerBox = null; scope.launch { conversations.mergeSpeaker(noteId, who, into)?.let { undoable(speaker = it) } } },
            onRemoveName = { speakerBox = null; scope.launch { conversations.removeName(noteId, who)?.let { undoable(speaker = it) } } },
            onOpenPerson = { speakerBox = null; scope.launch { conversations.personOf(noteId, who)?.let { openPeople(context, it) } } },
            onDismiss = { speakerBox = null },
        )
    }

    editing?.let { s ->
        CorrectDialog(
            segment = s,
            speakers = speakerChoices(segments),
            names = names,
            player = player,
            hindi = language == ConversationLanguage.HINDI,
            startText = editingStart,
            draft = drafts.correction(noteId)?.takeIf { it.segmentId == s.id },
            onDraft = { pieces, speaker ->
                if (pieces == null) drafts.clearCorrection(s.id) // untouched: a draft kept for another line stays
                else drafts.saveCorrection(Drafts.Correction(noteId, s.id, speaker, pieces))
            },
            onDismiss = { player.pause(); drafts.clearCorrection(s.id); editingId = null; editingStart = null },
            onSave = { text, speaker ->
                player.pause()
                editingId = null
                editingStart = null
                scope.launch {
                    // Not saved: the box opens again with what you typed, from its draft (decision 822).
                    val saved = attempt(ErrorLog.Feature.SAVE) {
                        // "me:- kya ye sab? preeti bhabhi:- haa…" splits the line by speaker (decision 630).
                        val split = conversations.splitIfMarked(s, text, speaker)
                        if (split != null) {
                            undoable(split = split.undo)
                            learned = split.learned
                        } else {
                            learned = conversations.correctLine(s, text, speaker)
                        }
                        drafts.clearCorrection(s.id)
                        checks++
                    }
                    if (!saved) {
                        if (editingId == null) editingId = s.id
                        Toast.makeText(context, "Couldn't save the correction. It's still in the box.", Toast.LENGTH_LONG).show()
                    }
                }
            },
        )
    }

    alwaysAsk?.let { a ->
        AlwaysFixDialog(
            a,
            conversations::previewAlways,
            onConfirm = { p ->
                alwaysAsk = null
                learned = learned.filterNot { it.fixId == p.fixId }
                scope.launch { conversations.setFixMode(p.fixId, p.mode, noteId) }
            },
            onDismiss = { alwaysAsk = null },
        )
    }

    if (confirmSplit) {
        AlertDialog(
            onDismissRequest = { confirmSplit = false },
            title = { Text("Split $markedCount marked line${if (markedCount == 1) "" else "s"}?") },
            text = {
                Text(
                    "You wrote speaker names like \"preeti bhabhi:-\" inside ${if (markedCount == 1) "a corrected line" else "corrected lines"}. " +
                        "Trace will cut each into one line per speaker. Text before the first name stays with the line's speaker. " +
                        "A name that isn't a speaker here yet becomes a new speaker. You can undo this.",
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmSplit = false
                    scope.launch { conversations.splitMarked(noteId)?.let { undoable(split = it) } }
                }) { Text("Split") }
            },
            dismissButton = { TextButton(onClick = { confirmSplit = false }) { Text("Cancel") } },
        )
    }

    if (retranscribeAsSame || confirmRetranscribe != null) {
        val other = confirmRetranscribe
        AlertDialog(
            onDismissRequest = { retranscribeAsSame = false; confirmRetranscribe = null },
            title = { Text("Transcribe again?") },
            text = {
                Text(
                    "You corrected $correctedByYou line${if (correctedByYou == 1) "" else "s"} here. Your corrections move to the new lines " +
                        "that cover the same part of the recording. A line cut in two gets your words shared out; lines joined into one " +
                        "get them joined. If Trace can't tell where one goes, it shows it so you can put it back. Your fix list is " +
                        "applied to the new transcript.",
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    retranscribeAsSame = false
                    confirmRetranscribe = null
                    scope.launch { conversations.retranscribe(noteId, other) }
                }) { Text("Transcribe again") }
            },
            dismissButton = { TextButton(onClick = { retranscribeAsSame = false; confirmRetranscribe = null }) { Text("Cancel") } },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this conversation?") },
            text = { Text("Its transcript and recording are removed. You can undo it right after.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    player.release()
                    choices.setCorrectFrom(noteId, 0)
                    deleting = true // the page then offers Undo (DeletedPage)
                    scope.launch {
                        if (!attempt(ErrorLog.Feature.SAVE) { conversations.delete(noteId) }) {
                            deleting = false
                            Toast.makeText(context, "Couldn't delete the conversation.", Toast.LENGTH_LONG).show()
                        }
                    }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

/**
 * What's left of the page after its conversation was deleted (decision 916): "Conversation deleted · Undo" for about
 * 10 seconds, as on the home list, then it closes. Undo brings back everything, corrections and names too.
 */
@Composable
private fun DeletedPage(onUndo: suspend () -> Unit, onTimeUp: () -> Unit) {
    val snackbar = remember { SnackbarHostState() }
    BackHandler(onBack = onTimeUp)
    LaunchedEffect(Unit) {
        var text = "Conversation deleted"
        while (snackbar.showSnackbar(text, actionLabel = "Undo", duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) {
            if (attempt(ErrorLog.Feature.SAVE) { onUndo() }) return@LaunchedEffect
            text = "Couldn't bring the conversation back"
        }
        onTimeUp()
    }
    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding -> Box(Modifier.fillMaxSize().padding(padding)) }
}

/** What to mark in the transcript: [words] in every line, and in the line found ([lineId], outlined) also [lineWords]. */
private data class MarkedLines(val words: List<String> = emptyList(), val lineId: Long? = null, val lineWords: List<String> = emptyList())

/** The space above a line the page opens at. */
private val LINE_LEAD = 96.dp

/** Item 0 is the page's top part, so line [index] is one further. */
private suspend fun LazyListState.scrollToLine(index: Int, lead: Int) {
    if (index >= 0) scrollToItem(index + 1, -lead)
}

@Composable
private fun SegmentList(
    segments: List<ConversationSegment>,
    names: Map<Int, String>,
    roman: Boolean,
    exact: Boolean,
    player: Playback,
    listState: LazyListState,
    padding: PaddingValues,
    onCorrect: ((ConversationSegment) -> Unit)?,
    onUndo: ((ConversationSegment) -> Unit)?,
    onSpeaker: ((Int) -> Unit)?,
    header: @Composable () -> Unit = {},
    footer: @Composable () -> Unit = {},
    focus: Int? = null,
    marked: MarkedLines = MarkedLines(),
    onCorrectFrom: ((ConversationSegment) -> Unit)? = null,
) {
    val active = if (player.isPlaying) ConversationText.segmentAt(segments, player.positionMs) else null
    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        item(key = "header") { header() }
        items(segments, key = { it.id }) { s ->
            SegmentRow(
                s, names, s.id == active?.id, roman, exact, player, onCorrect, onUndo, onSpeaker, focus,
                words = if (s.id == marked.lineId) (marked.words + marked.lineWords).distinct() else marked.words,
                found = s.id == marked.lineId,
                onCorrectFrom = onCorrectFrom,
            )
        }
        item(key = "footer") { footer() }
    }
}

/**
 * The top of the page: the same title as in the notes list (decision 304), then kind · date · length · speakers
 * (UI refresh, decision 280). Before any line exists the speakers part is left out, not "No speakers".
 */
@Composable
private fun ConversationHeader(note: Note, segments: List<ConversationSegment>) {
    DetailHeader(
        title = conversationTitle(note),
        meta = DetailText.conversationMeta(note, if (segments.isEmpty()) "" else ConversationText.speakersLine(segments), ::formatDateTime),
        modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 4.dp),
        type = NoteType.CONVERSATION,
    )
}

/**
 * One turn. Tap: play from here. Long-press: "Correct", "What the model heard",
 * "Undo correction" (decisions 161, 162). A corrected line is marked
 * "✎ corrected" (by you) or "✎ fixed" (by your fix list), with the changed
 * words underlined.
 */
@Composable
private fun SegmentRow(
    s: ConversationSegment,
    names: Map<Int, String>,
    highlight: Boolean,
    roman: Boolean,
    exact: Boolean,
    player: Playback,
    onCorrect: ((ConversationSegment) -> Unit)?,
    onUndo: ((ConversationSegment) -> Unit)?,
    onSpeaker: ((Int) -> Unit)?,
    focus: Int? = null,
    words: List<String> = emptyList(),
    found: Boolean = false,
    onCorrectFrom: ((ConversationSegment) -> Unit)? = null,
) {
    var menu by remember { mutableStateOf(false) }
    var showModel by remember(s.id) { mutableStateOf(false) }
    val corrected = s.correctedText != null && !exact
    val speaker = if (exact) s.speaker else ConversationText.speakerOf(s)
    // Another speaker's line while one speaker is picked in the chips: faded, still readable and tappable.
    val faded = focus != null && speaker != focus
    Box(Modifier.alpha(if (faded) 0.38f else 1f)) {
        Surface(
            // The line playing now: a soft tonal block (20 dp corners, decision 612).
            color = if (highlight) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent,
            shape = MaterialTheme.shapes.large,
            // The line you came for (decision 851).
            border = if (found) BorderStroke(1.5.dp, MaterialTheme.colorScheme.tertiary) else null,
            modifier = Modifier.fillMaxWidth().combinedClickable(
                enabled = !player.failed || onCorrect != null,
                onClick = { if (!player.failed) player.playFrom(s.startMs) },
                onLongClick = if (onCorrect != null) ({ menu = true }) else null,
            ),
        ) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 4.dp)) {
                    // Tap the name: Rename / Merge into… (decision 391). "Me" and "?" can't be renamed.
                    val renamable = onSpeaker != null && !exact && speaker != SpeakerLabels.ME && speaker != SpeakerLabels.UNKNOWN
                    // The speaker as a small chip in their own colour (decision 611).
                    val colours = speakerColours(speaker)
                    Surface(color = colours.container, contentColor = colours.content, shape = CircleShape) {
                        Text(
                            ConversationText.speakerName(speaker, names),
                            style = MaterialTheme.typography.labelLargeEmphasized,
                            modifier = (if (renamable) Modifier.clickable(onClickLabel = "Rename or merge this speaker") { onSpeaker(speaker) } else Modifier)
                                .padding(horizontal = 10.dp, vertical = 3.dp),
                        )
                    }
                    Text(ConversationText.clock(s.startMs), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (corrected || (s.correctedSpeaker != null && !exact)) {
                        Text(
                            if (s.correctedBy == ConversationSegment.BY_YOU || !corrected) "✎ corrected" else "✎ fixed",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                if (corrected) {
                    val text = s.correctedText.orEmpty()
                    val marked = remember(s.text, text) {
                        val ranges = LineCorrection.changedRanges(Romanizer.romanize(HindiText.format(s.text)), text)
                        buildAnnotatedString {
                            append(text)
                            ranges.forEach { addStyle(SpanStyle(textDecoration = TextDecoration.Underline), it.first, it.last + 1) }
                        }
                    }
                    Text(highlightMatches(marked, words), style = MaterialTheme.typography.bodyLarge)
                    if (showModel && s.correctedSpeaker != null) ModelSpeakerLine(s.speaker)
                    if (showModel) {
                        Text(
                            buildAnnotatedString {
                                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("Model heard: ") }
                                append(ConversationText.displayText(s.text, roman = roman, exact = false))
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                } else {
                    val line = ConversationText.lineText(s, roman = roman, exact = exact)
                    // Unsure words (decisions 540-549): a faint underline until the line is corrected; tap one to correct.
                    val unsure = remember(line, s.wordScores, s.correctedText) {
                        UnsureWords.decode(s.wordScores)?.takeIf { UnsureWords.ENABLED && s.correctedText == null }
                            ?.let { UnsureWords.ranges(line, s.text, it, roman) }.orEmpty()
                    }
                    if (unsure.isEmpty()) {
                        Text(highlightMatches(line, words), style = MaterialTheme.typography.bodyLarge)
                    } else {
                        val faint = SpanStyle(textDecoration = TextDecoration.Underline, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        val withUnsure =
                            buildAnnotatedString {
                                append(line)
                                for (r in unsure) {
                                    if (onCorrect != null) addLink(LinkAnnotation.Clickable("unsure", TextLinkStyles(faint)) { onCorrect(s) }, r.first, r.last + 1)
                                    else addStyle(faint, r.first, r.last + 1)
                                }
                            }
                        Text(if (words.isEmpty()) withUnsure else highlightMatches(withUnsure, words), style = MaterialTheme.typography.bodyLarge)
                    }
                    if (showModel && s.correctedSpeaker != null && !exact) ModelSpeakerLine(s.speaker)
                }
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text("Correct") }, onClick = { menu = false; onCorrect?.invoke(s) })
            if (onCorrectFrom != null) DropdownMenuItem(text = { Text("Correct from here on") }, onClick = { menu = false; onCorrectFrom(s) })
            if (s.correctedText != null || s.correctedSpeaker != null) {
                DropdownMenuItem(
                    text = { Text(if (showModel) "Hide what the model heard" else "What the model heard") },
                    onClick = { menu = false; showModel = !showModel },
                )
            }
            if (s.correctedBy == ConversationSegment.BY_YOU || s.correctedSpeaker != null) {
                DropdownMenuItem(text = { Text("Undo correction") }, onClick = { menu = false; onUndo?.invoke(s) })
            }
        }
    }
}

/**
 * Corrections no line shows any more (decision 247): what you wrote, for
 * which stretch, and today's lines there. "Put on" opens the Correct box of
 * that line, starting with the part of your words that probably belongs to
 * it; "Forget it" stops showing it. Your text can be selected and copied.
 */
@Composable
private fun UnplacedDialog(
    unplaced: List<Conversations.Unplaced>,
    onPut: (ConversationSegment, String?) -> Unit,
    onForget: (Conversations.Unplaced) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Corrections not on a line") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    if (unplaced.isEmpty()) "All your corrections are on lines now."
                    else "These lines were cut differently when the recording was transcribed again, so Trace couldn't tell " +
                        "which new line each belongs to. Nothing is lost: put each one back, or forget it.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                unplaced.forEach { u ->
                    Text(
                        "About ${ConversationText.clock(u.event.startMs)}–${ConversationText.clock(u.event.endMs)}",
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                    SelectionContainer { Text(u.event.afterText, style = MaterialTheme.typography.bodyMedium) }
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        u.lines.forEach { (segment, share) ->
                            TextButton(onClick = { onPut(segment, share) }) { Text("Put on ${ConversationText.clock(segment.startMs)}") }
                        }
                        TextButton(onClick = { onForget(u) }) { Text("Forget it") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/**
 * Why a one-word fix changes its word only next to the words you corrected it with (decision 510), for the
 * "Learned" card and My fixes: "pas" is also a real word, so "pas → purse" waits for "ek … do".
 */
internal fun onlyNearText(fromText: String, near: List<String>, kept: Int, otherLines: Int): String {
    val why = if (kept > 0) "you kept it as it is in $kept of your lines" else "the model writes it in $otherLines other lines"
    return if (near.isEmpty()) "\"$fromText\" is also a real word ($why), so this fixes it only next to the words you " +
        "corrected it with. That conversation is gone, so it changes nothing now."
    else "Fixed only next to " + near.joinToString(" or ") { "\"$it\"" } + ": \"$fromText\" is also a real word ($why)."
}

/**
 * After a save: what Trace learned, with a choice for each (decision 163).
 * "Always fix this" makes it apply everywhere, even for common words;
 * "Only here" removes it from the fix list (this line keeps your correction).
 * Not answering keeps the default: uncommon words are fixed automatically,
 * common ones are only remembered.
 */
@Composable
private fun LearnedCard(
    learned: List<Conversations.Learned>,
    onAlways: (Conversations.Learned) -> Unit,
    onOnlyHere: (Conversations.Learned) -> Unit,
    onClose: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Learned from your correction", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                TextButton(onClick = onClose) { Text("Done") }
            }
            learned.take(3).forEach { l ->
                Text("${l.fromText} → ${l.toText}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                Text(
                    when {
                        l.onlyNear != null -> onlyNearText(l.fromText, l.onlyNear, l.kept, l.seenElsewhere)
                        l.mode != Fix.SUGGEST -> "Fixed by itself in new transcripts."
                        l.seenElsewhere >= Conversations.REAL_WORD_LINES ->
                            "\"${l.fromText}\" is in ${l.seenElsewhere} other lines, so it's probably a real word: only remembered."
                        else -> "Common word: only remembered, not fixed by itself."
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row {
                    if (l.mode != Fix.ALWAYS && l.mode != Fix.EVERYWHERE) TextButton(onClick = { onAlways(l) }) { Text("Always fix this") }
                    TextButton(onClick = { onOnlyHere(l) }) { Text("Only here") }
                }
            }
            if (learned.size > 3) Text("…and ${learned.size - 3} more in My fixes.", style = MaterialTheme.typography.labelSmall)
        }
    }
}

/**
 * The English summary above the transcript (DECISIONS.md #111, #115), or what's
 * happening with it: being written now, waiting, or Gemma not imported.
 * Nothing for a conversation with nothing to summarise (summary = "").
 *
 * UI refresh (decision 280): a small "Summary" label and the text on the page, as in the mockup,
 * instead of a filled card; the summary itself in the reading size, since it's what you read first.
 */
@Composable
private fun SummarySection(note: Note, words: List<String>, work: ConversationWork?, available: Boolean, failed: Boolean, onRetry: () -> Unit, onImportModels: () -> Unit) {
    val summary = note.summary
    if (summary == "") return
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        SectionLabel("Summary", Modifier.sectionLabelGap())
        when {
            summary != null -> {
                // A soft tonal card (new look): the summary is what you read first.
                Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.largeIncreased, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text(highlightMatches(summary, words), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "Written on this phone by Gemma from the transcript; it can contain mistakes.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            }
            work?.phase == ConversationWork.Phase.SUMMARIZING -> {
                Text("Writing an English summary…", style = MaterialTheme.typography.bodyMedium)
                work.progress?.let { WavyProgress(progress = { it }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) }
            }
            // It isn't tried again by itself until Trace starts anew (decision 915).
            available && failed -> {
                Text(
                    "The summary couldn't be written this time. Trace tries again when it next starts.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = onRetry) { Text("Try again now") }
            }
            available -> Text(
                "An English summary will be written in the background.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            else -> {
                Text(
                    "Import the Ask model (Gemma 4 E2B) to get an English summary of each conversation.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = onImportModels) { Text("Import models") }
            }
        }
    }
}

/**
 * A speaker's box (decision 391): give them a name (or pick one you gave someone in another
 * conversation: the same person), move all their lines to another speaker ("Merge into…"), or
 * take the name back. Every change can be undone from the bar at the bottom.
 */
@Composable
private fun SpeakerDialog(
    speaker: Int,
    names: Map<Int, String>,
    lines: Int,
    others: List<Int>,
    known: List<String>,
    onRename: (String) -> Unit,
    onMerge: (Int) -> Unit,
    onRemoveName: () -> Unit,
    onOpenPerson: () -> Unit,
    onDismiss: () -> Unit,
) {
    val current = names[speaker]
    var name by rememberSaveable(speaker) { mutableStateOf(current.orEmpty()) }
    val typed = name.trim()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${ConversationText.speakerName(speaker, names)} · $lines line${if (lines == 1) "" else "s"}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(Person.MAX_NAME) },
                    label = { Text("Name") },
                    placeholder = { Text("e.g. Papa") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                val picks = known.filter { it != current && (typed.isEmpty() || it.contains(typed, ignoreCase = true)) }.take(12)
                if (picks.isNotEmpty()) {
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        picks.forEach { p -> TextButton(onClick = { name = p }) { Text(p) } }
                    }
                }
                Text(
                    "Every line of this speaker gets the name, here only. The same name in another conversation is the same person.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (others.isNotEmpty()) {
                    Text("Merge into…", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 12.dp))
                    Text(
                        "Same person split in two? Move all $lines line${if (lines == 1) "" else "s"} to:",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        others.forEach { o ->
                            TextButton(onClick = { onMerge(o) }) { Text(ConversationText.speakerName(o, names), color = speakerNameColour(o)) }
                        }
                    }
                }
                if (current != null) {
                    Row {
                        TextButton(onClick = onOpenPerson) { Text("$current's page") }
                        TextButton(onClick = onRemoveName) { Text("Remove name") }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onRename(typed) }, enabled = typed.isNotEmpty() && typed != current) { Text("Save name") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * "Speaker 2 sounds like Papa" (decision 395), with a one-tap Yes. Never named without it: "No" stops
 * suggestions for this speaker here. Tap the speaker's name on a line first to listen, if unsure.
 */
@Composable
private fun NameSuggestionCard(suggestion: Conversations.NameSuggestion, label: String, onYes: () -> Unit, onNo: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.tertiaryContainer, contentColor = MaterialTheme.colorScheme.onTertiaryContainer, shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text("$label sounds like ${suggestion.name}?", style = MaterialTheme.typography.titleSmall)
            Text(
                "Their voice is close to ${suggestion.name}'s in other conversations. Brothers can sound alike: play a line first if unsure.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row {
                TextButton(onClick = onYes) { Text("Yes, it's ${suggestion.name}") }
                TextButton(onClick = onNo) { Text("No") }
            }
        }
    }
}

/** The speakers to choose from in "Who said this?": you, and every voice heard in this conversation. */
private fun speakerChoices(segments: List<ConversationSegment>): List<Int> =
    (listOf(0) + segments.flatMap { listOf(it.speaker, ConversationText.speakerOf(it)) })
        .filter { it != SpeakerLabels.UNKNOWN }.distinct().sorted()

/** Under a line whose speaker you changed, with "What the model heard" open. */
@Composable
private fun ModelSpeakerLine(modelSpeaker: Int) {
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("Model's speaker: ") }
            append(SpeakerLabels.name(modelSpeaker))
        },
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 2.dp),
    )
}

/**
 * "Moments" (decision 396): the ★ marks you made while listening, in recording order, each with the line
 * being said there. Tap: play from a little before it. "Share clip": about 20 s around it as an audio file.
 */
@Composable
private fun MomentsSection(
    moments: List<Bookmark>,
    segments: List<ConversationSegment>,
    names: Map<Int, String>,
    player: Playback,
    onShare: (Bookmark) -> Unit,
    onDelete: (Bookmark) -> Unit,
) {
    if (moments.isEmpty()) return
    Column(Modifier.fillMaxWidth()) {
        SectionLabel("Moments", Modifier.sectionLabelGap(), hint = "Tap to play from just before it")
        moments.forEach { m ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                val line = ConversationText.segmentAt(segments, m.atMs)
                Column(
                    Modifier.weight(1f).clickable(enabled = !player.failed) { player.playFrom((m.atMs - Moments.PLAY_LEAD_MS).coerceAtLeast(0)) }
                        .padding(vertical = 6.dp),
                ) {
                    Text("★ ${ConversationText.clock(m.atMs)}", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    if (line != null) {
                        Text(
                            "${ConversationText.speakerName(ConversationText.speakerOf(line), names)}: ${ConversationText.romanLine(line)}",
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (!player.failed) TextButton(onClick = { onShare(m) }) { Text("Share clip") }
                IconButton(onClick = { onDelete(m) }) { Icon(painterResource(R.drawable.ic_delete), contentDescription = "Delete moment ${ConversationText.clock(m.atMs)}") }
            }
        }
    }
}

/**
 * The player (new look, decisions 617, 618): a floating pill. The play button is a circle when paused and
 * a rounded square while playing; the line under the thumb waves while audio plays and lies flat when
 * paused. It is still a Slider underneath, so dragging (and TalkBack's volume-key seeking) work as before.
 */
@Composable
private fun PlayerBar(player: Playback, durationMs: Long, modifier: Modifier, onMark: () -> Unit) {
    val position = player.positionMs
    if (player.failed) {
        Text("The recording is missing or unreadable.", color = MaterialTheme.colorScheme.error, modifier = modifier.padding(8.dp))
        return
    }
    val fraction = if (durationMs > 0) (position.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = CircleShape,
        shadowElevation = 3.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(start = 8.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            FilledIconToggleButton(
                checked = player.isPlaying,
                onCheckedChange = { player.toggle() },
                shapes = IconButtonDefaults.toggleableShapes(),
                modifier = Modifier.size(56.dp),
            ) {
                Icon(
                    painterResource(if (player.isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                    contentDescription = if (player.isPlaying) "Pause" else "Play",
                )
            }
            // SliderState: the form of Slider that accepts our own track. A drag moves the thumb and seeks;
            // otherwise the thumb follows the player.
            val slider = remember { SliderState() }
            LaunchedEffect(fraction) { if (!slider.isDragging) slider.value = fraction }
            Slider(
                state = slider,
                onValueChange = { slider.value = it; player.seekTo((it * durationMs).toLong()) },
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                track = { WavyProgress(progress = { it.value }, waving = player.isPlaying, modifier = Modifier.fillMaxWidth()) },
            )
            Text(
                "${formatDuration(position)} / ${formatDuration(durationMs)}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // ★ marks the moment playing now (decision 396); it shows under "Moments" at the top.
            TextButton(onClick = onMark, shapes = ButtonDefaults.shapes()) { Text("★", style = MaterialTheme.typography.titleLarge) }
        }
    }
}

/**
 * "Summary | Transcript" under the top bar (new look): a connected pair of buttons. The page stays one
 * scrolling page (decision 280); a tap jumps to that part, and the lit half follows where you are.
 */
@Composable
private fun SectionSwitch(inTranscript: Boolean, onSummary: () -> Unit, onTranscript: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        ToggleButton(
            checked = !inTranscript,
            onCheckedChange = { onSummary() },
            shapes = ButtonGroupDefaults.connectedLeadingButtonShapes(),
            modifier = Modifier.weight(1f).semantics { role = Role.Tab },
        ) { Text("Summary") }
        ToggleButton(
            checked = inTranscript,
            onCheckedChange = { onTranscript() },
            shapes = ButtonGroupDefaults.connectedTrailingButtonShapes(),
            modifier = Modifier.weight(1f).semantics { role = Role.Tab },
        ) { Text("Transcript") }
    }
}

/**
 * Who talks in this conversation, as chips in each speaker's colour with a shaped initial (new look).
 * Tapping one fades everyone else's lines; tapping it again shows all.
 */
@Composable
private fun SpeakerChips(speakers: List<Int>, names: Map<Int, String>, focus: Int?, onFocus: (Int) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (speaker in speakers) {
            val name = ConversationText.speakerName(speaker, names)
            val colours = speakerColours(speaker)
            val on = focus == speaker
            Surface(
                selected = on,
                onClick = { onFocus(speaker) },
                color = colours.container,
                contentColor = colours.content,
                shape = if (on) MaterialTheme.shapes.small else CircleShape,
                border = if (on) BorderStroke(2.dp, colours.content) else null,
                modifier = Modifier.heightIn(min = 40.dp).semantics { contentDescription = if (on) "$name, showing only their lines" else "Show only $name's lines" },
            ) {
                Row(Modifier.padding(start = 4.dp, end = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    ShapedLetter(name.take(1).uppercase(), colours.content, colours.container, size = 28.dp)
                    Text(name, style = MaterialTheme.typography.labelLargeEmphasized, modifier = Modifier.padding(start = 6.dp))
                }
            }
        }
    }
}
