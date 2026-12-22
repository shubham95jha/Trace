package app.trace.android.watcher

import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * One message pulled out of a notification, before anything is stored.
 * Built by RequestListenerService from Android's Notification object; plain
 * data here so the rules below can be tested on the PC.
 *
 * @param conversation the chat's name: the group's name in a group, else the person's name.
 * @param sender who wrote it (the person's name as the app shows it).
 * @param sentAt the message's own time from the app, when it gives one
 *   (WhatsApp and Messages do); null for plain notifications.
 */
data class IncomingMessage(
    val packageName: String,
    val conversation: String,
    val sender: String,
    val text: String,
    val isGroup: Boolean,
    val sentAt: Long?,
)

/** What the watcher should do with one message. */
sealed interface Verdict {
    /** Store it for the evening review. */
    data class Keep(val kind: RequestDetector.Kind, val dedupeKey: String) : Verdict

    /**
     * Not a request by the rules, but kept briefly for the AI filter to sort (decision 681): only when the
     * filter is on, and never adverts, OTPs or one-letter replies.
     */
    data class KeepForFilter(val dedupeKey: String) : Verdict

    /** Ignore it; [reason] is for logs and tests only. */
    data class Skip(val reason: String) : Verdict
}

/** The settings the rules need, copied out of WatcherSettings (so tests don't need Android). */
data class WatchConfig(
    val enabled: Boolean,
    val enabledAt: Long,
    val allowedApps: Set<String>,
    val includeGroups: Boolean,
    /** The AI filter is on and Gemma is imported: keep every message for it to sort (decision 681). */
    val keepAllForFilter: Boolean = false,
)

/**
 * The watcher's rules, apart from Android (DECISIONS.md #122, #123).
 */
object WatchRules {

    /** Messaging apps allowed until you change the list: WhatsApp (both), Google Messages, Samsung Messages. */
    val DEFAULT_APPS = linkedMapOf(
        "com.whatsapp" to "WhatsApp",
        "com.whatsapp.w4b" to "WhatsApp Business",
        "com.google.android.apps.messaging" to "Messages",
        "com.samsung.android.messaging" to "Samsung Messages",
    )

    /** A message whose own time is older than this is a re-post of old history, not news. */
    const val MAX_MESSAGE_AGE_MS = 24L * 60 * 60 * 1000

    /** Only this much of a message is kept (a request is one or two sentences). */
    const val MAX_TEXT = 500

    /** Done / dismissed items: their text is wiped at once; the row (for de-duplication only) after this. */
    const val RESOLVED_KEEP_MS = 2L * 24 * 60 * 60 * 1000

    /**
     * Messages kept only for the AI filter, and ones sorted as "just conversation", are deleted after this
     * (decision 681): long enough to restore one the next evening, short enough that other people's chatter
     * doesn't pile up.
     */
    const val CHATTER_KEEP_MS = 2L * 24 * 60 * 60 * 1000

    /** Corrections kept as test examples (decision 686): the newest this many. */
    const val MAX_EXAMPLES = 300

    /** Choices for "Keep unreviewed requests for"; 7 days by default. */
    val KEEP_DAYS_CHOICES = listOf(3, 7, 14)
    const val DEFAULT_KEEP_DAYS = 7

    fun decide(msg: IncomingMessage, config: WatchConfig, ownPackage: String, now: Long): Verdict {
        if (!config.enabled) return Verdict.Skip("off")
        // Trace's own notifications ("3 requests to review", recording) are never read,
        // even if someone puts Trace on the allow list.
        if (msg.packageName == ownPackage || msg.packageName.startsWith("app.trace.android")) return Verdict.Skip("own")
        if (msg.packageName !in config.allowedApps) return Verdict.Skip("app not allowed")
        if (msg.isGroup && !config.includeGroups) return Verdict.Skip("group")
        val sentAt = msg.sentAt
        if (sentAt != null) {
            // Messages from before you turned the watcher on, or old history re-posted.
            if (sentAt < config.enabledAt) return Verdict.Skip("before enabled")
            if (now - sentAt > MAX_MESSAGE_AGE_MS) return Verdict.Skip("old")
        }
        val match = RequestDetector.score(msg.text) ?: return Verdict.Skip("not a person's message")
        if (match.score >= RequestDetector.THRESHOLD) return Verdict.Keep(match.kind, dedupeKey(msg, now))
        if (config.keepAllForFilter) return Verdict.KeepForFilter(dedupeKey(msg, now))
        return Verdict.Skip("not a request")
    }

    /**
     * The same message must become one item, however many times the app re-posts
     * its notification (WhatsApp re-posts the whole chat with every new message).
     *
     * - With the message's own time (WhatsApp, Messages): app + chat + sender + time.
     *   The text is left out on purpose, so an *edited* message finds its item and
     *   updates it instead of becoming a second one.
     * - Without it: app + chat + sender + text + the day it arrived, so a repost
     *   that day is caught, and the same words on another day are a new request.
     *
     * Stored as a SHA-256 hash: the key itself reveals nothing.
     */
    fun dedupeKey(msg: IncomingMessage, now: Long): String {
        val parts = if (msg.sentAt != null) {
            listOf("t", msg.packageName, msg.conversation, msg.sender, msg.sentAt.toString())
        } else {
            val day = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate().toString()
            listOf("x", msg.packageName, msg.conversation, msg.sender, RequestDetector.normalize(msg.text), day)
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(parts.joinToString("\u0000").toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }

    /** Trimmed and cut to [MAX_TEXT] characters. */
    fun storedText(text: String): String {
        val t = text.trim()
        return if (t.length <= MAX_TEXT) t else t.take(MAX_TEXT - 1) + "…"
    }

    /** Pending items arrived before this time are deleted (unreviewed for too long). */
    fun pendingCutoff(now: Long, keepDays: Int): Long = now - keepDays * 24L * 60 * 60 * 1000

    /** Unsorted chatter and "just conversation" items that arrived before this are deleted. */
    fun chatterCutoff(now: Long): Long = now - CHATTER_KEEP_MS

    /** Resolved items resolved before this time are deleted. */
    fun resolvedCutoff(now: Long): Long = now - RESOLVED_KEEP_MS

    private val NOTE_TIME = DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.ENGLISH)

    /**
     * The text of the note made by "Save as note", e.g.
     * "Request from Rahul (WhatsApp, 6 Dec, 21:14): can you send me the photos?"
     * In a group: "Request from Rahul in Family (WhatsApp, …): …".
     */
    fun noteText(sender: String, conversation: String, appName: String, receivedAt: Long, text: String, zone: ZoneId = ZoneId.systemDefault()): String {
        val where = if (conversation.isNotBlank() && conversation != sender) " in $conversation" else ""
        val time = Instant.ofEpochMilli(receivedAt).atZone(zone).format(NOTE_TIME)
        return "Request from $sender$where ($appName, $time): $text"
    }
}
