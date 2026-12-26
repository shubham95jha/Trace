package app.trace.android.conversation

import app.trace.android.reminders.ReminderStore

/**
 * Was the background job ended in the middle of a summary (decision 958)? If Android closes Trace, no code of ours runs, so
 * a mark is written before the summary and removed after it. A mark that is still there at the next try means: cut off.
 * For [CAREFUL_MS] the job then asks for as much free memory as everybody else, so it can't be closed every night.
 *
 * A restart of the phone or an update of Trace at that moment counts too. That costs a careful week, nothing more.
 *
 * [storage] must have written the text when `write` returns: Trace may be closed right after it.
 */
internal class CutOffs(private val storage: ReminderStore.Storage) {

    /** Before a summary. */
    @Synchronized
    fun begin(now: Long = System.currentTimeMillis()) = save(began = now, cutOff = lastCutOff())

    /** After it, however it ended: only a closed Trace leaves the mark. */
    @Synchronized
    fun end() = save(began = null, cutOff = read().second)

    /** Not while a summary is being written: its mark looks like one that was cut off. */
    @Synchronized
    fun recently(now: Long = System.currentTimeMillis()): Boolean = lastCutOff()?.let { now - it < CAREFUL_MS } ?: false

    private fun lastCutOff(): Long? = read().let { (began, cutOff) -> began ?: cutOff }

    private fun read(): Pair<Long?, Long?> = storage.read().orEmpty().let {
        it.substringBefore(',').toLongOrNull() to it.substringAfter(',', "").toLongOrNull()
    }

    private fun save(began: Long?, cutOff: Long?) = storage.write("${began ?: ""},${cutOff ?: ""}")

    companion object {
        const val CAREFUL_MS = 7L * 24 * 60 * 60 * 1000
    }
}
