package app.trace.android.review

import app.trace.android.data.Note
import app.trace.android.data.NoteType
import org.json.JSONArray
import org.json.JSONObject

/**
 * The rules of the review inbox (debug builds only): the notes the PC adds
 * each night for you to answer, tagged #review, #task, #result or #correct.
 *
 * Kept apart from the receiver, with no Android calls, so JVM tests can check
 * every rule (app/src/testDebug).
 *
 * `object` = a class with exactly one instance, like a Java class with only
 * static members.
 */
object ReviewNotes {
    val TAGS = listOf("review", "task", "result", "correct")

    /** A note the PC adds is a few lines; this stops a wrong file from becoming a huge note. */
    const val MAX_CHARS = 4_000

    /**
     * "#review" etc. as a whole word: "#reviewed", "x#task" and "##task" don't count.
     * `(?<!…)` / `(?!…)` = "not preceded / not followed by" (as in Java regex);
     * \p{L} = any letter (Hindi too), \p{N} = any digit.
     */
    private val TAG = Regex("""(?<![\p{L}\p{N}_#])#(review|task|result|correct)(?![\p{L}\p{N}_])""", RegexOption.IGNORE_CASE)

    fun isTagged(text: String): Boolean = TAG.containsMatchIn(text)

    /** Only text notes carrying a tag belong to the inbox: listable and deletable. */
    fun inInbox(note: Note): Boolean = note.type == NoteType.TEXT && isTagged(note.text)

    /** What to save for an ADD: the final text, or why it's refused. */
    sealed interface Prepared {
        data class Ok(val text: String) : Prepared
        data class Refused(val reason: String) : Prepared
    }

    /**
     * Checks [text] (and the optional [tag], e.g. "review") before it becomes a note.
     * A tag that the text doesn't already have goes in front: "#review Should …".
     */
    fun prepare(text: String, tag: String?): Prepared {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return Prepared.Refused("empty text")

        var result = trimmed
        if (tag != null) {
            val name = tag.trim().removePrefix("#").lowercase()
            if (name !in TAGS) return Prepared.Refused("unknown tag '$tag' (use one of ${TAGS.joinToString()})")
            val hasIt = TAG.findAll(trimmed).any { it.groupValues[1].lowercase() == name }
            if (!hasIt) result = "#$name $trimmed"
        }
        return when {
            !isTagged(result) -> Prepared.Refused("no tag: the text needs #review, #task, #result or #correct")
            result.length > MAX_CHARS -> Prepared.Refused("too long: ${result.length} characters (max $MAX_CHARS)")
            else -> Prepared.Ok(result)
        }
    }

    /** An inbox note with exactly [text], so pushing the same file twice adds it once. */
    fun findSame(notes: List<Note>, text: String): Note? = notes.firstOrNull { inInbox(it) && it.text == text }

    /** The inbox notes as JSON for the PC: id, times (epoch milliseconds) and text. */
    fun toJson(notes: List<Note>): JSONArray {
        val array = JSONArray()
        for (note in notes.filter(::inInbox)) {
            array.put(
                JSONObject()
                    .put("id", note.id)
                    .put("createdAt", note.createdAt)
                    .put("editedAt", note.editedAt ?: JSONObject.NULL)
                    .put("text", note.text),
            )
        }
        return array
    }
}
