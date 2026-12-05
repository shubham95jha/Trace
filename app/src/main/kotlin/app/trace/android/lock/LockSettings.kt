package app.trace.android.lock

import android.content.Context

/**
 * The three App lock settings, kept in a small private file
 * (shared_prefs/lock.xml, app-private like the database).
 *
 * SharedPreferences rather than DataStore (DECISIONS.md #73): it's built into
 * Android (no library), and the very first screen must know "locked or not?"
 * before it draws anything. SharedPreferences answers that straight away from
 * memory; DataStore only answers asynchronously, so the first frame would need
 * a "loading" state or a blocking wait.
 */
class LockSettings(context: Context) {
    private val prefs = context.getSharedPreferences("lock", Context.MODE_PRIVATE)

    /** "Lock Trace": on unless you turn it off. */
    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, true)
        // apply() writes to disk in the background; the new value is readable at once.
        set(value) = prefs.edit().putBoolean(KEY_ENABLED, value).apply()

    /** How long Trace may be out of view before it locks again. */
    var timeout: LockTimeout
        get() = LockTimeout.fromMillis(prefs.getLong(KEY_TIMEOUT, LockTimeout.DEFAULT.millis))
        set(value) = prefs.edit().putLong(KEY_TIMEOUT, value.millis).apply()

    /** "Block screenshots": FLAG_SECURE on Trace's screens. On unless you turn it off. */
    var blockScreenshots: Boolean
        get() = prefs.getBoolean(KEY_BLOCK_SCREENSHOTS, true)
        set(value) = prefs.edit().putBoolean(KEY_BLOCK_SCREENSHOTS, value).apply()

    private companion object {
        const val KEY_ENABLED = "enabled"
        const val KEY_TIMEOUT = "timeout_ms"
        const val KEY_BLOCK_SCREENSHOTS = "block_screenshots"
    }
}
