package app.trace.android.screenshots

import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Small rules about screenshot files: what counts as a screenshot, what its
 * name tells us, what Trace names its copy, which ones a scan still has to
 * look at. Pure logic (no Android), unit-tested on the PC.
 */
object ScreenshotRules {

    /**
     * MediaStore's RELATIVE_PATH of the folders Android's screenshot tool writes
     * to: "Pictures/Screenshots/" on Pixels, "DCIM/Screenshots/" on Samsung and
     * others. Matched with SQL LIKE (case-insensitive for ASCII).
     */
    const val PATH_LIKE = "%Screenshots/%"

    /** The same test in Kotlin, for paths we already have. */
    fun isScreenshotPath(relativePath: String?): Boolean =
        relativePath != null && relativePath.split('/').any { it.equals("Screenshots", ignoreCase = true) }

    /** What a screenshot's file name says: when it was taken, and in which app (if the phone writes that). */
    data class NameInfo(val takenAt: Long?, val app: String?)

    // Screenshot_20261206-011530.png          (Pixel / AOSP)
    // Screenshot_20261206-011530_Chrome.png   (Pixel, newer Android versions)
    // Screenshot_20261206_011530_WhatsApp.jpg (Samsung)
    // Screenshot_2026-12-06-01-15-30-123_com.whatsapp.jpg (Xiaomi: a package name)
    private val NAME = Regex(
        """^Screenshot[_-](\d{4})-?(\d{2})-?(\d{2})[-_](\d{2})-?(\d{2})-?(\d{2})(?:-\d{1,3})?(?:_(.+?))?\.[A-Za-z0-9]+$""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Reads the time and app out of a screenshot's file name, in [zone] (the
     * screenshot tool writes local time). Unknown name patterns give nulls,
     * never an error: the name is only a hint.
     */
    fun parseName(name: String?, zone: ZoneId): NameInfo {
        val m = name?.let { NAME.matchEntire(it) } ?: return NameInfo(null, null)
        val (y, mo, d, h, mi, s) = m.destructured
        val takenAt = try {
            LocalDateTime.of(y.toInt(), mo.toInt(), d.toInt(), h.toInt(), mi.toInt(), s.toInt())
                .atZone(zone).toInstant().toEpochMilli()
        } catch (e: java.time.DateTimeException) {
            null // e.g. month 13: not really a date
        }
        val app = m.groupValues[7].trim().replace('_', ' ').takeIf { it.isNotEmpty() }
        return NameInfo(takenAt, app)
    }

    /**
     * When the note says the screenshot was taken: MediaStore's DATE_TAKEN if it
     * has one, else the time in the file name, else when the file was added,
     * else now. Values ≤ 0 mean "unknown" (MediaStore uses 0 and null for that).
     */
    fun takenAt(dateTakenMs: Long?, nameTime: Long?, dateAddedSec: Long?, nowMs: Long): Long =
        dateTakenMs?.takeIf { it > 0 }
            ?: nameTime?.takeIf { it > 0 }
            ?: dateAddedSec?.takeIf { it > 0 }?.times(1000)
            ?: nowMs

    private val FILE_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")

    /**
     * Trace's own file name for a stored image: "shot-20261206-011530-3f2a9c1e.webp".
     * Readable in a file manager, sorts by date, and the first 8 hex digits of the
     * hash keep two screenshots of the same second apart. Only the characters
     * a backup accepts in a path (BackupPayload.isSafePath).
     */
    fun imageFileName(takenAt: Long, sha256Hex: String, zone: ZoneId): String {
        val time = java.time.Instant.ofEpochMilli(takenAt).atZone(zone).format(FILE_TIME)
        return "shot-$time-${sha256Hex.take(8)}.webp"
    }

    /**
     * The file name of an image attached to a text note (decision 370): "note-20261210-221500-3f2a9c1e.webp",
     * dated when it was attached. Its own prefix, so a file manager (and a person reading a backup) can tell
     * it from a screenshot note's image; it lives in the same folder and is backed up the same way.
     */
    fun attachedImageFileName(attachedAt: Long, sha256Hex: String, zone: ZoneId): String {
        val time = java.time.Instant.ofEpochMilli(attachedAt).atZone(zone).format(FILE_TIME)
        return "note-$time-${sha256Hex.take(8)}.webp"
    }

    /** Largest image Trace decodes and keeps: 12 megapixels (48 MB in memory while it's read). */
    const val MAX_PIXELS = 12_000_000L

    /** WebP can't be taller or wider than this. */
    const val MAX_SIDE = 16_383

    /**
     * The size to decode (and store) an image of [width] x [height] at: unchanged
     * if it fits (every phone screenshot does: a Pixel 9's is 1080 x 2424 = 2.6 MP),
     * else scaled down, keeping its shape, until it fits [MAX_PIXELS] and [MAX_SIDE].
     */
    fun targetSize(width: Int, height: Int): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return width to height
        val byPixels = Math.sqrt(MAX_PIXELS.toDouble() / (width.toLong() * height))
        val bySide = MAX_SIDE.toDouble() / maxOf(width, height)
        val scale = minOf(1.0, byPixels, bySide)
        if (scale >= 1.0) return width to height
        return maxOf(1, (width * scale).toInt()) to maxOf(1, (height * scale).toInt())
    }

    /**
     * Android's "inSampleSize" for showing an image [srcWidth] wide at about
     * [targetWidth]: the largest power of two that keeps it at least that wide.
     * (Decoders only shrink by powers of two cheaply.)
     */
    fun sampleSize(srcWidth: Int, targetWidth: Int): Int {
        var sample = 1
        while (targetWidth > 0 && srcWidth / (sample * 2) >= targetWidth) sample *= 2
        return sample
    }

    /** Like [sampleSize], but so the result has at most [maxPixels] pixels (for the full-screen viewer). */
    fun sampleSizeForPixels(width: Int, height: Int, maxPixels: Long): Int {
        var sample = 1
        while ((width.toLong() / sample) * (height.toLong() / sample) > maxPixels) sample *= 2
        return sample
    }

    /** Lower-case hex of a hash, e.g. for SHA-256 64 characters. */
    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    /**
     * Whether a stored image may be deleted at start-up: no note refers to it,
     * and it wasn't written in the last 10 minutes (its note may be being saved
     * right now, or a deleted note may still come back with Undo).
     */
    fun isUnused(name: String, lastModified: Long, referenced: Set<String>, nowMs: Long): Boolean =
        name !in referenced && nowMs - lastModified > 10 * 60 * 1000
}

/**
 * Where the automatic import has got to, so each scan only looks at new screenshots.
 *
 * [since]: MediaStore DATE_ADDED (seconds) when auto-import was turned on; nothing
 * older is imported automatically (old screenshots are for "Import images").
 * [scannedUpTo]: the newest DATE_ADDED a scan has handled.
 * [recent]: MediaStore id -> DATE_ADDED of the screenshots handled in the last
 * [LOOKBACK_SEC] seconds before [scannedUpTo].
 *
 * Why not just "everything after [scannedUpTo]": Android adds a screenshot to
 * MediaStore first and finishes writing it a moment later; until then a query
 * doesn't return it. A later screenshot that's finished first would move the
 * mark past the unfinished one, which would then be skipped forever. So each
 * scan looks [LOOKBACK_SEC] seconds further back and skips the ids it has done.
 * (The image hash then catches anything that still gets through twice.)
 */
data class ScanState(val since: Long, val scannedUpTo: Long, val recent: Map<Long, Long> = emptyMap()) {

    /** The oldest DATE_ADDED (seconds) the next scan has to look at. */
    fun queryFrom(): Long = maxOf(since, scannedUpTo - LOOKBACK_SEC)

    fun isDone(id: Long): Boolean = id in recent

    /**
     * After handling the screenshot with MediaStore [id] added at [dateAddedSec].
     * Ids older than the look-back window are forgotten, so the map stays small.
     */
    fun record(id: Long, dateAddedSec: Long): ScanState {
        val upTo = maxOf(scannedUpTo, dateAddedSec)
        return copy(scannedUpTo = upTo, recent = (recent + (id to dateAddedSec)).filterValues { it >= upTo - LOOKBACK_SEC })
    }

    /** "since;scannedUpTo;id:date,id:date" for SharedPreferences. */
    fun encode(): String = "$since;$scannedUpTo;" + recent.entries.joinToString(",") { "${it.key}:${it.value}" }

    companion object {
        const val LOOKBACK_SEC = 120L

        /** Turning auto-import on at [nowSec]: start with screenshots added from now on. */
        fun startingAt(nowSec: Long) = ScanState(since = nowSec, scannedUpTo = nowSec)

        /** The reverse of [encode]; null if [text] is missing or damaged. */
        fun decode(text: String?): ScanState? {
            val parts = text?.split(';') ?: return null
            if (parts.size != 3) return null
            val since = parts[0].toLongOrNull() ?: return null
            val upTo = parts[1].toLongOrNull() ?: return null
            val recent = parts[2].split(',').filter { it.isNotEmpty() }.associate { pair ->
                val (id, date) = pair.split(':').takeIf { it.size == 2 } ?: return null
                (id.toLongOrNull() ?: return null) to (date.toLongOrNull() ?: return null)
            }
            return ScanState(since, upTo, recent)
        }
    }
}
