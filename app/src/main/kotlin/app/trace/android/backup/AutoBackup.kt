package app.trace.android.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.trace.android.R
import java.io.IOException
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/**
 * Automatic nightly backups (design: docs/design/backup.md).
 *
 * You pick a folder once with Android's folder picker; Trace may then create
 * and delete files in that folder only (no storage permission). Every night,
 * WorkManager runs [NightlyBackupWorker], which writes
 * "Trace auto-backup 2026-12-05 0215.tracebackup" there and keeps the newest
 * [KEEP] of them. It needs only the public key, so it never asks for the password.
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
    )

    fun status(): Status {
        val folder = prefs.getString(KEY_FOLDER, null)?.let(Uri::parse)
        return Status(
            folder = folder,
            folderName = folder?.let(::displayName),
            lastSuccessAt = prefs.getLong(KEY_LAST_SUCCESS, 0L).takeIf { it > 0 },
            lastFileName = prefs.getString(KEY_LAST_FILE, null),
            lastError = prefs.getString(KEY_LAST_ERROR, null),
        )
    }

    /**
     * Turns nightly backups on, into [folder] (a tree Uri from the folder
     * picker). Asks Android to keep our access to it after a restart.
     */
    fun enable(folder: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        context.contentResolver.takePersistableUriPermission(folder, flags)
        val old = prefs.getString(KEY_FOLDER, null)?.let(Uri::parse)
        if (old != null && old != folder) releaseAccess(old)
        prefs.edit().putString(KEY_FOLDER, folder.toString()).remove(KEY_LAST_ERROR).apply()
        schedule()
    }

    fun disable() {
        WorkManager.getInstance(context).cancelUniqueWork(NIGHTLY_WORK)
        prefs.getString(KEY_FOLDER, null)?.let { releaseAccess(Uri.parse(it)) }
        prefs.edit().remove(KEY_FOLDER).remove(KEY_LAST_ERROR).apply()
    }

    /** Runs one automatic backup soon (for "Back up to folder now" and phone testing). */
    fun runNow() {
        val request = OneTimeWorkRequestBuilder<NightlyBackupWorker>().build()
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

    /** What the worker does: one backup into the folder, then remove the oldest extras. */
    internal suspend fun runOnce(): Outcome {
        val folder = prefs.getString(KEY_FOLDER, null)?.let(Uri::parse)
            ?: return Outcome.GIVE_UP // turned off meanwhile
        val backups = Backups.get(context)
        if (backups.currentKey() == null) return fail("No backup password set", Outcome.GIVE_UP)

        val prefix = context.getString(R.string.app_name) + " auto-backup "
        val name = prefix + LocalDateTime.now().format(FILE_TIME) + "." + BackupFile.FILE_EXTENSION
        return try {
            val resolver = context.contentResolver
            val parent = DocumentsContract.buildDocumentUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
            val file = DocumentsContract.createDocument(resolver, parent, BackupFile.MIME_TYPE, name)
                ?: throw IOException("Couldn't create $name")
            backups.backUpTo(file)
            prune(folder, prefix)
            prefs.edit()
                .putLong(KEY_LAST_SUCCESS, System.currentTimeMillis())
                .putString(KEY_LAST_FILE, name)
                .remove(KEY_LAST_ERROR)
                .apply()
            Outcome.DONE
        } catch (e: SecurityException) {
            // Access to the folder is gone (folder deleted, SD card removed,
            // permission revoked). Retrying won't help; tomorrow's run tries again.
            Log.w(TAG, "Automatic backup: no access to the folder", e)
            fail("Trace can no longer write to the backup folder. Choose it again.", Outcome.GIVE_UP)
        } catch (e: IOException) {
            Log.w(TAG, "Automatic backup failed", e)
            fail("The backup couldn't be written (${e.message})", Outcome.RETRY)
        }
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

    private fun fail(message: String, outcome: Outcome): Outcome {
        prefs.edit().putString(KEY_LAST_ERROR, message).apply()
        return outcome
    }

    private fun releaseAccess(folder: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        try {
            context.contentResolver.releasePersistableUriPermission(folder, flags)
        } catch (e: SecurityException) {
            // We no longer held it: nothing to release.
        }
    }

    /** The folder's name as the picker showed it, e.g. "Trace backups". */
    private fun displayName(folder: Uri): String? = runCatching {
        val doc = DocumentsContract.buildDocumentUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
        context.contentResolver.query(doc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()

    internal enum class Outcome { DONE, RETRY, GIVE_UP }

    companion object {
        /** How many automatic backups to keep: a week of nights. */
        const val KEEP = 7

        private const val TAG = "Trace"
        private const val NIGHTLY_WORK = "nightly-backup"
        private const val NOW_WORK = "backup-now"
        private const val KEY_FOLDER = "folder"
        private const val KEY_LAST_SUCCESS = "lastSuccessAt"
        private const val KEY_LAST_FILE = "lastFile"
        private const val KEY_LAST_ERROR = "lastError"
        private val FILE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HHmm")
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
    override suspend fun doWork(): Result =
        when (AutoBackup(applicationContext).runOnce()) {
            AutoBackup.Outcome.DONE -> Result.success()
            // Retry with WorkManager's growing delays, but give up after 3 tries;
            // the next night starts fresh.
            AutoBackup.Outcome.RETRY -> if (runAttemptCount < 3) Result.retry() else Result.failure()
            AutoBackup.Outcome.GIVE_UP -> Result.failure()
        }
}
