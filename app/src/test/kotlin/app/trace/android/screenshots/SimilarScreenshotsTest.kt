package app.trace.android.screenshots

import app.trace.android.data.Note
import app.trace.android.data.NoteType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decision 377: which screenshots fold under "N similar". */
class SimilarScreenshotsTest {

    private val chat = "Mom: are you coming for dinner tonight\nMe: yes by 8\nMom: get milk and bread on the way\nMe: ok"
    private fun shot(id: Long, minute: Double, text: String = chat, pinned: Boolean = false) = Note(
        id = id, text = text, createdAt = (minute * 60_000).toLong(), type = NoteType.SCREENSHOT,
        imageFile = "shot-$id.webp", pinnedAt = if (pinned) 1L else null,
    )

    @Test
    fun sameScreenWithinTwoMinutes_foldsUnderTheNewest() {
        val groups = SimilarScreenshots.groups(listOf(shot(1, 0.0), shot(2, 1.5), shot(3, 3.0)))
        // 3 is newest; 2 is 1.5 min before it, 1 is 1.5 min before 2: one run, no gap over 2 minutes.
        assertEquals(mapOf(3L to listOf(2L, 1L)), groups.mapValues { (_, v) -> v.map { it.id } })
    }

    @Test
    fun aGapOverTwoMinutes_startsANewGroup() {
        val groups = SimilarScreenshots.groups(listOf(shot(1, 0.0), shot(2, 2.5)))
        assertTrue(groups.isEmpty())
    }

    @Test
    fun differentText_isNotFolded_evenAtTheSameMinute() {
        val other = "Payment of Rs 450 to Sharma Kirana was successful UPI ref 6345"
        assertTrue(SimilarScreenshots.groups(listOf(shot(1, 0.0), shot(2, 0.5, other))).isEmpty())
    }

    @Test
    fun ninetyPercentOfTheWordsIsEnough_lessIsNot() {
        val base = (1..20).joinToString(" ") { "word$it" }
        val twoChanged = base.replace("word19", "x").replace("word20", "y") // 18 of 20 shared = 0.90
        val threeChanged = twoChanged.replace("word18", "z") // 17 of 20 = 0.85
        assertEquals(1, SimilarScreenshots.groups(listOf(shot(1, 0.0, base), shot(2, 1.0, twoChanged))).size)
        assertTrue(SimilarScreenshots.groups(listOf(shot(1, 0.0, base), shot(2, 1.0, threeChanged))).isEmpty())
    }

    @Test
    fun textlessScreenshots_pinnedOnes_andOtherNotes_areNeverFolded() {
        val notes = listOf(
            shot(1, 0.0, ""), shot(2, 0.5, ""),
            shot(3, 10.0), shot(4, 10.5, pinned = true),
            Note(id = 5, text = chat, createdAt = 11 * 60_000L, type = NoteType.TEXT),
        )
        assertTrue(SimilarScreenshots.groups(notes).isEmpty())
    }

    @Test
    fun inputOrderDoesntMatter_andTwoRunsGiveTwoGroups() {
        val other = "Electricity bill November amount due Rs 1240 due date 15 Dec consumer no 4471"
        val notes = listOf(shot(4, 30.5, other), shot(1, 0.0), shot(3, 30.0, other), shot(2, 1.0))
        assertEquals(mapOf(2L to listOf(1L), 4L to listOf(3L)), SimilarScreenshots.groups(notes).mapValues { (_, v) -> v.map { it.id } })
    }
}
