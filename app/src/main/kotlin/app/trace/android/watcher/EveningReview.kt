package app.trace.android.watcher

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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

/**
 * The evening reminder (DECISIONS.md #125): once a day, at the time you picked
 * (21:00 by default), clear out old items and, if any requests are waiting, post
 * "3 requests to review". Tapping it opens the review screen. No reminder for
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

    /** Posts "N requests to review". No names, no message text: safe on the lock screen. */
    internal fun notify(context: Context, count: Int) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Evening review", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Once a day: requests caught from your messages, to look through"
                },
            )
        }
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, ReviewActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_check_circle)
            .setContentTitle(if (count == 1) "1 request to review" else "$count requests to review")
            .setContentText("Things people asked you for today")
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
        try {
            val watcher = Watcher.get(applicationContext)
            if (!watcher.settings.enabled) return Result.success() // turned off: nothing booked after this
            watcher.cleanUp()
            watcher.filter.fixedChecks() // "Ritu, can you…" in a group doesn't count as yours (decision 683)
            val count = watcher.forYouCount()
            if (count > 0) EveningReview.notify(applicationContext, count)
            // While it's awake anyway: automatic backups on but none for 3 days? (decision 318)
            AutoBackup(applicationContext).warnIfStale()
            EveningReview.bookNextFromWorker(applicationContext, watcher.settings.reviewTime)
            return Result.success()
        } catch (e: Exception) {
            // Written to the error log (decision 457), then failed as before.
            ErrorLog.caught(ErrorLog.Feature.EVENING_REVIEW, e)
            throw e
        }
    }
}
