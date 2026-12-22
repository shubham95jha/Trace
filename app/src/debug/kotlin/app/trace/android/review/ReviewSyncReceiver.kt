package app.trace.android.review

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import app.trace.android.TraceApplication
import app.trace.android.data.NoteRepository
import java.util.Base64
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * The PC's door into Trace dev's review inbox, over USB (debug builds only;
 * see app/src/debug/AndroidManifest.xml and scripts/review-sync.py).
 *
 * Only a sender holding android.permission.DUMP gets in: `adb shell` has it,
 * normal apps can't get it. Every change goes through NoteRepository, the same
 * path as typing a note, so search and the vectors pick it up as usual.
 *
 * Actions (extras in brackets):
 * - ADD [text64 = the note's UTF-8 text in Base64; tag = optional "review" etc.]
 * - DELETE [id]: refused unless the note is a text note carrying a tag
 * - LIST: every inbox note
 * - TIDY_DELETE [ids = "1,2,3"; confirm = "yes"]: deletes ANY notes, the same way as Delete on
 *   selected notes (their files go at the next start). Only for a clean-up the user asked for in
 *   chat, with a database backup taken first.
 * - PIN / UNPIN [ids = "1,2,3"]
 * - FIX_DELETE [id]: removes one My fixes entry the way My fixes does (every conversation redone)
 *
 * The answer goes back in the broadcast's result: `am broadcast` prints it as
 * data="…", Base64 of a JSON object with "ok": true/false. Base64 keeps Hindi,
 * newlines and quotes intact through the adb shell in both directions.
 */
class ReviewSyncReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as TraceApplication
        // goAsync() = "I'll answer a bit later": the database calls run off the
        // main thread, and the broadcast stays open until finish().
        val pending = goAsync()
        app.appScope.launch {
            fixDeleter = { id -> app.conversations.deleteFix(id) }
            val reply = try {
                handle(app.notes, intent)
            } catch (e: Exception) {
                Log.w(TAG, "Review sync ${intent.action} failed", e)
                refuse("error: $e")
            }
            pending.resultCode = if (reply.optBoolean("ok")) Activity.RESULT_OK else Activity.RESULT_CANCELED
            pending.resultData = Base64.getEncoder().encodeToString(reply.toString().toByteArray(Charsets.UTF_8))
            pending.finish()
        }
    }

    private suspend fun handle(notes: NoteRepository, intent: Intent): JSONObject = when (intent.action) {
        ACTION_ADD -> add(notes, intent)
        ACTION_DELETE -> delete(notes, intent.getLongExtra("id", -1))
        ACTION_LIST -> JSONObject().put("ok", true).put("notes", ReviewNotes.toJson(notes.allOldestFirst()))
        ACTION_TIDY_DELETE -> {
            if (intent.getStringExtra("confirm") != "yes") refuse("TIDY_DELETE needs confirm=yes")
            else {
                val ids = ids(intent)
                val existing = notes.allOldestFirst().map { it.id }.toSet()
                val gone = notes.deleteMany(ids.filter { it in existing })
                JSONObject().put("ok", true).put("deleted", gone.notes.size).put("missing", ids.count { it !in existing })
            }
        }
        ACTION_PIN, ACTION_UNPIN -> {
            notes.setPinned(ids(intent), pinned = intent.action == ACTION_PIN)
            JSONObject().put("ok", true)
        }
        ACTION_FIX_DELETE -> {
            val id = intent.getLongExtra("id", -1)
            if (id < 0) refuse("missing id") else {
                fixDeleter(id)
                JSONObject().put("ok", true).put("id", id)
            }
        }
        else -> refuse("unknown action ${intent.action}")
    }

    private fun ids(intent: Intent): List<Long> =
        intent.getStringExtra("ids").orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() }

    private var fixDeleter: suspend (Long) -> Unit = {}

    private suspend fun add(notes: NoteRepository, intent: Intent): JSONObject {
        val encoded = intent.getStringExtra("text64") ?: return refuse("missing text64")
        val text = String(Base64.getDecoder().decode(encoded), Charsets.UTF_8)
        // `when (val x = …)` = compute once, then branch on its type.
        return when (val prepared = ReviewNotes.prepare(text, intent.getStringExtra("tag"))) {
            is ReviewNotes.Prepared.Refused -> refuse(prepared.reason)
            is ReviewNotes.Prepared.Ok -> {
                val same = ReviewNotes.findSame(notes.allOldestFirst(), prepared.text)
                if (same != null) {
                    JSONObject().put("ok", true).put("id", same.id).put("added", false)
                } else {
                    // addText trims again and only returns null for empty text, which prepare() refused.
                    val note = notes.addText(prepared.text) ?: return refuse("empty text")
                    JSONObject().put("ok", true).put("id", note.id).put("added", true)
                }
            }
        }
    }

    private suspend fun delete(notes: NoteRepository, id: Long): JSONObject {
        val note = notes.allOldestFirst().firstOrNull { it.id == id } ?: return refuse("no note $id")
        if (!ReviewNotes.inInbox(note)) return refuse("note $id has no review tag: not deleted")
        notes.delete(note)
        return JSONObject().put("ok", true).put("id", id)
    }

    private fun refuse(reason: String): JSONObject = JSONObject().put("ok", false).put("error", reason)

    // `companion object` = the class's static members, in Java terms.
    companion object {
        private const val TAG = "TraceReviewSync"
        const val ACTION_ADD = "app.trace.android.review.ADD"
        const val ACTION_DELETE = "app.trace.android.review.DELETE"
        const val ACTION_LIST = "app.trace.android.review.LIST"
        const val ACTION_TIDY_DELETE = "app.trace.android.review.TIDY_DELETE"
        const val ACTION_PIN = "app.trace.android.review.PIN"
        const val ACTION_UNPIN = "app.trace.android.review.UNPIN"
        const val ACTION_FIX_DELETE = "app.trace.android.review.FIX_DELETE"
    }
}
