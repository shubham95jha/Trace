package app.trace.android.screenshots

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.Properties

/**
 * Images waiting to be read, in `files/screenshots-inbox/`. Plain Java files
 * only (no Android), so it is unit-tested on the PC.
 *
 * Importing is two steps:
 *  1. [add] copies the picked or new screenshot here right away, hashing it on
 *     the way. Quick, so the photo picker's temporary permission to read the
 *     image can't run out while earlier images are still being read.
 *  2. The importer reads each waiting image (OCR, slow), saves the note, and
 *     [remove]s it. If Trace is closed or crashes in between, the image is
 *     still waiting at the next start: nothing picked is lost.
 *
 * Each image is `<sha256>.img` plus `<sha256>.meta` (when it was taken, which
 * app). Named by content, so the same image added twice is one entry.
 */
class Inbox(val dir: File) {

    data class Meta(val takenAt: Long, val sourceApp: String?)

    data class Entry(val hash: String, val image: File, val meta: Meta)

    sealed interface AddResult {
        data class Added(val hash: String) : AddResult
        /** A note already has this image, or it's already waiting. */
        data object Duplicate : AddResult
        data object TooLarge : AddResult
    }

    /**
     * Copies [input] in (and closes it). [isKnown] says whether a note already
     * holds an image with this hash; then nothing is kept.
     * Meta is written before the image appears under its final name, so a
     * `.img` file always has its `.meta`.
     */
    suspend fun add(input: InputStream, meta: Meta, isKnown: suspend (String) -> Boolean): AddResult {
        dir.mkdirs()
        val part = File.createTempFile("in-", ".part", dir)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var size = 0L
            DigestInputStream(input, digest).use { source ->
                part.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = source.read(buffer)
                        if (n < 0) break
                        size += n
                        if (size > MAX_BYTES) return AddResult.TooLarge
                        out.write(buffer, 0, n)
                    }
                }
            }
            val hash = ScreenshotRules.hex(digest.digest())
            val image = File(dir, "$hash$IMG")
            if (image.exists() || isKnown(hash)) return AddResult.Duplicate
            writeMeta(File(dir, "$hash$META"), meta)
            if (!part.renameTo(image)) throw IOException("Couldn't move ${part.name} to ${image.name}")
            return AddResult.Added(hash)
        } finally {
            part.delete() // nothing left if it was renamed; else the unused copy goes
        }
    }

    /** Everything waiting, oldest screenshot first. */
    fun entries(): List<Entry> =
        dir.listFiles { f -> f.name.endsWith(IMG) }.orEmpty()
            .map { img ->
                val hash = img.name.removeSuffix(IMG)
                Entry(hash, img, readMeta(File(dir, "$hash$META")) ?: Meta(img.lastModified(), null))
            }
            .sortedBy { it.meta.takenAt }

    fun count(): Int = dir.listFiles { f -> f.name.endsWith(IMG) }?.size ?: 0

    fun remove(entry: Entry) {
        entry.image.delete()
        File(dir, "${entry.hash}$META").delete()
    }

    /** At start: temp copies cut off by a crash, and `.meta` files whose image is gone. */
    fun cleanLeftovers() {
        for (f in dir.listFiles().orEmpty()) {
            val orphanMeta = f.name.endsWith(META) && !File(dir, f.name.removeSuffix(META) + IMG).exists()
            if (f.name.endsWith(".part") || orphanMeta) f.delete()
        }
    }

    private fun writeMeta(file: File, meta: Meta) {
        val p = Properties()
        p.setProperty("takenAt", meta.takenAt.toString())
        meta.sourceApp?.let { p.setProperty("sourceApp", it) }
        // Properties.store escapes non-ASCII as \uXXXX, so any app name survives.
        file.outputStream().use { p.store(it, null) }
    }

    private fun readMeta(file: File): Meta? = try {
        val p = Properties()
        file.inputStream().use { p.load(it) }
        p.getProperty("takenAt")?.toLongOrNull()?.let { Meta(it, p.getProperty("sourceApp")) }
    } catch (e: IOException) {
        null
    }

    companion object {
        const val IMG = ".img"
        const val META = ".meta"

        /** Images over 64 MB aren't screenshots; refused instead of filling the phone. */
        const val MAX_BYTES = 64L * 1024 * 1024
    }
}
