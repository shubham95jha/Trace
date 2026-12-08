package app.trace.android.ui

import android.content.ContentResolver
import android.net.Uri
import android.util.Log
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
import app.trace.android.data.Note
import app.trace.android.data.NoteRepository
import app.trace.android.data.NoteType
import app.trace.android.export.MarkdownExport
import app.trace.android.search.KeywordSearch
import app.trace.android.search.NoteMatcher
import app.trace.android.ui.components.TodayBanner
import app.trace.android.ui.components.todayBanner
import java.io.IOException
import java.time.ZonedDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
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
    data class Deleted(val note: Note) : UserMessage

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
) : ViewModel() {

    /**
     * The search box: null = closed, "" = open but empty (shows every note).
     * Changed by the screen through [setSearchQuery].
     */
    private val _searchQuery = MutableStateFlow<String?>(null)

    // Caches each note's loose Roman key between searches (decision 151).
    private val matcher = NoteMatcher()
    val searchQuery: StateFlow<String?> = _searchQuery.asStateFlow()

    /**
     * The words actually being searched for (see KeywordSearch.words), also
     * used to highlight them. Empty = no search, show every note.
     *
     * Debounced: while you type, a new search starts only once you've paused
     * for SEARCH_DELAY_MS, instead of hitting the database at every keystroke.
     * Clearing the box (no words) applies at once. distinctUntilChanged skips
     * changes that don't change the words, like typing a trailing space.
     *
     * @OptIn: debounce with a per-value delay is marked "preview" API by the
     * coroutines library (it may still change in a future version); the
     * annotation says we accept that. The build fails without it.
     */
    @OptIn(FlowPreview::class)
    val searchWords: StateFlow<List<String>> = _searchQuery
        .map { KeywordSearch.words(it.orEmpty()) } // orEmpty(): null becomes ""
        .distinctUntilChanged()
        .debounce { words -> if (words.isEmpty()) 0L else SEARCH_DELAY_MS }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initialValue = emptyList())

    /**
     * The notes to show, newest first: every note, or only the ones matching
     * the search (exact matches, then "Related" ones found by meaning: see
     * NoteResults, decision 135). null = still loading, which is different from an empty list
     * ("you have no notes").
     *
     * flatMapLatest: for each new list of words, switch to that search's
     * database Flow and stop listening to the previous one.
     * stateIn turns the database Flow into a StateFlow: it always holds the
     * latest value (so the old results stay on screen until the new ones
     * arrive, no flicker). WhileSubscribed(5_000) stops listening to the
     * database 5 s after the screen goes away, but keeps listening through a rotation.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val notes: StateFlow<NoteResults?> = searchWords
        .flatMapLatest { words ->
            // With the search model, notes similar in meaning are merged in (HybridSearch);
            // without it, this is exactly the keyword search.
            val query = _searchQuery.value.orEmpty().trim()
            // Keyword matches are found in memory (NoteMatcher), so "tamatar" also finds
            // टमाटर and "tamaatar" (decision 150). Off the main thread: flowOn.
            val keywordHits = if (words.isEmpty()) repository.observeAll()
            else repository.observeAll().map { all -> matcher.search(all, words) }.flowOn(Dispatchers.Default)
            if (hybrid == null || words.isEmpty()) keywordHits.map { NoteResults(it, words = words) }
            else keywordHits.mapLatest { hits -> hybrid.search(query, words, hits).copy(words = words) }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initialValue = null)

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
        _searchQuery.value = query
    }

    fun addNote(text: String) {
        // launch starts a coroutine: a lightweight task that can pause (while
        // the disk write happens) without blocking the UI thread.
        viewModelScope.launch { repository.addText(text) }
    }

    /** Called when the editor closes. An emptied note is deleted, with Undo. */
    fun saveEdit(note: Note, newText: String) {
        viewModelScope.launch {
            if (repository.saveEdit(note, newText) == NoteRepository.EditResult.DELETED) {
                _message.value = UserMessage.Deleted(note)
            }
        }
    }

    /**
     * Trace left the screen with a note open: keep what's typed, without closing or deleting it (decision 320).
     * An app shortcut restarts Trace's screens, and swiping Trace away from Recents ends them: both used to
     * throw away an edit that was only saved on back.
     */
    fun saveDraft(note: Note, text: String) {
        viewModelScope.launch { repository.saveDraft(note, text) }
    }

    fun delete(note: Note) {
        viewModelScope.launch {
            repository.delete(note)
            _message.value = UserMessage.Deleted(note)
        }
    }

    fun undoDelete(note: Note) {
        viewModelScope.launch { repository.restore(note) }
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
                val markdown = MarkdownExport.render(notes, ZonedDateTime.now())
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
                UserMessage.ExportFailed
            } catch (e: SecurityException) {
                // The app that owns the file took back our access.
                Log.w(TAG, "Export failed", e)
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
                )
            }
        }
    }
}
