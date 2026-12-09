package app.trace.android.reminders

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * "Suggested reminders" found in a conversation's summary (big idea #5, decisions 380-384).
 *
 * Kept as one small JSON text in SharedPreferences, like the reminders (decision 311): no database change
 * (another change owns the schema), not in backups (they can be found again from the summary). Per
 * conversation: the tasks Gemma found, the ones you closed ("No thanks", remembered so they never come
 * back, even after "Redo summary") and the ones you turned into a reminder.
 *
 * [noteCreatedAt] guards against a restored backup putting a different conversation under the same id,
 * as in [Reminder].
 */
data class TodoEntry(
    val noteCreatedAt: Long,
    val items: List<String> = emptyList(),
    val dismissed: List<String> = emptyList(),
    val added: List<String> = emptyList(),
) {
    /** What the conversation screen shows: found, not closed, not made into a reminder yet. */
    val open: List<String> get() = items.filter { item -> dismissed.none { same(it, item) } && added.none { same(it, item) } }

    companion object {
        internal fun same(a: String, b: String) = a.trim().equals(b.trim(), ignoreCase = true)
    }
}

class SuggestedTodoStore(private val storage: ReminderStore.Storage) {

    private val _state = MutableStateFlow(decode(storage.read()))

    /** Conversation id → its entry; live, so the screen updates when the background pass finishes. */
    val state: StateFlow<Map<Long, TodoEntry>> = _state.asStateFlow()

    /** The tasks found for [noteId] (replaces earlier ones; what you closed stays closed). */
    fun found(noteId: Long, noteCreatedAt: Long, items: List<String>) = change { all ->
        val old = all[noteId]?.takeIf { it.noteCreatedAt == noteCreatedAt }
        all + (noteId to TodoEntry(noteCreatedAt, items, old?.dismissed.orEmpty(), old?.added.orEmpty()))
    }

    fun dismiss(noteId: Long, item: String) = change { all ->
        val e = all[noteId] ?: return@change all
        all + (noteId to e.copy(dismissed = (e.dismissed + item).takeLast(MAX_PER_LIST)))
    }

    fun added(noteId: Long, item: String) = change { all ->
        val e = all[noteId] ?: return@change all
        all + (noteId to e.copy(added = (e.added + item).takeLast(MAX_PER_LIST)))
    }

    /** "Redo summary": the old tasks go (new ones come with the new summary); closed ones stay closed. */
    fun clearFound(noteId: Long) = change { all ->
        val e = all[noteId] ?: return@change all
        all + (noteId to e.copy(items = emptyList()))
    }

    @Synchronized
    private fun change(update: (Map<Long, TodoEntry>) -> Map<Long, TodoEntry>) {
        val next = update(_state.value)
        if (next == _state.value) return
        _state.value = next
        storage.write(encode(next))
    }

    companion object {
        const val MAX_PER_LIST = 50

        /** {"12":{"created":1796495910029,"items":["Pay for Diwali"],"dismissed":[],"added":[]}} */
        fun encode(state: Map<Long, TodoEntry>): String {
            val json = JSONObject()
            state.toSortedMap().forEach { (id, e) ->
                json.put(
                    id.toString(),
                    JSONObject()
                        .put("created", e.noteCreatedAt)
                        .put("items", JSONArray(e.items))
                        .put("dismissed", JSONArray(e.dismissed))
                        .put("added", JSONArray(e.added)),
                )
            }
            return json.toString()
        }

        /** Never throws: an unreadable text is "nothing found yet". */
        fun decode(text: String?): Map<Long, TodoEntry> {
            if (text.isNullOrBlank()) return emptyMap()
            return try {
                val json = JSONObject(text)
                buildMap {
                    for (key in json.keys()) {
                        val id = key.toLongOrNull() ?: continue
                        val o = json.optJSONObject(key) ?: continue
                        put(id, TodoEntry(o.optLong("created", -1), strings(o, "items"), strings(o, "dismissed"), strings(o, "added")))
                    }
                }
            } catch (e: JSONException) {
                emptyMap()
            }
        }

        private fun strings(o: JSONObject, name: String): List<String> {
            val array = o.optJSONArray(name) ?: return emptyList()
            return (0 until array.length()).mapNotNull { array.optString(it, "").takeIf(String::isNotBlank) }
        }

        /** The app's store, in its own SharedPreferences file. */
        fun create(context: Context): SuggestedTodoStore {
            val prefs = context.getSharedPreferences("suggested_todos", Context.MODE_PRIVATE)
            return SuggestedTodoStore(object : ReminderStore.Storage {
                override fun read(): String? = prefs.getString("state", null)
                override fun write(text: String) = prefs.edit().putString("state", text).apply()
            })
        }
    }
}
