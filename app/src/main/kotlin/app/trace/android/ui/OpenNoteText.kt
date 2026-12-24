package app.trace.android.ui

import app.trace.android.data.Note
import app.trace.android.data.NoteTitle

/**
 * An open note whose saved text changes underneath it (decision 800): a task ticked on the Tasks screen, the
 * widget, the morning card or a reminder ticks its line in the note while the note is still open. The note screen
 * works on its own copy of the text (the draft), so without this, going back saved the old copy over the tick.
 */
object OpenNoteText {

    /**
     * The text the open note should show now, or null to leave the draft alone.
     *
     * - [base]: the saved text the draft started from.
     * - [draft]: what the note screen holds now.
     * - [saved]: the note's saved text now.
     */
    fun follow(base: String, draft: String, saved: String): String? = when {
        saved == base -> null // nothing changed underneath
        draft.trim() == saved.trim() -> null // our own save (saving trims the ends): keep the cursor and spaces
        draft.trim() == base.trim() -> saved // nothing typed since: show what was saved
        else -> null // you typed something: your text wins
    }
}

/**
 * What the open note hands over when it is saved, closed or deleted.
 *
 * - [before]: the note as it was when editing started. A note emptied on purpose is deleted when you go back, and its
 *   Undo gives this text: the note's saved text may by then be a half-deleted one, saved during a pause (decision 850).
 * - [force]: write it even if it looks unchanged, because an earlier save of this screen isn't visible yet.
 */
data class NoteEdit(val text: String, val title: String?, val before: Note, val force: Boolean = false)

/**
 * The saves an open note has made itself and hasn't seen come back from the database yet (decision 850). While you
 * type, the note is saved at every pause, and each save comes back a moment later as "the note changed". Without this
 * list a late one would look like a change made elsewhere, and undo what you typed since.
 */
data class OwnSaves(val waiting: List<Saved> = emptyList()) {
    data class Saved(val text: String, val title: String?)

    /** Is there anything to save, given what the database last showed? A failed save isn't tried again by itself. */
    fun needed(text: String, title: String?, shown: Note): Boolean =
        clean(text, title) != (waiting.lastOrNull() ?: Saved(shown.text, shown.title))

    fun plus(text: String, title: String?) = OwnSaves((waiting + clean(text, title)).takeLast(KEPT))

    /** The database shows this now: null = not one of ours, else the saves still to come. */
    fun arrived(text: String, title: String?): OwnSaves? {
        val at = waiting.indexOf(Saved(text, title))
        return if (at < 0) null else OwnSaves(waiting.drop(at + 1))
    }

    companion object {
        private const val KEPT = 5

        // As NoteRepository.saveEdit stores them.
        private fun clean(text: String, title: String?) = Saved(text.trim(), if (title == "") "" else NoteTitle.clean(title))
    }
}
