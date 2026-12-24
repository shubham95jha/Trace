package app.trace.android.watcher

import android.content.Context
import android.os.BatteryManager
import android.os.PowerManager
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.trace.ai.triage.MessageTriage
import app.trace.ai.triage.TriagePrompt
import app.trace.android.TraceApplication
import app.trace.android.ai.GemmaSummarizer
import app.trace.android.conversation.ConversationRecording
import app.trace.android.conversation.ConversationWork
import app.trace.android.errors.ErrorLog
import app.trace.android.voice.TranscriptionQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The watcher's AI filter (decisions 680-689): sorts waiting messages into "for you" and "just
 * conversation".
 *
 * 1. **Fixed check** (instant, no model): in a group, a message starting with someone else's name is theirs.
 * 2. **Gemma 4 E2B**, 12 messages per call (MessageTriage in `:ai`), only when Gemma is imported, Trace isn't
 *    recording, transcribing, summarising or answering in Ask:
 *    - right before the evening reminder, on the charger or with enough battery (decision 840);
 *    - on the charger only: at night (a WorkManager job that needs charging + idle) and when the review list opens;
 *    - when you tap "Sort now" on the list.
 *    Results are saved after every call.
 *
 * Without Gemma (not imported, or never on the charger) the list works as before: what the rules caught is
 * "for you".
 */
class AiFilter(private val context: Context, private val watcher: Watcher) {

    private val app get() = context.applicationContext as TraceApplication
    private val dao get() = watcher.dao
    private val lock = Mutex()

    /** Progress of a Gemma run: null when none is running. */
    data class Progress(val done: Int, val total: Int)

    private val _progress = MutableStateFlow<Progress?>(null)
    val progress: StateFlow<Progress?> = _progress.asStateFlow()

    enum class Outcome { SORTED, NOTHING_TO_SORT, FILTER_OFF, NO_MODEL, BUSY, STOPPED, FAILED }

    fun gemmaInstalled(): Boolean = GemmaSummarizer(app.ai).isAvailable()

    /** Recording, transcribing, summarising or answering: Gemma waits (one heavy model at a time). */
    fun busy(): Boolean {
        val a = app
        return a.conversations.recording.value is ConversationRecording.Active ||
            a.conversations.work.value.phase !in setOf(ConversationWork.Phase.IDLE, ConversationWork.Phase.MODELS_MISSING, ConversationWork.Phase.IMPORT_FAILED, ConversationWork.Phase.MODEL_FAILED) ||
            a.transcription.status.value == TranscriptionQueue.Status.WORKING ||
            a.ai.answering.value || a.ai.summarizing.value
    }

    fun charging(): Boolean = context.getSystemService(BatteryManager::class.java).isCharging

    private fun powerAllows(power: SortPower): Boolean = FilterRules.powerAllows(
        power,
        charging(),
        context.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY),
    )

    /** The fixed check only: cheap, runs whenever the list opens and before the evening reminder. */
    suspend fun fixedChecks(): Int = lock.withLock { fixedChecksLocked() }

    private suspend fun fixedChecksLocked(): Int {
        val s = watcher.settings
        if (!s.enabled) return 0
        val owner = s.ownerName.takeIf { it.isNotBlank() }
        var n = 0
        val members = HashMap<String, List<String>>()
        for (item in dao.unsorted()) {
            if (!item.isGroup) continue
            val group = members.getOrPut(item.conversation) { dao.senders(item.conversation) }
            val reason = FilterRules.someoneElse(item, group, owner) ?: continue
            dao.setAi(item.id, TriagePile.CONVERSATION.name, reason, null)
            n++
        }
        return n
    }

    /** Sorts everything waiting, while [power] allows it. Cancelling it keeps what was sorted so far. */
    suspend fun sort(power: SortPower): Outcome = lock.withLock {
        val s = watcher.settings
        if (!s.enabled || !s.aiFilter) return Outcome.FILTER_OFF
        fixedChecksLocked()
        val waiting = dao.unsorted()
        if (waiting.isEmpty()) return Outcome.NOTHING_TO_SORT
        if (!gemmaInstalled()) return Outcome.NO_MODEL
        if (busy() || !powerAllows(power)) return Outcome.BUSY
        val gemma = GemmaSummarizer(app.ai)
        val owner = s.ownerName.takeIf { it.isNotBlank() }
        var done = 0
        var stopped = false
        _progress.value = Progress(0, waiting.size)
        try {
            gemma.holding {
                MessageTriage({ system, user ->
                    val count = user.lines().count { Regex("^\\d+\\. ").containsMatchIn(it) }
                    gemma.write(system, user, TriagePrompt.maxOutputTokens(count)).orEmpty()
                }).triage(
                    waiting.map(FilterRules::message),
                    owner,
                    onBatch = { results ->
                        for (r in results) {
                            val pile = FilterRules.pileOf(r)
                            dao.setAi(r.id, pile.name, r.reason.takeIf { it.isNotBlank() }, r.todo.takeIf { pile == TriagePile.FOR_YOU })
                        }
                        done += results.size
                        _progress.value = Progress(done.coerceAtMost(waiting.size), waiting.size)
                    },
                    shouldStop = {
                        (busy() || !powerAllows(power)).also { if (it) stopped = true }
                    },
                )
            }
            Log.i(TAG, "AI filter sorted $done of ${waiting.size}${if (stopped) " (stopped early)" else ""}")
            if (stopped) Outcome.STOPPED else Outcome.SORTED
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            // A native model failure can surface as an Error; the list simply stays as the rules left it.
            Log.e(TAG, "AI filter failed", t)
            ErrorLog.caught(ErrorLog.Feature.WATCHER_AI, t)
            Outcome.FAILED
        } finally {
            _progress.value = null
        }
    }

    /** "Not for me" / "For me": your label wins, and the message is kept as a test example (decision 686). */
    suspend fun correct(item: RequestItem, pile: TriagePile, now: Long = System.currentTimeMillis()) {
        dao.setUserLabel(item.id, pile.name)
        if (item.pile == pile || item.text.isBlank()) return
        dao.insertExample(
            TriageExample(text = item.text, isGroup = item.isGroup, label = pile.name, aiLabel = item.aiLabel, ruleCaught = item.ruleCaught, createdAt = now),
        )
        dao.trimExamples(WatchRules.MAX_EXAMPLES)
    }

    /** Night runs: only while charging and idle; Android stops the job if you pick the phone up. */
    internal suspend fun nightRun() {
        val power = context.getSystemService(PowerManager::class.java)
        if (power.isInteractive || !charging()) return
        Log.i(TAG, "Night AI filter: ${sort(SortPower.CHARGER)}")
    }

    companion object {
        private const val TAG = "TraceWatcher"
        private const val WORK = "watcher-ai-filter"

        /** Books (or cancels) the night job: every 2 hours at most, only while charging and idle. */
        fun schedule(context: Context, on: Boolean) {
            val work = WorkManager.getInstance(context)
            if (!on) {
                work.cancelUniqueWork(WORK)
                return
            }
            val request = PeriodicWorkRequestBuilder<AiFilterWorker>(2, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiresCharging(true).setRequiresDeviceIdle(true).build())
                .build()
            work.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}

/** The night job. WorkManager creates it by name, so it needs this exact constructor. */
class AiFilterWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        Watcher.get(applicationContext).filter.nightRun()
        return Result.success()
    }
}
