package app.trace.android.errors

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decisions 453-454: two files with a size cap, and a repeating failure written once per ten minutes. */
class LogFilesTest {
    private val dir: File = Files.createTempDirectory("error-log-test").toFile()

    @After
    fun cleanUp() {
        dir.deleteRecursively()
    }

    private fun line(n: Int) = "line %04d ".format(n) + "x".repeat(89) // 99 characters + newline = 100 bytes

    @Test
    fun rotation_keepsTwoFiles_underTheCap_newestKept() {
        val files = LogFiles(File(dir, "log"), maxBytes = 1_000)
        for (n in 1..35) files.append(line(n))
        // Never more than the two files, each at most the cap.
        assertEquals(setOf(LogFiles.CURRENT, LogFiles.PREVIOUS), files.dir.list()!!.toSet())
        assertTrue(files.current.length() <= 1_000)
        assertTrue(files.previous.length() <= 1_000)
        assertTrue(files.sizeBytes() <= 2_000)
        // Oldest first, ending with the newest; the oldest ones are gone.
        val lines = files.lines()
        assertEquals(line(35), lines.last())
        assertFalse(lines.contains(line(1)))
        assertEquals(lines.sorted(), lines)
        // 35 lines of 100 bytes: 30 rotated away in files of 10, so 21..35 remain.
        assertEquals(line(21), lines.first())
    }

    @Test
    fun aLineBiggerThanTheCap_stillWritten_andRotatedOutNextTime() {
        val files = LogFiles(File(dir, "log"), maxBytes = 100)
        files.append("y".repeat(500))
        assertEquals(1, files.lines().size)
        files.append("small")
        assertEquals(listOf("y".repeat(500), "small"), files.lines())
        files.append("z".repeat(98)) // 6 + 99 bytes: past the cap, so the files turn over again
        // The big one is gone: only two files are ever kept.
        assertEquals(listOf("small", "z".repeat(98)), files.lines())
    }

    @Test
    fun clear_deletesBoth() {
        val files = LogFiles(File(dir, "log"), maxBytes = 300)
        for (n in 1..10) files.append(line(n))
        assertTrue(files.previous.exists())
        files.clear()
        assertFalse(files.current.exists())
        assertFalse(files.previous.exists())
        assertEquals(emptyList<String>(), files.lines())
        assertEquals(0L, files.sizeBytes())
    }

    @Test
    fun entries_skipDamagedLines_newestFirst() {
        val files = LogFiles(File(dir, "log"))
        val device = ErrorEntry.DeviceInfo("0.1.0-dev (1)", "dev", "16 (API 36)")
        fun entry(t: Long) = ErrorEntry(t, ErrorEntry.Kind.CAUGHT, "SUMMARY", "Conversation summary failed", device, ErrorEntry.MemoryInfo())
        files.append(entry(1_000).toJson().toString())
        files.append("{\"v\":1,\"t\":2000,\"kind\":\"CRA") // cut short by a crash
        files.append(entry(3_000).toJson().toString())
        assertEquals(listOf(3_000L, 1_000L), files.entriesNewestFirst().map { it.time })
    }

    @Test
    fun missingFolder_readsAsEmpty_andIsCreatedOnWrite() {
        val files = LogFiles(File(dir, "not/yet/there"))
        assertEquals(emptyList<String>(), files.lines())
        files.append("first")
        assertEquals(listOf("first"), files.lines())
    }

    @Test
    fun throttle_writesFirst_countsRepeats_writesAgainAfterTheWindow() {
        val throttle = Throttle(windowMs = 10_000)
        assertEquals(0, throttle.admit("SEARCH|X|frame", 0))
        assertNull(throttle.admit("SEARCH|X|frame", 1_000))
        assertNull(throttle.admit("SEARCH|X|frame", 9_999))
        // Another failure is not held back by the first.
        assertEquals(0, throttle.admit("ASK|Y|frame", 2_000))
        // After the window: written, with the 2 skipped in between.
        assertEquals(2, throttle.admit("SEARCH|X|frame", 10_000))
        assertNull(throttle.admit("SEARCH|X|frame", 10_001))
        throttle.clear()
        assertEquals(0, throttle.admit("SEARCH|X|frame", 10_002))
    }

    @Test
    fun throttle_clockGoingBack_doesNotSilenceForever() {
        val throttle = Throttle(windowMs = 10_000)
        assertEquals(0, throttle.admit("k", 1_000_000))
        // The phone's clock was set back an hour: written rather than skipped.
        assertEquals(0, throttle.admit("k", 1_000_000 - 3_600_000))
    }
}
