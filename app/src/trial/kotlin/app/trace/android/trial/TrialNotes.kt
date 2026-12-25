package app.trace.android.trial

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.room.withTransaction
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
import java.nio.ByteBuffer
import java.nio.ByteOrder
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
        addForPhoneChecks()
        return addLongConversation(notes.filter { it.getString("type") == "CONVERSATION" })
    }

    /** Adds what the phone checks need to notes from an older [fill], once. */
    suspend fun topUp(): String {
        val all = dao.getAllOldestFirst()
        val added = all.none { FAR_WORD_NOTE in it.text }
        if (added) addForPhoneChecks()
        val long = checkNotNull(all.lastOrNull { it.title == LONG_TITLE }) { "no long conversation; run fill" }
        if (FAR_WORD_TALK !in long.text) {
            // Straight into the two tables: the app's own `finish` only takes a conversation that waits for its transcript.
            val line = app.database.conversationDao().segments(long.id).sortedBy { it.startMs }[FAR_LINE]
            val text = long.text.lines().mapIndexed { i, t -> if (i == FAR_LINE) t.replace(line.text, FAR_LINE_TEXT) else t }.joinToString("\n")
            check(FAR_WORD_TALK in text) { "line $FAR_LINE of the text isn't that line of the conversation" }
            app.database.withTransaction {
                val db = app.database.openHelper.writableDatabase
                db.execSQL("UPDATE conversation_segments SET text = ? WHERE id = ?", arrayOf<Any>(FAR_LINE_TEXT, line.id))
                db.execSQL("UPDATE notes SET text = ? WHERE id = ?", arrayOf<Any>(text, long.id))
            }
        }
        return if (added) "added" else "there already"
    }

    /** What only the phone checks need (decision 881). The script searches for these exact words. */
    private suspend fun addForPhoneChecks() {
        val at = System.currentTimeMillis() - 3 * 86_400_000L
        val lines = (1..70).map { if (it == 55) "55. $FAR_WORD_NOTE and the tall ladder go to the store room" else "$it. ${SHELVES[it % SHELVES.size]}" }
        dao.insert(Note(text = lines.joinToString("\n"), createdAt = at, type = NoteType.TEXT, title = "What is on which shelf"))
        val jobs = "[ ] order brass hooks\n[ ] oil the gate"
        val jobsId = dao.insert(Note(text = jobs, createdAt = at - 60_000, type = NoteType.TEXT, title = "Weekend jobs"))
        checkNotNull(app.tasks.makeFromLine(jobsId, jobs, at - 60_000, "[ ] order brass hooks")) { "no task from the note's line" }
        // Decision 721: these emoji once closed Trace inside Gemma. The PC can't type them on the phone.
        dao.insert(Note(text = "Good night beta \uD83D\uDE02\uD83D\uDE4F\uD83C\uDFFD \uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67 \uD83C\uDDEE\uD83C\uDDF3, the lullaby about the silver boat worked", createdAt = at - 120_000, type = NoteType.TEXT))
    }

    /**
     * A sound file of about [seconds] in the voice folder: the made-up Hindi sentence Trace checks itself with, again and
     * again with a second of silence between. Made here, so that no build needs a door for writing files (decision 880).
     */
    fun makeSpeech(seconds: Int): File {
        require(seconds in 5..3600) { "between 5 seconds and an hour" }
        val said = checkNotNull(TrialNotes::class.java.getResourceAsStream("/app/trace/speech/selfcheck-hi.pcm")) { "no sentence in this build" }.use { it.readBytes() }
        val once = said + ByteArray(32_000)
        val times = (seconds * 32_000 + once.size - 1) / once.size
        val file = File(app.filesDir, "voice/trial-speech-${System.currentTimeMillis()}.wav").apply { parentFile?.mkdirs() }
        val size = times * once.size
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(16_000).putInt(32_000).putShort(2).putShort(16) // plain, mono, 16 kHz, 16 bit
            .put("data".toByteArray()).putInt(size)
        file.outputStream().buffered().use { out ->
            out.write(header.array())
            repeat(times) { out.write(once) }
        }
        return file
    }

    /** Deletes the conversations made of [makeSpeech]'s sentence, also imported and recorded ones; how many. */
    suspend fun forgetSpeech(): Int {
        val sentence = Regex("svaad accha hai|\u0938\u094D\u0935\u093E\u0926 \u0905\u091A\u094D\u091B\u093E \u0939\u0948")
        val made = dao.getAllOldestFirst().filter {
            it.type == NoteType.CONVERSATION && (it.audioFile.orEmpty().startsWith("trial-speech") || sentence.findAll(it.text).count() >= 3)
        }
        for (note in made) app.conversations.delete(note.id)
        return made.size
    }

    /** Reads a picture with [text] on it (drawn large, black on white) with the real OCR; [noteId] 0 = as a screenshot. */
    suspend fun addPicture(text: String, noteId: Long): String {
        val bitmap = Bitmap.createBitmap(1080, 1400, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 90f; color = Color.BLACK }
        Canvas(bitmap).apply {
            drawColor(Color.WHITE)
            text.split('|').forEachIndexed { i, line -> drawText(line, 80f, 300f + i * 160, paint) }
        }
        val file = File.createTempFile("trial-", ".png", app.cacheDir)
        try {
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val uri = Uri.fromFile(file)
            return if (noteId > 0) app.screenshots.attachToNote(noteId, uri).name else app.screenshots.importOne(uri).name
        } finally {
            bitmap.recycle()
            file.delete()
        }
    }

    /** A recording as it is right after it was made: Trace transcribes it by itself ([type] VOICE) or the next time it's opened. */
    suspend fun addWaiting(audio: String, type: NoteType = NoteType.CONVERSATION, language: String? = null): Long {
        check(audio.matches(Regex("[a-z0-9-]+\\.wav"))) { "not a plain file name" }
        val file = File(app.filesDir, "voice/$audio")
        check(file.isFile) { "$audio isn't in the voice folder" }
        return dao.insert(
            Note(
                text = "", createdAt = System.currentTimeMillis(), type = type, language = language, audioFile = audio,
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
        val lines = (0 until LONG_LINES).map { i -> said[i % said.size].let { Line(i * LINE_MS, it.who, if (i == FAR_LINE) FAR_LINE_TEXT else it.text) } }
        val at = System.currentTimeMillis() - 60 * 60_000
        val id = dao.insert(
            Note(
                text = lines.joinToString("\n") { it.text }, createdAt = at, type = NoteType.CONVERSATION, title = LONG_TITLE,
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

        // Words that are nowhere else, far down in the two long notes. scripts/trace-test.py knows them too.
        const val FAR_LINE = 300
        const val LONG_TITLE = "A long evening at home"
        const val FAR_WORD_TALK = "zardozi"
        const val FAR_LINE_TEXT = "$FAR_WORD_TALK ke dabbe mein chhat wale kamre ki chaabi rakhi hai"
        const val FAR_WORD_NOTE = "quillfork"
        val SHELVES = listOf(
            "Blue box with the old cables and two chargers", "Winter blankets, washed, in the big bag", "Steel plates for guests",
            "Paint left over from the kitchen, check if it dried", "Cricket bat, two balls and the pump", "Files from 2019 to 2023",
        )
        val LINE = Regex("""\[(\d+):(\d\d)] ([^:]+): (.*)""")
    }
}
