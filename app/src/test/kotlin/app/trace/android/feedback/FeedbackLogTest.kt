package app.trace.android.feedback

import app.trace.ai.ask.AskSource
import app.trace.ai.ask.CheckedAnswer
import app.trace.ai.ask.CitationMark
import app.trace.android.ask.AskTurn
import app.trace.android.ask.AskTurns
import app.trace.android.ask.TurnPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FeedbackLogTest {

    @get:Rule val tmp = TemporaryFolder()

    private fun entry(id: String, time: Long, rating: Rating, right: String? = null) = AnswerFeedback(
        id = id, time = time, screen = FeedbackScreen.ASK, question = "aaj kya karna hai?", answer = "• hang clothes [1]",
        citedNoteIds = listOf(139), readNoteIds = listOf(139, 129), path = AnswerFeedback.Path.TASKS, rating = rating,
        rightAnswer = right, app = "0.1.0-dev (1)",
    )

    @Test fun `round trip, Hindi and quotes included`() {
        val e = entry("a", 5, Rating.DOWN, "“hang clothes” और draft\nnew line")
        assertEquals(e, AnswerFeedback.fromJson(e.toJson()))
        assertEquals(e.copy(rightAnswer = null, rating = Rating.UP), AnswerFeedback.fromJson(e.copy(rightAnswer = null, rating = Rating.UP).toJson()))
        assertNull(AnswerFeedback.fromJson("{\"id\":\"cut sho"))
    }

    @Test fun `the newest rating of each answer counts, a taken-back one is gone, clear empties`() {
        val log = FeedbackLog(tmp.newFolder("feedback"))
        assertEquals(emptyList<AnswerFeedback>(), log.entries())
        log.record(entry("a", 1, Rating.UP))
        log.record(entry("b", 2, Rating.DOWN))
        log.record(entry("a", 3, Rating.DOWN, "the right one"))
        log.record(entry("b", 4, Rating.NONE))
        log.file.appendText("{broken line\n")
        assertEquals(listOf(entry("a", 3, Rating.DOWN, "the right one")), log.entries())
        log.clear()
        assertEquals(emptyList<AnswerFeedback>(), log.entries())
    }

    @Test fun `a big file is rewritten with only the newest lines`() {
        val log = FeedbackLog(tmp.newFolder("feedback"))
        val long = "x".repeat(4000)
        repeat(300) { i -> log.record(entry("same", i.toLong(), Rating.UP).copy(answer = long)) }
        log.record(entry("other", 1000, Rating.DOWN))
        assertTrue(log.file.length() < FeedbackLog.COMPACT_BYTES)
        assertEquals(listOf("other", "same"), log.entries().map { it.id })
        assertEquals(299L, log.entries().last().time)
    }

    @Test fun `an Ask turn becomes an entry with its cited and read notes`() {
        val sources = listOf(AskSource(1, 139, "21 Dec", "text", "hang"), AskSource(2, 129, "16 Dec", "text", "drive"))
        val checked = CheckedAnswer("Hang clothes [2].", listOf(CitationMark(2, 13..15)), listOf(2), notFound = false)
        val turn = AskTurn(7, "pending tasks", phase = TurnPhase.DONE, checked = checked, sources = sources, path = "tasks", rating = Rating.DOWN, rightAnswer = "hang clothes")
        val e = AskTurns.feedback(turn, "ask-1-7", 99, "v")!!
        assertEquals(listOf(129L), e.citedNoteIds)
        assertEquals(listOf(139L, 129L), e.readNoteIds)
        assertEquals("Hang clothes [2].", e.answer)
        assertEquals("tasks", e.path)
        assertEquals("hang clothes", e.rightAnswer)
        // "Couldn't find" is rated too; a turn still answering is not.
        val notFound = AskTurn(8, "doctor kab hai", phase = TurnPhase.DONE, message = "I couldn't find anything about that in your notes.", path = AnswerFeedback.Path.NOT_FOUND, rating = Rating.UP)
        assertEquals(AnswerFeedback.Path.NOT_FOUND, AskTurns.feedback(notFound, "x", 1, "v")!!.path)
        assertNull(AskTurns.feedback(AskTurn(9, "q", phase = TurnPhase.ANSWERING), "y", 1, "v"))
        // A 👍 never keeps a right answer typed before.
        assertNull(AskTurns.feedback(turn.copy(rating = Rating.UP), "z", 1, "v")!!.rightAnswer)
    }
}
