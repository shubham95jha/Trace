package app.trace.android.screenshots

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Takes the lean out of where a photo's lines are, so that [OcrLayout] can join a row by height (decision 970).
 *
 * A photo is hardly ever quite straight. At 3.5 degrees the right side of a bill is a whole row higher than its left
 * side, and every item got its neighbour's price. Turning everything back by one angle isn't enough: with the phone
 * held a little sideways the rows fan out, climbing at the top of the page and falling at the bottom.
 *
 * So [of] works out from the lines themselves how the rows run, and [level] moves each line to the height where its row
 * crosses the middle of the page. Words and left-to-right positions stay as they are. Pure maths, tested on the PC.
 */
class PhotoTilt private constructor(
    /** The middle of the text, in pixels. */
    private val midX: Double,
    private val midY: Double,
    /** How far the row through the middle goes down for every pixel to the right (minus: up). */
    private val slope: Double,
    /** How much that changes for every pixel further down the page: the fan. */
    private val fan: Double,
) {
    fun level(blocks: List<OcrBlock>): List<OcrBlock> = blocks.map { b -> OcrBlock(b.lines.map(::level)) }

    private fun level(line: OcrLine): OcrLine {
        val bar = bar(line) ?: line.box.run { // no corners: it leans as its neighbours do
            Bar((left + right) / 2.0, (top + bottom) / 2.0, 0.0, width.toDouble(), max(1.0, height - abs(slope) * width))
        }
        // The row's height at the middle, y, is where y + (slope + fan * (y - midY)) * right meets the line itself.
        val right = bar.x - midX
        val y = (bar.y - slope * right + fan * right * midY) / (1 + fan * right)
        val top = (y - bar.height / 2).roundToInt()
        return OcrLine(line.text, line.box.copy(top = top, bottom = top + bar.height.roundToInt()))
    }

    private fun slopeAt(y: Double) = slope + fan * (y - midY)

    /** A line of text as a leaning bar: its middle, how far it goes down per pixel to the right, and its size. */
    private class Bar(val x: Double, val y: Double, val slope: Double, val length: Double, val height: Double) {
        /** About where the bar's row crosses [middle]. */
        fun yAt(middle: Double) = y - slope * (x - middle)
    }

    companion object {
        /** Rows leaning less than this (0.2 degrees) are level: any screenshot. */
        private const val LEVEL = 0.003

        /** Steeper than this (31 degrees), it isn't a page held upright, and its order is left alone. */
        private const val STEEPEST = 0.6

        /** A line that leans this differently from the rest (9 degrees) isn't one of the page's rows. */
        private const val SAME_PAGE = 0.15

        /** How exactly the reader knows where a line's ends are, as a part of the line's height. A guess. */
        private const val NOISE = 0.08

        /** The fan, as the change of slope over one page width: usually within [FAN], never beyond [MOST_FAN]. */
        private const val FAN = 0.15
        private const val MOST_FAN = 1.0

        /** How the rows run in the photo that [blocks] come from. Null: they are level, or it can't be told. */
        fun of(blocks: List<OcrBlock>): PhotoTilt? {
            val lines = blocks.flatMap { it.lines }
            val bars = lines.mapNotNull(::bar)
            val usual = usualSlope(bars) ?: return null
            if (abs(usual) > STEEPEST) return null
            val left = lines.minOf { it.box.left }
            val width = max(1, lines.maxOf { it.box.right } - left).toDouble()
            val midX = left + width / 2
            val midY = (lines.minOf { it.box.top } + lines.maxOf { it.box.bottom }) / 2.0
            // The straight line through (height on the page, slope) that fits best. A long line counts for more than a
            // short word, and without good reason to believe in a fan, the rows are taken as parallel.
            val rows = bars.filter { abs(it.slope - usual) < SAME_PAGE }
            var n = 0.0
            var u = 0.0
            var s = 0.0
            var us = 0.0
            var uu = 1 / (FAN * FAN)
            for (row in rows) {
                val weight = (row.length / row.height / NOISE).let { it * it }
                val height = (row.yAt(midX) - midY) / width
                n += weight
                u += weight * height
                s += weight * row.slope
                us += weight * height * row.slope
                uu += weight * height * height
            }
            val fan = ((n * us - u * s) / (n * uu - u * u)).coerceIn(-MOST_FAN, MOST_FAN)
            val tilt = PhotoTilt(midX, midY, (s - u * fan) / n, fan / width)
            return tilt.takeIf { rows.any { row -> abs(tilt.slopeAt(row.yAt(midX))) > LEVEL } }
        }

        /** The slope in the middle when all lines are sorted by slope, long lines counting for more. */
        private fun usualSlope(bars: List<Bar>): Double? {
            var left = bars.sumOf { it.length } / 2
            return bars.sortedBy { it.slope }.firstOrNull { left -= it.length; left <= 0 }?.slope
        }

        /** Null: the corners aren't known, or the text is upside down or on its side. */
        private fun bar(line: OcrLine): Bar? {
            if (line.corners.size != 4) return null
            val (topLeft, topRight, bottomRight, bottomLeft) = line.corners
            val length = (topRight.x + bottomRight.x - topLeft.x - bottomLeft.x) / 2.0
            if (length <= 0) return null
            return Bar(
                x = line.corners.sumOf { it.x } / 4.0,
                y = line.corners.sumOf { it.y } / 4.0,
                slope = (topRight.y + bottomRight.y - topLeft.y - bottomLeft.y) / 2.0 / length,
                length = length,
                height = max(1.0, (topLeft.to(bottomLeft) + topRight.to(bottomRight)) / 2),
            )
        }

        private fun OcrPoint.to(other: OcrPoint) = hypot((other.x - x).toDouble(), (other.y - y).toDouble())
    }
}
