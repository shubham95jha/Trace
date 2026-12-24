package app.trace.android.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trace.android.TraceApplication
import app.trace.android.ask.openAskAbout
import app.trace.android.conversation.openConversation
import app.trace.android.data.Note
import app.trace.android.data.NoteType
import app.trace.android.lock.setLockedContent
import kotlinx.coroutines.flow.map

/**
 * Opens a note on top of the screen you're on, so Back returns there (decision 854), at the words [at] is about when
 * given (851). [note]'s kind decides the screen: a conversation has its own.
 */
fun openNote(context: Context, note: Note, at: OpenAt? = null) {
    if (note.type == NoteType.CONVERSATION) openConversation(context, note.id, at) else openNote(context, note.id, at)
}

/** The same when only the note's number is known; a conversation is passed on to its own screen. */
fun openNote(context: Context, noteId: Long, at: OpenAt? = null) {
    val intent = Intent(context, NoteActivity::class.java).putExtra(EXTRA_NOTE_ID, noteId)
    context.startActivity(at?.putInto(intent) ?: intent)
}

private const val EXTRA_NOTE_ID = "noteId"

/**
 * One open note, as a screen of its own (decision 854): typed notes, voice notes and screenshots. The page itself is
 * [NoteEditorScreen]; saving and deleting are done by [OpenNotes], which outlives this screen.
 */
class NoteActivity : ComponentActivity() {

    /** Back or the bin was pressed: the note is saved or deleted already, so leaving the screen saves nothing more. */
    private var done = false

    /** Once: a second quick Back must not save or delete again. */
    private fun leave(finishNote: () -> Unit) {
        if (done) return
        done = true
        finishNote()
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val noteId = intent.getLongExtra(EXTRA_NOTE_ID, -1)
        val openAt = OpenAt.from(intent)
        val openNotes = OpenNotes.of(this)
        // Text that couldn't be saved a moment ago (decision 822). After a rotation the page has it already.
        val unsaved = if (savedInstanceState == null) openNotes.takeUnsaved(noteId) else null
        setLockedContent {
            AfterOpenNote {
                NoteRoute(
                    noteId, openAt, unsaved,
                    onClose = { note, edit -> leave { openNotes.close(note, edit) } },
                    onDelete = { note, edit -> leave { openNotes.delete(note, edit) } },
                    // Leaving for good without Back (a reminder or the widget goes to home and closes this screen):
                    // then a failed save must bring the text back, as on Back.
                    onSave = { note, edit -> if (!done) { if (isFinishing) openNotes.close(note, edit) else openNotes.save(note, edit) } },
                    onGone = ::finish,
                )
            }
        }
    }
}

@Composable
private fun NoteRoute(
    noteId: Long,
    openAt: OpenAt?,
    unsaved: OpenNotes.Unsaved?,
    onClose: (Note, NoteEdit) -> Unit,
    onDelete: (Note, NoteEdit) -> Unit,
    onSave: (Note, NoteEdit) -> Unit,
    onGone: () -> Unit,
) {
    val context = LocalContext.current
    val conversations = (context.applicationContext as TraceApplication).conversations
    // Its own query, never a search's list: an edit can't make the note disappear (decision 853). null = still loading.
    val loaded by remember(noteId) { conversations.observeNote(noteId).map { Loaded(it) } }.collectAsStateWithLifecycle(initialValue = null)
    var seen by remember { mutableStateOf(false) }
    val note = loaded?.note
    LaunchedEffect(loaded) {
        when {
            loaded == null -> Unit
            note == null -> {
                if (!seen) Toast.makeText(context, "That note isn't there any more", Toast.LENGTH_SHORT).show()
                onGone()
            }
            note.type == NoteType.CONVERSATION -> {
                openConversation(context, noteId, openAt)
                onGone()
            }
            else -> seen = true
        }
    }
    // The same background before the note is there: no flash.
    Surface(Modifier.fillMaxSize()) {
        if (note != null && note.type != NoteType.CONVERSATION) {
            NoteEditorScreen(
                note = note,
                openAt = openAt,
                unsaved = unsaved?.let { it.text to it.title },
                onClose = { edit -> onClose(note, edit) },
                onDelete = { edit -> onDelete(note, edit) },
                // Ask about this note only (decision 236). Saves the edit first, so Gemma reads what you see.
                onAsk = { edit -> onSave(note, edit); openAskAbout(context, note.id) },
                onSave = { edit -> onSave(note, edit) },
            )
        }
    }
}

private class Loaded(val note: Note?)
