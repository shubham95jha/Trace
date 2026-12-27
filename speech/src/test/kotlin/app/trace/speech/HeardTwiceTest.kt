package app.trace.speech

import app.trace.speech.HeardTwice.Stretch
import app.trace.speech.HeardTwice.Word
import org.junit.Assert.assertEquals
import org.junit.Test

class HeardTwiceTest {
    private val me = WindowSpeaker(0, 0)
    private val other = WindowSpeaker(0, 1)
    private val whole = Stretch(0.0, 10.0, me)

    private fun words(vararg w: Triple<Double, String, Double>, from: Stretch = whole) = w.map { (t, s, p) -> Word(t, s, p.toFloat(), from) }
    private fun List<Word>.text() = joinToString(" ") { it.text }

    @Test
    fun `a word only the second pass is sure of is added`() {
        val a = words(Triple(0.0, "kal", 0.9), Triple(1.0, "hai", 0.9))
        val b = words(Triple(0.0, "kal", 0.9), Triple(0.5, "meeting", 0.8), Triple(1.0, "hai", 0.9))
        assertEquals("kal meeting hai", HeardTwice.join(a, b).text())
    }

    @Test
    fun `an unsure extra word is left out, whichever pass wrote it`() {
        val plain = words(Triple(0.0, "kal", 0.9), Triple(1.0, "hai", 0.9))
        val more = words(Triple(0.0, "kal", 0.9), Triple(0.5, "ai", 0.2), Triple(1.0, "hai", 0.9))
        assertEquals("kal hai", HeardTwice.join(plain, more).text())
        assertEquals("kal hai", HeardTwice.join(more, plain).text())
    }

    @Test
    fun `where they differ the surer side stays, and a tie keeps the first pass`() {
        val a = words(Triple(0.0, "do", 0.5), Triple(0.5, "baje", 0.9))
        assertEquals("das baje", HeardTwice.join(a, words(Triple(0.0, "das", 0.7), Triple(0.5, "baje", 0.9))).text())
        assertEquals("do baje", HeardTwice.join(a, words(Triple(0.0, "das", 0.5), Triple(0.5, "baje", 0.9))).text())
    }

    @Test
    fun `an unsure word doesn't spoil what was said after a pause`() {
        val a = words(Triple(0.0, "haan", 0.9))
        val b = words(Triple(0.0, "haan", 0.9), Triple(2.0, "ai", 0.1), Triple(5.0, "theek", 0.9))
        assertEquals("haan theek", HeardTwice.join(a, b).text())
    }

    @Test
    fun `one pass alone, or none`() {
        val b = words(Triple(0.0, "haan", 0.9))
        assertEquals("haan", HeardTwice.join(emptyList(), b).text())
        assertEquals("haan", HeardTwice.join(b, emptyList()).text())
        assertEquals(emptyList<Word>(), HeardTwice.join(emptyList(), emptyList()))
    }

    @Test
    fun `an added reply is a piece of its own speaker, and the pieces don't overlap`() {
        val first = listOf(whole)
        val second = listOf(Stretch(0.0, 2.0, me), Stretch(2.0, 3.0, other), Stretch(3.0, 10.0, me))
        val a = words(Triple(0.5, "kal", 0.9), Triple(3.5, "aana", 0.9))
        val b = words(Triple(0.5, "kal", 0.9), from = second[0]) + words(Triple(2.2, "haan", 0.8), from = second[1]) + words(Triple(3.5, "aana", 0.9), from = second[2])
        val pieces = HeardTwice.pieces(HeardTwice.join(a, b), first, second)
        assertEquals(listOf("kal" to me, "haan" to other, "aana" to me), pieces.map { it.text to it.speaker })
        assertEquals(listOf(listOf(0.9f), listOf(0.8f), listOf(0.9f)), pieces.map { it.scores })
        for ((x, y) in pieces.zipWithNext()) assert(x.end <= y.start) { "${x.end} reaches into ${y.start}" }
    }

    /** The app must be able to check such a line off (CheckedTest). */
    @Test
    fun `words of two speakers at the same moment can leave a piece without length`() {
        val first = listOf(Stretch(0.0, 2.0, me), Stretch(2.0, 3.0, other))
        val row = words(Triple(2.0, "kal", 0.9), from = first[0]) + words(Triple(2.0, "haan", 0.9), from = first[1]) + words(Triple(2.0, "theek", 0.9), from = first[0])
        assert(HeardTwice.pieces(row, first, first).any { it.start == it.end })
    }

    @Test
    fun `a pause both passes cut at stays a cut`() {
        val first = listOf(Stretch(0.0, 2.0, me), Stretch(3.0, 5.0, me))
        val a = words(Triple(0.5, "kal", 0.9), Triple(1.0, "aana", 0.9), from = first[0]) + words(Triple(3.5, "theek", 0.9), from = first[1])
        assertEquals(listOf("kal aana", "theek"), HeardTwice.pieces(HeardTwice.join(a, a), first, first).map { it.text })
    }

    /** Made-up conversations and what scripts/summary-test/twice.py makes of them: the measured rule and the app's are the same. */
    @Test
    fun `gives the same pieces as the script the numbers come from`() {
        val lines = javaClass.getResourceAsStream("/heard-twice.txt")!!.bufferedReader().readLines()
        var cases = 0
        var i = 0
        fun who(s: String) = if (s == "-") null else WindowSpeaker(0, s.toInt())
        while (i < lines.size) {
            i++ // "case"
            val stretches = List(2) { mutableListOf<Stretch>() }
            val heard = List(2) { mutableListOf<Word>() }
            val want = mutableListOf<String>()
            while (i < lines.size && lines[i] != "case") {
                val f = lines[i++].split(" ")
                when (f[0]) {
                    "stretch" -> stretches[f[1].toInt()] += Stretch(f[2].toDouble(), f[3].toDouble(), who(f[4]))
                    "word" -> heard[f[1].toInt()] += Word(f[2].toDouble(), f[3], f[4].toFloat(), stretches[f[1].toInt()][f[5].toInt()])
                    else -> want += f.drop(1).joinToString(" ")
                }
            }
            val got = HeardTwice.pieces(HeardTwice.join(heard[0], heard[1]), stretches[0], stretches[1])
                .map { "%.3f %.3f %s %s".format(java.util.Locale.ROOT, it.start, it.end, it.speaker?.id ?: "-", it.text) }
            assertEquals("case $cases", want, got)
            cases++
        }
        assert(cases > 50) { "only $cases cases" }
    }
}
