package app.trace.android.ui.detail

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trace.ai.ChunkHit
import app.trace.ai.EmbedKind
import app.trace.ai.SearchTuning
import app.trace.android.MainActivity
import app.trace.android.TraceApplication
import app.trace.android.ai.AiServices
import app.trace.android.conversation.openConversation
import app.trace.android.data.Note
import app.trace.android.data.NoteType
import app.trace.android.errors.ErrorLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

/**
 * "Related" at the bottom of a note or conversation (decision 283): up to three notes close in meaning,
 * found on the phone with the search model (EmbeddingGemma) and the vectors already in vectors.db.
 *
 * How: the note's text (a conversation: its English summary) is embedded once as if it were a search
 * query, then compared with every stored piece of every note, exactly like a meaning search from the
 * search box. Using it as a query means the similarity numbers measured for search on the Pixel
 * (SearchTuning) apply here too.
 *
 * The rules (pure functions, JVM-tested in RelatedNotesTest):
 * - never the note itself (its own pieces are the closest of all and are dropped first);
 * - only notes that still exist and have their text (not deleted, transcript not pending);
 * - a stricter bar than search ([FLOOR]): these show up unasked, under every note, so a wrong one costs
 *   more than a missed one;
 * - within [SearchTuning.RELATIVE_WINDOW] of the best other note, like search;
 * - very short pieces need SearchTuning's higher bar (they are close to everything, decision 136);
 * - at most [LIMIT], best first.
 */
object RelatedNotes {
    const val LIMIT = 3

    /**
     * Minimum similarity for a related note. Search keeps 0.60 because the "Related" search tier is
     * asked for; measured on the Pixel, unrelated notes score up to ~0.73 and relevant ones 0.67–0.85
     * (SearchTuning). 0.72 keeps most relevant ones and drops nearly all unrelated ones. A guess from
     * search's numbers, not yet measured for whole notes: see decision 283's "Revisit if".
     */
    const val FLOOR = 0.72f

    /** How much of a note is embedded: ~250 words. Enough for the gist; keeps it to a fraction of a second. */
    const val MAX_QUERY_CHARS = 1_200

    /** Shorter than this ("ok", "hi") there's no meaning to compare. */
    const val MIN_QUERY_CHARS = 4

    /**
     * The text to look for related notes with, or null when there's none: a voice note still being
     * transcribed, an empty note, or one of a word. A conversation uses its English summary when it has
     * one (shorter, and on topic); otherwise, like every other note, the start of its text.
     */
    fun queryText(note: Note): String? {
        if (note.transcriptPending) return null
        val summary = note.summary?.takeIf { note.type == NoteType.CONVERSATION && it.isNotBlank() }
        val flat = (summary ?: note.text).trim().replace(Regex("\\s+"), " ")
        if (flat.length < MIN_QUERY_CHARS) return null
        if (flat.length <= MAX_QUERY_CHARS) return flat
        val cut = flat.lastIndexOf(' ', MAX_QUERY_CHARS).takeIf { it >= MAX_QUERY_CHARS / 2 } ?: MAX_QUERY_CHARS
        return flat.substring(0, cut)
    }

    /**
     * The related notes from [hits] (the meaning search's pieces, any order), following the rules above.
     * [notes] = every note by id; a hit whose note isn't there (deleted since it was indexed) is skipped.
     */
    fun pick(
        selfId: Long,
        hits: List<ChunkHit>,
        notes: Map<Long, Note>,
        floor: Float = FLOOR,
        window: Float = SearchTuning.RELATIVE_WINDOW,
        limit: Int = LIMIT,
    ): List<Note> {
        val usable = hits.filter { hit ->
            val note = notes[hit.noteId]
            hit.noteId != selfId && hit.score >= floor && note != null && !note.transcriptPending
        }
        val best = usable.maxOfOrNull { it.score } ?: return emptyList()
        return usable
            .filter { it.score >= best - window }
            // Best first; equal scores always in the same order (newer note first, as search does).
            .sortedWith(compareByDescending<ChunkHit> { it.score }.thenByDescending { it.noteId })
            .map { it.noteId }
            .distinct() // a long note has several pieces: listed once, at its best piece
            .take(limit)
            .map { notes.getValue(it) }
    }
}

/**
 * Runs the search for [RelatedNotes] on the phone. Returns nothing (and the section stays hidden) when
 * the search model isn't imported, the note has no text to compare, or anything fails.
 */
class RelatedFinder(private val ai: AiServices, private val debuggable: Boolean) {

    suspend fun find(note: Note): List<Note> {
        val query = RelatedNotes.queryText(note) ?: return emptyList()
        val embedder = ai.embedder.value ?: return emptyList()
        val all = ai.allNotes.value ?: return emptyList()
        return try {
            // embed() runs on a background thread by itself (LiteRtEmbedder), one call at a time.
            val vector = cachedVector(note.id, query) ?: embedder.embed(query, EmbedKind.QUERY).also { store(note.id, query, it) }
            // Comparing with every stored piece takes a few milliseconds: off the main thread too.
            withContext(Dispatchers.Default) {
                // Deep enough that the note's own pieces (a long conversation has dozens, all close to
                // its own summary) can't crowd everything else out before they're dropped.
                val depth = SEARCH_DEPTH + ai.index.chunksOf(note.id).size
                val hits = ai.index.search(vector, depth, SearchTuning.SIMILARITY_FLOOR, window = null, shortChunk = SearchTuning.SHORT_CHUNK_BAR)
                if (debuggable) logScores(note.id, hits)
                RelatedNotes.pick(note.id, hits, all.associateBy { it.id })
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.e(TAG, "Related notes failed; section hidden", t)
            ErrorLog.caught(ErrorLog.Feature.RELATED, t)
            emptyList()
        }
    }

    /**
     * Trace dev only: the best scores, as note ids and numbers (never any text), so FLOOR can be tuned
     * from logcat while the screen itself can't be seen from the PC (FLAG_SECURE).
     */
    private fun logScores(selfId: Long, hits: List<ChunkHit>) {
        val best = hits.filter { it.noteId != selfId }.distinctBy { it.noteId }.take(6)
        Log.d(TAG, "note $selfId: " + best.joinToString { "${it.noteId}=%.3f".format(it.score) } + " (bar ${RelatedNotes.FLOOR})")
    }

    private companion object {
        const val TAG = "TraceRelated"
        const val SEARCH_DEPTH = 30

        // The last few query vectors: going back and forth between notes doesn't embed the same text again.
        private val cache = LinkedHashMap<Pair<Long, String>, FloatArray>()

        @Synchronized fun cachedVector(id: Long, query: String): FloatArray? = cache[id to query]

        @Synchronized fun store(id: Long, query: String, vector: FloatArray) {
            cache[id to query] = vector
            while (cache.size > 8) cache.remove(cache.keys.first())
        }
    }
}

/**
 * The related notes for [note], worked out in the background; empty until they're known (and for
 * good when there are none), so the screen opens as fast as before and the section appears when ready.
 * Looks again when the note's text or summary changes, the search model is imported, or indexing
 * finishes (a note's neighbours may only just have been indexed).
 */
@Composable
fun rememberRelatedNotes(note: Note?): List<Note> {
    val context = LocalContext.current
    val ai = remember { (context.applicationContext as TraceApplication).ai }
    val finder = remember {
        RelatedFinder(ai, debuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0)
    }
    val embedder by ai.embedder.collectAsStateWithLifecycle()
    val progress by ai.progress.collectAsStateWithLifecycle()
    val query = note?.let(RelatedNotes::queryText)
    val related by produceState(emptyList<Note>(), note?.id, query, embedder != null, progress.running) {
        value = if (note == null || query == null || embedder == null) emptyList() else finder.find(note)
    }
    return related
}

/**
 * A request to open a note in the notes screen, from a "Related" row (decision 284). The notes screen
 * (NotesRoute in ui/NotesScreen.kt) watches it, opens that note and clears it. A process-wide value
 * rather than an Intent extra, so MainActivity needs no change, and a note screen inside MainActivity
 * can use it without starting anything.
 */
object OpenNoteRequest {
    val pending = MutableStateFlow<Long?>(null)
}

/**
 * Opens a related note: a conversation on its own screen (on top, so back returns here); any other note
 * in the notes screen, via [OpenNoteRequest]. From a conversation that means going back to the notes
 * screen first ([fromOutsideMain]: Android's "clear top" closes the screens above it).
 */
fun openRelatedNote(context: Context, note: Note, fromOutsideMain: Boolean) {
    if (note.type == NoteType.CONVERSATION) {
        openConversation(context, note.id)
        return
    }
    OpenNoteRequest.pending.value = note.id
    if (fromOutsideMain) {
        context.startActivity(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
    }
}
