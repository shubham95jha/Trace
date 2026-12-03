package app.trace.android.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.trace.android.TraceApplication
import app.trace.android.data.Note
import app.trace.android.data.NoteDao
import app.trace.android.data.NoteType
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Holds the notes screen's state and actions. A ViewModel survives screen
 * rotation (the Activity is destroyed and recreated; this object is not).
 *
 * `class NotesViewModel(private val noteDao: NoteDao)`: the constructor
 * parameter is also a private field. Kotlin's shorthand for the Java
 * "field + constructor that assigns it" pattern.
 */
class NotesViewModel(private val noteDao: NoteDao) : ViewModel() {

    /**
     * The notes to show, newest first.
     *
     * The type is `List<Note>?`. The `?` means "may be null". In Kotlin a
     * plain `List<Note>` can NEVER be null, and the compiler refuses code
     * that reads a `?` value without checking it first. No NullPointerException
     * by accident. Here null means "still loading", which is different from
     * an empty list ("you have no notes").
     *
     * stateIn turns the database Flow into a StateFlow: it always holds the
     * latest value. WhileSubscribed(5_000) stops listening to the database 5 s
     * after the screen goes away, but keeps listening through a rotation.
     */
    val notes: StateFlow<List<Note>?> = noteDao.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initialValue = null)

    fun addNote(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return

        // launch starts a coroutine: a lightweight task that can pause
        // (at noteDao.insert, while the disk write happens) without blocking
        // the UI thread. viewModelScope cancels it if the ViewModel is destroyed.
        viewModelScope.launch {
            noteDao.insert(
                // Named arguments: clearer than positional ones for data.
                // id is left out, so its default (0 = "assign one") is used.
                Note(text = trimmed, createdAt = System.currentTimeMillis(), type = NoteType.TEXT),
            )
        }
    }

    companion object {
        /**
         * Tells Android how to build this ViewModel: it needs the NoteDao,
         * which lives in TraceApplication. Hand-written instead of a
         * dependency-injection library (see docs/DECISIONS.md).
         */
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as TraceApplication
                NotesViewModel(app.database.noteDao())
            }
        }
    }
}
