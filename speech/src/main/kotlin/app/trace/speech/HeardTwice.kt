package app.trace.speech

/**
 * A Hindi conversation is heard twice, and where the two disagree the surer words stay (decision 974). Pure Kotlin, no models, so
 * HeardTwiceTest checks every rule on the PC.
 *
 * The first pass cuts at pauses as always. The second has a more sensitive voice detector ([SECOND_THRESHOLD]) and hears every speaker's
 * stretch by itself: it finds words the first one missed, but makes up some of its own. On 54 test calls joining them gave 2 to 5 fewer
 * wrong words per 100. The same rules in Python, for measuring: scripts/summary-test/twice.py.
 */
internal object HeardTwice {
    /** The second pass's detector; the first one's is 0.5. */
    const val SECOND_THRESHOLD = 0.2f

    /** A word surer than this speaks for its side, a less sure one against it. */
    private const val FLOOR = 0.4f

    /** Seconds without a new word in either pass: what comes before and after is compared separately. */
    private const val GAP = 0.8

    /** One word: when it begins (seconds into the recording), how sure the model was, and the stretch it was heard in. */
    data class Word(val start: Double, val text: String, val score: Float, val from: Stretch)

    /** A stretch of one speaker as one pass heard it. */
    class Stretch(val start: Double, val end: Double, val speaker: WindowSpeaker?)

    /** The words of both passes as one row, by time. */
    fun join(first: List<Word>, second: List<Word>): List<Word> {
        val out = mutableListOf<Word>()
        for ((a, b) in chunks(first.sortedBy { it.start }, second.sortedBy { it.start })) joinChunk(a, b, out)
        return out.sortedBy { it.start }
    }

    /**
     * [words] as pieces. Neighbours are one piece if they have the same speaker and one of the passes heard both in one stretch; so a
     * pause both passes cut at stays a cut, and [SpeakerLabels.merge] puts a line break there.
     */
    fun pieces(words: List<Word>, first: List<Stretch>, second: List<Stretch>): List<Piece> {
        class Open(var start: Double, var end: Double, val speaker: WindowSpeaker?, val words: MutableList<Word>)
        fun at(pass: List<Stretch>, time: Double) = pass.indexOfFirst { time in it.start..it.end }
        val out = mutableListOf<Open>()
        var before = -1 to -1
        for (w in words) {
            val here = at(first, w.start) to at(second, w.start)
            val together = (here.first >= 0 && here.first == before.first) || (here.second >= 0 && here.second == before.second)
            val last = out.lastOrNull()
            if (last != null && last.speaker == w.from.speaker && together) {
                last.end = maxOf(last.end, w.from.end)
                last.words += w
            } else {
                out += Open(minOf(w.from.start, w.start), w.from.end, w.from.speaker, mutableListOf(w))
            }
            before = here
        }
        // A word brings the beginning of its whole stretch along; pieces neither jump ahead of the one before nor reach into the next.
        for ((a, b) in out.zipWithNext()) {
            val spoken = a.words.last().start
            b.start = maxOf(b.start, minOf(b.words.first().start, spoken + 0.1))
            a.end = maxOf(spoken, minOf(a.end, b.start))
        }
        return out.map { p -> Piece(p.start, p.end, p.speaker, p.words.joinToString(" ") { it.text }, p.words.map { it.score }) }
    }

    /** Both passes, divided at every moment at which neither has a word beginning for [GAP] seconds. */
    private fun chunks(a: List<Word>, b: List<Word>): List<Pair<List<Word>, List<Word>>> {
        val times = (a + b).map { it.start }.distinct().sorted()
        val edges = times.zipWithNext().filter { (x, y) -> y - x >= GAP }.map { it.second } + Double.MAX_VALUE
        var i = 0
        var j = 0
        return edges.map { edge ->
            val p = i
            val q = j
            while (i < a.size && a[i].start < edge) i++
            while (j < b.size && b[j].start < edge) j++
            a.subList(p, i) to b.subList(q, j)
        }
    }

    /** Lines the words up on the longest run both have in the same order; between two common words the surer side stays, a tie keeps [a]. */
    private fun joinChunk(a: List<Word>, b: List<Word>, out: MutableList<Word>) {
        val common = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in a.indices.reversed()) for (j in b.indices.reversed()) {
            common[i][j] = if (a[i].text == b[j].text) common[i + 1][j + 1] + 1 else maxOf(common[i + 1][j], common[i][j + 1])
        }
        fun worth(words: List<Word>) = words.fold(0f) { sum, w -> sum + (w.score - FLOOR) } // nothing written: 0
        fun surer(x: List<Word>, y: List<Word>) = if (worth(y) > worth(x)) y else x
        var i = 0
        var j = 0
        var p = 0
        var q = 0
        while (i < a.size && j < b.size) {
            when {
                a[i].text == b[j].text -> {
                    out += surer(a.subList(p, i), b.subList(q, j))
                    out += a[i]
                    i++
                    j++
                    p = i
                    q = j
                }
                common[i + 1][j] >= common[i][j + 1] -> i++
                else -> j++
            }
        }
        out += surer(a.subList(p, a.size), b.subList(q, b.size))
    }
}
