package app.trace.android.lock

import app.trace.android.tasks.TasksWidget
import android.app.Activity
import android.app.Application
import android.content.pm.ApplicationInfo
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.hardware.biometrics.BiometricPrompt
import android.os.Bundle
import android.os.CancellationSignal
import android.os.SystemClock
import android.util.Log
import android.view.WindowManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.trace.android.R
import app.trace.android.shortcuts.QuickCaptureWidget
import java.util.Collections
import java.util.WeakHashMap

/**
 * Screens that never show your notes and so are never locked, e.g. the
 * "Save to Trace" popup (DECISIONS.md #69). Every other Trace activity is
 * locked automatically, including ones added later.
 */
interface LockExempt

/**
 * The app lock, one for the whole app (created by TraceApplication).
 * Design: DECISIONS.md #67.
 *
 * How it knows what's on screen: Android calls [Application.ActivityLifecycleCallbacks]
 * for EVERY activity of the app (we register this object once, in
 * TraceApplication.onCreate). So every screen, also future ones, is covered
 * without its own code having to remember anything, except drawing itself
 * through [setLockedContent] (a debug build crashes on purpose if a screen forgets).
 *
 * For each non-exempt activity it:
 * - counts it while it's started (visible). 1 → 0 = you left Trace;
 *   0 → 1 = you came back. Rotation stops and restarts the screen, but isn't leaving.
 * - sets its window flags before it draws: FLAG_SECURE (no screenshots,
 *   screen recording, or casting; #71) and no Recents preview picture.
 *
 * Background work (nightly backup, transcription, recording service) never
 * goes through here: it uses the database directly and runs while locked.
 *
 * Only used on the main thread (Android calls the callbacks there).
 */
class AppLock(private val app: Application) : Application.ActivityLifecycleCallbacks {

    val settings = LockSettings(app)

    private val policy = LockPolicy(
        clock = SystemClock::elapsedRealtime, // `::` = method reference, like Java's SystemClock::elapsedRealtime
        enabled = settings.enabled,
        timeoutMillis = settings.timeout.millis,
        canAuthenticate = canAuthenticate(),
    )

    /**
     * What every screen obeys: true = show the lock screen, compose nothing else.
     * Compose "state": a screen that reads it is redrawn when it changes.
     */
    var showLock: Boolean by mutableStateOf(policy.showLock)
        private set

    /** Whether the phone has a screen lock (PIN, pattern, password) to unlock with. */
    var phoneHasScreenLock: Boolean by mutableStateOf(policy.canAuthenticate)
        private set

    /** A message for the lock screen, e.g. "Too many attempts". null = none. */
    var errorMessage: String? by mutableStateOf(null)
        private set

    private var promptShowing = false
    private var startedCount = 0

    // Activities currently alive, to update their window flags when a setting changes.
    // Weak: holding an activity here must never keep a closed screen in memory.
    private val activities: MutableSet<Activity> = Collections.newSetFromMap(WeakHashMap())
    private val gated: MutableSet<Activity> = Collections.newSetFromMap(WeakHashMap())

    // ---- Settings (called from the App lock screen) ----

    fun setEnabled(value: Boolean) {
        settings.enabled = value
        policy.setEnabled(value)
        publish()
        activities.forEach(::applyWindowFlags) // the Recents picture follows the lock
        QuickCaptureWidget.appLockChanged(value) // note titles on the widget too (decision 413)
        TasksWidget.appLockChanged(value) // and task titles (decision 669)
    }

    fun setTimeout(value: LockTimeout) {
        settings.timeout = value
        policy.setTimeout(value.millis)
    }

    fun setBlockScreenshots(value: Boolean) {
        settings.blockScreenshots = value
        activities.forEach(::applyWindowFlags)
    }

    // ---- Unlocking ----

    /**
     * Called by the lock screen each time it comes to the front: opens the
     * prompt by itself, once per arrival (cancelling it doesn't reopen it).
     */
    fun autoPrompt(activity: Activity) {
        if (!promptShowing && policy.takeAutoPrompt()) authenticate(activity)
    }

    /**
     * Shows Android's own unlock sheet: fingerprint (or face, if it counts as
     * "strong" on this phone), with "Use PIN" to fall back on the screen lock.
     * Trace never sees your fingerprint or PIN; Android only tells it "yes".
     *
     * Android's built-in BiometricPrompt, not the androidx.biometric library
     * (DECISIONS.md #67): with minSdk 33 the library would only add a layer.
     */
    fun authenticate(activity: Activity) {
        if (promptShowing) return
        refreshCanAuthenticate()
        if (!policy.showLock) return // e.g. the screen lock was removed: nothing to check against
        promptShowing = true
        errorMessage = null
        val prompt = BiometricPrompt.Builder(activity)
            .setTitle("Unlock ${activity.getString(R.string.app_name)}")
            .setSubtitle("Use your fingerprint or screen lock")
            // Strong biometrics OR the phone's PIN/pattern/password. With
            // DEVICE_CREDENTIAL allowed, Android draws its own "Use PIN" button,
            // so no Cancel button may be set.
            .setAllowedAuthenticators(AUTHENTICATORS)
            .build()
        prompt.authenticate(CancellationSignal(), activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            // `object : X() { ... }` = Java's anonymous class.
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                promptShowing = false
                policy.onUnlocked()
                publish()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                promptShowing = false
                // Cancelled by you, or by Android because you left: no message needed.
                val quiet = errorCode == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED ||
                    errorCode == BiometricPrompt.BIOMETRIC_ERROR_CANCELED
                errorMessage = if (quiet) null else errString.toString()
                // If the screen lock vanished meanwhile, this lets you in (see LockPolicy).
                refreshCanAuthenticate()
                publish()
            }

            // onAuthenticationFailed (a finger not recognised) needs nothing: the sheet stays open and says so.
        })
    }

    // ---- Called by setLockedContent ----

    internal fun markGated(activity: Activity) {
        gated += activity
    }

    // ---- Activity callbacks ----

    /** Before the activity's own onCreate: window flags must be set before anything is drawn. */
    override fun onActivityPreCreated(activity: Activity, savedInstanceState: Bundle?) {
        if (activity is LockExempt) return
        activities += activity
        applyWindowFlags(activity)
    }

    /** After onCreate: by now a protected screen must have called setLockedContent. */
    override fun onActivityPostCreated(activity: Activity, savedInstanceState: Bundle?) {
        // isFinishing: a screen that closed itself in onCreate never draws (MainActivity's repeat icon start, #232).
        if (activity is LockExempt || activity in gated || activity.isFinishing) return
        if (!activity.javaClass.name.startsWith("app.trace.android")) return // not ours (e.g. a library's)
        val problem = "${activity.javaClass.name} draws without the app lock: " +
            "use setLockedContent { } instead of setContent { }, or mark it LockExempt if it never shows notes."
        // Debug builds stop right here, so a forgotten screen is noticed the first time it opens.
        if ((app.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) error(problem)
        Log.e(TAG, problem) // release: still FLAG_SECURE and no Recents picture, but not gated
    }

    /** Before onStart: decide "locked?" before the screen becomes visible. */
    override fun onActivityPreStarted(activity: Activity) {
        if (activity is LockExempt) return
        startedCount++
        if (startedCount == 1) {
            refreshCanAuthenticate()
            policy.onReturn()
            publish()
            applyWindowFlags(activity) // a screen lock may have been added/removed while away
        }
    }

    override fun onActivityStopped(activity: Activity) {
        if (activity is LockExempt) return
        startedCount--
        // Rotation (isChangingConfigurations): this screen is rebuilt at once; not leaving.
        if (startedCount == 0 && !activity.isChangingConfigurations) policy.onLeave()
    }

    override fun onActivityDestroyed(activity: Activity) {
        activities -= activity
        gated -= activity
    }

    // The rest aren't needed (Kotlin requires every interface method; these do nothing).
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

    // ---- Helpers ----

    private fun applyWindowFlags(activity: Activity) {
        if (settings.blockScreenshots) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        // Recents shows the app icon instead of a picture of the last screen.
        // Tied to the lock, not to the screenshot setting: a locked app whose
        // Recents card shows your notes wouldn't be locked at all.
        activity.setRecentsScreenshotEnabled(!(policy.enabled && policy.canAuthenticate))
    }

    private fun refreshCanAuthenticate() {
        policy.setCanAuthenticate(canAuthenticate())
    }

    /** Copies the policy's answer into Compose state, which redraws the screens. */
    private fun publish() {
        showLock = policy.showLock
        phoneHasScreenLock = policy.canAuthenticate
        if (!showLock) errorMessage = null
    }

    /**
     * True only if Android says the prompt can work right now: a screen lock
     * is set (with or without a fingerprint). Anything else (no screen lock,
     * unusual errors) = don't lock, rather than lock you out with no way in.
     */
    private fun canAuthenticate(): Boolean {
        val manager = app.getSystemService(BiometricManager::class.java) ?: return false
        return manager.canAuthenticate(AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS
    }

    private companion object {
        const val TAG = "AppLock"
        const val AUTHENTICATORS = BIOMETRIC_STRONG or DEVICE_CREDENTIAL // `or` = Java's bitwise |
    }
}
