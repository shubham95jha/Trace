package app.trace.android.ask

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import app.trace.android.screenshots.Ocr
import app.trace.android.screenshots.ScreenshotRules
import app.trace.android.screenshots.Screenshots
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** How "Save to Trace" on the attached image went (decision 434). */
enum class ImageSave { NONE, SAVING, SAVED, ALREADY, FAILED }

/**
 * The image attached above the input box (decisions 430–434). Phase 1: Gemma gets only the text the phone
 * read in it, never the picture. Kept in memory only; nothing is saved unless you tap "Save to Trace".
 */
data class AttachedImage(
    /** Picking another image replaces this one; the id tells a late result for the old one apart. */
    val id: Int,
    /** The photo picker's address for the image: read again only by "Save to Trace". */
    val uri: Uri,
    val thumbnail: Bitmap? = null,
    val reading: Boolean = true,
    /** Everything the phone read in the image (the chip shows it all; Gemma gets up to AskImage.MAX_TOKENS). */
    val text: String = "",
    /** It couldn't be opened or read, in plain words. */
    val error: String? = null,
    val save: ImageSave = ImageSave.NONE,
) {
    /** Read, and there's text for Gemma: questions use it. */
    val usable: Boolean get() = !reading && error == null && text.isNotBlank()
}

/** The image's part in one question: what the question bubble shows and what Gemma read. */
data class TurnImage(val text: String, val thumbnail: Bitmap?)

/**
 * Reads an image picked on the Ask screen: decodes it the way screenshot import does (rotation applied,
 * very large photos shrunk), reads its text with ML Kit (Latin and Devanagari, bundled in the app, so
 * nothing is downloaded), and makes a small thumbnail for the chip.
 */
class AskImageReader(private val context: Context, private val screenshots: Screenshots) {

    data class Read(val text: String, val thumbnail: Bitmap)

    /** Off the main thread. Throws when the image can't be opened or read. */
    suspend fun read(uri: Uri): Read = withContext(Dispatchers.Default) {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE // OCR can't read a "hardware" bitmap
            val (w, h) = ScreenshotRules.targetSize(info.size.width, info.size.height)
            if (w != info.size.width || h != info.size.height) decoder.setTargetSize(w, h)
        }
        try {
            val thumbnail = thumbnailOf(bitmap)
            // One pair of text models per image, closed right after: they take tens of MB.
            val text = Ocr().use { it.read(bitmap) }
            Read(text.trim(), thumbnail)
        } finally {
            bitmap.recycle()
        }
    }

    /** "Save to Trace": a screenshot note, exactly as "Import images" would make it. */
    suspend fun save(uri: Uri): ImageSave = when (screenshots.importOne(uri)) {
        Screenshots.Saved.ADDED -> ImageSave.SAVED
        Screenshots.Saved.ALREADY -> ImageSave.ALREADY
        Screenshots.Saved.FAILED -> ImageSave.FAILED
    }

    private fun thumbnailOf(bitmap: Bitmap): Bitmap {
        val scale = THUMBNAIL_PX.toFloat() / maxOf(bitmap.width, bitmap.height)
        if (scale >= 1f) return bitmap.copy(Bitmap.Config.ARGB_8888, false)
        val w = maxOf(1, (bitmap.width * scale).toInt())
        val h = maxOf(1, (bitmap.height * scale).toInt())
        return Bitmap.createScaledBitmap(bitmap, w, h, true)
    }

    private companion object {
        /** The longer side of the thumbnail: sharp at 48 dp on the Pixel 9 (about 2.6 px per dp). */
        const val THUMBNAIL_PX = 192
    }
}
