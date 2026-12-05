package app.trace.android.backup

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import app.trace.android.TraceApplication
import app.trace.android.backup.BackupException.Reason
import app.trace.android.data.TraceDatabase
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Everything the app does with backups, in one place: the backup key, writing
 * a backup, reading one, and restoring from it. The screen (BackupViewModel)
 * and the nightly job (NightlyBackupWorker) both go through this class.
 *
 * Obtained with Backups.get(context); there is one per app process.
 * TraceApplication isn't changed for it (other work is changing that file in
 * parallel); `get` reaches the database through it instead.
 */
class Backups private constructor(
    private val context: Context,
    private val database: TraceDatabase,
) {
    private val keyStore = BackupKeyStore(File(context.filesDir, "backup"))

    // One backup or restore at a time: a nightly backup and a "Back up now"
    // tapped at 3 a.m. must not both write, and a restore must not run while
    // a backup reads the table. A coroutine Mutex waits without blocking a thread.
    private val busy = Mutex()

    /** The tables a backup holds. Each new table that holds your data must be added here (and to restore). */
    private val tables = listOf(NOTES)

    /** This phone's backup key, or null if no backup password has been set yet. */
    suspend fun currentKey(): BackupKeyBlock? = withContext(Dispatchers.IO) { keyStore.load() }

    /**
     * Makes a new backup key locked with [password] and makes it this phone's
     * key. Earlier backups keep their old password. Takes a few seconds.
     */
    suspend fun createKey(password: CharArray): BackupKeyBlock = withContext(Dispatchers.Default) {
        BackupKeyBlock.create(password).also { keyStore.save(it) }
    }

    // -----------------------------------------------------------------------
    // Backing up
    // -----------------------------------------------------------------------

    data class BackupResult(val notes: Int, val bytes: Long)

    /**
     * Writes a complete backup into [uri] (a file the user picked, or one the
     * nightly job created), then reads the whole file back and decrypts it to
     * prove it's readable. Needs a backup key, never the password.
     */
    suspend fun backUpTo(uri: Uri): BackupResult = busy.withLock {
        withContext(Dispatchers.IO) {
            val key = keyStore.load() ?: throw IllegalStateException("No backup password set")
            val contents = snapshot()
            try {
                // "wt" = write + truncate, so an existing file is replaced whole.
                val counting = CountingOutputStream(
                    context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Can't write $uri"),
                )
                val encrypting = BackupFile.encrypt(counting, key)
                val dataKey = encrypting.verificationKey()
                BackupPayload.write(encrypting, contents) // closes the streams: the file is complete

                val readBack = context.contentResolver.openInputStream(uri)?.buffered()?.use { verify(it, dataKey) }
                    ?: throw IOException("Can't read back $uri")
                val expected = contents.manifest.tableRows
                if (readBack.manifest.tableRows != expected) {
                    throw IOException("Backup read back with ${readBack.manifest.tableRows}, expected $expected")
                }
                BackupResult(notes = contents.tables[NOTES].orEmpty().size, bytes = counting.count)
            } catch (e: Exception) {
                // Don't leave a half-written file that looks like a backup.
                try {
                    DocumentsContract.deleteDocument(context.contentResolver, uri)
                } catch (cleanup: Exception) {
                    e.addSuppressed(cleanup) // keep the original error; note this one with it
                }
                throw e
            }
        }
    }

    /** A consistent copy of every backed-up table, plus the manifest. */
    private fun snapshot(): BackupContents {
        val db = database.openHelper.writableDatabase
        val access = TableAccess(db)
        // In one transaction, so a note saved meanwhile can't half-appear.
        return database.runInTransaction<BackupContents> {
            val data = tables.associateWith { access.readAll(it, orderBy = "rowid") }
            BackupContents(
                manifest = BackupManifest(
                    createdAt = System.currentTimeMillis(),
                    appId = context.packageName,
                    appVersion = appVersion(),
                    databaseVersion = db.version,
                    tableRows = data.mapValues { it.value.size },
                ),
                tables = data,
            )
        }
    }

    private fun verify(input: InputStream, dataKey: SecretKeySpec): BackupContents {
        val header = BackupFile.readHeader(input)
        return BackupPayload.read(BackupFile.decryptingStream(input, header, dataKey))
    }

    // -----------------------------------------------------------------------
    // Restoring
    // -----------------------------------------------------------------------

    /** A decrypted, checked backup, held in memory until you confirm the restore. */
    class OpenedBackup internal constructor(val contents: BackupContents, val key: BackupKeyBlock)

    /**
     * Reads, decrypts and checks the backup in [uri].
     * @throws BackupException with the reason it can't be used.
     */
    suspend fun open(uri: Uri, password: CharArray): OpenedBackup = withContext(Dispatchers.IO) {
        val input = try {
            context.contentResolver.openInputStream(uri) ?: throw IOException("Can't read $uri")
        } catch (e: FileNotFoundException) {
            throw IOException("Can't read $uri", e)
        }
        input.buffered().use { stream ->
            val header = BackupFile.readHeader(stream)
            val privateKey = header.key.unlock(password) // the slow, password step
            val contents = BackupPayload.read(BackupFile.decryptingStream(stream, header, header.dataKey(privateKey)))
            checkCompatible(contents)
            OpenedBackup(contents, header.key)
        }
    }

    /**
     * A backup from a newer Trace may hold columns this app's database doesn't
     * have yet; restoring it would quietly drop them. Refuse instead and ask
     * for an app update. (Older backups are fine: columns added since then get
     * their default values.)
     */
    private fun checkCompatible(contents: BackupContents) {
        val current = database.openHelper.readableDatabase.version
        if (contents.manifest.databaseVersion > current) {
            throw BackupException(
                Reason.NEWER_DATABASE,
                "Backup database version ${contents.manifest.databaseVersion} > this app's $current",
            )
        }
        if (NOTES !in contents.tables) throw BackupException(Reason.DAMAGED, "Backup has no notes table")
    }

    data class RestorePreview(val manifest: BackupManifest, val inBackup: Int, val alreadyPresent: Int, val toAdd: Int)

    /** What a restore would do right now, without doing it. */
    suspend fun preview(backup: OpenedBackup): RestorePreview = withContext(Dispatchers.IO) {
        val plan = plan(TableAccess(database.openHelper.readableDatabase), backup)
        RestorePreview(backup.contents.manifest, backup.contents.tables[NOTES].orEmpty().size, plan.alreadyPresent, plan.toInsert.size)
    }

    data class RestoreResult(val added: Int, val alreadyPresent: Int, val keyAdopted: Boolean)

    /**
     * Adds the backup's notes that Trace doesn't have yet (see RestorePlanner),
     * all in one transaction: either every note is added or, if anything
     * fails, none is.
     *
     * If this phone has no backup password yet (a new phone), it adopts the
     * backup's key, so future backups use the same password as the old phone.
     */
    suspend fun restore(backup: OpenedBackup): RestoreResult = busy.withLock {
        withContext(Dispatchers.IO) {
            val db = database.openHelper.writableDatabase
            val access = TableAccess(db)
            // runInTransaction also tells Room the table changed, so the notes
            // list on screen updates by itself.
            val plan = database.runInTransaction<RestorePlanner.Plan> {
                plan(access, backup).also { p -> p.toInsert.forEach { access.insert(NOTES, it) } }
            }
            val adopt = keyStore.load() == null
            if (adopt) keyStore.save(backup.key)
            RestoreResult(plan.toInsert.size, plan.alreadyPresent, adopt)
        }
    }

    private fun plan(access: TableAccess, backup: OpenedBackup): RestorePlanner.Plan {
        val columns = access.columns(NOTES)
        val primaryKey = columns.single { it.isPrimaryKey }.name
        return RestorePlanner.plan(
            backupRows = backup.contents.tables[NOTES].orEmpty(),
            existingKeys = access.identityKeys(NOTES, RestorePlanner.IDENTITY_COLUMNS),
            tableColumns = columns.map { it.name }.toSet(),
            primaryKey = primaryKey,
        )
    }

    private fun appVersion(): String =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"

    /** Counts bytes on their way to the file, for "Backup saved (12 KB)". */
    private class CountingOutputStream(private val out: OutputStream) : OutputStream() {
        var count = 0L
            private set

        override fun write(b: Int) {
            out.write(b)
            count++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            out.write(b, off, len)
            count += len
        }

        override fun flush() = out.flush()
        override fun close() = out.close()
    }

    companion object {
        const val NOTES = "notes"

        @Volatile private var instance: Backups? = null

        /** The one Backups object, created on first use (double-checked locking, as in Java). */
        fun get(context: Context): Backups =
            instance ?: synchronized(this) {
                instance ?: run {
                    val app = context.applicationContext as TraceApplication
                    Backups(app, app.database).also { instance = it }
                }
            }
    }
}
