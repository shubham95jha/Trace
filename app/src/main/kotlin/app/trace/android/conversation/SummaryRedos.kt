package app.trace.android.conversation

import app.trace.android.reminders.ReminderStore

/**
 * Conversations whose summary you asked to have written again (decision 864). The old summary stays on the page until
 * the new one is there, so "has no summary" no longer says there's work to do; this short list does. Kept across
 * restarts as "note id:asked at" pairs, outside the database (no schema change).
 */
internal class SummaryRedos(private val storage: ReminderStore.Storage) {

    /** Note id -> when you asked. */
    @Synchronized
    fun all(): Map<Long, Long> = storage.read().orEmpty().split(',').mapNotNull { entry ->
        val id = entry.substringBefore(':').toLongOrNull() ?: return@mapNotNull null
        val at = entry.substringAfter(':', "").toLongOrNull() ?: return@mapNotNull null
        id to at
    }.toMap()

    @Synchronized
    fun ask(noteId: Long, now: Long = System.currentTimeMillis()) {
        val all = all()
        // Always later than before, so asking twice within a millisecond still counts as a new request.
        write(all + (noteId to maxOf(now, (all[noteId] ?: 0) + 1)))
    }

    /** The summary asked for at [askedAt] is there. If you asked again while it was being written, that request stays. */
    @Synchronized
    fun done(noteId: Long, askedAt: Long?) {
        val all = all()
        if (askedAt != null && all[noteId] == askedAt) write(all - noteId)
    }

    private fun write(all: Map<Long, Long>) = storage.write(all.entries.joinToString(",") { "${it.key}:${it.value}" })
}
