package app.trace.android.reminders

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
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.trace.android.MainActivity
import app.trace.android.R
import app.trace.android.TraceApplication
import app.trace.android.data.Note
import app.trace.android.data.NoteType
import app.trace.android.errors.ErrorLog
import app.trace.android.ui.detail.DetailText
import app.trace.android.ui.detail.OpenNoteRequest
import app.trace.android.ui.formatShortDate
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

/**
 * "Remind me" on a note or conversation (decisions 310-312): at the time you chose, a notification with the
 * note's title; tapping it opens the note, through the app lock.
 *
 * How it rings: each reminder is a one-off WorkManager job ("reminder-42" for note 42), booked with a delay,
 * the same way as the watcher's evening review. WorkManager keeps the booking through restarts and app
 * updates and needs no new permission. It isn't an exact alarm: if the phone has been lying untouched
 * (Android's "Doze"), it can ring some minutes late, or when you next pick the phone up.
 *
 * What is set lives in [ReminderStore] (a small JSON text in SharedPreferences), so screens can show
 * "⏰ Tomorrow 9:00 am" without asking WorkManager.
 */
class Reminders(private val context: Context) {

    private val prefs = context.getSharedPreferences("reminders", Context.MODE_PRIVATE)
    private val store = ReminderStore(object : ReminderStore.Storage {
        override fun read(): String? = prefs.getString(KEY_STATE, null)
        override fun write(text: String) = prefs.edit().putString(KEY_STATE, text).apply()
    })

    /** Reminders that are set and closed "Task found" banners; live. */
    val state: StateFlow<ReminderStore.State> = store.state

    /**
     * Reminders of notes deleted in the last moments, kept in memory so the list's "Undo" brings the
     * reminder back with the note. Lost when the app closes, like the Undo itself.
     */
    private val parked = mutableMapOf<Long, Reminder>()

    /** Sets (or moves) [note]'s reminder to [at] (milliseconds since 1970). */
    fun set(note: Note, at: Long) {
        val reminder = Reminder(note.id, at, note.createdAt)
        store.put(reminder)
        book(reminder)
    }

    /** Another time for the reminder note [noteId] already has; nothing if it rang meanwhile. */
    fun move(noteId: Long, at: Long) {
        val reminder = store.get(noteId)?.copy(at = at) ?: return
        store.put(reminder)
        book(reminder)
    }

    fun cancel(noteId: Long) {
        store.remove(noteId)
        WorkManager.getInstance(context).cancelUniqueWork(workName(noteId))
    }

    fun dismissTask(noteId: Long) = store.dismissTask(noteId)

    /** A note was deleted: its reminder goes, and a notification already showing for it too. */
    fun noteDeleted(noteId: Long) {
        store.remove(noteId)?.let { synchronized(parked) { parked[noteId] = it } }
        WorkManager.getInstance(context).cancelUniqueWork(workName(noteId))
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_TAG, notificationId(noteId))
    }

    /** "Undo" put the deleted note back: so is its reminder (at once, if its time passed meanwhile). */
    fun noteRestored(noteId: Long) {
        val reminder = synchronized(parked) { parked.remove(noteId) } ?: return
        store.put(reminder)
        book(reminder)
    }

    private fun book(reminder: Reminder) {
        val delay = (reminder.at - System.currentTimeMillis()).coerceAtLeast(0)
        val request = OneTimeWorkRequestBuilder<ReminderWorker>()
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .setInputData(Data.Builder().putLong(KEY_NOTE, reminder.noteId).build())
            .addTag(WORK_TAG)
            .build()
        // REPLACE: setting a new time for the same note drops the old booking.
        WorkManager.getInstance(context).enqueueUniqueWork(workName(reminder.noteId), ExistingWorkPolicy.REPLACE, request)
    }

    /** What the job does when its time comes. */
    internal suspend fun ring(noteId: Long) {
        val reminder = store.get(noteId) ?: return // cancelled meanwhile
        // A job for an older time that started just as the reminder was moved later: the new job rings instead.
        if (reminder.at - System.currentTimeMillis() > STALE_MS) return
        store.remove(noteId)
        // Any note by id (this query isn't limited to conversations, despite where it lives).
        val note = (context.applicationContext as TraceApplication).database.conversationDao().observeNote(noteId).first()
            ?: return // deleted
        if (note.createdAt != reminder.noteCreatedAt) return // a different note under the same id (restored backup)
        // Kept for the timeline (decision 603): when it rang, which note. The time it was due is when it rang.
        store.recordRung(reminder)
        notify(note)
    }

    /**
     * The notification: only the note's title (never its text), and on a lock screen that hides private
     * content, not even that: just "Trace reminder" (decision 312).
     */
    private fun notify(note: Note) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        // Created the first time it's needed, as the evening review does. Shown in Android's settings as
        // "Reminders", where you can change its sound or turn it off.
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "The reminders you set on notes and conversations"
                    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                },
            )
        }
        val open = PendingIntent.getActivity(
            context,
            notificationId(note.id), // one per note, so two reminders don't share one tap target
            openIntent(context, note.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val appName = context.getString(R.string.app_name)
        val hidden = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_check_circle)
            .setContentTitle("$appName reminder")
            .setContentText("Unlock to see it")
            .build()
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_check_circle)
            .setContentTitle(notificationTitle(note, ZonedDateTime.now()))
            .setContentText("Reminder · tap to open")
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(hidden)
            .build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_TAG, notificationId(note.id), notification)
    }

    companion object {
        private const val KEY_STATE = "state"
        private const val KEY_NOTE = "noteId"
        private const val WORK_TAG = "reminder"
        private const val CHANNEL = "reminders"
        private const val NOTIFICATION_TAG = "reminder"
        private const val EXTRA_OPEN_NOTE = "app.trace.android.reminders.OPEN_NOTE"
        private const val STALE_MS = 2 * 60_000L

        private fun workName(noteId: Long) = "reminder-$noteId"

        // A tag keeps these apart from Trace's other notifications, which use small fixed numbers.
        private fun notificationId(noteId: Long) = noteId.toInt()

        /** The title, as on the note's screen; a conversation's also says which day ("Conversation · 5 Dec"). */
        internal fun notificationTitle(note: Note, now: ZonedDateTime): String {
            val title = DetailText.title(note)
            return if (note.type == NoteType.CONVERSATION) "$title · ${formatShortDate(note.createdAt, now)}" else title
        }

        /**
         * From outside Trace (a notification, a widget): opens home, which then opens the note (ui/OpenNoteRequests.kt)
         * once Trace is unlocked. Inside Trace use ui/openNote, which keeps the screen you're on (decision 854).
         * Clear top + single top: an open Trace returns to its notes screen and gets this intent there (the note
         * you were in is saved first); a closed Trace starts fresh.
         */
        internal fun openIntent(context: Context, noteId: Long) =
            Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_OPEN_NOTE, noteId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        /**
         * Called by MainActivity with each intent it gets: a tapped reminder becomes a request to open its note.
         * The extra is removed, so the same intent never opens the note twice.
         */
        fun handleOpenIntent(intent: Intent?) {
            val noteId = intent?.getLongExtra(EXTRA_OPEN_NOTE, -1) ?: -1
            if (noteId < 0) return
            intent?.removeExtra(EXTRA_OPEN_NOTE)
            OpenNoteRequest.pending.value = noteId
        }
    }
}

/** The job for one reminder. WorkManager creates it by name, so it needs this exact constructor. */
class ReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val noteId = inputData.getLong("noteId", -1)
        try {
            if (noteId >= 0) (applicationContext as TraceApplication).reminders.ring(noteId)
        } catch (e: Exception) {
            // A reminder that didn't ring: written to the error log (decision 457), then failed as before.
            ErrorLog.caught(ErrorLog.Feature.REMINDER, e)
            throw e
        }
        return Result.success()
    }
}
