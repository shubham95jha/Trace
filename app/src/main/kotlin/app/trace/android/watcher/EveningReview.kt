package app.trace.android.watcher

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.trace.android.R
import app.trace.android.backup.AutoBackup
import app.trace.android.errors.ErrorLog
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The evening reminder (DECISIONS.md #125): once a day, at the time you picked
 * (21:00 by default), clear out old items, let the AI filter sort what is waiting
 * (decision 840) and, if anything is left to look at, post "3 requests from your messages".
 * Tapping it opens the review screen. No reminder for
 * the requests themselves, ever: only this one daily nudge.
 *
 * Booked with WorkManager as a one-off job for the next evening; each run books
 * the next one. WorkManager keeps it across restarts, and needs no new permission
 * (an exact alarm would). Android may run it some minutes late.
 */
object EveningReview {

    private const val WORK = "watcher-evening-review"
    private const val CHANNEL = "evening_review"
    internal const val NOTIFICATION_ID = 4101

    /**
     * Books the next run at [time]. [replace] = true when the time changed (drops
     * the old booking); false = keep an existing booking (screens opening).
     */
    fun schedule(context: Context, time: LocalTime, replace: Boolean) {
        val policy = if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, policy, request(time))
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK)
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    }

    /**
     * The longest the reminder waits for sorting: about 100 messages. Android gives a whole job 10 minutes.
     */
    internal const val SORT_LIMIT_MS = 4 * 60_000L

    /**
     * Runs [sort] for at most [limitMs]; whatever happens in it, the reminder still comes. [attempt] is above 0 when
     * Android stopped this evening's job part-way and runs it again (also after a crash inside Gemma): the reminder
     * then comes at once, without a second try.
     */
    internal suspend fun sortFirst(
        attempt: Int,
        limitMs: Long = SORT_LIMIT_MS,
        onFailed: (Exception) -> Unit = {},
        sort: suspend () -> Unit,
    ) {
        if (attempt > 0) return
        try {
            withTimeoutOrNull(limitMs) { sort() }
        } catch (e: CancellationException) {
            throw e // the job itself was stopped
        } catch (e: Exception) {
            onFailed(e)
        }
    }

    /**
     * This evening's [work], then [bookNext], also when the work failed: otherwise the reminder stopped for good, until
     * Requests was opened again. [work] gives false when the watcher is off: nothing booked then. A job Android stopped
     * is not booked either, because Android runs it again.
     */
    internal suspend fun evening(onFailed: (Exception) -> Unit, bookNext: () -> Unit, work: suspend () -> Boolean) {
        val goesOn = try {
            work()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onFailed(e)
            true
        }
        if (goesOn) bookNext()
    }

    /** The reminder's title and text; null = nothing to look at, no reminder. No names or message text. */
    internal fun reminderText(forYou: Int, unsorted: Int): Pair<String, String>? = when {
        forYou == 0 && unsorted == 0 -> null
        forYou == 0 -> "${messages(unsorted)} not sorted yet" to "Tap to look through them"
        else -> (if (forYou == 1) "1 request from your messages" else "$forYou requests from your messages") to
            if (unsorted == 0) "Things people asked you for today" else "${messages(unsorted)} not sorted yet"
    }

    private fun messages(n: Int) = if (n == 1) "1 message" else "$n messages"

    /** Minutes from [now] until the next [time] (tomorrow's if today's has passed). */
    internal fun minutesUntil(time: LocalTime, now: LocalDateTime = LocalDateTime.now()): Long {
        var next = now.toLocalDate().atTime(time)
        if (!next.isAfter(now.plusMinutes(1))) next = next.plusDays(1)
        return Duration.between(now, next).toMinutes()
    }

    private fun request(time: LocalTime) =
        OneTimeWorkRequestBuilder<EveningReviewWorker>()
            .setInitialDelay(minutesUntil(time), TimeUnit.MINUTES)
            .build()

    internal fun bookNextFromWorker(context: Context, time: LocalTime) {
        // APPEND_OR_REPLACE: added behind the job that is running right now, so it
        // doesn't cancel itself (REPLACE would).
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, request(time))
    }

    /** Posts [reminderText]: safe on the lock screen. */
    internal fun notify(context: Context, title: String, text: String) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = context.getSystemService(NotificationManager::class.java)
        // Every time: one that exists only gets its name of today ("Evening review" until decision 902).
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Requests from messages", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Once a day: requests caught from your messages, to look through"
            },
        )
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, ReviewActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_check_circle)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
    }
}

/** The daily job itself. WorkManager creates it by name, so it needs this exact constructor. */
class EveningReviewWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val watcher = Watcher.get(applicationContext)
        EveningReview.evening(
            onFailed = { ErrorLog.caught(ErrorLog.Feature.EVENING_REVIEW, it) }, // the error log (decision 457)
            bookNext = { EveningReview.bookNextFromWorker(applicationContext, watcher.settings.reviewTime) },
        ) {
            if (!watcher.settings.enabled) return@evening false
            watcher.cleanUp()
            EveningReview.sortFirst(runAttemptCount, onFailed = { ErrorLog.caught(ErrorLog.Feature.WATCHER_AI, it) }) {
                watcher.filter.fixedChecks() // "Ritu, can you…" in a group doesn't count as yours (decision 683)
                Log.i(Watcher.TAG, "Before the reminder: ${watcher.filter.sort(SortPower.CHARGER_OR_BATTERY)}")
            }
            // Turned off while it was sorting: no reminder, nothing booked after this.
            if (!watcher.settings.enabled) return@evening false
            val sections = watcher.sections()
            EveningReview.reminderText(sections.forYou.size, sections.unsorted.size)?.let { (title, text) ->
                EveningReview.notify(applicationContext, title, text)
            }
            // While it's awake anyway: automatic backups on but none for 3 days? (decision 318)
            AutoBackup(applicationContext).warnIfStale()
            true
        }
        // Never "failed": Android would then fail the next evening's job too, which waits behind this one.
        return Result.success()
    }
}
