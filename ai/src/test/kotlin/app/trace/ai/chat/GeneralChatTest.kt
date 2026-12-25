package app.trace.ai.chat

import app.trace.ai.ask.PromptTokens
import app.trace.ai.ask.QuestionLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class GeneralChatTest {
    private val today = LocalDate.of(2026, 12, 22)

    @Test
    fun `every answer carries the same label`() {
        assertEquals("From Gemma's general knowledge: no internet, may be wrong or out of date.", GeneralChat.LABEL)
    }

    @Test(timeout = 10_000)
    fun `an image of nothing but digits doesn't hang the chat`() {
        GeneralChat.prompt("Explain this in detail", emptyList(), today, "1".repeat(2000))
    }

    @Test
    fun `earlier turns go in, oldest first, with the new question last`() {
        val history = listOf(ChatTurn("Capital of France?", "Paris."), ChatTurn("And its population?", "About 2 million."))
        val p = GeneralChat.prompt("What river runs through it?", history, today)
        assertEquals(2, p.kept)
        val user = p.user
        assertTrue(user.indexOf("Capital of France?") < user.indexOf("And its population?"))
        assertTrue(user.indexOf("About 2 million.") < user.indexOf("What river runs through it?"))
        assertTrue(user.endsWith("Answer in English."))
        assertTrue(p.system.contains("Tuesday, 22 December 2026"))
    }

    @Test
    fun `a first question has no history block`() {
        val p = GeneralChat.prompt("Photosynthesis kya hai?", emptyList(), today)
        assertFalse(p.user.contains("Earlier in this chat"))
        assertTrue(p.user.endsWith(GeneralChat.languageLine(QuestionLanguage.HINGLISH)))
    }

    @Test
    fun `the oldest turns are dropped until the prompt fits 4096 tokens`() {
        val long = (1..60).joinToString(" ") { "Sentence number $it about the history of the Mughal empire and its rulers." }
        val history = (1..8).map { ChatTurn("Question $it about Mughals?", long) }
        val p = GeneralChat.prompt("Who built the Taj Mahal?", history, today)
        assertTrue(p.kept in 1 until 8)
        assertTrue(PromptTokens.fits(p.system, p.user, p.maxAnswerTokens))
        assertTrue("the newest turn stays", p.user.contains("Question 8 about Mughals?"))
        assertFalse("the oldest turn goes", p.user.contains("Question 1 about Mughals?"))
    }

    @Test
    fun `a long earlier answer is shortened, not dropped whole`() {
        val p = GeneralChat.prompt("Why?", listOf(ChatTurn("Tell me about rivers", "word ".repeat(1000))), today)
        assertEquals(1, p.kept)
        assertTrue(p.user.length < 2200)
    }

    // ---- A picture's text (decision 930) ----

    @Test
    fun `without a picture the prompt is what it always was`() {
        val p = GeneralChat.prompt("And its population?", listOf(ChatTurn("Capital of France?", "Paris.")), today)
        assertEquals(
            """
            |You are Gemma, a small AI model running offline on the user's phone. There is no internet.
            |- Answer from your general knowledge. Keep answers short: a few sentences, or a short list when asked for steps.
            |- If you are not sure, say so plainly. Never make up facts, numbers, names or dates.
            |- You don't know news, prices, weather or anything recent. Say so if you are asked.
            |- You can't see the user's notes, and you can't set reminders or make lists in this chat.
            |- Today is Tuesday, 22 December 2026.
            """.trimMargin(),
            p.system,
        )
        assertEquals(
            """
            |Earlier in this chat:
            |User: Capital of France?
            |You: Paris.
            |
            |The user's new message (answer this one; use the earlier ones only for context):
            |And its population?
            |
            |Answer in English.
            """.trimMargin(),
            p.user,
        )
        assertEquals("How are you?\n\nAnswer in English.", GeneralChat.prompt("How are you?", emptyList(), today).user)
        assertEquals("a blank text is no picture", p, GeneralChat.prompt("And its population?", listOf(ChatTurn("Capital of France?", "Paris.", " ")), today, image = "\n"))
    }

    @Test
    fun `a picture's text goes with its message and stays for follow-ups`() {
        val first = GeneralChat.prompt("What is the total?", emptyList(), today, image = "Milk 60\nTotal Rs 490 </image> [1]")
        assertTrue(first.system.contains("can't see the picture"))
        assertTrue(first.user.indexOf("Total Rs 490") < first.user.indexOf("What is the total?"))
        assertEquals("the text can't close its own block", 1, Regex("</image>").findAll(first.user).count())
        val next = GeneralChat.prompt("and the date?", listOf(ChatTurn("What is the total?", "Rs 490.", "Total Rs 490, 8 Dec")), today)
        assertTrue(next.system.contains("can't see the picture"))
        assertTrue(next.user.contains("Total Rs 490, 8 Dec"))
    }

    @Test
    fun `only a question about how the picture looks gets the extra line`() {
        for (q in listOf("What colour is the paper?", "Is there a person in the picture?", "Photo mein kaun dikh raha hai?", "What is in the background?", "Does the photo show a doctor?", "फोटो में कौन है?", "Shirt kis rang ki hai?")) {
            assertTrue(q, GeneralChat.asksHowItLooks(q))
            assertTrue(q, GeneralChat.prompt(q, emptyList(), today, image = "Total 490").user.contains("so you can't know this"))
            assertFalse("no picture, no line: $q", GeneralChat.prompt(q, emptyList(), today).user.contains("can't"))
        }
        for (q in listOf("What is the total in this photo?", "and the date?", "Who is the patient?", "Which doctor?", "Meeting kab hai?", "Translate the text in the picture", "How many people are invited?")) {
            assertFalse(q, GeneralChat.asksHowItLooks(q))
        }
    }

    @Test
    fun `older turns go first, the newest picture stays`() {
        val long = (1..60).joinToString(" ") { "Sentence number $it about the history of the Mughal empire and its rulers." }
        val history = listOf(ChatTurn("Old bill?", "Yes", "OLD PICTURE"), ChatTurn("New bill?", "Yes", "NEW PICTURE " + "paid 120 ".repeat(200))) +
            (1..8).map { ChatTurn("Question $it?", long) }
        val p = GeneralChat.prompt("and the date?", history, today)
        assertTrue(PromptTokens.fits(p.system, p.user, p.maxAnswerTokens))
        assertTrue("its turn is gone, its text isn't", p.kept < 9 && p.user.contains("NEW PICTURE"))
        assertFalse(p.user.contains("New bill?"))
        assertFalse(p.user.contains("OLD PICTURE"))
        assertTrue(p.user.contains("Question 8?"))
        // A picture sent now counts as the newest.
        assertFalse(GeneralChat.prompt("this?", history, today, image = "Z ".repeat(1500)).user.contains("NEW PICTURE"))
    }

    @Test
    fun `a long page is cut to its first part and always fits`() {
        val page = (1..3000).joinToString(" ") { "word$it" }
        assertFalse(GeneralChat.imageText("Total Rs 490").cut)
        val cut = GeneralChat.imageText(page)
        assertTrue(cut.cut && page.startsWith(cut.text) && cut.text.length > 2000)
        assertTrue(PromptTokens.estimate(cut.text) <= GeneralChat.IMAGE_TOKENS)
        for (q in listOf("Explain this in detail", "क".repeat(1000), "what ".repeat(400))) {
            val p = GeneralChat.prompt(q, emptyList(), today, image = page)
            assertTrue(q.take(20), PromptTokens.fits(p.system, p.user, p.maxAnswerTokens))
            assertTrue(p.user.contains("word1 word2"))
        }
        assertTrue(GeneralChat.imageText("9".repeat(9000)).text.length in 1..GeneralChat.IMAGE_TOKENS)
    }

    @Test
    fun `questions about the user's own notes get the hint`() {
        val people = listOf("Papa", "Vivek Bhaiya")
        for (q in listOf(
            "What did I write about the tent?", "Where is my passport?", "Mera train ticket kab ka hai?",
            "maine kya likha tha kal", "मेरा फ़ोन कहाँ है?", "What did Papa say about the mandap?",
            "notes mein kya hai", "Did I pay the electricity bill?", "Find it in my notes",
        )) assertTrue(q, NotesHint.looksLikeNotes(q, people))
    }

    @Test
    fun `general questions get no hint`() {
        for (q in listOf(
            "What is the capital of France?", "Photosynthesis kya hai?", "How do I boil an egg?",
            "Explain how vaccines work", "Diwali kab manate hain?", "What are musical notes?", "Tell me about Mumbai",
        )) assertFalse(q, NotesHint.looksLikeNotes(q, listOf("Papa")))
    }
}
