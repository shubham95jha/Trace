package app.trace.android.ask

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Log
import app.trace.android.screenshots.Ocr
import app.trace.android.screenshots.ScreenshotRules
import app.trace.android.screenshots.Screenshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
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
    /** The photo picker's address for the image: read again only by "Save to Trace". null: not known any more, no saving. */
    val uri: Uri?,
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
data class TurnImage(
    val text: String,
    val thumbnail: Bitmap?,
    val uri: Uri? = null,
    /** The chat only (decision 930): Gemma got the first part of the text. */
    val cut: Boolean = false,
)

/**
 * The image above the input box of Ask and of the chat (decisions 430, 930): picked, read in the background, saved.
 * It lives in the screen's own state, which [change] updates.
 */
class ImageAttacher(
    private val scope: CoroutineScope,
    /** The app's scope: leaving the screen doesn't stop a save half-way. */
    private val appScope: CoroutineScope,
    private val images: AskImageReader,
    private val change: ((AttachedImage?) -> AttachedImage?) -> Unit,
) {
    private var nextId = 1
    private var job: Job? = null

    /** An image came back from the photo picker: read its text in the background. Replaces any earlier one. */
    fun attach(uri: Uri) {
        job?.cancel()
        val id = nextId++
        change { AttachedImage(id, uri) }
        job = scope.launch {
            val read = try {
                images.read(uri)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w(TAG, "Attached image not readable", t)
                update(id) { it.copy(reading = false, error = plainError(t)) }
                return@launch
            }
            update(id) { it.copy(reading = false, text = read.text, thumbnail = read.thumbnail) }
        }
    }

    /** The image of a question that is put back in the box: already read. null takes away what is there. */
    fun putBack(image: TurnImage?) {
        job?.cancel()
        val id = nextId++
        change { image?.let { AttachedImage(id, it.uri, it.thumbnail, reading = false, text = it.text) } }
    }

    /** The × on the image chip. Questions already asked keep what they read. */
    fun remove() = putBack(null)

    /** "Save to Trace" on the chip: a screenshot note, as "Import images" makes (decision 434). */
    fun save(image: AttachedImage?) {
        val uri = image?.uri ?: return
        if (image.save == ImageSave.SAVING || image.save == ImageSave.SAVED || image.save == ImageSave.ALREADY) return
        update(image.id) { it.copy(save = ImageSave.SAVING) }
        appScope.launch {
            val result = try {
                images.save(uri)
            } catch (t: Throwable) {
                Log.w(TAG, "Saving the attached image failed", t)
                ImageSave.FAILED
            }
            update(image.id) { it.copy(save = result) }
        }
    }

    private fun update(id: Int, with: (AttachedImage) -> AttachedImage) = change { if (it?.id == id) with(it) else it }

    private fun plainError(t: Throwable): String = when (t) {
        is OutOfMemoryError -> "This image is too big for the phone's memory right now. Try a smaller one."
        is java.io.IOException, is ImageDecoder.DecodeException, is SecurityException -> "Couldn't open this image. Try picking it again."
        else -> "Couldn't read the text in this image (${(t.message ?: t.javaClass.simpleName).take(80)})."
    }

    private companion object {
        const val TAG = "TraceAsk"
    }
}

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
