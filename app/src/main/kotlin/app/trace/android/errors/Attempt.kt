package app.trace.android.errors

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Runs [block], a change to what's saved, so that a failure (the storage is full, the database is damaged) doesn't
 * close Trace (decision 822). It goes to the error log, and [onFailed] gets the chance to give back what you typed.
 * Returns whether it worked.
 *
 * NonCancellable: closing the screen meanwhile doesn't stop it, so [onFailed] always runs when the save failed.
 */
suspend fun attempt(feature: ErrorLog.Feature, onFailed: () -> Unit = {}, block: suspend () -> Unit): Boolean =
    withContext(NonCancellable) {
        try {
            block()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ErrorLog.caught(feature, e)
            onFailed()
            false
        }
    }
