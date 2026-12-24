package app.trace.android.ui

import android.content.ContentResolver
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.trace.ai.SearchTuning
import app.trace.android.TraceApplication
import app.trace.android.ai.AiServices
import app.trace.android.ai.HybridSearch
import app.trace.android.ai.NoteResults
import app.trace.android.data.DeletedNotes
import app.trace.android.data.Note
import app.trace.android.data.NoteRepository
import app.trace.android.data.NoteType
import app.trace.android.errors.ErrorLog
import app.trace.android.errors.attempt
import app.trace.android.export.MarkdownExport
import app.trace.android.search.NoteMatcher
import app.trace.android.search.SearchFilter
import app.trace.android.search.SearchFlow
import app.trace.android.search.TaskMatcher
import app.trace.android.data.Task
import app.trace.android.ui.components.TodayBanner
import app.trace.android.ui.components.todayBanner
import java.io.IOException
import java.time.ZonedDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Something the notes screen should tell the user once, as a snackbar.
 *
 * `sealed interface` = a fixed set of implementations, all in this file
 * (Java 17 has the same idea: `sealed interface ... permits ...`). A `when`
 * over a UserMessage must handle every case, or the build fails, so adding
 * a new message later can't be forgotten on the screen.
 */
sealed interface UserMessage {
    /** A note was deleted; the snackbar offers Undo, which needs the whole note. */
    data class Deleted(val note: Note, val undoFailed: Boolean = false) : UserMessage

    /** Several notes were deleted at once (decision 336); one Undo puts them all back. */
    data class DeletedMany(val deleted: DeletedNotes, val undoFailed: Boolean = false) : UserMessage

    /** A new note couldn't be saved (decision 822): the screen puts [text] back in the box. */
    data class NoteNotSaved(val text: String) : UserMessage

    /** Something else that didn't work, said as it is. */
    data class Failed(val text: String) : UserMessage

    data class Exported(val count: Int) : UserMessage

    /** `data object` = a singleton (only one instance) with a readable toString(). */
    data object ExportFailed : UserMessage
}

/**
 * Holds the notes screen's state and actions. A ViewModel survives screen
 * rotation (the Activity is destroyed and recreated; this object is not).
 *
 * `class NotesViewModel(private val repository: NoteRepository, ...)`: each
 * constructor parameter is also a private field. Kotlin's shorthand for the
 * Java "field + constructor that assigns it" pattern.
 */
class NotesViewModel(
    private val repository: NoteRepository,
    // Android's gateway to other apps' files; needed to write the export file.
    private val contentResolver: ContentResolver,
    // Keyword + meaning search when the search model is imported (decision 99).
    private val hybrid: HybridSearch? = null,
    // A conversation's text without your corrections, or null if it has none (decision 175).
    private val modelText: (suspend (Long) -> String?)? = null,
    // Trace's AI pieces, for the "Today" banner (decision 275); null in tests and without them.
    private val ai: AiServices? = null,
    // Every task, for the Markdown export's "Tasks" section (decision 673); none in tests.
    private val allTasks: suspend () -> List<app.trace.android.data.Task> = { emptyList() },
    // The same tasks as they change, for the search's "Tasks" group (decision 736); none in tests.
    private val tasks: Flow<List<Task>> = flowOf(emptyList()),
) : ViewModel() {

    /**
     * What's in the search box, exactly as typed: null = closed, "" = open but empty (shows every note).
     * Changed by the screen through [setSearchQuery].
     *
     * Compose state that the box reads directly (decision 322). It used to be a StateFlow the screen
     * collected: each letter then reached the box a frame late (the keyboard and the box disagreed for
     * a moment, which made typing stutter), and the whole notes screen redrew for every letter. Now the
     * letter shows in the same frame, and only the search bar redraws.
     */
    var searchText by mutableStateOf<String?>(null)
        private set

    // The same text as a Flow, for the search itself: waiting for a pause, cancelling, background threads.
    private val _searchQuery = MutableStateFlow<String?>(null)

    /**
     * The chips under the search box (decision 460); apply at once, no pause. Declared before [notes],
     * whose initializer reads [_filter] (Kotlin initialises properties top to bottom).
     */
    var filter by mutableStateOf(SearchFilter())
        private set
    private val _filter = MutableStateFlow(SearchFilter())

    // Caches each note's loose Roman key between searches (decision 151).
    private val matcher = NoteMatcher()

    /**
     * The words actually being searched for (see KeywordSearch.words). Empty = no search, show every note.
     * A new search starts only once you've paused typing for SEARCH_DELAY_MS (SearchFlow.words);
     * clearing the box applies at once.
     */
    private val searchWords: StateFlow<List<String>> = SearchFlow.words(_searchQuery, SEARCH_DELAY_MS)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initialValue = emptyList())

    /**
     * Every note, from one database query shared by all searches (decision 322). Each search used to
     * start its own query and load every note again. Room still sends a fresh list whenever a note
     * changes. replay = 1: a new search gets the current list at once. replayExpirationMillis = 0: once
     * nobody listens (5 s after the screen goes away), the old list is dropped, never shown stale.
     */
    private val allNotes = repository.observeAll()
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(5_000, replayExpirationMillis = 0), replay = 1)

    /**
     * The notes to show, newest first: every note, or only the ones matching
     * the search (exact matches, then "Related" ones found by meaning: see
     * NoteResults, decision 135). null = still loading, which is different from an empty list
     * ("you have no notes"). The results carry the words they were found with, which the rows highlight.
     *
     * SearchFlow.latest: each new list of words cancels the search before it, and the whole search runs
     * on a background thread (decision 322; the meaning part used to run on the main thread).
     * stateIn turns it into a StateFlow: it always holds the latest value (so the old results stay on
     * screen until the new ones arrive, no flicker). WhileSubscribed(5_000) stops listening to the
     * database 5 s after the screen goes away, but keeps listening through a rotation.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val notes: StateFlow<NoteResults?> = SearchFlow.latest(combine(searchWords, _filter) { w, f -> w to f }.distinctUntilChanged()) { (words, filter) ->
        // With the search model, notes similar in meaning are merged in (HybridSearch);
        // without it, this is exactly the keyword search.
        val query = _searchQuery.value.orEmpty().trim()
        // The filters (decision 461): one check per note, before the keyword match and on the meaning hits.
        val keep: ((Note) -> Boolean)? = if (!filter.active) null else filter.check(LocalDate.now(), ZoneId.systemDefault())
        val shown = if (keep == null) allNotes else allNotes.map { all -> all.filter(keep) }
        if (words.isEmpty()) {
            shown.map { NoteResults(it, words = words) }
        } else {
            // Keyword matches are found in memory (NoteMatcher), so "tamatar" also finds
            // टमाटर and "tamaatar" (decision 150).
            val keywordHits = shown.map { all -> matcher.search(all, words) }
            if (hybrid == null) keywordHits.map { NoteResults(it, words = words) }
            else keywordHits.mapLatest { hits -> hybrid.search(query, words, hits, keep).copy(words = words) }
        }
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initialValue = null)

    /**
     * The tasks whose title has every search word (decision 736), open ones first by day: the "Tasks" group above
     * the notes. Empty without a search, and with a filter chip on (the chips are about notes).
     */
    val taskHits: StateFlow<List<Task>> = combine(searchWords, _filter, tasks) { words, filter, all ->
        if (words.isEmpty() || filter.active) emptyList()
        else TaskMatcher.search(all.sortedWith(compareBy(nullsLast()) { it.dueDay }), words, { it.title }, { it.done })
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initialValue = emptyList())

    /**
     * The "Today" banner (decision 275): your newest note from today and up to 3 older notes close to it in
     * meaning, or null (no note today, nothing related, or the search model isn't imported).
     *
     * Cheap and off the screen's path: it reuses the meaning vectors already in memory (no model runs, no
     * database query of its own), waits half a second after the notes or the index change (debounce), and
     * works on a background thread (flowOn). The list draws first; the banner appears when it's ready.
     * combine(...) recomputes whenever the notes, the model's presence, or the indexing progress change;
     * the index fills in after the notes, so a new note gets its banner once it's been indexed.
     */
    @OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
    val today: StateFlow<TodayBanner?> = (
        ai?.let { ai ->
            combine(ai.allNotes, ai.embedder, ai.progress) { all, embedder, _ -> if (embedder == null) null else all }
                .debounce(TODAY_DELAY_MS)
                .mapLatest { all -> all?.let { todayBanner(it, ZonedDateTime.now()) { id -> similarNotes(ai, id) } } }
                .distinctUntilChanged()
                .flowOn(Dispatchers.Default)
        } ?: flowOf(null)
        ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initialValue = null)

    // The usual pair: a private MutableStateFlow only this class can change,
    // exposed as a read-only StateFlow (like a private field + public getter).
    private val _message = MutableStateFlow<UserMessage?>(null)
    val message: StateFlow<UserMessage?> = _message.asStateFlow()

    /** Opens ("" ), changes, or closes (null) the search. */
    fun setSearchQuery(query: String?) {
        searchText = query // the box, this frame
        _searchQuery.value = query // the search, after a pause
        if (query == null) changeFilter(SearchFilter()) // closing the search clears its filters too
    }


    fun changeFilter(value: SearchFilter) {
        filter = value
        _filter.value = value
    }

    /**
     * Every change below goes through here: if it fails, Trace stays open, the failure is in the error log and
     * [onFailed] says so (decision 822).
     */
    private fun change(onFailed: () -> Unit, block: suspend () -> Unit) {
        // launch starts a coroutine: a lightweight task that can pause (while
        // the disk write happens) without blocking the UI thread.
        viewModelScope.launch { attempt(ErrorLog.Feature.SAVE, onFailed, block) }
    }

    private fun failed(text: String) {
        _message.value = UserMessage.Failed(text)
    }

    /** [onSaved]: the note is in the database now, so its draft can go. */
    fun addNote(text: String, onSaved: () -> Unit = {}) {
        change(onFailed = { _message.value = UserMessage.NoteNotSaved(text) }) {
            repository.addText(text)
            onSaved()
        }
    }

    /** An edit that couldn't be saved. The editor opens again with it, so nothing typed is lost (decision 822). */
    data class UnsavedEdit(val note: Note, val text: String, val title: String?)

    var unsavedEdit by mutableStateOf<UnsavedEdit?>(null)
        private set

    /**
     * Called when the editor closes. An emptied note is deleted, with Undo, which brings back the note as it was
     * before you started editing (decision 850).
     */
    fun saveEdit(note: Note, edit: NoteEdit) {
        unsavedEdit = null
        change(onFailed = { unsavedEdit = UnsavedEdit(note, edit.text, edit.title) }) {
            if (repository.saveEdit(note, edit.text, edit.title, edit.force) == NoteRepository.EditResult.DELETED) {
                _message.value = UserMessage.Deleted(edit.before)
            }
        }
    }

    /**
     * Trace left the screen with a note open, or you paused typing: keep what's typed, without closing or deleting
     * the note (decisions 320, 850).
     * An app shortcut restarts Trace's screens, and swiping Trace away from Recents ends them: both used to
     * throw away an edit that was only saved on back.
     */
    fun saveDraft(note: Note, edit: NoteEdit) {
        // If it fails, the text is still in the open note, and going back tries again (and says so).
        change(onFailed = {}) { repository.saveDraft(note, edit.text, edit.title, edit.force) }
    }

    fun delete(note: Note) {
        change(onFailed = { failed("Couldn't delete the note") }) {
            repository.delete(note)
            _message.value = UserMessage.Deleted(note)
        }
    }

    /** The bin on an open note: Undo also brings back what was typed (decision 804). */
    fun deleteOpen(note: Note, edit: NoteEdit) {
        unsavedEdit = null
        change(onFailed = { unsavedEdit = UnsavedEdit(note, edit.text, edit.title) }) {
            _message.value = UserMessage.Deleted(repository.deleteOpen(note, edit.text, edit.title, edit.before, edit.force))
        }
    }

    fun undoDelete(note: Note) {
        change(onFailed = { _message.value = UserMessage.Deleted(note, undoFailed = true) }) { repository.restore(note) }
    }

    // ---- Selecting several notes (decision 336) ----

    /**
     * The notes ticked on the home list. Empty = not selecting. Compose state, like [searchText]:
     * the list redraws when it changes. Lives here, not on the screen, so a rotation keeps it.
     */
    var selected by mutableStateOf<Set<Long>>(emptySet())
        private set

    /** Long-press on a note: starts selecting with that note ticked. */
    fun startSelecting(id: Long) {
        selected = selected + id
    }

    /** A tap while selecting ticks or unticks the note. Unticking the last one ends selecting. */
    fun toggleSelected(id: Long) {
        selected = if (id in selected) selected - id else selected + id
    }

    fun selectAll(ids: Collection<Long>) {
        selected = ids.toSet()
    }

    fun clearSelection() {
        selected = emptySet()
    }

    /** Deletes the ticked notes together; the snackbar's Undo puts them all back. */
    fun deleteSelected() {
        val ids = selected
        if (ids.isEmpty()) return
        selected = emptySet()
        change(onFailed = { failed("Couldn't delete the notes") }) {
            val deleted = repository.deleteMany(ids)
            if (deleted.count > 0) _message.value = UserMessage.DeletedMany(deleted)
        }
    }

    fun undoDeleteMany(deleted: DeletedNotes) {
        change(onFailed = { _message.value = UserMessage.DeletedMany(deleted, undoFailed = true) }) { repository.restoreMany(deleted) }
    }

    /** Pins (or unpins) the ticked notes and stops selecting (decision 335). */
    fun pinSelected(pinned: Boolean) {
        val ids = selected
        if (ids.isEmpty()) return
        selected = emptySet()
        setPinned(ids, pinned)
    }

    /** Pins or unpins notes: the selection bar, and a note's ⋮ menu. */
    fun setPinned(ids: Collection<Long>, pinned: Boolean) {
        change(onFailed = { failed(if (pinned) "Couldn't pin" else "Couldn't unpin") }) { repository.setPinned(ids, pinned) }
    }

    /**
     * Writes every note as Markdown into the file the user picked ([uri]).
     * [corrected] false: conversations as the model heard them, without your
     * corrections (decision 175).
     */
    fun exportMarkdown(uri: Uri, corrected: Boolean = true) {
        viewModelScope.launch {
            // `try` is an expression in Kotlin: its value is the last line of
            // whichever block ran, so _message gets Exported or ExportFailed.
            _message.value = try {
                val notes = repository.allOldestFirst().let { all ->
                    val original = modelText
                    if (corrected || original == null) all
                    else all.map { n -> if (n.type == NoteType.CONVERSATION) original(n.id)?.let { n.copy(text = it) } ?: n else n }
                }
                val markdown = MarkdownExport.render(notes, ZonedDateTime.now(), repository.allImagesByNote(), allTasks())
                // File writing blocks its thread, so move it off the UI thread.
                withContext(Dispatchers.IO) {
                    // "wt" = write + truncate: if the user picked an existing file,
                    // replace all of it (plain "w" can leave old text at the end).
                    val stream = contentResolver.openOutputStream(uri, "wt")
                        ?: throw IOException("No stream for $uri")
                    // use { } = Java's try-with-resources: closes the stream afterwards.
                    stream.use { it.write(markdown.toByteArray(Charsets.UTF_8)) }
                }
                UserMessage.Exported(notes.size)
            } catch (e: IOException) {
                Log.w(TAG, "Export failed", e)
                ErrorLog.caught(ErrorLog.Feature.EXPORT, e)
                UserMessage.ExportFailed
            } catch (e: SecurityException) {
                // The app that owns the file took back our access.
                Log.w(TAG, "Export failed", e)
                ErrorLog.caught(ErrorLog.Feature.EXPORT, e)
                UserMessage.ExportFailed
            }
        }
    }

    /**
     * The screen calls this once it has shown [message]. Clears it only if it
     * is still the current one: a newer message must not be lost.
     */
    fun messageShown(message: UserMessage) {
        _message.compareAndSet(message, null)
    }

    /**
     * Ids of notes close in meaning to note [noteId], best first: each of its first few pieces ("chunks", as
     * indexed for search) is compared with every indexed piece, in memory. The bar is higher than search's
     * (TODAY_FLOOR): two whole notes are compared here, which score higher than a short query does, and a
     * banner that points at loosely related notes would just be noise. Short pieces need the even higher
     * bar search uses for them (decision 136).
     */
    private fun similarNotes(ai: AiServices, noteId: Long): List<Long> {
        val own = ai.index.chunksOf(noteId)
        // The note's own pieces match themselves best; ask for that many more, so they can't crowd others out.
        val depth = own.size + TODAY_DEPTH
        return own.take(TODAY_CHUNKS)
            .flatMap { chunk -> ai.index.search(chunk.vector, depth, TODAY_FLOOR, shortChunk = SearchTuning.SHORT_CHUNK_BAR) }
            .filter { it.noteId != noteId }
            .sortedByDescending { it.score }
            .map { it.noteId }
            .distinct()
    }

    companion object {
        private const val TAG = "Trace"

        /** Pause in typing before a search runs. ~250 ms feels instant yet skips most keystrokes. */
        private const val SEARCH_DELAY_MS = 250L

        /** Wait for the notes and the index to settle before working out the Today banner. */
        private const val TODAY_DELAY_MS = 500L

        /**
         * How similar (0–1) an older note must be to today's to be "related". A guess, not measured yet:
         * search uses 0.60 for a query (SearchTuning.SIMILARITY_FLOOR); note-to-note scores run higher.
         * Tune on the phone (decision 275).
         */
        private const val TODAY_FLOOR = 0.72f

        /** Pieces of today's note to compare (a long conversation has dozens; the first few say what it's about). */
        private const val TODAY_CHUNKS = 8

        /** Closest pieces kept per comparison. */
        private const val TODAY_DEPTH = 10

        /**
         * Tells Android how to build this ViewModel: it needs the repository,
         * which lives in TraceApplication. Hand-written instead of a
         * dependency-injection library (see docs/DECISIONS.md #15).
         */
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as TraceApplication
                NotesViewModel(
                    app.notes,
                    app.contentResolver,
                    HybridSearch(app.ai),
                    modelText = { app.conversations.modelNoteText(it) },
                    ai = app.ai,
                    allTasks = { app.database.taskDao().all() },
                    tasks = app.database.taskDao().observeAll(),
                )
            }
        }
    }
}
