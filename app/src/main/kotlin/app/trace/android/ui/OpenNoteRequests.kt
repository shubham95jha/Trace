package app.trace.android.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trace.android.data.Note
import app.trace.android.shortcuts.NewNoteShortcut
import app.trace.android.ui.detail.OpenNoteRequest

/**
 * The notes screen's side of [OpenNoteRequest] (decisions 284, 312): a related note or a tapped reminder asks
 * for note N, and this opens it. Runs only while no note is open (an open note saves and closes itself first,
 * see [SaveBeforeOpeningAnother]) and once the list has loaded. Because the notes screen is drawn only after
 * unlocking, a reminder's note never opens past the app lock.
 *
 * - [notes]: the list as shown; [allNotesShown]: false while a search filters it, since the note may be
 *   hidden by the search (then the search is cleared and the note looked for again).
 * - A note that no longer exists: the request is dropped and the list stays.
 */
@Composable
internal fun HandleOpenNoteRequest(
    notes: List<Note>?,
    allNotesShown: Boolean,
    noteOpen: Boolean,
    clearSearch: () -> Unit,
    open: (Note) -> Unit,
) {
    val request by OpenNoteRequest.pending.collectAsStateWithLifecycle()
    val id = request ?: return
    if (noteOpen || notes == null) return
    val currentOpen by rememberUpdatedState(open)
    val currentClear by rememberUpdatedState(clearSearch)
    LaunchedEffect(id, notes, allNotesShown) {
        val note = notes.find { it.id == id }
        if (note == null && !allNotesShown) {
            currentClear() // the list loads again without the search, and this runs again
            return@LaunchedEffect
        }
        OpenNoteRequest.pending.value = null
        note?.let(currentOpen)
    }
}

/**
 * On an open note's screen: when another note is asked for (a tapped reminder), save this one and close it,
 * as back does, so nothing typed is lost; [HandleOpenNoteRequest] then opens the other. A request for this
 * same note is simply done.
 */
@Composable
internal fun SaveBeforeOpeningAnother(noteId: Long, saveAndClose: () -> Unit) {
    val request by OpenNoteRequest.pending.collectAsStateWithLifecycle()
    val id = request ?: return
    val currentSave by rememberUpdatedState(saveAndClose)
    LaunchedEffect(id) {
        if (id == noteId) OpenNoteRequest.pending.value = null else currentSave()
    }
}

/**
 * On an open note's screen: when the widget, the "New note" tile or the shortcut asks for a new note or a voice
 * note, save this one and close it, as back does, so nothing typed is lost (decision 418). The request itself
 * stays waiting, and the notes list, drawn next, takes it. Only drawn behind the app lock, like the list.
 */
@Composable
internal fun SaveBeforeNewCapture(saveAndClose: () -> Unit) {
    val asked by NewNoteShortcut.anyPending.collectAsStateWithLifecycle(initialValue = false)
    if (!asked) return
    val currentSave by rememberUpdatedState(saveAndClose)
    LaunchedEffect(Unit) { currentSave() }
}
