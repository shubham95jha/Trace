package app.trace.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decision 720: what reaches LiteRT-LM never holds a 4-byte character (it aborts on one, decision 685). */
class GemmaTextTest {

    private fun safe(s: String) = GemmaText.forPrompt(s).also { assertTrue("unsafe: $it", GemmaText.isSafe(it)) }

    @Test fun `every character outside the basic plane is handled`() {
        // Every supplementary code point in the emoji, symbol and letter blocks, alone and inside text.
        val ranges = listOf(0x1F000..0x1FAFF, 0x1D400..0x1D7FF, 0xE0000..0xE007F, 0x10000..0x100FF, 0x20000..0x200FF)
        for (r in ranges) for (cp in r) {
            val e = String(Character.toChars(cp))
            safe(e)
            safe("a${e}b")
            safe("$e$e$e")
        }
    }

    @Test fun `common emoji become words, once per run`() {
        assertEquals("Good night beta (laughing)", safe("Good night beta 😂"))
        assertEquals("haha (laughing)", safe("haha 😂😂😂"))
        assertEquals("ok (thumbs up) done", safe("ok 👍done"))
        assertEquals("(folded hands) thanks", safe("🙏 thanks"))
    }

    @Test fun `emoji without a word are dropped`() {
        assertEquals("party ", safe("party 🎈"))
        assertEquals("ab", safe("a🦄b"))
    }

    @Test fun `skin tones stay with their emoji`() {
        assertEquals("nice (thumbs up)", safe("nice 👍🏽"))
        assertEquals("(folded hands)", safe("🙏🏻🙏🏿"))
        assertEquals("", safe("🏽")) // a lone tone
    }

    @Test fun `ZWJ sequences count as one emoji`() {
        assertEquals("family  trip", safe("family 👨‍👩‍👧‍👦 trip"))
        assertEquals("(facepalm)", safe("🤦🏽‍♂️"))
        assertEquals("x", safe("🧑‍❤️‍🧑x"))
        assertFalse(safe("👩🏾‍💻").contains('\u200D'))
    }

    @Test fun `flags become their letters`() {
        assertEquals("trip (flag IN)", safe("trip 🇮🇳"))
        assertEquals("(flag IN) vs (flag GB)", safe("🇮🇳 vs 🇬🇧"))
        assertEquals("x", safe("x🇮")) // half a flag
        assertEquals("", safe("🏴󠁧󠁢󠁥󠁮󠁧󠁿")) // England: a black flag plus tag letters, dropped whole
    }

    @Test fun `fancy letters become plain ones`() {
        assertEquals("Sale 50", safe("𝐒𝐚𝐥𝐞 𝟓𝟎"))
    }

    @Test fun `broken halves of a pair are dropped`() {
        assertEquals("a  b", safe("a \uD83D b"))
        assertEquals("a", safe("a\uDE02"))
    }

    @Test fun `Hindi and basic-plane symbols are untouched`() {
        val hindi = "कल सुबह दूध लाना है, फोन करो ❤️ ✅ ☺ 1️⃣ नमस्ते"
        assertSame(hindi, GemmaText.forPrompt(hindi))
        val mixed = "दूध 😂 लाना"
        assertEquals("दूध (laughing) लाना", safe(mixed))
        assertEquals("Ritu ने कहा (thumbs up) ठीक है", safe("Ritu ने कहा 👍 ठीक है"))
    }
}
