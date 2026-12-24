package app.trace.android.data

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * What happens when Android finds the notes database damaged (decision 825). Android's own answer is to delete it and
 * start an empty one; then Trace's clean-ups saw recordings and images "without a note" and deleted those too, and
 * a week of nightly backups of the empty database pushed out the good ones.
 *
 * Now the damaged file is moved to [keepDir] and never deleted by Trace. Until you say you're done ([settled]),
 * [since] is set: the home screen says what happened, and nothing is cleaned up.
 */
class DamagedDatabase(private val database: File, private val keepDir: File) {
    private val marker = File(keepDir, "unsettled")

    private val _since = MutableStateFlow(marker.takeIf { it.isFile }?.let { it.readText().trim().toLongOrNull() ?: it.lastModified() })

    /** When the damage was found (ms), or null when there is none, or you've dealt with it. */
    val since: StateFlow<Long?> = _since.asStateFlow()

    /** While true, no recording, image or old backup may be deleted because no note needs it. */
    val keepEverything: Boolean get() = _since.value != null

    /**
     * Moves the database (and the two helper files SQLite keeps beside it) out of the way. Returns the kept file, or
     * null when there was nothing to move. Two threads can meet the same damage at once: the second must not move the
     * new, empty database away, so a call within [SAME_DAMAGE_MS] of the last one does nothing.
     */
    @Synchronized
    fun setAside(now: Long): File? {
        val last = _since.value
        if (last != null && now - last in 0 until SAME_DAMAGE_MS) return null
        if (!database.exists()) return null
        keepDir.mkdirs()
        // Written first: if Trace is stopped right after the move, the clean-ups still know.
        marker.writeText(now.toString())
        _since.value = now
        val kept = File(keepDir, "${database.nameWithoutExtension}-$now.db")
        for (suffix in listOf("", "-wal", "-shm")) {
            val file = File(database.path + suffix)
            if (file.exists() && !file.renameTo(File(kept.path + suffix))) throw IOException("Couldn't move ${file.name}")
        }
        return kept
    }

    /** You restored a backup, or don't need to: clean-ups work again. The damaged file itself stays. */
    @Synchronized
    fun settled() {
        if (marker.delete() || !marker.exists()) _since.value = null
    }

    /**
     * Android's way of opening a database ([factory]), except that a damaged one is set aside instead of deleted.
     * [report] is told once per damage.
     */
    fun protect(factory: SupportSQLiteOpenHelper.Factory, report: (Exception) -> Unit) =
        SupportSQLiteOpenHelper.Factory { config ->
            factory.create(
                SupportSQLiteOpenHelper.Configuration(
                    config.context, config.name, Callback(config.callback, report), config.useNoBackupDirectory, config.allowDataLossOnRecovery,
                ),
            )
        }

    /** Room's own callback in everything but [onCorruption]. */
    internal inner class Callback(
        private val room: SupportSQLiteOpenHelper.Callback,
        private val report: (Exception) -> Unit,
    ) : SupportSQLiteOpenHelper.Callback(room.version) {
        override fun onConfigure(db: SupportSQLiteDatabase) = room.onConfigure(db)
        override fun onCreate(db: SupportSQLiteDatabase) = room.onCreate(db)
        override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = room.onUpgrade(db, oldVersion, newVersion)
        override fun onDowngrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = room.onDowngrade(db, oldVersion, newVersion)
        override fun onOpen(db: SupportSQLiteDatabase) = room.onOpen(db)

        override fun onCorruption(db: SupportSQLiteDatabase) {
            // Never call room.onCorruption: that is what deletes the file.
            runCatching { if (db.isOpen) db.close() }
            if (setAside(System.currentTimeMillis()) != null) report(IOException("The notes database was damaged; kept aside"))
        }
    }

    companion object {
        const val NAME = "trace.db"
        private const val SAME_DAMAGE_MS = 5_000L

        fun of(context: Context) = DamagedDatabase(context.getDatabasePath(NAME), File(context.filesDir, "damaged-database"))
    }
}
