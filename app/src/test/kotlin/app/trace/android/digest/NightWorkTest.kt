package app.trace.android.digest

import app.trace.android.digest.Digests.Companion.NightWork
import app.trace.android.digest.Digests.Companion.nightWork
import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the night job still has to write (decisions 386-389). 20 Dec 2026 is a Sunday. */
class NightWorkTest {
    private val sunday = LocalDate.of(2026, 12, 20)

    @Test
    fun `stopped after Sunday's digest - the week's digest still comes in the same night`() {
        assertEquals(NightWork(sunday, daily = true, weekly = true), nightWork(sunday.atTime(23, 0), "2026-12-19", "2026-12-13"))
        assertEquals(NightWork(sunday, daily = false, weekly = true), nightWork(LocalDateTime.of(2026, 12, 21, 1, 0), "2026-12-20", "2026-12-13"))
        assertNull(nightWork(LocalDateTime.of(2026, 12, 21, 3, 0), "2026-12-20", "2026-12-20"))
    }

    @Test
    fun `after midnight it is still the day before, and by day nothing runs`() {
        assertEquals(NightWork(LocalDate.of(2026, 12, 23), daily = true, weekly = false), nightWork(LocalDateTime.of(2026, 12, 24, 5, 59), null, null))
        assertNull(nightWork(LocalDateTime.of(2026, 12, 24, 6, 0), null, null))
        assertNull(nightWork(LocalDateTime.of(2026, 12, 24, 23, 0), "2026-12-24", null))
    }
}
