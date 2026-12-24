package app.trace.android.ask

import app.trace.ai.ask.NoteReminder
import app.trace.android.data.Note
import app.trace.android.reminders.ReminderStore
import app.trace.android.ui.detail.DetailText
import java.time.Instant
import java.time.ZoneId

/** The reminders set on notes, as Ask reads them (decision 897): those ahead and those that rang. */
object AskReminders {
    /** One whose note is gone, or was replaced by another note in a restore, is left out, as when it rings (decision 311). */
    fun of(state: ReminderStore.State, notes: List<Note>, zone: ZoneId): List<NoteReminder> {
        val byId = notes.associateBy { it.id }
        return (state.reminders.values + state.rung).mapNotNull { r ->
            val note = byId[r.noteId]?.takeIf { it.createdAt == r.noteCreatedAt } ?: return@mapNotNull null
            NoteReminder(note.id, Instant.ofEpochMilli(r.at).atZone(zone).toLocalDateTime(), DetailText.title(note))
        }
    }
}
