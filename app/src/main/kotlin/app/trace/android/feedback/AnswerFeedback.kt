package app.trace.android.feedback

import java.io.File
import java.io.FileOutputStream
import org.json.JSONArray
import org.json.JSONObject

/** 👍, 👎, or NONE once you take your rating back (tap the same thumb again). */
enum class Rating { UP, DOWN, NONE }

/** Which screen the answer was on. */
enum class FeedbackScreen { ASK, CHAT }

/**
 * Your rating of one answer (decisions 580–581), kept only on this phone. On the PC, `review-sync.py pull` copies
 * these entries, and `feedback-to-testset.py` turns each 👎 that has a right answer into a new Ask bench question,
 * so daily use grows the bench (roadmap 3.1).
 *
 * Unlike the error log, this holds your question and the answer, so it is private: it stays in Trace's private
 * storage, outside Android's backups, and Settings → "Answer ratings" clears it.
 */
data class AnswerFeedback(
    /** One per answer: rating it again writes a new line with the same id, and the newest line counts. */
    val id: String,
    /** When you last rated it, ms since 1970 UTC. */
    val time: Long,
    val screen: FeedbackScreen,
    val question: String,
    /** What the screen showed: the answer, or a message such as "I couldn't find anything about that". */
    val answer: String,
    /** Notes the answer cited ([1], [2] …). */
    val citedNoteIds: List<Long> = emptyList(),
    /** Every note Ask read for it (cited or not). */
    val readNoteIds: List<Long> = emptyList(),
    /** Which part answered: see [Path]. */
    val path: String,
    val rating: Rating,
    /** What you typed under 👎, if anything. */
    val rightAnswer: String? = null,
    /** "0.1.0-dev (1)": answers change with the app, so a rating is read against the version that gave it. */
    val app: String = "",
) {
    /** The values of [path]. Plain strings, so a new path needs no change to old lines. */
    object Path {
        const val GEMMA = "gemma"
        const val ONE_NOTE = "gemma_one_note"
        const val NOT_FOUND = "not_found"
        const val TASKS = "tasks"
        const val SUM = "sum"
        const val COUNT = "count"
        const val REMINDERS = "reminders"
        const val CHAT = "chat"
        const val MESSAGE = "message"
    }

    fun toJson(): String = JSONObject().apply {
        put("id", id)
        put("time", time)
        put("screen", screen.name)
        put("question", question)
        put("answer", answer)
        put("cited", JSONArray(citedNoteIds))
        put("read", JSONArray(readNoteIds))
        put("path", path)
        put("rating", rating.name)
        if (rightAnswer != null) put("rightAnswer", rightAnswer)
        put("app", app)
    }.toString()

    companion object {
        /** One line back into an entry; null for a line cut short or written by a newer Trace that this one can't read. */
        fun fromJson(line: String): AnswerFeedback? = try {
            val o = JSONObject(line)
            fun ids(name: String): List<Long> = o.optJSONArray(name)?.let { a -> (0 until a.length()).map { a.getLong(it) } }.orEmpty()
            AnswerFeedback(
                id = o.getString("id"),
                time = o.getLong("time"),
                screen = FeedbackScreen.valueOf(o.getString("screen")),
                question = o.getString("question"),
                answer = o.optString("answer"),
                citedNoteIds = ids("cited"),
                readNoteIds = ids("read"),
                path = o.optString("path"),
                rating = Rating.valueOf(o.getString("rating")),
                rightAnswer = if (o.has("rightAnswer")) o.getString("rightAnswer") else null,
                app = o.optString("app"),
            )
        } catch (e: Exception) {
            null
        }
    }
}

/**
 * The ratings on disk (decision 581): one JSON object per line in `feedback.jsonl`, only ever added to. Changing a
 * rating adds a line with the same id; reading keeps the newest line per id and drops taken-back ones (NONE).
 * Past [COMPACT_BYTES] the file is rewritten with only those, so it can't grow without bound.
 *
 * Plain java.io and org.json, every method on one lock: FeedbackLogTest runs it on the PC.
 */
class FeedbackLog(val dir: File) {

    val file = File(dir, FILE)

    @Synchronized
    fun record(entry: AnswerFeedback) {
        if (!dir.isDirectory) dir.mkdirs()
        FileOutputStream(file, true).use { it.write((entry.toJson() + "\n").toByteArray(Charsets.UTF_8)) }
        if (file.length() > COMPACT_BYTES) compact()
    }

    /** The newest rating of every answer, newest first; taken-back ratings left out. */
    @Synchronized
    fun entries(): List<AnswerFeedback> = latest().filter { it.rating != Rating.NONE }.sortedByDescending { it.time }

    @Synchronized
    fun clear() {
        file.delete()
    }

    private fun latest(): List<AnswerFeedback> {
        if (!file.isFile) return emptyList()
        val lines = runCatching { file.readLines(Charsets.UTF_8) }.getOrDefault(emptyList())
        val byId = LinkedHashMap<String, AnswerFeedback>()
        for (line in lines) {
            if (line.isBlank()) continue
            val e = AnswerFeedback.fromJson(line) ?: continue
            byId.remove(e.id) // keeps the order of last change
            byId[e.id] = e
        }
        return byId.values.toList()
    }

    private fun compact() {
        val keep = latest().filter { it.rating != Rating.NONE }
        val tmp = File(dir, "$FILE.tmp")
        tmp.writeText(keep.joinToString("") { it.toJson() + "\n" }, Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    companion object {
        const val FILE = "feedback.jsonl"
        /** About 300 ratings with long answers; then the file is rewritten without old versions of each line. */
        const val COMPACT_BYTES = 1024L * 1024
    }
}
