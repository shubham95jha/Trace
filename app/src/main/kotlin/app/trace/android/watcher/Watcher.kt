package app.trace.android.watcher

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.util.Log
import app.trace.android.TraceApplication
import java.time.LocalTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/**
 * The notification watcher's one shared object: settings, inbox.db, and what
 * the screens and the listener do with them. A singleton reached with
 * `Watcher.get(context)` (like Backups.get), so TraceApplication doesn't change.
 *
 * Flow of a request (DECISIONS.md #120):
 *   WhatsApp posts a notification → RequestListenerService pulls out the messages →
 *   WatchRules.decide (allowed app? group? a request?) → [record] into inbox.db →
 *   at the time you picked, EveningReviewWorker posts "3 requests to review" →
 *   ReviewActivity: Save as note / Done / Dismiss.
 */
class Watcher private constructor(private val context: Context) {

    val settings = WatcherSettings(context)

    private val db by lazy { InboxDatabase.create(context) }
    internal val dao get() = db.requestDao()

    /** The AI filter (decisions 680-689). */
    val filter by lazy { AiFilter(context, this) }

    fun observePending(): Flow<List<RequestItem>> = dao.observePending()

    /** What the evening reminder counts: the same piles as the list (decision 682). */
    suspend fun sections(): FilterRules.Sections = FilterRules.sections(dao.pending())

    fun observeExampleCount(): Flow<Int> = dao.observeExampleCount()

    suspend fun deleteExamples() = dao.deleteExamples()

    /** Has Android's "Notification access" been given to Trace? */
    fun hasAccess(): Boolean =
        context.getSystemService(NotificationManager::class.java)
            .isNotificationListenerAccessGranted(ComponentName(context, RequestListenerService::class.java))

    /** Android's notification-access screen, opened straight at Trace's switch where possible. */
    fun accessSettingsIntent(): Intent =
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(
                Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                ComponentName(context, RequestListenerService::class.java).flattenToString(),
            )

    fun turnOn() {
        settings.setEnabled(true)
        // If access was already granted earlier, ask Android to connect the listener again.
        NotificationListenerService.requestRebind(ComponentName(context, RequestListenerService::class.java))
        EveningReview.schedule(context, settings.reviewTime, replace = true)
        AiFilter.schedule(context, settings.aiFilter)
    }

    /**
     * Turning the AI filter off forgets everything it kept or decided: messages kept only for it are deleted
     * and the rules' verdicts count again. Your corrections stay as test examples until the watcher goes off.
     */
    suspend fun setAiFilter(on: Boolean) {
        settings.setAiFilter(on)
        AiFilter.schedule(context, on && settings.enabled)
        if (!on) {
            dao.forgetFilter()
            forgetDeletedBytes()
        }
    }

    /**
     * Turning off also empties the waiting list: nothing caught stays behind.
     * The listener lets go of Android at the next notification it's handed
     * (RequestListenerService; DECISIONS.md #201).
     */
    suspend fun turnOff() {
        settings.setEnabled(false)
        EveningReview.cancel(context)
        AiFilter.schedule(context, false)
        dao.deleteAll()
        dao.deleteExamples()
        forgetDeletedBytes()
    }

    /**
     * SQLite only marks deleted rows as free space: their bytes can stay in inbox.db
     * (and in its "-wal" journal file) until something overwrites them. VACUUM
     * rewrites the file without them; the checkpoint then empties the journal. So
     * after "off", other people's messages aren't readable from the file either
     * (#201). Best effort: if it fails, the rows are still deleted.
     *
     * Dispatchers.IO: plain blocking file work, kept off the screen's thread.
     */
    private suspend fun forgetDeletedBytes() = withContext(Dispatchers.IO) {
        try {
            val sql = db.openHelper.writableDatabase
            sql.execSQL("VACUUM")
            // A PRAGMA that answers with a row: run it as a query and read the row.
            sql.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't compact inbox.db", e)
        }
    }

    fun setReviewTime(time: LocalTime) {
        settings.setReviewTime(time)
        if (settings.enabled) EveningReview.schedule(context, time, replace = true)
    }

    /** Called when a screen opens or the listener connects: makes sure tonight's reminder is booked. */
    fun ensureScheduled() {
        if (settings.enabled) EveningReview.schedule(context, settings.reviewTime, replace = false)
        if (settings.enabled && settings.aiFilter) AiFilter.schedule(context, true)
    }

    /** Stores [msg] if the rules keep it. Returns true when the review list changed. */
    suspend fun record(msg: IncomingMessage, now: Long = System.currentTimeMillis()): Boolean {
        val config = settings.config().copy(keepAllForFilter = settings.aiFilter && filter.gemmaInstalled())
        val verdict = WatchRules.decide(msg, config, context.packageName, now)
        val (key, kind) = when (verdict) {
            is Verdict.Keep -> verdict.dedupeKey to verdict.kind.name
            is Verdict.KeepForFilter -> verdict.dedupeKey to NOT_CAUGHT
            is Verdict.Skip -> return false
        }
        val item = RequestItem(
            dedupeKey = key,
            packageName = msg.packageName,
            conversation = msg.conversation.take(100),
            sender = msg.sender.take(100),
            text = WatchRules.storedText(msg.text),
            kind = kind,
            receivedAt = msg.sentAt ?: now,
            isGroup = msg.isGroup,
            ruleCaught = verdict is Verdict.Keep,
        )
        return dao.upsert(item).also { if (it) Log.i(TAG, if (verdict is Verdict.Keep) "Request stored ($kind)" else "Message kept for the AI filter") }
    }

    /** "Save as note": a normal text note in trace.db, then the item is resolved. */
    suspend fun saveAsNote(item: RequestItem) {
        val notes = (context.applicationContext as TraceApplication).notes
        val base = WatchRules.noteText(item.sender, item.conversation, appLabel(item.packageName), item.receivedAt, item.text)
        notes.addText(FilterRules.noteText(base, item.aiTodo))
        dao.resolve(item.id, RequestStatus.SAVED, System.currentTimeMillis())
    }

    suspend fun resolve(item: RequestItem, status: RequestStatus) {
        dao.resolve(item.id, status, System.currentTimeMillis())
    }

    /** Deletes unreviewed items older than "keep for" and resolved ones after 2 days. */
    suspend fun cleanUp(now: Long = System.currentTimeMillis()) {
        val pending = dao.deletePendingBefore(WatchRules.pendingCutoff(now, settings.keepDays))
        val chatter = dao.deleteChatterBefore(WatchRules.chatterCutoff(now))
        val resolved = dao.deleteResolvedBefore(WatchRules.resolvedCutoff(now))
        if (pending + chatter + resolved > 0) Log.i(TAG, "Cleared $pending old, $chatter conversation and $resolved handled items")
    }

    /** "WhatsApp" for com.whatsapp; the package name if Android won't say. */
    fun appLabel(packageName: String): String = try {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        WatchRules.DEFAULT_APPS[packageName] ?: packageName
    }

    fun isInstalled(packageName: String): Boolean = try {
        context.packageManager.getApplicationInfo(packageName, 0); true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    companion object {
        const val TAG = "TraceWatcher"

        /** [RequestItem.kind] of a message kept only for the AI filter (the rules gave it no label). */
        const val NOT_CAUGHT = "NONE"

        @Volatile private var instance: Watcher? = null

        fun get(context: Context): Watcher =
            instance ?: synchronized(this) {
                instance ?: Watcher(context.applicationContext).also { instance = it }
            }
    }
}
