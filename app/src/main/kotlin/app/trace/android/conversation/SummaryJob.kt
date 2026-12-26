package app.trace.android.conversation

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.trace.android.TraceApplication
import java.util.concurrent.TimeUnit

/**
 * Writes the summaries the conversation service couldn't (too little free memory, or Android closed Trace), without Trace
 * being opened (decision 964). Android doesn't let an app in the background start that service, but it runs a booked job
 * like this one, for at most 10 minutes. What isn't finished by then is written at the next try.
 *
 * The waiting time doubles from 15 minutes to 5 hours; after [MAX_TRIES] (about a day and a half) it waits for you to
 * open Trace, so a phone that is always full isn't woken for ever.
 */
object SummaryJob {
    internal const val MAX_TRIES = 10
    private const val WORK = "conversation-summaries"
    private const val FIRST_WAIT_MINUTES = 15L

    /** REPLACE: new work begins with the short waiting time again. */
    fun book(context: Context) {
        val request = OneTimeWorkRequestBuilder<SummaryWorker>()
            .setInitialDelay(FIRST_WAIT_MINUTES, TimeUnit.MINUTES)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, FIRST_WAIT_MINUTES, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, request)
    }
}

/** WorkManager creates it by name, so it needs this exact constructor. */
class SummaryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val done = (applicationContext as TraceApplication).conversations.summarizeInBackground()
        Log.i("Trace", "Background summaries, try ${runAttemptCount + 1}: ${if (done) "nothing left" else "some are left"}")
        return when {
            done -> Result.success()
            runAttemptCount + 1 >= SummaryJob.MAX_TRIES -> Result.failure()
            else -> Result.retry()
        }
    }
}
