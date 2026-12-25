package app.trace.android.screenshots

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Decision 970: a bill photographed at an angle still has every item next to its own price. */
class PhotoTiltTest {

    private val bill = listOf(
        listOf("सामान", "मात्रा", "दर", "राशि"),
        listOf("बासमती चावल", "5 किलो", "96", "480"),
        listOf("अरहर दाल", "2 किलो", "142", "284"),
        listOf("चीनी", "3 किलो", "44", "132"),
        listOf("सरसों तेल", "1 लीटर", "178", "178"),
        listOf("आटा", "10 किलो", "38", "380"),
        listOf("हल्दी पाउडर", "200 ग्राम", "65", "65"),
        listOf("चाय पत्ती", "500 ग्राम", "260", "260"),
    )
    private val readRight = bill.joinToString("\n") { it.joinToString("  ") }

    /** A phone above the page, in degrees: turned like a steering wheel, tipped to the side, tipped forwards. */
    private class Phone(turned: Double, sideways: Double = 0.0, forwards: Double = 0.0, private val shake: Random? = null) {
        private val r = turned * PI / 180
        private val s = sideways * PI / 180
        private val f = forwards * PI / 180

        /** Where a point of the page (0..1 across, 0..1.3 down) lands in a picture 3,000 pixels wide. */
        private fun point(across: Double, down: Double, blur: Double): OcrPoint {
            val x = (across - 0.5) * cos(s)
            val far = -(across - 0.5) * sin(s)
            val y = (down - 0.65) * cos(f) - far * sin(f)
            val scale = 2700 / (1.1 + (down - 0.65) * sin(f) + far * cos(f))
            fun shaken() = if (shake == null) 0.0 else shake.nextDouble(-blur, blur)
            return OcrPoint(
                (1500 + scale * (x * cos(r) - y * sin(r)) + shaken()).roundToInt(),
                (2000 + scale * (x * sin(r) + y * cos(r)) + shaken()).roundToInt(),
            )
        }

        /** One line of print, as ML Kit gives it. The reader finds its corners to within 5 % of the letters' height. */
        fun line(text: String, left: Double, top: Double, letters: Double): OcrLine {
            val right = left + text.length * letters * 0.55
            val blur = 2450 * letters * 0.05
            val corners = listOf(point(left, top, blur), point(right, top, blur), point(right, top + letters, blur), point(left, top + letters, blur))
            return OcrLine(text, OcrBox(corners.minOf { it.x }, corners.minOf { it.y }, corners.maxOf { it.x }, corners.maxOf { it.y }), corners)
        }

        /** The bill, each column one block, which is how it came back from the phone. */
        fun columns(rows: List<List<String>>, letters: Double = 0.03, pitch: Double = 0.053, top: Double = 0.3): List<OcrBlock> =
            listOf(0.06, 0.42, 0.68, 0.86).mapIndexed { c, left ->
                OcrBlock(rows.mapIndexed { r, cells -> line(cells[c], left, top + r * pitch, letters) })
            }
    }

    private fun read(blocks: List<OcrBlock>) = OcrLayout.read(emptyList(), blocks)

    @Test
    fun turnedAsInThePhotoThatFailed_everyItemHasItsOwnPrice() {
        val photo = Phone(turned = -3.5).columns(bill) // the right side is higher
        assertEquals(readRight, read(photo))
        assertEquals(readRight, read(Phone(turned = 3.5).columns(bill)))
        // Before, the flour got the next row's price.
        assertNotEquals(readRight, OcrLayout.toText(photo))
    }

    @Test
    fun heldSideways_theRowsFanOut_andStillReadRight() {
        for (sideways in listOf(-12.0, 12.0)) {
            assertEquals(readRight, read(Phone(turned = 0.0, sideways = sideways).columns(bill, pitch = 0.1, top = 0.2)))
        }
    }

    @Test
    fun threeHundredPhotosFromTheHand() {
        val random = Random(970)
        fun angle(most: Double) = random.nextDouble(-most, most)
        val wrong = (1..300).count {
            readRight != read(Phone(angle(8.0), angle(12.0), angle(12.0), shake = random).columns(bill))
        }
        assertEquals("photos with an item beside another's price", 0, wrong)
    }

    @Test
    fun levelText_isLeftAlone() {
        assertNull(PhotoTilt.of(Phone(turned = 0.0).columns(bill)))
        // Boxes without corners say nothing about a lean.
        assertNull(PhotoTilt.of(listOf(OcrBlock(listOf(OcrLine("Total 872", OcrBox(0, 0, 300, 40)))))))
        assertNull(PhotoTilt.of(emptyList()))
    }

    @Test
    fun onItsSideOrUpsideDown_isLeftAlone() {
        for (turned in listOf(90.0, 180.0, -90.0)) assertNull(PhotoTilt.of(Phone(turned).columns(bill)))
    }

    @Test
    fun aLineWithoutCorners_movesWithItsRow() {
        val columns = Phone(turned = -3.5).columns(bill)
        val amounts = OcrBlock(columns.last().lines.map { it.copy(corners = emptyList()) })
        assertEquals(readRight, read(columns.dropLast(1) + amounts))
    }

    @Test
    fun oneLeaningWord_doesNotTurnALevelPage() {
        val stamp = OcrBlock(listOf(Phone(turned = -20.0).line("PAID", 0.3, 0.9, 0.05)))
        val tilt = PhotoTilt.of(Phone(turned = 0.0).columns(bill) + stamp)
        assertNull(tilt)
        assertNotNull(PhotoTilt.of(listOf(stamp)))
    }

    @Test
    fun aSliceOfATallPicture_takesItsCornersAlong() {
        val slice = OcrLayout.slices(1080, 6000)[1]
        val line = OcrLine("a", OcrBox(0, 1000, 400, 1040), listOf(OcrPoint(0, 1000), OcrPoint(400, 1000), OcrPoint(400, 1040), OcrPoint(0, 1040)))
        val placed = OcrLayout.placeSlice(listOf(OcrBlock(listOf(line))), slice).single().lines.single()
        assertEquals(1000 + slice.top, placed.box.top)
        assertEquals(listOf(1000, 1000, 1040, 1040).map { it + slice.top }, placed.corners.map { it.y })
    }
}
