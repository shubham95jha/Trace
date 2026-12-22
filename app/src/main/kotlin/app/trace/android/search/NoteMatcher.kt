package app.trace.android.search

import app.trace.android.data.Note

/**
 * Keyword search done in memory, so it can also match loosely (decision 150):
 * a note matches when EVERY search word is found in it, each word either
 *
 * - as typed, anywhere in the text or summary, ignoring case (what the SQL
 *   LIKE search does), or
 * - loosely: its LooseRoman key inside the note's key, which covers Devanagari
 *   ("tamatar" → टमाटर) and spelling variants ("tamatar" → "tamaatar").
 *
 * Per word, so "tamatar 2kg" finds a note with "टमाटर 2kg".
 *
 * Why in memory and not a stored romanized column: no database schema change
 * (another session owns the next version), nothing to migrate or back up, and
 * a personal notes collection fits easily: the keys are cached per note and
 * rebuilt only for notes whose text changed. See decision 151.
 *
 * One instance per notes screen; thread-safe (@Synchronized) because the
 * search runs on a background thread.
 */
class NoteMatcher {

    private class Cached(val searched: String, val key: LooseRoman.Key)

    private val cache = HashMap<Long, Cached>()

    /** The notes in [all] (order kept) that contain every one of [words]. No words = all notes. */
    @Synchronized
    fun search(all: List<Note>, words: List<String>): List<Note> {
        if (words.isEmpty()) return all
        val looseWords = words.map { LooseRoman.key(it).key }
        val result = all.filter { note ->
            val cached = keyOf(note)
            words.indices.all { i ->
                cached.searched.contains(words[i], ignoreCase = true) ||
                    (looseWords[i].isNotBlank() && cached.key.key.contains(looseWords[i]))
            }
        }
        // Forget deleted notes, so the cache never grows past the notes that exist.
        if (cache.size > all.size) {
            val ids = all.mapTo(HashSet()) { it.id }
            cache.keys.retainAll(ids)
        }
        return result
    }

    private fun keyOf(note: Note): Cached {
        val searched = searchedText(note)
        val hit = cache[note.id]
        if (hit != null && hit.searched == searched) return hit
        return Cached(searched, LooseRoman.key(searched)).also { cache[note.id] = it }
    }

    companion object {
        /** The same text the SQL search looks in (KeywordSearch.SEARCHED): text, attached image's text, summary. */
        fun searchedText(note: Note): String = note.text + " " + note.title.orEmpty() + " " + note.imageText.orEmpty() + " " + note.summary.orEmpty()
    }
}
