package app.trace.android.watcher

import java.time.LocalDateTime
import java.time.LocalTime
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class EveningReviewTest {
    private val nine = LocalTime.of(21, 0)

    @Test
    fun laterTodayOrTomorrow() {
        assertEquals(60L, EveningReview.minutesUntil(nine, LocalDateTime.of(2026, 12, 6, 20, 0)))
        // Already past 21:00: tomorrow's.
        assertEquals(23 * 60L, EveningReview.minutesUntil(nine, LocalDateTime.of(2026, 12, 6, 22, 0)))
        // The job itself runs at ~21:00: the next booking must be tomorrow, not a minute from now.
        assertEquals(24 * 60L, EveningReview.minutesUntil(nine, LocalDateTime.of(2026, 12, 6, 21, 0)))
        assertEquals(24 * 60L - 1, EveningReview.minutesUntil(nine, LocalDateTime.of(2026, 12, 6, 21, 1)))
        // Sorting made the job end some minutes late: still tomorrow at 21:00.
        assertEquals(24 * 60L - 4, EveningReview.minutesUntil(nine, LocalDateTime.of(2026, 12, 6, 21, 4)))
    }

    @Test
    fun sortingThatTakesTooLongIsCutOffAndTheReminderGoesOn() = runBlocking {
        var sorted = 0
        EveningReview.sortFirst(attempt = 0, limitMs = 50) {
            sorted = 12 // the first batch is saved
            awaitCancellation()
        }
        assertEquals(12, sorted)
    }

    @Test
    fun aFailureWhileSortingDoesntCostTheReminder() = runBlocking {
        var failure: Exception? = null
        EveningReview.sortFirst(attempt = 0, onFailed = { failure = it }) { error("disk full") }
        assertEquals("disk full", failure?.message)
    }

    @Test
    fun aFailedEveningStillBooksTheNextOne_butNotWhenTheWatcherIsOff() = runBlocking {
        var booked = 0
        var failure: Exception? = null
        EveningReview.evening(onFailed = { failure = it }, bookNext = { booked++ }) { error("disk full") }
        assertEquals("disk full", failure?.message)
        assertEquals(1, booked)
        EveningReview.evening(onFailed = {}, bookNext = { booked++ }) { true }
        assertEquals(2, booked)
        EveningReview.evening(onFailed = {}, bookNext = { booked++ }) { false }
        assertEquals(2, booked)
    }

    @Test
    fun aJobAndroidRunsAgainDoesntSortASecondTime() = runBlocking {
        var ran = false
        EveningReview.sortFirst(attempt = 1) { ran = true }
        assertFalse(ran)
    }

    @Test
    fun aStoppedJobStaysStopped() {
        // Turning the watcher off cancels the job: that must not turn into a reminder.
        var reminded = false
        runBlocking {
            val job = launch(start = CoroutineStart.UNDISPATCHED) {
                EveningReview.sortFirst(attempt = 0) { awaitCancellation() }
                reminded = true
            }
            job.cancelAndJoin()
        }
        assertFalse(reminded)
    }

    @Test
    fun theReminderSaysWhatIsStillUnsorted() {
        assertNull(EveningReview.reminderText(0, 0))
        assertEquals("1 request from your messages" to "Things people asked you for today", EveningReview.reminderText(1, 0))
        assertEquals("3 requests from your messages" to "9 messages not sorted yet", EveningReview.reminderText(3, 9))
        assertEquals("1 message not sorted yet" to "Tap to look through them", EveningReview.reminderText(0, 1))
    }
}
