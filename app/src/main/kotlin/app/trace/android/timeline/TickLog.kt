package app.trace.android.timeline

import app.trace.android.checklist.Checklist
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** A checklist box you ticked in Trace: which note, the item's words, and when (decision 604). */
data class Tick(val noteId: Long, val item: String, val at: Long)

/**
 * When checklist boxes were ticked (decision 604). A note keeps only "[x]", not when it was ticked, so the timeline
 * could never show ticks. From this version on, a box ticked with a tap in the note is written here. Unticking it
 * takes the entry out again. Boxes ticked before, or by typing the "x", have no time and are not shown.
 *
 * One small JSON text (like ReminderStore), not a table: no schema change, and not in backups. At most [MAX]
 * ticks are kept, the newest. [storage] is SharedPreferences in the app, a variable in TickLogTest.
 */
class TickLog(private val storage: Storage) {

    interface Storage {
        fun read(): String?
        fun write(text: String)
    }

    @Synchronized
    fun all(): List<Tick> = decode(storage.read())

    /**
     * The box at [mark] in [before] was tapped, giving [after]. Records a tick (or removes one for an untick) and
     * returns what changed, for tests; null when the tap didn't change a box.
     */
    @Synchronized
    fun boxTapped(noteId: Long, before: String, after: String, mark: Int, now: Long): Tick? {
        val line = Checklist.lines(after).firstOrNull { it.box?.mark == mark } ?: return null
        val box = line.box ?: return null
        val wasChecked = Checklist.lines(before).firstOrNull { it.box?.mark == mark }?.box?.checked ?: return null
        if (wasChecked == box.checked) return null
        val item = after.substring(box.itemStart.coerceAtMost(line.end), line.end).trim()
        if (item.isEmpty()) return null
        val ticks = decode(storage.read()).filterNot { it.noteId == noteId && it.item == item }
        val tick = Tick(noteId, item, now)
        storage.write(encode(if (box.checked) (ticks + tick).takeLast(MAX) else ticks))
        return tick
    }

    companion object {
        const val MAX = 1000

        /** [{"note":12,"item":"hang clothes","at":1766379600000}, …], oldest first. */
        fun encode(ticks: List<Tick>): String = JSONArray().apply {
            ticks.forEach { put(JSONObject().put("note", it.noteId).put("item", it.item).put("at", it.at)) }
        }.toString()

        /** Never throws: an unreadable text is "no ticks". */
        fun decode(text: String?): List<Tick> {
            if (text.isNullOrBlank()) return emptyList()
            return try {
                val array = JSONArray(text)
                (0 until array.length()).mapNotNull { i ->
                    val o = array.optJSONObject(i) ?: return@mapNotNull null
                    val note = o.optLong("note", -1)
                    val at = o.optLong("at", -1)
                    val item = o.optString("item")
                    if (note < 0 || at < 0 || item.isEmpty()) null else Tick(note, item, at)
                }
            } catch (e: JSONException) {
                emptyList()
            }
        }
    }
}
