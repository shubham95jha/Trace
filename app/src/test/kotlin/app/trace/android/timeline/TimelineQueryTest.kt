package app.trace.android.timeline

import app.trace.android.data.NoteType
import app.trace.android.data.TestDatabase
import app.trace.android.reminders.Reminder
import app.trace.android.reminders.ReminderStore
import app.trace.android.search.DateFilter
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/**
 * The timeline's SQL on a real SQLite database built from schemas/14.json (decision 605; 13 before titles, decision 620): what each query returns,
 * paging through every row, the filters, and that the notes page and the person filter use their indexes.
 */
class TimelineQueryTest {

    private val zone = ZoneId.of("Asia/Kolkata")
    private val db = TestDatabase().apply { createVersion(14) }
    private fun at(day: Int, hour: Int) = LocalDate.of(2026, 12, day).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    @After fun close() = db.close()

    /** Room's ":name" parameters filled with SQL literals, for JDBC. */
    private fun fill(sql: String, values: Map<String, Any?>): String =
        values.keys.sortedByDescending { it.length }.fold(sql) { s, name ->
            val v = values[name]
            val literal = when (v) {
                null -> "NULL"
                is String -> "'" + v.replace("'", "''") + "'"
                is List<*> -> v.joinToString(", ") { if (it is String) "'$it'" else it.toString() }
                else -> v.toString()
            }
            s.replace(":$name", literal)
        }

    private fun noteRow(r: Map<String, Any?>) = TimelineNoteRow(
        r["id"] as Long, r["createdAt"] as Long, NoteType.valueOf(r["type"] as String), r["head"] as String?, r["summaryHead"] as String?,
        r["audioDurationMs"] as Long?, (r["transcriptPending"] as Long) != 0L, r["title"] as String?,
    )

    /** TimelineDao on the test database, through the same SQL Room compiles. */
    private val dao = object : TimelineDao {
        override suspend fun notesPage(fromMs: Long, upToMs: Long, beforeAt: Long, beforeId: Long, types: List<String>, personId: Long?, limit: Int) =
            db.query(fill(TimelineDao.NOTES_PAGE, mapOf("fromMs" to fromMs, "upToMs" to upToMs, "beforeAt" to beforeAt, "beforeId" to beforeId, "types" to types, "personId" to personId, "limit" to limit)))
                .rows.map(::noteRow)

        override suspend fun notesByIds(ids: List<Long>) =
            db.query(fill(TimelineDao.NOTES_BY_IDS, mapOf("ids" to ids))).rows.map(::noteRow)

        override suspend fun corrections(fromMs: Long, toMs: Long, personId: Long?) =
            db.query(fill(TimelineDao.CORRECTIONS, mapOf("fromMs" to fromMs, "toMs" to toMs, "personId" to personId)))
                .rows.map { CorrectionTime(it["noteId"] as Long, it["createdAt"] as Long) }

        override suspend fun notesWithPerson(personId: Long) =
            db.query("SELECT DISTINCT noteId FROM conversation_speakers WHERE personId = $personId").rows.map { it["noteId"] as Long }
    }

    private fun addNote(id: Long, createdAt: Long, type: String, text: String) =
        db.exec("INSERT INTO notes (id, text, createdAt, type, transcriptPending) VALUES (?, ?, ?, ?, 0)", listOf(id, text, createdAt, type))

    private fun seed() {
        addNote(1, at(18, 9), "TEXT", "todo list\n[x] cut nails")
        addNote(2, at(19, 9), "CONVERSATION", "[0:01] Papa: mandap 9 baje")
        addNote(3, at(20, 9), "VOICE", "doodh lena hai")
        addNote(4, at(20, 9), "SCREENSHOT", "Rapido ₹25") // the same millisecond as note 3
        addNote(5, at(21, 9), "CONVERSATION", "[0:01] Me: tent")
        for (i in 10L..40L) addNote(i, at(10, 0) + i * 60_000, "TEXT", "old note $i")
        db.exec("INSERT INTO people (id, name, nameKey, createdAt) VALUES (1, 'Papa', 'papa', 0)")
        db.exec("INSERT INTO conversation_speakers (noteId, speaker, personId, suggestDismissed) VALUES (2, 0, 1, 0)")
        for ((note, time) in listOf(2L to at(19, 20), 2L to at(19, 21), 5L to at(21, 10))) {
            db.exec(
                "INSERT INTO correction_events (noteId, startMs, endMs, modelText, beforeText, afterText, createdAt) VALUES (?, 0, 1, 'a', 'a', 'b', ?)",
                listOf(note, time),
            )
        }
    }

    private fun source(reminders: ReminderStore.State = ReminderStore.State(), ticks: List<Tick> = emptyList()) =
        TimelineSource(dao, { reminders }, { ticks }, zone)

    private fun everything(filter: TimelineFilter, src: TimelineSource, pageSize: Int): List<TimelineItem> = runBlocking {
        val range = filter.millis(LocalDate.of(2026, 12, 22), zone)
        val extras = src.extras(filter, range, at(22, 12))
        val shown = ArrayList<TimelineItem>()
        var cursor: TimelinePages.Cursor? = null
        var pages = 0
        do {
            val (notes, done) = src.notes(filter, range, cursor, pageSize)
            val page = TimelinePages.page(notes, done, extras, cursor)
            shown += page.items
            cursor = page.next
        } while (cursor != null && ++pages < 100)
        shown
    }

    @Test fun `every row once, newest first, across small pages`() {
        seed()
        val reminders = ReminderStore.State(
            reminders = mapOf(3L to Reminder(3, at(23, 9), at(20, 9))),
            rung = listOf(Reminder(1, at(19, 18), at(18, 9))),
        )
        val ticks = listOf(Tick(1, "cut nails", at(18, 22)))
        val all = everything(TimelineFilter(), source(reminders, ticks), pageSize = 4)
        assertEquals(36 + 1 + 1 + 1 + 2, all.size) // notes, reminder set, rung, tick, 2 correction rows
        assertEquals(all.sortedWith(TIMELINE_ORDER), all)
        assertEquals(all.size, all.map { it.key }.toSet().size)
        assertEquals("r:set:3", all.first().key) // tomorrow's reminder on top
        assertEquals("Corrected 2 lines", all.single { it.key.startsWith("c:2:") }.detail)
        // Same as one big page.
        assertEquals(all, everything(TimelineFilter(), source(reminders, ticks), pageSize = 1000))
    }

    @Test fun `a line you only said is right isn't counted as corrected`() {
        seed()
        for (note in listOf(2L, 3L)) {
            db.exec(
                "INSERT INTO correction_events (noteId, startMs, endMs, modelText, beforeText, afterText, createdAt) VALUES (?, 5, 6, 'a', 'theek hai', 'theek hai', ?)",
                listOf(note, at(19, 22)),
            )
        }
        val rows = everything(TimelineFilter(kinds = setOf(TimelineKind.CORRECTIONS)), source(), 10)
        assertEquals(listOf(5L, 2L), rows.map { it.noteId })
        assertEquals("Corrected 2 lines", rows.last().detail)
    }

    @Test fun `filters by type, person and date`() {
        seed()
        val voiceAndShots = everything(TimelineFilter(kinds = setOf(TimelineKind.VOICE, TimelineKind.SCREENSHOT)), source(), 2)
        assertEquals(listOf(4L, 3L), voiceAndShots.map { it.noteId })
        val papa = everything(TimelineFilter(personId = 1, personName = "Papa"), source(), 2)
        assertEquals(listOf("c:2:2026-12-19", noteKey(2)), papa.map { it.key })
        val week = everything(TimelineFilter(date = DateFilter.WEEK), source(), 2) // Mon 21 – Tue 22 Dec
        assertEquals(listOf("c:5:2026-12-21", noteKey(5)), week.map { it.key })
        val corrections = everything(TimelineFilter(kinds = setOf(TimelineKind.CORRECTIONS)), source(), 2)
        assertTrue(corrections.all { it.kind == TimelineKind.CORRECTIONS })
        assertEquals(2, corrections.size)
    }

    @Test fun `the notes page walks the createdAt index and the person filter its index`() {
        val values = mapOf("fromMs" to 0, "upToMs" to Long.MAX_VALUE, "beforeAt" to 5, "beforeId" to 9, "types" to listOf("TEXT", "VOICE"), "limit" to 60)
        val plain = plan(fill(TimelineDao.NOTES_PAGE, values + ("personId" to null)))
        assertTrue(plain, plain.contains("index_notes_createdAt"))
        assertFalse("no sort of the whole table: $plain", plain.contains("TEMP B-TREE"))
        val person = plan(fill(TimelineDao.NOTES_PAGE, values + ("personId" to 1)))
        assertTrue(person, person.contains("index_conversation_speakers_personId"))
        assertTrue(plan(fill(TimelineDao.NOTES_BY_IDS, mapOf("ids" to listOf(1, 2)))).let { it.contains("PRIMARY KEY") || it.contains("INTEGER PRIMARY KEY") })
    }

    private fun plan(sql: String): String = db.query("EXPLAIN QUERY PLAN $sql").rows.joinToString(" | ") { it["detail"].toString() }
}
