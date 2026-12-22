package app.trace.android.correction

/**
 * The words a fix changes in one line, for the "Always fix this" preview (decision 565): the line as it would
 * read, with the old word struck through and the new one highlighted next to it, so the change is easy to spot.
 *
 * Exact words, split at spaces (punctuation stays with its word); the longest common run of words is kept and
 * the rest is old or new. Lines are a few dozen words, so the plain O(n·m) table is fine.
 * Pure Kotlin, no Android: LineDiffTest.
 */
object LineDiff {

    enum class Kind { SAME, OLD, NEW }

    /** Words of one kind in a row, joined by single spaces. */
    data class Piece(val text: String, val kind: Kind)

    fun pieces(before: String, after: String): List<Piece> {
        val a = before.split(SPACE).filter { it.isNotEmpty() }
        val b = after.split(SPACE).filter { it.isNotEmpty() }
        // lcs[i][j]: longest common run of a[i..] and b[j..].
        val lcs = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in a.indices.reversed()) for (j in b.indices.reversed()) {
            lcs[i][j] = if (a[i] == b[j]) lcs[i + 1][j + 1] + 1 else maxOf(lcs[i + 1][j], lcs[i][j + 1])
        }
        val out = ArrayList<Piece>()
        fun add(word: String, kind: Kind) {
            val last = out.lastOrNull()
            if (last != null && last.kind == kind) out[out.size - 1] = Piece(last.text + " " + word, kind) else out += Piece(word, kind)
        }
        var i = 0
        var j = 0
        val old = ArrayList<String>()
        val new = ArrayList<String>()
        fun flush() {
            old.forEach { add(it, Kind.OLD) }
            new.forEach { add(it, Kind.NEW) }
            old.clear(); new.clear()
        }
        while (i < a.size || j < b.size) {
            when {
                i < a.size && j < b.size && a[i] == b[j] -> { flush(); add(a[i], Kind.SAME); i++; j++ }
                j < b.size && (i == a.size || lcs[i][j + 1] >= lcs[i + 1][j]) -> new += b[j++]
                else -> old += a[i++]
            }
        }
        flush()
        return out
    }

    private val SPACE = Regex("\\s+")
}
