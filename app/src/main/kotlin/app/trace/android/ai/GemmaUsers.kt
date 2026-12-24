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
 * as that turns false (Trace left the screen, or a recording or a transcription needs the memory) the wait ends.
 * A summary that comes and goes during that minute doesn't shorten it.
 * Pure Kotlin: GemmaUsersTest.
 */
class GemmaUsers(
    private val scope: CoroutineScope,
    private val keepMs: Long = KEEP_MS,
    private val close: suspend () -> Unit,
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

    /** One user less. Suspends until Gemma is closed, when that happens now. */
    suspend fun release(keep: Boolean = false) {
        val now = synchronized(lock) {
            users = (users - 1).coerceAtLeast(0)
            if (keep && mayKeep) {
                waiting?.cancel()
                waiting = scope.launch {
                    delay(keepMs)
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
        val closeNow = synchronized(lock) {
            mayKeep = value
            val was = waiting
            if (!value && was != null) {
                was.cancel()
                waiting = null
                true
            } else {
                false
            }
        }
        if (closeNow) scope.launch { closeIfUnused() }
    }

    private suspend fun closeIfUnused() = closing.withLock {
        val unused = synchronized(lock) { users == 0 }
        if (unused) close()
    }

    companion object {
        /** Long enough to look something up and come back, short enough that nobody else misses the memory. */
        const val KEEP_MS = 60_000L
    }
}
