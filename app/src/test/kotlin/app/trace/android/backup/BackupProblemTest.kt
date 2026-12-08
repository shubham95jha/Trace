package app.trace.android.backup

import java.io.FileNotFoundException
import java.io.IOException
import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decisions 305-306: which failures need you, when to retry, when to warn. */
class BackupProblemTest {

    private val night = LocalDate.of(2026, 12, 7)

    // ------------------------------------------------------------ the folder check ----

    @Test
    fun aMissingOrForbiddenFolderNeedsYou() {
        assertNull(BackupFailures.fromFolderCheck(FolderCheck.OK))
        assertEquals(BackupProblem.FOLDER_GONE, BackupFailures.fromFolderCheck(FolderCheck.MISSING))
        assertEquals(BackupProblem.NO_ACCESS, BackupFailures.fromFolderCheck(FolderCheck.NO_PERMISSION))
        assertTrue(BackupProblem.FOLDER_GONE.needsYou)
        assertTrue(BackupProblem.NO_ACCESS.needsYou)
    }

    // ------------------------------------------------------------ errors while writing ----

    @Test
    fun errorsAreSortedIntoProblems() {
        assertEquals(BackupProblem.NO_ACCESS, BackupFailures.classify(SecurityException("Permission Denial")))
        assertEquals(BackupProblem.FOLDER_GONE, BackupFailures.classify(FileNotFoundException("Missing file for primary:Download/TraceDevQA")))
        assertEquals(BackupProblem.DISK_FULL, BackupFailures.classify(IOException("write failed: ENOSPC (No space left on device)")))
        assertEquals(BackupProblem.WRITE_FAILED, BackupFailures.classify(IOException("Couldn't create Trace auto-backup")))
        assertEquals(BackupProblem.WRITE_FAILED, BackupFailures.classify(IllegalStateException("something else")))
        assertEquals(BackupProblem.WRITE_FAILED, BackupFailures.classify(IOException()))
    }

    @Test
    fun aFullDiskIsFoundInsideAWrappedError() {
        val wrapped = IOException("Backup failed", IOException("No space left on device"))
        assertEquals(BackupProblem.DISK_FULL, BackupFailures.classify(wrapped))
        // Even when the outer error would otherwise read as "folder gone".
        assertEquals(BackupProblem.DISK_FULL, BackupFailures.classify(FileNotFoundException("ENOSPC")))
    }

    @Test
    fun onlyOneKindOfProblemIsWorthRetrying() {
        assertEquals(listOf(BackupProblem.WRITE_FAILED), BackupProblem.entries.filterNot { it.needsYou })
    }

    // ------------------------------------------------------------ retry or stop ----

    @Test
    fun aProblemThatNeedsYouStopsAtOnceAndWarns() {
        for (problem in BackupProblem.entries.filter { it.needsYou }) {
            val next = BackupFailures.afterFailure(problem, attempt = 0, night = night, lastWarnedNight = null)
            assertFalse("$problem should not retry", next.retry)
            assertTrue("$problem should warn", next.notify)
        }
    }

    @Test
    fun aOneOffErrorIsRetriedThenWarns() {
        val tries = (0 until BackupFailures.MAX_ATTEMPTS).map {
            BackupFailures.afterFailure(BackupProblem.WRITE_FAILED, attempt = it, night = night, lastWarnedNight = null)
        }
        // Every try but the last retries, silently; the last one gives up and warns.
        assertTrue(tries.dropLast(1).all { it.retry && !it.notify })
        assertEquals(AfterFailure(retry = false, notify = true), tries.last())
        assertEquals(3, BackupFailures.MAX_ATTEMPTS)
    }

    @Test
    fun oneWarningPerNight() {
        val again = BackupFailures.afterFailure(BackupProblem.FOLDER_GONE, 0, night, lastWarnedNight = night)
        assertEquals(AfterFailure(retry = false, notify = false), again)
        val nextNight = BackupFailures.afterFailure(BackupProblem.FOLDER_GONE, 0, night.plusDays(1), lastWarnedNight = night)
        assertTrue(nextNight.notify)
    }

    @Test
    fun aNightRunsFromNoonToNoon() {
        // The 02:00 run on 8 Dec, and a "Back up now" at 11:00 that morning, both belong to the night of 7 Dec.
        assertEquals(night, BackupFailures.nightOf(LocalDateTime.of(2026, 12, 8, 2, 0)))
        assertEquals(night, BackupFailures.nightOf(LocalDateTime.of(2026, 12, 8, 11, 59)))
        assertEquals(night, BackupFailures.nightOf(LocalDateTime.of(2026, 12, 7, 23, 0)))
        assertEquals(night.plusDays(1), BackupFailures.nightOf(LocalDateTime.of(2026, 12, 8, 12, 0)))
    }

    // ------------------------------------------------------------ the words ----

    @Test
    fun theNotificationSaysWhatHappenedWithoutPrivateDetails() {
        val (title, text) = BackupFailures.notificationText(BackupProblem.FOLDER_GONE, "Trace dev", manual = false)
        assertEquals("Trace dev couldn't back up last night", title)
        assertEquals("The backup folder is gone. Tap to choose a new one.", text)
        assertEquals("Trace couldn't back up", BackupFailures.notificationText(BackupProblem.DISK_FULL, "Trace", manual = true).first)
        for (problem in BackupProblem.entries) {
            val (_, line) = BackupFailures.notificationText(problem, "Trace", manual = false)
            assertTrue("$problem: every warning says what to tap", line.contains("tap", ignoreCase = true))
        }
    }

    @Test
    fun theScreenMessageCarriesTheErrorTextOnlyForOtherErrors() {
        assertTrue(BackupFailures.message(BackupProblem.WRITE_FAILED, "disk I/O error").contains("(disk I/O error)"))
        assertFalse(BackupFailures.message(BackupProblem.WRITE_FAILED, null).contains("("))
        assertFalse(BackupFailures.message(BackupProblem.WRITE_FAILED, " ").contains("("))
        assertFalse(BackupFailures.message(BackupProblem.FOLDER_GONE, "Missing file").contains("Missing file"))
    }
}
