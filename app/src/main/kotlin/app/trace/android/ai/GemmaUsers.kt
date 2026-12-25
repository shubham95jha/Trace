package app.trace.android.ai

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Who needs Gemma, and when its 3 GB are given back (decisions 111, 891).
 *
 * Every user says [acquire] and later [release]; [close] runs when the last one is gone. A screen you may come back to
 * (Ask, the chat) releases with keep = true: then Gemma stays loaded for [keepMs], as long as [mayKeep] is true. As soon
 * as that turns false (Trace left the screen, or a recording or a transcription needs the memory) the wait ends. It also
 * ends when the phone runs low on memory (decision 899): [isLow] is asked at the start and every [checkMs], because
 * since Android 14 an app on screen isn't told; [onLowMemory] is for when Android does tell.
 * A summary that comes and goes during that minute doesn't shorten it.
 * Pure Kotlin: GemmaUsersTest.
 */
class GemmaUsers(
    private val scope: CoroutineScope,
    private val keepMs: Long = KEEP_MS,
    private val checkMs: Long = CHECK_MS,
    private val isLow: () -> Boolean = { false },
    /** Closes Gemma, unless what it gets says that someone needs it again by the time its turn comes. */
    private val close: suspend (stillWanted: () -> Boolean) -> Unit,
) {
    private val lock = Any()
    private val closing = Mutex()
    private var users = 0
    /** The minute after a screen was left. It ends by itself; whoever uses Gemma then closes it when done. */
    private var waiting: Job? = null
    private var mayKeep = false

    fun acquire() {
        synchronized(lock) { users++ }
    }

    /** Someone needs Gemma now. A load still waiting for its turn asks this first, so it doesn't start after you left. */
    fun inUse(): Boolean = synchronized(lock) { users > 0 }

    /** One user less. Suspends until Gemma is closed, when that happens now. */
    suspend fun release(keep: Boolean = false) {
        val room = keep && !isLow()
        val now = synchronized(lock) {
            users = (users - 1).coerceAtLeast(0)
            if (room && mayKeep) {
                waiting?.cancel()
                waiting = scope.launch {
                    var left = keepMs
                    while (left > 0 && !isLow()) {
                        delay(minOf(left, checkMs))
                        left -= checkMs
                    }
                    val mine = coroutineContext[Job]
                    synchronized(lock) { if (waiting === mine) waiting = null }
                    closeIfUnused()
                }
            }
            users == 0 && waiting == null
        }
        if (now) closeIfUnused()
    }

    /** Whether an unused Gemma may stay in memory. Turning false closes it at once, unless someone uses it. */
    fun setMayKeep(value: Boolean) {
        synchronized(lock) { mayKeep = value }
        if (!value) endWait()
    }

    /** Android is short of memory: an unused Gemma goes now. An answer or a summary being written is finished first. */
    fun onLowMemory() = endWait()

    private fun endWait() {
        val was = synchronized(lock) { waiting.also { waiting = null } } ?: return
        was.cancel()
        scope.launch { closeIfUnused() }
    }

    private suspend fun closeIfUnused() = closing.withLock {
        val unused = synchronized(lock) { users == 0 }
        if (unused) close(::inUse)
    }

    companion object {
        /** Long enough to look something up and come back, short enough that nobody else misses the memory. */
        const val KEEP_MS = 60_000L
        const val CHECK_MS = 5_000L
    }
}
