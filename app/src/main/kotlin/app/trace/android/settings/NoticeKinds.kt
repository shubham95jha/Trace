package app.trace.android.settings

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context

/**
 * The kinds of notifications Trace shows (decision 901), one Android "channel" each. The features make their channel
 * when they first need it; [create] makes the same one earlier, because Android has no page for a channel that doesn't
 * exist yet. Whoever comes first decides how loud it is, so both must say the same: NoticeKindsTest compares them with
 * the features' code.
 */
enum class NoticeKind(
    /** What Settings and Android both call it. */
    val title: String,
    /** The line under it in Settings. */
    val about: String,
    internal val channel: String,
    internal val description: String,
    internal val importance: Int,
    /** Its text is hidden on a lock screen that hides private content. */
    internal val private: Boolean,
) {
    REMINDERS(
        "Reminders", "The ones you set on notes and conversations",
        "reminders", "The reminders you set on notes and conversations", NotificationManager.IMPORTANCE_HIGH, private = true,
    ),
    TASKS(
        "Task reminders", "The ones you set on tasks",
        "task-reminders", "The reminders you set on tasks", NotificationManager.IMPORTANCE_HIGH, private = true,
    ),
    MORNING(
        "Morning", "What today holds, once a morning",
        "morning", "Once a morning, if you turn it on: what today holds", NotificationManager.IMPORTANCE_DEFAULT, private = true,
    ),
    REQUESTS(
        "Requests from messages", "Once an evening, if something is waiting",
        "evening_review", "Once a day: requests caught from your messages, to look through", NotificationManager.IMPORTANCE_DEFAULT, private = false,
    ),
    TRANSCRIPTS(
        "Transcripts", "When a conversation's transcript is ready, or failed",
        "transcripts", "When a conversation's transcript is ready, or didn't work", NotificationManager.IMPORTANCE_DEFAULT, private = true,
    ),
    CONVERSATIONS(
        "Conversations", "Silent, while recording and transcribing. Has the Stop button",
        "conversations", "Recording and transcribing conversations", NotificationManager.IMPORTANCE_LOW, private = false,
    ),
    BACKUP(
        "Backup problems", "When an automatic backup couldn't be saved",
        "backup_problems", "When an automatic backup couldn't be saved, or hasn't run for days", NotificationManager.IMPORTANCE_DEFAULT, private = false,
    ),
    ;

    /** Makes the channel, or gives an existing one today's name. Never changes what you chose in Android's settings. */
    fun create(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channel, title, importance).also {
                it.description = description
                if (private) it.lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            },
        )
    }
}

/** Where a tap on a kind leads: the place that can change what its row says. */
enum class NoticeLead { TRACE, ANDROID_KIND, ANDROID_ALL }

data class NoticeState(val label: String, val lead: NoticeLead)

/**
 * What a kind's row says and where it leads. [allowed]: Trace may show notifications at all. [blocked]: this kind is
 * off in Android's settings. [switchedOn]: Trace's own switch for it; null = it has none.
 */
internal fun noticeState(allowed: Boolean, blocked: Boolean, switchedOn: Boolean?): NoticeState = when {
    switchedOn == false -> NoticeState("Off", NoticeLead.TRACE)
    !allowed -> NoticeState("Off in Android's settings", NoticeLead.ANDROID_ALL)
    blocked -> NoticeState("Off in Android's settings", NoticeLead.ANDROID_KIND)
    else -> NoticeState("On", if (switchedOn == null) NoticeLead.ANDROID_KIND else NoticeLead.TRACE)
}
