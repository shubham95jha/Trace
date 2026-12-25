package app.trace.android.ui

import android.content.Context

/**
 * Half-typed text that survives Trace leaving the screen (decision 330). An app shortcut or a reminder tap starts
 * Trace's screens afresh ("clear task"), and swiping Trace away from Recents ends it: what was only on screen was
 * lost. Kept here until you save or cancel:
 * - [capture]: the home screen's capture box ("What's on your mind?"), not yet a note;
 * - [correction]: an open Correct box (one at a time). It is only a draft: the line keeps what it showed until you
 *   press Save, and nothing is learned from it.
 *
 * Stored in Trace's private preferences, which leave the phone with nothing (no Android backup, decision on
 * allowBackup); backups and exports don't include drafts.
 */
class Drafts(private val store: Store) {

    /** Where drafts live: Trace's private preferences on the phone, a map in tests. */
    interface Store {
        fun get(key: String): String?
        fun put(key: String, value: String?)
    }

    /** An unsaved Correct box: which line, who you said spoke, and the boxes' text. */
    data class Correction(val noteId: Long, val segmentId: Long, val speaker: Int, val pieces: List<String>)

    /** The capture box's text ("" when empty). Setting blank text removes the draft. */
    var capture: String
        get() = store.get(CAPTURE).orEmpty()
        set(value) = store.put(CAPTURE, value.takeIf { it.isNotBlank() })

    /** The capture box's note [text] is saved now: its draft goes, unless you typed something new meanwhile. */
    fun captureSaved(text: String) {
        if (capture == text) capture = ""
    }

    /** [text] couldn't be saved: back in the capture box, before anything typed since (decision 822). */
    fun captureFailed(text: String) {
        capture = putBack(text, capture)
    }

    /** The unsaved Correct box of conversation [noteId], if there is one. */
    fun correction(noteId: Long): Correction? = decode(store.get(CORRECTION))?.takeIf { it.noteId == noteId }

    /** Keeps [draft] (it replaces any other), or removes the draft with null. */
    fun saveCorrection(draft: Correction?) = store.put(CORRECTION, draft?.let(::encode))

    /** Saved or cancelled: the draft of line [segmentId] goes (a draft of another line stays). */
    fun clearCorrection(segmentId: Long) {
        if (decode(store.get(CORRECTION))?.segmentId == segmentId) store.put(CORRECTION, null)
    }

    companion object {
        private const val CAPTURE = "capture"
        private const val CORRECTION = "correction"
        private const val VERSION = "1"
        private const val PIECE = '\u001F' // unit separator: never typed

        /** [failed] in front of what's in the box [now]; once is enough, however often it's asked. */
        fun putBack(failed: String, now: String): String = when {
            now.startsWith(failed) -> now
            now.isBlank() -> failed
            else -> "$failed\n$now"
        }

        /**
         * What the box shows when Trace is back on screen: the [kept] text, which has everything the box had ([shown])
         * and also a lock-screen note or a share that couldn't be saved meanwhile. The next letter overwrites what's kept.
         */
        fun onResume(kept: String, shown: String): String = kept.ifBlank { shown }

        /** The drafts kept on this phone. */
        fun of(context: Context): Drafts {
            val prefs = context.applicationContext.getSharedPreferences("drafts", Context.MODE_PRIVATE)
            return Drafts(object : Store {
                override fun get(key: String): String? = prefs.getString(key, null)
                override fun put(key: String, value: String?) {
                    prefs.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()
                }
            })
        }

        internal fun encode(c: Correction): String =
            listOf(VERSION, c.noteId, c.segmentId, c.speaker).joinToString("|") + "|" + c.pieces.joinToString(PIECE.toString())

        internal fun decode(value: String?): Correction? {
            val parts = value?.split("|", limit = 5) ?: return null
            if (parts.size != 5 || parts[0] != VERSION) return null
            val noteId = parts[1].toLongOrNull() ?: return null
            val segmentId = parts[2].toLongOrNull() ?: return null
            val speaker = parts[3].toIntOrNull() ?: return null
            return Correction(noteId, segmentId, speaker, parts[4].split(PIECE))
        }
    }
}

/** This phone's [Drafts], or null in previews and tests without an app (nothing is kept then). */
@androidx.compose.runtime.Composable
fun rememberDrafts(): Drafts? {
    val context = androidx.compose.ui.platform.LocalContext.current
    return androidx.compose.runtime.remember(context) { runCatching { Drafts.of(context) }.getOrNull() }
}
