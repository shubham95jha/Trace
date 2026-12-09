package app.trace.android.screenshots

import app.trace.android.data.Note
import app.trace.android.data.NoteType

/**
 * Near-duplicate screenshots (big idea #6, decision 377): several screenshots of nearly the same screen, taken
 * close together (scrolling a chat, retrying a payment page), clutter the home list. They're grouped: the
 * newest shows, the rest fold under it as "N similar". Nothing is deleted or changed; it's only how the list
 * is drawn. Pure Kotlin: SimilarScreenshotsTest.
 *
 * Two screenshots belong together when
 *  - each was taken at most [WINDOW_MS] after the previous one in the group (a run of screenshots can be
 *    longer than 2 minutes in total, as long as no gap is), and
 *  - at least [MIN_SIMILARITY] of the newest one's words appear in it too (counted with repeats), and both have
 *    at least [MIN_WORDS] words (two photos without text aren't "the same").
 */
object SimilarScreenshots {

    const val WINDOW_MS = 2 * 60 * 1000L
    const val MIN_SIMILARITY = 0.9
    const val MIN_WORDS = 5

    private val WORD = Regex("""[\p{L}\p{M}\p{N}]+""")

    /**
     * For each group's newest screenshot (the one shown), the older ones folded under it, newest first.
     * [notes] may hold any kind of note in any order; pinned notes are never folded (they have their own place).
     */
    fun groups(notes: List<Note>): Map<Long, List<Note>> {
        val shots = notes
            .filter { it.type == NoteType.SCREENSHOT && it.pinnedAt == null }
            .sortedWith(compareByDescending<Note> { it.createdAt }.thenByDescending { it.id })
        val result = LinkedHashMap<Long, List<Note>>()
        var leader: Note? = null
        var leaderWords: Map<String, Int> = emptyMap()
        var last: Note? = null
        var members = mutableListOf<Note>()
        fun flush() {
            val l = leader ?: return
            if (members.isNotEmpty()) result[l.id] = members
        }
        for (shot in shots) {
            val words = wordCounts(shot.text)
            val joins = leader != null && last != null &&
                last.createdAt - shot.createdAt <= WINDOW_MS &&
                similarity(leaderWords, words) >= MIN_SIMILARITY
            if (joins) {
                members += shot
            } else {
                flush()
                leader = shot
                leaderWords = words
                members = mutableListOf()
            }
            last = shot
        }
        flush()
        return result
    }

    /** Words, lower-cased, with how often each occurs. */
    fun wordCounts(text: String): Map<String, Int> =
        WORD.findAll(text.lowercase()).map { it.value }.groupingBy { it }.eachCount()

    /**
     * How much of the two texts is the same, 0 to 1: the words they share (with repeats) over the longer one's
     * word count. 0 when either has fewer than [MIN_WORDS] words.
     */
    fun similarity(a: Map<String, Int>, b: Map<String, Int>): Double {
        val sizeA = a.values.sum()
        val sizeB = b.values.sum()
        if (sizeA < MIN_WORDS || sizeB < MIN_WORDS) return 0.0
        val shared = a.entries.sumOf { (word, n) -> minOf(n, b[word] ?: 0) }
        return shared.toDouble() / maxOf(sizeA, sizeB)
    }
}
