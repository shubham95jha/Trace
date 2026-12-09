package app.trace.android.screenshots

import android.content.Context
import android.provider.MediaStore
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.trace.android.TraceApplication
import app.trace.android.errors.ErrorLog
import java.time.Duration

/**
 * The background half of auto-import (DECISIONS.md #85): Android runs
 * [ScreenshotWatchWorker] a few seconds after anything is added to the phone's
 * images, even when Trace is closed. It scans for new screenshots and reads them,
 * then sets itself up for the next change.
 *
 * Built on WorkManager (already used for the nightly backup) with a "content
 * URI trigger": Android's JobScheduler watches MediaStore for us, so nothing of
 * Trace runs while waiting. A trigger fires once, which is why each run re-arms it.
 *
 * Best effort: Android may hold the job back to save battery (e.g. if Trace is
 * rarely opened). Opening Trace always catches up (Screenshots.onAppVisible).
 */
object ScreenshotWatch {

    private const val WORK = "screenshot-watch"

    enum class Arm {
        /** From the app: set the watch up unless it's already waiting or running. */
        IF_MISSING,
        /** From the worker itself: the next watch starts after this run ends. */
        AFTER_CURRENT,
    }

    fun arm(context: Context, how: Arm) {
        val request = OneTimeWorkRequestBuilder<ScreenshotWatchWorker>()
            .setConstraints(
                Constraints.Builder()
                    // true = also changes to single images inside the collection.
                    .addContentUriTrigger(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true)
                    // Wait until changes stop for 5 s (a screenshot is added, then finished),
                    // but never more than a minute.
                    .setTriggerContentUpdateDelay(Duration.ofSeconds(5))
                    .setTriggerContentMaxDelay(Duration.ofMinutes(1))
                    .build(),
            )
            .build()
        val policy = when (how) {
            Arm.IF_MISSING -> ExistingWorkPolicy.KEEP
            // Appending to the running work: replacing it would cancel the run that's asking.
            Arm.AFTER_CURRENT -> ExistingWorkPolicy.APPEND_OR_REPLACE
        }
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, policy, request)
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK)
    }
}

/** One background run: scan, read, re-arm. Never fails (a failed run would stop the chain). */
class ScreenshotWatchWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val screenshots = (applicationContext as TraceApplication).screenshots
        if (!screenshots.settings.autoImport) return Result.success() // turned off: the chain ends here
        try {
            screenshots.scan()
        } catch (e: Exception) {
            Log.e("Trace", "Background screenshot scan failed", e)
            ErrorLog.caught(ErrorLog.Feature.SCREENSHOT_SCAN, e)
        }
        ScreenshotWatch.arm(applicationContext, ScreenshotWatch.Arm.AFTER_CURRENT)
        return Result.success()
    }
}
