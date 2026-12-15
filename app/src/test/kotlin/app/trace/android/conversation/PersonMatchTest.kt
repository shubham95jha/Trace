package app.trace.android.conversation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/** "Sounds like Papa?" (decision 395): suggest only when clearly one person, never automatically. */
class PersonMatchTest {

    /** A unit vector at [degrees] in the first plane (cosine between two = cos of the angle between them), plus [extra] dimensions. */
    private fun v(degrees: Double, extra: Int = 2) = FloatArray(2 + extra).also {
        it[0] = cos(Math.toRadians(degrees)).toFloat()
        it[1] = sin(Math.toRadians(degrees)).toFloat()
    }

    // cos 20° = 0.94, cos 30° = 0.87, cos 33° = 0.84, cos 40° = 0.77.

    @Test
    fun suggests_aCloseVoice_andNotAFarOne() {
        val people = mapOf(1L to v(0.0))
        assertEquals(1L, PersonMatch.suggest(mapOf(2 to v(20.0)), people, me = null)[2]?.personId)
        assertTrue(PersonMatch.suggest(mapOf(2 to v(33.0)), people, me = null).isEmpty())
    }

    @Test
    fun twoPeopleAlike_blockEachOther() {
        // Brothers: 0.94 and 0.91, within the 0.05 margin.
        val people = mapOf(1L to v(0.0), 2L to v(45.0))
        assertTrue(PersonMatch.suggest(mapOf(3 to v(20.0)), people, me = null).isEmpty())
        // A clear winner (0.94 vs 0.77) is suggested.
        assertEquals(1L, PersonMatch.suggest(mapOf(3 to v(-20.0)), mapOf(1L to v(0.0), 2L to v(20.0)), me = null)[3]?.personId)
    }

    @Test
    fun yourOwnVoice_canBlock_butIsNeverSuggested() {
        val people = mapOf(1L to v(0.0))
        assertTrue(PersonMatch.suggest(mapOf(2 to v(15.0)), people, me = v(25.0)).isEmpty())
        assertEquals(1L, PersonMatch.suggest(mapOf(2 to v(15.0)), people, me = v(90.0))[2]?.personId)
    }

    @Test
    fun onePersonForTwoSpeakers_isSuggestedForNeither() {
        val people = mapOf(1L to v(0.0))
        assertTrue(PersonMatch.suggest(mapOf(2 to v(10.0), 3 to v(-10.0)), people, me = null).isEmpty())
    }

    @Test
    fun voiceprintsOfAnotherModel_areNeverCompared() {
        val people = mapOf(1L to v(0.0, extra = 5))
        assertTrue(PersonMatch.suggest(mapOf(2 to v(0.0)), people, me = v(0.0, extra = 9)).isEmpty())
    }

    @Test
    fun centroid_averagesAPersonsConversations() {
        val c = PersonMatch.centroids(listOf(1L to v(10.0), 1L to v(-10.0), 2L to v(90.0)))
        assertEquals(2, c.size)
        assertEquals(0f, c.getValue(1L)[1], 1e-6f)
    }

    @Test
    fun usableSeconds_skipsShortLines_andStopsAt30() {
        assertEquals(12.0, PersonMatch.usableSeconds(listOf(0.0..10.0, 10.0..10.5, 20.0..22.0)), 1e-9)
        assertEquals(30.0, PersonMatch.usableSeconds(listOf(0.0..25.0, 30.0..50.0)), 1e-9)
    }
}
