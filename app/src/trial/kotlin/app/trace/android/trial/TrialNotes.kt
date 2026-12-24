package app.trace.android.trial

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import app.trace.android.TraceApplication
import app.trace.android.data.ConversationSegment
import app.trace.android.data.ConversationSpeaker
import app.trace.android.data.Note
import app.trace.android.data.NoteImage
import app.trace.android.data.NoteImages
import app.trace.android.data.NoteType
import app.trace.android.data.Person
import app.trace.android.data.Task
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import org.json.JSONArray
import org.json.JSONObject

/**
 * The made-up notes of the capture test (scripts/capture-test/captures.json), moved in time so that their "now" is
 * today, plus one conversation of [LONG_LINES] lines, as long as the longest real one (decision 826).
 */
class TrialNotes(private val app: TraceApplication) {
    private val dao = app.database.noteDao()
    private val zone = ZoneId.systemDefault()
    private val people = hashMapOf<String, Long>()
    private var days = 0L

    /** Fills the empty app; returns the long conversation's note id. Refuses when there are notes already. */
    suspend fun fill(): Long {
        check(dao.getAllOldestFirst().isEmpty()) { "there are notes already; clear Trace test first" }
        val all = JSONObject(app.assets.open("captures.json").bufferedReader().use { it.readText() })
        days = ChronoUnit.DAYS.between(OffsetDateTime.parse(all.getString("now")).toLocalDate(), LocalDate.now(zone))
        val notes = all.getJSONArray("notes").objects()
        val ids = notes.associate { it.getString("key") to add(it) }
        for (t in all.getJSONArray("tasks").objects()) addTask(t, ids)
        return addLongConversation(notes.filter { it.getString("type") == "CONVERSATION" })
    }

    /** A conversation as it is right after recording: Trace transcribes it the next time it's opened. */
    suspend fun addWaiting(audio: String): Long {
        check(audio.matches(Regex("[a-z0-9-]+\\.wav"))) { "not a plain file name" }
        val file = File(app.filesDir, "voice/$audio")
        check(file.isFile) { "$audio isn't in the voice folder" }
        return dao.insert(
            Note(
                text = "", createdAt = System.currentTimeMillis(), type = NoteType.CONVERSATION, audioFile = audio,
                audioDurationMs = (file.length() - 44) / 32, transcriptPending = true, // 16 kHz, 16 bit: 32 bytes per ms
            ),
        )
    }

    private suspend fun add(n: JSONObject): Long {
        val type = NoteType.valueOf(n.getString("type"))
        val at = millis(n.getString("at"))
        val text = n.getString("text")
        val key = n.getString("key")
        val lines = if (type == NoteType.CONVERSATION) lines(text) else emptyList()
        val id = dao.insert(
            Note(
                text = if (type == NoteType.CONVERSATION) lines.joinToString("\n") { it.text } else text,
                createdAt = at,
                type = type,
                title = n.text("title"),
                summary = n.text("summary"),
                language = n.text("language")?.takeIf { it != "hi" }, // null = Hindi, as in the app
                audioDurationMs = lines.lastOrNull()?.let { it.startMs + LINE_MS },
                imageFile = if (type == NoteType.SCREENSHOT) picture("trial-$key.webp", text) else null,
                imageHash = if (type == NoteType.SCREENSHOT) "trial-$key" else null,
                imageText = n.optJSONArray("images")?.let { a -> NoteImages.combinedText((0 until a.length()).map(a::getString)) },
            ),
        )
        n.optJSONArray("images")?.let { dao.insertImages(images(id, at, key, it)) }
        addLines(id, at, lines)
        return id
    }

    private fun images(noteId: Long, at: Long, key: String, texts: JSONArray): List<NoteImage> =
        (0 until texts.length()).map { i ->
            val name = "trial-$key-$i.webp"
            NoteImage(noteId = noteId, position = i, file = picture(name, texts.getString(i)), hash = null, text = texts.getString(i), addedAt = at)
        }

    private class Line(val startMs: Long, val who: String, val text: String)

    /** "[0:06] Priya: haan, …" → who said what, and when. */
    private fun lines(text: String): List<Line> = text.lines().mapNotNull { LINE.matchEntire(it.trim()) }.map {
        val (min, sec, who, said) = it.destructured
        Line((min.toLong() * 60 + sec.toLong()) * 1000, who, said)
    }

    private suspend fun addLines(noteId: Long, at: Long, lines: List<Line>) {
        if (lines.isEmpty()) return
        val others = lines.map { it.who }.distinct() - "Me"
        dao.insertSegments(
            lines.map { ConversationSegment(noteId = noteId, startMs = it.startMs, endMs = it.startMs + LINE_MS, speaker = others.indexOf(it.who) + 1, text = it.text) },
        )
        for ((i, name) in others.withIndex()) {
            val person = people.getOrPut(name) { app.database.peopleDao().insertPerson(Person(name = name, nameKey = Person.keyOf(name), createdAt = at)) }
            app.database.peopleDao().insertSpeaker(ConversationSpeaker(noteId = noteId, speaker = i + 1, personId = person))
        }
    }

    private suspend fun addLongConversation(conversations: List<JSONObject>): Long {
        val said = conversations.flatMap { lines(it.getString("text")) }
        val lines = (0 until LONG_LINES).map { i -> said[i % said.size].let { Line(i * LINE_MS, it.who, it.text) } }
        val at = System.currentTimeMillis() - 60 * 60_000
        val id = dao.insert(
            Note(
                text = lines.joinToString("\n") { it.text }, createdAt = at, type = NoteType.CONVERSATION, title = "A long evening at home",
                summary = conversations.firstNotNullOf { it.text("summary") }, audioDurationMs = LONG_LINES * LINE_MS,
            ),
        )
        addLines(id, at, lines)
        return id
    }

    private suspend fun addTask(t: JSONObject, ids: Map<String, Long>) {
        val at = millis(t.getString("at"))
        val done = t.optBoolean("done")
        app.database.taskDao().insert(
            Task(
                title = t.getString("title"), done = done, doneAt = if (done) at else null,
                dueDay = t.text("dueDay")?.let { LocalDate.parse(it).plusDays(days).toString() },
                noteId = t.text("note")?.let { ids[it] }, createdAt = at, updatedAt = at,
            ),
        )
    }

    private var firstPicture: File? = null

    /**
     * A tall picture, the size of a real screenshot: decoding it is part of what scrolling costs. Drawn once (with the
     * first [text]) and copied for the rest: drawing 30 took longer than the 10 seconds Android gives a broadcast.
     */
    private fun picture(name: String, text: String): String {
        val store = app.screenshots.store
        firstPicture?.let { it.copyTo(store.file(name), overwrite = true); return name }
        val bitmap = Bitmap.createBitmap(1080, 2400, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 44f; color = Color.DKGRAY }
        Canvas(bitmap).apply {
            drawColor(Color.rgb(240, 236, 228))
            text.split('\n').flatMap { it.chunked(42) }.forEachIndexed { i, line -> drawText(line, 60f, 160f + i * 70, paint) }
        }
        store.save(bitmap, name)
        bitmap.recycle()
        firstPicture = store.file(name)
        return name
    }

    private fun millis(at: String): Long = LocalDateTime.parse(at).plusDays(days).atZone(zone).toInstant().toEpochMilli()

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }
    private fun JSONObject.text(name: String): String? = if (isNull(name)) null else getString(name)

    private companion object {
        const val LONG_LINES = 345
        const val LINE_MS = 6_000L
        val LINE = Regex("""\[(\d+):(\d\d)] ([^:]+): (.*)""")
    }
}
