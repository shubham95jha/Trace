package app.trace.android.backup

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
import app.trace.android.R
import app.trace.android.backup.ui.AutoBackupActivity
import java.time.LocalDate

/**
 * The "couldn't back up" notification (decision 306). Built like the watcher's
 * evening reminder (watcher/EveningReview.kt): its own channel, created the first
 * time it's needed; nothing posted when notifications aren't allowed (the
 * Automatic backups screen still shows the problem); no note text or folder name
 * in it, so it's safe on the lock screen. Tapping it opens the Automatic backups
 * screen, which is behind the app lock like every Trace screen.
 */
object BackupAlert {

    private const val CHANNEL = "backup_problems"
    private const val NOTIFICATION_ID = 4102 // the evening reminder is 4101

    fun allowed(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** Posts (or replaces) the warning. Returns false if notifications aren't allowed. */
    fun post(context: Context, problem: BackupProblem, manual: Boolean): Boolean {
        val (title, text) = BackupFailures.notificationText(problem, context.getString(R.string.app_name), manual)
        return show(context, title, text)
    }

    /**
     * Posts "Trace hasn't backed up since 4 Dec" (decision 317): the same channel and the same
     * notification, so there's never more than one backup warning. [lastSuccess] null = none yet.
     */
    fun postStale(context: Context, lastSuccess: LocalDate?, today: LocalDate): Boolean {
        val (title, text) = BackupStaleness.notificationText(lastSuccess, context.getString(R.string.app_name), today)
        return show(context, title, text)
    }

    private fun show(context: Context, title: String, text: String): Boolean {
        if (!allowed(context)) return false
        // Creating a channel that exists only updates its name and description, so it's done every time.
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Backup problems", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "When an automatic backup couldn't be saved, or hasn't run for days"
            },
        )
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, AutoBackupActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_backup_problem)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text)) // the whole sentence, not cut at one line
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        return true
    }

    /** Removes the warning (after a backup worked, or a new folder was chosen). */
    fun clear(context: Context) {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    }
}
