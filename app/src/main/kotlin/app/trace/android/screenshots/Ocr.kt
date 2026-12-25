package app.trace.android.screenshots

import android.graphics.Bitmap
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.Closeable

/**
 * Reads the text in an image, on the phone, with Google's ML Kit: one model for
 * Latin letters (English, Hinglish) and one for Devanagari (Hindi), both bundled
 * in the APK. Nothing is downloaded and nothing leaves the phone (Trace has no
 * INTERNET permission at all). DECISIONS.md #86.
 *
 * Holds both models in memory (tens of MB) until [close]; the importer makes
 * one per batch of images and closes it when the batch is done.
 */
class Ocr : Closeable {

    private val latin = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val devanagari = TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())

    /**
     * The text in [bitmap], in reading order (see OcrLayout). Blocks the calling
     * thread until both models are done: call it from a background thread.
     */
    fun read(bitmap: Bitmap): String {
        val latinBlocks = mutableListOf<OcrBlock>()
        val devanagariBlocks = mutableListOf<OcrBlock>()
        for (slice in OcrLayout.slices(bitmap.width, bitmap.height)) {
            val whole = slice.top == 0 && slice.bottom == bitmap.height
            val piece = if (whole) bitmap else Bitmap.createBitmap(bitmap, 0, slice.top, bitmap.width, slice.bottom - slice.top)
            try {
                // Rotation 0: the bitmap is already upright (ImageStore.decode applied EXIF).
                val image = InputImage.fromBitmap(piece, 0)
                // Tasks.await: wait for ML Kit's background work right here (fine off the main thread).
                latinBlocks += OcrLayout.placeSlice(Tasks.await(latin.process(image)).toBlocks(), slice)
                devanagariBlocks += OcrLayout.placeSlice(Tasks.await(devanagari.process(image)).toBlocks(), slice)
            } finally {
                if (!whole) piece.recycle()
            }
        }
        return OcrLayout.read(latinBlocks, devanagariBlocks)
    }

    override fun close() {
        latin.close()
        devanagari.close()
    }

    /** ML Kit's result -> our plain classes. A line without a box gets its block's box. */
    private fun Text.toBlocks(): List<OcrBlock> = textBlocks.mapNotNull { block ->
        val blockBox = block.boundingBox?.let { OcrBox(it.left, it.top, it.right, it.bottom) } ?: OcrBox(0, 0, 1, 1)
        val lines = block.lines.map { line ->
            OcrLine(
                line.text,
                line.boundingBox?.let { OcrBox(it.left, it.top, it.right, it.bottom) } ?: blockBox,
                line.cornerPoints?.map { OcrPoint(it.x, it.y) }.orEmpty(),
            )
        }
        if (lines.isEmpty()) null else OcrBlock(lines)
    }
}
