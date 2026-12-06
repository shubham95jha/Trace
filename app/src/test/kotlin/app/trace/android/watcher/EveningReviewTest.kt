package app.trace.android.watcher

import java.time.LocalDateTime
import java.time.LocalTime
import org.junit.Assert.assertEquals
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
    }
}
