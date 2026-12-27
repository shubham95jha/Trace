package app.trace.android.correction

import app.trace.android.conversation.ConversationText
import app.trace.android.conversation.CorrectingText
import app.trace.android.data.ConversationSegment
import app.trace.android.data.CorrectionEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which lines are checked, and where correcting goes on (decisions 910-912). All lines are made up. */
class CheckedTest {

    private fun line(id: Long, text: String = "kal milte hain", from: Long = id * 10_000, to: Long = from + 8_000) =
        ConversationSegment(id = id, noteId = 1, startMs = from, endMs = to, speaker = 1, text = text)

    private fun ConversationSegment.yours(text: String) = copy(correctedText = text, correctedBy = ConversationSegment.BY_YOU)

    private var clock = 0L
    private fun event(s: ConversationSegment, before: String, after: String) =
        CorrectionEvent(id = ++clock, noteId = s.noteId, startMs = s.startMs, endMs = s.endMs, modelText = s.text, beforeText = before, afterText = after, createdAt = clock)
    private fun right(s: ConversationSegment) = event(s, shown(s), shown(s))

    private fun shown(s: ConversationSegment) = ConversationText.romanLine(s)
    private fun checked(lines: List<ConversationSegment>, vararg events: CorrectionEvent) = Checked.of(lines, events.toList(), ::shown)

    private val lines = (0L..4L).map { line(it) }

    @Test
    fun `a corrected line and a line said to be right are checked`() {
        val now = listOf(lines[0].yours("kal milenge"), lines[1], lines[2])
        assertEquals(setOf(0L, 1L), checked(now, right(lines[1])))
    }

    @Test
    fun `a line changed or undone after the check isn't checked any more`() {
        assertEquals(emptySet<Long>(), checked(listOf(lines[1]), right(lines[1]), event(lines[1], "kal milenge", shown(lines[1]))))
        val changed = lines[1].copy(correctedText = "parso milte hain", correctedBy = ConversationSegment.BY_FIX_LIST)
        assertEquals(emptySet<Long>(), checked(listOf(changed), right(lines[1])))
    }

    @Test
    fun `new lines of the same stretch stay checked, others don't`() {
        val again = listOf(line(11, from = 10_200, to = 18_300), line(12, from = 20_000, to = 23_000), line(13, from = 23_000, to = 28_000))
        assertEquals(setOf(11L), checked(again, right(lines[1]), right(lines[2])))
    }

    /** Hearing twice can give such a line (HeardTwiceTest). */
    @Test
    fun `a line without any length can be checked too`() {
        val short = line(1, "haan", from = 10_000, to = 10_000)
        assertEquals(setOf(1L), checked(listOf(short), right(short)))
    }

    @Test
    fun `a check teaches no fix`() {
        val e = right(lines[1])
        assertTrue(Checked.isCheck(e))
        assertEquals(emptyList<LineCorrection.Learned>(), LineCorrection.learned(e.beforeText, e.afterText))
    }

    @Test
    fun `transcribed again, a right line keeps its words`() {
        val old = listOf(lines[1], lines[2], lines[3].yours("haan"))
        val new = listOf(line(21, "kal pilte hain", from = 10_000), line(22, from = 20_000), line(23, "han", from = 30_000))
        val out = Checked.carryOver(old, setOf(1, 2, 3), new, ::shown)
        assertEquals(shown(lines[1]), out[0].correctedText)
        assertEquals(ConversationSegment.BY_YOU, out[0].correctedBy)
        assertNull("the model writes the same: no correction needed", out[1].correctedText)
        assertNull("your corrections are LineCorrection's to carry", out[2].correctedText)
        assertEquals(new, Checked.carryOver(old, emptySet(), new, ::shown))
    }

    @Test
    fun `the fix list leaves a right line alone`() {
        val fix = app.trace.android.data.Fix(id = 1, fromKey = WordAlign.key("milte"), fromText = "milte", toText = "chalte", mode = app.trace.android.data.Fix.ALWAYS, createdAt = 0)
        val changed = LineCorrection.fixListChanges(lines, listOf(fix), checked = setOf(1L), roman = ::shown).map { it.first }
        assertEquals(listOf(0L, 2L, 3L, 4L), changed)
    }

    @Test
    fun `it starts at the first line not checked, or from where you chose`() {
        assertEquals(2L, Checked.start(lines, setOf(0, 1, 3))?.id)
        assertEquals(4L, Checked.start(lines, setOf(0, 1, 3), fromMs = 30_000)?.id)
        assertEquals("nothing left there: back to what was skipped", 2L, Checked.start(lines, setOf(0, 1, 3, 4), fromMs = 30_000)?.id)
        assertNull(Checked.start(lines, lines.map { it.id }.toSet()))
    }

    @Test
    fun `next goes over checked lines and ends, previous goes back one`() {
        assertEquals(3L, Checked.next(lines, setOf(2), lines[1])?.id)
        assertNull(Checked.next(lines, setOf(4), lines[3]))
        assertEquals(1L, Checked.previous(lines, lines[2])?.id)
        assertNull(Checked.previous(lines, lines[0]))
    }

    @Test
    fun `how far you are`() {
        fun at(checked: Set<Long>, current: ConversationSegment?) = CorrectingText.progress(Checked.stretchBefore(lines, checked, current))
        assertEquals("Checked to 0:28", at(setOf(0, 1, 2), lines[3]))
        assertEquals("Checked 0:20 to 0:38", at(setOf(2, 3), lines[4]))
        assertEquals("Correct line by line", at(emptySet(), lines[0]))
        assertEquals("a skipped line before", "Correct line by line", at(setOf(0), lines[2]))
        assertEquals("Checked to 0:48", at(setOf(0, 1, 2, 3, 4), null))
    }

    @Test
    fun `the button and the end say what's left`() {
        assertEquals("Correct line by line", CorrectingText.button(null, false, lines[0]))
        assertEquals("Go on correcting · checked to 0:18", CorrectingText.button(0L..18_000L, true, lines[2]))
        assertEquals("Go on correcting at 0:00", CorrectingText.button(null, true, lines[0]))
        assertEquals("Every line is checked", CorrectingText.button(0L..48_000L, true, null))
        assertEquals("That was the last line. 2 lines aren't checked yet.", CorrectingText.end(2))
    }
}
