package app.trace.android.chat

import app.trace.android.ask.TurnImage
import app.trace.ai.chat.GeneralChat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The chat while the photo picker is open (decision 932), and pictures in it (decision 930). */
class SavedChatTest {
    private fun done(id: Int, question: String, answer: String, image: String? = null) =
        ChatUiTurn(id, question, answer, ChatPhase.DONE, image = image?.let { TurnImage(it, null) }, withImage = image != null)

    @Test
    fun `draft, turns and picture texts come back`() {
        val state = ChatState(draft = "and the", turns = listOf(done(4, "Hi", "Hello"), done(5, "Total?", "Rs 490", "Total 490"), done(6, "Date?", "8 Dec"), ChatUiTurn(7, "stopped", phase = ChatPhase.STOPPED)))
        val (draft, turns) = SavedChat.restore(SavedChat.of(state))
        assertEquals("and the", draft)
        assertEquals(listOf("Hi", "Total?", "Date?"), turns.map { it.question })
        assertEquals(listOf(1, 2, 3), turns.map { it.id })
        assertEquals("Total 490", turns[1].image?.text)
        assertNull(turns[2].image)
        assertEquals("from the picture on, its text is part of the chat", listOf(false, true, true), turns.map { it.withImage })
        assertTrue(turns.all { it.phase == ChatPhase.DONE })
    }

    @Test
    fun `nothing saved is an empty chat, and a long one keeps its newest turns`() {
        assertEquals("" to emptyList<ChatUiTurn>(), SavedChat.restore(null))
        val saved = SavedChat.of(ChatState(turns = (1..40).map { done(it, "q$it", "x".repeat(3000)) }))
        assertTrue(saved.sumOf { it.length } <= 60_000)
        assertEquals("q40", SavedChat.restore(saved).second.last().question)
    }

    @Test
    fun `the chip says when only the first part is read`() {
        assertFalse(ChatViewModel.imageCut("Total Rs 490"))
        assertTrue(ChatViewModel.imageCut("word ".repeat(3000)))
        assertTrue("room for more than Ask reads", GeneralChat.imageText("word ".repeat(1000)).text.length > 4 * 600)
    }
}
