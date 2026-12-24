package app.trace.android.digest

import android.content.Context
import android.os.BatteryManager
import android.os.PowerManager
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.trace.ai.summary.DigestItem
import app.trace.ai.summary.DigestWriter
import app.trace.android.TraceApplication
import app.trace.android.ai.GemmaSummarizer
import app.trace.android.data.Note
import app.trace.android.data.NoteType
import app.trace.android.voice.formatDuration
import app.trace.android.ui.hashtags
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The daily and weekly digests (big idea #4, decisions 386-389): Gemma writes a short English digest of a
 * day's notes and conversations, saved as a normal text note tagged #digest, so it is searchable, backed up
 * and exported like any note.
 *
 * - On demand: home ⋮ → "Daily digest" → "Write today's digest" (or "This week's digest").
 * - Nightly, if you turn it on: a WorkManager job that may run only while the phone is **charging and idle**
 *   (Android's "device idle": screen off and not used for a while). If you pick the phone up, Android stops
 *   the job, and Gemma (about 3 GB) stops with it. It writes the day's digest once a night between 22:00 and
 *   06:00, and on Sunday nights the week's digest too.
 *
 * Writing a digest for a day that already has one replaces Trace's text in the same note and keeps the lines you
 * added (DigestText, decision 821). Only when Trace can't tell which lines are yours does it make a second note.
 */
class Digests(private val app: TraceApplication) {

    private val prefs = app.getSharedPreferences("digest", Context.MODE_PRIVATE)
    private val gemma = GemmaSummarizer(app.ai)
    private val lock = Mutex()

    private val _writing = MutableStateFlow(false)

    /** true while a digest is being written (the dialog shows it, and a second tap waits). */
    val writing: StateFlow<Boolean> = _writing.asStateFlow()

    fun available(): Boolean = gemma.isAvailable()

    enum class Outcome { SAVED, UPDATED, NOTHING, NO_MODEL, FAILED }

    data class Result(val outcome: Outcome, val note: Note? = null)

    /** Whether the nightly digest is on (off until you turn it on). */
    var nightly: Boolean
        get() = prefs.getBoolean(KEY_NIGHTLY, false)
        set(value) {
            prefs.edit().putBoolean(KEY_NIGHTLY, value).apply()
            schedule(app, value)
        }

    /** The digest of [day]'s notes and conversations. */
    suspend fun writeDaily(day: LocalDate): Result = write(dailyTitle(day)) { writer ->
        val items = notesOf(day, day).filterNot(::isDigest).map(::item)
        if (items.isEmpty()) null else writer.daily(day.format(LONG_DAY), items)
    }

    /**
     * The digest of the 7 days ending on [lastDay]: from that week's daily digests when there are at least
     * two, otherwise from the week's notes themselves.
     */
    suspend fun writeWeekly(lastDay: LocalDate): Result = write(weeklyTitle(lastDay)) { writer ->
        val first = lastDay.minusDays(6)
        val week = notesOf(first, lastDay)
        val dailies = week.filter { isDigest(it) && it.text.startsWith(DAILY_PREFIX) }
        val items = if (dailies.size >= 2) dailies.map(::item) else week.filterNot(::isDigest).map(::item)
        if (items.isEmpty()) null else writer.weekly("${first.format(SHORT_DAY)} to ${lastDay.format(SHORT_DAY)}", items)
    }

    private suspend fun write(title: String, body: suspend (DigestWriter) -> String?): Result = lock.withLock {
        if (!gemma.isAvailable()) return Result(Outcome.NO_MODEL)
        _writing.value = true
        try {
            val writer = DigestWriter({ system, user -> gemma.write(system, user, ANSWER_TOKENS).orEmpty() })
            val text = gemma.holding { body(writer) } ?: return Result(Outcome.NOTHING)
            val full = "$title\n\n$text\n\n#digest"
            val existing = app.notes.allOldestFirst().lastOrNull { isDigest(it) && it.text.lineSequence().first() == title }
            // What Trace wrote last; its first line says which day or week it was for.
            val key = if (title.startsWith(WEEKLY_PREFIX)) KEY_WRITTEN_WEEK else KEY_WRITTEN_DAY
            val written = prefs.getString(key, null)?.takeIf { it.lineSequence().first() == title }
            val rewritten = existing?.let { DigestText.rewrite(it.text, written, edited = it.editedAt != null, new = full) }
            val result = if (existing != null && rewritten != null) {
                app.notes.saveEdit(existing, rewritten)
                Result(Outcome.UPDATED, existing)
            } else {
                Result(Outcome.SAVED, app.notes.addText(full))
            }
            prefs.edit().putString(key, full).apply()
            result
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            // A native model failure can surface as an Error; it must not crash Trace.
            Log.e(TAG, "Digest failed", e)
            Result(Outcome.FAILED)
        } finally {
            _writing.value = false
        }
    }

    private suspend fun notesOf(first: LocalDate, last: LocalDate): List<Note> {
        val zone = ZoneId.systemDefault()
        val from = first.atStartOfDay(zone).toInstant().toEpochMilli()
        val to = last.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return app.notes.allOldestFirst().filter { it.createdAt in from until to && !it.transcriptPending }
    }

    /** What the night job does (see the class comment). */
    internal suspend fun nightlyRun(now: LocalDateTime) {
        if (!nightly || !available()) return
        val todo = nightWork(now, prefs.getString(KEY_LAST_NIGHT, null), prefs.getString(KEY_LAST_WEEK, null)) ?: return
        if (!quietAndCharging() || !gemma.hasRoom()) return // tried again at the next run
        if (todo.daily) {
            val daily = writeDaily(todo.day)
            Log.i(TAG, "Nightly digest for ${todo.day}: ${daily.outcome}")
            if (daily.outcome == Outcome.FAILED) return // tried again at the next run
            prefs.edit().putString(KEY_LAST_NIGHT, todo.day.toString()).apply()
        }
        if (todo.weekly) {
            val weekly = writeWeekly(todo.day)
            Log.i(TAG, "Weekly digest: ${weekly.outcome}")
            if (weekly.outcome != Outcome.FAILED) prefs.edit().putString(KEY_LAST_WEEK, todo.day.toString()).apply()
        }
    }

    /** A second check on top of the job's own rules: screen off and on the charger, right now. */
    private fun quietAndCharging(): Boolean {
        val power = app.getSystemService(PowerManager::class.java)
        val battery = app.getSystemService(BatteryManager::class.java)
        return !power.isInteractive && battery.isCharging
    }

    companion object {
        private const val TAG = "TraceDigest"
        private const val KEY_NIGHTLY = "nightly"
        private const val KEY_LAST_NIGHT = "lastNight"
        /** The Sunday whose week digest is written: Android may stop the job between the two (you pick the phone up). */
        private const val KEY_LAST_WEEK = "lastWeek"
        /** The daily and weekly digest as Trace last wrote them, to tell your lines from Trace's (decision 821). */
        private const val KEY_WRITTEN_DAY = "writtenDay"
        private const val KEY_WRITTEN_WEEK = "writtenWeek"
        private const val WORK = "nightly-digest"
        private const val NIGHT_START = 22
        private const val NIGHT_END = 6
        private const val ANSWER_TOKENS = 450

        const val DAILY_PREFIX = "Daily digest · "
        const val WEEKLY_PREFIX = "Weekly digest · "

        private val SHORT_DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
        private val LONG_DAY = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.ENGLISH)

        /** "Daily digest · Wed 10 Dec 2026": the note's first line, and so its title. */
        fun dailyTitle(day: LocalDate) = DAILY_PREFIX + day.format(DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH))

        /** "Weekly digest · 4–10 Dec 2026" (or "28 Nov – 4 Dec 2026" across months). */
        fun weeklyTitle(lastDay: LocalDate): String {
            val first = lastDay.minusDays(6)
            val start = if (first.month == lastDay.month) "${first.dayOfMonth}" else first.format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)) + " "
            return WEEKLY_PREFIX + start + "–" + (if (first.month == lastDay.month) "" else " ") +
                lastDay.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH))
        }

        fun isDigest(note: Note) = note.type == NoteType.TEXT && isDigestText(note.text)

        /** A text tagged #digest (the morning card leaves these out of "yesterday" and task lists, decisions 703-704). */
        fun isDigestText(text: String) = "digest" in hashtags(text, max = 20).map { it.lowercase() }

        /** One note as the digest sees it: a conversation by its summary when it has one. */
        internal fun item(note: Note): DigestItem {
            val time = Instant.ofEpochMilli(note.createdAt).atZone(ZoneId.systemDefault()).toLocalTime()
                .format(DateTimeFormatter.ofPattern("HH:mm"))
            val kind = when (note.type) {
                NoteType.TEXT -> if (isDigest(note)) "Daily digest" else "Text note"
                NoteType.VOICE -> "Voice note"
                NoteType.SCREENSHOT -> note.sourceApp?.let { "Screenshot from $it" } ?: "Screenshot"
                NoteType.CONVERSATION -> "Conversation, ${formatDuration(note.audioDurationMs ?: 0)}" +
                    if (!note.summary.isNullOrBlank()) " (its summary)" else ""
            }
            val text = if (note.type == NoteType.CONVERSATION && !note.summary.isNullOrBlank()) note.summary.orEmpty() else note.text
            return DigestItem(time, kind, text)
        }

        /** What a night run still has to write, for the day that ends that night. */
        internal data class NightWork(val day: LocalDate, val daily: Boolean, val weekly: Boolean)

        /** null = nothing: it's daytime, or all of it is written ([lastNight], [lastWeek]: the days already done). */
        internal fun nightWork(now: LocalDateTime, lastNight: String?, lastWeek: String?): NightWork? {
            if (now.hour in NIGHT_END until NIGHT_START) return null
            // After midnight it's still "last night": the day before.
            val day = if (now.hour < NIGHT_END) now.toLocalDate().minusDays(1) else now.toLocalDate()
            val daily = lastNight != day.toString()
            val weekly = day.dayOfWeek == DayOfWeek.SUNDAY && lastWeek != day.toString()
            return NightWork(day, daily, weekly).takeIf { daily || weekly }
        }

        /** Turns the nightly job on or off. */
        fun schedule(context: Context, on: Boolean) {
            val work = WorkManager.getInstance(context)
            if (!on) {
                work.cancelUniqueWork(WORK)
                return
            }
            // Every 2 hours at most, and only while charging and idle; most runs see "not night" or
            // "done already" and end at once, without loading Gemma.
            val request = PeriodicWorkRequestBuilder<DigestWorker>(2, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiresCharging(true).setRequiresDeviceIdle(true).build())
                .build()
            work.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}

/** The nightly digest job. WorkManager creates it by name, so it needs this exact constructor. */
class DigestWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        (applicationContext as TraceApplication).digests.nightlyRun(LocalDateTime.now())
        return Result.success()
    }
}
