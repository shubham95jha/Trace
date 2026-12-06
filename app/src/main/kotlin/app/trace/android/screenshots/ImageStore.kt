package app.trace.android.screenshots

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.util.Log
import android.util.LruCache
import java.io.File
import java.io.IOException

/**
 * Screenshot notes' images, in the app's private `files/screenshots/` folder
 * (other apps can't read it; it's excluded from Google backup like everything
 * else, and Trace's own encrypted backup carries it).
 *
 * Stored as WebP, quality 85, at the original size (only images over 12
 * megapixels are shrunk): about a tenth of a PNG screenshot's size, and text
 * stays sharp (DECISIONS.md #114). OCR reads the full-quality decoded image,
 * before compression.
 */
class ImageStore(val dir: File) {

    /**
     * Decodes [file] for OCR and storing: honours the photo's rotation (EXIF),
     * shrinks it to ScreenshotRules.targetSize, and keeps it in normal memory
     * (a "hardware" bitmap would be faster to draw but can't be read by OCR).
     */
    fun decode(file: File): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val (w, h) = ScreenshotRules.targetSize(info.size.width, info.size.height)
            if (w != info.size.width || h != info.size.height) decoder.setTargetSize(w, h)
        }

    /** Writes [bitmap] as `<dir>/<name>`: into "<name>.part" first, renamed when complete. */
    fun save(bitmap: Bitmap, name: String) {
        dir.mkdirs()
        val part = File(dir, "$name.part")
        part.outputStream().use { out ->
            if (!bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, QUALITY, out)) throw IOException("WebP encoding failed")
        }
        val target = File(dir, name)
        if (!part.renameTo(target)) {
            part.delete()
            throw IOException("Couldn't store $name")
        }
    }

    fun file(name: String) = File(dir, name)

    // Small pictures for the notes list, kept in memory (16 MB at most) so
    // scrolling back up doesn't decode them again.
    private val thumbnails = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    /**
     * The top of the image, about [widthPx] wide and at most 4:3 tall, for the
     * list. Only that region is decoded, so a very long screenshot costs no more
     * than a short one. Call off the main thread. Null if the file is missing or
     * unreadable.
     */
    fun thumbnail(name: String, widthPx: Int): Bitmap? {
        val key = "$name@$widthPx"
        thumbnails.get(key)?.let { return it }
        val file = file(name)
        if (!file.isFile) return null
        return try {
            val decoder = BitmapRegionDecoder.newInstance(file.path)
            try {
                val w = decoder.width
                val h = minOf(decoder.height, w * 4 / 3)
                val options = BitmapFactory.Options().apply { inSampleSize = ScreenshotRules.sampleSize(w, widthPx) }
                decoder.decodeRegion(Rect(0, 0, w, h), options)
            } finally {
                decoder.recycle()
            }
        } catch (e: IOException) {
            Log.w(TAG, "No thumbnail for $name", e)
            null
        }?.also { thumbnails.put(key, it) }
    }

    /** The whole image for the note screen and the zoomable viewer, at most 8 megapixels. Off the main thread. */
    fun full(name: String): Bitmap? {
        val file = file(name)
        if (!file.isFile) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val options = BitmapFactory.Options().apply {
            inSampleSize = ScreenshotRules.sampleSizeForPixels(bounds.outWidth, bounds.outHeight, 8_000_000)
        }
        return BitmapFactory.decodeFile(file.path, options)
    }

    /**
     * Runs at app start: deletes images no note refers to any more (deleted
     * notes, after their Undo had its chance) and leftover ".part" files.
     */
    fun cleanUnused(referenced: Set<String>, nowMs: Long) {
        for (file in dir.listFiles().orEmpty()) {
            if (file.isFile && ScreenshotRules.isUnused(file.name, file.lastModified(), referenced, nowMs)) {
                Log.i(TAG, "Deleting unused image ${file.name}")
                file.delete()
            }
        }
    }

    private companion object {
        const val TAG = "Trace"
        const val QUALITY = 85
    }
}
