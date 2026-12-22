package app.trace.android.tasks

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.trace.android.R
import app.trace.android.TraceApplication
import app.trace.android.data.Task
import app.trace.android.errors.ErrorLog
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.launch

/**
 * A task's reminder (decision 661): a one-off WorkManager job "task-reminder-42" for task 42, like note reminders
 * (decision 310: can ring some minutes late while the phone dozes). The time lives on the task (`remindAt`), so it
 * is backed up; after a restore [rebookAll] books the ones still ahead. One that already passed isn't rung late.
 *
 * The notification shows only the task's title (on a private lock screen just "Trace reminder", as decision 312),
 * opens Tasks through the app lock, and has a "Done" button that ticks the task. On Android 12+ Done asks for the
 * screen lock first when the phone is locked (setAuthenticationRequired).
 */
class TaskReminders(private val context: Context) {

    /** Books, moves or cancels [id]'s reminder to match [task] (null = deleted). */
    fun changed(id: Long, task: Task?) {
        val at = task?.remindAt
        val work = WorkManager.getInstance(context)
        if (task == null || task.done || at == null || at <= System.currentTimeMillis()) {
            work.cancelUniqueWork(workName(id))
            // A done or deleted task's reminder that is showing goes away too.
            if (task == null || task.done) NotificationManagerCompat.from(context).cancel(TAG, id.toInt())
            return
        }
        val request = OneTimeWorkRequestBuilder<TaskReminderWorker>()
            .setInitialDelay(at - System.currentTimeMillis(), TimeUnit.MILLISECONDS)
            .setInputData(Data.Builder().putLong(KEY_TASK, id).build())
            .addTag(WORK_TAG)
            .build()
        work.enqueueUniqueWork(workName(id), ExistingWorkPolicy.REPLACE, request)
    }

    /** Every open task with a reminder still ahead gets its booking (at start, and after a restore). */
    suspend fun rebookAll() {
        val app = context.applicationContext as TraceApplication
        for (task in app.database.taskDao().withRemindersAfter(System.currentTimeMillis())) changed(task.id, task)
    }

    internal suspend fun ring(id: Long) {
        val app = context.applicationContext as TraceApplication
        val task = app.tasks.get(id) ?: return
        val at = task.remindAt ?: return
        if (task.done) return
        // A job for an older time that started just as the reminder was moved later: the new job rings instead.
        if (at - System.currentTimeMillis() > STALE_MS) return
        notify(task)
    }

    private fun notify(task: Task) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Task reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "The reminders you set on tasks"
                    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                },
            )
        }
        val id = task.id.toInt()
        val open = PendingIntent.getActivity(
            context, id,
            Intent(context, TasksActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val done = PendingIntent.getBroadcast(
            context, id,
            Intent(context, TaskDoneReceiver::class.java).putExtra(KEY_TASK, task.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val doneAction = NotificationCompat.Action.Builder(R.drawable.ic_check_circle, "Done", done)
            .setAuthenticationRequired(true) // from the lock screen: unlock first (Android 12+)
            .build()
        val appName = context.getString(R.string.app_name)
        val hidden = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_check_circle)
            .setContentTitle("$appName reminder")
            .setContentText("Unlock to see it")
            .build()
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_check_circle)
            .setContentTitle(task.title)
            .setContentText("Task · tap to open Tasks")
            .setContentIntent(open)
            .addAction(doneAction)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(hidden)
            .build()
        NotificationManagerCompat.from(context).notify(TAG, id, notification)
    }

    companion object {
        internal const val KEY_TASK = "taskId"
        private const val WORK_TAG = "task-reminder"
        private const val CHANNEL = "task-reminders"
        private const val TAG = "task-reminder"
        private const val STALE_MS = 2 * 60_000L

        private fun workName(id: Long) = "task-reminder-$id"
    }
}

/** The job for one task reminder. WorkManager creates it by name, so it needs this exact constructor. */
class TaskReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val id = inputData.getLong(TaskReminders.KEY_TASK, -1)
        try {
            if (id >= 0) (applicationContext as TraceApplication).taskReminders.ring(id)
        } catch (e: Exception) {
            ErrorLog.caught(ErrorLog.Feature.REMINDER, e)
            throw e
        }
        return Result.success()
    }
}

/** "Done" on a task reminder (and the tasks widget's tick, decision 669): ticks the task without opening Trace. */
class TaskDoneReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra(TaskReminders.KEY_TASK, -1)
        if (id < 0) return
        val app = context.applicationContext as TraceApplication
        val result = goAsync()
        app.appScope.launch {
            try {
                app.tasks.get(id)?.let { app.tasks.setDone(it, true) }
            } catch (e: Exception) {
                ErrorLog.caught(ErrorLog.Feature.REMINDER, e)
            } finally {
                result.finish()
            }
        }
    }
}
