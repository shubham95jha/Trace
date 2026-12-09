package app.trace.android.reminders

import app.trace.android.errors.ErrorLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * One reminder: note [noteId] rings at [at] (milliseconds since 1970, like every time in Trace).
 * [noteCreatedAt] is that note's own creation time, checked when it rings: if a restored backup has
 * put a different note under the same id, the reminder is dropped instead of naming the wrong note.
 */
data class Reminder(val noteId: Long, val at: Long, val noteCreatedAt: Long)

/**
 * The reminders that are set, kept as one small JSON text (decision 311). Not in the notes database (no
 * schema change) and not in backups: a reminder is about this phone's next few days, not part of a note.
 *
 * Also remembers the notes whose "Task found" banner you closed, so it doesn't come back.
 *
 * [state] is live: the chip on a note's screen appears or goes the moment a reminder is set, cancelled or rings.
 * Where the text is kept is up to [storage] (SharedPreferences in the app, a plain variable in the tests).
 */
class ReminderStore(private val storage: Storage) {

    /** Reads and writes the one JSON text. */
    interface Storage {
        fun read(): String?
        fun write(text: String)
    }

    data class State(
        val reminders: Map<Long, Reminder> = emptyMap(),
        /** Notes whose "Task found" banner was closed; the newest [MAX_DISMISSED] are kept. */
        val dismissedTasks: List<Long> = emptyList(),
    )

    private val _state = MutableStateFlow(decode(storage.read()))
    val state: StateFlow<State> = _state.asStateFlow()

    fun get(noteId: Long): Reminder? = _state.value.reminders[noteId]

    /** Sets or replaces the reminder for its note (one per note). */
    fun put(reminder: Reminder) = change { it.copy(reminders = it.reminders + (reminder.noteId to reminder)) }

    /** Removes note [noteId]'s reminder and returns it (null if there was none). */
    @Synchronized
    fun remove(noteId: Long): Reminder? {
        val old = _state.value.reminders[noteId] ?: return null
        change { it.copy(reminders = it.reminders - noteId) }
        return old
    }

    fun dismissTask(noteId: Long) = change { s ->
        if (noteId in s.dismissedTasks) s else s.copy(dismissedTasks = (s.dismissedTasks + noteId).takeLast(MAX_DISMISSED))
    }

    // @Synchronized: the worker (a background thread) and a screen may change it at the same moment.
    @Synchronized
    private fun change(update: (State) -> State) {
        val next = update(_state.value)
        if (next == _state.value) return
        _state.value = next
        storage.write(encode(next))
    }

    companion object {
        const val MAX_DISMISSED = 200

        /** {"reminders":[{"note":42,"at":1765180800000,"created":1765000000000}],"dismissed":[7,9]} */
        fun encode(state: State): String {
            val reminders = JSONArray()
            state.reminders.values.sortedBy { it.noteId }.forEach { r ->
                reminders.put(JSONObject().put("note", r.noteId).put("at", r.at).put("created", r.noteCreatedAt))
            }
            val dismissed = JSONArray()
            state.dismissedTasks.forEach { dismissed.put(it) }
            return JSONObject().put("reminders", reminders).put("dismissed", dismissed).toString()
        }

        /** Never throws: an unreadable or missing text is simply "no reminders". */
        fun decode(text: String?): State {
            if (text.isNullOrBlank()) return State()
            return try {
                val json = JSONObject(text)
                val reminders = mutableMapOf<Long, Reminder>()
                json.optJSONArray("reminders")?.let { array ->
                    for (i in 0 until array.length()) {
                        val o = array.optJSONObject(i) ?: continue
                        val note = o.optLong("note", -1)
                        val at = o.optLong("at", -1)
                        if (note < 0 || at < 0) continue
                        reminders[note] = Reminder(note, at, o.optLong("created", -1))
                    }
                }
                val dismissed = mutableListOf<Long>()
                json.optJSONArray("dismissed")?.let { array ->
                    for (i in 0 until array.length()) array.optLong(i, -1).takeIf { it >= 0 }?.let(dismissed::add)
                }
                State(reminders, dismissed)
            } catch (e: org.json.JSONException) {
                ErrorLog.caught(ErrorLog.Feature.REMINDER, e) // the saved reminders were unreadable
                State()
            }
        }
    }
}
