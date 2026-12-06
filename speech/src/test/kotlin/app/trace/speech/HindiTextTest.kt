package app.trace.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HindiTextTest {

    private fun words(s: String) = s.split(" ")

    // ---- whole turns ----

    @Test
    fun eachPieceBecomesASentence() {
        assertEquals("कल बाज़ार चलेंगे। सामान लाना है।", HindiText.format("कल बाज़ार चलेंगे\nसामान लाना है"))
    }

    @Test
    fun aTurnWithoutBreaksIsOneSentence() {
        // Conversations stored before pieces were kept apart: one sentence, a full stop at the end.
        assertEquals("कल बाज़ार चलेंगे सामान लाना है।", HindiText.format("कल बाज़ार चलेंगे सामान लाना है"))
    }

    @Test
    fun emptyPiecesAndBlankTextVanish() {
        assertEquals("ठीक है।", HindiText.format("\n  \nठीक है\n"))
        assertEquals("", HindiText.format("   "))
    }

    @Test
    fun alreadyPunctuatedPieceIsLeftAlone() {
        assertEquals("ठीक है?", HindiText.formatPiece("ठीक है?"))
    }

    // ---- stray marks ----

    @Test
    fun secondVowelSignIsDropped() {
        assertEquals(listOf("तो", "चलो"), HindiText.cleanMarks("तोू चलो"))
    }

    @Test
    fun marksAtTheStartOfAWordAreDropped() {
        assertEquals(listOf("हाँ", "ठीक"), HindiText.cleanMarks("ूँ हाँ ेठीक"))
    }

    @Test
    fun ordinaryWordsAreUntouched() {
        val text = "मैं कहाँ हूँ क्यों नहीं ज़्यादा"
        assertEquals(text.split(" "), HindiText.cleanMarks(text))
    }

    @Test
    fun doubledNasalMarkBecomesOne() {
        assertEquals(listOf("हैं"), HindiText.cleanMarks("हैंं"))
    }

    // ---- times ----

    @Test
    fun hourWithBaje() {
        assertEquals(words("सुबह 10 बजे आना"), HindiText.numbers(words("सुबह दस बजे आना")))
        assertEquals(words("1 बजे"), HindiText.numbers(words("एक बजे")))
    }

    @Test
    fun quarterWordsGiveClockTimes() {
        assertEquals(words("11:30 पे रेडी रहना"), HindiText.numbers(words("साढ़े ग्यारह पे रेडी रहना")))
        assertEquals(words("4:15 बजे"), HindiText.numbers(words("सवा चार बजे")))
        assertEquals(words("6:45 तक"), HindiText.numbers(words("पौने सात तक")))
        assertEquals(words("12:45 बजे"), HindiText.numbers(words("पौने एक बजे")))
    }

    @Test
    fun halfPastOneAndTwo() {
        assertEquals(words("1:30 बजे"), HindiText.numbers(words("डेढ़ बजे")))
        assertEquals(words("2:30 बजे"), HindiText.numbers(words("ढाई बजे")))
    }

    @Test
    fun hoursAndMinutes() {
        assertEquals(words("4:20 आ जाना"), HindiText.numbers(words("चार बजकर बीस मिनट आ जाना")))
    }

    @Test
    fun quantitiesThatLookLikeTimesStayWords() {
        // "साढ़े तीन किलो" is 3.5 kg, "ढाई घंटे" two and a half hours: not clock times.
        assertEquals(words("साढ़े तीन किलो"), HindiText.numbers(words("साढ़े तीन किलो")))
        assertEquals(words("ढाई घंटे लगेंगे"), HindiText.numbers(words("ढाई घंटे लगेंगे")))
        // Not an hour of the clock.
        assertEquals(words("बीस बजे"), HindiText.numbers(words("बीस बजे")))
    }

    // ---- money ----

    @Test
    fun simpleAmounts() {
        assertEquals(words("₹5 का एक"), HindiText.numbers(words("पाँच रूपए का एक")))
        assertEquals(words("₹15 वाले"), HindiText.numbers(words("पंद्रह रुपये वाले")))
        assertEquals(words("₹99"), HindiText.numbers(words("निन्यानवे रुपया")))
    }

    @Test
    fun compoundAmounts() {
        assertEquals(listOf("₹350"), HindiText.numbers(words("तीन सौ पचास रुपये")))
        assertEquals(listOf("₹2500"), HindiText.numbers(words("दो हज़ार पाँच सौ रुपये")))
        assertEquals(listOf("₹150"), HindiText.numbers(words("डेढ़ सौ रुपये")))
        assertEquals(listOf("₹250"), HindiText.numbers(words("ढाई सौ रुपये")))
        assertEquals(listOf("₹350"), HindiText.numbers(words("साढ़े तीन सौ रुपये")))
        assertEquals(listOf("₹125"), HindiText.numbers(words("सवा सौ रुपये")))
        assertEquals(listOf("₹150000"), HindiText.numbers(words("डेढ़ लाख रुपये")))
        assertEquals(listOf("₹100"), HindiText.numbers(words("सौ रुपये")))
        assertEquals(listOf("₹1000"), HindiText.numbers(words("हजार रुपये"))) // without the nukta too
    }

    @Test
    fun spellingVariantsMatch() {
        assertEquals(listOf("₹5"), HindiText.numbers(words("पांच रुपए")))
        assertEquals(listOf("₹15"), HindiText.numbers(words("पन्द्रह रूपये")))
    }

    @Test
    fun numbersWithoutRupeesStayWords() {
        assertEquals(words("दो लोग आएँगे"), HindiText.numbers(words("दो लोग आएँगे")))
        assertEquals(words("पाँच सौ लोग"), HindiText.numbers(words("पाँच सौ लोग")))
    }

    @Test
    fun fractionalRupeesStayWords() {
        assertEquals(words("साढ़े तीन रुपये"), HindiText.numbers(words("साढ़े तीन रुपये")))
    }

    @Test
    fun aRangeIsNotSplitIntoHalves() {
        // "दो तीन सौ रुपये" = two or three hundred: converting "तीन सौ" alone would say ₹300.
        assertEquals(words("दो तीन सौ रुपये"), HindiText.numbers(words("दो तीन सौ रुपये")))
    }

    @Test
    fun amountParserReportsLength() {
        assertEquals(350L to 3, HindiText.amount(words("तीन सौ पचास और"), 0))
        assertNull(HindiText.amount(words("और"), 0))
    }

    // ---- questions ----

    @Test
    fun clearQuestions() {
        assertTrue(HindiText.isQuestion(words("तुम कब आओगे")))
        assertTrue(HindiText.isQuestion(words("खाना खा लिया क्या")))
        assertTrue(HindiText.isQuestion(words("कौन सी स्लाइड में")))
        assertTrue(HindiText.isQuestion(words("ये कितने का है")))
    }

    @Test
    fun statementsAreNotQuestions() {
        assertFalse(HindiText.isQuestion(words("कल बाज़ार चलेंगे")))
        // Question word, but "I don't know when".
        assertFalse(HindiText.isQuestion(words("पता नहीं वो कब आएगा")))
        // Relative clause: "when you say, then".
        assertFalse(HindiText.isQuestion(words("जब तुम कहोगे तब चलेंगे कहाँ")))
        // A long piece that only starts with a question word: probably several sentences.
        assertFalse(HindiText.isQuestion(words("कौन सा काम बाकी है वो देख लो और फिर सामान की लिस्ट बना दो")))
    }

    @Test
    fun questionPieceEndsWithQuestionMark() {
        assertEquals("तुम कब आओगे? मैं 10 बजे आऊँगा।", HindiText.format("तुम कब आओगे\nमैं दस बजे आऊँगा"))
    }

    @Test
    fun romanizedFormattedTextKeepsPunctuationAndDigits() {
        val roman = Romanizer.romanize(HindiText.format("पाँच रुपये दो\nठीक है"))
        assertTrue(roman, roman.startsWith("₹5 "))
        assertTrue(roman, roman.contains(". "))
        assertTrue(roman, roman.endsWith("."))
    }

    // ---- English meetings (Roman letters from Whisper) ----

    @Test
    fun romanPiecesKeepWhisperPunctuationAndDigits() {
        assertEquals(
            "Let's meet at 10:30. Is the report ready? Send it by Friday.",
            HindiText.format("Let's meet at 10:30.\nIs the report ready?\nSend it by Friday"),
        )
    }

    @Test
    fun romanPiecesGetNoHindiRules() {
        // "kya" is a Hindi question word in Devanagari; in Roman letters nothing is guessed.
        assertEquals("theek hai kya.", HindiText.format("theek hai kya"))
        assertEquals("", HindiText.format("  \n "))
    }
}
