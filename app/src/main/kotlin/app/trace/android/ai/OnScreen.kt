package app.trace.android.ai

import android.app.Activity
import android.app.Application
import android.os.Bundle
import app.trace.android.lock.LockExempt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Whether one of Trace's screens is visible, for Gemma's minute after Ask (decision 891). Counted the way the app lock
 * does it: turning the phone isn't leaving, and the small pop-ups over other apps don't count as Trace.
 */
class OnScreen : Application.ActivityLifecycleCallbacks {
    private var started = 0
    private val _visible = MutableStateFlow(false)
    val visible: StateFlow<Boolean> = _visible.asStateFlow()

    override fun onActivityStarted(activity: Activity) {
        if (activity is LockExempt) return
        started++
        _visible.value = true
    }

    override fun onActivityStopped(activity: Activity) {
        if (activity is LockExempt) return
        started--
        if (started <= 0 && !activity.isChangingConfigurations) _visible.value = false
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
