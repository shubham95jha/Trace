package app.trace.android.screenshots

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrLayoutTest {

    /** A one-line block at (left, top), 400 x 40 px unless said otherwise. */
    private fun block(text: String, left: Int, top: Int, width: Int = 400, height: Int = 40) =
        OcrBlock(listOf(OcrLine(text, OcrBox(left, top, left + width, top + height))))

    private fun texts(blocks: List<OcrBlock>) = blocks.map { it.text }

    @Test
    fun englishFromLatin_hindiFromDevanagari_eachRegionOnce() {
        val latin = listOf(
            block("Meeting at 5 pm", 40, 100),
            block("kal milte hain", 40, 200), // Hinglish (Latin letters): only the Latin model reads it well
            block("Rmw cnzr", 40, 300),      // the Latin model's gibberish for a Hindi line
        )
        val devanagari = listOf(
            block("Meetinq at 5 pm", 42, 102),  // same place, worse reading of English
            block("कल मिलते हैं", 38, 298, width = 410), // the Hindi line, box slightly different
        )
        val merged = OcrLayout.merge(latin, devanagari)
        assertEquals(listOf("कल मिलते हैं", "Meeting at 5 pm", "kal milte hain"), texts(merged))
        assertEquals("Meeting at 5 pm\n\nkal milte hain\n\nकल मिलते हैं", OcrLayout.toText(merged))
    }

    @Test
    fun devanagariModelKeepsLatinTextTheLatinModelMissed() {
        val latin = listOf(block("Hello", 40, 100))
        val devanagari = listOf(block("Hello", 40, 100), block("OTP 4821", 40, 500))
        assertEquals("Hello\n\nOTP 4821", OcrLayout.toText(OcrLayout.merge(latin, devanagari)))
    }

    @Test
    fun mixedBlockWithAnyDevanagariWins() {
        val latin = listOf(OcrBlock(listOf(OcrLine("Price: 500", OcrBox(0, 0, 400, 40)), OcrLine("aqrr", OcrBox(0, 50, 400, 90)))))
        val devanagari = listOf(OcrBlock(listOf(OcrLine("Price: 500", OcrBox(0, 0, 400, 40)), OcrLine("कीमत", OcrBox(0, 50, 400, 90)))))
        assertEquals("Price: 500\nकीमत", OcrLayout.toText(OcrLayout.merge(latin, devanagari)))
    }

    @Test
    fun sameRegion_needsMoreThanHalfOfTheSmallerBox() {
        val a = OcrBox(0, 0, 100, 100)
        assertTrue(OcrLayout.sameRegion(a, OcrBox(10, 10, 110, 110)))   // 81 % overlap
        assertFalse(OcrLayout.sameRegion(a, OcrBox(60, 0, 160, 100)))   // 40 %
        assertTrue(OcrLayout.sameRegion(a, OcrBox(20, 20, 40, 40)))     // small box inside
        assertFalse(OcrLayout.sameRegion(a, OcrBox(0, 0, 0, 0)))        // empty box never matches
    }

    @Test
    fun readingOrder_topToBottom_andSideBySideLeftToRight() {
        val blocks = listOf(
            block("second line", 40, 200),
            block("10:42", 900, 105, width = 100, height = 30), // timestamp to the right of the first message
            block("first message", 40, 100),
            block("bottom", 40, 900),
        )
        assertEquals(listOf("first message", "10:42", "second line", "bottom"), texts(OcrLayout.readingOrder(blocks)))
    }

    @Test
    fun readingOrder_slightlyLowerBlockOnTheLeftStillComesFirstInItsRow() {
        val blocks = listOf(block("right", 600, 100), block("left", 40, 110))
        assertEquals(listOf("left", "right"), texts(OcrLayout.readingOrder(blocks)))
    }

    /** Decision 372: a bill whose columns came back as separate blocks reads row by row, each item with its price. */
    @Test
    fun toText_sideBySideColumnBlocks_readAcrossLineByLine() {
        fun column(left: Int, width: Int, vararg cells: String) =
            OcrBlock(cells.mapIndexed { i, t -> OcrLine(t, OcrBox(left, 300 + i * 60, left + width, 340 + i * 60)) })
        val items = column(40, 400, "Item", "Basmati chawal", "Chini", "Chai patti")
        val amounts = column(800, 150, "Amount", "480", "132", "260")
        val total = block("Total 872", 600, 600, width = 350)
        val title = block("Sharma Kirana Store", 200, 100, width = 600)
        assertEquals(
            "Sharma Kirana Store\n\nItem  Amount\nBasmati chawal  480\nChini  132\nChai patti  260\n\nTotal 872",
            OcrLayout.toText(listOf(amounts, total, items, title)),
        )
        // A message with its time beside it: one line now.
        assertEquals("first message  10:42", OcrLayout.toText(listOf(block("10:42", 900, 105, width = 100, height = 30), block("first message", 40, 100))))
        // One block alone is unchanged: its own lines, in order.
        assertEquals("Item\nBasmati chawal\nChini\nChai patti", OcrLayout.toText(listOf(items)))
    }

    @Test
    fun toText_tidiesSpacesAndDropsEmptyLines() {
        val b = OcrBlock(listOf(OcrLine("  hi  ", OcrBox(0, 0, 10, 10)), OcrLine(" ", OcrBox(0, 10, 10, 20))))
        assertEquals("hi", OcrLayout.toText(listOf(b, block("   ", 0, 100))))
        assertEquals("", OcrLayout.toText(emptyList()))
    }

    @Test
    fun normalScreenshotIsOneSlice() {
        assertEquals(listOf(OcrLayout.Slice(0, 2424, 0, 2424)), OcrLayout.slices(1080, 2424))
    }

    @Test
    fun tallScreenshot_slicesOverlap_ownZonesTileTheImageExactly() {
        val height = 9000
        val slices = OcrLayout.slices(1080, height)
        assertTrue(slices.size > 1)
        assertEquals(0, slices.first().top)
        assertEquals(height, slices.last().bottom)
        assertEquals(0, slices.first().ownTop)
        assertEquals(height, slices.last().ownBottom)
        for ((a, b) in slices.zipWithNext()) {
            assertTrue("slices overlap", b.top < a.bottom)
            assertEquals("own zones meet", a.ownBottom, b.ownTop)
            assertTrue("own zone keeps away from the cut edge", a.ownBottom <= a.bottom - 100 && b.ownTop >= b.top + 100)
        }
        slices.forEach { assertTrue(it.bottom - it.top <= 2160) }
    }

    @Test
    fun lineCutAtASliceEdge_isKeptOnceFromTheSliceThatSawItWhole() {
        val slices = OcrLayout.slices(1080, 6000)
        val (first, second) = slices
        // A real line at y = first.bottom - 60 .. first.bottom - 20, in the overlap.
        val y = first.bottom - 60
        val inFirst = listOf(block("whole line", 40, y - first.top))
        val inSecond = listOf(block("whole line", 40, y - second.top))
        val kept = OcrLayout.placeSlice(inFirst, first) + OcrLayout.placeSlice(inSecond, second)
        assertEquals(1, kept.size)
        assertEquals(y, kept.single().box.top) // moved back into whole-image coordinates
    }
}
