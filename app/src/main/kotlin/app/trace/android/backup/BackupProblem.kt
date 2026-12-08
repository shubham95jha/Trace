package app.trace.android.backup

import java.io.FileNotFoundException
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Why an automatic backup didn't happen (decision 305).
 *
 * [needsYou] = trying again in a few minutes can't fix it; only you can (choose
 * the folder again, free some space, set a password). Those stop at once for the
 * night and warn you. The others are retried a couple of times first.
 *
 * Plain Kotlin, no Android classes, so the JVM tests can check every rule
 * (BackupProblemTest).
 */
enum class BackupProblem(val needsYou: Boolean) {
    /** No backup password on this phone, so there's no key to lock a backup with. */
    NO_PASSWORD(true),

    /** The chosen folder no longer exists: deleted, renamed or moved, or its storage is gone. */
    FOLDER_GONE(true),

    /** The folder may still be there, but Android no longer lets Trace write into it. */
    NO_ACCESS(true),

    /** The phone's storage is full. */
    DISK_FULL(true),

    /** Anything else. Might be a one-off, so it's worth another try. */
    WRITE_FAILED(false),
}

/** What looking at the folder found, before writing anything. */
enum class FolderCheck { OK, MISSING, NO_PERMISSION }

/** What to do after a failed attempt. */
data class AfterFailure(val retry: Boolean, val notify: Boolean)

object BackupFailures {

    /** Tries per night, the first one included. */
    const val MAX_ATTEMPTS = 3

    fun fromFolderCheck(check: FolderCheck): BackupProblem? = when (check) {
        FolderCheck.OK -> null
        FolderCheck.MISSING -> BackupProblem.FOLDER_GONE
        FolderCheck.NO_PERMISSION -> BackupProblem.NO_ACCESS
    }

    /** Sorts an error thrown while writing the backup into one of the problems above. */
    fun classify(error: Throwable): BackupProblem = when {
        // Android's "no access" (a folder permission that was taken back).
        error is SecurityException -> BackupProblem.NO_ACCESS
        // Linux error ENOSPC, anywhere in the chain of causes.
        causes(error).any(::isNoSpace) -> BackupProblem.DISK_FULL
        // What Android's file providers throw when the folder (or file) isn't there.
        error is FileNotFoundException -> BackupProblem.FOLDER_GONE
        else -> BackupProblem.WRITE_FAILED
    }

    /**
     * After a failed attempt: retry soon, or stop for tonight; and if stopping,
     * whether to post the warning.
     *
     * [attempt] counts from 0 (WorkManager's runAttemptCount). One warning per night:
     * [lastWarnedNight] is the night a warning was last posted for (null = none
     * since the last success).
     */
    fun afterFailure(
        problem: BackupProblem,
        attempt: Int,
        night: LocalDate,
        lastWarnedNight: LocalDate?,
    ): AfterFailure {
        val retry = !problem.needsYou && attempt + 1 < MAX_ATTEMPTS
        val notify = !retry && night != lastWarnedNight
        return AfterFailure(retry, notify)
    }

    /**
     * The night a run belongs to: 02:00 on 8 Dec is "the night of 7 Dec". Runs
     * from noon to noon count as one night, so the nightly run and a "Back up now"
     * the next morning share one warning.
     */
    fun nightOf(time: LocalDateTime): LocalDate = time.minusHours(12).toLocalDate()

    /** The plain-English sentence for the Automatic backups screen. [detail] = the error's own text, if any. */
    fun message(problem: BackupProblem, detail: String? = null): String = when (problem) {
        BackupProblem.NO_PASSWORD ->
            "There's no backup password on this phone, so Trace can't lock a backup. Set one."
        BackupProblem.FOLDER_GONE ->
            "The backup folder is gone. It was deleted, renamed or moved. Choose a folder and backups start again tonight."
        BackupProblem.NO_ACCESS ->
            "Android no longer lets Trace save into the backup folder. Choose the folder again, or a new one."
        BackupProblem.DISK_FULL ->
            "The phone's storage is full. Free some space, then tap Try again now."
        BackupProblem.WRITE_FAILED ->
            "The backup couldn't be saved" + (detail?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: "") +
                ". Trace tries again tonight, or you can try now."
    }

    /**
     * The notification's two lines. [appName] = "Trace" or "Trace dev". [manual] =
     * "Back up to folder now" rather than the nightly run. No folder name and no
     * note text in it: safe on the lock screen.
     */
    fun notificationText(problem: BackupProblem, appName: String, manual: Boolean): Pair<String, String> {
        val title = if (manual) "$appName couldn't back up" else "$appName couldn't back up last night"
        val text = when (problem) {
            BackupProblem.NO_PASSWORD -> "No backup password is set. Tap to set one."
            BackupProblem.FOLDER_GONE -> "The backup folder is gone. Tap to choose a new one."
            BackupProblem.NO_ACCESS -> "$appName can't use the backup folder any more. Tap to choose it again."
            BackupProblem.DISK_FULL -> "The phone's storage is full. Free some space, then tap to try again."
            BackupProblem.WRITE_FAILED -> "Something went wrong while saving. Tap to see what."
        }
        return title to text
    }

    private fun causes(error: Throwable): Sequence<Throwable> =
        generateSequence(error) { it.cause?.takeIf { cause -> cause !== it } }.take(10)

    private fun isNoSpace(error: Throwable): Boolean {
        val m = error.message ?: return false
        return "ENOSPC" in m || "No space left" in m
    }
}
