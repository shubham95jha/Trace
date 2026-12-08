package app.trace.android.backup

import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decision 317: "no backup for 3 days", and its notification at most once a day. */
class BackupStalenessTest {

    private val hour = 60 * 60 * 1000L
    private val day = 24 * hour
    private val now = 1_000 * day // any fixed moment
    private val today = LocalDate.of(2026, 12, 8)

    // ------------------------------------------------------------ is it stale ----

    @Test
    fun moreThanThreeDaysWithoutABackupIsStale() {
        assertFalse(BackupStaleness.isStale(on = true, lastSuccessAt = now - 2 * day, onSince = now - 30 * day, now = now))
        // Exactly 3 days: the nightly run may just be a little late. Not yet.
        assertFalse(BackupStaleness.isStale(true, lastSuccessAt = now - 3 * day, onSince = null, now = now))
        assertTrue(BackupStaleness.isStale(true, lastSuccessAt = now - 3 * day - hour, onSince = null, now = now))
        assertTrue(BackupStaleness.isStale(true, lastSuccessAt = now - 10 * day, onSince = now - 30 * day, now = now))
    }

    @Test
    fun turnedOffIsNeverStale() {
        assertFalse(BackupStaleness.isStale(on = false, lastSuccessAt = now - 10 * day, onSince = now - 30 * day, now = now))
    }

    @Test
    fun withNoBackupYetTheClockStartsWhenTheFolderWasChosen() {
        assertFalse(BackupStaleness.isStale(true, lastSuccessAt = null, onSince = now - 1 * day, now = now))
        assertTrue(BackupStaleness.isStale(true, lastSuccessAt = null, onSince = now - 4 * day, now = now))
        // No date at all (shouldn't happen: AutoBackup stamps one): don't warn.
        assertFalse(BackupStaleness.isStale(true, lastSuccessAt = null, onSince = null, now = now))
    }

    @Test
    fun choosingAFolderAgainStartsTheClockAgain() {
        // Last backup 10 days ago, but a new folder was chosen yesterday: give tonight's run a chance.
        assertFalse(BackupStaleness.isStale(true, lastSuccessAt = now - 10 * day, onSince = now - 1 * day, now = now))
    }

    // ------------------------------------------------------------ at most once a day ----

    @Test
    fun theNotificationComesAtMostOnceADay() {
        val night = BackupFailures.nightOf(LocalDateTime.of(2026, 12, 8, 19, 0))
        assertTrue(BackupStaleness.shouldNotify(today, lastWarnedDay = null, night = night, lastFailureWarnedNight = null))
        assertFalse(BackupStaleness.shouldNotify(today, lastWarnedDay = today, night = night, lastFailureWarnedNight = null))
        assertTrue(BackupStaleness.shouldNotify(today.plusDays(1), lastWarnedDay = today, night = night.plusDays(1), lastFailureWarnedNight = null))
    }

    @Test
    fun aJobThatStillRunsAndWarnsIsLeftToItsOwnWarning() {
        // The nightly run failed at 02:00 on 8 Dec and warned (the night of 7 Dec). Trace is opened at 09:00,
        // and again in the evening: the job is running, its warning says what's wrong. No second warning.
        val failedNight = BackupFailures.nightOf(LocalDateTime.of(2026, 12, 8, 2, 0))
        val morning = BackupFailures.nightOf(LocalDateTime.of(2026, 12, 8, 9, 0))
        val evening = BackupFailures.nightOf(LocalDateTime.of(2026, 12, 8, 19, 0))
        assertFalse(BackupStaleness.shouldNotify(today, null, morning, lastFailureWarnedNight = failedNight))
        assertFalse(BackupStaleness.shouldNotify(today, null, evening, lastFailureWarnedNight = failedNight))
        // No failure warning for 3 nights: the job has stopped running too, so the reminder comes.
        assertTrue(BackupStaleness.shouldNotify(today.plusDays(2), null, failedNight.plusDays(3), lastFailureWarnedNight = failedNight))
    }

    // ------------------------------------------------------------ the words ----

    @Test
    fun theCardSaysSinceWhen() {
        assertEquals("No backup since 4 Dec", BackupStaleness.title(LocalDate.of(2026, 12, 4), today))
        assertEquals("No backup since 28 Dec 2025", BackupStaleness.title(LocalDate.of(2025, 12, 28), today))
        assertEquals("No backup yet", BackupStaleness.title(null, today))
        assertTrue(BackupStaleness.message(LocalDate.of(2026, 12, 4), null, today).startsWith("Automatic backups are on, but none has been saved for 4 days."))
        assertTrue(BackupStaleness.message(null, LocalDate.of(2026, 12, 1), today).contains("turned on on 1 Dec"))
    }

    @Test
    fun theNotificationHasNoPrivateDetailsAndSaysWhatToTap() {
        val (title, text) = BackupStaleness.notificationText(LocalDate.of(2026, 12, 4), "Trace dev", today)
        assertEquals("Trace dev hasn't backed up since 4 Dec", title)
        assertTrue(text.contains("tap", ignoreCase = true))
        assertEquals("Trace hasn't backed up yet", BackupStaleness.notificationText(null, "Trace", today).first)
    }
}
