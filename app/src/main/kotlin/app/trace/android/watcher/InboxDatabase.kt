package app.trace.android.watcher

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/** Where an item is in the evening review. Stored by name. */
enum class RequestStatus { PENDING, SAVED, DONE, DISMISSED }

/**
 * One request caught from a notification: only what the review list shows,
 * nothing else from the notification (DECISIONS.md #123). Messages that are not
 * requests are never stored at all.
 *
 * Once you act on it (saved, done, dismissed) [text], [sender] and [conversation]
 * are wiped straight away; the row stays two more days with only [dedupeKey], app
 * and times, so a re-posted notification can't bring a dismissed request back
 * (DECISIONS.md #200).
 */
@Entity(tableName = "requests", indices = [Index(value = ["dedupeKey"], unique = true), Index("receivedAt")])
data class RequestItem(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** SHA-256 of app + chat + sender + message time (WatchRules.dedupeKey). */
    val dedupeKey: String,
    /** e.g. "com.whatsapp"; shown as the app's name. */
    val packageName: String,
    /** Group name, or the person's name in a one-to-one chat. */
    val conversation: String,
    val sender: String,
    /** The message, at most 500 characters; "" once resolved. */
    val text: String,
    /** RequestDetector.Kind's name: CALL, SEND, REMIND, ASK, TASK. */
    val kind: String,
    val receivedAt: Long,
    val status: RequestStatus = RequestStatus.PENDING,
    /** When it was saved / done / dismissed; null while pending. */
    val resolvedAt: Long? = null,
)

@Dao
interface RequestDao {

    /** The review list, oldest first (the order they came in). */
    @Query("SELECT * FROM requests WHERE status = 'PENDING' ORDER BY receivedAt")
    fun observePending(): Flow<List<RequestItem>>

    @Query("SELECT COUNT(*) FROM requests WHERE status = 'PENDING'")
    suspend fun pendingCount(): Int

    @Query("SELECT * FROM requests WHERE dedupeKey = :key")
    suspend fun byKey(key: String): RequestItem?

    @Query("SELECT * FROM requests WHERE id = :id")
    suspend fun byId(id: Long): RequestItem?

    /** IGNORE: if the same key arrived in between, keep the first. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(item: RequestItem): Long

    @Query("UPDATE requests SET text = :text, kind = :kind WHERE id = :id AND status = 'PENDING'")
    suspend fun updatePendingText(id: Long, text: String, kind: String)

    /**
     * Marks an item handled and, in the same step, wipes the other person's words and
     * names: the message, the sender and the chat. Only the hashed key stays (#200).
     */
    @Query("UPDATE requests SET status = :status, resolvedAt = :at, text = '', sender = '', conversation = '' WHERE id = :id AND status = 'PENDING'")
    suspend fun resolve(id: Long, status: RequestStatus, at: Long): Int

    @Query("DELETE FROM requests WHERE status = 'PENDING' AND receivedAt < :before")
    suspend fun deletePendingBefore(before: Long): Int

    @Query("DELETE FROM requests WHERE status != 'PENDING' AND resolvedAt < :before")
    suspend fun deleteResolvedBefore(before: Long): Int

    @Query("DELETE FROM requests")
    suspend fun deleteAll()

    /**
     * Stores a new request, or updates the text of a pending one with the same
     * key (an edited message). Returns true when the review list changed.
     */
    @Transaction
    suspend fun upsert(item: RequestItem): Boolean {
        val existing = byKey(item.dedupeKey)
        if (existing == null) return insert(item) != -1L
        if (existing.status != RequestStatus.PENDING || existing.text == item.text) return false
        updatePendingText(existing.id, item.text, item.kind)
        return true
    }
}

/**
 * inbox.db: requests waiting for the evening review, apart from trace.db so the
 * notes database's schema isn't touched (DECISIONS.md #124). Short-lived by
 * design: every item is gone within days. Not in Trace's backups (#126).
 *
 * If its schema ever changes, it gets a real migration like trace.db, or (it only
 * holds a week of to-dos) an explicit "delete and recreate", never Room's
 * fallbackToDestructiveMigration.
 */
@Database(entities = [RequestItem::class], version = 1, exportSchema = true)
abstract class InboxDatabase : RoomDatabase() {
    abstract fun requestDao(): RequestDao

    companion object {
        const val FILE_NAME = "inbox.db"

        fun create(context: Context): InboxDatabase =
            Room.databaseBuilder(context, InboxDatabase::class.java, FILE_NAME).build()
    }
}
