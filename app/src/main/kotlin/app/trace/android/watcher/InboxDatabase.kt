package app.trace.android.watcher

import android.content.Context
import androidx.room.ColumnInfo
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
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/**
 * Where an item is in the evening review. Stored by name. SAVED = made into a task (a note, before decision 841);
 * DISMISSED = "Not for me" while the AI filter is off (843).
 */
enum class RequestStatus { PENDING, SAVED, DONE, DISMISSED }

/** The AI filter's two piles (decision 682). Stored by name in [RequestItem.aiLabel] and [RequestItem.userLabel]. */
enum class TriagePile { FOR_YOU, CONVERSATION }

/**
 * One request caught from a notification: only what the review list shows,
 * nothing else from the notification (DECISIONS.md #123). Without the AI filter,
 * messages that are not requests are never stored at all. With it on (decision 681),
 * every message from an allowed app is kept here briefly ([ruleCaught] false for the
 * ones the rules didn't flag) so Gemma can sort it; unsorted and "just conversation"
 * ones are deleted after [WatchRules.CHATTER_KEEP_MS].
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
    /** A group chat (decision 683 needs it; before v2 it was guessed from chat name ≠ sender). */
    @ColumnInfo(defaultValue = "0") val isGroup: Boolean = false,
    /** The rule-based detector flagged it (every item before v2). False = kept only for the AI filter. */
    @ColumnInfo(defaultValue = "1") val ruleCaught: Boolean = true,
    /** The AI filter's pile ([TriagePile] name); null = not sorted yet. */
    val aiLabel: String? = null,
    /** Its one-line reason, e.g. "Asks you to bring sweets"; wiped with the text. */
    val aiReason: String? = null,
    /** A short to-do for "for you" items, e.g. "Buy sweets"; wiped with the text. */
    val aiTodo: String? = null,
    /** Your correction ([TriagePile] name); wins over [aiLabel]. */
    val userLabel: String? = null,
)

/**
 * Where the review list shows an item: your correction, else the AI's, else the rules' (decision 682).
 * null = not sorted yet (kept only for the AI filter, and the filter hasn't run).
 */
val RequestItem.pile: TriagePile?
    get() = (userLabel ?: aiLabel)?.let { runCatching { TriagePile.valueOf(it) }.getOrNull() }
        ?: if (ruleCaught) TriagePile.FOR_YOU else null

/**
 * A correction you made to the AI filter ("Not for me" / "For me"), kept as a test example for measuring
 * the filter later (decision 686). Only the message and the two labels: no sender, chat or app. Lives in
 * inbox.db only, never backed up; the newest [WatchRules.MAX_EXAMPLES] are kept, and turning the watcher
 * off deletes them with everything else.
 */
@Entity(tableName = "triage_examples")
data class TriageExample(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val text: String,
    val isGroup: Boolean,
    /** What you said it is ([TriagePile] name). */
    val label: String,
    /** What the AI had said; null when it hadn't sorted it (the rules' guess was wrong). */
    val aiLabel: String?,
    val ruleCaught: Boolean,
    val createdAt: Long,
)

@Dao
interface RequestDao {

    /** The review list, oldest first (the order they came in). */
    @Query("SELECT * FROM requests WHERE status = 'PENDING' ORDER BY receivedAt")
    fun observePending(): Flow<List<RequestItem>>

    @Query("SELECT * FROM requests WHERE status = 'PENDING' ORDER BY receivedAt")
    suspend fun pending(): List<RequestItem>

    /** Waiting for the AI filter: pending, not sorted, not corrected by you. */
    @Query("SELECT * FROM requests WHERE status = 'PENDING' AND aiLabel IS NULL AND userLabel IS NULL ORDER BY receivedAt")
    suspend fun unsorted(): List<RequestItem>

    /** Who wrote in [conversation] (a group's members as far as the inbox knows). */
    @Query("SELECT DISTINCT sender FROM requests WHERE conversation = :conversation AND isGroup = 1 AND sender != ''")
    suspend fun senders(conversation: String): List<String>

    @Query("UPDATE requests SET aiLabel = :label, aiReason = :reason, aiTodo = :todo WHERE id = :id AND status = 'PENDING'")
    suspend fun setAi(id: Long, label: String, reason: String?, todo: String?)

    @Query("UPDATE requests SET userLabel = :label WHERE id = :id AND status = 'PENDING'")
    suspend fun setUserLabel(id: Long, label: String?): Int

    @Insert
    suspend fun insertExample(example: TriageExample): Long

    @Query("DELETE FROM triage_examples WHERE id = :id")
    suspend fun deleteExample(id: Long)

    @Query("SELECT COUNT(*) FROM triage_examples")
    fun observeExampleCount(): Flow<Int>

    /** Keeps only the newest [keep] examples. */
    @Query("DELETE FROM triage_examples WHERE id NOT IN (SELECT id FROM triage_examples ORDER BY createdAt DESC, id DESC LIMIT :keep)")
    suspend fun trimExamples(keep: Int)

    @Query("DELETE FROM triage_examples")
    suspend fun deleteExamples()

    @Query("SELECT * FROM requests WHERE dedupeKey = :key")
    suspend fun byKey(key: String): RequestItem?

    @Query("SELECT * FROM requests WHERE id = :id")
    suspend fun byId(id: Long): RequestItem?

    /** IGNORE: if the same key arrived in between, keep the first. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(item: RequestItem): Long

    /** An edited message: new words, so any earlier AI verdict no longer applies. */
    @Query("UPDATE requests SET text = :text, kind = :kind, ruleCaught = :ruleCaught, aiLabel = NULL, aiReason = NULL, aiTodo = NULL WHERE id = :id AND status = 'PENDING'")
    suspend fun updatePendingText(id: Long, text: String, kind: String, ruleCaught: Boolean)

    /**
     * Marks an item handled and, in the same step, wipes the other person's words and
     * names: the message, the sender and the chat. Only the hashed key stays (#200).
     */
    @Query("UPDATE requests SET status = :status, resolvedAt = :at, text = '', sender = '', conversation = '', aiReason = NULL, aiTodo = NULL WHERE id = :id AND status = 'PENDING'")
    suspend fun resolve(id: Long, status: RequestStatus, at: Long): Int

    /** Undo of [resolve], with the words the screen still held (decision 843). 0 = the row is gone. */
    @Query("UPDATE requests SET status = 'PENDING', resolvedAt = NULL, text = :text, sender = :sender, conversation = :conversation, aiReason = :aiReason, aiTodo = :aiTodo WHERE id = :id AND status != 'PENDING'")
    suspend fun restore(id: Long, text: String, sender: String, conversation: String, aiReason: String?, aiTodo: String?): Int

    @Query("DELETE FROM requests WHERE status = 'PENDING' AND receivedAt < :before")
    suspend fun deletePendingBefore(before: Long): Int

    /**
     * Unsorted messages the rules didn't flag, and "just conversation" ones (by the AI or by you), go sooner
     * than requests (decision 681). Things you marked "for me" stay the full time.
     */
    @Query(
        "DELETE FROM requests WHERE status = 'PENDING' AND receivedAt < :before AND (" +
            "(userLabel IS NULL AND (aiLabel = 'CONVERSATION' OR (aiLabel IS NULL AND ruleCaught = 0))) OR userLabel = 'CONVERSATION')",
    )
    suspend fun deleteChatterBefore(before: Long): Int

    @Query("DELETE FROM requests WHERE status != 'PENDING' AND resolvedAt < :before")
    suspend fun deleteResolvedBefore(before: Long): Int

    @Query("DELETE FROM requests")
    suspend fun deleteAll()

    /** The AI filter turned off: what it kept goes, what it decided is forgotten (your corrections too). */
    @Transaction
    suspend fun forgetFilter() {
        deleteFilterOnly()
        clearAiLabels()
    }

    @Query("DELETE FROM requests WHERE ruleCaught = 0")
    suspend fun deleteFilterOnly()

    @Query("UPDATE requests SET aiLabel = NULL, aiReason = NULL, aiTodo = NULL, userLabel = NULL")
    suspend fun clearAiLabels()

    /**
     * Stores a new request, or updates the text of a pending one with the same
     * key (an edited message). Returns true when the review list changed.
     */
    @Transaction
    suspend fun upsert(item: RequestItem): Boolean {
        val existing = byKey(item.dedupeKey)
        if (existing == null) return insert(item) != -1L
        if (existing.status != RequestStatus.PENDING || existing.text == item.text) return false
        updatePendingText(existing.id, item.text, item.kind, item.ruleCaught || existing.ruleCaught)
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
@Database(entities = [RequestItem::class, TriageExample::class], version = 2, exportSchema = true)
abstract class InboxDatabase : RoomDatabase() {
    abstract fun requestDao(): RequestDao

    companion object {
        const val FILE_NAME = "inbox.db"

        fun create(context: Context): InboxDatabase =
            Room.databaseBuilder(context, InboxDatabase::class.java, FILE_NAME).addMigrations(MIGRATION_1_2).build()

        /**
         * v1 → v2 (decision 684): the AI filter's columns on `requests` and the corrections table. Every
         * existing item was caught by the rules (ruleCaught 1); "group" is guessed the way the review card
         * always did (chat name ≠ sender). Hand-written so the PC test (InboxMigrationTest) runs exactly this.
         */
        val MIGRATION_1_2_SQL = listOf(
            "ALTER TABLE `requests` ADD COLUMN `isGroup` INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE `requests` ADD COLUMN `ruleCaught` INTEGER NOT NULL DEFAULT 1",
            "ALTER TABLE `requests` ADD COLUMN `aiLabel` TEXT",
            "ALTER TABLE `requests` ADD COLUMN `aiReason` TEXT",
            "ALTER TABLE `requests` ADD COLUMN `aiTodo` TEXT",
            "ALTER TABLE `requests` ADD COLUMN `userLabel` TEXT",
            "UPDATE `requests` SET `isGroup` = 1 WHERE `conversation` != '' AND `conversation` != `sender`",
            "CREATE TABLE IF NOT EXISTS `triage_examples` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `text` TEXT NOT NULL, " +
                "`isGroup` INTEGER NOT NULL, `label` TEXT NOT NULL, `aiLabel` TEXT, `ruleCaught` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL)",
        )

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_1_2_SQL.forEach(db::execSQL)
            }
        }
    }
}
