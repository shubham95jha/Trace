package app.trace.android.ask

import android.content.Context
import android.content.Intent
import app.trace.android.data.Note
import app.trace.android.ui.hashtags

/**
 * "Ask about these" (decisions 465-467): Ask limited to a set of notes, either the notes a search showed
 * ([ids]) or every note with one #tag ([tag], looked up again at each question, so a note tagged meanwhile
 * counts). Gemma then reads and cites only notes from that set. Pure apart from the Intent helpers:
 * AskScopeTest checks [allowed] and the words.
 */
data class AskScope(val ids: Set<Long>? = null, val tag: String? = null) {

    /** The notes of [notes] inside this scope. */
    fun allowed(notes: List<Note>): Set<Long> = when {
        tag != null -> notes.filter { n -> hashtags(n.text + "\n" + n.imageText.orEmpty(), max = 50).any { it.equals(tag, ignoreCase = true) } }.map { it.id }.toSet()
        ids != null -> notes.map { it.id }.filter { it in ids }.toSet()
        else -> notes.map { it.id }.toSet()
    }

    /** The line above the chat ("Asking only the 12 notes from your search"). */
    val label: String
        get() = when {
            tag != null -> "Asking only notes tagged #$tag"
            ids != null && ids.size == 1 -> "Asking only the note from your search"
            ids != null -> "Asking only the ${ids.size} notes from your search"
            else -> "Asking all your notes"
        }

    /** Said instead of an answer when the set has nothing to read. */
    val emptyMessage: String
        get() = if (tag != null) "No notes are tagged #$tag yet, so there is nothing to ask." else "None of these notes has text to ask about."

    /** Said when the set has notes but none is about the question (no model call, as with all notes). */
    val notFoundMessage: String
        get() = if (tag != null) "I couldn't find anything about that in your #$tag notes." else "I couldn't find anything about that in these notes."

    companion object {
        /** At most this many ids travel in the Intent (≈ 16 KB); a bigger search is cut to its first ones. */
        const val MAX_IDS = 2_000
    }
}

private const val EXTRA_SCOPE_IDS = "scopeIds"
private const val EXTRA_SCOPE_TAG = "scopeTag"

/** Ask about the notes a search showed (decision 465). */
fun openAskNotes(context: Context, ids: List<Long>) {
    context.startActivity(Intent(context, AskActivity::class.java).putExtra(EXTRA_SCOPE_IDS, ids.take(AskScope.MAX_IDS).toLongArray()))
}

/** Ask about every note tagged #[tag] (decision 466). */
fun openAskTag(context: Context, tag: String) {
    context.startActivity(Intent(context, AskActivity::class.java).putExtra(EXTRA_SCOPE_TAG, tag))
}

/** The scope an Ask screen was opened with, or null for all notes. */
internal fun scopeFrom(intent: Intent): AskScope? {
    intent.getStringExtra(EXTRA_SCOPE_TAG)?.let { return AskScope(tag = it) }
    intent.getLongArrayExtra(EXTRA_SCOPE_IDS)?.let { return AskScope(ids = it.toSet()) }
    return null
}

/** The tag when the search box holds exactly one #tag ("#career", "  #Career "), else null. */
fun askTag(searchText: String?): String? {
    val text = searchText?.trim().orEmpty()
    if (!text.startsWith("#") || text.any { it.isWhitespace() }) return null
    return hashtags(text, max = 1).singleOrNull()?.takeIf { "#$it".equals(text, ignoreCase = true) }
}
