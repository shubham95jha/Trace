package app.trace.android.lock

/**
 * The app lock's rules, with no Android code in them, so they can be tested
 * on the PC with a fake clock (LockPolicyTest). Design: DECISIONS.md #67.
 *
 * What it tracks:
 * - [locked]: "you'd have to unlock before seeing notes". True when the
 *   process starts (if the lock is on), true again when you come back after
 *   being away for at least the timeout.
 * - when you left: the moment the last Trace screen went out of view.
 *
 * Whether the lock screen actually shows is [showLock]: locked AND the lock
 * is turned on AND the phone has a screen lock to check against. Without a
 * screen lock there is nothing to unlock with, so Trace stays open rather
 * than locking you out of your own notes.
 *
 * Not thread-safe: AppLock calls it only on the main thread.
 *
 * @param clock milliseconds that only ever go forward. On the phone this is
 *   SystemClock.elapsedRealtime() (time since boot, counting deep sleep), not
 *   the wall clock: changing the phone's date/time can't skip the timeout.
 */
class LockPolicy(
    private val clock: () -> Long,
    enabled: Boolean,
    timeoutMillis: Long,
    canAuthenticate: Boolean,
) {
    // `private set`: anyone may read these, only this class may change them.
    var enabled: Boolean = enabled
        private set
    var timeoutMillis: Long = timeoutMillis
        private set
    var canAuthenticate: Boolean = canAuthenticate
        private set

    /** Locked from the start, unless the lock is off. */
    var locked: Boolean = enabled
        private set

    /** When the last Trace screen left the screen; null = on screen (or nothing to time). */
    private var leftAt: Long? = null

    /** The lock screen opens the fingerprint prompt by itself once per arrival, see [takeAutoPrompt]. */
    private var autoPromptPending: Boolean = enabled

    /** What the screens obey: show the lock screen instead of the notes. */
    val showLock: Boolean get() = locked && enabled && canAuthenticate

    /** The last Trace screen went out of view (Home, another app, screen off). Not called for rotation. */
    fun onLeave() {
        if (!locked) leftAt = clock()
    }

    /** A Trace screen came into view after [onLeave] (or for the first time). */
    fun onReturn() {
        val left = leftAt
        leftAt = null
        if (left != null && enabled) {
            val away = clock() - left
            // `away < 0` can't happen with elapsedRealtime; if it ever did, lock (the safe side).
            if (away < 0 || away >= timeoutMillis) locked = true
        }
        if (locked) autoPromptPending = true
    }

    /**
     * Fingerprint or screen lock accepted. Also forgets any time spent away so
     * far: if the prompt's answer arrives while Trace is briefly out of view,
     * that moment must not count against the timeout (with "Immediately" it
     * would lock again straight away).
     */
    fun onUnlocked() {
        locked = false
        leftAt = null
        autoPromptPending = false
    }

    /**
     * Whether the lock screen should open the prompt by itself right now.
     * True once after each start or return while locked; after that the user
     * taps "Unlock". So cancelling the prompt doesn't bring it straight back.
     */
    fun takeAutoPrompt(): Boolean {
        if (!showLock || !autoPromptPending) return false
        autoPromptPending = false
        return true
    }

    /**
     * Turning the lock on or off happens inside Trace, so you're already in:
     * neither direction locks you out on the spot. The next return decides.
     */
    fun setEnabled(value: Boolean) {
        enabled = value
        if (!value) locked = false
    }

    /** A new timeout applies from the next return (also when changed while away). */
    fun setTimeout(millis: Long) {
        timeoutMillis = millis
    }

    /** Re-checked at every return: a screen lock may have been added or removed meanwhile. */
    fun setCanAuthenticate(value: Boolean) {
        canAuthenticate = value
    }
}

/**
 * The timeout choices offered in App lock settings, shortest first.
 * `enum class` = Java's enum; each entry carries its milliseconds and label.
 */
enum class LockTimeout(val millis: Long, val label: String) {
    IMMEDIATELY(0, "Immediately"),
    SECONDS_30(30_000, "After 30 seconds"),
    MINUTE_1(60_000, "After 1 minute"),
    MINUTES_5(5 * 60_000, "After 5 minutes"),
    MINUTES_15(15 * 60_000, "After 15 minutes"),
    HOUR_1(60 * 60_000, "After 1 hour"),
    ;

    // `companion object` = Java's static members.
    companion object {
        /** See DECISIONS.md #68 for why one minute. */
        val DEFAULT = MINUTE_1

        /** The stored milliseconds back to a choice; anything unknown becomes the default. */
        fun fromMillis(millis: Long): LockTimeout = entries.firstOrNull { it.millis == millis } ?: DEFAULT
    }
}
