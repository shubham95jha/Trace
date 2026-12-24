package app.trace.android.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trace.android.TraceApplication
import app.trace.android.data.Note
import app.trace.android.data.NoteRepository
import app.trace.android.errors.ErrorLog
import app.trace.android.errors.attempt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus

/**
 * What an open note does to the database (decision 854). One for the whole app, in the app's scope: the note's screen
 * closes at once on Back, and what is left to do or say then belongs to no screen. The screen you come back to shows it
 * ([AfterOpenNote], and the notes list with its own snackbar).
 */
class OpenNotes(private val repository: NoteRepository, private val scope: CoroutineScope) {

    /** A note that was just deleted, for "Note deleted · Undo". [undoFailed]: Undo was tried and didn't work. */
    data class Deleted(val note: Note, val undoFailed: Boolean = false)

    /** An edit that couldn't be saved. The note opens again with it, so nothing typed is lost (decision 822). */
    data class Unsaved(val noteId: Long, val text: String, val title: String?)

    private val _deleted = MutableStateFlow<Deleted?>(null)
    val deleted: StateFlow<Deleted?> = _deleted.asStateFlow()

    private val _unsaved = MutableStateFlow<Unsaved?>(null)
    val unsaved: StateFlow<Unsaved?> = _unsaved.asStateFlow()

    // The scope runs on the main thread, so the saves of one note are written in the order they were asked for.
    private fun change(onFailed: () -> Unit, block: suspend () -> Unit) {
        scope.launch { attempt(ErrorLog.Feature.SAVE, onFailed, block) }
    }

    /**
     * You paused typing, or Trace left the screen (decisions 320, 850): saved, not closed or deleted. If it fails, the
     * text is still in the open note, and going back tries again and says so.
     */
    fun save(note: Note, edit: NoteEdit) = change(onFailed = {}) { repository.saveDraft(note, edit.text, edit.title, edit.force) }

    /** Back: saved; an emptied note is deleted, with Undo, which brings back the note as it was before you edited it. */
    fun close(note: Note, edit: NoteEdit) = change(onFailed = { _unsaved.value = Unsaved(note.id, edit.text, edit.title) }) {
        if (repository.saveEdit(note, edit.text, edit.title, edit.force) == NoteRepository.EditResult.DELETED) {
            _deleted.value = Deleted(edit.before)
        }
    }

    /** The bin: Undo also brings back what was typed (decision 804). */
    fun delete(note: Note, edit: NoteEdit) = change(onFailed = { _unsaved.value = Unsaved(note.id, edit.text, edit.title) }) {
        _deleted.value = Deleted(repository.deleteOpen(note, edit.text, edit.title, edit.before, edit.force))
    }

    fun undoDelete(note: Note) = change(onFailed = { _deleted.value = Deleted(note, undoFailed = true) }) { repository.restore(note) }

    /** The message was shown, or a screen took it over. Only that one: a newer message must not be lost. */
    fun shown(message: Deleted) {
        _deleted.compareAndSet(message, null)
    }

    /** The unsaved edit of note [noteId], once. */
    fun takeUnsaved(noteId: Long): Unsaved? = _unsaved.value?.takeIf { it.noteId == noteId }?.also { _unsaved.compareAndSet(it, null) }

    companion object {
        @Volatile private var shared: OpenNotes? = null

        /** The app's one [OpenNotes]. */
        fun of(context: Context): OpenNotes = shared ?: synchronized(this) {
            shared ?: (context.applicationContext as TraceApplication).let { app ->
                OpenNotes(app.notes, app.appScope + Dispatchers.Main.immediate)
            }.also { shared = it }
        }
    }
}

/**
 * Around a screen that notes are opened from: when you come back to it, "Note deleted · Undo" shows at its bottom, and
 * an edit that couldn't be saved opens its note again. Only the screen in front does this.
 */
@Composable
fun AfterOpenNote(content: @Composable () -> Unit) {
    val openNotes = OpenNotes.of(LocalContext.current)
    val snackbar = remember { SnackbarHostState() }
    val deleted by openNotes.deleted.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
    LaunchedEffect(deleted) {
        val message = deleted ?: return@LaunchedEffect
        val text = if (message.undoFailed) "Couldn't bring the note back" else "Note deleted"
        val result = snackbar.showSnackbar(text, actionLabel = "Undo", duration = SnackbarDuration.Long)
        openNotes.shown(message)
        if (result == SnackbarResult.ActionPerformed) openNotes.undoDelete(message.note)
    }
    ReopenUnsavedNote()
    Box(Modifier.fillMaxSize()) {
        content()
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
    }
}

/** Opens a note again with the edit that couldn't be saved (decision 822). */
@Composable
internal fun ReopenUnsavedNote() {
    val context = LocalContext.current
    val unsaved by OpenNotes.of(context).unsaved.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
    LaunchedEffect(unsaved) {
        val edit = unsaved ?: return@LaunchedEffect
        Toast.makeText(context, "Couldn't save the note. Your text is still here.", Toast.LENGTH_LONG).show()
        openNote(context, edit.noteId)
    }
}
