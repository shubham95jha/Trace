package app.trace.ai

import android.util.Log
import app.trace.ai.db.ChunkDao
import app.trace.ai.db.ChunkEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.yield

/** What the indexer needs from a note: no Room entity from the app leaks in here. */
data class IndexableNote(val id: Long, val text: String, val createdAt: Long)

/** Indexing progress, for a status line ("Indexing 120 of 5,000 notes"). */
data class IndexProgress(val done: Int = 0, val total: Int = 0) {
    val running: Boolean get() = done < total
}

/**
 * Keeps vectors.db and the in-memory [VectorIndex] in step with the notes
 * (decision 103). The app calls [sync] with the full notes list whenever it
 * changes (Room re-emits the list after every write), and the indexer works
 * out the difference itself:
 *
 * - notes that are gone → their chunks are removed;
 * - notes that are new, whose text changed (fingerprint differs) or that were
 *   embedded by another model → (re-)embedded, newest first, so what you just
 *   wrote is searchable first.
 *
 * Deriving the work from the list, instead of hooking every place that writes a
 * note (typing, editing, transcripts, conversations, restore, undo), means no
 * write path can be forgotten. It is a few hash comparisons per change, cheap
 * even for thousands of notes.
 */
class NoteIndexer(
    private val dao: ChunkDao,
    private val index: VectorIndex,
    private val maxTokensPerChunk: Int = Chunker.DEFAULT_MAX_TOKENS,
) {
    private val _progress = MutableStateFlow(IndexProgress())
    val progress: StateFlow<IndexProgress> = _progress.asStateFlow()

    private var loaded = false

    /** Loads every stored vector into memory (once). */
    suspend fun loadIndex(modelTag: String) {
        if (loaded) return
        val rows = dao.all().filter { it.model == modelTag }
        index.clear()
        rows.groupBy { it.noteId }.forEach { (noteId, chunks) ->
            index.put(noteId, chunks.sortedBy { it.ordinal }.map { it.toIndexed() })
        }
        loaded = true
        Log.i(TAG, "Loaded ${rows.size} vectors of ${index.noteCount()} notes")
    }

    /**
     * Brings the index up to date with [notes] using [embedder]. Safe to cancel
     * at any point (a newer notes list arriving cancels the older run): each
     * note's chunks are swapped in one transaction, so nothing is half-written,
     * and the next run continues where this one stopped.
     *
     * [beforeEachNote] runs before every embedding, e.g. to wait while Gemma is
     * answering (decision 107).
     */
    suspend fun sync(notes: List<IndexableNote>, embedder: Embedder, beforeEachNote: suspend () -> Unit = {}) {
        loadIndex(embedder.modelTag)
        val stored = dao.versions().groupBy { it.noteId }
        val current = notes.associateBy { it.id }

        // 1. Remove what no longer matches a note: deleted notes, old model, old text.
        val stale = stored.filter { (noteId, versions) ->
            val note = current[noteId]
            note == null || versions.any { it.model != embedder.modelTag || it.textHash != fingerprint(note.text) }
        }.keys.toList()
        if (stale.isNotEmpty()) {
            stale.chunked(500).forEach { dao.deleteNotes(it) } // SQLite limits the number of ? in one query
            stale.forEach(index::remove)
        }

        // 2. Embed what is missing, newest first.
        val upToDate = stored.keys - stale.toSet()
        val todo = notes
            .filter { it.id !in upToDate && it.text.isNotBlank() }
            .sortedByDescending { it.createdAt }
        _progress.value = IndexProgress(0, todo.size)
        for ((i, note) in todo.withIndex()) {
            beforeEachNote()
            yield() // a cancellation point between notes
            embedNote(note, embedder)
            _progress.value = IndexProgress(i + 1, todo.size)
        }
    }

    private suspend fun embedNote(note: IndexableNote, embedder: Embedder) {
        val hash = fingerprint(note.text)
        val chunks = Chunker.chunk(note.text, maxTokensPerChunk)
        val rows = chunks.map { chunk ->
            val vector = embedder.embed(chunk.textOf(note.text), EmbedKind.DOCUMENT)
            ChunkEntity(
                noteId = note.id,
                ordinal = chunk.ordinal,
                startChar = chunk.start,
                endChar = chunk.end,
                embedding = Vectors.toBytes(vector),
                model = embedder.modelTag,
                textHash = hash,
            )
        }
        dao.replace(note.id, rows)
        index.put(note.id, rows.map { it.toIndexed() })
    }

    private fun ChunkEntity.toIndexed() = IndexedChunk(noteId, ordinal, startChar, endChar, Vectors.fromBytes(embedding))

    companion object {
        private const val TAG = "TraceAi"

        /**
         * FNV-1a, 64 bits, over the text's UTF-16 characters: a fast fingerprint
         * that changes when any character changes. (Not for security; only "is
         * this still the text we embedded?")
         */
        fun fingerprint(text: String): Long {
            var hash = -0x340d631b7bdddcdbL // 14695981039346656037, the FNV offset basis
            for (c in text) {
                hash = hash xor c.code.toLong()
                hash *= 0x100000001b3L // the FNV prime
            }
            return hash
        }
    }
}
