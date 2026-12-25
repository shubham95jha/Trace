package app.trace.android.ui

import app.trace.android.checklist.Checklist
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

    /** What the database's text means for the open page: the saves still to come, and the text to show instead (or null). */
    data class Arrival(val own: OwnSaves, val ours: Boolean, val draft: String?)

    /**
     * The database shows [now]; last time it showed [shown]. null = nothing new: the page is only drawn again (turned,
     * unlocked, restored). A save that failed or is still on its way must not look undone elsewhere then: that put the
     * old text back over what you typed.
     */
    fun arrived(shown: OwnSaves.Saved, now: OwnSaves.Saved, own: OwnSaves, base: String, draft: String): Arrival? {
        if (now == shown) return null
        own.arrived(now.text, now.title)?.let { return Arrival(it, ours = true, draft = null) }
        // A save of ours never came back (it failed) and this text isn't built on it: a tick in the old text, for example.
        val lost = own.waiting.isNotEmpty() && Checklist.unticked(now.text) != Checklist.unticked(draft.trim())
        return Arrival(OwnSaves(), ours = false, draft = if (lost) null else follow(base, draft, now.text))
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
