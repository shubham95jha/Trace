package app.trace.android.backup

import android.content.Context
import android.content.Intent
import app.trace.android.TraceApplication
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.trace.android.R
import app.trace.android.errors.ErrorLog
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException

/**
 * Automatic nightly backups (design: docs/design/backup.md).
 *
 * You pick a folder once with Android's folder picker; Trace may then create
 * and delete files in that folder only (no storage permission). Every night,
 * WorkManager runs [NightlyBackupWorker], which writes
 * "Trace auto-backup 2026-12-05 0215.tracebackup" there and keeps the newest
 * [KEEP] of them. It needs only the public key, so it never asks for the password.
 *
 * When a night's backup fails for good, you get one notification ([BackupAlert],
 * decisions 305-306) and the Automatic backups screen says what's wrong. When it
 * hasn't run at all for 3 days, [warnIfStale] gives the same kind of warning (decision 317).
 *
 * Settings live in a small SharedPreferences file (app-private key/value
 * storage, like a Java Properties file that Android saves for you).
 */
class AutoBackup(private val context: Context) {

    private val prefs = context.getSharedPreferences("auto_backup", Context.MODE_PRIVATE)

    data class Status(
        /** The chosen folder; null = automatic backups are off. */
        val folder: Uri?,
        val folderName: String?,
        val lastSuccessAt: Long?,
        val lastFileName: String?,
        /** Set when the latest attempt failed; cleared by the next success. */
        val lastError: String?,
        /**
         * What's wrong right now, if anything: the folder as checked this moment
         * (gone, no access), else the latest attempt's problem. null = all fine.
         */
        val problem: BackupProblem?,
        /** When a folder was last chosen (the "no backup yet" clock starts there). */
        val onSince: Long? = null,
        /**
         * On, no [problem], but nothing saved for more than 3 days: the nightly job isn't
         * running at all (decision 317).
         */
        val stale: Boolean = false,
    )

    /** Reads the settings and looks at the folder (a quick query: call it off the main thread). */
    fun status(): Status {
        val now = System.currentTimeMillis()
        val folder = prefs.getString(KEY_FOLDER, null)?.let(Uri::parse)
        val look = folder?.let(::lookAtFolder)
        // Remember the folder's name while it exists, so the screen can still name it once it's gone.
        if (look?.name != null && look.name != prefs.getString(KEY_FOLDER_NAME, null)) {
            prefs.edit().putString(KEY_FOLDER_NAME, look.name).apply()
        }
        val folderProblem = look?.let { BackupFailures.fromFolderCheck(it.check) }
        val lastError = prefs.getString(KEY_LAST_ERROR, null)
        val lastProblem = prefs.getString(KEY_LAST_PROBLEM, null)
            ?.let { name -> BackupProblem.entries.firstOrNull { it.name == name } }
            ?.takeIf { lastError != null }
        val lastSuccessAt = lastSuccessAt()
        val onSince = if (folder == null) null else onSince(now)
        val problem = if (folder == null) null else folderProblem ?: lastProblem
        return Status(
            folder = folder,
            folderName = look?.name ?: folder?.let { prefs.getString(KEY_FOLDER_NAME, null) },
            lastSuccessAt = lastSuccessAt,
            lastFileName = prefs.getString(KEY_LAST_FILE, null),
            lastError = if (folderProblem != null) BackupFailures.message(folderProblem) else lastError,
            problem = problem,
            onSince = onSince,
            // A real problem has its own card, which already says when the last backup worked.
            stale = problem == null && BackupStaleness.isStale(folder != null, lastSuccessAt, onSince, now),
        )
    }

    /**
     * "No backup for 3 days" (decision 317): posts the warning when automatic backups are on and
     * nothing has been saved for more than 3 days, at most once a day. Reads only these settings
     * (no folder query), so it's cheap; MainActivity calls it each time Trace comes on screen,
     * and the evening review job calls it too. Still a small file read: call it off the main thread.
     */
    fun warnIfStale() {
        if (prefs.getString(KEY_FOLDER, null) == null) return // off
        val now = System.currentTimeMillis()
        val lastSuccessAt = lastSuccessAt()
        if (!BackupStaleness.isStale(true, lastSuccessAt, onSince(now), now)) return
        val time = LocalDateTime.now()
        val today = time.toLocalDate()
        val notify = BackupStaleness.shouldNotify(
            today = today,
            lastWarnedDay = savedDate(KEY_STALE_WARNED_DAY),
            night = BackupFailures.nightOf(time),
            lastFailureWarnedNight = savedDate(KEY_WARNED_NIGHT),
        )
        if (notify && BackupAlert.postStale(context, lastSuccessAt?.let { localDate(it) }, today)) {
            prefs.edit().putString(KEY_STALE_WARNED_DAY, today.toString()).apply()
        }
    }

    private fun lastSuccessAt(): Long? = prefs.getLong(KEY_LAST_SUCCESS, 0L).takeIf { it > 0 }

    /**
     * When a folder was chosen. Backups turned on before this was recorded have no date: they
     * get today's, so updating Trace doesn't warn at once about a backup that never ran.
     */
    private fun onSince(now: Long): Long {
        val saved = prefs.getLong(KEY_ON_SINCE, 0L)
        if (saved > 0) return saved
        prefs.edit().putLong(KEY_ON_SINCE, now).apply()
        return now
    }

    private fun savedDate(key: String): LocalDate? =
        prefs.getString(key, null)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    /**
     * Turns nightly backups on, into [folder] (a tree Uri from the folder
     * picker). Asks Android to keep our access to it after a restart.
     */
    fun enable(folder: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        context.contentResolver.takePersistableUriPermission(folder, flags)
        val old = prefs.getString(KEY_FOLDER, null)?.let(Uri::parse)
        if (old != null && old != folder) releaseAccess(old)
        prefs.edit()
            .putString(KEY_FOLDER, folder.toString())
            .remove(KEY_FOLDER_NAME)
            .remove(KEY_LAST_ERROR)
            .remove(KEY_LAST_PROBLEM)
            .remove(KEY_WARNED_NIGHT)
            .putLong(KEY_ON_SINCE, System.currentTimeMillis()) // the "no backup yet" clock starts now
            .remove(KEY_STALE_WARNED_DAY)
            .apply()
        BackupAlert.clear(context) // you've dealt with it
        schedule()
    }

    fun disable() {
        WorkManager.getInstance(context).cancelUniqueWork(NIGHTLY_WORK)
        prefs.getString(KEY_FOLDER, null)?.let { releaseAccess(Uri.parse(it)) }
        prefs.edit()
            .remove(KEY_FOLDER)
            .remove(KEY_FOLDER_NAME)
            .remove(KEY_LAST_ERROR)
            .remove(KEY_LAST_PROBLEM)
            .remove(KEY_WARNED_NIGHT)
            .remove(KEY_ON_SINCE)
            .remove(KEY_STALE_WARNED_DAY)
            .apply()
        BackupAlert.clear(context)
    }

    /** Runs one automatic backup soon (for "Back up to folder now" and phone testing). */
    fun runNow() {
        val request = OneTimeWorkRequestBuilder<NightlyBackupWorker>()
            .setInputData(Data.Builder().putBoolean(NightlyBackupWorker.KEY_MANUAL, true).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(NOW_WORK, ExistingWorkPolicy.REPLACE, request)
    }

    /**
     * Once a day, first run at the next 02:00, only when the battery isn't low.
     * Android decides the exact minute (it batches background work to save
     * battery), so "02:00" really means "some time in the night".
     */
    private fun schedule() {
        val now = LocalDateTime.now()
        var next = LocalDate.now().atTime(LocalTime.of(2, 0))
        if (!next.isAfter(now)) next = next.plusDays(1)
        val request = PeriodicWorkRequestBuilder<NightlyBackupWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(Duration.between(now, next).toMinutes(), TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
            .build()
        // CANCEL_AND_REENQUEUE: choosing a folder again restarts the schedule from tonight.
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(NIGHTLY_WORK, ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE, request)
    }

    /**
     * What the worker does: look at the folder, write one backup into it, then
     * remove the oldest extras. Never throws (except when WorkManager cancels it):
     * every failure comes back as [Attempt.Failed] and is written down for the
     * Automatic backups screen.
     */
    internal suspend fun runOnce(): Attempt {
        val folder = prefs.getString(KEY_FOLDER, null)?.let(Uri::parse)
            ?: return Attempt.Off // turned off meanwhile
        val backups = Backups.get(context)
        if (backups.currentKey() == null) return failed(BackupProblem.NO_PASSWORD, null)

        // Before writing: is the folder still there, and may we still write in it?
        // A deleted folder (what silently stopped Trace dev's backups after 7 Dec) is
        // found here and reported as "needs you", instead of three pointless retries.
        BackupFailures.fromFolderCheck(lookAtFolder(folder).check)?.let { return failed(it, null) }

        val prefix = context.getString(R.string.app_name) + " auto-backup "
        val name = prefix + LocalDateTime.now().format(FILE_TIME) + "." + BackupFile.FILE_EXTENSION
        var file: Uri? = null
        try {
            val parent = DocumentsContract.buildDocumentUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
            file = DocumentsContract.createDocument(context.contentResolver, parent, BackupFile.MIME_TYPE, name)
                ?: throw IOException("Couldn't create $name")
            backups.backUpTo(file)
        } catch (e: CancellationException) {
            deletePartial(file)
            throw e // WorkManager stopped the job: let it; it runs the job again later
        } catch (e: Exception) {
            Log.w(TAG, "Automatic backup failed", e)
            ErrorLog.caught(ErrorLog.Feature.AUTO_BACKUP, e)
            deletePartial(file)
            return failed(BackupFailures.classify(e), e.message)
        }
        // The backup is written and checked; a failed clean-up of old ones is harmless.
        // After the notes database was damaged, the old backups are the good ones: all stay (decision 825).
        val keepAll = (context.applicationContext as? TraceApplication)?.damagedDatabase?.keepEverything == true
        try {
            if (!keepAll) prune(folder, prefix)
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't remove old automatic backups", e)
        }
        prefs.edit()
            .putLong(KEY_LAST_SUCCESS, System.currentTimeMillis())
            .putString(KEY_LAST_FILE, name)
            .remove(KEY_LAST_ERROR)
            .remove(KEY_LAST_PROBLEM)
            .remove(KEY_WARNED_NIGHT)
            .remove(KEY_STALE_WARNED_DAY)
            .apply()
        BackupAlert.clear(context) // a backup worked: the warning is out of date
        return Attempt.Done
    }

    /**
     * After a failed attempt: retry soon, or stop for tonight and warn you (once a
     * night). Returns true = retry. [manual] = "Back up to folder now".
     */
    internal fun afterFailure(problem: BackupProblem, attempt: Int, manual: Boolean): Boolean {
        val night = BackupFailures.nightOf(LocalDateTime.now())
        val lastWarned = savedDate(KEY_WARNED_NIGHT)
        val next = BackupFailures.afterFailure(problem, attempt, night, lastWarned)
        if (next.notify && BackupAlert.post(context, problem, manual)) {
            prefs.edit().putString(KEY_WARNED_NIGHT, night.toString()).apply()
        }
        return next.retry
    }

    /** A half-written backup would look like a damaged one later: remove it. */
    private fun deletePartial(file: Uri?) {
        if (file == null) return
        try {
            DocumentsContract.deleteDocument(context.contentResolver, file)
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't delete the unfinished backup", e)
        }
    }

    private class FolderLook(val check: FolderCheck, val name: String?)

    /**
     * Asks the folder's owner (Android's file provider) about the folder itself.
     * No answer = it's gone; "permission denied" = Trace's access was taken back.
     */
    private fun lookAtFolder(folder: Uri): FolderLook = try {
        val doc = DocumentsContract.buildDocumentUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
        val projection = arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE)
        context.contentResolver.query(doc, projection, null, null, null)?.use { c ->
            when {
                !c.moveToFirst() -> FolderLook(FolderCheck.MISSING, null)
                // Something else now has that name, but it isn't a folder.
                c.getString(1) != DocumentsContract.Document.MIME_TYPE_DIR -> FolderLook(FolderCheck.MISSING, null)
                else -> FolderLook(FolderCheck.OK, c.getString(0))
            }
        } ?: FolderLook(FolderCheck.MISSING, null) // the provider found nothing (it logs "Missing file")
    } catch (e: SecurityException) {
        FolderLook(FolderCheck.NO_PERMISSION, null)
    } catch (e: IllegalArgumentException) {
        FolderLook(FolderCheck.MISSING, null) // e.g. its storage (an SD card) was removed
    } catch (e: IllegalStateException) {
        FolderLook(FolderCheck.MISSING, null)
    }

    /** Keeps the newest [KEEP] automatic backups made by this app; older ones are deleted. */
    private fun prune(folder: Uri, prefix: String) {
        val resolver = context.contentResolver
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
        val projection = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        val ours = mutableListOf<Pair<String, String>>() // (document id, name)
        resolver.query(children, projection, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1) ?: continue
                // Only files this exact app named: "Trace dev auto-backup" never
                // matches "Trace auto-backup", and manual backups are never touched.
                if (name.startsWith(prefix) && name.endsWith("." + BackupFile.FILE_EXTENSION)) ours += c.getString(0) to name
            }
        }
        // The date-time in the name sorts like text, newest last.
        ours.sortedByDescending { it.second }.drop(KEEP).forEach { (id, name) ->
            try {
                DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(folder, id))
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't delete old backup $name", e) // harmless: next night tries again
            }
        }
    }

    private fun failed(problem: BackupProblem, detail: String?): Attempt {
        prefs.edit()
            .putString(KEY_LAST_ERROR, BackupFailures.message(problem, detail))
            .putString(KEY_LAST_PROBLEM, problem.name)
            .apply()
        return Attempt.Failed(problem)
    }

    private fun releaseAccess(folder: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        try {
            context.contentResolver.releasePersistableUriPermission(folder, flags)
        } catch (e: SecurityException) {
            // We no longer held it: nothing to release.
        }
    }

    internal sealed interface Attempt {
        data object Done : Attempt

        /** Automatic backups were turned off before the job ran. */
        data object Off : Attempt

        data class Failed(val problem: BackupProblem) : Attempt
    }

    companion object {
        /** How many automatic backups to keep: a week of nights. */
        const val KEEP = 7

        private const val TAG = "Trace"
        private const val NIGHTLY_WORK = "nightly-backup"
        private const val NOW_WORK = "backup-now"
        private const val KEY_FOLDER = "folder"
        private const val KEY_FOLDER_NAME = "folderName"
        private const val KEY_LAST_SUCCESS = "lastSuccessAt"
        private const val KEY_LAST_FILE = "lastFile"
        private const val KEY_LAST_ERROR = "lastError"
        private const val KEY_LAST_PROBLEM = "lastProblem"
        private const val KEY_WARNED_NIGHT = "warnedNight"
        private const val KEY_ON_SINCE = "onSince"
        private const val KEY_STALE_WARNED_DAY = "staleWarnedDay"
        private val FILE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HHmm")

        /** A saved time (milliseconds) as a date on this phone's calendar. */
        fun localDate(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate()
    }
}

/**
 * The background job WorkManager runs each night. WorkManager creates it by
 * class name (that's why it must have exactly this constructor) and keeps
 * the schedule across restarts and app updates.
 *
 * CoroutineWorker = a worker whose doWork() is a suspend function, run on a
 * background thread.
 */
class NightlyBackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val auto = AutoBackup(applicationContext)
        val attempt = try {
            auto.runOnce()
        } catch (e: Exception) {
            // runOnce catches the backup's own failures; anything else is written to the error log
            // (decision 457), then fails the job as before.
            ErrorLog.caught(ErrorLog.Feature.AUTO_BACKUP, e)
            throw e
        }
        return when (attempt) {
            AutoBackup.Attempt.Done, AutoBackup.Attempt.Off -> Result.success()
            // Retry with WorkManager's growing delays (30 s, then 1 min) when that could
            // help, up to BackupFailures.MAX_ATTEMPTS tries; otherwise stop for tonight and
            // warn (decision 305). The next night starts fresh either way.
            is AutoBackup.Attempt.Failed ->
                if (auto.afterFailure(attempt.problem, runAttemptCount, inputData.getBoolean(KEY_MANUAL, false))) {
                    Result.retry()
                } else {
                    Result.failure()
                }
        }
    }

    companion object {
        /** Set on "Back up to folder now" runs: the warning then doesn't say "last night". */
        const val KEY_MANUAL = "manual"
    }
}
