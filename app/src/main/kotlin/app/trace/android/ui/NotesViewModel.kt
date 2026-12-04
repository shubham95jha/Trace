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
import app.trace.android.TraceApplication
import app.trace.android.data.Note
import app.trace.android.data.NoteRepository
import app.trace.android.export.MarkdownExport
import java.io.IOException
import java.time.ZonedDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
) : ViewModel() {

    /**
     * The notes to show, newest first. null = still loading, which is
     * different from an empty list ("you have no notes").
     *
     * stateIn turns the database Flow into a StateFlow: it always holds the
     * latest value. WhileSubscribed(5_000) stops listening to the database 5 s
     * after the screen goes away, but keeps listening through a rotation.
     */
    val notes: StateFlow<List<Note>?> = repository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initialValue = null)

    // The usual pair: a private MutableStateFlow only this class can change,
    // exposed as a read-only StateFlow (like a private field + public getter).
    private val _message = MutableStateFlow<UserMessage?>(null)
    val message: StateFlow<UserMessage?> = _message.asStateFlow()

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

    fun delete(note: Note) {
        viewModelScope.launch {
            repository.delete(note)
            _message.value = UserMessage.Deleted(note)
        }
    }

    fun undoDelete(note: Note) {
        viewModelScope.launch { repository.restore(note) }
    }

    /** Writes every note as Markdown into the file the user picked ([uri]). */
    fun exportMarkdown(uri: Uri) {
        viewModelScope.launch {
            // `try` is an expression in Kotlin: its value is the last line of
            // whichever block ran, so _message gets Exported or ExportFailed.
            _message.value = try {
                val notes = repository.allOldestFirst()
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

    companion object {
        private const val TAG = "Trace"

        /**
         * Tells Android how to build this ViewModel: it needs the repository,
         * which lives in TraceApplication. Hand-written instead of a
         * dependency-injection library (see docs/DECISIONS.md #15).
         */
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as TraceApplication
                NotesViewModel(app.notes, app.contentResolver)
            }
        }
    }
}
