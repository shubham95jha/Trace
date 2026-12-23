package app.trace.android.morning

import android.Manifest
import android.app.Notification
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
import app.trace.android.MainActivity
import app.trace.android.R
import app.trace.android.TraceApplication
import app.trace.android.errors.ErrorLog
import app.trace.android.watcher.EveningReview
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/**
 * The morning card's settings (decisions 707, 708), kept in SharedPreferences "morning": no database change.
 * - [cardOn]: the card on the home screen (on by default).
 * - [hiddenOn]: the day ("2026-12-23") its ✕ was tapped; it comes back the next morning.
 * - [notifyOn] / [notifyTime]: the morning notification, off by default, 7:30 unless you pick another time.
 */
class MorningSettings(context: Context) {
    private val prefs = context.getSharedPreferences("morning", Context.MODE_PRIVATE)

    var cardOn: Boolean
        get() = prefs.getBoolean(KEY_CARD, true)
        set(value) = prefs.edit().putBoolean(KEY_CARD, value).apply()

    var hiddenOn: String?
        get() = prefs.getString(KEY_HIDDEN, null)
        set(value) = prefs.edit().putString(KEY_HIDDEN, value).apply()

    var notifyOn: Boolean
        get() = prefs.getBoolean(KEY_NOTIFY, false)
        set(value) = prefs.edit().putBoolean(KEY_NOTIFY, value).apply()

    var notifyTime: LocalTime
        get() = runCatching { LocalTime.parse(prefs.getString(KEY_TIME, null)) }.getOrNull() ?: DEFAULT_TIME
        set(value) = prefs.edit().putString(KEY_TIME, value.toString()).apply()

    companion object {
        private const val KEY_CARD = "cardOn"
        private const val KEY_HIDDEN = "hiddenOn"
        private const val KEY_NOTIFY = "notifyOn"
        private const val KEY_TIME = "notifyTime"
        val DEFAULT_TIME: LocalTime = LocalTime.of(7, 30)
    }
}

/**
 * The optional morning notification (decision 706): once a day at the time you picked, "Today: 3 tasks (1 overdue),
 * 1 reminder". Booked like the evening review: a one-off WorkManager job for the next morning, and each run books the
 * next. No new permission (an exact alarm would need one); Android may post it a few minutes late.
 *
 * Privacy: on the lock screen only the title shows (counts, no names). Unlocked, the text lists the first few
 * things, but only while the app lock is off; with the app lock on it says "Open Trace to see them" (like the tasks
 * widget, decision 669). Nothing for today = no notification.
 */
object MorningNotice {
    private const val WORK = "morning-notice"
    private const val CHANNEL = "morning"
    private const val NOTIFICATION_ID = 4301

    /** Turns it on or off, or moves it to a new time. */
    fun apply(context: Context, settings: MorningSettings) {
        if (settings.notifyOn) {
            WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, request(settings.notifyTime))
        } else {
            WorkManager.getInstance(context).cancelUniqueWork(WORK)
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
        }
    }

    /** At app start: books it if it's on and nothing is booked (KEEP leaves an existing booking alone). */
    fun ensureBooked(context: Context) {
        val settings = MorningSettings(context)
        if (!settings.notifyOn) return
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.KEEP, request(settings.notifyTime))
    }

    private fun request(time: LocalTime) =
        OneTimeWorkRequestBuilder<MorningNoticeWorker>()
            .setInitialDelay(EveningReview.minutesUntil(time), TimeUnit.MINUTES)
            .build()

    internal fun bookNextFromWorker(context: Context, time: LocalTime) {
        // Behind the job that is running now, so it doesn't cancel itself.
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, request(time))
    }

    internal suspend fun post(app: TraceApplication) {
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val state = app.reminders.state.value
        val content = Morning.build(
            Morning.Input(app.tasks.all(), state.reminders.values.toList(), state.rung, app.notes.allOldestFirst(), ZonedDateTime.now()),
        )
        val title = Morning.notificationTitle(content) ?: return
        val manager = app.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Morning", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Once a morning, if you turn it on: what today holds"
                    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                },
            )
        }
        val open = PendingIntent.getActivity(
            app, NOTIFICATION_ID,
            Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val lockOn = app.appLock.settings.enabled
        val lines = if (lockOn) emptyList() else Morning.notificationLines(content)
        val text = if (lockOn) "Open Trace to see them" else lines.firstOrNull() ?: "Open Trace to see them"
        // The lock-screen version: the title only.
        val public = NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_check_circle)
            .setContentTitle(title)
            .build()
        val builder = NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_check_circle)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
        if (lines.size > 1) {
            builder.setStyle(NotificationCompat.InboxStyle().also { style -> lines.forEach(style::addLine) })
        }
        NotificationManagerCompat.from(app).notify(NOTIFICATION_ID, builder.build())
    }
}

/** The morning job. WorkManager creates it by name, so it needs this exact constructor. */
class MorningNoticeWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as TraceApplication
        val settings = MorningSettings(app)
        if (!settings.notifyOn) return Result.success() // turned off: nothing booked after this
        try {
            MorningNotice.post(app)
        } catch (e: Exception) {
            ErrorLog.caught(ErrorLog.Feature.REMINDER, e)
        }
        MorningNotice.bookNextFromWorker(app, settings.notifyTime)
        return Result.success()
    }
}
