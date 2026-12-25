package app.trace.android.screenshots

import kotlin.math.max
import kotlin.math.min

/**
 * A rectangle in image pixels (left/top inclusive, right/bottom exclusive).
 * Our own class rather than android.graphics.Rect, which is an empty stand-in
 * in PC unit tests.
 */
data class OcrBox(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = max(0, right - left)
    val height get() = max(0, bottom - top)
    val area get() = width.toLong() * height
    val centerY get() = (top + bottom) / 2

    fun intersectionArea(other: OcrBox): Long {
        val w = min(right, other.right) - max(left, other.left)
        val h = min(bottom, other.bottom) - max(top, other.top)
        return if (w <= 0 || h <= 0) 0 else w.toLong() * h
    }

    fun shifted(dy: Int) = copy(top = top + dy, bottom = bottom + dy)

    fun union(other: OcrBox) =
        OcrBox(min(left, other.left), min(top, other.top), max(right, other.right), max(bottom, other.bottom))
}

/** A point in image pixels. */
data class OcrPoint(val x: Int, val y: Int)

/**
 * One line of recognised text and where it is. [corners]: the text's own top-left, top-right, bottom-right and
 * bottom-left. On a photo they show how far the line leans, which [box] can't. Empty if not known.
 */
data class OcrLine(val text: String, val box: OcrBox, val corners: List<OcrPoint> = emptyList())

/** A paragraph-like group of lines, as ML Kit returns them ("TextBlock"). */
data class OcrBlock(val lines: List<OcrLine>) {
    /** The smallest box around all lines. */
    val box: OcrBox get() = lines.map { it.box }.reduce(OcrBox::union)
    val text: String get() = lines.joinToString("\n") { it.text }
}

/**
 * Turns what the two ML Kit recognisers saw into one readable text.
 * Pure logic (no Android, no ML Kit), so it is unit-tested on the PC.
 *
 * Why two recognisers: ML Kit has one model per script. The Devanagari model
 * also reads Latin letters, but the Latin model is better at English; neither
 * alone is best for a Hindi + English screenshot (DECISIONS.md #87).
 */
object OcrLayout {

    /**
     * Two boxes are "the same place on the screen" when they overlap by more
     * than half of the smaller one. Both recognisers find the same paragraph
     * with slightly different boxes, so exact equality would never happen.
     */
    private const val SAME_REGION = 0.5

    /** What both recognisers saw, as one readable text; a photo's lean is taken out first (see [PhotoTilt]). */
    fun read(latin: List<OcrBlock>, devanagari: List<OcrBlock>): String {
        val tilt = PhotoTilt.of(latin + devanagari) ?: return toText(merge(latin, devanagari))
        return toText(merge(tilt.level(latin), tilt.level(devanagari)))
    }

    /**
     * Combines both results, keeping each piece of text once:
     *  1. every Devanagari-model block that actually contains Devanagari letters
     *     (the Latin model can only turn those into gibberish);
     *  2. every Latin-model block that isn't in the same place as one of those
     *     (English text: the Latin model's reading is preferred);
     *  3. any other Devanagari-model block found where the Latin model saw
     *     nothing (text the Latin model missed).
     */
    fun merge(latin: List<OcrBlock>, devanagari: List<OcrBlock>): List<OcrBlock> {
        val (hindi, devOther) = devanagari.partition { hasDevanagari(it.text) }
        val kept = hindi.toMutableList()
        latin.filterTo(kept) { block -> hindi.none { sameRegion(it.box, block.box) } }
        devOther.filterTo(kept) { block -> kept.none { sameRegion(it.box, block.box) } }
        return kept
    }

    fun sameRegion(a: OcrBox, b: OcrBox): Boolean {
        val smaller = min(a.area, b.area)
        return smaller > 0 && a.intersectionArea(b) > SAME_REGION * smaller
    }

    /** True if [text] has at least one letter of the Devanagari Unicode block (Hindi, Marathi…). */
    fun hasDevanagari(text: String): Boolean = text.any { it in 'ऀ'..'ॿ' }

    /**
     * Sorts blocks the way a person reads a phone screen: top to bottom, and
     * blocks side by side (vertically overlapping by at least half the shorter
     * one, e.g. a time next to a message) left to right.
     *
     * Deliberately not column-aware: phone screenshots are almost always one
     * column, and in chats "row by row" is also the order things were said.
     */
    fun readingOrder(blocks: List<OcrBlock>): List<OcrBlock> = rows(blocks).flatten()

    /** The blocks in rows (see [readingOrder]), each row left to right. */
    private fun rows(blocks: List<OcrBlock>): List<List<OcrBlock>> {
        val rows = mutableListOf<MutableList<OcrBlock>>()
        for (block in blocks.sortedWith(compareBy({ it.box.top }, { it.box.left }))) {
            val row = rows.lastOrNull()
            if (row != null && sameRow(row.first().box, block.box)) row += block else rows += mutableListOf(block)
        }
        return rows.map { row -> row.sortedBy { it.box.left } }
    }

    private fun sameRow(a: OcrBox, b: OcrBox): Boolean {
        val overlap = min(a.bottom, b.bottom) - max(a.top, b.top)
        val shorter = min(a.height, b.height)
        return shorter > 0 && overlap >= shorter / 2.0
    }

    /**
     * The note's text: blocks in reading order, a blank line between blocks, blank lines and spaces tidied.
     *
     * Blocks side by side (decision 372) are read line by line across: OCR often returns a bill's columns as
     * separate blocks (item names in one, amounts in another), and read block after block the text listed every
     * item, then every amount, so nobody (Gemma included) could tell which price went with which item. Lines at
     * the same height are joined left to right with two spaces: "Chini  3 kilo  44  132".
     */
    fun toText(blocks: List<OcrBlock>): String =
        rows(blocks)
            .map { row -> if (row.size == 1) blockText(row.single()) else acrossText(row) }
            .filter { it.isNotEmpty() }
            .joinToString("\n\n")

    private fun blockText(block: OcrBlock) = block.lines.map { it.text.trim() }.filter { it.isNotEmpty() }.joinToString("\n")

    /** Side-by-side blocks as one text: their lines grouped by height, each group left to right. */
    private fun acrossText(row: List<OcrBlock>): String {
        val lines = row.flatMap { it.lines }.filter { it.text.isNotBlank() }.sortedWith(compareBy({ it.box.centerY }, { it.box.left }))
        val groups = mutableListOf<MutableList<OcrLine>>()
        for (line in lines) {
            val group = groups.lastOrNull()
            if (group != null && sameRow(group.first().box, line.box)) group += line else groups += mutableListOf(line)
        }
        return groups.joinToString("\n") { g -> g.sortedBy { it.box.left }.joinToString("  ") { it.text.trim() } }
    }

    // -----------------------------------------------------------------------
    // Tall screenshots ("scroll capture"): read in overlapping slices
    // -----------------------------------------------------------------------

    /**
     * One horizontal slice of a tall image: pixels [top, bottom) are given to
     * OCR; lines whose middle falls in [ownTop, ownBottom) belong to this slice.
     * Neighbouring slices overlap, and the "own" zones meet exactly, so a line
     * cut in half at one slice's edge is read whole by the other slice, and is
     * kept exactly once.
     */
    data class Slice(val top: Int, val bottom: Int, val ownTop: Int, val ownBottom: Int)

    /**
     * Slices for an image of [width] x [height]. An image up to 2.5 times as
     * tall as wide (every normal phone screenshot) is one slice. Taller ones are
     * cut into pieces 2 widths tall, overlapping by a fifth of the width (at
     * least 200 px: several lines of text on a phone screenshot), because OCR
     * models shrink very tall images until the letters are too small to read.
     */
    fun slices(width: Int, height: Int): List<Slice> {
        if (width <= 0 || height <= width * 5 / 2) return listOf(Slice(0, height, 0, height))
        val sliceHeight = width * 2
        val overlap = max(200, width / 5)
        val step = sliceHeight - overlap
        val result = mutableListOf<Slice>()
        var top = 0
        while (true) {
            val bottom = min(height, top + sliceHeight)
            val last = bottom == height
            result += Slice(
                top = top,
                bottom = bottom,
                ownTop = if (top == 0) 0 else top + overlap / 2,
                ownBottom = if (last) height else top + step + overlap / 2,
            )
            if (last) break
            top += step
        }
        return result
    }

    /**
     * Moves one slice's blocks (in slice coordinates) into whole-image
     * coordinates and keeps only the lines that belong to the slice.
     */
    fun placeSlice(blocks: List<OcrBlock>, slice: Slice): List<OcrBlock> = blocks.mapNotNull { block ->
        val lines = block.lines
            .map { line -> line.copy(box = line.box.shifted(slice.top), corners = line.corners.map { it.copy(y = it.y + slice.top) }) }
            .filter { it.box.centerY >= slice.ownTop && it.box.centerY < slice.ownBottom }
        if (lines.isEmpty()) null else OcrBlock(lines)
    }
}
