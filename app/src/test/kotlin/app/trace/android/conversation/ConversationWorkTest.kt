package app.trace.android.conversation

import org.junit.Assert.assertEquals
import org.junit.Test

class ConversationWorkTest {

    @Test
    fun progressIsRoundedDownToWholePercent() {
        assertEquals(0.45f, wholePercent(0.4567f), 1e-6f)
        assertEquals(0f, wholePercent(0.0099f), 0f)
        assertEquals(1f, wholePercent(1f), 0f)
    }

    @Test
    fun progressOutsideZeroToOneIsClamped() {
        assertEquals(0f, wholePercent(-0.2f), 0f)
        assertEquals(1f, wholePercent(1.7f), 0f)
    }

    @Test
    fun manyTinyStepsGiveAtMostOneHundredAndOneDistinctValues() {
        // What the decoder does: a report after every packet.
        val values = (0..50_000).map { wholePercent(it / 50_000f) }.toSet()
        assertEquals(101, values.size)
    }
}
