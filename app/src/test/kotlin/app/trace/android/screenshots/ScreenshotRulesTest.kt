package app.trace.android.screenshots

import app.trace.android.backup.BackupPayload
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenshotRulesTest {

    private val india = ZoneId.of("Asia/Kolkata")
    private fun ms(y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int) =
        LocalDateTime.of(y, mo, d, h, mi, s).atZone(india).toInstant().toEpochMilli()

    @Test
    fun screenshotFolders() {
        assertTrue(ScreenshotRules.isScreenshotPath("Pictures/Screenshots/"))
        assertTrue(ScreenshotRules.isScreenshotPath("DCIM/Screenshots/"))
        assertTrue(ScreenshotRules.isScreenshotPath("DCIM/screenshots/"))
        assertFalse(ScreenshotRules.isScreenshotPath("Pictures/MyScreenshots/")) // matched by SQL LIKE, refused here
        assertFalse(ScreenshotRules.isScreenshotPath("DCIM/Camera/"))
        assertFalse(ScreenshotRules.isScreenshotPath(null))
    }

    @Test
    fun namesOfDifferentPhones() {
        val t = ms(2026, 12, 6, 1, 15, 30)
        assertEquals(ScreenshotRules.NameInfo(t, null), ScreenshotRules.parseName("Screenshot_20261206-011530.png", india))
        assertEquals(ScreenshotRules.NameInfo(t, "Chrome"), ScreenshotRules.parseName("Screenshot_20261206-011530_Chrome.png", india))
        assertEquals(ScreenshotRules.NameInfo(t, "WhatsApp"), ScreenshotRules.parseName("Screenshot_20261206_011530_WhatsApp.jpg", india))
        assertEquals(ScreenshotRules.NameInfo(t, "Google Maps"), ScreenshotRules.parseName("Screenshot_20261206-011530_Google_Maps.png", india))
        assertEquals(
            ScreenshotRules.NameInfo(t, "com.whatsapp"),
            ScreenshotRules.parseName("Screenshot_2026-12-06-01-15-30-123_com.whatsapp.jpg", india),
        )
    }

    @Test
    fun unknownOrBrokenNamesGiveNothing() {
        assertEquals(ScreenshotRules.NameInfo(null, null), ScreenshotRules.parseName("IMG_20261206_011530.jpg", india))
        assertEquals(ScreenshotRules.NameInfo(null, null), ScreenshotRules.parseName(null, india))
        assertNull(ScreenshotRules.parseName("Screenshot_20261306-011530.png", india).takenAt) // month 13
    }

    @Test
    fun takenAt_prefersMediaStore_thenName_thenAdded_thenNow() {
        assertEquals(5L, ScreenshotRules.takenAt(5, 7, 9, 11))
        assertEquals(7L, ScreenshotRules.takenAt(0, 7, 9, 11))
        assertEquals(7L, ScreenshotRules.takenAt(null, 7, 9, 11))
        assertEquals(9000L, ScreenshotRules.takenAt(null, null, 9, 11))
        assertEquals(11L, ScreenshotRules.takenAt(null, null, 0, 11))
    }

    @Test
    fun storedFileName_isReadable_unique_andBackupSafe() {
        val hash = "3f2a9c1e" + "0".repeat(56)
        val name = ScreenshotRules.imageFileName(ms(2026, 12, 6, 1, 15, 30), hash, india)
        assertEquals("shot-20261206-011530-3f2a9c1e.webp", name)
        assertTrue(BackupPayload.isSafePath("images/$name"))
    }

    @Test
    fun hexIsLowerCaseTwoDigitsPerByte() {
        assertEquals("00ff10", ScreenshotRules.hex(byteArrayOf(0, -1, 16)))
    }

    @Test
    fun targetSize_keepsScreenshots_shrinksHugeImages() {
        assertEquals(1080 to 2424, ScreenshotRules.targetSize(1080, 2424))
        val (w, h) = ScreenshotRules.targetSize(8000, 6000) // 48 MP photo
        assertTrue(w.toLong() * h <= ScreenshotRules.MAX_PIXELS)
        assertEquals(4.0 / 3, w.toDouble() / h, 0.01)
        val (tw, th) = ScreenshotRules.targetSize(1080, 30000) // very long scroll capture
        assertTrue(th <= ScreenshotRules.MAX_SIDE)
        assertEquals(1080.0 / 30000, tw.toDouble() / th, 0.001)
    }

    @Test
    fun sampleSizes() {
        assertEquals(1, ScreenshotRules.sampleSize(1080, 1080))
        assertEquals(4, ScreenshotRules.sampleSize(1080, 168)) // 270 px, the closest power of two above 168
        assertEquals(1, ScreenshotRules.sampleSizeForPixels(1080, 2424, 8_000_000))
        assertEquals(2, ScreenshotRules.sampleSizeForPixels(1080, 16000, 8_000_000))
    }

    @Test
    fun unusedImages_spareRecentAndReferenced() {
        val now = 100L * 60 * 1000
        assertTrue(ScreenshotRules.isUnused("a.webp", 0, setOf("b.webp"), now))
        assertFalse(ScreenshotRules.isUnused("a.webp", 0, setOf("a.webp"), now))
        assertFalse(ScreenshotRules.isUnused("a.webp", now - 60_000, emptySet(), now))
    }

    // ---- ScanState: auto-import's "where did we get to" ----

    @Test
    fun scan_startsAtTheMomentAutoImportIsTurnedOn() {
        val s = ScanState.startingAt(1_000_000)
        assertEquals(1_000_000, s.queryFrom()) // nothing older than "turned on", even with the look-back
    }

    @Test
    fun scan_looksBackForScreenshotsFinishedLate_butSkipsDoneIds() {
        var s = ScanState.startingAt(1_000)
        s = s.record(id = 10, dateAddedSec = 2_000)
        s = s.record(id = 11, dateAddedSec = 2_001)
        assertEquals(2_001 - ScanState.LOOKBACK_SEC, s.queryFrom())
        assertTrue(s.isDone(10) && s.isDone(11))
        assertFalse(s.isDone(12)) // a screenshot added at 1_999 but finished later is still picked up
    }

    @Test
    fun scan_forgetsIdsOutsideTheLookBack() {
        var s = ScanState.startingAt(1_000).record(10, 2_000)
        s = s.record(11, 2_000 + ScanState.LOOKBACK_SEC + 1)
        assertEquals(setOf(11L), s.recent.keys)
    }

    @Test
    fun scan_markNeverGoesBackwards() {
        val s = ScanState.startingAt(1_000).record(10, 5_000).record(9, 4_990)
        assertEquals(5_000, s.scannedUpTo)
        assertTrue(s.isDone(9))
    }

    @Test
    fun scan_encodeDecodeRoundTrip_andDamagedTextIsRejected() {
        val s = ScanState(since = 1, scannedUpTo = 2_000, recent = mapOf(5L to 1_990L, 6L to 2_000L))
        assertEquals(s, ScanState.decode(s.encode()))
        assertEquals(ScanState(1, 2), ScanState.decode(ScanState(1, 2).encode()))
        assertNull(ScanState.decode(null))
        assertNull(ScanState.decode("1;2"))
        assertNull(ScanState.decode("1;x;"))
        assertNull(ScanState.decode("1;2;5:"))
    }
}
