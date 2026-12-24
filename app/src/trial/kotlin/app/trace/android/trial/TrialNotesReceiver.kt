package app.trace.android.trial

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.trace.android.TraceApplication
import kotlinx.coroutines.launch

/**
 * Fills "Trace test" with made-up notes and turns its app lock and screenshot block off, so it can be driven and looked
 * at from the PC (decision 826). Only in that app: this folder (src/trial) isn't part of any other build.
 *
 * The answer goes back in the broadcast's result: "ok <the long conversation's note id>", or what went wrong.
 */
class TrialNotesReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as TraceApplication
        app.appLock.setEnabled(false) // on the main thread, like the settings screen
        app.appLock.setBlockScreenshots(false)
        val pending = goAsync()
        app.appScope.launch {
            val result = runCatching { TrialNotes(app).fill() }
            pending.resultCode = if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED
            pending.resultData = result.fold({ "ok $it" }, { "failed: $it" })
            pending.finish()
        }
    }
}
