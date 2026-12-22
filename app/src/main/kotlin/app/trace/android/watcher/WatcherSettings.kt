package app.trace.android.watcher

import android.content.Context
import java.time.LocalTime

/**
 * The watcher's settings in `shared_prefs/watcher.xml` (app-private, not in
 * Trace backups, like the lock and screenshot settings). Off until you turn it on.
 */
class WatcherSettings(context: Context) {

    private val prefs = context.getSharedPreferences("watcher", Context.MODE_PRIVATE)

    val enabled: Boolean get() = prefs.getBoolean(ENABLED, false)

    /** When you last turned it on: messages sent before that are ignored. */
    val enabledAt: Long get() = prefs.getLong(ENABLED_AT, 0L)

    fun setEnabled(on: Boolean, now: Long = System.currentTimeMillis()) {
        prefs.edit().putBoolean(ENABLED, on).apply { if (on) putLong(ENABLED_AT, now) }.apply()
    }

    /** Apps whose notifications are read. Starts as WatchRules.DEFAULT_APPS. */
    val allowedApps: Set<String>
        get() = prefs.getStringSet(APPS, null)?.toSet() ?: WatchRules.DEFAULT_APPS.keys

    fun setAppAllowed(packageName: String, allowed: Boolean) {
        val apps = allowedApps.toMutableSet()
        if (allowed) apps += packageName else apps -= packageName
        prefs.edit().putStringSet(APPS, apps).apply()
    }

    /**
     * Messaging apps seen posting notifications, so the allow list can offer them.
     * Only package names, never anything from the notification itself.
     */
    val seenApps: Set<String> get() = prefs.getStringSet(SEEN, emptySet())!!.toSet()

    fun noteSeenApp(packageName: String) {
        val seen = seenApps
        if (packageName !in seen) prefs.edit().putStringSet(SEEN, seen + packageName).apply()
    }

    /** On by default since decision 127 (the user wants group chats); items say "Rahul in Family". */
    val includeGroups: Boolean get() = prefs.getBoolean(GROUPS, true)

    fun setIncludeGroups(on: Boolean) = prefs.edit().putBoolean(GROUPS, on).apply()

    /** The evening reminder's time; 21:00 by default. */
    val reviewTime: LocalTime
        get() = LocalTime.of(prefs.getInt(HOUR, 21), prefs.getInt(MINUTE, 0))

    fun setReviewTime(time: LocalTime) = prefs.edit().putInt(HOUR, time.hour).putInt(MINUTE, time.minute).apply()

    val keepDays: Int get() = prefs.getInt(KEEP_DAYS, WatchRules.DEFAULT_KEEP_DAYS)

    fun setKeepDays(days: Int) = prefs.edit().putInt(KEEP_DAYS, days).apply()

    /**
     * The AI filter (decisions 680-689): Gemma sorts the caught messages into "for you" and "just
     * conversation". Off until you turn it on, because it means keeping every message from the allowed
     * apps for up to two days, not only the requests.
     */
    val aiFilter: Boolean get() = prefs.getBoolean(AI_FILTER, false)

    fun setAiFilter(on: Boolean) = prefs.edit().putBoolean(AI_FILTER, on).apply()

    /** Your name as people write it in chats ("Aman, Amu"); optional. Tells "Aman, …" from "Rohit, …" in groups. */
    val ownerName: String get() = prefs.getString(OWNER_NAME, "").orEmpty()

    fun setOwnerName(name: String) = prefs.edit().putString(OWNER_NAME, name.trim().take(60)).apply()

    /** The card on the review list offering the AI filter was closed with "Not now". */
    val aiFilterOfferClosed: Boolean get() = prefs.getBoolean(AI_OFFER_CLOSED, false)

    fun closeAiFilterOffer() = prefs.edit().putBoolean(AI_OFFER_CLOSED, true).apply()

    fun config() = WatchConfig(enabled, enabledAt, allowedApps, includeGroups)

    private companion object {
        const val ENABLED = "enabled"
        const val ENABLED_AT = "enabledAt"
        const val APPS = "allowedApps"
        const val SEEN = "seenApps"
        const val GROUPS = "includeGroups"
        const val HOUR = "reviewHour"
        const val MINUTE = "reviewMinute"
        const val KEEP_DAYS = "keepDays"
        const val AI_FILTER = "aiFilter"
        const val OWNER_NAME = "ownerName"
        const val AI_OFFER_CLOSED = "aiFilterOfferClosed"
    }
}
