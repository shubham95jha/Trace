package app.trace.android.ui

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
