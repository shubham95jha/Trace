package app.trace.android.conversation

import android.Manifest
import android.app.ActivityManager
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
import app.trace.android.R
import app.trace.android.data.Note
import app.trace.android.reminders.Reminders
import app.trace.android.ui.formatDateTime
import app.trace.android.voice.formatDuration

/** How a conversation's transcription ended. */
enum class TranscriptOutcome {
    READY,

    /** The first run heard no speech. */
    NOTHING_HEARD,
    FAILED,

    /** "Transcribe again" failed or heard nothing; the earlier transcript is still there (decision 801). */
    KEPT_EARLIER,
}

/** A notice's two lines. */
data class NoticeText(val title: String, val text: String)

/**
 * "Transcript ready", or why there is none (decision 863). A transcription can take 20 minutes; before this you had
 * to open Trace to see whether it was done.
 *
 * Notifications show on the lock screen, so nothing from the conversation is in them: no words, no names, not even
 * its title, which can be a line of the talk. Only when it was recorded and how long it is.
 */
class TranscriptNotices(private val context: Context) {

    fun transcript(note: Note, outcome: TranscriptOutcome) =
        show(TAG, note.id.toInt(), text(outcome, formatDateTime(note.createdAt), note.audioDurationMs), Reminders.openIntent(context, note.id))

    /** The models didn't load. Trace says so on its own screens, and tries again each time it's opened. */
    fun modelsFailed() {
        if (!onScreen()) show(null, MODELS_ID, MODELS_FAILED, conversationMode())
    }

    /** A recording broke off. [saved]: it became a conversation; [kept]: its audio is still there for the next start. */
    fun recordingFailed(saved: Note?, kept: Boolean) =
        show(null, RECORDING_ID, recordingText(saved != null, kept), saved?.let { Reminders.openIntent(context, it.id) } ?: conversationMode())

    private fun conversationMode() = Intent(context, ConversationModeActivity::class.java)

    private fun show(tag: String?, id: Int, content: NoticeText, open: Intent) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            // Its own channel: the one of the recording is silent, and in Android's settings you can turn off either.
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Transcripts", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "When a conversation's transcript is ready, or didn't work"
                    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                },
            )
        }
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle(content.title)
            .setContentText(content.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content.text))
            .setContentIntent(PendingIntent.getActivity(context, id, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setSilent(onScreen()) // no sound while you're looking at Trace
            .build()
        NotificationManagerCompat.from(context).notify(tag, id, notification)
    }

    /** Whether a screen of Trace is open in front (its background service alone counts as less). */
    private fun onScreen(): Boolean {
        val state = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(state)
        return state.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    companion object {
        private const val CHANNEL = "transcripts"

        /** With a tag, a note's id can be the number without meeting Trace's other notifications. */
        private const val TAG = "transcript"
        private const val RECORDING_ID = 1003
        private const val MODELS_ID = 1004

        /** The conversation was deleted: so is its notice. */
        fun cancel(context: Context, noteId: Long) = NotificationManagerCompat.from(context).cancel(TAG, noteId.toInt())

        private val MODELS_FAILED = NoticeText("Couldn't load the speech models", "The conversation waits. Trace tries again when you open it.")

        internal fun text(outcome: TranscriptOutcome, recordedAt: String, durationMs: Long?): NoticeText {
            val which = "Recorded $recordedAt" + (durationMs?.let { ", ${formatDuration(it)} long" } ?: "")
            return when (outcome) {
                TranscriptOutcome.READY -> NoticeText("Transcript ready", which)
                TranscriptOutcome.NOTHING_HEARD -> NoticeText("No speech heard in a recording", which)
                TranscriptOutcome.FAILED -> NoticeText("Couldn't transcribe a recording", "$which. To try once more, open it and choose \"Transcribe again\".")
                TranscriptOutcome.KEPT_EARLIER -> NoticeText("\"Transcribe again\" didn't work", "$which. The earlier transcript is still there.")
            }
        }

        internal fun recordingText(saved: Boolean, kept: Boolean): NoticeText = when {
            saved -> NoticeText("A recording stopped by itself", "What was recorded until then is saved.")
            kept -> NoticeText("A recording couldn't be saved yet", "The audio is kept. Trace tries again the next time it starts.")
            else -> NoticeText("A recording didn't work", "Nothing was recorded.")
        }
    }
}
