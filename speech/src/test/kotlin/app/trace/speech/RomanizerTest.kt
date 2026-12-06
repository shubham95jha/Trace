package app.trace.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Same rules as speech-test/run_test.py's romanize(); expected values from the PC results. */
class RomanizerTest {

    @Test
    fun commonWordsAndSilentA() {
        assertEquals("kya iska svaad accha hai", Romanizer.romanize("क्या इसका स्वाद अच्छा है"))
    }

    @Test
    fun sentenceFromThePcResults() {
        // results/combined-5-voices.md, Speaker 2, IndicConformer romanized on the PC.
        assertEquals(
            "baaba raamdev bole kisi ek varg ki jansankhya vriddhi desh ke lie ghaatak",
            Romanizer.romanize("बाबा रामदेव बोले किसी एक वर्ग की जनसंख्या वृद्धि देश के लिए घातक"),
        )
    }

    @Test
    fun digitsDandaAndLatinUntouched() {
        assertEquals("kal 10 baje meeting. OK", Romanizer.romanize("कल १० बजे meeting। OK"))
    }

    @Test
    fun nukta() {
        assertEquals("zaroor", Romanizer.romanize("ज़रूर"))
    }

    @Test
    fun `an Ask answer keeps its citations, numbers and English words (decision 141)`() {
        val out = Romanizer.romanize("आपको दूध, अंडे और bread लाना है [2], [3]। कुल ५ चीज़ें।")
        assertTrue(out, out.contains("[2], [3]."))
        assertTrue(out, out.contains("bread"))
        assertTrue(out, out.contains(" 5 "))
        assertTrue(out, out.none { it in 'ऀ'..'ॿ' })
    }
}
