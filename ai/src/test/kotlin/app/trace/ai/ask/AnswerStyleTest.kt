package app.trace.ai.ask

import app.trace.ai.ask.QuestionLanguage.ENGLISH
import app.trace.ai.ask.QuestionLanguage.HINGLISH
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnswerStyleTest {

    @Test fun `Roman Hinglish questions are Hinglish, including the one QA saw answered in Devanagari`() {
        assertEquals(HINGLISH, AnswerStyle.languageOf("mujhe market se kya kya laana hai"))
        assertEquals(HINGLISH, AnswerStyle.languageOf("Amit ne paise kab lautane ka bola tha?"))
        assertEquals(HINGLISH, AnswerStyle.languageOf("kitaabon ke baare mein maine kya likha hai"))
        assertEquals(HINGLISH, AnswerStyle.languageOf("Amit kab aayega?"))
    }

    @Test fun `English questions stay English, even with one borrowed Hindi word`() {
        assertEquals(ENGLISH, AnswerStyle.languageOf("What did Kapoor say about the invoice?"))
        assertEquals(ENGLISH, AnswerStyle.languageOf("What is the capital of Australia?"))
        assertEquals(ENGLISH, AnswerStyle.languageOf("When is the meeting with the bank manager kal?"))
        assertEquals(ENGLISH, AnswerStyle.languageOf("Summarize the conversation with Papa"))
    }

    @Test fun `a question with pasted Devanagari still gets a Roman Hinglish answer`() {
        assertEquals(HINGLISH, AnswerStyle.languageOf("Amazon से क्या ऑर्डर करना है?"))
    }

    @Test fun `detail is asked for in English, Hinglish and Hindi`() {
        assertTrue(AnswerStyle.wantsDetail("Explain what we discussed about the wedding"))
        assertTrue(AnswerStyle.wantsDetail("Summarize the conversation with Papa"))
        assertTrue(AnswerStyle.wantsDetail("mujhe market se kya kya laana hai"))
        assertTrue(AnswerStyle.wantsDetail("shaadi ke baare mein sab batao"))
        assertTrue(AnswerStyle.wantsDetail("शादी के बारे में विस्तार से बताओ"))
        assertFalse(AnswerStyle.wantsDetail("When is the dentist appointment?"))
        assertFalse(AnswerStyle.wantsDetail("Amit ne paise kab lautane ka bola tha?"))
    }

    @Test fun `detail raises the note budget and the answer cap, and changes the length rule`() {
        val short = AnswerStyle(ENGLISH, detailed = false)
        val long = AnswerStyle(ENGLISH, detailed = true)
        assertTrue(long.noteBudget > short.noteBudget)
        assertTrue(long.maxAnswerTokens > short.maxAnswerTokens)
        assertTrue(short.lengthRule.contains("1–4 sentences"))
        assertTrue(long.lengthRule.contains("12 sentences"))
    }

    @Test fun `the worst case still fits Gemma's context, with note tokens counted 25 percent high`() {
        val system = SystemPromptSize.SYSTEM_TOKENS_MAX
        val question = 60
        for (detailed in listOf(false, true)) {
            val s = AnswerStyle(HINGLISH, detailed)
            val total = system + s.noteBudget * 5 / 4 + question + s.maxAnswerTokens
            assertTrue("detailed=$detailed uses $total", total <= AnswerStyle.CONTEXT_TOKENS)
        }
    }

    @Test fun `a Devanagari answer is romanized, a Roman one is left alone`() {
        val fake: (String) -> String = { "ROMAN($it)" }
        val devanagari = "आपको दूध और ब्रेड लाना है [2]।"
        assertEquals("ROMAN($devanagari)", AnswerStyle.displayText(devanagari, fake))
        assertEquals("Doodh aur bread [2].", AnswerStyle.displayText("Doodh aur bread [2].", fake))
    }

    @Test fun `a label copied from the prompt to the answer's start is removed`() {
        val same: (String) -> String = { it }
        assertEquals("The meeting is on Monday at 11 [1].", AnswerStyle.displayText("Summary: The meeting is on Monday at 11 [1].", same))
        assertEquals("Mehndi 9th ko hai [1].", AnswerStyle.displayText("Overview written by the app: Mehndi 9th ko hai [1].", same))
        assertEquals("The summary says 10 AM [1].", AnswerStyle.displayText("The summary says 10 AM [1].", same))
    }

    @Test fun `each language has its own instruction line`() {
        assertTrue(HINGLISH.instruction.contains("a-z letters"))
        assertTrue(HINGLISH.instruction.contains("not Devanagari"))
        assertFalse(HINGLISH.instruction.contains("English")) // with it, Gemma answered in English
        assertEquals("Answer in English.", ENGLISH.instruction)
    }
}

/** The system instruction stays under this many tokens (checked in AskPromptTest, counted 25 % high). */
internal object SystemPromptSize {
    const val SYSTEM_TOKENS_MAX = 300
}
