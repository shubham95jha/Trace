package app.trace.android.watcher

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationCompat
import app.trace.android.errors.ErrorLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Android hands this service every notification posted on the phone, once you
 * give Trace "Notification access" (DECISIONS.md #8, #120). Android itself starts
 * and keeps it running; Trace can't start it. It reads only:
 *  - notifications from apps on the allow list (WhatsApp and Messages by default),
 *  - and of those, the message text, the sender and the chat's name.
 * Anything that isn't a request is dropped in memory and never written down.
 *
 * Runs while Trace is locked and closed (like backups, #72): it never shows a screen.
 */
class RequestListenerService : NotificationListenerService() {

    // Database writes happen off the main thread; cancelled when Android disconnects us.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val watcher by lazy { Watcher.get(this) }

    override fun onListenerConnected() {
        // Access is still granted but the watcher is off in Trace: ask Android to let us go.
        if (!watcher.settings.enabled) {
            letGo()
            return
        }
        watcher.ensureScheduled()
    }

    /**
     * Asks Android to disconnect this listener. If Android has already let go (a
     * second notification was queued before the first request landed), it answers
     * with a SecurityException; that only means "done already", never a reason to crash.
     */
    private fun letGo() {
        try {
            requestUnbind()
        } catch (_: SecurityException) {
            // already disconnected
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val settings = watcher.settings
        if (!settings.enabled) {
            // Turned off in Trace while Android still had us connected: let go now, so
            // Android stops handing Trace notifications at all. Turning on asks again
            // (Watcher.turnOn → requestRebind). DECISIONS.md #120, #201.
            letGo()
            return
        }
        // Quick checks first, before touching the notification's contents.
        if (sbn.packageName == packageName) return // Trace's own notifications
        val n = sbn.notification
        if (sbn.isOngoing) return // music players, navigation, Trace's recorder
        // A "group summary" ("5 new messages") repeats the messages it sums up.
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val isMessaging = n.category == Notification.CATEGORY_MESSAGE ||
            NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n) != null
        if (isMessaging) settings.noteSeenApp(sbn.packageName) // so the allow list can offer it
        if (sbn.packageName !in settings.allowedApps) return

        val messages = try {
            extractMessages(sbn)
        } catch (e: RuntimeException) {
            // Some app's odd notification must never crash the listener.
            Log.w(Watcher.TAG, "Couldn't read a notification from ${sbn.packageName}", e)
            ErrorLog.caught(ErrorLog.Feature.WATCHER, e)
            return
        }
        if (messages.isEmpty()) return
        scope.launch {
            for (m in messages) watcher.record(m)
        }
    }

    override fun onListenerDisconnected() {
        // Android may reconnect later (after an app update, say); nothing to keep.
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /**
     * The messages in one notification. WhatsApp and Messages use "MessagingStyle":
     * a list of messages, each with its sender and time, and for groups the group's
     * name. Every re-post carries the recent history again; WatchRules.dedupeKey
     * makes those one item each. Other apps: the title is the sender, the text the message.
     */
    private fun extractMessages(sbn: StatusBarNotification): List<IncomingMessage> {
        val n = sbn.notification
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)
        if (style != null) {
            val isGroup = style.isGroupConversation
            val title = style.conversationTitle?.toString()
            val me = style.user.name?.toString()
            return style.messages.mapNotNull { m ->
                // No person = your own reply (sent from the notification); never a request to you.
                val sender = m.person?.name?.toString() ?: return@mapNotNull null
                if (m.person?.key != null && m.person?.key == style.user.key) return@mapNotNull null
                if (me != null && sender == me) return@mapNotNull null
                val text = m.text?.toString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                IncomingMessage(
                    packageName = sbn.packageName,
                    conversation = if (isGroup) title ?: sender else sender,
                    sender = sender,
                    text = text,
                    isGroup = isGroup,
                    sentAt = m.timestamp.takeIf { it > 0 },
                )
            }
        }
        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.takeIf { it.isNotBlank() } ?: return emptyList()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))
            ?.toString()?.takeIf { it.isNotBlank() } ?: return emptyList()
        return listOf(IncomingMessage(sbn.packageName, title, title, text, isGroup = false, sentAt = null))
    }
}
