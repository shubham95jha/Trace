package app.trace.android.screenshots

import android.util.Log
import app.trace.ai.summary.ScreenshotNoteWriter
import app.trace.android.conversation.ConversationSummarizer
import app.trace.android.data.NoteDao
import app.trace.speech.Romanizer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

/**
 * AI screenshot notes (big idea #6, decision 376): Gemma writes a short title and key details for each screenshot
 * note, from the text the phone read in it, into the note's `summary` column. One screenshot at a time, newest
 * first, in the background.
 *
 * - Without the Gemma model nothing happens and nothing waits: [kick] returns after a file-size check.
 * - Runs only when Trace is in use (app start, coming on screen, after an import), never from the background
 *   screenshot watch, so Gemma (about 2.5 GB while loaded) never starts while you're in another app.
 * - A screenshot whose text you edit gets a fresh title (the edit clears `summary`, NoteDao.updateText).
 * - Shares Gemma with Ask and conversation summaries (one answer at a time); indexing pauses meanwhile.
 */
class ScreenshotTitles(
    private val gemma: ConversationSummarizer,
    private val dao: NoteDao,
    private val appScope: CoroutineScope,
    /** Whether Trace is on screen. */
    private val inUse: () -> Boolean,
) {
    private val running = Mutex()
    private val again = AtomicBoolean(false)

    /** Screenshots whose title failed in this run of the app: not tried again until Trace restarts. */
    private val failed = ConcurrentHashMap.newKeySet<Long>()

    /** Checked before every title: leaving Trace ends the work; the next time Trace comes on screen it goes on. */
    private fun mayWrite() = gemma.isAvailable() && inUse() && gemma.hasRoom()

    /** Writes titles for screenshots that lack one, if Gemma is there. Safe to call often. */
    fun kick() {
        if (!gemma.isAvailable()) return
        again.set(true)
        appScope.launch {
            if (!running.tryLock()) return@launch // the running loop picks up the new work
            try {
                while (again.getAndSet(false)) {
                    gemma.holding { while (writeNext()) Unit } // loaded once for all of them
                }
            } finally {
                running.unlock()
            }
        }
    }

    /** False when there's nothing (more) to do. */
    private suspend fun writeNext(): Boolean {
        if (!mayWrite()) return false
        val note = dao.newestUntitledScreenshot(failed.toList()) ?: return false
        val started = System.currentTimeMillis()
        return try {
            // Gemma reads Devanagari in a-z letters, as in Ask (decision 156); numbers become 0-9.
            val text = if (note.text.any { it in 'ऀ'..'ॿ' }) Romanizer.romanize(note.text) else note.text
            val summary = if (!ScreenshotNoteWriter.worthATitle(text)) "" else ScreenshotNoteWriter { system, user -> gemma.write(system, user, MAX_OUTPUT_TOKENS).orEmpty() }.write(text)
            // Only if the text is still the one read: an edit meanwhile cleared the summary for a new try.
            dao.setScreenshotSummary(note.id, summary, note.text)
            Log.i(TAG, "Screenshot ${note.id}: title ${if (summary.isEmpty()) "not needed" else "written"} in ${System.currentTimeMillis() - started} ms")
            true
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.e(TAG, "Screenshot ${note.id}: no title", t)
            failed += note.id
            true
        }
    }

    private companion object {
        const val TAG = "TraceAi"

        /** A title and four short details fit easily; a runaway answer is cut. */
        const val MAX_OUTPUT_TOKENS = 160
    }
}
