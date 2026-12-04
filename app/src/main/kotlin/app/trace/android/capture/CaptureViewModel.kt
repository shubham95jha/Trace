package app.trace.android.capture

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.trace.android.TraceApplication
import app.trace.android.data.Note
import app.trace.android.data.NoteRepository
import kotlinx.coroutines.launch

/**
 * The "Save to Trace" popup's brain. The text is saved the moment the popup
 * opens; after that the user can only undo it, edit it, or let it go.
 *
 *   Saving ──▶ Saved ──(Edit)──▶ Editing ──(Done / back / tap outside)──▶ Closing ──▶ Finished
 *                │                                                           ▲
 *                ├──(Undo)───────────────────────────────────────────────────┘
 *                └──(timer / back / tap outside)──────────────────────────────▶ Finished
 *
 * The ViewModel survives rotation, so the note is saved exactly once even if
 * the popup is rebuilt.
 */
class CaptureViewModel(private val repository: NoteRepository) : ViewModel() {

    sealed interface State {
        /** The insert is running (a few milliseconds). Nothing is drawn yet. */
        data object Saving : State
        data class Saved(val note: Note) : State
        data class Editing(val note: Note) : State
        /** The card is hidden and a last write is finishing. */
        data object Closing : State
        /** The popup should close now, optionally after a short toast. */
        data class Finished(val notice: Notice?) : State
    }

    /** Toasts shown as the popup closes. The activity turns them into text. */
    enum class Notice { NOTHING_TO_SAVE, REMOVED }

    /*
     * Compose's own state holders instead of StateFlow (which NotesViewModel
     * uses). For a text field Google recommends this: Compose reads the new
     * text in the same frame, while a StateFlow arrives a frame later and can
     * make the cursor jump while typing. `private set` = anyone can read,
     * only this class can assign.
     */
    var state: State by mutableStateOf(State.Saving)
        private set

    /** The edit box's text plus cursor position (TextFieldValue holds both). */
    var draft: TextFieldValue by mutableStateOf(TextFieldValue())
        private set

    private var started = false

    /** Saves [text] as a note. Called from onCreate; does nothing the second time. */
    fun start(text: String?) {
        if (started) return
        started = true
        viewModelScope.launch {
            val note = text?.let { repository.addText(it) }
            // The user may have closed the popup while we were saving; then
            // leave the state alone (the note is saved either way).
            if (state == State.Saving) {
                state = if (note != null) State.Saved(note) else State.Finished(Notice.NOTHING_TO_SAVE)
            }
        }
    }

    fun undo() {
        val current = state as? State.Saved ?: return // `as?` = cast, or null if it isn't one
        finishAfter {
            repository.delete(current.note)
            Notice.REMOVED
        }
    }

    fun edit() {
        val current = state as? State.Saved ?: return
        // Cursor at the end, ready to add a thought after the saved text.
        draft = TextFieldValue(current.note.text, selection = TextRange(current.note.text.length))
        state = State.Editing(current.note)
    }

    fun updateDraft(value: TextFieldValue) {
        draft = value
    }

    /**
     * Done, back, a tap outside the card, the timer, or leaving for another
     * app. An open edit is saved first; an emptied note is removed.
     *
     * `when (val current = state)` reads `state` once into `current`, so every
     * branch (and the smart casts inside) sees the same value.
     */
    fun close() {
        when (val current = state) {
            is State.Editing -> finishAfter {
                val result = repository.saveEdit(current.note, draft.text)
                if (result == NoteRepository.EditResult.DELETED) Notice.REMOVED else null
            }
            State.Saving, is State.Saved -> state = State.Finished(notice = null)
            State.Closing, is State.Finished -> Unit // already closing
        }
    }

    /** Hides the card at once, runs [write], then asks the activity to close. */
    private fun finishAfter(write: suspend () -> Notice?) {
        state = State.Closing
        viewModelScope.launch { state = State.Finished(write()) }
    }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as TraceApplication
                CaptureViewModel(app.notes)
            }
        }
    }
}
